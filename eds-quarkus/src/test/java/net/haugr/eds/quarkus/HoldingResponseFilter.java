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

import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.net.impl.ConnectionBase;
import io.vertx.ext.web.RoutingContext;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.haugr.eds.core.source.RequestFacts;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;
import org.jboss.resteasy.reactive.server.core.CurrentRequestManager;
import org.jboss.resteasy.reactive.server.core.ResteasyReactiveRequestContext;

/**
 * Holds the worker of a request which asks for it, after its answer is ready and before it is written, and tells in a header of
 * every such answer whose request it was, as the core told the HTTP layer. A request without the headers isn't touched.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class HoldingResponseFilter {

    /** The header which makes the filter hold the worker, until {@link #letGo()}. */
    static final String HOLD = "X-Eds-Test-Hold";
    /** The header which asks for the Member, and which has its ID in the answer. */
    static final String MEMBER = "X-Eds-Test-Member";

    /** The header which holds the thread of the connection instead, until {@link #letGo()}, so that the worker is done before it. */
    static final String HOLD_CONNECTION = "X-Eds-Test-Hold-Connection";

    private static final AtomicReference<CountDownLatch> GATE = new AtomicReference<>(new CountDownLatch(1));
    private static final AtomicReference<HttpServerResponse> HELD = new AtomicReference<>();
    private static final AtomicBoolean DONE = new AtomicBoolean();

    /**
     * Holds the worker, or tells the Member.
     *
     * @param request  The request
     * @param response The response, which is not written yet
     * @throws InterruptedException If the worker is interrupted while it is held
     */
    @ServerResponseFilter
    public void hold(final ContainerRequestContext request, final ContainerResponseContext response) throws InterruptedException {
        if (request.getHeaderString(MEMBER) != null) {
            response.getHeaders().putSingle(MEMBER, RequestFacts.current().memberId());
        }
        if (request.getHeaderString(HOLD) != null) {
            holdHere();
        }
        if (request.getHeaderString(HOLD_CONNECTION) != null) {
            final ResteasyReactiveRequestContext handled = CurrentRequestManager.get();
            final CountDownLatch gate = GATE.get();
            // After the callbacks of the stone, which were registered before.
            handled.registerCompletionCallback(_ -> DONE.set(true));
            ((ConnectionBase) handled.serverRequest().unwrap(RoutingContext.class).request().connection()).channel().eventLoop()
                    .submit(() -> gate.await(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** Whether the worker of an answer whose connection is held is done. */
    static boolean isDone() {
        return DONE.get();
    }

    /** Holds the worker which calls it, until {@link #letGo()}. */
    static void holdHere() throws InterruptedException {
        HELD.set(CurrentRequestManager.get().serverRequest().unwrap(RoutingContext.class).response());
        if (!GATE.get().await(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS)) {
            throw new IllegalStateException("The test did not let the worker go.");
        }
    }

    /** Whether a worker is held. */
    static boolean isHolding() {
        return HELD.get() != null;
    }

    /** Whether the stone knows that the client of the held answer has left. */
    static boolean isClosed() {
        return HELD.get().closed();
    }

    /** Lets the worker go on, and holds the next one again. */
    static void letGo() {
        HELD.set(null);
        DONE.set(false);
        GATE.getAndSet(new CountDownLatch(1)).countDown();
    }
}
