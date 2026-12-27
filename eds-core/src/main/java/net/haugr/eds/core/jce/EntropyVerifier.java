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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.haugr.eds.core.exceptions.CryptoException;

/**
 * <p>Estimates the entropy of a secret and verifies that it meets the EDS
 * minimum. The same rules apply to all secrets, regardless of whether they
 * are user passwords, passphrases or the MasterKey source data, with one
 * exception: binary data given as the MasterKey source is rated as the bytes
 * of a machine, see {@link #verifyMasterKeySource(byte[], String...)}. Tolk
 * carries a port (eds-cli/internal/strength) which rates every passphrase the
 * same; a table of test vectors ({@code entropy-vectors.txt}) which the tests
 * of both check keeps them so.</p>
 *
 * <p>The true entropy of a secret is a property of how it was generated,
 * and it cannot be calculated from the value itself. This class therefore
 * computes a <b>conservative estimate</b>: the number of bits an attacker
 * needs, if the attacker knows the common patterns people use. It is a
 * deterministic function of the bytes of the secret, which uses no Unicode
 * table of its runtime, only the fixed data of {@link FixedUnicode}.</p>
 *
 * <p><b>The symbols.</b> The input is text if it is valid UTF-8, otherwise
 * binary, whose symbols are its bytes. The symbols of a text are its code
 * points but those which count for nothing ({@link FixedUnicode#isIgnored(int)}:
 * control characters (so a tab or a newline at the end changes nothing), format
 * characters, variation selectors and the other default-ignorable code
 * points, non-spacing and enclosing marks, blank symbols, unassigned and
 * private-use code points). Each symbol has a <em>plain form</em>
 * ({@link FixedUnicode#fold(int)}: without compatibility form, accent and
 * case, a Cyrillic, Greek or Armenian look-alike made Latin), so
 * {@code ＰÄßwörd} and {@code раsswоrd} (Cyrillic {@code а}, {@code о})
 * are rated as {@code password} with some variation. Only the first
 * {@value #MAX_ANALYZED_SYMBOLS} symbols are analysed, which keeps the cost
 * bounded; a longer secret is never rated higher than its prefix.</p>
 *
 * <p><b>The estimate</b> is the cheapest way to write the symbols as parts
 * (a shortest path, as zxcvbn does), each part priced by what an attacker
 * must choose:</p>
 * <ul>
 *   <li><b>Literals</b>, one symbol: log2 of the pool of its kind. For text
 *       the pool is the sum of the classes present (lower case 26, upper
 *       case 26, digits 10, other ASCII 33, other non-ASCII 32); a letter of
 *       a script with a large alphabet ({@link FixedUnicode#isDense(int)}:
 *       ideographs, Hangul and Yi syllables) costs {@value #DENSE_BITS} bits,
 *       the cap. For binary data the pool is the number of distinct bytes
 *       (the exception is the MasterKey source, where a byte of binary data
 *       costs 8 bits, see {@link #verifyMasterKeySource(byte[], String...)}).</li>
 *   <li><b>Repeats</b> of an earlier part (as in Lempel-Ziv), <b>sequences</b>
 *       with a constant step of up to 2 ({@code 12345}, {@code fedcba}, the
 *       alphabet of a script in the order of its code points), <b>interleaved
 *       sequences</b> (two such sequences taking turns, {@code a1b2c3d4}),
 *       <b>ordered runs</b>: a part of a row of a US, German, French, Dvorak,
 *       Colemak, Russian or Korean keyboard, of the Latin, Russian, Greek,
 *       Hebrew or Arabic alphabet, of the Hangul syllables or letters in order,
 *       of the Chinese, Japanese or Korean numbers, of the heavenly stems or
 *       the earthly branches, or of the kana in the order of the syllabary or
 *       of the iroha, forwards or backwards, <b>keyboard walks</b> from key to touching key
 *       ({@code 1qaz}, {@code 1q2w3e4r}, {@code zaq12wsx}) and parts which
 *       repeat an earlier part a key to the side ({@code qazwsxedc}), and
 *       <b>dictionary words</b>: entries of the blocklist or the context (the
 *       account name), forwards or backwards, with common leetspeak. All are
 *       matched on the plain forms; each pays for the symbols in it which
 *       differ from their plain form (capitals, accents, look-alikes) by the
 *       number of ways to choose them, but a repeat which is the earlier part
 *       exactly.</li>
 * </ul>
 *
 * <p><b>Separators.</b> The estimate is taken of the secret as it is, of the
 * secret without its one, two and three most regular symbols (of those which
 * occur at least twice: the most runs of the symbol which start as far from
 * the run before as that one from its own, then the most frequent, then the
 * earlier), and of a text without every space and ASCII
 * symbol which is neither a letter nor a digit; the lowest is the estimate.
 * Each symbol left out costs the choice of it in its class once (log2 of 26,
 * 10, 33 or 32, a dense letter {@value #DENSE_BITS} bits), and their places: the distance of each place
 * from the one before (from the start for the first, at most
 * {@value #MAX_DISTANCE}) with which of them is there, rated as a binary
 * secret of their own whose every literal costs {@value #GAP_BITS} bits and
 * the choice of the symbol, so a distance or a pattern of distances and
 * symbols which repeats costs next to nothing. So a space, a dot or any other symbol between the letters
 * ({@code p a s s w o r d}, {@code q-w-e-r-t-y}, {@code p1a1s1s1}) adds a few
 * bits to {@code password} or {@code qwerty}, not one literal per place.</p>
 *
 * <p><b>Streams and repeated symbols.</b> The estimate is also taken of the
 * secret taken apart into two streams (every second symbol) and into three
 * (every third), the streams costing together, with the choice of their
 * number, so a counter or a word between the letters of another
 * ({@code p1a2s3s4w5o6r7d8}) is two patterns; and of the secret with each run
 * of a symbol cut to a half or a third, where every run is said twice or
 * three times a symbol ({@code ppaasssswwoorrdd}).</p>
 *
 * <p><b>The MasterKey source</b> is rated by the same function, with three
 * differences which apply only to binary data (no UTF-8) given as a source:
 * a byte costs 8 bits (a sample of a few bytes shows too few different values
 * for them to be the measure, so a random key of 16 bytes reaches the bar of
 * 128 bits), unless the sample shows clearly fewer different values than
 * random bytes of its length have, when a byte costs what the values seen cost;
 * a run of at least 5 bytes with a constant step of any size is a pattern; and
 * a source of 16 bytes or more which is sorted as a whole (every byte at least
 * the one before, or every one at most) is rated at the number of sorted keys
 * of its length. No symbol is left out as a separator from such a source.
 * Whether a 16 byte source holds 128 bits depends on how it was made: no
 * estimate tells a random one from a chosen one.</p>
 *
 * <p>A secret is accepted when all of the following hold, with the bars of
 * the MasterKey source (the passphrases of accounts use the bars of the
 * stone, which are lower, see {@link #verify(byte[], int, double, String...)}).
 * The rules follow NIST SP 800-63B (length over composition, blocklist checks,
 * no character class requirements):</p>
 * <ol>
 *   <li>It has at least {@value #MINIMUM_LENGTH} symbols, a dense letter
 *       counting as {@value #DENSE_WEIGHT}; where the secret ends with the
 *       plain form of its start, of at least three symbols (a part said
 *       again, maybe with something between: {@code Tr0ub4dor&3 Tr0ub4dor&3}),
 *       that end does not count.</li>
 *   <li>It has at least {@value #MINIMUM_DISTINCT} different symbols, by
 *       plain form, a dense letter counting as {@value #DENSE_WEIGHT}.</li>
 *   <li>Neither it nor its form without separators is, as a whole, a
 *       blocklisted value or a context term.</li>
 *   <li>Its estimated entropy is at least {@value #MINIMUM_ENTROPY_BITS}
 *       bits.</li>
 * </ol>
 *
 * <p><b>Limitations.</b> A passed check doesn't prove that the secret is
 * random. It only rejects secrets that are demonstrably weak by the patterns
 * above. A passphrase of common words not on the blocklist is rated by its
 * symbols, so it is rated higher than a word-based attacker would need; the
 * same holds for a phrase in a dense script, whose letters are rated at
 * {@value #DENSE_BITS} bits each, a phrase of real words being worth fewer.
 * No word list is bundled, as any list is bound to a locale, and EDS must run
 * anywhere without one. This is also why passwords are still stretched with
 * PBKDF2 rather than derived with HKDF alone. The bundled blocklist is small
 * and should be replaced with a larger list for production use. Look-alikes
 * are made Latin only from the list in {@link FixedUnicode}; a code point
 * which Unicode 16.0 did not assign counts for nothing.</p>
 *
 * <p>Instances are immutable and thread-safe. Internal copies of the secret
 * are cleared after use; the given byte array is not modified.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class EntropyVerifier {

    /** Minimum number of symbols, following NIST SP 800-63B. */
    public static final int MINIMUM_LENGTH = 15;
    /** Minimum estimated entropy, matching the 128-bit security level. */
    public static final double MINIMUM_ENTROPY_BITS = 128.0;
    /** Minimum number of different symbols. */
    public static final int MINIMUM_DISTINCT = 8;
    /** Upper bound on the number of analysed symbols, to bound the cost. */
    public static final int MAX_ANALYZED_SYMBOLS = 512;
    /** The bits of a letter of a script with a large alphabet, the cap of a literal: log2(1024). */
    public static final double DENSE_BITS = 10.0;
    /** What a letter of a script with a large alphabet counts for the length and the different symbols. */
    public static final int DENSE_WEIGHT = 2;
    /** The bits of a distance of a separator from its place before, as a literal: log2 of {@link #MAX_DISTANCE}. */
    public static final double GAP_BITS = 4.0;
    /** The longest distance of a separator from its place before which is told from a longer one. */
    public static final int MAX_DISTANCE = 16;
    /** The most frequent symbols which are tried as separators. */
    public static final int MAX_SEPARATORS = 3;
    /** The most streams a secret is taken apart into (every second, every third symbol). */
    public static final int MAX_STREAMS = 3;

    private static final String BLOCKLIST_RESOURCE = "entropy-blocklist.txt";
    private static final int MIN_PATTERN_LENGTH = 3;
    private static final int MIN_KEYBOARD_LENGTH = 4;
    private static final int MIN_WORD_LENGTH = 4;
    private static final int MIN_INTERLEAVED_LENGTH = 6;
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
    private static final int SPACE = ' ';

    private static final int POOL_LOWER = 26;
    private static final int POOL_UPPER = 26;
    private static final int POOL_DIGITS = 10;
    private static final int POOL_SYMBOLS = 33;
    // Rough size of the additional letters in a typical European alphabet.
    // Kept low on purpose, as overestimating is the dangerous direction.
    private static final int POOL_NON_ASCII = 32;
    private static final int ASCII = 0x80;

    // The ordered runs: keyboard rows, alphabets and other lists said in their
    // order, matched forwards and backwards by their plain forms.
    private static final String[] KEYBOARD_ROWS = {
            // Digits
            "1234567890",
            // US / UK keyboard
            "qwertyuiop",
            "asdfghjkl",
            "zxcvbnm",
            // German keyboard
            "qwertzuiop",
            "yxcvbnm",
            // French keyboard
            "azertyuiop",
            "qsdfghjklm",
            "wxcvbn",
            // Dvorak and Colemak keyboards
            "pyfgcrl",
            "aoeuidhtns",
            "qjkxbmwvz",
            "qwfpgjluy",
            "arstdhneio",
            // Russian alphabet and keyboard
            "\u0430\u0431\u0432\u0433\u0434\u0435\u0451\u0436\u0437\u0438\u0439\u043A\u043B\u043C\u043D\u043E\u043F\u0440\u0441\u0442\u0443\u0444\u0445\u0446" +
                "\u0447\u0448\u0449\u044A\u044B\u044C\u044D\u044E\u044F",
            "\u0439\u0446\u0443\u043A\u0435\u043D\u0433\u0448\u0449\u0437\u0445\u044A",
            "\u0444\u044B\u0432\u0430\u043F\u0440\u043E\u043B\u0434\u0436\u044D",
            "\u044F\u0447\u0441\u043C\u0438\u0442\u044C\u0431\u044E",
            // Greek alphabet
            "\u03B1\u03B2\u03B3\u03B4\u03B5\u03B6\u03B7\u03B8\u03B9\u03BA\u03BB\u03BC\u03BD\u03BE\u03BF\u03C0\u03C1\u03C3\u03C4\u03C5\u03C6\u03C7\u03C8\u03C9",
            // Hebrew and Arabic alphabets
            "\u05D0\u05D1\u05D2\u05D3\u05D4\u05D5\u05D6\u05D7\u05D8\u05D9\u05DB\u05DC\u05DE\u05E0\u05E1\u05E2\u05E4\u05E6\u05E7\u05E8\u05E9\u05EA",
            "\u0627\u0628\u062A\u062B\u062C\u062D\u062E\u062F\u0630\u0631\u0632\u0633\u0634\u0635\u0636\u0637\u0638\u0639\u063A\u0641\u0642\u0643\u0644\u0645\u0646\u0647\u0648\u064A",
            // Hangul: the syllables in order, the letters, the keyboard, the numbers
            "\uAC00\uB098\uB2E4\uB77C\uB9C8\uBC14\uC0AC\uC544\uC790\uCC28\uCE74\uD0C0\uD30C\uD558",
            "\u3131\u3134\u3137\u3139\u3141\u3142\u3145\u3147\u3148\u314A\u314B\u314C\u314D\u314E",
            "\u3142\u3148\u3137\u3131\u3145\u315B\u3155\u3151\u3150\u3154",
            "\u3141\u3134\u3147\u3139\u314E\u3157\u3153\u314F\u3163",
            "\u314B\u314C\u314A\u314D\u3160\u315C\u3161",
            "\uC77C\uC774\uC0BC\uC0AC\uC624\uC721\uCE60\uD314\uAD6C\uC2ED\uBC31\uCC9C\uB9CC",
            "\uD558\uB098\uB458\uC14B\uB137\uB2E4\uC12F\uC5EC\uC12F\uC77C\uACF1\uC5EC\uB35F\uC544\uD649\uC5F4",
            // Chinese and Japanese numbers, the heavenly stems, the earthly branches
            "\u96F6\u4E00\u4E8C\u4E09\u56DB\u4E94\u516D\u4E03\u516B\u4E5D\u5341\u767E\u5343\u4E07\u5104",
            "\u3007\u4E00\u4E8C\u4E09\u56DB\u4E94\u516D\u4E03\u516B\u4E5D\u5341",
            "\u58F9\u8D30\u53C1\u8086\u4F0D\u9646\u67D2\u634C\u7396\u62FE",
            "\u7532\u4E59\u4E19\u4E01\u620A\u5DF1\u5E9A\u8F9B\u58EC\u7678",
            "\u5B50\u4E11\u5BC5\u536F\u8FB0\u5DF3\u5348\u672A\u7533\u9149\u620C\u4EA5",
            // Kana in the order of the syllabary and of the iroha
            "\u3042\u3044\u3046\u3048\u304A\u304B\u304D\u304F\u3051\u3053\u3055\u3057\u3059\u305B\u305D\u305F\u3061\u3064\u3066\u3068\u306A\u306B\u306C\u306D" +
                "\u306E\u306F\u3072\u3075\u3078\u307B\u307E\u307F\u3080\u3081\u3082\u3084\u3086\u3088\u3089\u308A\u308B\u308C\u308D\u308F\u3092\u3093",
            "\u30A2\u30A4\u30A6\u30A8\u30AA\u30AB\u30AD\u30AF\u30B1\u30B3\u30B5\u30B7\u30B9\u30BB\u30BD\u30BF\u30C1\u30C4\u30C6\u30C8\u30CA\u30CB\u30CC\u30CD" +
                "\u30CE\u30CF\u30D2\u30D5\u30D8\u30DB\u30DE\u30DF\u30E0\u30E1\u30E2\u30E4\u30E6\u30E8\u30E9\u30EA\u30EB\u30EC\u30ED\u30EF\u30F2\u30F3",
            "\u3044\u308D\u306F\u306B\u307B\u3078\u3068\u3061\u308A\u306C\u308B\u3092\u308F\u304B\u3088\u305F\u308C\u305D\u3064\u306D\u306A\u3089\u3080\u3046" +
                "\u3090\u306E\u304A\u304F\u3084\u307E\u3051\u3075\u3053\u3048\u3066\u3042\u3055\u304D\u3086\u3081\u307F\u3057\u3091\u3072\u3082\u305B\u3059"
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

    /**
     * What a part costs in which some symbols differ from their plain form
     * and some do not, by its length and by the smaller of the two numbers:
     * the log2 of the number of ways to choose from one up to so many of its
     * symbols. It is the same for every secret, so it is made once for the
     * process and holds nothing of any secret.
     */
    private static final double[][] VARIATION_BITS = buildVariationBits();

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

        /** The secret has fewer symbols than the bar. */
        TOO_SHORT,

        /** The secret has fewer than {@value #MINIMUM_DISTINCT} different symbols. */
        TOO_FEW_DISTINCT,

        /** The secret, as a whole, is a blocklisted value or a context term. */
        BLOCKLISTED,

        /** The estimated entropy is below the bar. */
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
     * one. Entries are compared by their plain forms and with leetspeak
     * substitutions, an entry with spaces also without them; entries shorter
     * than four symbols are ignored, as they are covered by the literal costs.
     *
     * @param blocklist Blocked words and passwords
     */
    public EntropyVerifier(final Collection<String> blocklist) {
        final Trie forward = new Trie();
        final Trie backward = new Trie();
        int count = 0;

        for (final String entry : blocklist) {
            for (final int[] word : termForms(entry)) {
                if ((word.length >= MIN_WORD_LENGTH) && forward.add(word)) {
                    backward.add(reverse(word));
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
     * which is binary data and no UTF-8 is taken for the bytes which a
     * machine made, as a source must be: a byte costs 8 bits (a sample of a
     * few bytes shows too few different values for them to be the measure, so
     * a random key of 16 bytes reaches the bar of 128 bits), unless the sample
     * shows clearly fewer different values than random bytes of its length
     * have, when a byte costs what the values seen cost; a run of at least 5
     * bytes with a constant step of any size is a pattern; and so is a source
     * of 16 bytes or more which is sorted as a whole. A text with a control
     * character (such as a final line feed) is valid UTF-8, so it is text, and
     * rated as the passphrases of accounts are, see
     * {@link #verify(byte[], int, double, String...)}. Whether a 16 byte
     * source holds 128 bits depends on how it was made: no estimate tells a
     * random one from a chosen one.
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
     * data (no UTF-8) is always rated by the values seen, as a passphrase is
     * typed by a person, so a key which the MasterKey source accepts can be
     * rated lower here.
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
        if ((secret == null) || (secret.length == 0)) {
            return new Result(0.0, false, EnumSet.of(Violation.EMPTY));
        }

        final boolean binary = !isText(secret);
        final int[] symbols = binary ? toUnsigned(secret) : visibleCodePoints(secret);
        // Only data which is no UTF-8 at all is taken for the bytes of a machine.
        final boolean machine = source && binary;
        final View all = new View(Arrays.copyOf(symbols, Math.min(symbols.length, MAX_ANALYZED_SYMBOLS)), binary, machine);
        Arrays.fill(symbols, 0);

        try {
            return analyse(all, symbols.length, buildContext(context), minLength, minBits);
        } finally {
            all.clear();
        }
    }

    // =========================================================================
    // Internal Logic
    // =========================================================================

    private Result analyse(final View all, final int found, final Trie context, final int minLength, final double minBits) {
        final boolean complete = found == all.size();
        final double dictionaryBits = log2(Math.max(2, wordCount + context.size()));
        double estimate = cost(all, context, dictionaryBits);
        boolean blocklisted = complete && isTerm(all, context);

        for (final int[] removed : removals(all)) {
            final View rest = all.without(removed);
            try {
                final double bits = cost(rest, context, dictionaryBits) + separatorBits(all, removed, context);
                estimate = Math.min(estimate, bits);
                blocklisted |= complete && isTerm(rest, context);
            } finally {
                rest.clear();
            }
        }
        for (int streams = 2; streams <= MAX_STREAMS; streams++) {
            double bits = log2(streams);
            for (int offset = 0; offset < streams; offset++) {
                final View stream = all.stream(streams, offset);
                try {
                    bits += cost(stream, context, dictionaryBits);
                    blocklisted |= complete && isTerm(stream, context);
                } finally {
                    stream.clear();
                }
            }
            estimate = Math.min(estimate, bits);
            final View once = all.saidOnce(streams);
            if (once != null) {
                try {
                    estimate = Math.min(estimate, cost(once, context, dictionaryBits) + log2(streams));
                    blocklisted |= complete && isTerm(once, context);
                } finally {
                    once.clear();
                }
            }
        }

        final Set<Violation> violations = EnumSet.noneOf(Violation.class);
        if (countedLength(all) < minLength) {
            violations.add(Violation.TOO_SHORT);
        }
        if (distinct(all) < MINIMUM_DISTINCT) {
            violations.add(Violation.TOO_FEW_DISTINCT);
        }
        if (blocklisted) {
            violations.add(Violation.BLOCKLISTED);
        }
        if (all.machine) {
            estimate = Math.min(estimate, sortedBits(all.original));
        }
        if (estimate < minBits) {
            violations.add(Violation.INSUFFICIENT_ENTROPY);
        }

        return new Result(estimate, all.binary, violations);
    }

    /**
     * A source of the bytes of a machine which is sorted as a whole (every
     * byte at least the one before, or every one at most) is a pattern: a
     * random key is that with a chance of 2 * C(n + 255, n) / 256^n (1.5e-13
     * at 16 bytes, 1.7e-18 at 20, 6.9e-28 at 27), a key somebody sorted is
     * not random. It is rated at the number of sorted keys of its length, the
     * bits of 2 * C(n + 255, n): 85 at 16 bytes and 126 at 27, so one of 16 to
     * 27 bytes is refused, and from 28 bytes on it is as many bits as that,
     * which the bar of 128 bits accepts, also if its bytes come from a smaller
     * alphabet than all 256 values: the rule rates the sorting, not the
     * alphabet (the small-alphabet rule catches only the sources which have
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

    private boolean isTerm(final View view, final Trie context) {
        return !view.binary && (words.contains(view.normalized) || context.contains(view.normalized));
    }

    /** The cheapest way to write the symbols of the view as parts (a shortest path in a DAG). */
    private double cost(final View view, final Trie context, final double dictionaryBits) {
        final int length = view.size();
        final double[] cost = new double[length + 1];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        cost[0] = 0.0;

        // Every pattern leads from a position to a later one, so when
        // position i is reached, cost[i] is final.
        for (int i = 0; i < length; i++) {
            relax(cost, i, 1, view.literal[i]);
            addRepeats(cost, view, i);
            addSequences(cost, view, i);
            addInterleavedSequences(cost, view, i);
            if (!view.binary) {
                addKeyboardPatterns(cost, view, i);
                addKeyboardWalks(cost, view, i);
                addShiftedRepeats(cost, view, i);
                addWords(cost, view, i, words.root, dictionaryBits);
                addWords(cost, view, i, reversedWords.root, dictionaryBits + REVERSED_BITS);
                addWords(cost, view, i, context.root, dictionaryBits);
            }
        }

        return cost[length];
    }

    private static void relax(final double[] cost, final int from, final int length, final double bits) {
        final int to = from + length;
        if (cost[from] + bits < cost[to]) {
            cost[to] = cost[from] + bits;
        }
    }

    /**
     * A part repeating an earlier part costs the position of the earlier
     * occurrence plus the length, as in Lempel-Ziv compression; a part which
     * repeats it only by plain form pays for its variation too.
     */
    private static void addRepeats(final double[] cost, final View view, final int i) {
        final int exact = view.exactRepeats()[i];
        final int plain = view.plainRepeats()[i];
        for (int len = MIN_PATTERN_LENGTH; len <= plain; len++) {
            relax(cost, i, len, 1.0 + log2(i) + log2(len) + ((len <= exact) ? 0.0 : view.variation(i, len)));
        }
    }

    /**
     * A sequence costs its first symbol, the step and the length; it is
     * found in the symbols as they are (the alphabet of any script in the
     * order of its code points) and in their plain forms, which pay for their
     * variation.
     */
    private static void addSequences(final double[] cost, final View view, final int i) {
        addSequences(cost, view, i, view.original, false);
        if (!view.machine) {
            addSequences(cost, view, i, view.folded, true);
        }
    }

    private static void addSequences(final double[] cost, final View view, final int i, final int[] symbols, final boolean varied) {
        // The bytes of a machine: a run of any step from 5 bytes on; else a step of up to 2 from 3 symbols on.
        final SequenceRule rule = view.machine ? MACHINE_SEQUENCES : TEXT_SEQUENCES;
        if (i + 1 < symbols.length) {
            final int step = symbols[i + 1] - symbols[i];
            if (Math.abs(step) <= rule.maxStep()) {
                final int len = runLength(symbols, i, step);
                for (int l = rule.minLength(); l <= len; l++) {
                    relax(cost, i, l, view.literal[i] + rule.stepBits() + log2(l) + (varied ? view.variation(i, l) : 0.0));
                }
            }
        }
    }

    /** What a sequence is: its fewest symbols, its largest step, and what the choice of the step costs. */
    private record SequenceRule(int minLength, int maxStep, double stepBits) {
    }

    /** The number of symbols from i on which keep the step (at least 2). */
    private static int runLength(final int[] symbols, final int i, final int step) {
        int len = 2;
        while ((i + len < symbols.length) && (symbols[i + len] - symbols[i + len - 1] == step)) {
            len++;
        }

        return len;
    }

    /**
     * Two sequences which take turns ({@code a1b2c3}) cost the first symbol
     * and the step of each, and the length.
     */
    private static void addInterleavedSequences(final double[] cost, final View view, final int i) {
        addInterleavedSequences(cost, view, i, view.original, false);
        addInterleavedSequences(cost, view, i, view.folded, true);
    }

    private static void addInterleavedSequences(final double[] cost, final View view, final int i, final int[] symbols, final boolean varied) {
        if (i + MIN_INTERLEAVED_LENGTH <= symbols.length) {
            final int even = symbols[i + 2] - symbols[i];
            final int odd = symbols[i + 3] - symbols[i + 1];
            if ((Math.abs(even) <= MAX_SEQUENCE_STEP) && (Math.abs(odd) <= MAX_SEQUENCE_STEP)) {
                final int len = interleavedLength(symbols, i, even, odd);
                final double start = view.literal[i] + view.literal[i + 1] + (2.0 * SEQUENCE_STEP_BITS);
                for (int l = MIN_INTERLEAVED_LENGTH; l <= len; l++) {
                    relax(cost, i, l, start + log2(l) + (varied ? view.variation(i, l) : 0.0));
                }
            }
        }
    }

    /** The number of symbols from i on which keep the steps of two sequences taking turns (at least 4). */
    private static int interleavedLength(final int[] symbols, final int i, final int even, final int odd) {
        int len = 4;
        while ((i + len < symbols.length) && (symbols[i + len] - symbols[i + len - 2] == (((len % 2) == 0) ? even : odd))) {
            len++;
        }

        return len;
    }

    /**
     * A keyboard pattern costs the choice of the starting key and direction,
     * plus the length.
     */
    private static void addKeyboardPatterns(final double[] cost, final View view, final int i) {
        final int[] symbols = view.folded;
        for (final int[] row : KEYBOARD_PATTERNS) {
            for (int p = 0; p < row.length; p++) {
                int len = 0;
                while ((p + len < row.length) && (i + len < symbols.length) && (row[p + len] == symbols[i + len])) {
                    len++;
                }
                for (int l = MIN_KEYBOARD_LENGTH; l <= len; l++) {
                    relax(cost, i, l, KEYBOARD_BITS + log2(l) + view.variation(i, l));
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
    private static void addKeyboardWalks(final double[] cost, final View view, final int i) {
        for (final int[] keys : view.places()) {
            final int[] directions = walkDirections(keys, i);
            for (int period = 1; period <= MAX_WALK_PERIOD; period++) {
                int steps = 0;
                while ((steps < directions.length) && ((steps < period) || (directions[steps] == directions[steps - period]))) {
                    steps++;
                }
                for (int length = MIN_WALK_LENGTH; length <= steps + 1; length++) {
                    relax(cost, i, length, WALK_KEY_BITS + (period * WALK_STEP_BITS) + log2(length) + view.variation(i, length));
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
    private static void addShiftedRepeats(final double[] cost, final View view, final int i) {
        int longest = 0;
        for (final int[] keys : view.places()) {
            for (int j = 0; j < i; j++) {
                longest = Math.max(longest, Math.max(shiftedLength(keys, j, i, 1), shiftedLength(keys, j, i, -1)));
            }
        }
        for (int len = MIN_PATTERN_LENGTH; len <= longest; len++) {
            relax(cost, i, len, 1.0 + SHIFT_BITS + log2(i) + log2(len) + view.variation(i, len));
        }
    }

    /** Both symbols of a pair must be on a key: the place to the left of the first key is -1, as is the one of a symbol which is on none. */
    private static int shiftedLength(final int[] keys, final int j, final int i, final int shift) {
        int matched = 0;
        while ((i + matched < keys.length) && (keys[j + matched] >= 0) && (keys[i + matched] >= 0) && (keys[i + matched] == keys[j + matched] + shift)) {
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
     * A dictionary word costs the choice of word (with the direction, when
     * it is read backwards: the word bits), plus its variation and the use of
     * leetspeak.
     */
    private static void addWords(final double[] cost, final View view, final int i, final Trie.Node root, final double wordBits) {
        Trie.Node node = root;
        for (int k = i; (k < view.normalized.length) && (node != null); k++) {
            node = node.children.get(view.normalized[k]);
            if ((node != null) && node.terminal) {
                final int len = k - i + 1;
                relax(cost, i, len, wordBits + view.variation(i, len) + view.leetBits(i, len));
            }
        }
    }

    /**
     * The sets of symbols which are left out for an estimate without them:
     * the most frequent symbol, the two and the three most frequent ones (see
     * {@link #separators(int[])}), and, of a text, every space and ASCII
     * symbol which is neither a letter nor a digit.
     */
    private static List<int[]> removals(final View all) {
        final List<int[]> removals = new ArrayList<>();
        if (all.machine) {
            // No separator is chosen in the bytes of a machine.
            return removals;
        }
        final int[] separators = separators(all.folded);
        for (int k = 1; k <= separators.length; k++) {
            removals.add(Arrays.copyOf(separators, k));
        }
        if (!all.binary) {
            final int[] punctuation = Arrays.stream(all.folded).filter(EntropyVerifier::isAsciiPunctuation).distinct().toArray();
            if (punctuation.length > 0) {
                removals.add(punctuation);
            }
        }

        return removals;
    }

    private static boolean isAsciiPunctuation(final int symbol) {
        return (symbol < ASCII) && !(((symbol >= 'a') && (symbol <= 'z')) || ((symbol >= 'A') && (symbol <= 'Z')) || ((symbol >= '0') && (symbol <= '9')));
    }

    /**
     * The symbols tried as separators, at most {@value #MAX_SEPARATORS}:
     * those which occur at least twice, the most regular first (the most
     * runs of them which start as far from the run before as that one from
     * its own, a run being one or more of the symbol in a row), of two as
     * regular the more frequent, of two as frequent the earlier.
     */
    private static int[] separators(final int[] folded) {
        // Of each symbol: count, first place, last place, start of its last run, distance of that run from the one before, regularity.
        final Map<Integer, int[]> seen = new HashMap<>();
        final List<int[]> candidates = new ArrayList<>();
        for (int i = 0; i < folded.length; i++) {
            final int[] stats = seen.get(folded[i]);
            if (stats == null) {
                final int[] created = { 1, i, i, i, -1, 0, folded[i] };
                seen.put(folded[i], created);
                candidates.add(created);
            } else {
                stats[0]++;
                if (i != stats[2] + 1) {
                    final int distance = i - stats[3];
                    stats[5] += (distance == stats[4]) ? 1 : 0;
                    stats[4] = distance;
                    stats[3] = i;
                }
                stats[2] = i;
            }
        }
        final List<int[]> ranked = new ArrayList<>(candidates.stream().filter(stats -> stats[0] >= 2).toList());
        ranked.sort(Comparator.comparingInt((final int[] stats) -> -stats[5]).thenComparingInt(stats -> -stats[0]).thenComparingInt(stats -> stats[1]));
        final int[] separators = new int[Math.min(MAX_SEPARATORS, ranked.size())];
        for (int k = 0; k < separators.length; k++) {
            separators[k] = ranked.get(k)[6];
        }

        return separators;
    }

    /** The bits of the choice of a separator: log2 of the pool of its class, the cap for a dense letter. */
    private static double separatorLiteral(final View all, final int i) {
        final int symbol = all.folded[i];
        final double bits;
        if (all.binary || FixedUnicode.isDense(all.original[i])) {
            bits = all.literal[i];
        } else if ((symbol >= 'a') && (symbol <= 'z')) {
            bits = log2(POOL_LOWER);
        } else if ((symbol >= '0') && (symbol <= '9')) {
            bits = log2(POOL_DIGITS);
        } else if (symbol < ASCII) {
            bits = log2(POOL_SYMBOLS);
        } else {
            bits = log2(POOL_NON_ASCII);
        }

        return bits;
    }

    /**
     * What the symbols which are left out cost: the literal of each once,
     * and their places: for each place, the distance from the place before
     * (from the start for the first, at most {@value #MAX_DISTANCE}) and
     * which of the symbols is there, rated as a binary secret of their own
     * whose every literal costs {@value #GAP_BITS} bits and the choice of the
     * symbol, so a distance which repeats, or a pattern of distances and
     * symbols which repeats, costs next to nothing.
     */
    private double separatorBits(final View all, final int[] removed, final Trie context) {
        final int[] places = new int[all.size()];
        final double[] literals = new double[removed.length];
        int count = 0;
        int before = -1;
        for (int i = 0; i < all.size(); i++) {
            final int which = indexOf(removed, all.folded[i]);
            if (which >= 0) {
                literals[which] = separatorLiteral(all, i);
                places[count] = (Math.min(i - before, MAX_DISTANCE) * removed.length) + which;
                count++;
                before = i;
            }
        }
        final View view = View.ofPlaces(Arrays.copyOf(places, count), GAP_BITS + log2(removed.length));
        Arrays.fill(places, 0);
        try {
            double bits = cost(view, context, 0.0);
            for (final double literal : literals) {
                bits += literal;
            }

            return bits;
        } finally {
            view.clear();
        }
    }

    private static int indexOf(final int[] symbols, final int symbol) {
        int found = -1;
        for (int i = 0; (i < symbols.length) && (found < 0); i++) {
            if (symbols[i] == symbol) {
                found = i;
            }
        }

        return found;
    }

    /**
     * The length the floor counts: the symbols, a dense letter counting as
     * {@value #DENSE_WEIGHT}, without the end of the secret which says its
     * start again (the longest proper prefix which is also a suffix, by
     * plain form, of at least three symbols).
     */
    private static int countedLength(final View all) {
        final int[] symbols = all.folded;
        final int length = symbols.length;
        int counted = 0;
        for (int i = 0; i < length; i++) {
            counted += all.weight[i];
        }
        final int border = borderLength(symbols);
        if (border >= MIN_PATTERN_LENGTH) {
            for (int i = length - border; i < length; i++) {
                counted -= all.weight[i];
            }
        }

        return counted;
    }

    /** The length of the longest proper prefix which is also a suffix (Knuth-Morris-Pratt), 0 for no symbols. */
    private static int borderLength(final int[] symbols) {
        final int length = symbols.length;
        if (length == 0) {
            return 0;
        }
        final int[] border = new int[length];
        for (int k = 1; k < length; k++) {
            int b = border[k - 1];
            while ((b > 0) && (symbols[k] != symbols[b])) {
                b = border[b - 1];
            }
            border[k] = (symbols[k] == symbols[b]) ? (b + 1) : b;
        }

        return border[length - 1];
    }

    /** The different symbols, by plain form, a dense letter counting as {@value #DENSE_WEIGHT}. */
    private static int distinct(final View all) {
        final Set<Integer> seen = new HashSet<>();
        int count = 0;
        for (int i = 0; i < all.size(); i++) {
            if (seen.add(all.folded[i])) {
                count += all.weight[i];
            }
        }

        return count;
    }

    /**
     * Whether the secret is text: valid UTF-8. A control character in it
     * counts for nothing, as the other ignored code points.
     */
    private static boolean isText(final byte[] secret) {
        boolean text = true;
        int i = 0;
        while (text && (i < secret.length)) {
            final int length = sequenceLength(secret, i);
            text = length > 0;
            i += Math.max(length, 1);
        }

        return text;
    }

    /** The length of the valid UTF-8 sequence at i, 0 if there is none (strict: no overlong form, no surrogate, at most U+10FFFF). */
    private static int sequenceLength(final byte[] bytes, final int i) {
        final int lead = bytes[i] & 0xFF;
        final int length;
        final int min;
        if (lead < 0x80) {
            length = 1;
            min = 0;
        } else if ((lead >= 0xC2) && (lead <= 0xDF)) {
            length = 2;
            min = 0x80;
        } else if ((lead >= 0xE0) && (lead <= 0xEF)) {
            length = 3;
            min = 0x800;
        } else if ((lead >= 0xF0) && (lead <= 0xF4)) {
            length = 4;
            min = 0x10000;
        } else {
            return 0;
        }
        if (i + length > bytes.length) {
            return 0;
        }
        for (int k = 1; k < length; k++) {
            if ((bytes[i + k] & 0xC0) != 0x80) {
                return 0;
            }
        }
        final int codePoint = decodeAt(bytes, i, length);
        final boolean valid = (codePoint >= min) && (codePoint <= Character.MAX_CODE_POINT)
                && ((codePoint < Character.MIN_SURROGATE) || (codePoint > Character.MAX_SURROGATE));

        return valid ? length : 0;
    }

    private static int decodeAt(final byte[] bytes, final int i, final int length) {
        final int lead = bytes[i] & 0xFF;
        int codePoint = (length == 1) ? lead : (lead & (0xFF >> (length + 1)));
        for (int k = 1; k < length; k++) {
            codePoint = (codePoint << 6) | (bytes[i + k] & 0x3F);
        }

        return codePoint;
    }

    /** The code points of valid UTF-8 text but those which count for nothing. */
    private static int[] visibleCodePoints(final byte[] secret) {
        final int[] kept = new int[secret.length];
        int count = 0;
        int i = 0;
        while (i < secret.length) {
            final int length = sequenceLength(secret, i);
            final int codePoint = (length > 0) ? decodeAt(secret, i, length) : 0;
            if ((length > 0) && !FixedUnicode.isIgnored(codePoint)) {
                kept[count] = codePoint;
                count++;
            }
            i += Math.max(length, 1);
        }
        final int[] result = Arrays.copyOf(kept, count);
        Arrays.fill(kept, 0);

        return result;
    }

    private static int[] toUnsigned(final byte[] bytes) {
        final int[] symbols = new int[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            symbols[i] = bytes[i] & 0xFF;
        }

        return symbols;
    }

    private static int[] fold(final int[] codePoints) {
        final int[] result = new int[codePoints.length];
        for (int i = 0; i < codePoints.length; i++) {
            result[i] = FixedUnicode.fold(codePoints[i]);
        }

        return result;
    }

    private static int[] leetOf(final int[] folded) {
        final int[] result = new int[folded.length];
        for (int i = 0; i < folded.length; i++) {
            result[i] = LEET.getOrDefault(folded[i], folded[i]);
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

    /**
     * The forms of a term of the blocklist or the context which are words:
     * its plain form with leetspeak (without the symbols which count for
     * nothing, and without the spaces around it, any space having the plain
     * form U+0020), and the same without spaces if it has any. Empty for null.
     */
    private static List<int[]> termForms(final String term) {
        final List<int[]> forms = new ArrayList<>();
        if (term != null) {
            final int[] plain = leetOf(fold(visibleCodePoints(term.getBytes(StandardCharsets.UTF_8))));
            int start = 0;
            int end = plain.length;
            while ((start < end) && (plain[start] == SPACE)) {
                start++;
            }
            while ((end > start) && (plain[end - 1] == SPACE)) {
                end--;
            }
            final int[] word = Arrays.copyOfRange(plain, start, end);
            forms.add(word);
            final int[] spaceless = Arrays.stream(word).filter(c -> c != SPACE).toArray();
            if (spaceless.length != word.length) {
                forms.add(spaceless);
            }
        }

        return forms;
    }

    private static Trie buildContext(final String... context) {
        final Trie trie = new Trie();
        if (context != null) {
            for (final String term : context) {
                for (final int[] word : termForms(term)) {
                    if (word.length >= MIN_PATTERN_LENGTH) {
                        trie.add(word);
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
            final int[] row = fold(KEYBOARD_ROWS[i].codePoints().toArray());
            patterns[2 * i] = row;
            patterns[(2 * i) + 1] = reverse(row);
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

    // Summed from k = 1 upwards: another order gives other last bits.
    private static double[][] buildVariationBits() {
        final double[][] bits = new double[MAX_ANALYZED_SYMBOLS + 1][];
        for (int length = 0; length <= MAX_ANALYZED_SYMBOLS; length++) {
            bits[length] = new double[(length / 2) + 1];
            double variants = 0.0;
            for (int k = 1; k <= length / 2; k++) {
                variants += binomial(length, k);
                bits[length][k] = log2(variants);
            }
        }

        return bits;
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
     * The symbols of a secret, or of a secret without its separators, with
     * all that the estimate needs of each: the symbol, its plain form, the
     * plain form with leetspeak, its weight and its literal cost.
     */
    private static final class View {

        private final boolean binary;
        private final boolean machine;
        private final int[] original;
        private final int[] folded;
        private final int[] normalized;
        private final int[] weight;
        private final double[] literal;
        private final int[] varied;
        private int[][] keyboardPlaces = null;
        private int[] exactRepeats = null;
        private int[] plainRepeats = null;

        /** A view of the given symbols, which it takes (and clears). */
        private View(final int[] original, final boolean binary, final boolean machine) {
            this.binary = binary;
            this.machine = machine;
            this.original = original;
            this.folded = binary ? this.original.clone() : fold(this.original);
            this.normalized = binary ? this.original.clone() : leetOf(this.folded);
            this.weight = new int[this.original.length];
            this.literal = new double[this.original.length];
            final double pool = binary ? binaryPool(this.original, machine) : log2(Math.max(2, textPool(this.original)));
            this.varied = new int[this.original.length + 1];
            for (int i = 0; i < this.original.length; i++) {
                varied[i + 1] = varied[i] + ((this.original[i] == this.folded[i]) ? 0 : 1);
            }
            for (int i = 0; i < this.original.length; i++) {
                final boolean dense = !binary && FixedUnicode.isDense(this.original[i]);
                weight[i] = dense ? DENSE_WEIGHT : 1;
                literal[i] = dense ? DENSE_BITS : pool;
            }
        }

        /** The places of the separators, as a binary secret whose literals cost the given bits; they are taken. */
        private static View ofPlaces(final int[] places, final double bits) {
            final View view = new View(places, true, false);
            Arrays.fill(view.literal, bits);

            return view;
        }

        private int size() {
            return original.length;
        }

        /**
         * For each place, the longest part from it which also starts at an
         * earlier place: the longest common prefix of the two suffixes, row by row
         * from the end, in quadratic time.
         */
        private static int[] longestRepeats(final int[] symbols) {
            final int n = symbols.length;
            final int[] longest = new int[n];
            int[] next = new int[n + 1];
            int[] row = new int[n + 1];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = 0; j < i; j++) {
                    row[j] = (symbols[i] == symbols[j]) ? (next[j + 1] + 1) : 0;
                    longest[i] = Math.max(longest[i], row[j]);
                }
                final int[] swap = next;
                next = row;
                row = swap;
                Arrays.fill(row, 0);
            }

            return longest;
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
         * What a byte of binary data costs when nothing else is known of it:
         * the bits of the number of different byte values in it. The exception
         * is the data which a machine made: its bytes are not drawn from the
         * values seen (a sample of n bytes shows at most n of them, so that
         * rate is low for every short random key), so a byte is worth 8 bits,
         * unless the values seen are clearly fewer than those which random
         * bytes of that length show.
         */
        private static double binaryPool(final int[] bytes, final boolean machine) {
            final int distinct = distinctSymbols(bytes);
            final double randomDistinct = BYTE_VALUES * (1.0 - Math.pow((BYTE_VALUES - 1.0) / BYTE_VALUES, bytes.length));
            if (machine && (distinct >= MIN_ALPHABET_SHARE * randomDistinct)) {
                return BYTE_BITS;
            }

            return log2(Math.max(2, distinct));
        }

        /** Every streams-th symbol from offset on: one of the streams of a secret taken apart. */
        private View stream(final int streams, final int offset) {
            final int[] kept = new int[(original.length + streams - 1) / streams];
            final double[] literals = new double[kept.length];
            int count = 0;
            for (int i = offset; i < original.length; i += streams) {
                kept[count] = original[i];
                literals[count] = literal[i];
                count++;
            }
            final View view = new View(Arrays.copyOf(kept, count), binary, machine);
            // A symbol keeps the literal of the whole secret: a part has fewer kinds of symbols than the pool they are chosen from.
            System.arraycopy(literals, 0, view.literal, 0, count);
            Arrays.fill(kept, 0);

            return view;
        }

        /**
         * The view with each run of a symbol (by plain form) cut to a times-th
         * of its length, if every run is said a multiple of times
         * ({@code ppaasssswwoorrdd} is {@code password} said twice a symbol),
         * else null.
         */
        private View saidOnce(final int times) {
            final int[] kept = new int[original.length];
            final double[] literals = new double[original.length];
            int count = 0;
            boolean every = original.length > 0;
            int i = 0;
            while (every && (i < original.length)) {
                int end = i;
                while ((end < original.length) && (folded[end] == folded[i])) {
                    end++;
                }
                every = ((end - i) % times) == 0;
                for (int k = i; every && (k < end); k += times) {
                    kept[count] = original[k];
                    literals[count] = literal[k];
                    count++;
                }
                i = end;
            }
            final View view = every ? new View(Arrays.copyOf(kept, count), binary, machine) : null;
            if (view != null) {
                System.arraycopy(literals, 0, view.literal, 0, count);
            }
            Arrays.fill(kept, 0);

            return view;
        }

        private int[] exactRepeats() {
            if (exactRepeats == null) {
                exactRepeats = longestRepeats(original);
            }

            return exactRepeats;
        }

        private int[] plainRepeats() {
            if (plainRepeats == null) {
                plainRepeats = longestRepeats(folded);
            }

            return plainRepeats;
        }

        /** The view without the given symbols (by plain form). */
        private View without(final int[] removed) {
            final int[] kept = new int[original.length];
            int count = 0;
            for (int i = 0; i < original.length; i++) {
                if (indexOf(removed, folded[i]) < 0) {
                    kept[count] = original[i];
                    count++;
                }
            }
            final View view = new View(Arrays.copyOf(kept, count), binary, machine);
            Arrays.fill(kept, 0);

            return view;
        }

        /**
         * What the symbols of a part which differ from their plain form
         * cost: none if none differ; 1 bit if all differ, or only the first;
         * else the number of ways to choose them (or the others, if fewer),
         * read from {@link #VARIATION_BITS}.
         */
        private double variation(final int from, final int length) {
            final int count = varied[from + length] - varied[from];

            final double bits;
            if (count == 0) {
                bits = 0.0;
            } else if ((count == length) || ((count == 1) && (original[from] != folded[from]))) {
                bits = 1.0;
            } else {
                bits = VARIATION_BITS[length][Math.min(count, length - count)];
            }

            return bits;
        }

        private double leetBits(final int from, final int length) {
            for (int k = from; k < from + length; k++) {
                if (folded[k] != normalized[k]) {
                    return LEET_BITS;
                }
            }

            return 0.0;
        }

        /**
         * Where each symbol is on each keyboard: its row times
         * {@link #ROW_WIDTH} plus its column, a shifted symbol on the key it
         * is on; -1 where the keyboard has no such key.
         */
        private int[][] places() {
            if (keyboardPlaces == null) {
                keyboardPlaces = new int[KEYBOARDS.length][folded.length];
                for (int k = 0; k < KEYBOARDS.length; k++) {
                    for (int s = 0; s < folded.length; s++) {
                        keyboardPlaces[k][s] = place(KEYBOARDS[k], folded[s]);
                    }
                }
            }

            return keyboardPlaces;
        }

        private void clear() {
            Arrays.fill(original, 0);
            Arrays.fill(folded, 0);
            Arrays.fill(normalized, 0);
            if (keyboardPlaces != null) {
                for (final int[] keys : keyboardPlaces) {
                    Arrays.fill(keys, 0);
                }
            }
        }

        private static int textPool(final int[] symbols) {
            boolean lower = false;
            boolean upper = false;
            boolean digit = false;
            boolean symbol = false;
            boolean nonAscii = false;

            for (final int cp : symbols) {
                if ((cp >= 'a') && (cp <= 'z')) {
                    lower = true;
                } else if ((cp >= 'A') && (cp <= 'Z')) {
                    upper = true;
                } else if ((cp >= '0') && (cp <= '9')) {
                    digit = true;
                } else if (cp < ASCII) {
                    symbol = true;
                } else if (!FixedUnicode.isDense(cp)) {
                    nonAscii = true;
                }
            }

            return (lower ? POOL_LOWER : 0)
                    + (upper ? POOL_UPPER : 0)
                    + (digit ? POOL_DIGITS : 0)
                    + (symbol ? POOL_SYMBOLS : 0)
                    + (nonAscii ? POOL_NON_ASCII : 0);
        }

        private static int distinctSymbols(final int[] symbols) {
            return (int) Arrays.stream(symbols).distinct().count();
        }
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
            for (int i = 0; (i < word.length) && (node != null); i++) {
                node = node.children.get(word[i]);
            }

            return (node != null) && node.terminal;
        }

        private int size() {
            return size;
        }
    }
}
