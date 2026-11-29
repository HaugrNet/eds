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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;

/**
 * The sending of {@link PostgresPeers} against a connection which fails, without
 * a database: the connections are fakes, which fail the first executions of a
 * statement. A text which fails is sent once more on a fresh connection, and
 * one which fails again is lost, as the channel tells and doesn't keep.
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
    private final AtomicInteger executed = new AtomicInteger();
    private final AtomicInteger opened = new AtomicInteger();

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
                yield true;
            }
            case "close" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        };

        return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PreparedStatement.class}, handler);
    }

    private Connection connection(final int failures) {
        final PGConnection postgres = (PGConnection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PGConnection.class},
                (_, method, _) -> {
                    if ("getNotifications".equals(method.getName())) {
                        Thread.sleep(20);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final Statement listen = (Statement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Statement.class},
                (_, method, _) -> "execute".equals(method.getName()) ? Boolean.TRUE : null);
        final InvocationHandler handler = (_, method, args) -> switch (method.getName()) {
            case "createStatement" -> listen;
            case "unwrap" -> postgres;
            case "prepareStatement" -> statement(failures);
            case "close" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        };

        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class}, handler);
    }

    private boolean waitFor(final BooleanSupplier done) throws InterruptedException {
        final long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        while (!done.getAsBoolean() && (System.nanoTime() < end)) {
            Thread.sleep(10);
        }

        return done.getAsBoolean();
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
            assertTrue(waitFor(() -> !sent.isEmpty()), "the text which failed is sent on a fresh connection");
            assertTrue(sent.getFirst().startsWith("1." + peers.stone() + ".1."), "it is the hello");
            // One connection for the listening, one which failed, one which sent.
            assertEquals(3, opened.get());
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

            assertTrue(waitFor(() -> !sent.isEmpty()), "the next text is sent");
            Thread.sleep(200);
            assertEquals(1, sent.size(), "the hello was lost, and isn't sent again");
            assertFalse(sent.getFirst().startsWith("1." + peers.stone() + ".1."), "what is sent is the note, not the hello");
        }
    }
}
