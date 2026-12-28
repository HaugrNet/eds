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

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
 * runs beside, and then as the frequency says; not without the claim, and not each minute if it fails. The cleaning is a job of
 * its own. The runs are only counted,
 * the clock is the one of the test, and the MasterKey is locked.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ResourceLock("eds-settings")
final class SanitizerScheduleTest {

    /** In the middle of a Monday. */
    private static final LocalDateTime START = LocalDateTime.of(2026, 1, 5, 9, 30);
    private static final LocalDateTime NIGHT = LocalDateTime.of(2026, 1, 6, 2, 0);

    private final Settings settings = Settings.independent();
    private final AtomicReference<LocalDateTime> clock = new AtomicReference<>(START);
    private final AtomicInteger runs = new AtomicInteger();
    private final AtomicInteger cleanings = new AtomicInteger();

    /** A bean whose runs are only counted. */
    private class Counting extends SanitizerBean {
        @Override
        public void sanitize() {
            runs.incrementAndGet();
        }

        @Override
        public void clean() {
            cleanings.incrementAndGet();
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
    void testTheFirstTickAfterTheStartChecksAndTheNextCheckIsInTheNight() {
        final SanitizerSchedule schedule = scheduleOf(new Counting(), started());

        schedule.runSanitizing();
        assertEquals(1, runs.get(), "the first tick after the start, on a locked stone");

        clock.set(NIGHT.minusSeconds(1));
        schedule.runSanitizing();
        assertEquals(1, runs.get(), "the next check is not due yet");

        clock.set(NIGHT);
        schedule.runSanitizing();
        assertEquals(2, runs.get());
    }

    @Test
    void testNoCheckFollowsTheStartIfItIsSwitchedOff() {
        settings.set(StandardSetting.SANITY_STARTUP, "false");
        final SanitizerSchedule schedule = scheduleOf(new Counting(), started());

        schedule.runSanitizing();
        clock.set(NIGHT.minusSeconds(1));
        schedule.runSanitizing();
        assertEquals(0, runs.get());

        clock.set(NIGHT);
        schedule.runSanitizing();
        assertEquals(1, runs.get(), "the first regular check is in the first night");
    }

    @Test
    void testAChangedFrequencyCountsFromTheNextTick() {
        final SanitizerSchedule schedule = scheduleOf(new Counting(), started());
        schedule.runSanitizing();
        clock.set(START.plusHours(1));
        schedule.runSanitizing();
        assertEquals(1, runs.get());

        settings.set(StandardSetting.SANITY_FREQUENCY, "hourly");
        schedule.runSanitizing();
        assertEquals(2, runs.get());
    }

    /** An expired Session is removed within about an hour, however long a check takes and whoever has its claim. */
    @Test
    void testTheCleaningRunsEachHourWhileAnotherHasTheClaimOfTheCheck() {
        Claims.install((kind, id) -> null);
        final SanitizerSchedule schedule = scheduleOf(new Counting(), started());

        schedule.runCleaning();
        assertEquals(1, cleanings.get(), "once after the start");
        clock.set(START.plusMinutes(59));
        schedule.runCleaning();
        assertEquals(1, cleanings.get());
        clock.set(START.plusMinutes(60));
        schedule.runCleaning();

        assertEquals(2, cleanings.get());
        assertEquals(0, runs.get());
    }

    @Test
    void testNothingIsCleanedWhileTheMasterKeyIsLoaded() {
        final AtomicInteger during = new AtomicInteger(-1);
        final SanitizerSchedule[] schedule = new SanitizerSchedule[1];
        final DatabaseStartup startup = startup(() -> {
            schedule[0].runCleaning();
            during.set(cleanings.get());
        });
        schedule[0] = scheduleOf(new Counting(), startup);

        startup.attempt();
        assertEquals(0, during.get(), "the load may write the rows of the Members");

        schedule[0].runCleaning();
        assertEquals(1, cleanings.get());
    }

    @Test
    void testACleaningWhichFailsIsNotRepeatedEachMinute() {
        final SanitizerSchedule schedule = scheduleOf(new Counting() {
            @Override
            public void clean() {
                super.clean();
                throw new IllegalStateException("The database failed.");
            }
        }, started());

        assertThrows(IllegalStateException.class, schedule::runCleaning, "the scheduler logs it");
        clock.set(START.plusMinutes(1));
        schedule.runCleaning();

        assertEquals(1, cleanings.get());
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
        clock.set(START.plusMinutes(1));
        schedule.runSanitizing();
        assertEquals(2, asked.get(), "a claim which is refused is asked for again at the next tick");
        assertEquals(0, runs.get());

        Claims.install((kind, id) -> letGo::incrementAndGet);
        clock.set(START.plusMinutes(2));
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
        clock.set(START.plusMinutes(1));
        schedule.runSanitizing();
        assertEquals(1, runs.get());

        clock.set(NIGHT);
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
