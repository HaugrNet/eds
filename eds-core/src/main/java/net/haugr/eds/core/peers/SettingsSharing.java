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
package net.haugr.eds.core.peers;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntPredicate;

/**
 * <p>Tells the other stones of the database that the settings changed (PLAN.md,
 * Several stones on one database), once the transaction which changed them
 * has committed, so that what they read is what was stored. The stone which
 * got the request sets them in its memory when the transaction has committed
 * too; the others read them again.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class SettingsSharing {

    private static final AtomicReference<Runnable> TELLER = new AtomicReference<>();

    private SettingsSharing() {
        // Utility class.
    }

    /**
     * Installs what tells the other stones; null removes it, and a stone is alone.
     *
     * @param teller What to do once a change of the settings is committed
     */
    public static void install(final Runnable teller) {
        TELLER.set(teller);
    }

    /**
     * The settings were changed in the current transaction: the other stones
     * are told when it has committed, or at once if there is none.
     *
     * @param transactions The registry of the transaction, or null
     */
    public static void changed(final TransactionSynchronizationRegistry transactions) {
        final Runnable teller = TELLER.get();
        if (teller != null) {
            afterCommit(transactions, teller);
        }
    }

    /**
     * Runs something once the current transaction has ended without a commit, and at once if it has ended that way
     * or can't commit any more; not at all if there is none or it has committed. If the transaction can't take
     * the registration, the action is run and the exception goes on. It runs where the transaction ends, so it
     * must not throw: the transaction manager drops the exception.
     *
     * @param transactions The registry of the transaction, or null
     * @param action       What to do
     */
    public static void afterRollback(final TransactionSynchronizationRegistry transactions, final Runnable action) {
        final int status = statusOf(transactions);
        if (status == Status.STATUS_ACTIVE) {
            try {
                transactions.registerInterposedSynchronization(new Ending(outcome -> outcome != Status.STATUS_COMMITTED, action));
            } catch (RuntimeException e) {
                action.run();
                throw e;
            }
        } else if (cannotCommit(status)) {
            action.run();
        }
    }

    private static int statusOf(final TransactionSynchronizationRegistry transactions) {
        return (transactions == null) ? Status.STATUS_NO_TRANSACTION : transactions.getTransactionStatus();
    }

    /**
     * Whether a transaction in this status is rolled back or can't commit any more. UNKNOWN counts too: it is not
     * known that it committed, and what the caller undoes with it, a lock, is the safe side. Narayana gives a
     * heuristic outcome as COMMITTED, so UNKNOWN is rare.
     */
    private static boolean cannotCommit(final int status) {
        return (status == Status.STATUS_MARKED_ROLLBACK) || (status == Status.STATUS_ROLLING_BACK) || (status == Status.STATUS_ROLLEDBACK)
                || (status == Status.STATUS_UNKNOWN);
    }

    /**
     * Runs something once the current transaction has committed, or at once if
     * there is none; if it rolls back, or can't commit any more, it isn't run.
     * It runs where the transaction ends, so it must not throw: the transaction
     * manager drops the exception.
     *
     * @param transactions The registry of the transaction, or null
     * @param action       What to do
     */
    public static void afterCommit(final TransactionSynchronizationRegistry transactions, final Runnable action) {
        final int status = statusOf(transactions);
        if (status == Status.STATUS_NO_TRANSACTION) {
            action.run();
        } else if (status == Status.STATUS_ACTIVE) {
            transactions.registerInterposedSynchronization(new Ending(outcome -> outcome == Status.STATUS_COMMITTED, action));
        }
    }

    /** Runs the action when the transaction has ended in a way which the test names. */
    private static final class Ending implements Synchronization {
        private final IntPredicate when;
        private final Runnable action;

        private Ending(final IntPredicate when, final Runnable action) {
            this.when = when;
            this.action = action;
        }

        @Override
        public void beforeCompletion() {
            // Nothing to do before.
        }

        @Override
        public void afterCompletion(final int outcome) {
            if (when.test(outcome)) {
                action.run();
            }
        }
    }
}
