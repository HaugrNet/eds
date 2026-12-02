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

import jakarta.persistence.PessimisticLockException;
import jakarta.ws.rs.NotFoundException;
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

    @Test
    void testTheAnswersOfTheHttpLayerStay() {
        final NotFoundException notFound = new NotFoundException();
        try (Response response = mapper.toResponse(notFound)) {
            assertSame(notFound.getResponse(), response);
            assertEquals(404, response.getStatus());
        }
    }
}
