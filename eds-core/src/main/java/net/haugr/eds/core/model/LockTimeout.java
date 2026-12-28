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
package net.haugr.eds.core.model;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>How long a request waits for a lock of the database before it gives up.
 * A write which waits for a row which a long upload holds would otherwise
 * stand in line with its connection and its thread for as long as the upload
 * lasts. The operator sets it with {@value #PROPERTY} or, if that is not set,
 * the variable {@value #ENV}, in milliseconds; the default is
 * {@value #DEFAULT_MILLIS}. It is read where it is used, so a change of the
 * property reaches the next request. Only a whole number from 1 to
 * {@value #LARGEST_MILLIS} is taken, anything else is the default: a typo can
 * never switch the limit off. It is not a setting kept in the database.</p>
 *
 * <p>PostgreSQL's {@code lock_timeout} is for each lock the request waits for,
 * not for the request as a whole; a request which waits for several locks one
 * after the other may wait several times as long. The statements which set it
 * are here, as {@link #apply(Connection, long)}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class LockTimeout {

    /** The environment variable with the wait, in milliseconds. */
    public static final String ENV = "EDS_DB_LOCK_TIMEOUT";
    /** The system property with the wait, as the variable (for tests). */
    public static final String PROPERTY = "eds.db.lock.timeout";
    /** The wait when nothing is set, in milliseconds. */
    public static final long DEFAULT_MILLIS = 3000;
    /** The longest wait which is taken, in milliseconds: ten minutes. */
    public static final long LARGEST_MILLIS = 600_000;
    /** How long the end of a write of large content waits for a lock, at least: the work of hours must not be lost for a row held a few seconds. */
    public static final long TAIL_MILLIS = 30_000;
    /**
     * How long who ends an account or changes its role waits in the queue of the Member, at most: the writes of the Member which
     * are under way go first. It leaves the rest of the minute which a transaction has to the work.
     */
    public static final long TURN_MILLIS = 45_000;
    /** The writes under way may wait for several locks one after the other: the turn is as many ordinary waits long. */
    private static final int WAITS_OF_A_TURN = 15;
    /** What {@link #apply(Connection, long)} answers when there is nothing to put back. */
    public static final long NOTHING_TO_RESTORE = -1;

    private static final Logger LOGGER = LoggerFactory.getLogger(LockTimeout.class);
    private static final String POSTGRESQL = "PostgreSQL";
    private static final String H2 = "H2";

    private LockTimeout() {
        // Utility class, no instances.
    }

    /**
     * The wait the operator set, or the default.
     *
     * @return Milliseconds, from 1 to {@value #LARGEST_MILLIS}
     */
    public static long millis() {
        String value = System.getProperty(PROPERTY);
        if ((value == null) || value.isBlank()) {
            value = System.getenv(ENV);
        }
        if ((value == null) || value.isBlank()) {
            return DEFAULT_MILLIS;
        }
        try {
            final long parsed = Long.parseLong(value.trim());
            if ((parsed >= 1) && (parsed <= LARGEST_MILLIS)) {
                return parsed;
            }
        } catch (NumberFormatException _) {
            // The default, below.
        }
        LOGGER.warn("{} is not a whole number of milliseconds from 1 to {}: the default of {} is used.", ENV, LARGEST_MILLIS, DEFAULT_MILLIS);

        return DEFAULT_MILLIS;
    }

    /**
     * The wait for the queue of a Member by who ends the account or changes its role: 15 ordinary waits, at most
     * {@value #TURN_MILLIS} milliseconds, and never less than the ordinary one.
     *
     * @return Milliseconds
     */
    public static long turnMillis() {
        final long ordinary = millis();

        return Math.clamp(WAITS_OF_A_TURN * ordinary, ordinary, Math.max(ordinary, TURN_MILLIS));
    }

    /**
     * Sets how long the transaction of the connection waits for a lock. On
     * PostgreSQL the setting ends with the transaction by itself (SET LOCAL),
     * and nothing is to be put back. On H2, which is the database of the test
     * stone, the setting belongs to the connection, so the one it had is read
     * and given back to {@link #restore}.
     *
     * @param connection The connection of the transaction
     * @param millis     The wait
     * @return The wait H2 had before, in milliseconds; {@link #NOTHING_TO_RESTORE} on PostgreSQL or an unknown database
     * @throws SQLException if the database refuses
     */
    public static long apply(final Connection connection, final long millis) throws SQLException {
        final String product = connection.getMetaData().getDatabaseProductName();
        if (POSTGRESQL.equalsIgnoreCase(product)) {
            try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('lock_timeout', ?, true)")) {
                statement.setString(1, Long.toString(millis));
                statement.execute();
            }
            return NOTHING_TO_RESTORE;
        }
        if (H2.equalsIgnoreCase(product)) {
            long before = NOTHING_TO_RESTORE;
            try (PreparedStatement statement = connection.prepareStatement("SELECT LOCK_TIMEOUT()"); ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    before = result.getLong(1);
                }
            }
            setH2(connection, millis);
            return before;
        }

        return NOTHING_TO_RESTORE;
    }

    /**
     * Puts back the wait H2 had, as {@link #apply} told it.
     *
     * @param connection The connection of the transaction
     * @param previous   What {@link #apply} answered
     * @throws SQLException if the database refuses
     */
    public static void restore(final Connection connection, final long previous) throws SQLException {
        if (previous >= 0) {
            setH2(connection, previous);
        }
    }

    /**
     * Once the last byte of an upload or of a copy of large content is written, and before the first statement which waits for
     * a row again (the hold of the Trustee row, which comes before the change of the stored bytes of the Circle), the request is
     * told to wait long for a lock: it has written for as long as its client or the content took, and must not be rolled back,
     * and so lost, because a short change of a trustee holds a row a few seconds. The wait for a lock at its start was the
     * short one of a request ({@link #millis()}).
     *
     * @param connection The connection of the transaction
     * @param written    What the write gave
     * @param <T>        What a write gives
     * @return What the write gave
     * @throws SQLException if the database refuses
     */
    public static <T> T waitLongerAtTheEnd(final Connection connection, final T written) throws SQLException {
        apply(connection, Math.max(millis(), TAIL_MILLIS));

        return written;
    }

    private static void setH2(final Connection connection, final long millis) throws SQLException {
        try (PreparedStatement set = connection.prepareStatement("SET LOCK_TIMEOUT ?")) {
            set.setLong(1, millis);
            set.execute();
        }
    }
}
