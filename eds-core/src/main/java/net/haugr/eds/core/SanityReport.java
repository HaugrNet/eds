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
 * Objects it checked and found damaged, and how many are marked as failed
 * in total. Shared by the whole instance; the health check reads it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class SanityReport {

    /**
     * A snapshot of the report.
     *
     * @param lastRun     When the last run ended, or null if none has
     * @param enabled     Whether the Data Objects are checked
     * @param checked     How many Data Objects the last run which ended checked
     * @param flawed      How many of them it found damaged
     * @param failedTotal How many Data Objects are marked as failed
     * @param failedKnown Whether the last count of the marked Data Objects succeeded; without one, the total holds only the marks made since the start
     * @param checkFailed Whether the last run ended by an exception, so it is not known whether the content is sound
     */
    public record Snapshot(LocalDateTime lastRun, boolean enabled, long checked, long flawed, long failedTotal, boolean failedKnown, boolean checkFailed) {
    }

    /**
     * The report, and how many marks a read, a refused copy or move, a rotation or the check of a run counted since the
     * stone started: one value, so both change in one step.
     */
    private record State(Snapshot snapshot, long marks) {
    }

    private static final AtomicReference<State> CURRENT = new AtomicReference<>(new State(new Snapshot(null, true, 0, 0, 0, false, false), 0));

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
     * @param lastRun     When the run ended
     * @param enabled     Whether the Data Objects are checked
     * @param checked     How many Data Objects the run checked
     * @param flawed      How many of them it found damaged
     * @param counted     How many Data Objects the run counted as marked as failed
     * @param marksBefore What {@link #marks()} answered before the run counted
     */
    static void completed(final LocalDateTime lastRun, final boolean enabled, final long checked, final long flawed, final long counted,
                          final long marksBefore) {
        CURRENT.updateAndGet(state -> new State(new Snapshot(lastRun, enabled, checked, flawed, counted + (state.marks() - marksBefore), true, false), state.marks()));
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
            return new State(new Snapshot(last.lastRun(), last.enabled(), last.checked(), last.flawed(), counted + (state.marks() - marksBefore), true, last.checkFailed()),
                    state.marks());
        });
    }

    /** The Data Objects which are marked as failed could not be counted: the total is not known until a count succeeds. */
    static void countFailed() {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(last.lastRun(), last.enabled(), last.checked(), last.flawed(), last.failedTotal(), false, last.checkFailed()), state.marks());
        });
    }

    /** A run ended by an exception. Only the next run which ends takes that back, not a count, as a count says nothing about the content. */
    static void checkFailed() {
        CURRENT.updateAndGet(state -> {
            final Snapshot last = state.snapshot();
            return new State(new Snapshot(last.lastRun(), last.enabled(), last.checked(), last.flawed(), last.failedTotal(), last.failedKnown(), true), state.marks());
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
            final Snapshot snapshot = state.snapshot();
            return new State(new Snapshot(snapshot.lastRun(), snapshot.enabled(), snapshot.checked(), snapshot.flawed(), snapshot.failedTotal() + 1,
                    snapshot.failedKnown(), snapshot.checkFailed()),
                    state.marks() + 1);
        });
    }
}
