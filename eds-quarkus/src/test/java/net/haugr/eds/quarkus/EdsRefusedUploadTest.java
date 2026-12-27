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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.SocketFactory;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import org.junit.jupiter.api.Test;

/**
 * What the stone keeps of an upload whose client goes on sending after the answer: nothing. It reads on, so that the client gets
 * its answer and the connection its next request. What was kept is what the stream of the body still gives, once the body has
 * ended; the count of the HTTP layer has what was thrown away as well.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsRefusedUploadTest {

    private static final int BLOCK = 1_000_000;
    private static final int BLOCKS = 20;
    // A read of the network: what came before the answer may still be there, the 20 MB after it not.
    private static final long MOST_KEPT = 65_536;
    private static final int READ_TIMEOUT_MILLIS = 20_000;
    private static final Pattern LENGTH = Pattern.compile("content-length: (\\d+)");
    private static final String CHUNKED = "Transfer-Encoding: chunked\r\n";
    private static final String LAST_CHUNK = "0\r\n\r\n";
    private static final String ADMIN = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER = encode("refused member xkwqb.tnzup-83i15.7fd2h_6s");

    @TestHTTPResource("/")
    URL root;

    @Test
    void testChunksBehindARefusalAreNotKept() throws IOException {
        final String name = "chunks";
        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, upload(UUID.randomUUID().toString(), name, CHUNKED));
            answered(in, 401);
            sendChunks(socket, new byte[BLOCK], BLOCKS);
            send(socket, LAST_CHUNK);

            assertServedAndNothingKept(socket, in, name);
        }
    }

    @Test
    void testABodyWithALengthBehindARefusalIsNotKept() throws IOException {
        final String name = "length";
        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, upload(UUID.randomUUID().toString(), name, "Content-Length: " + (BLOCK * BLOCKS) + "\r\n"));
            answered(in, 401);
            final byte[] block = new byte[BLOCK];
            for (int i = 0; i < BLOCKS; i++) {
                socket.getOutputStream().write(block);
            }

            assertServedAndNothingKept(socket, in, name);
        }
    }

    /** Here the stream was read before the refusal: the limit is found while the body comes. */
    @Test
    void testChunksBehindARefusalInTheMiddleOfTheBodyAreNotKept() throws IOException {
        final String name = "middle";
        final Settings settings = Settings.getInstance();
        final String limit = Long.toString(settings.getStreamMaxObjectSize());
        final Target target = target(name);
        settings.set(StandardSetting.STREAM_MAX_OBJECT_SIZE, "100000");
        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, upload(target.dataId(), name, target.authorization() + CHUNKED));
            sendChunks(socket, new byte[BLOCK], 1);
            answered(in, 413);
            sendChunks(socket, new byte[BLOCK], BLOCKS);
            send(socket, LAST_CHUNK);

            assertServedAndNothingKept(socket, in, name);
        } finally {
            settings.set(StandardSetting.STREAM_MAX_OBJECT_SIZE, limit);
        }
    }

    @Test
    void testAnUploadWhichIsTakenIsWhole() throws IOException {
        final String name = "whole";
        final Target target = target(name);
        final byte[] block = content();
        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, upload(target.dataId(), name, target.authorization() + CHUNKED));
            sendChunks(socket, block, 5);
            send(socket, LAST_CHUNK);
            answered(in, 200);

            assertServedAndNothingKept(socket, in, name);
        }
        final byte[] stored = stored(target);
        assertEquals(5 * BLOCK, stored.length);
        for (int i = 0; i < 5; i++) {
            assertArrayEquals(block, Arrays.copyOfRange(stored, i * BLOCK, (i + 1) * BLOCK), "Block " + i);
        }
    }

    /** The 100 is no answer yet: the body which it asks for is read. */
    @Test
    void testAnUploadWhichWaitsForTheContinueIsWhole() throws IOException {
        final String name = "continue";
        final Target target = target(name);
        final byte[] block = content();
        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, upload(target.dataId(), name, target.authorization() + "Expect: 100-continue\r\nContent-Length: " + BLOCK + "\r\n"));
            assertTrue(head(in).startsWith("HTTP/1.1 100 "));
            socket.getOutputStream().write(block);
            answered(in, 200);

            assertServedAndNothingKept(socket, in, name);
        }
        assertArrayEquals(block, stored(target));
    }

    /** The answer to the next request says that the stone has read the whole body before it. */
    private void assertServedAndNothingKept(final Socket socket, final InputStream in, final String name) throws IOException {
        send(socket, "POST " + Constants.REST_API + "/version HTTP/1.1\r\nHost: " + root.getAuthority() + "\r\nContent-Length: 0\r\n\r\n");
        answered(in, 200);
        try (InputStream body = KeepingResponseFilter.taken(name)) {
            assertNotNull(body);
            final long kept = body.transferTo(OutputStream.nullOutputStream());

            assertTrue(kept <= MOST_KEPT, () -> "Bytes kept: " + kept);
        }
    }

    private String upload(final String dataId, final String name, final String headers) {
        return "PUT " + Constants.REST_API + "/data/" + dataId + "/content HTTP/1.1\r\nHost: " + root.getAuthority()
                + "\r\nContent-Type: application/octet-stream\r\n" + KeepingResponseFilter.HEADER + ": " + name + "\r\n" + headers + "\r\n";
    }

    /** The factory gives the socket: the test stone answers plain HTTP on the loopback. */
    private Socket connected() throws IOException {
        final Socket socket = SocketFactory.getDefault().createSocket(root.getHost(), root.getPort());
        socket.setSoTimeout(READ_TIMEOUT_MILLIS);

        return socket;
    }

    private static void send(final Socket socket, final String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
    }

    private static void sendChunks(final Socket socket, final byte[] block, final int count) throws IOException {
        for (int i = 0; i < count; i++) {
            send(socket, Integer.toHexString(block.length) + "\r\n");
            socket.getOutputStream().write(block);
            send(socket, "\r\n");
        }
    }

    /** Reads one answer, which has the status and says its length. */
    private static void answered(final InputStream in, final int status) throws IOException {
        final String head = head(in);
        assertTrue(head.startsWith("HTTP/1.1 " + status + ' '), head);
        final Matcher length = LENGTH.matcher(head.toLowerCase(Locale.ROOT));
        assertTrue(length.find(), head);
        final int expected = Integer.parseInt(length.group(1));
        assertEquals(expected, in.readNBytes(expected).length);
    }

    private static String head(final InputStream in) throws IOException {
        final StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            final int next = in.read();
            assertTrue(next >= 0, () -> "The connection was closed: " + head);
            head.append((char) next);
        }

        return head.toString();
    }

    /** A Data Object without content, and the Session of a Member who may write it. */
    private static Target target(final String name) {
        final String account = "refused-" + name;
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN);
        final String memberId = posted("/members/createMember", "memberId", """
                {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                """.formatted(ADMIN, account, MadeMembers.madeWith(MEMBER)));
        MadeMembers.choose(account, MEMBER);
        final String circleId = posted("/circles/createCircle", "circleId", """
                {"accountName": "admin", "credential": "%s", "circleName": "%s", "memberId": "%s"}
                """.formatted(ADMIN, account, memberId));
        final String dataId = posted("/data/addData", "dataId", """
                {"accountName": "%s", "credential": "%s", "circleId": "%s", "dataName": "upload"}
                """.formatted(account, MEMBER, circleId));
        final String session = posted("/members/login", "session", """
                {"accountName": "%s", "credential": "%s"}
                """.formatted(account, MEMBER));

        return new Target(dataId, session);
    }

    private static String posted(final String path, final String field, final String request) {
        return given().contentType(ContentType.JSON).body(request).when().post(path).then().statusCode(200).extract().path(field);
    }

    private static byte[] stored(final Target target) {
        return given().header("Authorization", "Bearer " + target.session()).when().get("/data/{dataId}/content", target.dataId())
                .then().statusCode(200).extract().asByteArray();
    }

    // Seeded on purpose: the test data must be the same in every run.
    private static byte[] content() {
        final byte[] bytes = new byte[BLOCK];
        new SplittableRandom(BLOCK).nextBytes(bytes);

        return bytes;
    }

    private static String encode(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private record Target(String dataId, String session) {

        String authorization() {
            return "Authorization: Bearer " + session + "\r\n";
        }
    }
}
