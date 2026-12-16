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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.peers.Peers.Message;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;

/**
 * Two stones on one PostgreSQL database (PLAN.md, Several stones on one
 * database): what one says reaches the other over {@code NOTIFY}, a long
 * message too, and a listening connection which the database ends is made
 * again, with the gap told, and the channel works afterwards. It runs only
 * with a PostgreSQL test database ({@link StoreTestDatabases}).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresPeersTest {

    private static final long WAIT_SECONDS = 20;
    private static final String NOTE = "note";

    private final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);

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

    @Test
    void testWhatOneStoneSaysReachesTheOtherAndAnEndedListeningConnectionIsMadeAgain() throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_peers");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);

        final Peers one = peers();
        final Peers two = peers();
        final BlockingQueue<Message> heard = new LinkedBlockingQueue<>();
        two.on(NOTE, heard::add);
        final CountDownLatch gap = new CountDownLatch(1);
        two.onGap(gap::countDown);
        try (PostgresPeers first = new PostgresPeers(database::getConnection, one, 100);
             PostgresPeers second = new PostgresPeers(database::getConnection, two, 100)) {
            first.start();
            second.start();
            assertTrue(first.awaitListening(WAIT_SECONDS * 1000));
            assertTrue(second.awaitListening(WAIT_SECONDS * 1000));

            // A message, and a long one in pieces, over NOTIFY.
            assertTrue(one.publish(NOTE, "over notify"));
            assertEquals(new Message(one.stone(), NOTE, "over notify"), heard.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            final String long_ = "z".repeat(Peers.PIECE * 3);
            assertTrue(one.publish(NOTE, long_));
            assertEquals(long_, heard.poll(WAIT_SECONDS, TimeUnit.SECONDS).body());

            // The database ends the listening connection of the second stone.
            final int backend = second.listeningConnection().unwrap(PGConnection.class).getBackendPID();
            terminate(database, backend);

            // It is made again, the gap is told, and the channel works.
            assertTrue(gap.await(WAIT_SECONDS, TimeUnit.SECONDS), "the gap of the listening connection is told");
            assertTrue(second.isListening());
            assertNotEquals(backend, second.listeningConnection().unwrap(PGConnection.class).getBackendPID(), "a new connection");
            assertTrue(one.publish(NOTE, "after the break"));
            final Message after = heard.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(after);
            assertEquals("after the break", after.body());
        }
    }

    /**
     * A pool as Agroal is for the connections of the channel, without its validation: a connection which is closed is kept for the next
     * to take, one which is closed itself (by an abort or by the driver) is dropped, as Agroal drops it when it is returned, and a
     * connection which is taken is counted if its backend has ended.
     */
    private static final class PoolLikeSource implements ConnectionSource {
        private final DataSource database;
        private final List<Connection> free = new CopyOnWriteArrayList<>();
        private final AtomicInteger deadHandedOut = new AtomicInteger();

        PoolLikeSource(final DataSource database) {
            this.database = database;
        }

        @Override
        public synchronized Connection open() throws SQLException {
            final Connection raw = take();
            try {
                if (!raw.isValid(2)) {
                    deadHandedOut.incrementAndGet();
                }
            } catch (SQLException e) {
                raw.close();
                throw e;
            }
            final AtomicBoolean lent = new AtomicBoolean(true);

            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class}, (_, method, args) -> {
                try {
                    if ("close".equals(method.getName()) || "abort".equals(method.getName())) {
                        if ("abort".equals(method.getName())) {
                            raw.abort((Executor) args[0]);
                        }
                        giveBack(raw, lent);
                        return null;
                    }

                    return method.invoke(raw, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
        }

        private Connection take() throws SQLException {
            return free.isEmpty() ? database.getConnection() : free.removeFirst();
        }

        void closeFree() throws SQLException {
            while (!free.isEmpty()) {
                free.removeFirst().close();
            }
        }

        private void giveBack(final Connection raw, final AtomicBoolean lent) throws SQLException {
            if (lent.compareAndSet(true, false) && !raw.isClosed()) {
                free.add(raw);
            }
        }
    }

    @Test
    void testAListeningConnectionWhichTheDatabaseEndedIsNotGivenBackToThePool() throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_peers_pool");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);

        final Peers peers = peers();
        final CountDownLatch gap = new CountDownLatch(1);
        peers.onGap(gap::countDown);
        final PoolLikeSource pool = new PoolLikeSource(database);
        try (PostgresPeers channel = new PostgresPeers(pool, peers, 100)) {
            channel.start();
            assertTrue(channel.awaitListening(WAIT_SECONDS * 1000));

            terminate(database, channel.listeningConnection().unwrap(PGConnection.class).getBackendPID());

            assertTrue(gap.await(WAIT_SECONDS, TimeUnit.SECONDS), "the channel is made again");
            assertEquals(0, pool.deadHandedOut.get(), "the connection which the database ended was not given out again");
        } finally {
            pool.closeFree();
        }
    }

    @Test
    void testAConnectionWhichListenedGoesBackToThePoolListeningNoMore() throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_peers_pool");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);

        final PoolLikeSource pool = new PoolLikeSource(database);
        try (PostgresPeers channel = new PostgresPeers(pool, peers(), 100)) {
            channel.start();
            assertTrue(channel.awaitListening(WAIT_SECONDS * 1000));

            // The stop: the connection which goes back to the pool must not listen, as the next to take it would hear the channel.
            channel.close();

            assertFalse(pool.free.isEmpty(), "the connection of the listening went back to the pool");
            for (final Connection connection : pool.free) {
                assertTrue(connection.isValid(2));
                try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("SELECT count(*) FROM pg_listening_channels()")) {
                    final boolean row = result.next();
                    assertTrue(row);
                    assertEquals(0, result.getInt(1), "a connection of the pool listens to no channel");
                }
            }
        } finally {
            pool.closeFree();
        }
    }

    private static void terminate(final DataSource database, final int backend) throws SQLException {
        try (Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT pg_terminate_backend(?)")) {
            statement.setInt(1, backend);
            try (ResultSet result = statement.executeQuery()) {
                final boolean found = result.next();
                assertTrue(found);
                assertTrue(result.getBoolean(1), "the backend was ended");
            }
        }
    }
}
