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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.RowResealer;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The MasterKey of a first setup is in the memory of the stone only if the
 * transaction which stored it commits: a stone which kept the
 * key of a setup whose rows were rolled back would say that it is unlocked
 * with no key check value in the database, could not be set up again, and
 * would seal what it holds with a salt which no row names. The transaction
 * is the one of {@link FakeTransactionRegistry}, which doesn't roll the
 * database of the test back, so the tests remove the rows as a rollback does.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyFirstSetupCommitTest extends DatabaseSetup {

    private final FakeTransactionRegistry registry = new FakeTransactionRegistry();

    @TempDir
    Path directory;

    @BeforeEach
    void quickFailures() {
        MasterKey.setUnauthenticatedFailureMillis(0);
        MasterKey.forgetUnauthenticatedRead();
    }

    @AfterEach
    void alone() {
        MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
        MasterKey.forgetUnauthenticatedRead();
        System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
    }

    private void newStone() {
        removeTheRows();
        MasterKey.getInstance().lock();
    }

    /** What a rollback of a first setup leaves: no accounts, no MasterKey and no settings. The fake of the transaction doesn't remove them. */
    private void removeTheRows() {
        // Bulk deletes, as the stone may be locked, and a delete through the DAO would check the seal of each row; the
        // Members are deleted by native SQL, the Settings and the MasterKeys by JPQL. What the context holds unwritten
        // is dropped, as a rollback does.
        entityManager.clear();
        entityManager.createNativeQuery("DELETE FROM eds_members").executeUpdate();
        deleteCircles(entityManager);
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        // A new stone has no settings stored yet, those of the test data are sealed with the key of the test.
        entityManager.createQuery("delete from SettingEntity").executeUpdate();
        entityManager.clear();
    }

    private ManagementBean bean() {
        // A first setup sets the memory of the stone from the rows: what the tests hold in memory only is put back, as
        // the bean of the fixture does.
        return new ManagementBean(entityManager, settings, registry) {

            @Override
            public MasterKeyResponse masterKey(final MasterKeyRequest request) {
                return keepingTheMemory(settings, () -> super.masterKey(request));
            }
        };
    }

    private static MasterKeyRequest requestWith(final String secret) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(secret.getBytes(StandardCharsets.UTF_8));

        return request;
    }

    @Test
    void testAFirstSetupWhichIsRolledBackLeavesTheStoneLocked() {
        newStone();
        registry.begin();

        final MasterKeyResponse response = bean().masterKey(requestWith(NEW_MASTERKEY_SECRET));

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertTrue(MasterKey.getInstance().isUnlocked(), "the key is there while the transaction runs");
        registry.rollback();
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testAfterTheRollbackTheStoneCanBeSetUpAgain() {
        newStone();
        registry.begin();
        assertTrue(bean().masterKey(requestWith(NEW_MASTERKEY_SECRET)).isOk());
        registry.rollback();
        removeTheRows();
        registry.begin();

        final MasterKeyResponse response = bean().masterKey(requestWith(NEW_MASTERKEY_SECRET));

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        registry.commit();
        assertTrue(MasterKey.getInstance().isUnlocked());
        final MasterKeyEntity stored = dao.findCurrentMasterKey();
        assertNotNull(stored);
        assertEquals(stored.getKcv(), MasterKey.getInstance().getKcv());
    }

    @Test
    void testACommittedFirstSetupStaysUnlocked() {
        newStone();
        registry.begin();
        assertTrue(bean().masterKey(requestWith(NEW_MASTERKEY_SECRET)).isOk());

        registry.commit();

        assertTrue(MasterKey.getInstance().isUnlocked());
        assertEquals(dao.findCurrentMasterKey().getKcv(), MasterKey.getInstance().getKcv());
    }

    @Test
    void testAKeyInstalledMeanwhileIsKept() {
        newStone();
        registry.begin();
        assertTrue(bean().masterKey(requestWith(NEW_MASTERKEY_SECRET)).isOk());
        final MasterKey.Material other = deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        MasterKey.getInstance().install(other, 1);

        registry.rollback();

        assertTrue(MasterKey.getInstance().isUnlocked());
        assertEquals(other.kcv(), MasterKey.getInstance().getKcv());
    }

    @Test
    void testAFirstSetupInATransactionMarkedRollbackOnlyLeavesTheStoneLocked() {
        newStone();
        registry.begin();
        registry.markRollbackOnly();

        bean().masterKey(requestWith(NEW_MASTERKEY_SECRET));

        assertFalse(MasterKey.getInstance().isUnlocked());
        registry.rollback();
    }

    @Test
    void testAFirstSetupWhichCanNotRegisterItsUndoLeavesTheStoneLockedAndFails() {
        newStone();
        registry.begin();
        registry.failRegistration(true);
        final ManagementBean bean = bean();
        final MasterKeyRequest request = requestWith(NEW_MASTERKEY_SECRET);

        assertThrows(FakeTransactionRegistry.RollbackFailure.class, () -> bean.masterKey(request));

        assertFalse(MasterKey.getInstance().isUnlocked());
        registry.rollback();
    }

    @Test
    void testAStartupFirstSetupWhichIsRolledBackLeavesTheStoneLocked() throws IOException {
        newStone();
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, sourceOf(NEW_MASTERKEY_SECRET));
        registry.begin();

        assertTrue(new ManagementBean(entityManager, newSettings(), registry).loadMasterKey());

        assertTrue(MasterKey.getInstance().isUnlocked(), "the key is there while the transaction runs");
        registry.rollback();
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testAStartupFirstSetupInATransactionMarkedRollbackOnlyLeavesTheStoneLocked() throws IOException {
        newStone();
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, sourceOf(NEW_MASTERKEY_SECRET));
        registry.begin();
        registry.markRollbackOnly();

        new ManagementBean(entityManager, newSettings(), registry).loadMasterKey();

        assertFalse(MasterKey.getInstance().isUnlocked());
        registry.rollback();
    }

    @Test
    void testAStartupFirstSetupWhichCommitsStaysUnlocked() throws IOException {
        newStone();
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, sourceOf(NEW_MASTERKEY_SECRET));
        registry.begin();
        assertTrue(new ManagementBean(entityManager, newSettings(), registry).loadMasterKey());

        registry.commit();

        assertTrue(MasterKey.getInstance().isUnlocked());
        assertEquals(dao.findCurrentMasterKey().getKcv(), MasterKey.getInstance().getKcv());
    }

    @Test
    void testTheKeyOfAStartupResealIsTakenOutIfItsTransactionRollsBack() throws IOException {
        MasterKey.getInstance().lock();
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, sourceOf(TEST_MASTERKEY_SECRET));
        System.setProperty(RowResealer.PROPERTY, "true");
        registry.begin();
        try {
            assertTrue(new ManagementBean(entityManager, newSettings(), registry).loadMasterKey());
        } finally {
            System.clearProperty(RowResealer.PROPERTY);
            registry.rollback();
        }

        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testAnUnreadableSourceLeavesAStoneUnlockedByRequestAlone() {
        MasterKey.getInstance().lock();
        final ManagementBean bean = new ManagementBean(entityManager, newSettings());
        assertTrue(bean.masterKey(requestWith(TEST_MASTERKEY_SECRET)).isOk());
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, directory.resolve("absent").toUri().toString());

        bean.loadMasterKey();

        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testAnUnlockOfAStoredKeyWhichIsRolledBackStaysUnlocked() {
        MasterKey.getInstance().lock();
        registry.begin();
        assertTrue(bean().masterKey(requestWith(TEST_MASTERKEY_SECRET)).isOk());

        registry.rollback();

        // The key matches a row which is stored: the stone is as the database says.
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    private String sourceOf(final String secret) throws IOException {
        final Path path = directory.resolve("master_key.bin");
        Files.writeString(path, secret, StandardCharsets.UTF_8);
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
        }

        return "file://" + path;
    }
}
