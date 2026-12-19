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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.haugr.eds.core.model.ConnectionSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The channel of the stones of one database: a channel of PostgreSQL,
 * {@code LISTEN}/{@code NOTIFY} (PLAN.md, Several stones on one database). A
 * connection from the pool of the database listens, kept for as long as the
 * stone runs; another, also kept, sends what the stone has to say, in order,
 * one thread, after the transaction of the change has ended, as the sender is
 * told after the commit.</p>
 *
 * <p>A connection which breaks is made again after 1 second, then 2, 4, up to
 * 30; one which the database ended is aborted, so the pool doesn't hand it out
 * again. When the listening connection is good again after a break,
 * {@link Peers#gap()} is told: what was said meanwhile wasn't heard. A
 * connection which breaks without a reset, as when the network drops the
 * packets, is found by a probe on the listening connection every 10 seconds
 * and a limit of 5 seconds for every statement of the channel, and is then
 * ended as any which failed.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PostgresPeers implements Consumer<List<String>>, AutoCloseable {

    /** The name of the channel. */
    public static final String CHANNEL = "eds_stones";

    private static final String LISTEN = "LISTEN " + CHANNEL;
    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresPeers.class);
    /** The attempts to send a text: the second is on a fresh connection. */
    private static final int SEND_ATTEMPTS = 2;
    private static final long LISTEN_MILLIS = 1_000;
    /**
     * How long the stop waits for the listening thread, which wakes within {@link #LISTEN_MILLIS}; during the probe of a cut
     * connection it wakes within {@link #LIMIT_MILLIS} (5 s), more than the 3 s which the stop waits, and the stop then goes on
     * without it; the thread aborts its connection when it wakes.
     */
    private static final long JOIN_MILLIS = 3 * LISTEN_MILLIS;
    private static final long RETRY_FIRST_MILLIS = 1_000;
    private static final long RETRY_LAST_MILLIS = 30_000;
    /** How often the listening connection is asked whether it still answers: a cut without a reset breaks nothing which the driver sees. */
    private static final long PROBE_MILLIS = 10_000;
    /** The longest wait for the database on one statement of the channel, the probe too: more means the connection is cut. */
    private static final long LIMIT_MILLIS = 5_000;
    /** The most pieces which wait to be sent: more means the database doesn't take them, and the oldest are of no use. */
    private static final int MAX_WAITING = 10_000;

    private final ConnectionSource source;
    private final Peers peers;
    private final BlockingQueue<String> outgoing = new LinkedBlockingQueue<>(MAX_WAITING);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean listening = new AtomicBoolean(false);
    private final CountDownLatch firstListening = new CountDownLatch(1);
    private final long retryFirstMillis;
    private final long probeMillis;
    private final long limitMillis;
    /** Of the listening thread alone: the pause before the next try, whether the channel was told of itself, and whether it was cut off. */
    private long retry;
    private boolean announced = false;
    private boolean broken = false;
    private Thread listener = null;
    private Thread sender = null;
    private final AtomicReference<Connection> listenConnection = new AtomicReference<>();

    /**
     * Makes the channel, which connects when it is started.
     *
     * @param source Opens a connection of the database
     * @param peers  Hears what comes
     */
    public PostgresPeers(final ConnectionSource source, final Peers peers) {
        this(source, peers, RETRY_FIRST_MILLIS);
    }

    PostgresPeers(final ConnectionSource source, final Peers peers, final long retryFirstMillis) {
        this(source, peers, retryFirstMillis, PROBE_MILLIS, LIMIT_MILLIS);
    }

    PostgresPeers(final ConnectionSource source, final Peers peers, final long retryFirstMillis, final long probeMillis,
                  final long limitMillis) {
        this.source = source;
        this.peers = peers;
        this.retryFirstMillis = retryFirstMillis;
        this.probeMillis = probeMillis;
        this.limitMillis = limitMillis;
        this.retry = retryFirstMillis;
    }

    /**
     * Starts to listen and to send. {@link Peers} is connected to the others
     * once the channel listens for the first time, so the answers to its hello
     * are heard.
     */
    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        listener = Thread.ofPlatform().name("eds-peers-listen").daemon().start(this::listen);
        sender = Thread.ofPlatform().name("eds-peers-send").daemon().start(this::send);
    }

    /**
     * Whether the channel listens now.
     *
     * @return True while the listening connection is good
     */
    public boolean isListening() {
        return listening.get();
    }

    /**
     * Waits until the channel has listened for the first time.
     *
     * @param millis How long at most
     * @return True if it listens, or did
     * @throws InterruptedException if the wait is interrupted
     */
    public boolean awaitListening(final long millis) throws InterruptedException {
        return firstListening.await(millis, TimeUnit.MILLISECONDS);
    }

    /**
     * The listening connection of now, for the tests.
     *
     * @return The connection, or null
     */
    Connection listeningConnection() {
        return listenConnection.get();
    }

    /**
     * Sends the texts, in order, to every stone which listens, also to the
     * sender, which drops what it sent itself. It doesn't wait for the sending
     * and doesn't fail: what can't be sent is lost, as the channel is for
     * telling, not for keeping.
     *
     * @param texts Each at most {@value Peers#PIECE} characters
     */
    @Override
    public void accept(final List<String> texts) {
        for (final String text : texts) {
            while (!outgoing.offer(text)) {
                // The oldest is dropped: the channel tells, it doesn't keep.
                outgoing.poll();
            }
        }
    }

    @Override
    public synchronized void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        peers.disconnect();
        if (listener != null) {
            listener.interrupt();
        }
        if (sender != null) {
            sender.interrupt();
        }
        // The listening thread lets go of its own connection: it is the only one which touches it. It wakes within the
        // time limit of the channel (5 s) at the most when its connection is cut, more than the wait here, and the stop then
        // goes on without it; it aborts its connection when it wakes, and the UNLISTEN of that connection takes the limit at
        // the most, where it had none.
        if (listener != null) {
            try {
                listener.join(JOIN_MILLIS);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // =========================================================================
    // Listening
    // =========================================================================

    private void listen() {
        retry = retryFirstMillis;
        announced = false;
        broken = false;
        while (running.get()) {
            try (Lease lease = new Lease(source.open())) {
                listenOn(lease);
            } catch (SQLException | RuntimeException e) {
                if (running.get()) {
                    logCutOff(broken, e);
                }
                broken = true;
            } finally {
                listening.set(false);
                listenConnection.set(null);
            }
            if (running.get() && !pause(retry)) {
                return;
            }
            retry = Math.min(retry * 2, RETRY_LAST_MILLIS);
        }
    }

    /** Listens on the connection until the channel is stopped; a failure of the connection itself, or a probe which is not answered, ends the lease. */
    private void listenOn(final Lease lease) throws SQLException {
        final Connection connection = lease.connection();
        try {
            listenConnection.set(connection);
            bound(connection);
            listen(connection);
            final PGConnection postgres = connection.unwrap(PGConnection.class);
            listening.set(true);
            retry = retryFirstMillis;
            if (!announced) {
                announced = true;
                peers.connect(this);
            } else if (broken) {
                LOGGER.info("The channel of the stones is good again; what was said meanwhile wasn't heard.");
                peers.gap();
            }
            broken = false;
            firstListening.countDown();
            hear(postgres, connection);
        } catch (SQLException e) {
            lease.ends();
            throw e;
        }
    }

    /**
     * Polls the connection once a second and hands what it hears to {@link Peers}; every {@code probeMillis} it listens
     * again, which the database answers and which changes nothing on a connection which listens already; a connection which
     * doesn't answer within the time limit fails with it, and ends the lease: the caller aborts it and the channel is made again,
     * with a gap. A connection which is cut without a reset gives no error of its own. The probe leaves {@code LISTEN} as
     * the last statement of the connection, so the database shows it as the connection of the channel at all times.
     */
    private void hear(final PGConnection postgres, final Connection connection) throws SQLException {
        long probeAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(probeMillis);
        while (running.get()) {
            final PGNotification[] notifications = postgres.getNotifications((int) LISTEN_MILLIS);
            if (notifications != null) {
                for (final PGNotification notification : notifications) {
                    peers.received(notification.getParameter());
                }
            }
            if (System.nanoTime() - probeAt >= 0) {
                listen(connection);
                probeAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(probeMillis);
            }
        }
    }

    /** Tells the database to send what is said on the channel to this connection; a second time, it is the probe. */
    private static void listen(final Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(LISTEN);
        }
    }

    /** Puts the time limit on every statement of the connection: the driver waits for ever by default. */
    private void bound(final Connection connection) throws SQLException {
        connection.setNetworkTimeout(Runnable::run, (int) limitMillis);
    }

    private static void logCutOff(final boolean broken, final Exception e) {
        if (!broken) {
            LOGGER.warn("The channel of the stones is cut off: {}. It is made again.", e.getMessage());
        } else {
            LOGGER.debug("The channel of the stones is still cut off: {}", e.getMessage());
        }
    }

    private static boolean pause(final long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // =========================================================================
    // Sending
    // =========================================================================

    private void send() {
        final Outbound outbound = new Outbound(retryFirstMillis);
        while (running.get() && sendNext(outbound)) {
            // Until stopped.
        }
        outbound.close();
    }

    /** Takes the next text and sends it; false when the sending is to end. */
    private boolean sendNext(final Outbound outbound) {
        final String text;
        try {
            text = outgoing.poll(1, TimeUnit.SECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (text == null) {
            return true;
        }
        if (!transmit(outbound, text)) {
            // What can't be sent is lost.
            if (!pause(outbound.delay)) {
                return false;
            }
            outbound.delay = Math.min(outbound.delay * 2, RETRY_LAST_MILLIS);
        }

        return true;
    }

    /** Sends the text, and when that fails, once more on a fresh connection: the connection may only have been stale. False if it is lost. */
    private boolean transmit(final Outbound outbound, final String text) {
        for (int attempt = 0; attempt < SEND_ATTEMPTS; attempt++) {
            try {
                outbound.execute(text);
                outbound.delay = retryFirstMillis;
                return true;
            } catch (SQLException | RuntimeException e) {
                LOGGER.debug("A message to the other stones couldn't be sent: {}", e.getMessage());
                outbound.close();
            }
        }

        return false;
    }

    /** The connection of the sending, opened when it is needed, with the time limit of the channel, and made again after a failure. */
    private final class Outbound {
        private Connection connection = null;
        private PreparedStatement statement = null;
        private long delay;

        Outbound(final long delay) {
            this.delay = delay;
        }

        void execute(final String text) throws SQLException {
            if (connection == null) {
                connection = source.open();
                bound(connection);
                statement = connection.prepareStatement("SELECT pg_notify(?, ?)");
                statement.setString(1, CHANNEL);
            }
            statement.setString(2, text);
            statement.execute();
        }

        void close() {
            closeQuietly(connection);
            connection = null;
            statement = null;
        }
    }

    /**
     * The listening connection, which comes from the pool of the database and goes back to it. A connection which the database ended is
     * aborted, and the pool then sees a closed connection and drops it; closed alive it would be handed out again, dead (the pool only
     * notices the first statement of such a connection as an error of another kind). One which still listens would hand the
     * notifications to whoever takes it next. So the connection which leaves in peace, a stop of the channel or a failure of a
     * callback, is told {@code UNLISTEN} and closed, and one which failed itself, or which can't be told, is aborted.
     * It is used by the listening thread alone, and closed once.
     */
    private static final class Lease implements AutoCloseable {
        private final Connection connection;
        private boolean ended = false;

        Lease(final Connection connection) {
            this.connection = connection;
        }

        Connection connection() {
            return connection;
        }

        /** The connection itself failed: it is aborted, not closed. */
        void ends() {
            ended = true;
        }

        @Override
        public void close() {
            if (ended || !unlistened(connection)) {
                abort(connection);
            } else {
                closeQuietly(connection);
            }
        }

        private static boolean unlistened(final Connection connection) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("UNLISTEN " + CHANNEL);
                return true;
            } catch (SQLException | RuntimeException e) {
                LOGGER.debug("A connection of the channel of the stones couldn't stop listening: {}", e.getMessage());
                return false;
            }
        }

        /** Ends the connection at once; the executor runs in this thread, so the pool finds the connection closed when this returns. */
        private static void abort(final Connection connection) {
            try {
                connection.abort(Runnable::run);
            } catch (SQLException | RuntimeException e) {
                LOGGER.debug("A connection of the channel of the stones couldn't be aborted: {}", e.getMessage());
                closeQuietly(connection);
            }
        }
    }

    private static void closeQuietly(final Connection connection) {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                LOGGER.debug("A connection of the channel of the stones didn't close cleanly: {}", e.getMessage());
            }
        }
    }
}
