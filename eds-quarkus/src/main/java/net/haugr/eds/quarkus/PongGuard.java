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
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.ssl.SslHandler;
import io.netty.util.AttributeKey;
import io.netty.util.ReferenceCountUtil;
import io.undertow.websockets.UndertowSession;
import jakarta.websocket.Session;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.socket.SocketConnection;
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
    private static final String STAMP_NAME = "eds-heard-stamp";
    private static final AttributeKey<Heard> HEARD = AttributeKey.valueOf("eds.heard");

    @Override
    public void protect(final Session session) {
        try {
            install(((UndertowSession) session).getChannel());
        } catch (RuntimeException e) {
            LOGGER.warn("The ping guard could not be set: pings are answered without a bound: {}", e.getMessage());
        }
    }

    /** Puts the stamp and the drop in front of the library's frame handler of the channel. */
    static void install(final Channel channel) {
        install(channel, FRAME_HANDLER);
    }

    /** The same, with the class name of the handler to go in front of, which a test names. */
    static void install(final Channel channel, final String frameHandler) {
        final ChannelPipeline pipeline = channel.pipeline();
        for (final Map.Entry<String, ChannelHandler> entry : pipeline) {
            if (frameHandler.equals(entry.getValue().getClass().getName())) {
                // The stamp first, so that it sees every frame, also a ping which the next handler drops.
                final Heard heard = new Heard();
                channel.attr(HEARD).set(heard);
                pipeline.addBefore(entry.getKey(), STAMP_NAME, new HeardStamp(heard));
                pipeline.addBefore(entry.getKey(), NAME, new PingDrop());
                return;
            }
        }
        if (NOT_FOUND_WARNED.compareAndSet(false, true)) {
            LOGGER.warn("The frame handler of the WebSocket library was not found: pings are answered without a bound.");
        }
    }

    /**
     * Sends a ping, only while the channel is active and writable: the library's own ping is an unbounded
     * {@code writeAndFlush}, so it is gated here, as {@link PingDrop} gates the pongs.
     */
    @Override
    public Ping ping(final Session session) {
        try {
            return ping(((UndertowSession) session).getChannel());
        } catch (ClassCastException | NoClassDefFoundError _) {
            return Ping.UNSUPPORTED;
        } catch (RuntimeException e) {
            LOGGER.debug("A ping could not be sent: {}", e.getMessage());
            return Ping.FAILED;
        }
    }

    /** The gate: written only to an active channel below its high water mark. */
    static Ping ping(final Channel channel) {
        if (!channel.isActive() || !channel.isWritable()) {
            return Ping.UNWRITABLE;
        }
        channel.writeAndFlush(new PingWebSocketFrame());
        return Ping.SENT;
    }

    @Override
    public long lastHeard(final Session session) {
        try {
            return lastHeard(((UndertowSession) session).getChannel());
        } catch (RuntimeException | NoClassDefFoundError _) {
            return SocketConnection.HEARD_UNSUPPORTED;
        }
    }

    static long lastHeard(final Channel channel) {
        final Heard heard = channel.attr(HEARD).get();
        return (heard == null) ? SocketConnection.HEARD_UNSUPPORTED : heard.nanos.get();
    }

    @Override
    public void hasten(final Session session) {
        try {
            hasten(((UndertowSession) session).getChannel());
        } catch (RuntimeException | NoClassDefFoundError e) {
            LOGGER.debug("The TLS of a channel is not hastened: {}", e.getMessage());
        }
    }

    /**
     * With TLS on the stone the close of a channel waits 3 seconds for its close_notify to be sent, behind what the
     * peer does not read. The least wait is a millisecond: 0 is no limit.
     */
    static void hasten(final Channel channel) {
        final SslHandler tls = channel.pipeline().get(SslHandler.class);
        if (tls != null) {
            tls.setCloseNotifyFlushTimeoutMillis(1);
        }
    }

    /** For the tests: the time of the last frame is moved back, so that a later frame is seen to move it without a wait. */
    static void backdate(final Channel channel, final long nanos) {
        final Heard heard = channel.attr(HEARD).get();
        heard.nanos.addAndGet(-nanos);
    }

    /** The nanoseconds at which a frame last came on the channel; set when the guard is, and by each frame. */
    static final class Heard {

        private final AtomicLong nanos = new AtomicLong(System.nanoTime());
    }

    /**
     * Stamps the time of any frame which comes (text, binary, ping, pong), and takes the pongs: nothing after it has a
     * use for one, so each is released here and costs no task. It runs on the event loop of the connection, before the
     * library's handler.
     */
    static final class HeardStamp extends ChannelInboundHandlerAdapter {

        private final Heard heard;

        HeardStamp(final Heard heard) {
            this.heard = heard;
        }

        @Override
        public void channelRead(final ChannelHandlerContext context, final Object message) {
            heard.nanos.set(System.nanoTime());
            if (message instanceof PongWebSocketFrame) {
                ReferenceCountUtil.release(message);
            } else {
                context.fireChannelRead(message);
            }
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
