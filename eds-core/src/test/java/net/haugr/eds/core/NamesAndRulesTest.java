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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessDataTypeRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessDataTypeResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.socket.DataChange;
import org.junit.jupiter.api.Test;

/**
 * <p>The rules of names and of Circles which keep their Administrator: names are
 * the same name when written precomposed or with combining characters, the name
 * {@code admin} can't be taken by a rename, an invitation which is not accepted
 * can't be a Trustee, the last Administrator of a Circle stays, and the work of
 * an unknown name is that of the accounts there are.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NamesAndRulesTest extends DatabaseSetup {

    private static final String PASSPHRASE = "A new passphrase, with 1 digit!";

    private ProcessMemberResponse create(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(name);
        request.setNewCredential(Crypto.stringToBytes(PASSPHRASE));

        return prepareManagementBean().processMember(request);
    }

    // =========================================================================
    // Names
    // =========================================================================

    @Test
    void testPrecomposedAndCombinedNamesAreOneAccount() {
        final String precomposed = "café owner";
        final String combined = Normalizer.normalize(precomposed, Normalizer.Form.NFD);
        assertNotEquals(precomposed, combined);

        final ProcessMemberResponse first = create(precomposed);
        assertTrue(first.isOk(), first.getReturnMessage());
        final ProcessMemberResponse second = create(combined);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), second.getReturnCode(), second.getReturnMessage());

        // The name is stored precomposed, and found by either form.
        final MemberEntity stored = dao.findMemberByName(combined);
        assertNotNull(stored);
        assertEquals(precomposed, stored.getName());

        // The account can log in with the passphrase, writing its name either way.
        final Authentication login = prepareRequest(Authentication.class, combined);
        login.setCredential(Crypto.stringToBytes(PASSPHRASE));
        final AuthenticateResponse answer = prepareManagementBean().authenticated(login);
        // The name is known: the account made by an administrator has to choose its own passphrase first.
        assertEquals(ReturnCode.PASSPHRASE_CHANGE_REQUIRED.getCode(), answer.getReturnCode(), answer.getReturnMessage());
    }

    @Test
    void testAccountNamesWithHiddenCharactersAreRefused() {
        for (final String name : List.of("bob\u200B", "bo\u202Eb", "admin1\u0000", "a\uD800", "x\nFORGED", "\u0000", "   ", " ")) {
            final ProcessMemberResponse response = create(name);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), name);
        }
        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName("\u0000");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().processMember(invite).getReturnCode());
    }

    @Test
    void testALookAlikeOfAnAccountWithOtherSpacesIsRefused() {
        // Around the name, every space of Unicode is removed: it is the name of the account which exists.
        for (final String name : List.of(MEMBER_1 + "\u00A0", "\u2007" + MEMBER_1, MEMBER_1 + "\u202F", "\u3000" + MEMBER_1)) {
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), create(name).getReturnCode(), name);
            final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            invite.setAction(Action.INVITE);
            invite.setNewAccountName(name);
            assertFalse(prepareManagementBean().processMember(invite).isOk(), name);
        }
        // Inside it, only the plain space, once.
        for (final String name : List.of("member\u00A01", "mem ber\u2007 1", "mem  ber", "member\u3164")) {
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), create(name).getReturnCode(), name);
        }
        final ProcessMemberRequest rename = prepareRequest(ProcessMemberRequest.class, MEMBER_3);
        rename.setAction(Action.UPDATE);
        rename.setNewAccountName("member\u00A03");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().processMember(rename).getReturnCode());
        assertNull(dao.findMemberByName("member\u00A03"));
    }

    @Test
    void testRenameToACombinedFormOfATakenNameIsRefused() {
        assertTrue(create("résumé").isOk());
        final ProcessMemberRequest rename = prepareRequest(ProcessMemberRequest.class, MEMBER_3);
        rename.setAction(Action.UPDATE);
        rename.setNewAccountName("résumé");

        final ProcessMemberResponse response = prepareManagementBean().processMember(rename);
        assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    @Test
    void testCircleAndDataNamesAreNormalisedAndChecked() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessCircleRequest bad = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        bad.setAction(Action.CREATE);
        bad.setCircleName("\u202ECirc<script>");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processCircle(bad).getReturnCode());

        // A Circle name is an identity: spaces other than the plain one, and two in a row, are refused (a label may have them).
        for (final String name : new String[] {"Project\u00A0Phoenix", "Project  Phoenix", "Project\u3000Phoenix"}) {
            final ProcessCircleRequest spaced = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            spaced.setAction(Action.CREATE);
            spaced.setCircleName(name);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processCircle(spaced).getReturnCode(), name);
        }

        final String composed = "Café room";
        final ProcessCircleRequest first = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        first.setAction(Action.CREATE);
        first.setCircleName(composed);
        final ProcessCircleResponse created = bean.processCircle(first);
        assertTrue(created.isOk(), created.getReturnMessage());
        final ProcessCircleRequest second = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        second.setAction(Action.CREATE);
        second.setCircleName(Normalizer.normalize(composed, Normalizer.Form.NFD));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.processCircle(second).getReturnCode());

        final ProcessDataRequest data = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "evil\u202Egnp.exe", 1);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareShareBean().processData(data).getReturnCode());
    }

    @Test
    void testTheDeletionOfADataTypeWithAVeryLongNameIsAnsweredAtOnce() {
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        login.setAction(Action.LOGIN);
        final byte[] session = prepareManagementBean().processMember(login).getSession();
        final ShareBean bean = prepareShareBean();
        final ProcessDataTypeRequest request = prepareSessionRequest(ProcessDataTypeRequest.class, session);
        request.setAction(Action.DELETE);
        request.setTypeName(MANY_MARKS);

        final ProcessDataTypeResponse response = assertTimeout(MANY_MARKS_LIMIT, () -> bean.processDataType(request));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
    }

    // =========================================================================
    // The public key
    // =========================================================================

    @Test
    void testAPublicKeyOfAnyTextIsRefused() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest junk = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        junk.setAction(Action.UPDATE);
        junk.setPublicKey("<img src=x onerror=alert(1)> junk");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processMember(junk).getReturnCode());

        final ProcessMemberRequest good = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        good.setAction(Action.UPDATE);
        good.setPublicKey("eds-e2e:1:1:AbC-_09");
        assertTrue(bean.processMember(good).isOk());
        assertEquals("eds-e2e:1:1:AbC-_09", dao.findMemberByName(MEMBER_1).getMemberKey());
    }

    // =========================================================================
    // The name admin
    // =========================================================================

    @Test
    void testTheNameAdminCanNotBeTakenByARename() {
        for (final String name : List.of("admin", "ADMIN", "Admin", " admin ")) {
            final ProcessMemberRequest rename = prepareRequest(ProcessMemberRequest.class, MEMBER_3);
            rename.setAction(Action.UPDATE);
            rename.setNewAccountName(name);

            final ProcessMemberResponse response = prepareManagementBean().processMember(rename);
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), name);
        }
        assertNotNull(dao.findMemberByName(MEMBER_3));

        final ProcessMemberRequest other = prepareRequest(ProcessMemberRequest.class, MEMBER_3);
        other.setAction(Action.UPDATE);
        other.setNewAccountName("administrator of nothing");
        assertTrue(prepareManagementBean().processMember(other).isOk());
    }

    // =========================================================================
    // An invitation is no Trustee
    // =========================================================================

    private ProcessMemberResponse invite(final String name) {
        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName(name);
        final ProcessMemberResponse response = prepareManagementBean().processMember(invite);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response;
    }

    @Test
    void testAPendingInvitationCanNotBeAddedAsTrustee() {
        final String invited = invite("pending trustee").getMemberId();

        final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        add.setAction(Action.ADD);
        add.setCircleId(CIRCLE_1_ID);
        add.setMemberId(invited);
        add.setTrustLevel(TrustLevel.READ);
        final ProcessTrusteeResponse response = prepareManagementBean().processTrustee(add);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("The Member has not accepted the invitation yet, so can't be a Trustee.", response.getReturnMessage());
    }

    @Test
    void testACircleCanNotBeCreatedForAPendingInvitation() {
        final String invited = invite("pending owner").getMemberId();

        final ProcessCircleRequest create = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
        create.setAction(Action.CREATE);
        create.setCircleName("Room of a pending owner");
        create.setMemberId(invited);
        final ProcessCircleResponse response = prepareManagementBean().processCircle(create);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("The Member has not accepted the invitation yet, so can't be a Trustee.", response.getReturnMessage());
    }

    // =========================================================================
    // The last Administrator
    // =========================================================================

    private ProcessTrusteeResponse remove(final String by, final String memberId, final String circleId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, by);
        request.setAction(Action.REMOVE);
        request.setCircleId(circleId);
        request.setMemberId(memberId);

        return prepareManagementBean().processTrustee(request);
    }

    private ProcessTrusteeResponse alter(final String by, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, by);
        request.setAction(Action.ALTER);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(memberId);
        request.setTrustLevel(level);

        return prepareManagementBean().processTrustee(request);
    }

    @Test
    void testTheLastAdministratorCanNotLeaveOrBeRemoved() {
        // Circle 1 has member1 as its only Administrator, with member2 and member3 beside.
        final ProcessTrusteeResponse own = remove(MEMBER_1, MEMBER_1_ID, CIRCLE_1_ID);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), own.getReturnCode(), own.getReturnMessage());
        assertTrue(own.getReturnMessage().startsWith("The last Administrator of the Circle"), own.getReturnMessage());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), remove(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, CIRCLE_1_ID).getReturnCode());
    }

    @Test
    void testTheLastAdministratorCanNotBeDemoted() {
        final ProcessTrusteeResponse own = alter(MEMBER_1, MEMBER_1_ID, TrustLevel.WRITE);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), own.getReturnCode(), own.getReturnMessage());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), alter(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, TrustLevel.READ).getReturnCode());
        // Staying an Administrator is no demotion.
        assertTrue(alter(MEMBER_1, MEMBER_1_ID, TrustLevel.ADMIN).isOk());
    }

    @Test
    void testAnAdministratorMayLeaveOrBeDemotedWhenAnotherStays() {
        assertTrue(alter(MEMBER_1, MEMBER_2_ID, TrustLevel.ADMIN).isOk());

        assertTrue(alter(MEMBER_1, MEMBER_1_ID, TrustLevel.WRITE).isOk());
        // member2 is the last now.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), remove(MEMBER_2, MEMBER_2_ID, CIRCLE_1_ID).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), alter(MEMBER_2, MEMBER_2_ID, TrustLevel.READ).getReturnCode());
        // Others leave as before.
        assertTrue(remove(MEMBER_1, MEMBER_1_ID, CIRCLE_1_ID).isOk());
    }

    @Test
    void testTheAccountOfTheLastAdministratorCanNotBeDeleted() {
        // member1 is the only Administrator of Circle 1 though member2 and member3 are Trustees of it too.
        final ProcessMemberRequest own = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        own.setAction(Action.DELETE);
        own.setMemberId(MEMBER_1_ID);
        final ProcessMemberResponse refused = prepareManagementBean().processMember(own);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(refused.getReturnMessage().contains("last Administrator of"), refused.getReturnMessage());

        // The Circle can still be deleted by the Stone Administrator, and then so can the account.
        assertTrue(alter(MEMBER_1, MEMBER_2_ID, TrustLevel.ADMIN).isOk());
        final ProcessMemberRequest again = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        again.setAction(Action.DELETE);
        again.setMemberId(MEMBER_1_ID);
        final ProcessMemberResponse deleted = prepareManagementBean().processMember(again);
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
    }

    @Test
    void testARefusedDeletionNamesTheFirstCirclesAndCountsTheOthers() {
        // So many of these names are 600 characters.
        final List<String> names = IntStream.rangeClosed(100, 138).mapToObj(i -> "0 circle " + i).toList();
        names.subList(0, 37).forEach(this::createCircle);
        final String first = "The Member 'member4' is the last Member of '" + String.join("', '", names.subList(0, 37)) + '\'';
        final String rest = ", whose data nobody could read again. Delete these Circles or add another Member to them first. "
                + "The Member 'member4' is the last Administrator of 'circle3', which nobody could manage then. "
                + "Make another Member an Administrator of these Circles, or delete them, first. With 'leaveCircles' the account is deleted all the same.";
        assertRefusedDeletion(first + rest);

        names.subList(37, 39).forEach(this::createCircle);
        assertRefusedDeletion(first + " and 2 more" + rest);
    }

    private void createCircle(final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_4);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = prepareManagementBean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private void assertRefusedDeletion(final String message) {
        final ProcessMemberRequest delete = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        delete.setAction(Action.DELETE);
        delete.setMemberId(MEMBER_4_ID);
        final ProcessMemberResponse refused = prepareManagementBean().processMember(delete);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(message, refused.getReturnMessage());
    }

    /** A name which is only looked up isn't checked, so the message would repeat all of it. */
    @Test
    void testTheRefusalOfALongNameIsCut() {
        final ProcessDataTypeRequest request = prepareRequest(ProcessDataTypeRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.DELETE);
        request.setTypeName("x".repeat(1_000_000));

        final ProcessDataTypeResponse refused = prepareShareBean().processDataType(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals(2000, refused.getReturnMessage().length());
        assertTrue(refused.getReturnMessage().startsWith("No records were found with the name 'xxx"));
    }

    // =========================================================================
    // The work of an unknown name
    // =========================================================================

    @Test
    void testAnUnknownNameTakesTheIterationsOfTheAccountsNotTheSettingOfNow() {
        final Settings raised = newSettings();
        final int stored = dao.findMemberByName(MEMBER_1).getPbeIterations();
        raised.set(StandardSetting.PBE_ITERATIONS.getKey(), Integer.toString(stored * 8));
        assertEquals(stored * 8, raised.getPasswordIterations());
        final ManagementBean bean = prepareManagementBean(raised);

        final Authentication unknown = prepareRequest(Authentication.class, "nobody " + UUID.randomUUID());
        Crypto.takePasswordIterationsOfThisThread();
        assertFalse(bean.authenticated(unknown).isOk());
        final long derivedForUnknown = Crypto.takePasswordIterationsOfThisThread();

        final Authentication wrong = prepareRequest(Authentication.class, MEMBER_1);
        wrong.setCredential(credentialOf("not the passphrase of member1"));
        assertFalse(bean.authenticated(wrong).isOk());
        final long derivedForWrong = Crypto.takePasswordIterationsOfThisThread();

        assertEquals(stored, derivedForWrong, "The test accounts were made with the setting of the test data.");
        assertEquals(derivedForWrong, derivedForUnknown, "An unknown name costs what an account which was made earlier costs.");
    }

    private void tamper(final String statement, final Object... parameters) {
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertTrue(query.executeUpdate() > 0, statement);
        entityManager.clear();
    }

    private long derivedFor(final ManagementBean bean, final String name) {
        Crypto.takePasswordIterationsOfThisThread();
        final AuthenticateResponse response = bean.authenticated(prepareRequest(Authentication.class, name));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, response.getReturnMessage());
        assertFalse(entityManager.getTransaction().getRollbackOnly(), "A row which fails its check must not doom the transaction.");

        return Crypto.takePasswordIterationsOfThisThread();
    }

    @Test
    void testAnUnknownNameTakesTheCostOfTheVerifiedRowsNotOfATamperedOne() {
        // The first account is the costliest (the first of equals): its cost was raised with SQL, which fails its seal.
        tamper("UPDATE eds_members SET pbe_iterations = 50000 WHERE name_lower = ?", Constants.ADMIN_ACCOUNT);
        final ManagementBean bean = prepareManagementBean();

        assertEquals(1024, derivedFor(bean, "nobody " + UUID.randomUUID()));
        // The tampered account itself is answered the same way.
        assertEquals(1024, derivedFor(bean, Constants.ADMIN_ACCOUNT));
    }

    @Test
    void testAnUnknownNameIsAnsweredAsAWrongPassphraseWhateverIsChangedOnTheCostliestRow() {
        tamper("UPDATE eds_members SET member_role = 'STANDARD' WHERE name_lower = ?", Constants.ADMIN_ACCOUNT);
        final ManagementBean bean = prepareManagementBean();

        assertEquals(1024, derivedFor(bean, "nobody " + UUID.randomUUID()));
        assertEquals(1024, derivedFor(bean, Constants.ADMIN_ACCOUNT));
    }

    @Test
    void testAnUnknownNameTakesTheSettingWhenNoRowIsVerified() {
        tamper("UPDATE eds_members SET pbe_iterations = 50000");
        final Settings raised = newSettings();
        raised.set(StandardSetting.PBE_ITERATIONS.getKey(), "2048");
        final ManagementBean bean = prepareManagementBean(raised);

        assertEquals(2048, derivedFor(bean, "nobody " + UUID.randomUUID()));
    }

    // =========================================================================
    // What is told to a Circle
    // =========================================================================

    private ShareBean announcing(final List<DataChange> announced) {
        return new ShareBean(entityManager, null, null, null, new RecordingEvent(announced), new AuthLimitBean(entityManager, settings));
    }

    @Test
    void testNoChangeIsToldToACircleTheRequestDoesNotChange() {
        final List<DataChange> announced = new ArrayList<>();
        final ShareBean bean = announcing(announced);

        // member1 may write in circle1 only; the target of a plain add isn't used and isn't a Circle to tell.
        final ProcessDataRequest add = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "told once", 1);
        add.setTargetCircleId(CIRCLE_3_ID);
        final ProcessDataResponse added = bean.processData(add);
        assertTrue(added.isOk(), added.getReturnMessage());
        assertEquals(List.of(CIRCLE_1_ID), announced.stream().map(DataChange::circleId).toList());

        // An update which names a target Circle, which an update does not use, tells only the Circle of the object.
        announced.clear();
        final ProcessDataRequest update = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        update.setAction(Action.UPDATE);
        update.setDataId(added.getDataId());
        update.setTargetCircleId(CIRCLE_3_ID);
        update.setDataName("told twice");
        final ProcessDataResponse updated = bean.processData(update);
        assertTrue(updated.isOk(), updated.getReturnMessage());
        assertEquals(List.of(CIRCLE_1_ID), announced.stream().map(DataChange::circleId).toList());

        // An add which names the object of another Circle as dataId tells nobody about that Circle.
        announced.clear();
        final ProcessDataRequest again = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "told thrice", 1);
        again.setDataId(added.getDataId());
        final ProcessDataResponse third = bean.processData(again);
        assertTrue(third.isOk(), third.getReturnMessage());
        assertEquals(List.of(CIRCLE_1_ID), announced.stream().map(DataChange::circleId).toList());
    }

    @Test
    void testACopyTellsOnlyTheTargetCircleOfTheNewObject() {
        final List<DataChange> announced = new ArrayList<>();
        final ShareBean bean = announcing(announced);
        final ProcessDataResponse added = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "to copy", 1));
        assertTrue(added.isOk(), added.getReturnMessage());
        announced.clear();

        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        copy.setAction(Action.COPY);
        copy.setDataId(added.getDataId());
        copy.setTargetCircleId(CIRCLE_2_ID);
        final ProcessDataResponse copied = bean.processData(copy);
        assertTrue(copied.isOk(), copied.getReturnMessage());
        // Nothing changed in the Circle it was copied from.
        assertEquals(List.of(new DataChange(CIRCLE_2_ID, copied.getDataId())), announced);

        announced.clear();
        final ProcessDataRequest again = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        again.setAction(Action.COPY);
        again.setDataId(added.getDataId());
        again.setTargetCircleId(CIRCLE_1_ID);
        again.setDataName("copied in the same Circle");
        final ProcessDataResponse inside = bean.processData(again);
        assertTrue(inside.isOk(), inside.getReturnMessage());
        assertEquals(List.of(new DataChange(CIRCLE_1_ID, inside.getDataId())), announced);
    }
}
