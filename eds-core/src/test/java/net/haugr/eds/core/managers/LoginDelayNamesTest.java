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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.core.AuthLimitBean;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.exceptions.VerificationException;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>What the stone keeps of the account names which are sent to an unlocked
 * stone with a wrong credential, in the MasterKey request: a name which is too
 * long is refused before anything is kept, whatever the credential type, and
 * what stands around a name makes no other name of it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LoginDelayNamesTest extends DatabaseSetup {

    /** A letter whose folded form is three characters long. */
    private static final String GROWING = "\u0390";

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final LoginDelay delay = new LoginDelay(now::get, now::addAndGet);

    @ParameterizedTest
    @EnumSource(CredentialType.class)
    void testANameWhichIsTooLongIsRefusedAndNotKept(final CredentialType type) {
        final MasterKeyManager manager = manager();
        final MasterKeyRequest request = request(type, GROWING.repeat(32_000));

        final VerificationException refusal = assertThrows(VerificationException.class, () -> manager.perform(request));

        // The name is the only thing which is wrong with the request.
        assertEquals("""
                Request Object contained errors:
                Key: accountName, Error: AccountName is missing, null or invalid.""", refusal.getMessage());
        assertEquals(0, delay.size());
    }

    /** The request is checked, and the name is kept, without what stands around it: the two trims are the same. */
    @ParameterizedTest
    @EnumSource(value = CredentialType.class, names = { "PASSPHRASE", "SESSION", "INVITATION" })
    void testWhatStandsAroundANameMakesNoOtherName(final CredentialType type) {
        final MasterKeyManager manager = manager();
        final String longest = GROWING.repeat(Constants.MAX_NAME_LENGTH);

        final MasterKeyRequest padded = request(type, longest + "\u0000".repeat(50_000));
        assertThrows(AuthenticationException.class, () -> manager.perform(padded));
        assertEquals(1, delay.size());

        final MasterKeyRequest plain = request(type, longest);
        assertThrows(AuthenticationException.class, () -> manager.perform(plain));
        assertEquals(1, delay.size());
    }

    /** The credential type of a MasterKey request with the name and the passphrase of the Stone Administrator doesn't matter to an unlocked stone. */
    @Test
    void testTheStoneAdministratorIsAcceptedWithTheTypeSession() {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredentialType(CredentialType.SESSION);
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        assertTrue(manager().perform(request).isOk());
        assertEquals(0, delay.size());
    }

    private MasterKeyManager manager() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        manager.limitAttempts(new AuthLimitBean(entityManager, settings, delay));

        return manager;
    }

    /** A request which is right but for its name and its credential, which has the length of a recovery code. */
    private static MasterKeyRequest request(final CredentialType type, final String accountName) {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(accountName);
        request.setCredentialType(type);
        request.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));
        if (type == CredentialType.RECOVERY) {
            request.setNewCredential(bytes("a new passphrase which is long enough"));
        }

        return request;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
