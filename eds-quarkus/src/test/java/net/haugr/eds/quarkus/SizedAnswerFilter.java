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

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.inject.Inject;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import java.io.IOException;
import net.haugr.eds.api.responses.VersionResponse;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;

/**
 * Gives a request of a test an answer of the number of bytes which it asks
 * for, as the object mapper of the stone counts them. A request without the
 * header isn't touched.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class SizedAnswerFilter {

    /** The header with the number of bytes. */
    static final String HEADER = "X-Eds-Test-Size";
    // Before the filters of the stone which look at the size.
    private static final int PRIORITY = 6500;

    private final ObjectMapper mapper;

    /**
     * Constructor.
     *
     * @param mapper The object mapper of the stone
     */
    @Inject
    public SizedAnswerFilter(final ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * Replaces the answer to a request which has the header.
     *
     * @param request  The request
     * @param response The response, whose entity is replaced
     * @throws IOException If the answer can't be written
     */
    @ServerResponseFilter(priority = PRIORITY)
    public void size(final ContainerRequestContext request, final ContainerResponseContext response) throws IOException {
        final String size = request.getHeaderString(HEADER);
        if (size != null) {
            final int rest = mapper.writeValueAsBytes(answer("")).length;
            response.setEntity(answer("x".repeat(Integer.parseInt(size) - rest)));
        }
    }

    /** The message of an answer is bounded, so the text is in another field. */
    private static VersionResponse answer(final String text) {
        final VersionResponse answer = new VersionResponse();
        answer.setVersion(text);
        return answer;
    }
}
