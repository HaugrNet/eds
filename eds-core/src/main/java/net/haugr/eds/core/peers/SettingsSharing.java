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

/**
 * <p>Tells the other stones of the database that the settings changed (PLAN.md,
 * Several stones on one database), once the transaction which changed them
 * has committed, so that what they read is what was stored. The stone which
 * got the request has set them in its memory already; the others read them
 * again.</p>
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
     * Runs something once the current transaction has committed, or at once if
     * there is none; if it rolls back, it isn't run.
     *
     * @param transactions The registry of the transaction, or null
     * @param action       What to do
     */
    public static void afterCommit(final TransactionSynchronizationRegistry transactions, final Runnable action) {
        if ((transactions != null) && (transactions.getTransactionStatus() == Status.STATUS_ACTIVE)) {
            transactions.registerInterposedSynchronization(new Synchronization() {
                @Override
                public void beforeCompletion() {
                    // Nothing to do before.
                }

                @Override
                public void afterCompletion(final int status) {
                    if (status == Status.STATUS_COMMITTED) {
                        action.run();
                    }
                }
            });
        } else {
            action.run();
        }
    }
}
