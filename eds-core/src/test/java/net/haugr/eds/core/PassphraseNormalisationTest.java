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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * A passphrase is text in UTF-8, normalised to NFKC before it is stretched
 * (CRYPTO-7, R5-BBOX-3): the same passphrase typed on another system opens
 * the same account.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PassphraseNormalisationTest extends DatabaseSetup {

    // 'e' with an acute accent as one character (NFC), and as 'e' and a combining mark (NFD).
    private static final String COMPOSED = "café crème brûlée, bitte: 7-Zwerge";
    private static final String DECOMPOSED = java.text.Normalizer.normalize(COMPOSED, java.text.Normalizer.Form.NFD);

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private AuthenticateResponse login(final String passphrase) {
        final Authentication request = prepareRequest(Authentication.class, MEMBER_1);
        request.setCredential(utf8(passphrase));

        return prepareManagementBean().authenticated(request);
    }

    @Test
    void testAnAccountOpensWithEveryFormOfTheSamePassphrase() {
        assertNotEquals(COMPOSED, DECOMPOSED, "The forms must differ for the test to mean anything");

        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        change.setAction(Action.UPDATE);
        change.setNewCredential(utf8(COMPOSED));
        final ProcessMemberResponse changed = prepareManagementBean().processMember(change);
        assertTrue(changed.isOk(), changed.getReturnMessage());

        assertTrue(login(COMPOSED).isOk());
        // Before: 401 (another system's keyboard).
        assertTrue(login(DECOMPOSED).isOk());
        // A compatibility form (full width digits and a non-breaking space) too.
        assertTrue(login(COMPOSED.replace("7", "７").replace(' ', ' ')).isOk());
        // Another passphrase is not accepted.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), login(COMPOSED.replace("café", "cafe")).getReturnCode());
    }

    @Test
    void testTheOtherFormMakesTheAccountAsWell() {
        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        change.setAction(Action.UPDATE);
        change.setNewCredential(utf8(DECOMPOSED));
        assertTrue(prepareManagementBean().processMember(change).isOk());

        assertTrue(login(COMPOSED).isOk());
        assertTrue(login(DECOMPOSED).isOk());
    }
}
