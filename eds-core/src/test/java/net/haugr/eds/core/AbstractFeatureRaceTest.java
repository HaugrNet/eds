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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.DeclareFeatureRequest;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.features.FeatureEvent;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.LargeContent;
import net.haugr.eds.core.stream.WriteLimit;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>What the removal of a feature and the listing of one do beside other requests, on a database which
 * commits (H2 in every build, PostgreSQL in -Pit): listings which find entries past their age and are
 * answered together, a listing which has nothing to delete and so doesn't wait for the Circle, and a
 * removal of thousands of entries which waits for a content row a rotation of the Circle Secret holds,
 * takes the stored bytes of the Circle down by exactly the bytes it removed, and is far from the time
 * a transaction has. Only PostgreSQL shows the real cost of a statement and
 * the order in which it locks the rows, so that is the run which counts for the time. A page whose content is
 * more than a page may hold is refused here too, and a page is measured and read by one statement, on either database.
 * So is an entry which would come to be about itself, and one in a cycle of an older stone is opened and removed.
 * Entries and their content are given as both were at one moment, whatever is written beside the read.</p>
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

    /** The rules of the kinds of the cycles; a Member's plan moves with each add under the step it names. */
    private static final String PLAIN = "'add': 'WRITE', 'remove': ['author'], 'close': ['author'], 'size': 100";
    private static final String PLAN_MOVES = "'plan': {" + PLAIN + ", 'about': 'step', 'keep': 'member'}";
    private static final String SPOT = "'spot': {" + PLAIN + ", 'change': ['author'], 'keep': 'member'}";
    private static final String NOTE = "'note': {" + PLAIN + "}";
    private static final String PARTS = "eds_data_parts";

    private static final String CHANGE_DECLARATION = "UPDATE eds_features SET declaration = ? WHERE name = ?";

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

    /** What is no ID is refused as an ID which is not there, and is not sent to the database, which can refuse to read it. */
    @ParameterizedTest
    @ValueSource(strings = { "", "no-id", "a\u0000b", "\uD800" })
    void testATextWhichIsNoIdOfACircleIsRefusedLikeAnUnknownCircle(final String text) {
        final byte[] token = session(MEMBER_1);

        final EDSResponse unknown = inOwnTransaction(em -> new FeatureBean(em, settings).circleFeatures(token.clone(), UUID.randomUUID().toString()));
        final EDSResponse refused = inOwnTransaction(em -> new FeatureBean(em, settings).circleFeatures(token.clone(), text));

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), unknown.getReturnCode(), unknown.getReturnMessage());
        assertEquals(unknown.getReturnCode(), refused.getReturnCode(), refused.getReturnMessage());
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
     * them. The listing sends one statement which touches the content for a small page, and for a large one a second one, which
     * measures and reads it all anew: a statement inspector counts them, and commits a replacement before a third one would be
     * sent. The count proves how many statements touch the content; that a page is consistent follows from the last one giving it
     * all, as a statement sees one snapshot of the database at READ COMMITTED.
     */
    @Test
    void testAReplacementCommittedWhereAThirdStatementWouldBeSentDoesNotChangeThePage() {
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
            try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector((UnaryOperator<String>) sql -> {
                if (sql.toLowerCase(Locale.ROOT).contains("eds_data_parts") && (statements.incrementAndGet() == 3)) {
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

            assertEquals(2, statements.get(), "the statements of the listing which touch the content");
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
    void testAReplacementWithASessionLeavesTheEntriesWhenThePassphraseIsAskedFor() throws Exception {
        inACircleOfItsOwn("guarded", ruled -> {
            declare(ruled, kept("note", "all"));
            final String entryId = turn(ruled, "note", null);
            final String keepsLess = declared(ruled.feature(), "note", PLAIN + ", 'keep': 'age:1'");
            ageNotes(ruled, 1);
            final Settings mine = newSettings();
            mine.set(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE, "true");

            final byte[] admin = session(Constants.ADMIN_ACCOUNT);
            final EDSResponse refused = inOwnTransaction(em -> new FeatureBean(em, mine).putFeature(admin, ruled.feature(), keepsLess));
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals(List.of(entryId), idsOf(inOwnTransaction(em -> new FeatureBean(em, mine).entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all()))));

            // With the passphrase it is replaced, and the listing deletes what is past its age.
            final DeclareFeatureRequest request = prepareRequest(DeclareFeatureRequest.class, Constants.ADMIN_ACCOUNT);
            request.setFeature(ruled.feature());
            request.setDeclaration(keepsLess);
            accepted(inOwnTransaction(em -> new FeatureBean(em, mine).declareFeature(request)));
            assertEquals(List.of(), idsOf(inOwnTransaction(em -> new FeatureBean(em, mine).entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all()))));
        });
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
            final Future<Outcome> listing = executor.submit(() -> timed(() -> inOwnTransaction(em2 ->
                    new FeatureBean(em2, settings, null, limit).entries(owner, circleId, FEATURE, EntryQuery.all()))));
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
    // A declaration which is replaced while a request waits for the Circle:
    // the request is judged by the one which counts when it has the lock.
    // =========================================================================

    @Test
    void testAnAddWhichWaitedWhileItsKindCameToKeepAllDeletesNothing() throws Exception {
        final Ruled ruled = ruledBy("keepcount", "'add': 'WRITE', 'keep': 'count:1', 'size': 100");
        addNote(ruled, "first");

        final Outcome outcome = answerAfter(em -> {
            replace(em, ruled, "'add': 'WRITE', 'keep': 'all', 'size': 100");
            for (final String text : List.of("second", "third")) {
                accepted(new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("note", text)));
            }
        }, features -> features.addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("note", "waited")));

        assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
        assertEquals(List.of("waited", "third", "second", "first"), notes(ruled), "the entries of a kind which keeps all");
    }

    @Test
    void testAnAddWhichWaitedWhileItsKindCameToKeepAllOverwritesNothing() throws Exception {
        final Ruled ruled = ruledBy("keepmember", "'add': 'WRITE', 'keep': 'member', 'size': 100");
        addNote(ruled, "old");

        final Outcome outcome = answerAfter(em -> replace(em, ruled, "'add': 'WRITE', 'keep': 'all', 'size': 100"),
                features -> features.addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("note", "waited")));

        assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
        assertEquals(List.of("waited", "old"), notes(ruled), "the old entry of the Member is as it was");
    }

    @Test
    void testAnAddWhichWaitedWhileTheLevelOfItsKindWasRaisedIsRefused() throws Exception {
        final Ruled ruled = ruledBy("raisedlevel", "'add': 'WRITE', 'size': 100");

        assertAddIsRefused(ruled, em -> replace(em, ruled, "'add': 'ADMIN', 'size': 100"),
                ReturnCode.AUTHORIZATION_WARNING, "Adding an entry of the kind 'note' needs the trust level ADMIN in the Circle.");
    }

    @Test
    void testAnAddWhichWaitedWhileTheSizeOfItsKindWasLoweredIsRefused() throws Exception {
        final Ruled ruled = ruledBy("loweredsize", "'add': 'WRITE', 'size': 100");

        assertAddIsRefused(ruled, em -> replace(em, ruled, "'add': 'WRITE', 'size': 3"),
                ReturnCode.CONTENT_TOO_LARGE, "The content of an entry of the kind 'note' may have at most 3 bytes.");
    }

    @Test
    void testAnAddWhichWaitedWhileItsKindWasDroppedIsRefused() throws Exception {
        final Ruled ruled = ruledBy("droppedkind", "'add': 'WRITE', 'size': 100");

        assertAddIsRefused(ruled, em -> {
            replaceDeclaration(em, ruled, declared(ruled.feature(), "other", "'add': 'WRITE', 'size': 100"));
            switchOn(em, ruled);
        }, ReturnCode.VERIFICATION_WARNING, "The feature 'droppedkind' declares no kind 'note'.");
    }

    @Test
    void testAnAddWhichWaitedWhileItsMemberWasDemotedIsToldTheLevelTheKindNeeds() throws Exception {
        final Ruled ruled = ruledBy("demoted", "'add': 'WRITE', 'size': 100");

        assertAddIsRefused(ruled, em -> trust(em, Action.ALTER, ruled.circleId(), TrustLevel.READ),
                ReturnCode.AUTHORIZATION_WARNING, "Adding an entry of the kind 'note' needs the trust level WRITE in the Circle.");
    }

    @Test
    void testAnAddWhichWaitedWhileTheDeclarationWasChangedInTheDatabaseIsRefusedByItsSeal() throws Exception {
        final String rules = "'add': 'WRITE', 'size': 100";
        final Ruled ruled = ruledBy("changedtext", rules);
        try {
            assertAddIsRefused(ruled, em -> {
                switchOn(em, ruled);
                assertEquals(1, em.createNativeQuery(CHANGE_DECLARATION).setParameter(1, declared(ruled.feature(), "note", "'add': 'READ', 'size': 100"))
                        .setParameter(2, ruled.feature()).executeUpdate());
            }, ReturnCode.INTEGRITY_ERROR, RecordIntegrityException.MESSAGE);
        } finally {
            update(CHANGE_DECLARATION, declared(ruled.feature(), "note", rules), ruled.feature());
        }
    }

    @Test
    void testAChangeARemovalAndAClosingWhichWaitedFollowTheNewDeclaration() throws Exception {
        final String author = "'add': 'WRITE', 'change': ['author'], 'remove': ['author'], 'close': ['author'], 'size': 100";
        final String nobody = "'add': 'WRITE', 'change': [], 'remove': [], 'close': [], 'size': 100";
        final Ruled ruled = ruledBy("authorrules", author);

        // An entry for each, so none is refused for what another one did.
        final List<String> ids = List.of(addNote(ruled, "changed"), addNote(ruled, "removed"), addNote(ruled, "closed"), addNote(ruled, "enlarged"));
        final List<String> answers = new ArrayList<>();
        answers.add(answerUnder(ruled, author, nobody, features -> features.changeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), ids.get(0), body(null, "late"))));
        answers.add(answerUnder(ruled, author, nobody, features -> features.removeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), ids.get(1))));
        answers.add(answerUnder(ruled, author, nobody, features -> features.closeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), ids.get(2), true)));
        answers.add(answerUnder(ruled, author, "'add': 'WRITE', 'change': ['author'], 'size': 3",
                features -> features.changeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), ids.get(3), body(null, "late"))));

        assertEquals(List.of("405 Nobody may change an entry of the kind 'note'.", "405 Nobody may remove an entry of the kind 'note'.",
                "405 Nobody may close an entry of the kind 'note'.", "413 The content of an entry of the kind 'note' may have at most 3 bytes."), answers);
        assertEquals(List.of("enlarged", "closed", "removed", "changed"), notes(ruled), "the entries are as they were");
    }

    @Test
    void testAListingWhichWaitedWhileItsKindCameToKeepAllDeletesNothing() throws Exception {
        final Ruled ruled = ruledBy("keepage", "'add': 'WRITE', 'keep': 'age:3600', 'size': 100");
        addNote(ruled, "first");
        addNote(ruled, "second");
        ageNotes(ruled, 2);

        final Outcome outcome = answerAfter(em -> replace(em, ruled, "'add': 'WRITE', 'keep': 'all', 'size': 100"),
                features -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all()));

        assertEquals(ReturnCode.SUCCESS.getCode(), outcome.code(), outcome.toString());
        assertEquals(List.of("second", "first"), notes(ruled), "the next listing shows what the new declaration keeps");
    }

    @Test
    void testAListingWhichWaitedWhileTheAgesOfTwoKindsWereSwappedShowsWhatIsKept() throws Exception {
        inACircleOfItsOwn("agesswapped", ruled -> {
            declare(ruled, kept("note", "age:3600"), kept("tick", "age:14400"));
            final String note = turn(ruled, "note", null);
            turn(ruled, "tick", null);
            ageNotes(ruled, 2);

            final EntryResponse page = pageAfter(em -> declareIn(em, ruled, kept("note", "age:14400"), kept("tick", "age:3600")), ruled, EntryQuery.all());

            assertEquals(List.of(note), idsOf(page), "the page of the listing which waited");
            assertEquals(1L, single(COUNT_ENTRIES, featureOf(ruled)), "the tick is deleted, by the ages the page is read by");
            assertEquals(List.of("note"), notes(ruled));
        });
    }

    @Test
    void testAListingWhichWaitedWhileItsKindCameToKeepAllShowsAllOfIt() throws Exception {
        inACircleOfItsOwn("ageskeptall", ruled -> {
            declare(ruled, kept("note", "age:3600"));
            final String old = turn(ruled, "note", null);
            ageNotes(ruled, 1);
            final List<String> fresh = new ArrayList<>();

            final EntryResponse page = pageAfter(em -> {
                declareIn(em, ruled, kept("note", "all"));
                fresh.addAll(idsOf(new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("note", "fresh"))));
            }, ruled, EntryQuery.all().kind("note"));

            assertEquals(List.of(fresh.getFirst(), old), idsOf(page), "the page of the listing which waited");
        });
    }

    @Test
    void testAListingWhichWaitedWhileWhatItIsAboutCameToBePastItsAgeIsAnsweredNotFound() throws Exception {
        inACircleOfItsOwn("agesabout", ruled -> {
            final String reply = "'reply': {" + PLAIN + ", 'about': 'note'}";
            declare(ruled, kept("note", "age:14400"), kept("tick", "age:3600"), reply);
            final String note = turn(ruled, "note", null);
            turn(ruled, "reply", note);
            turn(ruled, "tick", null);
            ageNotes(ruled, 3);

            final EntryResponse page = pageAfter(em -> declareIn(em, ruled, kept("note", "age:3600"), kept("tick", "age:3600"), reply), ruled, EntryQuery.all().about(note));

            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), page.getReturnCode(), page.getReturnMessage());
        });
    }

    @Test
    void testAListingWhichWaitedWhileTheFeatureWasSwitchedOffOrRemovedIsAnsweredNotFound() throws Exception {
        inACircleOfItsOwn("agesoff", ruled -> {
            declare(ruled, kept("note", "age:3600"));
            turn(ruled, "note", null);
            ageNotes(ruled, 1);

            final EntryResponse off = pageAfter(em -> turnTo(em, ruled, FeatureState.OFF), ruled, EntryQuery.all());
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), off.getReturnCode(), off.getReturnMessage());
            assertEquals(1L, single(COUNT_ENTRIES, featureOf(ruled)), "a feature which is off keeps its entries");

            inOwnTransaction(em -> switchOn(em, ruled));
            final EntryResponse removed = pageAfter(em -> accepted(new FeatureBean(em, settings).removeCircleFeature(ruled.owner(), ruled.circleId(), ruled.feature())),
                    ruled, EntryQuery.all());
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), removed.getReturnCode(), removed.getReturnMessage());
        });
    }

    @Test
    void testAListingWhichWaitedWhileTheFeatureCameToBeReadOnlyDeletesNothing() throws Exception {
        inACircleOfItsOwn("agesreadonly", ruled -> {
            declare(ruled, kept("note", "age:3600"));
            turn(ruled, "note", null);
            final String fresh = turn(ruled, "note", null);
            ageNotes(ruled, 1);

            final EntryResponse page = pageAfter(em -> turnTo(em, ruled, FeatureState.READONLY), ruled, EntryQuery.all());

            assertEquals(List.of(fresh), idsOf(accepted(page)), "the page of the listing which waited shows nothing past its age");
            assertEquals(2L, single(COUNT_ENTRIES, featureOf(ruled)), "a feature which is read-only keeps its entries");
        });
    }

    @Test
    void testAListingWhichWaitedWhileARotationWasBegunReadsWhatIsUnderTheNewSecret() throws Exception {
        inACircleOfItsOwn("agesrotated", ruled -> {
            declare(ruled, kept("tick", "age:3600"), "'note': {" + PLAIN + "}");
            turn(ruled, "tick", null);
            final String old = turn(ruled, "note", null);
            ageNotes(ruled, 1);
            final List<String> fresh = new ArrayList<>();

            final EntryResponse page = rotated(ruled.circleId(), handoff -> pageAfter(em -> {
                // The two are transactions of their own in the stone; here the add holds the Trustee whose keys the rotation wrote.
                final CommonDao dao = new CommonDao(em);
                assertTrue(dao.holdTrusteeIfThere(dao.findTrusteeByCircleAndMember(ruled.circleId(), MEMBER_1_ID)));
                new RotationManager(settings, em, null).begin(handoff);
                fresh.addAll(idsOf(new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("note", "fresh"))));
            }, ruled, EntryQuery.all()));

            // The one is under the new Circle Secret, which the listing can't have read before it waited, the other still under the retiring one.
            assertEquals(List.of(fresh.getFirst(), old), idsOf(page));
            assertEquals(List.of("fresh", "note"), textsOf(page));
            assertEquals(List.of(MEMBER_1_ID, MEMBER_1_ID), page.getEntries().stream().map(Entry::getMemberId).toList(), "the authors, which are sealed with the secret");
        });
    }

    // An older stone, or an earlier declaration, let a reply be about a note; now a note is about a reply.

    @Test
    void testAnAddWhichItsPruneByNumberWouldTakeAlongIsRefused() throws Exception {
        inACircleOfItsOwn("prunedcount", ruled -> assertAddTakenByItsPruneIsRefused(ruled, "count:1", 0));
    }

    @Test
    void testAnAddWhichItsPruneByAgeWouldTakeAlongIsRefused() throws Exception {
        inACircleOfItsOwn("prunedage", ruled -> assertAddTakenByItsPruneIsRefused(ruled, "age:3600", 1));
    }

    private void assertAddTakenByItsPruneIsRefused(final Ruled ruled, final String keep, final long aged) {
        declare(ruled, NOTE, "'reply': {" + PLAIN + ", 'about': 'note'}");
        final String old = turn(ruled, "note", null);
        final String reply = turn(ruled, "reply", old);
        ageNotes(ruled, aged);
        declare(ruled, "'note': {" + PLAIN + ", 'about': 'reply', 'keep': '" + keep + "'}", "'reply': {" + PLAIN + "}");
        final long circle = single(CIRCLE_ID, ruled.circleId());
        final long bytes = storedBytes(circle);
        final List<FeatureEvent> announced = new ArrayList<>();

        final EntryResponse refused = inOwnTransaction(em -> new FeatureBean(em, settings, announced::add)
                .addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("note", reply, "new")));

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("The entry is about an older one of its kind, through others, which the kind no longer keeps, and would be removed with it: "
                + "remove the older one first, or add the entry about another.", refused.getReturnMessage());
        assertEquals(List.of(), announced, "what was announced of an add which was refused");
        assertEquals(2L, single(COUNT_ENTRIES, featureOf(ruled)), "the prune of the refused add is undone");
        assertEquals(bytes, storedBytes(circle));
        assertEquals(sumOfParts(circle), storedBytes(circle));

        // What the refusal asks for: another entry to be about, and the prune takes the old ones.
        final String other = turn(ruled, "reply", null);
        final String added = turn(ruled, "note", other);
        assertEquals(List.of(added, other), idsOf(list(ruled, EntryQuery.all())));
    }

    // What an add displaces goes before the new entry comes.

    @Test
    void testAnAddAtTheCeilingIsTakenIfWhatItDisplacesIsNotShorter() throws Exception {
        inACircleOfItsOwn("fullcount", ruled -> {
            declare(ruled, kept("note", "count:1"));
            final String old = addNote(ruled, "x".repeat(60));
            final List<FeatureEvent> announced = new ArrayList<>();
            final long full = inOwnTransaction(em -> new CommonDao(em).storedBytes());
            settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, Long.toString(full));
            try {
                final EntryResponse refused = addTold(ruled, body("note", "x".repeat(61)), announced);
                assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
                assertEquals(List.of(), announced, "what was announced of an add which was refused");
                assertEquals(List.of(old), idsOf(list(ruled, EntryQuery.all())), "the removal of the refused add is undone");
                assertStoredBytesAreThoseOfTheParts(ruled);

                final String added = idsOf(addTold(ruled, body("note", "x".repeat(59)), announced)).getFirst();
                assertEquals(List.of("REMOVED " + old, "ADDED " + added), announced.stream().map(event -> event.change() + " " + event.entry().getEntryId()).toList());
                assertEquals(List.of(added), idsOf(list(ruled, EntryQuery.all())));
                assertStoredBytesAreThoseOfTheParts(ruled);
            } finally {
                settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, "0");
            }
        });
    }

    @ParameterizedTest
    @ValueSource(ints = { 200, 201 })
    void testManyRemovedEntriesAreToldAsOneChangeOfTheFeature(final int removed) throws Exception {
        inACircleOfItsOwn("many" + removed, ruled -> {
            declare(ruled, NOTE);
            add(ruled.owner(), ruled.circleId(), ruled.feature(), "note", removed);
            declare(ruled, kept("note", "count:1"));
            final List<FeatureEvent> announced = new ArrayList<>();

            final String added = idsOf(addTold(ruled, body("note", "new"), announced)).getFirst();

            assertEquals(1L, single(COUNT_ENTRIES, featureOf(ruled)));
            assertEquals(added, announced.getLast().entry().getEntryId());
            final List<FeatureEvent> before = announced.subList(0, announced.size() - 1);
            if (removed > 200) {
                assertEquals(List.of(new FeatureEvent(FeatureEvent.Change.FEATURE, ruled.circleId(), ruled.feature(), null)), before);
            } else {
                assertEquals(removed, before.stream().filter(event -> event.change() == FeatureEvent.Change.REMOVED).count());
                assertEquals(removed, before.size());
            }
        });
    }

    @Test
    void testTheRemovalOfALargeTreeIsToldAsOneChangeOfTheFeature() throws Exception {
        inACircleOfItsOwn("largetree", ruled -> {
            declare(ruled, NOTE, "'reply': {" + PLAIN + ", 'about': 'note'}");
            final String note = turn(ruled, "note", null);
            inOwnTransaction(em -> {
                final FeatureBean features = new FeatureBean(em, settings);
                for (int i = 0; i < 200; i++) {
                    accepted(features.addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("reply", note, "reply")));
                }
                return null;
            });
            final List<FeatureEvent> announced = new ArrayList<>();

            final EntryResponse removed = inOwnTransaction(em -> new FeatureBean(em, settings, announced::add)
                    .removeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), note));

            assertEquals(201, idsOf(removed).size(), "the answer names each entry");
            assertEquals(0L, single(COUNT_ENTRIES, featureOf(ruled)));
            assertEquals(List.of(new FeatureEvent(FeatureEvent.Change.FEATURE, ruled.circleId(), ruled.feature(), null)), announced);
        });
    }

    @Test
    void testANewEntryMayTakeTheNameOfTheOneItDisplaces() throws Exception {
        inACircleOfItsOwn("samename", ruled -> {
            declare(ruled, kept("note", "count:2"));
            accepted(addTold(ruled, named("first"), new ArrayList<>()));
            final String second = idsOf(addTold(ruled, named("second"), new ArrayList<>())).getFirst();

            // The second one stays, so its name is taken; the first one goes, and its name with it.
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), addTold(ruled, named("second"), new ArrayList<>()).getReturnCode());
            final String third = idsOf(addTold(ruled, named("first"), new ArrayList<>())).getFirst();

            assertEquals(List.of(third, second), idsOf(list(ruled, EntryQuery.all())));
        });
    }

    private static EntryRequest named(final String name) {
        final EntryRequest body = body("note", name);
        body.setName(name);

        return body;
    }

    private EntryResponse addTold(final Ruled ruled, final EntryRequest body, final List<FeatureEvent> announced) {
        return inOwnTransaction(em -> new FeatureBean(em, settings, announced::add).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body));
    }

    private static void assertStoredBytesAreThoseOfTheParts(final Ruled ruled) {
        final long circle = single(CIRCLE_ID, ruled.circleId());
        assertEquals(sumOfParts(circle), storedBytes(circle));
    }

    // Whether an author has left is decided on the opened author.

    @Test
    void testAnOwnerTagOfNobodyDoesNotMakeItsAuthorOneWhoLeft() throws Exception {
        inACircleOfItsOwn("tagofnobody", ruled -> {
            declare(ruled, NOTE);
            addWriter(ruled.circleId(), MEMBER_2_ID);
            final byte[] writer = session(MEMBER_2);
            final String changedTag = addNoteOf(ruled, writer);
            final String noAuthor = addNoteOf(ruled, writer);
            // Written with a right seal, as a tag which is only changed in the database fails the check of its row.
            inOwnTransaction(em -> {
                entity(em, changedTag).setOwnerTag("a tag of nobody");
                entity(em, noAuthor).setOwnerTag("a tag of nobody");
                entity(em, noAuthor).setAuthor(new byte[64]);
                return null;
            });

            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), removedByOwner(ruled, changedTag).getReturnCode());
            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), removedByOwner(ruled, noAuthor).getReturnCode());

            removeTrustee(ruled.circleId(), MEMBER_2_ID);
            accepted(removedByOwner(ruled, changedTag));
            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), removedByOwner(ruled, noAuthor).getReturnCode(), "nobody knows whether this author has left");
        });
    }

    @Test
    void testAnOwnerTagWhichIsChangedInTheDatabaseFailsTheSealOfItsRow() throws Exception {
        inACircleOfItsOwn("tagchanged", ruled -> {
            declare(ruled, NOTE);
            final String note = addNote(ruled, "a note");
            update("UPDATE eds_entries SET owner_tag = ? WHERE circle_feature_id = ?", "a tag of nobody", featureOf(ruled));

            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), removedByOwner(ruled, note).getReturnCode());
        });
    }

    private String addNoteOf(final Ruled ruled, final byte[] writer) {
        return idsOf(inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(writer, ruled.circleId(), ruled.feature(), body("note", "a note")))).getFirst();
    }

    private EntryResponse removedByOwner(final Ruled ruled, final String entryId) {
        return inOwnTransaction(em -> new FeatureBean(em, settings).removeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), entryId));
    }

    private CircleFeatureResponse turnTo(final EntityManager em, final Ruled ruled, final FeatureState state) {
        return accepted(new FeatureBean(em, settings).setCircleFeature(ruled.owner(), ruled.circleId(), ruled.feature(), state));
    }

    /** A write reads the declaration and doesn't hold it: a hold would let the writes of all Circles keep the Stone Administrator waiting. */
    @Test
    void testADeclarationIsReplacedWhileAWriteWhichHasReadItIsUnderWay() throws Exception {
        final Ruled ruled = ruledBy("nohold", "'add': 'WRITE', 'keep': 'age:3600', 'size': 100");
        addNote(ruled, "expired");
        addNote(ruled, "fresh");
        ageNotes(ruled, 1);
        final long dataId = single(A_DATA_ROW, featureOf(ruled));

        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            try (PreparedStatement lock = holder.prepareStatement(LockSql.LOCK_DATA.text(database.dialect()))) {
                lock.setLong(1, dataId);
                lock.executeQuery().close();
            }
            final Future<String> adding = executor.submit(() -> addNote(ruled, "added"));
            BlockedSessions.awaitStrict(database, 1, adding);
            // The add has the Circle, has read the declaration, and waits in its prune.
            executor.submit(() -> inOwnTransaction(em -> replaceDeclaration(em, ruled, declared(ruled.feature(), "note", "'add': 'WRITE', 'keep': 'all', 'size': 100"))))
                    .get(30, TimeUnit.SECONDS);
            assertFalse(adding.isDone(), "the add waits still");
            holder.commit();
            assertNotNull(adding.get(60, TimeUnit.SECONDS));
        }

        assertEquals(List.of("added", "fresh"), notes(ruled), "the add ends by the declaration it read");
        ageNotes(ruled, 3);
        addNote(ruled, "last");
        assertEquals(List.of("last", "added", "fresh"), notes(ruled), "the next one follows the new declaration");
    }

    /** A Circle of member1, where member2 writes, with a feature of the test's own switched on, which has the one kind "note". */
    // =========================================================================
    // Large content is announced before it is loaded
    // =========================================================================

    private static final String LARGE_SPOT = "'spot': {'add': 'WRITE', 'change': ['author'], 'remove': ['author'], 'keep': 'member', 'size': 4000000}";
    private static final int LARGE = 400_000;

    /** Refused, nothing of the content was loaded, though it was measured. */
    @Test
    void testLargeContentWhichIsRefusedIsNotLoaded() {
        final String circleId = albumCircle(MIB);
        final byte[] owner = session(MEMBER_1);
        final ContentGate closed = (_, _) -> {
            throw new EDSException(ReturnCode.SERVICE_BUSY, "No place.");
        };
        try {
            final String photo = addPhoto(owner, circleId, MIB);
            assertRefusedUnloaded(ReturnCode.SERVICE_BUSY, "No place.", features -> features.entries(owner, circleId, ALBUM, EntryQuery.all(), closed));
            assertRefusedUnloaded(ReturnCode.SERVICE_BUSY, "No place.", features -> features.entry(owner, circleId, ALBUM, photo, closed));
        } finally {
            removeAlbum(circleId);
        }
    }

    private void assertRefusedUnloaded(final ReturnCode code, final String message, final Function<FeatureBean, EntryResponse> read) {
        final Statistics statistics = own.unwrap(SessionFactory.class).getStatistics();
        final boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            final EntryResponse refused = inOwnTransaction(em -> read.apply(new FeatureBean(em, settings, null, albumLimit)));
            assertEquals(code.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals(message, refused.getReturnMessage());
            assertEquals(0, statistics.getEntityStatistics(DataEntity.class.getName()).getLoadCount(), "the content which was loaded");
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    /** 256 KiB as they are stored are the most which is read without asking, by the one statement which measures it. */
    @Test
    void testOnlyContentOverTheBoundIsAnnouncedWithItsStoredBytes() {
        final String circleId = albumCircle(MIB);
        final byte[] owner = session(MEMBER_1);
        final List<Long> asked = new ArrayList<>();
        final ContentGate gate = (_, stored) -> asked.add(stored);
        try {
            addPhoto(owner, circleId, 1000);
            final long rest = LargeContent.WITHOUT_A_PLACE - storedBytesOfAlbum(circleId);
            final int bytes = Math.toIntExact(rest - (DataFormat.ciphertextLength(rest, DataFormat.DEFAULT_CHUNK_SIZE) - rest));
            final String photo = addPhoto(owner, circleId, bytes);
            assertEquals(LargeContent.WITHOUT_A_PLACE, storedBytesOfAlbum(circleId));

            assertEquals(2, accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entries(owner, circleId, ALBUM, EntryQuery.all(), gate))).getEntries().size());
            assertEquals(List.of(), asked);

            final EntryRequest longer = photo(bytes + 1);
            accepted(inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).changeEntry(owner, circleId, ALBUM, photo, longer)));
            assertEquals(2, accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entries(owner, circleId, ALBUM, EntryQuery.all(), gate))).getEntries().size());
            assertEquals(List.of(LargeContent.WITHOUT_A_PLACE + 1), asked);
            // The larger of the two by itself is within the bound.
            assertEquals(1, accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entry(owner, circleId, ALBUM, photo, gate))).getEntries().size());
            assertEquals(1, asked.size());
        } finally {
            removeAlbum(circleId);
        }
    }

    /** What is given is what the last look found, all of it as it was then: position, name, content, and that it was changed. */
    @Test
    void testAnEntryReplacedWhenItsLargeContentIsAnnouncedIsGivenWholly() throws Exception {
        inACircleOfItsOwn("announced", ruled -> {
            declare(ruled, LARGE_SPOT, NOTE);
            putLarge(ruled, "old", LARGE);
            turn(ruled, "note", null);

            final EntryResponse page = accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entries(ruled.owner(), ruled.circleId(), ruled.feature(),
                    EntryQuery.all().kind("spot"), (_, _) -> putLarge(ruled, "new", 2 * LARGE))));
            assertLargeSpot(page, 3, "new", 2 * LARGE);

            // The bound of one entry is the length which was measured, so more is asked for, and looked for, once more.
            final List<Long> asked = new ArrayList<>();
            final String spot = page.getEntries().getFirst().getEntryId();
            final EntryResponse one = accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entry(ruled.owner(), ruled.circleId(), ruled.feature(), spot, (_, stored) -> {
                asked.add(stored);
                if (asked.size() == 1) {
                    putLarge(ruled, "newer", 3 * LARGE);
                }
            })));
            assertLargeSpot(one, 4, "newer", 3 * LARGE);
            assertEquals(2, asked.size(), "asked for " + asked);

            // And not for ever.
            asked.clear();
            final EntryResponse busy = inOwnTransaction(em -> new FeatureBean(em, settings).entry(ruled.owner(), ruled.circleId(), ruled.feature(), spot, (_, stored) -> {
                asked.add(stored);
                putLarge(ruled, "growing", (3 + asked.size()) * LARGE);
            }));
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getReturnCode(), busy.getReturnMessage());
            assertEquals("The entry was changed while it was read; try again.", busy.getReturnMessage());
            assertEquals(2, asked.size(), "asked for " + asked);
        });
    }

    @Test
    void testAPageWhichGrowsOverItsBoundWhenItIsAnnouncedIsRefused() {
        final String circleId = albumCircle(PHOTO_BYTES);
        final byte[] owner = session(MEMBER_1);
        try {
            for (int i = 0; i < 7; i++) {
                addPhoto(owner, circleId, PHOTO_BYTES);
            }
            assertRefusedUnloaded(ReturnCode.CONTENT_TOO_LARGE, TOO_LARGE, features -> features.entries(owner, circleId, ALBUM, EntryQuery.all(),
                    (_, _) -> addPhoto(owner, circleId, PHOTO_BYTES)));
        } finally {
            removeAlbum(circleId);
        }
    }

    private void putLarge(final Ruled ruled, final String name, final int bytes) {
        final EntryRequest spot = photo(bytes);
        spot.setKind("spot");
        spot.setName(name);
        accepted(inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), spot)));
    }

    private static void assertLargeSpot(final EntryResponse response, final long position, final String name, final int bytes) {
        assertEquals(1, response.getEntries().size());
        final Entry spot = response.getEntries().getFirst();
        assertEquals(position + " " + name + " changed", spot.getPosition() + " " + spot.getName() + ((spot.getChanged() != null) ? " changed" : ""));
        assertEquals(bytes, Base64.getDecoder().decode(spot.getContent()).length);
    }

    private record Ruled(String circleId, String feature, byte[] owner) {
    }

    private Ruled ruledBy(final String feature, final String rules) {
        final Ruled ruled = new Ruled(circleOf(MEMBER_1, "rules of " + feature), feature, session(MEMBER_1));
        return inOwnTransaction(em -> {
            replace(em, ruled, rules);
            trust(em, Action.ADD, ruled.circleId(), TrustLevel.WRITE);
            return ruled;
        });
    }

    private static String declared(final String feature, final String kind, final String rules) {
        return ("{'feature': '" + feature + "', 'version': 1, 'kinds': {'" + kind + "': {" + rules + "}}}").replace('\'', '"');
    }

    /** Replaces the rules of the kind, and takes the lock of the Circle, as the switch does, until the commit. */
    private EDSResponse replace(final EntityManager em, final Ruled ruled, final String rules) {
        replaceDeclaration(em, ruled, declared(ruled.feature(), "note", rules));
        return switchOn(em, ruled);
    }

    private EDSResponse replaceDeclaration(final EntityManager em, final Ruled ruled, final String declaration) {
        return accepted(new FeatureBean(em, settings).putFeature(sessionIn(em, Constants.ADMIN_ACCOUNT), ruled.feature(), declaration));
    }

    private EDSResponse switchOn(final EntityManager em, final Ruled ruled) {
        return accepted(new FeatureBean(em, settings).setCircleFeature(ruled.owner(), ruled.circleId(), ruled.feature(), FeatureState.ON));
    }

    private void trust(final EntityManager em, final Action action, final String circleId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(MEMBER_2_ID);
        request.setTrustLevel(level);
        accepted(prepareManagementBean(em, settings).processTrustee(request));
    }

    private static <R extends EDSResponse> R accepted(final R response) {
        assertTrue(response.isOk(), response.getReturnMessage());
        return response;
    }

    /** The answer of a request which waited for the Circle while the given work, which takes its lock, was done and committed. */
    private Outcome answerAfter(final Consumer<EntityManager> work, final Function<FeatureBean, EDSResponse> request) throws Exception {
        return after(work, () -> timed(() -> inOwnTransaction(em -> request.apply(new FeatureBean(em, settings)))));
    }

    /** The page of a listing which waited for the Circle in the same way. */
    private EntryResponse pageAfter(final Consumer<EntityManager> work, final Ruled ruled, final EntryQuery query) throws Exception {
        return after(work, () -> inOwnTransaction(em -> new FeatureBean(em, settings).entries(ruled.owner(), ruled.circleId(), ruled.feature(), query)));
    }

    private static List<String> idsOf(final EntryResponse response) {
        return accepted(response).getEntries().stream().map(Entry::getEntryId).toList();
    }

    /**
     * A chain of 17 entries, one more than a declaration allows, stored under two declarations. By the second the kind of
     * the first entry may be about the last one, and with the prune it keeps only its newest entry.
     */
    private List<String> chainOfTwoDeclarations(final Ruled ruled, final boolean prune) {
        final String[] kinds = new String[16];
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = "'k" + i + "': {" + PLAIN + ((i == 0) ? "" : ", 'about': 'k" + (i - 1) + "'") + "}";
        }
        declare(ruled, kinds);
        final List<String> chain = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            chain.add(turn(ruled, "k" + i, chain.isEmpty() ? null : chain.getLast()));
        }

        final String[] later = Arrays.copyOf(kinds, 17);
        later[0] = "'k0': {" + PLAIN + ", 'about': 'k16'" + (prune ? ", 'keep': 'count:1'" : "") + "}";
        later[1] = "'k1': {" + PLAIN + "}";
        later[15] = "'k15': {" + PLAIN + "}";
        later[16] = "'k16': {" + PLAIN + ", 'about': 'k15'}";
        declare(ruled, later);
        chain.add(turn(ruled, "k16", chain.getLast()));

        return chain;
    }

    @Test
    void testARemovalTakesAChainOfTwoDeclarationsToItsEnd() throws Exception {
        inACircleOfItsOwn("longremoval", ruled -> {
            final List<String> chain = chainOfTwoDeclarations(ruled, false);
            chain.add(turn(ruled, "k0", chain.getLast()));

            final EntryResponse removed = inOwnTransaction(em -> new FeatureBean(em, settings)
                    .removeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), chain.getFirst()));

            assertEquals(chain.reversed(), idsOf(removed));
            assertEquals(List.of(), idsOf(list(ruled, EntryQuery.all())), "nothing is left without what it is about");
        });
    }

    @Test
    void testAnAddWhichWouldGoWithItsOwnPruneIsRefusedHoweverLongTheChainIs() throws Exception {
        inACircleOfItsOwn("longprune", ruled -> {
            final List<String> chain = chainOfTwoDeclarations(ruled, true);

            final EntryResponse refused = inOwnTransaction(em -> new FeatureBean(em, settings)
                    .addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("k0", chain.getLast(), "last")));

            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals(chain.reversed(), idsOf(list(ruled, EntryQuery.all())), "nothing is removed");
        });
    }

    private static <T> T after(final Consumer<EntityManager> work, final Callable<T> request) throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            return inOwnTransaction(em -> {
                work.accept(em);
                final Future<T> waiting = executor.submit(request);
                try {
                    BlockedSessions.awaitStrict(database, 1, waiting);
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
                return waiting;
            }).get(60, TimeUnit.SECONDS);
        }
    }

    private String answerUnder(final Ruled ruled, final String before, final String after, final Function<FeatureBean, EDSResponse> request) throws Exception {
        inOwnTransaction(em -> replace(em, ruled, before));
        final Outcome outcome = answerAfter(em -> replace(em, ruled, after), request);
        return outcome.code() + " " + outcome.message();
    }

    /** The add is one of member2, who writes: the owner passes every level. */
    private void assertAddIsRefused(final Ruled ruled, final Consumer<EntityManager> work, final ReturnCode code, final String message) throws Exception {
        final byte[] writer = session(MEMBER_2);
        final Outcome outcome = answerAfter(work, features -> features.addEntry(writer, ruled.circleId(), ruled.feature(), body("note", "late")));

        assertEquals(code.getCode(), outcome.code(), outcome.toString());
        assertEquals(message, outcome.message());
        assertEquals(0L, single(COUNT_ENTRIES, featureOf(ruled)), "nothing is stored");
    }

    private String addNote(final Ruled ruled, final String text) {
        return accepted(inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("note", text))))
                .getEntries().getFirst().getEntryId();
    }

    private static long featureOf(final Ruled ruled) {
        return single(FEATURE_ID, single(CIRCLE_ID, ruled.circleId()));
    }

    /** Makes the notes up to the position two hours old. */
    private static void ageNotes(final Ruled ruled, final long position) {
        update(AGE_TICKS, Utilities.newDate().minusHours(2), featureOf(ruled), 0L, position);
    }

    /** The texts of the entries, the newest first. */
    private List<String> notes(final Ruled ruled) {
        return textsOf(accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all()))));
    }

    /** The text of each entry; one whose content can't be read is told as such. */
    private static List<String> textsOf(final EntryResponse response) {
        return response.getEntries().stream().map(AbstractFeatureRaceTest::textOf).toList();
    }

    private static String textOf(final Entry entry) {
        return (entry.getContent() != null) ? new String(Base64.getDecoder().decode(entry.getContent()), StandardCharsets.UTF_8) : "(no content)";
    }

    // =========================================================================
    // Entries are read with their content as both are at one moment: a write which
    // is committed just before the statement which reads the content is seen wholly,
    // one which is committed just after it isn't seen at all.
    // =========================================================================

    private enum Moment { BEFORE, AFTER }

    @ParameterizedTest
    @EnumSource(Moment.class)
    void testAnEntryReplacedWhileAPageIsReadIsOnThePageWholly(final Moment moment) throws Exception {
        inACircleOfItsOwn("replacedbeside", ruled -> {
            declare(ruled, SPOT, NOTE);
            put(ruled, "old");
            turn(ruled, "note", null);

            final EntryResponse page = readBeside(moment, () -> put(ruled, "new"), features -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all().kind("spot")));

            assertEquals(List.of((moment == Moment.BEFORE) ? "3 new new changed" : "1 old old"), shown(page));
        });
    }

    @ParameterizedTest
    @EnumSource(Moment.class)
    void testAnEntryChangedWhileItIsReadIsGivenWholly(final Moment moment) throws Exception {
        inACircleOfItsOwn("changedbeside", ruled -> {
            declare(ruled, SPOT, NOTE);
            final String spot = put(ruled, "old");
            turn(ruled, "note", null);
            final boolean before = moment == Moment.BEFORE;

            final EntryResponse page = readBeside(moment, () -> change(ruled, spot, "new"), features -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all()));
            assertEquals(List.of("2 note", before ? "1 new new changed" : "1 old old"), shown(page).stream().map(text -> text.startsWith("2 ") ? "2 note" : text).toList());

            final EntryResponse one = readBeside(moment, () -> change(ruled, spot, "newer"), features -> features.entry(ruled.owner(), ruled.circleId(), ruled.feature(), spot));
            assertEquals(List.of(before ? "1 newer newer changed" : "1 new new changed"), shown(one));
        });
    }

    @ParameterizedTest
    @EnumSource(Moment.class)
    void testAnEntryRemovedWhileItIsReadIsGivenWithItsContentOrNotFound(final Moment moment) throws Exception {
        inACircleOfItsOwn("removedbeside", ruled -> {
            declare(ruled, SPOT);
            final String spot = put(ruled, "old");

            final EntryResponse one = readBeside(moment, () -> remove(ruled, spot), features -> features.entry(ruled.owner(), ruled.circleId(), ruled.feature(), spot));

            if (moment == Moment.BEFORE) {
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), one.getReturnCode(), "the entry is given: " + shown(one));
            } else {
                assertEquals(List.of("1 old old"), shown(accepted(one)));
            }
        });
    }

    /** What a rotation of the Circle Secret does between two statements of a read: it begins and moves the entries, or moves them and ends. */
    private enum Turn { BEGINS, ENDS }

    /** The three ways to read entries. */
    private enum Read { PAGE, WITHOUT_CONTENT, ENTRY }

    @ParameterizedTest
    @CsvSource({
            "BEGINS, PAGE, BEFORE", "BEGINS, WITHOUT_CONTENT, BEFORE", "BEGINS, ENTRY, BEFORE", "BEGINS, PAGE, AFTER", "BEGINS, WITHOUT_CONTENT, AFTER", "BEGINS, ENTRY, AFTER",
            "ENDS, PAGE, BEFORE", "ENDS, WITHOUT_CONTENT, BEFORE", "ENDS, ENTRY, BEFORE", "ENDS, PAGE, AFTER", "ENDS, WITHOUT_CONTENT, AFTER", "ENDS, ENTRY, AFTER"})
    void testAnEntryIsReadWhateverARotationDoesMeanwhile(final Turn turn, final Read read, final Moment moment) throws Exception {
        inACircleOfItsOwn("rotatedbeside", ruled -> {
            declare(ruled, NOTE);
            final String note = turn(ruled, "note", null);
            final long failures = RowSealAlarm.failures();

            final EntryResponse response = rotated(ruled.circleId(), handoff -> {
                final RotationManager.Rotation begun = (turn == Turn.ENDS) ? begin(handoff) : null;
                return readBeside("eds_entries", moment, () -> {
                    if (begun == null) {
                        move(begin(handoff));
                    } else {
                        move(begun);
                        assertEquals(RotationManager.Outcome.DONE, inOwnTransaction(em -> new RotationManager(settings, em, null).end(begun)));
                    }
                }, features -> switch (read) {
                    case PAGE -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all());
                    case WITHOUT_CONTENT -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all().content(false));
                    case ENTRY -> features.entry(ruled.owner(), ruled.circleId(), ruled.feature(), note);
                });
            });

            assertEquals(List.of((read == Read.WITHOUT_CONTENT) ? "(no content)" : "note"), textsOf(accepted(response)));
            assertEquals(MEMBER_1_ID, response.getEntries().getFirst().getMemberId(), "the author");
            assertEquals(failures, RowSealAlarm.failures(), "the alarms for a sound row");
        });
    }

    /**
     * A rotation begins and has moved the contents, but no author yet, and the Member who reads is removed from the Circle: the
     * Trustee row is looked for again for the content, and the Member is refused, as one who comes afterwards is.
     */
    @ParameterizedTest
    @EnumSource(value = Read.class, names = { "PAGE", "ENTRY" })
    void testAMemberRemovedWhileOnlyTheContentsAreMovedIsRefused(final Read read) throws Exception {
        inACircleOfItsOwn("removedreader", ruled -> {
            declare(ruled, NOTE);
            final String note = turn(ruled, "note", null);
            addWriter(ruled.circleId(), MEMBER_2_ID);
            final byte[] reader = session(MEMBER_2);

            final EntryResponse response = rotated(ruled.circleId(), handoff -> readBeside("eds_entries", Moment.BEFORE, () -> {
                moveContents(begin(handoff));
                removeTrustee(ruled.circleId(), MEMBER_2_ID);
            }, features -> (read == Read.PAGE)
                    ? features.entries(reader, ruled.circleId(), ruled.feature(), EntryQuery.all())
                    : features.entry(reader, ruled.circleId(), ruled.feature(), note)));

            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
            assertEquals(AbstractManager.NO_LONGER_PERMITTED, response.getReturnMessage());
        });
    }

    /** The Trustee row is read again once in a request, however many entries of a page open with none of its secrets. */
    @Test
    void testAPageWithSeveralDamagedAuthorsReadsTheTrusteeAgainOnlyOnce() throws Exception {
        inACircleOfItsOwn("damagedauthors", ruled -> {
            declare(ruled, NOTE);
            final List<String> notes = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                notes.add(turn(ruled, "note", null));
            }
            final long sound = readsOfTheTrustee(ruled);
            inOwnTransaction(em -> {
                notes.forEach(note -> entity(em, note).setAuthor(new byte[48]));
                return null;
            });

            assertEquals(sound + 1, readsOfTheTrustee(ruled), "the reads of the Trustee for a page of five damaged authors");
        });
    }

    private long readsOfTheTrustee(final Ruled ruled) {
        return statementsOf(ruled, 5).stream().filter(sql -> sql.contains("from eds_trustees")).count();
    }

    private RotationManager.Rotation begin(final CircleRotations.Handoff handoff) {
        return inOwnTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
    }

    /** Moves the content and the authors of all entries to the new secret, as the job does. */
    private void move(final RotationManager.Rotation rotation) {
        moveContents(rotation);
        final long last = inOwnTransaction(em -> new RotationManager(settings, em, null).resealEntries(rotation, 0, 100));
        assertTrue(last > 0, "the entries were sealed anew");
    }

    /** Moves the content of all entries alone, as the job does first. */
    private void moveContents(final RotationManager.Rotation rotation) {
        for (final long content : inOwnTransaction(em -> new RotationManager(settings, em, null).next(rotation, 100))) {
            final Boolean moved = inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, content));
            assertEquals(Boolean.TRUE, moved);
        }
    }

    @Test
    void testAnEntryReplacedBetweenTwoPagesLeavesEveryOtherEntryGivenOnce() throws Exception {
        inACircleOfItsOwn("pagesbeside", ruled -> {
            declare(ruled, SPOT, NOTE);
            put(ruled, "old");
            final List<String> notes = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                notes.add(turn(ruled, "note", null));
            }
            final EntryQuery pages = EntryQuery.all().oldestFirst(true).limit(2);

            final EntryResponse first = list(ruled, pages);
            final String spot = put(ruled, "new");
            final EntryResponse second = list(ruled, pages.after(first.getEntries().getLast().getPosition()));
            final EntryResponse third = list(ruled, pages.after(second.getEntries().getLast().getPosition()));

            final List<String> given = new ArrayList<>(idsOf(first));
            given.addAll(idsOf(second));
            given.addAll(idsOf(third));
            assertEquals(List.of(spot, notes.getFirst(), notes.get(1), notes.get(2), notes.getLast(), spot), given);
            assertEquals("1 old old", shown(first).getFirst());
            assertEquals("6 new new changed", shown(third).getLast());
        });
    }

    @Test
    void testAPageIsReadByOneStatementWithItsContentHoweverManyEntriesItHas() throws Exception {
        inACircleOfItsOwn("statements", ruled -> {
            declare(ruled, NOTE);
            turn(ruled, "note", null);
            turn(ruled, "note", null);
            final List<String> few = statementsOf(ruled, 2);
            for (int i = 0; i < 7; i++) {
                turn(ruled, "note", null);
            }
            final List<String> many = statementsOf(ruled, 9);

            assertEquals(few.size(), many.size(), "the statements of a page of 2 and of 9 entries");
            final List<String> content = many.stream().filter(sql -> sql.contains(PARTS)).toList();
            assertEquals(1, content.size(), "the statements which read content: " + content);
            assertEquals(content, many.stream().filter(sql -> sql.contains("eds_entries")).toList(), "the statement which reads the content also chooses and reads the entries");
            // The order in which the entries were chosen isn't kept by the joins after it, though a small table looks as if it were.
            final String statement = content.getFirst();
            assertTrue(statement.lastIndexOf("order by") > statement.lastIndexOf(" join "), "the page as a whole is ordered: " + statement);
        });
    }

    private List<String> statementsOf(final Ruled ruled, final int size) {
        final List<String> statements = new ArrayList<>();
        final EntryResponse page = readBy(sql -> {
            statements.add(sql.toLowerCase(Locale.ROOT));
            return sql;
        }, features -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all()));
        assertEquals(size, idsOf(accepted(page)).size());

        return statements;
    }

    /** What is read of an entry which is about another: the page, the page without the content, or the entry by itself. */
    private enum Reading { PAGE, BARE_PAGE, ENTRY }

    @ParameterizedTest
    @EnumSource(Reading.class)
    void testAnEntryIsReadWithWhatItIsAboutThoughBothAreRemovedMeanwhile(final Reading reading) throws Exception {
        inACircleOfItsOwn("readabout", ruled -> {
            declare(ruled, NOTE, "'reply': {" + PLAIN + ", 'about': 'note'}");
            final String note = turn(ruled, "note", null);
            final String reply = turn(ruled, "reply", note);

            final EntryResponse read = readBeside("eds_entries", Moment.AFTER, () -> remove(ruled, note), features -> switch (reading) {
                case PAGE -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all());
                case BARE_PAGE -> features.entries(ruled.owner(), ruled.circleId(), ruled.feature(), EntryQuery.all().content(false));
                case ENTRY -> features.entry(ruled.owner(), ruled.circleId(), ruled.feature(), reply);
            });

            assertEquals(List.of(), idsOf(list(ruled, EntryQuery.all())), "both are removed");
            assertEquals((reading == Reading.ENTRY) ? List.of(reply) : List.of(reply, note), idsOf(read));
            assertEquals(note, read.getEntries().getFirst().getAbout());
            assertEquals((reading == Reading.BARE_PAGE) ? "(no content)" : "reply", textOf(read.getEntries().getFirst()));
        });
    }

    /**
     * The answer of a read beside a write, which is committed just before the statement of the read which names the parts of the
     * content, or just after it: before the next statement of the read, or after the read if there is none.
     */
    private EntryResponse readBeside(final Moment moment, final Runnable write, final Function<FeatureBean, EntryResponse> read) {
        return readBeside(PARTS, moment, write, read);
    }

    private EntryResponse readBeside(final String table, final Moment moment, final Runnable write, final Function<FeatureBean, EntryResponse> read) {
        final AtomicBoolean sent = new AtomicBoolean();
        final AtomicInteger written = new AtomicInteger();
        final EntryResponse response = readBy(sql -> {
            final boolean content = sql.toLowerCase(Locale.ROOT).contains(table);
            if (((moment == Moment.BEFORE) ? content : sent.get()) && written.compareAndSet(0, 1)) {
                write.run();
            }
            sent.compareAndSet(false, content);
            return sql;
        }, read);
        assertTrue(sent.get(), "the read asked for " + table);
        if ((moment == Moment.AFTER) && written.compareAndSet(0, 1)) {
            write.run();
        }
        assertEquals(1, written.get(), "the write beside the read was made");

        return response;
    }

    /** The answer of a read, whose statements the given one sees before they are sent. */
    private EntryResponse readBy(final UnaryOperator<String> statements, final Function<FeatureBean, EntryResponse> read) {
        try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector(statements).openSession()) {
            session.getTransaction().begin();
            try {
                return read.apply(new FeatureBean(session, settings));
            } finally {
                session.getTransaction().rollback();
            }
        }
    }

    /** The position, the name and the content of each entry, and whether it was changed. */
    private static List<String> shown(final EntryResponse response) {
        return response.getEntries().stream().map(entry -> entry.getPosition() + " " + entry.getName() + ' '
                + textOf(entry)
                + ((entry.getChanged() != null) ? " changed" : "")).toList();
    }

    private EntryResponse list(final Ruled ruled, final EntryQuery query) {
        return accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entries(ruled.owner(), ruled.circleId(), ruled.feature(), query)));
    }

    /** The one spot of its Member, with the text as its name and its content. */
    private String put(final Ruled ruled, final String text) {
        final EntryRequest spot = body("spot", text);
        spot.setName(text);
        return idsOf(accepted(inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), spot)))).getFirst();
    }

    private void change(final Ruled ruled, final String entryId, final String text) {
        final EntryRequest changed = body(null, text);
        changed.setName(text);
        accepted(inOwnTransaction(em -> new FeatureBean(em, settings).changeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), entryId, changed)));
    }

    private void remove(final Ruled ruled, final String entryId) {
        accepted(inOwnTransaction(em -> new FeatureBean(em, settings).removeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), entryId)));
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
        final List<Integer> expected = List.of(ReturnCode.SUCCESS.getCode(), ReturnCode.AUTHORIZATION_WARNING.getCode(),
                ReturnCode.IDENTIFICATION_WARNING.getCode(), ReturnCode.SERVICE_BUSY.getCode());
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
    // Cycles: no declaration has one, the entries stored under two could
    // =========================================================================

    @Test
    void testAnEntryIsNotMovedUnderOneWhichIsAboutIt() throws Exception {
        inACircleOfItsOwn("turnsrefused", ruled -> {
            declare(ruled, "'plan': {" + PLAIN + "}", "'step': {" + PLAIN + ", 'about': 'plan'}");
            final String plan = turn(ruled, "plan", null);
            final String step = turn(ruled, "step", plan);
            declare(ruled, PLAN_MOVES, "'step': {" + PLAIN + "}");

            final EntryResponse refused = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body("plan", step, "moved")));

            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals("The entry would be about itself, through what it is about.", refused.getReturnMessage());
            final Entry after = accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entry(ruled.owner(), ruled.circleId(), ruled.feature(), plan))).getEntries().getFirst();
            assertNull(after.getAbout());
            assertEquals(1L, after.getPosition());
            assertEquals(List.of("step", "plan"), notes(ruled));
        });
    }

    @Test
    void testAnEntryOfAnOldCycleIsOpenedAndMovedOutOfIt() throws Exception {
        inACircleOfItsOwn("turnsopened", ruled -> {
            final OldCycle cycle = oldCycle(ruled);
            accepted(close(ruled, cycle.plan(), true));

            final EntryResponse opened = close(ruled, cycle.plan(), false);
            assertTrue(opened.isOk(), opened.getReturnMessage());
            final String other = turn(ruled, "step", null);
            assertEquals(cycle.plan(), turn(ruled, "plan", other));

            final Entry moved = accepted(inOwnTransaction(em -> new FeatureBean(em, settings).entry(ruled.owner(), ruled.circleId(), ruled.feature(), cycle.plan()))).getEntries().getFirst();
            assertEquals(other, moved.getAbout());
        });
    }

    @Test
    void testAnEntryAboutAClosedOneOfAnOldCycleIsNotOpened() throws Exception {
        inACircleOfItsOwn("turnsclosed", ruled -> {
            final OldCycle cycle = oldCycle(ruled);
            accepted(close(ruled, cycle.beside(), true));
            accepted(close(ruled, cycle.plan(), true));

            for (final EntryResponse refused : List.of(close(ruled, cycle.beside(), false), close(ruled, cycle.step(), true))) {
                assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
                assertEquals("The entry is about a closed one.", refused.getReturnMessage());
            }
        });
    }

    @Test
    void testAnOldCycleIsRemovedWithWhatIsAboutIt() throws Exception {
        inACircleOfItsOwn("turnsremoved", ruled -> {
            final OldCycle cycle = oldCycle(ruled);
            final long circle = single(CIRCLE_ID, ruled.circleId());

            final EntryResponse removed = inOwnTransaction(em -> new FeatureBean(em, settings).removeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), cycle.plan()));

            assertTrue(removed.isOk(), removed.getReturnMessage());
            final List<String> told = removed.getEntries().stream().map(Entry::getEntryId).toList();
            assertEquals(3, told.size());
            assertEquals(Set.of(cycle.plan(), cycle.step(), cycle.beside()), Set.copyOf(told));
            assertTrue(told.indexOf(cycle.beside()) < told.indexOf(cycle.plan()), "what is about an entry is told before it");
            assertEquals(0L, single(COUNT_ENTRIES, featureOf(ruled)));
            assertEquals(sumOfParts(circle), storedBytes(circle), "the stored bytes are the bytes of the parts which are left");
        });
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** A Circle with the feature of the leavers on, where member2 (who writes) has the given number of pins, and member1 one. */
    private record Leaver(String circleId, long circle, long feature) {
    }

    private Leaver leaverIn(final int pins) {
        final String circleId = circleOf(MEMBER_1, "leaver " + String.format("%08x", UUID.randomUUID().getMostSignificantBits() & 0xffffffffL));
        addWriter(circleId, MEMBER_2_ID);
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

    private void addWriter(final String circleId, final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(TrustLevel.WRITE);
        final EDSResponse added = inOwnTransaction(em -> prepareManagementBean(em, settings).processTrustee(request));
        assertTrue(added.isOk(), added.getReturnMessage());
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
        return rotated(circleId, this::begin);
    }

    /** What a test does with the secrets of a rotation which was asked for, and which it begins. */
    @FunctionalInterface
    private interface RotationTest<T, E extends Exception> {
        T run(CircleRotations.Handoff handoff) throws E;
    }

    private <T, E extends Exception> T rotated(final String circleId, final RotationTest<T, E> test) throws E {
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
            return test.run(handoff);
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

    /** What a test does in the Circle it was given. */
    @FunctionalInterface
    private interface CircleTest {
        void run(Ruled ruled) throws Exception;
    }

    /** The test has a Circle and a feature of its own, which go again whatever it found. */
    private void inACircleOfItsOwn(final String feature, final CircleTest test) throws Exception {
        final Ruled ruled = new Ruled(circleOf(MEMBER_1, "circle of " + feature), feature, session(MEMBER_1));
        try {
            test.run(ruled);
        } finally {
            removeAll(ruled.circleId(), feature);
        }
    }

    private void declare(final Ruled ruled, final String... kinds) {
        inOwnTransaction(em -> declareIn(em, ruled, kinds));
    }

    /** Replaces the kinds, and takes the lock of the Circle, as the switch does, until the commit. */
    private EDSResponse declareIn(final EntityManager em, final Ruled ruled, final String... kinds) {
        replaceDeclaration(em, ruled, ("{'feature': '" + ruled.feature() + "', 'version': 1, 'kinds': {" + String.join(", ", kinds) + "}}").replace('\'', '"'));
        return switchOn(em, ruled);
    }

    private static String kept(final String kind, final String keep) {
        return "'" + kind + "': {" + PLAIN + ", 'keep': '" + keep + "'}";
    }

    /** A plan and a step which are about each other, as an older stone let them become, and a note about the plan. */
    private record OldCycle(String plan, String step, String beside) {
    }

    /** The link which closes the cycle is written past the rules, with a right seal. */
    private OldCycle oldCycle(final Ruled ruled) {
        declare(ruled, PLAN_MOVES, "'step': {" + PLAIN + "}", "'note': {" + PLAIN + ", 'about': 'plan'}");
        final String step = turn(ruled, "step", null);
        final String plan = turn(ruled, "plan", step);
        final String beside = turn(ruled, "note", plan);
        inOwnTransaction(em -> {
            entity(em, step).setAboutId(entity(em, plan).getId());
            return null;
        });

        return new OldCycle(plan, step, beside);
    }

    private static EntryEntity entity(final EntityManager em, final String entryId) {
        return em.createQuery("select e from EntryEntity e where e.metadata.externalId = :id", EntryEntity.class)
                .setParameter("id", entryId).getSingleResult();
    }

    private String turn(final Ruled ruled, final String kind, final String about) {
        return accepted(inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(ruled.owner(), ruled.circleId(), ruled.feature(), body(kind, about, kind))))
                .getEntries().getFirst().getEntryId();
    }

    private EntryResponse close(final Ruled ruled, final String entryId, final boolean closed) {
        return inOwnTransaction(em -> new FeatureBean(em, settings).closeEntry(ruled.owner(), ruled.circleId(), ruled.feature(), entryId, closed));
    }

    private static EntryRequest body(final String kind, final String about, final String text) {
        final EntryRequest body = body(kind, text);
        body.setAbout(about);

        return body;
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
        removeAll(circleId, ALBUM);
    }

    private void removeAll(final String circleId, final String feature) {
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final byte[] owner = session(MEMBER_1);
        try {
            inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).removeCircleFeature(owner, circleId, feature));
        } finally {
            try {
                inOwnTransaction(em -> new FeatureBean(em, settings, null, albumLimit).deleteFeature(admin, feature));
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
