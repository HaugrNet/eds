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

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The account recovery wrapper (SECURITY.md): the second wrapper of the
 * private keys, under a key from a code of 32 random bytes and the MasterKey.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RecoveryKeysTest extends DatabaseSetup {

    private static final KeyAlgorithm ALGORITHM = KeyAlgorithm.MLKEM1024_P384;
    private static final String ACCOUNT = "5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a";
    private static final String OTHER_ACCOUNT = "8ba34e12-8830-4a1f-9681-b689cad52009";

    private final RecoveryKeys keys = new RecoveryKeys(crypto);

    @Test
    void testTheCodeIsMadeOfRandomBytes() {
        final byte[] first = RecoveryKeys.newCode();
        final byte[] second = RecoveryKeys.newCode();

        assertEquals(32, first.length);
        assertEquals(RecoveryKeys.CODE_BYTES, second.length);
        assertFalse(Arrays.equals(first, second));
    }

    @Test
    void testRoundTrip() {
        final MemberKeyPair pair = MemberKeyPair.generate(ALGORITHM);
        final String armored = pair.getPublic().armored();
        final byte[] code = RecoveryKeys.newCode();

        final String wrapper = keys.seal(code, ACCOUNT, ALGORITHM, armored, pair);
        final MemberKeyPair opened = keys.open(code, ACCOUNT, ALGORITHM, armored, wrapper);

        assertArrayEquals(pair.privateBytes(), opened.privateBytes());
        assertEquals(armored, opened.getPublic().armored());
        // Two wrappers of the same keys differ, as the nonces do.
        assertNotEquals(wrapper, keys.seal(code, ACCOUNT, ALGORITHM, armored, pair));
    }

    @Test
    void testNothingOpensItButTheCodeOfTheAccountAndItsKeys() {
        final MemberKeyPair pair = MemberKeyPair.generate(ALGORITHM);
        final String armored = pair.getPublic().armored();
        final byte[] code = RecoveryKeys.newCode();
        final String wrapper = keys.seal(code, ACCOUNT, ALGORITHM, armored, pair);

        // Another code.
        final byte[] otherCode = RecoveryKeys.newCode();
        assertThrows(CryptoException.class, () -> keys.open(otherCode, ACCOUNT, ALGORITHM, armored, wrapper));
        // Another account's identity: a wrapper copied from one row to another.
        assertThrows(CryptoException.class, () -> keys.open(code, OTHER_ACCOUNT, ALGORITHM, armored, wrapper));
        // Other public keys: a wrapper made for other keys.
        final String otherKeys = MemberKeyPair.generate(ALGORITHM).getPublic().armored();
        assertThrows(CryptoException.class, () -> keys.open(code, ACCOUNT, ALGORITHM, otherKeys, wrapper));
        // Another key algorithm in the labels.
        assertThrows(CryptoException.class, () -> keys.open(code, ACCOUNT, KeyAlgorithm.AES_GCM_256, armored, wrapper));
        // A tampered or truncated wrapper, and one which isn't Base64.
        final byte[] bytes = Base64.getDecoder().decode(wrapper);
        bytes[bytes.length - 1] ^= 1;
        final String tampered = Base64.getEncoder().encodeToString(bytes);
        assertThrows(CryptoException.class, () -> keys.open(code, ACCOUNT, ALGORITHM, armored, tampered));
        final String truncated = wrapper.substring(0, wrapper.length() / 2);
        assertThrows(CryptoException.class, () -> keys.open(code, ACCOUNT, ALGORITHM, armored, truncated));
        assertThrows(CryptoException.class, () -> keys.open(code, ACCOUNT, ALGORITHM, armored, "not base64 !"));
        // A code of the wrong length is no code.
        final byte[] shortCode = Arrays.copyOf(code, 31);
        assertThrows(CryptoException.class, () -> keys.open(shortCode, ACCOUNT, ALGORITHM, armored, wrapper));
    }

    @Test
    void testTheWrapperIsAnotherThanThePassphraseWrapper() {
        final MemberKeyPair pair = MemberKeyPair.generate(ALGORITHM);
        final String armored = pair.getPublic().armored();
        final byte[] code = RecoveryKeys.newCode();
        final String wrapper = keys.seal(code, ACCOUNT, ALGORITHM, armored, pair);

        // The labels of the passphrase wrapper don't open it, whatever the key.
        final SecretEDSKey key = Crypto.deriveKey(code, Crypto.stringToBytes("eds/recovery/salt"), Crypto.stringToBytes("eds/member/recovery-key|" + ACCOUNT + '|' + ALGORITHM));
        final String passphraseOuter = "eds/member/key-outer|" + ACCOUNT + '|' + ALGORITHM;
        final byte[] passphraseAad = Crypto.stringToBytes("eds/member/key|" + ACCOUNT + '|' + ALGORITHM);
        final MemberKeyPair.Public publicKeys = pair.getPublic();
        assertThrows(CryptoException.class, () -> crypto.openPrivateKeys(key, passphraseAad, passphraseOuter, publicKeys, wrapper));
    }

    @Test
    void testTheLayoutIsFixed() {
        // The key of a fixed code and account, computed apart from the code under test (HKDF-SHA512, salt eds/recovery/salt, info
        // eds/member/recovery-key|account|algorithm, here with the JCE's HmacSHA512 alone): a change of the layout must be a decision,
        // as it makes every wrapper of a stone unreadable.
        final byte[] code = new byte[RecoveryKeys.CODE_BYTES];
        for (int i = 0; i < code.length; i++) {
            code[i] = (byte) i;
        }
        final SecretEDSKey expected = aesKey(hkdfSha512(code, "eds/recovery/salt", "eds/member/recovery-key|" + ACCOUNT + '|' + ALGORITHM, 32));

        final MemberKeyPair pair = MemberKeyPair.generate(ALGORITHM);
        final String armored = pair.getPublic().armored();
        final String wrapper = keys.seal(code, ACCOUNT, ALGORITHM, armored, pair);

        // The outer layer with the MasterKey and its label, then the inner with the fixed key and the labels.
        final byte[] inner = crypto.openWithMasterKey("eds/member/recovery-outer|" + ACCOUNT + '|' + ALGORITHM, wrapper);
        final byte[] aad = Crypto.stringToBytes("eds/member/recovery|" + ACCOUNT + '|' + ALGORITHM + '|' + Crypto.fingerprint(armored));
        assertArrayEquals(pair.privateBytes(), Crypto.open(expected, aad, inner));
    }

    private static SecretEDSKey aesKey(final byte[] bytes) {
        return new SecretEDSKey(KeyAlgorithm.AES_GCM_256, new SecretKeySpec(bytes, "AES"));
    }

    /** HMAC-SHA512 of the data under the key. */
    private static byte[] hmacSha512(final byte[] key, final byte[]... data) {
        try {
            final Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(key, "HmacSHA512"));
            for (final byte[] part : data) {
                mac.update(part);
            }

            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** HKDF (RFC 5869) with HMAC-SHA512, for a length up to one block. */
    private static byte[] hkdfSha512(final byte[] ikm, final String salt, final String info, final int length) {
        final byte[] prk = hmacSha512(salt.getBytes(StandardCharsets.UTF_8), ikm);

        return Arrays.copyOf(hmacSha512(prk, info.getBytes(StandardCharsets.UTF_8), new byte[] { 1 }), length);
    }

    @Test
    void testTheFingerprintIsSha256AsBase64() {
        // SHA-256("abc"), RFC 6234.
        assertEquals("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=", Crypto.fingerprint("abc"));
    }

    @Test
    void testWorkForNothingFailsAsAWrongCodeDoes() {
        final MemberKeyPair pair = MemberKeyPair.generate(ALGORITHM);
        final String armored = pair.getPublic().armored();
        final String wrapper = keys.seal(RecoveryKeys.newCode(), ACCOUNT, ALGORITHM, armored, pair);

        final byte[] wrongCode = RecoveryKeys.newCode();
        final byte[] nothingCode = RecoveryKeys.newCode();
        final byte[] fixedCode = new byte[RecoveryKeys.CODE_BYTES];
        final CryptoException wrong = assertThrows(CryptoException.class, () -> keys.open(wrongCode, ACCOUNT, ALGORITHM, armored, wrapper));
        final CryptoException nothing = assertThrows(CryptoException.class, () -> keys.openNothing(nothingCode));
        final CryptoException fixed = assertThrows(CryptoException.class, () -> keys.openNothing(fixedCode));

        // The same kind of failure, in the same step, and no text which carries the code or an account.
        assertEquals(wrong.getClass(), nothing.getClass());
        assertEquals(wrong.getMessage(), nothing.getMessage());
        assertEquals(wrong.getMessage(), fixed.getMessage());
    }

    @Test
    void testAWrapperOfAnotherMasterKeyIsNotOpened() {
        final MemberKeyPair pair = MemberKeyPair.generate(ALGORITHM);
        final String armored = pair.getPublic().armored();
        final byte[] code = RecoveryKeys.newCode();
        final String wrapper = keys.seal(code, ACCOUNT, ALGORITHM, armored, pair);

        MasterKey.getInstance().install(MasterKey.derive(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1);
        assertThrows(CryptoException.class, () -> keys.open(code, ACCOUNT, ALGORITHM, armored, wrapper));
        // The work for nothing is done with whatever MasterKey is installed.
        assertThrows(CryptoException.class, () -> keys.openNothing(code));
    }
}
