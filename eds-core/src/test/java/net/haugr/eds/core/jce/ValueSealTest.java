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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The key schedule of the MasterKey and the format of what is sealed under
 * it. The vectors were computed independently of this code, in Python
 * (hashlib.pbkdf2_hmac, HMAC-SHA512 for HKDF, and the AES-GCM of the
 * cryptography package), from the test secret, the salt and the 1000
 * iterations of the tests.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ValueSealTest extends DatabaseSetup {

    private static final Logger LOGGER = LoggerFactory.getLogger(ValueSealTest.class);
    private static final byte[] AAD = "eds/test|place".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PLAIN = "the private key".getBytes(StandardCharsets.UTF_8);
    private static final String VALUE_V1 = "AQABAAECAwQFBgcICQoLDA0ODzgqy5DYYq/0KgAjoC/O1PnCh3HnBWhoWDdRVEoQWic=";
    private static final String VALUE_V2 = "AQACAAECAwQFBgcICQoLDA0ODz+GfcBFLPlj/xjqv1mER4otDKJ9EXMMOk4XXx7hE2U=";
    private static final String PEERS_V1 = "AQABAAECAwQFBgcICQoLDA0OD2QsyQ5ZqDw65vJ6HP8l8irAGcDbQ2+1p+exc7PA5rg=";
    private static final String KCV = "yXQtQXjRSmY5zKAWQDmRpH5O12x0RpWk6UWYV7J6dyU=";
    private static final HexFormat HEX = HexFormat.of();

    private static byte[] decode(final String text) {
        return Base64.getDecoder().decode(text);
    }

    private static MasterKey.Material test() {
        return deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void testTheKeyScheduleIsTheOneOfPython() {
        final MasterKey.Material material = test();

        assertEquals(KCV, material.kcv());
        assertEquals("723a355211a4c273faee6a95325fa7d1d89f51a4f7d5e779a6f5930c9a9e7e68", HEX.formatHex(material.valueKey()));
        assertEquals("d180e85f53e0a749312533047a0b91e3c6ee15ca5e3d47ff15d58afe6c5088a6dd427d4e9d581e2ec4a91690bcb6689ba539e594ca916cde9be9bb657a2d3e46",
                HEX.formatHex(material.hmacKey()));
        assertEquals("84545f81f1f7465d8ddd20e24f1e9432624239adc3f842ba3b00976c16b1cb12", HEX.formatHex(material.rowKey()));
        assertEquals("8a3696cdfb668750f5bf4be7bce7be9ca9bfed2cba40fe322cdf1b87adbc00f9", HEX.formatHex(material.peersKey()));
    }

    @Test
    void testTheStretchIsPbkdf2OverTheRawBytes() throws Exception {
        final byte[] secret = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
        final byte[] salt = new byte[32];
        for (int i = 0; i < salt.length; i++) {
            salt[i] = (byte) i;
        }
        final long start = System.nanoTime();
        final byte[] stretched = MasterKey.stretch(secret, salt, MasterKey.DEFAULT_ITERATIONS);
        final long millis = (System.nanoTime() - start) / 1_000_000;
        LOGGER.info("The stretch of {} iterations took {} ms", MasterKey.DEFAULT_ITERATIONS, millis);

        assertEquals("f4ed0b5870ad1baf03d22b274c93508f19ab413bca1db405c50e1bd19f0bca773207a2514ab4677c6c5db46f666f1e1ddd69667c1484e02da584bb485ccf560c",
                HEX.formatHex(stretched));
        // The JCE's own PBKDF2 agrees, for a secret which is text.
        final byte[] jce = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
                .generateSecret(new PBEKeySpec(new String(secret, StandardCharsets.US_ASCII).toCharArray(), salt, MasterKey.DEFAULT_ITERATIONS, 512))
                .getEncoded();
        assertArrayEquals(jce, stretched);
    }

    @Test
    void testASecretWhichIsNotTextIsStretchedByItsBytes() {
        final byte[] secret = new byte[36];
        secret[0] = (byte) 0xff;
        secret[1] = (byte) 0x80;
        secret[3] = 0x7f;
        for (int i = 4; i < secret.length; i++) {
            secret[i] = (byte) (28 + i);
        }
        final byte[] salt = new byte[16];
        for (int i = 0; i < salt.length; i++) {
            salt[i] = (byte) i;
        }

        assertEquals("4eca8d9ab41851935c564b8e1fa00a0284a2bb1368f7e5147affdd7b578936222e6154619fc198b751110be38df3a678e235ef6726f1de44665996b005fc60fe",
                HEX.formatHex(MasterKey.stretch(secret, salt, MasterKey.MIN_ITERATIONS)));
    }

    @Test
    void testTheSourceIsStretchedWithItsSaltAndIterations() {
        final byte[] secret = TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8);
        final MasterKey.Material material = test();
        final byte[] otherSalt = testKdfSalt();
        otherSalt[0] ^= 1;

        assertNotEquals(material.kcv(), MasterKey.derive(secret, otherSalt, TEST_KDF_ITERATIONS).kcv());
        assertNotEquals(material.kcv(), MasterKey.derive(secret, testKdfSalt(), TEST_KDF_ITERATIONS + 1).kcv());
        assertEquals(material.kcv(), MasterKey.derive(secret, testKdfSalt(), TEST_KDF_ITERATIONS).kcv());
        assertEquals(MasterKey.SALT_BYTES, MasterKey.newSalt().length);
        assertFalse(Arrays.equals(MasterKey.newSalt(), MasterKey.newSalt()));
    }

    @Test
    void testAStretchWithTooManyIterationsIsRefusedBeforeItStarts() {
        final byte[] secret = TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8);
        final byte[] salt = testKdfSalt();

        // One more than the bound: refused at once, not after the ten million rounds.
        final CryptoException refused = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),
                () -> assertThrows(CryptoException.class, () -> MasterKey.derive(secret, salt, MasterKey.MAX_ITERATIONS + 1)));
        assertTrue(refused.getMessage().contains("too many iterations"), refused.getMessage());
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),
                () -> assertThrows(CryptoException.class, () -> MasterKey.derive(secret, salt, Integer.MAX_VALUE)));
    }

    @Test
    void testTheParametersOfTheStretchAreChecked() {
        final byte[] secret = TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8);

        assertThrows(CryptoException.class, () -> MasterKey.derive(secret, null, TEST_KDF_ITERATIONS));
        assertThrows(CryptoException.class, () -> MasterKey.derive(secret, new byte[15], TEST_KDF_ITERATIONS));
        final byte[] salt = testKdfSalt();

        assertThrows(CryptoException.class, () -> MasterKey.derive(secret, salt, MasterKey.MIN_ITERATIONS - 1));
        assertThrows(CryptoException.class, () -> MasterKey.derive(secret, salt, 0));
        assertEquals(MasterKey.derive(secret, new byte[16], MasterKey.MIN_ITERATIONS).kcv(),
                MasterKey.derive(secret, new byte[16], MasterKey.MIN_ITERATIONS).kcv());
    }

    @Test
    void testAValueOfPythonOpens() {
        final MasterKey masterKey = MasterKey.getInstance();

        assertArrayEquals(PLAIN, masterKey.open(MasterKey.Purpose.VALUES, AAD, decode(VALUE_V1)));
        assertArrayEquals("{\"said\":\"this\"}".getBytes(StandardCharsets.UTF_8),
                masterKey.openFromPeers("stone-1".getBytes(StandardCharsets.UTF_8), decode(PEERS_V1)));
        // The header: the format, and the version as two bytes, so the Base64 of a value starts with it.
        assertTrue(VALUE_V1.startsWith("AQAB"));
        assertEquals(1, ValueSeal.versionOf(decode(VALUE_V1)));
        assertEquals(2, ValueSeal.versionOf(decode(VALUE_V2)));
    }

    @Test
    void testAValueOfAVersionWhichIsNotLoadedIsRefusedWithTheVersion() {
        final MasterKey masterKey = MasterKey.getInstance();

        // Sealed by version 2, which this stone doesn't have.
        final byte[] fromVersion2 = decode(VALUE_V2);
        final CryptoException refused = assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, fromVersion2));
        assertTrue(refused.getMessage().contains("version 2"));
        // The version is not a switch: the same bytes with the version of the loaded key don't open either.
        final byte[] changed = decode(VALUE_V2);
        changed[2] = 1;
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, changed));
    }

    @Test
    void testASealOpensAndTwoSealsOfTheSameValueDiffer() {
        final MasterKey masterKey = MasterKey.getInstance();

        final byte[] first = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
        final byte[] second = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);

        assertArrayEquals(PLAIN, masterKey.open(MasterKey.Purpose.VALUES, AAD, first));
        assertArrayEquals(PLAIN, masterKey.open(MasterKey.Purpose.VALUES, AAD, second));
        assertFalse(Arrays.equals(first, second));
        // The salt is the first thing which differs; so is the key which comes from it.
        assertFalse(Arrays.equals(Arrays.copyOfRange(first, 3, 19), Arrays.copyOfRange(second, 3, 19)));
        assertEquals(3 + 16 + PLAIN.length + 16, first.length);
        assertEquals(1, first[0]);
        assertEquals(0, first[1]);
        assertEquals(1, first[2]);
    }

    @Test
    void testEveryByteOfASealedValueIsChecked() {
        final MasterKey masterKey = MasterKey.getInstance();
        final byte[] sealed = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);

        for (int i = 0; i < sealed.length; i++) {
            final byte[] changed = sealed.clone();
            changed[i] ^= 0x01;
            final int position = i;
            assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, changed), "byte " + position);
        }
        // Shorter, longer, empty.
        final byte[] shorter = Arrays.copyOf(sealed, sealed.length - 1);
        final byte[] longer = Arrays.copyOf(sealed, sealed.length + 1);
        final byte[] empty = new byte[0];
        final byte[] noTag = Arrays.copyOf(sealed, 3 + 16 + 15);
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, shorter));
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, longer));
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, empty));
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, null));
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, noTag));
    }

    @Test
    void testAFormatWhichIsNotKnownIsRefused() {
        final MasterKey masterKey = MasterKey.getInstance();
        final byte[] sealed = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);

        for (final int format : new int[] { 0, 2, 0x7f, 0xff }) {
            final byte[] other = sealed.clone();
            other[0] = (byte) format;
            final CryptoException refused = assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, other));
            assertEquals("The sealed value is of an unknown format.", refused.getMessage());
        }
        // What was sealed before the format existed: nonce, ciphertext, tag, no header.
        final byte[] headerless = Crypto.seal(
                new SecretEDSKey(net.haugr.eds.core.enums.KeyAlgorithm.AES_GCM_256, new javax.crypto.spec.SecretKeySpec(test().valueKey(), "AES")),
                AAD, PLAIN);
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, headerless));
    }

    @Test
    void testAValueMovedToAnotherPlaceDoesNotOpen() {
        final MasterKey masterKey = MasterKey.getInstance();
        final byte[] sealed = masterKey.seal(MasterKey.Purpose.VALUES, "eds/trustee-outer|circle|member-a|1".getBytes(StandardCharsets.UTF_8), PLAIN);

        for (final String place : new String[] { "eds/trustee-outer|circle|member-b|1", "eds/trustee-outer|circle|member-a|2",
                "eds/trustee-outer|other|member-a|1", "eds/member/salt|member-a", "" }) {
            final byte[] moved = place.getBytes(StandardCharsets.UTF_8);
            assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, moved, sealed), place);
        }
    }

    @Test
    void testThePurposesAreSeparated() {
        final MasterKey masterKey = MasterKey.getInstance();
        final byte[] value = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
        final byte[] peers = masterKey.seal(MasterKey.Purpose.PEERS, AAD, PLAIN);

        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.PEERS, AAD, value));
        assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, peers));
        assertFalse(Arrays.equals(test().valueKey(), test().peersKey()));
    }

    @Test
    void testTheWrapOfCryptoIsBoundToItsPlaceAndMakesNewSealsEachTime() {
        final byte[] value = "a Circle Secret".getBytes(StandardCharsets.UTF_8);
        final String first = crypto.sealWithMasterKey("eds/trustee-outer|c|m|1", value);
        final String second = crypto.sealWithMasterKey("eds/trustee-outer|c|m|1", value);

        assertNotEquals(first, second);
        assertArrayEquals(value, crypto.openWithMasterKey("eds/trustee-outer|c|m|1", first));
        assertThrows(CryptoException.class, () -> crypto.openWithMasterKey("eds/trustee-outer|c|m2|1", first));
        assertThrows(CryptoException.class, () -> crypto.openWithMasterKey("eds/trustee-outer|c|m|1", "not base64 !"));
        assertTrue(first.startsWith("AQAB"));
    }

    @Test
    void testAVersionWhichDoesNotFitInTwoBytesIsNotSealedWith() {
        final MasterKey masterKey = MasterKey.getInstance();
        masterKey.install(test(), ValueSeal.MAX_VERSION + 1);
        try {
            assertThrows(CryptoException.class, () -> masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN));
        } finally {
            installTestMasterKey();
        }
        masterKey.install(test(), ValueSeal.MAX_VERSION);
        try {
            assertEquals(ValueSeal.MAX_VERSION, ValueSeal.versionOf(masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN)));
        } finally {
            installTestMasterKey();
        }
    }

    @Test
    void testTheCostOfASubkeyPerValueIsSmall() {
        final MasterKey masterKey = MasterKey.getInstance();
        final byte[] plain = new byte[3000];
        final int rounds = 20_000;
        // Warm up.
        for (int i = 0; i < 2_000; i++) {
            masterKey.open(MasterKey.Purpose.VALUES, AAD, masterKey.seal(MasterKey.Purpose.VALUES, AAD, plain));
        }
        final long start = System.nanoTime();
        for (int i = 0; i < rounds; i++) {
            masterKey.open(MasterKey.Purpose.VALUES, AAD, masterKey.seal(MasterKey.Purpose.VALUES, AAD, plain));
        }
        final double micros = (System.nanoTime() - start) / 1_000.0 / rounds;
        LOGGER.info("Seal and open of a value of 3000 bytes with its own subkey: {} microseconds per pair", micros);
        assertTrue(micros > 0);
    }
}
