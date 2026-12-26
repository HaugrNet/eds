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

import io.netty.bootstrap.ChannelInitializerExtension;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ServerChannel;
import io.netty.handler.codec.http.DefaultHttpHeadersFactory;
import io.netty.handler.codec.http.HttpDecoderConfig;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpHeadersFactory;
import io.netty.handler.codec.http.HttpRequestDecoder;
import io.netty.handler.codec.http.TooLongHttpHeaderException;
import io.vertx.core.http.HttpServerOptions;
import io.vertx.core.http.impl.HttpUtils;
import io.vertx.core.http.impl.headers.HeadersMultiMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <p>Takes at most {@value #MAX_HEADERS} headers with a request, and as many trailers behind its body. The HTTP layer holds a head
 * until it is complete, before any other code of the stone sees the connection, and limits only its size: thousands of tiny headers
 * fit, and each is an object. One header too many is answered 431, one trailer too many ends the connection, both at once.</p>
 *
 * <p>Netty calls this extension for each connection it accepts ({@link HeadGuardStart} makes sure of it). At the first bytes in
 * clear text (with TLS, behind the handler which decrypts) the decoder of Vert.x is replaced by the one of Netty with the same
 * sizes, whose headers count themselves, and {@link OneAtATime} is put before the HTTP layer. Later is too late, as a head may be
 * under way. A connection which has no such decoder then is left alone: that is the management port in clear text, where no limit of
 * the stone holds.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class HeadGuard extends ChannelInitializerExtension {

    /** The most headers of a request, and the most trailers. A browser with proxies in front of the stone needs less than half. */
    static final int MAX_HEADERS = 100;

    // The names Vert.x gives its handlers; the tests fail if they change.
    private static final String DECODER = "httpDecoder";
    private static final String TLS = "ssl";
    private static final String HTTP = "handler";

    /** How many listeners Netty has told this class of, which shows whether it calls it. */
    static final AtomicInteger LISTENERS = new AtomicInteger();
    // Netty makes the instance of this class, so what the start tells it is kept here; until then it is what Vert.x has by default.
    private static final AtomicReference<HttpDecoderConfig> DECODING = new AtomicReference<>(decoding(new HttpServerOptions()));

    /** Asked by the decoder for the headers of each request, with one method for both questions. */
    private interface Counted extends HttpHeadersFactory {

        @Override
        default HttpHeaders newEmptyHeaders() {
            return newHeaders();
        }
    }

    /** One header more. Code which sets a header later adds to the count as well, as quarkus.http.proxy.proxy-address-forwarding would (off here). */
    private static void count(final AtomicInteger headers) {
        if (headers.incrementAndGet() > MAX_HEADERS) {
            throw new TooLongHttpHeaderException("More than " + MAX_HEADERS + " headers.");
        }
    }

    /** The headers as Vert.x makes them, with its check of each. */
    private static HttpHeaders headers() {
        final AtomicInteger headers = new AtomicInteger();

        return new HeadersMultiMap((name, value) -> {
            HttpUtils.validateHeader(name, value);
            count(headers);
        });
    }

    /** The trailers as Netty makes them; its check of a name is called here, as the one which is set takes its place. */
    private static HttpHeaders trailers() {
        final AtomicInteger headers = new AtomicInteger();
        final DefaultHttpHeadersFactory netty = DefaultHttpHeadersFactory.trailersFactory();

        return netty.withNameValidator(name -> {
            count(headers);
            netty.getNameValidator().validateName(name);
        }).newHeaders();
    }

    private static HttpDecoderConfig decoding(final HttpServerOptions options) {
        return new HttpDecoderConfig()
                .setMaxInitialLineLength(options.getMaxInitialLineLength())
                .setMaxHeaderSize(options.getMaxHeaderSize())
                .setMaxChunkSize(options.getMaxChunkSize())
                .setInitialBufferSize(options.getDecoderInitialBufferSize())
                .setHeadersFactory((Counted) HeadGuard::headers)
                .setTrailersFactory((Counted) HeadGuard::trailers);
    }

    /** Sets the sizes of a head to those of the HTTP layer, which are the same for all of its ports. */
    static void sizes(final HttpServerOptions options) {
        DECODING.set(decoding(options));
    }

    @Override
    public void postInitializeServerListenerChannel(final ServerChannel channel) {
        LISTENERS.incrementAndGet();
    }

    @Override
    public void postInitializeServerChildChannel(final Channel channel) {
        channel.pipeline().addLast(new FirstBytes(false));
    }

    /** Waits for the first bytes of a connection, puts the counting decoder and {@link OneAtATime} in and takes itself out. */
    private static final class FirstBytes extends ChannelInboundHandlerAdapter {

        private final boolean decrypted;

        private FirstBytes(final boolean decrypted) {
            this.decrypted = decrypted;
        }

        @Override
        public void channelRead(final ChannelHandlerContext context, final Object message) {
            final ChannelPipeline pipeline = context.pipeline();
            if (!decrypted && (pipeline.get(TLS) != null)) {
                pipeline.addAfter(TLS, null, new FirstBytes(true));
            } else if (pipeline.get(DECODER) != null) {
                pipeline.replace(DECODER, DECODER, new HttpRequestDecoder(DECODING.get()));
                pipeline.addBefore(HTTP, null, new OneAtATime());
            }
            // Out before the bytes go on: they may make the HTTP layer clear the pipeline (an upgrade on the management port).
            pipeline.remove(this);
            context.fireChannelRead(message);
        }
    }
}
