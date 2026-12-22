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

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import org.junit.jupiter.api.Test;

/**
 * <p>A request to rotate a Circle Secret does nothing, and says so, while the rotation of the Circle is due or under
 * way, or its Circle Secret was made less than 10 minutes ago. The date of the rotation is not touched and no secret
 * is handed over, so a request can't keep a rotation, and its claim, going; the rotations which the stone makes due
 * itself, and the retry of a failed rotation, are not held back.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RotationCooldownTest extends RotationFixture {

    private static final Duration OLD = Duration.ofMinutes(11);

    /** Asks for the rotation of the Circle as the account, as it is: the Circle Secret is not made older first. */
    private ProcessCircleResponse ask(final String account, final String circleId) {
        entityManager.clear();
        return bean().processCircle(rotateRequest(account, circleId));
    }

    private List<Long> keyIds(final String circleId) {
        return keys(circleId).stream().map(KeyEntity::getId).toList();
    }

    /** Runs the rotation the last request handed the secrets to, to its end. */
    private void rotate(final String circleId) {
        final CircleRotations.Handoff handoff = CircleRotations.pending(internalId(circleId));
        assertNotNull(handoff, "The request should have handed the secrets over.");
        new RotationBean(entityManager, mine, null).rotate(handoff);
        entityManager.flush();
        entityManager.clear();
    }

    private void setDue(final String circleId, final LocalDateTime due) {
        final CircleEntity circle = circle(circleId);
        circle.setRotateCircleKeyDue(due);
        save(circle);
        entityManager.flush();
        entityManager.clear();
    }

    /** A room whose Circle Secret is old enough, rotated once on request and ended: its secret is young again. */
    private String rotatedRoom(final String name) {
        final String room = room(name);
        age(room, OLD);
        final ProcessCircleResponse first = ask(MEMBER_1, room);
        assertTrue(first.isOk(), first.getReturnMessage());
        assertTrue(first.getReturnMessage().contains("is being rotated"), first.getReturnMessage());
        assertTrue(offered(room));
        rotate(room);
        return room;
    }

    /** The second ask within the cooldown starts no job, hands nothing over and leaves the date and the keys as they are. */
    @Test
    void testASecondAskWithinTheCooldownStartsNoJobAndKeepsTheDate() {
        final String room = rotatedRoom("testASecondAskWithinTheCooldownStartsNoJobAndKeepsTheDate");
        CircleRotations.forget(internalId(room));
        final LocalDateTime due = circle(room).getRotateCircleKeyDue();
        final List<Long> keys = keyIds(room);
        assertTrue(due.isAfter(Utilities.newDate().plusDays(364)), "The date is a period from the end.");

        final ProcessCircleResponse second = ask(MEMBER_1, room);

        assertTrue(second.isOk(), second.getReturnMessage());
        assertTrue(second.getReturnMessage().contains("less than 10 minutes"), second.getReturnMessage());
        assertFalse(offered(room));
        assertEquals(due, circle(room).getRotateCircleKeyDue());
        assertEquals(keys, keyIds(room));
    }

    /** Once the secret is 10 minutes old a request starts a rotation again. */
    @Test
    void testAnAskAfterTheCooldownStartsARotation() {
        final String room = rotatedRoom("testAnAskAfterTheCooldownStartsARotation");
        CircleRotations.forget(internalId(room));
        age(room, OLD);

        final ProcessCircleResponse second = ask(MEMBER_1, room);

        assertTrue(second.getReturnMessage().contains("is being rotated"), second.getReturnMessage());
        assertTrue(offered(room));
        assertFalse(circle(room).getRotateCircleKeyDue().isAfter(Utilities.newDate()));
    }

    /** A Circle which is due is asked for in vain: its date stays as it was and nothing is handed over. */
    @Test
    void testAnAskForACircleWhichIsDueKeepsTheDate() {
        final String room = room("testAnAskForACircleWhichIsDueKeepsTheDate");
        age(room, OLD);
        final LocalDateTime due = Utilities.newDate().minusDays(3).withNano(0);
        setDue(room, due);

        final ProcessCircleResponse response = ask(MEMBER_1, room);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains("due already"), response.getReturnMessage());
        assertEquals(due, circle(room).getRotateCircleKeyDue());
        assertFalse(offered(room));
    }

    /** While a rotation runs (a RETIRING secret exists) a request leaves the date alone, says so, and keeps nothing. */
    @Test
    void testAnAskWhileARotationRunsKeepsTheDate() {
        final String room = room("testAnAskWhileARotationRunsKeepsTheDate");
        begin(room);
        final LocalDateTime far = Utilities.newDate().plusDays(30).withNano(0);
        setDue(room, far);
        CircleRotations.forget(internalId(room));

        final ProcessCircleResponse response = ask(MEMBER_1, room);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains("has not ended"), response.getReturnMessage());
        assertFalse(response.getReturnMessage().contains("kept"), response.getReturnMessage());
        assertEquals(far, circle(room).getRotateCircleKeyDue());
        assertFalse(offered(room));
    }

    /** The Stone Administrator is turned down in the same way. */
    @Test
    void testTheStoneAdministratorIsNotExempt() {
        final String room = rotatedRoom("testTheStoneAdministratorIsNotExempt");
        CircleRotations.forget(internalId(room));
        final LocalDateTime due = circle(room).getRotateCircleKeyDue();
        final List<Long> keys = keyIds(room);

        final ProcessCircleResponse response = ask(Constants.ADMIN_ACCOUNT, room);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains("less than 10 minutes"), response.getReturnMessage());
        assertEquals(due, circle(room).getRotateCircleKeyDue());
        assertEquals(keys, keyIds(room));
        assertFalse(offered(room));
    }

    /** A Trustee who is removed makes the Circle due at once, whatever the age of its secret: that is not held back. */
    @Test
    void testARemovalWithinTheCooldownStillMakesTheCircleDue() {
        final String room = rotatedRoom("testARemovalWithinTheCooldownStillMakesTheCircleDue");
        CircleRotations.forget(internalId(room));
        final String dataId = add(MEMBER_1, room, "object");

        final ProcessTrusteeRequest remove = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        remove.setAction(Action.REMOVE);
        remove.setCircleId(room);
        remove.setMemberId(MEMBER_3_ID);
        assertTrue(bean().processTrustee(remove).isOk());

        entityManager.flush();
        entityManager.clear();
        assertTrue(circle(room).isRotationDue(Utilities.newDate()));
        assertTrue(read(MEMBER_2, dataId).isOk());
        assertTrue(offered(room), "A read by a Trustee offers the rotation which the removal made due.");
    }

    /** The retry of a rotation which failed is the back-off of the job: the cooldown of a request doesn't hold it back. */
    @Test
    void testAFailedRotationIsRetriedWithoutTheCooldown() {
        final String room = room("testAFailedRotationIsRetriedWithoutTheCooldown");
        final String dataId = add(MEMBER_1, room, "object");
        age(room, OLD);
        final AtomicBoolean fails = new AtomicBoolean(true);
        final long circle = internalId(room);
        final RotationBean failing = new RotationBean(entityManager, mine, null) {
            @Override
            RotationManager.Outcome rounds(final RotationManager.Rotation rotation, final long started, final Set<String> swept) {
                if (fails.get()) {
                    throw new IllegalStateException("The rounds fail, for the test.");
                }
                return super.rounds(rotation, started, swept);
            }
        };

        assertTrue(ask(MEMBER_1, room).getReturnMessage().contains("is being rotated"));
        failing.rotate(CircleRotations.pending(circle));
        assertTrue(CircleRotations.isWaiting(circle));

        CircleRotations.stopWaitingHere(circle);
        fails.set(false);
        entityManager.clear();
        assertTrue(read(MEMBER_1, dataId).isOk());
        assertTrue(offered(room), "The retry is offered by a read, although the request was made a moment ago.");
        failing.rotate(CircleRotations.pending(circle));
        entityManager.clear();
        assertFalse(CircleRotations.isRunning(circle));
    }
}
