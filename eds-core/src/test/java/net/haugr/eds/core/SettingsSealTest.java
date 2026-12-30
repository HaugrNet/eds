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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PessimisticLockException;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.SettingManager;
import net.haugr.eds.core.model.RowResealer;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>Someone with only the database changes the settings (turns off the
 * limit of failed logins, shows every Circle to everyone), deletes one (it
 * would fall back to its default) or puts one in. The stone doesn't use
 * what it can't check: at the start it is not ready, and a stone which runs
 * keeps what it has.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SettingsSealTest extends DatabaseSetup {

    private static final String LIMIT = StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getKey();
    private static final String SHOW_ALL = StandardSetting.SHOW_CIRCLES.getKey();
    private static final String OLD_SOURCE = "https://keys.example.com/masterkey?token=s3cr3t";
    private static final String FLOOR = StandardSetting.PASSPHRASE_MIN_LENGTH.getKey();
    private static final String PUT_IN = "eds.something.new";
    private static final String ITERATIONS = StandardSetting.PBE_ITERATIONS.getKey();
    private static final String RECOVERY = StandardSetting.RECOVERY_ENABLED.getKey();
    /** What someone with only the database writes before a start: never sealed, and gone again before the key is there. */
    private static final Map<String, String> FORGED = Map.of(
            StandardSetting.PBE_ITERATIONS.getKey(), "1",
            StandardSetting.SHOW_CIRCLES.getKey(), "true",
            StandardSetting.SHOW_TRUSTEES.getKey(), "true",
            StandardSetting.RECOVERY_ENABLED.getKey(), "false",
            StandardSetting.CORS.getKey(), "https://evil.example",
            StandardSetting.SESSION_TIMEOUT.getKey(), "99999999",
            StandardSetting.SANITY_STARTUP.getKey(), "false");

    private Settings loaded() {
        final Settings mine = Settings.independent();
        mine.set(StandardSetting.IS_READY.getKey(), "true");
        new SettingManager(mine, entityManager).reload();
        return mine;
    }

    private void sql(final String statement, final Object... parameters) {
        entityManager.flush();
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, query.executeUpdate(), statement);
        entityManager.clear();
    }

    private static SettingRequest request(final Map<String, String> changes) {
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(new HashMap<>(changes));
        return request;
    }

    @Test
    void testTheTestDataHoldsItsSeals() {
        assertTrue(SettingsSeal.holds(stored()));
        assertEquals(StandardSetting.values().length + 1L, entityManager.createQuery("select count(s) from SettingEntity s", Long.class).getSingleResult());
    }

    @Test
    void testASettingWhichWasChangedIsNotUsedByARunningStone() {
        final Settings mine = loaded();
        assertEquals("0", mine.get(LIMIT));
        assertEquals("false", mine.get(SHOW_ALL));
        final long before = RowSealAlarm.failures();

        sql("UPDATE eds_settings SET setting = 'true' WHERE name = ?", SHOW_ALL);
        sql("UPDATE eds_settings SET setting = '999' WHERE name = ?", LIMIT);
        new SettingManager(mine, entityManager).reload();

        assertEquals("false", mine.get(SHOW_ALL));
        assertEquals("0", mine.get(LIMIT));
        assertEquals(before + 2, RowSealAlarm.failures(), "the two rows; the names are as they were");
    }

    @Test
    void testASettingWhichWasDeletedIsSeenByTheNames() {
        final Settings mine = loaded();
        sql("UPDATE eds_settings SET setting = '7' WHERE name = ?", LIMIT);
        sealThemAnew();
        sql("DELETE FROM eds_settings WHERE name = ?", LIMIT);
        final long before = RowSealAlarm.failures();

        // The default of the limit is none: a stone which took the missing row for the default would have none.
        mine.set(LIMIT, "7");
        new SettingManager(mine, entityManager).reload();
        assertEquals("7", mine.get(LIMIT));
        assertEquals(before + 1, RowSealAlarm.failures());
    }

    private void sealThemAnew() {
        // The rows were changed by the operator, and are sealed as he wants them: only the names remain to catch the delete.
        entityManager.clear();
        RowResealer.reseal(entityManager);
        entityManager.clear();
    }

    @Test
    void testARowWhichWasPutInIsSeenToo() {
        final Settings mine = loaded();
        sql("INSERT INTO eds_settings (name, setting) VALUES ('eds.something.new', 'x')");
        mine.set("eds.something.new", "kept out");
        new SettingManager(mine, entityManager).reload();
        assertEquals("kept out", mine.get("eds.something.new"));
        final List<SettingEntity> rows = entityManager.createQuery("select s from SettingEntity s", SettingEntity.class).getResultList();
        assertFalse(SettingsSeal.holds(rows));
        assertFalse(SettingsSeal.namesHold(rows));
    }

    @Test
    void testReloadWithoutAManifestStillRaisesTheAlarmAndKeepsMemory() {
        final Settings mine = loaded();
        mine.set(LIMIT, "7");
        sql("DELETE FROM eds_settings WHERE name = ?", SettingsSeal.MANIFEST);
        final long before = RowSealAlarm.failures();

        new SettingManager(mine, entityManager).reload();

        assertEquals(before + 1, RowSealAlarm.failures());
        assertEquals("7", mine.get(LIMIT));
    }

    @Test
    void testTheManifestCanNotBeTakenAwayOrChanged() {
        sql("UPDATE eds_settings SET setting = 'x' WHERE name = ?", SettingsSeal.MANIFEST);
        assertFalse(SettingsSeal.holds(stored()));
        sealThemAnew();
        assertTrue(SettingsSeal.holds(stored()));

        sql("DELETE FROM eds_settings WHERE name = ?", SettingsSeal.MANIFEST);
        assertFalse(SettingsSeal.holds(stored()));
    }

    @Test
    void testTheStartIsNotReadyWithSettingsWhichWereChanged() throws IOException {
        final Path file = Files.createTempFile("masterkey", ".txt");
        try {
            Files.writeString(file, TEST_MASTERKEY_SECRET, StandardCharsets.UTF_8);
            final Settings mine = Settings.independent();
            System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, "file://" + file);
            mine.set(StandardSetting.IS_READY.getKey(), "true");

            // As it was made, the stone starts.
            MasterKey.getInstance().lock();
            assertTrue(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());
            assertEquals("true", mine.get(StandardSetting.IS_READY.getKey()));

            // With a limit turned off in the database, it doesn't: not the defaults, not ready, and locked.
            sql("UPDATE eds_settings SET setting = '0' WHERE name = ?", StandardSetting.AUTH_FAILED_WINDOW_MINUTES.getKey());
            MasterKey.getInstance().lock();
            assertFalse(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());
            assertEquals("false", mine.get(StandardSetting.IS_READY.getKey()));
            assertFalse(MasterKey.getInstance().isUnlocked());
        } finally {
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
            Files.deleteIfExists(file);
            installTestMasterKey();
        }
    }

    @Test
    void testTheOperatorStartsWithTheResealModeAndTheStoneIsReady() throws IOException {
        final Path file = Files.createTempFile("masterkey", ".txt");
        try {
            Files.writeString(file, TEST_MASTERKEY_SECRET, StandardCharsets.UTF_8);
            final Settings mine = Settings.independent();
            System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, "file://" + file);
            sql("UPDATE eds_settings SET setting = '20' WHERE name = ?", StandardSetting.AUTH_FAILED_WINDOW_MINUTES.getKey());
            sql("DELETE FROM eds_settings WHERE name = ?", StandardSetting.AUTH_LOCKOUT_MINUTES.getKey());

            System.setProperty(RowResealer.PROPERTY, "true");
            MasterKey.getInstance().lock();
            assertTrue(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());
            entityManager.clear();
            assertTrue(SettingsSeal.holds(stored()));
        } finally {
            System.clearProperty(RowResealer.PROPERTY);
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
            Files.deleteIfExists(file);
            installTestMasterKey();
        }
    }

    @Test
    void testTheSettingRequestRefusesSettingsWhichWereChangedAndKeepsTheNamesWhenItChangesOne() {
        final ManagementBean bean = prepareManagementBean(loaded());
        final Map<String, String> change = Map.of(LIMIT, "5");
        final SettingResponse honest = bean.settings(request(change));
        assertTrue(honest.isOk(), honest.getReturnMessage());
        assertTrue(SettingsSeal.holds(stored()));

        // Adding a setting of a client, and deleting it through the request (an empty value), keeps the names as they are.
        final SettingResponse dark = bean.settings(request(Map.of("eds.client.theme", "dark")));
        assertTrue(dark.isOk(), dark.getReturnMessage());
        assertTrue(SettingsSeal.holds(stored()));
        final SettingResponse removed = bean.settings(request(Map.of("eds.client.theme", "")));
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertTrue(SettingsSeal.holds(stored()));

        sql("UPDATE eds_settings SET setting = '99' WHERE name = ?", StandardSetting.AUTH_LOCKOUT_MINUTES.getKey());
        final EDSResponse refused = bean.settings(request(Map.of(SHOW_ALL, "true")));
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), refused.getReturnCode());
        assertEquals(RecordIntegrityException.MESSAGE, refused.getReturnMessage());
        entityManager.clear();
        // Nothing was written on top of it.
        assertEquals("false", stored(SHOW_ALL));
    }

    @Test
    void testTheWholeSnapshotIsCheckedAgainAfterRefresh() {
        final Settings mine = loaded();
        // Keep the original rows in the persistence context until the writer refreshes them under the lock.
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_settings SET setting = '8' WHERE name = ?")
                .setParameter(1, LIMIT).executeUpdate());

        final SettingResponse response = prepareManagementBean(mine).settings(request(Map.of(SHOW_ALL, "true")));

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), response.getReturnCode());
        assertEquals("0", mine.get(LIMIT));
        assertEquals("false", mine.get(SHOW_ALL));
    }

    @Test
    void testTheManifestIsReservedAndNoSetting() {
        final ManagementBean bean = prepareManagementBean(loaded());
        final SettingResponse response = bean.settings(request(Map.of(SettingsSeal.MANIFEST, "x")));
        assertEquals(ReturnCode.SETTING_WARNING.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains("reserved"));
        assertFalse(response.getSettings() != null && response.getSettings().containsKey(SettingsSeal.MANIFEST));
        // The manifest isn't a setting of the stone either.
        assertFalse(loaded().keys().contains(SettingsSeal.MANIFEST));
    }

    @Test
    void testAnUnlockWithSettingsWhichWereChangedStaysLockedAndNotReady() {
        sql("UPDATE eds_settings SET setting = '0' WHERE name = ?", StandardSetting.AUTH_FAILED_WINDOW_MINUTES.getKey());
        MasterKey.getInstance().lock();
        final Settings mine = Settings.independent();
        mine.set(StandardSetting.IS_READY.getKey(), "true");

        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final EDSResponse response = prepareManagementBean(mine).masterKey(request);

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), response.getReturnCode());
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertEquals("false", mine.get(StandardSetting.IS_READY.getKey()));
    }

    /**
     * The database keeps no source of the MasterKey: a source which an older stone stored with a MasterKey request is
     * removed once the stone is unlocked with the Stone Administrator's passphrase, the names are sealed anew without
     * it, and it is never shown meanwhile. Fails without the change, as the row then stays, and is shown.
     */
    @Test
    void testAStoredSourceOfTheMasterKeyIsRemovedByTheUnlockAndNeverShown() {
        storeOldSource();
        final Settings mine = loaded();
        assertEquals(OLD_SOURCE, mine.get(MasterKeyManager.STORED_SOURCE));
        assertFalse(SettingManager.convert(mine).containsKey(MasterKeyManager.STORED_SOURCE));
        MasterKey.getInstance().lock();

        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final EDSResponse response = prepareManagementBean(mine).masterKey(request);

        assertTrue(response.isOk(), response.getReturnMessage());
        final List<SettingEntity> rows = stored();
        assertTrue(rows.stream().noneMatch(row -> MasterKeyManager.STORED_SOURCE.equals(row.getName())));
        assertTrue(SettingsSeal.holds(rows));
        assertFalse(mine.keys().contains(MasterKeyManager.STORED_SOURCE));
    }

    /** The start removes it too, and doesn't read it: the stone is unlocked from its own source. */
    @Test
    void testAStoredSourceOfTheMasterKeyIsRemovedAtTheStart() throws IOException {
        storeOldSource();
        final Path file = Files.createTempFile("masterkey", ".txt");
        try {
            Files.writeString(file, TEST_MASTERKEY_SECRET, StandardCharsets.UTF_8);
            final Settings mine = loaded();
            MasterKey.getInstance().lock();
            assertFalse(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey(), "the stored source is not read");

            System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, "file://" + file);
            assertTrue(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());
            final List<SettingEntity> rows = stored();
            assertTrue(rows.stream().noneMatch(row -> MasterKeyManager.STORED_SOURCE.equals(row.getName())));
            assertTrue(SettingsSeal.holds(rows));
        } finally {
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
            Files.deleteIfExists(file);
            installTestMasterKey();
        }
    }

    /**
     * Someone with only the database changes rows before a start and puts the sealed rows back before the MasterKey is
     * loaded: the check of the seals finds nothing, and the stone would run on values which nobody sealed. The start
     * sets its memory from the rows it checked. Fails without the change: the memory keeps what was read at the start.
     */
    @Test
    void testTheStartSetsTheMemoryFromTheRowsItChecked() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            final Map<String, String> sealed = startOnChangedRowsAndPutThemBack(mine, FORGED);
            final long alarms = RowSealAlarm.failures();

            assertTrue(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());

            assertEquals(alarms, RowSealAlarm.failures(), "the rows are as they were sealed, so nothing fails");
            assertTrue(MasterKey.getInstance().isUnlocked());
            assertEquals("true", mine.get(StandardSetting.IS_READY.getKey()));
            sealed.forEach((key, value) -> assertEquals(value, mine.get(key), key));
        });
    }

    /** The same for a stone which starts locked and is unlocked by the MasterKey request. Fails without the change. */
    @Test
    void testTheUnlockByRequestSetsTheMemoryFromTheRowsItChecked() {
        final Settings mine = Settings.independent();
        final Map<String, String> sealed = startOnChangedRowsAndPutThemBack(mine, FORGED);
        final long alarms = RowSealAlarm.failures();

        final EDSResponse response = new ManagementBean(entityManager, schemaManager, mine, null, null).masterKey(unlockRequest());

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(alarms, RowSealAlarm.failures());
        assertTrue(MasterKey.getInstance().isUnlocked());
        sealed.forEach((key, value) -> assertEquals(value, mine.get(key), key));
    }

    /** A retry of the start after the database came back must leave a completed unlock alone. */
    @Test
    void testAStartAfterAnUnlockKeepsTheSettingsTheRequestChecked() {
        final Settings mine = Settings.independent();
        MasterKey.getInstance().lock();
        assertTrue(new ManagementBean(entityManager, mine).masterKey(unlockRequest()).isOk());
        assertFalse(mine.hasShowAllCircles());
        sql("UPDATE eds_settings SET setting = 'true' WHERE name = ?", SHOW_ALL);

        assertEquals(SchemaManager.Outcome.READY, new StartupBean(entityManager, prepareSanitizerBean(mine), mine).startup());

        assertFalse(mine.hasShowAllCircles());
    }

    /** A reseal with the key already installed must keep the previous settings if its transaction fails. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testAResealPublishesOnlyWhenItCommits(final boolean commit) throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            final FakeTransactionRegistry registry = new FakeTransactionRegistry();
            final ManagementBean bean = new ManagementBean(entityManager, mine, registry);
            MasterKey.getInstance().lock();
            assertTrue(bean.masterKey(unlockRequest()).isOk());
            assertFalse(mine.hasShowAllCircles());
            sql("UPDATE eds_settings SET setting = 'true' WHERE name = ?", SHOW_ALL);

            System.setProperty(RowResealer.PROPERTY, "true");
            registry.begin();
            try {
                assertTrue(bean.loadMasterKey());
                assertFalse(mine.hasShowAllCircles());
                assertFalse(mine.isReady());
            } finally {
                System.clearProperty(RowResealer.PROPERTY);
                if (commit) {
                    registry.commit();
                } else {
                    registry.rollback();
                }
            }

            assertEquals(commit, mine.hasShowAllCircles());
            assertTrue(mine.isReady());
            assertTrue(MasterKey.getInstance().isUnlocked());
        });
    }

    @Test
    void testTheSameSourceAtStartupKeepsTheNextKeyOfAnUnlock() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            final ManagementBean bean = new ManagementBean(entityManager, mine);
            final MasterKeyRequest request = unlockRequest();
            request.setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
            MasterKey.getInstance().lock();
            assertTrue(bean.masterKey(request).isOk());
            assertTrue(MasterKey.getInstance().hasNextSecret());

            bean.loadMasterKey();

            assertTrue(MasterKey.getInstance().hasNextSecret());
        });
    }

    @Test
    void testAStartReadsTheVersionsAgainAfterInstallingItsKeyAndLocksOnFailure() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            final MasterKey key = MasterKey.getInstance();
            key.lock();
            // The first query precedes the install. Fail the read of the other versions which follows it.
            final EntityManager failing = (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(),
                    new Class<?>[] { EntityManager.class }, (_, method, arguments) -> {
                        if ("createNamedQuery".equals(method.getName()) && "masterkey.findAllByVersion".equals(arguments[0]) && key.isUnlocked()) {
                            throw new PessimisticLockException("The read of the other versions failed.");
                        }
                        return method.invoke(entityManager, arguments);
                    });
            final ManagementBean bean = new ManagementBean(failing, mine);

            assertThrows(PessimisticLockException.class, bean::loadMasterKey);

            assertFalse(key.isUnlocked());
        });
    }

    @Test
    void testTheStoneIsNotReadyWhileTheStartChecksTheSettings() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            MasterKey.getInstance().lock();
            final boolean[] ready = {true};
            final EntityManager observed = acting("setting.findByName", false, () ->
                    ready[0] = CompletableFuture.supplyAsync(mine::isReady).join());

            assertTrue(new ManagementBean(observed, mine).loadMasterKey());

            assertFalse(ready[0]);
            assertTrue(mine.isReady());
        });
    }

    /** An unlock which installed the same key a second time owns it now. */
    @Test
    void testAFailedStartLeavesTheKeyInstalledMeanwhile() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            final MasterKey key = MasterKey.getInstance();
            key.lock();
            final EntityManager failing = acting("setting.findByName", false, () -> {
                key.lock();
                installTestMasterKey();
                key.setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
                throw new PessimisticLockException("The read of the settings failed.");
            });
            final ManagementBean bean = new ManagementBean(failing, mine);

            assertThrows(PessimisticLockException.class, bean::loadMasterKey);

            assertTrue(key.isUnlocked());
            assertTrue(key.hasNextSecret());
        });
    }

    /**
     * A floor of a passphrase which was changed to its highest value before the start would keep everybody from a
     * new passphrase: the start and the unlock set a floor as it is stored, also a lower one, where a stone which
     * runs only raises it. Fails without the change, and with a start which only raises.
     */
    @Test
    void testAFloorWhichWasRaisedBeforeTheStartIsSetAsStored() throws IOException {
        final Map<String, String> raised = Map.of(FLOOR, Integer.toString(Settings.MAX_PASSPHRASE_LENGTH));
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            final Map<String, String> sealed = startOnChangedRowsAndPutThemBack(mine, raised);

            assertTrue(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());

            assertEquals(sealed.get(FLOOR), mine.get(FLOOR));
        });

        final Settings unlocked = Settings.independent();
        final Map<String, String> sealed = startOnChangedRowsAndPutThemBack(unlocked, raised);
        final EDSResponse response = new ManagementBean(entityManager, schemaManager, unlocked, null, null).masterKey(unlockRequest());
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(sealed.get(FLOOR), unlocked.get(FLOOR));
    }

    /** A row which was put in before the start and taken out again is no setting of the stone. Fails without the change. */
    @Test
    void testASettingWhichWasPutInBeforeTheStartAndTakenOutAgainGoes() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            sql("INSERT INTO eds_settings (name, setting) VALUES ('" + PUT_IN + "', 'x')");
            startOnChangedRowsAndPutThemBack(mine, Map.of());
            assertEquals("x", mine.get(PUT_IN));
            sql("DELETE FROM eds_settings WHERE name = ?", PUT_IN);

            assertTrue(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());

            assertFalse(mine.keys().contains(PUT_IN));
        });
    }

    /** A request which does not unlock the stone sets nothing: the memory is set last, by the request which unlocks. */
    @Test
    void testAnUnlockWithAWrongPassphraseSetsNothing() {
        final Settings mine = Settings.independent();
        startOnChangedRowsAndPutThemBack(mine, FORGED);
        final MasterKeyRequest request = unlockRequest();
        request.setCredential("not the passphrase of the administrator".getBytes(StandardCharsets.UTF_8));

        final EDSResponse response = new ManagementBean(entityManager, schemaManager, mine, null, null).masterKey(request);

        assertFalse(response.isOk());
        assertFalse(MasterKey.getInstance().isUnlocked());
        FORGED.forEach((key, value) -> assertEquals(value, mine.get(key), key));
    }

    /** Without the manifest the lock of the settings can't be taken: the start still fails the check, with its alarm. */
    @Test
    void testTheStartWithoutAManifestRaisesTheAlarmAndIsNotReady() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            mine.set(StandardSetting.IS_READY.getKey(), "true");
            mine.set(LIMIT, "7");
            sql("DELETE FROM eds_settings WHERE name = ?", SettingsSeal.MANIFEST);
            MasterKey.getInstance().lock();
            final long before = RowSealAlarm.failures();

            assertFalse(new ManagementBean(entityManager, schemaManager, mine, null, null).loadMasterKey());

            assertEquals(before + 1, RowSealAlarm.failures());
            assertEquals("false", mine.get(StandardSetting.IS_READY.getKey()));
            assertFalse(MasterKey.getInstance().isUnlocked());
            assertEquals("7", mine.get(LIMIT), "nothing is set from rows which fail");
        });
    }

    /**
     * The read of the settings at the start fails with something which is no error of the stone, here a lock which is
     * not given: the key was loaded before it, so it is locked again and the stone is not ready, whatever went wrong.
     * Fails without the change: the key stays loaded on the settings which were read before it.
     */
    @Test
    void testAStartWhoseReadOfTheSettingsFailsLeavesTheStoneLockedAndNotReady() throws IOException {
        withTheSourceOfTheMasterKey(() -> {
            final Settings mine = Settings.independent();
            mine.set(StandardSetting.IS_READY.getKey(), "true");
            mine.set(LIMIT, "7");
            MasterKey.getInstance().lock();
            // The first read of a setting by its name at a start is the one of the manifest, for its lock.
            final EntityManager failing = acting("setting.findByName", false, () -> {
                assertTrue(MasterKey.getInstance().isUnlocked(), "the key is loaded when the settings are read");
                throw new PessimisticLockException("the lock of the settings was not given");
            });
            final ManagementBean bean = new ManagementBean(failing, schemaManager, mine, null, null);

            assertThrows(PessimisticLockException.class, bean::loadMasterKey);

            assertFalse(MasterKey.getInstance().isUnlocked());
            assertEquals("false", mine.get(StandardSetting.IS_READY.getKey()));
            assertEquals("7", mine.get(LIMIT), "nothing is set from rows which were not read");
        });
    }

    /**
     * The iterations of a passphrase and the switch of the recovery codes were changed before a locked start and put
     * back: the Stone Administrator who unlocks with the recovery code and a new passphrase is not refused by the switch
     * which was read, and the account is written with the iterations as they are stored, not with those in memory.
     * Fails without the change: the unlock is refused, and with the switch alone left as it was the row holds 1.
     */
    @Test
    void testAnUnlockWithTheRecoveryCodeWritesTheAccountWithTheStoredSettings() {
        final ProcessMemberRequest issue = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        issue.setAction(Action.RECOVER);
        final byte[] code = prepareManagementBean().processMember(issue).getRecoveryKey();
        final Settings mine = Settings.independent();
        final Map<String, String> sealed = startOnChangedRowsAndPutThemBack(mine, Map.of(ITERATIONS, "1", RECOVERY, "false"));
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setCredential(code);
        request.setNewCredential(Crypto.stringToBytes(passphraseOf("the passphrase after the recovery")));
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        final EDSResponse response = new ManagementBean(entityManager, schemaManager, mine, null, null).masterKey(request);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
        entityManager.flush();
        entityManager.clear();
        assertEquals(Integer.valueOf(sealed.get(ITERATIONS)), dao.findMemberByName(Constants.ADMIN_ACCOUNT).getPbeIterations());
        assertEquals(sealed.get(ITERATIONS), mine.get(ITERATIONS));
        assertEquals(sealed.get(RECOVERY), mine.get(RECOVERY));
    }

    /**
     * The first setup by a request on a database without settings: the memory of the stone, whatever it held from its
     * start, is set from the rows as they are sealed, and the first account is written with them, here the defaults.
     * Fails without the change: the memory stays, and the account holds 1 as its iterations.
     */
    @Test
    void testTheFirstSetupByRequestSetsTheMemoryFromTheRowsAndWritesTheFirstAccountWithThem() {
        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        entityManager.createQuery("delete from SettingEntity").executeUpdate();
        MasterKey.getInstance().lock();
        final Settings mine = Settings.independent();
        mine.set(StandardSetting.IS_READY.getKey(), "true");
        mine.set(LIMIT, "7");
        mine.set(ITERATIONS, "1");
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        final EDSResponse response = new ManagementBean(entityManager, schemaManager, mine, null, null).masterKey(request);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getValue(), mine.get(LIMIT));
        assertEquals(StandardSetting.PBE_ITERATIONS.getValue(), mine.get(ITERATIONS));
        entityManager.flush();
        entityManager.clear();
        assertEquals(Integer.valueOf(StandardSetting.PBE_ITERATIONS.getValue()), dao.findMemberByName(Constants.ADMIN_ACCOUNT).getPbeIterations());
    }

    /**
     * Changes rows without sealing them, starts a locked stone on them (it reads them, as it can't check them yet), and
     * puts the sealed values back.
     *
     * @param mine    The settings of the stone
     * @param changed What is written, by the name of the setting
     * @return The sealed values of the rows which were changed
     */
    private Map<String, String> startOnChangedRowsAndPutThemBack(final Settings mine, final Map<String, String> changed) {
        final Map<String, String> sealed = new HashMap<>();
        for (final Map.Entry<String, String> change : changed.entrySet()) {
            sealed.put(change.getKey(), stored(change.getKey()));
            sql("UPDATE eds_settings SET setting = ? WHERE name = ?", change.getValue(), change.getKey());
        }
        MasterKey.getInstance().lock();
        assertEquals(SchemaManager.Outcome.READY, new StartupBean(entityManager, prepareSanitizerBean(mine), mine).startup());
        changed.forEach((key, value) -> assertEquals(value, mine.get(key), "the stone starts on what it reads: " + key));
        sealed.forEach((key, value) -> sql("UPDATE eds_settings SET setting = ? WHERE name = ?", value, key));

        return sealed;
    }

    private static MasterKeyRequest unlockRequest() {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        return request;
    }

    /** Runs a test with the test MasterKey in a file which is the source of the stone, as at a start. */
    private static void withTheSourceOfTheMasterKey(final Runnable test) throws IOException {
        final Path file = Files.createTempFile("masterkey", ".txt");
        try {
            Files.writeString(file, TEST_MASTERKEY_SECRET, StandardCharsets.UTF_8);
            System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, "file://" + file);
            test.run();
        } finally {
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
            Files.deleteIfExists(file);
            installTestMasterKey();
        }
    }

    /** As an older stone stored it: a row of its own, sealed, with the names sealed anew. */
    private void storeOldSource() {
        final SettingEntity row = new SettingEntity();
        row.setName(MasterKeyManager.STORED_SOURCE);
        row.setSetting(OLD_SOURCE);
        dao.save(row);
        SettingsSeal.renew(dao);
        entityManager.flush();
        entityManager.clear();
        assertTrue(SettingsSeal.holds(stored()));
    }

    /** What the database holds: what the stone wrote is flushed, and the context is forgotten. */
    private List<SettingEntity> stored() {
        entityManager.flush();
        entityManager.clear();
        return entityManager.createQuery("select s from SettingEntity s", SettingEntity.class).getResultList();
    }

    private String stored(final String name) {
        return (String) entityManager.createNativeQuery("SELECT setting FROM eds_settings WHERE name = ?").setParameter(1, name).getSingleResult();
    }
}
