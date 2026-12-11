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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Tests that the JDBC URL which is logged at startup never holds a user name
 * or a password.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DatabaseUrlLoggingTest {

    @Test
    void testPlainUrlIsKept() {
        assertEquals("jdbc:postgresql://dbserver:5432/eds", DatabaseStartup.loggable("jdbc:postgresql://dbserver:5432/eds"));
        assertEquals("jdbc:postgresql:eds", DatabaseStartup.loggable("jdbc:postgresql:eds"));
    }

    @Test
    void testUserInformationIsRemoved() {
        assertEquals("jdbc:postgresql://dbserver/eds", DatabaseStartup.loggable("jdbc:postgresql://eds_user:Secret-Pw@dbserver/eds"));
        assertEquals("jdbc:postgresql://dbserver:5432/eds", DatabaseStartup.loggable("jdbc:postgresql://eds_user@dbserver:5432/eds"));
    }

    @Test
    void testUserInformationWithAtSignIsRemoved() {
        assertEquals("jdbc:postgresql://dbserver/eds", DatabaseStartup.loggable("jdbc:postgresql://eds_user:p@ss@dbserver/eds"));
    }

    @Test
    void testParametersAreRemoved() {
        assertEquals("jdbc:postgresql://dbserver/eds", DatabaseStartup.loggable("jdbc:postgresql://dbserver/eds?user=eds_user&password=Secret-Pw"));
    }

    @Test
    void testAtSignOnlyInParameters() {
        assertEquals("jdbc:postgresql://dbserver/eds", DatabaseStartup.loggable("jdbc:postgresql://dbserver/eds?user=me@example.org&password=p@ss"));
    }

    @Test
    void testUserInformationAndParameters() {
        assertEquals("jdbc:postgresql://dbserver/eds", DatabaseStartup.loggable("jdbc:postgresql://u:p@dbserver/eds?ssl=true&password=x@y"));
    }

    @Test
    void testIpv6Host() {
        assertEquals("jdbc:postgresql://[::1]:5432/eds", DatabaseStartup.loggable("jdbc:postgresql://[::1]:5432/eds"));
        assertEquals("jdbc:postgresql://[2001:db8::1]:5432/eds", DatabaseStartup.loggable("jdbc:postgresql://u:p@[2001:db8::1]:5432/eds?ssl=true"));
    }

    @Test
    void testEmptyUrl() {
        assertEquals("", DatabaseStartup.loggable(""));
    }
}
