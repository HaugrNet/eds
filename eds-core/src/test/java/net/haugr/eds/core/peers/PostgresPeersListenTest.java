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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;

/**
 * The listening and the sending of {@link PostgresPeers} against connections which are fakes, without a database: what comes is handed to the
 * stone, a connection which breaks is made again and the stone is told that it missed something, one which can't be made is tried again,
 * a channel is started and closed once, and when the database takes nothing, the oldest texts are dropped.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresPeersListenTest {

    private static final long WAIT_MILLIS = 10_000;
    private static final int WAITING = 10_000;

    private final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final Semaphore sentSignal = new Semaphore(0);
    private final AtomicInteger opened = new AtomicInteger();

    /** A stone which keeps what is handed to it by the channel, and how often it was told about a gap. */
    private final class Listening extends Peers {
        private final BlockingQueue<String> pieces = new LinkedBlockingQueue<>();

        Listening() {
            super(Clock.systemUTC(), new Peers.Sealer() {
                @Override
                public byte[] seal(final byte[] aad, final byte[] plain) {
                    return Crypto.seal(key, aad, plain);
                }

                @Override
                public byte[] open(final byte[] aad, final byte[] sealed) {
                    return Crypto.open(key, aad, sealed);
                }
            }, 60_000, 120_000);
        }

        @Override
        public void received(final String piece) {
            pieces.add(piece);
        }
    }

    private static PGNotification notification(final String parameter) {
        return (PGNotification) Proxy.newProxyInstance(PostgresPeersListenTest.class.getClassLoader(), new Class<?>[]{PGNotification.class},
                (_, method, _) -> "getParameter".equals(method.getName()) ? parameter : null);
    }

    private PreparedStatement sending() {
        final String[] text = new String[1];
        final InvocationHandler handler = (_, method, args) -> switch (method.getName()) {
            case "setString" -> {
                if ((Integer) args[0] == 2) {
                    text[0] = (String) args[1];
                }
                yield null;
            }
            case "execute" -> {
                sent.add(text[0]);
                sentSignal.release();
                yield true;
            }
            case "close" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        };

        return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PreparedStatement.class}, handler);
    }

    /** A connection which hands out the notifications one batch at a time and then fails, or goes quiet if there are no more. */
    private Connection connection(final List<List<String>> batches, final boolean breaksAfter) {
        final List<List<String>> left = new CopyOnWriteArrayList<>(batches);
        final PGConnection postgres = (PGConnection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PGConnection.class},
                (_, method, _) -> {
                    if ("getNotifications".equals(method.getName())) {
                        if (!left.isEmpty()) {
                            return left.removeFirst().stream().map(PostgresPeersListenTest::notification).toArray(PGNotification[]::new);
                        }
                        if (breaksAfter) {
                            throw new SQLException("The connection was cut off.");
                        }
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final InvocationHandler handler = (_, method, _) -> switch (method.getName()) {
            case "createStatement" -> Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Statement.class},
                    (_, inner, _) -> "execute".equals(inner.getName()) ? Boolean.TRUE : null);
            case "unwrap" -> postgres;
            case "prepareStatement" -> sending();
            case "close" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        };

        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class}, handler);
    }

    @Test
    void testWhatComesIsHandedToTheStoneAndABrokenConnectionIsMadeAgainWithAGap() throws Exception {
        final Listening stone = new Listening();
        final AtomicInteger gaps = new AtomicInteger();
        stone.onGap(gaps::incrementAndGet);
        // The first connection hears two notifications and is cut off; the second is good.
        try (PostgresPeers channel = new PostgresPeers(() -> switch (opened.incrementAndGet()) {
            case 1 -> connection(List.of(List.of("one", "two")), true);
            default -> connection(List.of(), false);
        }, stone, 10)) {
            channel.start();

            assertEquals("one", stone.pieces.poll(WAIT_MILLIS, TimeUnit.MILLISECONDS));
            assertEquals("two", stone.pieces.poll(WAIT_MILLIS, TimeUnit.MILLISECONDS));
            assertTrue(channel.awaitListening(WAIT_MILLIS));
            // The second connection listens: the stone was connected once, and is told what it missed.
            final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
            while ((gaps.get() == 0) && (System.nanoTime() < deadline)) {
                Thread.onSpinWait();
            }
            assertEquals(1, gaps.get());
            assertTrue(channel.isListening());
            assertNotNull(channel.listeningConnection());
        }
        assertFalse(stone.shared());
    }

    @Test
    void testAConnectionWhichCanNotBeMadeIsTriedAgainUntilItCan() throws Exception {
        final Listening stone = new Listening();
        final Semaphore attempts = new Semaphore(0);
        try (PostgresPeers channel = new PostgresPeers(() -> {
            attempts.release();
            if (opened.incrementAndGet() < 4) {
                throw new SQLException("The database does not answer.");
            }
            return connection(List.of(), false);
        }, stone, 5)) {
            channel.start();
            // Starting again changes nothing.
            channel.start();

            assertTrue(channel.awaitListening(WAIT_MILLIS));
            assertTrue(attempts.tryAcquire(4, WAIT_MILLIS, TimeUnit.MILLISECONDS));
            assertTrue(channel.isListening());
        }
        assertFalse(stone.shared());
    }

    @Test
    void testTheOldestTextsAreDroppedWhenTheDatabaseHasTakenNone() throws Exception {
        final Listening stone = new Listening();
        try (PostgresPeers channel = new PostgresPeers(() -> connection(List.of(), false), stone, 5)) {
            // Nothing is sent before the channel starts: more than it holds are offered.
            channel.accept(List.of("first", "second"));
            for (int i = 0; i < WAITING - 1; i++) {
                channel.accept(List.of("text " + i));
            }
            channel.start();

            assertTrue(sentSignal.tryAcquire(WAITING, WAIT_MILLIS, TimeUnit.MILLISECONDS));
            assertFalse(sent.contains("first"), "the oldest text was dropped");
            assertTrue(sent.contains("text " + (WAITING - 2)));
        }
    }

    @Test
    void testAChannelWhichWasClosedIsClosedOnce() {
        final Listening stone = new Listening();
        try (PostgresPeers channel = new PostgresPeers(() -> connection(List.of(), false), stone, 5)) {
            channel.close();
            channel.start();
            channel.close();
            channel.close();

            // The listening thread was interrupted and ends on its own: it may still be between its two steps for a moment.
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (channel.isListening() && (System.nanoTime() < deadline)) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
            assertFalse(channel.isListening());
        }
    }
}
