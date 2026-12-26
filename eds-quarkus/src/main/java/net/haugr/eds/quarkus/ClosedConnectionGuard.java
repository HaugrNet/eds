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
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.net.impl.ConnectionBase;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * <p>Ends a request which begins when its connection is already closed. A client may send several requests on one connection
 * without waiting for the answers. When the connection closes, the HTTP layer (Vert.x 4.5.38) tells only the answer under way,
 * and then starts the requests which wait behind it, one after the other. Their answers can never be written and are never told
 * of the close, so each worker thread which writes one would wait for good.</p>
 *
 * <p>Such a request reaches no other filter and no endpoint, also when it would write something. It is ended, not dropped, as
 * the end lets the HTTP layer count it out, for the stop of the stone, and start the next one. That is done in a task of its
 * own, or each request would be started within the one before and a long queue would fill the stack. Its status is 503, which
 * nobody receives, so that an access log does not tell it as done.</p>
 *
 * <p>The state of the channel is asked, as the answer itself does not say that the connection is closed. The class of the HTTP
 * layer which gives the channel is an internal one, there is no public way to it. This filter and the close run on the same
 * event loop, and the channel is inactive before the close is told, so a request which passes is the one which is told.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class ClosedConnectionGuard {

    // Before every other route filter of this module, so a request of a closed connection takes nothing.
    private static final int PRIORITY = 2700;
    private static final int SERVICE_UNAVAILABLE = 503;

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(ClosedConnectionGuard::check, PRIORITY);
    }

    private static void check(final RoutingContext context) {
        final Channel channel = ((ConnectionBase) context.request().connection()).channel();
        if (channel.isActive()) {
            context.next();
        } else {
            // Set here, as the close may be told, and the request counted out, before the task runs.
            context.response().setStatusCode(SERVICE_UNAVAILABLE);
            channel.eventLoop().execute(() -> context.response().end());
        }
    }
}
