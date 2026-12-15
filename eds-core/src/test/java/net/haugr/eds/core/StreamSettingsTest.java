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

import java.util.HashMap;
import java.util.Map;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.PoolSize;
import org.junit.jupiter.api.Test;

/**
 * The settings which limit the downloads: their defaults, what is
 * accepted when they are set, and what is done with a stored value which
 * isn't, as every download reads them.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StreamSettingsTest extends DatabaseSetup {

    @Test
    void testTheDefaults() {
        final Settings mySettings = newSettings();
        assertEquals(16, mySettings.getStreamMaxDownloads());
        assertEquals(6, mySettings.getStreamMaxDownloadsPerMember());
        assertEquals(60, mySettings.getStreamWriteTimeoutSeconds());
        assertEquals(32768, mySettings.getStreamMinRate());
    }

    @Test
    void testTheSlowestPaceIsCheckedWhenSetAndBoundedWhenStored() {
        final Settings mySettings = newSettings();
        final ManagementBean bean = prepareManagementBean(mySettings);
        final String pace = StandardSetting.STREAM_MIN_RATE.getKey();
        for (final String refused : new String[] { "-1", "104857601", "fast" }) {
            assertEquals(ReturnCode.SETTING_WARNING.getCode(), change(bean, pace, refused), refused);
        }
        for (final String accepted : new String[] { "0", "104857600", "32768" }) {
            assertEquals(ReturnCode.SUCCESS.getCode(), change(bean, pace, accepted), accepted);
        }

        mySettings.set(pace, "-7");
        assertEquals(0, mySettings.getStreamMinRate());
        mySettings.set(pace, "999999999999");
        assertEquals(32768, mySettings.getStreamMinRate());
        mySettings.set(pace, "999999999");
        assertEquals(Settings.MAX_STREAM_MIN_RATE, mySettings.getStreamMinRate());
        mySettings.remove(pace);
        assertEquals(32768, mySettings.getStreamMinRate());
    }

    @Test
    void testSettingsAreCheckedWhenSet() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        final String stone = StandardSetting.STREAM_MAX_DOWNLOADS.getKey();
        final String member = StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER.getKey();
        final String timeout = StandardSetting.STREAM_WRITE_TIMEOUT.getKey();

        for (final String[] refused : new String[][] { { stone, "-1" }, { stone, "1001" }, { stone, "many" }, { member, "-1" }, { member, "1001" },
                { timeout, "0" }, { timeout, "3601" }, { timeout, "-5" }, { timeout, "slow" } }) {
            assertEquals(ReturnCode.SETTING_WARNING.getCode(), change(bean, refused[0], refused[1]), refused[0] + '=' + refused[1]);
        }
        for (final String[] accepted : new String[][] { { stone, "0" }, { stone, "1000" }, { member, "0" }, { member, "1000" },
                { timeout, "1" }, { timeout, "3600" } }) {
            assertEquals(ReturnCode.SUCCESS.getCode(), change(bean, accepted[0], accepted[1]), accepted[0] + '=' + accepted[1]);
        }
        // Back to the defaults, which the settings are shared with the other tests.
        for (final StandardSetting setting : new StandardSetting[] { StandardSetting.STREAM_MAX_DOWNLOADS, StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER,
                StandardSetting.STREAM_WRITE_TIMEOUT }) {
            assertEquals(ReturnCode.SUCCESS.getCode(), change(bean, setting.getKey(), setting.getValue()));
        }
    }

    @Test
    void testStoredValuesNeverStopTheDownloads() {
        // Values stored before they were checked: not numbers, or out of range.
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.STREAM_MAX_DOWNLOADS.getKey(), "many");
        mySettings.set(StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER.getKey(), "99999999999");
        mySettings.set(StandardSetting.STREAM_WRITE_TIMEOUT.getKey(), "-3");
        assertEquals(16, mySettings.getStreamMaxDownloads());
        assertEquals(6, mySettings.getStreamMaxDownloadsPerMember());
        assertEquals(1, mySettings.getStreamWriteTimeoutSeconds());

        mySettings.set(StandardSetting.STREAM_MAX_DOWNLOADS.getKey(), "5000");
        mySettings.set(StandardSetting.STREAM_WRITE_TIMEOUT.getKey(), "999999999");
        // Above the pool less its reserve, the streams would take the connections of everything else: held below it.
        assertEquals(PoolSize.budget(PoolSize.size()), mySettings.getStreamMaxDownloads());
        assertEquals(Settings.MAX_STREAM_WRITE_TIMEOUT_SECONDS, mySettings.getStreamWriteTimeoutSeconds());

        mySettings.remove(StandardSetting.STREAM_WRITE_TIMEOUT.getKey());
        assertEquals(60, mySettings.getStreamWriteTimeoutSeconds());
    }

    @Test
    void testTheStoneStreamsStayBelowThePoolLessItsReserve() {
        final Settings mySettings = newSettings();
        final int budget = PoolSize.budget(PoolSize.size());
        final String key = StandardSetting.STREAM_MAX_DOWNLOADS.getKey();
        mySettings.set(key, String.valueOf(budget));
        assertEquals(budget, mySettings.getStreamMaxDownloads());
        mySettings.set(key, String.valueOf(budget + 1));
        assertEquals(budget, mySettings.getStreamMaxDownloads());
        mySettings.set(key, "1000");
        assertEquals(budget, mySettings.getStreamMaxDownloads());
        mySettings.set(key, "1");
        assertEquals(1, mySettings.getStreamMaxDownloads());
        // 0 stays the operator's explicit choice of no limit.
        mySettings.set(key, "0");
        assertEquals(0, mySettings.getStreamMaxDownloads());
    }

    private static int change(final ManagementBean bean, final String key, final String value) {
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(new HashMap<>(Map.of(key, value)));
        return bean.settings(request).getReturnCode();
    }
}
