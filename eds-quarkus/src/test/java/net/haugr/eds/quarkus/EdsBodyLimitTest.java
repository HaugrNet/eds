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
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpClientRequest;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpVersion;
import io.vertx.core.http.StreamResetException;
import jakarta.inject.Inject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.services.BodyCounter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Every request but the uploads of content has a body limit which follows
 * the inline content, checked before the body is read, or, for a
 * body without a length, while it is read.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsBodyLimitTest {

    private static final int READ_TIMEOUT_MILLIS = 10_000;

    @TestHTTPResource("/")
    URL root;

    @Inject
    BodyLimit bodyLimit;

    @Inject
    Vertx vertx;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @Test
    void testALargeBodyIsRefusedBeforeItIsRead() throws IOException {
        // Before, the stone waited for, and parsed, up to 1100 MB; four such
        // requests at once took a heap of 512 MB down. The body is never sent
        // here, so only an answer to the headers passes.
        final String answer = headersOnly("POST", Constants.REST_API + "/members/login",
                "Content-Type: application/json\r\nContent-Length: 314572800\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 413"), answer);
        assertTrue(answer.contains("\"returnCode\":" + ReturnCode.CONTENT_TOO_LARGE.getCode()), answer);
        // The refusal is the HTTP layer's, and has the headers of every answer of the API all the same.
        final String lower = answer.toLowerCase(Locale.ROOT);
        assertTrue(lower.contains("\ncache-control: no-store\n"), answer);
        assertTrue(lower.contains("\nx-content-type-options: nosniff\n"), answer);
    }

    @Test
    void testADotSegmentDoesNotMakeAnUpload() throws IOException {
        // The review: the raw path looked like an upload, while the request
        // was routed by the normalized one, to PUT /data/{dataId} with JSON.
        for (final String id : new String[] { ".", "%2e", "%2E" }) {
            final String answer = headersOnly("PUT", Constants.REST_API + Constants.REST_DATA_BASE + '/' + id + "/content",
                    "Content-Type: application/json\r\nContent-Length: 314572800\r\n");
            assertTrue(answer.startsWith("HTTP/1.1 413"), id + ": " + answer);
        }
    }

    @Test
    void testHttp2BodiesAreLimitedByTheirLength() throws Exception {
        // The review: the limit must hold in HTTP/2 as well. A length over it
        // is refused; a request without a body, which in HTTP/2 comes without
        // a length, passes (a body without a length is counted).
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions()
                .setProtocolVersion(HttpVersion.HTTP_2).setHttp2ClearTextUpgrade(false));
        try {
            final HttpClientResponse tooLarge = client.request(HttpMethod.POST, root.getPort(), root.getHost(), Constants.REST_API + "/members/login")
                    .compose(request -> {
                        request.putHeader("Content-Type", "application/json");
                        request.putHeader("Content-Length", String.valueOf(bodyLimit.limit() + 1));
                        return request.sendHead().compose(sent -> request.response());
                    }).toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(HttpVersion.HTTP_2, tooLarge.version());
            assertEquals(413, tooLarge.statusCode());

            final HttpClientResponse withLength = client.request(HttpMethod.POST, root.getPort(), root.getHost(), Constants.REST_API + "/members/login")
                    .compose(request -> request.putHeader("Content-Type", "application/json")
                            .send("{\"accountName\":\"nobody\",\"credential\":\"AAAA\"}"))
                    .toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(200, withLength.statusCode());

            final HttpClientResponse withoutBody = client.request(HttpMethod.POST, root.getPort(), root.getHost(), Constants.REST_API + "/members/login")
                    .compose(HttpClientRequest::send)
                    .toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertNotEquals(411, withoutBody.statusCode());
            assertNotEquals(413, withoutBody.statusCode());
        } finally {
            client.close();
        }
    }

    @Test
    void testAnHttp2BodyWithoutALengthIsCountedAndItsStreamEndedAtTheLimit() throws Exception {
        // In HTTP/2 a body needs no length; it is counted while it is read,
        // and once the count passes the limit the stream is ended: before, the
        // stone answered 413 only after it had taken in the rest, 1 GiB in the review.
        final HttpClient client = vertx.createHttpClient(new HttpClientOptions()
                .setProtocolVersion(HttpVersion.HTTP_2).setHttp2ClearTextUpgrade(false));
        try {
            final Buffer chunk = Buffer.buffer("A".repeat(64 * 1024));
            final long chunks = 8 * (bodyLimit.limit() / chunk.length());
            final CompletableFuture<String> outcome = new CompletableFuture<>();
            final AtomicLong sent = new AtomicLong();
            client.request(HttpMethod.POST, root.getPort(), root.getHost(), Constants.REST_API + "/members/login")
                    .onSuccess(request -> {
                        request.exceptionHandler(e -> outcome.complete(e instanceof StreamResetException ? "reset" : e.toString()));
                        request.response().onSuccess(response -> outcome.complete("answered " + response.statusCode()));
                        // In HTTP/2, "chunked" is a body without a length.
                        request.setChunked(true).putHeader("Content-Type", "application/json");
                        request.write("{\"accountName\":\"nobody\",\"credential\":\"");
                        writeAll(request, chunk, chunks, outcome, sent);
                    })
                    .onFailure(outcome::completeExceptionally);
            // The stone answers 413 and resets the stream; which the client sees first depends on the timing.
            final String ended = outcome.get(120, TimeUnit.SECONDS);
            assertTrue("reset".equals(ended) || "answered 413".equals(ended), ended);
            // Not much more than the limit was sent (flow control holds the client back).
            assertTrue(sent.get() < 2 * bodyLimit.limit(), "Sent: " + sent.get());
        } finally {
            client.close();
        }
    }

    private static void writeAll(final HttpClientRequest request, final Buffer chunk, final long left, final CompletableFuture<String> outcome,
                                 final AtomicLong sent) {
        if (outcome.isDone()) {
            return;
        }
        if (left == 0) {
            request.end("\"}").onComplete(_ -> outcome.complete("all of it was sent"));
        } else {
            request.write(chunk).onComplete(written -> {
                if (written.succeeded()) {
                    sent.addAndGet(chunk.length());
                    writeAll(request, chunk, left - 1, outcome, sent);
                } else {
                    outcome.complete(written.cause() instanceof StreamResetException ? "reset" : written.cause().toString());
                }
            });
        }
    }

    @Test
    void testABodyWithoutALengthIsRefused() throws IOException {
        final String answer = headersOnly("POST", Constants.REST_API + "/trustees/setSecrets",
                "Content-Type: application/json\r\nTransfer-Encoding: chunked\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 411"), answer);
    }

    @Test
    void testABodyOfTheLimitIsServed() throws IOException {
        final long limit = bodyLimit.limit();
        assertEquals(BodyCounter.MIN_LIMIT, limit);

        // The largest inline content, in Base64, fits: it is read and answered by
        // the endpoint, not refused for its size. A login with it is answered as an
        // invalid request, as no credential is that long (and the small one is not).
        final int small = given().contentType(ContentType.JSON).body(loginOfLength(200))
                .when().post("/members/login")
                .then().statusCode(200)
                .extract().path("returnCode");
        assertNotEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), small);
        given().contentType(ContentType.JSON).body(loginOfLength(limit))
                .when().post("/members/login")
                .then().statusCode(200)
                .body("returnCode", equalTo(ReturnCode.VERIFICATION_WARNING.getCode()));
        // One byte more is answered from the headers, and the connection closed.
        final String answer = headersOnly("POST", Constants.REST_API + "/members/login",
                "Content-Type: application/json\r\nContent-Length: " + (limit + 1) + "\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 413"), answer);
    }

    @Test
    void testAnUploadOfContentKeepsItsOwnLimit() {
        final byte[] content = new byte[(int) BodyCounter.MIN_LIMIT + 1];
        final int status = given().contentType(ContentType.BINARY)
                .header("Authorization", "Bearer " + UUID.randomUUID())
                .body(content)
                .when().put("/data/" + UUID.randomUUID() + "/content")
                .then().extract().statusCode();
        assertNotEquals(413, status);
        assertNotEquals(411, status);
    }

    @Test
    void testTheLimitFollowsTheInlineContent() {
        final Settings settings = Settings.getInstance();
        final String inline = settings.get(StandardSetting.DATA_MAX_INLINE_SIZE.getKey());
        try {
            settings.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), String.valueOf(30L * 1024 * 1024));
            assertEquals(40L * 1024 * 1024 + BodyCounter.ROOM, bodyLimit.limit());
        } finally {
            settings.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), inline);
        }
    }

    @Test
    void testOnlyTheUploadOfContentIsExempt() {
        final String data = Constants.REST_API + Constants.REST_DATA_BASE + "/" + UUID.randomUUID();
        assertTrue(BodyLimit.isUpload(HttpMethod.PUT, data + "/content"));
        // A thumbnail is received as any other body, with the limit of a thumbnail.
        assertFalse(BodyLimit.isUpload(HttpMethod.PUT, data + "/thumbnail"));
        assertTrue(BodyLimit.isThumbnail(HttpMethod.PUT, data + "/thumbnail"));
        assertFalse(BodyLimit.isThumbnail(HttpMethod.POST, data + "/thumbnail"));
        assertFalse(BodyLimit.isThumbnail(HttpMethod.PUT, null));
        assertFalse(BodyLimit.isUpload(HttpMethod.POST, data + "/content"));
        assertFalse(BodyLimit.isUpload(HttpMethod.PUT, data + "/content/more"));
        assertFalse(BodyLimit.isUpload(HttpMethod.PUT, Constants.REST_API + "/members/content"));
        assertFalse(BodyLimit.isUpload(HttpMethod.PUT, null));

        assertFalse(BodyLimit.tooLarge(" 16 ", 16));
        assertTrue(BodyLimit.tooLarge("17", 16));
        assertTrue(BodyLimit.tooLarge("-1", 16));
        assertTrue(BodyLimit.tooLarge("9999999999999999999999", 16));
    }

    /**
     * A login whose body has exactly the given length.
     */
    private static String loginOfLength(final long length) {
        final String start = "{\"accountName\":\"nobody\",\"credential\":\"";
        final String end = "\"}";
        // Base64 comes in groups of 4; blanks after the JSON make up the rest.
        final int base64 = (int) ((length - start.length() - end.length()) / 4 * 4);
        final String json = start + "A".repeat(base64) + end;
        return json + " ".repeat((int) (length - json.length()));
    }

    /**
     * Sends only the headers of a request, and reads the answer's status line
     * and body; fails if no answer comes within the read timeout.
     */
    // The test stone answers plain HTTP on the loopback; a client which can
    // send headers without the body it announces needs a socket of its own.
    @SuppressWarnings("findsecbugs:UNENCRYPTED_SOCKET")
    private String headersOnly(final String method, final String path, final String headers) throws IOException {
        try (Socket socket = new Socket(root.getHost(), root.getPort());
             OutputStream out = socket.getOutputStream();
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            socket.setSoTimeout(READ_TIMEOUT_MILLIS);
            out.write((method + ' ' + path + " HTTP/1.1\r\nHost: " + root.getHost() + "\r\n" + headers + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            final StringBuilder answer = new StringBuilder();
            int length = 0;
            for (String line = in.readLine(); (line != null) && !line.isEmpty(); line = in.readLine()) {
                answer.append(line).append('\n');
                if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                    length = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                }
            }
            final char[] body = new char[length];
            int read = 0;
            while (read < length) {
                final int count = in.read(body, read, length - read);
                assertTrue(count > 0, "The answer ended early: " + answer);
                read += count;
            }
            return answer.append('\n').append(body).toString();
        }
    }
}
