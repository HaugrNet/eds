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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.RecoveryAction;
import net.haugr.eds.api.dtos.Member;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import org.junit.jupiter.api.Test;

/**
 * <p>The account recovery code in the requests and responses: the shape of
 * the requests which use it is checked before the stone looks at any account,
 * so a wrong shape tells nothing about one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AccountRecoveryRequestTest {

    private static final byte[] NEW_PASSPHRASE = "a new passphrase".getBytes(StandardCharsets.UTF_8);

    @Test
    void testRecoveryNeedsTheNameAndExactlyTheBytesOfACode() {
        final Authentication authentication = new Authentication();
        authentication.setCredentialType(CredentialType.RECOVERY);
        authentication.setAccountName("alice");
        authentication.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        assertTrue(authentication.validate().isEmpty());
        assertEquals(CredentialType.RECOVERY, authentication.getCredentialType());

        for (final int length : new int[] { 0, 1, Constants.RECOVERY_KEY_BYTES - 1, Constants.RECOVERY_KEY_BYTES + 1, 64 }) {
            authentication.setCredential(new byte[length]);
            final Map<String, String> errors = authentication.validate();
            assertEquals("The account recovery code must be exactly 32 bytes.", errors.get(Constants.FIELD_CREDENTIAL), "length " + length);
        }
        authentication.setCredential(null);
        assertFalse(authentication.validate().isEmpty());

        authentication.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        authentication.setAccountName(null);
        assertTrue(authentication.validate().containsKey(Constants.FIELD_ACCOUNT_NAME));
    }

    @Test
    void testTheUpdateWhichRecoversNeedsTheNewPassphrase() {
        final ProcessMemberRequest request = recovery(Action.UPDATE);
        assertEquals("The new passphrase is required to recover an account.", request.validate().get(Constants.FIELD_NEW_CREDENTIAL));

        request.setNewCredential(NEW_PASSPHRASE);
        assertTrue(request.validate().isEmpty());
    }

    @Test
    void testTheCodeIsOnlyForTheUpdate() {
        for (final Action action : new Action[] { Action.LOGIN, Action.INVALIDATE, Action.DELETE, Action.RECOVER, Action.REKEY, Action.LOGOUT }) {
            final ProcessMemberRequest request = recovery(action);
            request.setNewCredential(NEW_PASSPHRASE);
            assertTrue(request.validate().containsKey(Constants.FIELD_CREDENTIALTYPE), action.name());
        }
    }

    @Test
    void testTheRequestsOfTheLoggedInMember() {
        final ProcessMemberRequest recover = new ProcessMemberRequest();
        recover.setAccountName("alice");
        recover.setCredential(NEW_PASSPHRASE);
        recover.setAction(Action.RECOVER);
        assertNull(recover.getRecovery());
        assertTrue(recover.validate().isEmpty());
        recover.setRecovery(RecoveryAction.REMOVE);
        assertEquals(RecoveryAction.REMOVE, recover.getRecovery());
        assertTrue(recover.validate().isEmpty());

        final ProcessMemberRequest rekey = new ProcessMemberRequest();
        rekey.setAccountName("alice");
        rekey.setCredential(NEW_PASSPHRASE);
        rekey.setAction(Action.REKEY);
        assertTrue(rekey.validate().isEmpty());
    }

    @Test
    void testTheMasterKeyRequestTakesTheNewPassphraseOnlyWithTheCode() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName("alice");
        request.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setSecret(NEW_PASSPHRASE);
        assertEquals("The new passphrase is required when the account recovery code is given.", request.validate().get(Constants.FIELD_NEW_CREDENTIAL));

        request.setNewCredential(NEW_PASSPHRASE);
        assertArrayEquals(NEW_PASSPHRASE, request.getNewCredential());
        assertTrue(request.validate().isEmpty());

        request.setCredentialType(CredentialType.PASSPHRASE);
        request.setCredential(NEW_PASSPHRASE);
        assertEquals("A new passphrase is only given together with the account recovery code.", request.validate().get(Constants.FIELD_NEW_CREDENTIAL));
    }

    @Test
    void testTheCodeInTheResponsesAndTheMember() {
        final ProcessMemberResponse response = new ProcessMemberResponse();
        assertNull(response.getRecoveryKey());
        response.setRecoveryKey(NEW_PASSPHRASE);
        assertArrayEquals(NEW_PASSPHRASE, response.getRecoveryKey());

        final MasterKeyResponse masterKey = new MasterKeyResponse();
        assertNull(masterKey.getRecoveryKey());
        masterKey.setRecoveryKey(NEW_PASSPHRASE);
        assertArrayEquals(NEW_PASSPHRASE, masterKey.getRecoveryKey());

        // Of another Member, whether there is a code is not told: null, not false.
        final Member member = new Member();
        assertNull(member.getHasRecoveryKey());
        assertNull(member.getRecoveryIssued());
        member.setHasRecoveryKey(true);
        member.setRecoveryIssued("2026-12-01T10:00:00");
        assertEquals(Boolean.TRUE, member.getHasRecoveryKey());
        assertEquals("2026-12-01T10:00:00", member.getRecoveryIssued());
    }

    private static ProcessMemberRequest recovery(final Action action) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName("alice");
        request.setCredentialType(CredentialType.RECOVERY);
        request.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        request.setAction(action);

        return request;
    }
}
