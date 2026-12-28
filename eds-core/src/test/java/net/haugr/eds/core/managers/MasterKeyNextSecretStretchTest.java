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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.core.AuthLimitBean;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.MasterKeySeal;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What the stone does with a next key before the Stone Administrator is authenticated is counted in
 * stretches of a secret (the test hook {@link MasterKeyManager#derivations()}): none more for a secret which matches,
 * at most one more for a secret which does not. And what a stretch which takes long must not do: bring a next key beside
 * another current key than the one it was given with.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyNextSecretStretchTest extends DatabaseSetup {

    private static final String NEXT = NEW_MASTERKEY_SECRET;
    private static final String WEAK = "password";
    private static final String WRONG = passphraseOf("Wrong One");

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
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** The stretches of a request of a locked stone with a wrong passphrase, which fails whatever the secret. */
    private int stretches(final String secret, final String next, final boolean passphraseIsRight) {
        MasterKey.getInstance().lock();
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        manager.limitAttempts(new AuthLimitBean(entityManager, settings));
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(secret));
        if (next != null) {
            request.setNextSecret(bytes(next));
        }
        if (!passphraseIsRight) {
            request.setCredential(bytes("not the passphrase of the administrator"));
        }
        final int before = MasterKeyManager.derivations();

        assertThrows(AuthenticationException.class, () -> manager.perform(request));

        return MasterKeyManager.derivations() - before;
    }

    /** A secret which matches and no row NEXT: a next key costs no stretch before the authentication. */
    @Test
    void testCriterion5AMatchingSecretCostsNoMoreWithANextKey() {
        final int without = stretches(TEST_MASTERKEY_SECRET, null, false);

        assertEquals(1, without);
        assertEquals(without, stretches(TEST_MASTERKEY_SECRET, NEXT, false));
        assertEquals(without, stretches(TEST_MASTERKEY_SECRET, WEAK, false));
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /** A secret which does not match: one stretch more, for a next key of any strength, and no more than that. */
    @Test
    void testCriterion5ANonMatchingSecretCostsAtMostOneMoreWithANextKey() {
        final int without = stretches(WRONG, null, true);

        assertEquals(1, without);
        assertEquals(without + 1, stretches(WRONG, NEXT, true));
        assertEquals(without + 1, stretches(WRONG, WEAK, true));
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /** The old key and the new one between the take-over and the retirement: one stretch more, only if the older version is to be loaded. */
    @Test
    void testTheOlderVersionCostsAStretchOnlyIfTheCurrentOneSealedItsState() {
        MasterKey.getInstance().setNextSecret(bytes(NEXT));
        assertTrue(prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
        final MasterKeyRotationJob stopping = stoppingAfterTheTakeOver();
        assertThrows(IllegalStateException.class, stopping::run);

        // The current version with each of the two, the older one with the new key (which must be none that was used), and with its own.
        assertEquals(4, stretches(TEST_MASTERKEY_SECRET, NEXT, false));
        assertEquals(1, stretches(NEXT, null, false));
        assertEquals(1, stretches(WRONG, null, false));
        assertEquals(2, stretches(WRONG, WEAK, false));

        entityManager.createNativeQuery("UPDATE eds_masterkey SET state_seal = '' WHERE version = 1").executeUpdate();
        entityManager.clear();
        assertEquals(3, stretches(TEST_MASTERKEY_SECRET, NEXT, false));
    }

    /** The job of the replacement, which ends between the take-over and the retirement. */
    private MasterKeyRotationJob stoppingAfterTheTakeOver() {
        final MasterKeyRotationJob.Steps here = new MasterKeyRotationJob.Steps() {
            @Override
            public <T> T run(final Function<MasterKeyRotationManager, T> work) {
                final T result = work.apply(new MasterKeyRotationManager(settings, entityManager));
                entityManager.flush();
                entityManager.clear();
                return result;
            }
        };
        final MasterKeyRotationJob.Events events = new MasterKeyRotationJob.Events() {
            @Override
            public void flipped(final int version) {
                MasterKey.getInstance().switchTo(version);
            }

            @Override
            public void retired(final List<Integer> versions) {
                throw new AssertionError("The job stops before the retirement.");
            }
        };

        return new MasterKeyRotationJob(here, events, batches -> { }, 0, 1, millis -> {
            throw new IllegalStateException("The stone stops here.");
        });
    }

    /** A stone whose first account is not made yet, and which is locked. */
    private void beforeTheClaim() {
        entityManager.createNativeQuery("DELETE FROM eds_members").executeUpdate();
        deleteCircles(entityManager);
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        entityManager.createQuery("delete from SettingEntity").executeUpdate();
        entityManager.clear();
        MasterKey.getInstance().lock();
    }

    /** A next key with a URL is refused whatever the state of the stone, before a source is read: nothing is stretched. */
    @Test
    void testANextKeyWithAUrlIsRefusedBeforeAnythingIsRead() throws IOException {
        final String url = write(TEST_MASTERKEY_SECRET);
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, url);
        try {
            for (final Runnable state : List.<Runnable>of(DatabaseSetup::installTestMasterKey, MasterKey.getInstance()::lock, this::beforeTheClaim)) {
                state.run();
                final boolean unlocked = MasterKey.getInstance().isUnlocked();
                final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
                request.setUrl(url);
                request.setNextSecret(bytes(NEXT));
                final int before = MasterKeyManager.derivations();

                final MasterKeyResponse response = prepareManagementBean().masterKey(request);

                assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
                assertTrue(response.getReturnMessage().contains(Constants.FIELD_NEXT_SECRET), response.getReturnMessage());
                assertEquals(before, MasterKeyManager.derivations(), "no source was read and stretched");
                assertTrue(MasterKey.startUnauthenticatedRead(), "nor was one read which failed");
                MasterKey.forgetUnauthenticatedRead();
                assertEquals(unlocked, MasterKey.getInstance().isUnlocked());
                assertFalse(MasterKey.getInstance().hasNextSecret());
            }
        } finally {
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
        }
    }

    /** What the start of a replacement made is wiped when its request is rolled back, and not loaded. */
    @Test
    void testAVersionWhichIsForgottenIsWiped() {
        MasterKey.getInstance().setNextSecret(bytes(NEXT));
        final MasterKeyRotationManager manager = new MasterKeyRotationManager(settings, entityManager);
        manager.limitAttempts(new AuthLimitBean(entityManager, settings));
        assertTrue(manager.perform(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
        final MasterKey.Material made = manager.startedMaterial();
        assertFalse(Arrays.equals(new byte[made.valueKey().length], made.valueKey()));

        manager.forgetStarted();
        manager.loadStarted();

        assertArrayEquals(new byte[made.valueKey().length], made.valueKey());
        assertNull(manager.startedMaterial());
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
    }

    private static void installOther() {
        MasterKey.getInstance().install(deriveTestKey(bytes(WRONG)), 5);
    }

    /** The row of a next key, whose stretch runs an action first: what happens while the stone stretches it. */
    private static List<MasterKeyEntity> withTheNextRow(final List<MasterKeyEntity> stored, final Runnable during) {
        final boolean[] ready = new boolean[1];
        final MasterKeyEntity row = new MasterKeyEntity() {
            @Override
            public String getKdfSalt() {
                if (ready[0]) {
                    during.run();
                }
                return super.getKdfSalt();
            }
        };
        row.setVersion(2);
        row.setKcv(deriveTestKey(bytes(NEXT)).kcv());
        row.setKdfSalt(Base64.getEncoder().encodeToString(testKdfSalt()));
        row.setKdfIterations(TEST_KDF_ITERATIONS);
        row.setState(MasterKeyState.NEXT);
        row.setStateSeal(MasterKeySeal.seal(row, deriveTestKey(bytes(NEXT)), 1, deriveTestKey(bytes(TEST_MASTERKEY_SECRET))));
        ready[0] = true;

        return List.of(row, stored.getFirst());
    }

    private MasterKeyManager managerWhich(final Runnable during) {
        return new MasterKeyManager(settings, new CommonDao(entityManager) {
            @Override
            public List<MasterKeyEntity> findAllMasterKeys() {
                return withTheNextRow(super.findAllMasterKeys(), during);
            }
        });
    }

    /** The stone gets another key while a look at the database stretches the next key it held: it is not loaded beside that one. */
    @Test
    void testALookWhichStretchesTheNextKeyLoadsNothingBesideAnotherKey() {
        MasterKey.getInstance().setNextSecret(bytes(NEXT));

        managerWhich(MasterKeyNextSecretStretchTest::installOther).refreshVersions();

        assertEquals(List.of(5), MasterKey.getInstance().loadedVersions());
    }

    /** The same at a start: its next source is neither loaded nor kept beside a key which a request gave meanwhile. */
    @Test
    void testAStartWhichStretchesTheNextKeyLoadsAndKeepsNothingBesideAnotherKey() throws IOException {
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, write(TEST_MASTERKEY_SECRET));
        System.setProperty(MasterKeyManager.NEXT_URL_PROPERTY, write(NEXT));
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            managerWhich(MasterKeyNextSecretStretchTest::installOther).loadAtStartup();

            assertTrue(log.warnings().stream().anyMatch(line -> line.contains("the version 2 (NEXT) is not loaded")), String.valueOf(log.warnings()));
            assertTrue(log.warnings().stream().anyMatch(line -> line.contains("is not kept (KEY_CHANGED)")), String.valueOf(log.warnings()));
        } finally {
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }

        assertEquals(List.of(5), MasterKey.getInstance().loadedVersions());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    private static void installOtherIf(final int current) {
        final MasterKey masterKey = MasterKey.getInstance();
        if (masterKey.isUnlocked() && (masterKey.getVersion() == current)) {
            installOther();
        }
    }

    /** The start of a stone with both sources, whose manager reads the rows as they are given. */
    private void startWithBoth(final Function<List<MasterKeyEntity>, List<MasterKeyEntity>> rows) throws IOException {
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, write(TEST_MASTERKEY_SECRET));
        System.setProperty(MasterKeyManager.NEXT_URL_PROPERTY, write(NEXT));
        MasterKey.getInstance().lock();
        try {
            new MasterKeyManager(settings, new CommonDao(entityManager) {
                @Override
                public List<MasterKeyEntity> findAllMasterKeys() {
                    return rows.apply(super.findAllMasterKeys());
                }
            }).loadAtStartup();
        } finally {
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }

    /** A request gives the stone another key before its start has read the row of the next version: that is no unsealed start, and nothing is loaded. */
    @Test
    void testAStartWhichFindsAnotherKeyJudgesNoSealWithIt() throws IOException {
        final long failures = RowSealAlarm.failures();

        startWithBoth(stored -> {
            installOtherIf(1);
            return withTheNextRow(stored, () -> { });
        });

        assertEquals(List.of(5), MasterKey.getInstance().loadedVersions());
        assertEquals(failures, RowSealAlarm.failures());
    }

    /** The stone is locked meanwhile: it stays so, and nothing is judged without a key. */
    @Test
    void testAStartWhichIsLockedMeanwhileLoadsNothing() throws IOException {
        final long failures = RowSealAlarm.failures();

        startWithBoth(stored -> {
            MasterKey.getInstance().lock();
            return withTheNextRow(stored, () -> { });
        });

        assertFalse(MasterKey.getInstance().isUnlocked());
        assertEquals(failures, RowSealAlarm.failures());
    }

    /** The next version takes over while the stone starts: that is left to the next look, which switches to it. */
    @Test
    void testAVersionWhichTakesOverDuringTheStartIsLeftToTheNextLook() throws IOException {
        startWithBoth(stored -> {
            final List<MasterKeyEntity> rows = withTheNextRow(stored, () -> { });
            rows.getFirst().setState(MasterKeyState.ACTIVE);
            rows.getFirst().setStateSeal("");
            return rows;
        });

        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
    }

    /** The same while the start stretches the old key, after the take-over: the old version is not loaded beside the other key. */
    @Test
    void testAStartWhichStretchesTheOldKeyLoadsNothingBesideAnotherKey() throws IOException {
        MasterKey.getInstance().setNextSecret(bytes(NEXT));
        assertTrue(prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
        final MasterKeyRotationJob stopping = stoppingAfterTheTakeOver();
        assertThrows(IllegalStateException.class, stopping::run);

        startWithBoth(stored -> List.of(stored.getFirst(), disturbed(stored.getLast(), () -> installOtherIf(2))));

        assertEquals(List.of(5), MasterKey.getInstance().loadedVersions());
    }

    /** A copy of a row, which runs an action first when its salt is read. */
    private static MasterKeyEntity disturbed(final MasterKeyEntity stored, final Runnable during) {
        final MasterKeyEntity row = new MasterKeyEntity() {
            @Override
            public String getKdfSalt() {
                during.run();
                return super.getKdfSalt();
            }
        };
        row.setVersion(stored.getVersion());
        row.setKcv(stored.getKcv());
        row.setKdfSalt(stored.getKdfSalt());
        row.setKdfIterations(stored.getKdfIterations());
        row.setState(stored.getState());
        row.setStateSeal(stored.getStateSeal());

        return row;
    }

    /** A replacement which commits and is loaded while a look at the database has read the rows already: its version is not missing in the table. */
    @Test
    void testALookWhichReadTheRowsBeforeTheStartDoesNotCallTheVersionMissing() {
        MasterKey.getInstance().setNextSecret(bytes(NEXT));
        final long failures = RowSealAlarm.failures();
        final MasterKeyManager looking = new MasterKeyManager(settings, new CommonDao(entityManager) {
            @Override
            public List<MasterKeyEntity> findAllMasterKeys() {
                final List<MasterKeyEntity> rows = super.findAllMasterKeys();
                assertTrue(prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
                return rows;
            }
        });

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertFalse(looking.refreshVersions());
            assertEquals(List.of(), log.errors());
        }

        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(failures, RowSealAlarm.failures());
    }

    private static String write(final String secret) throws IOException {
        final Path file = Files.createTempFile("masterkey-", ".txt");
        file.toFile().deleteOnExit();
        Files.write(file, bytes(secret));

        return file.toUri().toString();
    }
}
