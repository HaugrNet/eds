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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.managers.SettingManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.entities.SettingEntity;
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

    /** The administrator's request holds the passphrase of the new account, which isn't kept once the account is made or refused. */
    @Test
    void testThePassphraseOfANewAccountIsOverwritten() {
        final ManagementBean bean = prepareManagementBean(newSettings());

        for (final int code : new int[] {ReturnCode.SUCCESS.getCode(), ReturnCode.IDENTIFICATION_WARNING.getCode()}) {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            request.setAction(Action.CREATE);
            request.setNewAccountName("overwritten");
            request.setNewCredential(FIFTEEN.getBytes(StandardCharsets.UTF_8));

            assertEquals(code, bean.processMember(request).getReturnCode());
            assertArrayEquals(new byte[FIFTEEN.length()], request.getNewCredential());
        }
    }

    @Test
    void testTheRangesAreFifteenToOneTwentyEightAndSixtyFourToOneTwentyEight() {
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

    // =========================================================================
    // A floor is only raised
    // =========================================================================

    @Test
    void testTheLengthFloorCannotBeLowered() {
        final Settings mine = newSettings();
        final ManagementBean bean = prepareManagementBean(mine);
        assertTrue(change(bean, LENGTH_KEY, "40").isOk());

        assertRefused(bean, LENGTH_KEY, "20", lowered(LENGTH_KEY, 40));

        assertEquals("40", stored(LENGTH_KEY));
        assertEquals(40, mine.getPassphraseMinLength());
    }

    @Test
    void testTheBitsFloorCannotBeLowered() {
        final Settings mine = newSettings();
        final ManagementBean bean = prepareManagementBean(mine);
        assertTrue(change(bean, BITS_KEY, "90").isOk());

        assertRefused(bean, BITS_KEY, "70", lowered(BITS_KEY, 90));

        assertEquals("90", stored(BITS_KEY));
        assertEquals(90, mine.getPassphraseMinEntropyBits());
    }

    @Test
    void testAFloorMayBeRaisedAndSetAgain() {
        final ManagementBean bean = prepareManagementBean(newSettings());

        assertTrue(change(bean, LENGTH_KEY, "40").isOk());
        assertTrue(change(bean, LENGTH_KEY, "40").isOk());
        assertTrue(change(bean, LENGTH_KEY, "41").isOk());
        assertEquals("41", stored(LENGTH_KEY));
    }

    @Test
    void testARequestWithOneLoweredFloorChangesNothing() {
        final Settings mine = newSettings();
        final ManagementBean bean = prepareManagementBean(mine);
        assertTrue(change(bean, BITS_KEY, "90").isOk());

        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(Map.of(LENGTH_KEY, "50", BITS_KEY, "70"));
        final SettingResponse response = bean.settings(request);

        assertEquals(ReturnCode.SETTING_WARNING.getCode(), response.getReturnCode());
        assertEquals(lowered(BITS_KEY, 90), response.getReturnMessage());
        assertEquals("15", stored(LENGTH_KEY));
        assertEquals(15, mine.getPassphraseMinLength());
        assertEquals("15", response.getSettings().get(LENGTH_KEY));
        assertEquals("90", response.getSettings().get(BITS_KEY));

        // The manager noted nothing: what it would set in the memory when the transaction commits is nothing.
        final Settings other = newSettings();
        final SettingManager manager = new SettingManager(other, entityManager);
        manager.limitAttempts(new AuthLimitBean(entityManager, other));
        final SettingRequest again = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        again.setSettings(Map.of(LENGTH_KEY, "50", BITS_KEY, "70"));
        assertThrows(EDSException.class, () -> manager.perform(again));
        manager.applyChanges();
        assertEquals(15, other.getPassphraseMinLength());
        assertEquals(64, other.getPassphraseMinEntropyBits());
        entityManager.flush();
        entityManager.clear();
        assertTrue(SettingsSeal.holds(entityManager.createQuery("select s from SettingEntity s", SettingEntity.class).getResultList()));
    }

    @Test
    void testARangeErrorComesBeforeTheFloorError() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        assertTrue(change(bean, LENGTH_KEY, "40").isOk());
        assertTrue(change(bean, BITS_KEY, "90").isOk());

        assertRefused(bean, LENGTH_KEY, "14", LENGTH_RANGE);
        assertRefused(bean, LENGTH_KEY, "129", LENGTH_RANGE);
        assertRefused(bean, BITS_KEY, "63", BITS_RANGE);
        assertRefused(bean, BITS_KEY, "129", BITS_RANGE);
        assertRefused(bean, LENGTH_KEY, "abc", "Invalid Integer value for '" + LENGTH_KEY + "'.");
    }

    @Test
    void testAFloorCannotBeDeletedBackToTheDefault() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        assertTrue(change(bean, LENGTH_KEY, "40").isOk());

        assertRefused(bean, LENGTH_KEY, "", "The value for the key '" + LENGTH_KEY + "' is undefined.");
        assertEquals("40", stored(LENGTH_KEY));
    }

    @Test
    void testAnAbsentFloorRowCountsAsTheDefault() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        assertEquals(1, entityManager.createQuery("delete from SettingEntity s where s.name = :name").setParameter("name", LENGTH_KEY).executeUpdate());
        entityManager.clear();
        SettingsSeal.renew(dao);

        assertTrue(change(bean, LENGTH_KEY, "15").isOk());
        assertRefused(bean, LENGTH_KEY, "14", LENGTH_RANGE);
        assertTrue(change(bean, LENGTH_KEY, "20").isOk());
        assertRefused(bean, LENGTH_KEY, "19", lowered(LENGTH_KEY, 20));
    }

    @Test
    void testAStoredFloorIsWhatTheStoneApplies() {
        final Settings mine = newSettings();
        final ManagementBean bean = prepareManagementBean(mine);

        // A stored value which is no number counts as the default, as the check of a passphrase reads it.
        storeFloor(LENGTH_KEY, "abc");
        assertTrue(change(bean, LENGTH_KEY, "30").isOk());

        // One out of the range counts as the nearest limit: 500 is 128, and 30 would lower it.
        storeFloor(LENGTH_KEY, "500");
        mine.set(LENGTH_KEY, "500");
        assertRefused(bean, LENGTH_KEY, "30", "The value for '" + LENGTH_KEY + "' must be at least 128: a floor of the stone is only raised, never lowered; use 128 to 128.");
        assertTrue(change(bean, LENGTH_KEY, "128").isOk());

        final ProcessMemberResponse refused = create(bean, "hundred", "hdkxzvbmtpjwrfy".repeat(7).substring(0, 100));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertTrue(refused.getReturnMessage().contains("at least 128 characters"), refused.getReturnMessage());
    }

    @Test
    void testOtherSettingsMayStillBeLowered() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        assertTrue(change(bean, LENGTH_KEY, "40").isOk());
        assertTrue(change(bean, BITS_KEY, "90").isOk());
        final String iterations = StandardSetting.PBE_ITERATIONS.getKey();
        final String timeout = StandardSetting.SESSION_TIMEOUT.getKey();

        assertTrue(change(bean, iterations, "210000").isOk());
        assertTrue(change(bean, iterations, "150000").isOk());
        assertTrue(change(bean, timeout, "60").isOk());
        assertTrue(change(bean, timeout, "30").isOk());

        final SettingRequest together = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        together.setSettings(Map.of(timeout, "20", LENGTH_KEY, "41"));
        assertTrue(bean.settings(together).isOk());
        assertEquals("20", stored(timeout));
        assertEquals("41", stored(LENGTH_KEY));
    }

    @Test
    void testTwoFloorsAreRaisedInOneRequest() {
        final ManagementBean bean = prepareManagementBean(newSettings());

        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(Map.of(LENGTH_KEY, "30", BITS_KEY, "100"));

        assertTrue(bean.settings(request).isOk());
        assertEquals("30", stored(LENGTH_KEY));
        assertEquals("100", stored(BITS_KEY));
    }

    @Test
    void testARequestForTheStaleMemoryValueIsComparedWithTheStoredFloor() {
        // Another stone raised the row to 40; the memory of this one still says 30, and a request for 30 lowers the stored floor.
        final Settings mine = newSettings();
        mine.set(LENGTH_KEY, "30");
        storeFloor(LENGTH_KEY, "40");

        final SettingResponse response = change(prepareManagementBean(mine), LENGTH_KEY, "30");

        assertEquals(ReturnCode.SETTING_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(lowered(LENGTH_KEY, 40), response.getReturnMessage());
        assertEquals("40", stored(LENGTH_KEY));
    }

    @Test
    void testTheStoredFloorMayBeSetAgainWhenTheMemoryIsBehind() {
        // Another stone raised the row to 40; the memory of this one says 30, so a request for 40 is a change: the equal value passes the guard.
        final Settings mine = newSettings();
        mine.set(LENGTH_KEY, "30");
        storeFloor(LENGTH_KEY, "40");
        final ManagementBean bean = prepareManagementBean(mine);

        assertTrue(change(bean, LENGTH_KEY, "40").isOk());

        assertEquals("40", stored(LENGTH_KEY));
        assertEquals(40, mine.getPassphraseMinLength());
    }

    @Test
    void testTheLockOfTheSettingsNeedsTheManifest() {
        assertEquals(1, entityManager.createQuery("delete from SettingEntity s where s.name = :name").setParameter("name", SettingsSeal.MANIFEST).executeUpdate());
        entityManager.clear();

        assertThrows(RecordIntegrityException.class, dao::lockSettings);
    }

    private static String lowered(final String key, final int stored) {
        return "The value for '" + key + "' must be at least " + stored + ": a floor of the stone is only raised, never lowered; use " + stored + " to 128.";
    }

    private String stored(final String key) {
        entityManager.flush();
        return (String) entityManager.createNativeQuery("SELECT setting FROM eds_settings WHERE name = ?").setParameter(1, key).getSingleResult();
    }

    /** Writes the row as the stone does, sealed by the listener of the entity. */
    private void storeFloor(final String key, final String value) {
        final SettingEntity row = dao.findSettingByName(key);
        row.setSetting(value);
        dao.save(row);
        entityManager.flush();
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
