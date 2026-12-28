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

import net.haugr.eds.core.exceptions.CryptoException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * <p>The seal of a row of the database which grants authority (a Member's role,
 * a Trustee's trust level, a setting): an HMAC-SHA512, cut to 32 bytes, with a
 * key which is derived from the MasterKey for this purpose alone
 * ({@link MasterKey#ROWS_LABEL}). Whoever writes to the database without the
 * MasterKey can't make a seal, so he can't raise a role, a trust level or a
 * setting, nor move the seal of one row to another.</p>
 *
 * <p>The seal is stored as text: {@code "1."}, the version of the MasterKey
 * which made it (digits, no leading zero), a dot, and the Base64 of the 32 bytes (with the padding, in no other spelling: a
 * seal which is spelled otherwise fails, so one seal has one text). The {@code 1} is the
 * version of the format, so a later format (more fields covered) can be told
 * from this one while the rows are sealed anew; the version of the MasterKey
 * is there so the rows which a replacement of the MasterKey has not reached
 * can be found by the database itself.</p>
 *
 * <p>What is sealed is the input of {@link Fields}: the table, then the
 * covered fields of the row in an order which the format fixes, each with its
 * type and length, so that two different rows never have the same input. The
 * first covered field of a row is its own internal ID ({@link #row}): the
 * other rows name it by that ID, so the contents of two rows can't be
 * exchanged, nor the IDs of two rows, without their seals failing.</p>
 *
 * <p>A seal has no freshness: it cannot tell a row from an older version of
 * itself, so a database writer can put an older valid row back (a limit of this
 * version; {@code SECURITY.md}, "What a database writer can
 * still do").</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RowSeal {

    /** The version of the format, the first part of a stored seal. */
    public static final int FORMAT = 1;
    /** What a stored seal starts with. */
    public static final String PREFIX = FORMAT + ".";

    private static final String ALGORITHM = "HmacSHA512";
    private static final byte[] MAGIC = "EDSROW".getBytes(StandardCharsets.US_ASCII);
    private static final int SEAL_BYTES = 32;
    /** Of a seal of two versions, what each of them makes. */
    private static final int HALF_BYTES = SEAL_BYTES / 2;
    // A version is two bytes: its digits are at most those of the largest.
    private static final int MAX_VERSION_DIGITS = Integer.toString(ValueSeal.MAX_VERSION).length();
    private static final int RADIX = 10;
    private static final byte TAG_NULL = 0;
    private static final byte TAG_TEXT = 1;
    private static final byte TAG_NUMBER = 2;
    private static final byte TAG_BYTES = 3;
    private static final byte TAG_TIME = 4;
    private static final byte TAG_FLAG = 5;
    private static final int LONG_BYTES = 8;
    private static final int BITS_PER_BYTE = 8;

    private RowSeal() {
        // Utility class
    }

    /**
     * The covered fields of one row, in the order which the format fixes.
     */
    public static final class Fields {

        private final ByteArrayOutputStream out = new ByteArrayOutputStream(256);

        private Fields(final String table) {
            out.writeBytes(MAGIC);
            out.write(FORMAT);
            text(table);
        }

        private Fields put(final byte tag, final byte[] payload) {
            out.write(tag);
            out.writeBytes(bigEndian(payload.length, Integer.BYTES));
            out.writeBytes(payload);
            return this;
        }

        private Fields absent() {
            return put(TAG_NULL, new byte[0]);
        }

        /**
         * Adds a text, as stored: no trimming, no case folding.
         *
         * @param value The text, or null
         * @return These fields
         */
        public Fields text(final String value) {
            return (value == null) ? absent() : put(TAG_TEXT, value.getBytes(StandardCharsets.UTF_8));
        }

        /**
         * Adds the name of an enumeration value.
         *
         * @param value The value, or null
         * @return These fields
         */
        public Fields name(final Enum<?> value) {
            return text((value == null) ? null : value.name());
        }

        /**
         * Adds a whole number.
         *
         * @param value The number, or null
         * @return These fields
         */
        public Fields number(final Long value) {
            return (value == null) ? absent() : put(TAG_NUMBER, bigEndian(value, LONG_BYTES));
        }

        /**
         * Adds bytes.
         *
         * @param value The bytes, or null
         * @return These fields
         */
        public Fields bytes(final byte[] value) {
            return (value == null) ? absent() : put(TAG_BYTES, value);
        }

        /**
         * Adds a point in time, as UTC seconds and nanoseconds: what is
         * stored is whole seconds, which is what every database keeps
         * exactly.
         *
         * @param value The time, or null
         * @return These fields
         */
        public Fields time(final LocalDateTime value) {
            if (value == null) {
                return absent();
            }
            final byte[] payload = new byte[LONG_BYTES + Integer.BYTES];
            System.arraycopy(bigEndian(value.toEpochSecond(ZoneOffset.UTC), LONG_BYTES), 0, payload, 0, LONG_BYTES);
            System.arraycopy(bigEndian(value.getNano(), Integer.BYTES), 0, payload, LONG_BYTES, Integer.BYTES);
            return put(TAG_TIME, payload);
        }

        /**
         * Adds a flag.
         *
         * @param value The flag
         * @return These fields
         */
        public Fields flag(final boolean value) {
            return put(TAG_FLAG, new byte[] { (byte) (value ? 1 : 0) });
        }

        /**
         * The input of the seal, as the format defines it.
         *
         * @return A copy of the input
         */
        public byte[] input() {
            return out.toByteArray();
        }

        private static byte[] bigEndian(final long value, final int length) {
            final byte[] bytes = new byte[length];
            for (int i = 0; i < length; i++) {
                bytes[length - 1 - i] = (byte) (value >>> (BITS_PER_BYTE * i));
            }
            return bytes;
        }
    }

    /**
     * Starts the fields of a sealed value which is no row of its own (the
     * manifest of the settings); a row starts with {@link #row}.
     *
     * @param table The name of the table, or of the value
     * @return The fields, to be filled in the order of the format
     */
    public static Fields of(final String table) {
        return new Fields(table);
    }

    /**
     * Starts the fields of a row: its table and its own internal ID, which
     * every seal of a row covers first. A row which isn't written yet has no
     * ID; its seal is made once it has one (see {@code Sealed}).
     *
     * @param table The name of the table
     * @param id    The internal ID of the row, null before it is written
     * @return The fields of the row, to be filled in the order of the format
     */
    public static Fields row(final String table, final Long id) {
        return new Fields(table).number(id);
    }

    /**
     * Seals a row.
     *
     * @param fields The covered fields of the row
     * @return The seal, to be stored with the row
     * @throws net.haugr.eds.core.exceptions.EDSException if EDS is locked
     */
    public static String sign(final Fields fields) {
        final MasterKey masterKey = MasterKey.getInstance();
        final MasterKey.Installed keys = masterKey.current();
        final int version = MasterKey.writeVersion(keys);
        final MasterKey.Material material = keys.material(version);
        if (material == null) {
            throw new CryptoException("The MasterKey version " + version + " is not loaded.");
        }

        return PREFIX + version + '.' + Base64.getEncoder().encodeToString(mac(material.rowKey(), fields.input()));
    }

    /**
     * Checks the stored seal of a row, in constant time, with the key of
     * the MasterKey version which the seal names. A seal which is empty, of
     * another format, of a version which isn't loaded, or not the canonical Base64 of 32 bytes is a seal
     * which fails.
     *
     * @param fields The covered fields of the row as they are stored
     * @param stored The stored seal
     * @return True if the seal is the seal of these fields
     * @throws net.haugr.eds.core.exceptions.EDSException if EDS is locked
     */
    public static boolean verify(final Fields fields, final String stored) {
        final MasterKey.Installed keys = MasterKey.getInstance().current();
        final int version = versionOf(stored);
        final MasterKey.Material material = (version < 0) ? null : keys.material(version);
        if ((version >= 0) && (material == null) && MasterKey.getInstance().lacksNewer(keys, version)) {
            // A seal (stored, as every seal is) of a newer version which the database has and this stone doesn't: see MasterKey.unavailable.
            throw MasterKey.getInstance().unavailable(keys, version, true);
        }
        // A seal with no key to check it is computed all the same, with the current one, so it fails after the same work.
        final byte[] key = (material != null) ? material.rowKey() : keys.material().rowKey();
        final byte[] expected = mac(key, fields.input());

        return (material != null) && MessageDigest.isEqual(expected, decode(stored));
    }

    /**
     * Seals fields with two versions of the MasterKey, so that who has only one of the keys can't make the seal. It has the form of
     * the other seals, names the newer version, and holds 16 bytes of each: first those of the older version.
     *
     * @param fields       The covered fields
     * @param older        The keys of the older version
     * @param newer        The keys of the newer version
     * @param newerVersion The newer version
     * @return The seal
     */
    public static String signWithBoth(final Fields fields, final MasterKey.Material older, final MasterKey.Material newer, final int newerVersion) {
        final byte[] both = Arrays.copyOf(mac(older.rowKey(), fields.input()), SEAL_BYTES);
        System.arraycopy(mac(newer.rowKey(), fields.input()), 0, both, HALF_BYTES, HALF_BYTES);

        return PREFIX + newerVersion + '.' + Base64.getEncoder().encodeToString(both);
    }

    /**
     * Whether the part of one of the two versions of such a seal holds, in constant time. It never throws for what is stored,
     * and never locks the stone.
     *
     * @param fields   The covered fields as they are stored
     * @param stored   The stored seal
     * @param ofNewer  True for the part of the newer version, false for that of the older one
     * @param material The keys of that version
     * @return True if the part is the one which the keys make of these fields
     */
    public static boolean holdsPart(final Fields fields, final String stored, final boolean ofNewer, final MasterKey.Material material) {
        final byte[] both = (versionOf(stored) < 0) ? new byte[0] : decode(stored);
        final int from = ofNewer ? HALF_BYTES : 0;

        return (both.length == SEAL_BYTES)
                && MessageDigest.isEqual(Arrays.copyOf(mac(material.rowKey(), fields.input()), HALF_BYTES), Arrays.copyOfRange(both, from, from + HALF_BYTES));
    }

    /**
     * The version of the MasterKey which made a stored seal. A seal has one
     * spelling: {@code "1."}, the version as the digits of a number from 1 to
     * 65535 without a leading zero, and a dot. The text after the dot is not
     * looked at here.
     *
     * @param stored The stored seal
     * @return The version, or -1 if the text is not a seal of this format
     */
    public static int versionOf(final String stored) {
        if ((stored == null) || !stored.startsWith(PREFIX)) {
            return -1;
        }
        final int dot = stored.indexOf('.', PREFIX.length());
        final int digits = dot - PREFIX.length();
        if ((digits < 1) || (digits > MAX_VERSION_DIGITS) || (stored.charAt(PREFIX.length()) == '0')) {
            return -1;
        }
        final int version = numberOf(stored, PREFIX.length(), dot);

        return (version > ValueSeal.MAX_VERSION) ? -1 : version;
    }

    /** The number of the digits in a text, -1 if there is another character among them. */
    private static int numberOf(final String text, final int from, final int to) {
        int number = 0;
        for (int i = from; i < to; i++) {
            final char digit = text.charAt(i);
            if ((digit < '0') || (digit > '9')) {
                return -1;
            }
            number = number * RADIX + (digit - '0');
        }

        return number;
    }

    /**
     * The MAC bytes of a stored seal which names a version. Only the one spelling of 32 bytes counts: what is not
     * canonical Base64 (no padding, bits which no byte holds) gives no bytes, which no MAC equals.
     */
    private static byte[] decode(final String stored) {
        final String text = stored.substring(stored.indexOf('.', PREFIX.length()) + 1);
        try {
            final byte[] bytes = Base64.getDecoder().decode(text);
            return ((bytes.length == SEAL_BYTES) && Base64.getEncoder().encodeToString(bytes).equals(text)) ? bytes : new byte[0];
        } catch (IllegalArgumentException _) {
            return new byte[0];
        }
    }

    private static byte[] mac(final byte[] key, final byte[] input) {
        try {
            final Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return Arrays.copyOf(mac.doFinal(input), SEAL_BYTES);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new CryptoException(e);
        }
    }
}
