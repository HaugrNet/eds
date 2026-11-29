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
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * What a claim of the stones does with its connection when it is let go of
 * (PLAN.md, Several stones on one database), with a fake connection, so it
 * needs no database: the connection of a pool goes back with its session, so a
 * connection whose lock isn't known to be let go of is aborted, and not
 * closed.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresClaimsUnlockTest {

    private static final int KIND = Claims.ROTATION;

    /** What the fake database answers to the unlock: that it did, that it didn't, or it fails. */
    private enum Unlock { LET_GO, NOT_HELD, FAILS }

    /** A connection which answers the claim with yes, then the unlock as told, and notes what is done to it. */
    private static final class Fake {
        private final List<String> calls = new CopyOnWriteArrayList<>();
        private final AtomicInteger statements = new AtomicInteger();
        private final Unlock unlock;

        private Fake(final Unlock unlock) {
            this.unlock = unlock;
        }

        private static <T> T proxy(final Class<T> type, final InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler));
        }

        private Connection connection() {
            return proxy(Connection.class, (_, method, _) -> switch (method.getName()) {
                case "prepareStatement" -> statement();
                case "close", "abort" -> {
                    calls.add(method.getName());
                    yield null;
                }
                default -> null;
            });
        }

        private PreparedStatement statement() throws SQLException {
            final boolean claim = statements.incrementAndGet() == 1;
            if (!claim && (unlock == Unlock.FAILS)) {
                throw new SQLException("canceling statement due to statement timeout");
            }

            return statementAnswering(claim || (unlock == Unlock.LET_GO));
        }

        private static PreparedStatement statementAnswering(final boolean answer) {
            return proxy(PreparedStatement.class, (_, method, _) -> "executeQuery".equals(method.getName()) ? result(answer) : null);
        }

        private static ResultSet result(final boolean answer) {
            return proxy(ResultSet.class, (_, method, _) -> switch (method.getName()) {
                case "next" -> true;
                case "getBoolean" -> answer;
                default -> null;
            });
        }
    }

    private static List<String> letGo(final Unlock unlock) {
        final Fake fake = new Fake(unlock);
        final PostgresClaims claims = new PostgresClaims(fake::connection);
        try (Claims.Claim claim = claims.tryClaim(KIND, 201)) {
            assertNotNull(claim);
        }

        return fake.calls;
    }

    @Test
    void testAConnectionWhoseLockWasLetGoOfGoesBackToThePool() {
        assertEquals(List.of("close"), letGo(Unlock.LET_GO));
    }

    @Test
    void testAConnectionWhoseUnlockFailsIsAbortedAndNotReturnedToThePool() {
        assertEquals(List.of("abort"), letGo(Unlock.FAILS));
    }

    @Test
    void testAConnectionWhoseUnlockSaysNoIsAbortedAndNotReturnedToThePool() {
        assertEquals(List.of("abort"), letGo(Unlock.NOT_HELD));
    }

    @Test
    void testAConnectionWhichCantBeAbortedIsClosed() {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final AtomicInteger statements = new AtomicInteger();
        try (Claims.Claim claim = new PostgresClaims(() -> unabortable(calls, statements)).tryClaim(KIND, 202)) {
            assertNotNull(claim);
        }

        assertEquals(List.of("abort", "close"), calls);
    }

    /** A connection which takes the claim, then fails its next statement, and can't be aborted either. */
    private static Connection unabortable(final List<String> calls, final AtomicInteger statements) {
        return Fake.proxy(Connection.class, (_, method, _) -> {
            if ("prepareStatement".equals(method.getName())) {
                if (statements.incrementAndGet() > 1) {
                    throw new SQLException("the session is gone");
                }
                return Fake.statementAnswering(true);
            }
            calls.add(method.getName());
            if ("abort".equals(method.getName())) {
                throw new SQLException("can't abort");
            }

            return null;
        });
    }

    @Test
    void testTheConnectionOfAClaimIsTakenOnAThreadWhichIsNotTheCallers() {
        // The caller is a request, in its transaction: the pool would hand it the connection of that transaction.
        final AtomicReference<Thread> opener = new AtomicReference<>();
        final Fake fake = new Fake(Unlock.LET_GO);
        final PostgresClaims claims = new PostgresClaims(() -> {
            opener.set(Thread.currentThread());
            return fake.connection();
        });
        try (Claims.Claim claim = claims.tryClaim(KIND, 203)) {
            assertNotNull(claim);
        }

        assertNotNull(opener.get());
        assertNotEquals(Thread.currentThread(), opener.get());
    }

    @Test
    void testAClaimWhoseAnswerDoesntComeEndsTheSessionAsTheLockMayBeTaken() {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final PostgresClaims claims = new PostgresClaims(() -> Fake.proxy(Connection.class, (_, method, _) -> {
            if ("prepareStatement".equals(method.getName())) {
                throw new SQLException("canceling statement due to statement timeout");
            }
            calls.add(method.getName());

            return null;
        }));

        assertNull(claims.tryClaim(KIND, 204));
        assertEquals(List.of("abort"), calls);
    }

    @Test
    void testAClaimWhichIsRefusedClosesItsConnectionAndLeavesRoomForOthers() {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final PostgresClaims claims = new PostgresClaims(() -> Fake.proxy(Connection.class, (_, method, _) -> {
            if ("prepareStatement".equals(method.getName())) {
                return Fake.statementAnswering(false);
            }
            calls.add(method.getName());

            return null;
        }));

        // More refusals than a stone may hold claims: a refused claim doesn't count as held.
        for (int i = 0; i <= PostgresClaims.MAX_HELD; i++) {
            assertNull(claims.tryClaim(KIND, 205));
        }
        assertEquals(PostgresClaims.MAX_HELD + 1, calls.size());
    }
}
