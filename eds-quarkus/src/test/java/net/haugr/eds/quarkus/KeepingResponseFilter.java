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
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;

/**
 * A response filter of the test application which keeps the stream of the body of a request that asks for it with the header
 * {@value #HEADER}: after the endpoint ran, and before the answer is written. So a test can look at what the stream collects
 * later. For every other request it does nothing.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class KeepingResponseFilter {

    /** The header which makes the filter act; its value is the name the stream is kept by. */
    static final String HEADER = "X-Eds-Test-Keep";
    private static final Map<String, InputStream> KEPT = new ConcurrentHashMap<>();

    /**
     * Keeps the stream of a request which has the header.
     *
     * @param request  The request
     * @param response The response, which is not written yet
     */
    @ServerResponseFilter
    public void keep(final ContainerRequestContext request, final ContainerResponseContext response) {
        final String name = request.getHeaderString(HEADER);
        if (name != null) {
            KEPT.put(name, request.getEntityStream());
        }
    }

    /** Hands the stream out, once. */
    static InputStream taken(final String name) {
        return KEPT.remove(name);
    }
}
