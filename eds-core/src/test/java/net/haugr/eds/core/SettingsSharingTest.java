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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The settings of several stones on one database (PLAN.md, Several stones on
 * one database): a change made through one stone is told to the others once
 * it is made, and the others read the settings again; a change which was
 * refused is told to nobody. Two {@link Settings} on the one test database
 * are the two stones.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SettingsSharingTest extends DatabaseSetup {

    private static final String CUSTOM = "my.own.setting";

    @AfterEach
    void alone() {
        SettingsSharing.install(null);
    }

    private SettingResponse change(final Settings stone, final Map<String, String> values) {
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(new HashMap<>(values));

        return prepareManagementBean(stone).settings(request);
    }

    @Test
    void testReadsAndUnchangedRequestsDoNotNotifyPeers() {
        final Settings here = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);

        assertTrue(change(here, Map.of()).isOk());
        assertEquals(0, told.get());
        assertTrue(change(here, Map.of(CUSTOM, "")).isOk());
        assertEquals(0, told.get());
        assertTrue(change(here, Map.of(key, "123", CUSTOM, "value")).isOk());
        assertEquals(1, told.get());
        assertTrue(change(here, Map.of(key, "123", CUSTOM, "value")).isOk());
        assertEquals(1, told.get());
        assertTrue(change(here, Map.of(CUSTOM, "")).isOk());
        assertEquals(2, told.get());
    }

    @Test
    void testRefreshingStaleMemoryDoesNotNotifyPeers() {
        final Settings here = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        assertTrue(change(newSettings(), Map.of(key, "123")).isOk());
        assertNotEquals("123", here.get(key));
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);

        assertTrue(change(here, Map.of(key, "123")).isOk());

        assertEquals("123", here.get(key));
        assertEquals(0, told.get());
    }

    @Test
    void testAChangeIsToldToTheOtherStonesWhichReadTheSettingsAgain() {
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);
        final Settings here = newSettings();
        final Settings there = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();

        assertEquals(ReturnCode.SUCCESS.getCode(), change(here, Map.of(key, "123", CUSTOM, "custom")).getReturnCode());

        assertEquals(1, told.get(), "the others are told once the change is made");
        assertEquals("123", here.get(key));
        // The other stone doesn't know until it reads them again.
        assertNotEquals("123", there.get(key));
        there.set("only.in.memory", "gone");
        there.set(StandardSetting.IS_READY, "false");
        prepareManagementBean(there).reloadSettings();
        assertEquals("123", there.get(key));
        assertEquals("custom", there.get(CUSTOM));
        // A setting which isn't standard and isn't stored is gone, and whether EDS is ready is the stone's own.
        assertNull(there.get("only.in.memory"));
        assertEquals("false", there.get(StandardSetting.IS_READY.getKey()));
    }

    @Test
    void testAStandardSettingWhichIsNoLongerStoredGoesBackToItsDefault() {
        final Settings there = newSettings();
        final String key = StandardSetting.INVITATION_TIMEOUT.getKey();
        // The test data stores it; another stone has removed it.
        assertEquals(1, entityManager.createQuery("delete from SettingEntity s where s.name = :name").setParameter("name", key).executeUpdate());
        entityManager.clear();
        // As the stone did which removed it: the names are sealed anew with the change.
        SettingsSeal.renew(dao);
        there.set(key, "1");

        prepareManagementBean(there).reloadSettings();

        assertEquals(StandardSetting.INVITATION_TIMEOUT.getValue(), there.get(key));
    }

    @Test
    void testALoweredFloorIsRefusedAgainstWhatAnotherStoneStored() {
        final Settings here = newSettings();
        final Settings there = newSettings();
        final String key = StandardSetting.PASSPHRASE_MIN_LENGTH.getKey();
        assertEquals(ReturnCode.SUCCESS.getCode(), change(here, Map.of(key, "40")).getReturnCode());
        // The other stone still has 15 in its memory, and does not know.
        assertEquals("15", there.get(key));

        final SettingResponse refused = change(there, Map.of(key, "30"));

        assertEquals(ReturnCode.SETTING_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("The value for '" + key + "' must be at least 40: a floor of the stone is only raised, never lowered; use 40 to 128.", refused.getReturnMessage());
    }

    @Test
    void testARefusedChangeIsToldToNobody() {
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);
        final Settings here = newSettings();

        final SettingResponse response = change(here, Map.of(StandardSetting.PBE_ITERATIONS.getKey(), "5"));

        assertNotEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals(0, told.get());
        assertTrue(response.getSettings().size() > 0);
    }

    private String stored(final String key) {
        entityManager.flush();
        entityManager.clear();

        return (String) entityManager.createQuery("select s.setting from SettingEntity s where s.name = :name").setParameter("name", key).getSingleResult();
    }

    @Test
    void testAnExplicitWriteOfTheOldValueIsAppliedWhenAnotherStoneHasChangedItAndThisHasNotHeard() {
        final Settings here = newSettings();
        final Settings there = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        final String old = there.get(key);
        assertEquals(ReturnCode.SUCCESS.getCode(), change(here, Map.of(key, "123")).getReturnCode());
        // The other stone has not been told yet, and is asked to write what it still has.
        assertEquals(old, there.get(key));

        final SettingResponse response = change(there, Map.of(key, old));

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(old, stored(key));
        assertEquals(old, response.getSettings().get(key));
        assertEquals(old, there.get(key));
    }

    @Test
    void testARequestWithAStaleKeyAndAChangedKeyWritesBoth() {
        final Settings here = newSettings();
        final Settings there = newSettings();
        final String stale = StandardSetting.SESSION_TIMEOUT.getKey();
        final String fresh = StandardSetting.SESSION_MAX_PER_MEMBER.getKey();
        final String old = there.get(stale);
        assertEquals(ReturnCode.SUCCESS.getCode(), change(here, Map.of(stale, "123")).getReturnCode());

        final SettingResponse response = change(there, Map.of(stale, old, fresh, "7", CUSTOM, "custom"));

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(old, stored(stale));
        assertEquals("7", stored(fresh));
        assertEquals("custom", stored(CUSTOM));
        assertEquals(old, response.getSettings().get(stale));
        assertEquals("7", response.getSettings().get(fresh));
        assertEquals(old, there.get(stale));
        assertEquals("7", there.get(fresh));
    }

    @Test
    void testARequestWhichEqualsWhatIsStoredChangesNothingAndTheAnswerShowsTheStoredState() {
        final Settings here = newSettings();
        final Settings there = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        final String other = StandardSetting.SESSION_MAX_PER_MEMBER.getKey();
        assertEquals(ReturnCode.SUCCESS.getCode(), change(here, Map.of(key, "123", other, "9")).getReturnCode());

        // The other stone has not heard of either value; one is requested as it is stored.
        final SettingResponse response = change(there, Map.of(key, "123"));

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("123", stored(key));
        assertEquals("9", stored(other));
        assertEquals("123", response.getSettings().get(key));
        assertEquals("9", response.getSettings().get(other));
        assertEquals("123", there.get(key));
    }

    @Test
    void testAFloorIsStillRefusedWhenTheStoneHoldsAStaleValueOfIt() {
        final Settings here = newSettings();
        final Settings there = newSettings();
        final String key = StandardSetting.PASSPHRASE_MIN_LENGTH.getKey();
        final String old = there.get(key);
        assertEquals(ReturnCode.SUCCESS.getCode(), change(here, Map.of(key, "40")).getReturnCode());

        final SettingResponse refused = change(there, Map.of(key, old, StandardSetting.SESSION_MAX_PER_MEMBER.getKey(), "7"));

        assertEquals(ReturnCode.SETTING_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("40", stored(key));
        assertNotEquals("7", stored(StandardSetting.SESSION_MAX_PER_MEMBER.getKey()));
    }

    @Test
    void testAValueWhichTheMemoryHoldsAndTheRowsDoNotIsCheckedBeforeItIsWritten() {
        final Settings there = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        final String other = StandardSetting.SESSION_MAX_PER_MEMBER.getKey();
        final String stored = stored(key);
        // The memory holds a value which the setting does not accept, as a stone which has not heard of a change.
        there.set(key, "1");

        final SettingResponse refused = change(there, Map.of(key, "1", other, "7"));

        assertEquals(ReturnCode.SETTING_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(refused.getReturnMessage().startsWith("The value for '" + key + "' must be from 5 to "), refused.getReturnMessage());
        assertEquals(stored, stored(key));
        assertNotEquals("7", stored(other));
    }
}
