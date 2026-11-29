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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.core.model.ConnectionSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The claims of the stones of a PostgreSQL database, as advisory locks of a
 * session (PLAN.md, Several stones on one database). A claim holds one
 * connection of its own as long as it is held, as the lock belongs to the
 * session; if the connection or the stone dies, the lock goes with it, and
 * another stone may claim the work. At most {@value #MAX_HELD} claims are held
 * by a stone at once, so that they leave connections for the requests; a claim
 * over that is refused, as if another stone had the work, and asked for again
 * with the next offer of the work.</p>
 *
 * <p>The connection of a claim is taken on a thread of its own, which has no
 * transaction: a claim is offered from a request, in its transaction, where
 * the pool (Agroal, with JTA) hands out the connection of that transaction,
 * which goes back to the pool when the request ends. A claim which was taken
 * on it would later let go of, or abort, a connection which another request
 * has by then. A connection taken on a thread without a transaction is the
 * claim's own, until it is closed or aborted.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PostgresClaims implements Claims.Source {

    /** The most claims a stone holds at once. */
    public static final int MAX_HELD = 4;

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresClaims.class);

    private final ConnectionSource source;
    private final Semaphore held = new Semaphore(MAX_HELD);
    /** Threads which have no transaction, for taking the connection of a claim. */
    private final ExecutorService taking = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Makes the source of claims for a database.
     *
     * @param source Opens a connection of the database
     */
    public PostgresClaims(final ConnectionSource source) {
        this.source = source;
    }

    @Override
    public Claims.Claim tryClaim(final int kind, final int id) {
        if (!held.tryAcquire()) {
            return null;
        }
        // Not interruptible: a claim which is taken must reach its caller, as nothing else closes it.
        final Claims.Claim claim = CompletableFuture.supplyAsync(() -> take(kind, id), taking).join();
        if (claim == null) {
            held.release();
        }

        return claim;
    }

    /** Takes the claim on a connection of its own; null if the work is not to be had. */
    private Claims.Claim take(final int kind, final int id) {
        Connection connection = null;
        boolean asked = false;
        try {
            connection = source.open();
            asked = true;
            if (locked(connection, "SELECT pg_try_advisory_lock(?, ?)", kind, id)) {
                return new Held(connection, kind, id);
            }
            close(connection);
        } catch (SQLException | RuntimeException e) {
            // The database can't say: the work is left, and offered again.
            LOGGER.debug("The work {}/{} couldn't be claimed: {}", kind, id, e.getMessage());
            if (asked) {
                // The lock may have been taken although the answer didn't come: the session is ended, and the lock with it.
                abort(connection, kind, id);
            } else {
                close(connection);
            }
        }

        return null;
    }

    private static boolean locked(final Connection connection, final String sql, final int kind, final int id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, kind);
            statement.setInt(2, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static void close(final Connection connection) {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                LOGGER.debug("A connection of a claim didn't close cleanly: {}", e.getMessage());
            }
        }
    }

    /**
     * Ends the session of a connection which may still hold a lock: a pooled connection which is closed goes back to
     * the pool with its session, so the lock would stay, and every stone would refuse the work until the pool
     * recycled the session. {@link Connection#abort} closes the physical connection; Agroal, the pool of the stone,
     * drops the connection and makes a new one when it is needed, and the server lets go of the locks of a session
     * which ends. If the abort fails, the connection is closed, as it was before.
     */
    private static void abort(final Connection connection, final int kind, final int id) {
        LOGGER.debug("The claim {}/{} isn't known to be let go of: the session of its connection is ended.", kind, id);
        try {
            // The abort runs on the thread which asks for it: it only closes the socket.
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            LOGGER.debug("The connection of a claim couldn't be aborted: {}", e.getMessage());
            close(connection);
        }
    }

    /** A claim held: the session's lock, until it is closed. */
    private final class Held implements Claims.Claim {

        private final Connection connection;
        private final int kind;
        private final int id;
        private final AtomicBoolean open = new AtomicBoolean(true);

        private Held(final Connection connection, final int kind, final int id) {
            this.connection = connection;
            this.kind = kind;
            this.id = id;
        }

        @Override
        public void close() {
            if (!open.compareAndSet(true, false)) {
                return;
            }
            try {
                // The connection goes back to the pool, so the lock is let go of first; if that isn't sure, the session is ended instead.
                if (unlocked()) {
                    PostgresClaims.close(connection);
                } else {
                    abort(connection, kind, id);
                }
            } finally {
                held.release();
            }
        }

        /** Whether the database says that the lock was let go of. */
        private boolean unlocked() {
            try {
                return locked(connection, "SELECT pg_advisory_unlock(?, ?)", kind, id);
            } catch (SQLException | RuntimeException e) {
                LOGGER.debug("The claim {}/{} couldn't be let go of: {}", kind, id, e.getMessage());
                return false;
            }
        }
    }
}
