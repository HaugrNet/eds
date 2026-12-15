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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The take-over of a new MasterKey ends the invitations which were not accepted. An acceptance which holds the
 * row of its Member while the take-over reads the pending ones is the real one, held uncommitted until the take-over
 * waits for the row; there is no clock and no hook: the wait for the row is the synchronization point. Each test has
 * a database of its own, as the take-over is committed to it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractMasterKeyFlipInvitationRaceTest extends DatabaseSetup {

    private static final String PASS = "a fresh passphrase for the guest, 2026 edition!";
    private static final String GUEST = "flip-guest";
    private static final String MARKER = "SELECT private_key FROM eds_members WHERE name = ?";
    private static final String EXPIRY = "SELECT invitation_expire FROM eds_members WHERE name = ?";
    private static final int NEXT = 2;

    private LockDatabase database;
    private byte[] token;

    /**
     * Makes the database of a test, with the test data.
     *
     * @return The database
     * @throws SQLException if it can't be made
     */
    abstract LockDatabase freshDatabase() throws SQLException;

    @BeforeEach
    void inviteAndSealWithTheNextVersion() throws SQLException {
        database = freshDatabase();
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "100000");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "100000");
        final ProcessMemberResponse invited = inTransaction(em -> manager(em).processMember(invite()));
        assertTrue(invited.isOk(), invited.getReturnMessage());
        token = invited.getInvitation();

        MasterKey.getInstance().setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKeyRotationRequest start = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
        assertTrue(inTransaction(em -> manager(em).masterKeyRotation(start)).isOk());
        // What is written from now on is sealed with the next version, as the job makes the stone do.
        MasterKey.setNewerDelayMillis(0);
        MasterKey.getInstance().writeNewer(NEXT);
        for (final MasterKeyRotationManager.Table table : MasterKeyRotationManager.Table.values()) {
            long after = 0;
            while (after >= 0) {
                final long from = after;
                final MasterKeyRotationManager.Pass pass = inTransaction(em -> new MasterKeyRotationManager(settings, em).rewrap(table, NEXT, from, 100));
                assertEquals(0, pass.failed(), table.name());
                after = pass.last();
            }
        }
        final Boolean renewed = inTransaction(em -> new MasterKeyRotationManager(settings, em).renewManifest(NEXT));
        assertTrue(renewed);
        final Long stale = inTransaction(em -> new MasterKeyRotationManager(settings, em).stale(NEXT));
        assertEquals(0L, stale.longValue());
    }

    @AfterEach
    void forgetTheNextVersion() {
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.setNewerDelayMillis(MasterKey.DEFAULT_NEWER_DELAY_MILLIS);
        if (database != null) {
            database.factory().close();
        }
    }

    @Test
    void testAnAcceptanceWhichCommitsWhileTheTakeOverEndsTheInvitationsIsNotUndone() throws Exception {
        final MasterKeyRotationManager.Outcome outcome;
        try (EntityManager held = database.factory().createEntityManager(); ExecutorService executor = Executors.newFixedThreadPool(1)) {
            held.getTransaction().begin();
            try {
                final ProcessMemberResponse accepted = manager(held).processMember(accept());
                assertTrue(accepted.isOk(), accepted.getReturnMessage());
                final Future<MasterKeyRotationManager.Outcome> flip = executor.submit(() -> inTransaction(em -> new MasterKeyRotationManager(settings, em).flip(NEXT)));
                awaitBlocked(flip);
                held.getTransaction().commit();
                outcome = flip.get(60, TimeUnit.SECONDS);
            } finally {
                if (held.getTransaction().isActive()) {
                    held.getTransaction().rollback();
                }
            }
        }
        MasterKey.getInstance().switchTo(NEXT);

        assertEquals(MasterKeyRotationManager.Outcome.FLIPPED, outcome);
        assertNotEquals(CredentialType.INVITATION.name(), valueOf(MARKER));
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, GUEST);
        login.setCredential(PASS.getBytes(StandardCharsets.UTF_8));
        login.setAction(Action.LOGIN);
        assertTrue(inTransaction(em -> manager(em).processMember(login)).isOk(), "login with the accepted passphrase");
        final FetchCircleRequest fetch = prepareRequest(FetchCircleRequest.class, GUEST);
        fetch.setCredential(PASS.getBytes(StandardCharsets.UTF_8));
        final FetchCircleResponse circles = inTransaction(em -> manager(em).fetchCircles(fetch));
        assertTrue(circles.isOk(), circles.getReturnMessage());
        assertTrue(circles.getCircles().stream().anyMatch(circle -> CIRCLE_1_ID.equals(circle.getCircleId())), "the invited Circle opens");
    }

    @Test
    void testAnInvitationWhichIsPendingAtTheTakeOverEnds() {
        final LocalDateTime before = Utilities.newDate();

        final MasterKeyRotationManager.Outcome outcome = inTransaction(em -> new MasterKeyRotationManager(settings, em).flip(NEXT));
        MasterKey.getInstance().switchTo(NEXT);

        assertEquals(MasterKeyRotationManager.Outcome.FLIPPED, outcome);
        assertEquals(CredentialType.INVITATION.name(), valueOf(MARKER));
        assertFalse(Timestamp.valueOf(valueOf(EXPIRY)).toLocalDateTime().isAfter(Utilities.newDate()), "the expiry is the take-over");
        assertFalse(Timestamp.valueOf(valueOf(EXPIRY)).toLocalDateTime().isBefore(before.minusSeconds(1)), "the expiry was set now");
        assertFalse(inTransaction(em -> manager(em).processMember(accept())).isOk(), "the ended invitation is refused");
    }

    private ManagementBean manager(final EntityManager em) {
        return prepareManagementBean(em, settings);
    }

    private <T> T inTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = database.factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                if (!em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private String valueOf(final String statement) {
        try (Connection c = database.dataSource().getConnection(); PreparedStatement s = c.prepareStatement(statement)) {
            s.setString(1, GUEST);
            try (ResultSet r = s.executeQuery()) {
                if (r.next()) {
                    return r.getString(1);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("no member named " + GUEST);
    }

    private static ProcessMemberRequest invite() {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.INVITE);
        request.setNewAccountName(GUEST);
        request.setCircleId(CIRCLE_1_ID);
        request.setTrustLevel(TrustLevel.READ);
        return request;
    }

    private ProcessMemberRequest accept() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(GUEST);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token.clone());
        request.setNewCredential(PASS.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private void awaitBlocked(final Future<?> request) throws SQLException {
        final long until = System.currentTimeMillis() + 20_000;
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(LockSql.BLOCKED_SESSIONS_NAMED.text(database.dialect()))) {
            statement.setString(1, database.sessionName());
            while (System.currentTimeMillis() < until) {
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next() && (result.getLong(1) >= 1)) {
                        return;
                    }
                }
                if (request.isDone()) {
                    return;
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
        }
        fail("The take-over didn't come to wait for the row.");
    }
}
