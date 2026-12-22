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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.core.RotationBean;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.core.rotation.CircleRotations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The first step of the job which rotates a Circle Secret: it claims the rotation when it starts, not when the secret is handed
 * over, and rotates only with the claim. A claim which is refused, or which fails, leaves the Circle without a job, so the next
 * offer starts one.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RotationRunnerTest {

    /** A Circle of this test alone: the offers are kept by the internal ID, in the JVM. */
    private static final long CIRCLE = 9_300_000_001L;

    private final AtomicInteger rotations = new AtomicInteger();
    private final AtomicInteger asked = new AtomicInteger();
    private final AtomicInteger letGo = new AtomicInteger();
    private final List<CircleRotations.Handoff> handed = new ArrayList<>();

    /** A bean whose rotation is only counted, and which says it has ended as the real one does. */
    private final class Counting extends RotationBean {
        @Override
        public void rotate(final CircleRotations.Handoff handoff) {
            rotations.incrementAndGet();
            CircleRotations.finished(handoff);
        }
    }

    @BeforeEach
    void keepTheOffers() {
        // The runner and the source of the claims are one for the JVM: those of a stone which runs in it are left alone.
        assumeFalse(MasterKey.getInstance().isUnlocked(), "The MasterKey is unlocked by a stone which runs in this JVM");
        // As the runner does while the transaction of the request is open: the offer is kept, and nothing is started.
        CircleRotations.install(handed::add);
    }

    @AfterEach
    void forget() {
        CircleRotations.install(null);
        Claims.install(null);
        CircleRotations.forget(CIRCLE);
    }

    @Test
    void testTheJobClaimsTheRotationAsItStartsAndRotates() {
        Claims.install((kind, id) -> {
            asked.incrementAndGet();
            return letGo::incrementAndGet;
        });
        final CircleRotations.Handoff handoff = offered();
        assertEquals(0, asked.get(), "The offer takes no claim.");

        new RotationRunner(new Counting(), null).startJob(handoff);

        assertEquals(1, asked.get());
        assertEquals(1, rotations.get());
        assertEquals(1, letGo.get(), "The claim is let go of when the rotation has ended.");
        assertFalse(CircleRotations.isRunning(CIRCLE));
    }

    @Test
    void testAClaimWhichIsRefusedStartsNoRotationAndFreesTheCircle() {
        Claims.install((kind, id) -> {
            asked.incrementAndGet();
            return null;
        });
        final CircleRotations.Handoff handoff = offered();

        new RotationRunner(new Counting(), null).startJob(handoff);

        assertEquals(1, asked.get());
        assertEquals(0, rotations.get(), "The rotation is another stone's, or no place is free.");
        assertFalse(CircleRotations.isRunning(CIRCLE), "The Circle has no job, so a later offer can start one.");
    }

    @Test
    void testAClaimWhichFailsStartsNoRotationAndFreesTheCircle() {
        Claims.install((kind, id) -> {
            asked.incrementAndGet();
            throw new IllegalStateException("The source of the claims failed.");
        });
        final CircleRotations.Handoff handoff = offered();

        new RotationRunner(new Counting(), null).startJob(handoff);

        assertEquals(1, asked.get());
        assertEquals(0, rotations.get());
        assertEquals(0, letGo.get());
        assertFalse(CircleRotations.isRunning(CIRCLE), "The Circle has no job, so the next offer can start one.");
    }

    @Test
    void testAClaimWhichEndsInAnErrorFreesTheCircleAndTheErrorIsNotCaught() {
        final LinkageError failure = new LinkageError("The source of the claims ended in an error.");
        Claims.install((kind, id) -> {
            asked.incrementAndGet();
            throw failure;
        });
        final CircleRotations.Handoff handoff = offered();
        final RotationRunner runner = new RotationRunner(new Counting(), null);

        final LinkageError thrown = assertThrows(LinkageError.class, () -> runner.startJob(handoff));

        assertSame(failure, thrown, "The error leaves the first step as it came.");
        assertEquals(1, asked.get());
        assertEquals(0, rotations.get());
        assertFalse(CircleRotations.isRunning(CIRCLE), "The Circle is not kept for a job which never started.");
    }

    /** Offers the secret of a Circle whose rotation is due, as a request does, and gives the offer which the runner was handed. */
    private CircleRotations.Handoff offered() {
        final CircleEntity circle = new CircleEntity();
        circle.setId(CIRCLE);
        circle.setExternalId("runner-" + CIRCLE);
        circle.setRotateCircleKeyDue(LocalDateTime.now().minusYears(1));
        final KeyEntity key = new KeyEntity();
        key.setId(CIRCLE);
        final TrusteeEntity trustee = new TrusteeEntity();
        trustee.setCircle(circle);
        trustee.setKey(key);
        CircleRotations.offer(trustee, null, () -> null);
        assertEquals(1, handed.size(), "The request handed the Circle over.");
        assertTrue(CircleRotations.isRunning(CIRCLE), "The Circle is kept for the job.");
        final CircleRotations.Handoff handoff = handed.getFirst();
        assertNotNull(handoff);

        return handoff;
    }
}
