/*
 * EDS, Encrypted Data Share - open source Cryptographic Sharing system.
 * Copyright (c) 2016-2026, haugr.net
 * mailto: eds AT haugr DOT net
 *
 * EDS is free software; you can redistribute it and/or modify it under the
 * terms of the Apache License, as published by the Apache Software Foundation.
 *
 * EDS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the Apache License for more details.
 *
 * You should have received a copy of the Apache License, version 2, along with
 * this program; If not, you can download a copy of the License
 * here: https://www.apache.org/licenses/
 */
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What the removal of a feature and the listing of one do beside other requests, on a database which
 * commits (H2 in every build, PostgreSQL in -Pit): listings which find entries past their age and are
 * answered together, a listing which has nothing to delete and so doesn't wait for the Circle, and a
 * removal of thousands of entries which waits for a content row a rotation of the Circle Secret holds,
 * takes the stored bytes of the Circle down by exactly the bytes it removed, and is far from the time
 * a transaction has (R5-FEAT-2, R5-FEAT-3). Only PostgreSQL shows the real cost of a statement and
 * the order in which it locks the rows, so that is the run which counts for the time.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractFeatureRaceTest extends DatabaseSetup {

    private static final String FEATURE = "races";
    private static final int ENTRIES = 500;
    /** Far below the 60 seconds of a transaction. */
    private static final long REMOVAL_MILLIS = 20_000;
    private static final String DECLARATION = """
            {"feature": "races", "version": 1, "kinds": {
              "chat": {"add": "WRITE", "size": 100},
              "tick": {"add": "WRITE", "keep": "age:3600", "size": 50}
            }}""";
    private static final String CIRCLE_ID = "SELECT id FROM eds_circles WHERE external_id = ?";
    private static final String FEATURE_ID = "SELECT id FROM eds_circle_features WHERE circle_id = ?";
    private static final String COUNT_ENTRIES = "SELECT COUNT(*) FROM eds_entries WHERE circle_feature_id = ?";
    private static final String COUNT_FEATURES = "SELECT COUNT(*) FROM eds_circle_features WHERE circle_id = ?";
    private static final String AGE_TICKS = "UPDATE eds_entries SET added = ? WHERE circle_feature_id = ? AND position > ? AND position <= ?";
    private static final String A_DATA_ROW = "SELECT d.id FROM eds_data d JOIN eds_entries e ON e.metadata_id = d.metadata_id WHERE e.circle_feature_id = ? ORDER BY d.id FETCH FIRST 1 ROWS ONLY";
    private static final String LAST_EXPIRED_DATA_ROW = "SELECT d.id FROM eds_data d JOIN eds_entries e ON e.metadata_id = d.metadata_id WHERE e.circle_feature_id = ? AND e.position = ?";
    private static final String COUNT_CONTENT_OF_CIRCLE = "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.circle_id = ?";

    private static LockDatabase database;
    private static EntityManagerFactory own;

    /** What a request answered, and how long it took. */
    private record Outcome(int code, String message, long millis) {
    }

    /**
     * Opens the database the tests run on.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
    }

    @BeforeEach
    void longLockWait() {
        System.setProperty(LockTimeout.PROPERTY, "10000");
    }

    @AfterEach
    void normalLockWait() {
        System.clearProperty(LockTimeout.PROPERTY);
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "0");
    }

    @Test
    void testListingsWhichFindEntriesPastTheirAgeAreAllAnswered() throws Exception {
        final String circleId = featureIn(10, 40, 5);
        final long circle = single(CIRCLE_ID, circleId);
        final long feature = single(FEATURE_ID, circle);
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final byte[] token = session(MEMBER_1);
        final int listings = 8;

        final List<Outcome> outcomes = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(listings)) {
            final CountDownLatch go = new CountDownLatch(1);
            final List<Future<Outcome>> started = new ArrayList<>();
            for (int i = 0; i < listings; i++) {
                started.add(executor.submit(() -> {
                    go.await();
                    return timed(() -> inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).entries(token, circleId, FEATURE, EntryQuery.all())));
                }));
            }
            go.countDown();
            for (final Future<Outcome> listing : started) {
                outcomes.add(listing.get(60, TimeUnit.SECONDS));
            }
        }

        assertEquals(List.of(), outcomes.stream().filter(outcome -> outcome.code() != ReturnCode.SUCCESS.getCode()).toList(), "the listings which were not answered");
        assertEquals(15L, single(COUNT_ENTRIES, feature), "the chats and the fresh ticks are left, the entries past their age are deleted");
    }

    @Test
    void testAListingWithNothingToDeleteDoesNotWaitForTheCircle() throws Exception {
        final String circleId = featureIn(10, 0, 5);
        final long circle = single(CIRCLE_ID, circleId);
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final byte[] token = session(MEMBER_1);

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM eds_circles WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, circle);
                lock.executeQuery().close();
            }
            final Future<Outcome> listing = executor.submit(() -> timed(() -> inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).entries(token, circleId, FEATURE, EntryQuery.all()))));
            final Outcome outcome = listing.get(5, TimeUnit.SECONDS);
            holder.rollback();

            assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
            assertTrue(outcome.millis() < 5000, "a read which deletes nothing doesn't wait for the lock of the Circle: " + outcome);
        }
    }

    @Test
    void testRemovingThousandsOfEntriesTakesTheirBytesAndFarLessThanATransaction() {
        final String circleId = featureIn(ENTRIES, 0, 0);
        final long circle = single(CIRCLE_ID, circleId);
        final long contentBefore = single(COUNT_CONTENT_OF_CIRCLE, circle);
        final long bytesBefore = storedBytes(circle);
        assertTrue(contentBefore >= ENTRIES);

        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final byte[] token = session(MEMBER_1);
        final Outcome outcome = timed(() -> inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).removeCircleFeature(token, circleId, FEATURE)));

        assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
        assertTrue(outcome.millis() < REMOVAL_MILLIS, "the removal of " + ENTRIES + " entries took " + outcome.millis() + " ms");
        assertEquals(0L, single(COUNT_FEATURES, circle));
        assertEquals(contentBefore - ENTRIES, single(COUNT_CONTENT_OF_CIRCLE, circle), "the content of the entries is gone, nothing else");
        assertEquals(sumOfParts(circle), storedBytes(circle), "the stored bytes are the bytes of the parts which are left");
        assertTrue(storedBytes(circle) < bytesBefore);
    }

    @Test
    void testRemovingWaitsForAContentRowTheRotationHoldsAndNothingWaitsForTheRemoval() throws Exception {
        final String circleId = featureIn(30, 0, 0);
        final long circle = single(CIRCLE_ID, circleId);
        final long feature = single(FEATURE_ID, circle);
        final long dataId = single(A_DATA_ROW, feature);
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final byte[] token = session(MEMBER_1);

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            // As the rotation does: it holds the content row, and next the stored bytes of the Circle.
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM eds_data WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, dataId);
                lock.executeQuery().close();
            }
            final Future<Outcome> removal = executor.submit(() -> timed(() -> inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).removeCircleFeature(token, circleId, FEATURE))));
            awaitBlocked(removal);

            // The removal waits for the content row, and holds no row of the stored bytes: the rotation goes on, and ends.
            try (PreparedStatement bytes = holder.prepareStatement("UPDATE eds_circle_storage SET stored_bytes = stored_bytes + 0 WHERE circle_id = ?")) {
                bytes.setLong(1, circle);
                assertEquals(1, bytes.executeUpdate());
            }
            holder.commit();
            final Outcome outcome = removal.get(60, TimeUnit.SECONDS);

            assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
        }
        assertEquals(0L, single(COUNT_FEATURES, circle));
        assertEquals(sumOfParts(circle), storedBytes(circle));
    }

    @Test
    void testAPruneOfSeveralGroupsDoesNotHoldTheStoredBytesWhileItLocksContentRows() throws Exception {
        // 520 entries are past their age: two groups of 500 and 20. The holder holds the content row of the last of them, as a rotation does,
        // and then wants the stored bytes: if the prune had written them after its first group, it would hold them while it waits for the row.
        final String circleId = featureIn(10, 520, 5);
        final long circle = single(CIRCLE_ID, circleId);
        final long feature = single(FEATURE_ID, circle);
        final long dataId = single(LAST_EXPIRED_DATA_ROW, feature, 530L);
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final byte[] token = session(MEMBER_1);

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM eds_data WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, dataId);
                lock.executeQuery().close();
            }
            final Future<Outcome> listing = executor.submit(() -> timed(() -> inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).entries(token, circleId, FEATURE, EntryQuery.all()))));
            awaitBlocked(listing);

            try (PreparedStatement bytes = holder.prepareStatement("UPDATE eds_circle_storage SET stored_bytes = stored_bytes + 0 WHERE circle_id = ?")) {
                bytes.setLong(1, circle);
                assertEquals(1, bytes.executeUpdate());
            }
            holder.commit();
            final Outcome outcome = listing.get(60, TimeUnit.SECONDS);

            assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
        }
        assertEquals(15L, single(COUNT_ENTRIES, feature));
        assertEquals(sumOfParts(circle), storedBytes(circle), "the stored bytes are the bytes of the parts which are left");
    }

    @Test
    void testAListingWhichWaitedWhileTheFeatureWasRemovedAndPutAgainIsAnsweredNotFound() throws Exception {
        final String circleId = featureIn(10, 40, 5);
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final byte[] owner = session(MEMBER_1);

        try (EntityManager em = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            em.getTransaction().begin();
            final FeatureBean changing = new FeatureBean(em, settings, null, limit);
            assertTrue(changing.removeCircleFeature(owner, circleId, FEATURE).isOk());
            assertTrue(changing.setCircleFeature(owner, circleId, FEATURE, FeatureState.ON).isOk());
            // The transaction holds the lock of the Circle: the listing finds entries past their age, and waits for it.
            final Future<Outcome> listing = executor.submit(() -> timed(() -> inOwnTransaction(em2 -> new FeatureBean(em2, settings, null, limit).entries(owner, circleId, FEATURE, EntryQuery.all()))));
            awaitBlocked(listing);
            em.getTransaction().commit();
            final Outcome outcome = listing.get(60, TimeUnit.SECONDS);

            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), outcome.code(), outcome.toString());
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /**
     * A new Circle of member1, with the feature on, and the entries added: chats, then the given number of ticks and
     * fresh ticks. The ticks which are not fresh are aged by two hours after the adds, as an add deletes them.
     */
    private String featureIn(final int chats, final int expired, final int fresh) {
        final String circleId = circleOf(MEMBER_1, "feature " + String.format("%08x", UUID.randomUUID().getMostSignificantBits() & 0xffffffffL));
        final byte[] admin = inOwnTransaction(em -> sessionIn(em, Constants.ADMIN_ACCOUNT));
        final byte[] owner = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final EDSResponse offered = inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).putFeature(admin, FEATURE, DECLARATION));
        assertTrue(offered.isOk(), offered.getReturnMessage());
        final EDSResponse on = inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).setCircleFeature(owner, circleId, FEATURE, FeatureState.ON));
        assertTrue(on.isOk(), on.getReturnMessage());
        final long feature = single(FEATURE_ID, single(CIRCLE_ID, circleId));

        add(owner, circleId, "chat", chats);
        add(owner, circleId, "tick", expired + fresh);
        if (expired > 0) {
            // The ticks come after the chats, so their positions are those after them.
            update(AGE_TICKS, Utilities.newDate().minusHours(2), feature, (long) chats, (long) chats + expired);
        }

        return circleId;
    }

    private void add(final byte[] token, final String circleId, final String kind, final int entries) {
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        for (int from = 0; from < entries; from += 100) {
            final int batch = Math.min(100, entries - from);
            inOwnTransaction(em -> {
                final FeatureBean features = new FeatureBean(em, settings, null, limit);
                for (int i = 0; i < batch; i++) {
                    final EDSResponse added = features.addEntry(token, circleId, FEATURE, body(kind, "entry " + i));
                    assertTrue(added.isOk(), added.getReturnMessage());
                }
                return null;
            });
        }
    }

    private static EntryRequest body(final String kind, final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));

        return body;
    }

    private String circleOf(final String by, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, by);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(request));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    private byte[] session(final String account) {
        return inOwnTransaction(em -> sessionIn(em, account));
    }

    private byte[] sessionIn(final EntityManager em, final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean(em, settings).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }

    private static Outcome timed(final java.util.function.Supplier<EDSResponse> call) {
        final long start = System.currentTimeMillis();
        int code;
        String message;
        try {
            final EDSResponse response = call.get();
            code = response.getReturnCode();
            message = response.getReturnMessage();
        } catch (RuntimeException e) {
            // As the services of the stone answer a lock which was given up on.
            code = ConflictFailures.isConflict(e) ? ReturnCode.SERVICE_BUSY.getCode() : ReturnCode.ERROR.getCode();
            message = e.toString();
        }

        return new Outcome(code, message, System.currentTimeMillis() - start);
    }

    private static <T> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                // A request which fails is rolled back, as the stone's own transaction is.
                if (!(result instanceof EDSResponse response) || response.isOk()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    /** A connection of its own, which holds what it locks until it commits. */
    private static Connection holder() throws SQLException {
        final Connection connection = database.dataSource().getConnection();
        database.giveUpOnLocks(connection, LockSql.GIVE_UP_AFTER_10S);
        connection.setAutoCommit(false);
        return connection;
    }

    private static long single(final String statement, final Object... parameters) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement)) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No result of " + statement);
                }
                return result.getLong(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void update(final String statement, final Object... parameters) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement)) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            prepared.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long storedBytes(final long circle) {
        return single("SELECT stored_bytes FROM eds_circle_storage WHERE circle_id = ?", circle);
    }

    private static long sumOfParts(final long circle) {
        return single("SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.circle_id = ?", circle);
    }

    /** Waits until a session waits for a lock. */
    private static void awaitBlocked(final Future<?> request) throws SQLException {
        final long until = System.currentTimeMillis() + 20_000;
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(LockSql.BLOCKED_SESSIONS_NAMED.text(database.dialect()))) {
            statement.setString(1, database.sessionName());
            while ((System.currentTimeMillis() < until) && !request.isDone()) {
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next() && (result.getLong(1) >= 1)) {
                        return;
                    }
                }
            }
        }
        fail("The removal didn't come to wait for the row");
    }

}
