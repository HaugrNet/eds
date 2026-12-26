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
import io.netty.buffer.Unpooled;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.buffer.impl.BufferImpl;
import io.vertx.core.http.HttpHeaders;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.nio.ByteBuffer;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.services.SpecificationService;
import net.haugr.eds.core.status.StatusCollector;

/**
 * <p>Answers {@code GET /api/v1/openapi.json} in front of JAX-RS. The contract is large and nobody needs an account for it. As the
 * answer of an endpoint it was copied for each request, outside of the heap, and the copy stayed until the client had read it.
 * Here all answers are sent from one buffer, on the event loop, so a client which does not read costs neither a copy nor a
 * worker. The answer has the headers of {@link SpecificationService}, which still answers HEAD; the {@code Accept} header is not
 * looked at.</p>
 *
 * <p>Only slices of the buffer may be written, never the buffer itself. A slice makes a view of its own for each write, so several
 * event loops can write at the same time; the buffer keeps one view, which they would share.</p>
 *
 * <p>A piece is written only when the connection has room, and each in a task of its own. While the HTTP layer reads from a
 * connection it holds back what is written, and over TLS it tells only in a later task that the connection is full: written in
 * one go, all of the contract would seem to have room.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class SpecificationRoute {

    // After every other route filter of this module, so the source, the transport, the headers and the body are checked as before.
    private static final int PRIORITY = 500;
    private static final int PIECE = 16 * 1024;
    private static final String PATH = Constants.REST_API + Constants.REST_SPECIFICATION;
    private static final ByteBuf CONTRACT = shared(SpecificationService.contract());

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(SpecificationRoute::check, PRIORITY);
    }

    private static ByteBuf shared(final ByteBuffer contract) {
        return Unpooled.unreleasableBuffer(Unpooled.directBuffer(contract.remaining()).writeBytes(contract));
    }

    private static void check(final RoutingContext context) {
        final String path = context.normalizedPath();
        if ((context.request().method() == HttpMethod.GET) && (PATH.equals(path) || (PATH + '/').equals(path))) {
            // Quarkus throws a body away when the answer has ended: too late for a client which sends all of it before it reads.
            context.request().resume();
            final HttpServerResponse response = context.response()
                    .putHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                    .putHeader(HttpHeaders.CONTENT_LENGTH, Integer.toString(CONTRACT.readableBytes()))
                    .putHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
            BodyLimit.addCors(context.request().getHeader(HttpHeaders.ORIGIN), response);
            // Counted here and without a time: how long the client takes to read is not the time of the stone.
            StatusCollector.getInstance().request(0, false, 0, CONTRACT.readableBytes());
            send(context, 0);
        } else {
            context.next();
        }
    }

    private static void send(final RoutingContext context, final int from) {
        context.vertx().runOnContext(_ -> write(context, from));
    }

    /** Writes the piece at the position, now or when the connection has room again, and leaves the next to another task. */
    private static void write(final RoutingContext context, final int from) {
        final HttpServerResponse response = context.response();
        final int length = Math.min(PIECE, CONTRACT.readableBytes() - from);
        if (!response.closed()) {
            if (response.writeQueueFull()) {
                response.drainHandler(_ -> {
                    // Once only: it may be told twice that there is room, and the piece would be sent twice.
                    response.drainHandler(null);
                    send(context, from);
                });
            } else if (length > 0) {
                response.write(BufferImpl.buffer(CONTRACT.slice(from, length)));
                send(context, from + length);
            } else {
                response.end();
            }
        }
    }
}
