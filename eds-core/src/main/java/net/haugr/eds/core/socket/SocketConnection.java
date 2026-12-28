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
package net.haugr.eds.core.socket;

import java.io.IOException;

/**
 * <p>A connection of the socket (RUNTIME.md, "The socket"), as the
 * {@link SocketHub} sees it: something to send text to, and to close. The
 * WebSocket session is one; the tests have their own.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public interface SocketConnection {

    /** Close code: the connection broke a rule, e.g. it isn't authenticated. */
    int POLICY_VIOLATION = 1008;

    /** Close code: the connection is no longer alive, it did not answer the stone's ping. Rune ends the Session only on 1008, so it reconnects. */
    int GOING_AWAY = 1001;

    /** What {@link #lastHeard()} says of a connection which does not keep the time of its frames. */
    long HEARD_UNSUPPORTED = Long.MIN_VALUE;

    /** Close code: a message is too big. */
    int MESSAGE_TOO_BIG = 1009;

    /** Close code: too much waits for the connection. */
    int TRY_AGAIN_LATER = 1013;

    /**
     * The ID of the connection.
     *
     * @return Unique ID
     */
    String id();

    /**
     * Where the connection comes from, as {@link net.haugr.eds.core.source.RequestSource} says; the pre-AUTH places are kept by it.
     *
     * @return The source, or null if it isn't known
     */
    default String source() {
        return null;
    }

    /**
     * Sends a text frame; it may block while the peer doesn't read.
     *
     * @param text The frame
     * @throws IOException if it can't be sent
     */
    void send(String text) throws IOException;

    /**
     * Sends a part of a text message, as a frame of its own; it may block while the peer doesn't read. Until the last part is sent
     * nothing else may be sent, except a close or a ping.
     *
     * @param part The part
     * @param last Whether the message ends with it
     * @throws IOException if it can't be sent
     */
    void send(String part, boolean last) throws IOException;

    /**
     * Closes the connection.
     *
     * @param code   Close code
     * @param reason Reason, for the peer
     */
    void close(int code, String reason);

    /**
     * Forces the transport shut, whether or not the peer reads: the graceful
     * {@link #close(int, String)} waits behind what the peer doesn't take. The
     * hub calls it once, on a virtual thread (it may wait), after the close
     * timeout, or earlier if the budget of what waits to be sent is full; it
     * does nothing for a transport which is closed, and it doesn't throw.
     */
    void abort();

    /**
     * When a frame last came from the peer, of any kind (text, pong, binary, ping), in the nanoseconds of
     * {@link System#nanoTime()}: they are compared by their difference. A connection which does not know says
     * {@link #HEARD_UNSUPPORTED}, and the heartbeat never closes it for being quiet.
     *
     * @return The nanoseconds, or {@link #HEARD_UNSUPPORTED}
     */
    default long lastHeard() {
        return HEARD_UNSUPPORTED;
    }

    /**
     * Sends a ping to the peer, if the transport takes it without a queue which grows: see
     * {@link SocketTransportGuard.Ping}. It does not block and does not throw. A connection which cannot say reports
     * {@link SocketTransportGuard.Ping#UNSUPPORTED}, and is not pinged.
     *
     * @return What became of the ping
     */
    default SocketTransportGuard.Ping ping() {
        return SocketTransportGuard.Ping.UNSUPPORTED;
    }
}
