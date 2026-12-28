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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>The deletion of an account and what is like it, while another transaction
 * holds a row which it needs: what is decided under the locks, what is held
 * meanwhile, and the order in which the Circles are locked.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractEndOfAnAccountTest extends AbstractCommittedRequestsTest {

    /** The other Trustee leaves the Circle, or deletes the own account, while the deletion waits for the Circle: now the account is the last Trustee, which it was not before. */
    @ParameterizedTest
    @CsvSource({"REMOVE,false", "REMOVE,true", "DELETE,false", "DELETE,true"})
    void testWhoIsTheLastTrusteeIsDecidedUnderTheLockOfTheCircle(final Action leaves, final boolean leaveCircles) throws Exception {
        final String about = "last " + leaves + ' ' + leaveCircles;
        final String other = "other " + about;
        final String otherId = newMember(other);
        final String name = "target " + about;
        final String memberId = newMember(name);
        final String circleId = newCircle("Circle of the " + about, memberId, TrustLevel.ADMIN);
        ok(inTransaction(em -> send(em, trustee(MEMBER_1, Action.ADD, circleId, otherId, TrustLevel.ADMIN))));
        ok(inTransaction(em -> send(em, trustee(name, Action.REMOVE, circleId, MEMBER_1_ID, null))));
        final Consumer<EntityManager> left = (leaves == Action.REMOVE)
                ? em -> ok(send(em, trustee(other, Action.REMOVE, circleId, otherId, null)))
                : em -> ok(send(em, member(other, Action.DELETE, request -> { })));

        final EDSResponse answer = beside(left, true, () -> inTransaction(em -> send(em, member(Constants.ADMIN_ACCOUNT, Action.DELETE, request -> {
            request.setMemberId(memberId);
            request.setLeaveCircles(leaveCircles);
        }))));

        assertEquals(leaveCircles, answer.isOk(), answer.getReturnMessage());
        assertTrue(answer.getReturnMessage().contains(leaveCircles ? "Left without a Member" : "is the last Member of"), answer.getReturnMessage());
        final int trustees = inTransaction(em -> new CommonDao(em).findTrusteesByCircle(circleId).size());
        assertEquals(leaveCircles ? 0 : 1, trustees);
    }

    /** The end of an account can't be undone: the passphrase which asked for it must still be the one of the account once the request has waited for it. */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"DELETE", "INVALIDATE"})
    void testAPassphraseWhichWasChangedMeanwhileDoesNotEndTheAccount(final Action action) throws Exception {
        final Scene scene = newScene("new passphrase " + action);
        final byte[] fresh = "Quartz-Lantern-Mosaic-Thunder-9".getBytes(StandardCharsets.UTF_8);

        final EDSResponse answer = beside(em -> ok(send(em, member(scene.name(), Action.UPDATE, request -> request.setNewCredential(fresh.clone())))), true,
                () -> inTransaction(em -> send(em, member(scene.name(), action, request -> { }))));

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), answer.getReturnCode(), answer.getReturnMessage());
        ok(send(member(scene.name(), Action.LOGIN, request -> request.setCredential(fresh.clone()))));
        assertEquals(1, inTransaction(em -> new CommonDao(em).findTrusteesByCircle(scene.circleId()).stream().filter(row -> row.getId() == scene.trustee()).toList()).size());
    }

    /** An administrator may not invalidate the own account, also one who became it while the request waited. */
    @Test
    void testWhoBecameAnAdministratorMeanwhileDoesNotInvalidateTheAccount() throws Exception {
        final Scene scene = newScene("administrator meanwhile");

        final EDSResponse answer = beside(em -> ok(send(em, member(Constants.ADMIN_ACCOUNT, Action.ALTER, request -> {
            request.setMemberId(scene.memberId());
            request.setMemberRole(MemberRole.ADMIN);
        }))), true, () -> inTransaction(em -> send(em, member(scene.name(), Action.INVALIDATE, request -> { }))));

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), answer.getReturnCode(), answer.getReturnMessage());
        ok(send(member(scene.name(), Action.LOGIN, request -> { })));
    }

    /** The wait for the writes of the Member may be long, and the Stone Administrator can do other things meanwhile. */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"DELETE", "ALTER"})
    void testTheRowOfTheStoneAdministratorIsFreeWhileTheyWaitForTheMember(final Action action) throws Exception {
        final Scene scene = newScene("waited for " + action);
        final long administrator = inTransaction(em -> new CommonDao(em).find(MemberEntity.class, ADMIN_ID).getId());
        final ProcessMemberRequest request = member(Constants.ADMIN_ACCOUNT, action, asked -> {
            asked.setMemberId(scene.memberId());
            asked.setMemberRole((action == Action.ALTER) ? MemberRole.ADMIN : null);
        });

        assertFreeMeanwhile(em -> assertTrue(new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, scene.member()))),
                request, dao -> dao.lockMemberIfThere(administrator));
    }

    /** Two which lock the same Circles take the one with the lower ID first: while it is held, the other one is free. */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"DELETE", "INVALIDATE", "REKEY"})
    void testTheCirclesOfAnAccountAreLockedInTheOrderOfTheirIds(final Action action) throws Exception {
        final Scene scene = newScene("in order " + action);
        final long later = idOf(CircleEntity.class, newCircle("Later Circle in order " + action, scene.memberId(), TrustLevel.WRITE));
        assertTrue(scene.circle() < later, "The second Circle has the higher ID.");

        assertFreeMeanwhile(em -> assertTrue(new CommonDao(em).lockCircleIfThere(scene.circle())),
                member(scene.name(), action, request -> { }), dao -> dao.lockCircleIfThere(later));
    }

    /**
     * A copy holds the Trustee rows of its two Circles in the order of their IDs. The Member joined the Circle with the higher ID
     * first, so an end of the account which takes the rows by their Circles has the other order. The row the copy needs last is
     * held until both wait: the end of the account, which came first, gets it, and the copy finds the Member gone.
     */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"DELETE", "INVALIDATE"})
    void testTheTrusteeRowsOfAnAccountAreTakenInTheOrderOfTheirIds(final Action action) throws Exception {
        final String name = "copies " + action;
        final String memberId = newMember(name);
        final String lower = newCircle("Lower Circle " + action, MEMBER_2_ID, TrustLevel.READ);
        final String higher = newCircle("Higher Circle " + action, memberId, TrustLevel.WRITE);
        ok(inTransaction(em -> send(em, trustee(MEMBER_1, Action.ADD, lower, memberId, TrustLevel.WRITE))));
        final String dataId = ok(send(data(Action.ADD, null, request -> {
            request.setCircleId(higher);
            request.setDataName("copied");
            request.setData(generateData(300));
        }))).getDataId();
        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, name);
        copy.setAction(Action.COPY);
        copy.setDataId(dataId);
        copy.setTargetCircleId(lower);

        try (ExecutorService executor = Executors.newFixedThreadPool(2); EntityManager em = database().factory().createEntityManager()) {
            final Future<String> ended;
            final Future<String> copied;
            em.getTransaction().begin();
            try {
                final CommonDao dao = new CommonDao(em);
                assertTrue(dao.lockOneOfManyTrustees(dao.findTrusteeByCircleAndMember(lower, memberId)));
                ended = executor.submit(answer(other -> send(other, member(name, action, request -> { }))));
                BlockedSessions.awaitStrict(database(), 1, ended);
                copied = executor.submit(answer(other -> send(other, copy)));
                BlockedSessions.awaitStrict(database(), 2, copied);
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }

            assertEquals("ok", ended.get(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(AbstractManager.NO_LONGER_PERMITTED, copied.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** The request waits for what is held; another transaction gets its lock while it does, and the request succeeds afterwards. */
    private void assertFreeMeanwhile(final Consumer<EntityManager> held, final ProcessMemberRequest request, final Predicate<CommonDao> free) throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager em = database().factory().createEntityManager()) {
            final Future<String> answer;
            em.getTransaction().begin();
            try {
                held.accept(em);
                answer = executor.submit(answer(other -> send(other, request)));
                BlockedSessions.awaitStrict(database(), 1, answer);
                final boolean got = inTransaction(other -> {
                    final CommonDao dao = new CommonDao(other);
                    final long before = dao.limitLockWait(LockTimeout.millis() / 10);
                    try {
                        return free.test(dao);
                    } finally {
                        dao.restoreLockWait(before);
                    }
                });
                assertTrue(got, "The row is there, and free.");
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }

            assertEquals("ok", answer.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }
}
