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

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import javax.net.SocketFactory;
import javax.net.ssl.SSLSocketFactory;

/**
 * Connections of clients which send a request and do not read its answer, until they are asked to; closing this closes them all.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UnreadAnswers implements AutoCloseable {

    // So small that what lies between the stone and the client never takes a whole large answer.
    private static final int RECEIVE_BUFFER = 4096;
    // The method of the HTTP layer in which a worker waits for room in the connection.
    private static final String WAITING_METHOD = "awaitWriteable";
    private static final int STATUS_LENGTH = "HTTP/1.1 200".length();

    private final URL stone;
    private final List<Socket> connections = new ArrayList<>();
    private final List<Socket> sockets = new ArrayList<>();
    private final List<InputStream> inputs = new ArrayList<>();

    UnreadAnswers(final URL stone) {
        this.stone = stone;
    }

    /** Sends a request on a connection of its own and waits until its answer begins to come; the rest of it stays unread. */
    void send(final String request) throws IOException, GeneralSecurityException {
        connect();
        write(sockets.size() - 1, request);
        awaitBegin(inputs.getLast());
    }

    private static void awaitBegin(final InputStream answer) throws IOException {
        answer.mark(1);
        assertNotEquals(-1, answer.read(), "The connection was closed without an answer.");
        answer.reset();
    }

    /** Sends a request on a connection of its own, and waits for nothing. */
    void sendOnly(final String request) throws IOException, GeneralSecurityException {
        connect();
        write(sockets.size() - 1, request);
    }

    private void connect() throws IOException, GeneralSecurityException {
        connections.add(SocketFactory.getDefault().createSocket());
        connect(connections.getLast());
    }

    private void connect(final Socket connection) throws IOException, GeneralSecurityException {
        connection.setReceiveBufferSize(RECEIVE_BUFFER);
        connection.setSoTimeout(BodyTestSupport.READ_TIMEOUT_MILLIS);
        connection.connect(new InetSocketAddress(stone.getHost(), stone.getPort()));
        if ("https".equals(stone.getProtocol())) {
            final SSLSocketFactory factory = TlsListenerTest.trusting().getSocketFactory();
            sockets.add(factory.createSocket(connection, stone.getHost(), stone.getPort(), true));
        } else {
            sockets.add(connection);
        }
        inputs.add(new BufferedInputStream(sockets.getLast().getInputStream(), RECEIVE_BUFFER));
    }

    /** Sends more on a connection, whose answer is not read yet. */
    void write(final int index, final String request) throws IOException {
        sockets.get(index).getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
    }

    /** The first line of an answer up to its status; the rest stays unread. */
    String status(final int index) throws IOException {
        return new String(inputs.get(index).readNBytes(STATUS_LENGTH), StandardCharsets.US_ASCII);
    }

    /** Reads one answer, which comes in chunks, to its end, and tells how long its body was; the connection stays open. */
    int whole(final int index) throws IOException {
        String line = line(index);
        assertTrue(line.startsWith("HTTP/1.1 200"), line);
        while (!line.isEmpty()) {
            line = line(index);
        }

        int length = 0;
        int chunk;
        do {
            chunk = Integer.parseInt(line(index), 16);
            read(index, chunk);
            assertEquals("", line(index));
            length += chunk;
        } while (chunk > 0);

        return length;
    }

    private String line(final int index) throws IOException {
        final StringBuilder line = new StringBuilder();
        while (line.indexOf("\r\n") < 0) {
            final int next = inputs.get(index).read();
            assertNotEquals(-1, next, "The connection was closed within an answer.");
            line.append((char) next);
        }

        return line.substring(0, line.length() - 2);
    }

    /** Reads more of an answer, whose connection stays open. */
    void read(final int index, final int bytes) throws IOException {
        assertEquals(bytes, inputs.get(index).readNBytes(bytes).length);
    }

    /** What comes on a connection until the stone closes it. */
    String untilClosed(final int index) throws IOException {
        final ByteArrayOutputStream read = new ByteArrayOutputStream();
        final byte[] buffer = new byte[RECEIVE_BUFFER];
        boolean open = true;
        while (open) {
            open = readInto(inputs.get(index), buffer, read);
        }

        return read.toString(StandardCharsets.US_ASCII);
    }

    // A connection which is closed with bytes on the way ends in a failure, and not in an end of the stream; a time-out is no close.
    private static boolean readInto(final InputStream input, final byte[] buffer, final ByteArrayOutputStream read) throws IOException {
        int length;
        try {
            length = input.read(buffer);
        } catch (SocketTimeoutException e) {
            throw e;
        } catch (IOException _) {
            length = -1;
        }
        if (length > 0) {
            read.write(buffer, 0, length);
        }

        return length >= 0;
    }

    /** Ends every connection at once, as a client does which is gone. */
    void leave() throws IOException {
        final Iterator<Socket> open = connections.iterator();
        while (open.hasNext()) {
            leave(open.next());
        }
    }

    private static void leave(final Socket connection) throws IOException {
        if (!connection.isClosed()) {
            connection.setSoLinger(true, 0);
            connection.close();
        }
    }

    @Override
    public void close() throws IOException {
        leave();
    }

    /** The workers which wait in the HTTP layer for a client to read. */
    static long waitingWorkers() {
        return Thread.getAllStackTraces().values().stream()
                .filter(stack -> Arrays.stream(stack).anyMatch(frame -> WAITING_METHOD.equals(frame.getMethodName()))
                        && Arrays.stream(stack).anyMatch(frame -> "wait".equals(frame.getMethodName())))
                .count();
    }
}
