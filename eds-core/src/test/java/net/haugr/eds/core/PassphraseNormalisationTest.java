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
 * A passphrase is text in UTF-8, normalised to NFKC before it is stretched, so the same passphrase typed on another system opens
 * the same account.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PassphraseNormalisationTest extends DatabaseSetup {

    // 'e' with an acute accent as one character (NFC), and as 'e' and a combining mark (NFD).
    private static final String COMPOSED = "café crème brûlée, bitte: 7-Zwerge";
    private static final String DECOMPOSED = java.text.Normalizer.normalize(COMPOSED, java.text.Normalizer.Form.NFD);

    /** The passphrase which the account has now. */
    private byte[] current = credentialOf(MEMBER_1);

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

    /** A later version of Unicode may give a code point which isn't assigned today another normal form, and then the passphrase derives another key. */
    @Test
    void testANewPassphraseWithAnUnassignedCharacterIsRefused() {
        final String unassigned = new String(Character.toChars(0x378));
        assertFalse(Character.isDefined(unassigned.codePointAt(0)), "The character must be unassigned for the test to mean anything");

        final ProcessMemberResponse refused = change(utf8(COMPOSED + unassigned));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(refused.getReturnMessage().contains("doesn't know"), refused.getReturnMessage());

        // One outside the basic plane is one character, not two halves; and what is no text is not normalised, whatever its bytes are.
        assertTrue(change(utf8(COMPOSED + new String(Character.toChars(0x1F511)))).isOk());
        assertTrue(change("caf\u00FF \u00FE cr\u00E8me br\u00FBl\u00E9e, 7-Zwerge".getBytes(StandardCharsets.ISO_8859_1)).isOk());
    }

    private ProcessMemberResponse change(final byte[] passphrase) {
        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        change.setAction(Action.UPDATE);
        change.setCredential(current.clone());
        change.setNewCredential(passphrase.clone());
        final ProcessMemberResponse changed = prepareManagementBean().processMember(change);
        if (changed.isOk()) {
            current = passphrase;
        }

        return changed;
    }
}
