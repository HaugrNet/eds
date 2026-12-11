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

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.exceptions.CryptoException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The second wrapper of a Member's private keys: the account recovery
 * code (SECURITY.md, "The account recovery code"). The code is 32 random bytes
 * which the stone makes and the Member keeps; the private keys, the very bytes
 * the passphrase wrapper holds, are sealed with a key from the code, then
 * with the MasterKey, as the passphrase wrapper is sealed with the key from
 * the passphrase, then with the MasterKey. The code has 256 bits, so there is
 * nothing to stretch (no PBKDF2): the key is an HKDF of it.</p>
 *
 * <p>Both layers are bound to the account (its external ID and key algorithm)
 * and the inner one to its public keys, so a wrapper which was made for
 * another account or other keys opens with no code. The labels differ from
 * those of the passphrase wrapper, so neither opens the other.</p>
 *
 * <p>This is not the chamber recovery key of the end-to-end encryption
 * (E2E.md), which belongs to the client and which the stone never sees; the
 * two are made by different parties, in different forms, and have nothing in
 * common.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RecoveryKeys {

    private static final Logger LOGGER = LoggerFactory.getLogger(RecoveryKeys.class);

    /** The length of an account recovery code, in bytes. */
    public static final int CODE_BYTES = Constants.RECOVERY_KEY_BYTES;

    private static final String KEY_SALT = "eds/recovery/salt";
    private static final String KEY_INFO = "eds/member/recovery-key|";
    private static final String INNER_AAD = "eds/member/recovery|";
    private static final String OUTER_AAD = "eds/member/recovery-outer|";
    // What the work for an account which has no wrapper is done with.
    private static final String NO_ACCOUNT = "eds/recovery/no-account";
    private static final byte[] NO_CODE = new byte[CODE_BYTES];

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final AtomicReference<Dummy> DUMMY = new AtomicReference<>();

    /** A wrapper nobody holds the code of, for the MasterKey it was made with. */
    private record Dummy(String kcv, String externalId, String publicKey, String blob) {
        // A holder, so the pieces of one are never mixed with those of another.
    }

    private final Crypto crypto;

    /**
     * Makes the wrappers with the given Crypto, and so its MasterKey.
     *
     * @param crypto The Crypto of the caller
     */
    public RecoveryKeys(final Crypto crypto) {
        this.crypto = crypto;
    }

    /**
     * Makes a new account recovery code.
     *
     * @return 32 random bytes; the caller clears them once they are given to the Member
     */
    public static byte[] newCode() {
        final byte[] code = new byte[CODE_BYTES];
        RANDOM.nextBytes(code);

        return code;
    }

    /**
     * Seals the private keys with the code, then the MasterKey.
     *
     * @param code        The account recovery code
     * @param externalId  External ID of the Member
     * @param algorithm   The Member's key algorithm
     * @param armoredKeys The Member's public keys, as stored
     * @param pair        The Member's keys
     * @return The wrapper, for {@code eds_members.recovery_key}
     */
    public String seal(final byte[] code, final String externalId, final KeyAlgorithm algorithm, final String armoredKeys, final MemberKeyPair pair) {
        return crypto.protectPrivateKeys(innerKey(code, externalId, algorithm), innerAad(externalId, algorithm, armoredKeys), outerAad(externalId, algorithm), pair);
    }

    /**
     * Opens a wrapper with the code.
     *
     * @param code        The account recovery code
     * @param externalId  External ID of the Member
     * @param algorithm   The Member's key algorithm
     * @param armoredKeys The Member's public keys, as stored
     * @param wrapper     The wrapper, as stored
     * @return The Member's keys
     * @throws CryptoException if the code isn't the one which sealed the wrapper for these keys, or the MasterKey isn't
     */
    public MemberKeyPair open(final byte[] code, final String externalId, final KeyAlgorithm algorithm, final String armoredKeys, final String wrapper) {
        final byte[] inner;
        try {
            inner = crypto.openWithMasterKey(outerAad(externalId, algorithm), wrapper);
        } catch (CryptoException e) {
            LOGGER.warn("The recovery wrapper of the account {} cannot be opened with the MasterKey.", externalId);
            throw e;
        }
        final byte[] privateBytes = Crypto.open(innerKey(code, externalId, algorithm), innerAad(externalId, algorithm, armoredKeys), inner);
        try {
            return MemberKeyPair.of(MemberKeyPair.Public.fromArmored(algorithm, armoredKeys), privateBytes);
        } finally {
            Arrays.fill(privateBytes, (byte) 0);
        }
    }

    /**
     * Does the work of opening a wrapper for a request which has none to
     * open: the same layers and sizes, with a code nobody holds, so a refusal
     * takes as long as that of a wrong code for an account which has one, and
     * neither the answer nor the time tells the difference. It always fails.
     *
     * @param code The code given
     * @return Never
     * @throws CryptoException always
     */
    public MemberKeyPair openNothing(final byte[] code) {
        final Dummy dummy = dummy();

        return open(code, dummy.externalId(), KeyAlgorithm.MLKEM1024_P384, dummy.publicKey(), dummy.blob());
    }

    // A wrapper of the size of a real one, sealed under a key nobody has: made once per MasterKey.
    private Dummy dummy() {
        final String kcv = MasterKey.getInstance().getKcv();
        final Dummy known = DUMMY.get();
        if ((known != null) && known.kcv().equals(kcv)) {
            return known;
        }
        final MemberKeyPair pair = MemberKeyPair.generate(KeyAlgorithm.MLKEM1024_P384);
        final String armored = pair.getPublic().armored();
        final String blob = seal(newCode(), NO_ACCOUNT, KeyAlgorithm.MLKEM1024_P384, armored, pair);
        final Dummy made = new Dummy(kcv, NO_ACCOUNT, armored, blob);
        DUMMY.set(made);

        return made;
    }

    private static SecretEDSKey innerKey(final byte[] code, final String externalId, final KeyAlgorithm algorithm) {
        final byte[] given = (code != null) ? code : NO_CODE;
        return Crypto.deriveKey(given, Crypto.stringToBytes(KEY_SALT), Crypto.stringToBytes(KEY_INFO + externalId + '|' + algorithm));
    }

    private static byte[] innerAad(final String externalId, final KeyAlgorithm algorithm, final String armoredKeys) {
        return Crypto.stringToBytes(INNER_AAD + externalId + '|' + algorithm + '|' + Crypto.fingerprint(armoredKeys));
    }

    /**
     * What the outer layer of a wrapper holds to.
     *
     * @param externalId External ID of the Member
     * @param algorithm  The Member's key algorithm
     * @return The associated data of the MasterKey layer
     */
    public static String outerAad(final String externalId, final KeyAlgorithm algorithm) {
        return OUTER_AAD + externalId + '|' + algorithm;
    }
}
