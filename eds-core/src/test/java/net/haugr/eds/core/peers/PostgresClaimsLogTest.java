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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.LogCapture;
import org.junit.jupiter.api.Test;

/**
 * What the log says of the session which holds the lock of a claim: another session can name itself as it likes, so what it says goes into the
 * log with no line break, no control character and a bounded length; a holder which can't be read is said so. And the limits of the claims which a stone
 * holds, and the wait for the database which is interrupted. The database is a stand-in, as in PostgresClaimsBoundedTest.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresClaimsLogTest {

    private static final int KIND = Claims.ROTATION;
    private static final long WAIT_SECONDS = 10;

    /** A database whose lock is held by another session, whose holder says what it is told to, or can't be read. */
    private static final class Database {
        private final boolean lockHeld;
        private final boolean failHolder;
        private final String[] columns;

        Database(final boolean lockHeld, final boolean failHolder, final String... columns) {
            this.lockHeld = lockHeld;
            this.failHolder = failHolder;
            this.columns = columns;
        }

        Connection connection() {
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Connection.class }, (_, method, arguments) -> {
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
            return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { PreparedStatement.class },
                    (_, method, _) -> {
                        if ("executeQuery".equals(method.getName())) {
                            if (failHolder && !sql.contains("pg_try_advisory_lock")) {
                                throw new SQLException("The view of the sessions can't be read.");
                            }
                            return result(sql);
                        }
                        return null;
                    });
        }

        private ResultSet result(final String sql) {
            final boolean[] row = { true };
            return (ResultSet) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ResultSet.class }, (_, method, arguments) -> {
                switch (method.getName()) {
                    case "next":
                        final boolean has = row[0];
                        row[0] = false;
                        return has;
                    case "getBoolean":
                        return !sql.contains("pg_try_advisory_lock") || !lockHeld;
                    case "getInt":
                        return 77;
                    case "getString":
                        return columns[(Integer) arguments[0] - 2];
                    default:
                        return null;
                }
            });
        }
    }

    /** The warnings which are told about a claim which was refused for too long, when the lock of the stand-in is held. */
    private static List<String> told(final Database database) {
        final AtomicLong clock = new AtomicLong(1_000_000);
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, clock::get, Runnable::run);
        try (LogCapture log = LogCapture.of(PostgresClaims.class)) {
            assertNull(claims.tryClaim(KIND, 3));
            clock.addAndGet(ClaimWatch.OVERDUE_MILLIS + 1);
            assertNull(claims.tryClaim(KIND, 3));

            return new ArrayList<>(log.warnings());
        }
    }

    @Test
    void testWhatAnotherSessionSaysOfItselfGoesIntoTheLogAsOneBoundedLineOfPlainCharacters() {
        final String evil = "evil\r\nWARN forged line\u0007";
        final Database database = new Database(true, false, evil, null, "x".repeat(200), "é ü", "idle");

        final List<String> warnings = told(database);

        assertEquals(1, warnings.size(), warnings.toString());
        final String line = warnings.getFirst();
        assertFalse(line.contains("\n") || line.contains("\r") || line.contains("\u0007"), "no line break or control character: " + line);
        assertTrue(line.contains("user evil__WARN forged line_"), line);
        assertTrue(line.contains("application -"), line);
        assertTrue(line.contains("from " + "x".repeat(64) + ","), line);
        assertFalse(line.contains("x".repeat(65)), line);
        assertTrue(line.contains("since _ _"), line);
        assertTrue(line.contains("state idle"), line);
    }

    @Test
    void testAHolderWhichCanNotBeReadIsToldAsSuch() {
        final List<String> warnings = told(new Database(true, true));

        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.getFirst().contains("(the holder couldn't be read)"), warnings.getFirst());
    }

    @Test
    void testNoMoreClaimsThanTheLimitAreHeldAndAGivenBackOneIsHeldAgain() {
        final Database database = new Database(false, false, "u", "a", "f", "s", "state");
        final PostgresClaims claims = new PostgresClaims(database::connection, 5_000, System::currentTimeMillis, Runnable::run);
        final List<Claims.Claim> held = new ArrayList<>();
        try {
            for (int i = 0; i < PostgresClaims.MAX_HELD; i++) {
                held.add(claims.tryClaim(KIND, 100 + i));
                assertNotNull(held.getLast(), "claim " + i);
            }

            assertNull(claims.tryClaim(KIND, 200), "a stone holds at most " + PostgresClaims.MAX_HELD);
            held.getFirst().close();
            // Closed twice, it gives back one place only.
            held.getFirst().close();
            try (Claims.Claim again = claims.tryClaim(KIND, 201)) {
                assertNotNull(again);
                assertNull(claims.tryClaim(KIND, 202));
            }
        } finally {
            held.forEach(Claims.Claim::close);
        }
    }

    @Test
    void testAnInterruptedWaitForTheDatabaseLeavesTheWorkAndKeepsTheInterruption() throws InterruptedException {
        final CountDownLatch answer = new CountDownLatch(1);
        final Database database = new Database(false, false, "u", "a", "f", "s", "state");
        final PostgresClaims claims = new PostgresClaims(() -> {
            try {
                answer.await(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("interrupted", e);
            }
            return database.connection();
        }, 100, System::currentTimeMillis, Runnable::run);

        Thread.currentThread().interrupt();
        try {
            assertNull(claims.tryClaim(KIND, 5));
            assertTrue(Thread.interrupted(), "the interruption stays for the thread");
        } finally {
            answer.countDown();
        }
    }
}
