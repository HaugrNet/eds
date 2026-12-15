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
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.util.ReferenceCountUtil;
import io.undertow.websockets.UndertowSession;
import jakarta.websocket.Session;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.core.socket.SocketTransportGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Bounds what a client which pings and does not read makes the stone hold. The library answers each ping with a
 * pong written to the channel without a look at whether the client takes it, so the write queue grows with
 * the pings of the client (measured: 200000 pings of 125 bytes left about 40 MB pending, and it does not stop). A handler
 * in front of the library's own drops a ping while the channel is not writable, that is, while more than the high
 * water mark of the channel (64 KiB) waits to be written: RFC 6455 lets an endpoint answer only the latest
 * ping. A client which reads is answered as before.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PongGuard implements SocketTransportGuard {

    private static final Logger LOGGER = LoggerFactory.getLogger(PongGuard.class);
    private static final String FRAME_HANDLER = "io.undertow.websockets.FrameHandler";
    private static final AtomicBoolean NOT_FOUND_WARNED = new AtomicBoolean(false);
    private static final String NAME = "eds-pong-guard";

    @Override
    public void protect(final Session session) {
        try {
            final ChannelPipeline pipeline = ((UndertowSession) session).getChannel().pipeline();
            for (final Map.Entry<String, ChannelHandler> entry : pipeline) {
                if (FRAME_HANDLER.equals(entry.getValue().getClass().getName())) {
                    pipeline.addBefore(entry.getKey(), NAME, new PingDrop());
                    return;
                }
            }
            if (NOT_FOUND_WARNED.compareAndSet(false, true)) {
                LOGGER.warn("The frame handler of the WebSocket library was not found: pings are answered without a bound.");
            }
        } catch (RuntimeException e) {
            LOGGER.warn("The ping guard could not be set: pings are answered without a bound: {}", e.getMessage());
        }
    }

    /** Drops the ping which would be answered into a channel which does not take what it holds. */
    static final class PingDrop extends ChannelInboundHandlerAdapter {

        @Override
        public void channelRead(final ChannelHandlerContext context, final Object message) {
            final Channel channel = context.channel();
            if ((message instanceof PingWebSocketFrame) && !channel.isWritable()) {
                ReferenceCountUtil.release(message);
            } else {
                context.fireChannelRead(message);
            }
        }
    }
}
