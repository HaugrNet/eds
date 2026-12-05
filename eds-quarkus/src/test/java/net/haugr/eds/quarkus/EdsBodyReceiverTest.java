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
import net.haugr.eds.core.model.Settings;
import org.junit.jupiter.api.Test;

/**
 * <p>The bodies of the API are received on the event loop, whole, before a
 * thread of the worker pool takes the request: a body which comes slowly
 * holds no thread, is ended once it falls behind the pace, and a source has
 * only so many under way. Before, 200 anonymous logins which sent a byte a
 * minute held every worker thread, and the API stopped answering.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsBodyReceiverTest {

    private static final String LOGIN = Constants.REST_API + "/members/login";
    private static final String JSON_TYPE = "application/json";
    private static final String NOBODY = "{\"accountName\":\"nobody\",\"credential\":\"AAAA\"}";
    private static final String VERSION = Constants.REST_API + "/version";
    private static final String MEMBERS = Constants.REST_API + "/members";
    private static final String ADD_DATA = Constants.REST_API + "/data/addData";
    private static final String THUMBNAIL = Constants.REST_API + Constants.REST_DATA_BASE + "/c1e7c6a0-0000-4000-8000-000000000001/thumbnail";
    private static final int SLOW_BODIES = BodyReceiver.PER_SOURCE + 8;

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
            // A source has only so many under way; the rest are told at once.
            waitFor(() -> answers.stream().filter(answer -> answer.getNow(0) == 503).count() == (SLOW_BODIES - BodyReceiver.PER_SOURCE));
            assertEquals(BodyReceiver.PER_SOURCE, receiver.gate().underWay("127.0.0.1"));

            // Meanwhile the stone answers, as the waiting bodies hold no thread.
            final long start = System.nanoTime();
            final HttpClientResponse version = client.request(HttpMethod.POST, root.getPort(), root.getHost(), VERSION)
                    .compose(HttpClientRequest::send)
                    .toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(200, version.statusCode());
            assertTrue((System.nanoTime() - start) < TimeUnit.SECONDS.toNanos(5));

            // After the grace the slow ones are ended, and give back what they held.
            waitFor(() -> answers.stream().filter(answer -> answer.getNow(0) == BodyReceiver.REQUEST_TIMEOUT).count() == BodyReceiver.PER_SOURCE);
            waitFor(() -> receiver.gate().underWay("127.0.0.1") == 0);
            waitFor(() -> receiver.gate().held() == 0);
        } finally {
            client.close();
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
        assertTrue(gate.take(BodyPool.PRE_AUTH, budget - gate.held(BodyPool.PRE_AUTH)));
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            final HttpClientResponse busy = client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                    .compose(request -> request.putHeader("Content-Type", JSON_TYPE)
                            .send(NOBODY))
                    .toCompletionStage().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(503, busy.statusCode());
        } finally {
            gate.give(BodyPool.PRE_AUTH, budget);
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
        // The flood of round 8 against addData: it fills the pool of the large bodies and, through the pool, only that.
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget(BodyPool.LARGE);
        assertTrue(gate.take(BodyPool.LARGE, budget - gate.held(BodyPool.LARGE)));
        try {
            assertEquals(200, statusOf(HttpMethod.POST, LOGIN, NOBODY));
            assertEquals(200, statusOf(HttpMethod.POST, VERSION, "{}"));
            assertNotEquals(503, statusOf(HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            assertNotEquals(503, statusOf(HttpMethod.PUT, THUMBNAIL, "x"));
            assertEquals(503, statusOf(HttpMethod.POST, ADD_DATA, NOBODY));
            assertEquals(budget, gate.held(BodyPool.LARGE), "The refused body took nothing which stays.");
            assertEquals(0, gate.held(BodyPool.JSON) + gate.held(BodyPool.PRE_AUTH));
        } finally {
            gate.give(BodyPool.LARGE, budget);
        }
        assertEquals(0, gate.held());
    }

    @Test
    void testAFullJsonPoolStopsNoLoginAndNoLargeBody() throws Exception {
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget(BodyPool.JSON);
        assertTrue(gate.take(BodyPool.JSON, budget - gate.held(BodyPool.JSON)));
        try {
            assertEquals(200, statusOf(HttpMethod.POST, LOGIN, NOBODY));
            assertEquals(200, statusOf(HttpMethod.POST, VERSION, "{}"));
            assertNotEquals(503, statusOf(HttpMethod.POST, ADD_DATA, NOBODY));
            assertEquals(503, statusOf(HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            assertEquals(503, statusOf(HttpMethod.PUT, THUMBNAIL, "x"), "A thumbnail takes from the pool of the JSON requests.");
            assertEquals(budget, gate.held(BodyPool.JSON));
        } finally {
            gate.give(BodyPool.JSON, budget);
        }
        assertEquals(0, gate.held());
    }

    @Test
    void testAFullPreAuthenticationPoolStopsNoOtherBody() throws Exception {
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget(BodyPool.PRE_AUTH);
        assertTrue(gate.take(BodyPool.PRE_AUTH, budget - gate.held(BodyPool.PRE_AUTH)));
        try {
            assertEquals(503, statusOf(HttpMethod.POST, LOGIN, NOBODY));
            assertNotEquals(503, statusOf(HttpMethod.POST, ADD_DATA, NOBODY));
            assertNotEquals(503, statusOf(HttpMethod.POST, MEMBERS + "/fetchMembers", NOBODY));
            assertEquals(budget, gate.held(BodyPool.PRE_AUTH));
        } finally {
            gate.give(BodyPool.PRE_AUTH, budget);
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

    private int statusOf(final HttpMethod method, final String path, final String body) throws Exception {
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            return client.request(method, root.getPort(), root.getHost(), path)
                    .compose(request -> request.putHeader("Content-Type", JSON_TYPE).putHeader("Authorization", "Bearer AAAA").send(body))
                    .toCompletionStage().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS).statusCode();
        } finally {
            client.close();
        }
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
