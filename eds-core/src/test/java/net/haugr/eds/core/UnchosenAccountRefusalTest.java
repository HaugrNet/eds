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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>An account an administrator made has a first passphrase the administrator
 * knows. Nothing of a Circle is wrapped to it before its Member has chosen their
 * own passphrase (SECURITY.md, "A passphrase is the Member's alone"): the
 * account can't be made a Trustee, the owner of a Circle which is made for it, or
 * be added to a Circle by its name, as an account with a pending invitation
 * can't. Afterwards it can.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UnchosenAccountRefusalTest extends DatabaseSetup {

    private static final String REFUSAL = "The Member has not chosen their own passphrase yet, so can't be a Trustee.";
    private static final String OWN_PASSPHRASE = "the Member's own choice of a passphrase";
    private static final String COUNT_OF_ROWS = "select count(t) from TrusteeEntity t where t.member.externalId = :member";

    @Test
    void testAnAccountWhichHasNotChosenCanNotBeATrustee() {
        final ManagementBean bean = prepareManagementBean();
        final String account = "to be a trustee";
        final String memberId = createMember(bean, account);

        final ProcessTrusteeResponse refused = bean.processTrustee(addRequest(memberId));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(REFUSAL, refused.getReturnMessage());
        assertEquals(0L, rowsOf(memberId));

        choose(bean, account);
        assertTrue(bean.processTrustee(addRequest(memberId)).isOk());
        assertEquals(1L, rowsOf(memberId));
    }

    @Test
    void testACircleCanNotBeMadeForAnAccountWhichHasNotChosen() {
        final ManagementBean bean = prepareManagementBean();
        final String account = "to own a circle";
        final String memberId = createMember(bean, account);

        final ProcessCircleResponse refused = bean.processCircle(circleFor(memberId, "refused for the account"));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(REFUSAL, refused.getReturnMessage());
        assertEquals(0L, rowsOf(memberId));
        assertNull(dao.findCircleByName("refused for the account"));

        choose(bean, account);
        final ProcessCircleResponse made = bean.processCircle(circleFor(memberId, "made for the account"));
        assertTrue(made.isOk(), made.getReturnMessage());
        assertEquals(1L, rowsOf(memberId));
    }

    @Test
    void testAnAccountWhichHasNotChosenCanNotBeInvitedIntoACircleByItsName() {
        final ManagementBean bean = prepareManagementBean();
        final String account = "to be invited";
        final String memberId = createMember(bean, account);

        final ProcessMemberResponse refused = bean.processMember(inviteRequest(account));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(REFUSAL, refused.getReturnMessage());
        assertEquals(0L, rowsOf(memberId));

        choose(bean, account);
        final ProcessMemberResponse added = bean.processMember(inviteRequest(account));
        assertTrue(added.isOk(), added.getReturnMessage());
        assertEquals(1L, rowsOf(memberId));
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private String createMember(final ManagementBean bean, final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(account);
        request.setNewCredential(credentialOf(account));
        final ProcessMemberResponse response = bean.processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getMemberId();
    }

    private static void choose(final ManagementBean bean, final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setNewCredential(Crypto.stringToBytes(OWN_PASSPHRASE));
        final ProcessMemberResponse response = bean.processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private static ProcessTrusteeRequest addRequest(final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(memberId);
        request.setTrustLevel(TrustLevel.WRITE);

        return request;
    }

    private static ProcessCircleRequest circleFor(final String memberId, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        request.setMemberId(memberId);

        return request;
    }

    private static ProcessMemberRequest inviteRequest(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.INVITE);
        request.setCircleId(CIRCLE_1_ID);
        request.setNewAccountName(account);

        return request;
    }

    private long rowsOf(final String memberId) {
        return entityManager.createQuery(COUNT_OF_ROWS, Long.class).setParameter("member", memberId).getSingleResult();
    }
}
