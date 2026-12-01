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

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import java.util.List;
import java.util.Map;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * With the loopback address a trusted proxy ({@code eds.proxy.trusted}), the
 * client it names in {@code X-Forwarded-For} is the source: the rightmost
 * address which is no trusted proxy.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(EdsTrustedProxyTest.Proxied.class)
final class EdsTrustedProxyTest {

    /** The test client connects from the loopback address, so that is the proxy. */
    public static final class Proxied implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("eds.proxy.trusted", "127.0.0.1, ::1");
        }
    }

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @Test
    void testSourcesWhichATrustedProxyNamesHaveTheirOwnPlaces() throws Exception {
        // Three different clients behind the proxy: one place each, none is answered as busy (four places, a quarter each).
        assertEquals(0, EdsSourceTest.busyAmong(List.of("198.51.100.1", "198.51.100.2", "198.51.100.3")));
    }

    @Test
    void testOneClientBehindTheProxyIsHeldToItsShareWhateverItWritesLeftOfTheProxyAddress() throws Exception {
        // The proxy appends the address it saw: what the client wrote before it is not looked at.
        final long busy = EdsSourceTest.busyAmong(List.of("6.6.6.6, 198.51.100.9", "7.7.7.7, 198.51.100.9", "8.8.8.8, 198.51.100.9"));
        assertTrue(busy >= 1, "one client, one place at once, busy: " + busy);
    }

    @Test
    void testAHeaderWhichIsNoAddressDoesNotChooseTheSource() throws Exception {
        // Nonsense makes the proxy the source: all three are one source.
        final long busy = EdsSourceTest.busyAmong(List.of("x1, not-an-address", "x2, not-an-address", "x3, not-an-address"));
        assertTrue(busy >= 1, "busy: " + busy);
    }
}
