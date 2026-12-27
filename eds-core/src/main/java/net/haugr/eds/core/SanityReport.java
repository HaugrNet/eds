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

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <p>The outcome of the sanity checks (PLAN.md, S4, and PLAN.md, Crypto §4),
 * so monitoring can raise an alarm: when the last run ended, how many Data
 * Objects it checked and found damaged, how many are marked as failed
 * in total, and how many can't be checked. Shared by the whole instance; the
 * health check reads it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class SanityReport {

    /**
     * What a run which ended found.
     *
     * @param ended       When the run ended, or null if none has
     * @param enabled     Whether the checks were switched on when it ended
     * @param checked     How many Data Objects the run checked
     * @param flawed      How many of them it found damaged
     * @param unresolved  How many it could not check, or which were changed meanwhile
     * @param due         How many were still due for a check when it ended; if the checks were switched off meanwhile, how many the run left
     * @param oldestCheck When the one of them all which was checked the longest ago was, or null if there is none
     */
    public record Run(LocalDateTime ended, boolean enabled, long checked, long flawed, long unresolved, long due, LocalDateTime oldestCheck) {
    }

    /**
     * A snapshot of the report.
     *
     * @param run             What the last run which ended found
     * @param failedTotal     How many Data Objects are marked as failed
     * @param failedKnown     Whether the last count of the marked Data Objects succeeded; without one, the total holds only the marks made since the start
     * @param checkFailed     Whether the last run ended by an exception, so it is not known whether the content is sound
     * @param uncheckable     How many Data Objects can't be checked, and raise the alarm for it
     * @param moreUncheckable Whether there are more of them than the checks remember
     */
    public record Snapshot(Run run, long failedTotal, boolean failedKnown, boolean checkFailed, long uncheckable, boolean moreUncheckable) {

        public LocalDateTime lastRun() {
            return run.ended();
        }

        public boolean enabled() {
            return run.enabled();
        }

        public long checked() {
            return run.checked();
        }

        public long flawed() {
            return run.flawed();
        }
    }

    /**
     * The report, and how many marks a read, a refused copy or move, a rotation or the check of a run counted since the
     * stone started: one value, so both change in one step.
     */
    private record State(Snapshot snapshot, long marks) {
    }

    private static final AtomicReference<State> CURRENT = new AtomicReference<>(
            new State(new Snapshot(new Run(null, true, 0, 0, 0, 0, null), 0, false, false, 0, false), 0));

    private SanityReport() {
        // Utility class.
    }

    public static Snapshot current() {
        return CURRENT.get().snapshot();
    }

    /**
     * How many marks were counted so far, by a read, a refused copy or move, a rotation or the check of a run
     * ({@link #contentFailed}). A run asks after its last check, so its own marks are not added to its count, and before
     * it counts the Data Objects which are marked as failed, and gives the answer back with its count ({@link #completed}).
     *
     * @return The number of marks counted so far
     */
    static long marks() {
        return CURRENT.get().marks();
    }

    /**
     * A run has ended. Its count of the Data Objects which are marked as failed does not replace the marks which
     * were counted since the run asked for {@link #marks()}: they were committed while it counted, so its count may
     * not hold them, and they are added to it. A mark which was committed before the run counted, and counted here
     * after the run asked, is in both: the total is then one too high until the next run, never too low.
     *
     * @param run         What the run found
     * @param counted     How many Data Objects the run counted as marked as failed
     * @param marksBefore What {@link #marks()} answered before the run counted
     */
    static void completed(final Run run, final long counted, final long marksBefore) {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(run, counted + (state.marks() - marksBefore), true, false, last.uncheckable(), last.moreUncheckable()), state.marks());
        });
    }

    /** The number of the Data Objects which can't be checked and raise the alarm, and whether there are more than the checks remember; told after each check. */
    static void uncheckable(final long number, final boolean more) {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(last.run(), last.failedTotal(), last.failedKnown(), last.checkFailed(), number, more), state.marks());
        });
    }

    /**
     * The Data Objects which are marked as failed were counted without a run, as the start of the stone does. The marks
     * which were counted meanwhile are kept, as {@link #completed} does. What is known of the last run stays, also that it failed.
     *
     * @param counted     How many Data Objects were counted as marked as failed
     * @param marksBefore What {@link #marks()} answered before the count
     */
    static void counted(final long counted, final long marksBefore) {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(last.run(), counted + (state.marks() - marksBefore), true, last.checkFailed(), last.uncheckable(), last.moreUncheckable()),
                    state.marks());
        });
    }

    /** The Data Objects which are marked as failed could not be counted: the total is not known until a count succeeds. */
    static void countFailed() {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(last.run(), last.failedTotal(), false, last.checkFailed(), last.uncheckable(), last.moreUncheckable()), state.marks());
        });
    }

    /** A run ended by an exception. Only the next run which ends takes that back, not a count, as a count says nothing about the content. */
    static void checkFailed() {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(last.run(), last.failedTotal(), last.failedKnown(), true, last.uncheckable(), last.moreUncheckable()), state.marks());
        });
    }

    /**
     * A read, a copy or move which was refused for it, a rotation or the check
     * of a run found a damaged Data Object, and marked it as failed. Called
     * once for each change into FAILED, by the one which made it, once the mark has committed, so the health check
     * does not wait for the end of a run to count it, and a run which counts
     * meanwhile keeps it ({@link #completed}). A mark which is taken back (a
     * replacement, a deletion, an inline fetch which finds sound content) is
     * not taken off here; the next run which ends counts anew.
     */
    public static void contentFailed() {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(last.run(), last.failedTotal() + 1, last.failedKnown(), last.checkFailed(), last.uncheckable(), last.moreUncheckable()),
                    state.marks() + 1);
        });
    }
}
