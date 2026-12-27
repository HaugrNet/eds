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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.SanitizerBean;
import net.haugr.eds.core.StartupBean;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.quarkus.DatabaseSelection.Database;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

/**
 * When the {@link SanitizerSchedule} runs a sanity check: the first one after the start of the stone, which it never
 * runs beside, and then one an hour; not without the claim, and not each minute if it fails. The runs are only counted,
 * the clock is the one of the test, and the MasterKey is locked.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ResourceLock("eds-settings")
final class SanitizerScheduleTest {

    private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);

    private final Settings settings = Settings.independent();
    // Near the end of its range, as the clock of the JVM may be anywhere in it.
    private final AtomicLong clock = new AtomicLong(Long.MAX_VALUE - MINUTE);
    private final AtomicInteger runs = new AtomicInteger();

    /** A bean whose runs are only counted. */
    private class Counting extends SanitizerBean {
        @Override
        public void sanitize() {
            runs.incrementAndGet();
        }
    }

    /** A bean whose load of the MasterKey does what the test says. */
    private static final class Loading extends ManagementBean {
        private final Runnable load;

        private Loading(final Runnable load) {
            this.load = load;
        }

        @Override
        public boolean loadMasterKey() {
            load.run();
            return false;
        }
    }

    /** A startup whose database gives the outcomes one after the other, and then the last one again. */
    private static final class Outcomes extends StartupBean {
        private final Settings settings;
        private final List<Outcome> outcomes;

        private Outcomes(final Settings settings, final Outcome... outcomes) {
            super(null, null, settings);
            this.settings = settings;
            this.outcomes = new CopyOnWriteArrayList<>(outcomes);
        }

        @Override
        public Outcome startup() {
            final Outcome outcome = (outcomes.size() > 1) ? outcomes.removeFirst() : outcomes.getFirst();
            settings.set(StandardSetting.IS_READY, String.valueOf(outcome == Outcome.READY));
            return outcome;
        }

        @Override
        public void armClaim(final boolean testStone) {
            // The tests claim no stone.
        }
    }

    @AfterEach
    void removeTheClaims() {
        Claims.install(null);
    }

    @Test
    void testTheFirstTickAfterTheStartChecksAndTheNextCheckIsAnHourLater() {
        final SanitizerSchedule schedule = scheduleOf(new Counting(), started());

        schedule.runSanitizing();
        assertEquals(1, runs.get(), "the first tick after the start, on a locked stone");

        clock.addAndGet(SanitizerSchedule.INTERVAL_NANOS - 1);
        schedule.runSanitizing();
        assertEquals(1, runs.get(), "the next check is not due yet");

        clock.incrementAndGet();
        schedule.runSanitizing();
        assertEquals(2, runs.get());
    }

    @Test
    void testNoCheckFollowsTheStartIfItIsSwitchedOff() {
        settings.set(StandardSetting.SANITY_STARTUP, "false");
        final SanitizerSchedule schedule = scheduleOf(new Counting(), started());

        schedule.runSanitizing();
        clock.addAndGet(SanitizerSchedule.INTERVAL_NANOS - 1);
        schedule.runSanitizing();
        assertEquals(0, runs.get());

        clock.incrementAndGet();
        schedule.runSanitizing();
        assertEquals(1, runs.get(), "the regular check comes an hour after the first tick");
    }

    @Test
    void testATickWhileTheDatabaseIsNotReachedDoesNothing() {
        final DatabaseStartup startup = new DatabaseStartup(new Outcomes(settings, Outcome.UNREACHABLE, Outcome.READY), null, settings, Database.H2);
        final SanitizerSchedule schedule = scheduleOf(new Counting(), startup);

        schedule.runSanitizing();
        startup.attempt();
        schedule.runSanitizing();
        assertEquals(0, runs.get());

        startup.retry();
        schedule.runSanitizing();
        assertEquals(1, runs.get());
    }

    @Test
    void testAStartWhichFailedIsNeverOver() {
        final DatabaseStartup startup = new DatabaseStartup(new Outcomes(settings, Outcome.FAILED), null, settings, Database.H2);

        startup.attempt();
        scheduleOf(new Counting(), startup).runSanitizing();

        assertEquals(0, runs.get());
    }

    @Test
    void testATickWhileTheMasterKeyIsLoadedDoesNothing() {
        final AtomicInteger during = new AtomicInteger(-1);
        final SanitizerSchedule[] schedule = new SanitizerSchedule[1];
        final DatabaseStartup startup = startup(() -> {
            schedule[0].runSanitizing();
            during.set(runs.get());
        });
        schedule[0] = scheduleOf(new Counting(), startup);

        startup.attempt();
        assertEquals(0, during.get(), "the load may write the rows of the Members");

        schedule[0].runSanitizing();
        assertEquals(1, runs.get());
    }

    @Test
    void testTheCheckFollowsALoadOfTheMasterKeyWhichFailed() {
        final DatabaseStartup startup = startup(() -> {
            throw new IllegalStateException("The MasterKey could not be loaded.");
        });
        final SanitizerSchedule schedule = scheduleOf(new Counting(), startup);
        assertFalse(startup.isStartOver());
        assertThrows(IllegalStateException.class, startup::attempt);

        assertTrue(startup.isStartOver());
        schedule.runSanitizing();

        assertEquals(1, runs.get());
    }

    @Test
    void testNothingRunsWhileAnotherHasTheClaimAndTheTickAfterItsReleaseRuns() {
        final AtomicInteger asked = new AtomicInteger();
        final AtomicInteger letGo = new AtomicInteger();
        final SanitizerSchedule schedule = scheduleOf(new Counting(), started());
        Claims.install((kind, id) -> {
            assertEquals(Claims.SANITY, kind);
            asked.incrementAndGet();
            return null;
        });

        schedule.runSanitizing();
        clock.addAndGet(MINUTE);
        schedule.runSanitizing();
        assertEquals(2, asked.get(), "a claim which is refused is asked for again at the next tick");
        assertEquals(0, runs.get());

        Claims.install((kind, id) -> letGo::incrementAndGet);
        clock.addAndGet(MINUTE);
        schedule.runSanitizing();
        assertEquals(1, runs.get());
        assertEquals(1, letGo.get(), "the claim is let go of after the run");
    }

    @Test
    void testACheckWhichFailsIsNotRepeatedBeforeTheNextOneIsDue() {
        final AtomicInteger letGo = new AtomicInteger();
        Claims.install((kind, id) -> letGo::incrementAndGet);
        final SanitizerSchedule schedule = scheduleOf(new Counting() {
            @Override
            public void sanitize() {
                super.sanitize();
                throw new IllegalStateException("The database failed.");
            }
        }, started());

        assertThrows(IllegalStateException.class, schedule::runSanitizing, "the scheduler logs it");
        assertEquals(1, letGo.get());
        clock.addAndGet(MINUTE);
        schedule.runSanitizing();
        assertEquals(1, runs.get());

        clock.addAndGet(SanitizerSchedule.INTERVAL_NANOS - MINUTE);
        assertThrows(IllegalStateException.class, schedule::runSanitizing);
        assertEquals(2, runs.get());
    }

    private SanitizerSchedule scheduleOf(final SanitizerBean bean, final DatabaseStartup startup) {
        return new SanitizerSchedule(bean, startup, settings, clock::get);
    }

    private DatabaseStartup startup(final Runnable load) {
        return new DatabaseStartup(new Outcomes(settings, Outcome.READY), new Loading(load), settings, Database.H2);
    }

    /** A start which is over, and which left the stone locked. */
    private DatabaseStartup started() {
        final DatabaseStartup startup = startup(() -> { });
        startup.attempt();

        return startup;
    }
}
