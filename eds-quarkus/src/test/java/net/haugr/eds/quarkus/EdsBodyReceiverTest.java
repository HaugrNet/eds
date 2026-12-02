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
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import net.haugr.eds.api.common.Constants;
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
    private static final String VERSION = Constants.REST_API + "/version";
    private static final int SLOW_BODIES = BodyReceiver.PER_SOURCE + 8;
    private static final long WAIT_SECONDS = BodyReceiver.GRACE_SECONDS + 20;

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    @Inject
    BodyReceiver receiver;

    @Inject
    BodyLimit bodyLimit;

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
            final String login = "{\"accountName\":\"nobody\",\"credential\":\"AAAA\"}";
            final CompletableFuture<Integer> answer = new CompletableFuture<>();
            client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                    .onSuccess(request -> {
                        request.putHeader("Content-Type", "application/json").putHeader("Content-Length", String.valueOf(login.length()));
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
    void testTheBodiesHoldNoMoreThanTheBudget() throws Exception {
        final BodyGate gate = receiver.gate();
        final long budget = gate.budget();
        // As if the bodies under way held all of it.
        assertTrue(gate.take(budget - gate.held()));
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_1_1));
        try {
            final HttpClientResponse busy = client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                    .compose(request -> request.putHeader("Content-Type", "application/json")
                            .send("{\"accountName\":\"nobody\",\"credential\":\"AAAA\"}"))
                    .toCompletionStage().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(503, busy.statusCode());
        } finally {
            gate.give(budget);
            client.close();
        }
        assertEquals(0, gate.held());
    }

    @Test
    void testAnHttp2BodyToAnEndpointWhichReadsNoneIsEndedAtTheLimit() throws Exception {
        // The review: POST /version with 1 GB in HTTP/2 without a length was received to its end.
        final String outcome = http2WithoutLength(VERSION, bodyLimit.limit(), 8 * bodyLimit.limit());
        assertTrue(outcome.startsWith("ended"), outcome);
        assertTrue(sentOf(outcome) < (2 * bodyLimit.limit()), outcome);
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

    private CompletableFuture<Integer> slowLogin(final HttpClient client) {
        final CompletableFuture<Integer> answer = new CompletableFuture<>();
        client.request(HttpMethod.POST, root.getPort(), root.getHost(), LOGIN)
                .onSuccess(request -> {
                    request.putHeader("Content-Type", "application/json").putHeader("Content-Length", "5000");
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

    private static void waitFor(final BooleanSupplier condition) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean() && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        assertTrue(condition.getAsBoolean(), "Not reached within " + WAIT_SECONDS + " seconds.");
    }
}
