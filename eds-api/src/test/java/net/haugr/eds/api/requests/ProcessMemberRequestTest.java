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
package net.haugr.eds.api.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.TestUtilities;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class ProcessMemberRequestTest {

    @Test
    void testClassFlow() {
        final String memberId = UUID.randomUUID().toString();
        final String newAccountName = "New AccountName";
        final String newCredential = "New Credential";
        final String publicKey = UUID.randomUUID().toString();

        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.CREATE);
        request.setMemberId(memberId);
        request.setMemberRole(MemberRole.ADMIN);
        request.setNewAccountName(newAccountName);
        request.setNewCredential(TestUtilities.convert(newCredential));
        request.setPublicKey(publicKey);
        final Map<String, String> errors = request.validate();

        assertTrue(errors.isEmpty());
        assertEquals(Constants.ADMIN_ACCOUNT, request.getAccountName());
        assertEquals(Constants.ADMIN_ACCOUNT, TestUtilities.convert(request.getCredential()));
        assertEquals(Action.CREATE, request.getAction());
        assertEquals(memberId, request.getMemberId());
        assertEquals(MemberRole.ADMIN, request.getMemberRole());
        assertEquals(newAccountName, request.getNewAccountName());
        assertEquals(newCredential, TestUtilities.convert(request.getNewCredential()));
        assertEquals(publicKey, request.getPublicKey());
    }

    @Test
    void testEmptyClass() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        final Map<String, String> errors = request.validate();

        assertEquals(2, errors.size());
        assertEquals("The Session (Credential) is missing.", errors.get(Constants.FIELD_CREDENTIAL));
        assertEquals("No action has been provided.", errors.get(Constants.FIELD_ACTION));
    }

    @Test
    void testInvalidAction() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.ADD);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("Not supported Action has been provided.", errors.get(Constants.FIELD_ACTION));
    }

    @Test
    void testActionCreate() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setNewAccountName("New AccountName");
        request.setNewCredential(TestUtilities.convert("New Credential"));
        request.setAction(Action.CREATE);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionCreateFail() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.CREATE);

        final Map<String, String> errors = request.validate();
        assertEquals(2, errors.size());
        assertEquals("The New Account Name is missing.", errors.get(Constants.FIELD_NEW_ACCOUNT_NAME));
        assertEquals("The Credentials are required to create new Account.", errors.get(Constants.FIELD_NEW_CREDENTIAL));
    }

    @Test
    void testActionInvite() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setNewAccountName("New AccountName");
        request.setAction(Action.INVITE);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionInviteFail() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.INVITE);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The New Account Name is missing.", errors.get(Constants.FIELD_NEW_ACCOUNT_NAME));
    }

    @Test
    void testActionLogin() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setCredential(TestUtilities.convert(UUID.randomUUID().toString()));
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setNewCredential(TestUtilities.convert(UUID.randomUUID().toString()));
        request.setAction(Action.LOGIN);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionLoginFail() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAction(Action.LOGIN);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The Session (Credential) is missing.", errors.get(Constants.FIELD_CREDENTIAL));
    }

    @Test
    void testInvitationIsOnlyForTheUpdateRequest() {
        for (final Action action : new Action[] { Action.LOGIN, Action.LOGOUT, Action.INVALIDATE, Action.DELETE, Action.CREATE, Action.INVITE, Action.ALTER }) {
            final ProcessMemberRequest request = new ProcessMemberRequest();
            request.setAccountName("alice");
            request.setCredential(TestUtilities.convert(UUID.randomUUID().toString()));
            request.setCredentialType(CredentialType.INVITATION);
            request.setAction(action);

            final Map<String, String> errors = request.validate();
            assertEquals("The invitation is only for the update request which accepts it.", errors.get(Constants.FIELD_CREDENTIALTYPE), action.name());
        }

        final ProcessMemberRequest update = new ProcessMemberRequest();
        update.setAccountName("alice");
        update.setCredential(TestUtilities.convert(UUID.randomUUID().toString()));
        update.setCredentialType(CredentialType.INVITATION);
        update.setAction(Action.UPDATE);
        assertTrue(update.validate().isEmpty());
    }

    @Test
    void testActionLogout() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setCredentialType(CredentialType.SESSION);
        request.setAction(Action.LOGOUT);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionLogoutFail() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAction(Action.LOGOUT);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The Session (Credential) is missing.", errors.get(Constants.FIELD_CREDENTIAL));
    }

    @Test
    void testActionAlter() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setMemberId(UUID.randomUUID().toString());
        request.setMemberRole(MemberRole.ADMIN);
        request.setAction(Action.ALTER);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionAlterFail() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setMemberId("123");
        request.setAction(Action.ALTER);

        final Map<String, String> errors = request.validate();
        assertEquals(2, errors.size());
        assertEquals("The given memberId is invalid.", errors.get(Constants.FIELD_MEMBER_ID));
        assertEquals("The Role is missing.", errors.get(Constants.FIELD_MEMBER_ROLE));
    }

    @Test
    void testActionUpdate() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setNewAccountName("Updated AccountName");
        request.setAction(Action.UPDATE);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testDisplayNameIsCheckedTrimmedOnUpdateAndCreate() {
        for (final Action action : new Action[] { Action.UPDATE, Action.CREATE }) {
            final ProcessMemberRequest request = displayNameRequest(action);

            request.setDisplayName("  Alice \uD83D\uDC26 Hansen  ");
            assertTrue(request.validate().isEmpty());
            // 100 characters after trimming is fine, 101 is not.
            request.setDisplayName("  " + "x".repeat(Constants.MAX_DISPLAY_NAME_LENGTH) + "  ");
            assertTrue(request.validate().isEmpty());
            request.setDisplayName("x".repeat(Constants.MAX_DISPLAY_NAME_LENGTH + 1));
            assertTrue(request.validate().containsKey(Constants.FIELD_DISPLAY_NAME));
            // Not given: nothing to check.
            request.setDisplayName(null);
            assertTrue(request.validate().isEmpty());
        }
    }

    @Test
    void testDisplayNameRefusesEmptyBlankControlAndFormatCharacters() {
        final ProcessMemberRequest request = displayNameRequest(Action.UPDATE);

        for (final String value : new String[] { "", "   ", "\t", "\u00A0", "a\u0000b", "a\u0007b", "a\nb", "a\u202Eb", "a\u200D", "\u200Db", "a\u200Bb", "a\uFEFFb" }) {
            request.setDisplayName(value);
            assertTrue(request.validate().containsKey(Constants.FIELD_DISPLAY_NAME), "Accepted: " + value.codePoints().boxed().toList());
        }
    }

    @Test
    void testTrimmedDisplayNameIsWhatIsChecked() {
        assertEquals("Alice", ProcessMemberRequest.trimmedDisplayName(" \t Alice \n"));
    }

    private static ProcessMemberRequest displayNameRequest(final Action action) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(action);
        request.setNewAccountName("Display Named");
        request.setNewCredential(TestUtilities.convert("New Credential"));
        return request;
    }

    @Test
    void testActionUpdateFail() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setNewAccountName("Ridiculously and invalid Name for an Account - it has to exceed our total maximum, hence this awfully name.");
        request.setAction(Action.UPDATE);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The newAccountName may not exceed 75 characters.", errors.get(Constants.FIELD_NEW_ACCOUNT_NAME));
    }

    @Test
    void testInvalidate() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.INVALIDATE);
        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionDelete() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setMemberId(UUID.randomUUID().toString());
        request.setAction(Action.DELETE);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionDeleteFail() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setMemberId("Invalid Member Id");
        request.setAction(Action.DELETE);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The given memberId is invalid.", errors.get(Constants.FIELD_MEMBER_ID));
    }

    @Test
    void testNewCredentialIsBounded() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.CREATE);
        request.setNewAccountName("bob");
        request.setNewCredential(new byte[Constants.MAX_CREDENTIAL_LENGTH]);
        assertTrue(request.validate().isEmpty());

        request.setNewCredential(new byte[Constants.MAX_CREDENTIAL_LENGTH + 1]);
        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The new Credential must be at most " + Constants.MAX_CREDENTIAL_LENGTH + " bytes.", errors.get(Constants.FIELD_NEW_CREDENTIAL));
    }

    /**
     * PQC-1a: the field of a Member's E2E keys holds keys of a post-quantum suite as the note defines them: entries of
     * {@code eds-e2e:1:<suite>:} and Base64url (2232 characters for a hybrid ML-KEM-1024 + P-384 key), separated by a dot;
     * 14 of them fit, a 15th is over the limit, and what the alphabet does not allow (a space, a comma, a quote, a brace)
     * is refused whatever the length.
     */
    @Test
    void testPublicKeyHoldsAListOfHybridKeys() {
        final String entry = "eds-e2e:1:2:" + "AbC-_09".repeat(2220 / 7) + "A".repeat(2220 % 7);
        assertEquals(2232, entry.length());
        final ProcessMemberRequest request = updateWith(entry + "." + "eds-e2e:1:1:" + "B".repeat(130));
        assertTrue(request.validate().isEmpty());

        request.setPublicKey(String.join(".", Collections.nCopies(14, entry)));
        assertTrue(request.validate().isEmpty());
        request.setPublicKey(String.join(".", Collections.nCopies(15, entry)));
        assertEquals("The publicKey must be at most " + Constants.MAX_PUBLIC_KEY_LENGTH + " characters.", request.validate().get(Constants.FIELD_PUBLIC_KEY));

        for (final String refused : new String[] { entry + " " + entry, entry + "," + entry, "{" + entry + "}", "\"" + entry }) {
            request.setPublicKey(refused);
            assertEquals("The publicKey may only hold letters, digits and the characters . _ : + / = -", request.validate().get(Constants.FIELD_PUBLIC_KEY));
        }
    }

    private static ProcessMemberRequest updateWith(final String publicKey) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.UPDATE);
        request.setPublicKey(publicKey);
        return request;
    }

    /** The settings, the vault and the secret of an invitation are stored as given, so the spaces around them count. */
    @Test
    void testTheSpacesAroundAStoredValueCount() {
        final ProcessMemberRequest update = updateWith(null);
        update.setSettings(" " + "s".repeat(Constants.MAX_MEMBER_SETTINGS_LENGTH - 1));
        update.setVault("v".repeat(Constants.MAX_VAULT_LENGTH - 1) + " ");
        assertEquals(Map.of(), update.validate());

        update.setSettings(" " + "s".repeat(Constants.MAX_MEMBER_SETTINGS_LENGTH));
        update.setVault("v".repeat(Constants.MAX_VAULT_LENGTH) + " ");
        final Map<String, String> errors = update.validate();
        assertEquals("The settings must be at most " + Constants.MAX_MEMBER_SETTINGS_LENGTH + " characters.", errors.get(Constants.FIELD_SETTINGS));
        assertEquals("The vault must be at most " + Constants.MAX_VAULT_LENGTH + " characters.", errors.get(Constants.FIELD_VAULT));

        final ProcessMemberRequest invite = updateWith(null);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName("bob");
        invite.setCircleId(UUID.randomUUID().toString());
        invite.setSecret(" " + "s".repeat(Constants.MAX_SECRET_LENGTH));
        assertEquals("The secret must be at most " + Constants.MAX_SECRET_LENGTH + " characters.", invite.validate().get(Constants.FIELD_SECRET));
    }

    /** The longest message of the stone names each field which is wrong; it is given whole. */
    @Test
    void testTheErrorsOfARequestWithEveryFieldWrongFitInAMessage() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setAccountName("x".repeat(Constants.MAX_NAME_LENGTH + 1));
        request.setCredential(new byte[1]);
        request.setClaimCode("x".repeat(100_000));
        request.setNewCredential(new byte[Constants.MAX_CREDENTIAL_LENGTH + 1]);
        request.setNewAccountName("x".repeat(Constants.MAX_NAME_LENGTH + 1));
        request.setDisplayName("");
        request.setAvatar("?");
        request.setSettings("x".repeat(Constants.MAX_MEMBER_SETTINGS_LENGTH + 1));
        request.setVault("x".repeat(Constants.MAX_VAULT_LENGTH + 1));
        request.setPublicKey("?");
        final Map<String, String> errors = request.validate();

        assertEquals(10, errors.size(), errors::toString);
        final int length = errors.toString().length() + "Request Object contained errors:".length() + errors.size() * "\nKey: , Error: ".length();
        assertTrue(length < Constants.MAX_RETURN_MESSAGE_LENGTH, () -> "The message has " + length + " characters.");
    }
}
