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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>An account which an administrator made carries the passphrase which the
 * administrator knows, so its Member must choose their own before anything
 * else is allowed (SECURITY.md, "A passphrase is the Member's alone"): a login,
 * the change of the passphrase, the reading of the own account and a logout
 * are, every other request answers PASSPHRASE_CHANGE_REQUIRED.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PassphraseChoiceTest extends DatabaseSetup {

    private static final String NEW_MEMBER = "made by the administrator";
    private static final String OWN_PASSPHRASE_OF = "the Member's own choice";

    @Test
    void testAnAccountMadeByAnAdministratorMustChooseItsPassphrase() {
        final ManagementBean bean = prepareManagementBean();
        final String memberId = createMember(bean, NEW_MEMBER);

        assertTrue(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());
        // The answer about the account says so, to the Member and to others.
        final FetchMemberRequest own = prepareRequest(FetchMemberRequest.class, NEW_MEMBER);
        own.setMemberId(memberId);
        assertTrue(bean.fetchMembers(own).getMembers().getFirst().isMustChangePassphrase());
        final FetchMemberRequest others = prepareRequest(FetchMemberRequest.class, MEMBER_1);
        others.setMemberId(memberId);
        assertTrue(bean.fetchMembers(others).getMembers().getFirst().isMustChangePassphrase());
        // And not for those who chose their own.
        final FetchMemberRequest chosen = prepareRequest(FetchMemberRequest.class, MEMBER_1);
        chosen.setMemberId(MEMBER_1_ID);
        assertFalse(bean.fetchMembers(chosen).getMembers().getFirst().isMustChangePassphrase());
        assertFalse(dao.findMemberByName(Constants.ADMIN_ACCOUNT).isMustChangePassphrase());
    }

    @Test
    void testOnlyTheLoginTheOwnAccountThePassphraseAndTheLogoutAreAllowed() {
        final ManagementBean bean = prepareManagementBean();
        final String memberId = createMember(bean, NEW_MEMBER);

        // A login works, and gives a Session, which doesn't open more.
        final ProcessMemberResponse login = bean.processMember(memberRequest(NEW_MEMBER, Action.LOGIN));
        assertTrue(login.isOk(), login.getReturnMessage());
        assertNotNull(login.getSession());

        final ProcessCircleRequest circle = prepareRequest(ProcessCircleRequest.class, NEW_MEMBER);
        circle.setAction(Action.CREATE);
        circle.setCircleName("a room");
        assertRefused(bean.processCircle(circle).getReturnCode());

        final ProcessCircleRequest bySession = prepareSessionRequest(ProcessCircleRequest.class, login.getSession());
        bySession.setAction(Action.CREATE);
        bySession.setCircleName("a room");
        final ProcessCircleResponse refused = bean.processCircle(bySession);
        assertRefused(refused.getReturnCode());
        assertEquals("The account has the passphrase which an administrator made it with; choose a new passphrase first.", refused.getReturnMessage());

        // The administrator can't make a Circle for them, as nothing of a Circle is wrapped to the keys of an account
        // which has not chosen. A Circle which an earlier build made for them is one they are in, and no Data Object
        // can be added to it either.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), bean.processCircle(circleFor(memberId)).getReturnCode());
        hasChosenPassphrase(NEW_MEMBER);
        final ProcessCircleResponse room = bean.processCircle(circleFor(memberId));
        assertTrue(room.isOk(), room.getReturnMessage());
        final MemberEntity unchosenAgain = dao.findMemberByName(NEW_MEMBER);
        unchosenAgain.setMustChangePassphrase(true);
        save(unchosenAgain);
        assertRefused(prepareShareBean().processData(prepareAddDataRequest(NEW_MEMBER, room.getCircleId(), "a file", 10)).getReturnCode());

        // The list of Members, and another Member's account, are not the own account.
        assertRefused(bean.fetchMembers(prepareRequest(FetchMemberRequest.class, NEW_MEMBER)).getReturnCode());
        final FetchMemberRequest another = prepareRequest(FetchMemberRequest.class, NEW_MEMBER);
        another.setMemberId(MEMBER_1_ID);
        assertRefused(bean.fetchMembers(another).getReturnCode());

        // A change which is not the passphrase, with the passphrase or a Session.
        final ProcessMemberRequest avatar = memberRequest(NEW_MEMBER, Action.UPDATE);
        avatar.setAvatar("raven");
        assertRefused(bean.processMember(avatar).getReturnCode());
        final ProcessMemberRequest bySessionNew = sessionMemberRequest(login.getSession(), Action.UPDATE);
        bySessionNew.setNewCredential(credentialOf(OWN_PASSPHRASE_OF));
        assertRefused(bean.processMember(bySessionNew).getReturnCode());
        assertTrue(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());

        // The own account is read, and the Session ends.
        final FetchMemberRequest own = prepareSessionRequest(FetchMemberRequest.class, login.getSession());
        own.setMemberId(memberId);
        assertTrue(bean.fetchMembers(own).isOk());
        assertTrue(bean.processMember(sessionMemberRequest(login.getSession(), Action.LOGOUT)).isOk());
    }

    @Test
    void testChoosingAPassphraseOpensTheAccount() {
        final ManagementBean bean = prepareManagementBean();
        createMember(bean, NEW_MEMBER);

        final ProcessMemberRequest choose = memberRequest(NEW_MEMBER, Action.UPDATE);
        choose.setNewCredential(credentialOf(OWN_PASSPHRASE_OF));
        final ProcessMemberResponse chosen = bean.processMember(choose);
        assertTrue(chosen.isOk(), chosen.getReturnMessage());
        assertFalse(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());

        // The old passphrase, which the administrator knows, opens nothing now.
        final ProcessCircleRequest old = prepareRequest(ProcessCircleRequest.class, NEW_MEMBER);
        old.setAction(Action.CREATE);
        old.setCircleName("a room");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.processCircle(old).getReturnCode());

        final ProcessCircleRequest own = prepareRequest(ProcessCircleRequest.class, NEW_MEMBER);
        own.setCredential(credentialOf(OWN_PASSPHRASE_OF));
        own.setAction(Action.CREATE);
        own.setCircleName("a room");
        final ProcessCircleResponse created = bean.processCircle(own);
        assertTrue(created.isOk(), created.getReturnMessage());
    }

    @Test
    void testTheNewPassphraseMustBeAnother() {
        final ManagementBean bean = prepareManagementBean();
        createMember(bean, NEW_MEMBER);

        // The passphrase which the administrator knows would change nothing.
        final ProcessMemberRequest same = memberRequest(NEW_MEMBER, Action.UPDATE);
        same.setNewCredential(credentialOf(NEW_MEMBER));
        final ProcessMemberResponse refused = bean.processMember(same);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());
    }

    // Criteria 1, 2, 3, 5: the new passphrase in another form of the first one is refused, and the refusal changes nothing.
    @Test
    void testTheFirstPassphraseInAnotherFormIsRefusedAsTheNewOne() {
        final String composed = "caf\u00e9 cr\u00e8me br\u00fbl\u00e9e, bitte: 7-Zwerge";
        final String[] forms = {
            composed,
            Normalizer.normalize(composed, Normalizer.Form.NFD),
            "caf\u00e9\u00a0cr\u00e8me\u00a0br\u00fbl\u00e9e, bitte: \uff17-Zwerge"
        };
        final ManagementBean bean = prepareManagementBean();
        createMemberWith(bean, NEW_MEMBER, composed.getBytes(StandardCharsets.UTF_8));
        final String salt = dao.findMemberByName(NEW_MEMBER).getSalt();

        for (final String form : forms) {
            final ProcessMemberRequest same = memberRequest(NEW_MEMBER, Action.UPDATE);
            same.setCredential(composed.getBytes(StandardCharsets.UTF_8));
            same.setNewCredential(form.getBytes(StandardCharsets.UTF_8));
            final ProcessMemberResponse refused = bean.processMember(same);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals("The new passphrase is the one the account was made with; choose another.", refused.getReturnMessage());
            assertTrue(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());
            assertEquals(salt, dao.findMemberByName(NEW_MEMBER).getSalt());
        }

        // The first passphrase, in its decomposed form, still logs in, and the account is as it was.
        final ProcessMemberRequest login = memberRequest(NEW_MEMBER, Action.LOGIN);
        login.setCredential(Normalizer.normalize(composed, Normalizer.Form.NFD).getBytes(StandardCharsets.UTF_8));
        assertTrue(bean.processMember(login).isOk());
        assertTrue(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());
        assertEquals(salt, dao.findMemberByName(NEW_MEMBER).getSalt());

        // Criterion 4: another passphrase, also one which differs in case only, makes the first choice.
        final ProcessMemberRequest choose = memberRequest(NEW_MEMBER, Action.UPDATE);
        choose.setCredential(composed.getBytes(StandardCharsets.UTF_8));
        choose.setNewCredential(composed.toUpperCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        final ProcessMemberResponse chosen = bean.processMember(choose);
        assertTrue(chosen.isOk(), chosen.getReturnMessage());
        assertFalse(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());
    }

    // Criterion 4: a passphrase with one letter changed is another passphrase.
    @Test
    void testAPassphraseWithOneLetterChangedMakesTheFirstChoice() {
        final String composed = "caf\u00e9 cr\u00e8me br\u00fbl\u00e9e, bitte: 7-Zwerge";
        final ManagementBean bean = prepareManagementBean();
        createMemberWith(bean, NEW_MEMBER, composed.getBytes(StandardCharsets.UTF_8));

        final ProcessMemberRequest choose = memberRequest(NEW_MEMBER, Action.UPDATE);
        choose.setCredential(composed.getBytes(StandardCharsets.UTF_8));
        choose.setNewCredential("caf\u00e9 cr\u00e8me br\u00fbl\u00e9e, bitte: 7-Zwergen".getBytes(StandardCharsets.UTF_8));
        final ProcessMemberResponse chosen = bean.processMember(choose);
        assertTrue(chosen.isOk(), chosen.getReturnMessage());
        assertFalse(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());
    }

    @Test
    void testAMemberWhoChoseTheirPassphraseMayChangeItToAnyOther() {
        final ManagementBean bean = prepareManagementBean();

        // Without the flag, the rule of another passphrase doesn't apply.
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setNewCredential(credentialOf(MEMBER_1));
        assertTrue(bean.processMember(request).isOk());
    }

    @Test
    void testAnAdministratorCanNotResetThePassphraseOfAnAccount() {
        final ManagementBean bean = prepareManagementBean();
        createMember(bean, NEW_MEMBER);
        final String memberId = dao.findMemberByName(NEW_MEMBER).getExternalId();
        final ProcessMemberRequest choose = memberRequest(NEW_MEMBER, Action.UPDATE);
        choose.setNewCredential(credentialOf(OWN_PASSPHRASE_OF));
        assertTrue(bean.processMember(choose).isOk());

        // The only requests of an administrator which name another account
        // are the role, the invalidation and the deletion; none sets a
        // passphrase, and the flag isn't set by them again.
        final ProcessMemberRequest alter = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        alter.setAction(Action.ALTER);
        alter.setMemberId(memberId);
        alter.setMemberRole(MemberRole.ADMIN);
        assertTrue(bean.processMember(alter).isOk());
        assertFalse(dao.findMemberByName(NEW_MEMBER).isMustChangePassphrase());

        final ProcessMemberRequest withNew = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        withNew.setAction(Action.UPDATE);
        withNew.setMemberId(memberId);
        withNew.setNewCredential(credentialOf("the administrator's choice"));
        assertTrue(bean.processMember(withNew).isOk());
        // It changed the administrator's own passphrase, not the Member's.
        final ProcessCircleRequest still = prepareRequest(ProcessCircleRequest.class, NEW_MEMBER);
        still.setCredential(credentialOf(OWN_PASSPHRASE_OF));
        still.setAction(Action.CREATE);
        still.setCircleName("still theirs");
        assertTrue(bean.processCircle(still).isOk());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private String createMember(final ManagementBean bean, final String account) {
        return createMemberWith(bean, account, credentialOf(account));
    }

    private String createMemberWith(final ManagementBean bean, final String account, final byte[] passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(account);
        request.setNewCredential(passphrase);
        final ProcessMemberResponse response = bean.processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getMemberId();
    }

    private static ProcessCircleRequest circleFor(final String memberId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setCircleName("made for the new Member");
        request.setMemberId(memberId);

        return request;
    }

    private static ProcessMemberRequest memberRequest(final String account, final Action action) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(action);

        return request;
    }

    private static ProcessMemberRequest sessionMemberRequest(final byte[] session, final Action action) {
        final ProcessMemberRequest request = prepareSessionRequest(ProcessMemberRequest.class, session);
        request.setAction(action);

        return request;
    }

    private static void assertRefused(final int returnCode) {
        assertEquals(ReturnCode.PASSPHRASE_CHANGE_REQUIRED.getCode(), returnCode);
    }
}
