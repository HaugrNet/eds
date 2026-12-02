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

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.exceptions.EDSException;

/**
 * <p>The answer to a failure which no endpoint caught: every endpoint answers
 * with the EDS answer, never with the error page of the HTTP layer. A
 * conflict with another request (the database rolled it back) is answered as
 * busy ({@code SERVICE_BUSY}, 503, try again shortly), a failure of EDS with
 * its own Return Code and message, and anything else as an error
 * ({@code ERROR}, 500) with a reference, which the log has with the details;
 * the client is told nothing of the cause. The HTTP status is that of the
 * Return Code, as the resource and streaming endpoints answer.</p>
 *
 * <p>The answers of the HTTP layer itself (an unknown path, a method or a
 * media type which isn't supported, a body which isn't JSON) are
 * {@link WebApplicationException}s, or have mappers of their own, and stay as
 * they are.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Provider
public final class FailureMapper implements ExceptionMapper<Throwable> {

    /**
     * Default Constructor.
     */
    public FailureMapper() {
        // Generating JavaDoc requires an explicit Constructor, SonarQube
        // requires explicit comment in empty methods, hence this comment
        // for the default, empty, constructor.
    }

    @Override
    public Response toResponse(final Throwable failure) {
        if (failure instanceof WebApplicationException web) {
            return web.getResponse();
        }
        final EDSResponse answer = (failure instanceof EDSException known)
                ? new EDSResponse(known.getReturnCode(), known.getMessage())
                : CommonService.failed(failure, "A request which no endpoint answered failed");
        final ReturnCode returnCode = ReturnCode.findReturnCode(answer.getReturnCode());
        final int status = (returnCode != null) ? returnCode.getHttpCode() : Response.Status.INTERNAL_SERVER_ERROR.getStatusCode();

        return Response.status(status)
                .type(CommonService.PRODUCES)
                .entity(answer)
                .build();
    }
}
