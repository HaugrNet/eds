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

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.Context;
import io.vertx.core.Vertx;
import io.vertx.core.net.impl.ConnectionBase;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A filter of the tests, before every other one: it counts the requests which begin, and holds one until the test lets it go on, so
 * that others can come behind an answer which is under way. A request says by a header which of the two it wants.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
class HeldRequests {

    static final String HELD = "X-Test-Held: yes\r\n";
    static final String COUNTED = "X-Test-Counted: yes\r\n";

    private static final int PRIORITY = 2900;

    /** A request which is held, and the bytes which its connection has received since. */
    record Held(RoutingContext request, Context context, Channel channel, AtomicLong received) {

        /** Lets the request go on. */
        void release() {
            context.runOnContext(_ -> request.next());
        }

        /** Waits until all that the connection has to do by now is done. */
        void settle() throws InterruptedException, ExecutionException, TimeoutException {
            channel.eventLoop().submit(() -> { }).get(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    private final AtomicReference<Held> held = new AtomicReference<>();
    private final AtomicInteger begun = new AtomicInteger();
    private final List<Channel> channels = new CopyOnWriteArrayList<>();

    void register(@Observes final Filters filters) {
        filters.register(context -> {
            final Channel channel = ((ConnectionBase) context.request().connection()).channel();
            if (context.request().getHeader("X-Test-Counted") != null) {
                begun.incrementAndGet();
                channels.add(channel);
            }
            if (context.request().getHeader("X-Test-Held") == null) {
                context.next();
            } else {
                final AtomicLong received = new AtomicLong();
                channel.pipeline().addFirst(new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRead(final ChannelHandlerContext to, final Object message) {
                        received.addAndGet(((ByteBuf) message).readableBytes());
                        to.fireChannelRead(message);
                    }
                });
                held.set(new Held(context, Vertx.currentContext(), channel, received));
            }
        }, PRIORITY);
    }

    /** The next request which is held; waits for it. */
    Held next() {
        BodyTestSupport.waitFor(() -> held.get() != null);

        return held.getAndSet(null);
    }

    /** How many of the counted requests have begun since the last call. */
    int begun() {
        return begun.getAndSet(0);
    }

    /** Waits until all that the connections of the counted requests have to do by now is done. */
    void settle() throws InterruptedException, ExecutionException, TimeoutException {
        for (final Channel channel : channels) {
            channel.eventLoop().submit(() -> { }).get(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        }
        channels.clear();
    }
}
