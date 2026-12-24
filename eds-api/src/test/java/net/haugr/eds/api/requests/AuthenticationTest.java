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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.TestUtilities;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class AuthenticationTest {

    private static final byte[] CREDENTIAL = {};

    @Test
    void testClassFlow() {
        final String name = "Authentication Name";
        final String credentials = "Member Passphrase";
        final CredentialType type = CredentialType.INVITATION;

        final Authentication authentication = new Authentication();
        assertNotEquals(name, authentication.getAccountName());
        assertNotEquals(type, authentication.getCredentialType());
        assertNotEquals(credentials, TestUtilities.convert(authentication.getCredential()));

        authentication.setAccountName(name);
        authentication.setCredentialType(type);
        authentication.setCredential(TestUtilities.convert(credentials));
        assertEquals(name, authentication.getAccountName());
        assertEquals(type, authentication.getCredentialType());
        assertEquals(credentials, TestUtilities.convert(authentication.getCredential()));

        final Map<String, String> errors = authentication.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testClaimCode() {
        final Authentication authentication = new Authentication();
        authentication.setAccountName("claimer");
        authentication.setCredential(TestUtilities.convert("Member Passphrase"));
        assertNull(authentication.getClaimCode());
        assertTrue(authentication.validate().isEmpty());

        authentication.setClaimCode("ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ");
        assertEquals("ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ", authentication.getClaimCode());
        assertTrue(authentication.validate().isEmpty());

        authentication.setClaimCode("x".repeat(Constants.MAX_CLAIM_CODE_LENGTH));
        assertTrue(authentication.validate().isEmpty());

        authentication.setClaimCode("x".repeat(Constants.MAX_CLAIM_CODE_LENGTH + 1));
        final Map<String, String> errors = authentication.validate();
        assertEquals(1, errors.size());
        assertEquals("The ClaimCode is too long.", errors.get(Constants.FIELD_CLAIM_CODE));
    }

    @Test
    void testEmptyClass() {
        final Authentication authentication = new Authentication();
        authentication.setAccountName("");
        authentication.setCredentialType(null);

        final Map<String, String> errors = authentication.validate();
        assertEquals(2, errors.size());
        assertEquals("AccountName is missing, null or invalid.", errors.get(Constants.FIELD_ACCOUNT_NAME));
        assertEquals("The Credential is missing.", errors.get(Constants.FIELD_CREDENTIAL));
    }

    @Test
    void testSessionEmptyCredential() {
        final Authentication authentication = new Authentication();
        authentication.setCredentialType(CredentialType.SESSION);

        final Map<String, String> errors = authentication.validate();
        assertEquals(1, errors.size());
        assertEquals("The Session (Credential) is missing.", errors.get(Constants.FIELD_CREDENTIAL));
    }

    @Test
    void testEmptyClassEmptyCredential() {
        final Authentication authentication = new Authentication();
        authentication.setAccountName("");
        authentication.setCredential(CREDENTIAL);
        authentication.setCredentialType(null);

        final Map<String, String> errors = authentication.validate();
        assertEquals(2, errors.size());
        assertEquals("AccountName is missing, null or invalid.", errors.get(Constants.FIELD_ACCOUNT_NAME));
        assertEquals("The Credential is missing.", errors.get(Constants.FIELD_CREDENTIAL));
    }

    @Test
    void testMissingCredentialTypePassphrase() {
        final Authentication authentication = new Authentication();
        authentication.setAccountName("AccountName");
        final Map<String, String> errors = authentication.validate();

        assertEquals(1, errors.size());
        assertEquals("The Credential is missing.", errors.get(Constants.FIELD_CREDENTIAL));
        assertEquals(CredentialType.PASSPHRASE, authentication.getCredentialType());
    }

    @Test
    void testMissingCredentialTypeSession() {
        final Authentication authentication = new Authentication();
        final Map<String, String> errors = authentication.validate();

        assertEquals(1, errors.size());
        assertEquals("The Session (Credential) is missing.", errors.get(Constants.FIELD_CREDENTIAL));
        assertEquals(CredentialType.SESSION, authentication.getCredentialType());
    }

    @Test
    void testCredentialIsBounded() {
        final Authentication authentication = new Authentication();
        authentication.setAccountName("alice");
        authentication.setCredential(new byte[Constants.MAX_CREDENTIAL_LENGTH]);
        assertTrue(authentication.validate().isEmpty());

        authentication.setCredential(new byte[Constants.MAX_CREDENTIAL_LENGTH + 1]);
        assertEquals("The Credential must be at most " + Constants.MAX_CREDENTIAL_LENGTH + " bytes.", authentication.validate().get(Constants.FIELD_CREDENTIAL));

        // Also a session and an invitation, and the huge one of an attack.
        authentication.setCredentialType(CredentialType.SESSION);
        assertEquals(1, authentication.validate().size());
        authentication.setCredentialType(CredentialType.INVITATION);
        authentication.setCredential(new byte[8 * 1024 * 1024]);
        assertEquals(1, authentication.validate().size());
    }

    /** The name is bounded for every kind of credential, also for a Session, which needs none: by the trimmed name as it was sent, before its normal form. */
    @Test
    void testTheAccountNameIsBoundedForEveryCredentialType() {
        final String longest = "x".repeat(Constants.MAX_NAME_LENGTH);
        // 140 characters as sent, 70 in the normal form.
        final String decomposed = "e\u0301".repeat(70);

        for (final CredentialType type : CredentialType.values()) {
            assertEquals(Map.of(), withName(type, longest).validate(), type.name());
            assertEquals(Map.of(), withName(type, "   " + longest + "   ").validate(), type.name());

            final Map<String, String> tooLong = Map.of(Constants.FIELD_ACCOUNT_NAME, "AccountName is missing, null or invalid.");
            assertEquals(tooLong, withName(type, longest + "x").validate(), type.name());
            assertEquals(tooLong, withName(type, decomposed).validate(), type.name());
        }
    }

    @Test
    void testASessionNeedsNoAccountName() {
        assertEquals(Map.of(), withName(CredentialType.SESSION, null).validate());
        assertEquals(Map.of(), withName(CredentialType.SESSION, "").validate());
    }

    /** A request which is right but for its name: the credential has the length which a recovery code must have. */
    private static Authentication withName(final CredentialType type, final String accountName) {
        final Authentication authentication = new Authentication();
        authentication.setCredentialType(type);
        authentication.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        authentication.setAccountName(accountName);

        return authentication;
    }
}
