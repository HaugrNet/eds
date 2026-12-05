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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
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

    static void waitFor(final BooleanSupplier condition) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean() && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        assertTrue(condition.getAsBoolean(), "Not reached within " + WAIT_SECONDS + " seconds.");
    }
}
