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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The limit of invitations: a Member who is not an administrator may have only so many
 * invitations of new names pending, and make only so many an hour, counted
 * for the whole chain of the accounts invited by them and by those, so that
 * accepting one's own invitations gives no new quota.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class InvitationLimitTest extends DatabaseSetup {

    private static final String PASSPHRASE = "a fresh passphrase for the guest, 2026 edition!";

    /** The settings are one for the whole run: put back what these tests changed. */
    @AfterEach
    void putTheLimitsBack() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, StandardSetting.INVITATION_MAX_PENDING.getValue());
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, StandardSetting.INVITATION_MAX_PER_HOUR.getValue());
    }

    private ProcessMemberResponse invite(final ManagementBean bean, final String inviter, final String name, final TrustLevel level) {
        return bean.processMember(request(inviter, name, level));
    }

    private static ProcessMemberRequest request(final String inviter, final String name, final TrustLevel level) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, inviter);
        if (!Constants.ADMIN_ACCOUNT.equals(inviter) && inviter.startsWith("sybil")) {
            // An account made by an invitation, with the passphrase it chose.
            request.setCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        }
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        // The Stone Administrator invites without a Circle.
        request.setCircleId(Constants.ADMIN_ACCOUNT.equals(inviter) ? null : CIRCLE_1_ID);
        request.setTrustLevel(level);
        return request;
    }

    private static ProcessMemberRequest accept(final String name, final byte[] token) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(name);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token.clone());
        request.setNewCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private MemberEntity member(final String name) {
        return entityManager.createQuery("select m from MemberEntity m where m.name = :name", MemberEntity.class)
                .setParameter("name", name).getSingleResult();
    }

    private static void assertRefused(final ProcessMemberResponse response, final String text) {
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains(text), response.getReturnMessage());
    }

    @Test
    void testTheDefaultsAre20PendingAnd10AnHour() {
        assertEquals("20", StandardSetting.INVITATION_MAX_PENDING.getValue());
        assertEquals("10", StandardSetting.INVITATION_MAX_PER_HOUR.getValue());
        assertEquals(20, settings.getInvitationMaxPending());
        assertEquals(10, settings.getInvitationMaxPerHour());
    }

    @Test
    void testPendingInvitationsAreLimited() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "2");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "0");
        final ManagementBean bean = prepareManagementBean();

        final ProcessMemberResponse first = invite(bean, MEMBER_1, "guest one", null);
        assertEquals(ReturnCode.SUCCESS.getCode(), first.getReturnCode(), first.getReturnMessage());
        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, MEMBER_1, "guest two", null).getReturnCode());
        assertRefused(invite(bean, MEMBER_1, "guest three", null), "2 pending invitations");
        // An account which exists is added at once, no invitation: not counted.
        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, MEMBER_1, MEMBER_5, null).getReturnCode());

        // One accepted makes room: the hour is not limited here.
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processMember(accept("guest one", first.getInvitation())).getReturnCode());
        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, MEMBER_1, "guest three", null).getReturnCode());
        assertRefused(invite(bean, MEMBER_1, "guest four", null), "2 pending invitations");
    }

    @Test
    void testAnExpiredInvitationIsNotPending() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "1");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "0");
        final ManagementBean bean = prepareManagementBean();
        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, MEMBER_1, "guest one", null).getReturnCode());
        assertRefused(invite(bean, MEMBER_1, "guest two", null), "1 pending invitations");

        final MemberEntity expired = member("guest one");
        expired.setInvitationExpire(Utilities.newDate().minusMinutes(1));
        entityManager.merge(expired);
        entityManager.flush();

        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, MEMBER_1, "guest two", null).getReturnCode());
    }

    @Test
    void testInvitationsAnHourAreLimitedAlsoAfterTheyWereAccepted() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "0");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "2");
        final ManagementBean bean = prepareManagementBean();

        final ProcessMemberResponse first = invite(bean, MEMBER_1, "guest one", null);
        assertEquals(ReturnCode.SUCCESS.getCode(), first.getReturnCode(), first.getReturnMessage());
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processMember(accept("guest one", first.getInvitation())).getReturnCode());
        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, MEMBER_1, "guest two", null).getReturnCode());
        assertRefused(invite(bean, MEMBER_1, "guest three", null), "2 invitations of new names an hour");

        // An hour later (the invitations are moved back in time) there is room again.
        for (final String name : new String[] { "guest one", "guest two" }) {
            final MemberEntity old = member(name);
            old.setInvitedAt(Utilities.newDate().minusMinutes(61));
            entityManager.merge(old);
        }
        entityManager.flush();
        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, MEMBER_1, "guest three", null).getReturnCode());
    }

    @Test
    void testTheChainSharesTheQuota() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "0");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "3");
        final ManagementBean bean = prepareManagementBean();

        // MEMBER_1 invites an administrator of the Circle, who accepts and invites in their turn.
        final ProcessMemberResponse sybil = invite(bean, MEMBER_1, "sybil", TrustLevel.ADMIN);
        assertEquals(ReturnCode.SUCCESS.getCode(), sybil.getReturnCode(), sybil.getReturnMessage());
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processMember(accept("sybil", sybil.getInvitation())).getReturnCode());
        final MemberEntity root = member(MEMBER_1);
        assertEquals(root.getId(), member("sybil").getInvitedBy());

        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, "sybil", "sybil two", null).getReturnCode());
        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, "sybil", "sybil three", null).getReturnCode());
        // The chain made three; neither the one who invited nor the one invited has a new quota.
        assertRefused(invite(bean, "sybil", "sybil four", null), "3 invitations of new names an hour");
        assertRefused(invite(bean, MEMBER_1, "sybil four", null), "3 invitations of new names an hour");
        // What the invited made is in the chain of the root, not of the one who invited them.
        assertEquals(root.getId(), member("sybil two").getInvitedBy());
    }

    @Test
    void testAChainWhoseRootIsGoneCountsUnderTheRequester() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "0");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "2");
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse sybil = invite(bean, MEMBER_1, "sybil", TrustLevel.ADMIN);
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processMember(accept("sybil", sybil.getInvitation())).getReturnCode());
        // The root account is deleted: the chain still counts by the number it was given, with the account of sybil in it.
        final MemberEntity invited = member("sybil");
        invited.setInvitedBy(Long.MAX_VALUE);
        entityManager.merge(invited);
        entityManager.flush();

        assertEquals(ReturnCode.SUCCESS.getCode(), invite(bean, "sybil", "sybil two", null).getReturnCode());
        assertRefused(invite(bean, "sybil", "sybil three", null), "2 invitations of new names an hour");
    }

    @Test
    void testAnAdministratorIsNotLimitedAndLeavesNoChain() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "1");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "1");
        final ManagementBean bean = prepareManagementBean();

        for (int i = 0; i < 4; i++) {
            final ProcessMemberResponse response = invite(bean, Constants.ADMIN_ACCOUNT, "admin guest " + i, null);
            assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
            assertNotNull(member("admin guest " + i).getInvitedAt());
            assertNull(member("admin guest " + i).getInvitedBy());
        }
    }

    @Test
    void testNoLimitWhenBothAreOff() {
        settings.set(StandardSetting.INVITATION_MAX_PENDING, "0");
        settings.set(StandardSetting.INVITATION_MAX_PER_HOUR, "0");
        final ManagementBean bean = prepareManagementBean();

        for (int i = 0; i < 25; i++) {
            final ProcessMemberResponse response = invite(bean, MEMBER_1, "open guest " + i, null);
            assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        }
    }
}
