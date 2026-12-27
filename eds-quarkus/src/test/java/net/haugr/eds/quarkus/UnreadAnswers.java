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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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

    UnreadAnswers(final URL stone) {
        this.stone = stone;
    }

    /** Sends a request on a connection of its own and waits until its answer begins to come, which leaves it unread. */
    void send(final String request) throws IOException, GeneralSecurityException {
        connect();
        write(sockets.size() - 1, request);
        BodyTestSupport.waitFor(this::isLastAnswered);
    }

    /** Sends a request on a connection of its own, and waits for nothing. */
    void sendOnly(final String request) throws IOException, GeneralSecurityException {
        connect();
        write(sockets.size() - 1, request);
    }

    private void connect() throws IOException, GeneralSecurityException {
        final Socket connection = new Socket();
        connections.add(connection);
        connection.setReceiveBufferSize(RECEIVE_BUFFER);
        connection.setSoTimeout(BodyTestSupport.READ_TIMEOUT_MILLIS);
        connection.connect(new InetSocketAddress(stone.getHost(), stone.getPort()));
        if ("https".equals(stone.getProtocol())) {
            final SSLSocketFactory factory = TlsListenerTest.trusting().getSocketFactory();
            sockets.add(factory.createSocket(connection, stone.getHost(), stone.getPort(), true));
        } else {
            sockets.add(connection);
        }
    }

    /** Sends more on a connection, whose answer is not read yet. */
    void write(final int index, final String request) throws IOException {
        sockets.get(index).getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
    }

    // Asks the connection below TLS, which has the bytes before anybody reads them.
    private boolean isLastAnswered() {
        try {
            return (connections.getLast() == sockets.getLast()) ? (connections.getLast().getInputStream().available() > 0) : (waitingWorkers() == sockets.size());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The first line of an answer up to its status; the rest stays unread. */
    String status(final int index) throws IOException {
        return new String(sockets.get(index).getInputStream().readNBytes(STATUS_LENGTH), StandardCharsets.US_ASCII);
    }

    /** What comes on a connection until the stone closes it. */
    String untilClosed(final int index) throws IOException {
        final ByteArrayOutputStream read = new ByteArrayOutputStream();
        final InputStream input = sockets.get(index).getInputStream();
        final byte[] buffer = new byte[RECEIVE_BUFFER];
        boolean open = true;
        while (open) {
            open = readInto(input, buffer, read);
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
        for (final Socket connection : connections) {
            if (!connection.isClosed()) {
                connection.setSoLinger(true, 0);
                connection.close();
            }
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
