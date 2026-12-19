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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;

/**
 * The sending of {@link PostgresPeers} against a connection which fails, without
 * a database: the connections are fakes, which fail the first executions of a
 * statement. A text which fails is sent once more on a fresh connection, and
 * one which fails again is lost, as the channel tells and doesn't keep. Every connection of the sending has the time limit of the channel
 * before its first statement, so a cut without a reset ends a text as one which failed, and doesn't wait for ever.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresPeersSendTest {

    private static final long WAIT_MILLIS = 10_000;
    private static final String NOTE = "note";

    private final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    /** The texts which were sent, of the connections which didn't fail. */
    private final List<String> sent = new CopyOnWriteArrayList<>();
    /** One permit for each text which was sent: the tests wait for it, they don't poll. */
    private final Semaphore sentSignal = new Semaphore(0);
    /** Never released: what the fake of a listening connection waits on, as the real one waits for a notification. */
    private final CountDownLatch quiet = new CountDownLatch(1);
    private final AtomicInteger executed = new AtomicInteger();
    private final AtomicInteger opened = new AtomicInteger();
    /** What the fake connections were told, in order: the time limits and the statements which were prepared. */
    private final List<String> told = new CopyOnWriteArrayList<>();

    private Peers peers() {
        return new Peers(Clock.systemUTC(), new Peers.Sealer() {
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

    private PreparedStatement statement(final int failures) {
        final String[] text = new String[1];
        final InvocationHandler handler = (_, method, args) -> switch (method.getName()) {
            case "setString" -> {
                if ((Integer) args[0] == 2) {
                    text[0] = (String) args[1];
                }
                yield null;
            }
            case "execute" -> {
                if (executed.incrementAndGet() <= failures) {
                    throw new SQLException("The connection is closed.");
                }
                sent.add(text[0]);
                sentSignal.release();
                yield true;
            }
            case "close" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        };

        return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PreparedStatement.class}, handler);
    }

    private Connection connection(final int failures) {
        final PGConnection postgres = (PGConnection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PGConnection.class},
                (_, method, args) -> {
                    if ("getNotifications".equals(method.getName())) {
                        // Nothing comes, for as long as the real one would wait; released, the connection would be closed.
                        if (quiet.await(Math.min((Integer) args[0], 20L), TimeUnit.MILLISECONDS)) {
                            throw new SQLException("The connection is closed.");
                        }
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final InvocationHandler handler = (_, method, args) -> switch (method.getName()) {
            case "createStatement" -> listenStatement();
            case "unwrap" -> postgres;
            case "setNetworkTimeout" -> {
                told.add("networkTimeout " + args[1]);
                yield null;
            }
            case "isValid" -> true;
            case "prepareStatement" -> {
                told.add("prepare");
                yield statement(failures);
            }
            case "close" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        };

        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class}, handler);
    }

    /** The statement of the LISTEN, which a fake connection hands out and never needs to close. */
    private Statement listenStatement() {
        return (Statement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Statement.class},
                (_, method, _) -> "execute".equals(method.getName()) ? Boolean.TRUE : null);
    }

    /** Waits for the next text which is sent. */
    private boolean awaitSent() throws InterruptedException {
        return sentSignal.tryAcquire(WAIT_MILLIS, TimeUnit.MILLISECONDS);
    }

    @Test
    void testATextWhichFailsIsSentOnceMoreOnAFreshConnection() throws Exception {
        final Peers peers = peers();
        // The first execution of a statement fails, as the connection of the sending was cut off meanwhile.
        try (PostgresPeers channel = new PostgresPeers(() -> {
            opened.incrementAndGet();
            return connection(1);
        }, peers, 10)) {
            channel.start();
            assertTrue(channel.awaitListening(WAIT_MILLIS));

            // The hello of the connecting is the first text: it was sent, by the second attempt.
            assertTrue(awaitSent(), "the text which failed is sent on a fresh connection");
            assertTrue(sent.getFirst().startsWith("2." + peers.stone() + ".1."), "it is the hello");
            // One connection for the listening, one which failed, one which sent.
            assertEquals(3, opened.get());
        }
    }

    @Test
    void testTheSendingConnectionHasTheTimeLimit() throws Exception {
        final Peers peers = peers();
        try (PostgresPeers channel = new PostgresPeers(() -> connection(0), peers, 10, 10_000, 1_000)) {
            channel.start();
            assertTrue(channel.awaitListening(WAIT_MILLIS));

            assertTrue(awaitSent(), "the hello is sent");
            assertTrue(told.contains("prepare"), "the sending connection was used");
            assertEquals("networkTimeout 1000", told.get(told.indexOf("prepare") - 1), "the limit is set right before the statement is prepared");
        }
    }

    @Test
    void testATextWhichFailsTwiceIsLostAndTheNextIsSent() throws Exception {
        final Peers peers = peers();
        // Both attempts for the first text fail.
        try (PostgresPeers channel = new PostgresPeers(() -> connection(2), peers, 10)) {
            channel.start();
            assertTrue(channel.awaitListening(WAIT_MILLIS));
            assertTrue(peers.publish(NOTE, "next"));

            assertTrue(awaitSent(), "the next text is sent");
            // The hello was lost: no other text is sent, however long it is waited for.
            assertFalse(sentSignal.tryAcquire(200, TimeUnit.MILLISECONDS), "the hello isn't sent again");
            assertEquals(1, sent.size(), "only the next text was sent");
            assertFalse(sent.getFirst().startsWith("2." + peers.stone() + ".1."), "what is sent is the note, not the hello");
        }
    }
}
