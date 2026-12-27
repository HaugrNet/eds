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
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.managers.MasterKeyRotationManager.StaleRow;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Table;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * <p>Transactions which meet at the row of a Member or a Trustee with
 * different locks, on PostgreSQL, among them the step in which the replacement
 * of the MasterKey waits for one row: none waits for another which waits for
 * it. They run only with a PostgreSQL test database
 * ({@link StoreTestDatabases}), as in -Pit.</p>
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

    /** A Member who invites its own account names the root of its chain. The answer is a refusal, as the account is in the Circle. */
    @Test
    void testTwoInvitationsOfTheOwnAccountAtOnce() throws Exception {
        final String name = "invites itself";
        final String memberId = newMember(name);
        final String circleId = newCircle("Circle of " + name, memberId, TrustLevel.ADMIN);
        final String refused = "The Member is already a trustee of the requested Circle.";
        assertAnsweredAtOnce(refused, invitation(name, name, circleId), invitation(name, name, circleId), memberId);
    }

    @Test
    void testTwoMembersInviteTheOneWhoInvitedThemAtOnce() throws Exception {
        final String root = newMember("root of both");
        assertAnsweredAtOnce("ok", invitation("first guest", "root of both", circleOfTheGuest("first guest", root)),
                invitation("second guest", "root of both", circleOfTheGuest("second guest", root)), root);
    }

    @Test
    void testTwoChainsInviteTheRootOfEachOtherAtOnce() throws Exception {
        final String one = newMember("root of one");
        final String other = newMember("root of the other");
        assertAnsweredAtOnce("ok", invitation("guest of one", "root of the other", circleOfTheGuest("guest of one", one)),
                invitation("guest of the other", "root of one", circleOfTheGuest("guest of the other", other)), one, other);
    }

    /** A root which was deleted leaves the row of the inviter as that of the chain, and its ID is the one to order by. */
    @Test
    void testAnInviterWhoseRootIsGoneAndAnOlderMemberInviteEachOtherAtOnce() throws Exception {
        final String root = newMember("root which goes");
        final String older = newMember("older than the guest");
        final String circleOfTheOlder = newCircle("Circle of the older", older, TrustLevel.ADMIN);
        final String circleOfTheGuest = circleOfTheGuest("guest of nobody", root);
        final String guest = inTransaction(em -> new CommonDao(em).findMemberByName("guest of nobody").getExternalId());
        ok(send(member(Constants.ADMIN_ACCOUNT, Action.DELETE, request -> request.setMemberId(root))));
        assertAnsweredAtOnce("ok", invitation("guest of nobody", "older than the guest", circleOfTheGuest),
                invitation("older than the guest", "guest of nobody", circleOfTheOlder), older, guest);
    }

    /** A new Member in the chain of the root, who administers a new Circle; the ID of the Circle. */
    private String circleOfTheGuest(final String name, final String root) {
        final String guest = newMember(name);
        inTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            dao.find(MemberEntity.class, guest).setInvitedBy(dao.find(MemberEntity.class, root).getId());
            return guest;
        });

        return newCircle("Circle of " + name, guest, TrustLevel.ADMIN);
    }

    /**
     * Two requests at the same moment. Somebody holds the Members meanwhile, shared, so both requests come as far as they
     * can without the lock of a row for themselves before the first of them ends.
     */
    private void assertAnsweredAtOnce(final String answer, final ProcessMemberRequest first, final ProcessMemberRequest second, final String... held) throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2); Connection holder = database().dataSource().getConnection()) {
            for (final String memberId : held) {
                lock(holder, "SELECT id FROM eds_members WHERE id = ? FOR SHARE", idOf(MemberEntity.class, memberId));
            }
            final Future<String> one = executor.submit(answer(em -> send(em, first)));
            BlockedSessions.awaitStrict(database(), 1, one);
            final Future<String> other = executor.submit(answer(em -> send(em, second)));
            BlockedSessions.awaitStrict(database(), 2, one, other);
            holder.rollback();

            assertEquals(answer, one.get(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(answer, other.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** The end of an upload holds its Trustee row, which the delete of the Circle removes and the job seals anew. */
    @Test
    void testAnUploadAndTheDeleteOfItsCircle() throws Exception {
        final Scene scene = newScene("uploader");
        final byte[] token = session(scene.name());
        final String dataId = ok(send(prepareAddDataRequest(scene.name(), scene.circleId(), "uploaded to", 10))).getDataId();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final InputStream body = new FilterInputStream(new ByteArrayInputStream(new byte[] {1, 2, 3})) {
            @Override
            public int read(final byte[] buffer, final int offset, final int length) throws IOException {
                reading.countDown();
                awaitLatch(release);
                return super.read(buffer, offset, length);
            }
        };
        try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
            final Future<String> upload = executor.submit(answer(em -> prepareShareBean(em, settings).uploadContent(token, dataId, body, 3, null)));
            awaitLatch(reading);
            final Future<String> delete = executor.submit(answer(em -> send(em, circle(Action.DELETE, scene.circleId(), null))));
            BlockedSessions.awaitStrict(database(), 1, delete);
            final Future<String> job = startTheJob(executor, new StaleRow(Table.TRUSTEES, scene.trustee(), "the Trustee"), 1);
            release.countDown();

            assertCarriedOut(upload, delete, job);
        }
    }

    /** Both requests hold the row of the administrator, which the job seals anew, and take the feature. */
    @Test
    void testAReplacedAndARemovedFeature() throws Exception {
        final byte[] token = session(Constants.ADMIN_ACCOUNT);
        final StaleRow row = new StaleRow(Table.MEMBERS, idOf(MemberEntity.class, ADMIN_ID), "the administrator");
        ok(inTransaction(em -> putTheFeature(em, token, "replaced", 1)));
        try (ExecutorService executor = Executors.newFixedThreadPool(3); Connection holder = database().dataSource().getConnection()) {
            lock(holder, "SELECT id FROM eds_features WHERE id > ? FOR UPDATE", 0);
            final Future<String> put = executor.submit(answer(em -> putTheFeature(em, token, "replaced", 2)));
            BlockedSessions.awaitStrict(database(), 1, put);
            final Future<String> removal = executor.submit(answer(em -> new FeatureBean(em, settings).deleteFeature(token, "replaced")));
            BlockedSessions.awaitStrict(database(), 2, removal, put);
            final Future<String> job = startTheJob(executor, row, 2);
            holder.rollback();

            assertCarriedOut(put, removal, job);
        }
        rewrapHeld(row, 1);
    }

    /** The update of the root folder and the first switch of a feature both lock the root, and hold the Trustee row of their Member, which the job seals anew. */
    @Test
    void testAFeatureSwitchedOnWhileTheRootIsUpdated() throws Exception {
        final byte[] token = session(MEMBER_1);
        final String circleId = newScene("feature").circleId();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        ok(inTransaction(em -> putTheFeature(em, admin, "switched", 1)));
        final long member = idOf(MemberEntity.class, MEMBER_1_ID);
        final MetadataEntity root = inTransaction(em -> new DataDao(em).findRootByMemberCircle(member, circleId));
        final StaleRow row = trusteeRow(circleId, MEMBER_1_ID);
        try (ExecutorService executor = Executors.newFixedThreadPool(3); Connection holder = database().dataSource().getConnection()) {
            lock(holder, "SELECT id FROM eds_metadata WHERE id = ? FOR UPDATE", root.getId());
            final Future<String> update = executor.submit(answer(em -> send(em, data(Action.UPDATE, root.getExternalId(), request -> request.setMediaType("text/plain")))));
            BlockedSessions.awaitStrict(database(), 1, update);
            final Future<String> on = executor.submit(answer(em -> new FeatureBean(em, settings).setCircleFeature(token, circleId, "switched", FeatureState.ON)));
            BlockedSessions.awaitStrict(database(), 2, on, update);
            final Future<String> job = startTheJob(executor, row, 2);
            holder.rollback();

            assertCarriedOut(update, on, job);
        }
        rewrapHeld(row, 1);
    }

    /** New keys write the Trustee rows of the Member one after the other, a copy between two Circles holds two of them, and the job seals the second anew. */
    @Test
    void testNewKeysOfAMemberWhoCopiesBetweenTwoCircles() throws Exception {
        final Scene scene = newScene("copier");
        final byte[] token = session(scene.name());
        final String target = newCircle("Target of the copier", scene.memberId(), TrustLevel.WRITE);
        final String dataId = ok(send(prepareAddDataRequest(scene.name(), scene.circleId(), "copied", 10))).getDataId();
        final StaleRow second = trusteeRow(target, scene.memberId());
        final ProcessDataRequest copy = data(Action.COPY, dataId, request -> {
            request.setTargetCircleId(target);
            request.setCredentialType(CredentialType.SESSION);
            request.setCredential(token);
            request.setAccountName(null);
        });
        try (ExecutorService executor = Executors.newFixedThreadPool(3); Connection holder = database().dataSource().getConnection()) {
            // The new keys wait for the first Trustee row, which the copy may still hold.
            lock(holder, "SELECT id FROM eds_trustees WHERE id = ? FOR SHARE", scene.trustee());
            final Future<String> keys = executor.submit(answer(em -> send(em, member(scene.name(), Action.REKEY, request -> { }))));
            BlockedSessions.awaitStrict(database(), 1, keys);
            final Future<String> job = startTheJob(executor, second, 1);
            final Future<String> copied = executor.submit(answer(em -> send(em, copy)));
            // Every step waits now, or has ended.
            BlockedSessions.await(database(), 3, 0, copied);
            holder.rollback();

            assertCarriedOut(keys, copied, job);
        }
        rewrapHeld(second, 1);
    }

    /** Starts the step of the job for the row, and waits until it waits for the row, or has sealed it with the next MasterKey. */
    private Future<String> startTheJob(final ExecutorService executor, final StaleRow row, final int waiting) throws SQLException {
        loadTheNextMasterKey();
        final Future<String> job = executor.submit(() -> {
            rewrapHeld(row, 2);
            return "ok";
        });
        BlockedSessions.await(database(), waiting + 1, 0, job);

        return job;
    }

    /** None of them was refused, or ended by the database for a deadlock. */
    @SafeVarargs
    private static void assertCarriedOut(final Future<String>... steps) throws Exception {
        for (final Future<String> step : steps) {
            assertEquals("ok", step.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    private EDSResponse putTheFeature(final EntityManager em, final byte[] token, final String name, final int version) {
        return new FeatureBean(em, settings).putFeature(token, name,
                "{\"feature\": \"" + name + "\", \"version\": " + version + ", \"kinds\": {\"note\": {\"add\": \"WRITE\", \"change\": [\"author\"], \"size\": 100}}}");
    }

    private static StaleRow trusteeRow(final String circleId, final String memberId) {
        return new StaleRow(Table.TRUSTEES, inTransaction(em -> new CommonDao(em).findTrusteeByCircleAndMember(circleId, memberId).getId()), "the Trustee");
    }

    private static void lock(final Connection connection, final String statement, final long id) throws SQLException {
        connection.setAutoCommit(false);
        try (PreparedStatement select = connection.prepareStatement(statement)) {
            select.setLong(1, id);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    fail("The row to lock is gone.");
                }
            }
        }
    }
}
