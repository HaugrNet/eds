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
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.WriteLimit;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What the removal of a feature and the listing of one do beside other requests, on a database which
 * commits (H2 in every build, PostgreSQL in -Pit): listings which find entries past their age and are
 * answered together, a listing which has nothing to delete and so doesn't wait for the Circle, and a
 * removal of thousands of entries which waits for a content row a rotation of the Circle Secret holds,
 * takes the stored bytes of the Circle down by exactly the bytes it removed, and is far from the time
 * a transaction has. Only PostgreSQL shows the real cost of a statement and
 * the order in which it locks the rows, so that is the run which counts for the time. A page whose content is
 * more than a page may hold is refused here too, and a page is measured and read by one statement, on either database.</p>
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
    /** The kinds a Member who leaves takes with them: a pin of any number, and a note which ages out. */
    private static final String LEAVERS = "leavers";
    private static final String LEAVERS_DECLARATION = """
            {"feature": "leavers", "version": 1, "kinds": {
              "pin": {"add": "READ", "remove": ["author", "administrators"], "leave": "remove", "size": 100},
              "note": {"add": "WRITE", "remove": ["author"], "size": 50}
            }}""";
    /** The album has one kind of photo; thirteen photos of 2 MiB are 26 MiB, more than the content of a page may be. */
    private static final String ALBUM = "album";
    private static final int MIB = 1024 * 1024;
    private static final int PHOTO_BYTES = 2 * MIB;
    private static final int PHOTOS = 13;
    private static final String STORED_BYTES_OF_FEATURE = """
            SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id
            JOIN eds_entries e ON e.metadata_id = d.metadata_id WHERE e.circle_feature_id = ?""";
    private static final String CIRCLE_ID = "SELECT id FROM eds_circles WHERE external_id = ?";
    private static final String FEATURE_ID = "SELECT id FROM eds_circle_features WHERE circle_id = ?";
    private static final String COUNT_ENTRIES = "SELECT COUNT(*) FROM eds_entries WHERE circle_feature_id = ?";
    private static final String COUNT_FEATURES = "SELECT COUNT(*) FROM eds_circle_features WHERE circle_id = ?";
    private static final String AGE_TICKS = "UPDATE eds_entries SET added = ? WHERE circle_feature_id = ? AND position > ? AND position <= ?";
    private static final String A_DATA_ROW = "SELECT d.id FROM eds_data d JOIN eds_entries e ON e.metadata_id = d.metadata_id WHERE e.circle_feature_id = ? ORDER BY d.id FETCH FIRST 1 ROWS ONLY";
    private static final String LAST_EXPIRED_DATA_ROW = "SELECT d.id FROM eds_data d JOIN eds_entries e ON e.metadata_id = d.metadata_id WHERE e.circle_feature_id = ? AND e.position = ?";
    private static final String COUNT_CONTENT_OF_CIRCLE = "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.circle_id = ?";

    private static final String TOO_LARGE = "The page is too large: its content is more than 16 MiB as it is stored; ask for fewer entries, or without the content.";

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
        // The offers of the secrets of a Circle are kept by its internal ID in the JVM: this class has its own range, for the leavers' tests.
        try (Connection connection = lockDatabase.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(LockSql.RESTART_CIRCLE_IDS_FEATURE_RACE.text(lockDatabase.dialect()))) {
            statement.execute();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private final WriteLimit albumLimit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);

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
    void testAPageWithMoreContentThanAPageMayHoldIsRefusedAndASmallerOneIsRead() {
        final String circleId = albumCircle(PHOTO_BYTES);
        final byte[] owner = session(MEMBER_1);
        try {
            for (int i = 0; i < PHOTOS; i++) {
                addPhoto(owner, circleId, PHOTO_BYTES);
            }
            assertTrue(storedBytesOfAlbum(circleId) > Constants.MAX_ENTRY_PAGE_BYTES, "the content of the album is more than a page may hold");

            final EntryResponse refused = listAlbum(owner, circleId, EntryQuery.all());
            assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals(TOO_LARGE, refused.getReturnMessage());
            assertTrue(refused.getEntries().isEmpty());

            final EntryResponse fewer = listAlbum(owner, circleId, EntryQuery.all().limit(5));
            assertTrue(fewer.isOk(), fewer.getReturnMessage());
            assertEquals(5, fewer.getEntries().size());
            fewer.getEntries().forEach(entry -> assertEquals(PHOTO_BYTES, Base64.getDecoder().decode(entry.getContent()).length, "the content of the photo at " + entry.getPosition()));
            final EntryResponse bare = listAlbum(owner, circleId, EntryQuery.all().content(false));
            assertTrue(bare.isOk(), bare.getReturnMessage());
            assertEquals(PHOTOS, bare.getEntries().size());
        } finally {
            removeAlbum(circleId);
        }
    }

    @Test
    void testAPageWhoseStoredContentIsExactlyTheBoundIsGivenAndOneByteMoreIsRefused() {
        final String circleId = albumCircle(8 * MIB);
        final byte[] owner = session(MEMBER_1);
        try {
            // What the encryption adds to a content is the same for each, so the second photo is made to bring the page to the bound.
            final String first = addPhoto(owner, circleId, 8 * MIB);
            final long overhead = storedBytesOfAlbum(circleId) - 8 * MIB;
            final int bytes = Math.toIntExact(8 * MIB - 2 * overhead);
            final String second = addPhoto(owner, circleId, bytes);
            assertEquals(Constants.MAX_ENTRY_PAGE_BYTES, storedBytesOfAlbum(circleId), "the stored bytes of the page are the bound");

            final EntryResponse full = listAlbum(owner, circleId, EntryQuery.all());
            assertTrue(full.isOk(), full.getReturnMessage());
            assertEquals(List.of(second, first), full.getEntries().stream().map(Entry::getEntryId).toList());
            assertEquals(bytes, Base64.getDecoder().decode(full.getEntries().getFirst().getContent()).length);
            assertEquals(8 * MIB, Base64.getDecoder().decode(full.getEntries().getLast().getContent()).length);

            final EntryRequest longer = photo(bytes + 1);
            final EntryResponse changed = inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).changeEntry(owner, circleId, ALBUM, second, longer));
            assertTrue(changed.isOk(), changed.getReturnMessage());
            assertEquals(Constants.MAX_ENTRY_PAGE_BYTES + 1, storedBytesOfAlbum(circleId), "the stored bytes of the page are one byte over the bound");
            final EntryResponse refused = listAlbum(owner, circleId, EntryQuery.all());
            assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertTrue(refused.getEntries().isEmpty());

            // Without the content, and for either entry by itself, the page is given.
            final EntryResponse bare = listAlbum(owner, circleId, EntryQuery.all().content(false).oldestFirst(true));
            assertEquals(List.of(first, second), bare.getEntries().stream().map(Entry::getEntryId).toList());
            final EntryResponse one = listAlbum(owner, circleId, EntryQuery.all().oldestFirst(true).limit(1));
            assertTrue(one.isOk(), one.getReturnMessage());
            assertEquals(first, one.getEntries().getFirst().getEntryId());
        } finally {
            removeAlbum(circleId);
        }
    }

    /**
     * A page which is measured and read by two statements could be taken over the bound by a replacement which is committed between
     * them. The listing sends one statement which touches the content, so there is no between: a statement inspector counts them, and
     * commits a replacement before a second one would be sent. The count proves how many statements touch the content; that a page
     * is consistent follows from there being one, as a statement sees one snapshot of the database at READ COMMITTED.
     */
    @Test
    void testAReplacementCommittedWhereASecondStatementWouldBeSentDoesNotChangeThePage() {
        final String circleId = albumCircle(PHOTO_BYTES);
        final byte[] owner = session(MEMBER_1);
        final int full = 7;
        try {
            // Seven photos and a small one are less than the bound; the small one made as large as the others is more than it.
            for (int i = 0; i < full; i++) {
                addPhoto(owner, circleId, PHOTO_BYTES);
            }
            final String small = addPhoto(owner, circleId, 100);
            assertTrue(storedBytesOfAlbum(circleId) < Constants.MAX_ENTRY_PAGE_BYTES, "the page is within the bound");
            final AtomicInteger statements = new AtomicInteger();
            final EntryResponse page;
            try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector((StatementInspector) sql -> {
                if (sql.toLowerCase(Locale.ROOT).contains("eds_data_parts") && (statements.incrementAndGet() == 2)) {
                    final EntryResponse replaced = inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).changeEntry(owner, circleId, ALBUM, small, photo(PHOTO_BYTES)));
                    assertTrue(replaced.isOk(), replaced.getReturnMessage());
                }
                return sql;
            }).openSession()) {
                session.getTransaction().begin();
                try {
                    page = new FeatureBean(session, settings, null, albumLimit).entries(owner, circleId, ALBUM, EntryQuery.all());
                } finally {
                    session.getTransaction().rollback();
                }
            }

            assertEquals(1, statements.get(), "the statements of the listing which touch the content");
            assertTrue(page.isOk(), page.getReturnMessage());
            assertEquals(full + 1, page.getEntries().size());
            assertEquals(100, Base64.getDecoder().decode(page.getEntries().getFirst().getContent()).length, "the small photo, as it was when the page was read");
            // The replacement is what takes a page over the bound: the next listing finds it so.
            final EntryResponse replaced = inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).changeEntry(owner, circleId, ALBUM, small, photo(PHOTO_BYTES)));
            assertTrue(replaced.isOk(), replaced.getReturnMessage());
            assertTrue(storedBytesOfAlbum(circleId) > Constants.MAX_ENTRY_PAGE_BYTES, "the page with the replacement is more than the bound");
            assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), listAlbum(owner, circleId, EntryQuery.all()).getReturnCode());
        } finally {
            removeAlbum(circleId);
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
            BlockedSessions.awaitStrict(database, 1, removal);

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
            BlockedSessions.awaitStrict(database, 1, listing);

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
            BlockedSessions.awaitStrict(database, 1, listing);
            em.getTransaction().commit();
            final Outcome outcome = listing.get(60, TimeUnit.SECONDS);

            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), outcome.code(), outcome.toString());
        }
    }

    @Test
    void testAnAddWhichWaitedWhileTheFeatureWasRemovedAndPutAgainIsAnsweredNotFound() throws Exception {
        final String circleId = featureIn(1, 0, 0);
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final byte[] owner = session(MEMBER_1);

        try (EntityManager em = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            em.getTransaction().begin();
            final FeatureBean changing = new FeatureBean(em, settings, null, limit);
            assertTrue(changing.removeCircleFeature(owner, circleId, FEATURE).isOk());
            assertTrue(changing.setCircleFeature(owner, circleId, FEATURE, FeatureState.ON).isOk());
            // The transaction holds the lock of the Circle: the add has read the feature as it was, and waits for the lock.
            final Future<Outcome> adding = executor.submit(() -> timed(() -> inOwnTransaction(
                    em2 -> new FeatureBean(em2, settings, null, limit).addEntry(owner, circleId, FEATURE, body("chat", "late")))));
            BlockedSessions.awaitStrict(database, 1, adding);
            em.getTransaction().commit();
            final Outcome outcome = adding.get(60, TimeUnit.SECONDS);

            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), outcome.code(), outcome.toString());
        }
    }

    // =========================================================================
    // The entries of a Member who left: the step of the rotation
    // which removes them, beside the requests, with every row locked in the order
    // of the locks: the Circle, the content rows, the stored bytes.
    // =========================================================================

    @Test
    void testWhatAMemberWroteWhileTheyWereRemovedIsAllSweptAndNothingAnswersWrongly() throws Exception {
        final Leaver leaver = leaverIn(0);
        final byte[] token = session(MEMBER_2);
        final AtomicInteger written = new AtomicInteger();
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);

        final List<Outcome> outcomes = new ArrayList<>();
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            final Future<List<Outcome>> adding = executor.submit(() -> {
                final List<Outcome> answers = new ArrayList<>();
                for (int i = 0; (i < 300) && (answers.stream().filter(answer -> answer.code() != ReturnCode.SUCCESS.getCode()).count() < 3); i++) {
                    final Outcome answer = timed(() -> inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).addEntry(token, leaver.circleId(), LEAVERS, body("pin", "a pin"))));
                    if (answer.code() == ReturnCode.SUCCESS.getCode()) {
                        written.incrementAndGet();
                    }
                    answers.add(answer);
                }
                return answers;
            });
            final long until = System.currentTimeMillis() + 20_000;
            while ((written.get() < 5) && !adding.isDone() && (System.currentTimeMillis() < until)) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            }
            removeTrustee(leaver.circleId(), MEMBER_2_ID);
            outcomes.addAll(adding.get(60, TimeUnit.SECONDS));
        }

        // Only what a request may answer: done, or the Member is no longer there to be allowed, or busy.
        final List<Integer> expected = List.of(ReturnCode.SUCCESS.getCode(), ReturnCode.AUTHORIZATION_WARNING.getCode(), ReturnCode.IDENTIFICATION_WARNING.getCode(), ReturnCode.SERVICE_BUSY.getCode());
        assertEquals(List.of(), outcomes.stream().filter(outcome -> !expected.contains(outcome.code())).toList(), "the answers which are none of those");
        assertTrue(written.get() >= 5, "Entries were written before the removal.");

        final RotationManager.Rotation rotation = rotationOf(leaver.circleId());
        sweepAll(rotation);

        assertEquals(1L, single(COUNT_ENTRIES, leaver.feature()), "Nothing of the Member who left is left, and the pin of the one who stayed is.");
        assertEquals(sumOfParts(leaver.circle()), storedBytes(leaver.circle()), "the stored bytes are the bytes of the parts which are left");
    }

    /** A Circle where the one entry of a Member who has since left is contested by the sweep and an administrator's removal. */
    private record Contested(Leaver leaver, String entryId, RotationManager.Rotation rotation, byte[] administrator) {
    }

    private Contested contested() {
        final Leaver leaver = leaverIn(0);
        final byte[] member = session(MEMBER_2);
        final EntryResponse written = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(member, leaver.circleId(), LEAVERS, body("pin", "contested")));
        assertTrue(written.isOk(), written.getReturnMessage());
        removeTrustee(leaver.circleId(), MEMBER_2_ID);

        return new Contested(leaver, written.getEntries().getFirst().getEntryId(), rotationOf(leaver.circleId()), session(MEMBER_1));
    }

    private RotationManager.Swept sweepOnce(final Contested contested) {
        return inOwnTransaction(em -> new RotationManager(settings, em, null).removeLeft(contested.rotation(), 0, 100));
    }

    private Outcome removeByAdministrator(final Contested contested) {
        return timed(() -> inOwnTransaction(em -> new FeatureBean(em, settings).removeEntry(contested.administrator(), contested.leaver().circleId(), LEAVERS, contested.entryId())));
    }

    private void assertOnlyTheStayersPinIsLeft(final Leaver leaver) {
        assertEquals(1L, single(COUNT_ENTRIES, leaver.feature()), "Only the pin of the one who stayed is left.");
        assertEquals(sumOfParts(leaver.circle()), storedBytes(leaver.circle()), "the stored bytes are the bytes of the parts which are left");
    }

    @Test
    void testTheSweepFirstLeavesTheAdministratorToBeToldTheEntryIsGone() {
        final Contested contested = contested();

        assertEquals(1, sweepOnce(contested).removed(), "the sweep removes the entry of the Member who left");
        final Outcome outcome = removeByAdministrator(contested);

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), outcome.code(), outcome.toString());
        assertOnlyTheStayersPinIsLeft(contested.leaver());
    }

    @Test
    void testTheAdministratorFirstLeavesTheSweepNothingToDoAndNoError() {
        final Contested contested = contested();

        final Outcome outcome = removeByAdministrator(contested);
        assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
        final RotationManager.Swept swept = sweepOnce(contested);

        assertEquals(0, swept.removed(), "what the administrator removed is not removed again");
        assertOnlyTheStayersPinIsLeft(contested.leaver());
    }

    @Test
    void testTheSweepAndAnAdministratorsRemovalOfTheSameEntryLeaveOneWinnerEachTime() throws Exception {
        // Which of the two comes first is the scheduler's; the orders themselves are tested one at a time above.
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int pair = 0; pair < 8; pair++) {
                final Contested contested = contested();
                final CountDownLatch go = new CountDownLatch(1);
                final Future<RotationManager.Swept> sweeping = executor.submit(() -> {
                    go.await();
                    return sweepOnce(contested);
                });
                final Future<Outcome> removing = executor.submit(() -> {
                    go.await();
                    return removeByAdministrator(contested);
                });
                go.countDown();
                final int swept = sweeping.get(60, TimeUnit.SECONDS).removed();
                final Outcome outcome = removing.get(60, TimeUnit.SECONDS);

                // The two take the lock of the Circle one after the other: one deletes the entry, the other finds it gone.
                final boolean administratorRemoved = outcome.code() == ReturnCode.SUCCESS.getCode();
                assertTrue(administratorRemoved || (outcome.code() == ReturnCode.IDENTIFICATION_WARNING.getCode()), outcome.toString());
                assertEquals(1, swept + (administratorRemoved ? 1 : 0), "exactly one of them removed the entry: " + outcome);
                assertOnlyTheStayersPinIsLeft(contested.leaver());
            }
        }
    }

    @Test
    void testASweepOfSeveralGroupsDoesNotHoldTheStoredBytesWhileItLocksContentRows() throws Exception {
        // 520 pins of the Member who left: two groups of 500 and 20 in one call. The holder holds the content row of the
        // last of them, as a rotation does, and then wants the stored bytes: if the sweep had written them after its first
        // group, it would hold them while it waits for the row (the order of the locks).
        final Leaver leaver = leaverIn(520);
        removeTrustee(leaver.circleId(), MEMBER_2_ID);
        final RotationManager.Rotation rotation = rotationOf(leaver.circleId());
        // The pin of the one who stayed was added first, so the last of the 520 has the position 521.
        final long dataId = single(LAST_EXPIRED_DATA_ROW, leaver.feature(), 521L);

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM eds_data WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, dataId);
                lock.executeQuery().close();
            }
            final Future<RotationManager.Swept> sweeping = executor.submit(() -> inOwnTransaction(em -> new RotationManager(settings, em, null).removeLeft(rotation, 0, 1000)));
            BlockedSessions.awaitStrict(database, 1, sweeping);

            try (PreparedStatement bytes = holder.prepareStatement("UPDATE eds_circle_storage SET stored_bytes = stored_bytes + 0 WHERE circle_id = ?")) {
                bytes.setLong(1, leaver.circle());
                assertEquals(1, bytes.executeUpdate());
            }
            holder.commit();

            assertEquals(520, sweeping.get(60, TimeUnit.SECONDS).removed());
        }
        assertEquals(1L, single(COUNT_ENTRIES, leaver.feature()));
        assertEquals(sumOfParts(leaver.circle()), storedBytes(leaver.circle()), "the stored bytes are the bytes of the parts which are left");
    }

    @Test
    void testTheSweepWaitsForTheCircleBeforeItTakesAContentRow() throws Exception {
        // A request holds the Circle, then a content row and the stored bytes; the sweep takes the Circle first, so it waits for
        // the request and the two never wait for each other. A sweep which locked the content rows first would deadlock here.
        final Leaver leaver = leaverIn(3);
        removeTrustee(leaver.circleId(), MEMBER_2_ID);
        final RotationManager.Rotation rotation = rotationOf(leaver.circleId());
        final long dataId = single(A_DATA_ROW, leaver.feature());

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try (PreparedStatement lock = holder.prepareStatement(LockSql.LOCK_CIRCLE.text(database.dialect()))) {
                lock.setLong(1, leaver.circle());
                lock.executeQuery().close();
            }
            final Future<RotationManager.Swept> sweeping = executor.submit(() -> inOwnTransaction(em -> new RotationManager(settings, em, null).removeLeft(rotation, 0, 100)));
            BlockedSessions.awaitStrict(database, 1, sweeping);

            try (PreparedStatement lock = holder.prepareStatement(LockSql.LOCK_DATA.text(database.dialect()))) {
                lock.setLong(1, dataId);
                lock.executeQuery().close();
            }
            try (PreparedStatement bytes = holder.prepareStatement("UPDATE eds_circle_storage SET stored_bytes = stored_bytes + 0 WHERE circle_id = ?")) {
                bytes.setLong(1, leaver.circle());
                assertEquals(1, bytes.executeUpdate());
            }
            holder.commit();

            assertEquals(3, sweeping.get(60, TimeUnit.SECONDS).removed());
        }
        assertEquals(1L, single(COUNT_ENTRIES, leaver.feature()));
        assertEquals(sumOfParts(leaver.circle()), storedBytes(leaver.circle()));
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** A Circle with the feature of the leavers on, where member2 (who writes) has the given number of pins, and member1 one. */
    private record Leaver(String circleId, long circle, long feature) {
    }

    private Leaver leaverIn(final int pins) {
        final String circleId = circleOf(MEMBER_1, "leaver " + String.format("%08x", UUID.randomUUID().getMostSignificantBits() & 0xffffffffL));
        final ProcessTrusteeRequest invite = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        invite.setAction(Action.ADD);
        invite.setCircleId(circleId);
        invite.setMemberId(MEMBER_2_ID);
        invite.setTrustLevel(TrustLevel.WRITE);
        assertTrue(inOwnTransaction(em -> prepareManagementBean(em, settings).processTrustee(invite)).isOk());
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final byte[] owner = session(MEMBER_1);
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        final EDSResponse offered = inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).putFeature(admin, LEAVERS, LEAVERS_DECLARATION));
        assertTrue(offered.isOk(), offered.getReturnMessage());
        final EDSResponse on = inOwnTransaction(em -> new FeatureBean(em, settings, null, limit).setCircleFeature(owner, circleId, LEAVERS, FeatureState.ON));
        assertTrue(on.isOk(), on.getReturnMessage());
        final long circle = single(CIRCLE_ID, circleId);
        // The offers of the secrets of a Circle of this ID, from another test, are none of this Circle's.
        CircleRotations.forget(circle);

        add(owner, circleId, LEAVERS, "pin", 1);
        if (pins > 0) {
            add(session(MEMBER_2), circleId, LEAVERS, "pin", pins);
        }

        return new Leaver(circleId, circle, single(FEATURE_ID, circle));
    }

    private void removeTrustee(final String circleId, final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.REMOVE);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        final EDSResponse removed = inOwnTransaction(em -> prepareManagementBean(em, settings).processTrustee(request));
        assertTrue(removed.isOk(), removed.getReturnMessage());
    }

    /** Begins the rotation of the Circle Secret, as the job does, with the secrets an administrator's request hands over. */
    private RotationManager.Rotation rotationOf(final String circleId) {
        inOwnTransaction(em -> {
            askable(em, circleId);
            return null;
        });
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.ROTATE);
        request.setCircleId(circleId);
        final ProcessCircleResponse asked = inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(request));
        assertTrue(asked.isOk(), asked.getReturnMessage());
        final long circle = single(CIRCLE_ID, circleId);
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle);
        assertNotNull(handoff, "The request should have handed the secrets over.");
        try {
            return inOwnTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
        } finally {
            CircleRotations.finished(handoff);
            CircleRotations.forget(circle);
        }
    }

    /** Runs the batches of the sweep, as the job does, until none is left. */
    private void sweepAll(final RotationManager.Rotation rotation) {
        long last = 0;
        while (last >= 0) {
            final long after = last;
            last = inOwnTransaction(em -> new RotationManager(settings, em, null).removeLeft(rotation, after, 100)).last();
        }
    }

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
        add(token, circleId, FEATURE, kind, entries);
    }

    private void add(final byte[] token, final String circleId, final String feature, final String kind, final int entries) {
        final WriteLimit limit = WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
        for (int from = 0; from < entries; from += 100) {
            final int batch = Math.min(100, entries - from);
            inOwnTransaction(em -> {
                final FeatureBean features = new FeatureBean(em, settings, null, limit);
                for (int i = 0; i < batch; i++) {
                    final EDSResponse added = features.addEntry(token, circleId, feature, body(kind, "entry " + i));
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

    /** A Circle with the album switched on, whose photos may have the given bytes. */
    private String albumCircle(final int photoBytes) {
        final String circleId = circleOf(MEMBER_1, "album " + String.format("%08x", UUID.randomUUID().getMostSignificantBits() & 0xffffffffL));
        final String declaration = "{\"feature\": \"album\", \"version\": 1, \"kinds\": {\"photo\": {\"add\": \"WRITE\", \"change\": [\"author\"], \"size\": "
                + photoBytes + "}}}";
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final byte[] owner = session(MEMBER_1);
        final EDSResponse offered = inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).putFeature(admin, ALBUM, declaration));
        assertTrue(offered.isOk(), offered.getReturnMessage());
        final EDSResponse on = inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).setCircleFeature(owner, circleId, ALBUM, FeatureState.ON));
        assertTrue(on.isOk(), on.getReturnMessage());

        return circleId;
    }

    /** The database of the class is shared and commits: the content, the declaration and the Circle go again, whatever the test found. */
    private void removeAlbum(final String circleId) {
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final byte[] owner = session(MEMBER_1);
        try {
            inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).removeCircleFeature(owner, circleId, ALBUM));
        } finally {
            try {
                inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).deleteFeature(admin, ALBUM));
            } finally {
                inOwnTransaction(em -> deleteCircle(em, circleId));
            }
        }
    }

    private static EntryRequest photo(final int bytes) {
        final EntryRequest photo = new EntryRequest();
        photo.setKind("photo");
        photo.setContent(Base64.getEncoder().encodeToString(new byte[bytes]));

        return photo;
    }

    private String addPhoto(final byte[] owner, final String circleId, final int bytes) {
        final EntryRequest photo = photo(bytes);
        final EntryResponse added = inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).addEntry(owner, circleId, ALBUM, photo));
        assertTrue(added.isOk(), added.getReturnMessage());

        return added.getEntries().getFirst().getEntryId();
    }

    private EntryResponse listAlbum(final byte[] owner, final String circleId, final EntryQuery query) {
        return inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).entries(owner, circleId, ALBUM, query));
    }

    /** The bytes of the content of the album as they are stored, by the column the stone counts them with. */
    private static long storedBytesOfAlbum(final String circleId) {
        return single(STORED_BYTES_OF_FEATURE, single(FEATURE_ID, single(CIRCLE_ID, circleId)));
    }

    private ProcessCircleResponse deleteCircle(final EntityManager em, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.DELETE);
        request.setCircleId(circleId);

        return prepareManagementBean(em, settings).processCircle(request);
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

}
