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

import static org.junit.jupiter.api.Assertions.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * <p>How the race tests wait until the sessions of the database wait for a
 * lock: one place for it, as the tests had a copy each. H2 lists its sessions
 * without a lock, and a session which is closed while the view is read leaves
 * the view with an internal NullPointerException ("this.transaction is null").
 * That answer says nothing about the locks, so the listing is asked again a
 * bounded number of times; any other failure is a failure of the test.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BlockedSessions {

    /** How long a wait lasts at most, in milliseconds. */
    private static final long LIMIT_MILLIS = 20_000;
    /** How long the first step is given to end in each round, in milliseconds. */
    private static final long ROUND_MILLIS = 20;
    /** How often in one wait H2 may fail to list its sessions as one was closed meanwhile. */
    private static final int MAX_RACED_LISTINGS = 50;

    private BlockedSessions() {
    }

    /**
     * Counts the sessions which wait for a lock now.
     *
     * @param database The database of the run
     * @return The count
     * @throws SQLException if the database refuses, or fails again and again to list its sessions
     */
    static int count(final LockDatabase database) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(LockSql.BLOCKED_SESSIONS_NAMED.text(database.dialect()))) {
            statement.setString(1, database.sessionName());
            return listed(statement);
        }
    }

    /**
     * Waits until as many sessions wait for a lock, or one of the steps has ended (e.g. failed
     * before it came to wait, or it was not to wait).
     *
     * @param database    The database of the run
     * @param sessions    How many sessions wait at least
     * @param graceMillis How long to wait for a lock at most before the steps are taken for ones which wait
     *                    (H2 doesn't count a wait for a unique key as a blocked session); 0 for no such time
     * @param steps       The steps which should wait, at least one
     * @return Whether the sessions waited; false if a step ended, or the grace time passed, first
     * @throws SQLException if the database refuses
     */
    static boolean await(final LockDatabase database, final int sessions, final long graceMillis, final Future<?>... steps)
            throws SQLException {
        final long start = System.currentTimeMillis();
        final long until = start + LIMIT_MILLIS;
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(LockSql.BLOCKED_SESSIONS_NAMED.text(database.dialect()))) {
            statement.setString(1, database.sessionName());
            while (System.currentTimeMillis() < until) {
                if (listed(statement) >= sessions) {
                    return true;
                }
                if (ended(steps) || ((graceMillis > 0) && (System.currentTimeMillis() - start >= graceMillis))) {
                    return false;
                }
            }
        }
        fail("The steps didn't come to wait for the lock.");
        return false;
    }

    /**
     * Waits until as many sessions wait for a lock, and fails if a step ended before they did: for the
     * tests whose point is that the request waited, which would pass without it otherwise.
     *
     * @param database The database of the run
     * @param sessions How many sessions wait at least
     * @param steps    The steps which should wait, at least one
     * @throws SQLException if the database refuses
     */
    static void awaitStrict(final LockDatabase database, final int sessions, final Future<?>... steps) throws SQLException {
        if (!await(database, sessions, 0, steps)) {
            fail("The request never waited for the row: it ended first.");
        }
    }

    /** The count of the sessions which wait, listed again if H2 failed to list them as one was closed meanwhile. */
    private static int listed(final PreparedStatement statement) throws SQLException {
        for (int raced = 0; true; raced++) {
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            } catch (SQLException e) {
                if (!isSessionClosedWhileListed(e) || (raced >= MAX_RACED_LISTINGS)) {
                    throw e;
                }
            }
        }
    }

    /** Whether H2 failed to list the sessions because one of them was closed while it was read. */
    private static boolean isSessionClosedWhileListed(final SQLException e) {
        return (e.getMessage() != null) && e.getMessage().contains("this.transaction is null");
    }

    /** Whether a step has ended; waits a moment for the first one. */
    private static boolean ended(final Future<?>... steps) {
        try {
            steps[0].get(ROUND_MILLIS, TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException _) {
            return Arrays.stream(steps).anyMatch(Future::isDone);
        } catch (ExecutionException _) {
            return true;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return true;
        }
    }
}
