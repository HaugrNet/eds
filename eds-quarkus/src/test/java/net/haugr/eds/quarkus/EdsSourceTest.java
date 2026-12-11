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
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The source of a request in the running stone, when no proxy is trusted
 * (the default): it is the address of the connection, whatever the client
 * writes in {@code X-Forwarded-For} or in a parameter of its own; the core
 * sees it on the thread which handles the request, and the WebSocket
 * endpoint on its connections, which makes the limits by source work.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSourceTest {

    private static final long TIMEOUT_SECONDS = 10;
    private static final int TRY_AGAIN_LATER = 1013;
    // The address the client connects from, as the key of the source.
    private static final String ADMIN = Base64.getEncoder().encodeToString("Admin-Passphrase-For-Testing-Only".getBytes(StandardCharsets.UTF_8));
    private static final String WRONG = Base64.getEncoder().encodeToString("a wrong passphrase".getBytes(StandardCharsets.UTF_8));

    @TestHTTPResource("api/v1/socket")
    URI socketUri;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN);
    }

    /**
     * Four places, a quarter of them for one source, no waiting; then parallel
     * wrong logins of unknown names, one header each (null for none).
     * Returns how many were answered as busy.
     */
    static long busyAmong(final List<String> forwardedFor) throws Exception {
        setPlaces("4", "0");
        try (ExecutorService pool = Executors.newFixedThreadPool(forwardedFor.size())) {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<Integer>> results = new ArrayList<>();
            for (final String forwarded : forwardedFor) {
                results.add(pool.submit(() -> {
                    start.await();
                    RequestSpecification request = given().contentType(ContentType.JSON);
                    if (forwarded != null) {
                        request = request.header("X-Forwarded-For", forwarded);
                    }
                    return request.body("{\"accountName\": \"nobody-" + UUID.randomUUID() + "\", \"credential\": \"" + WRONG + "\"}")
                            .when().post("/authenticated").then().extract().path("returnCode");
                }));
            }
            start.countDown();
            long busy = 0;
            for (final Future<Integer> result : results) {
                busy += (result.get() == ReturnCode.SERVICE_BUSY.getCode()) ? 1 : 0;
            }
            return busy;
        } finally {
            setPlaces("0", "2000");
        }
    }

    private static void setPlaces(final String places, final String wait) {
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "settings": {"eds.auth.concurrent.passphrases": "%s", "eds.auth.passphrase.wait.millis": "%s"}}
                        """.formatted(ADMIN, places, wait))
                .when().post("/settings")
                .then().statusCode(200);
    }

    @Test
    void testOneSourceCannotTakeAllPlacesOfThePassphraseChecksAndAForwardedHeaderIsNotBelieved() throws Exception {
        // Nobody is a trusted proxy: all come from the one address of the connection, whatever they write,
        // so only the share of that source (one of four places) is checked at once, and the others are answered as busy.
        final long busy = busyAmong(List.of("1.1.1.1", "2.2.2.2", "3.3.3.3"));
        assertTrue(busy >= 1, "at most one of the three runs at once, busy: " + busy);
    }

    @Test
    void testOneSourceCannotFillThePlacesOfTheConnectionsWhichWaitForTheirAuth() throws Exception {
        final List<WebSocket> opened = new ArrayList<>();
        final List<CompletableFuture<Integer>> closes = new ArrayList<>();
        try (HttpClient client = HttpClient.newHttpClient()) {
            // Eight at most wait for their AUTH, whatever source they claim in a parameter of their own.
            for (int i = 0; i <= 8; i++) {
                final CompletableFuture<Integer> closed = new CompletableFuture<>();
                closes.add(closed);
                opened.add(client.newWebSocketBuilder()
                        .buildAsync(URI.create(socketUri.toString().replaceFirst("^http", "ws") + "?eds.source=forged" + i), new Listener(closed))
                        .get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            assertEquals(TRY_AGAIN_LATER, closes.get(8).get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            for (int i = 0; i < 8; i++) {
                assertTrue(!closes.get(i).isDone() || (closes.get(i).get() != TRY_AGAIN_LATER), "connection " + i + " keeps its place");
            }
        } finally {
            for (final WebSocket socket : opened) {
                socket.abort();
            }
        }
    }

    private record Listener(CompletableFuture<Integer> closed) implements WebSocket.Listener {

        @Override
        public CompletionStage<?> onClose(final WebSocket webSocket, final int statusCode, final String reason) {
            closed.complete(statusCode);
            return null;
        }

        @Override
        public void onError(final WebSocket webSocket, final Throwable error) {
            closed.completeExceptionally(error);
        }
    }
}
