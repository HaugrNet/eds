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
 * makes the stone hold the pongs. The runtime provides an implementation (found with the {@link java.util.ServiceLoader},
 * as eds-core has no dependency on the library); if there is none, nothing is done.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public interface SocketTransportGuard {

    /**
     * Called when a connection opens, before any frame of it is handled. It must not throw.
     *
     * @param session The session of the connection
     */
    void protect(Session session);
}
