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
package net.haugr.eds.core.rotation;

import jakarta.persistence.PersistenceException;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.core.services.ConflictFailures;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The job which replaces the MasterKey (RUNTIME.md, "Replacing the
 * MasterKey"): it seals every stored value and every seal of a row anew with
 * the version which replaces the current one, a batch at a time, each batch in
 * a transaction of its own. What is left is the database itself (the rows which
 * hold another version), so a job which stops, by a failure or a restart, is
 * started again and goes on from there. When nothing is left, the new MasterKey
 * takes over; the job then seals what a writer which didn't know yet made, and
 * lets go of the old MasterKey when nothing is left of it.</p>
 *
 * <p>A batch passes over the rows which requests have locked. After each round
 * but the last the job waits for those which are left, one at a time, each in a
 * transaction which holds nothing else; so requests which lock a row one after
 * the other delay the job but don't keep it from its end.</p>
 *
 * <p>One job runs at a time in the database: it holds the claim of the
 * MasterKey for as long as it runs.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class MasterKeyRotationJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(MasterKeyRotationJob.class);

    /** How many rows a batch holds. */
    public static final int BATCH = 100;
    /** How many times the whole of the database is gone through before the job gives up until it is started again. */
    public static final int MAX_ROUNDS = 10;

    /** What a run of the job came to. */
    public enum Result {
        /** The MasterKey is replaced, and the old one is let go of; or there was nothing to do. */
        DONE,
        /** The job could not finish: rows are left, or the step failed; it is started again later. */
        MORE,
        /** Another stone runs the job. */
        ELSEWHERE,
        /** This stone doesn't have the key of the MasterKey which replaces the current one: it can't do it. */
        NO_KEY,
        /**
         * The MasterKey which the job sealed with is not the next one in the database any more, nor the current one: its row
         * was changed. Nothing takes over; the job says so in the log, and is taken up again when the row is put back.
         */
        LOST
    }

    /** Where the steps run: each in a transaction, which the runtime provides. */
    @FunctionalInterface
    public interface Steps {
        /**
         * Runs a step with a manager, in a transaction of its own.
         *
         * @param work The step
         * @param <T>  What the step answers
         * @return What the step answered
         */
        <T> T run(Function<MasterKeyRotationManager, T> work);
    }

    /** What the job tells what it did, and what the runtime does about it. */
    public interface Events {
        /**
         * The new MasterKey is the current one in the database: this stone uses it from now on, and tells the others.
         *
         * @param version The version
         */
        void flipped(int version);

        /**
         * MasterKeys which nothing is sealed with are let go of: this stone lets go of them, and tells the others.
         *
         * @param versions The versions
         */
        void retired(List<Integer> versions);
    }

    private final Steps steps;
    private final Events events;
    private final IntConsumer afterBatch;
    private final long graceMillis;
    private final long retireGraceMillis;
    private final LongConsumer grace;

    /**
     * Makes the job, which waits as long before it seals with the new MasterKey as after the take-over.
     *
     * @param steps       Where the steps run
     * @param events      What happens when the new MasterKey takes over and when the old is let go
     * @param afterBatch  Called after each batch with the number of batches so far in this run, which may fail the job: for the tests
     * @param graceMillis How long the job waits before it seals with the new MasterKey (for the other stones to load it) and
     *                    after the new MasterKey took over before it looks for what a writer which didn't know yet made
     * @param grace       How it waits
     */
    public MasterKeyRotationJob(final Steps steps, final Events events, final IntConsumer afterBatch, final long graceMillis, final LongConsumer grace) {
        this(steps, events, afterBatch, graceMillis, graceMillis, grace);
    }

    /**
     * Makes the job.
     *
     * @param steps             Where the steps run
     * @param events            What happens when the new MasterKey takes over and when the old is let go
     * @param afterBatch        Called after each batch with the number of batches so far in this run, which may fail the job: for the tests
     * @param graceMillis       How long the job waits before it seals with the new MasterKey, for the other stones to load it
     * @param retireGraceMillis How long it waits after the new MasterKey took over before it looks for what a writer which didn't
     *                          know yet made, and lets go of the old one: longer than a stone which missed the message takes to
     *                          look at the database
     * @param grace             How it waits
     */
    public MasterKeyRotationJob(final Steps steps, final Events events, final IntConsumer afterBatch, final long graceMillis, final long retireGraceMillis,
                                final LongConsumer grace) {
        this.steps = steps;
        this.events = events;
        this.afterBatch = afterBatch;
        this.graceMillis = graceMillis;
        this.retireGraceMillis = retireGraceMillis;
        this.grace = grace;
    }

    private int batches = 0;

    /**
     * Runs the job, to the end or until it can't go on.
     *
     * @return What it came to
     */
    public Result run() {
        try (Claims.Claim claim = Claims.tryClaim(Claims.MASTERKEY, 0)) {
            if (claim == null) {
                return Result.ELSEWHERE;
            }
            final Integer next = steps.run(MasterKeyRotationManager::nextVersion);
            if (next != null) {
                final Result refused = refusal(next);
                if (refused != null) {
                    return refused;
                }
                // The next version is committed: what this stone writes is sealed with it from a while after now on, as on the others.
                MasterKey.getInstance().writeNewer(next);
                // The other stones load the new MasterKey when they are told, which costs a stretch of the source: they must have
                // it before the first value of the new version is written, or they meet one they can't open yet.
                if (graceMillis > 0) {
                    grace.accept(graceMillis);
                }
                final Result sealed = sealWith(next, true);
                if (sealed != Result.DONE) {
                    return sealed;
                }
            }

            return finish();
        } finally {
            MasterKeyRotations.remaining(-1);
        }
    }

    /** Why this stone does not seal with the next version: it is older than the one in use, or its key is not here; null if it does. */
    private Result refusal(final int next) {
        Result refused = null;
        if (Boolean.TRUE.equals(steps.run(manager -> manager.refusesOlder(next)))) {
            refused = Result.LOST;
        } else if (!MasterKey.getInstance().isLoaded(next)) {
            LOGGER.error("The MasterKey version {} replaces the current one, and this stone does not have its key (no EDS_MASTERKEY_NEXT_URL, "
                    + "or another one than the replacement was started with): another stone which has it runs the job.", next);
            refused = Result.NO_KEY;
        }

        return refused;
    }

    /** What is left once the new MasterKey is the current one: what a writer which didn't know yet made, and the old MasterKey. */
    private Result finish() {
        if (steps.run(MasterKeyRotationManager::olderVersions).isEmpty()) {
            return Result.DONE;
        }
        if (retireGraceMillis > 0) {
            grace.accept(retireGraceMillis);
        }
        final int current = steps.run(MasterKeyRotationManager::currentVersion);
        final Result sealed = Boolean.TRUE.equals(steps.run(manager -> manager.refusesOlder(current))) ? Result.LOST : sealWith(current, false);
        if (sealed != Result.DONE) {
            tellNotLoaded();
            return sealed;
        }
        final List<Integer> retired = steps.run(manager -> manager.retire(current));
        if (retired.isEmpty()) {
            return Result.MORE;
        }
        events.retired(retired);

        return Result.DONE;
    }

    /** Rows are left of an older version: if this stone has not loaded it, trying again does not help, and the log says so. */
    private void tellNotLoaded() {
        final List<Integer> missing = steps.run(MasterKeyRotationManager::olderVersions).stream()
                .filter(version -> !MasterKey.getInstance().isLoaded(version)).toList();
        if (!missing.isEmpty()) {
            LOGGER.error("The replacement can't end on this stone: it has not loaded the MasterKey version(s) {}, with which rows are still sealed. The start mode "
                    + "does not repair this; the log of the start says why it was not loaded.", missing);
        }
    }

    /**
     * Goes through the whole database until nothing is left of another version than the target; then, if asked, makes the
     * target the current MasterKey. The target which is to take over is looked for in the database before each round: a
     * replacement whose version is neither the next nor the current one any more is not gone on with.
     *
     * @return DONE when nothing is left (and the target took over, if asked), MORE if values are left, LOST if the target
     *         is not the next MasterKey of the database any more
     */
    private Result sealWith(final int target, final boolean flip) {
        for (int round = 0; round < MAX_ROUNDS; round++) {
            if (flip && gone(target)) {
                return lost(target);
            }
            final long failed = round(target);
            final MasterKeyRotationManager.Left found = steps.run(manager -> manager.left(target));
            final long left = found.count();
            MasterKeyRotations.remaining(left);
            if (failed > 0) {
                // Another round can't seal what fails; the job is taken up again, and goes on once the rows are repaired.
                LOGGER.error("The MasterKey is not replaced yet: {} rows fail their seal, or a value of theirs doesn't open where it is (the log names them as "
                        + "row seal mismatches). They are not sealed anew, which would bless the change; repair them (RUNNING.md, \"Sealed rows and repairs\").",
                        failed);
                return Result.MORE;
            }
            final Result outcome = (left == 0) ? end(target, flip) : Result.MORE;
            if (outcome != Result.MORE) {
                return outcome;
            }
            if (round < (MAX_ROUNDS - 1)) {
                takeHeld(found.rows(), target);
            }
        }
        LOGGER.warn("The MasterKey is not replaced yet: values are left which requests hold, or which are written as fast as they are sealed. "
                + "The job is started again.");

        return Result.MORE;
    }

    /** Waits for the rows which are left, one after the other, and seals them anew; the first which doesn't come free ends it. */
    private void takeHeld(final List<MasterKeyRotationManager.StaleRow> rows, final int target) {
        int next = 0;
        while ((next < rows.size()) && taken(rows.get(next), target)) {
            next++;
        }
    }

    /** Waits for the row in a step of its own; false if it didn't come free. */
    private boolean taken(final MasterKeyRotationManager.StaleRow row, final int target) {
        boolean free = true;
        try {
            steps.run(manager -> {
                manager.rewrapHeld(row, target);
                return row;
            });
        } catch (PersistenceException e) {
            // Only a conflict with another transaction is waited out: any other failure ends the job.
            if (!ConflictFailures.isConflict(e)) {
                throw e;
            }
            LOGGER.warn("The MasterKey is not replaced yet: {} is kept busy by another transaction, most often a request. The job waits for it again; "
                    + "if this line comes back for longer than a stream may take, see RUNNING.md, \"Replacing the MasterKey\".", row.name());
            LOGGER.debug("Why the row did not come free.", e);
            free = false;
        }

        return free;
    }

    /** Nothing is left of another version: the target takes over, if asked; MORE if values came meanwhile. */
    private Result end(final int target, final boolean flip) {
        if (!flip) {
            return Result.DONE;
        }
        final MasterKeyRotationManager.Outcome outcome = steps.run(manager -> manager.flip(target));

        return switch (outcome) {
            case FLIPPED -> {
                events.flipped(target);
                yield Result.DONE;
            }
            case NOTHING -> Result.DONE;
            case LOST -> lost(target);
            case MORE -> Result.MORE;
        };
    }

    /** Whether the target is neither the next MasterKey of the database nor the current one. */
    private boolean gone(final int target) {
        return !Objects.equals(steps.run(MasterKeyRotationManager::nextVersion), target) && (steps.run(MasterKeyRotationManager::currentVersion) != target);
    }

    private static Result lost(final int target) {
        LOGGER.error("The MasterKey version {}, which the job seals the stored values with, is not the next MasterKey of the database any more (its row in "
                + "eds_masterkey was retired or removed), and it is not the current one: the table was changed. The replacement does not take over; "
                + "the stones keep the key. Put the row back as the next one (state NEXT), and the job goes on.", target);

        return Result.LOST;
    }

    /** Goes through the whole database once, and makes the manifest of the settings anew; how many rows it left as they fail. */
    private long round(final int target) {
        long failed = 0;
        for (final MasterKeyRotationManager.Table table : MasterKeyRotationManager.Table.values()) {
            failed += sweep(table, target);
        }
        if (!Boolean.TRUE.equals(steps.run(manager -> manager.renewManifest(target)))) {
            failed++;
        }

        return failed;
    }

    /** Goes through a table; how many rows it left as they fail. */
    private long sweep(final MasterKeyRotationManager.Table table, final int target) {
        long failed = 0;
        long after = 0;
        while (after >= 0) {
            final long from = after;
            final MasterKeyRotationManager.Pass pass = steps.run(manager -> manager.rewrap(table, target, from, BATCH));
            batches++;
            afterBatch.accept(batches);
            after = pass.last();
            failed += pass.failed();
        }

        return failed;
    }
}
