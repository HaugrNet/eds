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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.MasterKeySeal;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The start of the replacement of the MasterKey loads the new version when the request has committed, not before:
 * a start whose commit is lost loads nothing, so no version is loaded without its row.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyRotationStartCommitTest extends DatabaseSetup {

    private static final int NEXT = 2;
    private static final String TELL = "tell";
    private static final String START = "start";

    private final FakeTransactionRegistry registry = new FakeTransactionRegistry();
    private final List<String> events = new ArrayList<>();

    @AfterEach
    void forgetWhatWasInstalled() {
        MasterKeyRotations.install(null);
        MasterKeyRotations.installTeller(null);
        MasterKeyRotations.finished();
        MasterKey.getInstance().setNextSecret(null);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private void recordEvents() {
        MasterKeyRotations.installTeller(() -> events.add(TELL));
        MasterKeyRotations.install(() -> {
            // The job needs the version, so it is loaded before the job is started.
            assertTrue(MasterKey.getInstance().isLoaded(NEXT));
            events.add(START);
        });
    }

    private void startInTransaction() {
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
        final MasterKeyRotationResponse response = new ManagementBean(entityManager, settings, registry).masterKeyRotation(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private static boolean loaded() {
        return MasterKey.getInstance().isLoaded(NEXT);
    }

    /** What a rollback of the database does to the row, which the fake registry does not do. */
    private void removeTheNextRow() {
        entityManager.flush();
        dao.findAllMasterKeys().stream().filter(row -> row.getVersion() == NEXT).forEach(entityManager::remove);
        entityManager.flush();
        entityManager.clear();
    }

    // =========================================================================
    // The tests
    // =========================================================================

    @Test
    void testAStartIsLoadedAtTheCommitAndNotBefore() {
        recordEvents();
        registry.begin();
        startInTransaction();

        assertFalse(loaded());
        assertEquals(List.of(), events);

        registry.commit();

        assertTrue(loaded());
        assertEquals(List.of(TELL, START), events);
    }

    @Test
    void testARolledBackStartLoadsNothingAndRaisesNoAlarm() {
        recordEvents();
        registry.begin();
        startInTransaction();
        registry.rollback();
        removeTheNextRow();

        final long before = RowSealAlarm.failures();
        new MasterKeyManager(settings, entityManager).refreshVersions();

        assertEquals(before, RowSealAlarm.failures());
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
        assertEquals(List.of(), events);
    }

    /**
     * What the start made is forgotten (and wiped with it) at the rollback. The stone has no way to look at it, so the
     * transaction ends a second time, with a commit: what is still held then would be loaded, as the one of a commit is.
     */
    @Test
    void testAStartIsForgottenAtTheRollbackAndKeptAtTheCommit() {
        registry.begin();
        startInTransaction();
        final FakeTransactionRegistry.Tx rolledBack = registry.detach();
        registry.rollbackFrom(rolledBack);
        registry.attach(rolledBack);
        registry.commit();
        assertFalse(loaded(), "the version of the start is held after the rollback");
        removeTheNextRow();

        registry.begin();
        startInTransaction();
        registry.commit();
        assertTrue(loaded(), "the version of the start is gone at the commit");
    }

    @Test
    void testAStartAfterARolledBackStartLoadsTheKeyOfTheRow() {
        registry.begin();
        startInTransaction();
        registry.rollback();
        removeTheNextRow();

        // As another stone starts it, with its own salt.
        final byte[] salt = MasterKey.newSalt();
        final MasterKey.Material material = MasterKey.derive(bytes(NEW_MASTERKEY_SECRET), salt, MasterKey.DEFAULT_ITERATIONS);
        final MasterKeyEntity row = new MasterKeyEntity();
        row.setVersion(NEXT);
        row.setKcv(material.kcv());
        row.setKdfSalt(Base64.getEncoder().encodeToString(salt));
        row.setKdfIterations(MasterKey.DEFAULT_ITERATIONS);
        row.setState(MasterKeyState.NEXT);
        row.setStateSeal(MasterKeySeal.seal(row, material, 1, MasterKey.getInstance().loadedMaterial(1)));
        dao.save(row);
        entityManager.flush();
        entityManager.clear();

        new MasterKeyManager(settings, entityManager).refreshVersions();

        assertTrue(loaded());
        MasterKey.getInstance().switchTo(NEXT);
        assertEquals(material.kcv(), MasterKey.getInstance().getKcv());
    }

    @Test
    void testAStoneLockedBeforeTheCommitLoadsNothingAndTheCallerGoesOn() {
        MasterKeyRotations.installTeller(() -> events.add(TELL));
        MasterKeyRotations.install(() -> events.add(START));
        registry.begin();
        startInTransaction();
        MasterKey.getInstance().lock();

        registry.commit();

        assertFalse(MasterKey.getInstance().isUnlocked());
        assertEquals(List.of(TELL, START), events);
    }

    @Test
    void testAStartWithoutARegistryLoadsAtOnce() {
        recordEvents();
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);

        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(request);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(loaded());
        assertEquals(List.of(TELL, START), events);
    }
}
