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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.util.List;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The versions of the MasterKey which are loaded beside each other while it is replaced: what can be added, switched to, retired and
 * sealed with, and what is refused.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyVersionsTest extends DatabaseSetup {

    private static final byte[] AAD = "eds/test|place".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PLAIN = "a value".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEXT = "a next secret of some length".getBytes(StandardCharsets.UTF_8);

    private final MasterKey masterKey = MasterKey.getInstance();

    @AfterEach
    void restore() {
        masterKey.setNextSecret(null);
        installTestMasterKey();
    }

    private static MasterKey.Material other() {
        return deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
    }

    private static MasterKey.Material test() {
        return deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void testEveryValueWhichAVersionSealedBeginsWithItsHeader() {
        masterKey.addVersion(other(), 2, test().kcv());
        final String[] sealed = new String[1];
        masterKey.sealingWith(2, () -> sealed[0] = Base64.getEncoder().encodeToString(masterKey.seal(MasterKey.Purpose.VALUES,
                "aad".getBytes(StandardCharsets.UTF_8), "value".getBytes(StandardCharsets.UTF_8))));

        assertEquals("AQAC", MasterKey.headerOf(2));
        assertTrue(sealed[0].startsWith(MasterKey.headerOf(2)), sealed[0]);
        assertEquals(0x1234, MasterKey.versionOf(MasterKey.headerOf(0x1234)));
    }

    @Test
    void testAVersionIsAddedBesideTheCurrentOneWhichStaysCurrent() {
        masterKey.addVersion(other(), 2, test().kcv());

        assertEquals(List.of(1, 2), masterKey.loadedVersions());
        assertEquals(1, masterKey.getVersion());
        assertTrue(masterKey.isLoaded(2));
        assertTrue(masterKey.isKnownVersion(2));
        assertEquals(1, ValueSeal.versionOf(masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN)));
    }

    @Test
    void testALockedStoneCanNotAddOrSwitchToAVersion() {
        masterKey.lock();
        final MasterKey.Material material = other();
        final String installed = test().kcv();

        assertThrows(EDSException.class, () -> masterKey.addVersion(material, 2, installed));
        assertThrows(EDSException.class, () -> masterKey.switchTo(1));
        assertFalse(masterKey.isLoaded(1));
        assertEquals(List.of(), masterKey.loadedVersions());
        assertEquals(0, masterKey.getVersion());
    }

    @Test
    void testAVersionWhichIsNotLoadedCanNotBeSwitchedTo() {
        final CryptoException refused = assertThrows(CryptoException.class, () -> masterKey.switchTo(2));

        assertTrue(refused.getMessage().contains("version 2"));
        assertEquals(1, masterKey.getVersion());
    }

    @Test
    void testWhatIsSealedAfterTheSwitchNamesTheNewVersionAndTheOldOnesStillOpen() {
        final byte[] before = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
        masterKey.addVersion(other(), 2, test().kcv());

        masterKey.switchTo(2);
        final byte[] after = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);

        assertEquals(2, masterKey.getVersion());
        assertEquals(2, ValueSeal.versionOf(after));
        assertArrayEquals(PLAIN, masterKey.open(MasterKey.Purpose.VALUES, AAD, before));
        assertArrayEquals(PLAIN, masterKey.open(MasterKey.Purpose.VALUES, AAD, after));
    }

    @Test
    void testTheCurrentVersionAndOneWhichIsNotLoadedAreNotRetired() {
        masterKey.addVersion(other(), 2, test().kcv());

        assertFalse(masterKey.retire(1));
        assertFalse(masterKey.retire(7));
        assertEquals(List.of(1, 2), masterKey.loadedVersions());
        masterKey.lock();
        assertFalse(masterKey.retire(2));
    }

    @Test
    void testARetiredVersionIsGoneAndWhatItSealedIsOnlyABadValueAlsoIfTheDatabaseStillKnowsIt() {
        final byte[] before = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
        masterKey.addVersion(other(), 2, test().kcv());
        masterKey.switchTo(2);

        assertTrue(masterKey.retire(1));

        assertEquals(List.of(2), masterKey.loadedVersions());
        assertFalse(masterKey.isLoaded(1));
        // The database has the version (it is known), but it is older than the current one: the stone lacks nothing it needs.
        final CryptoException refused = assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, before));
        assertFalse(refused.getMessage().contains("locked"));
        assertTrue(masterKey.isUnlocked());
    }

    @Test
    void testOnlyAStoredValueOfANewerVersionWhichTheDatabaseHasLocksTheStone() {
        masterKey.addVersion(other(), 2, test().kcv());
        final byte[][] newer = new byte[1][];
        masterKey.sealingWith(2, () -> newer[0] = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN));
        installTestMasterKey();
        masterKey.setKnownVersions(List.of(1, 2));

        // What a client or another stone brings names any version it likes: it is a bad value, and the stone stays as it is.
        final CryptoException given = assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, newer[0], false));
        assertFalse(given.getMessage().contains("locked"));
        assertTrue(masterKey.isUnlocked());
        assertThrows(CryptoException.class, () -> masterKey.openFromPeers(AAD, newer[0]));
        assertTrue(masterKey.isUnlocked());

        // The same value read from the database shows that the stone lacks the key which the database uses now.
        final CryptoException stored = assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, newer[0]));
        assertTrue(stored.getMessage().contains("locked"));
        assertFalse(masterKey.isUnlocked());
    }

    @Test
    void testTheNewerVersionSealsWhatIsWrittenAfterTheDelay() {
        final long delay = MasterKey.newerDelayMillis();
        try {
            masterKey.addVersion(other(), 2, test().kcv());
            // Loaded, but not yet in the database as the next one: nothing is written with it.
            assertEquals(1, masterKey.getWriteVersion());

            MasterKey.setNewerDelayMillis(60_000);
            masterKey.writeNewer(2);
            assertEquals(1, masterKey.getWriteVersion(), "the other stones load it meanwhile");
            assertEquals(1, ValueSeal.versionOf(masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN)));

            MasterKey.setNewerDelayMillis(0);
            // Already the newer one: the moment it was learned stays.
            masterKey.writeNewer(2);
            assertEquals(1, masterKey.getWriteVersion());
            // A stone which learns of it anew (a restart) waits no more, with the delay of now.
            masterKey.install(test(), 1);
            masterKey.addVersion(other(), 2, test().kcv());
            masterKey.writeNewer(2);
            assertEquals(2, masterKey.getWriteVersion());
            assertEquals(2, ValueSeal.versionOf(masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN)));
            assertTrue(RowSeal.sign(RowSeal.of("t").text("x")).startsWith("1.2."));
            // The current version is still the one before: its HMAC key, its check value.
            assertEquals(1, masterKey.getVersion());
            assertEquals(test().kcv(), masterKey.getKcv());
        } finally {
            MasterKey.setNewerDelayMillis(delay);
        }
    }

    @Test
    void testOnlyALoadedNewerVersionIsWrittenWith() {
        final long delay = MasterKey.newerDelayMillis();
        try {
            MasterKey.setNewerDelayMillis(0);
            masterKey.writeNewer(2);
            assertEquals(1, masterKey.getWriteVersion(), "not loaded");
            masterKey.addVersion(other(), 2, test().kcv());
            masterKey.switchTo(2);
            masterKey.writeNewer(1);
            assertEquals(2, masterKey.getWriteVersion(), "an older version is never written with");
            masterKey.writeNewer(2);
            assertEquals(2, masterKey.getWriteVersion());
            masterKey.lock();
            masterKey.writeNewer(2);
            assertEquals(0, masterKey.getWriteVersion());
        } finally {
            MasterKey.setNewerDelayMillis(delay);
        }
    }

    @Test
    void testTheNextSecretIsForgottenWhenItsVersionBecomesCurrent() {
        masterKey.setNextSecret(NEXT);
        masterKey.addVersion(other(), 2, test().kcv());

        masterKey.switchTo(1);
        assertTrue(masterKey.hasNextSecret(), "nothing changed");
        masterKey.switchTo(2);

        assertFalse(masterKey.hasNextSecret());
        assertNull(masterKey.getNextSecret(masterKey.getKcv()));
    }

    /**
     * A version newer than the current one is never let go of: what is written may be sealed with it, and only its take-over
     * ends that. Whatever the database says of it (its state is not sealed), a stone which has it keeps it. Fails without the
     * change, as the newer version was let go of and what was sealed with it no longer opened.
     */
    @Test
    void testANewerVersionIsNotLetGoOfAndAfterTheSwitchTheOlderOneIs() {
        final long delay = MasterKey.newerDelayMillis();
        try {
            MasterKey.setNewerDelayMillis(0);
            masterKey.addVersion(other(), 2, test().kcv());
            masterKey.writeNewer(2);
            final byte[] sealed = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
            assertFalse(masterKey.retire(2));
            assertFalse(masterKey.retire(3), "not loaded");
            assertEquals(2, masterKey.getWriteVersion(), "a newer version which is in use stays");
            assertArrayEquals(PLAIN, masterKey.open(MasterKey.Purpose.VALUES, AAD, sealed));

            masterKey.addVersion(other(), 2, test().kcv());
            masterKey.writeNewer(2);
            masterKey.switchTo(2);
            assertTrue(masterKey.retire(1));
            assertEquals(2, masterKey.getWriteVersion());
            assertEquals(List.of(2), masterKey.loadedVersions());
        } finally {
            MasterKey.setNewerDelayMillis(delay);
        }
    }

    @Test
    void testAValueOfAVersionTheDatabaseDoesNotHaveIsOnlyABadValue() {
        final byte[] fromElsewhere = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
        masterKey.setKnownVersions(List.of(1));
        fromElsewhere[2] = 9;

        final CryptoException refused = assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, fromElsewhere));

        assertTrue(refused.getMessage().contains("version 9"));
        assertFalse(refused.getMessage().contains("locked"));
        assertTrue(masterKey.isUnlocked());
        assertFalse(masterKey.isKnownVersion(9));
    }

    @Test
    void testTheJobSealsWithTheVersionItNamesAndOtherThreadsWithTheCurrentOne() {
        masterKey.addVersion(other(), 2, test().kcv());
        final byte[][] sealed = new byte[2][];

        masterKey.sealingWith(2, () -> sealed[0] = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN));
        sealed[1] = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);

        assertEquals(2, ValueSeal.versionOf(sealed[0]));
        assertEquals(1, ValueSeal.versionOf(sealed[1]));
    }

    @Test
    void testTheJobCanNotSealWithAVersionWhichIsNotLoaded() {
        final CryptoException refused = assertThrows(CryptoException.class, () -> masterKey.sealingWith(5, () -> { }));

        assertTrue(refused.getMessage().contains("version 5"));
    }

    @Test
    void testTheOverrideEndsWithTheActionEvenIfItFails() {
        masterKey.addVersion(other(), 2, test().kcv());

        assertThrows(IllegalStateException.class, () -> masterKey.sealingWith(2, () -> {
            throw new IllegalStateException("fails");
        }));

        assertEquals(1, ValueSeal.versionOf(masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN)));
    }

    @Test
    void testTheOverrideOfAVersionWhichWasLetGoOfInTheActionIsRefused() {
        masterKey.addVersion(other(), 2, test().kcv());

        final CryptoException refused = assertThrows(CryptoException.class, () -> masterKey.sealingWith(2, () -> {
            // The keys of the stone are installed anew without it, as a start with the old source alone does.
            masterKey.install(test(), 1);
            masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
        }));

        assertTrue(refused.getMessage().contains("version 2"));
    }

    @Test
    void testTheNextSecretIsKeptAsACopyAndForgottenWhenReplacedOrCleared() {
        assertNull(masterKey.getNextSecret(masterKey.getKcv()));
        assertFalse(masterKey.hasNextSecret());
        final byte[] secret = NEXT.clone();

        masterKey.setNextSecret(secret);
        secret[0] = 'X';
        final byte[] copy = masterKey.getNextSecret(masterKey.getKcv());
        copy[1] = 'Y';

        assertTrue(masterKey.hasNextSecret());
        assertArrayEquals(NEXT, masterKey.getNextSecret(masterKey.getKcv()));
        masterKey.setNextSecret("another".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals("another".getBytes(StandardCharsets.UTF_8), masterKey.getNextSecret(masterKey.getKcv()));
        masterKey.setNextSecret(null);
        assertFalse(masterKey.hasNextSecret());
        assertNull(masterKey.getNextSecret(masterKey.getKcv()));
    }

    // =========================================================================
    // The next secret and the versions belong to the current key they were given beside
    // =========================================================================

    private void assertHolds(final int version, final boolean next) {
        assertEquals(version, masterKey.getVersion());
        assertEquals(next, masterKey.hasNextSecret());
    }

    @Test
    void testEverythingWhichTakesTheCurrentKeyAwayTakesTheNextSecretWithIt() {
        for (final Runnable change : List.<Runnable>of(
                () -> masterKey.install(other(), 5),
                () -> masterKey.installAtStart(other(), 5),
                masterKey::lock,
                () -> assertTrue(masterKey.lockIfInstalled(test().kcv())))) {
            installTestMasterKey();
            assertEquals(MasterKey.Kept.HELD, masterKey.keepNextSecret(NEXT, test().kcv()));
            final MasterKey.NextSecret held = masterKey.current().next();

            change.run();

            assertFalse(masterKey.hasNextSecret());
            assertNull(held.copy(), "wiped, for a reader who still has it too");
            assertFalse(held.is(NEXT));
            masterKey.lock();
            masterKey.setNextSecret(NEXT);
            assertFalse(masterKey.hasNextSecret(), "a locked stone holds none");
        }
    }

    /** Only who tried the key of the start takes it over, not who tried another version which the start loaded beside it. */
    @Test
    void testOnlyTheKeyOfAStartIsTakenOver() {
        final List<String> published = new ArrayList<>();
        for (final boolean same : List.of(false, true)) {
            masterKey.lock();
            final MasterKey.Material own = other();
            final MasterKey.Startup startup = masterKey.installAtStart(own, 2);
            assertTrue(masterKey.addVersion(test(), 1, own.kcv()));

            assertTrue(masterKey.unlockIf(same ? other() : test(), same ? 2 : 1, () -> true, () -> published.add("the settings")));
            startup.undo();

            assertEquals(same ? List.of("the settings") : List.of(), published);
            assertEquals(same, masterKey.isUnlocked());
        }
    }

    /** The version which replaces the key of a start may take over before the start is done: the stone is still the one it unlocked. */
    @Test
    void testAStartKnowsItsKeyOnceTheNextVersionTookOver() {
        final List<String> published = new ArrayList<>();
        masterKey.lock();
        final MasterKey.Material own = test();
        final MasterKey.Startup startup = masterKey.installAtStart(own, 1);
        assertTrue(masterKey.addVersion(other(), 2, own.kcv()));
        masterKey.switchTo(2);

        startup.publish(() -> published.add("the settings"));
        assertEquals(List.of("the settings"), published);
        assertTrue(masterKey.isUnlocked());
        startup.undo();
        assertFalse(masterKey.isUnlocked());

        // The same key from a request is not the one of the start.
        installTestMasterKey();
        startup.publish(() -> published.add("the settings of the start"));
        startup.undo();
        assertEquals(List.of("the settings"), published);
        assertTrue(masterKey.isUnlocked());
    }

    @Test
    void testWhatKeepsTheCurrentKeyKeepsTheNextSecret() {
        masterKey.setNextSecret(NEXT);

        masterKey.addVersion(other(), 2, test().kcv());
        assertHolds(1, true);
        masterKey.writeNewer(2);
        assertHolds(1, true);
        // Let go of, below the current one: only a switch to an older version makes it so.
        masterKey.install(test(), 3);
        masterKey.addVersion(other(), 2, test().kcv());
        masterKey.setNextSecret(NEXT);
        assertTrue(masterKey.retire(2));
        assertHolds(3, true);
        assertFalse(masterKey.lockIfInstalled(other().kcv()), "another key is not the one to lock");
        assertHolds(3, true);
    }

    @Test
    void testATryWhichEndsTakesNothingFromTheStone() {
        masterKey.setNextSecret(NEXT);
        final byte[] sealed = masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN);
        sealed[2] = 9;
        masterKey.setKnownVersions(List.of(1, 9));

        for (final Runnable check : List.<Runnable>of(
                masterKey::lock,
                () -> assertTrue(assertThrows(CryptoException.class, () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, sealed)).getMessage().contains("is locked")),
                () -> masterKey.open(MasterKey.Purpose.VALUES, AAD, "nothing".getBytes(StandardCharsets.UTF_8)))) {
            final MasterKey.Material material = other();
            assertThrows(EDSException.class, () -> masterKey.unlockIf(material, 5, () -> {
                check.run();
                return true;
            }));
            assertHolds(1, true);
            assertArrayEquals(new byte[material.valueKey().length], material.valueKey(), "wiped");
        }
    }

    @Test
    void testAVersionLoadedInATryWhichFailsIsWiped() {
        final MasterKey.Material beside = test();
        final MasterKey.Material tried = other();
        final String triedKcv = tried.kcv();

        assertThrows(IllegalStateException.class, () -> masterKey.unlockIf(tried, 5, () -> {
            assertTrue(masterKey.addVersion(beside, 6, triedKcv));
            throw new IllegalStateException("refused");
        }));

        assertArrayEquals(new byte[beside.rowKey().length], beside.rowKey());
        assertHolds(1, false);
        assertEquals(List.of(1), masterKey.loadedVersions());
    }

    @Test
    void testAVersionIsAddedOnlyBesideTheKeyItWasGivenWithAndElseItsKeysAreWiped() {
        masterKey.setKnownVersions(List.of(1));
        final MasterKey.Material material = other();

        assertFalse(masterKey.addVersion(material, 2, other().kcv()));

        assertEquals(List.of(1), masterKey.loadedVersions());
        assertFalse(masterKey.isKnownVersion(2));
        assertArrayEquals(new byte[material.valueKey().length], material.valueKey());
        assertArrayEquals(new byte[material.rowKey().length], material.rowKey());
        final MasterKey.Material late = other();
        masterKey.lock();
        final String installed = test().kcv();
        assertThrows(EDSException.class, () -> masterKey.addVersion(late, 2, installed));
        assertArrayEquals(new byte[late.hmacKey().length], late.hmacKey());
    }

    @Test
    void testANextSecretIsKeptOnlyBesideTheKeyItWasGivenWith() {
        assertEquals(MasterKey.Kept.KEY_CHANGED, masterKey.keepNextSecret(NEXT, other().kcv()));
        assertHolds(1, false);
        assertEquals(MasterKey.Kept.HELD, masterKey.keepNextSecret(NEXT, test().kcv()));
        assertArrayEquals(NEXT, masterKey.getNextSecret(test().kcv()));
        assertNull(masterKey.getNextSecret(other().kcv()), "nobody who works with another key gets it");

        // The take-over: a secret which was checked before it comes too late, and is not held beside the new key.
        masterKey.addVersion(other(), 2, test().kcv());
        masterKey.switchTo(2);
        assertEquals(MasterKey.Kept.KEY_CHANGED, masterKey.keepNextSecret(NEXT, test().kcv()));
        assertHolds(2, false);
    }

    @Test
    void testAValueReadWithAnEarlierKeyDoesNotLockTheKeyOfNow() {
        final MasterKey.Installed earlier = masterKey.current();
        masterKey.install(other(), 1);
        masterKey.setKnownVersions(List.of(1, 9));

        assertFalse(masterKey.unavailable(earlier, 9, true).getMessage().contains("is locked"));

        assertHolds(1, false);
    }

    @Test
    void testTheVersionOfAStoredTextIsReadFromItsHeader() {
        final String sealed = Base64.getEncoder().encodeToString(masterKey.seal(MasterKey.Purpose.VALUES, AAD, PLAIN));

        assertEquals(1, MasterKey.versionOf(sealed));
        assertEquals(-1, MasterKey.versionOf(null));
        assertEquals(-1, MasterKey.versionOf("AQ"));
        assertEquals(-1, MasterKey.versionOf("!!!!not base64"));
        assertEquals(-1, MasterKey.versionOf("AAAB" + "AAAA"));
    }

    @Test
    void testTheKeyCheckValueIsOfTheCurrentVersion() {
        assertEquals(test().kcv(), masterKey.getKcv());
        masterKey.addVersion(other(), 2, test().kcv());
        masterKey.switchTo(2);

        assertEquals(other().kcv(), masterKey.getKcv());
    }

    @Test
    void testTheMaterialOfTheSameSecretIsEqualAndOthersAreNot() {
        final MasterKey.Material material = test();
        final Object foreign = "not material";

        assertEquals(material, test());
        assertEquals(material.hashCode(), test().hashCode());
        assertNotEquals(material, other());
        assertNotEquals(foreign, material);
        assertNotEquals(material, absent());
    }

    // Nothing, as a value the analysers do not see through: equals(null) is what is tested.
    private static Object absent() {
        return null;
    }
}
