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

import io.vertx.core.Handler;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.ext.web.RoutingContext;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What {@link SourceFilter} does to have an action run when a request ends, with the context and the response of the request
 * stood in for: the action is registered first, and then run at once if the response was closed or ended before, as a handler which is
 * added to such a response is never called.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SourceFilterEndTest {

    /** A response which tells whether it was closed and whether it ended, and says it was asked. */
    private static HttpServerResponse response(final boolean closed, final boolean ended, final List<String> events) {
        return (HttpServerResponse) Proxy.newProxyInstance(SourceFilterEndTest.class.getClassLoader(), new Class<?>[] { HttpServerResponse.class },
                (proxy, method, args) -> {
                    events.add(method.getName());
                    return switch (method.getName()) {
                        case "closed" -> closed;
                        case "ended" -> ended;
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
    }

    /** A context which keeps the handlers it was given, and says so in the events; the registration fails with the given exception, if any. */
    private static RoutingContext context(final HttpServerResponse response, final List<Handler<?>> handlers, final List<String> events,
                                          final IllegalStateException failure) {
        return (RoutingContext) Proxy.newProxyInstance(SourceFilterEndTest.class.getClassLoader(), new Class<?>[] { RoutingContext.class },
                (proxy, method, args) -> {
                    if ("addEndHandler".equals(method.getName())) {
                        events.add("registered");
                        if (failure != null) {
                            throw failure;
                        }
                        handlers.add((Handler<?>) args[0]);
                        return 0;
                    }
                    if ("response".equals(method.getName())) {
                        return response;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void testAResponseWhichIsOpenGetsTheHandlerAndTheActionDoesNotRun() {
        final List<Handler<?>> handlers = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final RoutingContext context = context(response(false, false, events), handlers, events, null);

        SourceFilter.onEnd(context, () -> events.add("ran"));

        assertEquals(List.of("registered", "closed", "ended"), events);
        assertEquals(1, handlers.size());
        // The end of the response, as Vert.x calls it.
        handlers.getFirst().handle(null);
        assertEquals(List.of("registered", "closed", "ended", "ran"), events);
    }

    @Test
    void testAResponseWhichWasClosedBeforeRunsTheActionAtOnceAfterTheRegistration() {
        final List<Handler<?>> handlers = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final RoutingContext context = context(response(true, false, events), handlers, events, null);

        SourceFilter.onEnd(context, () -> events.add("ran"));

        // Registered first: a close between the registration and the look is the handler's.
        assertEquals(List.of("registered", "closed", "ran"), events);
    }

    @Test
    void testAResponseWhichEndedBeforeRunsTheActionAtOnce() {
        final List<String> events = new ArrayList<>();
        final RoutingContext context = context(response(false, true, events), new ArrayList<>(), events, null);

        SourceFilter.onEnd(context, () -> events.add("ran"));

        assertEquals(List.of("registered", "closed", "ended", "ran"), events);
    }

    @Test
    void testAResponseWhichRefusesTheHandlerRunsTheActionAtOnce() {
        final List<String> events = new ArrayList<>();
        final RoutingContext context = context(response(false, false, events), new ArrayList<>(), events, new IllegalStateException("The response ended."));

        SourceFilter.onEnd(context, () -> events.add("ran"));

        assertEquals(List.of("registered", "ran"), events);
    }
}
