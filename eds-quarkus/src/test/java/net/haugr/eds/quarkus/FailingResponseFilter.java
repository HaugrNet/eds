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
import org.jboss.resteasy.reactive.server.ServerResponseFilter;

/**
 * A response filter of the test application which fails for a request that asks for it with the header {@value #HEADER}, after
 * the endpoint ran, so the response which the endpoint built is never written. For every other request it does nothing.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class FailingResponseFilter {

    /** The header which makes the filter fail. */
    static final String HEADER = "X-Eds-Test-Fail";

    /**
     * Fails for a request which has the header.
     *
     * @param request  The request
     * @param response The response, which the failure replaces
     */
    @ServerResponseFilter
    public void fail(final ContainerRequestContext request, final ContainerResponseContext response) {
        if (request.getHeaderString(HEADER) != null) {
            throw new IllegalStateException("The response filter of the test failed.");
        }
    }
}
