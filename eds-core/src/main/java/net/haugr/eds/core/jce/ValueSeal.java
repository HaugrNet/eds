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

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.InvalidAlgorithmParameterException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.KDF;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.exceptions.CryptoException;

/**
 * <p>The format of a value which is sealed under the MasterKey. Every value
 * gets a key of its own: HKDF-SHA512 with the purpose key of the MasterKey as
 * its input, a random 16 byte salt (which is stored in the value) and the
 * label of the purpose, the key version and the place of the value
 * ({@code aad}) as its info. The AES-256-GCM key and nonce both come from
 * that, so no key ever meets the limit of random nonces, and a value which
 * is moved to another place does not open: its key is another.</p>
 *
 * <pre>
 *   format (1 byte, 0x01) | key version (2 bytes, big endian) | salt (16 bytes) | ciphertext | tag (16 bytes)
 * </pre>
 *
 * <p>The format and the version are the first three bytes, so the first four
 * characters of the Base64 of a value tell the version which sealed it. The
 * same bytes are authenticated: GCM holds to them, and to the {@code aad}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ValueSeal {

    /** The one format there is. */
    static final int FORMAT = 1;
    static final int HEADER_BYTES = 3;
    static final int SALT_BYTES = 16;
    /** The most versions: a version is two bytes. */
    static final int MAX_VERSION = 0xFFFF;

    private static final String HKDF_ALGORITHM = "HKDF-SHA512";
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final int BYTE_MASK = 0xFF;
    private static final int BYTE_BITS = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private ValueSeal() {
        // Utility class
    }

    /**
     * Seals a value.
     *
     * @param purposeKey The purpose key of the MasterKey version
     * @param label      The label of the purpose, part of the info of the subkey
     * @param version    The version of the MasterKey
     * @param aad        The place of the value: its subkey and its seal both hold to it
     * @param plain      The value
     * @return The sealed value
     */
    static byte[] seal(final byte[] purposeKey, final String label, final int version, final byte[] aad, final byte[] plain) {
        if ((version < 0) || (version > MAX_VERSION)) {
            throw new CryptoException("The MasterKey version " + version + " can't be sealed with.");
        }
        final byte[] header = header(version);
        final byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        final byte[] derived = subkey(purposeKey, salt, label, version, aad);
        final byte[] ciphertext;
        try {
            ciphertext = Crypto.seal(keyOf(derived), nonceOf(derived), authenticated(header, aad), plain);
        } finally {
            Arrays.fill(derived, (byte) 0);
        }
        final byte[] out = new byte[HEADER_BYTES + SALT_BYTES + ciphertext.length];
        System.arraycopy(header, 0, out, 0, HEADER_BYTES);
        System.arraycopy(salt, 0, out, HEADER_BYTES, SALT_BYTES);
        System.arraycopy(ciphertext, 0, out, HEADER_BYTES + SALT_BYTES, ciphertext.length);

        return out;
    }

    /**
     * Opens a value. The version of the value is read with {@link #versionOf}
     * first, to find the purpose key which is given here.
     *
     * @param purposeKey The purpose key of the version which sealed the value
     * @param label      The label of the purpose
     * @param aad        The place of the value, as given when it was sealed
     * @param sealed     The sealed value
     * @return The value
     * @throws CryptoException if the value was not sealed for this place with this key
     */
    static byte[] open(final byte[] purposeKey, final String label, final byte[] aad, final byte[] sealed) {
        final int version = versionOf(sealed);
        final byte[] salt = Arrays.copyOfRange(sealed, HEADER_BYTES, HEADER_BYTES + SALT_BYTES);
        final byte[] derived = subkey(purposeKey, salt, label, version, aad);
        try {
            return Crypto.open(keyOf(derived), nonceOf(derived), authenticated(Arrays.copyOf(sealed, HEADER_BYTES), aad),
                    Arrays.copyOfRange(sealed, HEADER_BYTES + SALT_BYTES, sealed.length));
        } finally {
            Arrays.fill(derived, (byte) 0);
        }
    }

    /**
     * The version which sealed a value, and a check of its form.
     *
     * @param sealed The sealed value
     * @return The version of the MasterKey
     * @throws CryptoException if the value is too short, or of a format which isn't known
     */
    static int versionOf(final byte[] sealed) {
        if ((sealed == null) || (sealed.length < HEADER_BYTES + SALT_BYTES + TAG_BYTES)) {
            throw new CryptoException("The sealed value is too short.");
        }
        if ((sealed[0] & BYTE_MASK) != FORMAT) {
            throw new CryptoException("The sealed value is of an unknown format.");
        }

        return ((sealed[1] & BYTE_MASK) << BYTE_BITS) | (sealed[2] & BYTE_MASK);
    }

    private static byte[] header(final int version) {
        return new byte[] { (byte) FORMAT, (byte) (version >>> BYTE_BITS), (byte) version };
    }

    private static byte[] authenticated(final byte[] header, final byte[] aad) {
        final byte[] result = Arrays.copyOf(header, header.length + aad.length);
        System.arraycopy(aad, 0, result, header.length, aad.length);

        return result;
    }

    // The key and the nonce of one value: 44 bytes of HKDF output.
    private static byte[] subkey(final byte[] purposeKey, final byte[] salt, final String label, final int version, final byte[] aad) {
        final ByteArrayOutputStream info = new ByteArrayOutputStream();
        info.writeBytes(label.getBytes(StandardCharsets.UTF_8));
        info.write(0);
        info.write(version >>> BYTE_BITS);
        info.write(version);
        info.write(0);
        info.writeBytes(aad);
        try {
            final KDF hkdf = KDF.getInstance(HKDF_ALGORITHM);

            return hkdf.deriveData(HKDFParameterSpec.ofExtract()
                    .addIKM(purposeKey)
                    .addSalt(salt)
                    .thenExpand(info.toByteArray(), KEY_BYTES + NONCE_BYTES));
        } catch (NoSuchAlgorithmException | InvalidAlgorithmParameterException e) {
            throw new CryptoException(e.getMessage(), e);
        }
    }

    private static SecretEDSKey keyOf(final byte[] derived) {
        final KeyAlgorithm algorithm = KeyAlgorithm.AES_GCM_256;

        return new SecretEDSKey(algorithm, new SecretKeySpec(Arrays.copyOf(derived, KEY_BYTES), algorithm.getName()));
    }

    private static Nonce nonceOf(final byte[] derived) {
        return Nonce.of(Arrays.copyOfRange(derived, KEY_BYTES, KEY_BYTES + NONCE_BYTES));
    }
}
