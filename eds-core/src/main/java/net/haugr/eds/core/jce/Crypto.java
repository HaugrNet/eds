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

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.KeySpec;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.LongAdder;
import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.KDF;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.NoSuchPaddingException;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.source.RequestSource;

/**
 * <p>This library contains all the Cryptographic Operations, needed for EDS to
 * support the features required. JCA, Java Cryptography Architecture, contains
 * all the features needed and is flexible enough that it can be extended by
 * providing different vendors - which will then allow using stronger encryption
 * if needed.</p>
 *
 * <p>EDS uses two (three) types of Encryption. Symmetric Encryption of all the
 * actual Data to be shared and Asymmetric Encryption to storing the Symmetric
 * keys. Additionally, all Private Keys are stored encrypted, and a Key is
 * derived (using PBKDF2) from the Credentials to unlock it.</p>
 *
 * <p>The default Algorithms and Key sizes have been chosen, so they will work
 * with a standard Java 8 (build 161+) installation, these uses the maximum key
 * size allowed, if an older Java is used, then either install the Java 8
 * Security extension from Oracle or change the default configuration of EDS
 * accordingly.</p>
 *
 * <p>Although Cryptography is the cornerstone of the EDS, there are no attempts
 * made towards creating or inventing various Algorithms. The risk of making
 * mistakes is too high. Instead, the EDS relies on the wisdom and maturity of
 * existing JCE implementations in Java.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class Crypto {

    private static final String HMAC_ALGORITHM = "HmacSHA512";
    private static final String HKDF_ALGORITHM = "HKDF-SHA512";
    private static final int DERIVED_KEY_BYTES = 32;
    // Counts the PBKDF2 derivations, so tests can prove that requests with a
    // Session don't run PBKDF2 (DATA.md, "The keys").
    private static final LongAdder PASSWORD_KEY_DERIVATIONS = new LongAdder();
    // The same, for the calling thread, as the tests of one JVM run beside
    // each other (an unknown name derives a key too).
    private static final ThreadLocal<long[]> THREAD_DERIVATIONS = ThreadLocal.withInitial(() -> new long[2]);
    private static final byte LABEL_SEPARATOR = 0;

    private final MasterKey masterKey;
    private final Settings settings;
    private final PassphraseLimit passphraseLimit;

    public Crypto(final Settings settings) {
        this(settings, PassphraseLimit.SHARED);
    }

    Crypto(final Settings settings, final PassphraseLimit passphraseLimit) {
        masterKey = MasterKey.getInstance();
        this.settings = settings;
        this.passphraseLimit = passphraseLimit;
    }

    // =========================================================================
    // Public Methods to generate Keys
    // =========================================================================

    /**
     * <p>Converts the given Salted Password to a Key, which can be used for the
     * initial Cryptographic Operations. With the help of the PBKDF2 algorithm,
     * it creates a symmetric Key over 'n' iterations, where 'n' is configurable
     * as it may be required to have stronger checks. However, for the Key to be
     * of a good enough Quality, it should be having a length of at least 16
     * characters and the same applies to the Salt.</p>
     *
     * @param algorithm PBE Algorithm to generate Account Symmetric Key
     * @param secret    Provided Passphrase or Secret
     * @param salt       Member-specific random Salt
     * @param iterations PBKDF2 iterations: those of the Member's account, or
     *                   the current setting for a new passphrase
     * @return Symmetric Key
     * @throws CryptoException if an error occurred
     */
    public SecretEDSKey generatePasswordKey(final KeyAlgorithm algorithm, final byte[] secret, final byte[] salt, final int iterations) {
        // Only so many at once, as each costs about a fifth of a CPU-second;
        // beyond them, the request is answered as busy. A request
        // which took its place already keeps it.
        try (var _ = passphrasePlace()) {
            return derivePasswordKey(algorithm, secret, salt, iterations);
        }
    }

    private static SecretEDSKey derivePasswordKey(final KeyAlgorithm algorithm, final byte[] secret, final byte[] salt, final int iterations) {
        try {
            PASSWORD_KEY_DERIVATIONS.increment();
            THREAD_DERIVATIONS.get()[0]++;
            THREAD_DERIVATIONS.get()[1] += iterations;
            final char[] extendedSecret = generateSecretChars(secret);

            final SecretKeyFactory factory = SecretKeyFactory.getInstance(algorithm.getTransformationValue());
            final KeySpec spec = new PBEKeySpec(extendedSecret, salt, iterations, algorithm.getLength());
            Arrays.fill(extendedSecret, (char) 0);
            final SecretKey tmpKey = factory.generateSecret(spec);
            final SecretKey secretKey = new SecretKeySpec(tmpKey.getEncoded(), algorithm.getName());

            return new SecretEDSKey(algorithm.getDerived(), secretKey);
        } catch (IllegalArgumentException | NoSuchAlgorithmException | InvalidKeySpecException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * Takes a place to check a passphrase, for a request which
     * looks the account up and checks the passphrase within it; the
     * derivation then takes no second one.
     *
     * @return The place, to close when the passphrase is checked
     * @throws net.haugr.eds.core.exceptions.EDSException with SERVICE_BUSY, if no place came free in time
     */
    public PassphraseLimit.Place passphrasePlace() {
        return passphraseLimit.take(settings.getAuthConcurrentPassphrases(), settings.getAuthPassphraseWaitMillis(), RequestSource.current(),
                settings.getAuthSourceShare());
    }

    /**
     * The chars which PBKDF2 gets for a passphrase. A passphrase is
     * text in UTF-8, which is normalised to NFKC (NIST SP 800-63B), so the same
     * passphrase typed on another system (an accent as one character or as a
     * letter and a combining mark, a full width letter) opens the same
     * account; the JCE encodes the chars as UTF-8, so the input is the one any
     * implementation of PBKDF2 over the NFKC text gives, and for ASCII, the
     * passphrase itself. A secret which is no UTF-8 is binary and is taken as
     * it is, one char per byte, as the strength check allows such a secret.
     *
     * <p>The chars are not made over a String, which couldn't be wiped
     * afterwards, unless the text is not normalised already (the passphrase has
     * a character which NFKC changes), when the normaliser's String lives till
     * the garbage collection.</p>
     */
    static char[] generateSecretChars(final byte[] secret) {
        // A UTF-8 text never has more chars than bytes.
        final CharBuffer decoded = CharBuffer.allocate(secret.length);
        try {
            if (!decodeUtf8(secret, decoded)) {
                final char[] chars = new char[secret.length];
                for (int i = 0; i < secret.length; i++) {
                    chars[i] = (char) secret[i];
                }

                return chars;
            }
            decoded.flip();
            final char[] text = new char[decoded.remaining()];
            decoded.get(text);
            if (Normalizer.isNormalized(CharBuffer.wrap(text), Normalizer.Form.NFKC)) {
                return text;
            }
            final char[] normalised = Normalizer.normalize(CharBuffer.wrap(text), Normalizer.Form.NFKC).toCharArray();
            Arrays.fill(text, (char) 0);

            return normalised;
        } finally {
            Arrays.fill(decoded.array(), (char) 0);
        }
    }

    /**
     * Tells if a passphrase has a code point which the Unicode version of this runtime doesn't assign. The normal form of an
     * assigned one never changes, but a later version may give this one a form, and the same passphrase then derives another
     * key. A secret which is no UTF-8 is not normalised, so it has none. The secret is not changed, the copy made here is wiped.
     *
     * @param secret The secret, not null
     * @return True if one of its code points is not assigned
     */
    public static boolean hasUnassignedCharacter(final byte[] secret) {
        final CharBuffer decoded = CharBuffer.allocate(secret.length);
        final boolean unassigned = decodeUtf8(secret, decoded) && !decoded.flip().codePoints().allMatch(Character::isDefined);
        Arrays.fill(decoded.array(), (char) 0);

        return unassigned;
    }

    /**
     * Tells if two secrets are the same passphrase for the stretch: both are
     * taken as {@link #generateSecretChars} takes them, so two secrets are the
     * same exactly when they derive the same key from any salt (equal after
     * NFKC, or equal binary). The inputs are not changed or wiped; the char
     * copies made here are wiped. Not constant time.
     *
     * @param first  The first secret, not null
     * @param second The second secret, not null
     * @return True if they are the same secret
     * @throws NullPointerException if either is null (the caller checks)
     */
    public static boolean sameSecret(final byte[] first, final byte[] second) {
        final char[] firstChars = generateSecretChars(first);
        char[] secondChars = null;
        try {
            secondChars = generateSecretChars(second);

            return Arrays.equals(firstChars, secondChars);
        } finally {
            Arrays.fill(firstChars, (char) 0);
            if (secondChars != null) {
                Arrays.fill(secondChars, (char) 0);
            }
        }
    }

    /** Decodes strict UTF-8 into the buffer; false if the bytes are no UTF-8. No exception, which would be one more place to hold on to the secret. */
    private static boolean decodeUtf8(final byte[] secret, final CharBuffer decoded) {
        return !StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(secret), decoded, true)
                .isError();
    }

    /**
     * Returns the number of PBKDF2 derivations made since the start.
     *
     * @return Number of PBKDF2 derivations
     */
    public static long passwordKeyDerivations() {
        return PASSWORD_KEY_DERIVATIONS.sum();
    }

    /**
     * Returns the number of PBKDF2 derivations made by the calling thread
     * since the last call, and starts the count anew.
     *
     * @return Number of PBKDF2 derivations of this thread
     */
    public static long takePasswordKeyDerivationsOfThisThread() {
        final long derived = THREAD_DERIVATIONS.get()[0];
        THREAD_DERIVATIONS.remove();
        return derived;
    }

    /**
     * Returns the PBKDF2 iterations of all derivations made by the calling
     * thread since the last call of this or of
     * {@link #takePasswordKeyDerivationsOfThisThread()}, and starts the
     * count anew.
     *
     * @return Sum of the iterations of this thread's derivations
     */
    public static long takePasswordIterationsOfThisThread() {
        final long iterations = THREAD_DERIVATIONS.get()[1];
        THREAD_DERIVATIONS.remove();
        return iterations;
    }

    public static SecretEDSKey generateSymmetricKey(final KeyAlgorithm algorithm) {
        try {
            final KeyGenerator generator = KeyGenerator.getInstance(algorithm.getName(), algorithm.getProvider());
            generator.init(algorithm.getLength());
            final SecretKey key = generator.generateKey();

            return new SecretEDSKey(algorithm, key);
        } catch (IllegalArgumentException | NoSuchAlgorithmException | NoSuchProviderException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * Makes the checksum of encrypted content with the hash algorithm of the
     * settings, which is read once. The result carries the algorithm, see
     * {@link Checksum}.
     *
     * @param bytes The encrypted content
     * @return The checksum as it is stored, {@code <algorithm>:<Base64 digest>}
     */
    public String generateChecksum(final byte[] bytes) {
        try {
            return generateChecksum(bytes, settings.getHashAlgorithm());
        } catch (IllegalArgumentException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * Makes the checksum of encrypted content with the given algorithm, as
     * a stored checksum is checked with the algorithm it names.
     *
     * @param bytes     The encrypted content
     * @param algorithm The hash algorithm
     * @return The checksum as it is stored, {@code <algorithm>:<Base64 digest>}
     */
    public static String generateChecksum(final byte[] bytes, final HashAlgorithm algorithm) {
        try {
            return Checksum.format(algorithm, MessageDigest.getInstance(algorithm.getAlgorithm()).digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new CryptoException(e);
        }
    }

    // =========================================================================
    // Standard Cryptographic Operations; HMAC, Encrypt & Decrypt
    // =========================================================================

    /**
     * <p>Generates a keyed lookup token, HMAC-SHA512, for the given value.
     * The HMAC key is the MasterKey's {@value MasterKey#HMAC_LABEL} subkey,
     * and the label separates the purposes, so a token for one purpose can't
     * be used for another. Used for values which must be found again, but not
     * be readable from the database, such as invitation tokens and sessions.</p>
     *
     * <p>As the key is derived from the MasterKey, all tokens become void if
     * the MasterKey changes.</p>
     *
     * @param label Purpose of the token, e.g. "eds/invitation"
     * @param value The value to generate the token for
     * @return Base64 encoded HMAC-SHA512 of label and value
     */
    public String hmacWithMasterKey(final String label, final byte[] value) {
        return Base64.getEncoder().encodeToString(hmacBytesWithMasterKey(label, value));
    }

    /**
     * Same as {@link #hmacWithMasterKey(String, byte[])}, returning the raw
     * HMAC bytes.
     *
     * @param label Purpose of the token
     * @param value The value to generate the token for
     * @return HMAC-SHA512 of label and value
     */
    public byte[] hmacBytesWithMasterKey(final String label, final byte[] value) {
        try {
            final Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(masterKey.getHmacKey(), HMAC_ALGORITHM));
            mac.update(stringToBytes(label));
            mac.update(LABEL_SEPARATOR);

            return mac.doFinal(value);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * <p>Seals the value under the MasterKey (see {@link ValueSeal}): with a
     * subkey of its own, which comes from the purpose key of the current
     * MasterKey version, a random salt and the given AAD, which names the
     * place of the value. The version is part of the sealed value. Two
     * seals of the same value never give the same result.</p>
     *
     * @param aad   Additional authenticated data, binding the value to its use and its place
     * @param value The value to protect
     * @return Base64 encoded format, version, salt, ciphertext and tag
     */
    public String sealWithMasterKey(final String aad, final byte[] value) {
        final byte[] sealed = masterKey.seal(MasterKey.Purpose.VALUES, stringToBytes(aad), value);
        return Base64.getEncoder().encodeToString(sealed);
    }

    /**
     * Reverses {@link #sealWithMasterKey(String, byte[])}, with the MasterKey
     * version which sealed the value. Fails if the AAD, the MasterKey or the
     * format differ, or if the value was sealed by a version which isn't
     * loaded.
     *
     * @param aad    Additional authenticated data, as given when sealing
     * @param sealed Base64 encoded sealed value
     * @return The protected value
     */
    public byte[] openWithMasterKey(final String aad, final String sealed) {
        return openWithMasterKey(aad, sealed, true);
    }

    /**
     * Opens a value which {@link #sealWithMasterKey(String, byte[])} sealed and which a client brought back (a token):
     * as {@link #openWithMasterKey(String, String)}, but a version which isn't loaded here is only a bad value, as
     * nobody vouches for what a client sends; only what the stone reads from its database can lock it (see
     * {@link MasterKey}).
     *
     * @param aad    Additional authenticated data, as given when sealing
     * @param sealed Base64 encoded sealed value
     * @return The protected value
     */
    public byte[] openGivenWithMasterKey(final String aad, final String sealed) {
        return openWithMasterKey(aad, sealed, false);
    }

    private byte[] openWithMasterKey(final String aad, final String sealed, final boolean stored) {
        try {
            return masterKey.open(MasterKey.Purpose.VALUES, stringToBytes(aad), Base64.getDecoder().decode(sealed), stored);
        } catch (IllegalArgumentException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * Seals a value which is sealed under the MasterKey anew: opens it with the version which sealed it and seals
     * it again, for the same place, with the version which seals what is written on this thread (which is another
     * one while the stored values are sealed anew, see {@link MasterKey#sealingWith}).
     *
     * @param aad    Additional authenticated data, as given when sealing
     * @param sealed Base64 encoded sealed value
     * @return The value sealed anew
     */
    public String rewrapWithMasterKey(final String aad, final String sealed) {
        final byte[] plain = openWithMasterKey(aad, sealed);
        try {
            return sealWithMasterKey(aad, plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    /**
     * <p>AES-GCM encryption with an explicit nonce and AAD. The caller is
     * responsible for never reusing a nonce with the same key.</p>
     *
     * @param key   Symmetric Key
     * @param nonce 96-bit nonce
     * @param aad   Additional authenticated data, may be empty
     * @param plain Plaintext
     * @return Ciphertext with the authentication tag appended
     */
    public static byte[] seal(final SecretEDSKey key, final Nonce nonce, final byte[] aad, final byte[] plain) {
        try {
            final Cipher cipher = prepareGcmCipher(key, nonce, Cipher.ENCRYPT_MODE);
            cipher.updateAAD(aad);
            return cipher.doFinal(plain);
        } catch (BadPaddingException | IllegalBlockSizeException | NoSuchPaddingException | NoSuchAlgorithmException | InvalidAlgorithmParameterException | InvalidKeyException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * Reverses {@link #seal(SecretEDSKey, Nonce, byte[], byte[])}, and
     * verifies the authentication tag.
     *
     * @param key        Symmetric Key
     * @param nonce      96-bit nonce, as used when sealing
     * @param aad        Additional authenticated data, as used when sealing
     * @param ciphertext Ciphertext with the authentication tag
     * @return Plaintext
     */
    public static byte[] open(final SecretEDSKey key, final Nonce nonce, final byte[] aad, final byte[] ciphertext) {
        try {
            final Cipher cipher = prepareGcmCipher(key, nonce, Cipher.DECRYPT_MODE);
            cipher.updateAAD(aad);
            return cipher.doFinal(ciphertext);
        } catch (BadPaddingException | IllegalBlockSizeException | NoSuchPaddingException | NoSuchAlgorithmException | InvalidAlgorithmParameterException | InvalidKeyException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * Seals with a random nonce, which is prepended to the result.
     *
     * @param key   Symmetric Key
     * @param aad   Additional authenticated data
     * @param plain Plaintext
     * @return Nonce followed by ciphertext and tag
     */
    public static byte[] seal(final SecretEDSKey key, final byte[] aad, final byte[] plain) {
        final Nonce nonce = Nonce.random();
        final byte[] ciphertext = seal(key, nonce, aad, plain);
        final byte[] result = new byte[Constants.GCM_NONCE_BYTES + ciphertext.length];
        System.arraycopy(nonce.getBytes(), 0, result, 0, Constants.GCM_NONCE_BYTES);
        System.arraycopy(ciphertext, 0, result, Constants.GCM_NONCE_BYTES, ciphertext.length);

        return result;
    }

    /**
     * Reverses {@link #seal(SecretEDSKey, byte[], byte[])}.
     *
     * @param key    Symmetric Key
     * @param aad    Additional authenticated data
     * @param sealed Nonce followed by ciphertext and tag
     * @return Plaintext
     */
    public static byte[] open(final SecretEDSKey key, final byte[] aad, final byte[] sealed) {
        if ((sealed == null) || (sealed.length < Constants.GCM_NONCE_BYTES)) {
            throw new CryptoException("The sealed value is too short.");
        }
        final Nonce nonce = Nonce.of(Arrays.copyOf(sealed, Constants.GCM_NONCE_BYTES));
        final byte[] ciphertext = Arrays.copyOfRange(sealed, Constants.GCM_NONCE_BYTES, sealed.length);

        return open(key, nonce, aad, ciphertext);
    }

    private static Cipher prepareGcmCipher(final SecretEDSKey key, final Nonce nonce, final int mode)
            throws NoSuchPaddingException, NoSuchAlgorithmException, InvalidAlgorithmParameterException, InvalidKeyException {
        if (key.getAlgorithm().getType() != KeyAlgorithm.Type.SYMMETRIC) {
            throw new CryptoException("Cannot prepare Cipher for this Algorithm Type " + key.getAlgorithm().getType() + '.');
        }

        final Cipher cipher = Cipher.getInstance(key.getAlgorithm().getTransformationValue());
        cipher.init(mode, key.getKey(), new GCMParameterSpec(Constants.GCM_TAG_BITS, nonce.getBytes()));

        return cipher;
    }

    // =========================================================================
    // Member Keys & Circle Keys
    // =========================================================================

    /**
     * <p>Protects the Member's private keys with two layers (DATA.md, "Stored
     * values of a Member"): the inner layer with the given key (password key or
     * session key), the outer layer with the MasterKey. Without the MasterKey, a
     * copy of the database gives nothing to test password guesses against.</p>
     *
     * @param innerKey Password or Session Key
     * @param innerAad AAD of the inner layer
     * @param outerAad AAD of the outer (MasterKey) layer
     * @param keyPair  The Member's keys
     * @return Armored, double wrapped private keys
     */
    public String protectPrivateKeys(final SecretEDSKey innerKey, final byte[] innerAad, final String outerAad, final MemberKeyPair keyPair) {
        final byte[] privateBytes = keyPair.privateBytes();
        final byte[] inner = seal(innerKey, innerAad, privateBytes);
        Arrays.fill(privateBytes, (byte) 0);

        return sealWithMasterKey(outerAad, inner);
    }

    /**
     * Reverses {@link #protectPrivateKeys(SecretEDSKey, byte[], String, MemberKeyPair)}.
     *
     * @param innerKey   Password or Session Key
     * @param innerAad   AAD of the inner layer
     * @param outerAad   AAD of the outer (MasterKey) layer
     * @param publicKeys The Member's public keys
     * @param protectedKeys Armored, double wrapped private keys
     * @return The Member's keys
     */
    public MemberKeyPair openPrivateKeys(final SecretEDSKey innerKey, final byte[] innerAad, final String outerAad, final MemberKeyPair.Public publicKeys, final String protectedKeys) {
        final byte[] inner = openWithMasterKey(outerAad, protectedKeys);
        final byte[] privateBytes = open(innerKey, innerAad, inner);
        final MemberKeyPair keyPair = MemberKeyPair.of(publicKeys, privateBytes);
        Arrays.fill(privateBytes, (byte) 0);

        return keyPair;
    }

    /**
     * Wraps a Circle key to a Member's public keys, using the hybrid KEM.
     *
     * @param recipient The Member's public keys
     * @param aad       AAD, binding the Circle key to its use
     * @param circleKey The Circle key
     * @return Armored, wrapped Circle key
     */
    public static String wrapCircleKey(final MemberKeyPair.Public recipient, final byte[] aad, final SecretEDSKey circleKey) {
        final byte[] encoded = circleKey.getEncoded();
        final byte[] wrapped = HybridKem.wrap(recipient, aad, encoded);
        Arrays.fill(encoded, (byte) 0);

        return Base64.getEncoder().encodeToString(wrapped);
    }

    /**
     * Unwraps a Circle key, wrapped to the Member's keys.
     *
     * @param algorithm        Algorithm of the Circle key
     * @param own              The Member's keys
     * @param aad              AAD, as used when wrapping
     * @param armoredCircleKey Armored, wrapped Circle key
     * @return The Circle key
     */
    public static SecretEDSKey unwrapCircleKey(final KeyAlgorithm algorithm, final MemberKeyPair own, final byte[] aad, final String armoredCircleKey) {
        try {
            final byte[] raw = HybridKem.unwrap(own, aad, Base64.getDecoder().decode(armoredCircleKey));
            final SecretKey key = new SecretKeySpec(raw, algorithm.getName());
            Arrays.fill(raw, (byte) 0);

            return new SecretEDSKey(algorithm, key);
        } catch (IllegalArgumentException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * Derives a key from a high-entropy secret with HKDF-SHA512, e.g. the
     * Session key from a Session token (DATA.md, "The keys"). Unlike PBKDF2, this
     * is cheap, so it may run on every request.
     *
     * @param secret High-entropy secret, at least 256 bits
     * @param salt   HKDF salt
     * @param info   HKDF info, binding the key to its use
     * @return AES-256-GCM key
     */
    public static SecretEDSKey deriveKey(final byte[] secret, final byte[] salt, final byte[] info) {
        try {
            final byte[] derived = KDF.getInstance(HKDF_ALGORITHM).deriveData(HKDFParameterSpec.ofExtract()
                    .addIKM(secret)
                    .addSalt(salt)
                    .thenExpand(info, DERIVED_KEY_BYTES));
            final KeyAlgorithm algorithm = KeyAlgorithm.AES_GCM_256;
            final SecretEDSKey key = new SecretEDSKey(algorithm, new SecretKeySpec(derived, algorithm.getName()));
            Arrays.fill(derived, (byte) 0);

            return key;
        } catch (NoSuchAlgorithmException | InvalidAlgorithmParameterException e) {
            throw new CryptoException(e);
        }
    }

    /**
     * A fingerprint of a text, to bind a key or a value to another text
     * without carrying it: SHA-256 of the UTF-8 bytes, Base64 encoded.
     *
     * @param text The text
     * @return The fingerprint
     */
    public static String fingerprint(final String text) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(stringToBytes(text)));
        } catch (NoSuchAlgorithmException e) {
            throw new CryptoException(e);
        }
    }

    public static byte[] stringToBytes(final String string) {
        return string.getBytes(Settings.getCharset());
    }

    public static String bytesToString(final byte[] bytes) {
        return new String(bytes, Settings.getCharset());
    }
}
