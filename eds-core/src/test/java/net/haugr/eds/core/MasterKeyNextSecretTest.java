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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>S1: the stone takes the next MasterKey with the request which gives it the current one (the optional
 * {@code nextSecret} of the MasterKey request), in memory only, with the same checks as a next key from a source. The
 * names of the tests say the acceptance criterion of round9/S1.md they prove.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyNextSecretTest extends DatabaseSetup {

    /** The MasterKey of the test data, version 1. */
    private static final String CURRENT = TEST_MASTERKEY_SECRET;
    /** The key which replaces it, and the version 2 of a replacement. */
    private static final String NEXT = NEW_MASTERKEY_SECRET;
    private static final String OTHER = passphraseOf("Another Next MasterKey");
    private static final String WEAK = "password";
    private static final String INVALID = "Invalid credentials.";
    private static final String VERSION_1_USED = "MasterKey version 1 of this EDS";
    private static final String KEPT_IN_MEMORY = "The next MasterKey was given with the request and is kept in memory";

    @BeforeEach
    void quickFailures() {
        MasterKey.setUnauthenticatedFailureMillis(0);
        MasterKey.forgetUnauthenticatedRead();
        MasterKey.getInstance().setNextSecret(null);
    }

    @AfterEach
    void alone() {
        MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
        MasterKey.forgetUnauthenticatedRead();
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.setNewerDelayMillis(MasterKey.DEFAULT_NEWER_DELAY_MILLIS);
        System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
        System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private MasterKeyRequest request(final String account, final String secret, final String next) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, account);
        request.setSecret(bytes(secret));
        if (next != null) {
            request.setNextSecret(bytes(next));
        }

        return request;
    }

    private MasterKeyResponse give(final String secret, final String next) {
        return prepareManagementBean().masterKey(request(Constants.ADMIN_ACCOUNT, secret, next));
    }

    private static void assertAnswer(final ReturnCode code, final MasterKeyResponse response) {
        assertEquals(code.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    /** A restart of the stone, as far as the keys go: nothing is loaded, and nothing is held. */
    private static void restart() {
        MasterKey.getInstance().lock();
        MasterKey.getInstance().setNextSecret(null);
    }

    private static void startAs(final boolean locked) {
        if (locked) {
            restart();
        } else {
            installTestMasterKey();
        }
    }

    private static byte[] held() {
        return MasterKey.getInstance().getNextSecret();
    }

    private MasterKeyRotationResponse rotate() {
        return prepareManagementBean().masterKeyRotation(
                prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));
    }

    /** The replacement is started with a next key which a request gave: no source of any kind. */
    private void startReplacement() {
        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));
        final MasterKeyRotationResponse response = rotate();
        assertTrue(response.isOk(), response.getReturnMessage());
        entityManager.clear();
    }

    /** The steps of the job, in the transaction of the test. */
    private final class Here implements MasterKeyRotationJob.Steps {

        @Override
        public <T> T run(final Function<MasterKeyRotationManager, T> work) {
            final T result = work.apply(new MasterKeyRotationManager(settings, entityManager));
            entityManager.flush();
            entityManager.clear();
            return result;
        }
    }

    /** What the stone which runs the job does when the new MasterKey takes over. */
    private static final class Told implements MasterKeyRotationJob.Events {

        @Override
        public void flipped(final int version) {
            MasterKey.getInstance().switchTo(version);
        }

        @Override
        public void retired(final List<Integer> versions) {
            versions.forEach(MasterKey.getInstance()::retire);
        }
    }

    /** What another stone does when the new MasterKey takes over: nothing, it learns of it from the database. */
    private static final class OtherStone implements MasterKeyRotationJob.Events {

        @Override
        public void flipped(final int version) {
            // Only the database changes.
        }

        @Override
        public void retired(final List<Integer> versions) {
            // Only the database changes.
        }
    }

    private MasterKeyRotationJob.Result runToTheEnd(final MasterKeyRotationJob.Events events) {
        return new MasterKeyRotationJob(new Here(), events, batches -> { }, 0, millis -> { }).run();
    }

    private String rowsOfTheMasterKeys() {
        entityManager.flush();
        final List<?> rows = entityManager.createNativeQuery(
                "SELECT version, kcv, kdf_salt, kdf_iterations, state FROM eds_masterkey ORDER BY version")
                .getResultList();
        final List<String> text = new ArrayList<>();
        for (final Object row : rows) {
            text.add(Arrays.deepToString((Object[]) row));
        }

        return text.toString();
    }

    private void removeTheAccounts() {
        entityManager.clear();
        entityManager.createNativeQuery("DELETE FROM eds_members").executeUpdate();
        deleteCircles(entityManager);
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        entityManager.createQuery("delete from SettingEntity").executeUpdate();
        entityManager.clear();
        MasterKey.getInstance().lock();
    }

    private static boolean allZero(final byte[] bytes) {
        for (final byte value : bytes) {
            if (value != 0) {
                return false;
            }
        }

        return true;
    }

    private static Path write(final String secret) throws IOException {
        final Path file = Files.createTempFile("masterkey-", ".txt");
        file.toFile().deleteOnExit();
        Files.write(file, bytes(secret));

        return file;
    }

    // =========================================================================
    // Criteria 2 and 3: a locked and an unlocked stone take the next key
    // =========================================================================

    /** Criterion 2: a locked stone given the secret, the passphrase and a valid next key holds it, and may replace. */
    @Test
    void testCriterion2ALockedStoneGivenTheNextKeyHoldsItAndTheReplacementStarts() {
        restart();

        final MasterKeyResponse response = give(CURRENT, NEXT);

        assertAnswer(ReturnCode.SUCCESS, response);
        assertEquals("MasterKey unlocked.", response.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertTrue(MasterKey.getInstance().hasNextSecret());
        assertArrayEquals(bytes(NEXT), held());

        final MasterKeyRotationResponse started = rotate();
        assertTrue(started.isOk(), started.getReturnMessage());
    }

    /** Criterion 3: an unlocked stone takes it too, the same key again is a success, another one is refused. */
    @Test
    void testCriterion3AnUnlockedStoneTakesTheNextKeyAndRefusesAnotherOne() {
        final MasterKeyResponse first = give(CURRENT, NEXT);
        assertAnswer(ReturnCode.SUCCESS, first);
        assertEquals("MasterKey unlocked.", first.getReturnMessage());
        assertArrayEquals(bytes(NEXT), held());

        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));
        assertArrayEquals(bytes(NEXT), held());

        final MasterKeyResponse other = give(CURRENT, OTHER);
        assertAnswer(ReturnCode.ILLEGAL_ACTION, other);
        assertEquals(MasterKeyManager.ANOTHER_NEXT, other.getReturnMessage());
        assertArrayEquals(bytes(NEXT), held());
    }

    /** Criterion 3, Q6: an unlocked stone does not take the old secret with the new key as a take-over. */
    @Test
    void testCriterion3AnUnlockedStoneAfterTheTakeOverRefusesTheOldSecret() {
        startReplacement();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        assertEquals(2, MasterKey.getInstance().getVersion());

        final MasterKeyResponse response = give(CURRENT, NEXT);

        assertAnswer(ReturnCode.ILLEGAL_ACTION, response);
        assertEquals(MasterKeyManager.DIFFERENT_SECRET, response.getReturnMessage());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    // =========================================================================
    // Criterion 4: refusals leave everything as it was
    // =========================================================================

    /** Criterion 4: too weak, on a locked stone and on an unlocked one. */
    @Test
    void testCriterion4ATooWeakNextKeyIsRefusedAndNothingChanges() {
        assertAnswer(ReturnCode.VERIFICATION_WARNING, give(CURRENT, WEAK));
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret());

        restart();
        assertAnswer(ReturnCode.VERIFICATION_WARNING, give(CURRENT, WEAK));
        assertFalse(MasterKey.getInstance().isUnlocked(), "a locked stone stays locked");
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /** Criterion 4: the current key, on a locked and an unlocked stone; an unlocked one keeps the key it held. */
    @Test
    void testCriterion4TheCurrentKeyIsRefusedAndNothingChanges() {
        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));

        final MasterKeyResponse unlocked = give(CURRENT, CURRENT);
        assertAnswer(ReturnCode.ILLEGAL_ACTION, unlocked);
        assertTrue(unlocked.getReturnMessage().contains(VERSION_1_USED), unlocked.getReturnMessage());
        assertArrayEquals(bytes(NEXT), held(), "the unlocked stone keeps the next key it held");

        restart();
        assertAnswer(ReturnCode.ILLEGAL_ACTION, give(CURRENT, CURRENT));
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /** Criterion 4: a key which was replaced, on a locked and an unlocked stone. */
    @Test
    void testCriterion4ARetiredKeyIsRefusedAndNothingChanges() {
        startReplacement();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        assertEquals(2, MasterKey.getInstance().getVersion());

        final MasterKeyResponse unlocked = give(NEXT, CURRENT);
        assertAnswer(ReturnCode.ILLEGAL_ACTION, unlocked);
        assertTrue(unlocked.getReturnMessage().contains(VERSION_1_USED), unlocked.getReturnMessage());
        assertFalse(MasterKey.getInstance().hasNextSecret());

        restart();
        assertAnswer(ReturnCode.ILLEGAL_ACTION, give(NEXT, CURRENT));
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /** Criterion 4: with a replacement under way, only the key of the row NEXT, on a locked and an unlocked stone. */
    @Test
    void testCriterion4WithAReplacementUnderWayOnlyItsKeyIsAccepted() {
        startReplacement();
        MasterKey.getInstance().setNextSecret(null);

        final MasterKeyResponse unlocked = give(CURRENT, OTHER);
        assertAnswer(ReturnCode.ILLEGAL_ACTION, unlocked);
        assertEquals("A replacement of the MasterKey by version 2 is under way: "
                + "the next MasterKey must be the one it replaces with.", unlocked.getReturnMessage());
        assertFalse(MasterKey.getInstance().hasNextSecret());

        restart();
        assertAnswer(ReturnCode.ILLEGAL_ACTION, give(CURRENT, OTHER));
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    // =========================================================================
    // Criterion 5: what is done before the authentication
    // =========================================================================

    /** Criterion 5: a wrong passphrase gives the answer of today, with a good, a weak or no next key, locked or not. */
    @Test
    void testCriterion5AWrongPassphraseIsAnsweredAsBeforeWhateverTheNextKey() {
        for (final boolean locked : List.of(true, false)) {
            for (final String next : new String[] {null, NEXT, WEAK, CURRENT}) {
                startAs(locked);
                final MasterKeyRequest request = request(Constants.ADMIN_ACCOUNT, CURRENT, next);
                request.setCredential(bytes("not the passphrase of the administrator"));

                final MasterKeyResponse response = prepareManagementBean().masterKey(request);

                assertAnswer(ReturnCode.AUTHENTICATION_WARNING, response);
                assertEquals(INVALID, response.getReturnMessage());
                assertFalse(MasterKey.getInstance().hasNextSecret());
                assertEquals(!locked, MasterKey.getInstance().isUnlocked());
            }
        }
    }

    /** Criterion 5: a wrong secret is the wrong-secret answer, with a next key or without; a weak one is not read. */
    @Test
    void testCriterion5AWrongSecretIsTheWrongSecretAnswerWithAnyNextKey() {
        for (final String next : new String[] {null, NEXT, WEAK, OTHER}) {
            restart();

            final MasterKeyResponse response = give(passphraseOf("Neither of the two"), next);

            assertAnswer(ReturnCode.AUTHENTICATION_WARNING, response);
            assertEquals(INVALID, response.getReturnMessage());
            assertFalse(MasterKey.getInstance().isUnlocked());
        }
    }

    /** Criterion 5: the name of another account is answered as a wrong passphrase, locked or not, with a next key. */
    @Test
    void testCriterion5AnotherAccountsNameIsAnsweredAsAWrongPassphrase() {
        for (final boolean locked : List.of(true, false)) {
            startAs(locked);

            final MasterKeyResponse response = prepareManagementBean().masterKey(request(MEMBER_1, CURRENT, NEXT));

            assertAnswer(ReturnCode.AUTHENTICATION_WARNING, response);
            assertEquals(INVALID, response.getReturnMessage());
            assertFalse(MasterKey.getInstance().hasNextSecret());
        }
    }

    // =========================================================================
    // Criterion 6: only the Stone Administrator
    // =========================================================================

    /** Criterion 6: a Member with a good next key is refused as today and no key is kept, locked or not. */
    @Test
    void testCriterion6OnlyTheStoneAdministratorCanGiveTheNextKey() {
        for (final String account : new String[] {MEMBER_1, MEMBER_2}) {
            for (final boolean locked : List.of(true, false)) {
                startAs(locked);

                final MasterKeyResponse response = prepareManagementBean().masterKey(request(account, CURRENT, NEXT));

                assertAnswer(ReturnCode.AUTHENTICATION_WARNING, response);
                assertEquals(INVALID, response.getReturnMessage());
                assertFalse(MasterKey.getInstance().hasNextSecret(), account + " locked: " + locked);
            }
        }
    }

    // =========================================================================
    // Criteria 7, 8 and 11c: a restart in the window of a replacement
    // =========================================================================

    /** Criterion 7: a stone restarted with a replacement under way is unlocked with both keys and loads the version. */
    @Test
    void testCriterion7AStoneRestartedInTheWindowIsUnlockedWithBothKeys() {
        startReplacement();
        restart();

        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));

        assertTrue(MasterKey.getInstance().isLoaded(2), "the version of the row NEXT is loaded");
        assertTrue(MasterKey.getInstance().hasNextSecret());
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()), "the job goes on to the take-over");
        assertEquals(2, MasterKey.getInstance().getVersion());
    }

    /**
     * Criterion 7, case (a): the replacement has sealed the row of the Stone Administrator with the version 2 already,
     * and the stone restarted in the window. The next key must be loaded before the administrator is authenticated, or
     * the row can't be read: a stone which loaded it later would refuse the very request which gives it.
     */
    @Test
    void testCriterion7TheAdministratorRowSealedWithTheNextVersionIsReadWithTheKeyOfTheRequest() {
        startReplacement();
        final String before = String.valueOf(Seals.seal(entityManager, "eds_members", administratorRow()));
        RowSealListener.withoutCheck(() -> new MasterKeyRotationManager(settings, entityManager)
                .rewrap(MasterKeyRotationManager.Table.MEMBERS, 2, 0, 1000));
        entityManager.flush();
        entityManager.clear();
        assertFalse(before.equals(String.valueOf(Seals.seal(entityManager, "eds_members", administratorRow()))),
                "the row of the administrator is sealed with the version 2");
        restart();

        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));

        assertTrue(MasterKey.getInstance().isLoaded(2), "the version of the row NEXT is loaded");
        assertTrue(MasterKey.getInstance().hasNextSecret());
    }

    private long administratorRow() {
        return ((Number) entityManager.createNativeQuery("SELECT id FROM eds_members WHERE name = ?1")
                .setParameter(1, Constants.ADMIN_ACCOUNT).getSingleResult()).longValue();
    }

    /** Criterion 7: without the next key, the stone unlocks as today, and warns that it has no key for the version. */
    @Test
    void testCriterion7WithoutTheNextKeyTheStoneUnlocksAsTodayAndWarns() {
        startReplacement();
        restart();

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertAnswer(ReturnCode.SUCCESS, give(CURRENT, null));
            assertTrue(log.warnings().stream()
                            .anyMatch(line -> line.contains("This stone has no source for the MasterKey version 2")),
                    String.valueOf(log.warnings()));
        }

        assertFalse(MasterKey.getInstance().isLoaded(2));
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /** Criterion 8: after the take-over, a locked stone is unlocked with the old and new key, and holds no next key. */
    @Test
    void testCriterion8AfterTheTakeOverALockedStoneIsUnlockedWithTheOldAndTheNewKey() {
        startReplacement();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        // The old version is not retired yet, as between the take-over and the finish of Tolk.
        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'ACTIVE' WHERE version = 1").executeUpdate();
        entityManager.clear();
        restart();

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));
            assertTrue(log.warnings().stream().anyMatch(line -> line.contains("not retired yet")),
                    String.valueOf(log.warnings()));
        }

        assertEquals(2, MasterKey.getInstance().getVersion(), "the new key is the current one");
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions(), "nothing older is loaded");
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /** Criterion 8: with neither key right, the answer is the wrong-secret answer of today. */
    @Test
    void testCriterion8WithNeitherKeyRightTheAnswerIsTheWrongSecretAnswer() {
        startReplacement();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        entityManager.clear();
        restart();

        final MasterKeyResponse response = give(passphraseOf("Wrong One"), passphraseOf("Wrong Two"));

        assertAnswer(ReturnCode.AUTHENTICATION_WARNING, response);
        assertEquals(INVALID, response.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /** Criterion 11c: a stone restarted in the window and given the next key switches at another stone's take-over. */
    @Test
    void testCriterion11cAGivenKeyLetsTheStoneSwitchAtTheTakeOverOfAnotherStone() {
        startReplacement();
        restart();
        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new OtherStone()));
        entityManager.clear();

        assertTrue(new MasterKeyManager(settings, entityManager).refreshVersions());

        assertTrue(MasterKey.getInstance().isUnlocked());
        assertEquals(2, MasterKey.getInstance().getVersion());
    }

    /** Criterion 11c: a stone which has the old key alone locks at the take-over of another stone, as today. */
    @Test
    void testCriterion11cWithoutTheKeyTheStoneLocksAtTheTakeOverOfAnotherStone() {
        startReplacement();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new OtherStone()));
        entityManager.clear();
        // This stone is the one which was given the old key alone: it loaded nothing of the version 2.
        restart();
        installTestMasterKey();
        MasterKey.getInstance().setKnownVersions(List.of(1, 2));

        assertFalse(new MasterKeyManager(settings, entityManager).refreshVersions());

        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    // =========================================================================
    // Criterion 9: memory only
    // =========================================================================

    /** Criterion 9: the key is gone at the take-over, and the replacement ran with no source. */
    @Test
    void testCriterion9TheKeyIsGoneAtTheTakeOver() {
        startReplacement();
        assertTrue(MasterKey.getInstance().hasNextSecret());

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        assertEquals(2, MasterKey.getInstance().getVersion());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /** Criterion 9: a restart forgets it, and the database has nothing of it: the replacement is refused again. */
    @Test
    void testCriterion9ARestartForgetsTheKeyAndTheDatabaseHoldsNothingOfIt() throws IOException {
        final String before = rowsOfTheMasterKeys();
        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));
        assertEquals(before, rowsOfTheMasterKeys(), "the request writes nothing to eds_masterkey");

        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, write(CURRENT).toUri().toString());
        restart();
        assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());

        assertFalse(MasterKey.getInstance().hasNextSecret());
        final MasterKeyRotationResponse refused = rotate();
        assertFalse(refused.isOk());
        assertTrue(refused.getReturnMessage().contains("source of the next MasterKey"), refused.getReturnMessage());
        assertEquals(before, rowsOfTheMasterKeys());
    }

    /** Criterion 9: what the replacement writes is the row NEXT, and giving the key again writes nothing more. */
    @Test
    void testCriterion9OnlyTheReplacementWritesARow() {
        final String before = rowsOfTheMasterKeys();
        startReplacement();
        final String during = rowsOfTheMasterKeys();
        assertFalse(before.equals(during));
        assertTrue(during.contains("NEXT"), during);

        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));

        assertEquals(during, rowsOfTheMasterKeys());
    }

    // =========================================================================
    // Criteria 10 and 11: the source, and no replacement of a held key
    // =========================================================================

    /** Criterion 10: the key of the source of the start and the same key by request agree; another one is refused. */
    @Test
    void testCriterion10TheSourceAndTheRequestAgreeOrTheSourceWins() throws IOException {
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, write(CURRENT).toUri().toString());
        System.setProperty(MasterKeyManager.NEXT_URL_PROPERTY, write(NEXT).toUri().toString());
        restart();
        assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
        assertArrayEquals(bytes(NEXT), held());

        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, NEXT));
        assertArrayEquals(bytes(NEXT), held());

        assertAnswer(ReturnCode.ILLEGAL_ACTION, give(CURRENT, OTHER));
        assertArrayEquals(bytes(NEXT), held(), "the source's key stays");
    }

    /** Criterion 11: a held key is not replaced, whatever its source. */
    @Test
    void testCriterion11AHeldKeyIsNeverReplaced() {
        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, OTHER));

        assertAnswer(ReturnCode.ILLEGAL_ACTION, give(CURRENT, NEXT));

        assertArrayEquals(bytes(OTHER), held());
    }

    /** Criterion 11: two threads which give different keys at once end with one kept and one refused. */
    @Test
    void testCriterion11TwoDifferentKeysAtOnceEndWithOneWinner() throws InterruptedException, ExecutionException {
        final MasterKey masterKey = MasterKey.getInstance();
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 200; round++) {
                masterKey.setNextSecret(null);
                final CyclicBarrier barrier = new CyclicBarrier(2);
                final Future<Boolean> one = pool.submit(() -> {
                    barrier.await();
                    return masterKey.keepNextSecret(bytes(NEXT));
                });
                final Future<Boolean> two = pool.submit(() -> {
                    barrier.await();
                    return masterKey.keepNextSecret(bytes(OTHER));
                });

                assertTrue(one.get() ^ two.get(), "exactly one of them is kept, round " + round);
                assertTrue(masterKey.hasNextSecret());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Criterion 11: the compare-and-set keeps a copy, accepts the same key again and refuses another. */
    @Test
    void testCriterion11KeepNextSecretKeepsACopyAndAcceptsOnlyTheSameKey() {
        final MasterKey masterKey = MasterKey.getInstance();
        final byte[] first = bytes(NEXT);

        assertTrue(masterKey.keepNextSecret(first));
        Arrays.fill(first, (byte) 0);
        assertArrayEquals(bytes(NEXT), masterKey.getNextSecret(), "what is kept is a copy");
        assertTrue(masterKey.keepNextSecret(bytes(NEXT)));
        assertFalse(masterKey.keepNextSecret(bytes(OTHER)));
        assertArrayEquals(bytes(NEXT), masterKey.getNextSecret());
    }

    // =========================================================================
    // Criteria 11a and 11b: a request is done or refused as a whole; the wipe
    // =========================================================================

    /** Criterion 11a: the settings do not hold, so the unlock fails: nothing is kept and the stone stays locked. */
    @Test
    void testCriterion11aASettingsFailureLeavesTheStoneLockedWithoutAKey() {
        restart();
        entityManager.createNativeQuery("UPDATE eds_settings SET setting = 'true' WHERE name = ?1")
                .setParameter(1, StandardSetting.SHOW_CIRCLES.getKey()).executeUpdate();
        entityManager.clear();

        final MasterKeyResponse tampered = give(CURRENT, NEXT);

        assertFalse(tampered.isOk());
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /**
     * Criterion 11a, the order: the next key is kept only after the unlock has succeeded. The last step of the unlock
     * after the checks of the key, the removal of a stored source of an older stone, fails here (a trigger of the
     * database), so a stone which kept the key right after its check would stay locked and hold it.
     */
    @Test
    void testCriterion11aAFailureAfterTheCheckOfTheKeyLeavesNoKeyHeld() {
        final MasterKeyResponse response = giveWhileTheStoredSourceIsRemoved(true, () -> { }, () -> { });

        assertFalse(response.isOk(), "the unlock failed after the check of the key");
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret(), "a request which did not unlock keeps no key");
    }

    /**
     * The window of two requests: while this one is in its last step, another unlocks the stone without the next key.
     * The keys this one tried are discarded, the stone keeps the first install, and the key this one gave must still
     * load the version of the replacement under way, or the take-over would find the key held and the version not.
     */
    @Test
    void testAnotherRequestUnlockingFirstLeavesTheVersionOfTheReplacementLoadedByTheKeyKept() {
        final byte[] installedByTheOther = bytes(CURRENT);

        final MasterKeyResponse response = giveWhileTheStoredSourceIsRemoved(false, () -> {
            final Thread other = new Thread(() -> MasterKey.getInstance().install(deriveTestKey(installedByTheOther), 1));
            other.start();
            try {
                other.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, this::startReplacement);

        assertAnswer(ReturnCode.SUCCESS, response);
        assertTrue(MasterKey.getInstance().hasNextSecret());
        assertTrue(MasterKey.getInstance().isLoaded(2), "the version of the row NEXT is loaded beside the first");
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()), "the job goes on to the take-over");
        assertEquals(2, MasterKey.getInstance().getVersion());
    }

    /** A refused request changes nothing in memory: a held key which differs is refused before a version is loaded. */
    @Test
    void testARefusedKeyLoadsNoVersionOfTheReplacementUnderWay() {
        startReplacement();
        restart();
        assertAnswer(ReturnCode.SUCCESS, give(CURRENT, null));
        assertFalse(MasterKey.getInstance().isLoaded(2));
        MasterKey.getInstance().setNextSecret(bytes(OTHER));

        final MasterKeyResponse response = give(CURRENT, NEXT);

        assertAnswer(ReturnCode.ILLEGAL_ACTION, response);
        assertFalse(MasterKey.getInstance().isLoaded(2), "the refused request loaded nothing");
        assertArrayEquals(bytes(OTHER), held());
    }

    /**
     * Gives the keys to a locked stone whose database holds a source of an older stone: the unlock ends with its
     * removal, which is where the trigger of the database acts, after the key given is checked.
     *
     * @param fail  Whether the removal fails
     * @param other   What happens in the removal, on this thread, before it ends
     * @param prepare What the database holds before: it is rolled back, as the trigger is made before it
     * @return The answer
     */
    private MasterKeyResponse giveWhileTheStoredSourceIsRemoved(final boolean fail, final Runnable other,
                                                                final Runnable prepare) {
        // A statement of the schema ends the transaction of the test: the trigger is made, and dropped, with nothing in it.
        entityManager.createNativeQuery("CREATE TRIGGER in_the_removal BEFORE DELETE ON eds_settings FOR EACH ROW "
                + "CALL \"" + InTheRemoval.class.getName() + "\"").executeUpdate();
        InTheRemoval.fail = fail;
        InTheRemoval.other = other;
        try {
            prepare.run();
            final SettingEntity old = new SettingEntity();
            old.setName(MasterKeyManager.STORED_SOURCE);
            old.setSetting("https://keys.example.com/masterkey");
            dao.save(old);
            SettingsSeal.renew(dao);
            entityManager.flush();
            entityManager.clear();
            restart();

            return give(CURRENT, NEXT);
        } finally {
            InTheRemoval.fail = false;
            InTheRemoval.other = () -> { };
            entityManager.clear();
            entityManager.getTransaction().rollback();
            entityManager.getTransaction().begin();
            entityManager.createNativeQuery("DROP TRIGGER in_the_removal").executeUpdate();
        }
    }

    /** The trigger of the database which acts when a setting is removed: it runs a step, and may make it fail. */
    public static final class InTheRemoval implements org.h2.api.Trigger {

        static volatile boolean fail;
        static volatile Runnable other = () -> { };

        @Override
        public void fire(final java.sql.Connection connection, final Object[] oldRow, final Object[] newRow)
                throws java.sql.SQLException {
            other.run();
            if (fail) {
                throw new java.sql.SQLException("The removal fails, for the test.");
            }
        }
    }

    /** Criterion 11a: a locked stone whose passphrase is wrong has no key and is locked. */
    @Test
    void testCriterion11aAWrongPassphraseLeavesTheStoneLockedWithoutAKey() {
        restart();
        final MasterKeyRequest wrong = request(Constants.ADMIN_ACCOUNT, CURRENT, NEXT);
        wrong.setCredential(bytes("not the passphrase"));

        assertAnswer(ReturnCode.AUTHENTICATION_WARNING, prepareManagementBean().masterKey(wrong));

        assertFalse(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    /** Criterion 11b: the request holds no secret afterwards, in every answer, also when the stone refuses it. */
    @Test
    void testCriterion11bTheRequestHoldsNoSecretAfterwards() {
        for (final String next : new String[] {NEXT, WEAK}) {
            for (final boolean locked : List.of(true, false)) {
                startAs(locked);
                final MasterKeyRequest request = request(Constants.ADMIN_ACCOUNT, CURRENT, next);
                final byte[] secret = request.getSecret();
                final byte[] nextSecret = request.getNextSecret();
                final byte[] credential = request.getCredential();

                prepareManagementBean().masterKey(request);

                final String which = "next " + next + ", locked " + locked;
                assertTrue(allZero(secret), "secret, " + which);
                assertTrue(allZero(nextSecret), "nextSecret, " + which);
                assertTrue(allZero(credential), "credential, " + which);
                MasterKey.getInstance().setNextSecret(null);
            }
        }
    }

    /** Criterion 11b: also when a Member is refused before anything is read. */
    @Test
    void testCriterion11bARefusedRequestIsWipedToo() {
        final MasterKeyRequest request = request(MEMBER_1, CURRENT, NEXT);
        final byte[] nextSecret = request.getNextSecret();

        assertFalse(prepareManagementBean().masterKey(request).isOk());

        assertTrue(allZero(nextSecret));
    }

    // =========================================================================
    // The first setup, and the log
    // =========================================================================

    /** Q3: the first setup of a stone does not take a next key; the stone is not set up by the request. */
    @Test
    void testTheFirstSetupRefusesTheNextKey() {
        removeTheAccounts();

        final MasterKeyResponse response = give(NEXT, OTHER);

        assertAnswer(ReturnCode.ILLEGAL_ACTION, response);
        assertEquals("Give the next MasterKey after the stone is set up.", response.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertNull(dao.findCurrentMasterKey());
    }

    private List<String> everythingSaid(final List<LogCapture> captures, final List<MasterKeyResponse> answers) {
        final List<String> lines = new ArrayList<>();
        for (final LogCapture capture : captures) {
            lines.addAll(capture.debugs());
            lines.addAll(capture.infos());
            lines.addAll(capture.warnings());
            lines.addAll(capture.errors());
        }
        answers.forEach(answer -> lines.add(answer.getReturnMessage()));

        return lines;
    }

    private List<MasterKeyResponse> theCasesOf2To10() {
        final List<MasterKeyResponse> answers = new ArrayList<>();
        answers.add(give(CURRENT, NEXT));
        answers.add(give(CURRENT, OTHER));
        answers.add(give(CURRENT, CURRENT));
        answers.add(give(CURRENT, WEAK));
        restart();
        answers.add(give(CURRENT, WEAK));
        answers.add(give(CURRENT, NEXT));
        startReplacement();
        restart();
        answers.add(give(CURRENT, OTHER));
        answers.add(give(CURRENT, NEXT));
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        entityManager.clear();
        restart();
        answers.add(give(CURRENT, NEXT));
        answers.add(give(passphraseOf("Wrong One"), NEXT));

        return answers;
    }

    /** Criterion 12: no secret in a log, an answer or an exception message, over the cases of 2 to 10. */
    @Test
    void testCriterion12NoSecretIsLoggedOrAnswered() {
        final List<String> secrets = new ArrayList<>();
        for (final String secret : new String[] {CURRENT, NEXT, OTHER, WEAK}) {
            secrets.add(secret);
            secrets.add(Base64.getEncoder().encodeToString(bytes(secret)));
        }

        try (LogCapture manager = LogCapture.ofDebug(MasterKeyManager.class);
             LogCapture key = LogCapture.ofDebug(MasterKey.class)) {
            final List<MasterKeyResponse> answers = theCasesOf2To10();

            final List<String> lines = everythingSaid(List.of(manager, key), answers);
            assertTrue(lines.stream().anyMatch(line -> line.contains(KEPT_IN_MEMORY)), String.valueOf(lines));
            for (final String line : lines) {
                for (final String secret : secrets) {
                    assertFalse(line.contains(secret), "a secret is in: " + line);
                }
            }
        }
    }
}
