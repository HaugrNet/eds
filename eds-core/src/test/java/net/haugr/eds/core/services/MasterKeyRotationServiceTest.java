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
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * The REST service which starts the replacement of the MasterKey.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyRotationServiceTest extends DatabaseSetup {

    @Test
    void testAStoneWithoutTheSourceOfTheNextMasterKeyRefusesTheReplacement() {
        final MasterKeyRotationService service = new MasterKeyRotationService(prepareManagementBean());
        MasterKey.getInstance().setNextSecret(null);
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);

        try (Response response = service.rotate(request)) {
            final MasterKeyRotationResponse answer = (MasterKeyRotationResponse) response.getEntity();

            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), answer.getReturnCode());
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    @Test
    void testTheReplacementIsStartedWithTheNextSourceOfTheStone() {
        final MasterKeyRotationService service = new MasterKeyRotationService(prepareManagementBean());
        MasterKey.getInstance().setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);

        try (Response response = service.rotate(request)) {
            final MasterKeyRotationResponse answer = (MasterKeyRotationResponse) response.getEntity();

            assertTrue(answer.isOk(), answer.getReturnMessage());
            assertEquals(1, answer.getVersion());
            assertEquals(2, answer.getNextVersion());
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testARequestWhichFailsUnexpectedlyIsAnsweredAsAnError() {
        final MasterKeyRotationService service = new MasterKeyRotationService();
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);

        try (Response response = service.rotate(request)) {
            assertEquals(ReturnCode.ERROR.getCode(), ((EDSResponse) response.getEntity()).getReturnCode());
        }
    }
}
