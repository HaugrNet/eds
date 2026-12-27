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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MemberEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * <p>Transactions which meet at the row of a Member with different locks, on
 * PostgreSQL: none waits for another which waits for it. They run only with a
 * PostgreSQL test database ({@link StoreTestDatabases}), as in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyLockOrderPostgresTest extends AbstractCommittedRequestsTest {

    @BeforeAll
    static void openDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_masterkey_lock_order");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-masterkey-lock-order"));
    }

    /**
     * An invitation of an account by a Member of its chain holds the account, and then takes the same row as the root of
     * the chain. New keys of the account which come between the two wait before they have the row, and not at their
     * write, with the row in hand: the two would wait for each other then.
     */
    @Test
    void testAnInvitationOfTheRootOfItsChainAndNewKeysOfTheRoot() throws Exception {
        final String name = "root with new keys";
        final long id = idOf(MemberEntity.class, newMember(name));
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager em = database().factory().createEntityManager()) {
            final Future<ProcessMemberResponse> keys;
            em.getTransaction().begin();
            try {
                final CommonDao dao = new CommonDao(em);
                assertTrue(dao.holdMemberIfThere(em.find(MemberEntity.class, id)));
                keys = executor.submit(() -> send(member(name, Action.REKEY, request -> { })));
                BlockedSessions.awaitStrict(database(), 1, keys);
                assertTrue(dao.lockChainRootIfThere(id));
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }
            ok(keys.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** An invitation takes the root of its chain and changes nothing of it, so the Member at the root logs in meanwhile. */
    @Test
    void testALoginPassesAnInvitationWhichHasTheRootOfItsChain() throws Exception {
        final String name = "root which logs in";
        final String circleId = newCircle("Circle of the root which logs in", newMember(name), TrustLevel.ADMIN);
        final ProcessMemberResponse login = beside(em -> ok(send(em, invitation(name, "guest of the root", circleId))), false, () -> send(member(name, Action.LOGIN, request -> { })));
        assertTrue(login.isOk(), login.getReturnMessage());
    }
}
