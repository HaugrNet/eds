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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The floor for the passphrases of accounts: the settings, their ranges,
 * and what a Stone Administrator who raises them changes for a new
 * passphrase, and for the accounts which exist.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PassphrasePolicyTest extends DatabaseSetup {

    private static final String LENGTH_KEY = "eds.passphrase.min.length";
    private static final String BITS_KEY = "eds.passphrase.min.entropy.bits";
    private static final String LENGTH_RANGE = "The value for 'eds.passphrase.min.length' must be from 15 to 128.";
    private static final String BITS_RANGE = "The value for 'eds.passphrase.min.entropy.bits' must be from 64 to 128.";
    // 15 random lower case letters: about 70 bits, so they pass the floor of 15 characters and 64 bits.
    private static final String FIFTEEN = "hdkxzvbmtpjwrfy";
    private static final String FOURTEEN = "hdkxzvbmtpjwrf";
    private static final String ADVICE = "; longer is better, and several random words work well.";

    @Test
    void testTheDefaultsAreTheNistMinimumAndSixtyFourBits() {
        final Settings mine = newSettings();

        assertEquals("15", StandardSetting.PASSPHRASE_MIN_LENGTH.getValue());
        assertEquals("64", StandardSetting.PASSPHRASE_MIN_ENTROPY_BITS.getValue());
        assertEquals(15, mine.getPassphraseMinLength());
        assertEquals(64, mine.getPassphraseMinEntropyBits());
    }

    @Test
    void testFifteenRandomLettersPassTheDefaultFloorAndFourteenFail() {
        final ManagementBean bean = prepareManagementBean(newSettings());

        final ProcessMemberResponse accepted = create(bean, "fifteen", FIFTEEN);
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
        assertNotNull(dao.findMemberByName("fifteen"));

        final ProcessMemberResponse refused = create(bean, "fourteen", FOURTEEN);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("The Credential is too weak. Use at least 15 characters, 8 of them different, and an estimated entropy of 64 bits" + ADVICE, refused.getReturnMessage());
        assertNull(dao.findMemberByName("fourteen"));
    }

    @Test
    void testTheRangesOnlyAllowRaisingTheFloor() {
        final ManagementBean bean = prepareManagementBean(newSettings());

        assertRefused(bean, LENGTH_KEY, "14", LENGTH_RANGE);
        assertRefused(bean, LENGTH_KEY, "129", LENGTH_RANGE);
        assertRefused(bean, BITS_KEY, "63", BITS_RANGE);
        assertRefused(bean, BITS_KEY, "129", BITS_RANGE);
        assertRefused(bean, BITS_KEY, "0", BITS_RANGE);

        final SettingResponse notANumber = change(bean, LENGTH_KEY, "-1");
        assertEquals(ReturnCode.SETTING_WARNING.getCode(), notANumber.getReturnCode());

        assertTrue(change(bean, LENGTH_KEY, "15").isOk());
        assertTrue(change(bean, LENGTH_KEY, "128").isOk());
        assertTrue(change(bean, BITS_KEY, "64").isOk());
        assertTrue(change(bean, BITS_KEY, "128").isOk());
    }

    @Test
    void testAStoneAdministratorWhoRaisesTheLengthRefusesAFifteenCharacterPassphraseWithTheNumbers() {
        final Settings mine = newSettings();
        final ManagementBean bean = prepareManagementBean(mine);

        assertTrue(change(bean, LENGTH_KEY, "20").isOk());
        assertEquals(20, mine.getPassphraseMinLength());

        final ProcessMemberResponse refused = create(bean, "raised", FIFTEEN);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("The Credential is too weak. Use at least 20 characters, 8 of them different, and an estimated entropy of 64 bits" + ADVICE, refused.getReturnMessage());
        assertNull(dao.findMemberByName("raised"));

        final ProcessMemberResponse accepted = create(bean, "raised", FIFTEEN + "ghsnc");
        assertEquals(ReturnCode.SUCCESS.getCode(), accepted.getReturnCode(), accepted.getReturnMessage());
    }

    @Test
    void testAStoneAdministratorWhoRaisesTheBitsRefusesAPassphraseOfTheOldFloor() {
        final ManagementBean bean = prepareManagementBean(newSettings());

        assertTrue(change(bean, BITS_KEY, "128").isOk());

        final ProcessMemberResponse refused = create(bean, "bits", FIFTEEN);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("The Credential is too weak. Use at least 15 characters, 8 of them different, and an estimated entropy of 128 bits" + ADVICE, refused.getReturnMessage());
    }

    @Test
    void testRaisingTheFloorDoesNotForceAnAccountWhichExists() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        assertTrue(change(bean, LENGTH_KEY, "128").isOk());
        assertTrue(change(bean, BITS_KEY, "128").isOk());

        // member1 has the passphrase it was made with, which is below the new floor: it still logs in.
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setCredential(credentialOf(MEMBER_1));
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse response = bean.processMember(login);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    @Test
    void testAChangedPassphraseIsHeldToTheRaisedFloor() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        assertTrue(change(bean, LENGTH_KEY, "30").isOk());

        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setNewCredential(Crypto.stringToBytes(FIFTEEN));
        final ProcessMemberResponse response = bean.processMember(request);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains("at least 30 characters"));
    }

    @Test
    void testTheMasterKeyBarIsNotOneOfTheSettings() {
        // The floor of accounts tops out at the 128 bits of the MasterKey source, which no setting moves.
        assertEquals(128, Settings.MAX_PASSPHRASE_ENTROPY_BITS);
        assertTrue(Settings.MIN_PASSPHRASE_ENTROPY_BITS < Settings.MAX_PASSPHRASE_ENTROPY_BITS);
    }

    private ProcessMemberResponse create(final ManagementBean bean, final String account, final String passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(account);
        request.setNewCredential(Crypto.stringToBytes(passphrase));

        return bean.processMember(request);
    }

    private SettingResponse change(final ManagementBean bean, final String key, final String value) {
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(Map.of(key, value));

        return bean.settings(request);
    }

    private void assertRefused(final ManagementBean bean, final String key, final String value, final String message) {
        final SettingResponse response = change(bean, key, value);

        assertEquals(ReturnCode.SETTING_WARNING.getCode(), response.getReturnCode());
        assertEquals(message, response.getReturnMessage());
    }
}
