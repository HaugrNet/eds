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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static net.haugr.eds.quarkus.BodyTestSupport.WAIT_SECONDS;
import static net.haugr.eds.quarkus.BodyTestSupport.waitFor;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpClientRequest;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpVersion;
import io.vertx.core.http.PoolOptions;
import io.vertx.core.http.StreamResetException;
import jakarta.inject.Inject;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import org.junit.jupiter.api.Test;

/**
 * <p>The bodies of the API are received on the event loop, whole, before a
 * thread of the worker pool takes the request: a body which comes slowly
 * holds no thread, is ended once it falls behind the pace, and a source holds
 * only its share of the bytes. Before, 200 anonymous logins which sent a byte a
 * minute held every worker thread, and the API stopped answering.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsBodyReceiverTest {

    private static final String LOGIN = Constants.REST_API + "/members/login";
    private static final String JSON_TYPE = "application/json";
    private static final String BUSY_TEXT = "The stone cannot take this request body now: its memory for request bodies is in use, "
            + "or this source has used its share of it. Try again shortly.";
    private static final String NOBODY = "{\"accountName\":\"nobody\",\"credential\":\"AAAA\"}";
    private static final String VERSION = Constants.REST_API + "/version";
    private static final String MEMBERS = Constants.REST_API + "/members";
    private static final String ADD_DATA = Constants.REST_API + "/data/addData";
    private static final String THUMBNAIL = Constants.REST_API + Constants.REST_DATA_BASE + "/c1e7c6a0-0000-4000-8000-000000000001/thumbnail";
    // More than the 32 bodies of one source which the stone counted before.
    private static final int SLOW_BODIES = 40;
    private static final int MANY_SLOW_BODIES = 100;
    // A second loopback address: the stone keys a source by the address of the connection. On Linux all of 127.0.0.0/8 is
    // loopback; where the system does not let a socket bind to it, the tests which need a second source are skipped.
    private static final String OTHER_SOURCE = "127.0.0.2";

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    @Inject
    BodyReceiver receiver;

    @Test
    void testSlowBodiesHoldNoThreadAndAreEnded() throws Exception {
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1),
                new PoolOptions().setHttp1MaxSize(SLOW_BODIES + 2));
        try {
            // Each announces 5000 bytes, and sends one.
            final List<CompletableFuture<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < SLOW_BODIES; i++) {
                answers.add(slowLogin(client));
            }
            // A source has no count of bodies under way: all are held, none is told it is busy, each holds its one byte.
            waitFor(() -> receiver.gate().held(BodyPool.PRE_AUTH) == SLOW_BODIES);
            assertEquals(0, answers.stream().filter(answer -> answer.getNow(0) == 503).count());

            // Meanwhile the stone answers, as the waiting bodies hold no thread.
            final long start = System.nanoTime();
            final HttpClientResponse version = client.request(HttpMethod.POST, root.getPort(), root.getHost(), VERSION)
                    .compose(HttpClientRequest::send)
                    .toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(200, version.statusCode());
            assertTrue((System.nanoTime() - start) < TimeUnit.SECONDS.toNanos(5));

            // After the grace the slow ones are ended, and give back what they held.
            waitFor(() -> answers.stream().filter(answer -> answer.getNow(0) == BodyReceiver.REQUEST_TIMEOUT).count() == SLOW_BODIES);
            waitFor(() -> receiver.gate().held() == 0);
        } finally {
            client.close();
        }
    }

    @Test
    void testALateBodyIsRefusedWithTheCorsHeadersOfAnAllowedOrigin() throws Exception {
        final String allowed = "http://localhost:5173";
        Settings.getInstance().set(StandardSetting.CORS, allowed);
        receiver.caps(1, 1, 1);
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            final CompletableFuture<HttpClientResponse> answer = new CompletableFuture<>();
            client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                    .onSuccess(request -> {
                        request.putHeader("Content-Type", JSON_TYPE).putHeader("Content-Length", "5000").putHeader("Origin", allowed);
                        request.response().onSuccess(answer::complete).onFailure(answer::completeExceptionally);
                        request.write("{");
                    })
                    .onFailure(answer::completeExceptionally);
            final HttpClientResponse response = answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(BodyReceiver.REQUEST_TIMEOUT, response.statusCode());
            assertEquals(allowed, response.getHeader("Access-Control-Allow-Origin"));
            assertTrue(response.getHeader("Vary").contains("Origin"));
        } finally {
            receiver.caps(BodyReceiver.PRE_AUTH_SECONDS, BodyReceiver.JSON_SECONDS, BodyReceiver.LARGE_SECONDS);
            Settings.getInstance().set(StandardSetting.CORS, "");
            client.close();
        }
    }

    @Test
    void testManySlowOneByteLoginsDoNotRefuseTheLoginOfTheSameSource() throws Exception {
        // At 32 bodies of one source under way the stone answered every body of that source, an honest login
        // too, as busy; a one-byte body holds one byte, so it is the bytes which count.
        receiver.caps(4, 4, 4);
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1),
                new PoolOptions().setHttp1MaxSize(MANY_SLOW_BODIES + 2));
        try {
            final List<CompletableFuture<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < MANY_SLOW_BODIES; i++) {
                answers.add(slowLogin(client));
            }
            waitFor(() -> receiver.gate().held(BodyPool.PRE_AUTH) == MANY_SLOW_BODIES);
            assertNotEquals(503, statusOf(HttpMethod.POST, LOGIN, NOBODY), "A complete login of the same source is not refused.");
            waitFor(() -> answers.stream().filter(answer -> answer.getNow(0) == BodyReceiver.REQUEST_TIMEOUT).count() == MANY_SLOW_BODIES);
            waitFor(() -> receiver.gate().held() == 0);
        } finally {
            receiver.caps(BodyReceiver.PRE_AUTH_SECONDS, BodyReceiver.JSON_SECONDS, BodyReceiver.LARGE_SECONDS);
            client.close();
        }
    }

    @Test
    void testASourceWhichSendsItsWholeShareIsRefused() throws Exception {
        assumeASecondSource();
        // Accepted limit: behind a proxy which the stone does not trust a whole group is one source, and one
        // who really sends the share of the requests before the authentication (1 MiB at a heap of 256 MiB, which costs
        // him about 0.8 Mbit/s) keeps every login of the group answered as busy. SECURITY.md names it; this pins it.
        final BodyGate small = smallGate();
        final BodyGate before = receiver.gate();
        receiver.gate(small);
        receiver.caps(4, 4, 4);
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1),
                new PoolOptions().setHttp1MaxSize(64));
        final HttpClient other = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1).setLocalAddress(OTHER_SOURCE));
        try {
            final long share = small.budget(BodyPool.PRE_AUTH) / 4;
            final long one = BodyClass.PRE_AUTH.limit(Settings.getInstance()) - 1;
            final List<CompletableFuture<String>> held = fill(client, LOGIN, share, one);
            waitFor(() -> small.held(BodyPool.PRE_AUTH) == share);
            assertEquals(503, statusOf(client, HttpMethod.POST, LOGIN, NOBODY), "The source holds its share: its next login is busy.");
            assertNotEquals(503, statusOf(other, HttpMethod.POST, LOGIN, NOBODY), "Another source is not held up by it.");
            for (final CompletableFuture<String> answer : held) {
                assertTrue(answer.get(WAIT_SECONDS, TimeUnit.SECONDS).startsWith("408 "));
            }
            waitFor(() -> small.held() == 0);
            assertNotEquals(503, statusOf(client, HttpMethod.POST, LOGIN, NOBODY), "Once they ended, the login works again.");
        } finally {
            receiver.caps(BodyReceiver.PRE_AUTH_SECONDS, BodyReceiver.JSON_SECONDS, BodyReceiver.LARGE_SECONDS);
            receiver.gate(before);
            client.close();
            other.close();
        }
    }

    @Test
    void testAJsonFloodOfOneSourceKeepsNoOtherSourceOut() throws Exception {
        assumeASecondSource();
        final BodyGate small = smallGate();
        final BodyGate before = receiver.gate();
        receiver.gate(small);
        receiver.caps(4, 4, 4);
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1),
                new PoolOptions().setHttp1MaxSize(64));
        final HttpClient other = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1).setLocalAddress(OTHER_SOURCE));
        try {
            final long share = small.budget(BodyPool.JSON) / 4;
            final long one = BodyClass.JSON.limit(Settings.getInstance()) - 1;
            final List<CompletableFuture<String>> held = fill(client, MEMBERS + "/fetchMembers", share, one);
            waitFor(() -> small.held(BodyPool.JSON) == share);
            // At HEAD the whole JSON pool could be filled by one source (32 bodies of 1 MiB); now it keeps its share.
            assertEquals(503, statusOf(client, HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            assertNotEquals(503, statusOf(other, HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            for (final CompletableFuture<String> answer : held) {
                assertTrue(answer.get(WAIT_SECONDS, TimeUnit.SECONDS).startsWith("408 "));
            }
            waitFor(() -> small.held() == 0);
        } finally {
            receiver.caps(BodyReceiver.PRE_AUTH_SECONDS, BodyReceiver.JSON_SECONDS, BodyReceiver.LARGE_SECONDS);
            receiver.gate(before);
            client.close();
            other.close();
        }
    }

    @Test
    void testASourceHoldsTwoLargeBodiesAtASmallHeap() throws Exception {
        assumeASecondSource();
        // The floor of the share: at a heap of 256 MiB the pool of the large bodies is 44 MiB and a source may hold 32,
        // two bodies of the largest size, as it could before shares existed.
        final BodyGate small = smallGate();
        final BodyGate before = receiver.gate();
        receiver.gate(small);
        receiver.caps(4, 4, 60);
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        final HttpClient other = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1).setLocalAddress(OTHER_SOURCE));
        try {
            final long limit = BodyClass.LARGE.limit(Settings.getInstance());
            final List<CompletableFuture<String>> held = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                held.add(partialBody(client, ADD_DATA, limit, limit - 1));
            }
            waitFor(() -> small.held(BodyPool.LARGE) == 2 * (limit - 1));
            // What is left of the share is less than a kilobyte, so even a small third body of the large class is refused, as the
            // pool has room (12 MiB) it is the share which refuses it.
            assertTrue((small.share(BodyPool.LARGE) - small.heldBy("127.0.0.1")) < 1024, "The margin of the share");
            assertTrue(small.held(BodyPool.LARGE) < small.budget(BodyPool.LARGE) - 1024 * 1024, "The pool has room");
            assertEquals(503, statusOf(client, HttpMethod.POST, ADD_DATA, "x".repeat(1024)), "A third one is busy.");
            assertNotEquals(503, statusOf(other, HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY), "Small bodies of another source are not.");
            for (final CompletableFuture<String> answer : held) {
                assertTrue(answer.get(WAIT_SECONDS * 4, TimeUnit.SECONDS).startsWith("408 "));
            }
            waitFor(() -> small.held() == 0);
        } finally {
            receiver.caps(BodyReceiver.PRE_AUTH_SECONDS, BodyReceiver.JSON_SECONDS, BodyReceiver.LARGE_SECONDS);
            receiver.gate(before);
            client.close();
            other.close();
        }
    }

    @Test
    void testABodyWhichKeepsUpIsServed() throws Exception {
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            final String login = NOBODY;
            final CompletableFuture<Integer> answer = new CompletableFuture<>();
            client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                    .onSuccess(request -> {
                        request.putHeader("Content-Type", JSON_TYPE).putHeader("Content-Length", String.valueOf(login.length()));
                        request.response().onSuccess(response -> answer.complete(response.statusCode()));
                        request.write(login.substring(0, 10));
                        // The rest a second later, well within the grace.
                        vertx.setTimer(1000, _ -> request.end(login.substring(10)));
                    })
                    .onFailure(answer::completeExceptionally);
            assertEquals(200, answer.get(WAIT_SECONDS, TimeUnit.SECONDS));
        } finally {
            client.close();
        }
    }

    @Test
    void testTheBodiesHoldNoMoreThanTheBudgetOfTheirPool() throws Exception {
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget(BodyPool.PRE_AUTH);
        // As if the bodies of the requests before the authentication held all of it.
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.PRE_AUTH, budget - gate.held(BodyPool.PRE_AUTH)));
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            final HttpClientResponse busy = client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                    .compose(request -> request.putHeader("Content-Type", JSON_TYPE)
                            .send(NOBODY))
                    .toCompletionStage().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(503, busy.statusCode());
            assertTrue(bodyOf(client, HttpMethod.POST, LOGIN, NOBODY).contains("\"returnMessage\":\"" + BUSY_TEXT + "\""),
                    "The text says both causes: the memory in use, or the share of the source.");
        } finally {
            gate.give(null, BodyPool.PRE_AUTH, budget);
            client.close();
        }
        assertEquals(0, gate.held());
    }

    @Test
    void testAnHttp2BodyToAnEndpointWhichReadsNoneIsEndedAtTheLimit() throws Exception {
        // The review: POST /version with 1 GB in HTTP/2 without a length was received to its end.
        // The class of a version request is the smallest, 64 KiB.
        final long limit = BodyClass.PRE_AUTH.limit(Settings.getInstance());
        final String outcome = http2WithoutLength(VERSION, limit, 1024 * limit);
        assertTrue(outcome.startsWith("ended"), outcome);
        assertTrue(sentOf(outcome) < (16 * limit), outcome);
    }

    @Test
    void testAThumbnailHasTheLimitOfAThumbnail() throws Exception {
        final String thumbnail = Constants.REST_API + Constants.REST_DATA_BASE + '/' + UUID.randomUUID() + "/thumbnail";
        final String outcome = http2WithoutLength(thumbnail, Constants.MAX_THUMBNAIL_SIZE, 64L * Constants.MAX_THUMBNAIL_SIZE);
        assertTrue(outcome.startsWith("ended"), outcome);
        assertTrue(sentOf(outcome) < (8L * Constants.MAX_THUMBNAIL_SIZE), outcome);

        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            final HttpClientResponse tooLarge = client.request(HttpMethod.PUT, root.getPort(), root.getHost(), thumbnail)
                    .compose(request -> request.putHeader("Content-Type", "image/png").putHeader("Authorization", "Bearer AAAA")
                            .send(Buffer.buffer(new byte[Constants.MAX_THUMBNAIL_SIZE + 1])))
                    .toCompletionStage().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(413, tooLarge.statusCode());
        } finally {
            client.close();
        }
    }

    @Test
    void testAFullLargePoolStopsOnlyTheLargeBodies() throws Exception {
        // A flood against addData: it fills the pool of the large bodies and, through the pool, only that.
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget(BodyPool.LARGE);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.LARGE, budget - gate.held(BodyPool.LARGE)));
        try {
            assertEquals(200, statusOf(HttpMethod.POST, LOGIN, NOBODY));
            assertEquals(200, statusOf(HttpMethod.POST, VERSION, "{}"));
            assertNotEquals(503, statusOf(HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            assertNotEquals(503, statusOf(HttpMethod.PUT, THUMBNAIL, "x"));
            assertEquals(503, statusOf(HttpMethod.POST, ADD_DATA, NOBODY));
            assertEquals(budget, gate.held(BodyPool.LARGE), "The refused body took nothing which stays.");
            assertEquals(0, gate.held(BodyPool.JSON) + gate.held(BodyPool.PRE_AUTH));
        } finally {
            gate.give(null, BodyPool.LARGE, budget);
        }
        assertEquals(0, gate.held());
    }

    @Test
    void testAFullJsonPoolStopsNoLoginAndNoLargeBody() throws Exception {
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget(BodyPool.JSON);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.JSON, budget - gate.held(BodyPool.JSON)));
        try {
            assertEquals(200, statusOf(HttpMethod.POST, LOGIN, NOBODY));
            assertEquals(200, statusOf(HttpMethod.POST, VERSION, "{}"));
            assertNotEquals(503, statusOf(HttpMethod.POST, ADD_DATA, NOBODY));
            assertEquals(503, statusOf(HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            assertEquals(503, statusOf(HttpMethod.PUT, THUMBNAIL, "x"), "A thumbnail takes from the pool of the JSON requests.");
            assertEquals(budget, gate.held(BodyPool.JSON));
        } finally {
            gate.give(null, BodyPool.JSON, budget);
        }
        assertEquals(0, gate.held());
    }

    @Test
    void testAFullPreAuthenticationPoolStopsNoOtherBody() throws Exception {
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget(BodyPool.PRE_AUTH);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.PRE_AUTH, budget - gate.held(BodyPool.PRE_AUTH)));
        try {
            assertEquals(503, statusOf(HttpMethod.POST, LOGIN, NOBODY));
            assertNotEquals(503, statusOf(HttpMethod.POST, ADD_DATA, NOBODY));
            assertNotEquals(503, statusOf(HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            assertEquals(budget, gate.held(BodyPool.PRE_AUTH));
        } finally {
            gate.give(null, BodyPool.PRE_AUTH, budget);
        }
        assertEquals(0, gate.held());
    }

    @Test
    void testABodyIsEndedAtTheTimeOfItsPoolAndGivesBackExactlyWhatItHeld() throws Exception {
        // The times of the pools are made short (2, 3 and 4 seconds): each class sends a part at once and then
        // nothing, which the pace alone (10 seconds of grace, then 32 KiB a second) would allow for much longer.
        receiver.caps(2, 3, 4);
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            final long[] lengths = { 4000, 400_000, 2_000_000 };
            final String[] paths = { LOGIN, MEMBERS + "/fetchMembers", ADD_DATA };
            final long[] seconds = { 2, 3, 4 };
            final BodyPool[] pools = { BodyPool.PRE_AUTH, BodyPool.JSON, BodyPool.LARGE };
            for (int i = 0; i < paths.length; i++) {
                final long start = System.nanoTime();
                final CompletableFuture<String> answer = partialBody(client, paths[i], lengths[i], lengths[i] / 2);
                final BodyPool pool = pools[i];
                final long part = lengths[i] / 2;
                waitFor(() -> receiver.gate().held(pool) == part);
                final String outcome = answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertTrue(outcome.startsWith("408 "), pool + ": " + outcome);
                assertTrue(outcome.contains("did not arrive within " + seconds[i] + " seconds"), pool + ": " + outcome);
                assertTrue((System.nanoTime() - start) < TimeUnit.SECONDS.toNanos(seconds[i] + 5), "At its time, not at the pace.");
                waitFor(() -> receiver.gate().held() == 0);
                assertEquals(0, receiver.gate().held(pool));
            }
        } finally {
            receiver.caps(BodyReceiver.PRE_AUTH_SECONDS, BodyReceiver.JSON_SECONDS, BodyReceiver.LARGE_SECONDS);
            client.close();
        }
    }

    // A plain local socket on purpose: it only tests whether the system can bind the second loopback address.
    @SuppressWarnings("findsecbugs:UNENCRYPTED_SOCKET")
    private static void assumeASecondSource() {
        try (java.net.Socket probe = new java.net.Socket()) {
            probe.bind(new java.net.InetSocketAddress(OTHER_SOURCE, 0));
        } catch (final java.io.IOException e) {
            org.junit.jupiter.api.Assumptions.abort("No second loopback address (" + OTHER_SOURCE + "): " + e.getMessage());
        }
    }

    // A small heap, so that the shares are small too: 256 MiB, a pool of 4 MiB before the authentication, of 16 MiB for
    // JSON and of 44 MiB for the large bodies.
    private BodyGate smallGate() {
        return BodyGate.forHeap(256L * 1024 * 1024, BodyClass.LARGE.limit(Settings.getInstance()));
    }

    // Slow bodies which together hold exactly the bytes: each announces one more byte than it sends, so none is complete.
    private List<CompletableFuture<String>> fill(final HttpClient client, final String path, final long bytes, final long one) {
        final List<CompletableFuture<String>> bodies = new ArrayList<>();
        long left = bytes;
        while (left > 0) {
            final long part = Math.min(left, one);
            bodies.add(partialBody(client, path, one + 1, part));
            left -= part;
        }
        return bodies;
    }

    private int statusOf(final HttpMethod method, final String path, final String body) throws Exception {
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            return statusOf(client, method, path, body);
        } finally {
            client.close();
        }
    }

    private int statusOf(final HttpClient client, final HttpMethod method, final String path, final String body) throws Exception {
        return client.request(method, root.getPort(), root.getHost(), path)
                .compose(request -> request.putHeader("Content-Type", JSON_TYPE).putHeader("Authorization", "Bearer AAAA").send(body))
                .toCompletionStage().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS).statusCode();
    }

    private String bodyOf(final HttpClient client, final HttpMethod method, final String path, final String body) throws Exception {
        return client.request(method, root.getPort(), root.getHost(), path)
                .compose(request -> request.putHeader("Content-Type", JSON_TYPE).putHeader("Authorization", "Bearer AAAA").send(body))
                .compose(HttpClientResponse::body)
                .toCompletionStage().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS).toString();
    }

    // Announces the length, sends the part at once, then nothing; completes with the status and the text of the answer.
    private CompletableFuture<String> partialBody(final HttpClient client, final String path, final long length, final long part) {
        final CompletableFuture<String> answer = new CompletableFuture<>();
        client.request(HttpMethod.POST, root.getPort(), root.getHost(), path)
                .onSuccess(request -> {
                    request.putHeader("Content-Type", JSON_TYPE).putHeader("Content-Length", String.valueOf(length));
                    request.response().onSuccess(response -> response.body()
                            .onSuccess(text -> answer.complete(response.statusCode() + " " + text))
                            .onFailure(answer::completeExceptionally));
                    request.exceptionHandler(answer::completeExceptionally);
                    request.write(Buffer.buffer(new byte[(int) part]));
                })
                .onFailure(answer::completeExceptionally);
        return answer;
    }

    private CompletableFuture<Integer> slowLogin(final HttpClient client) {
        final CompletableFuture<Integer> answer = new CompletableFuture<>();
        client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                .onSuccess(request -> {
                    request.putHeader("Content-Type", JSON_TYPE).putHeader("Content-Length", "5000");
                    request.response().onSuccess(response -> answer.complete(response.statusCode()));
                    request.exceptionHandler(answer::completeExceptionally);
                    request.write("{");
                })
                .onFailure(answer::completeExceptionally);
        return answer;
    }

    /**
     * Sends up to the given bytes in HTTP/2 without a length; tells how it
     * ended ("ended" by the stone, or "all sent") and how much was sent.
     */
    private String http2WithoutLength(final String path, final long limit, final long bytes) throws Exception {
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions()
                .setProtocolVersion(HttpVersion.HTTP_2).setHttp2ClearTextUpgrade(false));
        try {
            final Buffer chunk = Buffer.buffer(new byte[(int) Math.min(64 * 1024, limit / 4)]);
            final CompletableFuture<String> outcome = new CompletableFuture<>();
            final AtomicLong sent = new AtomicLong();
            client.request(path.endsWith("thumbnail") ? HttpMethod.PUT : HttpMethod.POST, root.getPort(), root.getHost(), path)
                    .onSuccess(request -> {
                        request.exceptionHandler(e -> outcome.complete((e instanceof StreamResetException) ? "ended by reset " + sent.get() : e.toString()));
                        request.response().onSuccess(response -> outcome.complete("ended with " + response.statusCode() + ' ' + sent.get()));
                        // In HTTP/2, "chunked" is a body without a length.
                        request.setChunked(true).putHeader("Content-Type", "image/png");
                        writeAll(request, chunk, bytes / chunk.length(), outcome, sent);
                    })
                    .onFailure(outcome::completeExceptionally);
            return outcome.get(WAIT_SECONDS * 4, TimeUnit.SECONDS);
        } finally {
            client.close();
        }
    }

    private static long sentOf(final String outcome) {
        return Long.parseLong(outcome.substring(outcome.lastIndexOf(' ') + 1));
    }

    private static void writeAll(final HttpClientRequest request, final Buffer chunk, final long left, final CompletableFuture<String> outcome,
                                 final AtomicLong sent) {
        if (outcome.isDone()) {
            return;
        }
        final Future<Void> written = (left == 0) ? request.end() : request.write(chunk);
        written.onComplete(result -> {
            if (left == 0) {
                outcome.complete("all sent " + sent.get());
            } else if (result.succeeded()) {
                sent.addAndGet(chunk.length());
                writeAll(request, chunk, left - 1, outcome, sent);
            } else {
                outcome.complete((result.cause() instanceof StreamResetException) ? "ended by reset " + sent.get() : result.cause().toString());
            }
        });
    }
}
