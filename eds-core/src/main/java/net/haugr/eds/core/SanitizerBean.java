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

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import jakarta.transaction.UserTransaction;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.DueObject;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/**
 * <p>Generally, the database is always trustworthy, it is a system designed
 * to be entrusted with data - meaning that the bits and bytes going in
 * should match those coming out. However, if certain parts of the data are
 * not accessed or used in a long time, the disc used to persist the data on
 * may develop problems which can corrupt data over time.</p>
 *
 * <p>The simplest solution is to make sure that data is used frequently and
 * as long as the data extracted matches the one that was persisted -
 * everything is fine. If a problem occurs over time, then a flag is set which
 * will mark the data invalid. This way, the corrupted record can be either
 * removed or replaced with a valid record from a backup.</p>
 *
 * <p>The Sanity checks are run by the runtime (see the SanitizerSchedule in
 * eds-quarkus) as often as {@code eds.sanity.check.frequency} says, and
 * optionally once after each start. The cleaning of what has expired
 * ({@link #clean}) is a job of its own, each hour.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@ApplicationScoped
@Transactional
public class SanitizerBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(SanitizerBean.class);
    private static final int DEFAULT_BATCH_SIZE = 1000;
    /** How many Data Objects which can't be checked are remembered. */
    private static final int DEFAULT_ROOM = 1000;
    /** A part of a run stops after this many checks in a row failed, as each may have waited up to the transaction timeout. */
    static final int MAX_TRANSACTION_FAILURES_IN_A_ROW = 5;
    /** So many Data Objects which the database can't read are named in the log by a run: a broken disk can fail for all of them. */
    static final int MAX_UNREADABLE_LOGGED = 100;
    /** The SQL states of PostgreSQL for damaged data, a damaged index and any other internal error begin with this. */
    private static final String INTERNAL_ERROR = "XX";
    /** An error of the disk (io_error), and a file which is gone (undefined_file). */
    private static final Set<String> FILE_ERRORS = Set.of("58030", "58P01");
    private static final int MAX_CAUSES = 20;
    /** The timeout of a count without a check: not from the settings, which are not checked yet then, and short, as the start waits for it. */
    private static final int RECOUNT_SECONDS = 60;

    private final SanityManager manager;
    private final Settings settings;
    private final UserTransaction userTransaction;
    private final int batchSize;
    private final UncheckableObjects uncheckable;

    public SanitizerBean() {
        this(null, Settings.getInstance());
    }

    @Inject
    public SanitizerBean(final EntityManager entityManager, final UserTransaction userTransaction) {
        this(new SanityManager(Settings.getInstance(), entityManager), Settings.getInstance(), userTransaction);
    }

    public SanitizerBean(final EntityManager entityManager, final Settings settings) {
        this(new SanityManager(settings, entityManager), settings, null);
    }

    public SanitizerBean(final SanityManager manager) {
        this(manager, Settings.getInstance(), null);
    }

    public SanitizerBean(final SanityManager manager, final Settings settings, final UserTransaction userTransaction) {
        this(manager, settings, userTransaction, DEFAULT_BATCH_SIZE);
    }

    SanitizerBean(final SanityManager manager, final Settings settings, final UserTransaction userTransaction, final int batchSize) {
        this(manager, settings, userTransaction, batchSize, DEFAULT_ROOM);
    }

    /**
     * @param batchSize How many Data Objects are looked up at a time
     * @param room      How many Data Objects which can't be checked are remembered
     */
    SanitizerBean(final SanityManager manager, final Settings settings, final UserTransaction userTransaction, final int batchSize, final int room) {
        this.manager = manager;
        this.settings = settings;
        this.userTransaction = userTransaction;
        this.batchSize = batchSize;
        this.uncheckable = new UncheckableObjects(room);
    }

    /**
     * <p>Runs the sanity check (RUNTIME.md, "Checking the content"). Each Data Object is
     * checked in its own transaction with the stream timeout, as reading a large
     * object takes time; a run reads at most
     * {@code eds.sanity.check.max.percent} of the storage capacity. The outcome is kept in the
     * {@link SanityReport} for the health check: each mark of a damaged object
     * as soon as it has committed, so it is counted also if the run is broken
     * off, and the rest when the run has ended. A transaction which fails
     * for an object (its timeout, a failure at the commit) leaves that object
     * unresolved, and the run goes on; one which fails
     * again in a later run raises the alarm, and one whose content the
     * database can't read raises it at once, without a mark. A run which
     * ends by an exception is told in the report too.</p>
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void sanitize() {
        boolean ended = false;
        try {
            runChecks();
            ended = true;
        } finally {
            if (!ended) {
                SanityReport.checkFailed();
            }
        }
    }

    /**
     * Counts the Data Objects which are marked as failed, for the
     * {@link SanityReport}, without reading any content. The start of the
     * stone and the cleaning ask for it, so a count which fails is logged and
     * told in the report, and doesn't stop them.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void recount() {
        try {
            final long marks = SanityReport.marks();
            SanityReport.counted(countFailed(RECOUNT_SECONDS), marks);
        } catch (EDSException | PersistenceException | IllegalStateException e) {
            LOGGER.error("The Data Objects which are marked as failed could not be counted, so their number is not known until the next count, within about an hour.", e);
        }
    }

    /**
     * Removes what has expired, each kind in a transaction of its own:
     * Sessions first, so the row of an invitation which a request holds
     * doesn't keep an expired Session, which holds a copy of keys. The Data
     * Objects which are marked as failed are counted again too. It needs
     * neither the MasterKey nor the claim of the checks, so a long check
     * doesn't hold it up.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void clean() {
        inTransaction(manager::clearExpiredSessions);
        recount();
        inTransaction(manager::clearExpiredInvitations);
    }

    private void inTransaction(final Runnable work) {
        StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(), () -> {
            work.run();
            return null;
        });
    }

    private void runChecks() {
        final int timeout = settings.getStreamTransactionTimeout();
        final LocalDateTime dueDate = manager.findDueDate();
        final Counts counts = (dueDate != null) ? checkAll(timeout, dueDate) : new Counts();
        SanityReport.uncheckable(uncheckable.alarms(), uncheckable.hasMore());
        // By the age which is set now; a run which was switched off tells what it left.
        final LocalDateTime dueNow = manager.findDueDate();
        final SanityReport.Run run = StreamTransaction.run(userTransaction, timeout, () -> new SanityReport.Run(Utilities.newDate(), dueNow != null,
                counts.checked, counts.flawed, counts.unresolved, manager.countDue((dueNow != null) ? dueNow : dueDate), manager.findOldestCheck()));

        // Asked before the count: a mark which is counted from here on is kept by the report, whether this count holds it or not.
        // Asked after the checks: the marks of this run are in the count, and would be added a second time if it were asked before them.
        final long marks = SanityReport.marks();
        final long failedTotal = countFailed(timeout);
        SanityReport.completed(run, failedTotal, marks);
        LOGGER.info("Completed Sanity check, found {} flaws out of {} checked Data Objects; {} are marked as failed; {} could not be resolved and are left for the next run; {} are still due.",
                run.flawed(), run.checked(), failedTotal, run.unresolved(), run.due());
    }

    /** Counts the marked Data Objects; a count which fails is told in the report. */
    private long countFailed(final int timeout) {
        final long failed;
        boolean counted = false;
        try {
            failed = StreamTransaction.run(userTransaction, timeout, manager::countFailed);
            counted = true;
        } finally {
            if (!counted) {
                SanityReport.countFailed();
            }
        }

        return failed;
    }

    /**
     * <p>Checks the Data Objects in two parts. The first goes through those
     * which are due, the one whose check is the longest ago first, and leaves
     * out the ones which could not be checked before. The second tries those
     * again, whatever their age. While there are any, the first part has half
     * of what the run may read, so both parts get their turn.</p>
     *
     * <p>Each part tries at least one, and ends at its limit, or after
     * {@link #MAX_TRANSACTION_FAILURES_IN_A_ROW} transactions in a row which
     * failed. If the checks are switched off, both end after the Data Object
     * which is being read.</p>
     *
     * @param timeout Timeout of each transaction, in seconds
     * @param dueDate What was last checked at this date or before it is due, for the whole run
     * @return How many were checked, how many of them had a flaw, and how many could not be resolved
     */
    private Counts checkAll(final int timeout, final LocalDateTime dueDate) {
        final Counts counts = new Counts();
        final long limit = StreamTransaction.run(userTransaction, timeout, manager::findRunLimit);
        final List<Long> earlier = uncheckable.runBegins();

        final Part first = new Part(counts, earlier.isEmpty() ? limit : (limit / 2));
        uncheckable.dueEnded(checkDue(timeout, dueDate, first));
        first.tellFailures();

        final Part second = new Part(counts, limit);
        for (final Long id : earlier) {
            if (goesOn(second)) {
                tryOne(id, timeout, second);
            }
        }
        second.tellFailures();
        if (counts.unreadable > 0) {
            LOGGER.error("The database could not read the content of {} Data Objects in this run, the first {} of which are named above. "
                            + "They are not marked as failed. Check the disk and the database.",
                    counts.unreadable, Math.min(counts.unreadable, MAX_UNREADABLE_LOGGED));
        }
        if (counts.switchedOff) {
            LOGGER.info("The sanity check was switched off while it ran, so the run ended; the Data Objects not yet tried are left.");
        } else {
            uncheckable.runEnded();
        }

        return counts;
    }

    /**
     * Goes through the Data Objects which are due, batch by batch, each batch
     * after the last one of the batch before. If the limit is reached and
     * nothing of the batch is left but what the second part tries, it still
     * asks whether any are due behind it.
     *
     * @return Whether it came to the end of them
     */
    private boolean checkDue(final int timeout, final LocalDateTime dueDate, final Part part) {
        List<DueObject> batch = nextBatch(timeout, dueDate, uncheckable.place());
        boolean through = true;
        while (through && !batch.isEmpty() && mayAsk(part)) {
            for (final DueObject due : batch) {
                if (!uncheckable.holds(due.id())) {
                    if (goesOn(part)) {
                        uncheckable.tries(due);
                        tryOne(due.id(), timeout, part);
                    } else {
                        through = false;
                    }
                }
            }
            // Asked before the next batch is: a part which stopped for its failures must not meet a failing database there.
            batch = (through && mayAsk(part)) ? nextBatch(timeout, dueDate, batch.getLast()) : batch;
        }

        return batch.isEmpty();
    }

    /** Whether the part may look for more, also if it may not read them any more, as it has reached its limit. */
    private boolean mayAsk(final Part part) {
        part.counts.switchedOff |= !manager.isEnabled();

        return !part.counts.switchedOff && !part.failsInARow();
    }

    /** Once it has seen that the checks are switched off, the run doesn't go on, also if they are switched on again: it would pass over what it has skipped. */
    private boolean goesOn(final Part part) {
        return mayAsk(part) && part.mayRead();
    }

    /**
     * Checks one Data Object, and remembers it if that did not come to its
     * end. The alarm is raised for one which fails again, and at once for one
     * which the database can't read, and for one whose check ends by what is
     * not expected here; that is not caught, so it ends the run.
     */
    private void tryOne(final Long id, final int timeout, final Part part) {
        final boolean again = uncheckable.forget(id);
        // Stays so if the check throws what is not expected.
        Attempt attempt = Attempt.UNEXPECTED;
        try {
            attempt = check(id, timeout, part);
        } finally {
            if (attempt != Attempt.DONE) {
                uncheckable.remember(id, again || (attempt != Attempt.UNRESOLVED));
            }
            SanityReport.uncheckable(uncheckable.alarms(), uncheckable.hasMore());
        }
    }

    /**
     * Checks one Data Object in its own transaction. A read or a transaction
     * which fails for it (it could not be started, the timeout rolled it
     * back, the commit failed) leaves it unresolved: not checked and not
     * damaged, as it was not confirmed that a verdict was stored. If the
     * database says that it can't read its files, the content may be sound
     * behind a damaged index, so it is not marked either. Other failures,
     * such as a programming error, are not caught here.
     */
    private Attempt check(final Long id, final int timeout, final Part part) {
        Attempt attempt;
        try {
            // Without a verdict there is nothing to lose, so a transaction which is marked rollback-only is no failure then.
            final SanityManager.Outcome outcome = StreamTransaction.run(userTransaction, timeout, () -> manager.processEntity(id),
                    answer -> answer.status() == SanityStatus.BLOCKED);
            part.add(outcome);
            if (outcome.status() == SanityStatus.FAILED) {
                // The mark has committed: it is told now, as a later step of the run may fail.
                SanityReport.contentFailed();
                LOGGER.error("The Data Object with the internal Id {} failed the sanity check; {}.", id, outcome.flaw());
            }
            attempt = Attempt.DONE;
        } catch (EDSException | PersistenceException | IllegalStateException e) {
            final SQLException unreadable = findUnreadable(e);
            if (unreadable != null) {
                part.addUnreadable();
                final Level level = (part.counts.unreadable <= MAX_UNREADABLE_LOGGED) ? Level.ERROR : Level.DEBUG;
                LOGGER.atLevel(level).log("The database could not read the content of the Data Object with the internal Id {}, which is not marked as failed: {} (SQL state {})",
                        id, unreadable.getMessage(), unreadable.getSQLState());
                attempt = Attempt.UNREADABLE;
            } else {
                part.addTransactionFailure();
                LOGGER.error("The sanity check of the Data Object with the internal Id {} could not be completed, and a verdict was not confirmed stored: {}{}",
                        id, e.getMessage(), (e.getCause() == null) ? "" : (" (" + e.getCause().getMessage() + ")"));
                attempt = Attempt.UNRESOLVED;
            }
            LOGGER.atDebug().setCause(e).addArgument(id).log("The failure of the sanity check of the Data Object with the internal Id {}.");
        }

        return attempt;
    }

    /** The error by which the database says that it can't read its own files, or null if the failure has none in its causes. */
    private static SQLException findUnreadable(final Throwable failure) {
        SQLException found = null;
        Throwable cause = failure;
        for (int depth = 0; (found == null) && (cause != null) && (depth < MAX_CAUSES); depth++) {
            if ((cause instanceof SQLException sql) && (sql.getSQLState() != null)
                    && (sql.getSQLState().startsWith(INTERNAL_ERROR) || FILE_ERRORS.contains(sql.getSQLState()))) {
                found = sql;
            }
            cause = cause.getCause();
        }

        return found;
    }

    private List<DueObject> nextBatch(final int timeout, final LocalDateTime dueDate, final DueObject after) {
        return StreamTransaction.run(userTransaction, timeout, () -> manager.findNextBatch(dueDate, batchSize, after));
    }

    /** How the check of one Data Object ended. */
    private enum Attempt {
        DONE, UNRESOLVED, UNREADABLE, UNEXPECTED
    }

    /** What a run has done so far. */
    private static final class Counts {
        private long checked;
        private long flawed;
        private long unresolved;
        /** Those of the unresolved ones which the database can't read. */
        private long unreadable;
        /** Counted as the storage capacity is: the stored length and an amount for each Data Object. */
        private long bytes;
        private boolean switchedOff;

        private void addUnreadable() {
            unreadable++;
        }

        private void addUnresolved(final long length) {
            unresolved++;
            addBytes(length);
        }

        private void addChecked(final long length, final boolean failed) {
            checked++;
            flawed += failed ? 1 : 0;
            addBytes(length);
        }

        private void addBytes(final long length) {
            bytes += length + SchemaManager.OBJECT_BYTES;
        }
    }

    /** One of the two parts of a run. Both add to the same counts, and each has its own failures in a row. */
    private static final class Part {
        private final Counts counts;
        private final long limit;
        private boolean begun = false;
        private int failuresInARow = 0;

        /** @param limit How much the run may have read when this part ends, in bytes */
        private Part(final Counts counts, final long limit) {
            this.counts = counts;
            this.limit = limit;
        }

        /** Whether the limit allows one more; the first one always, however large it is. */
        private boolean mayRead() {
            return !begun || (counts.bytes < limit);
        }

        private boolean failsInARow() {
            return failuresInARow >= MAX_TRANSACTION_FAILURES_IN_A_ROW;
        }

        private void addTransactionFailure() {
            addFailure();
            failuresInARow++;
        }

        /** The database has answered, so it says nothing about the failures in a row: neither one more, nor the end of them. */
        private void addUnreadable() {
            addFailure();
            counts.addUnreadable();
        }

        private void addFailure() {
            begun = true;
            counts.addUnresolved(0);
        }

        private void add(final SanityManager.Outcome outcome) {
            begun = true;
            failuresInARow = 0;
            if (outcome.status() == SanityStatus.BLOCKED) {
                counts.addUnresolved(outcome.length());
            } else {
                counts.addChecked(outcome.length(), outcome.status() == SanityStatus.FAILED);
            }
        }

        private void tellFailures() {
            if (failuresInARow >= MAX_TRANSACTION_FAILURES_IN_A_ROW) {
                LOGGER.error("A part of the sanity check stopped after {} transactions in a row failed; the Data Objects not yet tried are left for the next run.", failuresInARow);
            }
        }
    }
}
