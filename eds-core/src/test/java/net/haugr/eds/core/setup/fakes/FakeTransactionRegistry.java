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
package net.haugr.eds.core.setup.fakes;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The registry of the transaction of the current thread, as a transaction
 * manager keeps it, for the tests of what is tied to a transaction: the
 * resources it holds, the synchronizations which are told how it ended, and
 * the failure of a registration when the transaction is doomed. A
 * transaction is a thread's own (as in JTA) and can be put aside and
 * taken up again, or ended from another thread (as the reaper does).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class FakeTransactionRegistry implements TransactionSynchronizationRegistry {

    /** What Narayana throws when the transaction can't take a synchronization: an unchecked rollback exception. */
    public static final class RollbackFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RollbackFailure(final String message) {
            super(message);
        }
    }

    /** The transaction of the thread: one for all registries, each knows its own by {@code Tx.owner}. */
    private static final ThreadLocal<Tx> CURRENT = new ThreadLocal<>();

    /** One transaction: its status, resources and synchronizations. */
    public static final class Tx {
        private final FakeTransactionRegistry owner;
        private int status = Status.STATUS_ACTIVE;
        private final Map<Object, Object> resources = new HashMap<>();
        private final List<Synchronization> interposed = new ArrayList<>();
        private RuntimeException registrationFailure = null;
        private boolean registrationRollsBack = false;

        private Tx(final FakeTransactionRegistry owner) {
            this.owner = owner;
        }

        private void ended(final int outcome) {
            status = outcome;
        }

        private void markedForRollback() {
            status = Status.STATUS_MARKED_ROLLBACK;
        }
    }

    /**
     * Starts a transaction for the current thread.
     *
     * @return The transaction
     */
    public Tx begin() {
        final Tx tx = new Tx(this);
        CURRENT.set(tx);

        return tx;
    }

    /**
     * Puts the current thread's transaction aside: the thread has none, until it takes one up.
     *
     * @return The transaction
     */
    public Tx detach() {
        final Tx tx = mine();
        CURRENT.remove();

        return tx;
    }

    /**
     * Makes the transaction the current thread's.
     *
     * @param tx The transaction
     */
    public void attach(final Tx tx) {
        CURRENT.set(tx);
    }

    /**
     * The next registration of a synchronization fails, as when the transaction is being rolled back.
     *
     * @param rollback True for a RollbackException, false for an IllegalStateException
     */
    public void failRegistration(final boolean rollback) {
        final Tx tx = mine();
        tx.registrationRollsBack = rollback;
        tx.registrationFailure = new IllegalStateException("The transaction is doomed.");
    }

    /** Marks the current transaction for rollback only. */
    public void markRollbackOnly() {
        setRollbackOnly();
    }

    /** Commits the current thread's transaction, which is then gone from the thread. */
    public void commit() {
        end(detach(), Status.STATUS_COMMITTED, true);
    }

    /** Rolls the current thread's transaction back, which is then gone from the thread. */
    public void rollback() {
        end(detach(), Status.STATUS_ROLLEDBACK, false);
    }

    /**
     * Ends a transaction by a rollback, from any thread, as the reaper does.
     *
     * @param tx The transaction
     */
    public void rollbackFrom(final Tx tx) {
        end(tx, Status.STATUS_ROLLEDBACK, false);
    }

    private static void end(final Tx tx, final int outcome, final boolean before) {
        if (before) {
            for (final Synchronization synchronization : List.copyOf(tx.interposed)) {
                synchronization.beforeCompletion();
            }
        }
        tx.ended(outcome);
        for (final Synchronization synchronization : List.copyOf(tx.interposed)) {
            synchronization.afterCompletion(outcome);
        }
    }

    /** The thread's transaction, if it was begun on this registry. */
    private Tx mine() {
        final Tx tx = CURRENT.get();

        return ((tx != null) && (tx.owner == this)) ? tx : null;
    }

    private Tx tx() {
        final Tx tx = mine();
        if (tx == null) {
            throw new IllegalStateException("No transaction.");
        }

        return tx;
    }

    @Override
    public Object getTransactionKey() {
        return mine();
    }

    @Override
    public void putResource(final Object key, final Object value) {
        tx().resources.put(key, value);
    }

    @Override
    public Object getResource(final Object key) {
        return tx().resources.get(key);
    }

    @Override
    public void registerInterposedSynchronization(final Synchronization synchronization) {
        final Tx tx = tx();
        if (tx.registrationFailure != null) {
            final RuntimeException failure = tx.registrationFailure;
            tx.registrationFailure = null;
            if (tx.registrationRollsBack) {
                throw new RollbackFailure("The transaction is doomed.");
            }
            throw failure;
        }
        if (tx.status == Status.STATUS_MARKED_ROLLBACK) {
            throw new RollbackFailure("The transaction is marked for rollback.");
        }
        tx.interposed.add(synchronization);
    }

    @Override
    public int getTransactionStatus() {
        final Tx tx = mine();

        return (tx == null) ? Status.STATUS_NO_TRANSACTION : tx.status;
    }

    @Override
    public void setRollbackOnly() {
        tx().markedForRollback();
    }

    @Override
    public boolean getRollbackOnly() {
        return tx().status == Status.STATUS_MARKED_ROLLBACK;
    }
}
