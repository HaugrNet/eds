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

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.managers.StatusManager;
import net.haugr.eds.core.rotation.CircleRotations;
import org.junit.jupiter.api.Test;

/**
 * <p>A rotation of a Circle Secret which ends in an exception isn't offered again by every request of a Trustee:
 * the Circle waits, longer for each failure in a row, and the status counts the Circles which wait.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RotationFailureWaitTest extends RotationFixture {

    private static final int REQUESTS = 5;

    /** A job whose rounds end in an exception, as one does when the database fails meanwhile. */
    private RotationBean failing(final AtomicBoolean fails, final AtomicInteger jobs) {
        return new RotationBean(entityManager, mine, null) {
            @Override
            RotationManager.Outcome rounds(final RotationManager.Rotation rotation, final long started, final Set<String> swept) {
                jobs.incrementAndGet();
                if (fails.get()) {
                    throw new IllegalStateException("The rounds fail, for the test.");
                }
                return super.rounds(rotation, started, swept);
            }
        };
    }

    /** Requests of a Trustee after the failure offer nothing, until the wait ends; then a job which succeeds ends the rotation. */
    @Test
    void testAFailedRotationIsNotOfferedAtEveryRequest() {
        final String room = room("testAFailedRotationIsNotOfferedAtEveryRequest");
        final String dataId = add(MEMBER_1, room, "object");
        final AtomicBoolean fails = new AtomicBoolean(true);
        final AtomicInteger jobs = new AtomicInteger();
        final long circle = internalId(room);
        final double before = new StatusManager(mine, entityManager).inventory().get("rotationsWaiting");

        failing(fails, jobs).rotate(due(room));
        assertEquals(1, jobs.get());
        assertFalse(CircleRotations.isRunning(circle));
        assertTrue(CircleRotations.isWaiting(circle), "The Circle waits after the failure.");
        assertEquals(before + 1, new StatusManager(mine, entityManager).inventory().get("rotationsWaiting"), 0.0);

        int offers = 0;
        for (int request = 0; request < REQUESTS; request++) {
            entityManager.clear();
            assertTrue(read(MEMBER_1, dataId).isOk());
            if (offered(room)) {
                offers++;
                CircleRotations.finished(CircleRotations.pending(circle));
            }
        }
        assertEquals(0, offers, "No request offers the Circle while it waits.");

        // The wait is over (the test can't wait minutes): the next request offers it, and a job which succeeds ends the rotation.
        CircleRotations.stopWaitingHere(circle);
        fails.set(false);
        entityManager.clear();
        assertTrue(read(MEMBER_1, dataId).isOk());
        assertTrue(offered(room));
        failing(fails, jobs).rotate(CircleRotations.pending(circle));
        assertEquals(2, jobs.get());
        assertFalse(CircleRotations.isRunning(circle));
        assertFalse(CircleRotations.isWaiting(circle));
        entityManager.clear();
        assertEquals(1, keys(room).stream().filter(k -> k.getStatus() == Status.ACTIVE).count());
        assertTrue(read(MEMBER_2, dataId).isOk());
    }

    /** The wait doubles for every failure in a row, up to a limit, and a job which succeeds starts over. */
    @Test
    void testTheWaitDoublesUpToALimit() {
        final long circle = 987_654_321L;
        long last = 0;
        for (int failure = 0; failure < 12; failure++) {
            final long seconds = CircleRotations.failed(circle).toSeconds();
            assertTrue(seconds >= last, "The wait doesn't shrink.");
            assertTrue(seconds <= 300, "The wait is bounded: " + seconds);
            last = seconds;
        }
        assertEquals(300, last);
        CircleRotations.succeeded(circle);
        assertEquals(30, CircleRotations.failed(circle).toSeconds());
        CircleRotations.stopWaiting(circle);
        assertFalse(CircleRotations.isWaiting(circle));
    }
}
