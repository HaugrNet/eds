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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class MasterKeyTest extends DatabaseSetup {

    private static final String URL_CONTENT = "This is my test data";

    @Test
    void testReadMasterKeySecretFromUrl() {
        final byte[] bytes = MasterKey.readMasterKeySecretFromUrl(prepareDataUrl());
        assertArrayEquals(URL_CONTENT.getBytes(StandardCharsets.UTF_8), bytes);
    }

    @Test
    void testDerivationIsDeterministicAndSeparated() {
        final byte[] secret = TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8);
        final MasterKey.Material first = deriveTestKey(secret);
        final MasterKey.Material second = deriveTestKey(secret);
        final MasterKey.Material other = deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        assertEquals(first.kcv(), second.kcv());
        assertArrayEquals(first.valueKey(), second.valueKey());
        assertArrayEquals(first.hmacKey(), second.hmacKey());
        assertNotEquals(first.kcv(), other.kcv());

        // The subkeys are independent: the raw secret, the wrap key and the
        // HMAC key all differ.
        assertEquals(32, first.valueKey().length);
        assertEquals(64, first.hmacKey().length);
        assertFalse(java.util.Arrays.equals(first.valueKey(), java.util.Arrays.copyOf(first.hmacKey(), 32)));
        assertFalse(java.util.Arrays.equals(secret, first.valueKey()));
    }

    // Material.equals(null) is called on purpose, through equalsTo(), as it is
    // part of what is checked; assertNotNull, or null first, would leave
    // equals out.
    @Test
    void testMaterialIsEqualByItsKeysAndNeverShowsThem() {
        final byte[] secret = TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8);
        final MasterKey.Material first = deriveTestKey(secret);
        final MasterKey.Material second = deriveTestKey(secret);
        final MasterKey.Material other = deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, other);
        assertFalse(equalsTo(first, null));
        assertEquals("Material[kcv=" + first.kcv() + ']', first.toString());
        final String hmac = Base64.getEncoder().encodeToString(first.hmacKey());
        assertFalse(first.toString().contains(hmac));
    }

    private static boolean equalsTo(final Object value, final Object other) {
        return value.equals(other);
    }

    @Test
    void testEmptySecretIsRejected() {
        final byte[] salt = testKdfSalt();
        final byte[] empty = new byte[0];

        assertThrows(CryptoException.class, () -> MasterKey.derive(empty, salt, TEST_KDF_ITERATIONS));
        assertThrows(CryptoException.class, () -> MasterKey.derive(null, salt, TEST_KDF_ITERATIONS));
    }

    @Test
    void testLockedMasterKey() {
        final MasterKey masterKey = MasterKey.getInstance();
        masterKey.lock();
        assertFalse(masterKey.isUnlocked());

        final EDSException cause = assertThrows(EDSException.class, masterKey::getKcv);
        assertEquals(ReturnCode.CRYPTO_ERROR, cause.getReturnCode());
        assertEquals("EDS is locked, the MasterKey is not loaded.", cause.getMessage());

        installTestMasterKey();
        assertTrue(masterKey.isUnlocked());
        assertEquals(1, masterKey.getVersion());
    }

    @Test
    void testWhatTheStonesSayIsSealedWithAKeyOfTheMasterKeyAlone() {
        final MasterKey masterKey = MasterKey.getInstance();
        final byte[] aad = "stone-1".getBytes(StandardCharsets.UTF_8);
        final byte[] plain = "{\"said\":\"this\"}".getBytes(StandardCharsets.UTF_8);

        final byte[] sealed = masterKey.sealForPeers(aad, plain);
        assertArrayEquals(plain, masterKey.openFromPeers(aad, sealed));
        // Sealed anew, it is not the same: the nonce is random.
        assertFalse(java.util.Arrays.equals(sealed, masterKey.sealForPeers(aad, plain)));

        // A message is the sender's: another sender's ID, or a changed byte, doesn't open.
        final byte[] other = "stone-2".getBytes(StandardCharsets.UTF_8);
        assertThrows(CryptoException.class, () -> masterKey.openFromPeers(other, sealed));
        final byte[] changed = sealed.clone();
        changed[changed.length - 1] ^= 1;
        assertThrows(CryptoException.class, () -> masterKey.openFromPeers(aad, changed));

        // The key is its own: what the MasterKey seals for itself (the wrap key) can't be opened as a message.
        final byte[] wrapped = masterKey.seal(MasterKey.Purpose.VALUES, aad, plain);
        assertThrows(CryptoException.class, () -> masterKey.openFromPeers(aad, wrapped));

        // Another MasterKey reads nothing of it, and a locked stone neither says nor reads.
        masterKey.install(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1);
        assertThrows(CryptoException.class, () -> masterKey.openFromPeers(aad, sealed));
        masterKey.lock();
        assertEquals(ReturnCode.CRYPTO_ERROR, assertThrows(EDSException.class, () -> masterKey.sealForPeers(aad, plain)).getReturnCode());
        assertEquals(ReturnCode.CRYPTO_ERROR, assertThrows(EDSException.class, () -> masterKey.openFromPeers(aad, sealed)).getReturnCode());
        installTestMasterKey();
        assertArrayEquals(plain, masterKey.openFromPeers(aad, sealed));
    }

    /**
     * A key which is tried is this thread's only: another thread finds the stone locked, until the check returned and
     * the key is installed for every thread, with what the check loaded beside it.
     */
    @Test
    void testAKeyWhichIsTriedIsInstalledOnlyWhenTheCheckSucceeds() {
        final MasterKey masterKey = MasterKey.getInstance();
        final MasterKey.Material current = deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKey.Material other = deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        masterKey.lock();
        final AtomicBoolean seenByOthers = new AtomicBoolean(true);
        final AtomicBoolean published = new AtomicBoolean();

        final String result = masterKey.unlockIf(current, 1, () -> {
            assertTrue(masterKey.isUnlocked());
            masterKey.addVersion(other, 2, current.kcv());
            final Thread another = Thread.ofVirtual().start(() -> seenByOthers.set(masterKey.isUnlocked()));
            joinQuietly(another);
            return "checked";
        }, () -> {
            joinQuietly(Thread.ofVirtual().start(() -> seenByOthers.set(masterKey.isUnlocked())));
            published.set(true);
        });

        assertTrue(published.get());
        assertEquals("checked", result);
        assertFalse(seenByOthers.get());
        assertTrue(masterKey.isUnlocked());
        assertEquals(java.util.List.of(1, 2), masterKey.loadedVersions());
        installTestMasterKey();
    }

    /** A stone which another thread installed and rotated during the check keeps that: the trial is not newer. */
    @Test
    void testATrialDoesNotOverwriteANewerVersionInstalledMeanwhile() {
        final MasterKey masterKey = MasterKey.getInstance();
        final MasterKey.Material current = deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKey.Material other = deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        masterKey.lock();

        masterKey.unlockIf(current, 1, () -> {
            joinQuietly(Thread.ofVirtual().start(() -> {
                masterKey.install(deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1);
                masterKey.addVersion(other, 2, current.kcv());
                masterKey.switchTo(2);
            }));
            return "checked";
        });

        assertEquals(2, masterKey.getVersion());
        assertEquals(java.util.List.of(1, 2), masterKey.loadedVersions());
        assertArrayEquals(new byte[current.valueKey().length], current.valueKey(), "the keys of the trial are wiped");
        assertFalse(Arrays.equals(new byte[other.valueKey().length], other.valueKey()), "those of the stone are not");
        installTestMasterKey();
    }

    /** A newer trial cannot supersede the unlock which finished first. Only the replacement job switches versions. */
    @Test
    void testANewerTrialCannotReplaceTheInstalledVersion() {
        final MasterKey masterKey = MasterKey.getInstance();
        final MasterKey.Material current = deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKey.Material other = deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        masterKey.install(current, 1);

        final EDSException refused = assertThrows(EDSException.class, () -> masterKey.unlockIf(other, 2, () -> {
            masterKey.addVersion(deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1, other.kcv());
            return "checked";
        }));

        assertEquals(ReturnCode.ILLEGAL_ACTION, refused.getReturnCode());
        assertEquals(java.util.List.of(1), masterKey.loadedVersions());
        assertArrayEquals(new byte[other.valueKey().length], other.valueKey());
        installTestMasterKey();
    }

    /** A check which fails, or which locks what it tries, installs nothing, and doesn't lock a stone which is unlocked. */
    @Test
    void testAKeyWhichFailsItsCheckIsNotInstalled() {
        final MasterKey masterKey = MasterKey.getInstance();
        final MasterKey.Material wrong = deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final String kcv = masterKey.getKcv();

        final EDSException failed = assertThrows(EDSException.class, () -> masterKey.unlockIf(wrong, 1, MasterKeyTest::refuse));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING, failed.getReturnCode());
        final EDSException locked = assertThrows(EDSException.class, () -> masterKey.unlockIf(wrong, 1, MasterKeyTest::lockWithin));
        assertEquals(MasterKey.LOCKED, locked.getMessage());
        assertTrue(masterKey.isUnlocked());
        assertEquals(kcv, masterKey.getKcv());

        // One key at a time on a thread.
        assertThrows(IllegalStateException.class, () -> masterKey.unlockIf(wrong, 1, () -> masterKey.unlockIf(wrong, 1, () -> "nested")));
        assertEquals(kcv, masterKey.getKcv());
    }

    @Test
    void testLockIfInstalledLocksOnlyTheKeyWithThatKcv() {
        final MasterKey masterKey = MasterKey.getInstance();
        final String kcv = masterKey.getKcv();

        masterKey.lockIfInstalled(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)).kcv());
        assertTrue(masterKey.isUnlocked(), "another key is left as it is");
        assertEquals(kcv, masterKey.getKcv());

        masterKey.lockIfInstalled(kcv);
        assertFalse(masterKey.isUnlocked());
    }

    @Test
    void testLockIfInstalledOnALockedStoneDoesNothing() {
        final MasterKey masterKey = MasterKey.getInstance();
        final String kcv = masterKey.getKcv();
        masterKey.lock();

        masterKey.lockIfInstalled(kcv);

        assertFalse(masterKey.isUnlocked());
    }

    private static String refuse() {
        throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "refused");
    }

    private static String lockWithin() {
        MasterKey.getInstance().lock();
        return "locked";
    }

    private static void joinQuietly(final Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    private static String prepareDataUrl() {
        try {
            final Path tempFile = Files.createTempFile("Master", "key");
            Files.write(tempFile, URL_CONTENT.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
            final URI uri = tempFile.toUri();

            return uri.toString();
        } catch (IOException e) {
            throw new EDSException(ReturnCode.ERROR, e);
        }
    }
}
