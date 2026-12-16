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

import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import io.quarkus.hibernate.validator.runtime.jaxrs.ResteasyReactiveViolationException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import jakarta.validation.ValidationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.services.FailureMapper;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/**
 * <p>The mappers of the errors of typed input and of validation, which the
 * stone answers with the EDS answer, as the other failures.</p>
 *
 * <p>A body which is JSON but does not fit the request (an enumeration which
 * isn't known, a value of the wrong type) is answered as the other bodies
 * which cannot be read: 400 with the EDS answer, {@code VERIFICATION_WARNING},
 * and a fixed text. A property which the request does not have is not an
 * error: unknown properties are ignored, as the overview of the contract says.</p>
 *
 * <p>The answer which Quarkus has for such a body, a JSON of its own, names
 * the property and returns the value which the client sent, and isn't the
 * EDS answer.</p>
 *
 * <p>A request which breaks a constraint of the endpoint (a body which is
 * missing, which Quarkus answers with the name of the method and of the
 * parameter) is answered in the same way. Any other violation, those of the
 * value which the endpoint returns and those of a component inside the stone,
 * is a failure of the stone, not of the client: it is answered and logged by
 * {@link FailureMapper} as any other failure, 500 with a reference which the
 * log has with the details.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class MismatchedInputMapper {

    /** The fixed text of the answer to a body which does not fit the request. */
    static final String MESSAGE = "The request could not be answered: the body does not fit the request.";

    /** The fixed text of the answer to a request which breaks a constraint. */
    static final String MESSAGE_CONSTRAINT = "The request could not be answered: the request is incomplete or not valid.";

    private final FailureMapper failures = new FailureMapper();

    /**
     * Default Constructor.
     */
    public MismatchedInputMapper() {
        // Needed by the container.
    }

    /**
     * Answers the failure to read the body.
     *
     * @param failure The failure of Jackson
     * @return The EDS answer, 400
     */
    // Quarkus refuses a static method with @ServerExceptionMapper: the container calls it on the instance.
    @SuppressWarnings("java:S2325")
    @ServerExceptionMapper(value = MismatchedInputException.class, priority = 4000)
    public Response toResponse(final MismatchedInputException failure) {
        return refused(MESSAGE);
    }

    /**
     * Answers a violation of a constraint of the endpoint, as the client's
     * fault, and any other violation as a failure of the stone.
     *
     * @param failure The violation
     * @return The EDS answer, 400, or 500 with a reference
     */
    @ServerExceptionMapper(value = ConstraintViolationException.class, priority = 4000)
    public Response toResponse(final ConstraintViolationException failure) {
        if ((failure instanceof ResteasyReactiveViolationException) && !isReturnValue(failure)) {
            return refused(MESSAGE_CONSTRAINT);
        }

        return failures.toResponse(failure);
    }

    /**
     * Answers a validation failure which is not a violation of a constraint
     * as a failure of the stone, 500 with a reference.
     *
     * @param failure The failure
     * @return The EDS answer, 500
     */
    @ServerExceptionMapper(value = ValidationException.class, priority = 4000)
    public Response toResponse(final ValidationException failure) {
        return failures.toResponse(failure);
    }

    private static Response refused(final String message) {
        return Response.status(Response.Status.BAD_REQUEST)
                .type(MediaType.APPLICATION_JSON)
                .entity(new EDSResponse(ReturnCode.VERIFICATION_WARNING, message))
                .build();
    }

    private static boolean isReturnValue(final ConstraintViolationException failure) {
        for (final ConstraintViolation<?> violation : failure.getConstraintViolations()) {
            for (final Path.Node node : violation.getPropertyPath()) {
                if (node.getKind() == ElementKind.RETURN_VALUE) {
                    return true;
                }
            }
        }

        return false;
    }
}
