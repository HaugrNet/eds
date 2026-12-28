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
package net.haugr.eds.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * <p>How long a request waits for a lock of the database, as the operator
 * sets it: the system property, then the environment variable, else 3
 * seconds. Nothing but a whole number of milliseconds from 1 to ten minutes
 * is taken, so a typo never switches the limit off.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LockTimeoutTest {

    @AfterEach
    void forgetTheProperty() {
        System.clearProperty(LockTimeout.PROPERTY);
    }

    @Test
    void testTheNamesAreTheOnesOfTheOperator() {
        assertEquals("eds.db.lock.timeout", LockTimeout.PROPERTY);
        assertEquals("EDS_DB_LOCK_TIMEOUT", LockTimeout.ENV);
        assertEquals(3000, LockTimeout.DEFAULT_MILLIS);
    }

    @Test
    void testTheDefaultIsThreeSecondsUnlessSet() {
        System.clearProperty(LockTimeout.PROPERTY);
        // The environment of the test run doesn't set it.
        assertEquals(3000, LockTimeout.millis());
    }

    @Test
    void testThePropertyIsRead() {
        System.setProperty(LockTimeout.PROPERTY, " 450 ");

        assertEquals(450, LockTimeout.millis());
    }

    @Test
    void testAValueWhichIsNoPositiveNumberIsTheDefault() {
        for (final String value : new String[] { "", "  ", "abc", "0", "-5", "1.5", "600001", "99999999999999999999" }) {
            System.setProperty(LockTimeout.PROPERTY, value);
            assertEquals(3000, LockTimeout.millis(), value);
        }
    }

    @Test
    void testTheLargestValueIsTenMinutes() {
        System.setProperty(LockTimeout.PROPERTY, "600000");

        assertEquals(600_000, LockTimeout.millis());
    }

    /** What a connection of a database was asked: the SQL, and each parameter which was set with its index. */
    private static Connection connection(final String product, final List<String> asked) {
        final DatabaseMetaData meta = (DatabaseMetaData) Proxy.newProxyInstance(LockTimeoutTest.class.getClassLoader(), new Class<?>[] {DatabaseMetaData.class},
                (proxy, method, args) -> "getDatabaseProductName".equals(method.getName()) ? product : null);
        return (Connection) Proxy.newProxyInstance(LockTimeoutTest.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
            if ("getMetaData".equals(method.getName())) {
                return meta;
            }
            if ("prepareStatement".equals(method.getName())) {
                asked.add("prepare " + args[0]);
                return Proxy.newProxyInstance(LockTimeoutTest.class.getClassLoader(), new Class<?>[] {PreparedStatement.class}, (statement, call, parameters) -> {
                    asked.add(call.getName() + (((parameters == null) || (parameters.length == 0)) ? "" : " " + String.join(" ", java.util.Arrays.stream(parameters).map(String::valueOf).toList())));
                    return "execute".equals(call.getName()) ? Boolean.TRUE : null;
                });
            }
            return null;
        });
    }

    /** Fifteen ordinary waits, at most 45 seconds, but never less than the ordinary one, which may be set longer. */
    @ParameterizedTest
    @CsvSource({"50,750", "3000,45000", "4000,45000", "60000,60000"})
    void testTheWaitForAMemberFollowsTheOrdinaryOne(final String ordinary, final long turn) {
        System.setProperty(LockTimeout.PROPERTY, ordinary);
        try {
            assertEquals(turn, LockTimeout.turnMillis());
        } finally {
            System.clearProperty(LockTimeout.PROPERTY);
        }
    }

    @Test
    void testPostgreSqlGetsTheLimitForTheTransactionOnly() throws SQLException {
        final List<String> asked = new ArrayList<>();

        final long before = LockTimeout.apply(connection("PostgreSQL", asked), 1234);

        assertEquals(LockTimeout.NOTHING_TO_RESTORE, before);
        assertEquals(List.of("prepare SELECT set_config('lock_timeout', ?, true)", "setString 1 1234", "execute", "close"), asked.stream().filter(a -> !a.startsWith("clearParameters")).toList());
    }

    @Test
    void testPostgreSqlHasNothingToPutBack() throws SQLException {
        final List<String> asked = new ArrayList<>();

        LockTimeout.restore(connection("PostgreSQL", asked), LockTimeout.NOTHING_TO_RESTORE);

        assertTrue(asked.isEmpty(), asked.toString());
    }
}
