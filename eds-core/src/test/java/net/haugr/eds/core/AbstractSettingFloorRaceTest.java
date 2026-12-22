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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.managers.SettingManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.RowResealer;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What happens when two requests change the passphrase floors at the same
 * moment: a floor may only be raised, so whichever order the two
 * run in, the higher value is what is stored in the end. The settings request
 * takes the manifest row of the settings (exclusive) and reads the floors
 * anew under it, so the second request sees what the first committed. The
 * removal of a stored source, the manifest step of the MasterKey replacement
 * and the start mode which seals the rows anew take the same lock before they
 * read the rows they seal.</p>
 *
 * <p>On H2 the hold of the Member row is exclusive, so two requests of the one
 * Stone Administrator are serialised there already, and these tests are
 * regression tests; on PostgreSQL that hold is shared and only the lock of the
 * settings serialises them, so the second class, which needs the PostgreSQL test
 * database, is the proof of the lock. The tests commit, so they run on a
 * database of their own.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractSettingFloorRaceTest extends DatabaseSetup {

    private static final String LENGTH_KEY = "eds.passphrase.min.length";
    private static final String BITS_KEY = "eds.passphrase.min.entropy.bits";
    private static final String RACE_KEY = "custom.manifest.race";
    private static final long GRACE_MILLIS = 2_000;
    private static final int ROUNDS = 50;

    // The database of the run: H2 in the plain build, PostgreSQL in -Pit; set by the class of the database.
    private static LockDatabase database;
    private static EntityManagerFactory own;

    /**
     * Opens the database the tests run on.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
    }

    @AfterEach
    void cleanUp() {
        removeTheRaceSetting();
        setFloors("15", "64");
    }

    /**
     * The class shares one database between its tests: the custom setting of the race tests is taken away and the
     * manifest sealed anew with the rows which are left, and the floor row is sealed explicitly, as a test which failed
     * may have left it with a wrong seal, which no write of the same value would repair.
     */
    private void removeTheRaceSetting() {
        inTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            dao.lockSettings();
            final SettingEntity race = dao.findSettingByName(RACE_KEY);
            if (race != null) {
                dao.delete(race);
            }
            SettingsSeal.renew(dao);
            final SettingEntity floor = dao.findSettingByName(LENGTH_KEY);
            floor.reseal();
            dao.save(floor);
            return RACE_KEY;
        });
    }

    /**
     * Request A raises 30 to 40 and holds its transaction; request B asks for 35 and has to wait. Once A has
     * committed, B is refused, as 35 is below what is stored now, and the row stays 40. Without the lock of the
     * settings, or without reading the row anew, B would pass its guard and write 35 over the 40. That B waits
     * proves nothing here: on PostgreSQL it also waits for the UPDATE of the row which A wrote, with or without
     * the lock; only the outcome (B refused, 40 stored) tells the two apart.
     */
    @Test
    void testBIsRefusedWhenAWasHeldAndCommittedFirst() throws Exception {
        setFloors("30", "64");

        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                final SettingResponse raised = prepareManagementBean(first, newSettings()).settings(change(LENGTH_KEY, "40"));
                assertTrue(raised.isOk(), raised.getReturnMessage());

                final Future<SettingResponse> second = executor.submit(() -> inOwnTransaction(em -> prepareManagementBean(em, newSettings()).settings(change(LENGTH_KEY, "35"))));
                BlockedSessions.await(database, 1, GRACE_MILLIS, second);
                assertFalse(second.isDone(), "The second request should wait for the first.");
                first.getTransaction().commit();

                final SettingResponse refused = second.get(60, TimeUnit.SECONDS);
                assertEquals(ReturnCode.SETTING_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
                assertEquals("The value for '" + LENGTH_KEY + "' must be at least 40: a floor of the stone is only raised, never lowered; use 40 to 128.", refused.getReturnMessage());
            } finally {
                endIfOpen(first);
            }
        }

        assertEquals("40", stored(LENGTH_KEY));
    }

    @Test
    void testNoRoundEndsBelowTheRaisedFloor() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < ROUNDS; round++) {
                setFloors("30", "64");
                final CyclicBarrier together = new CyclicBarrier(2);
                final Future<SettingResponse> high = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, newSettings()).settings(change(LENGTH_KEY, "40"))));
                final Future<SettingResponse> low = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, newSettings()).settings(change(LENGTH_KEY, "35"))));

                final SettingResponse raised = high.get(60, TimeUnit.SECONDS);
                final SettingResponse other = low.get(60, TimeUnit.SECONDS);
                assertTrue(raised.isOk(), "round " + round + ": " + raised.getReturnMessage());
                assertTrue(other.isOk() || (other.getReturnCode() == ReturnCode.SETTING_WARNING.getCode()), "round " + round + ": " + other.getReturnMessage());
                assertEquals("40", stored(LENGTH_KEY), "round " + round);
            }
        }
    }

    /** The lock itself: the second transaction waits for the first, and then reads what it committed. */
    @Test
    void testTheSettingsLockBlocksASecondTransaction() throws Exception {
        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                final CommonDao holder = new CommonDao(first);
                holder.lockSettings();
                final SettingEntity row = holder.findSettingByName(LENGTH_KEY);
                row.setSetting("44");
                holder.save(row);
                first.flush();

                final Future<String> second = executor.submit(() -> inTransaction(em -> {
                    final CommonDao waiting = new CommonDao(em);
                    waiting.lockSettings();
                    return waiting.findSettingByName(LENGTH_KEY).getSetting();
                }));
                BlockedSessions.await(database, 1, GRACE_MILLIS, second);
                assertFalse(second.isDone(), "The second transaction should wait for the lock of the settings.");
                first.getTransaction().commit();

                assertEquals("44", second.get(60, TimeUnit.SECONDS));
            } finally {
                endIfOpen(first);
            }
        }
    }

    /**
     * The settings are locked after the own Member row, never before (PLAN.md, the order of the locks): while another
     * transaction holds the settings, a request which waits for them already holds the row of its Administrator. A
     * request which locked the settings first would wait for them without the row, and take it after, in the order
     * which the writers of the Member rows rule out.
     */
    @Test
    void testTheSettingsLockIsTakenAfterTheRowOfTheAdministrator() throws Exception {
        final long administrator = inTransaction(em -> new CommonDao(em).findMemberByName(Constants.ADMIN_ACCOUNT).getId());

        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                new CommonDao(first).lockSettings();

                final Future<SettingResponse> request = executor.submit(() -> inOwnTransaction(em -> prepareManagementBean(em, newSettings()).settings(change(LENGTH_KEY, "45"))));
                BlockedSessions.await(database, 1, GRACE_MILLIS, request);
                assertFalse(request.isDone(), "The request should wait for the settings.");
                assertTrue(isHeld(administrator), "The request should hold the row of its Administrator while it waits for the settings.");
                endIfOpen(first);

                final SettingResponse done = request.get(60, TimeUnit.SECONDS);
                assertTrue(done.isOk(), done.getReturnMessage());
            } finally {
                endIfOpen(first);
            }
        }
    }

    /** Whether another transaction holds the row of the Member: a lock which is asked for is refused after a few seconds. */
    private static boolean isHeld(final long memberId) throws SQLException {
        return isHeld("SELECT id FROM eds_members WHERE id = ? FOR UPDATE", memberId);
    }

    /** Whether another transaction holds the settings row of the name. */
    private static boolean isSettingHeld(final String name) throws SQLException {
        return isHeld("SELECT id FROM eds_settings WHERE name = ? FOR UPDATE", name);
    }

    private static boolean isHeld(final String select, final Object key) throws SQLException {
        try (Connection connection = database.dataSource().getConnection()) {
            connection.setAutoCommit(false);
            database.giveUpOnLocks(connection, LockSql.GIVE_UP_AFTER_3S);
            try (PreparedStatement statement = connection.prepareStatement(select)) {
                statement.setObject(1, key);
                statement.executeQuery().close();
                return false;
            } catch (SQLException _) {
                return true;
            } finally {
                connection.rollback();
            }
        }
    }

    /** A request with a map is a write of every key in it: it takes the lock of the settings, and waits for it, also when every value is the stored one. */
    @Test
    void testARequestWithAMapTakesTheSettingsLockWhenNothingChanges() throws Exception {
        setFloors("15", "64");

        assertTheRequestWaitsForTheSettings(change(LENGTH_KEY, "15"));
    }

    /** The same for the deletion of a custom setting which is not there: no change, and the lock all the same. */
    @Test
    void testTheDeletionOfACustomSettingWhichIsNotThereTakesTheSettingsLock() throws Exception {
        assertTheRequestWaitsForTheSettings(change("custom.key.not.there", ""));
    }

    private void assertTheRequestWaitsForTheSettings(final SettingRequest request) throws Exception {
        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                new CommonDao(first).lockSettings();

                final Future<SettingResponse> waiting = executor.submit(() -> inOwnTransaction(em -> prepareManagementBean(em, newSettings()).settings(request)));
                BlockedSessions.await(database, 1, GRACE_MILLIS, waiting);
                assertFalse(waiting.isDone(), "The request should wait for the settings.");
                endIfOpen(first);

                final SettingResponse done = waiting.get(60, TimeUnit.SECONDS);
                assertTrue(done.isOk(), done.getReturnMessage());
            } finally {
                endIfOpen(first);
            }
        }
    }

    /**
     * The removal of the source of the MasterKey which a stone before EDS 2.0 kept in the settings is a write of the
     * settings, and takes their lock before it changes a row: while a change of the settings holds the lock, the
     * removal has not touched the row, so that change does not find the row gone between its read and its refresh.
     */
    @Test
    void testTheRemovalOfTheStoredSourceTakesTheSettingsLockBeforeItChangesARow() throws Exception {
        inTransaction(em -> {
            final CommonDao writer = new CommonDao(em);
            final SettingEntity old = new SettingEntity();
            old.setName(MasterKeyManager.STORED_SOURCE);
            old.setSetting("https://keys.example.com/masterkey");
            writer.save(old);
            SettingsSeal.renew(writer);
            return old.getName();
        });

        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                new CommonDao(first).lockSettings();

                final Future<String> removal = executor.submit(() -> inTransaction(em -> {
                    new MasterKeyManager(newSettings(), em).forgetStoredSource();
                    return "removed";
                }));
                BlockedSessions.await(database, 1, GRACE_MILLIS, removal);
                assertFalse(removal.isDone(), "The removal should wait for the settings.");
                assertFalse(isSettingHeld(MasterKeyManager.STORED_SOURCE), "The removal should not have touched the row while it waits for the settings.");
                endIfOpen(first);

                assertEquals("removed", removal.get(60, TimeUnit.SECONDS));
            } finally {
                endIfOpen(first);
            }
        }
        final boolean removed = inTransaction(em -> new CommonDao(em).findSettingByName(MasterKeyManager.STORED_SOURCE) == null);
        assertTrue(removed, "The row is removed once the settings are free.");
    }

    /**
     * A change of the settings adds a custom setting and seals the names anew, and is not committed yet when the manifest
     * step of the MasterKey replacement starts. The step takes the lock of the settings before it reads the rows, so it
     * waits, and then seals the names the change committed. Without the lock it reads the rows without the new name, and
     * only waits at its UPDATE of the manifest, which then writes the old names over the new: the seal of the names fails.
     * That the step waits is true with and without the lock; the seal after both tells the two apart.
     */
    @Test
    void testTheRenewOfTheManifestWaitsForTheSettingsAndSealsWhatTheHolderCommitted() throws Exception {
        final boolean renewed = assertTheWriterOfTheManifestSealsWhatTheHolderCommitted(
                em -> new MasterKeyRotationManager(newSettings(), em).renewManifest(MasterKey.getInstance().getVersion()));

        assertTrue(renewed, "The step should have written the manifest.");
    }

    /** The same for the start mode which seals the rows anew: it waits for the change of the settings, and seals what it committed. */
    @Test
    void testTheStartModeWaitsForTheSettingsAndSealsWhatTheHolderCommitted() throws Exception {
        final int tables = assertTheWriterOfTheManifestSealsWhatTheHolderCommitted(em -> RowResealer.reseal(em).size());

        assertEquals(10, tables, "One count for each table which the start mode seals anew (members, trustees, invitations, Circles, keys, features, "
                + "Circle features, metadata, entries and settings, as in RowResealer.reseal): a sealed table added later changes this number.");
    }

    /**
     * The start and the unlock by request set the memory of the stone from the rows of the settings, and read them under
     * the lock of the settings: while a change of the settings holds it, they wait, and then set what the change
     * committed. Without the lock they read the rows as they were before the change, and set those after it.
     */
    @Test
    void testTheStartAndTheUnlockWaitForTheSettingsAndSetWhatTheHolderCommitted() throws Exception {
        final Settings mine = newSettings();

        final boolean set = assertTheWriterOfTheManifestSealsWhatTheHolderCommitted(em -> new MasterKeyManager(mine, em).adoptSettings());

        assertTrue(set, "The settings hold, and are set.");
        assertEquals("1", mine.get(RACE_KEY), "The memory holds what the change committed.");
    }

    private <T> T assertTheWriterOfTheManifestSealsWhatTheHolderCommitted(final Function<EntityManager, T> writer) throws Exception {
        final T answer;
        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                final CommonDao holder = new CommonDao(first);
                holder.lockSettings();
                final SettingEntity added = new SettingEntity();
                added.setName(RACE_KEY);
                added.setSetting("1");
                holder.save(added);
                SettingsSeal.renew(holder);
                first.flush();

                final Future<T> step = executor.submit(() -> inTransaction(writer));
                BlockedSessions.awaitStrict(database, 1, step);
                first.getTransaction().commit();

                answer = step.get(60, TimeUnit.SECONDS);
            } finally {
                endIfOpen(first);
            }
        }
        final boolean holds = inTransaction(em -> SettingsSeal.holds(new CommonDao(em).findAllAscending(SettingEntity.class, "id")));
        assertTrue(holds, "The names which the change sealed should be in the manifest of the writer which waited for it.");

        return answer;
    }

    /**
     * The start mode takes the lock of the settings before it writes a settings row: a holder of the lock, which has
     * not written a settings row yet, then changes one without waiting for the start mode. The row of the floor has a
     * wrong seal, so the start mode really writes it. Without the lock first the start mode holds that row while it waits
     * for the manifest, and the holder waits for the row: a deadlock, which PostgreSQL ends after about a second and H2
     * at the lock timeout of 20 seconds, so this test takes that long only when it fails.
     */
    @Test
    void testTheStartModeWritesNoSettingsRowBeforeItHasTheLock() throws Exception {
        inTransaction(em -> em.createNativeQuery("UPDATE eds_settings SET row_mac = 'x' WHERE name = ?").setParameter(1, LENGTH_KEY).executeUpdate());

        PersistenceException holderFailure = null;
        ExecutionException startFailure = null;
        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                new CommonDao(first).lockSettings();

                final Future<Integer> start = executor.submit(() -> inTransaction(em -> RowResealer.reseal(em).size()));
                BlockedSessions.awaitStrict(database, 1, start);
                try {
                    final CommonDao holder = new CommonDao(first);
                    final SettingEntity floor = holder.findSettingByName(LENGTH_KEY);
                    floor.setSetting("40");
                    holder.save(floor);
                    first.flush();
                    first.getTransaction().commit();
                } catch (PersistenceException e) {
                    holderFailure = e;
                }
                endIfOpen(first);
                try {
                    start.get(60, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    startFailure = e;
                }
            } finally {
                endIfOpen(first);
            }
        }

        if ((holderFailure != null) || (startFailure != null)) {
            fail("The start mode and the change of the settings should not deadlock: change=" + holderFailure + ", start mode=" + startFailure);
        }
        final boolean holds = inTransaction(em -> SettingsSeal.holds(new CommonDao(em).findAllAscending(SettingEntity.class, "id")));
        assertTrue(holds, "The settings should hold.");
        assertEquals("40", stored(LENGTH_KEY));
    }

    /** A request which only reads takes no lock: it is answered while another transaction holds the settings. */
    @Test
    void testAReadOnlyRequestTakesNoSettingsLock() throws Exception {
        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.getTransaction().begin();
            try {
                new CommonDao(first).lockSettings();

                final Future<SettingResponse> read = executor.submit(() -> inOwnTransaction(em -> prepareManagementBean(em, newSettings()).settings(request(Map.of()))));
                final SettingResponse shown = read.get(10, TimeUnit.SECONDS);
                assertTrue(shown.isOk(), shown.getReturnMessage());
            } finally {
                endIfOpen(first);
            }
        }
    }

    /**
     * Two requests commit in the order 36, 40, and their memory is set in the other order, as the threads of the
     * requests may run: the memory, which checks the passphrases, does not end below the stored floor.
     */
    @Test
    void testTheMemoryKeepsTheHigherFloor() {
        setFloors("30", "64");
        final Settings memory = newSettings();

        final SettingManager lower = committed(memory, Map.of(LENGTH_KEY, "36"));
        final SettingManager higher = committed(memory, Map.of(LENGTH_KEY, "40"));
        higher.applyChanges();
        lower.applyChanges();

        assertEquals(40, memory.getPassphraseMinLength());
    }

    @Test
    void testReversedCallbacksKeepTheLastTimeoutAndTheIndependentChange() throws SQLException {
        final Settings memory = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        final String original = stored(key);
        try {
            final SettingManager first = committed(memory, Map.of(key, "124", RACE_KEY, "kept"));
            final SettingManager last = committed(memory, Map.of(key, "123"));
            last.applyChanges();
            first.applyChanges();

            assertEquals("123", stored(key));
            assertEquals(123, memory.getSessionTimeout());
            assertEquals("kept", memory.get(RACE_KEY));
            final SettingResponse read = inOwnTransaction(em -> prepareManagementBean(em, memory).settings(request(Map.of())));
            assertTrue(read.isOk(), read.getReturnMessage());
            assertEquals("123", read.getSettings().get(key));
        } finally {
            committed(memory, Map.of(key, original)).applyChanges();
        }
    }

    @Test
    void testALateCallbackDoesNotRestoreADeletedSetting() {
        final Settings memory = newSettings();
        final SettingManager first = committed(memory, Map.of(RACE_KEY, "gone"));
        committed(memory, Map.of(RACE_KEY, "")).applyChanges();
        first.applyChanges();

        assertNull(memory.get(RACE_KEY));
    }

    @Test
    void testAReloadSupersedesAnEarlierCommitAwaitingItsCallback() {
        final Settings memory = newSettings();
        final SettingManager first = committed(memory, Map.of(RACE_KEY, "old"));
        committed(newSettings(), Map.of(RACE_KEY, "new")).applyChanges();
        inTransaction(em -> {
            new SettingManager(memory, em).reload();
            return memory;
        });
        first.applyChanges();

        assertEquals("new", memory.get(RACE_KEY));
    }

    /** A stone which reads the settings again takes a higher floor, and keeps its own when the stored one is lower. */
    @Test
    void testAReloadRaisesAFloorAndNeverLowersIt() {
        final Settings memory = newSettings();
        setFloors("40", "64");
        reloaded(memory);
        assertEquals(40, memory.getPassphraseMinLength());

        setFloors("30", "64");
        reloaded(memory);

        assertEquals(40, memory.getPassphraseMinLength());
    }

    /** A reload does not wait for the lock of the settings longer than the lock timeout, and leaves the memory as it is. */
    @Test
    void testAReloadGivesUpOnAHeldLockAfterTheLockTimeout() {
        final Settings memory = newSettings();
        committed(newSettings(), Map.of(RACE_KEY, "unread")).applyChanges();
        System.setProperty(LockTimeout.PROPERTY, "300");
        try (EntityManager holder = own.createEntityManager()) {
            holder.getTransaction().begin();
            new CommonDao(holder).lockSettings();

            assertThrows(RuntimeException.class, () -> reloaded(memory));

            holder.getTransaction().rollback();
        } finally {
            System.clearProperty(LockTimeout.PROPERTY);
        }
        assertNull(memory.get(RACE_KEY));

        reloaded(memory);
        assertEquals("unread", memory.get(RACE_KEY));
    }

    private static void reloaded(final Settings memory) {
        inTransaction(em -> {
            new SettingManager(memory, em).reload();
            return memory;
        });
    }

    // =========================================================================
    // Requests and rows
    // =========================================================================

    /** A request of the manager itself, in a transaction of its own, which commits; its memory is not set yet. */
    private static SettingManager committed(final Settings memory, final Map<String, String> values) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            final SettingManager manager = new SettingManager(memory, em);
            manager.limitAttempts(new AuthLimitBean(em, memory));
            assertTrue(manager.perform(request(values)).isOk());
            em.getTransaction().commit();

            return manager;
        }
    }

    private static SettingRequest change(final String key, final String value) {
        return request(Map.of(key, value));
    }

    private static SettingRequest request(final Map<String, String> values) {
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(new HashMap<>(values));

        return request;
    }

    /** Sets the floors as the stone would have sealed them, in a transaction of their own: the request refuses a lowering. */
    private static void setFloors(final String length, final String bits) {
        inTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            for (final Map.Entry<String, String> floor : Map.of(LENGTH_KEY, length, BITS_KEY, bits).entrySet()) {
                final SettingEntity row = dao.findSettingByName(floor.getKey());
                row.setSetting(floor.getValue());
                dao.save(row);
            }
            return length;
        });
    }

    private static String stored(final String name) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT setting FROM eds_settings WHERE name = ?")) {
            statement.setString(1, name);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    fail("No row for " + name);
                }
                return result.getString(1);
            }
        }
    }

    // =========================================================================
    // Transactions and waiting
    // =========================================================================

    private static <T extends EDSResponse> T atTheSameTime(final CyclicBarrier together, final Function<EntityManager, T> work) throws Exception {
        together.await(30, TimeUnit.SECONDS);

        return inOwnTransaction(work);
    }

    /** A request which fails has nothing to commit, as the stone's own transaction rolls it back. */
    private static <T extends EDSResponse> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T response = work.apply(em);
                if (response.isOk() && !em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return response;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static void endIfOpen(final EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
    }

    private static <T> T inTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                em.getTransaction().commit();
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }
}
