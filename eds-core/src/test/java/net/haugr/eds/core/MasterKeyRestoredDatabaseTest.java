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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A stone which starts on a database with accounts but without a MasterKey row (a restore which lost the table, or a
 * stone pointed at the wrong database) stays locked: setting up a first MasterKey there would seal the rows to come
 * with a key which has nothing to do with the old data, and hide the mistake. A really empty database is set up.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyRestoredDatabaseTest extends DatabaseSetup {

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

    private void withoutMasterKeyRow() {
        entityManager.clear();
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        entityManager.createQuery("delete from SettingEntity").executeUpdate();
        entityManager.clear();
        MasterKey.getInstance().lock();
    }

    private void emptyDatabase() {
        entityManager.clear();
        entityManager.createNativeQuery("DELETE FROM eds_members").executeUpdate();
        deleteCircles(entityManager);
        withoutMasterKeyRow();
    }

    private boolean start() throws IOException {
        final Path path = directory.resolve("master_key.bin");
        Files.writeString(path, NEW_MASTERKEY_SECRET, StandardCharsets.UTF_8);
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
        }
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, "file://" + path);
        registry.begin();

        return new ManagementBean(entityManager, newSettings(), registry).loadMasterKey();
    }

    @Test
    void testADatabaseWithAccountsButNoMasterKeyStaysLocked() throws IOException {
        withoutMasterKeyRow();
        assertTrue(dao.countMembers() > 0);

        final boolean unlocked = start();
        registry.commit();

        assertFalse(unlocked);
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertNull(dao.findCurrentMasterKey());
    }

    @Test
    void testADatabaseWithOnlyCirclesButNoMasterKeyStaysLocked() throws IOException {
        withoutMasterKeyRow();
        entityManager.createNativeQuery("DELETE FROM eds_members").executeUpdate();
        entityManager.clear();
        assertEquals(0, dao.countMembers());
        assertTrue(dao.countCircles() > 0);

        final boolean unlocked = start();
        registry.commit();

        assertFalse(unlocked);
        assertNull(dao.findCurrentMasterKey());
    }

    @Test
    void testAnEmptyDatabaseIsSetUp() throws IOException {
        emptyDatabase();
        assertEquals(0, dao.countMembers());
        assertEquals(0, dao.countCircles());

        final boolean unlocked = start();
        registry.commit();

        assertTrue(unlocked);
        assertNotNull(dao.findCurrentMasterKey());
    }
}
