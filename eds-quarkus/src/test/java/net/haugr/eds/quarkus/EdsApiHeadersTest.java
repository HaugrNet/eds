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

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.vertx.core.MultiMap;
import java.time.Duration;
import net.haugr.eds.api.common.Constants;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;

/**
 * Every answer under /api carries the headers which keep it out of caches and
 * out of frames, the answers of the HTTP layer included, and the connections
 * of the stone are limited as the configuration says.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsApiHeadersTest {

    private static void assertApiHeaders(final Response response) {
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"));
        assertEquals("DENY", response.getHeader("X-Frame-Options"));
        assertEquals("default-src 'none'; frame-ancestors 'none'", response.getHeader("Content-Security-Policy"));
        // Once only: each header comes from one place.
        assertEquals(1, response.getHeaders().getList("Cache-Control").size());
        assertEquals(1, response.getHeaders().getList("X-Content-Type-Options").size());
    }

    @Test
    void testAnAnswerOfTheApiHasTheHeaders() {
        assertApiHeaders(given().contentType(ContentType.JSON).body("{}").post(Constants.REST_API + "/version"));
    }

    @Test
    void testALoginAnswerHasTheHeaders() {
        // The answer which holds the session token.
        final Response response = given().contentType(ContentType.JSON).body("{\"accountName\":\"nobody\",\"credential\":\"AAAA\"}")
                .post(Constants.REST_API + "/members/login");
        assertApiHeaders(response);
    }

    @Test
    void testAnErrorOfTheHttpLayerHasThemToo() {
        assertApiHeaders(given().get(Constants.REST_API + "/no/such/path"));
        assertApiHeaders(given().contentType(ContentType.JSON).body("{not json").post(Constants.REST_API + "/members/login"));
        assertApiHeaders(given().delete(Constants.REST_API + "/version"));
    }

    @Test
    void testAnEndpointKeepsItsOwnHeaders() {
        final MultiMap headers = MultiMap.caseInsensitiveMultiMap();
        headers.set("Cache-Control", "private, no-store");
        headers.set("Content-Security-Policy", "sandbox");
        ApiHeaders.add(headers);

        assertEquals("private, no-store", headers.get("Cache-Control"));
        assertEquals("sandbox", headers.get("Content-Security-Policy"));
        assertEquals(1, headers.getAll("Cache-Control").size());
        // What it set none of is filled in.
        assertEquals("nosniff", headers.get("X-Content-Type-Options"));
        assertEquals("no-referrer", headers.get("Referrer-Policy"));
    }

    @Test
    void testThePlainStoneIsNotToldToUseHttpsOnly() {
        // Plain HTTP is no place for it; it is the header of the answers over TLS.
        assertNull(given().contentType(ContentType.JSON).body("{}").post(Constants.REST_API + "/version").getHeader("Strict-Transport-Security"));
    }

    @Test
    void testTheConnectionsAreLimited() {
        final var config = ConfigProvider.getConfig();

        // Not the half hour of the HTTP layer; a client which sends nothing is let go.
        assertEquals(Duration.ofMinutes(5), config.getValue("quarkus.http.idle-timeout", Duration.class));
        assertEquals(Duration.ofSeconds(60), config.getValue("quarkus.http.read-timeout", Duration.class));
        // No limit of the connections open at once: at 500 it stopped a stone in a load test after five minutes; only a load test of more than five minutes shows it.
        assertTrue(config.getOptionalValue("quarkus.http.limits.max-connections", Integer.class).isEmpty());
        assertEquals(4096, config.getValue("quarkus.http.limits.max-initial-line-length", Integer.class));
        assertTrue(config.getValue("quarkus.http.limits.max-header-size", String.class).startsWith("20"));
        // The plain port is open for the redirect of the stone, which is its own.
        assertEquals("enabled", config.getValue("quarkus.http.insecure-requests", String.class));
    }
}
