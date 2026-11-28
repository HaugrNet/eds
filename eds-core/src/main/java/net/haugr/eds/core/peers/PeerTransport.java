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
package net.haugr.eds.core.peers;

import java.util.List;

/**
 * <p>What carries the texts of {@link Peers} to the other stones of the
 * database: a channel of PostgreSQL ({@link PostgresPeers}), or, in the tests,
 * a loopback. The transport hands what it receives to {@link Peers#received},
 * and tells {@link Peers#gap()} when it was cut off and made good again.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@FunctionalInterface
public interface PeerTransport {

    /**
     * Sends the texts, in order, to every stone which listens, also to the
     * sender, which drops what it sent itself. It doesn't wait for the
     * sending and doesn't fail: what can't be sent is lost, as the channel
     * is for telling, not for keeping.
     *
     * @param texts Each at most {@value Peers#PIECE} characters
     */
    void send(List<String> texts);
}
