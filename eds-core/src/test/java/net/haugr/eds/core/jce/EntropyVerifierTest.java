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
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.haugr.eds.core.jce.EntropyVerifier.Result;
import net.haugr.eds.core.jce.EntropyVerifier.Violation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests for the {@link EntropyVerifier}. Random input is generated with a
 * fixed seed, so the tests are deterministic.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EntropyVerifierTest {

    private static final EntropyVerifier VERIFIER = new EntropyVerifier();
    private static final String PRINTABLE = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~";

    // =========================================================================
    // Rejected Secrets
    // =========================================================================

    @Test
    void testNullAndEmptyAreRejected() {
        assertEquals(Set.of(Violation.EMPTY), VERIFIER.verifyMasterKeySource(null).violations());
        assertEquals(Set.of(Violation.EMPTY), VERIFIER.verifyMasterKeySource(new byte[0]).violations());
    }

    @Test
    void testShortRandomPasswordIsRejected() {
        // 12 random characters; well chosen, but too short by both rules.
        final Result result = verify("q7#Lm2!xZp9@");

        assertFalse(result.isAcceptable());
        assertTrue(result.violations().contains(Violation.TOO_SHORT));
        assertTrue(result.violations().contains(Violation.INSUFFICIENT_ENTROPY));
    }

    @Test
    void testBlocklistedPasswordIsRejected() {
        final Result result = verify("password");

        assertTrue(result.violations().contains(Violation.BLOCKLISTED));
        assertTrue(result.estimatedBits() < 16, "Estimate: " + result.estimatedBits());
    }

    @Test
    void testLeetspeakAndCaseDoNotHideBlocklistedWords() {
        final Result result = verify("P@ssW0rd");

        assertTrue(result.violations().contains(Violation.BLOCKLISTED));
        assertTrue(result.estimatedBits() < 20, "Estimate: " + result.estimatedBits());
    }

    @Test
    void testTypicalComplexityRulePasswordIsRejected() {
        // Satisfies classic composition rules, but is a word plus patterns.
        final Result result = verify("Password123456!!!!");

        assertFalse(result.isAcceptable());
        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY), result.violations());
        assertTrue(result.estimatedBits() < 50, "Estimate: " + result.estimatedBits());
    }

    /**
     * Repeats, sequences and keyboard patterns (German keyboard rows,
     * partly reversed) are detected, each estimated below its bound.
     */
    @ParameterizedTest
    @CsvSource({
            "abcXYZ123abcXYZ123abcXYZ123abcXYZ123, 60",
            "abcdefghijklmnopqrstuvwxyz0123456789, 40",
            "qwertzuiopasdfghjklmnbvcxy, 50"
    })
    void testPatternsAreDetected(final String secret, final int bound) {
        final Result result = verify(secret);

        assertFalse(result.isAcceptable());
        assertTrue(result.estimatedBits() < bound, "Estimate: " + result.estimatedBits());
    }

    @Test
    void testReversedWordsAreDetected() {
        final Result forward = verify("sunshinefootball");
        final Result backward = verify("llabtooffenihsnus");

        assertFalse(backward.isAcceptable());
        assertTrue(backward.estimatedBits() < 30, "Estimate: " + backward.estimatedBits());
        assertTrue(Math.abs(forward.estimatedBits() - backward.estimatedBits()) < 10);
    }

    @Test
    void testContextTermsAreDetected() {
        final String secret = "KimJensenKimJensen2026";
        final Result withoutContext = verify(secret);
        final Result withContext = VERIFIER.verifyMasterKeySource(bytes(secret), "kim", "jensen");

        assertTrue(withContext.estimatedBits() < withoutContext.estimatedBits());
        assertTrue(withContext.estimatedBits() < 50, "Estimate: " + withContext.estimatedBits());
    }

    @Test
    void testContextTermAsWholeIsBlocklisted() {
        final Result result = VERIFIER.verifyMasterKeySource(bytes("Account.Name.Example"), "account.name.example");

        assertTrue(result.violations().contains(Violation.BLOCKLISTED));
    }

    @Test
    void testShortPassphraseIsRejected() {
        // Allowed by NIST's 15 character minimum, but far below 128 bits.
        final Result result = verify("sunflowerpianos");

        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY), result.violations());
    }

    @Test
    void testFifteenRandomBytesAreRejected() {
        // 120 bits: below the 128 bit bar, whatever the bytes are.
        final Result result = VERIFIER.verifyMasterKeySource(randomBytes(15, 1L));

        assertTrue(result.binary());
        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY), result.violations());
        assertEquals(120.0, result.estimatedBits(), 0.000001);
    }

    @Test
    void testOneByteIsRejected() {
        final Result result = VERIFIER.verifyMasterKeySource(new byte[] {(byte) 0xA7});

        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY, Violation.TOO_SHORT, Violation.TOO_FEW_DISTINCT), result.violations());
        // One byte which is not valid UTF-8 costs 8 bits for the MasterKey source.
        assertEquals(8.0, result.estimatedBits(), 0.000001);
    }

    @Test
    void testZeroKeyIsRejected() {
        final Result result = VERIFIER.verifyMasterKeySource(new byte[64]);

        // Valid UTF-8, so text: 64 control characters, which count for nothing.
        assertFalse(result.binary());
        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY, Violation.TOO_SHORT, Violation.TOO_FEW_DISTINCT), result.violations());
        assertTrue(result.estimatedBits() < 20, "Estimate: " + result.estimatedBits());
    }

    @Test
    void testLowDiversityBinaryIsRejected() {
        // 64 random bytes, but only using the values 0 and 1, i.e. 64 bits. Both are valid UTF-8 and control
        // characters, so this is the path of a text with a control character: rated by the values seen.
        final byte[] key = randomBytes(64, 2L);
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (key[i] & 1);
        }
        final Result result = VERIFIER.verifyMasterKeySource(key);

        // Valid UTF-8 of control characters only, which count for nothing.
        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY, Violation.TOO_SHORT, Violation.TOO_FEW_DISTINCT), result.violations());
        // Bytes which are no UTF-8 are binary, with as few different values.
        key[0] = (byte) 0xFF;
        final Result binary = VERIFIER.verify(key);
        assertTrue(binary.binary());
        assertTrue(binary.violations().contains(Violation.TOO_FEW_DISTINCT));
    }

    @Test
    void testLongInputWithWeakPrefixIsRejected() {
        // Only the first 512 symbols are analysed; a weak prefix fails.
        final byte[] key = new byte[2048];
        final byte[] tail = randomBytes(1024, 3L);
        System.arraycopy(tail, 0, key, 1024, tail.length);

        assertFalse(VERIFIER.verifyMasterKeySource(key).isAcceptable());
    }

    // =========================================================================
    // The bars of the passphrases of accounts, and the 128 bits of the MasterKey
    // =========================================================================

    private static final String FIFTEEN_LOWER = "hdkxzvbmtpjwrfy";
    private static final int MAX_TEXT = 4096;

    @Test
    void testFifteenRandomLowerCaseLettersPassTheBarsOfAnAccount() {
        final Result result = VERIFIER.verify(bytes(FIFTEEN_LOWER), 15, 64.0);

        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
        // The same letters do not reach the bar of the MasterKey source.
        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY), VERIFIER.verifyMasterKeySource(bytes(FIFTEEN_LOWER)).violations());
    }

    @Test
    void testFourteenRandomLettersFailOnLengthAlone() {
        final Result result = VERIFIER.verify(bytes(FIFTEEN_LOWER.substring(1)), 15, 64.0);

        assertEquals(Set.of(Violation.TOO_SHORT), result.violations());
    }

    @Test
    void testAKeyboardRunAndABlocklistWordFailTheLowBarToo() {
        assertFalse(VERIFIER.verify(bytes("qwertzuiopasdfghjkl"), 15, 64.0).isAcceptable());
        assertFalse(VERIFIER.verify(bytes("password1234567890"), 15, 64.0).isAcceptable());
        assertTrue(VERIFIER.verify(bytes("password"), 15, 64.0).violations().contains(Violation.BLOCKLISTED));
    }

    /** Invisible characters and marks count for nothing: neither for the length nor for the estimate. */
    @ParameterizedTest
    @ValueSource(strings = {
            "p\u034Fa\u034Fs\u034Fs\u034Fw\u034Fo\u034Fr\u034Fd\u034F",
            "x\u200By\u200Bz\u200Bw\u200Bq\u200Bp\u200Br\u200Bs",
            "h\uFE0Fd\uFE0Fk\uFE0Fx\uFE0Fz\uFE0Fv\uFE0Fb\uFE0Fm",
            "hdkxzvb\u2800\u2800\u2800\u2800\u2800\u2800\u2800\u2800\u3164",
            "p\u0303a\u0303s\u0303s\u0303w\u0303o\u0303r\u0303d\u0303",
            "hdkxzvbm\u20DD\u20DD\u20DD\u20DD\u20DD\u20DD\u20DD"})
    void testOnlyTheVisibleSymbolsCount(final String secret) {
        final Result result = VERIFIER.verify(bytes(secret), 15, 64.0);

        assertTrue(result.violations().contains(Violation.TOO_SHORT), secret);
        assertTrue(result.violations().contains(Violation.INSUFFICIENT_ENTROPY), secret + ": " + result.estimatedBits());
    }

    @Test
    void testAWordWithInvisibleCharactersIsTheWord() {
        assertTrue(VERIFIER.verifyMasterKeySource(bytes("p\u034Fa\u034Fs\u034Fs\u034Fw\u034Fo\u034Fr\u034Fd")).violations().contains(Violation.BLOCKLISTED));
        // A letter with a combining accent is rated as the letter alone, never higher than the precomposed one.
        final double precomposed = VERIFIER.verifyMasterKeySource(bytes("Grüße aus Kopenhagen")).estimatedBits();
        final double decomposed = VERIFIER.verifyMasterKeySource(bytes("Gru\u0308ße aus Kopenhagen")).estimatedBits();
        assertTrue(decomposed <= precomposed, decomposed + " > " + precomposed);
    }

    /** Walks from key to touching key, which breach lists are full of. */
    @ParameterizedTest
    @ValueSource(strings = {"1q2w3e4r5t6y7u8i9o0p", "q1w2e3r4t5y6u7i8o9p0", "1qaz2wsx3edc4rfv5tgb", "zaq12wsxcde34rfvbgt5", "!QAZ2wsx#EDC4rfv%TGB",
            "1qazxsw23edcvfr45tgb", "qazwsxedcrfvtgbyhnujm", "poiuytrewqlkjhgfdsamnbvc",
            // Zig-zags with a separator between the keys
            "1 q 2 w 3 e 4 r 5 t 6 y", "q-a-z-w-s-x-e-d-c-r-f-v", "zaq12wsx zaq12wsx"})
    void testKeyboardWalksAreDetected(final String secret) {
        final Result result = VERIFIER.verify(bytes(secret), 15, 64.0);

        assertTrue(result.violations().contains(Violation.INSUFFICIENT_ENTROPY), secret + ": " + result.estimatedBits());
    }

    /** One part said again counts as long as the part: the length can't be met by saying it twice. */
    @ParameterizedTest
    @ValueSource(strings = {"Tr0ub4dor&3Tr0ub4dor&3", "hdkxzvbmhdkxzvbmhdk", "q7#Lm2!xZp9@q7#Lm2!xZp9@q7#Lm2!xZp9@"})
    void testARepeatedPartCountsAsThePart(final String secret) {
        assertTrue(VERIFIER.verify(bytes(secret), 15, 64.0).violations().contains(Violation.TOO_SHORT), secret);
    }

    @Test
    void testARepeatedPartWhichIsLongEnoughIsLongEnough() {
        final Result twice = VERIFIER.verify(bytes(FIFTEEN_LOWER + FIFTEEN_LOWER), 15, 64.0);
        assertFalse(twice.violations().contains(Violation.TOO_SHORT));
        // Not a repetition: the end only repeats the start.
        assertFalse(VERIFIER.verify(bytes(FIFTEEN_LOWER + "hd"), 15, 64.0).violations().contains(Violation.TOO_SHORT));
    }

    @Test
    void testTheBarsAreTheOnesGiven() {
        assertFalse(VERIFIER.verify(bytes(FIFTEEN_LOWER), 16, 64.0).isAcceptable());
        assertFalse(VERIFIER.verify(bytes(FIFTEEN_LOWER), 15, 200.0).isAcceptable());
    }

    @Test
    void testTheMasterKeyBarIsUnchanged() {
        assertEquals(15, EntropyVerifier.MINIMUM_LENGTH);
        assertEquals(128.0, EntropyVerifier.MINIMUM_ENTROPY_BITS, 0.0);
        assertEquals(VERIFIER.verifyMasterKeySource(bytes("Password123!")), VERIFIER.verify(bytes("Password123!"), 15, 128.0));
        // The same bars, but a binary source of the MasterKey is rated by the byte, not by the alphabet seen,
        // so for it the two forms differ (see testBinaryKeysAreRatedByTheByteOnlyForTheMasterKeySource).
        assertNotEquals(VERIFIER.verifyMasterKeySource(randomBytes(16, 1L)), VERIFIER.verify(randomBytes(16, 1L), 15, 128.0));
    }

    @Test
    void testTheOneRuleOverloadHasNoMachineRule() {
        // verify(byte[], String...) names no purpose and rates as a passphrase is rated: a caller of it
        // can not get the rule of the MasterKey source by accident, only verifyMasterKeySource gives it.
        final byte[] key = randomBytes(16, 1L);

        assertEquals(VERIFIER.verify(key, 15, 128.0), VERIFIER.verify(key));
        assertEquals(VERIFIER.verify(key, 15, 128.0, "kim"), VERIFIER.verify(key, "kim"));
        assertFalse(VERIFIER.verify(key).isAcceptable());
        assertTrue(VERIFIER.verifyMasterKeySource(key).isAcceptable());
    }

    // =========================================================================
    // Accepted Secrets
    // =========================================================================

    @Test
    void testRandomPasswordIsAccepted() {
        final Result result = verify(randomText(24, 4L));

        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
        assertFalse(result.binary());
    }

    @Test
    void testLongPassphraseIsAccepted() {
        final Result result = verify("Ferry-Lantern-Quietly-Orbits-Vintage-Pebble");

        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
    }

    @Test
    void testUnicodePassphraseIsAccepted() {
        final Result result = verify("Grüße aus Kopenhagen, wo Möwen über Hafenkränen kreisen");

        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
        assertFalse(result.binary());
    }

    @Test
    void testRandomBinaryMasterKeyIsAccepted() {
        final Result result = VERIFIER.verifyMasterKeySource(randomBytes(32, 5L));

        assertTrue(result.binary());
        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
    }

    @Test
    void testShortBinaryKeyIsAccepted() {
        // 16 random bytes are 128 bits: a byte is worth 8 bits for a machine made key.
        final Result sixteen = VERIFIER.verifyMasterKeySource(randomBytes(16, 1L));
        final Result twentyFour = VERIFIER.verifyMasterKeySource(randomBytes(24, 1L));

        assertTrue(sixteen.binary());
        assertTrue(sixteen.isAcceptable(), "Estimate: " + sixteen.estimatedBits());
        assertEquals(128.0, sixteen.estimatedBits(), 0.000001);
        assertTrue(twentyFour.isAcceptable(), "Estimate: " + twentyFour.estimatedBits());
    }

    /**
     * Random keys are refused only when they look like something else: a key which happens to be text
     * with a control character (such a key is rated as it always was), a part of 3 bytes said again, a run of
     * 5 bytes with a constant step, or a small alphabet. Measured with 2,000,000 random keys of each
     * size: 94 per million were refused at 16 bytes, 1 or 2 per million at 24 and none at 32 bytes. The
     * bounds (25, 3 and 0) lie above what that rate gives for the 100,000 keys of the test (about 9, 0.15
     * and 0; with the fixed seeds 10, 0 and 0 were refused), so the test fails when the acceptance gets
     * worse, not by chance.
     */
    @ParameterizedTest
    @CsvSource({"16, 25", "24, 3", "32, 0"})
    void testRandomBinaryKeysAreAccepted(final int length, final int mostRefused) {
        final int samples = 100_000;
        final byte[] all = randomBytes(samples * length, 20261204L + length);
        int refused = 0;
        for (int i = 0; i < samples; i++) {
            if (!VERIFIER.verifyMasterKeySource(Arrays.copyOfRange(all, i * length, (i + 1) * length)).isAcceptable()) {
                refused++;
            }
        }

        assertTrue(refused <= mostRefused, refused + " of " + samples + " random keys of " + length + " bytes were refused");
    }

    /**
     * 200,000 random keys of 16 bytes (the shortest the check accepts): the rule of a whole source in one direction
     * costs none of them, as the chance is 1.5e-13 for one key. Those which the old rules refuse (about 94 per
     * million: text with a control character, a repeated part, a small alphabet) stay refused, not more.
     */
    @Test
    void testTheMonotoneRuleRefusesNoRandomKeyOf16Bytes() {
        final int samples = 200_000;
        final byte[] all = randomBytes(samples * 16, 20261205L);
        int refused = 0;
        for (int i = 0; i < samples; i++) {
            final byte[] key = Arrays.copyOfRange(all, i * 16, (i + 1) * 16);
            if (!VERIFIER.verifyMasterKeySource(key).isAcceptable()) {
                refused++;
                assertFalse(isMonotone(key), "A random key was refused for being sorted: " + HexFormat.of().formatHex(key));
            }
        }

        // About 19 are expected, from the other rules; the bound is far above.
        assertTrue(refused <= 60, refused + " of " + samples + " random keys of 16 bytes were refused");
    }

    private static Stream<Arguments> sortedKeys() {
        return Stream.of(16, 20, 27).flatMap(n -> Stream.of(1L, 2L, 3L).flatMap(seed -> Stream.of(
                Arguments.of("ascending, 256 values, " + n + ", seed " + seed, sorted(n, 256, seed, true)),
                Arguments.of("descending, 256 values, " + n + ", seed " + seed, sorted(n, 256, seed, false)),
                // The worst case of the review: 16 distinct values of a pool of 32, about 29 real bits.
                Arguments.of("ascending, a pool of 32, " + n + ", seed " + seed, sorted(n, 32, seed, true)),
                Arguments.of("descending, a pool of 32, " + n + ", seed " + seed, sorted(n, 32, seed, false)))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sortedKeys")
    void testASortedBinaryKeyIsRefused(final String name, final byte[] key) {
        final Result result = VERIFIER.verifyMasterKeySource(key);

        assertTrue(result.binary(), name);
        assertTrue(isMonotone(key), name);
        assertFalse(result.isAcceptable(), name + ", estimate: " + result.estimatedBits());
        assertTrue(result.estimatedBits() < 128.0, name);
    }

    @ParameterizedTest(name = "ascending: {0}")
    @ValueSource(booleans = {true, false})
    void testASortedBinaryKeyOf28BytesIsAcceptedAt129Bits(final boolean ascending) {
        // 2 * C(28 + 255, 28) sorted keys are 129.1 bits, which the bar of 128 bits accepts (a pin).
        final byte[] key = sorted(28, 256, 5L, ascending);
        final Result result = VERIFIER.verifyMasterKeySource(key);

        assertTrue(result.binary());
        assertTrue(isMonotone(key));
        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
        assertEquals(129.1, result.estimatedBits(), 0.1);
    }

    @Test
    void testTheMonotoneRuleIsForBytesOfAMachineOf16OrMore() {
        // 15 bytes never reach the bar; a text is not rated by it; one byte out of order is no longer sorted.
        final byte[] unsorted = sorted(16, 256, 9L, true);
        final byte swap = unsorted[3];
        unsorted[3] = unsorted[12];
        unsorted[12] = swap;

        assertFalse(isMonotone(unsorted));
        assertTrue(VERIFIER.verifyMasterKeySource(unsorted).isAcceptable(), "Estimate: " + VERIFIER.verifyMasterKeySource(unsorted).estimatedBits());
        assertFalse(VERIFIER.verifyMasterKeySource(sorted(15, 256, 9L, true)).isAcceptable());
    }

    private static byte[] sorted(final int length, final int pool, final long seed, final boolean ascending) {
        // Seeded on purpose, by the helper which makes every other key of this test.
        final byte[] drawn = randomBytes(4096, seed);
        final int[] values = IntStream.range(0, drawn.length).map(i -> (drawn[i] & 0xFF) % pool).distinct().limit(length).sorted().toArray();
        final byte[] key = new byte[length];
        for (int i = 0; i < length; i++) {
            // Spread the pool over 0..255 (a pool of 32 is every 8th value, from a start, so some are above 127).
            final int value = values[ascending ? i : length - 1 - i];
            key[i] = (byte) (value * (256 / pool) + (256 / pool) / 2);
        }

        return key;
    }

    /** What the rule means: every byte at least the one before (as unsigned), or every byte at most. */
    private static boolean isMonotone(final byte[] key) {
        boolean up = true;
        boolean down = true;
        for (int i = 1; i < key.length; i++) {
            up &= (key[i] & 0xFF) >= (key[i - 1] & 0xFF);
            down &= (key[i] & 0xFF) <= (key[i - 1] & 0xFF);
        }

        return up || down;
    }

    @Test
    void testBase64MasterKeyIsAccepted() {
        // As generated with: openssl rand -base64 48
        final byte[] key = bytes(Base64.getEncoder().encodeToString(randomBytes(48, 6L)));
        final Result result = VERIFIER.verifyMasterKeySource(key);

        assertFalse(result.binary());
        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
    }

    @Test
    void testHexMasterKeyIsAccepted() {
        // As generated with: openssl rand -hex 32
        final byte[] key = bytes(HexFormat.of().formatHex(randomBytes(32, 7L)));
        final Result result = VERIFIER.verifyMasterKeySource(key);

        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
    }

    @Test
    void testLongRandomKeyIsAccepted() {
        final Result result = VERIFIER.verifyMasterKeySource(randomBytes(4096, 8L));

        assertTrue(result.isAcceptable(), "Estimate: " + result.estimatedBits());
    }

    // =========================================================================
    // Binary data as the MasterKey source
    // =========================================================================

    private static Stream<Arguments> patternedKeys() {
        return Stream.of(16, 24, 32).flatMap(n -> Stream.of(
                Arguments.of("all zero " + n, new byte[n]),
                Arguments.of("one byte repeated " + n, progression(n, 0)),
                Arguments.of("ascending " + n, progression(n, 1)),
                Arguments.of("descending " + n, progression(n, -1)),
                Arguments.of("step 2 " + n, progression(n, 2)),
                Arguments.of("step -2 " + n, progression(n, -2)),
                Arguments.of("step 3 " + n, progression(n, 3)),
                Arguments.of("step 4 " + n, progression(n, 4)),
                Arguments.of("step 5 " + n, progression(n, 5)),
                Arguments.of("step 7 " + n, progression(n, 7)),
                Arguments.of("two values alternating " + n, repeated(n, new byte[] {(byte) 0x80, (byte) 0x81})),
                Arguments.of("block of 2 " + n, repeated(n, randomBlock(2))),
                Arguments.of("block of 3 " + n, repeated(n, randomBlock(3))),
                Arguments.of("block of 4 " + n, repeated(n, randomBlock(4))),
                Arguments.of("block of 8 " + n, repeated(n, randomBlock(8)))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("patternedKeys")
    void testPatternedBinaryKeysAreRejected(final String name, final byte[] key) {
        final Result result = VERIFIER.verifyMasterKeySource(key);

        // Zeros are valid UTF-8, control characters which count for nothing: no text is left of them.
        assertEquals(!name.startsWith("all zero"), result.binary(), name);
        assertFalse(result.isAcceptable(), name + ", estimate: " + result.estimatedBits());
    }

    @Test
    void testATextWithAControlCharacterIsRatedWithoutIt() {
        // Text with a control character (the final line feed of a file made with echo) is valid UTF-8, so a
        // person wrote it: it is text, the character counts for nothing, and the rating is that of the text
        // without it, for the MasterKey source and for a passphrase alike.
        for (final String text : List.of("3f9a62c1d7e5b840", "qwertyuiopasdfghjkl", "3f9a62c1d7e5b8402a6c91e4d0b7358f",
                "correct horse battery staple")) {
            for (final String control : List.of("\n", "\t", "\r\n", "\u0000")) {
                final Result source = VERIFIER.verifyMasterKeySource(bytes(text + control));

                assertFalse(source.binary(), text);
                assertEquals(VERIFIER.verifyMasterKeySource(bytes(text)), source, text);
                assertEquals(VERIFIER.verify(bytes(text)), VERIFIER.verify(bytes(text + control)), text);
                assertEquals(source, VERIFIER.verify(bytes(text + control)), text);
            }
        }
        assertTrue(VERIFIER.verifyMasterKeySource(bytes("3f9a62c1d7e5b8402a6c91e4d0b7358f\n")).isAcceptable());
        assertFalse(VERIFIER.verifyMasterKeySource(bytes("qwertyuiopasdfghjkl\n")).isAcceptable());
    }

    @Test
    void testAWrittenPhraseWithAByteWhichIsNotUtf8IsAcceptedAKnownLimit() {
        // A KNOWN, DOCUMENTED LIMIT, not a wish: the rule for the bytes of a machine takes data which is not
        // valid UTF-8 for random bytes, and no estimate can tell a chosen phrase in Latin-1 (or with one stray
        // byte) from them. The rule for a passphrase refuses both; the MasterKey source must come from a CSPRNG.
        final byte[] keyboard = Arrays.copyOf(bytes("qwertyuiopasdfghjkl"), 20);
        keyboard[19] = (byte) 0xFF;
        final byte[] latin1 = "Grüße aus Kopenhagen, schön".getBytes(StandardCharsets.ISO_8859_1);

        assertEquals(160.0, VERIFIER.verifyMasterKeySource(keyboard).estimatedBits(), 0.000001);
        assertTrue(VERIFIER.verifyMasterKeySource(keyboard).isAcceptable());
        assertFalse(VERIFIER.verify(keyboard).isAcceptable());
        assertEquals(216.0, VERIFIER.verifyMasterKeySource(latin1).estimatedBits(), 0.000001);
        assertTrue(VERIFIER.verifyMasterKeySource(latin1).isAcceptable());
        assertFalse(VERIFIER.verify(latin1).isAcceptable());
    }

    @Test
    void testASmallAlphabetIsRejectedAndALargeOneIsAccepted() {
        // 24 bytes of 16 values are 96 bits, and 24 bytes of 64 values 144 bits.
        final Result small = VERIFIER.verifyMasterKeySource(fromAlphabet(24, 16, 3L));
        final Result large = VERIFIER.verifyMasterKeySource(fromAlphabet(24, 64, 3L));

        assertTrue(small.binary());
        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY), small.violations());
        assertTrue(large.binary());
        assertTrue(large.isAcceptable(), "Estimate: " + large.estimatedBits());
    }

    @Test
    void testTheShareOfTheAlphabetIsSeventyPercent() {
        // 24 random bytes show about 22.98 different values, 70 % of that is 16.09: 16 different values
        // are a small alphabet (96 bits), 17 are not (24 times 8 bits).
        final Result below = VERIFIER.verifyMasterKeySource(withDistinct(24, 16));
        final Result above = VERIFIER.verifyMasterKeySource(withDistinct(24, 17));

        assertEquals(96.0, below.estimatedBits(), 0.000001);
        assertFalse(below.isAcceptable());
        assertEquals(192.0, above.estimatedBits(), 0.000001);
        assertTrue(above.isAcceptable());
    }

    @Test
    void testARunOfFiveBytesIsAPatternAndARunOfFourIsNot() {
        // 16 bytes of 8 bits are 128 bits, the bar. A run of 4 bytes with the step 7 is no pattern for
        // the MasterKey source and the key keeps its 128 bits; a run of 5 is one and costs it bits.
        final Result four = VERIFIER.verifyMasterKeySource(withRun(4));
        final Result five = VERIFIER.verifyMasterKeySource(withRun(5));

        assertEquals(128.0, four.estimatedBits(), 0.000001);
        assertTrue(four.isAcceptable());
        assertEquals(107.31910757582499, five.estimatedBits(), 0.000001);
        assertFalse(five.isAcceptable());
    }

    @Test
    void testTwoByteValuesAreRejected() {
        // 64 bytes of the values 0x80 and 0x81 are 64 bits; at 8 bits a byte this key (and not every other of this kind) would pass.
        final Result result = VERIFIER.verifyMasterKeySource(fromAlphabet(64, 2, 1L));

        assertTrue(result.binary());
        assertEquals(Set.of(Violation.INSUFFICIENT_ENTROPY, Violation.TOO_FEW_DISTINCT), result.violations());
    }

    @Test
    void testBinaryKeysAreRatedByTheByteOnlyForTheMasterKeySource() {
        // The passphrases of accounts keep the alphabet seen as the cost of a byte: a key which
        // the MasterKey source accepts has fewer estimated bits and is refused here. The expected
        // numbers are those of the rule before the MasterKey source was rated by the byte.
        assertPassphraseRating(randomBytes(16, 1L), 62.510249529736285, Set.of(Violation.INSUFFICIENT_ENTROPY));
        assertPassphraseRating(randomBytes(24, 1L), 107.02635884729513, Set.of());
        assertPassphraseRating(fromAlphabet(24, 64, 3L), 107.02635884729513, Set.of());
        assertPassphraseRating(progression(16, 3), 64.0, Set.of());
    }

    // =========================================================================
    // General Behaviour
    // =========================================================================

    @Test
    void testSameRulesForPasswordsAndKeys() {
        // The same text, given as password or as MasterKey data, gives the
        // same result, as the verifier has no notion of the secret's purpose.
        final String secret = randomText(30, 9L);

        assertEquals(verify(secret), VERIFIER.verifyMasterKeySource(bytes(secret)));
    }

    @Test
    void testInputIsNotModified() {
        final byte[] secret = randomBytes(64, 10L);
        final byte[] copy = Arrays.copyOf(secret, secret.length);
        VERIFIER.verifyMasterKeySource(secret);

        assertArrayEquals(copy, secret);
    }

    @Test
    void testCustomBlocklistReplacesBundled() {
        final EntropyVerifier custom = new EntropyVerifier(List.of("rumpelstilzchen"));

        assertTrue(custom.verify(bytes("Rumpelstilzchen")).violations().contains(Violation.BLOCKLISTED));
        assertFalse(custom.verify(bytes("password")).violations().contains(Violation.BLOCKLISTED));
    }

    @Test
    void testOnlyWholeEntriesOfTheBlocklistAreBlocked() {
        final EntropyVerifier custom = new EntropyVerifier(Arrays.asList(null, "rumpelstilzchen", " "));

        // A part of an entry is neither blocked nor a word of the blocklist.
        assertFalse(custom.verify(bytes("rumpelstilz")).violations().contains(Violation.BLOCKLISTED));
        assertTrue(custom.verify(bytes("rumpelstilz")).estimatedBits() > custom.verify(bytes("rumpelstilzchen")).estimatedBits());
    }

    @Test
    void testAnUpperCaseLetterWithinAWordCostsMoreThanAtItsStart() {
        final EntropyVerifier custom = new EntropyVerifier(List.of("rumpelstilzchen"));

        final double first = custom.verify(bytes("Rumpelstilzchen")).estimatedBits();
        final double within = custom.verify(bytes("rumpelStilzchen")).estimatedBits();

        assertTrue(within > first, within + " should be more than " + first);
        final double two = custom.verify(bytes("RumpelStilzchen")).estimatedBits();
        assertTrue(two > first, two + " should be more than " + first);
        // All in upper case is as easily guessed as the first letter.
        assertEquals(first, custom.verify(bytes("RUMPELSTILZCHEN")).estimatedBits(), 0.000001);
    }

    @Test
    void testUpperCaseOnlyCountsAsOneAlphabet() {
        final Result upper = verify("ZXQJVKWPBGMFHDY");
        final Result lower = verify("zxqjvkwpbgmfhdy");

        assertEquals(lower.estimatedBits(), upper.estimatedBits(), 0.000001);
        assertEquals(lower.violations(), upper.violations());
    }

    @Test
    void testMissingContextTermsAreIgnored() {
        final String secret = "KimJensenKimJensen2026";
        final double without = verify(secret).estimatedBits();

        assertEquals(without, VERIFIER.verifyMasterKeySource(bytes(secret), (String[]) null).estimatedBits(), 0.000001);
        assertEquals(VERIFIER.verifyMasterKeySource(bytes(secret), "kim").estimatedBits(), VERIFIER.verifyMasterKeySource(bytes(secret), "kim", null).estimatedBits(), 0.000001);
    }

    @Test
    void testViolationsAreImmutable() {
        final Result result = verify("password");

        final Set<Violation> violations = result.violations();

        assertThrows(UnsupportedOperationException.class, violations::clear);
    }

    @Test
    void testWorstCaseInputIsFast() {
        // Highly repetitive input is the worst case for the repeat search.
        final byte[] secret = bytes("a".repeat(100_000));

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> VERIFIER.verifyMasterKeySource(secret));
    }

    // =========================================================================
    // Separators, look-alikes, the fixed Unicode data
    // =========================================================================

    /** A symbol between the letters, regular or not, adds a few bits, not one literal per place. */
    @ParameterizedTest
    @ValueSource(strings = {"q w e r t y u i o p a s d f g", "p-a-s-s-w-o-r-d-1-2-3-4-5", "p1a1s1s1w1o1r1d1q1w1e1r1t1y", "p a s s  w o r d   1 2 3 4"})
    void testSeparatorsAreTakenOut(final String secret) {
        final Result result = VERIFIER.verify(bytes(secret), 15, 64.0);

        assertTrue(result.estimatedBits() < 50, secret + ": " + result.estimatedBits());
    }

    /** One separator between the symbols: refused at the bar of a passphrase and at that of the MasterKey source. */
    @ParameterizedTest
    @ValueSource(strings = {"q w e r t y u i o p", "p a s s w o r d 1", "1 2 3 4 5 6 7 8 9", "q w e r t y u i o p a s d f g h"})
    void testOneSeparatorBetweenTheSymbolsIsRefused(final String secret) {
        final Result passphrase = VERIFIER.verify(bytes(secret), 15, 64.0);
        final Result source = VERIFIER.verifyMasterKeySource(bytes(secret));

        assertTrue(passphrase.violations().contains(Violation.INSUFFICIENT_ENTROPY), secret + ": " + passphrase.estimatedBits());
        assertTrue(passphrase.estimatedBits() < 64.0, secret);
        assertFalse(source.isAcceptable(), secret);
        assertEquals(passphrase.estimatedBits(), source.estimatedBits(), 0.000001, secret);
    }

    /** Invisible characters between the symbols or after them change neither the estimate nor the length. */
    @ParameterizedTest
    @ValueSource(strings = {"​", "͏", "️", "⁠", "­", "ㅤ", "⠀"})
    void testInvisibleCharactersChangeNothing(final String invisible) {
        final String plain = "qwertyuiopasdfghjkl";
        final String hidden = String.join(invisible, plain.split("")) + invisible;
        final String readable = "hdkxzvbmtpjwrfy";
        final String readableHidden = String.join(invisible, readable.split("")) + invisible;

        assertEquals(VERIFIER.verify(bytes(plain), 15, 64.0), VERIFIER.verify(bytes(hidden), 15, 64.0));
        assertEquals(VERIFIER.verify(bytes(readable), 15, 64.0), VERIFIER.verify(bytes(readableHidden), 15, 64.0));
        assertEquals(VERIFIER.verifyMasterKeySource(bytes(readable)), VERIFIER.verifyMasterKeySource(bytes(readableHidden)));
    }

    /**
     * Random secrets are still refused at these rates:
     * about 3 % of random 15 lower case letters at the passphrase bar and about 42 % of random 22
     * letters and digits at the 128 bit bar are refused although they are random; 20000 samples measured 3.2 %
     * and 43 %. The bounds lie a little above the numbers of these seeds, so that the estimate cannot get
     * worse unseen.
     */
    @Test
    void testRandomSecretsAreAcceptedAtTheKnownRates() {
        // Seeded on purpose: the test data must be the same in every run.
        @SuppressWarnings("findsecbugs:PREDICTABLE_RANDOM")
        final Random random = new Random(20261206L);
        final int samples = 2000;
        int lowerRefused = 0;
        int alnumRefused = 0;
        int alnumPassphraseRefused = 0;
        for (int n = 0; n < samples; n++) {
            final byte[] lower = bytes(randomFrom("abcdefghijklmnopqrstuvwxyz", 15, random));
            final byte[] alnum = bytes(randomFrom("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789", 22, random));
            lowerRefused += VERIFIER.verify(lower, 15, 64.0).isAcceptable() ? 0 : 1;
            alnumRefused += VERIFIER.verifyMasterKeySource(alnum).isAcceptable() ? 0 : 1;
            alnumPassphraseRefused += VERIFIER.verify(alnum, 15, 64.0).isAcceptable() ? 0 : 1;
        }

        assertTrue(lowerRefused <= samples * 0.045, "15 lower case letters refused: " + lowerRefused);
        assertTrue(alnumRefused <= samples * 0.45, "22 letters and digits refused at 128 bits: " + alnumRefused);
        assertTrue(alnumPassphraseRefused <= samples * 0.01, "22 letters and digits refused at 64 bits: " + alnumPassphraseRefused);
    }

    private static String randomFrom(final String alphabet, final int length, final Random random) {
        final StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }

        return builder.toString();
    }

    /** A control character (a tab or a newline at the end) counts for nothing; it doesn't make the secret binary. */
    @ParameterizedTest
    @ValueSource(strings = {"qwertyuiopasdfghjkl\t", "monkeydragonshadow\n", "1qaz2wsx3edc4rfv\r\n", "\u0000password1234567"})
    void testAControlCharacterCountsForNothing(final String secret) {
        final Result result = VERIFIER.verify(bytes(secret), 15, 64.0);

        assertFalse(result.binary(), secret);
        assertTrue(result.violations().contains(Violation.INSUFFICIENT_ENTROPY), secret + ": " + result.estimatedBits());
    }

    /** A counter or another word between the letters, and every letter said twice, are found by the streams. */
    @ParameterizedTest
    @ValueSource(strings = {"p1a2s3s4w5o6r7d8", "i1l2o3v4e5y6o7u8", "qawbecrdteyfugihoj", "ppaasssswwoorrdd1122", "pppaaasssssswwwooorrrddd111", "p12a34s56s78w90o12r34d56"})
    void testStreamsAndRepeatedSymbolsAreFound(final String secret) {
        assertTrue(VERIFIER.verify(bytes(secret), 15, 64.0).estimatedBits() < 50, secret);
    }

    /** The alphabets and the lists said in their order are runs, also in the dense scripts. */
    @ParameterizedTest
    @ValueSource(strings = {"\u0430\u0431\u0432\u0433\u0434\u0435\u0436\u0437\u0438\u0439\u043A\u043B\u043C\u043D\u043E\u043F",
            "\u03B1\u03B2\u03B3\u03B4\u03B5\u03B6\u03B7\u03B8\u03B9\u03BA\u03BB\u03BC\u03BD\u03BE\u03BF\u03C0",
            "\u4E00\u4E8C\u4E09\u56DB\u4E94\u516D\u4E03\u516B", "\uAC00\uB098\uB2E4\uB77C\uB9C8\uBC14\uC0AC\uC544",
            "\u7532\u4E59\u4E19\u4E01\u620A\u5DF1\u5E9A\u8F9B"})
    void testRunsInOrderAreFound(final String secret) {
        assertTrue(VERIFIER.verify(bytes(secret), 15, 64.0).estimatedBits() < 30, secret);
    }

    @Test
    void testTooFewDifferentSymbols() {
        assertTrue(VERIFIER.verify(bytes("abcabcabcabcabcabcdabcabcabcabc"), 15, 64.0).violations().contains(Violation.TOO_FEW_DISTINCT));
        assertFalse(VERIFIER.verify(bytes(FIFTEEN_LOWER), 15, 64.0).violations().contains(Violation.TOO_FEW_DISTINCT));
        // A dense letter counts twice: four different ideographs are eight.
        assertFalse(VERIFIER.verify(bytes("鯨硯蘭霧鯨硯蘭霧"), 15, 64.0).violations().contains(Violation.TOO_FEW_DISTINCT));
    }

    @Test
    void testDenseScriptsHaveTheirDue() {
        final Result eight = VERIFIER.verify(bytes("鯨硯蘭霧樽岬鴎楓"), 15, 64.0);

        assertTrue(eight.isAcceptable(), "Estimate: " + eight.estimatedBits());
        assertEquals(8 * EntropyVerifier.DENSE_BITS, eight.estimatedBits(), 0.000001);
        assertEquals(Set.of(Violation.TOO_SHORT), VERIFIER.verify(bytes("鯨硯蘭霧樽岬鴎"), 15, 64.0).violations());
    }

    /** What isn't strict UTF-8 is binary: an overlong form, a surrogate, a code point above U+10FFFF, a cut sequence, a stray byte. */
    @ParameterizedTest
    @ValueSource(strings = {"C0AF", "E080AF", "EDA080", "F4908080", "E282", "80", "F8888080", "41C3"})
    void testWhatIsNotStrictUtf8IsBinary(final String hex) {
        final byte[] prefix = bytes("Ferry-Lantern-Quietly-Orbits");
        final byte[] tail = HexFormat.of().parseHex(hex);
        final byte[] secret = Arrays.copyOf(prefix, prefix.length + tail.length);
        System.arraycopy(tail, 0, secret, prefix.length, tail.length);

        assertTrue(VERIFIER.verify(secret).binary(), hex);
    }

    @Test
    void testTextOfEveryLengthOfSequence() {
        assertFalse(VERIFIER.verify(bytes("aä€" + Character.toString(0x1F600) + " Ferry-Lantern-Quietly")).binary());
    }

    @Test
    void testAnEntryWithSpacesIsAWordWithoutThemToo() {
        final EntropyVerifier custom = new EntropyVerifier(List.of("rumpel stilzchen"));

        assertTrue(custom.verify(bytes("rumpel stilzchen")).violations().contains(Violation.BLOCKLISTED));
        assertTrue(custom.verify(bytes("RumpelStilzchen")).violations().contains(Violation.BLOCKLISTED));
        assertTrue(custom.verify(bytes("r u m p e l s t i l z c h e n")).violations().contains(Violation.BLOCKLISTED));
    }

    @Test
    void testLookAlikesAndCompatibilityFormsAreThePlainLetters() {
        assertTrue(verify("раsswоrd").violations().contains(Violation.BLOCKLISTED));
        assertTrue(verify("ｐａｓｓｗｏｒｄ").violations().contains(Violation.BLOCKLISTED));
        assertTrue(verify("PÄSSWÖRD").violations().contains(Violation.BLOCKLISTED));
    }

    @Test
    void testTheLongestTextIsFast() {
        final byte[] secret = bytes(randomText(MAX_TEXT, 11L));

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> VERIFIER.verify(secret));
    }

    /** Capitals at random in a part which repeats: every part, of any length, pays for its capitals. */
    @ParameterizedTest
    @CsvSource({ "'', a", "'', rt", "-_-_.., df" })
    void testTheLongestTextInRandomCaseIsFast(final String start, final String part) {
        final byte[] secret = bytes(inRandomCase(start + part.repeat(EntropyVerifier.MAX_ANALYZED_SYMBOLS)));

        assertRatedWithinTwoSeconds(() -> VERIFIER.verify(secret));
        assertRatedWithinTwoSeconds(() -> VERIFIER.verifyMasterKeySource(secret));
    }

    // =========================================================================
    // Internal Helpers
    // =========================================================================

    private static Result verify(final String secret) {
        return VERIFIER.verifyMasterKeySource(bytes(secret));
    }

    // The CPU time of the thread, so a busy machine does not fail it.
    private static void assertRatedWithinTwoSeconds(final Runnable rating) {
        final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        final long before = threads.getCurrentThreadCpuTime();
        rating.run();
        final Duration spent = Duration.ofNanos(threads.getCurrentThreadCpuTime() - before);

        assertTrue(before >= 0, "The CPU time of the thread is not measured");
        assertTrue(spent.compareTo(Duration.ofSeconds(2)) < 0, "The estimate took " + spent);
    }

    private static void assertPassphraseRating(final byte[] secret, final double bits, final Set<Violation> violations) {
        final Result result = VERIFIER.verify(secret, 15, 64.0);

        assertTrue(result.binary());
        assertEquals(bits, result.estimatedBits(), 0.000001);
        assertEquals(violations, result.violations());
    }

    // The values start - step * (n - 1), ..., 255 for a step above 0, otherwise 255, 255 + step, ...
    private static byte[] progression(final int length, final int step) {
        final byte[] key = new byte[length];
        final int start = step > 0 ? 255 - step * (length - 1) : 255;
        for (int i = 0; i < length; i++) {
            key[i] = (byte) (start + step * i);
        }

        return key;
    }

    private static byte[] repeated(final int length, final byte[] block) {
        final byte[] key = new byte[length];
        for (int i = 0; i < length; i++) {
            key[i] = block[i % block.length];
        }

        return key;
    }

    // Random, and not valid UTF-8, so a key of repeated blocks is binary data.
    private static byte[] randomBlock(final int length) {
        final byte[] block = randomBytes(length, 11L);
        block[0] = (byte) 0xFF;

        return block;
    }

    // Values of the alphabet 0x80 ... 0x80 + values - 1, which are not valid UTF-8.
    private static byte[] fromAlphabet(final int length, final int values, final long seed) {
        final byte[] key = randomBytes(length, seed);
        for (int i = 0; i < length; i++) {
            key[i] = (byte) (0x80 + (key[i] & 0xFF) % values);
        }

        return key;
    }

    // 16 random bytes, except for the first ones, a run with the step 7 which starts at 0x80.
    private static byte[] withRun(final int run) {
        final byte[] key = randomBytes(16, 21L);
        for (int i = 0; i < run; i++) {
            key[i] = (byte) (0x80 + 7 * i);
        }

        return key;
    }

    // Exactly the given number of different values 0x80 ..., which are not valid UTF-8, in a random order
    // (without a run, a repeat or a stream which is a sequence); the bytes after the first ones are drawn
    // again from the values.
    @SuppressWarnings("findsecbugs:PREDICTABLE_RANDOM")
    private static byte[] withDistinct(final int length, final int values) {
        // Seeded on purpose: the test data must be the same in every run.
        final Random random = new Random(5L);
        final List<Integer> shuffled = IntStream.range(0, values).boxed().collect(java.util.stream.Collectors.toList());
        java.util.Collections.shuffle(shuffled, random);
        final byte[] key = new byte[length];
        for (int i = 0; i < length; i++) {
            final int place = i < values ? shuffled.get(i) : shuffled.get(random.nextInt(values));
            key[i] = (byte) (0x80 + place);
        }

        return key;
    }

    private static byte[] bytes(final String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    // Seeded on purpose: the test data must be the same in every run.
    @SuppressWarnings("findsecbugs:PREDICTABLE_RANDOM")
    private static byte[] randomBytes(final int length, final long seed) {
        final byte[] bytes = new byte[length];
        new Random(seed).nextBytes(bytes);

        return bytes;
    }

    // The first symbols which are analysed, each letter in upper or lower case at random.
    private static String inRandomCase(final String text) {
        final byte[] random = randomBytes(EntropyVerifier.MAX_ANALYZED_SYMBOLS, 11L);
        final StringBuilder builder = new StringBuilder(random.length);
        for (int i = 0; i < random.length; i++) {
            final char symbol = text.charAt(i);
            builder.append(random[i] < 0 ? Character.toUpperCase(symbol) : symbol);
        }

        return builder.toString();
    }

    private static String randomText(final int length, final long seed) {
        // Seeded on purpose: the test data must be the same in every run.
        @SuppressWarnings("findsecbugs:PREDICTABLE_RANDOM")
        final Random random = new Random(seed);
        final StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append(PRINTABLE.charAt(random.nextInt(PRINTABLE.length())));
        }

        return builder.toString();
    }
}
