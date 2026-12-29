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
package net.haugr.eds.core.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.core.StreamingOutput;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.source.RequestEnd;
import net.haugr.eds.core.source.RequestFacts;
import net.haugr.eds.core.status.StatusCollector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What the filter counts, and when (STATUS.md): an answer when it is made, a
 * download when its request has ended.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StatusFilterTest {

    private static final StreamingOutput CONTENT = _ -> { };

    private final StatusFilter filter = new StatusFilter();
    private final List<Runnable> ends = new ArrayList<>();
    private final Map<String, Object> properties = new HashMap<>();
    private final ContainerRequestContext request = request();

    @BeforeEach
    void start() {
        StatusCollector.getInstance().reset();
        RequestEnd.install(ends::add);
        filter.filter(request);
    }

    @AfterEach
    void stop() {
        RequestEnd.install(null);
        RequestFacts.install(null);
        StatusCollector.getInstance().reset();
    }

    @Test
    void testAnAnswerIsCountedAtOnce() {
        filter.filter(request, response(200, new EDSResponse()));
        assertCounted(1, 0, 1000);

        // The JSON API tells a failure in the body.
        filter.filter(request, response(200, new EDSResponse(ReturnCode.IDENTIFICATION_WARNING, "Not found.")));
        assertCounted(1, 1, 1000);
        filter.filter(request, response(404, null));
        assertCounted(1, 1, 1000);
        assertEquals(0, ends.size());
    }

    @Test
    void testAnAnswerWithoutAStartTakesNoTime() {
        properties.clear();
        filter.filter(request, response(200, null));
        final Map<String, Double> values = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getValues();
        assertEquals(List.of(1.0, 0.0), List.of(values.get("requests"), values.get("requestMillisMax")));
    }

    @Test
    void testTheTimeOfADownloadIsThatUntilItsSendingBegan() {
        final long before = System.nanoTime();
        properties.put("eds.status.started", before - TimeUnit.SECONDS.toNanos(5));
        filter.filter(request, response(200, CONTENT));
        final double atMost = 5000 + ((System.nanoTime() - before) / 1_000_000.0);
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
        ends.getFirst().run();

        final double millis = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getValues().get("requestMillisMax");
        assertTrue((millis >= 5000) && (millis <= atMost), millis + " of at most " + atMost);
    }

    @Test
    void testADownloadIsCountedOnceWhenItHasEnded() {
        filter.filter(request, response(200, CONTENT));
        assertCounted(0, 0, 0);

        // The end can be told twice.
        ends.getFirst().run();
        ends.getFirst().run();
        assertCounted(1, 0, 1000);
    }

    @Test
    void testADownloadWhichIsRefusedBeforeItsFirstByteIsCountedOnceAsFailed() {
        filter.filter(request, response(200, CONTENT));
        filter.filter(request, response(503, new EDSResponse(ReturnCode.SERVICE_BUSY, "Try again.")));
        assertCounted(0, 0, 0);
        assertEquals(1, ends.size());

        ends.getFirst().run();
        assertCounted(1, 1, 1000);
    }

    /** The account is in the sample of its request, also if that is counted long after it was authenticated. */
    @Test
    void testTheAccountOfARequestIsCountedWithIt() {
        final RequestFacts facts = new RequestFacts();
        RequestFacts.install(() -> facts);
        assertFalse(facts.isCountedWithItsAnswer());
        filter.filter(request);
        assertTrue(facts.isCountedWithItsAnswer());
        facts.member(7L);

        filter.filter(request, response(200, CONTENT));
        assertEquals(List.of(0.0, 0.0), requestsAndAccounts());
        ends.getFirst().run();
        assertEquals(List.of(1.0, 1.0), requestsAndAccounts());

        // Two requests of one account, and one of nobody.
        properties.remove("eds.status.download");
        filter.filter(request, response(200, null));
        filter.filter(request, response(404, null));
        facts.member(RequestFacts.NO_MEMBER);
        filter.filter(request, response(200, null));
        assertEquals(List.of(3.0, 1.0), requestsAndAccounts());
    }

    private static List<Double> requestsAndAccounts() {
        final Map<String, Double> values = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getValues();

        return List.of(values.get("requests"), values.get("accounts"));
    }

    private static void assertCounted(final int requests, final int failed, final int out) {
        final Map<String, Double> values = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getValues();
        assertEquals(List.of((double) requests, (double) failed, (double) out), List.of(values.get("requests"), values.get("failed"), values.get("bytesOut")));
    }

    private ContainerRequestContext request() {
        return (ContainerRequestContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ContainerRequestContext.class },
                (_, method, arguments) -> switch (method.getName()) {
                    case "getLength" -> 100;
                    case "getProperty" -> properties.get((String) arguments[0]);
                    case "setProperty" -> properties.put((String) arguments[0], arguments[1]);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private ContainerResponseContext response(final int status, final Object entity) {
        return (ContainerResponseContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ContainerResponseContext.class },
                (_, method, _) -> switch (method.getName()) {
                    case "getLength" -> 1000;
                    case "getStatus" -> status;
                    case "getEntity" -> entity;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
