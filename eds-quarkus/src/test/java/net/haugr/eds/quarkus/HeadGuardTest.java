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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.bootstrap.ChannelInitializerExtension;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.TooLongHttpHeaderException;
import io.netty.util.ReferenceCountUtil;
import io.vertx.core.http.HttpServerOptions;
import io.vertx.core.http.impl.VertxHttpRequestDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

/**
 * The limit on the number of headers when a head comes in pieces, on a channel without a network, so that each piece is one read:
 * the first piece ends anywhere, and the limit holds for the whole head.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class HeadGuardTest {

    private static final String DECODER = "httpDecoder";
    private static final String FIRST = "GET / HTTP/1.1\r\nHost: a\r\n";
    private static final String ONE = "X: y\r\n";
    private static final String ALLOWED = FIRST + ONE.repeat(99) + "\r\n";
    private static final String TOO_MANY = FIRST + ONE.repeat(100) + "\r\n";

    static List<ChannelInitializerExtension> loaded() {
        return ServiceLoader.load(ChannelInitializerExtension.class).stream().map(ServiceLoader.Provider::get).toList();
    }

    /** A connection as Netty makes it: first the extensions, then the handlers of the HTTP layer. */
    private static EmbeddedChannel connection() {
        final EmbeddedChannel channel = new EmbeddedChannel();
        loaded().forEach(extension -> extension.postInitializeServerChildChannel(channel));
        channel.pipeline().addLast(DECODER, new VertxHttpRequestDecoder(new HttpServerOptions()));
        channel.pipeline().addLast("handler", new ChannelInboundHandlerAdapter());

        return channel;
    }

    /** The request which came of the pieces; what follows it is let go. */
    private static HttpRequest request(final String... pieces) {
        final EmbeddedChannel channel = connection();
        try {
            for (final String piece : pieces) {
                channel.writeInbound(Unpooled.copiedBuffer(piece, StandardCharsets.US_ASCII));
            }
            return assertInstanceOf(HttpRequest.class, channel.readInbound());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    private static void assertServed(final HttpRequest request, final String how) {
        assertTrue(request.decoderResult().isSuccess(), how);
        assertEquals(100, request.headers().entries().size(), how);
        assertEquals("a", request.headers().get("Host"), how);
    }

    private static void assertRefused(final HttpRequest request, final String how) {
        assertInstanceOf(TooLongHttpHeaderException.class, request.decoderResult().cause(), how);
    }

    /** Netty calls whatever is listed for it, so another library which brings one would change every connection of the stone. */
    @Test
    void testTheOnlyExtensionOfNettyIsOurs() {
        assertEquals(List.of("net.haugr.eds.quarkus.HeadGuard"), loaded().stream().map(extension -> extension.getClass().getName()).toList());
    }

    @Test
    void testTheLimitHoldsWhereverTheFirstPieceEnds() {
        for (int end = 1; end < 40; end++) {
            final String how = "first piece of " + end;
            assertServed(request(ALLOWED.substring(0, end), ALLOWED.substring(end)), how);
            assertRefused(request(TOO_MANY.substring(0, end), TOO_MANY.substring(end)), how);
        }
    }

    @Test
    void testTheLimitHoldsForAHeadWhichComesByteByByte() {
        assertServed(request(ALLOWED.split("")), "allowed");
        assertRefused(request(TOO_MANY.split("")), "too many");
    }

    /** A connection whose first bytes are not for the decoder of HTTP/1.1, as on the management port, is left alone. */
    @Test
    void testAConnectionWithoutTheDecoderIsLeftAlone() {
        final EmbeddedChannel channel = connection();
        channel.pipeline().remove(DECODER);
        final int handlers = channel.pipeline().names().size();

        channel.writeInbound(Unpooled.copiedBuffer("any", StandardCharsets.US_ASCII));

        final Object passed = channel.readInbound();
        assertEquals("any", assertInstanceOf(ByteBuf.class, passed).toString(StandardCharsets.US_ASCII));
        ReferenceCountUtil.release(passed);
        assertNull(channel.pipeline().get(DECODER));
        // The handler of the limit took itself out, and nothing else came in.
        assertEquals(handlers - 1, channel.pipeline().names().size());
        channel.finishAndReleaseAll();
    }
}
