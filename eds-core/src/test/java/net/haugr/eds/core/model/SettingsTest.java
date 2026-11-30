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
package net.haugr.eds.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.StandardSetting;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class SettingsTest extends DatabaseSetup {

    @Test
    void testSettings() {
        final Settings mySettings = newSettings();

        final Map<String, String> existing = mySettings.get();
        assertEquals(StandardSetting.values().length, existing.size());
        mySettings.set("my.new.key", "the awesome value");

        final Map<String, String> updated = mySettings.get();
        assertEquals(existing.size() + 1, updated.size());
    }

    @Test
    void testAnIndependentSettingsHasTheDefaultsAndIsItsOwn() {
        final Settings own = Settings.independent();
        final String key = StandardSetting.PBE_ITERATIONS.getKey();
        final String shared = Settings.getInstance().get(key);

        assertNotSame(Settings.getInstance(), own);
        assertSame(Settings.getInstance(), Settings.getInstance());
        assertEquals(StandardSetting.PBE_ITERATIONS.getValue(), own.get(key));

        own.set(key, "12345");
        assertEquals("12345", own.get(key));
        assertEquals(shared, Settings.getInstance().get(key));
    }

    @Test
    void testReadingDefaultSettings() {
        final Settings mySettings = newSettings();

        final Set<KeyAlgorithm> aes = prepareSetOf(KeyAlgorithm.Type.SYMMETRIC);
        final Set<KeyAlgorithm> asymmetric = prepareSetOf(KeyAlgorithm.Type.ASYMMETRIC);
        final Set<KeyAlgorithm> pbe = prepareSetOf(KeyAlgorithm.Type.PASSWORD);

        assertTrue(aes.contains(mySettings.getSymmetricAlgorithm()));
        assertTrue(asymmetric.contains(mySettings.getAsymmetricAlgorithm()));
        assertTrue(pbe.contains(mySettings.getPasswordAlgorithm()));
        assertEquals("UTF-8", Settings.getCharset().name());
    }

    @Test
    void testUpdateDefaultSettings() {
        final Settings mySettings = newSettings();

        mySettings.set(StandardSetting.SYMMETRIC_ALGORITHM, KeyAlgorithm.AES_GCM_256.name());
        assertEquals(KeyAlgorithm.AES_GCM_256, mySettings.getSymmetricAlgorithm());

        mySettings.set(StandardSetting.ASYMMETRIC_ALGORITHM, KeyAlgorithm.MLKEM1024_P384.name());
        assertEquals(KeyAlgorithm.MLKEM1024_P384, mySettings.getAsymmetricAlgorithm());

        mySettings.set(StandardSetting.HASH_ALGORITHM, HashAlgorithm.SHA_384.name());
        assertEquals(HashAlgorithm.SHA_384, mySettings.getHashAlgorithm());

        mySettings.set(StandardSetting.PBE_ALGORITHM, KeyAlgorithm.PBE_GCM_256.name());
        assertEquals(KeyAlgorithm.PBE_GCM_256, mySettings.getPasswordAlgorithm());

        mySettings.set(StandardSetting.INVITATION_TIMEOUT, "24");
        assertEquals(24, mySettings.getInvitationTimeout());

        mySettings.set(StandardSetting.EDS_LOCALE, Locale.GERMAN.toString());
        assertEquals(Locale.GERMAN, mySettings.getLocale());

        // Text is UTF-8, whatever is stored under the old key (ticket 14).
        mySettings.set("eds.system.charset", "UTF-16");
        assertEquals("UTF-8", Settings.getCharset().name());

        mySettings.set(StandardSetting.SANITY_STARTUP, "false");
        assertFalse(mySettings.hasSanityStartup());

        mySettings.set(StandardSetting.SANITY_INTERVAL, "120");
        assertEquals(Integer.valueOf(120), mySettings.getSanityInterval());

        mySettings.set(StandardSetting.SESSION_TIMEOUT, "240");
        assertEquals(Integer.valueOf(240), mySettings.getSessionTimeout());

        mySettings.set(StandardSetting.CORS, "*");
        assertEquals("*", mySettings.getCORS());
    }

    @Test
    void testShowOtherMemberInformation() {
        final Settings mySettings = newSettings();
        // Off by default (ticket 10).
        assertFalse(mySettings.hasShareTrustees());
        mySettings.set(StandardSetting.SHOW_TRUSTEES, "false");
        assertFalse(mySettings.hasShareTrustees());
        mySettings.set(StandardSetting.SHOW_TRUSTEES, "true");
        assertTrue(mySettings.hasShareTrustees());
        mySettings.set(StandardSetting.SHOW_TRUSTEES, " true ");
        assertTrue(mySettings.hasShareTrustees());
        mySettings.set(StandardSetting.SHOW_TRUSTEES, "");
        assertFalse(mySettings.hasShareTrustees());
        mySettings.set(StandardSetting.SHOW_TRUSTEES, " what ");
        assertFalse(mySettings.hasShareTrustees());
    }

    // =========================================================================
    // Internal methods
    // =========================================================================

    private static Set<KeyAlgorithm> prepareSetOf(final KeyAlgorithm.Type type) {
        final Set<KeyAlgorithm> set = EnumSet.noneOf(KeyAlgorithm.class);

        for (final KeyAlgorithm algorithm : KeyAlgorithm.values()) {
            if (algorithm.getType() == type) {
                set.add(algorithm);
            }
        }

        return set;
    }
}
