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
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The renewal of an expired invitation against its acceptance, against another renewal and
 * against the delete of the row. The acceptance is the real one, held uncommitted while the
 * renewal is started and has come to wait for the row; there is no injectable clock, so a
 * round waits a few seconds for a real expiry (set by SQL), in a loop on the date.</p>
 *
 * <p>Two more tests hold the acceptance the same way against a change which commits after it read the grant: the
 * removal of a Trustee and the demotion of an Administrator.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractInvitationRaceTest extends DatabaseSetup {

    private static final String PASS = "a fresh passphrase for the guest, 2026 edition!";
    private static final int ROUNDS = Integer.getInteger("rounds", 5);
    private static LockDatabase database;
    private static EntityManagerFactory own;

    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
    }

    private ProcessMemberResponse accepted;
    private byte[] invitation;

    @BeforeEach
    void bigLimits() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "100000");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "100000");
    }

    /** Acceptance held, expiry crossed, renewal blocked, commit. Returns the renewal's answer. */
    private ProcessMemberResponse race(final String name, final String circle, final String inviter) throws Exception {
        return race(name, circle, inviter, circle, inviter);
    }

    private ProcessMemberResponse race(final String name, final String circle0, final String inviter0, final String circle, final String inviter) throws Exception {
        final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(inviter0, name, circle0)));
        assertTrue(invited.isOk(), invited.getReturnMessage());
        final LocalDateTime expire = Utilities.newDate().plusSeconds(5).truncatedTo(ChronoUnit.SECONDS);
        setExpiry(name, expire);

        try (EntityManager em = own.createEntityManager()) {
            try {
                em.getTransaction().begin();
                accepted = manager(em).processMember(accept(name, invited.getInvitation(), PASS));
                assertTrue(accepted.isOk(), accepted.getReturnMessage());
                while (!Utilities.newDate().isAfter(expire.plusSeconds(1))) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
                }
                try (ExecutorService executor = Executors.newFixedThreadPool(1)) {
                    final Future<ProcessMemberResponse> renewal = executor.submit(() -> inOwnTransaction(e -> manager(e).processMember(invite(inviter, name, circle))));
                    BlockedSessions.await(database, 1, 0, renewal);
                    em.getTransaction().commit();
                    return renewal.get(60, TimeUnit.SECONDS);
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    /** A "stays" check: over an invitation made with a Circle the base refuses too (criterion 1, 3). */
    @Test
    void testCirclePath() throws Exception {
        final String name = "race-c-" + UUID.randomUUID();
        final ProcessMemberResponse renewal = race(name, CIRCLE_1_ID, MEMBER_1);
        assertFalse(renewal.isOk(), "renewal reported OK over an accepted account");
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), renewal.getReturnCode(), renewal.getReturnMessage());
        assertEquals("The name became an account while it was invited; try again.", renewal.getReturnMessage());
        assertTrue(loginWith(name, PASS).isOk(), "login after the acceptance");
        assertEquals(1, trustees(name));
    }

    @Test
    void testCircleRenewalOverNoCircleInvitation() throws Exception {
        final String name = "race-x-" + UUID.randomUUID();
        final ProcessMemberResponse renewal = race(name, null, Constants.ADMIN_ACCOUNT, CIRCLE_1_ID, MEMBER_1);
        assertFalse(renewal.isOk(), "renewal reported OK over an accepted account");
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), renewal.getReturnCode(), renewal.getReturnMessage());
        assertEquals("The name became an account while it was invited; try again.", renewal.getReturnMessage());
        assertEquals(0, trustees(name));
        assertTrue(loginWith(name, PASS).isOk(), "login after the acceptance");
    }

    @Test
    void testNoCirclePath() throws Exception {
        final String name = "race-n-" + UUID.randomUUID();
        final ProcessMemberResponse renewal = race(name, null, Constants.ADMIN_ACCOUNT);
        assertFalse(renewal.isOk(), "renewal reported OK over an accepted account");
        assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), renewal.getReturnCode(), renewal.getReturnMessage());
        assertEquals("Cannot create an invitation, as the account already exists.", renewal.getReturnMessage());
        assertEquals(0, trustees(name));
        assertTrue(loginWith(name, PASS).isOk(), "login after the acceptance");
    }

    @Test
    void testTwoRenewals() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            final String name = "race-t-" + UUID.randomUUID();
            final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID)));
            assertTrue(invited.isOk());
            setExpiry(name, Utilities.newDate().minusMinutes(1).truncatedTo(ChronoUnit.SECONDS));
            final CyclicBarrier together = new CyclicBarrier(2);
            final ProcessMemberResponse a;
            final ProcessMemberResponse b;
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessMemberResponse> fa = executor.submit(() -> atTheSameTime(together, em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID))));
                final Future<ProcessMemberResponse> fb = executor.submit(() -> atTheSameTime(together, em -> manager(em).processMember(invite(Constants.ADMIN_ACCOUNT, name, null))));
                a = fa.get(60, TimeUnit.SECONDS);
                b = fb.get(60, TimeUnit.SECONDS);
            }
            assertTrue(a.isOk() ^ b.isOk(), "exactly one: " + a.getReturnMessage() + " | " + b.getReturnMessage());
            final ProcessMemberResponse refused = a.isOk() ? b : a;
            assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertTrue(refused.getReturnMessage().contains("one is pending"), refused.getReturnMessage());
            final byte[] token = a.isOk() ? a.getInvitation() : b.getInvitation();
            final ProcessMemberResponse acc = inOwnTransaction(em -> manager(em).processMember(accept(name, token, PASS)));
            assertTrue(acc.isOk(), "token of the OK one works: " + acc.getReturnMessage());
        }
    }

    @Test
    void testLookAlike() throws Exception {
        final String u = UUID.randomUUID().toString();
        final String name = "kalamata-" + u;
        final String alike = "k\u0430lamata-" + u;
        assertEquals(NameForms.skeleton(name), NameForms.skeleton(alike));
        final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID)));
        assertTrue(invited.isOk(), invited.getReturnMessage());
        final LocalDateTime expire = Utilities.newDate().plusSeconds(5).truncatedTo(ChronoUnit.SECONDS);
        setExpiry(name, expire);
        ProcessMemberResponse renewal;
        try (EntityManager em = own.createEntityManager()) {
            try {
                em.getTransaction().begin();
                assertTrue(manager(em).processMember(accept(name, invited.getInvitation(), PASS)).isOk());
                while (!Utilities.newDate().isAfter(expire.plusSeconds(1))) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
                }
                try (ExecutorService executor = Executors.newFixedThreadPool(1)) {
                    final Future<ProcessMemberResponse> f = executor.submit(() -> inOwnTransaction(e -> manager(e).processMember(invite(MEMBER_1, alike, CIRCLE_1_ID))));
                    BlockedSessions.await(database, 1, 0, f);
                    em.getTransaction().commit();
                    renewal = f.get(60, TimeUnit.SECONDS);
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertTrue(loginWith(name, PASS).isOk());
        assertFalse(renewal.isOk(), "the look-alike renewal over an accepted account was OK");
    }

    @Test
    void testDeletedWhileWaiting() throws Exception {
        final String name = "race-d-" + UUID.randomUUID();
        final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID)));
        assertTrue(invited.isOk());
        setExpiry(name, Utilities.newDate().minusMinutes(1).truncatedTo(ChronoUnit.SECONDS));
        ProcessMemberResponse renewal;
        try (EntityManager em = own.createEntityManager()) {
            try {
                em.getTransaction().begin();
                final ProcessMemberRequest del = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
                del.setAction(Action.DELETE);
                del.setMemberId(invited.getMemberId());
                final ProcessMemberResponse d = manager(em).processMember(del);
                assertTrue(d.isOk(), d.getReturnMessage());
                try (ExecutorService executor = Executors.newFixedThreadPool(1)) {
                    final Future<ProcessMemberResponse> f = executor.submit(() -> inOwnTransaction(e -> manager(e).processMember(invite(MEMBER_1, name, CIRCLE_1_ID))));
                    BlockedSessions.await(database, 1, 0, f);
                    em.getTransaction().commit();
                    renewal = f.get(60, TimeUnit.SECONDS);
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertTrue(renewal.isOk(), "a new invitation over the deleted row: " + renewal.getReturnMessage());
    }

    @Test
    void testHunt() throws Exception {
        final Map<String, Integer> outcomes = new ConcurrentHashMap<>();
        final SecureRandom random = new SecureRandom();
        for (int round = 0; round < ROUNDS * 8; round++) {
            final String name = "hunt-" + UUID.randomUUID();
            final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID)));
            assertTrue(invited.isOk(), invited.getReturnMessage());
            final boolean expired = random.nextBoolean();
            setExpiry(name, expired ? Utilities.newDate().minusMinutes(1).truncatedTo(ChronoUnit.SECONDS) : Utilities.newDate().plusHours(1).truncatedTo(ChronoUnit.SECONDS));
            final CyclicBarrier together = new CyclicBarrier(7);
            final List<Function<EntityManager, ProcessMemberResponse>> work = new ArrayList<>();
            work.add(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID)));
            work.add(em -> manager(em).processMember(invite(Constants.ADMIN_ACCOUNT, name, null)));
            work.add(em -> manager(em).processMember(invite(MEMBER_1, "k\u0430lamata-x" + name, CIRCLE_1_ID)));
            work.add(em -> {
                final ProcessMemberRequest del = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
                del.setAction(Action.DELETE);
                del.setMemberId(invited.getMemberId());
                return manager(em).processMember(del);
            });
            work.add(em -> manager(em).processMember(accept(name, invited.getInvitation(), PASS)));
            work.add(em -> {
                em.createNamedQuery("member.removeExpiredInvitations").setParameter("now", Utilities.newDate()).executeUpdate();
                return new ProcessMemberResponse("swept");
            });
            work.add(em -> {
                final ProcessMemberRequest alter = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
                alter.setAction(Action.ALTER);
                alter.setMemberId(MEMBER_1_ID);
                alter.setMemberRole(random.nextBoolean() ? MemberRole.ADMIN : MemberRole.STANDARD);
                return manager(em).processMember(alter);
            });
            try (ExecutorService executor = Executors.newFixedThreadPool(7)) {
                final List<Future<String>> fs = new ArrayList<>();
                for (int i = 0; i < work.size(); i++) {
                    final int k = i;
                    fs.add(executor.submit(() -> {
                        together.await(30, TimeUnit.SECONDS);
                        try {
                            final ProcessMemberResponse r = inOwnTransaction(work.get(k));
                            return "op" + k + ":" + r.getReturnCode();
                        } catch (Throwable t) {
                            return "op" + k + ":THREW " + t.getClass().getSimpleName() + " " + String.valueOf(t.getMessage()).split("\n")[0];
                        }
                    }));
                }
                for (final Future<String> f : fs) {
                    try {
                        outcomes.merge(f.get(90, TimeUnit.SECONDS), 1, Integer::sum);
                    } catch (TimeoutException e) {
                        outcomes.merge("HANG", 1, Integer::sum);
                        throw e;
                    }
                }
            }
        }
        assertFalse(outcomes.keySet().stream().anyMatch(k -> k.contains("THREW")), outcomes.toString());
    }

    @Test
    void testExpiresWhileWaitingForTheCircle() throws Exception {
        final String name = "race-w-" + UUID.randomUUID();
        final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID)));
        assertTrue(invited.isOk());
        ProcessMemberResponse renewal;
        try (Connection holder = database.dataSource().getConnection(); ExecutorService executor = Executors.newFixedThreadPool(1)) {
            holder.setAutoCommit(false);
            try (PreparedStatement s = holder.prepareStatement("SELECT id FROM eds_circles WHERE external_id = ? FOR UPDATE")) {
                s.setString(1, CIRCLE_1_ID);
                s.executeQuery().close();
            }
            final Future<ProcessMemberResponse> f = executor.submit(() -> inOwnTransaction(e -> manager(e).processMember(invite(MEMBER_1, name, CIRCLE_1_ID))));
            BlockedSessions.await(database, 1, 0, f);
            // The invitation was pending when the request read it; it expires while the request waits.
            setExpiry(name, Utilities.newDate().minusMinutes(1).truncatedTo(ChronoUnit.SECONDS));
            holder.commit();
            renewal = f.get(60, TimeUnit.SECONDS);
        }
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), renewal.getReturnCode(), renewal.getReturnMessage());
        assertEquals("The invitation expired while the request waited; try again.", renewal.getReturnMessage());
        assertTrue(inOwnTransaction(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID))).isOk());
    }

    @Test
    void testLookAlikeNoCircle() throws Exception {
        final String u = UUID.randomUUID().toString();
        final String name = "kalamata-n-" + u;
        final String alike = "k\u0430lamata-n-" + u;
        final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(Constants.ADMIN_ACCOUNT, name, null)));
        assertTrue(invited.isOk(), invited.getReturnMessage());
        final LocalDateTime expire = Utilities.newDate().plusSeconds(5).truncatedTo(ChronoUnit.SECONDS);
        setExpiry(name, expire);
        ProcessMemberResponse renewal;
        try (EntityManager em = own.createEntityManager()) {
            try {
                em.getTransaction().begin();
                assertTrue(manager(em).processMember(accept(name, invited.getInvitation(), PASS)).isOk());
                while (!Utilities.newDate().isAfter(expire.plusSeconds(1))) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
                }
                try (ExecutorService executor = Executors.newFixedThreadPool(1)) {
                    final Future<ProcessMemberResponse> f = executor.submit(() -> inOwnTransaction(e -> manager(e).processMember(invite(Constants.ADMIN_ACCOUNT, alike, null))));
                    BlockedSessions.await(database, 1, 0, f);
                    em.getTransaction().commit();
                    renewal = f.get(60, TimeUnit.SECONDS);
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), renewal.getReturnCode(), renewal.getReturnMessage());
        assertTrue(renewal.getReturnMessage().contains("looks like it"), renewal.getReturnMessage());
        assertTrue(loginWith(name, PASS).isOk(), "the row keeps its name and keys");
        assertFalse(loginWith(alike, PASS).isOk(), "the row was not renamed");
    }

    /**
     * A Trustee is removed, and the removal commits, while an acceptance has read its grant and
     * has not committed: the acceptance can't commit a Trustee on a grant which the removal
     * deleted. It fails as a conflict (the answer of the stone to that is SERVICE_BUSY), the
     * token is not consumed, and a second acceptance gives the account without the room.
     */
    @Test
    void testARemovalWhichCommitsAfterTheAcceptanceReadTheGrantMakesItBusy() throws Exception {
        final String name = "race-r-" + UUID.randomUUID();
        final Throwable failure = acceptanceMeetsChange(name, em -> manager(em).processTrustee(trusteeRequest(Action.REMOVE, MEMBER_3_ID, null)));

        assertFailedAsAConflict(name, failure);
    }

    /** The same, when the change is the demotion of an Administrator who may have issued the invitation. */
    @Test
    void testADemotionWhichCommitsAfterTheAcceptanceReadTheGrantMakesItBusy() throws Exception {
        final ProcessTrusteeResponse promoted = inOwnTransaction(em -> manager(em).processTrustee(trusteeRequest(Action.ALTER, MEMBER_2_ID, TrustLevel.ADMIN)));
        assertTrue(promoted.isOk(), promoted.getReturnMessage());
        final String name = "race-a-" + UUID.randomUUID();
        final Throwable failure = acceptanceMeetsChange(name, em -> manager(em).processTrustee(trusteeRequest(Action.ALTER, MEMBER_2_ID, TrustLevel.READ)));

        assertFailedAsAConflict(name, failure);
    }

    /**
     * Invites a name, holds its acceptance uncommitted after it has read the grant, makes the change in
     * another transaction, which must not wait for the acceptance and commits, and then commits the
     * acceptance.
     *
     * @return What the commit of the acceptance failed with, or null if it did not fail
     */
    private Throwable acceptanceMeetsChange(final String name, final Function<EntityManager, ProcessTrusteeResponse> change) throws Exception {
        final ProcessMemberResponse invited = inOwnTransaction(em -> manager(em).processMember(invite(MEMBER_1, name, CIRCLE_1_ID)));
        assertTrue(invited.isOk(), invited.getReturnMessage());
        invitation = invited.getInvitation();
        assertEquals(1, grantsOf(name), "the grant exists before the change");
        Throwable failure = null;
        try (ExecutorService executor = Executors.newFixedThreadPool(1)) {
            try (EntityManager em = own.createEntityManager()) {
                try {
                    em.getTransaction().begin();
                    final ProcessMemberResponse held = manager(em).processMember(accept(name, invitation, PASS));
                    assertTrue(held.isOk(), held.getReturnMessage());
                    final Future<ProcessTrusteeResponse> changing = executor.submit(() -> inOwnTransaction(change));
                    assertFalse(BlockedSessions.await(database, 1, 0, changing), "the change waited for the acceptance");
                    final ProcessTrusteeResponse changed = changing.get(60, TimeUnit.SECONDS);
                    assertTrue(changed.isOk(), changed.getReturnMessage());
                    assertEquals(0, grantsOf(name), "the change deleted the grant");
                    try {
                        em.getTransaction().commit();
                    } catch (RuntimeException e) {
                        failure = e;
                    }
                } finally {
                    if (em.getTransaction().isActive()) {
                        em.getTransaction().rollback();
                    }
                }
            }
        }
        return failure;
    }

    private void assertFailedAsAConflict(final String name, final Throwable failure) throws Exception {
        assertNotNull(failure, "the acceptance committed a Trustee on a grant which was deleted");
        assertTrue(ConflictFailures.isConflict(failure), "not a conflict of the kind which the stone answers as busy: " + failure);
        assertEquals(0, trustees(name), "no Trustee row of the invited account");

        // The token is not consumed: the account is still pending, and the second acceptance gives it without the room.
        final ProcessMemberResponse again = inOwnTransaction(em -> manager(em).processMember(accept(name, invitation, PASS)));
        assertTrue(again.isOk(), again.getReturnMessage());
        assertEquals(0, trustees(name));
        assertTrue(loginWith(name, PASS).isOk(), "login after the second acceptance");
    }

    private static ProcessTrusteeRequest trusteeRequest(final Action action, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(action);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        return request;
    }

    private long grantsOf(final String name) throws SQLException {
        try (Connection c = database.dataSource().getConnection(); PreparedStatement s = c.prepareStatement(
                "SELECT COUNT(*) FROM eds_invitations i JOIN eds_members m ON i.member_id = m.id WHERE m.name = ?")) {
            s.setString(1, name);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new SQLException("no row for the count");
                }
                return r.getLong(1);
            }
        }
    }

    private static ProcessMemberResponse atTheSameTime(final CyclicBarrier together, final Function<EntityManager, ProcessMemberResponse> work) throws Exception {
        together.await(30, TimeUnit.SECONDS);
        return inOwnTransaction(work);
    }

    private ManagementBean manager(final EntityManager em) {
        return prepareManagementBean(em, settings);
    }

    private long trustees(final String name) throws SQLException {
        try (Connection c = database.dataSource().getConnection(); PreparedStatement s = c.prepareStatement(
                "SELECT COUNT(*) FROM eds_trustees t JOIN eds_members m ON t.member_id = m.id WHERE m.name = ?")) {
            s.setString(1, name);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new SQLException("no row for the count");
                }
                return r.getLong(1);
            }
        }
    }

    private static void setExpiry(final String name, final LocalDateTime when) throws SQLException {
        try (Connection c = database.dataSource().getConnection()) {
            c.setAutoCommit(false);
            long id;
            try (PreparedStatement s = c.prepareStatement("UPDATE eds_members SET invitation_expire = ? WHERE name = ?")) {
                s.setTimestamp(1, Timestamp.valueOf(when));
                s.setString(2, name);
                assertEquals(1, s.executeUpdate());
            }
            try (PreparedStatement s = c.prepareStatement("SELECT id FROM eds_members WHERE name = ?")) {
                s.setString(1, name);
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next()) {
                        throw new SQLException("no member named " + name);
                    }
                    id = r.getLong(1);
                }
            }
            Seals.resealMember(c, id);
            c.commit();
        }
    }

    private ProcessMemberResponse loginWith(final String name, final String pass) {
        return inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
            request.setCredential(pass.getBytes(StandardCharsets.UTF_8));
            request.setAction(Action.LOGIN);
            return manager(em).processMember(request);
        });
    }

    private static ProcessMemberRequest invite(final String inviter, final String name, final String circleId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, inviter);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(circleId);
        request.setTrustLevel(circleId == null ? null : TrustLevel.READ);
        return request;
    }

    private static ProcessMemberRequest accept(final String name, final byte[] token, final String passphrase) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(name);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token.clone());
        request.setNewCredential(passphrase.getBytes(StandardCharsets.UTF_8));
        return request;
    }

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
}
