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
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.core.model.ConnectionSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The claims of the stones of a PostgreSQL database, as advisory locks of a
 * session (PLAN.md, Several stones on one database): the lock is the one bigint
 * key of {@link Claims#key}, the kind and the id of the work. A claim holds one
 * connection of its own as long as it is held, as the lock belongs to the
 * session; if the connection or the stone dies, the lock goes with it, and
 * another stone may claim the work. At most {@value #MAX_HELD} claims are held
 * by a stone at once, so that they leave connections for the requests; rotations hold
 * at most {@value #MAX_ROTATIONS} of them, so one place is left for the sanity job and the MasterKey job, which share it; a claim
 * over that is refused, as if another stone had the work, and asked for again
 * with the next offer of the work. A job waits for its claim at most 20 seconds,
 * on its own thread; no request waits for a claim.</p>
 *
 * <p>The connection of a claim is taken on a thread of its own, which has no
 * transaction: a caller which had a transaction would be handed the
 * connection of that transaction by the pool (Agroal, with JTA),
 * which goes back to the pool when the transaction ends. A claim which was taken
 * on it would later let go of, or abort, a connection which a request
 * has by then. A connection taken on a thread without a transaction is the
 * claim's own, until it is closed or aborted.</p>
 *
 * <p>Nothing here waits for the database for long, or at all for a lock: the claim is an
 * advisory lock which is tried, never waited for ({@code pg_try_advisory_lock}), each
 * statement has a time limit, and a database which doesn't answer within a time leaves
 * the work to be offered again (a claim which arrives late is let go of). Anybody who can
 * connect to the database can take the lock of a claim (advisory locks are of the whole
 * database), and then no stone does the work. So a claim which is refused each time for
 * longer than a long job takes is overdue ({@link ClaimWatch}): the status counts it, and
 * the log tells who holds the lock. Sessions which hold a claim of a stone carry the
 * application name {@value #CLAIM_NAME}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PostgresClaims implements Claims.Source {

    /** The most claims a stone holds at once. */
    public static final int MAX_HELD = 4;
    /** The most of them which are rotations: one place is left, which the sanity run and the MasterKey job share. */
    public static final int MAX_ROTATIONS = MAX_HELD - 1;

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresClaims.class);
    /** How long the database has to answer that a claim was taken before the work is left. */
    private static final long TAKE_SECONDS = 20;
    /** How long a statement of a claim may take. */
    private static final int QUERY_SECONDS = 10;
    /** The most characters of a value of the database which are logged. */
    private static final int LOGGED = 64;
    private static final String LOGGABLE = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .,:;-_/@()[]=+#";
    /** The application name of a session which holds a claim. */
    static final String CLAIM_NAME = "eds-claim";
    // The database asks after 60 seconds without traffic whether the host of the stone is there, and ends the session when 8 questions,
    // 15 seconds apart, are not answered: a host which died holds a claim for 3 minutes, not for the 2 hours an operating system waits by itself.
    private static final String SET_SESSION = "SELECT set_config('application_name', ?, false), set_config('tcp_keepalives_idle', '60', false), "
            + "set_config('tcp_keepalives_interval', '15', false), set_config('tcp_keepalives_count', '8', false)";
    private static final String RESET_SESSION = "RESET application_name; RESET tcp_keepalives_idle; RESET tcp_keepalives_interval; RESET tcp_keepalives_count";
    // The lock of a claim is the one bigint key of Claims.key; pg_locks shows it as objsubid 1, with the high 32 bits in classid and the low in objid.
    private static final String TRY_LOCK = "SELECT pg_try_advisory_lock(?)";
    private static final String UNLOCK = "SELECT pg_advisory_unlock(?)";
    // The sessions which hold the advisory lock of a key, as pg_locks and pg_stat_activity show them.
    private static final String HOLDER = "SELECT a.pid, a.usename, a.application_name, a.client_addr::text, a.backend_start::text, a.state "
            + "FROM pg_locks l JOIN pg_stat_activity a ON a.pid = l.pid "
            + "WHERE l.locktype = 'advisory' AND l.granted AND l.objsubid = 1 AND ((l.classid::bigint << 32) | l.objid::bigint) = ?";

    private final ConnectionSource source;
    private final Semaphore held = new Semaphore(MAX_HELD);
    private final Semaphore rotations = new Semaphore(MAX_ROTATIONS);
    private final ClaimWatch watch;
    private final long takeMillis;
    private final Executor telling;
    /** A thread of its own for each claim: it has no transaction, for taking the connection of the claim. */
    private static final Executor TAKING = task -> Thread.ofVirtual().start(task);

    /**
     * Makes the source of claims for a database.
     *
     * @param source Opens a connection of the database
     */
    public PostgresClaims(final ConnectionSource source) {
        this(source, TimeUnit.SECONDS.toMillis(TAKE_SECONDS), System::currentTimeMillis, TAKING);
    }

    /** For the tests: how long to wait for the database, the clock of the watch, and where the holder is looked up. */
    PostgresClaims(final ConnectionSource source, final long takeMillis, final LongSupplier clock, final Executor telling) {
        this.source = source;
        this.takeMillis = takeMillis;
        this.watch = new ClaimWatch(clock);
        this.telling = telling;
    }

    @Override
    public Claims.Claim tryClaim(final int kind, final long id) {
        // The key first: a kind or an id out of range is the caller's error, and no permit is taken for it.
        final long key = Claims.key(kind, id);

        return permitted(kind) ? claim(kind, id, key) : null;
    }

    /** Takes the places of a claim: for a rotation one of the rotations' and one of all; none is kept if either is missing. */
    private boolean permitted(final int kind) {
        final boolean rotation = (kind == Claims.ROTATION);
        boolean given = !rotation || rotations.tryAcquire();
        if (given && !held.tryAcquire()) {
            if (rotation) {
                rotations.release();
            }
            given = false;
        }

        return given;
    }

    /** Gives the places of a claim back. */
    private void unpermit(final int kind) {
        held.release();
        if (kind == Claims.ROTATION) {
            rotations.release();
        }
    }

    /** Takes the claim, holding a permit which is given back when it is not taken or is let go of. */
    private Claims.Claim claim(final int kind, final long id, final long key) {
        final CompletableFuture<Taken> taking = CompletableFuture.supplyAsync(() -> take(kind, id, key), TAKING);
        final Taken taken;
        try {
            // Bounded: the caller waits for the claim for at most TAKE_SECONDS; a database which doesn't answer leaves the work to be offered again.
            taken = taking.get(takeMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            return notTaken(kind, id, taking, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return notTaken(kind, id, taking, e);
        }
        if (taken.claim() == null) {
            unpermit(kind);
            if (taken.refused() && watch.refused(kind, id)) {
                // Not on this thread, which starts a job: it asks the database who holds the lock.
                telling.execute(() -> tellHolder(kind, id, key));
            }
        } else {
            watch.given(kind, id);
        }

        return taken.claim();
    }

    /**
     * How many claims are refused each time they are asked for, for longer than a long job takes: someone holds
     * their lock.
     *
     * @return The count
     */
    public int overdue() {
        return watch.overdue();
    }

    /** The claim wasn't answered in time or failed: the work is left, and a claim which comes late is let go of. */
    private Claims.Claim notTaken(final int kind, final long id, final CompletableFuture<Taken> taking, final Exception cause) {
        LOGGER.warn("The claim {}/{} was not answered by the database within {} s ({}): the work is left to be offered again.",
                kind, id, takeMillis / 1000.0, cause.getClass().getSimpleName());
        // A claim which was taken meanwhile must be closed by someone, as nothing else does; a permit is given back with it.
        taking.whenComplete((late, _) -> {
            if ((late != null) && (late.claim() != null)) {
                late.claim().close();
            } else {
                unpermit(kind);
            }
        });

        return null;
    }

    /** The answer of the database: the claim, or null, and whether the lock is held by another session. */
    private record Taken(Claims.Claim claim, boolean refused) {
    }

    /** Takes the claim on a connection of its own; no claim if the work is not to be had. */
    private Taken take(final int kind, final long id, final long key) {
        Connection connection = null;
        boolean asked = false;
        try {
            connection = source.open();
            asked = true;
            if (locked(connection, TRY_LOCK, key)) {
                markSession(connection);
                return new Taken(new Held(connection, kind, id, key), false);
            }
            close(connection);

            return new Taken(null, true);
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

        return new Taken(null, false);
    }

    /**
     * Gives the session of a claim a name, so that whoever looks at the sessions of the database sees which hold a
     * claim of a stone: {@code eds-claim}. It is for the eye only, as anybody can give their session that name. The
     * same statement lets the database ask often whether the host of the stone is still there, so that the claim of a
     * stone whose host died without a word ends within minutes.
     */
    private static void markSession(final Connection connection) {
        try (PreparedStatement statement = connection.prepareStatement(SET_SESSION)) {
            statement.setString(1, CLAIM_NAME);
            statement.setQueryTimeout(QUERY_SECONDS);
            statement.execute();
        } catch (SQLException | RuntimeException e) {
            LOGGER.debug("The session of a claim wasn't named, nor its keepalive set: {}", e.getMessage());
        }
    }

    /** Says in the log who holds the lock of a claim which has been refused for too long. */
    private void tellHolder(final int kind, final long id, final long key) {
        final StringBuilder holders = new StringBuilder();
        try (Connection connection = source.open();
             PreparedStatement statement = connection.prepareStatement(HOLDER)) {
            statement.setLong(1, key);
            statement.setQueryTimeout(QUERY_SECONDS);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    holders.append("[pid ").append(result.getInt(1)).append(", user ").append(clean(result.getString(2)))
                            .append(", application ").append(clean(result.getString(3))).append(", from ").append(clean(result.getString(4)))
                            .append(", since ").append(clean(result.getString(5))).append(", state ").append(clean(result.getString(6))).append("] ");
                }
            }
        } catch (SQLException | RuntimeException e) {
            LOGGER.debug("The holder of the claim {}/{} couldn't be read.", kind, id, e);
            holders.append("(the holder couldn't be read)");
        }
        LOGGER.warn("The claim {}/{} has been refused each time for more than {} minutes: a session of the database holds its advisory lock, "
                + "so the work (a rotation of a Circle Secret, or the sanity check) is not done by any stone. Holder: {}. If it is not a stone which "
                + "is doing the work (a stone's session has the application name {}), the session may be ended with pg_terminate_backend(pid), "
                + "and the roles which may connect to the database reviewed.",
                kind, id, ClaimWatch.OVERDUE_MILLIS / 60_000, holders.isEmpty() ? "(none found: the lock may be let go of since)" : holders.toString().trim(),
                CLAIM_NAME);
    }

    /** A value of the database for the log: any session can name itself, so only letters, digits and common punctuation of ASCII go into a line, and not more than {@value #LOGGED} characters. */
    private static String clean(final String value) {
        if (value == null) {
            return "-";
        }
        final int length = Math.min(value.length(), LOGGED);
        final StringBuilder line = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            // Only characters of a fixed set are copied (from the set, not from the value): all else, a line break or a control character, becomes '_'.
            final int at = LOGGABLE.indexOf(value.charAt(i));
            line.append((at < 0) ? '_' : LOGGABLE.charAt(at));
        }

        return line.toString();
    }

    private static boolean locked(final Connection connection, final String sql, final long key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, key);
            // Bounded: the lock functions of a claim don't wait for a lock, and a database which doesn't answer doesn't hold the caller.
            statement.setQueryTimeout(QUERY_SECONDS);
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
    private static void abort(final Connection connection, final int kind, final long id) {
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
        private final long id;
        private final long key;
        private final AtomicBoolean open = new AtomicBoolean(true);

        private Held(final Connection connection, final int kind, final long id, final long key) {
            this.connection = connection;
            this.kind = kind;
            this.id = id;
            this.key = key;
        }

        @Override
        public void close() {
            if (!open.compareAndSet(true, false)) {
                return;
            }
            try {
                // The connection goes back to the pool, so the lock is let go of first; if that isn't sure, the session is ended instead.
                if (unlocked()) {
                    resetSession();
                    PostgresClaims.close(connection);
                } else {
                    abort(connection, kind, id);
                }
            } finally {
                unpermit(kind);
            }
        }

        /** The connection goes back to the pool with the defaults of its session: its own keepalive, and not the name of a claim. */
        private void resetSession() {
            try (PreparedStatement statement = connection.prepareStatement(RESET_SESSION)) {
                statement.setQueryTimeout(QUERY_SECONDS);
                statement.execute();
            } catch (SQLException | RuntimeException e) {
                LOGGER.debug("The name and the keepalive of the session of a claim weren't reset: {}", e.getMessage());
            }
        }

        /** Whether the database says that the lock was let go of. */
        private boolean unlocked() {
            try {
                return locked(connection, UNLOCK, key);
            } catch (SQLException | RuntimeException e) {
                LOGGER.debug("The claim {}/{} couldn't be let go of: {}", kind, id, e.getMessage());
                return false;
            }
        }
    }
}
