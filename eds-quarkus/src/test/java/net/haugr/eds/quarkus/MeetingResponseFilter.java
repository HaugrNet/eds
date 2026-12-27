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

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;

/**
 * A response filter of the test application which holds the requests with the header {@value #HEADER} until {@value #TOGETHER}
 * of them have their answers, so that each has a worker thread of its own, and which knows these answers and the bodies of
 * their requests by weak references: whether the stone still holds one can be asked later. For every other request it does nothing.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class MeetingResponseFilter {

    static final String HEADER = "X-Eds-Test-Meet";
    static final int TOGETHER = 40;

    private static final CyclicBarrier MEETING = new CyclicBarrier(TOGETHER);
    private static final List<WeakReference<Object>> SEEN = new CopyOnWriteArrayList<>();

    /**
     * Holds a request which has the header until the others are there.
     *
     * @param request  The request
     * @param response The response, which is not written yet
     */
    @ServerResponseFilter
    public void meet(final ContainerRequestContext request, final ContainerResponseContext response)
            throws InterruptedException, BrokenBarrierException, TimeoutException {
        if (request.getHeaderString(HEADER) != null) {
            SEEN.add(new WeakReference<>(response.getEntity()));
            SEEN.add(new WeakReference<>(request.getEntityStream()));
            MEETING.await(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    /** How many answers and bodies were seen. */
    static int seen() {
        return SEEN.size();
    }

    /** Forgets what was seen, so that nothing is left behind. */
    static void forget() {
        SEEN.clear();
    }

    /** How many of them something still holds. */
    static long held() {
        return SEEN.stream().filter(one -> one.get() != null).count();
    }
}
