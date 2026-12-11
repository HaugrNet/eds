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
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.quarkus.DatabaseSelection.Database;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;

/**
 * Tests that the readiness check tells an operator which database the stone
 * uses, and that it is a test stone if it uses H2.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DatabaseHealthCheckTest {

    @Test
    void testTestStoneIsReported() {
        final HealthCheckResponse response = new DatabaseHealthCheck(Database.H2).call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals(Boolean.TRUE, response.getData().orElseThrow().get("testStone"));
        assertEquals("H2, in memory", response.getData().orElseThrow().get("database"));
        assertTrue(String.valueOf(response.getData().orElseThrow().get("note")).startsWith("TEST STONE"));
    }

    @Test
    void testPostgresqlIsReported() {
        final HealthCheckResponse response = new DatabaseHealthCheck(Database.POSTGRESQL).call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals(Boolean.FALSE, response.getData().orElseThrow().get("testStone"));
        assertEquals("PostgreSQL", response.getData().orElseThrow().get("database"));
    }
}
