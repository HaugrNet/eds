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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;

/**
 * The claims of two stones on one PostgreSQL database (PLAN.md, Several stones
 * on one database): one stone has a work, the other is refused it until the
 * first lets go or dies; a connection which goes back to a pool lets go
 * first; a stone holds only a few. It runs only with a PostgreSQL test
 * database ({@link StoreTestDatabases}).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresClaimsTest {

    private static final int KIND = Claims.ROTATION;

    private static DataSource database() {
        final String url = StoreTestDatabases.postgresqlUrl("eds_claims");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        return StoreTestDatabases.postgresql(url);
    }

    // The test closes the claims when it chooses, and a claim twice on purpose; the pooled connection's close does nothing, as a pool's.
    @SuppressWarnings("pmd:CloseResource")
    @Test
    void testOneStoneHasTheWorkAndTheOtherGetsItWhenTheFirstLetsGoOrDies() {
        final DataSource database = database();
        final PostgresClaims one = new PostgresClaims(database::getConnection);
        final PostgresClaims two = new PostgresClaims(database::getConnection);

        final Claims.Claim first = one.tryClaim(KIND, 101);
        assertNotNull(first);
        assertNull(two.tryClaim(KIND, 101), "the work is the first stone's");
        // Another work, or another kind of work, is free.
        final Claims.Claim other = two.tryClaim(KIND, 102);
        assertNotNull(other);
        final Claims.Claim sanity = two.tryClaim(Claims.SANITY, 101);
        assertNotNull(sanity);
        other.close();
        sanity.close();

        first.close();
        first.close();
        final Claims.Claim taken = two.tryClaim(KIND, 101);
        assertNotNull(taken, "the first stone let go");
        assertNull(one.tryClaim(KIND, 101));
        taken.close();
    }

    // The test closes the claims when it chooses, and a claim twice on purpose; the pooled connection's close does nothing, as a pool's.
    @SuppressWarnings("pmd:CloseResource")
    @Test
    void testTheClaimOfAStoneWhichDiesIsGone() throws SQLException {
        final DataSource database = database();
        final List<Connection> opened = new ArrayList<>();
        final PostgresClaims dying = new PostgresClaims(() -> {
            final Connection connection = database.getConnection();
            opened.add(connection);
            return connection;
        });
        final PostgresClaims alive = new PostgresClaims(database::getConnection);
        assertNotNull(dying.tryClaim(KIND, 103));
        assertNull(alive.tryClaim(KIND, 103));

        // The stone dies: its session ends, and the lock goes with it.
        final int backend = opened.getFirst().unwrap(PGConnection.class).getBackendPID();
        try (Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT pg_terminate_backend(?)")) {
            statement.setInt(1, backend);
            try (ResultSet result = statement.executeQuery()) {
                final boolean found = result.next();
                assertTrue(found);
                assertTrue(result.getBoolean(1));
            }
        }

        final Claims.Claim taken = alive.tryClaim(KIND, 103);
        assertNotNull(taken, "the claim of the dead stone is gone");
        taken.close();
    }

    // The test closes the claims when it chooses, and a claim twice on purpose; the pooled connection's close does nothing, as a pool's.
    @SuppressWarnings("pmd:CloseResource")
    @Test
    void testAConnectionWhichGoesBackToAPoolLetsGoOfTheLockFirst() throws SQLException {
        final DataSource database = database();
        // A pool of one connection: close() doesn't end the session, as in the stone's pool.
        try (Connection physical = database.getConnection()) {
            final Connection pooled = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] { Connection.class },
                    (proxy, method, args) -> "close".equals(method.getName()) ? null : method.invoke(physical, args));
            final PostgresClaims pooling = new PostgresClaims(() -> pooled);
            final PostgresClaims other = new PostgresClaims(database::getConnection);

            final Claims.Claim claim = pooling.tryClaim(KIND, 104);
            assertNotNull(claim);
            assertNull(other.tryClaim(KIND, 104));
            claim.close();

            final Claims.Claim taken = other.tryClaim(KIND, 104);
            assertNotNull(taken, "the lock is let go of before the connection goes back");
            taken.close();
        }
    }

    /** The database asks often after the host of a stone which holds a claim, and after the claim as often as before: the pool keeps the session. */
    @Test
    void testTheKeepaliveOfTheSessionOfAClaimIsShortAndIsPutBackWithTheConnection() throws SQLException {
        final DataSource database = database();
        try (Connection physical = database.getConnection()) {
            final Connection pooled = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] { Connection.class },
                    (_, method, args) -> "close".equals(method.getName()) ? null : method.invoke(physical, args));
            final PostgresClaims pooling = new PostgresClaims(() -> pooled);
            final List<String> before = session(physical);

            try (Claims.Claim claim = pooling.tryClaim(KIND, 105)) {
                assertNotNull(claim);
                assertEquals(List.of(PostgresClaims.CLAIM_NAME, "60", "15", "8"), session(physical));
            }

            assertNotEquals("60", before.get(1), "the test would prove nothing");
            final List<String> after = session(physical);
            assertEquals(before.subList(1, 4), after.subList(1, 4), "the keepalive goes back to the pool as it was");
            // The name the driver gave the session is set, not its default, so it ends as an empty one: only the claim's must not stay.
            assertNotEquals(PostgresClaims.CLAIM_NAME, after.getFirst());
        }
    }

    /** The name of the session and its keepalive (idle, interval, count), as the session itself sees them. */
    private static List<String> session(final Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT current_setting('application_name'), "
                + "current_setting('tcp_keepalives_idle'), current_setting('tcp_keepalives_interval'), current_setting('tcp_keepalives_count')");
             ResultSet result = statement.executeQuery()) {
            final boolean found = result.next();
            assertTrue(found);

            return List.of(result.getString(1), result.getString(2), result.getString(3), result.getString(4));
        }
    }

    // The test closes the claims when it chooses, and a claim twice on purpose; the pooled connection's close does nothing, as a pool's.
    @SuppressWarnings("pmd:CloseResource")
    @Test
    void testAStoneHoldsOnlyAFewClaimsAtOnce() {
        final DataSource database = database();
        final PostgresClaims stone = new PostgresClaims(database::getConnection);
        final List<Claims.Claim> held = new ArrayList<>();
        for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
            held.add(stone.tryClaim(KIND, 110 + i));
            assertNotNull(held.getLast());
        }
        assertNull(stone.tryClaim(KIND, 119), "a fourth rotation is refused while a place is free");
        held.add(stone.tryClaim(Claims.SANITY, 1));
        assertNotNull(held.getLast(), "the fourth place is for the others");

        assertNull(stone.tryClaim(KIND, 120), "more would take the connections of the requests");
        assertNull(stone.tryClaim(Claims.MASTERKEY, 1), "so would any other");
        held.getFirst().close();
        final Claims.Claim again = stone.tryClaim(KIND, 120);
        assertNotNull(again);
        held.removeFirst();
        held.add(again);
        held.forEach(Claims.Claim::close);
        assertNotNull(stone.tryClaim(KIND, 121));
    }

    @Test
    void testOffersWhichWaitForTheirRequestsLeaveThePlacesOfTheRotationsFree() {
        final DataSource database = database();
        final PostgresClaims stone = new PostgresClaims(database::getConnection);
        final List<CircleRotations.Handoff> handed = new ArrayList<>();
        final List<Claims.Claim> taken = new ArrayList<>();
        final long offered = 9_100_000_000L;
        final long others = 9_200_000_000L;
        try {
            Claims.install(stone);
            // As the runner of the stone: it keeps each offer until the transaction of its request has ended.
            CircleRotations.install(handed::add);
            for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
                CircleRotations.offer(dueTrustee(offered + i), null, () -> null);
            }
            assertEquals(PostgresClaims.MAX_ROTATIONS, handed.size(), "each request handed its Circle over");

            // The requests are still streaming: every place of the rotations is free for the Circles of others.
            for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
                taken.add(stone.tryClaim(KIND, others + i));
            }
            assertFalse(taken.contains(null), "the offers which wait hold no place");

            // A job which starts while the places are taken leaves its Circle; one which starts when a place is free has the rotation.
            assertFalse(CircleRotations.claim(handed.getFirst()));
            assertFalse(CircleRotations.isRunning(offered));
            taken.removeFirst().close();
            assertTrue(CircleRotations.claim(handed.get(1)));
            assertNull(stone.tryClaim(KIND, others + PostgresClaims.MAX_ROTATIONS), "the job holds its place until it ends");
            CircleRotations.finished(handed.get(1));
            taken.add(stone.tryClaim(KIND, others + PostgresClaims.MAX_ROTATIONS));
            assertNotNull(taken.getLast(), "the job gave its place back");
        } finally {
            CircleRotations.install(null);
            for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
                CircleRotations.forget(offered + i);
            }
            Claims.install(null);
            taken.stream().filter(Objects::nonNull).forEach(Claims.Claim::close);
        }
    }

    /** The Trustee row of a Circle whose rotation is due, as a request reads it: only what an offer looks at. */
    private static TrusteeEntity dueTrustee(final long circleId) {
        final CircleEntity circle = new CircleEntity();
        circle.setId(circleId);
        circle.setExternalId("claims-" + circleId);
        circle.setRotateCircleKeyDue(LocalDateTime.now().minusYears(1));
        final KeyEntity key = new KeyEntity();
        key.setId(circleId);
        final TrusteeEntity trustee = new TrusteeEntity();
        trustee.setCircle(circle);
        trustee.setKey(key);

        return trustee;
    }

    @Test
    void testASessionWhichHoldsTheLockForTooLongIsToldWithItsNameAndASessionOfAClaimIsNamed() throws SQLException {
        final DataSource database = database();
        final AtomicLong clock = new AtomicLong(1_000_000);
        final PostgresClaims stone = new PostgresClaims(database::getConnection, 20_000, clock::get, Runnable::run);
        final int id = 130;
        // Another Circle, whose id differs from the first one by 2^32: its claim is another lock.
        final long bigId = (1L << 32) + id;

        try (Connection intruder = database.getConnection(); LogCapture log = LogCapture.of(PostgresClaims.class)) {
            try (PreparedStatement name = intruder.prepareStatement("SELECT set_config('application_name', 'intruder-session', false)")) {
                assertTrue(name.execute());
            }
            try (PreparedStatement lock = intruder.prepareStatement("SELECT pg_advisory_lock(?)")) {
                lock.setLong(1, Claims.key(KIND, id));
                assertTrue(lock.execute());
            }

            assertNull(stone.tryClaim(KIND, id));
            try (Claims.Claim other = stone.tryClaim(KIND, bigId)) {
                assertNotNull(other, "an id which differs by 2^32 is another work");
            }
            clock.addAndGet(ClaimWatch.OVERDUE_MILLIS + 1);
            assertNull(stone.tryClaim(KIND, id));
            assertEquals(1, stone.overdue());
            assertEquals(1, log.warnings().size(), log.warnings().toString());
            assertTrue(log.warnings().getFirst().contains("intruder-session"), log.warnings().getFirst());

            try (PreparedStatement unlock = intruder.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                unlock.setLong(1, Claims.key(KIND, id));
                assertTrue(unlock.execute());
            }
        }

        try (Claims.Claim claim = stone.tryClaim(KIND, id);
             Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM pg_stat_activity WHERE application_name = ?")) {
            assertNotNull(claim);
            statement.setString(1, PostgresClaims.CLAIM_NAME);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    fail("The count of the sessions is missing.");
                }
                assertTrue(result.getInt(1) >= 1, "the session of a claim is named");
            }
        }
        assertEquals(0, stone.overdue());
    }
}
