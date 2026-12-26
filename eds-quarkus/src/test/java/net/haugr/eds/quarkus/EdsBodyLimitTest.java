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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.http.HttpMethod;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URL;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.services.BodyCounter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Every request but the uploads of content has a body limit which follows
 * the inline content, checked before the body is read.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsBodyLimitTest {

    // The limit of a login: the smallest class.
    private static final long LOGIN_LIMIT = BodyClass.PRE_AUTH.limit(Settings.getInstance());

    @TestHTTPResource("/")
    URL root;

    @Inject
    BodyLimit bodyLimit;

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
    void testARefusalBeforeThePipelineHasTheCorsHeadersOfAnAllowedOrigin() throws IOException {
        final String allowed = "http://localhost:5173";
        Settings.getInstance().set(StandardSetting.CORS, allowed);
        try {
            final String tooLarge = headersOnly("POST", Constants.REST_API + "/members/login",
                    "Content-Type: application/json\r\nContent-Length: 314572800\r\nOrigin: " + allowed + "\r\n").toLowerCase(Locale.ROOT);
            assertTrue(tooLarge.startsWith("http/1.1 413"), tooLarge);
            assertTrue(tooLarge.contains("\naccess-control-allow-origin: " + allowed + "\n"), tooLarge);
            assertTrue(tooLarge.contains("\naccess-control-expose-headers: "), tooLarge);
            assertTrue(tooLarge.contains("\nvary: origin\n"), tooLarge);

            final String noLength = headersOnly("POST", Constants.REST_API + "/trustees/setSecrets",
                    "Content-Type: application/json\r\nTransfer-Encoding: chunked\r\nOrigin: " + allowed + "\r\n").toLowerCase(Locale.ROOT);
            assertTrue(noLength.startsWith("http/1.1 411"), noLength);
            assertTrue(noLength.contains("\naccess-control-allow-origin: " + allowed + "\n"), noLength);

            // Another origin, or none, is told nothing.
            final String other = headersOnly("POST", Constants.REST_API + "/members/login",
                    "Content-Type: application/json\r\nContent-Length: 314572800\r\nOrigin: https://elsewhere.example\r\n");
            assertTrue(other.startsWith("HTTP/1.1 413"), other);
            assertFalse(other.toLowerCase(Locale.ROOT).contains("access-control-allow-origin"), other);
        } finally {
            Settings.getInstance().set(StandardSetting.CORS, "");
        }
    }

    @Test
    void testADotSegmentDoesNotMakeAnUpload() throws IOException {
        // The review: the raw path looked like an upload, while the request
        // was routed by the normalized one, to PUT /data/{dataId} with JSON.
        // Now such a path is refused as it is (PlainPath), before its class
        // is looked at: no upload, and no JSON body, is taken from it.
        for (final String id : new String[] { ".", "%2e", "%2E" }) {
            final String answer = headersOnly("PUT", Constants.REST_API + Constants.REST_DATA_BASE + '/' + id + "/content",
                    "Content-Type: application/json\r\nContent-Length: 314572800\r\n");
            assertTrue(answer.startsWith("HTTP/1.1 400"), id + ": " + answer);
        }
    }

    @Test
    void testABodyWithoutALengthIsRefused() throws IOException {
        final String answer = headersOnly("POST", Constants.REST_API + "/trustees/setSecrets",
                "Content-Type: application/json\r\nTransfer-Encoding: chunked\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 411"), answer);
    }

    @Test
    void testAPostWithNeitherALengthNorChunksHasNoBodyAndIsServed() throws IOException {
        final String answer = headersOnly("POST", Constants.REST_API + Constants.REST_VERSION, "");
        assertTrue(answer.startsWith("HTTP/1.1 200"), answer);
    }

    @Test
    void testABodyOfTheLimitOfItsClassIsServed() throws IOException {
        final long large = bodyLimit.limit();
        assertEquals(BodyCounter.MIN_LIMIT, large);

        // A login has the smallest class: a body of 64 KiB is read and answered by the endpoint, as an invalid
        // request, as no credential is that long (and a small one is not).
        final int small = given().contentType(ContentType.JSON).body(loginOfLength(200))
                .when().post("/members/login")
                .then().statusCode(200)
                .extract().path("returnCode");
        assertNotEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), small);
        given().contentType(ContentType.JSON).body(loginOfLength(LOGIN_LIMIT))
                .when().post("/members/login")
                .then().statusCode(200)
                .body("returnCode", equalTo(ReturnCode.VERIFICATION_WARNING.getCode()));
        // One byte more is answered from the headers, and the connection closed.
        final String answer = headersOnly("POST", Constants.REST_API + "/members/login",
                "Content-Type: application/json\r\nContent-Length: " + (LOGIN_LIMIT + 1) + "\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 413"), answer);
        assertTrue(answer.contains("allowed for this request."), answer);
        assertFalse(answer.contains("PUT"), answer);

        // The largest inline content, in Base64, fits where content can be inline: it is read and answered by the
        // endpoint, not refused for its size.
        final int status = given().contentType(ContentType.JSON).body(loginOfLength(large))
                .when().post("/data/addData")
                .then().extract().statusCode();
        assertNotEquals(413, status);
        final String refused = headersOnly("POST", Constants.REST_API + "/data/addData",
                "Content-Type: application/json\r\nContent-Length: " + (large + 1) + "\r\n");
        assertTrue(refused.startsWith("HTTP/1.1 413"), refused);
        assertTrue(refused.contains("PUT /data/{dataId}/content"), refused);
    }

    @Test
    void testABodyOfVeryManySmallPiecesIsRefusedWithoutALogin() {
        // An empty object is three bytes of text and about thirty of the heap: six such bodies of 16 MiB ended a stone with 512 MB.
        refusedAsJson("/trustees/setSecrets", "{\"secrets\":[" + "{},".repeat(9_999) + "{}]}");
        refusedAsJson("/settings", IntStream.range(0, 6_000).mapToObj(i -> "\"s" + i + "\":\"\"").collect(Collectors.joining(",", "{\"settings\":{", "}}")));
    }

    @Test
    void testAFieldWithAVeryLongNameIsRefusedWithoutALogin() {
        // The reader keeps the names for all requests which follow, unknown ones too. A key of 768 bytes is still read.
        readByItsEndpoint("/settings", "{\"settings\":{\"" + "\u20ac".repeat(256) + "\":\"\"}}");
        refusedAsJson("/settings", "{\"settings\":{\"" + "s".repeat(769) + "\":\"\"}}");
        refusedAsJson("/members/login", "{\"" + "u".repeat(769) + "\":\"\"}");
    }

    @Test
    void testTheLargestRequestsOfTheContractAreRead() {
        // As many secrets as one request may have, as long as the limit of the body lets them be, and the other fields: the endpoint
        // answers, not the reader.
        final String secret = "A".repeat(32_000);
        readByItsEndpoint("/trustees/setSecrets", IntStream.range(0, Constants.MAX_SECRETS_PER_REQUEST)
                .mapToObj(_ -> "{\"memberId\":\"" + UUID.randomUUID() + "\",\"secret\":\"" + secret + "\"}")
                .collect(Collectors.joining(",", "{\"trustLevel\":\"READ\",\"circleId\":\"" + UUID.randomUUID() + "\",\"memberId\":\"" + UUID.randomUUID()
                        + "\",\"secret\":\"" + secret + "\",\"circleKey\":\"" + secret + "\",\"keyVersion\":1,\"secrets\":[", "]}")));
        // The largest inline content.
        final byte[] content = new byte[Math.toIntExact(Settings.getInstance().getDataMaxInlineSize())];
        readByItsEndpoint("/data/addData", "{\"data\":\"" + Base64.getEncoder().encodeToString(content) + "\"}");
    }

    @Test
    void testALongTextWhichGrowsInLowerCaseIsRefusedAsAnId() {
        // U+0130 has two characters in lower case, and the JDK copies the whole text for each: 80,000 took 2.6 s (LongTextTest counts the work).
        final String grows = "\u0130".repeat(20_000);
        given().contentType(ContentType.JSON).body("{\"circleId\":\"" + grows + "\",\"secrets\":[{\"memberId\":\"" + grows + "\",\"secret\":\"s\"}]}")
                .when().post("/trustees/setSecrets")
                .then().statusCode(200).body("returnCode", equalTo(ReturnCode.VERIFICATION_WARNING.getCode()))
                .body("returnMessage", containsString("Every secret needs a valid Member Id."));
        // The ID of a Member twice, in the letters of the client: put in lower case as it is read.
        final String member = UUID.randomUUID().toString();
        given().contentType(ContentType.JSON).body("{\"secrets\":[{\"memberId\":\"" + member + "\",\"secret\":\"s\"},{\"memberId\":\""
                        + member.toUpperCase(Locale.ROOT) + "\",\"secret\":\"s\"}]}")
                .when().post("/trustees/setSecrets")
                .then().statusCode(200).body("returnMessage", containsString("The secret of a Member may be given once only."));
    }

    private static void refusedAsJson(final String path, final String body) {
        given().contentType(ContentType.JSON).body(body).when().post(path)
                .then().statusCode(400).body("returnCode", equalTo(ReturnCode.VERIFICATION_WARNING.getCode()))
                .body("returnMessage", equalTo("The request could not be answered: Bad Request."));
    }

    private static void readByItsEndpoint(final String path, final String body) {
        given().contentType(ContentType.JSON).body(body).when().post(path)
                .then().statusCode(200).body("returnCode", equalTo(ReturnCode.VERIFICATION_WARNING.getCode()));
    }

    @Test
    void testAVeryLongNameWithinTheLimitIsRefusedAtOnce() {
        // Marks in the wrong order, which the normaliser of the JDK sorts in the square of their number: half a minute.
        final String name = "a" + "\u0301".repeat(100_000) + "\u0316".repeat(100_000);
        final String body = "{\"accountName\":\"nobody\",\"credential\":\"AAAA\",\"newAccountName\":\"" + name + "\",\"newCredential\":\"AAAA\"}";
        // The first request of a client is slow for reasons of its own, so one stands before the timed one.
        given().contentType(ContentType.JSON).body("{}").when().post("/members/createMember").then().statusCode(200);

        assertTimeout(Duration.ofSeconds(3), () -> given().contentType("application/json; charset=UTF-8").body(body)
                .when().post("/members/createMember")
                .then().statusCode(200)
                .body("returnCode", equalTo(ReturnCode.VERIFICATION_WARNING.getCode())));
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
        assertEquals(BodyClass.THUMBNAIL, BodyLimit.classOf(HttpMethod.PUT, data + "/thumbnail"));
        assertNotEquals(BodyClass.THUMBNAIL, BodyLimit.classOf(HttpMethod.POST, data + "/thumbnail"));
        assertNotEquals(BodyClass.THUMBNAIL, BodyLimit.classOf(HttpMethod.PUT, null));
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

    private String headersOnly(final String method, final String path, final String headers) throws IOException {
        return BodyTestSupport.headersOnly(root.getHost(), root.getPort(), method, path, headers);
    }
}
