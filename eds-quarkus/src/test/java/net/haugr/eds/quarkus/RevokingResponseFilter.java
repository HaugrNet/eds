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
import jakarta.ws.rs.core.Response;
import net.haugr.eds.core.stream.StreamLimit;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;

/**
 * A response filter of the test application which takes the place of a download away for a request that asks for it with the
 * header {@value #HEADER}: after the endpoint took the place, and before the first byte of the answer is written. For every
 * other request it does nothing.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class RevokingResponseFilter {

    /** The header which makes the filter act; its value is the internal ID of the Member who downloads. */
    static final String HEADER = "X-Eds-Test-Revoke";
    private static final String ELSEWHERE = "elsewhere";
    private static final long NOBODY = -1;
    private static final long LIFETIME_SECONDS = 60;

    /**
     * Fills the stone, so that a request from elsewhere is given the place of the download: its Member holds a second place,
     * which moved more bytes.
     *
     * @param request  The request
     * @param response The response, whose content is not written yet
     */
    @ServerResponseFilter
    public void revoke(final ContainerRequestContext request, final ContainerResponseContext response) {
        final String member = request.getHeaderString(HEADER);
        // The answer to the failed download passes the filter too.
        if ((member != null) && (response.getStatus() == Response.Status.OK.getStatusCode())) {
            final StreamLimit.Place second = StreamLimit.SHARED.take(Long.parseLong(member), 0, 0, LIFETIME_SECONDS);
            second.moved(Integer.MAX_VALUE);
            StreamLimit.SHARED.take(NOBODY, ELSEWHERE, StreamLimit.SHARED.running(), 0, LIFETIME_SECONDS).release();
            second.release();
        }
    }
}
