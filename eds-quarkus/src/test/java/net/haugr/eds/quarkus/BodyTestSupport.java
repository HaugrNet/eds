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

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.net.NetClient;
import io.vertx.core.net.NetClientOptions;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

/**
 * What the tests of the request bodies share: a client which sends only the
 * headers of a request, and a wait for a condition.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyTestSupport {

    static final int READ_TIMEOUT_MILLIS = 10_000;
    static final long WAIT_SECONDS = BodyReceiver.GRACE_SECONDS + 20;

    private BodyTestSupport() {
        // Utility class, no instances.
    }

    /**
     * Sends only the headers of a request, and reads the answer's status line
     * and body; fails if no answer comes within the read timeout.
     */
    // The test stone answers plain HTTP on the loopback; a client which can
    // send headers without the body it announces needs a socket of its own.
    @SuppressWarnings("findsecbugs:UNENCRYPTED_SOCKET")
    static String headersOnly(final String host, final int port, final String method, final String path, final String headers) throws IOException {
        try (Socket socket = new Socket(host, port);
             OutputStream out = socket.getOutputStream();
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            socket.setSoTimeout(READ_TIMEOUT_MILLIS);
            out.write((method + ' ' + path + " HTTP/1.1\r\nHost: " + host + "\r\n" + headers + "\r\n").getBytes(StandardCharsets.US_ASCII));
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

    /**
     * Sends the bytes of a request as they are written here (every char is a byte: a request line with a byte of 0x80
     * or more, or an escape no client library would send, is sent as it is) and reads everything the stone sends until
     * it closes the connection, which fails the call if it does not within the read timeout.
     *
     * @param vertx   The Vert.x of the test
     * @param host    The host of the stone
     * @param port    Its port
     * @param request The request, with its lines ended by CR LF
     * @return What the stone sent, one char for a byte
     * @throws Exception If the connection fails, or is not closed in time
     */
    static String untilClosed(final Vertx vertx, final String host, final int port, final String request) throws Exception {
        return untilClosed(vertx, new NetClientOptions(), host, port, request);
    }

    /** As {@link #untilClosed(Vertx, String, int, String)}, with a client which connects as the options say (over TLS). */
    static String untilClosed(final Vertx vertx, final NetClientOptions options, final String host, final int port, final String request) throws Exception {
        return exchange(vertx, options, host, port, request, false);
    }

    /**
     * As {@link #untilClosed(Vertx, String, int, String)}, but returns as soon as the head of the answer is in, and then closes: for an answer
     * after which the connection stays open (the upgrade to a WebSocket).
     */
    static String headOnly(final Vertx vertx, final String host, final int port, final String request) throws Exception {
        return exchange(vertx, new NetClientOptions(), host, port, request, true);
    }

    private static String exchange(final Vertx vertx, final NetClientOptions options, final String host, final int port, final String request,
            final boolean head) throws Exception {
        final CompletableFuture<String> answer = new CompletableFuture<>();
        final Buffer received = Buffer.buffer();
        final NetClient client = vertx.createNetClient(options);
        try {
            client.connect(port, host).onSuccess(socket -> {
                socket.handler(buffer -> {
                    received.appendBuffer(buffer);
                    if (head && received.toString(StandardCharsets.ISO_8859_1).contains("\r\n\r\n")) {
                        answer.complete(received.toString(StandardCharsets.ISO_8859_1));
                        socket.close();
                    }
                });
                socket.closeHandler(_ -> answer.complete(received.toString(StandardCharsets.ISO_8859_1)));
                socket.write(Buffer.buffer(request.getBytes(StandardCharsets.ISO_8859_1)));
            }).onFailure(answer::completeExceptionally);
            return answer.get(READ_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            final TimeoutException told = new TimeoutException("Not closed in time; received [" + received.toString(StandardCharsets.ISO_8859_1) + ']');
            told.initCause(e);
            throw told;
        } finally {
            client.close();
        }
    }

    static void waitFor(final BooleanSupplier condition) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        // Asked no second time once it is reached: it may be over a moment later.
        boolean reached = condition.getAsBoolean();
        while (!reached && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            reached = condition.getAsBoolean();
        }
        assertTrue(reached, "Not reached within " + WAIT_SECONDS + " seconds.");
    }
}
