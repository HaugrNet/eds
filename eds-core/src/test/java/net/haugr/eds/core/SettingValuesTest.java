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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * <p>The values which each standard setting accepts: one which is out of its range, or is not what the setting holds, is refused and
 * changes nothing, and the values at the ends of the ranges are accepted.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SettingValuesTest extends DatabaseSetup {

    private static final String TOO_LONG = "x".repeat(257);

    static Stream<Arguments> refused() {
        return Stream.of(
                Arguments.of(StandardSetting.SYMMETRIC_ALGORITHM, "NOPE"),
                Arguments.of(StandardSetting.ASYMMETRIC_ALGORITHM, "NOPE"),
                Arguments.of(StandardSetting.PBE_ALGORITHM, "NOPE"),
                Arguments.of(StandardSetting.HASH_ALGORITHM, "NOPE"),
                Arguments.of(StandardSetting.PBE_ITERATIONS, "5"),
                Arguments.of(StandardSetting.PBE_ITERATIONS, "1000"),
                Arguments.of(StandardSetting.PBE_ITERATIONS, "99999"),
                Arguments.of(StandardSetting.SESSION_TIMEOUT, "4"),
                Arguments.of(StandardSetting.SESSION_MAX_PER_MEMBER, "0"),
                Arguments.of(StandardSetting.INVITATION_TIMEOUT, "0"),
                Arguments.of(StandardSetting.DOWNLOAD_TOKEN_LIFETIME, "1441"),
                Arguments.of(StandardSetting.SANITY_INTERVAL, "-1"),
                Arguments.of(StandardSetting.SANITY_STARTUP, "nope"),
                Arguments.of(StandardSetting.SANITY_STARTUP, "True"),
                Arguments.of(StandardSetting.SANITY_FREQUENCY, "Nightly"),
                Arguments.of(StandardSetting.SANITY_FREQUENCY, "weekly"),
                Arguments.of(StandardSetting.SANITY_MAX_PERCENT, "0"),
                Arguments.of(StandardSetting.SANITY_MAX_PERCENT, "101"),
                Arguments.of(StandardSetting.STREAM_TRANSACTION_TIMEOUT, "0"),
                Arguments.of(StandardSetting.STREAM_READ_BATCH_SIZE, "16777217"),
                Arguments.of(StandardSetting.STREAM_MAX_OBJECT_SIZE, "0"),
                Arguments.of(StandardSetting.DATA_MAX_INLINE_SIZE, "0"),
                Arguments.of(StandardSetting.DATA_MAX_INLINE_SIZE, "67108865"),
                Arguments.of(StandardSetting.DATA_MAX_TOTAL_SIZE, "-1"),
                Arguments.of(StandardSetting.RECOVERY_ENABLED, "yes"),
                Arguments.of(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE, "yes"),
                Arguments.of(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE, "TRUE"),
                Arguments.of(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE, ""),
                Arguments.of(StandardSetting.PASSPHRASE_MIN_LENGTH, "1"),
                Arguments.of(StandardSetting.PASSPHRASE_MIN_ENTROPY_BITS, "1"),
                Arguments.of(StandardSetting.STONE_NAME, "n".repeat(Constants.MAX_STONE_NAME_LENGTH + 1)),
                Arguments.of(StandardSetting.STONE_NAME, "home\u034F"),
                Arguments.of(StandardSetting.STONE_NAME, "\u3164"),
                Arguments.of(StandardSetting.STATUS_LOAD_INTERVAL, "3601"),
                Arguments.of(StandardSetting.STATUS_INVENTORY_INTERVAL, "0"),
                Arguments.of(StandardSetting.CIRCLE_SECRET_ROTATION_DAYS, "36501"),
                Arguments.of(StandardSetting.CIRCLE_SECRET_ROTATION_THREADS, "65"),
                Arguments.of(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "-1"),
                Arguments.of(StandardSetting.AUTH_FAILED_WINDOW_MINUTES, "0"),
                Arguments.of(StandardSetting.AUTH_LOCKOUT_MINUTES, "0"),
                Arguments.of(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "-1"),
                Arguments.of(StandardSetting.STREAM_MAX_DOWNLOADS, "-1"),
                Arguments.of(StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER, "-1"),
                Arguments.of(StandardSetting.STREAM_WRITE_TIMEOUT, "0"),
                Arguments.of(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "-1"),
                Arguments.of(StandardSetting.AUTH_DELAY_BASE_MILLIS, "-1"),
                Arguments.of(StandardSetting.AUTH_DELAY_MAX_MILLIS, "0"),
                Arguments.of(StandardSetting.AUTH_DELAY_MAX_WAITING, "0"),
                Arguments.of(StandardSetting.AUTH_SOURCE_SHARE_PERCENT, "0"),
                Arguments.of(StandardSetting.AUTH_SOURCE_SHARE_PERCENT, "101"),
                Arguments.of(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "-1"),
                Arguments.of(StandardSetting.SESSION_TIMEOUT, "not a number"));
    }

    private SettingResponse change(final Map<String, String> changes) {
        final ManagementBean bean = prepareManagementBean(newSettings());
        final SettingResponse current = bean.settings(prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(current.isOk(), current.getReturnMessage());
        final Map<String, String> all = asStored(current.getSettings());
        all.putAll(changes);
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(all);

        return bean.settings(request);
    }

    @ParameterizedTest(name = "{0} = {1}")
    @MethodSource("refused")
    void testAValueWhichTheSettingDoesNotHoldIsRefused(final StandardSetting setting, final String value) {
        final SettingResponse response = change(Map.of(setting.getKey(), value));

        assertEquals(ReturnCode.SETTING_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains(setting.getKey()) || response.getReturnMessage().contains(setting.name()), response.getReturnMessage());
    }

    @Test
    void testAKeyOrAValueWhichIsTooLongIsRefusedBeforeTheDatabaseSeesIt() {
        final SettingResponse longKey = change(Map.of(TOO_LONG, "value"));
        assertEquals(ReturnCode.SETTING_WARNING.getCode(), longKey.getReturnCode());

        final SettingResponse longValue = change(Map.of("a custom key", TOO_LONG));
        assertEquals(ReturnCode.SETTING_WARNING.getCode(), longValue.getReturnCode());
        assertTrue(longValue.getReturnMessage().contains("at most 256 characters"), longValue.getReturnMessage());
    }

    @Test
    void testTheValuesAtTheEndsOfTheRangesAreAccepted() {
        final Map<String, String> ends = new HashMap<>();
        ends.put(StandardSetting.PBE_ITERATIONS.getKey(), "100000");
        ends.put(StandardSetting.SESSION_TIMEOUT.getKey(), "5");
        ends.put(StandardSetting.SESSION_MAX_PER_MEMBER.getKey(), "1000");
        ends.put(StandardSetting.DOWNLOAD_TOKEN_LIFETIME.getKey(), "1");
        ends.put(StandardSetting.SANITY_INTERVAL.getKey(), "0");
        ends.put(StandardSetting.SANITY_MAX_PERCENT.getKey(), "1");
        ends.put(StandardSetting.SANITY_FREQUENCY.getKey(), "sunday");
        ends.put(StandardSetting.STREAM_TRANSACTION_TIMEOUT.getKey(), "86400");
        ends.put(StandardSetting.STREAM_READ_BATCH_SIZE.getKey(), "1");
        ends.put(StandardSetting.DATA_MAX_TOTAL_SIZE.getKey(), "0");
        ends.put(StandardSetting.RECOVERY_ENABLED.getKey(), "false");
        ends.put(StandardSetting.STATUS_LOAD_INTERVAL.getKey(), "0");
        ends.put(StandardSetting.CIRCLE_SECRET_ROTATION_THREADS.getKey(), "64");
        ends.put(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getKey(), "0");
        ends.put(StandardSetting.AUTH_SOURCE_SHARE_PERCENT.getKey(), "1");
        ends.put(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE.getKey(), "true");

        final SettingResponse response = change(ends);

        assertTrue(response.isOk(), response.getReturnMessage());
    }
}
