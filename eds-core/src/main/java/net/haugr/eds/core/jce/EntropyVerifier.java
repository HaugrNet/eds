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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.haugr.eds.api.common.NameRule;
import net.haugr.eds.core.exceptions.CryptoException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Estimates the entropy of a secret and verifies that it meets the EDS
 * minimum. The same rules apply to all secrets, regardless of whether they
 * are user passwords, passphrases or the MasterKey source data, with one
 * exception: binary data given as the MasterKey source is rated as the bytes
 * of a machine, see {@link #verifyMasterKeySource(byte[], String...)}.</p>
 *
 * <p>The true entropy of a secret is a property of how it was generated,
 * and it cannot be calculated from the value itself. This class therefore
 * computes a <b>conservative estimate</b>: the number of bits an attacker
 * needs, if the attacker knows the common patterns people use. The estimate
 * follows the idea behind zxcvbn. The secret is split into the cheapest
 * combination of the following parts:</p>
 *
 * <ul>
 *   <li><b>Literals</b>, symbols without a recognised pattern. For text, each
 *       symbol costs log2 of the character pool (lower case, upper case,
 *       digits, symbols, non-ASCII). For binary data, the pool is the number
 *       of distinct byte values actually present, as binary data has no
 *       character classes (the exception is the MasterKey source, where a
 *       byte of binary data which is not UTF-8 costs 8 bits, see
 *       {@link #verifyMasterKeySource(byte[], String...)}).</li>
 *   <li><b>Repeats</b>, a part that also occurs earlier in the secret
 *       (e.g. {@code abcabc} or {@code aaaa}).</li>
 *   <li><b>Sequences</b>, symbols with a constant step of up to 2
 *       (e.g. {@code 12345}, {@code fedcba}, {@code 13579}). In a binary
 *       MasterKey source which is not UTF-8, a run of at least 5 bytes with a
 *       constant step of any size, and a source of 16 bytes or more sorted as a
 *       whole (every byte at least the one before, or every one at most),
 *       rated at the number of sorted keys of its length.</li>
 *   <li><b>Keyboard patterns</b>, runs along a row of a US, German or French
 *       keyboard (e.g. {@code qwertz}, {@code asdfgh}), forwards or
 *       backwards. Text only.</li>
 *   <li><b>Keyboard walks</b>, from key to touching key on such a keyboard,
 *       repeating a pattern of up to three steps: columns ({@code 1qaz}),
 *       zig-zags ({@code 1q2w3e4r}, {@code zaq12wsx}) and any other walk,
 *       which pays for each step; and a part which repeats an earlier one a
 *       key to the side ({@code wsx} after {@code qaz}, so {@code qazwsxedc}).
 *       Text only.</li>
 *   <li><b>Dictionary words</b>, entries from the blocklist or the context
 *       (e.g. account name), case-insensitive, with common leetspeak
 *       substitutions ({@code p@ssw0rd}), forwards or backwards. Text
 *       only.</li>
 * </ul>
 *
 * <p>A secret is accepted when all of the following hold, with the bars of
 * the MasterKey source (the passphrases of accounts use the bars of the
 * stone, which are lower, see {@link #verify(byte[], int, double, String...)}).
 * The rules follow
 * NIST SP 800-63B (length over composition, blocklist checks, no character
 * class requirements):</p>
 *
 * <ol>
 *   <li>It contains at least {@value #MINIMUM_LENGTH} symbols (Unicode code
 *       points for text, bytes for binary data); a secret which is one part
 *       said again counts as long as that part.</li>
 *   <li>It is not, as a whole, a blocklisted value or a context term.</li>
 *   <li>Its estimated entropy is at least {@value #MINIMUM_ENTROPY_BITS}
 *       bits.</li>
 * </ol>
 *
 * <p>The input is treated as text if it is valid UTF-8 without control
 * characters. Otherwise it is treated as binary. Of a text, only the visible
 * symbols count, for the length as for the estimate: the invisible ones
 * (format characters, variation selectors and other default-ignorable code
 * points, blank symbols) and the non-spacing and enclosing marks are left
 * out, so {@code password} with a combining grapheme joiner after each
 * letter is {@code password}. Only the first
 * {@value #MAX_ANALYZED_SYMBOLS} symbols are analysed, which keeps the cost
 * bounded. For longer secrets the estimate covers that prefix only, so a
 * secret is never rated higher than its prefix warrants.</p>
 *
 * <p><b>Limitations.</b> A passed check doesn't prove that the secret is
 * random. It only rejects secrets that are demonstrably weak. A passphrase of
 * common words not on the blocklist is rated by its characters, so it is
 * rated higher than a word-based attacker would need. No word list is
 * bundled, as any list is bound to a locale, and EDS must run anywhere
 * without one. This is also why passwords are still stretched with PBKDF2
 * rather than derived with HKDF alone. The bundled blocklist
 * is small and should be replaced with a larger list for production use.
 * Unicode normalisation (NFKC) is not applied here, as the normalisation must
 * match the one used when the credential is processed.</p>
 *
 * <p>Instances are immutable and thread-safe. Internal copies of the secret
 * are cleared after use; the given byte array is not modified.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class EntropyVerifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(EntropyVerifier.class);

    /** Minimum number of symbols, following NIST SP 800-63B. */
    public static final int MINIMUM_LENGTH = 15;
    /** Minimum estimated entropy, matching the 128-bit security level. */
    public static final double MINIMUM_ENTROPY_BITS = 128.0;
    /** Upper bound on the number of analysed symbols, to bound the cost. */
    public static final int MAX_ANALYZED_SYMBOLS = 512;

    private static final String BLOCKLIST_RESOURCE = "entropy-blocklist.txt";
    private static final int MIN_PATTERN_LENGTH = 3;
    private static final int MIN_KEYBOARD_LENGTH = 4;
    private static final int MIN_WORD_LENGTH = 4;
    private static final int MAX_SEQUENCE_STEP = 2;
    // Steps -2 .. +2, i.e. five choices for the attacker.
    private static final double SEQUENCE_STEP_BITS = log2(2.0 * MAX_SEQUENCE_STEP + 1);
    // A machine made binary secret: a run of this many bytes with the same step, of any size.
    private static final int MIN_MACHINE_SEQUENCE_LENGTH = 5;
    private static final int MIN_SORTED_LENGTH = 16;
    private static final int BYTE_VALUES = 256;
    private static final int MAX_BYTE_STEP = 255;
    private static final double BYTE_STEP_BITS = log2(2.0 * MAX_BYTE_STEP + 1);
    // Fewer different bytes than this share of the number which random bytes have is a small alphabet.
    private static final double MIN_ALPHABET_SHARE = 0.7;
    private static final double BYTE_BITS = 8.0;
    private static final SequenceRule TEXT_SEQUENCES = new SequenceRule(MIN_PATTERN_LENGTH, MAX_SEQUENCE_STEP, SEQUENCE_STEP_BITS);
    private static final SequenceRule MACHINE_SEQUENCES = new SequenceRule(MIN_MACHINE_SEQUENCE_LENGTH, MAX_BYTE_STEP, BYTE_STEP_BITS);
    private static final double REVERSED_BITS = 1.0;
    private static final double LEET_BITS = 1.0;

    private static final int POOL_LOWER = 26;
    private static final int POOL_UPPER = 26;
    private static final int POOL_DIGITS = 10;
    private static final int POOL_SYMBOLS = 33;
    // Rough size of the additional letters in a typical European alphabet.
    // Kept low on purpose, as overestimating is the dangerous direction.
    private static final int POOL_NON_ASCII = 32;

    private static final String[] KEYBOARD_ROWS = {
            "1234567890",
            // US / UK
            "qwertyuiop", "asdfghjkl", "zxcvbnm",
            // German
            "qwertzuiop", "yxcvbnm",
            // French
            "azertyuiop", "qsdfghjklm", "wxcvbn"
    };
    private static final int[][] KEYBOARD_PATTERNS = buildKeyboardPatterns();
    private static final double KEYBOARD_BITS = log2(countKeyboardSymbols());

    // The keyboards for walks from key to key, row by row, each row shifted
    // half a key to the right of the one above (as zxcvbn models them): a
    // key touches the two keys of its row beside it, the key above it and the
    // one above to the right, the key below it and the one below to the left.
    private static final String[][] KEYBOARDS = {
            { "1234567890-=", "qwertyuiop[]", "asdfghjkl;'", "zxcvbnm,./" },
            { "1234567890ß", "qwertzuiopü+", "asdfghjklöä#", "yxcvbnm,.-" },
            { "1234567890", "azertyuiop", "qsdfghjklmù", "wxcvbn,;:!" }
    };
    // The shifted keys of a US keyboard, and the keys they are on.
    private static final String SHIFTED = "!@#$%^&*()_+{}|:\"<>?";
    private static final String UNSHIFTED = "1234567890-=[]\\;',./";
    private static final int DIRECTIONS = 6;
    // A walk repeats a pattern of at most this many steps (1q2w3e... repeats two).
    private static final int MAX_WALK_PERIOD = 3;
    private static final int MIN_WALK_LENGTH = 4;
    private static final double WALK_KEY_BITS = log2(countKeys());
    private static final double WALK_STEP_BITS = log2(DIRECTIONS);
    // A row has fewer keys than this, so a place is the row times it plus the column.
    private static final int ROW_WIDTH = 16;
    // The keyboard and the side of a shifted repeat.
    private static final double SHIFT_BITS = log2(2.0 * KEYBOARDS.length);

    private static final Map<Integer, Integer> LEET = Map.ofEntries(
            Map.entry((int) '4', (int) 'a'),
            Map.entry((int) '@', (int) 'a'),
            Map.entry((int) '8', (int) 'b'),
            Map.entry((int) '(', (int) 'c'),
            Map.entry((int) '3', (int) 'e'),
            Map.entry((int) '6', (int) 'g'),
            Map.entry((int) '1', (int) 'i'),
            Map.entry((int) '!', (int) 'i'),
            Map.entry((int) '0', (int) 'o'),
            Map.entry((int) '5', (int) 's'),
            Map.entry((int) '$', (int) 's'),
            Map.entry((int) '7', (int) 't'),
            Map.entry((int) '+', (int) 't'),
            Map.entry((int) '2', (int) 'z'));

    private final Trie words;
    private final Trie reversedWords;
    private final int wordCount;

    /**
     * Reasons why a secret is rejected.
     */
    public enum Violation {

        /** The secret is null or empty. */
        EMPTY,

        /** The secret has fewer than {@value #MINIMUM_LENGTH} symbols. */
        TOO_SHORT,

        /** The secret, as a whole, is a blocklisted value or a context term. */
        BLOCKLISTED,

        /** The estimated entropy is below {@value #MINIMUM_ENTROPY_BITS} bits. */
        INSUFFICIENT_ENTROPY
    }

    /**
     * Result of a verification.
     *
     * @param estimatedBits Conservative estimate of the entropy, in bits
     * @param binary        True if the secret was analysed as binary data
     * @param violations    The rules the secret violates, empty if accepted
     */
    public record Result(double estimatedBits, boolean binary, Set<Violation> violations) {

        /**
         * Canonical constructor, making the violations immutable.
         *
         * @param estimatedBits Conservative estimate of the entropy, in bits
         * @param binary        True if the secret was analysed as binary data
         * @param violations    The rules the secret violates
         */
        public Result {
            violations = Set.copyOf(violations);
        }

        /**
         * Returns true if the secret meets all requirements.
         *
         * @return True if accepted, otherwise false
         */
        public boolean isAcceptable() {
            return violations.isEmpty();
        }
    }

    /**
     * Creates a verifier using the blocklist bundled with EDS.
     *
     * @throws CryptoException if the bundled blocklist cannot be read
     */
    public EntropyVerifier() {
        this(loadBundledBlocklist());
    }

    /**
     * Creates a verifier with the given blocklist, replacing the bundled
     * one. Entries are compared case-insensitively and with leetspeak
     * substitutions; entries shorter than four symbols are ignored, as they
     * are covered by the literal costs.
     *
     * @param blocklist Blocked words and passwords
     */
    public EntropyVerifier(final Collection<String> blocklist) {
        final Trie forward = new Trie();
        final Trie backward = new Trie();
        int count = 0;

        for (final String entry : blocklist) {
            if (entry != null) {
                final int[] normalized = normalize(entry.trim().codePoints().toArray());
                if (normalized.length >= MIN_WORD_LENGTH && forward.add(normalized)) {
                    backward.add(reverse(normalized));
                    count++;
                }
            }
        }

        this.words = forward;
        this.reversedWords = backward;
        this.wordCount = count;
    }

    /**
     * Verifies the given secret as a MasterKey source, with the bars
     * {@link #MINIMUM_LENGTH} and {@link #MINIMUM_ENTROPY_BITS}. A source
     * which is binary data and not valid UTF-8 is taken for the bytes which a
     * machine made, as a source must be: a byte costs 8 bits (a sample of a
     * few bytes shows too few different values for them to be the measure,
     * so a random key of 16 bytes reaches the bar of 128 bits), unless the
     * sample shows clearly fewer different values than random bytes of its
     * length have, when a byte costs what the values seen cost; a run of at least 5 bytes with a constant step
     * of any size is a pattern; and so is a source of 16 bytes or more which is sorted as a whole. A text with a control character (such as a
     * final line feed) is binary data too, but it is valid UTF-8, so it is
     * rated as the passphrases of accounts are, see
     * {@link #verify(byte[], int, double, String...)}. Whether a 16 byte
     * source holds 128 bits depends on how it was made: no estimate tells
     * a random one from a chosen one.
     *
     * @param secret  The secret to verify, as UTF-8 text or binary data
     * @param context Terms an attacker can guess from the context, such as
     *                the account name, which are treated as dictionary words
     * @return The verification result
     */
    public Result verifyMasterKeySource(final byte[] secret, final String... context) {
        return rate(secret, MINIMUM_LENGTH, MINIMUM_ENTROPY_BITS, true, context);
    }

    /**
     * Verifies the given secret with the bars {@link #MINIMUM_LENGTH} and
     * {@link #MINIMUM_ENTROPY_BITS}, rated as a passphrase is rated, see
     * {@link #verify(byte[], int, double, String...)}: it never applies the
     * rule for the bytes of a machine, which only
     * {@link #verifyMasterKeySource(byte[], String...)} does.
     *
     * @param secret  The secret to verify, as UTF-8 text or binary data
     * @param context Terms an attacker can guess from the context, such as
     *                the account name, which are treated as dictionary words
     * @return The verification result
     */
    public Result verify(final byte[] secret, final String... context) {
        return verify(secret, MINIMUM_LENGTH, MINIMUM_ENTROPY_BITS, context);
    }

    /**
     * Verifies the given secret against the given bars, instead of the
     * {@link #MINIMUM_LENGTH} and {@link #MINIMUM_ENTROPY_BITS} of the
     * MasterKey source: a stone sets its own for the passphrases of accounts.
     * The estimate of text is the same as for the MasterKey source. Binary
     * data is always rated by the values seen, whatever it is, as a
     * passphrase is typed by a person: it also holds a text with a control
     * character, for which the dictionary, blocklist and keyboard checks do
     * not run, and a key which the MasterKey source accepts can be rated
     * lower here.
     *
     * @param secret    The secret to verify, as UTF-8 text or binary data
     * @param minLength Fewest symbols the secret must have
     * @param minBits   Lowest estimated entropy, in bits
     * @param context   Terms an attacker can guess from the context
     * @return The verification result
     */
    public Result verify(final byte[] secret, final int minLength, final double minBits, final String... context) {
        return rate(secret, minLength, minBits, false, context);
    }

    private Result rate(final byte[] secret, final int minLength, final double minBits, final boolean source, final String... context) {
        if (secret == null || secret.length == 0) {
            return new Result(0.0, false, EnumSet.of(Violation.EMPTY));
        }

        final int[] text = decodeText(secret);
        final boolean binary = text == null;
        final int[] symbols = binary ? toUnsigned(secret) : text;
        // Only data which is no UTF-8 at all is taken for the bytes of a machine: text with a control character was written.
        final boolean machine = source && binary && !isUtf8(secret);

        try {
            return analyse(symbols, binary, machine, buildContext(context), minLength, minBits);
        } finally {
            Arrays.fill(symbols, 0);
        }
    }

    // =========================================================================
    // Internal Logic
    // =========================================================================

    private Result analyse(final int[] all, final boolean binary, final boolean machine, final Trie context, final int minLength, final double minBits) {
        final int length = Math.min(all.length, MAX_ANALYZED_SYMBOLS);
        final int[] original = Arrays.copyOf(all, length);
        final int[] lowered = binary ? original : lowerCase(original);
        final int[] normalized = binary ? original : normalize(original);
        final int[][] places = binary ? new int[0][] : places(lowered);

        try {
            final double literalBits = literalBits(original, binary, machine);
            final SequenceRule sequences = machine ? MACHINE_SEQUENCES : TEXT_SEQUENCES;
            final double dictionaryBits = log2(Math.max(2, wordCount + context.size()));
            final double[] cost = new double[length + 1];
            Arrays.fill(cost, Double.POSITIVE_INFINITY);
            cost[0] = 0.0;

            // Every pattern leads from a position to a later one, so when
            // position i is reached, cost[i] is final (shortest path in a DAG).
            for (int i = 0; i < length; i++) {
                relax(cost, i, 1, literalBits);
                addRepeats(cost, original, i);
                addSequences(cost, original, i, literalBits + sequences.stepBits(), sequences.minLength(), sequences.maxStep());
                if (!binary) {
                    addKeyboardPatterns(cost, lowered, i);
                    addKeyboardWalks(cost, places, i);
                    addShiftedRepeats(cost, places, i);
                    addWords(cost, original, lowered, normalized, i, words, dictionaryBits);
                    addWords(cost, original, lowered, normalized, i, reversedWords, dictionaryBits + REVERSED_BITS);
                    addWords(cost, original, lowered, normalized, i, context, dictionaryBits);
                }
            }

            final Set<Violation> violations = EnumSet.noneOf(Violation.class);
            if (lengthOf(all) < minLength) {
                violations.add(Violation.TOO_SHORT);
            }
            if (!binary && all.length == length && (words.contains(normalized) || context.contains(normalized))) {
                violations.add(Violation.BLOCKLISTED);
            }
            final double bits = Math.min(cost[length], machine ? sortedBits(original) : Double.POSITIVE_INFINITY);
            if (bits < minBits) {
                violations.add(Violation.INSUFFICIENT_ENTROPY);
            }

            return new Result(bits, binary, violations);
        } finally {
            Arrays.fill(original, 0);
            Arrays.fill(lowered, 0);
            Arrays.fill(normalized, 0);
            for (final int[] keys : places) {
                Arrays.fill(keys, 0);
            }
        }
    }

    /**
     * A source of the bytes of a machine which is sorted as a whole (every
     * byte at least the one before, or every one at most) is a pattern: a
     * random key is that with a chance of 2 * C(n + 255, n) / 256^n (1.5e-13 at 16
     * bytes, 1.7e-18 at 20, 6.9e-28 at 27), a key somebody sorted is not random. It is rated at the number of sorted
     * keys of its length, the bits of 2 * C(n + 255, n): 85 at 16 bytes and
     * 126 at 27, so one of 16 to 27 bytes is refused, and from 28 bytes on it
     * is as many bits as that, which the bar of 128 bits accepts, also if its bytes come from a smaller alphabet
     * than all 256 values: the rule rates the sorting, not the alphabet (the small-alphabet rule catches only the sources which have
     * few distinct values).
     *
     * @return The bits of a sorted source, or infinity if it is shorter than
     *         {@value #MIN_SORTED_LENGTH} bytes or not sorted
     */
    private static double sortedBits(final int[] symbols) {
        if (symbols.length < MIN_SORTED_LENGTH) {
            return Double.POSITIVE_INFINITY;
        }
        boolean up = true;
        boolean down = true;
        for (int i = 1; i < symbols.length; i++) {
            up &= symbols[i] >= symbols[i - 1];
            down &= symbols[i] <= symbols[i - 1];
        }
        if (!up && !down) {
            return Double.POSITIVE_INFINITY;
        }
        double bits = 1.0;
        for (int k = 1; k <= symbols.length; k++) {
            bits += log2((double) (BYTE_VALUES - 1 + k) / k);
        }

        return bits;
    }

    // What a sequence is: its fewest symbols, its largest step, and what the choice of the step costs.
    private record SequenceRule(int minLength, int maxStep, double stepBits) {
    }

    private static void relax(final double[] cost, final int from, final int length, final double bits) {
        final int to = from + length;
        if (cost[from] + bits < cost[to]) {
            cost[to] = cost[from] + bits;
        }
    }

    /**
     * A part repeating an earlier part costs the position of the earlier
     * occurrence plus the length, as in Lempel-Ziv compression.
     */
    private static void addRepeats(final double[] cost, final int[] symbols, final int i) {
        int longest = 0;
        for (int j = 0; j < i; j++) {
            int matched = 0;
            while (i + matched < symbols.length && symbols[j + matched] == symbols[i + matched]) {
                matched++;
            }
            longest = Math.max(longest, matched);
        }

        for (int len = MIN_PATTERN_LENGTH; len <= longest; len++) {
            relax(cost, i, len, 1.0 + log2(i) + log2(len));
        }
    }

    /**
     * A sequence costs its first symbol, the step (the bits given include both) and the length.
     */
    private static void addSequences(final double[] cost, final int[] symbols, final int i, final double startAndStepBits,
                                     final int minLength, final int maxStep) {
        if (i + 1 < symbols.length) {
            final int step = symbols[i + 1] - symbols[i];
            if (Math.abs(step) <= maxStep) {
                int len = 2;
                while (i + len < symbols.length && symbols[i + len] - symbols[i + len - 1] == step) {
                    len++;
                }
                for (int l = minLength; l <= len; l++) {
                    relax(cost, i, l, startAndStepBits + log2(l));
                }
            }
        }
    }

    /**
     * A keyboard pattern costs the choice of the starting key and direction,
     * plus the length.
     */
    private static void addKeyboardPatterns(final double[] cost, final int[] lowered, final int i) {
        for (final int[] row : KEYBOARD_PATTERNS) {
            for (int p = 0; p < row.length; p++) {
                int len = 0;
                while (p + len < row.length && i + len < lowered.length && row[p + len] == lowered[i + len]) {
                    len++;
                }
                for (int l = MIN_KEYBOARD_LENGTH; l <= len; l++) {
                    relax(cost, i, l, KEYBOARD_BITS + log2(l));
                }
            }
        }
    }

    /**
     * A walk from key to touching key costs the choice of the first key, the
     * steps of the pattern it repeats (each one of six directions; a straight
     * line repeats one step, a zig-zag such as {@code 1q2w3e} two), and the
     * length. A walk which repeats no pattern pays for each step.
     */
    private static void addKeyboardWalks(final double[] cost, final int[][] places, final int i) {
        for (final int[] keys : places) {
            final int[] directions = walkDirections(keys, i);
            for (int period = 1; period <= MAX_WALK_PERIOD; period++) {
                int steps = 0;
                while ((steps < directions.length) && ((steps < period) || (directions[steps] == directions[steps - period]))) {
                    steps++;
                }
                for (int length = MIN_WALK_LENGTH; length <= steps + 1; length++) {
                    relax(cost, i, length, WALK_KEY_BITS + (period * WALK_STEP_BITS) + log2(length));
                }
            }
            Arrays.fill(directions, 0);
        }
    }

    /**
     * A part which repeats an earlier part one key to the right or to the
     * left on a keyboard ({@code wsx} after {@code qaz}, {@code 2w} after
     * {@code 1q}) costs as a repeat, and the choice of keyboard and side.
     */
    private static void addShiftedRepeats(final double[] cost, final int[][] places, final int i) {
        int longest = 0;
        for (final int[] keys : places) {
            for (int j = 0; j < i; j++) {
                longest = Math.max(longest, Math.max(shiftedLength(keys, j, i, 1), shiftedLength(keys, j, i, -1)));
            }
        }
        for (int len = MIN_PATTERN_LENGTH; len <= longest; len++) {
            relax(cost, i, len, 1.0 + SHIFT_BITS + log2(i) + log2(len));
        }
    }

    private static int shiftedLength(final int[] keys, final int j, final int i, final int shift) {
        int matched = 0;
        while ((i + matched < keys.length) && (keys[j + matched] >= 0) && (keys[i + matched] == keys[j + matched] + shift)) {
            matched++;
        }

        return matched;
    }

    /** The directions of the steps from the key at i on, as long as each goes to a touching key. */
    private static int[] walkDirections(final int[] keys, final int i) {
        final int[] directions = new int[Math.max(0, keys.length - i - 1)];
        int steps = 0;
        while ((steps < directions.length) && (direction(keys[i + steps], keys[i + steps + 1]) >= 0)) {
            directions[steps] = direction(keys[i + steps], keys[i + steps + 1]);
            steps++;
        }

        return Arrays.copyOf(directions, steps);
    }

    /** The direction from one key to a touching one, 0 to 5, or -1 if they don't touch (or aren't keys). */
    private static int direction(final int from, final int to) {
        int direction = -1;
        if ((from >= 0) && (to >= 0)) {
            final int rows = (to / ROW_WIDTH) - (from / ROW_WIDTH);
            final int columns = (to % ROW_WIDTH) - (from % ROW_WIDTH);
            if ((rows == 0) && (Math.abs(columns) == 1)) {
                direction = (columns > 0) ? 0 : 1;
            } else if ((rows == -1) && ((columns == 0) || (columns == 1))) {
                direction = 2 + columns;
            } else if ((rows == 1) && ((columns == -1) || (columns == 0))) {
                direction = 5 + columns;
            }
        }

        return direction;
    }

    /**
     * Where each symbol is on each keyboard: its row times {@link #ROW_WIDTH}
     * plus its column, a shifted symbol on the key it is on; -1 where the
     * keyboard has no such key.
     */
    private static int[][] places(final int[] lowered) {
        final int[][] places = new int[KEYBOARDS.length][lowered.length];
        for (int k = 0; k < KEYBOARDS.length; k++) {
            for (int s = 0; s < lowered.length; s++) {
                places[k][s] = place(KEYBOARDS[k], lowered[s]);
            }
        }

        return places;
    }

    private static int place(final String[] keyboard, final int symbol) {
        final int shifted = SHIFTED.indexOf(symbol);
        final int key = (shifted >= 0) ? UNSHIFTED.charAt(shifted) : symbol;
        int place = -1;
        for (int row = 0; (row < keyboard.length) && (place < 0); row++) {
            final int column = keyboard[row].indexOf(key);
            if (column >= 0) {
                place = (row * ROW_WIDTH) + column;
            }
        }

        return place;
    }

    /**
     * The length the floor counts: the number of symbols, but of a secret
     * which is one part said again (at least twice, the last time maybe cut
     * short, such as {@code Tr0ub4dor&3Tr0ub4dor&3}), only that part.
     */
    private static int lengthOf(final int[] symbols) {
        final int length = symbols.length;
        if (length == 0) {
            return 0;
        }
        // The longest proper prefix which is also a suffix, at every place (Knuth-Morris-Pratt).
        final int[] border = new int[length];
        for (int k = 1; k < length; k++) {
            int b = border[k - 1];
            while ((b > 0) && (symbols[k] != symbols[b])) {
                b = border[b - 1];
            }
            border[k] = (symbols[k] == symbols[b]) ? (b + 1) : b;
        }
        final int period = length - border[length - 1];

        return (length >= 2 * period) ? period : length;
    }

    /**
     * A dictionary word costs the choice of word (with the direction, when
     * it is read backwards: the word bits), plus its capitalisation and the
     * use of leetspeak.
     */
    private static void addWords(final double[] cost, final int[] original, final int[] lowered, final int[] normalized,
                                 final int i, final Trie trie, final double wordBits) {
        Trie.Node node = trie.root;
        for (int k = i; k < normalized.length && node != null; k++) {
            node = node.children.get(normalized[k]);
            if (node != null && node.terminal) {
                final int len = k - i + 1;
                final double bits = wordBits
                        + caseBits(original, i, len)
                        + leetBits(lowered, normalized, i, len);
                relax(cost, i, len, bits);
            }
        }
    }

    private static double caseBits(final int[] original, final int from, final int length) {
        int upper = 0;
        for (int k = from; k < from + length; k++) {
            if (Character.isUpperCase(original[k])) {
                upper++;
            }
        }

        final double bits;
        if (upper == 0) {
            bits = 0.0;
        } else if (upper == length || (upper == 1 && Character.isUpperCase(original[from]))) {
            bits = 1.0;
        } else {
            // The number of ways to place the upper (or lower) case letters.
            final int smaller = Math.min(upper, length - upper);
            double variants = 0.0;
            for (int k = 1; k <= smaller; k++) {
                variants += binomial(length, k);
            }
            bits = log2(variants);
        }

        return bits;
    }

    private static double leetBits(final int[] lowered, final int[] normalized, final int from, final int length) {
        for (int k = from; k < from + length; k++) {
            if (lowered[k] != normalized[k]) {
                return LEET_BITS;
            }
        }

        return 0.0;
    }

    private static int textPool(final int[] symbols) {
        boolean lower = false;
        boolean upper = false;
        boolean digit = false;
        boolean symbol = false;
        boolean nonAscii = false;

        for (final int cp : symbols) {
            if (cp >= 'a' && cp <= 'z') {
                lower = true;
            } else if (cp >= 'A' && cp <= 'Z') {
                upper = true;
            } else if (cp >= '0' && cp <= '9') {
                digit = true;
            } else if (cp < 0x80) {
                symbol = true;
            } else {
                nonAscii = true;
            }
        }

        return (lower ? POOL_LOWER : 0)
                + (upper ? POOL_UPPER : 0)
                + (digit ? POOL_DIGITS : 0)
                + (symbol ? POOL_SYMBOLS : 0)
                + (nonAscii ? POOL_NON_ASCII : 0);
    }

    /**
     * What a symbol costs when nothing else is known of it. Text is rated by the character pool, and
     * binary data by the number of different byte values in it. The exception is binary data which a
     * machine made: its bytes are not drawn from the values seen (a sample of n bytes shows at most n
     * of them, so that rate is low for every short random key), so a byte is worth 8 bits, unless
     * the values seen are clearly fewer than those of random bytes of that length have.
     */
    private static double literalBits(final int[] symbols, final boolean binary, final boolean machine) {
        if (!binary) {
            return log2(textPool(symbols));
        }

        final int distinct = countDistinct(symbols);
        final double randomDistinct = 256.0 * (1.0 - Math.pow(255.0 / 256.0, symbols.length));
        if (machine && distinct >= MIN_ALPHABET_SHARE * randomDistinct) {
            return BYTE_BITS;
        }

        return log2(Math.max(2, distinct));
    }

    private static int countDistinct(final int[] symbols) {
        final boolean[] seen = new boolean[256];
        int distinct = 0;
        for (final int b : symbols) {
            if (!seen[b]) {
                seen[b] = true;
                distinct++;
            }
        }

        return distinct;
    }

    private static boolean isUtf8(final byte[] secret) {
        CharBuffer chars = null;
        try {
            chars = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(secret));
            return true;
        } catch (CharacterCodingException e) {
            // No UTF-8; the message holds no part of the secret.
            LOGGER.trace("The secret is no UTF-8.", e);
            return false;
        } finally {
            if (chars != null && chars.hasArray()) {
                Arrays.fill(chars.array(), '\0');
            }
        }
    }

    /**
     * Decodes the secret as strict UTF-8. Returns null if the secret is not
     * valid UTF-8 or contains control characters, i.e. if it is binary.
     */
    // Null tells that the secret is binary, not text; an empty array would
    // be the text of an empty secret.
    @SuppressWarnings("java:S1168")
    private static int[] decodeText(final byte[] secret) {
        final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);

        CharBuffer chars = null;
        try {
            chars = decoder.decode(ByteBuffer.wrap(secret));
            final int[] codePoints = chars.codePoints().toArray();
            for (final int cp : codePoints) {
                if (Character.isISOControl(cp)) {
                    Arrays.fill(codePoints, 0);
                    return null;
                }
            }

            return visible(codePoints);
        } catch (CharacterCodingException e) {
            // No UTF-8, so the secret is binary; the message holds no part of it.
            LOGGER.trace("The secret is checked as binary, as it is no UTF-8.", e);
            return null;
        } finally {
            if (chars != null && chars.hasArray()) {
                Arrays.fill(chars.array(), '\0');
            }
        }
    }

    /**
     * The symbols of a text which count: without the invisible ones (format
     * characters, variation selectors and the other default-ignorable code
     * points, blank symbols, see {@link NameRule#isInvisible(int)}) and
     * without the non-spacing and enclosing marks, which add a little to the
     * look of a letter and next to nothing for whoever guesses (a precomposed
     * letter counts as one symbol, as before). The given array is cleared.
     */
    private static int[] visible(final int[] codePoints) {
        final int[] kept = new int[codePoints.length];
        int count = 0;
        for (final int cp : codePoints) {
            final int type = Character.getType(cp);
            if (!NameRule.isInvisible(cp) && (type != Character.NON_SPACING_MARK) && (type != Character.ENCLOSING_MARK)) {
                kept[count] = cp;
                count++;
            }
        }
        final int[] result = Arrays.copyOf(kept, count);
        Arrays.fill(kept, 0);
        Arrays.fill(codePoints, 0);

        return result;
    }

    private static int[] toUnsigned(final byte[] bytes) {
        final int[] symbols = new int[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            symbols[i] = bytes[i] & 0xFF;
        }

        return symbols;
    }

    private static int[] lowerCase(final int[] codePoints) {
        final int[] result = new int[codePoints.length];
        for (int i = 0; i < codePoints.length; i++) {
            result[i] = Character.toLowerCase(codePoints[i]);
        }

        return result;
    }

    private static int[] normalize(final int[] codePoints) {
        final int[] result = lowerCase(codePoints);
        for (int i = 0; i < result.length; i++) {
            result[i] = LEET.getOrDefault(result[i], result[i]);
        }

        return result;
    }

    private static int[] reverse(final int[] codePoints) {
        final int[] result = new int[codePoints.length];
        for (int i = 0; i < codePoints.length; i++) {
            result[i] = codePoints[codePoints.length - 1 - i];
        }

        return result;
    }

    private static Trie buildContext(final String... context) {
        final Trie trie = new Trie();
        if (context != null) {
            for (final String term : context) {
                if (term != null) {
                    final int[] normalized = normalize(term.trim().codePoints().toArray());
                    if (normalized.length >= MIN_PATTERN_LENGTH) {
                        trie.add(normalized);
                    }
                }
            }
        }

        return trie;
    }

    private static List<String> loadBundledBlocklist() {
        try (InputStream stream = EntropyVerifier.class.getResourceAsStream(BLOCKLIST_RESOURCE)) {
            if (stream == null) {
                throw new CryptoException("The bundled entropy blocklist is missing.");
            }

            final List<String> entries = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line = reader.readLine();
                while (line != null) {
                    final String trimmed = line.trim();
                    if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                        entries.add(trimmed);
                    }
                    line = reader.readLine();
                }
            }

            return entries;
        } catch (IOException e) {
            throw new CryptoException("The bundled entropy blocklist cannot be read.", e);
        }
    }

    private static int[][] buildKeyboardPatterns() {
        final int[][] patterns = new int[KEYBOARD_ROWS.length * 2][];
        for (int i = 0; i < KEYBOARD_ROWS.length; i++) {
            final int[] row = KEYBOARD_ROWS[i].codePoints().toArray();
            patterns[2 * i] = row;
            patterns[2 * i + 1] = reverse(row);
        }

        return patterns;
    }

    private static int countKeyboardSymbols() {
        int count = 0;
        for (final int[] pattern : KEYBOARD_PATTERNS) {
            count += pattern.length;
        }

        return count;
    }

    private static int countKeys() {
        int count = 0;
        for (final String[] keyboard : KEYBOARDS) {
            for (final String row : keyboard) {
                count += row.length();
            }
        }

        return count;
    }

    private static double binomial(final int n, final int k) {
        double result = 1.0;
        for (int i = 1; i <= k; i++) {
            result = result * (n - k + i) / i;
        }

        return result;
    }

    private static double log2(final double value) {
        return Math.log(value) / Math.log(2.0);
    }

    /**
     * Minimal prefix tree over Unicode code points, used for the dictionary
     * lookups, so no String copies of the secret are created.
     */
    private static final class Trie {

        private static final class Node {
            private final Map<Integer, Node> children = new HashMap<>();
            private boolean terminal = false;
        }

        private final Node root = new Node();
        private int size = 0;

        private boolean add(final int[] word) {
            Node node = root;
            for (final int cp : word) {
                node = node.children.computeIfAbsent(cp, _ -> new Node());
            }

            final boolean added = !node.terminal;
            node.terminal = true;
            if (added) {
                size++;
            }

            return added;
        }

        private boolean contains(final int[] word) {
            Node node = root;
            for (int i = 0; i < word.length && node != null; i++) {
                node = node.children.get(word[i]);
            }

            return node != null && node.terminal;
        }

        private int size() {
            return size;
        }
    }
}
