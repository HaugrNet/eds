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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.vertx.core.Handler;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.ext.web.RoutingContext;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * What the stone does with plain HTTP when a certificate is configured, and
 * what it tells over HTTPS. The request is a stand-in, as a real HTTPS one needs
 * a certificate; the whole is run by hand with a self-signed one.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TransportPolicyTest {

    @Test
    void testWithoutACertificatePlainHttpIsLeftAlone() {
        for (final String mode : new String[] { null, "", "enabled", "disabled", "  ENABLED " }) {
            assertEquals(TransportPolicy.Plain.PASS, TransportPolicy.of(mode, false, "stone.example.com").plain("/api/v1/version", null).plain(), mode);
        }
    }

    @Test
    void testWithACertificatePlainRequestsAreRedirectedByDefaultToThePublicHost() {
        final TransportPolicy.Answer answer = TransportPolicy.of(null, true, "stone.example.com").plain("/api/v1/members/login", "x=1&y=2");

        assertEquals(TransportPolicy.Plain.REDIRECT, answer.plain());
        assertEquals("https://stone.example.com/api/v1/members/login?x=1&y=2", answer.location());

        // Also said so, with a port and for an IPv6 address.
        assertEquals("https://stone.example.com:8443/", TransportPolicy.of("redirect", true, " stone.example.com:8443 ").plain("/", null).location());
        assertEquals("https://[2001:db8::1]:8443/a", TransportPolicy.of("", true, "[2001:db8::1]:8443").plain("/a", null).location());
    }

    @Test
    void testWithoutAPublicHostNameAPlainRequestIsRefusedNotRedirectedAnywhere() {
        for (final String host : new String[] { null, "", "  " }) {
            final TransportPolicy.Answer answer = TransportPolicy.of("redirect", true, host).plain("/api/v1/version", null);
            assertEquals(TransportPolicy.Plain.UPGRADE_REQUIRED, answer.plain());
            assertNull(answer.location());
        }
    }

    @Test
    void testAnAddressOfTheRequestNeverMakesTheTargetOfTheRedirect() {
        final TransportPolicy policy = TransportPolicy.of(null, true, "stone.example.com");

        // The host of the target is the configured one, whatever the path says.
        assertEquals("https://stone.example.com//evil.example/x", policy.plain("//evil.example/x", null).location());
        assertEquals("https://stone.example.com/@evil.example", policy.plain("/@evil.example", null).location());

        // What isn't a path of a request, and what could break the header, is refused.
        for (final String path : new String[] { "http://evil.example/", "*", "", "/a\r\nSet-Cookie: x=1", "/a b", "/æ" }) {
            assertEquals(TransportPolicy.Plain.UPGRADE_REQUIRED, policy.plain(path, null).plain(), path);
        }
        assertEquals(TransportPolicy.Plain.UPGRADE_REQUIRED, policy.plain("/ok", "a=1\r\nX: y").plain());
        assertEquals(TransportPolicy.Plain.UPGRADE_REQUIRED, policy.plain(null, null).plain());
    }

    @Test
    void testExplicitlyEnabledPlainHttpStaysWithACertificate() {
        assertEquals(TransportPolicy.Plain.PASS, TransportPolicy.of("enabled", true, "stone.example.com").plain("/", null).plain());
        assertEquals(TransportPolicy.Plain.PASS, TransportPolicy.of("disabled", true, "stone.example.com").plain("/", null).plain());
    }

    @Test
    void testAnInvalidConfigurationStopsTheStone() {
        assertThrows(IllegalStateException.class, () -> TransportPolicy.of("redirect", false, "stone.example.com"));
        assertThrows(IllegalStateException.class, () -> TransportPolicy.of("sometimes", true, "stone.example.com"));
        for (final String host : new String[] { "https://stone.example.com", "stone.example.com/path", "evil.example@stone", "a b", "stone.example.com:123456",
                "-stone", "stone.example.com\r\nX: y", "stone:80:80", "[zz]" }) {
            assertThrows(IllegalStateException.class, () -> TransportPolicy.of(null, true, host), host);
        }
    }

    @Test
    void testTheChoiceOfThePlainPortFollowsTheDisabledMode() {
        assertEquals("disabled", PlainHttpSelection.forHttpLayer(" Disabled "));
        for (final String choice : new String[] { null, "", "enabled", "redirect", "nonsense" }) {
            // The redirect is the stone's own, so the port is open for it.
            assertEquals("enabled", PlainHttpSelection.forHttpLayer(choice), choice);
        }
        final PlainHttpSelection source = new PlainHttpSelection();
        assertEquals(java.util.Set.of("quarkus.http.insecure-requests"), source.getPropertyNames());
        assertNull(source.getValue("quarkus.http.port"));
        assertEquals(source.getProperties().get("quarkus.http.insecure-requests"), source.getValue("quarkus.http.insecure-requests"));
        assertEquals(275, source.getOrdinal());
    }

    @Test
    void testHttpsAnswersCarryStrictTransportSecurityAndPlainOnesAreRedirected() {
        final TransportPolicy policy = TransportPolicy.of(null, true, "stone.example.com");

        final FakeContext https = new FakeContext(true, "/api/v1/version", null);
        new SecureTransport(policy).check(https.context());
        assertEquals(1, https.nexts.get());
        assertEquals(0, https.status.size());
        // The header is added when the headers are written.
        fire(https.endHandler);
        assertEquals("max-age=31536000", https.headers.get("Strict-Transport-Security"));

        final FakeContext plain = new FakeContext(false, "/api/v1/members/login", "x=1");
        new SecureTransport(policy).check(plain.context());
        assertEquals(0, plain.nexts.get());
        assertEquals(List.of(308), plain.status);
        assertEquals("https://stone.example.com/api/v1/members/login?x=1", plain.headers.get("Location"));

        final FakeContext refused = new FakeContext(false, "/api/v1/version", null);
        new SecureTransport(TransportPolicy.of(null, true, null)).check(refused.context());
        assertEquals(List.of(426), refused.status);
        assertEquals("TLS/1.3, HTTP/1.1", refused.headers.get("Upgrade"));

        // Plain HTTP as configured: passed on, with no header which only HTTPS may have.
        final FakeContext passed = new FakeContext(false, "/api/v1/version", null);
        new SecureTransport(TransportPolicy.of(null, false, null)).check(passed.context());
        assertEquals(1, passed.nexts.get());
        assertEquals(0, passed.headers.size());
    }

    private static <T> void fire(final Handler<T> handler) {
        handler.handle(null);
    }

    /** A routing context which records what is done to it. */
    private static final class FakeContext {
        private final boolean ssl;
        private final String path;
        private final String query;
        private final AtomicInteger nexts = new AtomicInteger();
        private final List<Integer> status = new ArrayList<>();
        private final MultiMap headers = MultiMap.caseInsensitiveMultiMap();
        private Handler<?> endHandler;

        FakeContext(final boolean ssl, final String path, final String query) {
            this.ssl = ssl;
            this.path = path;
            this.query = query;
        }

        RoutingContext context() {
            final HttpServerResponse[] response = new HttpServerResponse[1];
            response[0] = (HttpServerResponse) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { HttpServerResponse.class }, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "setStatusCode":
                        status.add((Integer) args[0]);
                        return proxy;
                    case "putHeader":
                        headers.set(args[0].toString(), args[1].toString());
                        return proxy;
                    case "headers":
                        return headers;
                    case "end":
                        return null;
                    default:
                        throw new UnsupportedOperationException(method.getName());
                }
            });
            final HttpServerRequest request = (HttpServerRequest) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { HttpServerRequest.class },
                    (proxy, method, args) -> switch (method.getName()) {
                        case "isSSL" -> ssl;
                        case "path" -> path;
                        case "query" -> query;
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
            return (RoutingContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { RoutingContext.class }, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "request":
                        return request;
                    case "response":
                        return response[0];
                    case "next":
                        nexts.incrementAndGet();
                        return null;
                    case "addHeadersEndHandler":
                        endHandler = (Handler<?>) args[0];
                        return 1;
                    default:
                        throw new UnsupportedOperationException(method.getName());
                }
            });
        }
    }
}
