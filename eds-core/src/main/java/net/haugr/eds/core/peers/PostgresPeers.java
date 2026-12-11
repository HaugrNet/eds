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
 * connection of its own listens, kept for as long as the stone runs; another,
 * also its own, sends what the stone has to say, in order, one thread, after
 * the transaction of the change has ended, as the sender is told after the
 * commit.</p>
 *
 * <p>A connection which breaks is made again after 1 second, then 2, 4, up to
 * 30. When the listening connection is good again after a break,
 * {@link Peers#gap()} is told: what was said meanwhile wasn't heard.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PostgresPeers implements Consumer<List<String>>, AutoCloseable {

    /** The name of the channel. */
    public static final String CHANNEL = "eds_stones";

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresPeers.class);
    /** The attempts to send a text: the second is on a fresh connection. */
    private static final int SEND_ATTEMPTS = 2;
    private static final long LISTEN_MILLIS = 1_000;
    private static final long RETRY_FIRST_MILLIS = 1_000;
    private static final long RETRY_LAST_MILLIS = 30_000;
    /** The most pieces which wait to be sent: more means the database doesn't take them, and the oldest are of no use. */
    private static final int MAX_WAITING = 10_000;

    private final ConnectionSource source;
    private final Peers peers;
    private final BlockingQueue<String> outgoing = new LinkedBlockingQueue<>(MAX_WAITING);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean listening = new AtomicBoolean(false);
    private final CountDownLatch firstListening = new CountDownLatch(1);
    private final long retryFirstMillis;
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
        this.source = source;
        this.peers = peers;
        this.retryFirstMillis = retryFirstMillis;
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
        closeQuietly(listenConnection.get());
    }

    // =========================================================================
    // Listening
    // =========================================================================

    private void listen() {
        long retry = retryFirstMillis;
        boolean broken = false;
        boolean announced = false;
        while (running.get()) {
            try (Connection connection = source.open()) {
                listenConnection.set(connection);
                try (Statement statement = connection.createStatement()) {
                    statement.execute("LISTEN " + CHANNEL);
                }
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
                hear(postgres);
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

    private void hear(final PGConnection postgres) throws SQLException {
        while (running.get()) {
            final PGNotification[] notifications = postgres.getNotifications((int) LISTEN_MILLIS);
            if (notifications != null) {
                for (final PGNotification notification : notifications) {
                    peers.received(notification.getParameter());
                }
            }
        }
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
            if (!pause(outbound.retry)) {
                return false;
            }
            outbound.retry = Math.min(outbound.retry * 2, RETRY_LAST_MILLIS);
        }

        return true;
    }

    /** Sends the text, and when that fails, once more on a fresh connection: the connection may only have been stale. False if it is lost. */
    private boolean transmit(final Outbound outbound, final String text) {
        for (int attempt = 0; attempt < SEND_ATTEMPTS; attempt++) {
            try {
                outbound.execute(text);
                outbound.retry = retryFirstMillis;
                return true;
            } catch (SQLException | RuntimeException e) {
                LOGGER.debug("A message to the other stones couldn't be sent: {}", e.getMessage());
                outbound.close();
            }
        }

        return false;
    }

    /** The connection of the sending, opened when it is needed, and made again after a failure. */
    private final class Outbound {
        private Connection connection = null;
        private PreparedStatement statement = null;
        private long retry;

        Outbound(final long retry) {
            this.retry = retry;
        }

        void execute(final String text) throws SQLException {
            if (connection == null) {
                connection = source.open();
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
