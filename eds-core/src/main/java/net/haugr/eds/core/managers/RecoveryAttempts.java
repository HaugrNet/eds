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
package net.haugr.eds.core.managers;

import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.status.StatusCollector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The refusals of the account recovery code, which can be asked for by
 * anyone who knows an account name. They are counted for the status of the
 * stone, as a number only, and told in the log at most once a minute with how
 * many there were since the one before, so nobody can flood the log with
 * guesses. Neither the name nor the code is ever logged.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RecoveryAttempts {

    private static final Logger LOGGER = LoggerFactory.getLogger(RecoveryAttempts.class);
    private static final long SUMMARY_MILLIS = 60_000;

    private static final AtomicLong SINCE_SUMMARY = new AtomicLong();
    private static final AtomicLong LAST_SUMMARY = new AtomicLong(0);

    private RecoveryAttempts() {
        // Only static.
    }

    /**
     * An account recovery code was refused.
     */
    static void refused() {
        StatusCollector.getInstance().recoveryRefused();
        SINCE_SUMMARY.incrementAndGet();
        final long now = System.currentTimeMillis();
        final long last = LAST_SUMMARY.get();
        if (((now - last) >= SUMMARY_MILLIS) && LAST_SUMMARY.compareAndSet(last, now)) {
            LOGGER.warn("{} account recovery code(s) were refused since the last such message.", SINCE_SUMMARY.getAndSet(0));
        }
    }

    /**
     * Starts the count and the minute anew, for the tests.
     */
    static void reset() {
        SINCE_SUMMARY.set(0);
        LAST_SUMMARY.set(0);
    }

    /**
     * A recovery succeeded, which is told as it happens, as it changes an account.
     *
     * @param externalId External ID of the Member, not the name
     */
    static void recovered(final String externalId) {
        LOGGER.info("The account {} was recovered with its account recovery code.", externalId);
    }
}
