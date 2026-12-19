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
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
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
 * a channel is started and closed once, and when the database takes nothing, the oldest texts are dropped. A connection which doesn't answer one
 * probe is ended as one which failed, one which answers is kept, and every connection of the channel has the time limit before its first
 * statement: that is how a cut without a reset is found.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresPeersListenTest {

    private static final long WAIT_MILLIS = 10_000;
    private static final int WAITING = 10_000;
    private static final String LISTEN = "LISTEN " + PostgresPeers.CHANNEL;

    private final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final Semaphore sentSignal = new Semaphore(0);
    private final AtomicInteger opened = new AtomicInteger();
    /** What happened to each connection which a test made, in the order they were made. */
    private final List<Tape> tapes = new CopyOnWriteArrayList<>();

    /** What a fake connection was told, and what the test makes it do: the statements, how it was ended and by which thread. */
    private static final class Tape {
        private final List<String> statements = new CopyOnWriteArrayList<>();
        private final AtomicInteger aborts = new AtomicInteger();
        private final AtomicInteger closes = new AtomicInteger();
        private final AtomicInteger listens = new AtomicInteger();
        private final AtomicInteger probes = new AtomicInteger();
        private final AtomicReference<Thread> closedOn = new AtomicReference<>();
        private final AtomicReference<Thread> abortedOn = new AtomicReference<>();
        private final AtomicReference<Thread> executorRanOn = new AtomicReference<>();
        private boolean failListen = false;
        private boolean failUnlisten = false;
        private boolean failAbort = false;
        private boolean silent = false;

        Tape failingListen() {
            failListen = true;
            return this;
        }

        Tape failingUnlisten() {
            failUnlisten = true;
            return this;
        }

        Tape failingAbort() {
            failAbort = true;
            return this;
        }

        /** The connection does not answer the probe, as one which is cut without a reset. */
        Tape silent() {
            silent = true;
            return this;
        }

        boolean told(final String statement) {
            return statements.contains(statement);
        }
    }

    /** A stone which keeps what is handed to it by the channel, and how often it was told about a gap. */
    private class Listening extends Peers {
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
        return connection(batches, breaksAfter, new Tape());
    }

    private Connection connection(final List<List<String>> batches, final boolean breaksAfter, final Tape tape) {
        tapes.add(tape);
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
        final InvocationHandler handler = (_, method, args) -> switch (method.getName()) {
            case "createStatement" -> Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Statement.class}, (_, inner, innerArgs) -> {
                if ("execute".equals(inner.getName())) {
                    final String sql = (String) innerArgs[0];
                    tape.statements.add(sql);
                    // The first LISTEN makes the channel, each after it is the probe, which a cut connection does not answer.
                    if (LISTEN.equals(sql) && (tape.listens.incrementAndGet() > 1)) {
                        tape.probes.incrementAndGet();
                        if (tape.silent) {
                            throw new SQLException("The connection did not answer within the limit.");
                        }
                    }
                    if ((tape.failListen && sql.startsWith("LISTEN")) || (tape.failUnlisten && sql.startsWith("UNLISTEN"))) {
                        throw new SQLException("The statement failed: " + sql);
                    }
                    return Boolean.TRUE;
                }
                return null;
            });
            case "unwrap" -> postgres;
            case "setNetworkTimeout" -> {
                tape.statements.add("networkTimeout " + args[1]);
                yield null;
            }
            case "prepareStatement" -> sending();
            case "abort" -> {
                tape.abortedOn.set(Thread.currentThread());
                tape.aborts.incrementAndGet();
                // As the driver does: whatever the executor is given runs on the thread which runs it.
                ((Executor) args[0]).execute(() -> tape.executorRanOn.set(Thread.currentThread()));
                if (tape.failAbort) {
                    throw new SQLException("The connection could not be aborted.");
                }
                yield null;
            }
            case "close" -> {
                tape.closedOn.set(Thread.currentThread());
                tape.closes.incrementAndGet();
                yield null;
            }
            default -> throw new UnsupportedOperationException(method.getName());
        };

        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class}, handler);
    }

    /** The number of the connection which the listening thread asks for (1, 2, ...); 0 for any other thread, the sender. */
    private int attempt() {
        return "eds-peers-listen".equals(Thread.currentThread().getName()) ? opened.incrementAndGet() : 0;
    }

    /** Waits, without sleeping a fixed time, until the condition holds; false if it doesn't within the time. */
    private static boolean eventually(final BooleanSupplier condition) {
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        while (!condition.getAsBoolean() && (System.nanoTime() < deadline)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        return condition.getAsBoolean();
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
    void testAListeningConnectionWhichDoesNotAnswerTheProbeIsAbortedAndTheChannelIsMadeAgainWithAGap() {
        final Listening stone = new Listening();
        final AtomicInteger gaps = new AtomicInteger();
        stone.onGap(gaps::incrementAndGet);
        final Tape first = new Tape().silent();
        final Tape second = new Tape();
        try (PostgresPeers channel = new PostgresPeers(() -> switch (attempt()) {
            case 1 -> connection(List.of(), false, first);
            case 2 -> connection(List.of(), false, second);
            default -> connection(List.of(), false);
        }, stone, 10, 20, 1_000)) {
            channel.start();

            assertTrue(eventually(() -> (gaps.get() == 1) && second.told(LISTEN) && channel.isListening()), "the channel is made again, with a gap");
            assertEquals(1, first.aborts.get(), "the connection which did not answer is aborted");
            assertEquals(0, first.closes.get(), "and not closed into the pool");
            assertEquals(1, first.probes.get());
            assertEquals(1, gaps.get());
        }
        assertFalse(stone.shared());
    }

    @Test
    void testAListeningConnectionWhichAnswersTheProbeIsKeptAndEveryConnectionHasTheTimeLimit() {
        final Listening stone = new Listening();
        final AtomicInteger gaps = new AtomicInteger();
        stone.onGap(gaps::incrementAndGet);
        final Tape only = new Tape();
        try (PostgresPeers channel = new PostgresPeers(() -> attempt() == 1 ? connection(List.of(), false, only) : connection(List.of(), false), stone, 10, 20, 1_000)) {
            channel.start();

            assertTrue(eventually(() -> only.probes.get() >= 5), "the connection is probed again and again");
            assertEquals(1, opened.get(), "one listening connection was made");
            assertEquals(0, gaps.get(), "no false alarm");
            assertEquals(0, only.aborts.get());
            assertEquals(0, only.closes.get());
            assertTrue(only.statements.indexOf("networkTimeout 1000") >= 0);
            assertTrue(only.statements.indexOf("networkTimeout 1000") < only.statements.indexOf(LISTEN), "the limit is set before the first statement");
        }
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

    @Test
    void testABrokenListeningConnectionIsAbortedAtOnceAndNotClosedIntoThePool() throws Exception {
        final Listening stone = new Listening();
        final Tape first = new Tape();
        final Tape second = new Tape();
        try (PostgresPeers channel = new PostgresPeers(() -> switch (attempt()) {
            case 1 -> connection(List.of(List.of("one")), true, first);
            case 2 -> connection(List.of(), false, second);
            default -> connection(List.of(), false);
        }, stone, 10)) {
            channel.start();

            assertEquals("one", stone.pieces.poll(WAIT_MILLIS, TimeUnit.MILLISECONDS));
            assertTrue(eventually(() -> second.told(LISTEN) && channel.isListening()), "the channel listens again on another connection");
            assertEquals(1, first.aborts.get(), "the broken connection is aborted once");
            assertEquals(0, first.closes.get(), "and never closed, as the pool would take it back and give it out again");
            assertFalse(first.told("UNLISTEN " + PostgresPeers.CHANNEL), "a broken connection is not told anything");
            // The executor of the abort runs on the thread which aborts, so the pool finds the connection closed when abort returns.
            assertNotNull(first.executorRanOn.get());
            assertEquals(first.abortedOn.get(), first.executorRanOn.get());
            assertEquals("eds-peers-listen", first.abortedOn.get().getName());
        }
    }

    @Test
    void testAListenWhichFailsAbortsTheConnectionAndTheChannelRecovers() throws Exception {
        final Listening stone = new Listening();
        final Tape first = new Tape().failingListen();
        try (PostgresPeers channel = new PostgresPeers(() -> switch (attempt()) {
            case 1 -> connection(List.of(), false, first);
            default -> connection(List.of(), false);
        }, stone, 10)) {
            channel.start();

            assertTrue(channel.awaitListening(WAIT_MILLIS));
            assertEquals(1, first.aborts.get(), "a connection which never listened is aborted");
            assertEquals(0, first.closes.get());
            assertTrue(channel.isListening());
        }
    }

    @Test
    void testAnAbortWhichFailsFallsBackToCloseAndTheChannelGoesOn() {
        final Listening stone = new Listening();
        final Tape first = new Tape().failingAbort();
        final Tape second = new Tape();
        try (PostgresPeers channel = new PostgresPeers(() -> switch (attempt()) {
            case 1 -> connection(List.of(), true, first);
            case 2 -> connection(List.of(), false, second);
            default -> connection(List.of(), false);
        }, stone, 10)) {
            channel.start();

            assertTrue(eventually(() -> second.told(LISTEN) && channel.isListening()));
            assertEquals(1, first.aborts.get());
            assertEquals(1, first.closes.get(), "the connection which could not be aborted is closed");
        }
    }

    @Test
    void testAFailureOfTheStoneLetsGoOfTheConnectionWithUnlistenAndTheChannelRecovers() throws Exception {
        // The failure is the stone's, not the connection's: a connection which is good is told to stop listening and closed, not aborted.
        final AtomicInteger heard = new AtomicInteger();
        final Listening stone = new Listening() {
            @Override
            public void received(final String piece) {
                if (heard.incrementAndGet() == 1) {
                    throw new IllegalStateException("The stone could not take it.");
                }
                super.received(piece);
            }
        };
        final Tape first = new Tape();
        try (PostgresPeers channel = new PostgresPeers(() -> switch (attempt()) {
            case 1 -> connection(List.of(List.of("one")), false, first);
            default -> connection(List.of(List.of("two")), false);
        }, stone, 10)) {
            channel.start();

            assertEquals("two", stone.pieces.poll(WAIT_MILLIS, TimeUnit.MILLISECONDS));
            assertTrue(first.told("UNLISTEN " + PostgresPeers.CHANNEL), "a good connection stops listening before it goes back to the pool");
            assertEquals(1, first.closes.get());
            assertEquals(0, first.aborts.get(), "a good connection is not aborted: a failure of the stone is no reason to end a backend");
        }
    }

    @Test
    void testTheStopTellsTheConnectionToStopListeningAndTheListeningThreadClosesIt() throws Exception {
        final Listening stone = new Listening();
        final Tape only = new Tape();
        try (PostgresPeers channel = new PostgresPeers(() -> attempt() == 1 ? connection(List.of(), false, only) : connection(List.of(), false), stone, 10)) {
            channel.start();
            assertTrue(channel.awaitListening(WAIT_MILLIS));

            channel.close();

            assertTrue(only.told("UNLISTEN " + PostgresPeers.CHANNEL));
            assertEquals(1, only.closes.get());
            assertEquals(0, only.aborts.get());
            assertEquals("eds-peers-listen", only.closedOn.get().getName(), "the stop doesn't touch the connection: the listening thread lets go of it");
            assertFalse(channel.isListening(), "the stop waits for the listening thread");
        }
    }

    @Test
    void testAnUnlistenWhichFailsAbortsTheConnectionSoNoListeningConnectionGoesBack() throws Exception {
        final Listening stone = new Listening();
        final Tape only = new Tape().failingUnlisten();
        try (PostgresPeers channel = new PostgresPeers(() -> attempt() == 1 ? connection(List.of(), false, only) : connection(List.of(), false), stone, 10)) {
            channel.start();
            assertTrue(channel.awaitListening(WAIT_MILLIS));

            channel.close();

            assertEquals(1, only.aborts.get());
            assertEquals(0, only.closes.get());
        }
    }

    @Test
    void testAConnectionWhichIsNotGivenByTheSourceAbortsNothingAndIsTriedAgain() throws Exception {
        // A guard, which also passes without the change: nothing is aborted when there is no connection to abort.
        final Listening stone = new Listening();
        try (PostgresPeers channel = new PostgresPeers(() -> {
            if ((attempt() > 0) && (opened.get() < 3)) {
                throw new IllegalStateException("The pool is closed.");
            }
            return connection(List.of(), false);
        }, stone, 5)) {
            channel.start();

            assertTrue(channel.awaitListening(WAIT_MILLIS));
            assertTrue(tapes.stream().noneMatch(tape -> tape.aborts.get() > 0), "no connection was aborted");
        }
    }

    @Test
    void testTheAttemptsToConnectWaitLongerEachTimeAndNeverStorm() {
        // A guard: the pause doubles from the first one, so a database which is down is tried once per pause at most.
        // Lower bounds only (a loaded machine is slower, never faster); the margin is a fifth.
        final long first = 40;
        final List<Long> at = new CopyOnWriteArrayList<>();
        final Listening stone = new Listening();
        try (PostgresPeers channel = new PostgresPeers(() -> {
            at.add(System.nanoTime());
            throw new SQLException("The database is down.");
        }, stone, first)) {
            channel.start();

            assertTrue(eventually(() -> at.size() >= 4));
            for (int i = 1; i < 4; i++) {
                final long gapMillis = TimeUnit.NANOSECONDS.toMillis(at.get(i) - at.get(i - 1));
                final long least = (first << (i - 1)) * 4 / 5;
                assertTrue(gapMillis >= least, "the pause before try " + (i + 1) + " is at least " + least + " ms, it was " + gapMillis);
            }
        }
    }
}
