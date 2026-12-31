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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.ContinuationWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.SslHandler;
import io.netty.util.ReferenceCountUtil;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import net.haugr.eds.core.socket.SocketConnection;
import net.haugr.eds.core.socket.SocketTransportGuard.Ping;
import org.junit.jupiter.api.Test;

/**
 * <p>The ping of the stone and the stamp of the frames of the peer, on an embedded channel: a ping is written only to
 * a channel which is active and below its high water mark, and every frame which comes sets the time it was heard.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PongGuardTest {

    /** Stands for the handler of the library: the guard is put in front of the handler of this class. */
    private static final class FrameHandler extends ChannelDuplexHandler {

        private final List<Object> read = new ArrayList<>();
        private final StringBuilder decoded = new StringBuilder();

        @Override
        public void channelRead(final ChannelHandlerContext context, final Object message) {
            read.add(message);
            try {
                // Undertow decodes each fragment as soon as it arrives.
                if (message instanceof TextWebSocketFrame first) {
                    decoded.append(first.text());
                } else if (message instanceof ContinuationWebSocketFrame part) {
                    decoded.append(part.text());
                }
            } finally {
                ReferenceCountUtil.release(message);
            }
        }
    }

    private static EmbeddedChannel channel(final FrameHandler handler) {
        final EmbeddedChannel channel = new EmbeddedChannel();
        channel.pipeline().addLast("frames", handler);
        return channel;
    }

    @Test
    void testTextCutAtEveryByte() {
        checkCuts("😃aø€界😃ø\uFFFD".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void testTextCutInsideMalformedAndUnfinishedCharacters() {
        // Among them bytes which begin no character at all.
        checkCuts(new byte[] { (byte) 0xC2, 65, (byte) 0xFF, (byte) 0xF5, (byte) 0x80, (byte) 0xED, (byte) 0xA0, (byte) 0x80,
                (byte) 0x80, (byte) 0xE2, (byte) 0x82, (byte) 0xF0, (byte) 0x9F, (byte) 0x98 });
    }

    private static void checkCuts(final byte[] bytes) {
        final String expected = new String(bytes, StandardCharsets.UTF_8);
        for (int size = 1; size < bytes.length; size++) {
            final FrameHandler handler = new FrameHandler();
            final EmbeddedChannel channel = channel(handler);
            PongGuard.install(channel, FrameHandler.class.getName());
            try {
                for (int start = 0; start < bytes.length; start += size) {
                    final int length = Math.min(size, bytes.length - start);
                    final boolean last = start + length == bytes.length;
                    // A non-zero reader index and a direct buffer, as on a real channel.
                    final ByteBuf data = Unpooled.directBuffer(length + 1).writeByte(0).writeBytes(bytes, start, length).readerIndex(1);
                    final WebSocketFrame frame = start == 0 ? new TextWebSocketFrame(false, 0, data) : new ContinuationWebSocketFrame(last, 0, data);
                    channel.writeInbound(frame);
                    assertEquals(0, frame.refCnt());
                    assertEquals(frame.getClass(), handler.read.getLast().getClass());
                    if (!last) {
                        channel.writeInbound(new PingWebSocketFrame());
                        assertTrue(handler.read.getLast() instanceof PingWebSocketFrame);
                    }
                }
                assertEquals(expected, handler.decoded.toString(), "fragment size " + size);
            } finally {
                channel.finishAndReleaseAll();
            }
        }
    }

    /** The connection goes on without the handlers, if they can't be set: the session is none of the library, or its pipeline is another. */
    @Test
    void testAConnectionWhichCannotBeGuardedGoesOn() {
        assertDoesNotThrow(() -> new PongGuard().protect(null));

        final FrameHandler handler = new FrameHandler();
        final EmbeddedChannel channel = channel(handler);
        try {
            PongGuard.install(channel, "a handler which is not there");
            assertEquals(List.of("frames"), channel.pipeline().names().stream().filter(name -> name.startsWith("eds-") || name.equals("frames")).toList());
            channel.writeInbound(new TextWebSocketFrame("still read"));
            assertEquals("still read", handler.decoded.toString());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    void testTextWithAnEmptyContinuationAndThenBinary() {
        final FrameHandler handler = new FrameHandler();
        final EmbeddedChannel channel = channel(handler);
        PongGuard.install(channel, FrameHandler.class.getName());
        try {
            channel.writeInbound(new TextWebSocketFrame(false, 0, Unpooled.buffer().writeByte(0xC2)));
            assertTrue(handler.read.getFirst() instanceof TextWebSocketFrame);
            channel.writeInbound(new ContinuationWebSocketFrame(false, 0, Unpooled.buffer()));
            assertEquals("", handler.decoded.toString());
            channel.writeInbound(new ContinuationWebSocketFrame(true, 0, Unpooled.buffer().writeByte(0xA3)));
            assertEquals("£", handler.decoded.toString());

            channel.writeInbound(new BinaryWebSocketFrame(false, 0, Unpooled.buffer().writeByte(1)));
            channel.writeInbound(new ContinuationWebSocketFrame(false, 0, Unpooled.buffer().writeByte(0xC2)));
            channel.writeInbound(new ContinuationWebSocketFrame(true, 0, Unpooled.buffer().writeByte(0xA3)));
            // The test handler decodes continuations independently, even the binary ones.
            assertEquals("£\uFFFD\uFFFD", handler.decoded.toString());
            handler.read.forEach(frame -> assertEquals(0, ReferenceCountUtil.refCnt(frame)));
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    void testAPingIsWrittenToAnActiveWritableChannel() {
        final EmbeddedChannel channel = channel(new FrameHandler());
        assertEquals(Ping.SENT, PongGuard.ping(channel));
        assertTrue(channel.readOutbound() instanceof PingWebSocketFrame);
        assertNull(channel.readOutbound());
        channel.finishAndReleaseAll();
    }

    @Test
    void testAPingIsNotWrittenWhileTheChannelIsNotWritable() {
        final EmbeddedChannel channel = channel(new FrameHandler());
        channel.config().setWriteBufferWaterMark(new WriteBufferWaterMark(4, 8));
        channel.unsafe().outboundBuffer().addMessage(Unpooled.wrappedBuffer(new byte[64]), 64, channel.newPromise());
        assertFalse(channel.isWritable());
        assertEquals(Ping.UNWRITABLE, PongGuard.ping(channel));
        channel.finishAndReleaseAll();
    }

    @Test
    void testAPingIsNotWrittenToAClosedChannel() {
        final EmbeddedChannel channel = channel(new FrameHandler());
        channel.finishAndReleaseAll();
        assertEquals(Ping.UNWRITABLE, PongGuard.ping(channel));
    }

    @Test
    void testNothingIsHeardOfAChannelWithoutTheGuard() {
        assertEquals(SocketConnection.HEARD_UNSUPPORTED, PongGuard.lastHeard(new EmbeddedChannel()));
    }

    @Test
    void testEachKindOfFrameStampsTheTimeAndAPongIsNotPassedOn() {
        final FrameHandler handler = new FrameHandler();
        final EmbeddedChannel channel = channel(handler);
        PongGuard.install(channel, FrameHandler.class.getName());
        assertNotEquals(SocketConnection.HEARD_UNSUPPORTED, PongGuard.lastHeard(channel));
        PongGuard.backdate(channel, 1_000_000_000L);
        final long installed = PongGuard.lastHeard(channel);
        channel.writeInbound(new PongWebSocketFrame());
        final long afterPong = PongGuard.lastHeard(channel);
        assertTrue((afterPong - installed) > 0, "a pong is a frame which was heard");
        assertEquals(0, handler.read.size(), "and nothing behind the guard has a use for it");
        PongGuard.backdate(channel, 1_000_000_000L);
        final long moved = PongGuard.lastHeard(channel);
        channel.writeInbound(new TextWebSocketFrame("x"));
        assertTrue((PongGuard.lastHeard(channel) - moved) > 0);
        assertEquals(1, handler.read.size());
        channel.finishAndReleaseAll();
    }

    @Test
    void testAHastenedCloseDoesNotWaitForTheTlsOfAPeerWhichDoesNotRead() throws Exception {
        final TestCertificates.Made made = TestCertificates.ec("secp384r1", "SHA384withECDSA");
        final SslContext context = SslContextBuilder.forServer(made.certFile().toFile(), made.keyFile().toFile()).build();
        final BlockingQueue<Channel> secured = new LinkedBlockingQueue<>();
        try (NioEventLoopGroup loop = new NioEventLoopGroup(1); SSLSocket peer = (SSLSocket) trusting(made).createSocket()) {
            final Channel server = new ServerBootstrap().group(loop).channel(NioServerSocketChannel.class)
                    .childHandler(new ChannelInitializer<>() {
                        @Override
                        protected void initChannel(final Channel channel) {
                            final SslHandler tls = context.newHandler(channel.alloc());
                            tls.handshakeFuture().addListener(_ -> secured.add(channel));
                            channel.pipeline().addLast(tls);
                        }
                    }).bind(InetAddress.getLoopbackAddress(), 0).sync().channel();
            peer.setReceiveBufferSize(1024);
            peer.connect(server.localAddress());
            peer.startHandshake();
            final Channel channel = secured.poll(20, TimeUnit.SECONDS);
            assertNotNull(channel);
            final ChannelFuture sent = channel.writeAndFlush(Unpooled.wrappedBuffer(new byte[20 * 1024 * 1024]));

            PongGuard.hasten(channel);

            // Netty's own wait is 3 seconds.
            assertTrue(channel.close().await(2, TimeUnit.SECONDS), "the close waits behind what the peer does not read");
            assertFalse(sent.isSuccess());
        }
    }

    @Test
    void testAChannelWithoutTlsIsHastenedToo() {
        final EmbeddedChannel channel = channel(new FrameHandler());
        assertDoesNotThrow(() -> PongGuard.hasten(channel));
        channel.finishAndReleaseAll();
    }

    private static SSLSocketFactory trusting(final TestCertificates.Made made) throws GeneralSecurityException, IOException {
        final KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("stone", made.certificate());
        final TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        return context.getSocketFactory();
    }

    @Test
    void testAPingOfThePeerIsHeardEvenWhenTheDropOfTheGuardTakesIt() {
        final FrameHandler handler = new FrameHandler();
        final EmbeddedChannel channel = channel(handler);
        PongGuard.install(channel, FrameHandler.class.getName());
        // The channel holds more than it takes: the guard drops the ping which would be answered.
        channel.config().setWriteBufferWaterMark(new WriteBufferWaterMark(4, 8));
        channel.unsafe().outboundBuffer().addMessage(Unpooled.wrappedBuffer(new byte[64]), 64, channel.newPromise());
        assertFalse(channel.isWritable());
        PongGuard.backdate(channel, 1_000_000_000L);
        final long installed = PongGuard.lastHeard(channel);
        channel.writeInbound(new PingWebSocketFrame());
        assertTrue((PongGuard.lastHeard(channel) - installed) > 0, "a ping from the peer counts as a sign of life, dropped or not");
        assertEquals(0, handler.read.size(), "and the library does not get the ping");
        channel.finishAndReleaseAll();
    }
}
