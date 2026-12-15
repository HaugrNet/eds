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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * Testing the simple Cryptographic Operations.
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class CryptoTest extends DatabaseSetup {

    @Test
    void testGCM256Encryption() {
        final String clearText = "This is just an example";

        final KeyAlgorithm algorithm = KeyAlgorithm.AES_GCM_256;
        final SecretEDSKey key = Crypto.generateSymmetricKey(algorithm);
        final Nonce nonce = Nonce.random();
        final byte[] aad = Crypto.stringToBytes("test/aad");

        final byte[] clearTextBytes = Crypto.stringToBytes(clearText);
        final byte[] encryptedBytes = Crypto.seal(key, nonce, aad, clearTextBytes);
        final byte[] decryptedBytes = Crypto.open(key, nonce, aad, encryptedBytes);
        final String decrypted = Crypto.bytesToString(decryptedBytes);

        assertEquals(clearText, decrypted);
    }

    /**
     * A value which doesn't open fails with the fixed text of EDS, which is what the client is told; the text of the
     * JCE ("Tag mismatch") stays with the cause, for the log. Fails without the change, as the text of the JCE was the
     * message.
     */
    @Test
    void testAFailureOfTheJceIsToldWithTheTextOfEds() {
        final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
        final SecretEDSKey other = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
        final Nonce nonce = Nonce.random();
        final byte[] aad = Crypto.stringToBytes("test/aad");
        final byte[] sealed = Crypto.seal(key, nonce, aad, Crypto.stringToBytes("sealed"));

        final EDSException failed = assertThrows(EDSException.class, () -> Crypto.open(other, nonce, aad, sealed));
        assertEquals(ReturnCode.CRYPTO_ERROR, failed.getReturnCode());
        assertEquals(net.haugr.eds.core.exceptions.CryptoException.FAILED, failed.getMessage());
        assertInstanceOf(javax.crypto.AEADBadTagException.class, failed.getCause());
    }

    @Test
    void testSealingTwiceGivesDifferentResults() {
        final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
        final byte[] aad = Crypto.stringToBytes("test/aad");
        final byte[] plain = Crypto.stringToBytes("The same value");

        final byte[] first = Crypto.seal(key, aad, plain);
        final byte[] second = Crypto.seal(key, aad, plain);
        assertFalse(Arrays.equals(first, second));
        assertArrayEquals(plain, Crypto.open(key, aad, first));
        assertArrayEquals(plain, Crypto.open(key, aad, second));
    }

    @Test
    void testOpenWithWrongAadFails() {
        final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
        final byte[] sealed = Crypto.seal(key, Crypto.stringToBytes("member|1"), Crypto.stringToBytes("secret"));
        final byte[] otherAad = Crypto.stringToBytes("member|2");

        final EDSException cause = assertThrows(EDSException.class, () -> Crypto.open(key, otherAad, sealed));
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
    }

    @Test
    void testOpenWithTamperedCiphertextFails() {
        final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
        final byte[] aad = Crypto.stringToBytes("test/aad");
        final byte[] sealed = Crypto.seal(key, aad, Crypto.stringToBytes("secret"));
        sealed[sealed.length - 1] ^= 1;

        assertThrows(EDSException.class, () -> Crypto.open(key, aad, sealed));
    }

    @Test
    void testOpenTooShortValueFails() {
        final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
        final byte[] aad = Crypto.stringToBytes("test/aad");

        final EDSException cause = assertThrows(EDSException.class, () -> Crypto.open(key, aad, new byte[5]));
        assertEquals("The sealed value is too short.", cause.getMessage());
        final EDSException missing = assertThrows(EDSException.class, () -> Crypto.open(key, aad, null));
        assertEquals("The sealed value is too short.", missing.getMessage());
    }

    @Test
    void testOpenWithMasterKeyRefusesWhatIsntBase64() {
        final EDSException cause = assertThrows(EDSException.class, () -> crypto.openWithMasterKey("eds/test", "not base64 !"));
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
    }

    @Test
    void testNonceLength() {
        assertEquals(12, Nonce.random().getBytes().length);
        assertThrows(EDSException.class, () -> Nonce.of(new byte[16]));
        assertThrows(EDSException.class, () -> Nonce.of(null));
    }

    /**
     * Every MasterKey encryption uses a random nonce (fixes the fixed-IV
     * nonce reuse found 2026-10-22), so two encryptions of the same value
     * differ.
     */
    @Test
    void testMasterKeyEncryptionsDiffer() {
        final byte[] value = Crypto.stringToBytes("member salt");

        final String first = crypto.sealWithMasterKey("eds/test", value);
        final String second = crypto.sealWithMasterKey("eds/test", value);
        assertNotEquals(first, second);
        assertArrayEquals(value, crypto.openWithMasterKey("eds/test", first));
        assertArrayEquals(value, crypto.openWithMasterKey("eds/test", second));
    }

    @Test
    void testMasterKeyEncryptionIsBoundToAadAndVersion() {
        final byte[] value = Crypto.stringToBytes("member salt");
        final String sealed = crypto.sealWithMasterKey("eds/test|1", value);

        assertThrows(EDSException.class, () -> crypto.openWithMasterKey("eds/test|2", sealed));

        // The same MasterKey, but another version, can't open it either.
        MasterKey.getInstance().install(deriveTestKey(Crypto.stringToBytes(TEST_MASTERKEY_SECRET)), 2);
        assertThrows(EDSException.class, () -> crypto.openWithMasterKey("eds/test|1", sealed));
    }

    @Test
    void testMasterKeyEncryptionDuringRotationCanBeOpened() throws InterruptedException {
        // Values are sealed while the MasterKey is replaced again and again,
        // as in a rotation under load. Each value must be sealed with the
        // key and the version of one and the same MasterKey, else it can
        // never be opened again.
        final MasterKey masterKey = MasterKey.getInstance();
        final MasterKey.Material first = deriveTestKey(Crypto.stringToBytes(TEST_MASTERKEY_SECRET));
        final MasterKey.Material second = deriveTestKey(Crypto.stringToBytes(NEW_MASTERKEY_SECRET));
        final byte[] value = Crypto.stringToBytes("member salt");
        final Queue<String> sealed = new ConcurrentLinkedQueue<>();
        final AtomicBoolean running = new AtomicBoolean(true);

        final Thread[] sealers = new Thread[4];
        for (int i = 0; i < sealers.length; i++) {
            sealers[i] = Thread.ofPlatform().start(() -> {
                while (running.get()) {
                    sealed.add(crypto.sealWithMasterKey("eds/test", value));
                }
            });
        }
        boolean toSecond = true;
        while (sealed.size() < 50_000) {
            if (toSecond) {
                masterKey.install(second, 2);
            } else {
                masterKey.install(first, 1);
            }
            toSecond = !toSecond;
        }
        running.set(false);
        for (final Thread sealer : sealers) {
            sealer.join();
        }

        assertFalse(sealed.isEmpty());
        int unreadable = 0;
        for (final String one : sealed) {
            if (!opens(masterKey, first, 1, one, value) && !opens(masterKey, second, 2, one, value)) {
                unreadable++;
            }
        }
        assertEquals(0, unreadable, "of " + sealed.size() + " values");
    }

    private boolean opens(final MasterKey masterKey, final MasterKey.Material material, final int version, final String sealed, final byte[] value) {
        masterKey.install(material, version);
        try {
            return Arrays.equals(value, crypto.openWithMasterKey("eds/test", sealed));
        } catch (EDSException _) {
            return false;
        }
    }

    @Test
    void testMasterKeyEncryptionWithOtherMasterKeyFails() {
        final String sealed = crypto.sealWithMasterKey("eds/test", Crypto.stringToBytes("member salt"));

        MasterKey.getInstance().install(deriveTestKey(Crypto.stringToBytes(NEW_MASTERKEY_SECRET)), 1);
        assertThrows(EDSException.class, () -> crypto.openWithMasterKey("eds/test", sealed));
    }

    @Test
    void testGeneratingPasswordKeyWithInvalidAlgorithm() {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.PBE_ALGORITHM.getKey(), "MLKEM1024_P384");
        final Crypto myCrypto = new Crypto(mySettings);
        final byte[] salt = generateData(16);
        final byte[] bytes = Crypto.stringToBytes("my secret");
        final int iterations = settings.getPasswordIterations();

        final EDSException cause = assertThrows(EDSException.class, () -> myCrypto.generatePasswordKey(KeyAlgorithm.AES_GCM_256, bytes, salt, iterations));
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
        // The text of the JCE stays with the cause, for the log.
        assertEquals(net.haugr.eds.core.exceptions.CryptoException.FAILED, cause.getMessage());
        assertEquals("AES_256/GCM/NoPadding SecretKeyFactory not available", cause.getCause().getMessage());
    }

    @Test
    void testPasswordWithWeirdCharacters() {
        final byte[] secret = new byte[256];
        for (int i = 0; i < 256; i++) {
            secret[i] = (byte) i;
        }
        final KeyAlgorithm algorithm = KeyAlgorithm.PBE_GCM_256;
        final byte[] salt = generateData(16);
        final SecretEDSKey key = crypto.generatePasswordKey(algorithm, secret, salt, settings.getPasswordIterations());
        assertNotNull(key);
    }

    /** What any implementation of PBKDF2-HMAC-SHA512 gives for the text, which the stone must match. */
    private static byte[] reference(final String text, final byte[] salt, final int iterations) throws Exception {
        final javax.crypto.SecretKeyFactory factory = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512");

        return factory.generateSecret(new javax.crypto.spec.PBEKeySpec(text.toCharArray(), salt, iterations, KeyAlgorithm.PBE_GCM_256.getLength())).getEncoded();
    }

    private byte[] derived(final String passphrase, final byte[] salt) {
        return crypto.generatePasswordKey(KeyAlgorithm.PBE_GCM_256, passphrase.getBytes(StandardCharsets.UTF_8), salt, 1000).getKey().getEncoded();
    }

    @Test
    void testPassphraseIsTheStandardPbkdf2InputOfItsNfkcText() throws Exception {
        final byte[] salt = generateData(16);

        // ASCII: the passphrase itself, as before.
        assertArrayEquals(reference("Correct-Horse-Battery-Staple-42", salt, 1000), derived("Correct-Horse-Battery-Staple-42", salt));
        // Non-ASCII: the NFKC text, in UTF-8, which another implementation reproduces.
        assertArrayEquals(reference("caf\u00e9 au lait \u2013 \u00fcber", salt, 1000), derived("caf\u00e9 au lait \u2013 \u00fcber", salt));
        assertArrayEquals(reference("\u65e5\u672c\u8a9e\u306e\u30d1\u30b9\u30d5\u30ec\u30fc\u30ba", salt, 1000), derived("\u65e5\u672c\u8a9e\u306e\u30d1\u30b9\u30d5\u30ec\u30fc\u30ba", salt));
        assertArrayEquals(reference("", salt, 1000), crypto.generatePasswordKey(KeyAlgorithm.PBE_GCM_256, new byte[0], salt, 1000).getKey().getEncoded());
    }

    @Test
    void testTheSamePassphraseInAnotherFormOpensTheSameKey() {
        final byte[] salt = generateData(16);
        final byte[] composed = derived("caf\u00e9 au lait, bitte", salt);

        // NFD: the accent as a combining mark (another system's keyboard).
        assertArrayEquals(composed, derived("cafe\u0301 au lait, bitte", salt));
        // NFKC: full width letters, a ligature and a non-breaking space.
        assertArrayEquals(derived("ab\ufb01x 12 Abc", salt), derived("\uff41\uff42\ufb01x\u00a012 \uff21bc", salt));
        // Another passphrase is another key.
        assertNotEquals(Arrays.toString(composed), Arrays.toString(derived("cafe au lait, bitte", salt)));
    }

    @Test
    void testBinarySecretIsTakenAsItIs() {
        // Not UTF-8: one char per byte, as before (the strength check allows binary secrets).
        final byte[] binary = { (byte) 0xff, (byte) 0xfe, 0x41, (byte) 0x80 };
        assertArrayEquals(new char[] { '\uffff', '\ufffe', 'A', '\uff80' }, Crypto.generateSecretChars(binary));
        // UTF-8 which is normalised already keeps its chars.
        assertArrayEquals("Aa1-\u00e9".toCharArray(), Crypto.generateSecretChars("Aa1-\u00e9".getBytes(StandardCharsets.UTF_8)));
        // UTF-8 which NFKC changes.
        assertArrayEquals("fi A".toCharArray(), Crypto.generateSecretChars("\ufb01\u00a0\uff21".getBytes(StandardCharsets.UTF_8)));
    }

    // Criterion 6: the same secret is the same key from one salt, for every pair.
    @Test
    void testSameSecretIsTheSameKeyFromOneSalt() {
        final byte[][] pool = {
            utf8("caf\u00e9"), utf8("cafe\u0301"), utf8("\uff11\uff12\uff13 abc"), utf8("123 abc"), utf8("\ufb01x"), utf8("fix"),
            utf8("\u212b"), utf8("\u00c5"), utf8("A\u030a"), utf8("\u00bd"), utf8("1\u20442"), utf8("1/2"),
            utf8("stra\u00dfe"), utf8("strasse"), utf8("\u1112\u1161\u11ab"), utf8("\ud55c"), utf8("pass \ud83d\ude00"),
            utf8("blank"), utf8("blank "), utf8("Upper"), utf8("upper"), new byte[0], new byte[] { (byte) 0xe9 }, utf8("\u00e9"), utf8("x")
        };
        final byte[] salt = generateData(16);
        final byte[][] keys = new byte[pool.length][];
        for (int i = 0; i < pool.length; i++) {
            keys[i] = crypto.generatePasswordKey(KeyAlgorithm.PBE_GCM_256, pool[i].clone(), salt, 1000).getKey().getEncoded();
        }
        for (int i = 0; i < pool.length; i++) {
            for (int j = 0; j < pool.length; j++) {
                assertEquals(Arrays.equals(keys[i], keys[j]), Crypto.sameSecret(pool[i], pool[j]), "pair " + i + "," + j);
            }
        }
        // The inputs are not changed.
        assertArrayEquals(utf8("cafe\u0301"), pool[1]);
        assertArrayEquals(utf8("\u212b"), pool[6]);
    }

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void testGeneratingSymmetricKeyWithInvalidAlgorithm() {
        final EDSException cause = assertThrows(EDSException.class, () -> Crypto.generateSymmetricKey(KeyAlgorithm.MLKEM1024_P384));
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
        assertEquals(net.haugr.eds.core.exceptions.CryptoException.FAILED, cause.getMessage());
        assertEquals("no such algorithm: ML-KEM-1024+P-384 for provider SunJCE", cause.getCause().getMessage());
    }

    @Test
    void testChecksumIsTaggedWithItsAlgorithm() throws Exception {
        final byte[] bytes = "Bla bla bla".getBytes(Settings.getCharset());
        for (final HashAlgorithm algorithm : HashAlgorithm.values()) {
            final String expected = Checksum.format(algorithm, java.security.MessageDigest.getInstance(algorithm.getAlgorithm()).digest(bytes));
            final Settings mySettings = newSettings();
            mySettings.set(StandardSetting.HASH_ALGORITHM.getKey(), algorithm.name());
            final Crypto myCrypto = new Crypto(mySettings);

            assertEquals(expected, myCrypto.generateChecksum(bytes));
            assertTrue(expected.startsWith(algorithm.getAlgorithm() + ':'));
            // The algorithm asked for decides, not the setting.
            for (final HashAlgorithm asked : HashAlgorithm.values()) {
                assertEquals(Checksum.format(asked, java.security.MessageDigest.getInstance(asked.getAlgorithm()).digest(bytes)), Crypto.generateChecksum(bytes, asked));
            }
        }
    }

    @Test
    void testGeneratingChecksumWithInvalidAlgorithm() {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.HASH_ALGORITHM.getKey(), "AES_128");
        final Crypto myCrypto = new Crypto(mySettings);
        final byte[] bytes = "Bla bla bla".getBytes(Settings.getCharset());

        final EDSException cause = assertThrows(EDSException.class, () -> myCrypto.generateChecksum(bytes));
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
        assertEquals(net.haugr.eds.core.exceptions.CryptoException.FAILED, cause.getMessage());
        assertTrue(cause.getCause().getMessage().contains("HashAlgorithm.AES_128"));
    }

    @Test
    void testHmacWithMasterKey() {
        final byte[] value = "invitation token".getBytes(Settings.getCharset());
        final byte[] other = "another token".getBytes(Settings.getCharset());

        final String hmac = crypto.hmacWithMasterKey("eds/test", value);
        assertEquals(hmac, crypto.hmacWithMasterKey("eds/test", value));
        assertNotEquals(hmac, crypto.hmacWithMasterKey("eds/test", other));
        // The label separates the purposes.
        assertNotEquals(hmac, crypto.hmacWithMasterKey("eds/other", value));
        // HMAC-SHA512 gives 64 bytes.
        assertEquals(64, Base64.getDecoder().decode(hmac).length);
    }

    /**
     * There are two types of Cryptography applied in EDS. This test will
     * demonstrate the Symmetric Encryption part, which is used for all Data
     * shared within Circles.
     */
    @Test
    void testObjectEncryption() {
        final SecretEDSKey key = Crypto.generateSymmetricKey(settings.getSymmetricAlgorithm());
        final byte[] aad = Crypto.stringToBytes("eds/data");

        // Now, we're going to encrypt some data
        final String clearText = "This is just an example";
        final byte[] toEncrypt = Crypto.stringToBytes(clearText);
        final byte[] encrypted = Crypto.seal(key, aad, toEncrypt);

        // And decrypt it so we can verify it
        final byte[] decrypted = Crypto.open(key, aad, encrypted);
        final String result = Crypto.bytesToString(decrypted);

        assertEquals(clearText, result);
    }

    /**
     * <p>Members of a Circle must have both a Public and a Private Key. If they
     * are not providing a Private Key as part of initializing a Session, we
     * need a different way to retrieve it. We can, of course, generate a Key
     * Pair and store with the Member information, but storing the Private key
     * thus can hardly be considered a good idea! So, instead we need to
     * encrypt it and store it so.</p>
     *
     * <p>This means that we must take secret information provided by the
     * Member and convert this into a Key, which we can then use. The standard
     * for this used to be PBKDF2 (Password-Based Key Derivation Function 2),
     * but as it has some weaknesses, a contest was made in 2015, which aimed at
     * replacing it. And the replacement is Argon2. However, as there is yet to
     * be added proper support for Argon2 in Java, we're sticking with PBKDF2
     * for our immediate needs.</p>
     */
    @Test
    void testPasswordToKey() {
        final String password = "MySuperSecretPassword";
        final byte[] salt = Crypto.stringToBytes("MemberSpecificSalt");
        final SecretEDSKey key = crypto.generatePasswordKey(settings.getPasswordAlgorithm(), Crypto.stringToBytes(password), salt, settings.getPasswordIterations());
        final byte[] aad = Crypto.stringToBytes("test/aad");

        // Now, we're going to encrypt some data
        final String clearText = "This is just an example";
        final byte[] encrypted = Crypto.seal(key, aad, Crypto.stringToBytes(clearText));

        // And decrypt it so we can verify it
        final byte[] decrypted = Crypto.open(key, aad, encrypted);
        final String result = Crypto.bytesToString(decrypted);

        assertEquals(clearText, result);
    }

    @Test
    void testTextIsAlwaysUtf8() {
        // The character set was a setting, and another one made
        // every stored key unreadable.
        final Settings mySettings = newSettings();
        final String str = "Alpha Beta æøåßöäÿ";
        mySettings.set("eds.system.charset", "UTF-16");

        final byte[] bytes = Crypto.stringToBytes(str);
        assertArrayEquals(str.getBytes(StandardCharsets.UTF_8), bytes);
        assertEquals(str, Crypto.bytesToString(bytes));
    }

    @Test
    void testInvalidSymmetricKeyEncryption() throws NoSuchAlgorithmException {
        final SecretEDSKey key = prepareSecretEDSKey();
        final byte[] data = generateData(524288);

        final Nonce nonce = Nonce.random();
        final byte[] aad = Crypto.stringToBytes("test/aad");

        final EDSException cause = assertThrows(EDSException.class, () -> Crypto.seal(key, nonce, aad, data));
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
        assertEquals("Cannot prepare Cipher for this Algorithm Type ASYMMETRIC.", cause.getMessage());
    }

    @Test
    void testInvalidSymmetricKeyDecryption() throws NoSuchAlgorithmException {
        final SecretEDSKey key = prepareSecretEDSKey();
        final byte[] data = generateData(524288);

        final Nonce nonce = Nonce.random();
        final byte[] aad = Crypto.stringToBytes("test/aad");

        final EDSException cause = assertThrows(EDSException.class, () -> Crypto.open(key, nonce, aad, data));
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
        assertEquals("Cannot prepare Cipher for this Algorithm Type ASYMMETRIC.", cause.getMessage());
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private SecretEDSKey prepareSecretEDSKey() throws NoSuchAlgorithmException {
        final KeyAlgorithm algorithm = settings.getSymmetricAlgorithm();
        final KeyGenerator generator = KeyGenerator.getInstance(algorithm.getName());
        generator.init(algorithm.getLength());

        final SecretKey secretKey = generator.generateKey();
        return new SecretEDSKey(settings.getAsymmetricAlgorithm(), secretKey);
    }
}
