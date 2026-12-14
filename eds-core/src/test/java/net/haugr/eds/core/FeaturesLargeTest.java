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

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.features.FeatureEvent;
import net.haugr.eds.core.managers.FeatureManager;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.Test;

/**
 * <p>Features with many entries: the removal of a feature
 * and a prune which a rule change makes need a number of statements which does not
 * grow with the entries, and what a listing, a count and the read of one entry
 * show is the same set. H2 can't show the 60 seconds of a transaction, so the
 * statements, the checks of the entities for changes and the entities loaded
 * stand for them; {@link AbstractFeatureRaceTest} runs the same on a database
 * which commits.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FeaturesLargeTest extends DatabaseSetup {

    private static final String BULK = "bulk";
    private static final int SMALL = 50;
    private static final int LARGE = 500;
    /** More than one group of 500 entries is pruned at once. */
    private static final int PRUNED_FROM = 600;
    private static final String DECLARATION = """
            {"feature": "bulk", "version": %d, "kinds": {
              "chat":  {"add": "WRITE", "size": 100, "keep": "%s"},
              "reply": {"add": "WRITE", "about": "chat", "size": 100},
              "tick":  {"add": "WRITE", "keep": "age:3600", "size": 50}
            }}""";

    /** What a request cost: prepared statements, checks of entities for changes, entities loaded. */
    private record Cost(long statements, long dirtyChecks, long loads) {
    }

    // =========================================================================
    // The removal of a feature
    // =========================================================================

    @Test
    void testRemovingAFeatureTakesAFixedNumberOfStatementsWhateverItsEntries() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        final byte[] admin = session(MEMBER_1);
        final long before = storedBytes();
        offer(features, 1, "all");

        final Cost small = removalOf(features, admin, SMALL);
        final Cost large = removalOf(features, admin, LARGE);

        assertEquals(before, storedBytes(), "the stored bytes of the Circle after the entries are removed");
        assertEquals(small.statements(), large.statements(), "the statements of a removal of " + SMALL + " and of " + LARGE + " entries: " + small + " and " + large);
        // Measured on H2 for 3,000 entries (a size of an earlier run): 25 statements, 280 checks for changes, 14 entities loaded; before the change
        // 27,028, 135,597,288 and 6,017. The bounds leave room for a statement more, and are still far below the old numbers.
        assertTrue(large.statements() <= 40, "the statements of a removal: " + large);
        assertTrue(large.dirtyChecks() <= 400, "the checks for changes of a removal: " + large);
        assertTrue(large.loads() <= 20, "the entities a removal loads: " + large);
    }

    private Cost removalOf(final FeatureBean features, final byte[] admin, final int entries) {
        assertTrue(features.setCircleFeature(admin, CIRCLE_1_ID, BULK, FeatureState.ON).isOk());
        fill(features, "chat", entries);
        // Replies to some chats, one of them to a chat which was removed from the list of the kinds is not needed: all go.
        final String about = features.entries(admin, CIRCLE_1_ID, BULK, EntryQuery.all().limit(1)).getEntries().getFirst().getEntryId();
        assertTrue(add(features, "reply", about, "a reply").isOk());
        final long expectedBytes = storedBytes();
        assertTrue(expectedBytes > 0);
        entityManager.flush();
        entityManager.clear();

        final String[] answer = new String[1];
        final Cost cost = measured(() -> answer[0] = features.removeCircleFeature(admin, CIRCLE_1_ID, BULK).getReturnMessage());

        assertEquals("The feature 'bulk' was removed from the Circle 'circle1', with " + (entries + 1) + " entries.", answer[0]);
        assertEquals(0, rows("SELECT COUNT(*) FROM eds_entries"));
        assertEquals(0, rows("SELECT COUNT(*) FROM eds_metadata WHERE name = '.bulk'"));
        assertEquals(0, rows("SELECT COUNT(*) FROM eds_data WHERE metadata_id NOT IN (SELECT id FROM eds_metadata)"));
        assertEquals(rows("SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data d JOIN eds_data_parts p ON p.data_id = d.id WHERE d.metadata_id IN (SELECT id FROM eds_metadata WHERE circle_id = 1)"),
                storedBytes(), "the stored bytes are the bytes of the parts which are left");

        return cost;
    }

    // =========================================================================
    // The prune after a change of a rule
    // =========================================================================

    @Test
    void testARuleChangePrunesInAFixedNumberOfStatementsAndTellsAboutEachEntry() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        offer(features, 1, "all");
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BULK, FeatureState.ON).isOk());
        fill(features, "chat", PRUNED_FROM);
        final String about = features.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all().limit(1)).getEntries().getFirst().getEntryId();
        assertTrue(add(features, "reply", about, "about the newest").isOk());
        // The rule keeps the newest 100: the reply is about an entry which is kept.
        offer(features, 2, "count:100");
        entityManager.flush();
        entityManager.clear();

        final FeatureManager adding = new FeatureManager(settings, entityManager);
        adding.limitWrites(WriteLimit.permissive(null));
        final byte[] token = session(MEMBER_2);
        final EntryResponse[] added = new EntryResponse[1];
        final Cost cost = measured(() -> added[0] = adding.addEntry(token, CIRCLE_1_ID, BULK, body("chat", null, "one more")));

        assertTrue(added[0].isOk(), added[0].getReturnMessage());
        // Measured on H2 for 2,901 entries pruned (an earlier run): 85 statements, 364,739 checks for changes, 5,820 entities loaded; before the change
        // 31,942, 143,921,792 and 5,820. The statements grow in steps of 500 entries; the bounds are far below the old numbers.
        assertTrue(cost.statements() <= 150, "the statements of a prune of " + (PRUNED_FROM + 1 - 100) + " entries: " + cost);
        assertTrue(cost.dirtyChecks() <= 500_000, "the checks for changes of a prune: " + cost);
        final List<FeatureEvent> removed = adding.events().stream().filter(event -> event.change() == FeatureEvent.Change.REMOVED).toList();
        assertEquals(PRUNED_FROM + 1 - 100, removed.size(), "the entries told about as removed");
        assertEquals(removed.size(), removed.stream().map(event -> event.entry().getEntryId()).distinct().count());
        assertEquals(100, rows("SELECT COUNT(*) FROM eds_entries WHERE kind = 'chat'"));
        assertEquals(rows("SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data d JOIN eds_data_parts p ON p.data_id = d.id WHERE d.metadata_id IN (SELECT id FROM eds_metadata WHERE circle_id = 1)"),
                storedBytes(), "the stored bytes are the bytes of the parts which are left");
    }

    @Test
    void testARootAndWhatIsAboutItGoOnceEach() {
        // Both kinds of the declaration are aged: the reply is a root of the prune and also what is about the chat.
        final FeatureBean features = new FeatureBean(entityManager, settings);
        final String aged = """
                {"feature": "bulk", "version": 1, "kinds": {
                  "chat":  {"add": "WRITE", "size": 100, "keep": "age:3600"},
                  "reply": {"add": "WRITE", "about": "chat", "size": 100, "keep": "age:3600"},
                  "tick":  {"add": "WRITE", "keep": "age:3600", "size": 50}
                }}""";
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BULK, aged).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BULK, FeatureState.ON).isOk());
        final String chat = add(features, "chat", null, "chat").getEntries().getFirst().getEntryId();
        assertTrue(add(features, "reply", chat, "reply").isOk());
        entityManager.flush();
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added)").executeUpdate();
        entityManager.clear();

        final FeatureManager listing = new FeatureManager(settings, entityManager);
        listing.limitWrites(WriteLimit.permissive(null));
        assertTrue(listing.entries(session(MEMBER_2), CIRCLE_1_ID, BULK, EntryQuery.all()).isOk());

        final List<String> told = listing.events().stream().filter(event -> event.change() == FeatureEvent.Change.REMOVED).map(event -> event.entry().getEntryId()).toList();
        assertEquals(2, told.size(), told.toString());
        assertEquals(2, new HashSet<>(told).size(), told.toString());
        // The deepest first, as a removal tells it.
        assertEquals(chat, told.getLast());
        assertEquals(0, rows("SELECT COUNT(*) FROM eds_entries"));
    }

    // =========================================================================
    // What a listing, a count and the read of an entry show
    // =========================================================================

    @Test
    void testAListACountAndAnEntryShowTheSameSetOfWhatIsNotExpired() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        final Entry expired = expiredAndFresh(features, 40, 5);

        assertEquals(5L, features.count(session(MEMBER_3), CIRCLE_1_ID, BULK, null, null).getCount());
        assertEquals(5L, features.count(session(MEMBER_3), CIRCLE_1_ID, BULK, "tick", null).getCount());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entry(session(MEMBER_3), CIRCLE_1_ID, BULK, expired.getEntryId()).getReturnCode());
        assertEquals(5, features.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all()).getEntries().size());
        // A count after a position, and a listing after it, see the same.
        final long first = features.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all().oldestFirst(true)).getEntries().getFirst().getPosition();
        assertEquals(4L, features.count(session(MEMBER_3), CIRCLE_1_ID, BULK, null, first).getCount());
        assertEquals(4, features.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all().after(first)).getEntries().size());
    }

    @Test
    void testACountAndAnEntryHideWhatIsExpiredBeforeAnyListingPrunes() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        final Entry expired = expiredAndFresh(features, 40, 5);
        entityManager.flush();

        // Nothing listed yet: the count and the read of an entry alone must agree with what a listing would show.
        assertEquals(5L, features.count(session(MEMBER_3), CIRCLE_1_ID, BULK, null, null).getCount());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entry(session(MEMBER_3), CIRCLE_1_ID, BULK, expired.getEntryId()).getReturnCode());
        assertEquals(45, rows("SELECT COUNT(*) FROM eds_entries"), "a count and a read of an entry delete nothing");
    }

    @Test
    void testAReadOnlyFeatureHidesWhatIsExpiredAndDeletesNothing() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        final Entry expired = expiredAndFresh(features, 40, 5);
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BULK, FeatureState.READONLY).isOk());

        assertEquals(5L, features.count(session(MEMBER_3), CIRCLE_1_ID, BULK, null, null).getCount());
        assertEquals(5, features.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all()).getEntries().size());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entry(session(MEMBER_3), CIRCLE_1_ID, BULK, expired.getEntryId()).getReturnCode());
        assertEquals(45, rows("SELECT COUNT(*) FROM eds_entries"), "a read-only feature is not pruned");

        // Switched on, the next listing deletes them.
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BULK, FeatureState.ON).isOk());
        assertEquals(5, features.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all()).getEntries().size());
        assertEquals(5, rows("SELECT COUNT(*) FROM eds_entries"));
    }

    @Test
    void testASwitchedOffFeatureIsHiddenAndKeepsItsExpiredEntries() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        expiredAndFresh(features, 40, 5);
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BULK, FeatureState.OFF).isOk());

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all()).getReturnCode());
        assertEquals(45, rows("SELECT COUNT(*) FROM eds_entries"));
    }

    @Test
    void testAListingWithNothingExpiredTakesNoWriteSlot() {
        // A limit with no room for a write: a listing which has nothing to prune is a read.
        final FeatureBean features = new FeatureBean(entityManager, settings);
        expiredAndFresh(features, 0, 5);
        entityManager.flush();
        entityManager.clear();
        final FeatureManager listing = new FeatureManager(settings, entityManager);
        listing.limitWrites(WriteLimit.of(null, 0, 0, System::currentTimeMillis, true));

        final EntryResponse page = listing.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all());

        assertTrue(page.isOk(), page.getReturnMessage());
        assertEquals(5, page.getEntries().size());
    }

    @Test
    void testAListingWhichCantTakeAWriteSlotStillShowsTheRightPage() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        expiredAndFresh(features, 40, 5);
        entityManager.flush();
        entityManager.clear();
        final FeatureManager listing = new FeatureManager(settings, entityManager);
        listing.limitWrites(WriteLimit.of(null, 0, 0, System::currentTimeMillis, true));

        final EntryResponse page = listing.entries(session(MEMBER_3), CIRCLE_1_ID, BULK, EntryQuery.all());

        assertTrue(page.isOk(), page.getReturnMessage());
        assertEquals(5, page.getEntries().size());
        assertEquals(45, rows("SELECT COUNT(*) FROM eds_entries"), "nothing was deleted, as no slot was had");
    }

    // =========================================================================
    // A feature which a Circle takes during its removal
    // =========================================================================

    @Test
    void testAFeatureWhichACircleTookMeanwhileIsRefusedNotFailed() {
        // The count of the Circles which have the feature says none, and then a Circle takes it before the delete is written:
        // the first write after the delete is scheduled is the one in which the row of the Circle appears.
        final FeatureBean features = new FeatureBean(entityManager, settings);
        offer(features, 1, "all");
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final Object scheduled = entityManager.createQuery("select t from FeatureEntity t where t.name = 'bulk'").getSingleResult();
        final boolean[] taken = new boolean[1];
        // The persistence context is looked at when a flush starts; the session is the entity manager's own, which the test doesn't close.
        entityManager.unwrap(org.hibernate.engine.spi.SharedSessionContractImplementor.class).getEventListenerManager().addListener(new org.hibernate.SessionEventListener() {
            @Override
            public void flushStart() {
                final var entry = entityManager.unwrap(org.hibernate.engine.spi.SessionImplementor.class).getPersistenceContext().getEntry(scheduled);
                if (!taken[0] && (entry != null) && (entry.getStatus() == org.hibernate.engine.spi.Status.DELETED)) {
                    taken[0] = true;
                    entityManager.unwrap(org.hibernate.Session.class).doWork(connection -> {
                        try (java.sql.Statement statement = connection.createStatement()) {
                            statement.executeUpdate("INSERT INTO eds_circle_features (circle_id, feature_id, folder_id) SELECT 1, f.id, "
                                    + "(SELECT MIN(id) FROM eds_metadata WHERE circle_id = 1) FROM eds_features f WHERE f.name = 'bulk'");
                        }
                    });
                }
            }
        });

        final var response = features.deleteFeature(admin, BULK);

        assertTrue(taken[0], "the Circle took the feature while the delete was written");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void offer(final FeatureBean features, final int version, final String keep) {
        final var response = features.putFeature(session(Constants.ADMIN_ACCOUNT), BULK, DECLARATION.formatted(version, keep));
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    /** The board is on in circle1 and has the given number of ticks which are two hours old, one of which is returned, and as many fresh ones. */
    private Entry expiredAndFresh(final FeatureBean features, final int expired, final int fresh) {
        offer(features, 1, "all");
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BULK, FeatureState.ON).isOk());
        Entry oldest = null;
        for (int i = 0; i < expired + fresh; i++) {
            final Entry entry = add(features, "tick", null, ((i < expired) ? "old " : "fresh ") + i).getEntries().getFirst();
            oldest = (oldest == null) ? entry : oldest;
        }
        // The first ones are two hours old; a tick is kept for one. (An add prunes, so they are aged after the adds.)
        entityManager.flush();
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added) where position <= " + expired).executeUpdate();
        entityManager.flush();
        entityManager.clear();

        return oldest;
    }

    /** Adds entries in groups, so the persistence context stays small. */
    private void fill(final FeatureBean features, final String kind, final int entries) {
        for (int i = 0; i < entries; i++) {
            final EntryResponse response = add(features, kind, null, "entry " + i + " " + "x".repeat(i % 50));
            assertTrue(response.isOk(), response.getReturnMessage());
            if (i % 100 == 99) {
                entityManager.flush();
                entityManager.clear();
            }
        }
    }

    private EntryResponse add(final FeatureBean features, final String kind, final String about, final String text) {
        return features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BULK, body(kind, about, text));
    }

    private static EntryRequest body(final String kind, final String about, final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setAbout(about);
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));

        return body;
    }

    private Cost measured(final Runnable request) {
        final org.hibernate.stat.Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        final long[] dirtyChecks = new long[1];
        entityManager.unwrap(org.hibernate.engine.spi.SharedSessionContractImplementor.class).getEventListenerManager()
                .addListener(new org.hibernate.SessionEventListener() {
                    @Override
                    public void dirtyCalculationStart() {
                        dirtyChecks[0]++;
                    }
                });
        try {
            request.run();
            entityManager.flush();
            return new Cost(statistics.getPrepareStatementCount(), dirtyChecks[0], statistics.getEntityLoadCount());
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private long storedBytes() {
        return rows("SELECT COALESCE(SUM(stored_bytes), 0) FROM eds_circle_storage WHERE circle_id = 1");
    }

    private long rows(final String statement) {
        entityManager.flush();
        return ((Number) entityManager.createNativeQuery(statement).getSingleResult()).longValue();
    }

    private final java.util.Map<String, byte[]> sessions = new java.util.HashMap<>();

    private byte[] session(final String account) {
        return sessions.computeIfAbsent(account, this::login);
    }

    private byte[] login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }
}
