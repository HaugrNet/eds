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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.enums.HashAlgorithm;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>The stored form of a data checksum, {@code <algorithm>:<Base64 digest>},
 * and what a stone accepts as one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ChecksumTest {

    @ParameterizedTest
    @EnumSource(HashAlgorithm.class)
    void testTheDigestLengthIsWhatTheProviderHas(final HashAlgorithm algorithm) throws NoSuchAlgorithmException {
        assertEquals(MessageDigest.getInstance(algorithm.getAlgorithm()).getDigestLength(), algorithm.getDigestLength());
    }

    @Test
    void testFindIsExact() {
        assertEquals(HashAlgorithm.SHA_384, HashAlgorithm.find("SHA-384"));
        assertEquals(HashAlgorithm.SHA_512, HashAlgorithm.find("SHA-512"));
        for (final String name : new String[] { "sha-512", "SHA_512", "SHA-256", "SHA3-512", "MD5", "", " SHA-512", "SHA-512 ", null }) {
            assertNull(HashAlgorithm.find(name), String.valueOf(name));
        }
    }

    @ParameterizedTest
    @EnumSource(HashAlgorithm.class)
    void testAFormattedChecksumIsReadBack(final HashAlgorithm algorithm) {
        final String stored = Checksum.format(algorithm, new byte[algorithm.getDigestLength()]);

        assertTrue(stored.startsWith(algorithm.getAlgorithm() + ':'), stored);
        assertEquals(algorithm.getAlgorithm().length() + 1 + ((algorithm.getDigestLength() + 2) / 3) * 4, stored.length());
        assertEquals(algorithm, Checksum.algorithmOf(stored));
        assertTrue(Checksum.isWellFormed(stored));
    }

    @Test
    void testWhatIsNotAChecksumOfThisStone() {
        final String digest384 = Base64.getEncoder().encodeToString(new byte[48]);
        final String digest512 = Base64.getEncoder().encodeToString(new byte[64]);
        final String digest256 = Base64.getEncoder().encodeToString(new byte[32]);
        final String okay = "SHA-512:" + digest512;
        final String urlSafe = "SHA-512:" + Base64.getUrlEncoder().encodeToString(new byte[] { -1, -2, -3, -4, -5, -6, -7, -8, -9, -10, -11, -12, -13, -14, -15, -16,
                -17, -18, -19, -20, -21, -22, -23, -24, -25, -26, -27, -28, -29, -30, -31, -32, -33, -34, -35, -36, -37, -38, -39, -40, -41, -42, -43, -44, -45, -46, -47, -48,
                -49, -50, -51, -52, -53, -54, -55, -56, -57, -58, -59, -60, -61, -62, -63, -64 });
        // The last character of a 64 byte digest carries two bits only; another character is the same bytes, not the canonical text.
        final String nonCanonical = "SHA-512:" + digest512.substring(0, digest512.length() - 2) + "B=";

        final List<String> notChecksums = java.util.Arrays.asList(
                null, "", "pending", digest512, digest384, ":", "SHA-512", "SHA-512:", ":" + digest512,
                "SHA-256:" + digest256, "MD5:" + digest256, "SHA3-512:" + digest512, "SHA_512:" + digest512,
                "sha-512:" + digest512, "Sha-512:" + digest512, "SHA-384:" + digest384.toLowerCase(java.util.Locale.ROOT) + "x",
                "SHA-512:" + digest384, "SHA-384:" + digest512,
                "SHA-512:" + digest512.substring(0, digest512.length() - 1), "SHA-512:" + digest512.replace("=", ""),
                okay + " ", okay + '\n', okay + '\r', " " + okay, okay + '\u0000', "SHA-512\u0000:" + digest512, "SHA-512:\n" + digest512,
                "SHA-512:" + digest512.substring(0, 10) + '\u0000' + digest512.substring(10),
                "SHA-512:" + digest512.substring(0, 10) + '\n' + digest512.substring(10),
                "SHA-512:" + digest512 + ':' + digest512, "SHA-512::" + digest512, "SHA-512:SHA-512:" + digest512,
                "SHA-512:" + digest512.substring(0, 20) + '*' + digest512.substring(21), urlSafe, nonCanonical,
                "X".repeat(300) + ':' + digest512, "SHA-512:" + "A".repeat(Constants.MAX_STRING_LENGTH), okay + "A".repeat(Constants.MAX_STRING_LENGTH));

        for (final String value : notChecksums) {
            assertFalse(Checksum.isWellFormed(value), String.valueOf(value));
        }
    }

    @Test
    void testTheAlgorithmIsTheNamePartOnly() {
        final String digest512 = Base64.getEncoder().encodeToString(new byte[64]);
        assertEquals(HashAlgorithm.SHA_512, Checksum.algorithmOf("SHA-512:" + digest512));
        // The name is looked up exactly; the rest of the value is isWellFormed's.
        assertEquals(HashAlgorithm.SHA_384, Checksum.algorithmOf("SHA-384:anything"));
        assertNull(Checksum.algorithmOf("SHA-256:" + digest512));
        assertNull(Checksum.algorithmOf("sha-512:" + digest512));
        assertNull(Checksum.algorithmOf(digest512));
        assertNull(Checksum.algorithmOf(null));
        assertNull(Checksum.algorithmOf("SHA-512"));
    }
}
