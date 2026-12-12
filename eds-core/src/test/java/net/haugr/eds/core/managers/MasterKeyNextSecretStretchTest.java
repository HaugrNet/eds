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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.core.AuthLimitBean;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>S1 criterion 5: what the stone does with a next key before the Stone Administrator is authenticated is counted in
 * stretches of a secret (the test hook {@link MasterKeyManager#derivations()}): none more for a secret which matches,
 * at most one more for a secret which does not.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyNextSecretStretchTest extends DatabaseSetup {

    private static final String NEXT = NEW_MASTERKEY_SECRET;
    private static final String WEAK = "password";
    private static final String WRONG = passphraseOf("Wrong One");

    @BeforeEach
    void quickFailures() {
        MasterKey.setUnauthenticatedFailureMillis(0);
        MasterKey.forgetUnauthenticatedRead();
        MasterKey.getInstance().setNextSecret(null);
    }

    @AfterEach
    void alone() {
        MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
        MasterKey.forgetUnauthenticatedRead();
        MasterKey.getInstance().setNextSecret(null);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** The stretches of a request of a locked stone with a wrong passphrase, which fails whatever the secret. */
    private int stretches(final String secret, final String next, final boolean passphraseIsRight) {
        MasterKey.getInstance().lock();
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        manager.limitAttempts(new AuthLimitBean(entityManager, settings));
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(secret));
        if (next != null) {
            request.setNextSecret(bytes(next));
        }
        if (!passphraseIsRight) {
            request.setCredential(bytes("not the passphrase of the administrator"));
        }
        final int before = MasterKeyManager.derivations();

        assertThrows(AuthenticationException.class, () -> manager.perform(request));

        return MasterKeyManager.derivations() - before;
    }

    /** A secret which matches and no row NEXT: a next key costs no stretch before the authentication. */
    @Test
    void testCriterion5AMatchingSecretCostsNoMoreWithANextKey() {
        final int without = stretches(TEST_MASTERKEY_SECRET, null, false);

        assertEquals(1, without);
        assertEquals(without, stretches(TEST_MASTERKEY_SECRET, NEXT, false));
        assertEquals(without, stretches(TEST_MASTERKEY_SECRET, WEAK, false));
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /** A secret which does not match: one stretch more, for a next key of any strength, and no more than that. */
    @Test
    void testCriterion5ANonMatchingSecretCostsAtMostOneMoreWithANextKey() {
        final int without = stretches(WRONG, null, true);

        assertEquals(1, without);
        assertEquals(without + 1, stretches(WRONG, NEXT, true));
        assertEquals(without + 1, stretches(WRONG, WEAK, true));
        assertFalse(MasterKey.getInstance().isUnlocked());
    }
}
