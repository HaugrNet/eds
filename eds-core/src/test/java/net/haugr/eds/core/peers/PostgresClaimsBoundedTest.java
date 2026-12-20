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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.LogCapture;
import org.junit.jupiter.api.Test;

/**
 * The claims never wait long for the database or for a lock, and a claim which
 * is refused each time for too long is counted and told with who holds its
 * lock. The database is a stand-in which answers as PostgreSQL does (H2 has no
 * advisory locks); PostgresClaimsTest has the real lock, on PostgreSQL.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresClaimsBoundedTest {

    private static final int KIND = Claims.ROTATION;
    private static final long WAIT_SECONDS = 10;

    /** A database whose lock is held by another session, or free; it records what was asked and how long a statement may take. */
    private static final class Database {
        private volatile boolean lockHeld;
        private final List<String> statements = new CopyOnWriteArrayList<>();
        private final List<Integer> timeouts = new CopyOnWriteArrayList<>();
        /** The values bound to the first parameter by setLong: the keys of the locks and of the holder query. */
        private final List<Long> keys = new CopyOnWriteArrayList<>();

        Database(final boolean lockHeld) {
            this.lockHeld = lockHeld;
        }

        Connection connection() {
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Connection.class }, (proxy, method, arguments) -> {
                switch (method.getName()) {
                    case "prepareStatement":
                        return statement((String) arguments[0]);
                    case "isClosed":
                        return false;
                    default:
                        return null;
                }
            });
        }

        private PreparedStatement statement(final String sql) {
            statements.add(sql);
            return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { PreparedStatement.class },
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "setQueryTimeout":
                                timeouts.add((Integer) arguments[0]);
                                return null;
                            case "setLong":
                                keys.add((Long) arguments[1]);
                                return null;
                            case "executeQuery":
                                return result(sql);
                            default:
                                return null;
                        }
                    });
        }

        private ResultSet result(final String sql) {
            final boolean[] row = { true };
            return (ResultSet) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ResultSet.class }, (proxy, method, arguments) -> {
                switch (method.getName()) {
                    case "next":
                        // The holder is a single row; the lock functions answer one row.
                        final boolean has = row[0];
                        row[0] = false;
                        return has;
                    case "getBoolean":
                        return sql.contains("pg_try_advisory_lock") ? !lockHeld : true;
                    case "getInt":
                        return 4242;
                    case "getString":
                        return "text" + arguments[0];
                    default:
                        return null;
                }
            });
        }
    }

    @Test
    void testAClaimWhichTheDatabaseDoesNotAnswerLeavesTheWorkAndLetsGoOfALateClaim() {
        final Database database = new Database(false);
        final CountDownLatch answer = new CountDownLatch(1);
        final PostgresClaims claims = new PostgresClaims(() -> {
            try {
                if (!answer.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new SQLException("no answer");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("interrupted", e);
            }
            return database.connection();
        }, 100, System::currentTimeMillis, Runnable::run);

        try (LogCapture log = LogCapture.of(PostgresClaims.class)) {
            final long started = System.nanoTime();
            // Not waited for: the work is left.
            assertNull(claims.tryClaim(KIND, 7));
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < WAIT_SECONDS, "the wait is bounded");
            assertTrue(log.warnings().getFirst().contains("was not answered by the database"), log.warnings().toString());
        }

        // The answer comes late: the claim which was taken is let go of, with its permit, so a stone can still claim.
        answer.countDown();
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (database.statements.stream().noneMatch(sql -> sql.contains("pg_advisory_unlock")) && (System.nanoTime() < deadline)) {
            Thread.onSpinWait();
        }
        assertTrue(database.statements.stream().anyMatch(sql -> sql.contains("pg_advisory_unlock")), "the late claim was let go of");
        for (int i = 0; i < PostgresClaims.MAX_HELD; i++) {
            try (Claims.Claim claim = claims.tryClaim(KIND, 100 + i)) {
                assertNotNull(claim, "every permit is back");
            }
        }
    }

    @Test
    void testRotationsHoldAtMostThreeOfTheFourPlaces() {
        final Database database = new Database(false);
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, System::currentTimeMillis, Runnable::run);
        final List<Claims.Claim> held = new ArrayList<>();
        try {
            for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
                held.add(claims.tryClaim(KIND, 300 + i));
                assertNotNull(held.getLast(), "rotation " + i);
            }

            assertNull(claims.tryClaim(KIND, 310), "a stone holds at most " + PostgresClaims.MAX_ROTATIONS + " rotations");
            try (Claims.Claim sanity = claims.tryClaim(Claims.SANITY, 1)) {
                assertNotNull(sanity, "the fourth place is for the others");
            }
            try (Claims.Claim masterKey = claims.tryClaim(Claims.MASTERKEY, 1)) {
                assertNotNull(masterKey);
            }
        } finally {
            held.forEach(Claims.Claim::close);
        }
    }

    @Test
    void testARefusedOrLateRotationGivesBothPlacesBack() {
        final Database refusing = new Database(true);
        final PostgresClaims refused = new PostgresClaims(refusing::connection, 5_000, System::currentTimeMillis, Runnable::run);
        for (int i = 0; i < PostgresClaims.MAX_HELD + 1; i++) {
            assertNull(refused.tryClaim(KIND, 320 + i));
        }
        refusing.lockHeld = false;
        assertRotationsFree(refused, 330);

        final Database database = new Database(false);
        final CountDownLatch answer = new CountDownLatch(1);
        final PostgresClaims late = new PostgresClaims(() -> {
            try {
                if (!answer.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new SQLException("no answer");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("interrupted", e);
            }
            return database.connection();
        }, 100, System::currentTimeMillis, Runnable::run);
        assertNull(late.tryClaim(KIND, 340));
        answer.countDown();
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!rotationsFree(late, 349) && (System.nanoTime() < deadline)) {
            Thread.onSpinWait();
        }
        assertRotationsFree(late, 350);
    }

    /** Whether every rotation place can be taken at once, which is so when the late claim has been given back. */
    private static boolean rotationsFree(final PostgresClaims claims, final long first) {
        final List<Claims.Claim> held = new ArrayList<>();
        try {
            for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
                final Claims.Claim claim = claims.tryClaim(KIND, first - i);
                if (claim != null) {
                    held.add(claim);
                }
            }
            return held.size() == PostgresClaims.MAX_ROTATIONS;
        } finally {
            held.forEach(Claims.Claim::close);
        }
    }

    /** Every rotation place can be taken at once, and then is refused. */
    private static void assertRotationsFree(final PostgresClaims claims, final long first) {
        final List<Claims.Claim> held = new ArrayList<>();
        try {
            for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
                held.add(claims.tryClaim(KIND, first + i));
                assertNotNull(held.getLast(), "both places are back, rotation " + i);
            }
            assertNull(claims.tryClaim(KIND, first + 9));
        } finally {
            held.forEach(Claims.Claim::close);
        }
    }

    @Test
    void testTheMasterKeyAndTheSanityRunAreRefusedOnlyWhenFourAreHeld() {
        final Database database = new Database(false);
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, System::currentTimeMillis, Runnable::run);
        final List<Claims.Claim> held = new ArrayList<>();
        try {
            for (int i = 0; i < PostgresClaims.MAX_ROTATIONS; i++) {
                held.add(claims.tryClaim(KIND, 360 + i));
            }
            try (Claims.Claim sanity = claims.tryClaim(Claims.SANITY, 1)) {
                assertNotNull(sanity);
                assertNull(claims.tryClaim(Claims.MASTERKEY, 1), "all four places are in use");
            }
            try (Claims.Claim masterKey = claims.tryClaim(Claims.MASTERKEY, 1)) {
                assertNotNull(masterKey);
            }
        } finally {
            held.forEach(Claims.Claim::close);
        }
    }

    @Test
    void testEveryStatementOfAClaimHasATimeLimit() {
        final Database database = new Database(false);
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, System::currentTimeMillis, Runnable::run);
        try (Claims.Claim claim = claims.tryClaim(KIND, 8)) {
            assertNotNull(claim);
        }

        // The lock, the name of the session, the unlock and the reset of the name.
        assertEquals(4, database.statements.size(), database.statements.toString());
        assertEquals(4, database.timeouts.size());
        assertTrue(database.timeouts.stream().allMatch(seconds -> (seconds > 0) && (seconds <= 30)), database.timeouts.toString());
        assertTrue(database.statements.stream().anyMatch(sql -> sql.contains("pg_try_advisory_lock")), "tried, never waited for");
        assertTrue(database.statements.stream().noneMatch(sql -> sql.contains("pg_advisory_lock(")));
    }

    /** The lock is one bigint key, the same to take and to let go of, and an id above 2^32 is in it whole. */
    @Test
    void testTheLockIsTheOneKeyOfTheKindAndTheWholeId() {
        final Database database = new Database(false);
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, System::currentTimeMillis, Runnable::run);
        final long id = (1L << 32) + 130;
        try (Claims.Claim claim = claims.tryClaim(KIND, id)) {
            assertNotNull(claim);
        }

        assertEquals(List.of(Claims.key(KIND, id), Claims.key(KIND, id)), database.keys, "taken and let go of by the same key");
        assertEquals((long) KIND << 56 | id, database.keys.getFirst());
        assertTrue(database.statements.contains("SELECT pg_try_advisory_lock(?)"), database.statements.toString());
        assertTrue(database.statements.contains("SELECT pg_advisory_unlock(?)"), database.statements.toString());
    }

    /** An id or a kind out of range is refused before anything is taken, and costs no permit. */
    @Test
    void testAnIdOrAKindOutOfRangeIsRefusedAtOnceAndKeepsEveryPermit() {
        final Database database = new Database(false);
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, System::currentTimeMillis, Runnable::run);

        assertThrows(IllegalArgumentException.class, () -> claims.tryClaim(KIND, -1));
        assertThrows(IllegalArgumentException.class, () -> claims.tryClaim(KIND, 1L << 56));
        assertThrows(IllegalArgumentException.class, () -> claims.tryClaim(0, 1));
        assertTrue(database.statements.isEmpty(), "nothing was asked of the database");
        for (int i = 0; i < PostgresClaims.MAX_HELD; i++) {
            try (Claims.Claim claim = claims.tryClaim(KIND, 100 + i)) {
                assertNotNull(claim, "every permit is there");
            }
        }
    }

    @Test
    void testAClaimRefusedEachTimeForTooLongIsCountedAndToldWithItsHolder() {
        final Database database = new Database(true);
        final AtomicLong clock = new AtomicLong(1_000_000);
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, clock::get, Runnable::run);

        try (LogCapture log = LogCapture.of(PostgresClaims.class)) {
            // Refused for a while: another stone may have the work.
            assertNull(claims.tryClaim(KIND, 9));
            clock.addAndGet(ClaimWatch.OVERDUE_MILLIS - 1);
            assertNull(claims.tryClaim(KIND, 9));
            assertEquals(0, claims.overdue());
            assertTrue(log.warnings().isEmpty());

            // Refused for too long: someone holds the lock.
            clock.addAndGet(2);
            assertNull(claims.tryClaim(KIND, 9));
            assertEquals(1, claims.overdue());
            assertEquals(1, log.warnings().size());
            final String told = log.warnings().getFirst();
            assertTrue(told.contains("9 has been refused") || told.contains(KIND + "/9"), told);
            assertTrue(told.contains("pid 4242"), told);
            assertTrue(told.contains("eds-claim"), told);
            assertTrue(database.statements.stream().anyMatch(sql -> sql.contains("l.objsubid = 1 AND ((l.classid::bigint << 32) | l.objid::bigint) = ?")),
                    "the holder is looked up by the one key, as pg_locks shows a bigint key: " + database.statements);

            // Told once in a while, not at each ask.
            assertNull(claims.tryClaim(KIND, 9));
            assertEquals(1, log.warnings().size());

            // It is given when the lock is let go of, and ends it.
            database.lockHeld = false;
            try (Claims.Claim claim = claims.tryClaim(KIND, 9)) {
                assertNotNull(claim);
            }
            assertEquals(0, claims.overdue());
        }
    }
}
