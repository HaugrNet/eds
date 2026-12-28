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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.LongConsumer;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.MasterKeySeal;
import net.haugr.eds.core.model.RowResealer;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>A stone which is started between the take-over of a new MasterKey and the retirement of the old one, while a row of
 * the old version is left: given both sources it loads the old version again to open that row, if the new version
 * sealed that the old one is still in use, and the replacement comes to its end.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyOlderVersionTest extends DatabaseSetup {

    private static final String OLD = TEST_MASTERKEY_SECRET;
    private static final String NEW = NEW_MASTERKEY_SECRET;
    private static final String OTHER = passphraseOf("Another Next MasterKey");
    private static final String STATES = "SELECT state FROM eds_masterkey ORDER BY version";
    private static final String SEAL_OF_THE_OLD = "SELECT state_seal FROM eds_masterkey WHERE version = 1";
    private static final String SET_THE_SEAL = "UPDATE eds_masterkey SET state_seal = '";
    private static final String OF_THE_OLD = " WHERE version = 1";
    private static final String NOT_VOUCHED = "did not seal that: it is not loaded";
    private static final String LOADED = "The MasterKey version 1 is loaded to open what is still sealed with it";
    private static final String NO_SOURCE = "The MasterKey version 1 is still in use, and this stone was not given its source";
    private static final String CALL_THE_OLD_THE_NEXT = "UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 1";
    private static final String NAMES_THE_OLD = "names the MasterKey version 1 as the one to seal with, which is older than the version ";
    private static final String NOT_SEALED = "The state of the MasterKey which version 2 replaces was not sealed";

    @TempDir
    private Path sources;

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

    /** The stone stops here: what the wait of the job throws. */
    private static final class Stopped extends RuntimeException {

        private static final long serialVersionUID = 1L;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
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

    /** The job, which waits only after the take-over, before it looks for what is left. */
    private MasterKeyRotationJob job(final LongConsumer afterTheTakeOver) {
        return new MasterKeyRotationJob(new Here(), new Told(), batches -> { }, 0, 1, afterTheTakeOver);
    }

    private MasterKeyRotationJob.Result runToTheEnd() {
        return job(millis -> { }).run();
    }

    private void startTheReplacement() {
        MasterKey.getInstance().setNextSecret(bytes(NEW));
        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(
                prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    /** The new MasterKey takes over, and the stone stops before it looks for what is left. */
    private void takeOver() {
        final MasterKeyRotationJob stopping = job(millis -> {
            throw new Stopped();
        });
        assertThrows(Stopped.class, stopping::run);
        assertEquals(List.of("ACTIVE", "ACTIVE"), texts(STATES));
    }

    private void replaceUpToTheTakeOver() {
        startTheReplacement();
        takeOver();
    }

    /** What a transaction leaves which was open across the take-over: the row is of the old version, its values and its seal. */
    private void leave(final MasterKeyRotationManager.Table table, final long id) {
        new MasterKeyRotationManager(settings, entityManager).rewrapHeld(new MasterKeyRotationManager.StaleRow(table, id, "left"), 1);
        entityManager.flush();
        entityManager.clear();
        assertEquals(1, new MasterKeyRotationManager(settings, entityManager).stale(2), "one row is of the old version");
        entityManager.clear();
    }

    private void leaveTheMember(final String name) {
        leave(MasterKeyRotationManager.Table.MEMBERS, number("SELECT id FROM eds_members WHERE name_lower = '" + name + "'"));
    }

    private List<String> texts(final String statement) {
        entityManager.flush();

        return entityManager.createNativeQuery(statement).getResultList().stream().map(String::valueOf).toList();
    }

    private long number(final String statement) {
        return Long.parseLong(texts(statement).getFirst());
    }

    private void stop() {
        entityManager.flush();
        entityManager.clear();
        MasterKey.getInstance().lock();
        MasterKey.getInstance().setNextSecret(null);
    }

    private void sourcesAre(final String current, final String next) throws IOException {
        writeSource(MasterKeyManager.MASTERKEY_URL_PROPERTY, current);
        writeSource(MasterKeyManager.NEXT_URL_PROPERTY, next);
    }

    private void writeSource(final String property, final String secret) throws IOException {
        if (secret == null) {
            System.clearProperty(property);
        } else {
            final Path file = Files.createTempFile(sources, "masterkey-", ".txt");
            Files.write(file, bytes(secret));
            System.setProperty(property, file.toUri().toString());
        }
    }

    /** The stone stops, and is started with these sources. */
    private boolean restartWith(final String current, final String next) throws IOException {
        stop();
        sourcesAre(current, next);

        return new MasterKeyManager(settings, entityManager).loadAtStartup();
    }

    /** The stone stops, and is unlocked by request with these secrets. */
    private MasterKeyResponse unlockWith(final String secret, final String next) {
        stop();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(secret));
        request.setNextSecret(bytes(next));

        return prepareManagementBean().masterKey(request);
    }

    private void assertLogsIn(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), name + ": " + response.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
    }

    private void change(final String statement) {
        entityManager.flush();
        assertEquals(1, entityManager.createNativeQuery(statement).executeUpdate());
        entityManager.clear();
    }

    private String sealOfTheOld() {
        return texts(SEAL_OF_THE_OLD).getFirst();
    }

    private static void assertOne(final List<String> lines, final String part) {
        assertEquals(1, lines.stream().filter(line -> line.contains(part)).count(), lines.toString());
    }

    private static void assertNone(final List<String> lines, final String part) {
        assertTrue(lines.stream().noneMatch(line -> line.contains(part)), lines.toString());
    }

    /** The stone starts with both sources, uses the new MasterKey alone, says why, and counts the row. */
    private void assertStartsWithoutTheOld(final String what) throws IOException {
        final long failures = RowSealAlarm.failures();
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(restartWith(OLD, NEW), what);
            assertOne(log.warnings(), NOT_VOUCHED);
        }
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions(), what);
        assertEquals(failures + 1, RowSealAlarm.failures(), what);
    }

    private void assertTheReplacementEnds() {
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());
        assertEquals(List.of("RETIRED", "ACTIVE"), texts(STATES));
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        assertEquals(0, new MasterKeyRotationManager(settings, entityManager).stale(2));
        assertEquals("", sealOfTheOld());
    }

    // =========================================================================
    // A row is left, and the stone restarts
    // =========================================================================

    @Test
    void testAStartWithBothSourcesOpensTheRowWhichIsLeftAndTheReplacementEnds() throws IOException {
        replaceUpToTheTakeOver();
        leaveTheMember(MEMBER_1);

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(restartWith(OLD, NEW));
            assertOne(log.warnings(), LOADED);
        }

        assertLogsIn(MEMBER_1);
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(2, MasterKey.getInstance().getVersion());
        assertTheReplacementEnds();
        assertLogsIn(MEMBER_1);
    }

    @Test
    void testAnUnlockWithBothKeysOpensTheRowOfTheAdministratorWhichIsLeft() {
        replaceUpToTheTakeOver();
        leaveTheMember(Constants.ADMIN_ACCOUNT);

        final MasterKeyResponse response = unlockWith(OLD, NEW);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertTheReplacementEnds();
        assertLogsIn(Constants.ADMIN_ACCOUNT);
    }

    @Test
    void testASettingWhichIsLeftDoesNotKeepTheStoneFromBeingReady() throws IOException {
        replaceUpToTheTakeOver();
        leave(MasterKeyRotationManager.Table.SETTINGS, number("SELECT MIN(id) FROM eds_settings"));
        stop();
        sourcesAre(OLD, NEW);
        final Settings mine = newSettings();
        mine.set(StandardSetting.IS_READY.getKey(), "true");

        final boolean ready = prepareManagementBean(mine).loadMasterKey();

        assertTrue(ready);
        assertEquals("true", mine.get(StandardSetting.IS_READY.getKey()));
        assertFalse(MasterKey.getInstance().hasNextSecret());
        assertTheReplacementEnds();
    }

    /** What a stone writes which has the old version loaded again is of the new version. */
    @Test
    void testNothingIsSealedWithTheOldVersionWhileItIsLoaded() throws IOException {
        replaceUpToTheTakeOver();
        leaveTheMember(MEMBER_1);
        assertTrue(restartWith(OLD, NEW));

        createAdministrator(prepareManagementBean());
        assertLogsIn(MEMBER_2);
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(new HashMap<>(Map.of("my.own.setting", "a value")));
        final SettingResponse response = prepareManagementBean().settings(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        entityManager.flush();
        entityManager.clear();

        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(1, new MasterKeyRotationManager(settings, entityManager).stale(2), "only the row which was left");
        assertEquals(0, number("SELECT COUNT(*) FROM eds_sessions WHERE crypto NOT LIKE '" + MasterKey.headerOf(2) + "%'"));
    }

    /** The start mode seals the rows anew and leaves the seal of the state as it is; the replacement ends after it. */
    @Test
    void testTheStartModeLeavesTheSealOfTheState() throws IOException {
        replaceUpToTheTakeOver();
        leaveTheMember(MEMBER_1);
        final String seal = sealOfTheOld();
        assertTrue(restartWith(OLD, NEW));

        RowResealer.reseal(entityManager);
        entityManager.flush();
        entityManager.clear();

        assertEquals(seal, sealOfTheOld());
        assertTheReplacementEnds();
        assertLogsIn(MEMBER_1);

        change("UPDATE eds_masterkey SET state = 'ACTIVE'" + OF_THE_OLD);
        RowResealer.reseal(entityManager);
        entityManager.flush();
        entityManager.clear();
        assertEquals("", sealOfTheOld(), "the start mode seals no state");
    }

    // =========================================================================
    // The seal does not hold
    // =========================================================================

    /** What somebody makes of the row of the old version, or of its seal, after the take-over. */
    private enum Change {
        EMPTY("state_seal = ''"),
        ONE_CHARACTER("state_seal = REPLACE(state_seal, SUBSTRING(state_seal, 10, 4), 'AbCd')"),
        ANOTHER_TEXT("state_seal = 'not a seal'"),
        VERSION("version = 0"),
        CHECK_VALUE("kcv = 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA='"),
        SALT("kdf_salt = 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA='"),
        ITERATIONS("kdf_iterations = kdf_iterations + 1");

        private final String assignment;

        Change(final String assignment) {
            this.assignment = assignment;
        }
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void testARowOrASealWhichWasChangedLeavesTheOldVersionUnloaded(final Change made) throws IOException {
        replaceUpToTheTakeOver();

        change("UPDATE eds_masterkey SET " + made.assignment + OF_THE_OLD);

        assertStartsWithoutTheOld(made.name());
    }

    /** A seal which the holder of only one of the two sources makes, and one which was made for another pair of versions. */
    @Test
    void testASealOfTheOldKeyOrForAnotherVersionLeavesTheOldVersionUnloaded() throws IOException {
        replaceUpToTheTakeOver();
        final MasterKeyEntity old = dao.findAllMasterKeys().getLast();
        final MasterKey.Material oldKeys = MasterKey.getInstance().loadedMaterial(1);
        final MasterKey.Material newKeys = MasterKey.getInstance().loadedMaterial(2);
        final List<String> seals = List.of(MasterKeySeal.seal(old, oldKeys, 2, oldKeys), MasterKeySeal.seal(old, newKeys, 2, newKeys),
                MasterKeySeal.seal(old, oldKeys, 3, newKeys));

        for (final String seal : seals) {
            change(SET_THE_SEAL + seal + "'" + OF_THE_OLD);
            assertStartsWithoutTheOld(seal);
        }
    }

    /** A seal which names a newer version, which the database has and the stone lacks, does not lock the stone. */
    @Test
    void testASealWhichNamesANewerVersionDoesNotLockTheStone() throws IOException {
        replaceUpToTheTakeOver();
        change("INSERT INTO eds_masterkey (version, kcv, kdf_salt, kdf_iterations, state) "
                + "SELECT 3, 'a check value of nobody', kdf_salt, kdf_iterations, 'NEXT' FROM eds_masterkey WHERE version = 2");
        change(SET_THE_SEAL + "1.3." + sealOfTheOld().substring("1.2.".length()) + "'" + OF_THE_OLD);

        assertStartsWithoutTheOld("a seal of version 3");
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    /** The stone seals the row as it finds it: a salt or a count which can't be used must not lock it at its start. */
    @ParameterizedTest
    @ValueSource(strings = { "kdf_iterations = 1", "kdf_salt = 'x'" })
    void testARowWhichCanNotBeUsedEndsNoStartAndNoUnlock(final String assignment) throws IOException {
        startTheReplacement();
        change("UPDATE eds_masterkey SET " + assignment + OF_THE_OLD);
        takeOver();
        assertFalse(sealOfTheOld().isEmpty());

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(restartWith(OLD, NEW));
            assertTrue(log.warnings().stream().anyMatch(line -> line.contains("The row of the MasterKey version 1 can't be used")), log.warnings().toString());
        }
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());

        final MasterKeyResponse response = unlockWith(OLD, NEW);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
    }

    // =========================================================================
    // What the stone does not vouch for
    // =========================================================================

    /** Whoever writes the database makes a finished replacement look as if it were under way: the stone seals nothing for him. */
    @Test
    void testARunningStoneDoesNotVouchForAVersionWhichIsNotItsOwn() throws IOException {
        startTheReplacement();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());
        change("UPDATE eds_masterkey SET state = 'ACTIVE'" + OF_THE_OLD);
        change("UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 2");

        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            takeOver();
            assertOne(log.warnings(), NOT_SEALED);
        }

        assertEquals("", sealOfTheOld());
        assertStartsWithoutTheOld("not vouched for");
    }

    /** The same with the values of the key of the stone in the row of the old version. */
    @Test
    void testARunningStoneDoesNotVouchForACopyOfItsKeyUnderAnotherVersion() {
        startTheReplacement();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());
        final MasterKeyEntity own = dao.findCurrentMasterKey();
        change("UPDATE eds_masterkey SET state = 'ACTIVE', kcv = '" + own.getKcv() + "', kdf_salt = '" + own.getKdfSalt() + "'" + OF_THE_OLD);
        change("UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 2");

        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            takeOver();
            assertOne(log.warnings(), NOT_SEALED);
        }

        assertEquals("", sealOfTheOld());
    }

    /** The seal of the state is not among what the job counts, so one which was changed does not keep the replacement from its end. */
    @Test
    void testTheSealOfTheStateIsNotCounted() {
        replaceUpToTheTakeOver();
        assertEquals(0, new MasterKeyRotationManager(settings, entityManager).left(2).count());

        change(SET_THE_SEAL + "1.1.of another version'" + OF_THE_OLD);

        assertEquals(0, new MasterKeyRotationManager(settings, entityManager).left(2).count());
        assertTheReplacementEnds();
    }

    @Test
    void testATakeOverDoesNotVouchForACheckValueWhichWasChanged() {
        startTheReplacement();
        change("UPDATE eds_masterkey SET kcv = 'AAAA'" + OF_THE_OLD);

        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            takeOver();
            assertOne(log.warnings(), NOT_SEALED);
        }

        assertEquals("", sealOfTheOld());
    }

    /** A row with the values of the old key says that it is the next MasterKey: the old source is not tried on it. */
    @Test
    void testTheOldSourceIsNeverTriedOnANewerVersion() throws IOException {
        replaceUpToTheTakeOver();
        change("INSERT INTO eds_masterkey (version, kcv, kdf_salt, kdf_iterations, state) "
                + "SELECT 3, kcv, kdf_salt, kdf_iterations, 'NEXT' FROM eds_masterkey" + OF_THE_OLD);

        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(2, MasterKey.getInstance().getWriteVersion());

        final MasterKeyResponse response = unlockWith(OLD, NEW);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
    }

    // =========================================================================
    // The table calls an older version the one to seal with
    // =========================================================================

    /** The job does not seal with the old version, which is loaded, and the stone does not go back to it. */
    private void assertTheOldVersionDoesNotTakeOver(final int used) {
        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            assertEquals(MasterKeyRotationJob.Result.LOST, runToTheEnd());
            assertOne(log.errors(), NAMES_THE_OLD + used);
        }
        assertEquals(used, MasterKey.getInstance().getVersion());
        assertEquals(used, MasterKey.getInstance().getWriteVersion());
        assertEquals(0, new MasterKeyRotationManager(settings, entityManager).stale(used), "nothing is sealed with the old version");
        entityManager.clear();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testTheOldVersionDoesNotTakeOverAgainWhileItIsLoaded(final boolean restarted) throws IOException {
        replaceUpToTheTakeOver();
        if (restarted) {
            assertTrue(restartWith(OLD, NEW));
        }
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        change(CALL_THE_OLD_THE_NEXT);

        assertTheOldVersionDoesNotTakeOver(2);
        assertEquals(List.of("NEXT", "ACTIVE"), texts(STATES));

        // Put back as the log says, the replacement goes on to its end.
        change("UPDATE eds_masterkey SET state = 'ACTIVE'" + OF_THE_OLD);
        assertTheReplacementEnds();
    }

    @Test
    void testTheOldVersionDoesNotTakeOverAgainWithAKeptCopyOfItsRow() throws IOException {
        replaceUpToTheTakeOver();
        final String putBack = "UPDATE eds_masterkey SET state = 'ACTIVE', state_seal = '" + sealOfTheOld() + "'" + OF_THE_OLD;
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());
        change(putBack);
        assertTrue(restartWith(OLD, NEW));
        change(CALL_THE_OLD_THE_NEXT);

        assertTheOldVersionDoesNotTakeOver(2);
    }

    /** Seals some batches with the new version, and the stone stops: both versions are in use. */
    private void replaceHalfWay() {
        startTheReplacement();
        final MasterKeyRotationJob stopping = new MasterKeyRotationJob(new Here(), new Told(), batches -> {
            if (batches == 4) {
                throw new Stopped();
            }
        }, 0, 1, millis -> { });
        assertThrows(Stopped.class, stopping::run);
        assertEquals(List.of("ACTIVE", "NEXT"), texts(STATES));
        assertTrue(new MasterKeyRotationManager(settings, entityManager).stale(1) > 0, "some rows are of the new version");
        assertTrue(new MasterKeyRotationManager(settings, entityManager).stale(2) > 0, "some rows are of the old version");
        entityManager.clear();
    }

    /** Before the take-over the old version is still the current one of the stone, but the new one is in use. */
    @Test
    void testTheOldVersionIsNotSealedWithAgainBeforeTheTakeOver() throws IOException {
        replaceHalfWay();
        final long before = new MasterKeyRotationManager(settings, entityManager).stale(1);
        change("UPDATE eds_masterkey SET state = 'RETIRED' WHERE version = 2");
        change(CALL_THE_OLD_THE_NEXT);

        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            assertEquals(MasterKeyRotationJob.Result.LOST, runToTheEnd());
            assertEquals(MasterKeyRotationManager.Outcome.LOST, new MasterKeyRotationManager(settings, entityManager).flip(1));
            assertEquals(2, log.errors().stream().filter(line -> line.contains(NAMES_THE_OLD + 2)).count(), log.errors().toString());
        }
        assertEquals(before, new MasterKeyRotationManager(settings, entityManager).stale(1), "nothing is sealed with the old version");
        entityManager.clear();

        // Put back as the log says, the stone starts with both sources, and the replacement goes on to its end.
        change("UPDATE eds_masterkey SET state = 'ACTIVE'" + OF_THE_OLD);
        change("UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 2");
        assertTrue(restartWith(OLD, NEW));
        assertTheReplacementEnds();
    }

    /** The versions of a finished replacement are marked as under way: the newest is taken over again, which puts the table right. */
    @Test
    void testTheNewestVersionIsTakenOverAgain() {
        replaceUpToTheTakeOver();
        assertTheReplacementEnds();
        change("UPDATE eds_masterkey SET state = 'ACTIVE'" + OF_THE_OLD);
        change("UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 2");

        assertTheReplacementEnds();
        assertEquals(2, MasterKey.getInstance().getVersion());
    }

    /** The new version was retired by hand, and the Stone Administrator starts another replacement: it is newer than all, and goes on. */
    @Test
    void testAnotherReplacementGoesOnBesideAVersionWhichWasRetiredByHand() {
        replaceHalfWay();
        change("UPDATE eds_masterkey SET state = 'RETIRED' WHERE version = 2");
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.getInstance().setNextSecret(bytes(OTHER));
        final MasterKeyRotationResponse another = prepareManagementBean().masterKeyRotation(
                prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(another.isOk(), another.getReturnMessage());

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());

        assertEquals(List.of("RETIRED", "RETIRED", "ACTIVE"), texts(STATES));
        assertEquals(3, MasterKey.getInstance().getVersion());
        assertEquals(0, new MasterKeyRotationManager(settings, entityManager).stale(3));
    }

    /** The flip looks for itself, under the lock: the table may change after the job looked. */
    @Test
    void testTheFlipRefusesAnOlderVersion() {
        replaceUpToTheTakeOver();
        change(CALL_THE_OLD_THE_NEXT);

        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            assertEquals(MasterKeyRotationManager.Outcome.LOST, new MasterKeyRotationManager(settings, entityManager).flip(1));
            assertOne(log.errors(), NAMES_THE_OLD);
        }
        entityManager.clear();
        assertEquals(List.of("NEXT", "ACTIVE"), texts(STATES));
    }

    /** A stone which has not heard of the take-over: the version in use is the one of the database. */
    @Test
    void testAStoneWhichMissedTheTakeOverDoesNotSealWithTheOldVersionAgain() {
        replaceUpToTheTakeOver();
        MasterKey.getInstance().install(deriveTestKey(bytes(OLD)), 1);
        MasterKey.getInstance().setKnownVersions(List.of(1, 2));
        change(CALL_THE_OLD_THE_NEXT);

        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            assertEquals(MasterKeyRotationJob.Result.LOST, runToTheEnd());
            assertOne(log.errors(), NAMES_THE_OLD + 2);
        }
    }

    /** With the version in use marked as retired, the table names an older one as the current one: the last steps do not seal with it. */
    @Test
    void testTheLastStepsDoNotSealWithAnOlderVersion() {
        replaceUpToTheTakeOver();
        change("UPDATE eds_masterkey SET state = 'RETIRED' WHERE version = 2");
        change("INSERT INTO eds_masterkey (version, kcv, kdf_salt, kdf_iterations, state) "
                + "SELECT 0, kcv, kdf_salt, kdf_iterations, 'ACTIVE' FROM eds_masterkey" + OF_THE_OLD);

        assertTheOldVersionDoesNotTakeOver(2);
    }

    // =========================================================================
    // A row which was retired by hand
    // =========================================================================

    /** The replacement is at its end only once the seal is cleared, so the row can't be put in use again without a copy of it. */
    @Test
    void testTheRetirementClearsTheSealOfARowWhichWasRetiredByHand() throws IOException {
        replaceUpToTheTakeOver();
        change("UPDATE eds_masterkey SET state = 'RETIRED'" + OF_THE_OLD);
        assertTrue(new MasterKeyManager(settings, entityManager).replacementUnderWay());

        assertTheReplacementEnds();

        assertFalse(new MasterKeyManager(settings, entityManager).replacementUnderWay());
        change("UPDATE eds_masterkey SET state = 'ACTIVE'" + OF_THE_OLD);
        assertStartsWithoutTheOld("retired by hand, and in use again");
    }

    /** The row is not in use any more at the take-over, or is gone: there is nothing to vouch for, and the stone says so. */
    @ParameterizedTest
    @ValueSource(strings = { "UPDATE eds_masterkey SET state = 'RETIRED'", "DELETE FROM eds_masterkey" })
    void testATakeOverWhichFindsNoOlderRowInUseSaysSo(final String statement) {
        startTheReplacement();
        change(statement + OF_THE_OLD);

        try (LogCapture log = LogCapture.of(MasterKeyRotationManager.class)) {
            assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());
            assertOne(log.warnings(), NOT_SEALED);
        }
        assertEquals(2, MasterKey.getInstance().getVersion());
    }

    // =========================================================================
    // Without the old source
    // =========================================================================

    /** The old source is given as the next one: it is not what the stone opens the older version with. */
    @Test
    void testTheNextSourceIsNotTriedOnTheOlderVersion() throws IOException {
        replaceUpToTheTakeOver();

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(restartWith(NEW, OLD));
            assertOne(log.warnings(), NO_SOURCE);
        }

        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
    }

    @Test
    void testAStoneWithoutTheOldSourceSaysWhatItLacksAndTheJobNamesTheVersion() throws IOException {
        replaceUpToTheTakeOver();
        leaveTheMember(MEMBER_1);

        for (final String[] given : new String[][] { { OTHER, NEW }, { NEW, null } }) {
            final long failures = RowSealAlarm.failures();
            try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
                assertTrue(restartWith(given[0], given[1]));
                assertOne(log.warnings(), NO_SOURCE);
            }
            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
            assertEquals(failures, RowSealAlarm.failures());
        }
        try (LogCapture log = LogCapture.of(MasterKeyRotationJob.class)) {
            assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd());
            assertOne(log.errors(), "it has not loaded the MasterKey version(s) [1], with which rows are still sealed");
        }
    }

    @Test
    void testAStoneWithTheNewSourceAloneEndsAReplacementOfWhichNothingIsLeft() throws IOException {
        replaceUpToTheTakeOver();

        assertTrue(restartWith(NEW, null));

        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        assertTheReplacementEnds();
    }

    // =========================================================================
    // The life of a version
    // =========================================================================

    /** What a start with both sources loads at each point of a replacement, and what the column holds. */
    @Test
    void testWhatAStartWithBothSourcesLoadsAtEachPoint() throws IOException {
        final String seals = "SELECT state_seal FROM eds_masterkey ORDER BY version";
        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
        assertEquals(List.of(""), texts(seals));

        startTheReplacement();
        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertEquals("", texts(seals).getFirst());
        assertTrue(texts(seals).getLast().startsWith("1.2."), texts(seals).toString());

        takeOver();
        assertTrue(sealOfTheOld().startsWith("1.2."), sealOfTheOld());
        assertEquals("", texts(seals).getLast());
        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(2, MasterKey.getInstance().getVersion());

        assertTheReplacementEnds();
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(restartWith(OLD, NEW));
            assertNone(log.warnings(), NOT_VOUCHED);
            assertNone(log.warnings(), LOADED);
        }
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());

        change("UPDATE eds_masterkey SET state = 'ACTIVE'" + OF_THE_OLD);
        assertStartsWithoutTheOld("the state alone");
    }

    /**
     * The limit which the documents state: a kept copy of the row from before the retirement, put back, is accepted by a stone
     * which still has both sources. After the next replacement it is not.
     */
    @Test
    void testAKeptCopyOfTheRowIsAcceptedUntilTheNextReplacement() throws IOException {
        replaceUpToTheTakeOver();
        final String putBack = "UPDATE eds_masterkey SET state = 'ACTIVE', state_seal = '" + sealOfTheOld() + "'" + OF_THE_OLD;
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());

        change(putBack);
        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertTheReplacementEnds();

        MasterKey.getInstance().setNextSecret(bytes(OTHER));
        final MasterKeyRotationResponse second = prepareManagementBean().masterKeyRotation(
                prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(second.isOk(), second.getReturnMessage());
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());
        change(putBack);
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(restartWith(OLD, OTHER));
            assertOne(log.warnings(), NOT_VOUCHED);
        }
        assertEquals(List.of(3), MasterKey.getInstance().loadedVersions());
    }
}
