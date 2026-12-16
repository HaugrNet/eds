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
import static org.junit.jupiter.api.Assertions.assertNull;

import jakarta.persistence.PessimisticLockException;
import jakarta.ws.rs.core.HttpHeaders;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import jakarta.ws.rs.core.Response;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.ShareBean;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class DataServiceTest extends DatabaseSetup {

    @Test
    void testAdd() {
        final DataService service = new DataService(prepareShareBean());
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.add(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFlawedAdd() {
        final DataService service = new DataService();
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.add(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testAnUploadWhichFailsIsAnsweredWithTheEdsErrorAndNoEtag() {
        // Without its Bean every call fails unexpectedly.
        final DataService service = new DataService();

        try (Response response = service.uploadContent("data", "Bearer AAAA", "4", null, null, new ByteArrayInputStream(new byte[4]))) {
            assertEquals(ReturnCode.ERROR.getHttpCode(), response.getStatus());
            assertEquals(ReturnCode.ERROR.getCode(), ((EDSResponse) response.getEntity()).getReturnCode());
            assertNull(response.getHeaderString(HttpHeaders.ETAG));
        }
    }

    @Test
    void testAnUploadWhichLostARaceIsAnsweredAsBusy() {
        final ShareBean losing = new ShareBean(entityManager, settings) {
            @Override
            public ProcessDataResponse uploadContent(final byte[] sessionToken, final String dataId, final InputStream content, final long length, final String ifMatch,
                    final String ifNoneMatch) {
                throw new PessimisticLockException("Another upload of the same object holds its row.");
            }
        };
        final DataService service = new DataService(losing);

        try (Response response = service.uploadContent("data", "Bearer AAAA", "4", null, null, new ByteArrayInputStream(new byte[4]))) {
            assertEquals(ReturnCode.SERVICE_BUSY.getHttpCode(), response.getStatus());
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), ((EDSResponse) response.getEntity()).getReturnCode());
        }
    }

    @Test
    void testCopy() {
        final DataService service = new DataService(prepareShareBean());
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.copy(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFlawedCopy() {
        final DataService service = new DataService();
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.copy(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testMove() {
        final DataService service = new DataService(prepareShareBean());
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.move(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFlawedMove() {
        final DataService service = new DataService();
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.move(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testUpdate() {
        final DataService service = new DataService(prepareShareBean());
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.update(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFlawedUpdate() {
        final DataService service = new DataService();
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.update(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testDelete() {
        final DataService service = new DataService(prepareShareBean());
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.delete(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFlawedDelete() {
        final DataService service = new DataService();
        final ProcessDataRequest request = new ProcessDataRequest();

        try (final Response response = service.delete(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFetch() {
        final DataService service = new DataService(prepareShareBean());
        final FetchDataRequest request = new FetchDataRequest();

        try (final Response response = service.fetch(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFlawedFetch() {
        final DataService service = new DataService();
        final FetchDataRequest request = new FetchDataRequest();

        try (final Response response = service.fetch(request)) {
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
        }
    }

    @Test
    void testFetchByANameWhichMatchesTwoObjectsIsAnsweredWithTheVerificationWarning() {
        final ShareBean bean = prepareShareBean();
        for (final String circleId : new String[] { CIRCLE_1_ID, CIRCLE_2_ID }) {
            final ProcessDataRequest add = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            add.setAction(Action.ADD);
            add.setCircleId(circleId);
            add.setDataName("twin.txt");
            add.setTypeName(Constants.DATA_TYPENAME);
            add.setData(generateData(10));
            assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(add).getReturnCode());
        }
        final DataService service = new DataService(bean);
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataName("twin.txt");

        try (final Response response = service.fetch(request)) {
            // As for every request, the status of the HTTP answer is 200, and the return code is in the body.
            assertEquals(ReturnCode.SUCCESS.getHttpCode(), response.getStatus());
            final FetchDataResponse body = (FetchDataResponse) response.getEntity();
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), body.getReturnCode());
            assertEquals("The name matches more than one Data Object; give the dataId of the one you want, with the circleId if you know the Circle.", body.getReturnMessage());
        }
    }
}
