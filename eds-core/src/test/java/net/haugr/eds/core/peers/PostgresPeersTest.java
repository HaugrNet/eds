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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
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
