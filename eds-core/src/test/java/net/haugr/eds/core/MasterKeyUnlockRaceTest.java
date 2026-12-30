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
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.transaction.Status;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The memory of the settings belongs to the key which checked them: only
 * who installs a key on a locked stone sets it. A second unlock, which was
 * under way meanwhile, changes nothing, and is told so if the stone has
 * another key; a start which waited for its database writes nothing which
 * it did not check over an unlocked stone.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyUnlockRaceTest extends DatabaseSetup {

    private static final String LIMIT = StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getKey();
    /** What the other unlock checked; the rows of the test data have another value. */
    private static final String CHECKED = "7";

    private final FakeTransactionRegistry registry = new FakeTransactionRegistry();
    private final Settings mine = Settings.independent();

    @BeforeEach
    void locked() {
        MasterKey.getInstance().lock();
        registry.begin();
    }

    @AfterEach
    void unlocked() {
        registry.detach();
        installTestMasterKey();
    }

    private void anotherUnlocks(final Runnable install) {
        CompletableFuture.runAsync(() -> {
            mine.set(LIMIT, CHECKED);
            install.run();
        }).join();
    }

    private static void installOther() {
        MasterKey.getInstance().install(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 5);
    }

    /** An unlock with the genuine key; another one ends while the rows of the MasterKeys are read for it. */
    private MasterKeyResponse unlockWhile(final Runnable install) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        return new ManagementBean(acting("masterkey.findAllByVersion", false, () -> anotherUnlocks(install)), mine, registry).masterKey(request);
    }

    private void changeTheLimit() {
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_settings SET setting = '999' WHERE name = ?").setParameter(1, LIMIT).executeUpdate());
        entityManager.clear();
    }

    @Test
    void testAnUnlockWhichLosesToAnotherKeyChangesNothingAndIsToldSo() {
        try (LogCapture log = LogCapture.of(MasterKey.class)) {
            final MasterKeyResponse response = unlockWhile(MasterKeyUnlockRaceTest::installOther);

            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
            assertTrue(response.getReturnMessage().contains("another MasterKey meanwhile"), response.getReturnMessage());
            assertTrue(log.warnings().stream().anyMatch(line -> line.contains("version 1 lost to a different key") && line.contains("version 5")), log.warnings().toString());
        }

        assertEquals(CHECKED, mine.get(LIMIT));
        assertEquals(5, MasterKey.getInstance().getVersion());
        assertEquals(Status.STATUS_MARKED_ROLLBACK, registry.getTransactionStatus());
    }

    @Test
    void testAnUnlockWhichFindsItsOwnKeyInstalledSucceedsAndLeavesTheSettings() {
        final MasterKeyResponse response = unlockWhile(DatabaseSetup::installTestMasterKey);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(CHECKED, mine.get(LIMIT));
        assertEquals(Status.STATUS_ACTIVE, registry.getTransactionStatus());
    }

    @Test
    void testAnUnlockWhoseSettingsFailLeavesAStoneReadyWhichAnotherUnlocked() {
        changeTheLimit();

        final MasterKeyResponse response = unlockWhile(DatabaseSetup::installTestMasterKey);

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertTrue(mine.isReady());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertEquals(CHECKED, mine.get(LIMIT));
    }

    /** The EntityManager of the test, which runs the action when a query without a name is made: that of the settings, at a start. */
    private EntityManager whenTheSettingsAreRead(final Runnable action) {
        return (EntityManager) Proxy.newProxyInstance(MasterKeyUnlockRaceTest.class.getClassLoader(), new Class<?>[]{EntityManager.class}, (_, method, args) -> {
            if ("createQuery".equals(method.getName())) {
                action.run();
            }
            try {
                return method.invoke(entityManager, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private void start(final EntityManager database) {
        assertEquals(Outcome.READY, new StartupBean(database, prepareSanitizerBean(), mine).startup());
    }

    @Test
    void testAStartWhichWaitedForItsDatabaseLeavesTheSettingsOfAnUnlock() {
        changeTheLimit();
        anotherUnlocks(DatabaseSetup::installTestMasterKey);

        start(entityManager);

        assertEquals(CHECKED, mine.get(LIMIT));
    }

    @Test
    void testAnUnlockWhileTheStartReadsTheSettingsKeepsItsOwn() {
        changeTheLimit();

        start(whenTheSettingsAreRead(() -> anotherUnlocks(DatabaseSetup::installTestMasterKey)));

        assertEquals(CHECKED, mine.get(LIMIT));
    }

    /** A locked stone serves with the rows as they were read; whether it is ready is its own, not that of a row. */
    @Test
    void testAStartOfALockedStoneReadsTheSettingsButNotWhetherItIsReady() {
        changeTheLimit();
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_settings SET setting = 'false' WHERE name = ?")
                .setParameter(1, StandardSetting.IS_READY.getKey()).executeUpdate());
        entityManager.clear();

        start(entityManager);

        assertEquals("999", mine.get(LIMIT));
        assertTrue(mine.isReady());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }
}
