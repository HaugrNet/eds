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
package net.haugr.eds.core;

import jakarta.json.JsonObject;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KDF;
import javax.crypto.KEM;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * <p>Values of the sizes a post-quantum E2E suite 2 puts into the fields of the stone (PQC-1,
 * "hybrid-1": ML-KEM-1024 with ECDH P-384), made with the JDK alone: real ML-KEM-1024 and P-384 keys,
 * real encapsulations, real AES-GCM seals. The wrap is a test-only copy of the combiner of the note;
 * the stone never sees any of it, it stores text. The tests which use it prove sizes and that what was
 * stored reads back and opens; the convention itself (E2E.md) is not under test here.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PqcValues {

    static final String SUITE_1 = "eds-e2e:1:1:";
    static final String SUITE_2 = "eds-e2e:1:2:";
    /** The separator of the keys in the field of a Member. */
    static final String SEPARATOR = ".";
    /** The size of an ML-KEM-1024 encapsulation key, and of its ciphertext. */
    static final int MLKEM_KEY_BYTES = 1568;
    /** The size of the uncompressed point of P-384. */
    static final int POINT_BYTES = 97;
    private static final int COORDINATE_BYTES = 48;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int ROOM_KEY_BYTES = 32;
    private static final String MLKEM = "ML-KEM";
    private static final String EC = "EC";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final SecureRandom RANDOM = new SecureRandom();

    private PqcValues() {
        // Utility class.
    }

    /**
     * The keys of a Member in suite 2.
     *
     * @param mlkem ML-KEM-1024 key pair
     * @param ec    P-384 key pair
     */
    record Keys(KeyPair mlkem, KeyPair ec) {

        /** @return The raw encapsulation key, 1568 bytes (the JDK's X.509 form has a header of 22 bytes before it) */
        byte[] encapsulationKey() {
            final byte[] encoded = mlkem.getPublic().getEncoded();
            return Arrays.copyOfRange(encoded, encoded.length - MLKEM_KEY_BYTES, encoded.length);
        }

        /** @return The uncompressed public point, 97 bytes */
        byte[] point() {
            return pointOf(ec.getPublic());
        }

        /** @return The entry of the field {@code publicKey}: the convention, the suite, ek and point */
        String suite2Entry() {
            final byte[] both = new byte[MLKEM_KEY_BYTES + POINT_BYTES];
            System.arraycopy(encapsulationKey(), 0, both, 0, MLKEM_KEY_BYTES);
            System.arraycopy(point(), 0, both, MLKEM_KEY_BYTES, POINT_BYTES);
            return SUITE_2 + b64u(both);
        }

        /** @return The entry of suite 1 of the same Member: the point alone */
        String suite1Entry() {
            return SUITE_1 + b64u(point());
        }
    }

    /** @return New keys of a Member, as the JDK makes them */
    static Keys newKeys() {
        try {
            final KeyPairGenerator ec = KeyPairGenerator.getInstance(EC);
            ec.initialize(new ECGenParameterSpec("secp384r1"));
            return new Keys(KeyPairGenerator.getInstance("ML-KEM-1024").generateKeyPair(), ec.generateKeyPair());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String b64u(final byte[] bytes) {
        return ENCODER.encodeToString(bytes);
    }

    static byte[] random(final int bytes) {
        final byte[] value = new byte[bytes];
        RANDOM.nextBytes(value);
        return value;
    }

    /**
     * A wrap of a room key to the keys of a Member, as the JSON of a {@code Trustee.secret} of suite 2:
     * ML-KEM encapsulation (1568 bytes), an ephemeral P-384 key, the key derived from both and the transcript,
     * AES-256-GCM of the room key.
     *
     * @param member  The keys of the Member
     * @param roomKey The room key
     * @param version The version of the room key
     * @return The JSON text
     */
    static String wrap(final Keys member, final byte[] roomKey, final int version) {
        try {
            final KEM.Encapsulated encapsulated = KEM.getInstance(MLKEM).newEncapsulator(member.mlkem().getPublic()).encapsulate();
            final byte[] ct = encapsulated.encapsulation();
            final KeyPairGenerator generator = KeyPairGenerator.getInstance(EC);
            generator.initialize(new ECGenParameterSpec("secp384r1"));
            final KeyPair ephemeral = generator.generateKeyPair();
            final byte[] epk = pointOf(ephemeral.getPublic());
            final byte[] key = combine(encapsulated.key().getEncoded(), ecdh(ephemeral, member.ec().getPublic()), ct, epk, member);

            return "{\"e2e\":1,\"suite\":2,\"by\":\"key\",\"version\":" + version + ",\"ct\":\"" + b64u(ct) + "\",\"epk\":\"" + b64u(epk)
                    + "\",\"key\":\"" + b64u(seal(key, "eds-e2e/v1/secret", roomKey)) + "\"}";
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Opens a wrap made by {@link #wrap}, with the private keys of the Member.
     *
     * @param member The keys of the Member
     * @param secret The JSON text of the secret
     * @return The room key
     */
    static byte[] unwrap(final Keys member, final String secret) {
        try {
            final JsonObject json = JsonFactories.readObject(secret);
            final byte[] ct = DECODER.decode(json.getString("ct"));
            final byte[] epk = DECODER.decode(json.getString("epk"));
            final PublicKey ephemeral = KeyFactory.getInstance(EC)
                    .generatePublic(new ECPublicKeySpec(pointOf(epk), ((ECPublicKey) member.ec().getPublic()).getParams()));
            final byte[] ssKem = KEM.getInstance(MLKEM).newDecapsulator(member.mlkem().getPrivate()).decapsulate(ct).getEncoded();
            final byte[] ssEcdh = ecdh(member.ec(), ephemeral);

            return open(combine(ssKem, ssEcdh, ct, epk, member), "eds-e2e/v1/secret", DECODER.decode(json.getString("key")));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The shared value of a chamber at the given version, with the keys before it sealed under the current one: the
     * form of E2E.md, {@code earlier} with one sealed room key of 60 bytes (80 characters) for each version below.
     *
     * @param version The version of the shared value, 1 or more
     * @return The JSON text, with {@code version - 1} earlier keys
     */
    static String chamberValue(final int version) {
        final byte[] current = random(ROOM_KEY_BYTES);
        final StringBuilder earlier = new StringBuilder();
        for (int i = 1; i < version; i++) {
            earlier.append((i > 1) ? "," : "").append('"').append(i).append("\":\"").append(b64u(seal(current, "eds-e2e/v1/earlier|" + i, random(ROOM_KEY_BYTES)))).append('"');
        }

        return "{\"e2e\":1,\"suite\":2,\"version\":" + version + ",\"earlier\":{" + earlier + "}}";
    }

    /**
     * The vault of a Member in suite 2, JSON of the form of E2E.md, with the private keys as bytes of the given size.
     *
     * @param privateBytes The size of the private keys which are sealed in it
     * @return The JSON text
     */
    static String vault(final int privateBytes) {
        return "{\"e2e\":1,\"suite\":2,\"salt\":\"" + b64u(random(32)) + "\",\"key\":\"" + b64u(seal(random(ROOM_KEY_BYTES), "eds-e2e/v1/vault", random(privateBytes))) + "\"}";
    }

    /** @return The sealed value: nonce, ciphertext and tag, as {@code seal} of E2E.md */
    private static byte[] seal(final byte[] key, final String label, final byte[] plain) {
        try {
            final byte[] nonce = random(NONCE_BYTES);
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(label.getBytes(StandardCharsets.UTF_8));
            final byte[] sealed = cipher.doFinal(plain);
            final byte[] all = new byte[NONCE_BYTES + sealed.length];
            System.arraycopy(nonce, 0, all, 0, NONCE_BYTES);
            System.arraycopy(sealed, 0, all, NONCE_BYTES, sealed.length);
            return all;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] open(final byte[] key, final String label, final byte[] sealed) throws GeneralSecurityException {
        final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES));
        cipher.updateAAD(label.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(sealed, NONCE_BYTES, sealed.length - NONCE_BYTES);
    }

    private static byte[] ecdh(final KeyPair own, final PublicKey other) throws GeneralSecurityException {
        final KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(own.getPrivate());
        agreement.doPhase(other, true);
        return agreement.generateSecret();
    }

    /** The combiner of the note: SHA-512 of the transcript, HKDF-SHA-512 of both shared secrets, 32 bytes. */
    private static byte[] combine(final byte[] ssKem, final byte[] ssEcdh, final byte[] ct, final byte[] epk, final Keys member) throws GeneralSecurityException {
        final MessageDigest digest = MessageDigest.getInstance("SHA-512");
        digest.update(ct);
        digest.update(epk);
        digest.update(member.encapsulationKey());
        digest.update(member.point());
        final byte[] transcript = digest.digest();
        final byte[] ikm = new byte[ssKem.length + ssEcdh.length];
        System.arraycopy(ssKem, 0, ikm, 0, ssKem.length);
        System.arraycopy(ssEcdh, 0, ikm, ssKem.length, ssEcdh.length);
        final byte[] label = "eds-e2e/v1/hybrid".getBytes(StandardCharsets.UTF_8);
        final byte[] info = new byte[label.length + transcript.length];
        System.arraycopy(label, 0, info, 0, label.length);
        System.arraycopy(transcript, 0, info, label.length, transcript.length);

        return KDF.getInstance("HKDF-SHA512").deriveData(HKDFParameterSpec.ofExtract().addIKM(ikm).addSalt(label).thenExpand(info, ROOM_KEY_BYTES));
    }

    private static byte[] pointOf(final PublicKey key) {
        final ECPoint w = ((ECPublicKey) key).getW();
        final byte[] point = new byte[POINT_BYTES];
        point[0] = 4;
        System.arraycopy(fixed(w.getAffineX()), 0, point, 1, COORDINATE_BYTES);
        System.arraycopy(fixed(w.getAffineY()), 0, point, 1 + COORDINATE_BYTES, COORDINATE_BYTES);
        return point;
    }

    private static ECPoint pointOf(final byte[] point) {
        return new ECPoint(new BigInteger(1, Arrays.copyOfRange(point, 1, 1 + COORDINATE_BYTES)),
                new BigInteger(1, Arrays.copyOfRange(point, 1 + COORDINATE_BYTES, POINT_BYTES)));
    }

    private static byte[] fixed(final BigInteger coordinate) {
        final byte[] raw = coordinate.toByteArray();
        final byte[] fixed = new byte[COORDINATE_BYTES];
        final int length = Math.min(raw.length, COORDINATE_BYTES);
        System.arraycopy(raw, raw.length - length, fixed, COORDINATE_BYTES - length, length);
        return fixed;
    }
}
