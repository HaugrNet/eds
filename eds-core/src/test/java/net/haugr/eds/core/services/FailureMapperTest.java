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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import jakarta.transaction.SystemException;
import jakarta.transaction.RollbackException;
import jakarta.persistence.PessimisticLockException;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotAllowedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.exceptions.EDSException;
import org.junit.jupiter.api.Test;

/**
 * A failure which no endpoint caught is answered with the EDS answer, with
 * the HTTP status of its Return Code; the answers of the HTTP layer itself
 * stay as they are.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FailureMapperTest {

    private final FailureMapper mapper = new FailureMapper();

    @Test
    void testAnUnexpectedFailureIsAnErrorWithAReferenceAndNothingOfItsCause() {
        try (Response response = mapper.toResponse(new ClassCastException("class X cannot be cast to class Y"))) {
            assertEquals(500, response.getStatus());
            final EDSResponse answer = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.ERROR.getCode(), answer.getReturnCode());
            assertTrue(answer.getReturnMessage().contains("reference"), answer.getReturnMessage());
            assertFalse(answer.getReturnMessage().contains("cast"), answer.getReturnMessage());
            assertEquals(CommonService.PRODUCES, response.getMediaType().toString());
        }
    }

    @Test
    void testAConflictWithAnotherRequestIsAnsweredAsBusy() {
        try (Response response = mapper.toResponse(new IllegalStateException(new PessimisticLockException("rolled back")))) {
            assertEquals(503, response.getStatus());
            final EDSResponse answer = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), answer.getReturnCode());
            assertEquals(ConflictFailures.MESSAGE, answer.getReturnMessage());
        }
    }

    @Test
    void testAFailureOfEdsKeepsItsReturnCodeAndMessage() {
        try (Response response = mapper.toResponse(new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found."))) {
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getHttpCode(), response.getStatus());
            final EDSResponse answer = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), answer.getReturnCode());
            assertEquals("The Data Object could not be found.", answer.getReturnMessage());
        }
    }

    /** As it comes out of a download whose transaction could not be committed. */
    @Test
    void testAFailedTransactionIsBusyOrAnErrorWithAReference() {
        final RollbackException rolledBack = new RollbackException("rolled back");
        rolledBack.initCause(new SQLException("could not serialize access", "40001"));
        try (Response response = mapper.toResponse(new EDSException(ReturnCode.DATABASE_ERROR, "The transaction failed.", rolledBack))) {
            assertEquals(503, response.getStatus());
            assertEquals(ConflictFailures.MESSAGE, ((EDSResponse) response.getEntity()).getReturnMessage());
        }
        try (Response response = mapper.toResponse(new EDSException(ReturnCode.DATABASE_ERROR, "Cannot start the transaction.", new SystemException("broken")))) {
            assertEquals(500, response.getStatus());
            final EDSResponse answer = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.ERROR.getCode(), answer.getReturnCode());
            assertTrue(answer.getReturnMessage().contains("reference"), answer.getReturnMessage());
        }
    }

    @Test
    void testALongMessageOfAFailureOfEdsIsCut() {
        try (Response response = mapper.toResponse(new EDSException(ReturnCode.VERIFICATION_WARNING, "x".repeat(1_000_000)))) {
            assertEquals(ReturnCode.VERIFICATION_WARNING.getHttpCode(), response.getStatus());
            final String message = ((EDSResponse) response.getEntity()).getReturnMessage();
            assertEquals(2000, message.length());
            assertTrue(message.endsWith("(cut)"), message);
        }
    }

    @Test
    void testTheAnswerOfTheHttpLayerWithoutABodyIsTheEdsAnswerWithItsStatus() {
        final int[] statuses = { 400, 404, 405, 406, 415, 500, 503 };
        for (final int status : statuses) {
            try (Response response = mapper.toResponse(new WebApplicationException("framework text " + status, status))) {
                assertEquals(status, response.getStatus());
                assertEquals(CommonService.PRODUCES, response.getMediaType().toString());
                final EDSResponse answer = (EDSResponse) response.getEntity();
                assertFalse(answer.getReturnMessage().contains("framework"), answer.getReturnMessage());
            }
        }
        try (Response response = mapper.toResponse(new BadRequestException())) {
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), ((EDSResponse) response.getEntity()).getReturnCode());
        }
        try (Response response = mapper.toResponse(new NotFoundException())) {
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), ((EDSResponse) response.getEntity()).getReturnCode());
        }
        try (Response response = mapper.toResponse(new NotAllowedException("POST"))) {
            assertEquals(405, response.getStatus());
            assertTrue(response.getHeaders().containsKey("Allow"));
        }
    }

    @Test
    void testAnAnswerWithABodyOrNotAnErrorStaysAsItIs() {
        final WebApplicationException withBody = new WebApplicationException(Response.status(409).entity("own body").build());
        try (Response response = mapper.toResponse(withBody)) {
            assertSame(withBody.getResponse(), response);
        }
        final WebApplicationException redirect = new WebApplicationException(Response.status(304).build());
        try (Response response = mapper.toResponse(redirect)) {
            assertSame(redirect.getResponse(), response);
        }
    }
}
