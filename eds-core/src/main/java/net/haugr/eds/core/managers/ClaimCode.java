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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.function.BiPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The one-time claim code of a fresh stone (PLAN.md, "Claiming a fresh
 * stone"). The first who claims a stone without accounts becomes its System
 * Administrator; with the code, only who has it can: whoever reaches a new
 * stone before its owner can't take it.</p>
 *
 * <p>The gate has three states. <b>Open</b>: the claim needs no code, as on a
 * test stone, and in the unit tests, which don't start a stone. <b>Armed</b>:
 * a stone without accounts, started as a stone of its own; the code is the
 * operator's ({@value #ENV}) or a random 128-bit code, printed once in the
 * log of the start. <b>Spent</b>: nothing claims the stone with a code any
 * more, because it was claimed, the stone had accounts when it started, or the
 * claim was made and then failed; a restart of a stone without accounts arms
 * it again with a new code.</p>
 *
 * <p>The code is kept in memory only, is never logged again and never
 * answered. It is compared in constant time. The gate does not decide who is
 * first: that is the lock of the database, which lets one claim through (also
 * with several stones on one database), so every stone has its own code and
 * none is shared.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class ClaimCode {

    /** The environment variable with the operator's code. */
    public static final String ENV = "EDS_CLAIM_CODE";
    /** The system property with the operator's code, as the variable (for tests). */
    public static final String PROPERTY = "eds.claim.code";
    /** The system property which says that this is a test stone. */
    public static final String TEST_PROPERTY = "eds.test.stone";
    /** The environment variable which says that this is a test stone. */
    public static final String TEST_VARIABLE = "EDS_TEST_STONE";
    /** The fewest characters of the operator's code. */
    public static final int MIN_LENGTH = 16;

    private static final Logger LOGGER = LoggerFactory.getLogger(ClaimCode.class);
    private static final ClaimCode INSTANCE = new ClaimCode();
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int RANDOM_BYTES = 16;
    private static final int GROUP = 4;

    private enum State { OPEN, ARMED, SPENT }

    private volatile State state = State.OPEN;
    private volatile byte[] expected = null;
    private volatile boolean typed = false;

    /** How the code is compared: in constant time. */
    private final BiPredicate<byte[], byte[]> comparison;

    private ClaimCode() {
        this(MessageDigest::isEqual);
    }

    /** For the tests, which see that the comparison is the one given. */
    ClaimCode(final BiPredicate<byte[], byte[]> comparison) {
        this.comparison = comparison;
    }

    /**
     * The one instance of this stone.
     *
     * @return The gate
     */
    public static ClaimCode getInstance() {
        return INSTANCE;
    }

    /**
     * The code the operator configured, from the system property or else the
     * environment variable.
     *
     * @return The code as given, or null if none is set
     */
    public static String configuredCode() {
        String value = System.getProperty(PROPERTY);
        if ((value == null) || value.isBlank()) {
            value = System.getenv(ENV);
        }
        return ((value == null) || value.isBlank()) ? null : value;
    }

    /**
     * Whether this is a test stone, by the system property or the variable;
     * only the value {@code true} (any case, spaces ignored) says so.
     *
     * @return True for a test stone
     */
    public static boolean isTestStone() {
        String value = System.getProperty(TEST_PROPERTY);
        if ((value == null) || value.isBlank()) {
            value = System.getenv(TEST_VARIABLE);
        }
        return (value != null) && Boolean.parseBoolean(value.trim());
    }

    /**
     * Checks the operator's code, so a stone which is wrongly configured
     * refuses to start before anything else is done.
     *
     * @param configured The code given, or null
     * @throws IllegalStateException if it is shorter than {@value #MIN_LENGTH} characters
     */
    public static void validate(final String configured) {
        if ((configured != null) && (configured.trim().length() < MIN_LENGTH)) {
            throw new IllegalStateException(ENV + " is too short: the claim code of a fresh stone must have at least "
                    + MIN_LENGTH + " characters (leave it out to get a random code in the log). EDS does not start.");
        }
    }

    /**
     * Sets the gate for this start of the stone.
     *
     * @param testStone   True for a test stone, which keeps the open claim
     * @param hasAccounts True if the stone has accounts already
     * @param configured  The operator's code, or null for a random one
     * @throws IllegalStateException if the operator's code is too short, see {@link #validate(String)}
     */
    public synchronized void start(final boolean testStone, final boolean hasAccounts, final String configured) {
        if (testStone) {
            reset();
            return;
        }
        validate(configured);
        if (hasAccounts) {
            spend();
            return;
        }

        final byte[] code;
        if (configured != null) {
            typed = false;
            code = configured.trim().getBytes(StandardCharsets.UTF_8);
            LOGGER.warn("This stone has no accounts. The first request which claims it needs the claim code the operator set as {}; "
                    + "the claim makes its account the System Administrator, and ends the claim code.", ENV);
        } else {
            typed = true;
            final String generated = generate();
            code = normalize(generated).getBytes(StandardCharsets.UTF_8);
            LOGGER.warn("""
                    
                    ==============================================================================
                     THIS STONE HAS NOT BEEN CLAIMED YET.
                     The first account to claim it becomes its System Administrator, and the
                     request needs this one-time claim code (shown this once, kept in memory only):
                    
                         {}
                    
                     It ends at the claim, and a new one is made if the stone is started again
                     before it is claimed. To choose the code, set {} (16 characters or more).
                    ==============================================================================""", generated, ENV);
        }
        expected = code;
        state = State.ARMED;
    }

    /** Opens the claim, as it is on a test stone and where no stone was started. */
    public synchronized void reset() {
        clear();
        state = State.OPEN;
    }

    /** Ends the claim code: nothing claims the stone until it is started again. */
    public synchronized void spend() {
        clear();
        state = State.SPENT;
    }

    /**
     * The claim is made: the code ends, if there was one. An open gate (a test
     * stone) stays open.
     */
    public synchronized void consume() {
        if (state == State.ARMED) {
            spend();
        }
    }

    private void clear() {
        final byte[] old = expected;
        expected = null;
        if (old != null) {
            Arrays.fill(old, (byte) 0);
        }
    }

    /**
     * Whether a request which would claim the stone, with the given code, is
     * let through. The code is compared in constant time.
     *
     * @param presented The code of the request, or null
     * @return True if the claim may go on
     */
    public boolean permits(final String presented) {
        final State now = state;
        if (now == State.OPEN) {
            return true;
        }
        final byte[] wanted = expected;
        if ((now != State.ARMED) || (wanted == null) || (presented == null)) {
            return false;
        }
        final String given = typed ? normalize(presented) : presented.trim();

        return comparison.test(given.getBytes(StandardCharsets.UTF_8), wanted);
    }

    /**
     * Whether a code is needed to claim the stone, now.
     *
     * @return False on a test stone and where no stone was started
     */
    public boolean isRequired() {
        return state != State.OPEN;
    }

    private static String normalize(final String code) {
        final StringBuilder builder = new StringBuilder(code.length());
        for (final char c : code.toCharArray()) {
            if ((c != '-') && !Character.isWhitespace(c)) {
                builder.append(Character.toUpperCase(c));
            }
        }
        return builder.toString();
    }

    /** A random 128-bit code as base32 in groups of four, which is easy to type. */
    private static String generate() {
        final byte[] bytes = new byte[RANDOM_BYTES];
        new SecureRandom().nextBytes(bytes);
        final StringBuilder builder = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        int count = 0;
        for (final byte b : bytes) {
            buffer = (buffer << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                count = append(builder, ALPHABET.charAt((buffer >> (bits - 5)) & 31), count);
                bits -= 5;
            }
            buffer &= (1 << bits) - 1;
        }
        if (bits > 0) {
            append(builder, ALPHABET.charAt((buffer << (5 - bits)) & 31), count);
        }
        Arrays.fill(bytes, (byte) 0);
        return builder.toString();
    }

    private static int append(final StringBuilder builder, final char c, final int count) {
        if ((count > 0) && (count % GROUP == 0)) {
            builder.append('-');
        }
        builder.append(c);
        return count + 1;
    }
}
