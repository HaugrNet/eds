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

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.Externable;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.Sealed;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;

/**
 * <p>What the tests share which send real requests, each in a transaction of
 * its own, to a database of their own, as they commit: the requests they send,
 * the step of the job which replaces the MasterKey for one row, and the look at
 * a row as another request reads it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractCommittedRequestsTest extends DatabaseSetup {

    /** How long a request may take, in seconds. */
    protected static final int WAIT_SECONDS = 60;
    /** How long the step of the job waits for a lock here before it gives up, in milliseconds; it must not wait at all. */
    private static final long SHORT_WAIT = 2000;

    private static LockDatabase database;

    /** A Member, who is a Trustee with the level WRITE of a Circle of the first Member, both made for one test. */
    protected record Scene(String name, String memberId, long member, String circleId, long circle, long trustee) {
    }

    /**
     * Sets the database the tests run on.
     *
     * @param lockDatabase The database, which is removed after the tests of the class
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
    }

    /** Counted attempts lock the row of the Member at each login, and another class of the JVM may have left them on. */
    @BeforeEach
    void countNoAttempts() {
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "0");
    }

    protected static LockDatabase database() {
        return database;
    }

    @AfterAll
    static void removeTheDatabase() throws SQLException {
        final LockDatabase used = database;
        database = null;
        if (used != null) {
            used.factory().close();
            used.drop();
        }
    }

    /** Runs the work in a transaction of its own, which is committed, but for a request which was refused: that is rolled back, as the stone does. */
    protected static <T> T inTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = database.factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                if (!(result instanceof final EDSResponse response) || response.isOk()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                rollbackIfActive(em);
            }
        }
    }

    protected static void rollbackIfActive(final EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
    }

    /**
     * Runs the request while the work of another transaction is open, which is committed afterwards.
     *
     * @param work    What the other transaction has done
     * @param waits   Whether the request must wait for the other transaction; if not, it must end while that one is open
     * @param request The request, which has a transaction of its own
     * @return The answer of the request
     */
    protected static <T> T beside(final Consumer<EntityManager> work, final boolean waits, final Callable<T> request) throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager em = database.factory().createEntityManager()) {
            final Future<T> answer;
            em.getTransaction().begin();
            try {
                work.accept(em);
                em.flush();
                answer = executor.submit(request);
                if (waits) {
                    BlockedSessions.awaitStrict(database, 1, answer);
                } else {
                    answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
                }
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }

            return answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    protected static void awaitLatch(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS), "What is waited for came.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    protected static <T extends EDSResponse> T ok(final T response) {
        assertTrue(response.isOk(), response.getReturnMessage());

        return response;
    }

    /** The request in the given transaction, which is left open. */
    protected ProcessMemberResponse send(final EntityManager em, final ProcessMemberRequest request) {
        return prepareManagementBean(em, settings).processMember(request);
    }

    protected ProcessDataResponse send(final EntityManager em, final ProcessDataRequest request) {
        return prepareShareBean(em, settings).processData(request);
    }

    protected ProcessCircleResponse send(final EntityManager em, final ProcessCircleRequest request) {
        return prepareManagementBean(em, settings).processCircle(request);
    }

    protected ProcessTrusteeResponse send(final EntityManager em, final ProcessTrusteeRequest request) {
        return prepareManagementBean(em, settings).processTrustee(request);
    }

    protected ProcessMemberResponse send(final ProcessMemberRequest request) {
        return inTransaction(em -> send(em, request));
    }

    protected ProcessDataResponse send(final ProcessDataRequest request) {
        return inTransaction(em -> send(em, request));
    }

    protected static ProcessMemberRequest member(final String account, final Action action, final Consumer<ProcessMemberRequest> more) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(action);
        more.accept(request);

        return request;
    }

    protected static ProcessDataRequest data(final Action action, final String dataId, final Consumer<ProcessDataRequest> more) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(dataId);
        more.accept(request);

        return request;
    }

    protected static ProcessCircleRequest circle(final Action action, final String circleId, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setCircleName(name);

        return request;
    }

    protected static ProcessTrusteeRequest trustee(final String account, final Action action, final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);

        return request;
    }

    protected static ProcessMemberRequest invitation(final String inviter, final String name, final String circleId) {
        return member(inviter, Action.INVITE, request -> {
            request.setNewAccountName(name);
            request.setCircleId(circleId);
            request.setTrustLevel(TrustLevel.READ);
        });
    }

    /** A new Circle of the first Member, in which the other has the level; its ID. */
    protected String newCircle(final String name, final String memberId, final TrustLevel level) {
        return inTransaction(em -> {
            final String circleId = ok(send(em, circle(Action.CREATE, null, name))).getCircleId();
            ok(send(em, trustee(MEMBER_1, Action.ADD, circleId, memberId, level)));

            return circleId;
        });
    }

    /** A new account with the passphrase of the tests, as it is once its Member has chosen it; its ID. */
    protected String newMember(final String name) {
        return inTransaction(em -> {
            final String id = ok(send(em, member(Constants.ADMIN_ACCOUNT, Action.CREATE, request -> {
                request.setNewAccountName(name);
                request.setNewCredential(credentialOf(name));
            }))).getMemberId();
            new CommonDao(em).find(MemberEntity.class, id).setMustChangePassphrase(false);

            return id;
        });
    }

    protected Scene newScene(final String name) {
        final String memberId = newMember("held " + name);
        final String circleId = newCircle("Circle of " + name, memberId, TrustLevel.WRITE);

        return new Scene("held " + name, memberId, idOf(MemberEntity.class, memberId), circleId, idOf(CircleEntity.class, circleId),
                inTransaction(em -> new CommonDao(em).findTrusteeByCircleAndMember(circleId, memberId).getId()));
    }

    /** A new folder in the root of the first Circle; its ID. */
    protected String newFolder(final String name) {
        return ok(send(data(Action.ADD, null, request -> {
            request.setCircleId(CIRCLE_1_ID);
            request.setDataName(name);
            request.setTypeName(Constants.FOLDER_TYPENAME);
        }))).getDataId();
    }

    protected byte[] session(final String account) {
        return ok(send(member(account, Action.LOGIN, request -> { }))).getSession();
    }

    /** The request in a transaction of its own; it gives "ok", or why it was refused. */
    protected static Callable<String> answer(final Function<EntityManager, EDSResponse> request) {
        return () -> {
            final EDSResponse response = inTransaction(request);

            return response.isOk() ? "ok" : response.getReturnMessage();
        };
    }

    /** Loads the next MasterKey beside the current one, as a replacement does. */
    protected static void loadTheNextMasterKey() {
        final MasterKey masterKey = MasterKey.getInstance();
        assertTrue(masterKey.addVersion(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 2, masterKey.getKcv()));
    }

    /** The step of the job which waits for one row, in a transaction of its own. */
    protected void rewrapHeld(final MasterKeyRotationManager.StaleRow row, final int version) {
        inTransaction(em -> {
            new MasterKeyRotationManager(settings, em).rewrapHeld(row, version);
            return row;
        });
    }

    /**
     * The job which replaces the MasterKey seals the row anew with the next MasterKey, in the step which passes over the
     * rows it can't have, and then with the current one, so the other tests can read it, in the step which waits for
     * one row.
     *
     * @return The seal of the row afterwards, which begins with the version of the MasterKey
     */
    protected <E extends EDSEntity & Sealed> String sealAnew(final MasterKeyRotationManager.Table table, final Class<E> entity, final long id) {
        loadTheNextMasterKey();
        assertEquals(1, inTransaction(em -> {
            new CommonDao(em).limitLockWait(SHORT_WAIT);
            return new MasterKeyRotationManager(settings, em).rewrap(table, 2, id - 1, 1).changed();
        }).intValue(), "The step passed the row over.");
        assertEquals(2, RowSeal.versionOf(assertLoads("the job", entity, id)));
        rewrapHeld(new MasterKeyRotationManager.StaleRow(table, id, "the row"), 1);
        final String seal = assertLoads("the job", entity, id);
        assertEquals(1, RowSeal.versionOf(seal));

        return seal;
    }

    /** The internal ID of the row of the external one. */
    protected static long idOf(final Class<? extends Externable> entity, final String externalId) {
        return inTransaction(em -> new CommonDao(em).find(entity, externalId).getId());
    }

    /** The row is loaded as another request does, which fails if its seal doesn't hold; its seal, which begins with the version of the MasterKey. */
    protected static <E extends EDSEntity & Sealed> String assertLoads(final String after, final Class<E> entity, final long id) {
        return inTransaction(em -> {
            final E row = em.find(entity, id);
            assertEquals(Boolean.TRUE, row.isSealed(), "The seal of the row after: " + after);

            return row.getRowMac();
        });
    }
}
