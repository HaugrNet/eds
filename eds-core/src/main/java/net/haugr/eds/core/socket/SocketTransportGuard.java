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

import jakarta.websocket.Session;

/**
 * <p>What the runtime does about the transport of a connection which the Jakarta WebSocket API does not reach: the
 * library answers a ping by itself and queues the pong without a bound, so a client which pings and does not read
 * makes the stone hold the pongs; and it decodes each frame of a text by itself, so a character which is cut between
 * two of them is lost. The runtime provides an implementation (found with the {@link java.util.ServiceLoader},
 * as eds-core has no dependency on the library); if there is none, nothing is done.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public interface SocketTransportGuard {

    /** What became of a ping, see {@link #ping(Session)}. */
    enum Ping {
        /** The ping was written. */
        SENT,
        /** The connection holds too much unwritten, or is not active: it is not pinged, and not closed for it. */
        UNWRITABLE,
        /** The ping failed for a reason which may pass: it counts as not sent and is tried again at the next step. */
        FAILED,
        /** The transport cannot be pinged without a bound, or by this guard: a connection is then never closed for being quiet. */
        UNSUPPORTED
    }

    /**
     * Called when a connection opens, before any frame of it is handled. It must not throw.
     *
     * @param session The session of the connection
     */
    void protect(Session session);

    /**
     * Sends a ping to the peer of the connection, but only while the channel is active and takes more
     * (the library's own ping is written to the channel without a look at that, so a peer which does not read would make
     * the pings pile up). It does not block and does not throw.
     *
     * @param session The session of the connection
     * @return What became of it; the default, for a guard which does not ping, is {@link Ping#UNSUPPORTED}
     */
    default Ping ping(final Session session) {
        return Ping.UNSUPPORTED;
    }

    /**
     * When a frame of any kind last came from the peer of the connection, in the nanoseconds of
     * {@link System#nanoTime()}. The runtime keeps it where the frames arrive, in front of the endpoint, which runs on
     * the event loop of the connection (the property {@code quarkus.websocket.dispatch-to-worker} is false, its
     * default): a stamp does not wait for a worker.
     *
     * @param session The session of the connection
     * @return The nanoseconds, or {@link SocketConnection#HEARD_UNSUPPORTED} if this guard does not keep them
     */
    default long lastHeard(final Session session) {
        return SocketConnection.HEARD_UNSUPPORTED;
    }

    /**
     * Called before the transport of a connection is forced shut: nothing which the runtime would still tell the
     * peer is worth a wait. It does not block and does not throw; the default does nothing.
     *
     * @param session The session of the connection
     */
    default void hasten(final Session session) {
        // Nothing to do for a transport which waits for nothing.
    }
}
