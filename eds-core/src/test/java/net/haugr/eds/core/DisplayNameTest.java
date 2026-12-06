/*
 * EDS, Encrypted Data Share - open source Cryptographic Sharing system.
 * Copyright (c) 2016-2026, haugr.net
 * mailto: eds AT haugr DOT net
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy
 * of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 */
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The display name of a Member: the name the person chose to be shown to
 * others. It is not unique, never empty, and stored trimmed.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DisplayNameTest extends DatabaseSetup {

    @Test
    void testNewAccountStartsWithItsAccountName() {
        final ManagementBean bean = prepareManagementBean();
        final String account = "plain account";

        final ProcessMemberResponse created = createAccount(bean, account, null);

        assertTrue(created.isOk(), created.getReturnMessage());
        assertEquals(account, displayNameOf(bean, created.getMemberId()));
        // The prepared accounts of the tests have one too.
        assertEquals(MEMBER_1, displayNameOf(bean, MEMBER_1_ID));
    }

    @Test
    void testAdministratorGivesAnInitialDisplayNameWhichIsStoredTrimmed() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessMemberResponse created = createAccount(bean, "named account", "  Alice 🐦 Hansen \t");

        assertTrue(created.isOk(), created.getReturnMessage());
        assertEquals("Alice 🐦 Hansen", displayNameOf(bean, created.getMemberId()));
    }

    @Test
    void testADisplayNameIsStoredWithPlainSpaces() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessMemberResponse created = createAccount(bean, "spaced account", "Alice\u00A0\u202F Hansen\u3000Jr");
        assertTrue(created.isOk(), created.getReturnMessage());
        assertEquals("Alice Hansen Jr", displayNameOf(bean, created.getMemberId()));

        assertTrue(updateOwnDisplayName(bean, "The\u00A0\u00A0Raven").isOk());
        assertEquals("The Raven", displayNameOf(bean, MEMBER_1_ID));
        // A character which draws nothing or a box is refused, as is a stack of marks.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), updateOwnDisplayName(bean, "The\uFFFCRaven").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), updateOwnDisplayName(bean, "x\u0301\u0300\u0323\u0307\u0308").getReturnCode());
        assertEquals("The Raven", displayNameOf(bean, MEMBER_1_ID));
    }

    @Test
    void testAdministratorCannotGiveAnInvalidInitialDisplayName() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessMemberResponse created = createAccount(bean, "bad named account", "   ");

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), created.getReturnCode());
        assertTrue(created.getReturnMessage().contains(Constants.FIELD_DISPLAY_NAME));
    }

    @Test
    void testPersonChangesTheOwnDisplayName() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessMemberResponse response = updateOwnDisplayName(bean, "  The Raven  ");

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals("The Raven", displayNameOf(bean, MEMBER_1_ID));
        // Others see it among the Trustees of a shared Circle.
        assertEquals("The Raven", trusteeOfMember1InCircle1(bean).getDisplayName());
        // The account name is the technical name and stays.
        assertEquals(MEMBER_1, fetchMember(bean, MEMBER_1_ID).getMembers().getFirst().getAccountName());
    }

    @Test
    void testDisplayNameStaysWithoutOneInTheRequest() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(updateOwnDisplayName(bean, "Kept").isOk());

        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setAvatar("raven");
        assertTrue(bean.processMember(request).isOk());

        assertEquals("Kept", displayNameOf(bean, MEMBER_1_ID));
    }

    @Test
    void testTwoAccountsMayShareADisplayName() {
        final ManagementBean bean = prepareManagementBean();

        assertTrue(updateOwnDisplayName(bean, "Same Name").isOk());
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        request.setAction(Action.UPDATE);
        request.setDisplayName("Same Name");
        final ProcessMemberResponse second = bean.processMember(request);

        assertTrue(second.isOk(), second.getReturnMessage());
        assertEquals("Same Name", displayNameOf(bean, MEMBER_1_ID));
        assertEquals("Same Name", displayNameOf(bean, MEMBER_2_ID));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "\t\n", "\u00A0\u2003", "a\u0007b", "a\nb", "a\u202Eb", "a\u200D", "\u200Db", "a\u200Bb", "\u0000" })
    void testEmptyBlankControlAndFormatCharactersAreRefused(final String displayName) {
        final ManagementBean bean = prepareManagementBean();

        final ProcessMemberResponse response = updateOwnDisplayName(bean, displayName);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains(Constants.FIELD_DISPLAY_NAME));
        assertEquals(MEMBER_1, displayNameOf(bean, MEMBER_1_ID));
    }

    @Test
    void testLengthLimitIsCountedAfterTrimming() {
        final ManagementBean bean = prepareManagementBean();
        final String longest = "x".repeat(Constants.MAX_DISPLAY_NAME_LENGTH);

        final ProcessMemberResponse tooLong = updateOwnDisplayName(bean, longest + "y");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), tooLong.getReturnCode());

        // Spaces around it don't count, and aren't stored.
        final ProcessMemberResponse fits = updateOwnDisplayName(bean, "   " + longest + "   ");
        assertTrue(fits.isOk(), fits.getReturnMessage());
        assertEquals(longest, displayNameOf(bean, MEMBER_1_ID));
    }

    @Test
    void testInvitationStartsWithItsNameAndTheInvitedPersonMayChooseWhenAccepting() {
        final ManagementBean bean = prepareManagementBean();

        final String chosen = "invitee";
        final String left = "invitee without choice";
        final ProcessMemberResponse first = invite(bean, chosen);
        final ProcessMemberResponse second = invite(bean, left);
        assertEquals(chosen, displayNameOf(bean, first.getMemberId()));

        final ProcessMemberResponse accepted = accept(bean, chosen, first.getInvitation(), "  Ingrid of the Hearth ");
        assertTrue(accepted.isOk(), accepted.getReturnMessage());
        assertEquals("Ingrid of the Hearth", displayNameOf(bean, first.getMemberId()));

        final ProcessMemberResponse acceptedWithout = accept(bean, left, second.getInvitation(), null);
        assertTrue(acceptedWithout.isOk(), acceptedWithout.getReturnMessage());
        assertEquals(left, displayNameOf(bean, second.getMemberId()));
    }

    @Test
    void testInvitationIsNotAcceptedWithAnInvalidDisplayName() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = invite(bean, "careful invitee");

        final ProcessMemberResponse refused = accept(bean, "careful invitee", invited.getInvitation(), "bad\u202Ename");

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("careful invitee", displayNameOf(bean, invited.getMemberId()));
    }

    @Test
    void testMemberListsCarryTheDisplayName() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(updateOwnDisplayName(bean, "Listed").isOk());

        final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, MEMBER_2);
        final FetchMemberResponse all = bean.fetchMembers(request);

        assertTrue(all.isOk(), all.getReturnMessage());
        assertTrue(all.getMembers().stream().allMatch(m -> (m.getDisplayName() != null) && !m.getDisplayName().isBlank()));
        assertTrue(all.getMembers().stream().anyMatch(m -> MEMBER_1_ID.equals(m.getMemberId()) && "Listed".equals(m.getDisplayName())));
    }

    private ProcessMemberResponse createAccount(final ManagementBean bean, final String account, final String displayName) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(account);
        request.setNewCredential(credentialOf(account));
        request.setDisplayName(displayName);
        return bean.processMember(request);
    }

    private ProcessMemberResponse invite(final ManagementBean bean, final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.INVITE);
        request.setNewAccountName(account);
        final ProcessMemberResponse response = bean.processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response;
    }

    private ProcessMemberResponse accept(final ManagementBean bean, final String account, final byte[] token, final String displayName) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(account);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token);
        request.setNewCredential(Crypto.stringToBytes(NEW_PASSPHRASE));
        request.setDisplayName(displayName);
        return bean.processMember(request);
    }

    private ProcessMemberResponse updateOwnDisplayName(final ManagementBean bean, final String displayName) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setDisplayName(displayName);
        return bean.processMember(request);
    }

    private FetchMemberResponse fetchMember(final ManagementBean bean, final String memberId) {
        final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setMemberId(memberId);
        final FetchMemberResponse response = bean.fetchMembers(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response;
    }

    private String displayNameOf(final ManagementBean bean, final String memberId) {
        return fetchMember(bean, memberId).getMembers().getFirst().getDisplayName();
    }

    private Trustee trusteeOfMember1InCircle1(final ManagementBean bean) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, MEMBER_2);
        request.setCircleId(CIRCLE_1_ID);
        final FetchTrusteeResponse response = bean.fetchTrustees(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getTrustees().stream().filter(t -> MEMBER_1_ID.equals(t.getMemberId())).findFirst().orElseThrow();
    }
}
