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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.Test;

/**
 * <p>Invitations into a Circle by its administrators (Rune): the invited
 * Member joins the Circle when accepting, sealed with the invitation token;
 * an existing account is added at once.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class InvitationTest extends DatabaseSetup {

    /** What an invited person is told whose account is in no Circle, as the invitation ended meanwhile. */
    private static final String NO_CIRCLE = " The account is in no Circle yet; ask an Administrator of a Circle to add it.";

    private static final String PASSPHRASE = "a fresh passphrase for the guest, 2026 edition!";

    @Test
    void testCircleAdministratorInvitesIntoTheCircle() {
        final ManagementBean bean = prepareManagementBean();
        // member1 administers circle1.
        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "rune guest", CIRCLE_1_ID, TrustLevel.READ));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        assertNotNull(invited.getInvitation());
        assertEquals("An invitation to the Circle 'circle1' was successfully issued for 'rune guest'.", invited.getReturnMessage());

        // The sealed Circle Secret isn't readable as such.
        final List<InvitationEntity> grants = entityManager.createQuery("select i from InvitationEntity i where i.member.name = 'rune guest'", InvitationEntity.class).getResultList();
        assertEquals(1, grants.size());
        assertEquals(TrustLevel.READ, grants.getFirst().getTrustLevel());

        final ProcessMemberResponse accepted = bean.processMember(accept("rune guest", invited.getInvitation(), PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        // The guest chose their passphrase when accepting: nobody else knows it.
        assertFalse(dao.findMemberByName("rune guest").isMustChangePassphrase());

        // The guest is now a READ Trustee, can open the Circle, and the
        // grant is gone.
        final TrusteeEntity trustee = entityManager.createQuery("select t from TrusteeEntity t where t.member.name = 'rune guest'", TrusteeEntity.class).getSingleResult();
        assertEquals(TrustLevel.READ, trustee.getTrustLevel());
        assertEquals(CIRCLE_1_ID, trustee.getCircle().getExternalId());
        assertTrue(entityManager.createQuery("select i from InvitationEntity i where i.member.name = 'rune guest'", InvitationEntity.class).getResultList().isEmpty());

        final FetchDataRequest fetch = new FetchDataRequest();
        fetch.setAccountName("rune guest");
        fetch.setCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        fetch.setCircleId(CIRCLE_1_ID);
        assertEquals(ReturnCode.SUCCESS.getCode(), prepareShareBean().fetchData(fetch).getReturnCode());
    }

    @Test
    void testExistingAccountIsAddedAtOnce() {
        final ManagementBean bean = prepareManagementBean();
        // member5 isn't in circle1 yet.
        final ProcessMemberResponse added = bean.processMember(invite(MEMBER_1, MEMBER_5, CIRCLE_1_ID, null));
        assertEquals(ReturnCode.SUCCESS.getCode(), added.getReturnCode(), added.getReturnMessage());
        assertNull(added.getInvitation());
        assertEquals(MEMBER_5_ID, added.getMemberId());
        final TrusteeEntity trustee = entityManager.createQuery("select t from TrusteeEntity t where t.member.name = :name and t.circle.externalId = :circle", TrusteeEntity.class)
                .setParameter("name", MEMBER_5).setParameter("circle", CIRCLE_1_ID).getSingleResult();
        assertEquals(TrustLevel.WRITE, trustee.getTrustLevel());

        final ProcessMemberResponse again = bean.processMember(invite(MEMBER_1, MEMBER_5, CIRCLE_1_ID, null));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), again.getReturnCode());
    }

    @Test
    void testOnlyCircleAdministratorsInvite() {
        final ManagementBean bean = prepareManagementBean();
        // member2 may write in circle1, but not administer it.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.processMember(invite(MEMBER_2, "not invited", CIRCLE_1_ID, null)).getReturnCode());
        // member4 isn't in circle1 at all.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.processMember(invite(MEMBER_4, "not invited", CIRCLE_1_ID, null)).getReturnCode());
        // Without a Circle, only the Stone Administrator invites.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.processMember(invite(MEMBER_1, "not invited", null, null)).getReturnCode());
        // SYSOP isn't given by invitations.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processMember(invite(MEMBER_1, "not invited", CIRCLE_1_ID, TrustLevel.SYSOP)).getReturnCode());
    }

    @Test
    void testPendingInvitationAndWrongToken() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "pending guest", CIRCLE_1_ID, null));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode());
        // The name has a pending invitation.
        assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), bean.processMember(invite(MEMBER_1, "pending guest", CIRCLE_1_ID, null)).getReturnCode());

        final byte[] wrong = invited.getInvitation().clone();
        wrong[0] ^= 1;
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.processMember(accept("pending guest", wrong, PASSPHRASE)).getReturnCode());
        assertTrue(entityManager.createQuery("select t from TrusteeEntity t where t.member.name = 'pending guest'", TrusteeEntity.class).getResultList().isEmpty());

        // The right token still works.
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processMember(accept("pending guest", invited.getInvitation(), PASSPHRASE)).getReturnCode());
    }

    /**
     * An expired invitation doesn't hold its name: the next one replaces it,
     * with a new token and its own room access.
     */
    @Test
    void testExpiredInvitationIsReplaced() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse first = bean.processMember(invite(MEMBER_1, "late guest", CIRCLE_1_ID, TrustLevel.ADMIN));
        assertEquals(ReturnCode.SUCCESS.getCode(), first.getReturnCode());
        entityManager.createQuery("update MemberEntity m set m.invitationExpire = :expired where m.name = 'late guest'")
                .setParameter("expired", Utilities.newDate().minusMinutes(1)).executeUpdate();
        Seals.resealAll(entityManager);

        final ProcessMemberResponse second = bean.processMember(invite(MEMBER_1, "late guest", CIRCLE_1_ID, TrustLevel.READ));
        assertEquals(ReturnCode.SUCCESS.getCode(), second.getReturnCode(), second.getReturnMessage());
        assertEquals(first.getMemberId(), second.getMemberId());

        // The old token is void, the new one gives the new access only.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.processMember(accept("late guest", first.getInvitation(), PASSPHRASE)).getReturnCode());
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processMember(accept("late guest", second.getInvitation(), PASSPHRASE)).getReturnCode());
        final List<TrusteeEntity> trustees = entityManager.createQuery("select t from TrusteeEntity t where t.member.name = 'late guest'", TrusteeEntity.class).getResultList();
        assertEquals(1, trustees.size());
        assertEquals(TrustLevel.READ, trustees.getFirst().getTrustLevel());
    }

    /**
     * The Circle Secret sealed in an invitation may be rotated before the
     * invitation is accepted (RUNTIME.md, "Rotating a Circle Secret"): the
     * account is set up, but the access went with the secret.
     */
    @Test
    void testAnInvitationWhoseSecretWasRotatedGivesNoAccess() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "rotated guest", CIRCLE_1_ID, TrustLevel.READ));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        final InvitationEntity grant = grants("rotated guest").getFirst();
        grant.getKey().setStatus(Status.RETIRING);
        save(grant.getKey());

        final ProcessMemberResponse accepted = bean.processMember(accept("rotated guest", invited.getInvitation(), PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertEquals("The invitation was successfully processed for 'rotated guest'." + NO_CIRCLE, accepted.getReturnMessage());

        assertTrue(entityManager.createQuery("select t from TrusteeEntity t where t.member.name = 'rotated guest'", TrusteeEntity.class).getResultList().isEmpty());
        assertTrue(grants("rotated guest").isEmpty());
    }

    /** The passphrase which the invited person chose isn't kept, also if the invitation is refused. */
    @Test
    void testTheChosenPassphraseIsOverwrittenWhenTheInvitationIsRefused() {
        invited(MEMBER_1, "refused token", CIRCLE_1_ID);
        final ProcessMemberRequest request = accept("refused token", "a wrong token".getBytes(StandardCharsets.UTF_8), PASSPHRASE);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), prepareManagementBean().processMember(request).getReturnCode());
        assertArrayEquals(new byte[PASSPHRASE.length()], request.getNewCredential());
    }

    @Test
    void testAnEmptyVaultIsntKept() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "vault guest", CIRCLE_1_ID, TrustLevel.READ));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        final ProcessMemberRequest request = accept("vault guest", invited.getInvitation(), PASSPHRASE);
        request.setVault("");

        final ProcessMemberResponse accepted = bean.processMember(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertNull(entityManager.createQuery("select m from MemberEntity m where m.name = 'vault guest'", MemberEntity.class).getSingleResult().getVault());
    }

    @Test
    void testAnInvitationIsOnlyAcceptedByTheUpdateRequest() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "other route", CIRCLE_1_ID, TrustLevel.READ));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode(), invited.getReturnMessage());

        for (final Action action : new Action[] { Action.LOGIN, Action.LOGOUT, Action.INVALIDATE, Action.DELETE }) {
            final ProcessMemberRequest request = accept("other route", invited.getInvitation(), PASSPHRASE);
            request.setAction(action);
            request.setVault("v".repeat(70_000));

            final ProcessMemberResponse refused = bean.processMember(request);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), action.name());
            assertFalse(grants("other route").isEmpty(), action.name());
        }

        final ProcessMemberResponse accepted = bean.processMember(accept("other route", invited.getInvitation(), PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
    }

    @Test
    void testAnInvitationIsNotAcceptedWhileTheStoneIsNotReady() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "not ready", CIRCLE_1_ID, TrustLevel.READ));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        entityManager.flush();

        settings.set(StandardSetting.IS_READY, "false");
        try {
            final ProcessMemberResponse notReady = bean.processMember(accept("not ready", invited.getInvitation(), PASSPHRASE));
            assertEquals(ReturnCode.DATABASE_ERROR.getCode(), notReady.getReturnCode(), notReady.getReturnMessage());
        } finally {
            settings.set(StandardSetting.IS_READY, "true");
        }

        assertFalse(grants("not ready").isEmpty());
        final ProcessMemberResponse accepted = bean.processMember(accept("not ready", invited.getInvitation(), PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
    }

    @Test
    void testTheRoleOfAnInvitationWhichIsPendingIsNotAltered() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "pending one", CIRCLE_1_ID, TrustLevel.READ));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        entityManager.flush();

        final ProcessMemberResponse refused = bean.processMember(alter("pending one", MemberRole.ADMIN));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("The Member has not accepted the invitation yet; the role can't be changed.", refused.getReturnMessage());
        assertEquals(MemberRole.STANDARD, member("pending one").getMemberRole());

        final ProcessMemberResponse accepted = bean.processMember(accept("pending one", invited.getInvitation(), PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertEquals(MemberRole.STANDARD, member("pending one").getMemberRole());

        // Once accepted, the role is changed as for any account.
        final ProcessMemberResponse altered = bean.processMember(alter("pending one", MemberRole.ADMIN));
        assertEquals(ReturnCode.SUCCESS.getCode(), altered.getReturnCode(), altered.getReturnMessage());
        assertEquals(MemberRole.ADMIN, member("pending one").getMemberRole());
    }

    // =========================================================================
    // The invitations end with the place of whoever may have issued them
    // =========================================================================

    /**
     * An Administrator who is lowered to READ keeps the token of an invitation
     * they issued: the invitation is deleted with the demotion, and the person
     * who accepts it later gets the account without the Circle.
     */
    @Test
    void testInvitationOfADemotedAdministratorGivesNoAccess() {
        final byte[] token = invitedByAnAdministrator("demoted guest");

        assertSuccess(alterLevel(MEMBER_1, MEMBER_2_ID, TrustLevel.READ));
        assertTrue(grants("demoted guest").isEmpty());

        acceptedWithoutTheRoom("demoted guest", token);
    }

    /** As for a demotion, when the Administrator is removed from the Circle. */
    @Test
    void testInvitationOfARemovedAdministratorGivesNoAccess() {
        final byte[] token = invitedByAnAdministrator("removed guest");

        assertSuccess(removeTrustee(MEMBER_1, MEMBER_2_ID));
        assertTrue(grants("removed guest").isEmpty());

        acceptedWithoutTheRoom("removed guest", token);
    }

    /** As for a removal, when the Administrator leaves the Circle. */
    @Test
    void testInvitationOfAnAdministratorWhoLeavesGivesNoAccess() {
        final byte[] token = invitedByAnAdministrator("leaving guest");

        assertSuccess(removeTrustee(MEMBER_2, MEMBER_2_ID));
        assertTrue(grants("leaving guest").isEmpty());

        acceptedWithoutTheRoom("leaving guest", token);
    }

    /**
     * The invitations of the other Administrators go too, as a grant does not
     * name its issuer. The invitee of the one who stays is not refused: the
     * account arrives without the Circle, and an Administrator adds it.
     */
    @Test
    void testInvitationsOfOtherAdministratorsGoToo() {
        final byte[] own = invited(MEMBER_1, "own guest", CIRCLE_1_ID);
        final byte[] token = invitedByAnAdministrator("other guest");

        assertSuccess(removeTrustee(MEMBER_1, MEMBER_2_ID));
        assertTrue(grants("own guest").isEmpty());
        assertTrue(grants("other guest").isEmpty());

        final ProcessMemberResponse accepted = prepareManagementBean().processMember(accept("own guest", own, PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertEquals("The invitation was successfully processed for 'own guest'." + NO_CIRCLE, accepted.getReturnMessage());
        assertTrue(trusteesOf("own guest").isEmpty());
        acceptedWithoutTheRoom("other guest", token);

        // The Administrator then adds the account to the Circle.
        final ProcessMemberResponse added = prepareManagementBean().processMember(invite(MEMBER_1, "own guest", CIRCLE_1_ID, null));
        assertEquals(ReturnCode.SUCCESS.getCode(), added.getReturnCode(), added.getReturnMessage());
        assertEquals(1, trusteesOf("own guest").size());
    }

    /** A Writer who is removed deletes the pending invitations as well: a rotation, which the removal marks, would. */
    @Test
    void testRemovingAWritingTrusteeDeletesThePendingInvitationsToo() {
        final byte[] token = invited(MEMBER_1, "writer guest", CIRCLE_1_ID);

        assertSuccess(removeTrustee(MEMBER_1, MEMBER_2_ID));
        assertTrue(grants("writer guest").isEmpty());

        acceptedWithoutTheRoom("writer guest", token);
    }

    /** Changes of a level which take no Administrator's rights away leave the pending invitations. */
    @Test
    void testChangesWhichAreNotDemotionsKeepPendingInvitations() {
        final byte[] token = invited(MEMBER_1, "kept guest", CIRCLE_1_ID);

        assertSuccess(alterLevel(MEMBER_1, MEMBER_2_ID, TrustLevel.READ));
        assertEquals(1, grants("kept guest").size());
        assertSuccess(alterLevel(MEMBER_1, MEMBER_2_ID, TrustLevel.WRITE));
        assertEquals(1, grants("kept guest").size());
        assertSuccess(alterLevel(MEMBER_1, MEMBER_3_ID, TrustLevel.ADMIN));
        assertEquals(1, grants("kept guest").size());
        assertSuccess(alterLevel(MEMBER_1, MEMBER_3_ID, TrustLevel.ADMIN));
        assertEquals(1, grants("kept guest").size());

        final ProcessMemberResponse accepted = prepareManagementBean().processMember(accept("kept guest", token, PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertEquals("The invitation was successfully processed for 'kept guest'.", accepted.getReturnMessage());
        final List<TrusteeEntity> trustees = trusteesOf("kept guest");
        assertEquals(1, trustees.size());
        assertEquals(TrustLevel.ADMIN, trustees.getFirst().getTrustLevel());
    }

    /** The invitations into another Circle stay, whoever is removed or lowered in this one. */
    @Test
    void testInvitationsIntoOtherCirclesStayWhenATrusteeIsRemovedOrDemoted() {
        invited(MEMBER_1, "other circle guest", CIRCLE_2_ID);
        makeAdministratorOf(CIRCLE_1_ID, MEMBER_2_ID);

        assertSuccess(alterLevel(MEMBER_1, MEMBER_2_ID, TrustLevel.READ));
        assertSuccess(removeTrustee(MEMBER_1, MEMBER_2_ID));

        assertEquals(1, invitations(CIRCLE_2_ID));
    }

    /**
     * A refused removal or demotion deletes no invitation. This setup does not
     * roll a refusal back inside the test (what a request wrote before it
     * threw stays until the test ends), so this proves that the delete is
     * after the refusals, by order.
     */
    @Test
    void testARefusedRemovalOrDemotionDeletesNoInvitation() {
        final byte[] token = invited(MEMBER_1, "refused guest", CIRCLE_1_ID);

        // member1 is the only Administrator of circle1.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), removeTrustee(MEMBER_1, MEMBER_1_ID).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), alterLevel(MEMBER_1, MEMBER_1_ID, TrustLevel.READ).getReturnCode());
        assertEquals(1, grants("refused guest").size());

        final ProcessMemberResponse accepted = prepareManagementBean().processMember(accept("refused guest", token, PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertEquals(1, trusteesOf("refused guest").size());
    }

    /** The Stone Administrator, who is no Trustee of the Circle, removes an Administrator: the invitations go. */
    @Test
    void testTheStoneAdministratorWhoIsNoTrusteeRemovesAnAdministratorAndInvitationsGo() {
        final byte[] token = invitedByAnAdministrator("stone removed");

        assertSuccess(removeTrustee(Constants.ADMIN_ACCOUNT, MEMBER_2_ID));
        assertTrue(grants("stone removed").isEmpty());

        acceptedWithoutTheRoom("stone removed", token);
    }

    /** The same for a demotion by the Stone Administrator. */
    @Test
    void testTheStoneAdministratorDemotingAnAdministratorDeletesTheInvitations() {
        final byte[] token = invitedByAnAdministrator("stone demoted");

        assertSuccess(alterLevel(Constants.ADMIN_ACCOUNT, MEMBER_2_ID, TrustLevel.READ));
        assertTrue(grants("stone demoted").isEmpty());

        acceptedWithoutTheRoom("stone demoted", token);
    }

    /** An Administrator who deletes the own account takes the invitations of the Circle with it. */
    @Test
    void testInvitationOfADeletedAdministratorGivesNoAccess() {
        final byte[] token = invitedByAnAdministrator("deleted guest");

        assertSuccess(deleteAccount(MEMBER_2, null));
        assertEquals(0, invitations(CIRCLE_1_ID));

        acceptedWithoutTheRoom("deleted guest", token);
    }

    /** The same when the Stone Administrator deletes the account of the Administrator. */
    @Test
    void testInvitationOfAnAdministratorDeletedByTheStoneAdministratorGivesNoAccess() {
        final byte[] token = invitedByAnAdministrator("stone deleted");

        assertSuccess(deleteAccount(Constants.ADMIN_ACCOUNT, MEMBER_2_ID));
        assertEquals(0, invitations(CIRCLE_1_ID));

        acceptedWithoutTheRoom("stone deleted", token);
    }

    /** The same when the Administrator invalidates the own account. */
    @Test
    void testInvitationOfAnInvalidatedAdministratorGivesNoAccess() {
        final byte[] token = invitedByAnAdministrator("invalidated guest");

        assertSuccess(invalidateAccount(MEMBER_2));
        assertEquals(0, invitations(CIRCLE_1_ID));

        acceptedWithoutTheRoom("invalidated guest", token);
    }

    /**
     * A Reader who is deleted takes the pending invitations of the Circles with
     * them (they were not the issuer, but the Circles are marked for a rotation
     * which deletes them); the invitations into other Circles stay.
     */
    @Test
    void testAReaderWhoIsDeletedDeletesOnlyTheInvitationsOfItsCircles() {
        invited(MEMBER_4, "circle3 guest", CIRCLE_3_ID);
        invited(MEMBER_1, "circle1 guest", CIRCLE_1_ID);

        assertSuccess(deleteAccount(MEMBER_5, null));

        assertEquals(0, invitations(CIRCLE_3_ID));
        assertEquals(1, invitations(CIRCLE_1_ID));
    }

    /**
     * A refused deletion or invalidation (the last Administrator) deletes no
     * invitation. This setup does not roll a refusal back inside the test, so
     * this proves that the delete is after the refusal, by order.
     */
    @Test
    void testARefusedDeletionOrInvalidationDeletesNoInvitation() {
        final byte[] token = invited(MEMBER_1, "kept by refusal", CIRCLE_1_ID);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), deleteAccount(MEMBER_1, null).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), invalidateAccount(MEMBER_1).getReturnCode());
        assertEquals(1, grants("kept by refusal").size());

        final ProcessMemberResponse accepted = prepareManagementBean().processMember(accept("kept by refusal", token, PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertEquals(1, trusteesOf("kept by refusal").size());
    }

    /** An Administrator who is lowered to WRITE, not READ, loses the invitations too. */
    @Test
    void testInvitationOfAnAdministratorLoweredToWriteGivesNoAccess() {
        final byte[] token = invitedByAnAdministrator("lowered guest");

        assertSuccess(alterLevel(MEMBER_1, MEMBER_2_ID, TrustLevel.WRITE));
        assertTrue(grants("lowered guest").isEmpty());

        acceptedWithoutTheRoom("lowered guest", token);
    }

    /** A demotion sent with a secret in the same request deletes the invitations, and sets the secret. */
    @Test
    void testDemotionWithALevelAndASecretDeletesTheInvitations() {
        final byte[] token = invitedByAnAdministrator("secret guest");

        final ProcessTrusteeRequest request = alterRequest(MEMBER_1, MEMBER_2_ID, TrustLevel.READ);
        request.setSecret("wrapped-for-member2");
        assertSuccess(prepareManagementBean().processTrustee(request));
        assertTrue(grants("secret guest").isEmpty());

        acceptedWithoutTheRoom("secret guest", token);
        assertEquals("wrapped-for-member2", secretOf(MEMBER_1, MEMBER_2_ID));
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private static ProcessMemberRequest invite(final String inviter, final String name, final String circleId, final TrustLevel trustLevel) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, inviter);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(circleId);
        request.setTrustLevel(trustLevel);
        return request;
    }

    private static ProcessMemberRequest accept(final String name, final byte[] token, final String passphrase) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(name);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token.clone());
        request.setNewCredential(passphrase.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private MemberEntity member(final String name) {
        return entityManager.createQuery("select m from MemberEntity m where m.name = :name", MemberEntity.class)
                .setParameter("name", name).getSingleResult();
    }

    private ProcessMemberRequest alter(final String name, final MemberRole role) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.ALTER);
        request.setMemberId(member(name).getExternalId());
        request.setMemberRole(role);
        return request;
    }

    private List<InvitationEntity> grants(final String name) {
        return entityManager.createQuery("select i from InvitationEntity i where i.member.name = :name", InvitationEntity.class)
                .setParameter("name", name).getResultList();
    }

    private byte[] invitedByAnAdministrator(final String name) {
        makeAdministratorOf(CIRCLE_1_ID, MEMBER_2_ID);
        return invited(MEMBER_2, name, CIRCLE_1_ID);
    }

    private byte[] invited(final String inviter, final String name, final String circleId) {
        final ProcessMemberResponse invited = prepareManagementBean().processMember(invite(inviter, name, circleId, TrustLevel.ADMIN));
        assertEquals(ReturnCode.SUCCESS.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        return invited.getInvitation();
    }

    private void acceptedWithoutTheRoom(final String name, final byte[] token) {
        final ProcessMemberResponse accepted = prepareManagementBean().processMember(accept(name, token, PASSPHRASE));
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertTrue(trusteesOf(name).isEmpty());
    }

    private static void assertSuccess(final ProcessTrusteeResponse response) {
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    private static void assertSuccess(final ProcessMemberResponse response) {
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    private static ProcessTrusteeRequest alterRequest(final String account, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.ALTER);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        return request;
    }

    private ProcessTrusteeResponse alterLevel(final String account, final String memberId, final TrustLevel level) {
        return prepareManagementBean().processTrustee(alterRequest(account, memberId, level));
    }

    private ProcessTrusteeResponse removeTrustee(final String account, final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.REMOVE);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(memberId);
        return prepareManagementBean().processTrustee(request);
    }

    private ProcessMemberResponse deleteAccount(final String account, final String memberId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.DELETE);
        request.setMemberId(memberId);
        return prepareManagementBean().processMember(request);
    }

    private ProcessMemberResponse invalidateAccount(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.INVALIDATE);
        return prepareManagementBean().processMember(request);
    }

    private List<TrusteeEntity> trusteesOf(final String name) {
        return entityManager.createQuery("select t from TrusteeEntity t where t.member.name = :name", TrusteeEntity.class)
                .setParameter("name", name).getResultList();
    }

    private long invitations(final String circleId) {
        return entityManager.createQuery("select count(i) from InvitationEntity i where i.circle.externalId = :circle", Long.class)
                .setParameter("circle", circleId).getSingleResult();
    }

    private String secretOf(final String account, final String memberId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setCircleId(CIRCLE_1_ID);
        final FetchTrusteeResponse response = prepareManagementBean().fetchTrustees(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getTrustees().stream()
                .filter(trustee -> memberId.equals(trustee.getMemberId()))
                .map(Trustee::getSecret)
                .findFirst().orElse(null);
    }
}
