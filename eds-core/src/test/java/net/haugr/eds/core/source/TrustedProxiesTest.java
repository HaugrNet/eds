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
package net.haugr.eds.core.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Who is a trusted proxy, and what is the source of a request: the address of
 * the connection unless a trusted proxy names the client, and then the
 * rightmost address which is not a trusted proxy.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TrustedProxiesTest {

    private static final String PROXY = "10.0.0.5";

    @Test
    void testNobodyIsTrustedByDefaultAndTheHeaderIsNeverRead() {
        for (final TrustedProxies none : List.of(TrustedProxies.none(), TrustedProxies.parse(null), TrustedProxies.parse("  "))) {
            assertTrue(none.isEmpty());
            assertFalse(none.trusts(PROXY));
            assertEquals("203.0.113.7", none.sourceOf("203.0.113.7", List.of("1.2.3.4")));
            assertEquals(PROXY, none.sourceOf(PROXY, List.of("1.2.3.4")), "a header anyone can send");
        }
    }

    @Test
    void testTheClientOfATrustedProxyIsTheRightmostAddressWhichIsNotATrustedProxy() {
        final TrustedProxies proxies = TrustedProxies.parse("10.0.0.5, 192.168.0.0/24 fd00::/8");
        assertEquals("203.0.113.7", proxies.sourceOf(PROXY, List.of("203.0.113.7")));
        // What the client wrote left of the address the proxy saw is not looked at.
        assertEquals("203.0.113.7", proxies.sourceOf(PROXY, List.of("6.6.6.6, 203.0.113.7")));
        // A chain of proxies: the inner proxy is skipped.
        assertEquals("203.0.113.7", proxies.sourceOf(PROXY, List.of("203.0.113.7, 192.168.0.9")));
        // More headers are one list, in order.
        assertEquals("203.0.113.7", proxies.sourceOf(PROXY, List.of("6.6.6.6", "203.0.113.7, 192.168.0.9")));
        // All hops are proxies: the connection.
        assertEquals(PROXY, proxies.sourceOf(PROXY, List.of("192.168.0.9, 10.0.0.5")));
        assertEquals(PROXY, proxies.sourceOf(PROXY, List.of()));
        assertEquals(PROXY, proxies.sourceOf(PROXY, null));
    }

    @Test
    void testTrustingThisHostIsTold() {
        // The review: 'local' trusted every process of the host, which the stone script set for every new stone.
        assertFalse(TrustedProxies.none().trustsThisHost());
        assertFalse(TrustedProxies.parse("10.0.0.5, 192.168.0.0/24 fd00::/8").trustsThisHost());
        assertTrue(TrustedProxies.parse(TrustedProxies.LOCAL, List::of).trustsThisHost());
        assertTrue(TrustedProxies.parse("10.0.0.5 LOCAL", List::of).trustsThisHost());
        assertTrue(TrustedProxies.parse("127.0.0.1").trustsThisHost());
        assertTrue(TrustedProxies.parse("127.0.0.2").trustsThisHost());
        assertTrue(TrustedProxies.parse("127.0.0.0/8").trustsThisHost());
        assertTrue(TrustedProxies.parse("::1").trustsThisHost());
        assertTrue(TrustedProxies.parse("0.0.0.0/0").trustsThisHost(), "Everything holds the loopback.");
        assertTrue(TrustedProxies.parse("::/0").trustsThisHost());
    }

    @Test
    void testAConnectionWhichIsNoTrustedProxyCannotNameItsSource() {
        final TrustedProxies proxies = TrustedProxies.parse(PROXY);
        assertEquals("198.51.100.1", proxies.sourceOf("198.51.100.1", List.of("1.2.3.4")));
        assertEquals("10.0.0.6", proxies.sourceOf("10.0.0.6", List.of("1.2.3.4")));
    }

    @Test
    void testAHeaderWithNonsenseMakesTheProxyTheSource() {
        final TrustedProxies proxies = TrustedProxies.parse(PROXY);
        assertEquals(PROXY, proxies.sourceOf(PROXY, List.of("203.0.113.7, not-an-address")));
        assertEquals(PROXY, proxies.sourceOf(PROXY, List.of("203.0.113.7:8080")));
        assertEquals(PROXY, proxies.sourceOf(PROXY, List.of("localhost")));
        assertEquals(PROXY, proxies.sourceOf(PROXY, List.of("")));
    }

    @Test
    void testOnlyTheLastHopsAreRead() {
        final TrustedProxies proxies = TrustedProxies.parse(PROXY);
        final List<String> hops = new ArrayList<>();
        hops.add("203.0.113.7");
        for (int i = 0; i < TrustedProxies.MAX_HOPS; i++) {
            hops.add(PROXY);
        }
        assertEquals(PROXY, proxies.sourceOf(PROXY, List.of(String.join(", ", hops))), "the client is beyond what is read");
    }

    @Test
    void testRangesMatchTheirPrefix() {
        final TrustedProxies proxies = TrustedProxies.parse("192.168.4.0/22, 10.1.2.3/32, 2001:db8::/33");
        assertTrue(proxies.trusts("192.168.7.255"));
        assertFalse(proxies.trusts("192.168.8.0"));
        assertTrue(proxies.trusts("10.1.2.3"));
        assertTrue(TrustedProxies.parse("0.0.0.0/0").trusts("8.8.8.8"), "0.0.0.0/0 trusts every IPv4 address");
        assertTrue(proxies.trusts("2001:db8:7fff::1"));
        assertFalse(proxies.trusts("2001:db8:8000::1"));
        assertFalse(proxies.trusts("::1"));
        assertFalse(proxies.trusts("not an address"));
        assertFalse(proxies.trusts(null));
    }

    @Test
    void testIpv6SourcesAreTheirNetworkAndMappedAddressesAreIpv4() {
        final TrustedProxies proxies = TrustedProxies.parse("::1");
        assertEquals("2001:0db8:0001:0002::/64", proxies.sourceOf("2001:db8:1:2:aaaa:bbbb:cccc:dddd", List.of()));
        assertEquals("2001:0db8:0001:0002::/64", proxies.sourceOf("2001:db8:1:2::1%eth0", List.of()));
        assertEquals("203.0.113.7", proxies.sourceOf("::ffff:203.0.113.7", List.of()));
        assertEquals("2001:0db8:0001:0002::/64", proxies.sourceOf("::1", List.of("2001:db8:1:2::77")));
        assertEquals(TrustedProxies.UNKNOWN, proxies.sourceOf(null, List.of()));
        assertEquals(TrustedProxies.UNKNOWN, proxies.sourceOf("/run/socket", List.of()));
        assertEquals("1.2.3.4", TrustedProxies.key("1.2.3.4"));
        assertEquals(TrustedProxies.UNKNOWN, TrustedProxies.key("x"));
    }

    @Test
    void testLocalTrustsAProxyOnTheHostAlsoInARootlessContainer() {
        // Podman 5 with pasta: the container's interface has the host's address (192.168.178.24 here),
        // and a proxy on the host's loopback connects from it, not from 127.0.0.1.
        final List<InetAddress> container = List.of(InetAddress.ofLiteral("127.0.0.1"), InetAddress.ofLiteral("192.168.178.24"),
                InetAddress.ofLiteral("::1"), InetAddress.ofLiteral("fe80::1c2b:3ff:fe4d:5e6f"));
        final TrustedProxies proxies = TrustedProxies.parse("local", () -> container);

        assertEquals("1.1.1.1", proxies.sourceOf("192.168.178.24", List.of("1.1.1.1")));
        assertEquals("2.2.2.2", proxies.sourceOf("127.0.0.1", List.of("2.2.2.2")));
        assertEquals("2.2.2.2", proxies.sourceOf("127.0.0.53", List.of("2.2.2.2")));
        assertEquals("3.3.3.3", proxies.sourceOf("::1", List.of("3.3.3.3")));
        assertEquals("3.3.3.3", proxies.sourceOf("::ffff:192.168.178.24", List.of("3.3.3.3")));
        // A client elsewhere names no source: its own address is it.
        assertEquals("192.168.178.25", proxies.sourceOf("192.168.178.25", List.of("1.1.1.1")));
        assertEquals("203.0.113.9", proxies.sourceOf("203.0.113.9", List.of("1.1.1.1")));
        // The setting as RUNNING.md gave it before, 127.0.0.1 and ::1, trusts nobody there.
        assertEquals("192.168.178.24", TrustedProxies.parse("127.0.0.1, ::1").sourceOf("192.168.178.24", List.of("1.1.1.1")));
    }

    @Test
    void testLocalIsAWordOfItsOwnBesideAddresses() {
        final TrustedProxies proxies = TrustedProxies.parse("LOCAL, 10.0.0.5", () -> List.of(InetAddress.ofLiteral("10.88.0.2")));
        assertTrue(proxies.trusts("10.88.0.2"));
        assertTrue(proxies.trusts("10.0.0.5"));
        assertTrue(proxies.trusts("127.0.0.1"));
        assertFalse(proxies.trusts("10.88.0.3"));
        // The interfaces of this machine, as the stone reads them: loopback is among them.
        assertTrue(TrustedProxies.parse("local").trusts("127.0.0.1"));
        assertTrue(TrustedProxies.interfaceAddresses().contains(InetAddress.getLoopbackAddress()));
    }

    @ParameterizedTest
    @ValueSource(strings = { "local/8", "locals", "proxy.example.com", "10.0.0.5/33", "10.0.0.5/-1", "10.0.0.5/x", "::1/129", "10.0.0.5, bad", "300.1.1.1", "10.0.0", "1234" })
    void testAnEntryWhichIsNoAddressOrRangeIsRefused(final String list) {
        final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> TrustedProxies.parse(list));
        assertTrue(refused.getMessage().contains("is no IP address") || refused.getMessage().contains("prefix"), refused.getMessage());
    }

    @Test
    void testTheSourceOfTheThreadIsTheOneSetForIt() {
        assertNull(RequestSource.current());
        try (var _ = RequestSource.with("a")) {
            assertEquals("a", RequestSource.current());
            try (var _ = RequestSource.with("b")) {
                assertEquals("b", RequestSource.current());
            }
            assertEquals("a", RequestSource.current());
        }
        assertNull(RequestSource.current());

        RequestSource.install(() -> "from the layer");
        try {
            assertEquals("from the layer", RequestSource.current());
            try (var _ = RequestSource.with("set")) {
                assertEquals("set", RequestSource.current());
            }
        } finally {
            RequestSource.install(null);
        }
        assertNull(RequestSource.current());
    }
}
