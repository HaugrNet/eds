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

import io.netty.channel.Channel;
import io.netty.channel.ChannelOutboundBuffer;
import io.quarkus.arc.ClientProxy;
import jakarta.websocket.Session;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import net.haugr.eds.core.socket.SocketHub;

/**
 * <p>What the transport of a connection of the hub holds in its write queue, for the tests of the stone: the
 * hub keeps its connections in a private map, whose value holds the Jakarta session, whose class of the library
 * gives the Netty channel. The lookups are of the hub's own classes, as {@link UnsentProbe}'s are.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PongProbe {

    private static final MethodHandle CLIENTS;

    static {
        try {
            CLIENTS = MethodHandles.privateLookupIn(SocketHub.class, MethodHandles.lookup())
                    .findGetter(SocketHub.class, "clients", Map.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private PongProbe() {
    }

    /** The write queue of the one connection of the hub: the bytes pending, and the entries pending. */
    static long[] queue(final SocketHub hub) {
        try {
            final Map<?, ?> clients = (Map<?, ?>) CLIENTS.invoke(ClientProxy.unwrap(hub));
            long bytes = 0;
            long entries = 0;
            for (final Object client : clients.values()) {
                final MethodHandles.Lookup own = MethodHandles.privateLookupIn(client.getClass(), MethodHandles.lookup());
                final Object connection = own.findGetter(client.getClass(), "connection",
                        Class.forName("net.haugr.eds.core.socket.SocketConnection", false, SocketHub.class.getClassLoader()))
                        .invoke(client);
                final Object session = MethodHandles.privateLookupIn(connection.getClass(), MethodHandles.lookup())
                        .findVirtual(connection.getClass(), "session", MethodType.methodType(Session.class))
                        .invoke(connection);
                final Channel channel = (Channel) session.getClass().getMethod("getChannel").invoke(session);
                final ChannelOutboundBuffer buffer = channel.unsafe().outboundBuffer();
                if (buffer != null) {
                    bytes += buffer.totalPendingWriteBytes();
                    entries += buffer.size();
                }
            }
            return new long[] {bytes, entries};
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
