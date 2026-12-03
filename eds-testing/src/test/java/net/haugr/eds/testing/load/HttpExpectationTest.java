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
package net.haugr.eds.testing.load;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * An answer which is right in a state the load test cannot rule out is an
 * expected outcome, found by its text; any other refusal of the same code
 * is still a failure.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class HttpExpectationTest {

    private static final String STALE = "content which has changed";

    private static void answer(final HttpServer server, final String path, final String message) {
        server.createContext(path, exchange -> {
            final byte[] body = ("{\"returnCode\":401,\"returnMessage\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }

    @Test
    void testARefusalWithTheExpectedTextIsExpectedAndAnotherIsAFailure() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        answer(server, "/stale", "The download token is for content which has changed.");
        answer(server, "/other", "The download token is not valid.");
        server.start();
        try {
            final Metrics metrics = new Metrics();
            try (Http http = new Http("http://127.0.0.1:" + server.getAddress().getPort(), metrics)) {
                http.bytes("token", "GET", "/stale", null, null, Map.of(), Set.of(), STALE, false);
                assertEquals(0, metrics.failed(), "The refusal for changed content is expected.");

                http.bytes("token", "GET", "/other", null, null, Map.of(), Set.of(), STALE, false);
                assertEquals(1, metrics.failed(), "The same code with another text is a failure.");

                http.bytes("token", "GET", "/stale", null, null, Map.of(), Set.of(), false);
                assertEquals(2, metrics.failed(), "Without the expected text it is a failure too.");
            }
        } finally {
            server.stop(0);
        }
    }

    /** Answers busy (503) as often as {@code busy} says, then with {@code status} and its text. */
    private static AtomicInteger busyThen(final HttpServer server, final String path, final int busy, final int status, final String message) {
        final AtomicInteger calls = new AtomicInteger();
        server.createContext(path, exchange -> {
            final boolean refuse = calls.incrementAndGet() <= busy;
            final int code = refuse ? 503 : status;
            final byte[] body = ("{\"returnCode\":" + code + ",\"returnMessage\":\"" + (refuse ? "busy" : message) + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        return calls;
    }

    @Test
    void testABusyAnswerIsSentAgainAndIsNoFailureWhenTheRetryIsAnswered() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        final AtomicInteger changed = busyThen(server, "/changed", 2, 200, "done");
        final AtomicInteger refused = busyThen(server, "/refused", 1, 401, "no");
        server.start();
        try {
            final Metrics metrics = new Metrics();
            try (Http http = new Http("http://127.0.0.1:" + server.getAddress().getPort(), metrics)) {
                final Http.Reply done = http.postPatiently("account.passphrase", "/changed", Http.object());
                assertEquals(200, done.code(), "The third try is answered.");
                assertEquals(3, changed.get(), "Two busy answers are sent again.");
                assertEquals(0, metrics.failed(), "A busy answer which is sent again is no failure.");

                final Http.Reply after = http.jsonPatiently("churn.login.after.delete", "POST", "/refused", Http.object(), Set.of(401));
                assertEquals(401, after.code(), "The expected refusal comes after the busy answer.");
                assertEquals(2, refused.get(), "The busy answer is sent again once.");
                assertEquals(0, metrics.failed(), "The expected refusal is no failure.");
            }
        } finally {
            server.stop(0);
        }
    }
}
