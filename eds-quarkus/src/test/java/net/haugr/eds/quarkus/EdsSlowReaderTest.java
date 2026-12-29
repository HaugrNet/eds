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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.Vertx;
import jakarta.inject.Inject;
import java.net.URL;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.status.StatusCollector;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>Clients which don't read their downloads: a Member opens many
 * downloads and reads nothing, so each holds its response, a worker thread
 * and, in the stream's transaction, a connection of the database. The rest of
 * the stone, which needs a connection for a login or any other request, must
 * not notice.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(EdsSlowReaderTest.Metered.class)
final class EdsSlowReaderTest {

    /** The pool of the database counts its connections, which the test reads: how many were in use at most. */
    public static final class Metered implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.datasource.h2.metrics.enabled", "true");
        }
    }

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("slow reader member lkjhg.qwert-82i23.8kq4h_9s");
    private static final String OTHER_CREDENTIAL = encode("another member of the stone mnbvc.asdfg-31u92.7jp3g_8r");
    private static final String CONTENT = "/data/{dataId}/content";
    private static final String STILL_TAKEN = "A place of this test is still taken: ";
    private static final int OK = 200;
    private static final int BUSY = 503;
    // More than any pool of the database, and a content too large for the buffers of the sockets.
    private static final int SLOW_READERS = 100;
    private static final int CONTENT_SIZE = 24_000_000;

    private static String dataId = null;

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    @Inject
    @io.quarkus.agroal.DataSource("h2")
    AgroalDataSource pool;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final List<Download> downloads = new ArrayList<>();

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
        // A place left by another test of the JVM must not reach the first count of this one.
        assertTrue(noPlacesTaken(), "A place of an earlier test is still taken: " + StreamLimit.SHARED.running());
    }

    @AfterEach
    void endDownloadsAndRestoreSettings() {
        // Cancelled, so the connections of the clients which don't read are closed.
        downloads.forEach(Download::cancel);
        downloads.clear();
        client.shutdownNow();
        try {
            settings(Map.of("eds.stream.max.downloads", "16", "eds.stream.max.downloads.per.member", "6", "eds.stream.write.timeout.seconds", "60"));
        } catch (RuntimeException | AssertionError e) {
            // The wait still runs, and a place which is left is added to the failure, not put in its place.
            if (!noPlacesTaken()) {
                e.addSuppressed(new AssertionError(STILL_TAKEN + StreamLimit.SHARED.running()));
            }
            throw e;
        }
        // The stone gives a place back only when it has noticed the closed connection; the next test counts places.
        assertTrue(noPlacesTaken(), STILL_TAKEN + StreamLimit.SHARED.running());
    }

    @Test
    void testSlowReadersDoNotStarveTheStone() throws ExecutionException, TimeoutException, InterruptedException {
        final String session = fixture();
        pool.getMetrics().reset();

        for (int i = 0; i < SLOW_READERS; i++) {
            slowDownload(session);
        }
        // Each is answered (with its headers, or as busy), and those which got a place are streaming.
        answers();
        assertTrue(await(() -> StreamLimit.SHARED.running() > 0, 30), "No download is streaming.");

        // Whatever the stone does with the downloads, the others are served: each request is answered (the 200 of each is
        // asserted) while the downloads are still not read. A starved request would wait for a connection of the database
        // until the acquisition timeout, and be answered as busy or late. No clock is read, as a loaded machine is slow all the same
        // (TEST-2): the pool of the database counts instead, and it must never have been used up while the downloads streamed.
        given().contentType(ContentType.JSON).body("{}").when().post("/version").then().statusCode(200);
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "slow-other", "credential": "%s"}
                        """.formatted(OTHER_CREDENTIAL))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200));
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "slow-other", "credential": "%s"}
                        """.formatted(OTHER_CREDENTIAL))
                .when().post("/circles/fetchCircles")
                .then().statusCode(200).body("returnCode", equalTo(200));
        assertTrue(StreamLimit.SHARED.running() > 0, "The downloads ended before the requests were answered.");
        final long poolSize = pool.getConfiguration().connectionPoolConfiguration().maxSize();
        assertTrue(pool.getMetrics().maxUsedCount() < poolSize,
                "The downloads used up the " + poolSize + " connections of the database: " + pool.getMetrics().maxUsedCount());
        assertEquals(0, pool.getMetrics().awaitingCount(), "A request waits for a connection of the database.");
    }

    @Test
    void testADownloadIsCountedWhenItHasEnded() throws ExecutionException, TimeoutException, InterruptedException {
        final String session = fixture();
        final long before = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getSequence();

        slowDownload(session);
        assertEquals(Map.of(OK, 1), answers());
        assertEquals(1, StreamLimit.SHARED.running());
        assertEquals(List.of(0L, 0L), List.of(countedSince(before, "requests"), countedSince(before, "accounts")));

        // Its client leaves: it is counted, once, with the bytes its headers told, and its account with it.
        downloads.forEach(Download::cancel);
        assertTrue(noPlacesTaken(), STILL_TAKEN + StreamLimit.SHARED.running());
        assertTrue(await(() -> countedSince(before, "requests") > 0, 30), "The download was not counted.");
        assertEquals(List.of(1L, 1L), List.of(countedSince(before, "requests"), countedSince(before, "accounts")));
        assertEquals(CONTENT_SIZE, countedSince(before, "bytesOut"));

        // And one which is read to its end.
        given().header("Authorization", "Bearer " + session).when().get(CONTENT, dataId).then().statusCode(200);
        assertTrue(await(() -> countedSince(before, "requests") > 1, 30), "The second download was not counted.");
        assertEquals(2, countedSince(before, "requests"));
        assertEquals(0, countedSince(before, "failed"));
    }

    /** What the samples after the given one add up to: the scheduler of the stone takes samples too. */
    private static long countedSince(final long sequence, final String name) {
        StatusCollector.getInstance().sampleLoad(System.nanoTime());

        return StatusCollector.getInstance().load(sequence).getSamples().stream().mapToLong(sample -> Math.round(sample.getValues().get(name))).sum();
    }

    @Test
    void testAMemberHasOnlySomeDownloadsAtOnce() throws ExecutionException, TimeoutException, InterruptedException {
        final String session = fixture();

        for (int i = 0; i < 10; i++) {
            slowDownload(session);
        }

        // The sixth is the last the Member is given, the others are told at once.
        assertEquals(Map.of(OK, 6, BUSY, 4), answers());
    }

    @Test
    void testTheStoneHasOnlySomeDownloadsAtOnce() throws ExecutionException, TimeoutException, InterruptedException {
        final String session = fixture();
        settings(Map.of("eds.stream.max.downloads", "4", "eds.stream.max.downloads.per.member", "0"));

        for (int i = 0; i < 9; i++) {
            slowDownload(session);
        }
        assertEquals(Map.of(OK, 4, BUSY, 5), answers());

        // The connections of the stone which are left serve everything else.
        login("slow-other", OTHER_CREDENTIAL);
    }

    @Test
    void testAClientWhichDoesNotReadIsEnded() throws ExecutionException, TimeoutException, InterruptedException {
        final String session = fixture();
        settings(Map.of("eds.stream.write.timeout.seconds", "2"));

        for (int i = 0; i < 6; i++) {
            slowDownload(session);
        }
        assertEquals(Map.of(OK, 6), answers());

        // Not read, so each is held until it is ended; then the places are back.
        assertTrue(await(() -> StreamLimit.SHARED.running() == 0, 30), "Places are still taken: " + StreamLimit.SHARED.running());

        // And a client which reads gets all of it.
        final byte[] downloaded = given().header("Authorization", "Bearer " + session).when().get(CONTENT, dataId)
                .then().statusCode(200).extract().asByteArray();
        assertArrayEquals(content(), downloaded);
    }

    /**
     * A response which a filter of the HTTP layer replaced after the endpoint took the place is never written, so the writer
     * which gives the place back never runs: the end of the request does.
     */
    @Test
    void testThePlaceOfAResponseWhichFailedBeforeItWasWrittenIsGivenBack() {
        final String session = fixture();

        given().header("Authorization", "Bearer " + session).header(FailingResponseFilter.HEADER, "yes").when().get(CONTENT, dataId)
                .then().statusCode(500);

        BodyTestSupport.waitFor(() -> StreamLimit.SHARED.running() == 0);
    }

    /**
     * A client which goes while the download streams: the place is back. (A client which goes before the response is built never
     * reaches the endpoint, as Vert.x drops its connection; the case of one which goes while the download is prepared is the unit test
     * of {@code SourceFilter.onEnd}, {@code SourceFilterEndTest}.) This pins that a place is released after a client leaves in
     * mid-stream. It does not prove the hook on its own: it was also green on the code before the hook, as the abandoned writer
     * unwinds and gives the place back itself. The hook is proved by the test above, in which the response is never written.
     */
    @Test
    void testThePlaceOfADownloadWhichTheClientLeftWhileItStreamedIsGivenBack() throws Exception {
        final String session = fixture();
        final String request = "GET " + Constants.REST_API + "/data/" + dataId + "/content HTTP/1.1\r\nHost: " + root.getHost()
                + "\r\nAuthorization: Bearer " + session + "\r\n\r\n";

        // Closed as soon as the head of the answer is in: the content is not read.
        final String head = BodyTestSupport.headOnly(vertx, root.getHost(), root.getPort(), request);
        assertTrue(head.startsWith("HTTP/1.1 200"), head);
        BodyTestSupport.waitFor(() -> StreamLimit.SHARED.running() == 0);
    }

    /** The Members and the content, made once for the tests of the class, which share the stone. */
    private static synchronized String fixture() {
        if (dataId == null) {
            final String circleId = prepare("slow-owner", MEMBER_CREDENTIAL, "Slow Circle");
            createMember("slow-other", OTHER_CREDENTIAL);
            final String session = login("slow-owner", MEMBER_CREDENTIAL);
            dataId = given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON)
                    .body("""
                            {"circleId": "%s", "dataName": "big.bin", "mediaType": "application/octet-stream"}
                            """.formatted(circleId))
                    .when().post("/data")
                    .then().statusCode(200).extract().path("dataId");
            given().header("Authorization", "Bearer " + session).contentType("application/octet-stream").body(content())
                    .when().put(CONTENT, dataId).then().statusCode(200);
        }
        return login("slow-owner", MEMBER_CREDENTIAL);
    }

    private static byte[] content() {
        final byte[] content = new byte[CONTENT_SIZE];
        new SplittableRandom(7).nextBytes(content);
        return content;
    }

    private static void settings(final Map<String, String> values) {
        final String entries = values.entrySet().stream().map(e -> "\"" + e.getKey() + "\": \"" + e.getValue() + "\"").collect(Collectors.joining(", "));
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "settings": {%s}}
                        """.formatted(ADMIN_CREDENTIAL, entries))
                .when().post("/settings")
                .then().statusCode(200).body("returnCode", equalTo(200));
    }

    /** What the stone answered each of the downloads, counted by status. */
    private Map<Integer, Integer> answers() throws ExecutionException, TimeoutException, InterruptedException {
        final Map<Integer, Integer> answers = new TreeMap<>();
        for (final Download download : downloads) {
            answers.merge(download.response.get(10, TimeUnit.SECONDS).statusCode(), 1, Integer::sum);
        }
        return answers;
    }

    private static boolean noPlacesTaken() {
        return await(() -> StreamLimit.SHARED.running() == 0, 30);
    }

    /** Waits for the condition, polling until the deadline. */
    private static boolean await(final BooleanSupplier condition, final long seconds) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
        }
        return true;
    }

    /**
     * A download of a client which reads nothing: the headers are taken, the
     * body never asked for, so the stone's writes wait for a client which
     * doesn't take them.
     */
    private void slowDownload(final String session) {
        final Download download = new Download();
        download.response = client.sendAsync(HttpRequest.newBuilder(URI.create("http://localhost:" + RestAssured.port + Constants.REST_API + "/data/" + dataId + "/content"))
                .header("Authorization", "Bearer " + session).GET().build(), info -> download);
        downloads.add(download);
    }

    private static final class Download implements HttpResponse.BodySubscriber<Void> {

        private volatile Flow.Subscription subscription = null;
        private CompletableFuture<HttpResponse<Void>> response = null;

        void cancel() {
            final Flow.Subscription taken = subscription;
            if (taken != null) {
                taken.cancel();
            }
        }

        @Override
        public void onSubscribe(final Flow.Subscription taken) {
            // Nothing is requested.
            subscription = taken;
        }

        @Override
        public void onNext(final List<ByteBuffer> item) {
            // Not asked for.
        }

        @Override
        public void onError(final Throwable throwable) {
            // The test ends the download itself.
        }

        @Override
        public void onComplete() {
            // Never reached: the body is not read.
        }

        @Override
        public CompletionStage<Void> getBody() {
            return CompletableFuture.completedFuture(null);
        }
    }

    private static String prepare(final String member, final String credential, final String circle) {
        final String memberId = createMember(member, credential);
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "circleName": "%s", "memberId": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, circle, memberId))
                .when().post("/circles/createCircle")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("circleId");
    }

    private static String createMember(final String member, final String credential) {
        final String memberId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, member, MadeMembers.madeWith(credential)))
                .when().post("/members/createMember")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("memberId");
        MadeMembers.choose(member, credential);
        return memberId;
    }

    private static String login(final String member, final String credential) {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s"}
                        """.formatted(member, credential))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");
    }

    private static String encode(final String passphrase) {
        return Base64.getEncoder().encodeToString(passphrase.getBytes(StandardCharsets.UTF_8));
    }
}
