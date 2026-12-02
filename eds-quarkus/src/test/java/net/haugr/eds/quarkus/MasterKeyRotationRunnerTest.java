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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.MasterKeyRotationBean;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

/**
 * The runner of the job which replaces the MasterKey: it installs the start of the job, runs it on a thread of its own, takes it up
 * again when the check of each minute finds a replacement under way, does nothing while the stone is locked, and lets go of the start when
 * the stone stops; a start after that is not run and leaves nothing marked as running.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ResourceLock("net.haugr.eds.MasterKey")
final class MasterKeyRotationRunnerTest {

    private static final long WAIT_SECONDS = 10;

    private final AtomicInteger runs = new AtomicInteger();
    private final AtomicInteger reloads = new AtomicInteger();
    private volatile CountDownLatch ran = new CountDownLatch(1);

    /** A bean whose job is only counted, and which says it is done as the real one does. */
    private final class Counting extends MasterKeyRotationBean {
        @Override
        public void run() {
            runs.incrementAndGet();
            ran.countDown();
            MasterKeyRotations.finished();
        }
    }

    /** A management bean which answers what the database says, without a database. */
    private final class Saying extends ManagementBean {
        private final boolean underWay;

        Saying(final boolean underWay) {
            this.underWay = underWay;
        }

        @Override
        public boolean reloadMasterKey() {
            reloads.incrementAndGet();
            return underWay;
        }
    }

    @BeforeEach
    void requireALockedKey() {
        // The MasterKey is one for the JVM: what a running stone has unlocked is left alone.
        assumeFalse(MasterKey.getInstance().isUnlocked(), "The MasterKey is unlocked by a stone which runs in this JVM");
    }

    @AfterEach
    void forget() {
        MasterKeyRotations.install(null);
        MasterKeyRotations.finished();
        MasterKey.getInstance().lock();
    }

    private static void unlock() {
        MasterKey.getInstance().install(MasterKey.derive("a secret of the test of the runner".getBytes(StandardCharsets.UTF_8),
                "a salt of the test of the runner".getBytes(StandardCharsets.UTF_8), MasterKey.MIN_ITERATIONS), 1);
    }

    @Test
    void testTheJobIsRunOnAThreadOfItsOwnOnceTheRunnerStarted() throws InterruptedException {
        final MasterKeyRotationRunner runner = new MasterKeyRotationRunner(new Counting(), new Saying(false));
        assertFalse(MasterKeyRotations.start(), "nothing is installed before the stone starts");

        runner.start(null);

        assertTrue(MasterKeyRotations.start());
        assertTrue(ran.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, runs.get());
        runner.stop(null);
        assertFalse(MasterKeyRotations.start(), "the start is let go of when the stone stops");
    }

    @Test
    void testAStartAfterTheStoneStoppedIsNotRunAndLeavesNothingRunning() {
        final MasterKeyRotationRunner runner = new MasterKeyRotationRunner(new Counting(), new Saying(false));
        runner.stop(null);

        // Installed again, as a start of the stone after its executor was shut down would: the job is refused, the stone is not marked as running.
        runner.start(null);
        assertTrue(MasterKeyRotations.start());

        assertFalse(MasterKeyRotations.running());
        assertEquals(0, runs.get());
    }

    @Test
    void testTheWatchLooksAtNothingWhileTheStoneIsLocked() {
        final MasterKeyRotationRunner runner = new MasterKeyRotationRunner(new Counting(), new Saying(true));
        runner.start(null);
        MasterKey.getInstance().lock();

        runner.watch();

        assertEquals(0, reloads.get());
        assertEquals(0, runs.get());
        runner.stop(null);
    }

    @Test
    void testTheWatchTakesUpAReplacementWhichIsUnderWay() throws InterruptedException {
        final MasterKeyRotationRunner runner = new MasterKeyRotationRunner(new Counting(), new Saying(true));
        runner.start(null);
        unlock();

        runner.watch();

        assertTrue(ran.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, reloads.get());
        assertEquals(1, runs.get());
        runner.stop(null);
    }

    @Test
    void testTheWatchLeavesTheJobAloneWhenNoReplacementIsUnderWay() {
        final MasterKeyRotationRunner runner = new MasterKeyRotationRunner(new Counting(), new Saying(false));
        runner.start(null);
        unlock();

        runner.watch();

        assertEquals(1, reloads.get());
        assertEquals(0, runs.get());
        runner.stop(null);
    }
}
