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
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Sanity;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.requests.SanityRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.api.responses.SanityResponse;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class ManagementBeanSanityTest extends DatabaseSetup {

    @Test
    void testRequestAsStoneAdministrator() {
        prepareInvalidData();
        final SanityRequest request = prepareRequest(SanityRequest.class, Constants.ADMIN_ACCOUNT);
        final ManagementBean bean = prepareManagementBean();
        final SanityResponse response = bean.sanity(request);
        assertTrue(response.isOk());
        assertEquals(6, response.getSanities().size());
    }

    @Test
    void testASecondAdministratorReadsSanityResultsAcrossCircles() {
        final ManagementBean bean = prepareManagementBean();
        final String administrator = createAdministrator(bean);
        final String first = failed(MEMBER_1, CIRCLE_1_ID);
        final String third = failed(MEMBER_4, CIRCLE_3_ID);

        final SanityResponse all = bean.sanity(prepareRequest(SanityRequest.class, administrator));
        assertTrue(all.isOk(), all.getReturnMessage());
        assertEquals(2, all.getSanities().size());
        assertEquals(Set.of(first, third), all.getSanities().stream().map(Sanity::getDataId).collect(Collectors.toSet()));

        final SanityRequest selected = prepareRequest(SanityRequest.class, administrator);
        selected.setCircleId(CIRCLE_3_ID);
        final SanityResponse one = bean.sanity(selected);
        assertTrue(one.isOk(), one.getReturnMessage());
        assertEquals(List.of(third), one.getSanities().stream().map(Sanity::getDataId).toList());
    }

    @Test
    void testRequestAsStoneAdministratorForCircle() {
        prepareInvalidData();
        final SanityRequest request = prepareRequest(SanityRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCircleId(CIRCLE_3_ID);
        request.setSince(Utilities.newDate(10000L));
        final ManagementBean bean = prepareManagementBean();
        final SanityResponse response = bean.sanity(request);
        assertTrue(response.isOk());
        assertEquals(1, response.getSanities().size());
    }

    @Test
    void testRequestAsCircleAdministratorForCircle() {
        prepareInvalidData();
        final SanityRequest request = prepareRequest(SanityRequest.class, MEMBER_1);
        final ManagementBean bean = prepareManagementBean();
        final SanityResponse response = bean.sanity(request);
        assertTrue(response.isOk());
        assertEquals(4, response.getSanities().size());
    }

    /** An Administrator of one Circle who may only write or read in another gets the failures of the first alone, as the contract says. */
    @ParameterizedTest
    @EnumSource(value = TrustLevel.class, names = { "WRITE", "READ" })
    void testACircleAdministratorGetsNoFailuresOfACircleOfAnother(final TrustLevel level) {
        final ManagementBean bean = prepareManagementBean();
        final ProcessCircleRequest create = prepareRequest(ProcessCircleRequest.class, MEMBER_4);
        create.setAction(Action.CREATE);
        create.setCircleName("administered by another");
        final String circleId = bean.processCircle(create).getCircleId();
        final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, MEMBER_4);
        add.setAction(Action.ADD);
        add.setCircleId(circleId);
        add.setMemberId(MEMBER_1_ID);
        add.setTrustLevel(level);
        final ProcessTrusteeResponse added = bean.processTrustee(add);
        assertTrue(added.isOk(), added.getReturnMessage());
        final String own = failed(MEMBER_1, CIRCLE_1_ID);
        final String other = failed(MEMBER_4, circleId);

        final SanityResponse ofTheOne = bean.sanity(prepareRequest(SanityRequest.class, MEMBER_1));
        final SanityResponse ofTheOther = bean.sanity(prepareRequest(SanityRequest.class, MEMBER_4));

        assertEquals(List.of(own), ofTheOne.getSanities().stream().map(Sanity::getDataId).toList(), ofTheOne.getReturnMessage());
        assertEquals(List.of(other), ofTheOther.getSanities().stream().map(Sanity::getDataId).toList(), ofTheOther.getReturnMessage());
    }

    @Test
    void testRequestAsCircleAdministratorForOtherCircle() {
        final ManagementBean bean = prepareManagementBean();
        final SanityRequest request = prepareRequest(SanityRequest.class, MEMBER_1);
        request.setCircleId(CIRCLE_3_ID);

        final SanityResponse response = bean.sanity(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("No Trustee information found for member '" + MEMBER_1 + "' and circle '" + CIRCLE_3_ID + "'.", response.getReturnMessage());
    }

    @Test
    void testRequestAsMember() {
        final ManagementBean bean = prepareManagementBean();
        final SanityRequest request = prepareRequest(SanityRequest.class, MEMBER_5);

        final SanityResponse response = bean.sanity(request);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The requesting Account is not permitted to Process last Sanity Check.", response.getReturnMessage());
    }

    @Test
    void testWithFailedChecksums() {
        final ShareBean shareBean = prepareShareBean();
        final ProcessDataRequest dataRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "The Data", 524288);

        final ProcessDataResponse response = shareBean.processData(dataRequest);
        assertTrue(response.isOk());
        falsifyChecksum(response, Utilities.newDate(), SanityStatus.FAILED);

        // Now to the actual test - reading the data with invalid checksum
        final FetchDataRequest readDataRequest = prepareReadRequest(response.getDataId());
        final FetchDataResponse readDataResponse = shareBean.fetchData(readDataRequest);
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), readDataResponse.getReturnCode());
        assertEquals("The Encrypted Data Checksum is invalid, the data appears to have been corrupted.", readDataResponse.getReturnMessage());

        // Now for the actual testing...
        final SanityRequest sanityRequest = prepareRequest(SanityRequest.class, Constants.ADMIN_ACCOUNT);
        final ManagementBean bean = prepareManagementBean();
        final SanityResponse sanityResponse = bean.sanity(sanityRequest);
        assertTrue(sanityResponse.isOk());
        assertEquals(1, sanityResponse.getSanities().size());
        assertEquals(response.getDataId(), sanityResponse.getSanities().getFirst().getDataId());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private String failed(final String member, final String circleId) {
        final ProcessDataResponse added = prepareShareBean().processData(prepareAddDataRequest(member, circleId, "damaged", 100));
        assertTrue(added.isOk(), added.getReturnMessage());
        falsifyChecksum(added, Utilities.newDate(), SanityStatus.FAILED);

        return added.getDataId();
    }

    private void prepareInvalidData() {
        final ShareBean bean = prepareShareBean();
        falsifyChecksum(bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "Invalidated Data1", MEDIUM_SIZE_BYTES)), Utilities.newDate(10L), SanityStatus.FAILED);
        falsifyChecksum(bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "Invalidated Data2", LARGE_SIZE_BYTES)), Utilities.newDate(), SanityStatus.FAILED);
        falsifyChecksum(bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, "Invalidated Data3", MEDIUM_SIZE_BYTES)), Utilities.newDate(10L), SanityStatus.FAILED);
        falsifyChecksum(bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, "Invalidated Data4", LARGE_SIZE_BYTES)), Utilities.newDate(), SanityStatus.FAILED);
        falsifyChecksum(bean.processData(prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Invalidated Data5", MEDIUM_SIZE_BYTES)), Utilities.newDate(10L), SanityStatus.FAILED);
        falsifyChecksum(bean.processData(prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Invalidated Data6", LARGE_SIZE_BYTES)), Utilities.newDate(), SanityStatus.FAILED);
    }

    private static FetchDataRequest prepareReadRequest(final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataId(dataId);

        return request;
    }
}
