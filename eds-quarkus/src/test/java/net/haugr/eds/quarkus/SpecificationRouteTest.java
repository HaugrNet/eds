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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.Handler;
import io.vertx.core.MultiMap;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.ext.web.RoutingContext;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.function.UnaryOperator;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.services.SpecificationService;
import org.junit.jupiter.api.Test;

/**
 * What the route does with a connection which is full now and then, played by the test: a real one can't be told when to be.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SpecificationRouteTest {

    private static final int PIECES_WITH_ROOM = 3;

    private final Queue<Handler<?>> tasks = new ArrayDeque<>();
    private final Buffer sent = Buffer.buffer();
    private Handler<?> room = null;
    private int pieces = 0;
    private boolean full = false;
    private boolean closed = false;
    private boolean ended = false;
    private boolean bodyTaken = false;

    /** The HTTP layer can tell twice that the connection has room, as it learns of it in two ways. */
    @Test
    void testAClientGetsEachPieceOnceThoughTheRoomIsToldTwice() {
        final byte[] contract = new byte[SpecificationService.contract().remaining()];
        SpecificationService.contract().get(contract);

        ask();
        int waits = 0;
        while (!ended) {
            assertNotNull(room, "Nobody waits for room, and the answer has not ended.");
            full = false;
            tellRoom();
            tellRoom();
            runTasks();
            waits++;
        }

        assertTrue(waits > 1, "The connection was never full.");
        assertEquals(contract.length, sent.length());
        assertArrayEquals(contract, sent.getBytes());
    }

    /** A client which sends all of its body before it reads would wait for the stone, and the stone for the client. */
    @Test
    void testTheBodyIsTakenWhileTheAnswerWaits() {
        ask();

        assertFalse(ended, "The answer did not wait, so this shows nothing.");
        assertTrue(bodyTaken);
    }

    /** Whoever ends the answer of a closed connection makes the HTTP layer begin the request which waits behind it. */
    @Test
    void testNothingIsWrittenOrEndedWhenTheClientHasLeft() {
        ask();
        final int before = sent.length();
        assertTrue((before > 0) && (before < SpecificationService.contract().remaining()), "No piece waits, so this shows nothing.");

        closed = true;
        full = false;
        tellRoom();
        runTasks();

        assertEquals(before, sent.length());
        assertFalse(ended);
    }

    private void ask() {
        final Filters filters = new Filters();
        new SpecificationRoute().register(filters);
        filters.getFilters().getFirst().getHandler().handle(context());
        runTasks();
    }

    private void tellRoom() {
        if (room != null) {
            room.handle(null);
        }
    }

    private void runTasks() {
        while (!tasks.isEmpty()) {
            tasks.remove().handle(null);
        }
    }

    private RoutingContext context() {
        final HttpServerRequest request = proxy(HttpServerRequest.class, Map.of("method", _ -> HttpMethod.GET, "resume", _ -> bodyTaken = true));
        final Vertx vertx = proxy(Vertx.class, Map.of("runOnContext", argument -> tasks.add((Handler<?>) argument)));
        final HttpServerResponse response = proxy(HttpServerResponse.class, Map.of(
                "closed", _ -> closed,
                "headers", _ -> MultiMap.caseInsensitiveMultiMap(),
                "writeQueueFull", _ -> full,
                "drainHandler", argument -> room = (Handler<?>) argument,
                "write", argument -> written((Buffer) argument),
                "end", _ -> end()));
        return proxy(RoutingContext.class, Map.of("normalizedPath", _ -> Constants.REST_API + Constants.REST_SPECIFICATION,
                "request", _ -> request, "response", _ -> response, "vertx", _ -> vertx));
    }

    private Object written(final Buffer piece) {
        sent.appendBuffer(piece);
        pieces++;
        full = (pieces % PIECES_WITH_ROOM) == 0;
        return null;
    }

    private Object end() {
        ended = true;
        return null;
    }

    /** Answers the methods which are named; one which gives back what it was called on does so, and any other gives null. */
    private static <T> T proxy(final Class<T> type, final Map<String, UnaryOperator<Object>> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (made, called, args) -> {
            final UnaryOperator<Object> answer = answers.get(called.getName());
            final Object given = (answer == null) ? null : answer.apply((args == null) ? null : args[0]);
            return called.getReturnType().isInstance(made) ? made : given;
        }));
    }
}
