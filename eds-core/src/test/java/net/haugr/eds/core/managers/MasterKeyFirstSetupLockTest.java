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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.core.AuthLimitBean;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The first setup of the MasterKey by a request takes the lock of the setup
 * (PLAN.md, Several stones on one database), and reads again once it has it:
 * what another stone stored meanwhile is a MasterKey which was there. The
 * other stone is played by the DAO, which stores the MasterKey when the lock
 * is taken, as a stone which held it would have done.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyFirstSetupLockTest extends DatabaseSetup {

    /** Takes the lock like the real one, and then has the other stone's MasterKey stored. */
    private static final class OtherStoneFirst extends CommonDao {

        private final EntityManager manager;
        private final String kcv;
        private final AtomicInteger locked = new AtomicInteger();

        OtherStoneFirst(final EntityManager manager, final String kcv) {
            super(manager);
            this.manager = manager;
            this.kcv = kcv;
        }

        @Override
        public void lockSetup() {
            super.lockSetup();
            locked.incrementAndGet();
            final MasterKeyEntity entity = new MasterKeyEntity();
            entity.setVersion(1);
            entity.setKcv(kcv);
            entity.setKdfSalt(java.util.Base64.getEncoder().encodeToString(testKdfSalt()));
            entity.setKdfIterations(TEST_KDF_ITERATIONS);
            new CommonDao(manager).save(entity);
        }
    }

    private OtherStoneFirst emptyStone(final String otherSecret) {
        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        MasterKey.getInstance().lock();

        return new OtherStoneFirst(entityManager, deriveTestKey(otherSecret.getBytes(StandardCharsets.UTF_8)).kcv());
    }

    private MasterKeyManager managerOn(final CommonDao stone) {
        final MasterKeyManager manager = new MasterKeyManager(settings, stone);
        manager.limitAttempts(new AuthLimitBean(entityManager, settings));

        return manager;
    }

    private MasterKeyRequest request(final String secret) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(secret.getBytes(StandardCharsets.UTF_8));

        return request;
    }

    private long storedVersions() {
        return entityManager.createQuery("select count(m) from MasterKeyEntity m", Long.class).getSingleResult();
    }

    @Test
    void testASecretWhichIsNotTheOneAnotherStoneSetUpIsRefused() {
        final OtherStoneFirst stone = emptyStone(NEW_MASTERKEY_SECRET);
        final MasterKeyManager manager = managerOn(stone);
        final MasterKeyRequest request = request(TEST_MASTERKEY_SECRET);

        assertThrows(AuthenticationException.class, () -> manager.perform(request));

        assertEquals(1, stone.locked.get(), "the first setup takes the lock");
        assertEquals(1, storedVersions(), "no second version 1");
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testTheSecretOfTheOtherStoneUnlocksWithoutASecondSetup() {
        final OtherStoneFirst stone = emptyStone(TEST_MASTERKEY_SECRET);
        final MasterKeyManager manager = managerOn(stone);

        // The unlock sets the memory of the stone from the rows: what the tests hold in memory only is put back.
        assertEquals(ReturnCode.SUCCESS.getCode(), keepingTheMemory(settings, () -> manager.perform(request(TEST_MASTERKEY_SECRET))).getReturnCode());

        assertEquals(1, stone.locked.get(), "the first setup takes the lock");
        assertEquals(1, storedVersions(), "no second version 1");
        assertTrue(MasterKey.getInstance().isUnlocked());
    }
}
