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
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpMethod;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The content upload over HTTP (RUNTIME.md, "Upload"): Bearer
 * authentication, the HTTP status codes, the ETag header, and the stream
 * transaction in the Quarkus runtime.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsStreamingTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("stream member pjvgr.yxupm-37i23.8kq4h_9s");
    private static final String CONTENT = "/data/{dataId}/content";

    @Inject
    EntityManager entityManager;

    @BeforeEach
    void apiRoot() {
        // The REST API is below Constants.REST_API; Quarkus only knows the root
        // of the application.
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testUploadOverHttp() {
        final Target target = newTarget("stream-member");
        final String token = target.token();
        final String dataId = target.dataId();
        // Upload, more than three chunks, with a partial last chunk.
        final byte[] content = bytes(200_000);
        final Response uploaded = given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(content)
                .when().put(CONTENT, dataId);
        uploaded.then().statusCode(200).body("returnCode", equalTo(200)).body("dataId", equalTo(dataId)).header("ETag", notNullValue());
        final String etag = uploaded.getHeader("ETag");
        assertEquals(etag, '"' + uploaded.jsonPath().getString("etag").replace("\"", "") + '"');
        assertArrayEquals(content, fetch(dataId));

        // If-Match with the current ETag replaces; a stale one is refused.
        final byte[] second = bytes(1_000);
        final String newEtag = given().header("Authorization", "Bearer " + token).header("If-Match", etag)
                .contentType("application/octet-stream").body(second)
                .when().put(CONTENT, dataId)
                .then().statusCode(200).extract().header("ETag");
        assertNotEquals(etag, newEtag);
        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
                .contentType("application/octet-stream").body(bytes(10))
                .when().put(CONTENT, dataId)
                .then().statusCode(412).body("returnCode", equalTo(412));
        assertArrayEquals(second, fetch(dataId));

        // Errors with their HTTP status.
        given().contentType("application/octet-stream").body(bytes(10))
                .when().put(CONTENT, dataId)
                .then().statusCode(401).body("returnCode", equalTo(401));
        given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(bytes(10))
                .when().put(CONTENT, "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f")
                .then().statusCode(404);
    }

    @Test
    void testIfMatchWithAListOfETags() {
        final Target target = newTarget("etag-member");
        final String token = target.token();
        final String dataId = target.dataId();
        final String newEtag = given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(bytes(1_000))
                .when().put(CONTENT, dataId)
                .then().statusCode(200).extract().header("ETag");

        // A list of ETags in one header line, as RFC 9110 has it, replaces if one of them is the current one.
        final byte[] third = bytes(2_000);
        final String thirdEtag = given().header("Authorization", "Bearer " + token).header("If-Match", "\"stale\", " + newEtag)
                .contentType("application/octet-stream").body(third)
                .when().put(CONTENT, dataId)
                .then().statusCode(200).extract().header("ETag");
        assertArrayEquals(third, fetch("etag-member", dataId));
        given().header("Authorization", "Bearer " + token).header("If-Match", "\"stale\", " + newEtag)
                .contentType("application/octet-stream").body(bytes(10))
                .when().put(CONTENT, dataId)
                .then().statusCode(412);
        // Two header lines are not read as a list: only the first one counts (data.md says to send one line).
        given().header("Authorization", "Bearer " + token).header("If-Match", "\"stale\"").header("If-Match", thirdEtag)
                .contentType("application/octet-stream").body(bytes(10))
                .when().put(CONTENT, dataId)
                .then().statusCode(412);
        assertArrayEquals(third, fetch("etag-member", dataId));
        final byte[] fourth = bytes(3_000);
        given().header("Authorization", "Bearer " + token).header("If-Match", thirdEtag).header("If-Match", "\"stale\"")
                .contentType("application/octet-stream").body(fourth)
                .when().put(CONTENT, dataId)
                .then().statusCode(200);
        assertArrayEquals(fourth, fetch("etag-member", dataId));
    }

    /** The create-only upload over HTTP: the star stores the first content and refuses the second, other values are 406. */
    @Test
    void testCreateOnlyUploadOverHttp() throws IOException, InterruptedException {
        final Target target = newTarget("create-only-member");
        final String token = target.token();
        final String dataId = target.dataId();
        final byte[] first = bytes(5_000);
        given().header("Authorization", "Bearer " + token).header("If-None-Match", "\"x\"")
                .contentType("application/octet-stream").body(first)
                .when().put(CONTENT, dataId)
                .then().statusCode(406).body("returnCode", equalTo(406));
        given().header("Authorization", "Bearer " + token).header("If-None-Match", "*")
                .contentType("application/octet-stream").body(first)
                .when().put(CONTENT, dataId)
                .then().statusCode(200).header("ETag", notNullValue());
        assertArrayEquals(first, fetch("create-only-member", dataId));
        given().header("Authorization", "Bearer " + token).header("If-None-Match", "*")
                .contentType("application/octet-stream").body(bytes(100))
                .when().put(CONTENT, dataId)
                .then().statusCode(412).body("returnCode", equalTo(412)).header("ETag", nullValue());
        assertArrayEquals(first, fetch("create-only-member", dataId));
        // Without the header the second PUT replaces, as before.
        final byte[] second = bytes(700);
        given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(second)
                .when().put(CONTENT, dataId)
                .then().statusCode(200);
        assertArrayEquals(second, fetch("create-only-member", dataId));

        // Without a Content-Length: the star on existing content is 412 and the content stays; on none it is stored.
        final HttpResponse<String> refused = chunkedWith(token, dataId, bytes(150_000), "*");
        assertEquals(412, refused.statusCode(), refused.body());
        assertArrayEquals(second, fetch("create-only-member", dataId));
        final Target empty = newTarget("create-only-chunked");
        final byte[] piped = bytes(150_000);
        final HttpResponse<String> stored = chunkedWith(empty.token(), empty.dataId(), piped, "*");
        assertEquals(200, stored.statusCode(), stored.body());
        assertArrayEquals(piped, fetch("create-only-chunked", empty.dataId()));
    }

    /**
     * Two lines of one header on one PUT, which the documents say not to send: the first one is read, also
     * for a client which asks for HTTP/2 with an upgrade (the default of the JDK client). Pinned here, so a change of it is seen.
     * The file has content, so a read star of If-None-Match is 412 and any other value 406; for If-Match a read star replaces (200)
     * and a stale ETag is 412.
     */
    @Test
    void testTwoLinesOfOneHeader() throws IOException, InterruptedException {
        final Target target = newTarget("two-lines-member");
        given().header("Authorization", "Bearer " + target.token()).contentType("application/octet-stream").body(bytes(100))
                .when().put(CONTENT, target.dataId()).then().statusCode(200);
        final String star = "*";
        final String other = "\"x\"";
        for (final String version : new String[] { "HTTP_1_1", "HTTP_2" }) {
            assertEquals(412, twoLines(target, version, "If-None-Match", star, other).statusCode(), version);
            assertEquals(406, twoLines(target, version, "If-None-Match", other, star).statusCode(), version);
            assertEquals(200, twoLines(target, version, "If-Match", star, other).statusCode(), version);
            assertEquals(412, twoLines(target, version, "If-Match", other, star).statusCode(), version);
        }
    }

    private static HttpResponse<String> twoLines(final Target target, final String version, final String name, final String first, final String second)
            throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.valueOf(version)).build()) {
            return client.send(HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + RestAssured.port + "/" + RestAssured.basePath.replaceAll("^/", "") + "/data/" + target.dataId() + "/content"))
                            .header("Authorization", "Bearer " + target.token())
                            .header("Content-Type", "application/octet-stream")
                            .header(name, first).header(name, second)
                            .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes(100)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    private static HttpResponse<String> chunkedWith(final String token, final String dataId, final byte[] body, final String ifNoneMatch) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + RestAssured.port + "/" + RestAssured.basePath.replaceAll("^/", "") + "/data/" + dataId + "/content"))
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/octet-stream")
                            .header("If-None-Match", ifNoneMatch)
                            .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void testChunkedAndAbortedUploads() throws IOException, InterruptedException {
        final Target target = newTarget("chunk-member");
        final String token = target.token();
        final String dataId = target.dataId();
        final byte[] second = bytes(1_000);
        given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(second)
                .when().put(CONTENT, dataId)
                .then().statusCode(200);

        // A streamed body without Content-Length (chunked transfer), as from
        // a pipe: it is read to its end. The JDK client is used, as
        // RestAssured would set the length itself.
        final byte[] piped = bytes(150_000);
        final HttpResponse<String> chunked = HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + RestAssured.port + "/" + RestAssured.basePath.replaceAll("^/", "") + "/data/" + dataId + "/content"))
                        .header("Authorization", "Bearer " + token)
                        .header("Content-Type", "application/octet-stream")
                        .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(piped)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, chunked.statusCode(), chunked.body());
        assertTrue(chunked.headers().firstValue("ETag").isPresent(), "ETag");
        assertArrayEquals(piped, fetch("chunk-member", dataId));
        given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(second)
                .when().put(CONTENT, dataId)
                .then().statusCode(200);

        // An upload which the client aborts half way (it announces 300000
        // bytes, sends 100000 and fails): the transaction is rolled back,
        // and the previous content stays.
        try (SubmissionPublisher<ByteBuffer> publisher = new SubmissionPublisher<>()) {
            final var aborted = HttpClient.newHttpClient().sendAsync(HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + RestAssured.port + "/" + RestAssured.basePath.replaceAll("^/", "") + "/data/" + dataId + "/content"))
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/octet-stream")
                            .PUT(HttpRequest.BodyPublishers.fromPublisher(publisher, 300_000))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            for (int i = 0; i < 10; i++) {
                publisher.submit(ByteBuffer.wrap(bytes(10_000)));
            }
            publisher.closeExceptionally(new IOException("client aborted"));
            // Waits for the end of the request; that the client fails it is expected.
            aborted.exceptionally(error -> null).join();
        }
        assertArrayEquals(second, fetch("chunk-member", dataId));
        assertArrayEquals(second, fetch("chunk-member", dataId));
    }

    /**
     * Pins that an upload without a length (chunked) whose connection the client closes mid-body ends with no ERROR logged by the stone.
     * A control upload of the same kind, which the client ends, is accepted and stores its content, so the request does reach
     * the endpoint; the upload which is cut afterwards leaves that content as it was (it is rolled back).
     */
    @Test
    void testAnUploadWithoutALengthWhichTheClientCutsIsNoError() throws Exception {
        final Target target = newTarget("abort-member");
        final List<LogRecord> errors = new CopyOnWriteArrayList<>();
        final Handler handler = new Handler() {
            @Override
            public void publish(final LogRecord entry) {
                if ((entry.getLevel().intValue() >= Level.SEVERE.intValue()) && (entry.getLoggerName() != null)
                        && !entry.getLoggerName().startsWith("io.vertx.core.http.impl.HttpClient")) {
                    errors.add(entry);
                }
            }

            @Override
            public void flush() {
                // Nothing is held.
            }

            @Override
            public void close() {
                // Nothing is held.
            }
        };
        final Logger root = Logger.getLogger("");
        final Vertx vertx = Vertx.vertx();
        root.addHandler(handler);
        try {
            final io.vertx.core.http.HttpClient client = vertx.createHttpClient(new HttpClientOptions());
            // The control: the same request, ended by the client, is accepted and its body stored.
            final byte[] stored = bytes(20_000);
            final CompletableFuture<Integer> accepted = new CompletableFuture<>();
            client.request(HttpMethod.PUT, RestAssured.port, "localhost", Constants.REST_API + "/data/" + target.dataId() + "/content")
                    .onSuccess(request -> {
                        request.setChunked(true).putHeader("Authorization", "Bearer " + target.token())
                                .putHeader("Content-Type", "application/octet-stream");
                        request.response().onSuccess(response -> accepted.complete(response.statusCode()));
                        request.end(Buffer.buffer(stored));
                    })
                    .onFailure(accepted::completeExceptionally);
            assertEquals(200, accepted.get(30, TimeUnit.SECONDS));
            assertArrayEquals(stored, fetch("abort-member", target.dataId()));

            final CompletableFuture<Void> sent = new CompletableFuture<>();
            client.request(HttpMethod.PUT, RestAssured.port, "localhost", Constants.REST_API + "/data/" + target.dataId() + "/content")
                    .onSuccess(request -> {
                        request.setChunked(true).putHeader("Authorization", "Bearer " + target.token())
                                .putHeader("Content-Type", "application/octet-stream");
                        request.write(Buffer.buffer(new byte[100_000])).onComplete(_ -> {
                            request.connection().close();
                            sent.complete(null);
                        });
                    })
                    .onFailure(sent::completeExceptionally);
            sent.get(30, TimeUnit.SECONDS);
            // The stone takes its time to notice; nothing it logs at ERROR is waited for beyond a few seconds.
            final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while ((System.nanoTime() < end) && errors.isEmpty()) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
            }
            assertTrue(errors.isEmpty(), () -> errors.stream().map(e -> e.getLoggerName() + ": " + e.getMessage()).toList().toString());
            // Rolled back: the content of the control upload is still there.
            assertArrayEquals(stored, fetch("abort-member", target.dataId()));
        } finally {
            root.removeHandler(handler);
            vertx.close();
        }
    }

    /**
     * Through the real HTTP layer: the content of a chamber must begin with the header of the convention and have its
     * least length, with a Content-Length and without one (chunked); a refused upload answers 406 with the fixed text, leaves the
     * content it replaced, and a later upload of the same Member goes through.
     */
    @Test
    void testAChamberTakesOnlyContentWithTheHeaderOverHttp() throws IOException, InterruptedException {
        final String tooShort = "The content of a chamber must be encrypted by a client (E2E.md): it is shorter than the convention's shortest content, 70 bytes.";
        final String noHeader = "The content of a chamber must be encrypted by a client (E2E.md): it does not begin with the convention's header.";
        final String member = "sealed-member";
        final String circleId = prepareMemberAndChamber(member, member + " Chamber");
        final String token = login(member);
        final String dataId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s", "circleId": "%s", "dataName": "sealed"}
                        """.formatted(member, MEMBER_CREDENTIAL, circleId))
                .when().post("/data/addData")
                .then().statusCode(200).extract().path("dataId");
        final byte[] sealed = sealedLike(100_000, "EDSE");
        given().header("Authorization", "Bearer " + token).contentType("application/octet-stream").body(sealed)
                .when().put(CONTENT, dataId).then().statusCode(200);

        // With a Content-Length.
        refusedWith(token, dataId, sealedLike(69, "EDSE"), tooShort);
        refusedWith(token, dataId, sealedLike(70, "EDSX"), noHeader);
        refusedWith(token, dataId, sealedLike(300_000, "xEDS"), noHeader);
        assertArrayEquals(sealed, fetch(member, dataId));

        // Without one: the length is not known, the answer is the same text, whatever the body is (a long one stops at its start).
        for (final byte[] body : new byte[][] { sealedLike(69, "EDSE"), sealedLike(5_000, "EDSX"), sealedLike(3_000_000, "edse") }) {
            final HttpResponse<String> refused = chunked(token, dataId, body);
            assertEquals(406, refused.statusCode(), refused.body());
            final String expected = (body.length == 69) ? tooShort : noHeader;
            assertEquals(expected, JsonPath.from(refused.body()).getString("returnMessage"));
        }
        assertArrayEquals(sealed, fetch(member, dataId));
        final byte[] second = sealedLike(150_000, "EDSE");
        assertEquals(200, chunked(token, dataId, second).statusCode());
        assertArrayEquals(second, fetch(member, dataId));
        // The Member's places were given back: more uploads than its limit of one at a time go through.
        for (int i = 0; i < 8; i++) {
            given().header("Authorization", "Bearer " + token).contentType("application/octet-stream").body(sealedLike(70, "EDSE"))
                    .when().put(CONTENT, dataId).then().statusCode(200);
        }
    }

    private static void refusedWith(final String token, final String dataId, final byte[] body, final String text) {
        given().header("Authorization", "Bearer " + token).contentType("application/octet-stream").body(body)
                .when().put(CONTENT, dataId)
                .then().statusCode(406).body("returnCode", equalTo(406)).body("returnMessage", equalTo(text));
    }

    private static HttpResponse<String> chunked(final String token, final String dataId, final byte[] body) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + RestAssured.port + "/" + RestAssured.basePath.replaceAll("^/", "") + "/data/" + dataId + "/content"))
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/octet-stream")
                            .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    /** Bytes which begin with the given four, as the header of the convention does, then go on at random. */
    private static byte[] sealedLike(final int size, final String start) {
        final byte[] bytes = bytes(size);
        System.arraycopy(start.getBytes(StandardCharsets.US_ASCII), 0, bytes, 0, 4);
        return bytes;
    }

    private record Target(String token, String dataId) {
    }

    // A Member with a Circle and a Data object in it, which has no content yet.
    private static Target newTarget(final String member) {
        final String circleId = prepareMemberAndCircle(member, member + " Circle");
        final String token = login(member);
        final String dataId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s", "circleId": "%s", "dataName": "streamed"}
                        """.formatted(member, MEMBER_CREDENTIAL, circleId))
                .when().post("/data/addData")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("dataId");
        return new Target(token, dataId);
    }

    /** A Member, and a chamber which the Member makes: only a Member makes one, not the Stone Administrator. */
    private static String prepareMemberAndChamber(final String member, final String circle) {
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, member, MadeMembers.madeWith(MEMBER_CREDENTIAL)))
                .when().post("/members/createMember")
                .then().statusCode(200).body("returnCode", equalTo(200));
        MadeMembers.choose(member, MEMBER_CREDENTIAL);

        return given().header("Authorization", "Bearer " + login(member)).contentType(ContentType.JSON)
                .body("{\"circleName\": \"" + circle + "\", \"chamber\": true, \"circleKey\": \"{\\\"e2e\\\":1,\\\"version\\\":1}\"}")
                .when().post("/circles")
                .then().statusCode(200).extract().path("circleId");
    }

    private static String prepareMemberAndCircle(final String member, final String circle) {
        final String memberId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, member, MadeMembers.madeWith(MEMBER_CREDENTIAL)))
                .when().post("/members/createMember")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("memberId");
        MadeMembers.choose(member, MEMBER_CREDENTIAL);

        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "circleName": "%s", "memberId": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, circle, memberId))
                .when().post("/circles/createCircle")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("circleId");
    }

    @Test
    void testARefusedDownloadCommitsTheMarkOfTheShortHeader() {
        final Target target = newTarget("short-header-member");
        final String authorization = "Bearer " + target.token();
        final byte[] content = bytes(100);
        given().header("Authorization", authorization).contentType("application/octet-stream").body(content)
                .when().put(CONTENT, target.dataId()).then().statusCode(200);
        final long id = QuarkusTransaction.requiringNew().call(() -> {
            final long row = entityManager.createQuery("select d.id from DataEntity d where d.metadata.externalId = :object", Long.class)
                    .setParameter("object", target.dataId()).getSingleResult();
            final byte[] shortHeader = new byte[5];
            new DataDao(entityManager).withConnection(connection ->
                    EncryptedDataStore.write(connection, row, new ByteArrayInputStream(shortHeader), shortHeader.length, HashAlgorithm.SHA_512));
            return row;
        });
        try {
            given().header("Authorization", authorization).when().get(CONTENT, target.dataId())
                    .then().statusCode(ReturnCode.INTEGRITY_ERROR.getHttpCode()).body("returnCode", equalTo(ReturnCode.INTEGRITY_ERROR.getCode()));
            final Object status = QuarkusTransaction.requiringNew().call(() -> entityManager
                    .createNativeQuery("select sanity_status from eds_data where id = :id").setParameter("id", id).getSingleResult());
            assertEquals("FAILED", status);
        } finally {
            given().header("Authorization", authorization).contentType("application/octet-stream").body(content)
                    .when().put(CONTENT, target.dataId()).then().statusCode(200);
        }
    }

    @Test
    void testDownloadOverHttp() {
        final String circleId = prepareMemberAndCircle("download-member", "Download Circle");
        final String token = login("download-member");
        final String dataId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "download-member", "credential": "%s", "circleId": "%s", "dataName": "clip.mp4", "mediaType": "video/mp4"}
                        """.formatted(MEMBER_CREDENTIAL, circleId))
                .when().post("/data/addData")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("dataId");
        final byte[] content = bytes(200_000);
        final String etag = given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(content)
                .when().put(CONTENT, dataId)
                .then().statusCode(200).extract().header("ETag");

        // Full content, with the serving headers.
        final Response full = given().header("Authorization", "Bearer " + token).when().get(CONTENT, dataId);
        full.then().statusCode(200)
                .header("Content-Length", String.valueOf(content.length))
                .header("Content-Type", "video/mp4")
                .header("Accept-Ranges", "bytes")
                .header("ETag", etag)
                .header("Cache-Control", "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", org.hamcrest.Matchers.endsWith("sandbox"))
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .header("Referrer-Policy", "no-referrer");
        // The headers of the API are not added to those of the content: each is there once, as the endpoint set it.
        assertEquals(1, full.getHeaders().getList("Cache-Control").size());
        assertEquals(1, full.getHeaders().getList("Content-Security-Policy").size());
        assertEquals(1, full.getHeaders().getList("X-Content-Type-Options").size());
        assertTrue(full.getHeader("Content-Disposition").startsWith("inline;"));
        assertArrayEquals(content, full.asByteArray());

        // A range across two chunks, and the suffix range.
        final Response partial = given().header("Authorization", "Bearer " + token).header("Range", "bytes=65530-65545").when().get(CONTENT, dataId);
        partial.then().statusCode(206).header("Content-Range", "bytes 65530-65545/200000").header("Content-Length", "16");
        assertArrayEquals(Arrays.copyOfRange(content, 65530, 65546), partial.asByteArray());
        final Response suffix = given().header("Authorization", "Bearer " + token).header("Range", "bytes=-10").when().get(CONTENT, dataId);
        suffix.then().statusCode(206).header("Content-Range", "bytes 199990-199999/200000");
        assertArrayEquals(Arrays.copyOfRange(content, 199_990, 200_000), suffix.asByteArray());

        // If-Range with a stale ETag gives the full content.
        given().header("Authorization", "Bearer " + token).header("Range", "bytes=0-9").header("If-Range", "\"stale\"")
                .when().get(CONTENT, dataId).then().statusCode(200).header("Content-Length", "200000");

        // Unsatisfiable, HEAD, and errors.
        given().header("Authorization", "Bearer " + token).header("Range", "bytes=200000-")
                .when().get(CONTENT, dataId)
                .then().statusCode(416).header("Content-Range", "bytes */200000").body("returnCode", equalTo(416));
        given().header("Authorization", "Bearer " + token)
                .when().head(CONTENT, dataId)
                .then().statusCode(200).header("Content-Length", "200000").header("ETag", etag);
        given().when().get(CONTENT, dataId).then().statusCode(401);
        given().header("Authorization", "Bearer " + token).when().get(CONTENT, "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f").then().statusCode(404);
    }

    /** The place of a download goes to another request before its first byte is sent: the client is told that the stone is busy, and the same request is served later. */
    @Test
    void testADownloadWhichLosesItsPlaceBeforeItsFirstByteIsAnsweredAsBusy() {
        final String member = "revoked-member";
        final String circleId = prepareMemberAndCircle(member, "Revoked Circle");
        final String token = login(member);
        final String dataId = given().header("Authorization", "Bearer " + token).contentType(ContentType.JSON)
                .body("{\"circleId\": \"" + circleId + "\", \"dataName\": \"revoked\"}")
                .when().post("/data").then().statusCode(200).extract().path("dataId");
        final byte[] content = bytes(200_000);
        given().header("Authorization", "Bearer " + token).contentType("application/octet-stream").body(content)
                .when().put(CONTENT, dataId).then().statusCode(200);
        BodyTestSupport.waitFor(() -> StreamLimit.SHARED.running() == 0);
        final Object internalId = QuarkusTransaction.requiringNew().call(() -> entityManager
                .createNativeQuery("select id from eds_members where name = :name").setParameter("name", member).getSingleResult());

        given().header("Authorization", "Bearer " + token).header(RevokingResponseFilter.HEADER, internalId.toString())
                .when().get(CONTENT, dataId)
                .then().statusCode(503).contentType(ContentType.JSON)
                .body("returnCode", equalTo(503)).body("returnMessage", equalTo(StreamLimit.REVOKED));

        BodyTestSupport.waitFor(() -> StreamLimit.SHARED.running() == 0);
        assertArrayEquals(content, given().header("Authorization", "Bearer " + token).when().get(CONTENT, dataId)
                .then().statusCode(200).extract().asByteArray());
        PassphraseActs.deleteCircle(member, MEMBER_CREDENTIAL, circleId);
    }

    /**
     * The media support of the PWA (BEHAVIOUR.md, "Sessions and download
     * tokens"): a download token reads one content without the Authorization
     * header, with ranges, and a thumbnail is stored and found in the Metadata.
     */
    @Test
    void testDownloadTokenAndThumbnailOverHttp() {
        final String circleId = prepareMemberAndCircle("media-member", "Media Circle");
        final String session = login("media-member");
        final String dataId = given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON)
                .body("""
                        {"circleId": "%s", "dataName": "film.webm", "mediaType": "video/webm"}
                        """.formatted(circleId))
                .when().post("/data")
                .then().statusCode(200).extract().path("dataId");
        final byte[] content = bytes(100_000);
        given().header("Authorization", "Bearer " + session).contentType("application/octet-stream").body(content)
                .when().put(CONTENT, dataId).then().statusCode(200);

        final Response created = given().header("Authorization", "Bearer " + session).when().post("/data/{dataId}/token", dataId);
        created.then().statusCode(200).body("returnCode", equalTo(200)).body("expires", notNullValue());
        final String token = created.path("token");

        // The token in the query, as an <video src> would send it.
        final Response partial = given().queryParam("token", token).header("Range", "bytes=1000-1999").when().get(CONTENT, dataId);
        partial.then().statusCode(206).header("Content-Type", "video/webm").header("Content-Range", "bytes 1000-1999/100000");
        assertArrayEquals(Arrays.copyOfRange(content, 1000, 2000), partial.asByteArray());
        given().queryParam("token", token).when().head(CONTENT, dataId).then().statusCode(200).header("Content-Length", "100000");
        given().queryParam("token", "invalid").when().get(CONTENT, dataId).then().statusCode(401).body("returnCode", equalTo(401));
        given().when().post("/data/{dataId}/token", dataId).then().statusCode(401);

        // A thumbnail.
        final byte[] image = { (byte) 0x89, 'P', 'N', 'G', 1, 2, 3 };
        final String thumbnailId = given().header("Authorization", "Bearer " + session).contentType("image/png").body(image)
                .when().put("/data/{dataId}/thumbnail", dataId)
                .then().statusCode(200).body("returnCode", equalTo(200)).extract().path("dataId");
        given().header("Authorization", "Bearer " + session).when().get("/data/{dataId}", dataId)
                .then().statusCode(200).body("metadata[0].thumbnailId", equalTo(thumbnailId));
        final String thumbnailToken = given().header("Authorization", "Bearer " + session).when().post("/data/{dataId}/token", thumbnailId)
                .then().statusCode(200).extract().path("token");
        final Response thumbnail = given().queryParam("token", thumbnailToken).when().get(CONTENT, thumbnailId);
        thumbnail.then().statusCode(200).header("Content-Type", "image/png");
        assertArrayEquals(image, thumbnail.asByteArray());
        given().header("Authorization", "Bearer " + session).contentType("image/svg+xml").body("<svg/>")
                .when().put("/data/{dataId}/thumbnail", dataId)
                .then().statusCode(415);
    }

    /**
     * The thumbnail is stored, and read back, with the ids in upper case, as with the lower case ones.
     */
    @Test
    void testThumbnailRoutesTakeUpperCaseIds() {
        final String circleId = prepareMemberAndCircle("upper-member", "Upper Circle");
        final String session = login("upper-member");
        final String dataId = given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON)
                .body("""
                        {"circleId": "%s", "dataName": "picture.png", "mediaType": "image/png"}
                        """.formatted(circleId))
                .when().post("/data")
                .then().statusCode(200).extract().path("dataId");
        final byte[] image = { (byte) 0x89, 'P', 'N', 'G', 4, 5, 6 };
        final String thumbnailId = given().header("Authorization", "Bearer " + session).contentType("image/png").body(image)
                .when().put("/data/{dataId}/thumbnail", dataId.toUpperCase())
                .then().statusCode(200).body("returnCode", equalTo(200)).extract().path("dataId");
        final String token = given().header("Authorization", "Bearer " + session).when().post("/data/{dataId}/token", thumbnailId.toUpperCase())
                .then().statusCode(200).extract().path("token");
        final Response thumbnail = given().queryParam("token", token).when().get(CONTENT, thumbnailId.toUpperCase());
        thumbnail.then().statusCode(200).header("Content-Type", "image/png");
        assertArrayEquals(image, thumbnail.asByteArray());
    }

    /**
     * The sanity health group (RUNTIME.md, "Checking the content") is served on
     * the management port.
     */
    @Test
    void testSanityHealthGroup() throws IOException, InterruptedException {
        final int port = org.eclipse.microprofile.config.ConfigProvider.getConfig().getOptionalValue("quarkus.management.test-port", Integer.class).orElse(9001);
        final HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/q/health/group/sanity")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        assertTrue(response.body().contains("\"EDS sanity\""), response.body());
        assertTrue(response.body().contains("\"failedObjects\""), response.body());
    }

    /**
     * A copy and a move of content above the inline limit (10 MiB), which
     * read the source on a second connection of the pool while the copy is
     * written (RUNTIME.md, "Content in JSON"), with the JTA transactions of
     * Quarkus.
     */
    @Test
    void testLargeCopyAndMoveOverHttp() {
        final String memberId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "newAccountName": "copy-member", "newCredential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, MadeMembers.madeWith(MEMBER_CREDENTIAL)))
                .when().post("/members/createMember")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("memberId");
        MadeMembers.choose("copy-member", MEMBER_CREDENTIAL);
        final String firstCircle = createCircle(memberId, "Copy Circle");
        final String secondCircle = createCircle(memberId, "Copy Target");
        final String token = login("copy-member");
        final String dataId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "copy-member", "credential": "%s", "circleId": "%s", "dataName": "large"}
                        """.formatted(MEMBER_CREDENTIAL, firstCircle))
                .when().post("/data/addData")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("dataId");
        final byte[] content = bytes(11 * 1024 * 1024);
        given().header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream").body(content)
                .when().put(CONTENT, dataId)
                .then().statusCode(200);

        final String copyId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "copy-member", "credential": "%s", "dataId": "%s", "targetCircleId": "%s"}
                        """.formatted(MEMBER_CREDENTIAL, dataId, secondCircle))
                .when().post("/data/copyData")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("dataId");
        assertArrayEquals(content, given().header("Authorization", "Bearer " + token).when().get(CONTENT, copyId).then().statusCode(200).extract().asByteArray());

        final String movedId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "copy-member", "credential": "%s", "dataId": "%s", "targetCircleId": "%s", "dataName": "moved"}
                        """.formatted(MEMBER_CREDENTIAL, copyId, firstCircle))
                .when().post("/data/moveData")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("dataId");
        assertArrayEquals(content, given().header("Authorization", "Bearer " + token).when().get(CONTENT, movedId).then().statusCode(200).extract().asByteArray());
        given().header("Authorization", "Bearer " + token).when().get(CONTENT, copyId).then().statusCode(404);
    }

    private static String createCircle(final String memberId, final String name) {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "circleName": "%s", "memberId": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, name, memberId))
                .when().post("/circles/createCircle")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("circleId");
    }

    private static String login(final String member) {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s"}
                        """.formatted(member, MEMBER_CREDENTIAL))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");
    }

    private static byte[] fetch(final String dataId) {
        return fetch("stream-member", dataId);
    }

    private static byte[] fetch(final String member, final String dataId) {
        final String data = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s", "dataId": "%s"}
                        """.formatted(member, MEMBER_CREDENTIAL, dataId))
                .when().post("/data/fetchData")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("data");
        return Base64.getDecoder().decode(data);
    }

    // Seeded on purpose: the test data must be the same in every run.
    private static byte[] bytes(final int size) {
        final byte[] bytes = new byte[size];
        new SplittableRandom(size).nextBytes(bytes);
        return bytes;
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
