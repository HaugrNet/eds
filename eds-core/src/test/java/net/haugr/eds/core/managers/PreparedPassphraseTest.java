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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.managers.AbstractManager.PreparedPassphrase;
import org.junit.jupiter.api.Test;

/**
 * What a new passphrase is turned into before the account is locked: it is compared by what it holds, and its text never shows the key.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PreparedPassphraseTest {

    private final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);

    private PreparedPassphrase prepared(final byte[] salt, final SecretEDSKey with, final int iterations) {
        return new PreparedPassphrase(salt, with, KeyAlgorithm.PBE_GCM_256, iterations);
    }

    @Test
    void testTwoPreparationsOfTheSameSaltAndKeyAreEqual() {
        final PreparedPassphrase one = prepared(new byte[] { 1, 2, 3 }, key, 1000);
        final PreparedPassphrase same = prepared(new byte[] { 1, 2, 3 }, key, 1000);

        assertEquals(one, same);
        assertEquals(one.hashCode(), same.hashCode());
    }

    @Test
    void testAnotherSaltKeyOrCostIsAnotherPreparation() {
        final PreparedPassphrase one = prepared(new byte[] { 1, 2, 3 }, key, 1000);
        final Object foreign = "not a preparation";

        assertNotEquals(one, prepared(new byte[] { 1, 2, 4 }, key, 1000));
        assertNotEquals(one, prepared(new byte[] { 1, 2, 3 }, Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256), 1000));
        assertNotEquals(one, prepared(new byte[] { 1, 2, 3 }, key, 2000));
        assertNotEquals(foreign, one);
    }

    @Test
    void testTheTextOfAPreparationNamesTheSaltAndTheCostButNeverTheKey() {
        final String text = prepared(new byte[] { 7, 8 }, key, 1000).toString();

        assertTrue(text.contains("[7, 8]"), text);
        assertTrue(text.contains("iterations=1000"), text);
        assertTrue(text.contains("PBE_GCM_256"), text);
        assertFalse(text.contains("key"), text);
    }
}
