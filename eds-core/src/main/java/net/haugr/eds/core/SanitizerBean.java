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
import java.util.List;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.Settings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * <p>The Sanity checks are run hourly by the runtime (see the
 * SanitizerSchedule in eds-quarkus), and optionally once after each start.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@ApplicationScoped
@Transactional
public class SanitizerBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(SanitizerBean.class);
    private static final int DEFAULT_BATCH_SIZE = 100;
    /** A run stops after this many transactions in a row failed, as each may have waited up to the transaction timeout. */
    static final int MAX_TRANSACTION_FAILURES_IN_A_ROW = 5;
    /** The timeout of the count at the start: not from the settings, which are not checked yet then, and short, as the start waits for it. */
    private static final int RECOUNT_SECONDS = 60;

    private final SanityManager manager;
    private final Settings settings;
    private final UserTransaction userTransaction;
    private final int batchSize;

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

    /**
     * @param batchSize How many Data Objects are looked up at a time
     */
    SanitizerBean(final SanityManager manager, final Settings settings, final UserTransaction userTransaction, final int batchSize) {
        this.manager = manager;
        this.settings = settings;
        this.userTransaction = userTransaction;
        this.batchSize = batchSize;
    }

    /**
     * <p>Runs the sanity check (PLAN.md, S4). Each Data Object is checked
     * in its own transaction with the stream timeout, as reading a large
     * object takes time; a run checks at most
     * {@code eds.sanity.check.max.objects}. The outcome is kept in the
     * {@link SanityReport} for the health check: each mark of a damaged object
     * as soon as it has committed, so it is counted also if the run is broken
     * off, and the rest when the run has ended. A transaction which fails
     * for an object (its timeout, a failure at the commit) leaves that object
     * unresolved, as a failed check does, and the run goes on. A run which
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
     * stone asks for it, so a count which fails is logged and told in the
     * report, and doesn't stop the start.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void recount() {
        try {
            final long marks = SanityReport.marks();
            SanityReport.counted(countFailed(RECOUNT_SECONDS), marks);
        } catch (EDSException | PersistenceException | IllegalStateException e) {
            LOGGER.error("The Data Objects which are marked as failed could not be counted, so their number is not known until a sanity check has ended: {}", e.getMessage(), e);
        }
    }

    private void runChecks() {
        final int timeout = settings.getStreamTransactionTimeout();
        StreamTransaction.run(userTransaction, timeout, () -> {
            manager.clearExpired();
            return null;
        });

        final boolean enabled = manager.isEnabled();
        final Counts counts = enabled ? checkAll(timeout) : new Counts();

        // Asked before the count: a mark which is counted from here on is kept by the report, whether this count holds it or not.
        // Asked after the checks: the marks of this run are in the count, and would be added a second time if it were asked before them.
        final long marks = SanityReport.marks();
        final long failedTotal = countFailed(timeout);
        SanityReport.completed(Utilities.newDate(), enabled, counts.checked, counts.flawed, failedTotal, marks);
        LOGGER.info("Completed Sanity check, found {} flaws out of {} checked Data Objects; {} are marked as failed; {} could not be resolved and are left for the next run.",
                counts.flawed, counts.checked, failedTotal, counts.unresolved);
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
     * Checks the Data Objects, batch by batch, until none are left or the
     * limit of a run is reached. Each batch goes on after the last id tried,
     * so an object which can't be resolved now (a failure of the database, a
     * lock, a replacement meanwhile) is left for the next run and does not
     * stop the ones behind it. It does not use up the limit of checks, but a
     * run stops after as many unresolved ones as that limit, so it is bounded
     * (at most twice the limit are tried), and after
     * {@link #MAX_TRANSACTION_FAILURES_IN_A_ROW} transactions in a row which
     * failed.
     *
     * @param timeout Timeout of each transaction, in seconds
     * @return How many were checked, how many of them had a flaw, and how many could not be resolved
     */
    private Counts checkAll(final int timeout) {
        final Counts counts = new Counts();
        List<Long> ids = nextBatch(timeout, 0L);
        while (!ids.isEmpty()) {
            for (final Long id : ids) {
                if (reachedLimit(counts)) {
                    break;
                }
                check(id, timeout, counts);
                counts.passed(id);
            }
            // The limit is tried before the next batch is asked for: a run which stopped for it must not meet a failing database there.
            ids = reachedLimit(counts) ? List.of() : nextBatch(timeout, counts.last);
        }

        if (counts.failuresInARow >= MAX_TRANSACTION_FAILURES_IN_A_ROW) {
            LOGGER.error("The sanity check stopped after {} transactions in a row failed; the Data Objects not yet tried are left for the next run.", counts.failuresInARow);
        }

        return counts;
    }

    /**
     * Checks one Data Object in its own transaction. A transaction which
     * fails for it (it could not be started, the timeout rolled it back, the
     * commit failed) leaves it unresolved: not checked and not damaged, as
     * it was not confirmed that a verdict was stored. Other failures, those
     * of the strict calls of a run and any programming error, are not caught
     * here ({@code processEntity} itself answers BLOCKED for any
     * {@code RuntimeException} of the check, and logs it).
     */
    private void check(final Long id, final int timeout, final Counts counts) {
        try {
            // A check which could not be resolved answers BLOCKED, also when the database failure it met marked the transaction rollback-only.
            final SanityStatus result = StreamTransaction.run(userTransaction, timeout, () -> manager.processEntity(id), status -> status == SanityStatus.BLOCKED);
            counts.add(result);
            if (result == SanityStatus.FAILED) {
                // The mark has committed: it is told now, as a later step of the run may fail.
                SanityReport.contentFailed();
            }
        } catch (EDSException | IllegalStateException e) {
            LOGGER.error("The sanity check of the Data Object with the internal Id {} could not be completed, its transaction failed, and a verdict was not confirmed stored: {}{}",
                    id, e.getMessage(), (e.getCause() == null) ? "" : (" (" + e.getCause().getMessage() + ")"));
            LOGGER.atDebug().setCause(e).addArgument(id).log("The failure of the transaction of the sanity check of the Data Object with the internal Id {}.");
            counts.addTransactionFailure();
        }
    }

    private boolean reachedLimit(final Counts counts) {
        return manager.reachedLimit(counts.checked) || manager.reachedLimit(counts.unresolved) || (counts.failuresInARow >= MAX_TRANSACTION_FAILURES_IN_A_ROW);
    }

    private List<Long> nextBatch(final int timeout, final long afterId) {
        return StreamTransaction.run(userTransaction, timeout, () -> manager.findNextBatch(batchSize, afterId));
    }

    private static final class Counts {
        private long checked = 0;
        private long flawed = 0;
        private long unresolved = 0;
        private long last = 0;
        private int failuresInARow = 0;

        /** The last Data Object which was tried: the next batch goes on after it. */
        private void passed(final long id) {
            last = id;
        }

        private void addTransactionFailure() {
            unresolved++;
            failuresInARow++;
        }

        private void add(final SanityStatus status) {
            failuresInARow = 0;
            if (status == SanityStatus.BLOCKED) {
                unresolved++;
            } else {
                checked++;
                flawed += (status == SanityStatus.FAILED) ? 1 : 0;
            }
        }
    }
}
