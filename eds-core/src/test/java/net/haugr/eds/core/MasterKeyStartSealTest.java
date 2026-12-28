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
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The start of a replacement of the MasterKey is sealed with both keys: whoever writes the database and has an old source which
 * leaked can't lead a stone back to it, which still has that source, and every genuine replacement comes to its end. The
 * old MasterKey is the one of the tests, version 1; the new one is version 2.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyStartSealTest extends DatabaseSetup {

    private static final String OLD = TEST_MASTERKEY_SECRET;
    private static final String NEW = NEW_MASTERKEY_SECRET;
    private static final String STATES = "SELECT state FROM eds_masterkey ORDER BY version";
    private static final String SEALS = "SELECT state_seal FROM eds_masterkey ORDER BY version";
    private static final String OF_THE_OLD = " WHERE version = 1";
    private static final String OF_THE_NEW = " WHERE version = 2";
    private static final String STATE_IS = "UPDATE eds_masterkey SET state = '";
    private static final String SEAL_IS = "UPDATE eds_masterkey SET state_seal = '";
    private static final String USED = "no replacement goes back to a MasterKey, the table was changed";
    private static final String OTHER_WAY_ROUND = "the two sources were given the other way round";
    private static final String DONE = "the replacement is done";
    private static final String UNSEALED = "replaces version 1, but the two did not seal that";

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
        System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
        System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** The stone stops here. */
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

    private MasterKeyRotationJob job(final IntConsumer afterBatch, final LongConsumer afterTheTakeOver) {
        return new MasterKeyRotationJob(new Here(), new Told(), afterBatch, 0, 1, afterTheTakeOver);
    }

    private MasterKeyRotationJob.Result runToTheEnd() {
        return job(batches -> { }, millis -> { }).run();
    }

    private void startTheReplacement() {
        MasterKey.getInstance().setNextSecret(bytes(NEW));
        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(
                prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(response.isOk(), response.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
    }

    private void replaceHalfWay() {
        startTheReplacement();
        final MasterKeyRotationJob stopping = job(batches -> {
            if (batches == 4) {
                throw new Stopped();
            }
        }, millis -> { });
        assertThrows(Stopped.class, stopping::run);
    }

    private void takeOver() {
        final MasterKeyRotationJob stopping = job(batches -> { }, millis -> {
            throw new Stopped();
        });
        assertThrows(Stopped.class, stopping::run);
        assertEquals(List.of("ACTIVE", "ACTIVE"), texts(STATES));
    }

    private void replace() {
        startTheReplacement();
        assertTheReplacementEnds();
    }

    private void assertTheReplacementEnds() {
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd());
        assertEquals(List.of("RETIRED", "ACTIVE"), texts(STATES));
        assertEquals(List.of("", ""), texts(SEALS));
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        assertEquals(0, notOf(2));
    }

    /** The rows which are not sealed with the version. */
    private long notOf(final int version) {
        final long left = new MasterKeyRotationManager(settings, entityManager).stale(version);
        entityManager.clear();

        return left;
    }

    private List<String> texts(final String statement) {
        entityManager.flush();

        return entityManager.createNativeQuery(statement).getResultList().stream().map(String::valueOf).toList();
    }

    private void change(final String statement) {
        entityManager.flush();
        assertEquals(1, entityManager.createNativeQuery(statement).executeUpdate());
        entityManager.clear();
    }

    /** Whoever writes the database makes a finished replacement look as if it were under way. */
    private void callItUnderWay() {
        change(STATE_IS + "ACTIVE'" + OF_THE_OLD);
        change(STATE_IS + "NEXT'" + OF_THE_NEW);
    }

    private void stop() {
        entityManager.flush();
        entityManager.clear();
        MasterKey.getInstance().lock();
        MasterKey.getInstance().setNextSecret(null);
    }

    private void writeSource(final String property, final String secret) throws IOException {
        final Path file = Files.createTempFile(sources, "masterkey-", ".txt");
        Files.write(file, bytes(secret));
        System.setProperty(property, file.toUri().toString());
    }

    private boolean restartWith(final String current, final String next) throws IOException {
        stop();
        writeSource(MasterKeyManager.MASTERKEY_URL_PROPERTY, current);
        writeSource(MasterKeyManager.NEXT_URL_PROPERTY, next);

        return new MasterKeyManager(settings, entityManager).loadAtStartup();
    }

    /** The MasterKey request with these secrets, to the stone as it is. */
    private MasterKeyResponse give(final String secret, final String next) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(secret));
        if (next != null) {
            request.setNextSecret(bytes(next));
        }
        final MasterKeyResponse response = prepareManagementBean().masterKey(request);
        entityManager.clear();

        return response;
    }

    private void assertLogsIn(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), name + ": " + response.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
    }

    private static void assertOne(final List<String> lines, final String part) {
        assertEquals(1, lines.stream().filter(line -> line.contains(part)).count(), lines.toString());
    }

    /** The stone stays locked with both sources and both keys, says why, and nothing is sealed anew. */
    private void assertLocksTheStone(final String what) throws IOException {
        final List<String> rows = texts("SELECT row_mac FROM eds_members ORDER BY id");
        final long failures = RowSealAlarm.failures();
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertFalse(restartWith(OLD, NEW), what);
            assertOne(log.errors(), UNSEALED);
        }
        assertFalse(MasterKey.getInstance().isUnlocked(), what);
        assertEquals(failures + 1, RowSealAlarm.failures(), what);

        final MasterKeyResponse response = give(OLD, NEW);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), what);
        assertTrue(response.getReturnMessage().contains(UNSEALED), response.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked(), what);
        assertEquals(rows, texts("SELECT row_mac FROM eds_members ORDER BY id"), what);
    }

    /** The seal of the row of a version, as somebody makes it who has these two secrets for the two parts of it. */
    private String forged(final int version, final int other, final String forTheOlder, final String forTheNewer) throws GeneralSecurityException {
        final String row = texts("SELECT kcv || ' ' || kdf_salt || ' ' || kdf_iterations || ' ' || state FROM eds_masterkey WHERE version = " + version).getFirst();
        final String[] values = row.split(" ");
        final byte[] input = RowSeal.of("eds_masterkey/state").number((long) version).text(values[0]).text(values[1])
                .number(Long.valueOf(values[2])).text(values[3]).number((long) other).input();
        final byte[] both = new byte[32];
        System.arraycopy(mac(keysOf(forTheOlder, Math.min(version, other)), input), 0, both, 0, 16);
        System.arraycopy(mac(keysOf(forTheNewer, Math.max(version, other)), input), 0, both, 16, 16);

        return "1." + Math.max(version, other) + "." + Base64.getEncoder().encodeToString(both);
    }

    /** The keys which the secret gives with the salt of a version. */
    private MasterKey.Material keysOf(final String secret, final int version) {
        final String[] values = texts("SELECT kdf_salt || ' ' || kdf_iterations FROM eds_masterkey WHERE version = " + version).getFirst().split(" ");

        return MasterKey.derive(bytes(secret), Base64.getDecoder().decode(values[0]), Integer.parseInt(values[1]));
    }

    private static byte[] mac(final MasterKey.Material material, final byte[] input) throws GeneralSecurityException {
        final Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(material.rowKey(), "HmacSHA512"));

        return Arrays.copyOf(mac.doFinal(input), 16);
    }

    // =========================================================================
    // A finished replacement is marked as under way
    // =========================================================================

    @Test
    void testAFinishedReplacementWhichIsMarkedAsUnderWayLocksTheStone() throws IOException {
        replace();
        callItUnderWay();

        assertLocksTheStone("without a seal");

        // Put right, the stone starts with the new MasterKey.
        change(STATE_IS + "ACTIVE'" + OF_THE_NEW);
        change(STATE_IS + "RETIRED'" + OF_THE_OLD);
        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        assertLogsIn(MEMBER_1);
    }

    /** Who has only one of the two keys can't make the seal; who has both, the stone itself, can. */
    @ParameterizedTest
    @CsvSource({ "false, false", "true, true", "true, false", "false, true" })
    void testTheSealNeedsBothKeys(final boolean newForTheOlder, final boolean newForTheNewer) throws IOException, GeneralSecurityException {
        replace();
        callItUnderWay();

        change(SEAL_IS + forged(2, 1, newForTheOlder ? NEW : OLD, newForTheNewer ? NEW : OLD) + "'" + OF_THE_NEW);

        if (!newForTheOlder && newForTheNewer) {
            assertTrue(restartWith(OLD, NEW), "made with both");
            assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        } else {
            assertLocksTheStone("made with one");
        }
    }

    /** What somebody changes of the row while the replacement is under way. */
    @ParameterizedTest
    @ValueSource(strings = { "state_seal = ''", "state_seal = 'not a seal'", "state_seal = '1.2.AAAA'", "kdf_iterations = kdf_iterations + 1", "kcv = 'AAAA'" })
    void testAChangedRowOfTheNextVersionLocksTheStone(final String assignment) throws IOException {
        startTheReplacement();

        change("UPDATE eds_masterkey SET " + assignment + OF_THE_NEW);

        assertLocksTheStone(assignment);
    }

    /** The limit which the documents state: a copy of the row from the time of the replacement, put back, passes. */
    @Test
    void testAKeptCopyOfTheRowOfTheNextVersionPasses() throws IOException {
        startTheReplacement();
        final String seal = texts(SEALS).getLast();
        assertTheReplacementEnds();
        callItUnderWay();
        change(SEAL_IS + seal + "'" + OF_THE_NEW);

        assertTrue(restartWith(OLD, NEW));

        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    // =========================================================================
    // The old source is given as the next one
    // =========================================================================

    private void putInTheOldKeyAs(final int version, final String state) {
        change("INSERT INTO eds_masterkey (version, kcv, kdf_salt, kdf_iterations, state) SELECT " + version + ", kcv, kdf_salt, kdf_iterations, '" + state
                + "' FROM eds_masterkey" + OF_THE_OLD);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testTheOldKeyIsNotLoadedAsTheNextOne(final boolean deleted) throws IOException, GeneralSecurityException {
        replace();
        putInTheOldKeyAs(3, "NEXT");
        change(SEAL_IS + forged(3, 2, OLD, OLD) + "' WHERE version = 3");
        if (deleted) {
            change("DELETE FROM eds_masterkey" + OF_THE_OLD);
        }

        assertFalse(restartWith(NEW, OLD));
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertFalse(give(NEW, OLD).isOk());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /** As the current version: refused while a row of an older version tells that the key was used, whatever its state. */
    @ParameterizedTest
    @ValueSource(strings = { "RETIRED", "ACTIVE", "NEXT" })
    void testTheOldKeyIsNotTakenAsTheCurrentOne(final String state) throws IOException {
        replace();
        putInTheOldKeyAs(3, "ACTIVE");
        change(STATE_IS + state + "'" + OF_THE_OLD);

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertFalse(restartWith(NEW, OLD));
            assertOne(log.errors(), USED);
        }
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /** By request the used key is refused as such, before anything is opened or loaded with it. */
    @ParameterizedTest
    @ValueSource(strings = { "RETIRED", "ACTIVE", "NEXT" })
    void testAnUnlockDoesNotTakeTheOldKeyAsTheCurrentOne(final String state) {
        replace();
        putInTheOldKeyAs(3, "ACTIVE");
        change(STATE_IS + state + "'" + OF_THE_OLD);
        stop();

        final MasterKeyResponse response = give(NEW, OLD);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains(USED), response.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());

        // Put right as RUNNING.md says: without the row which was added, the genuine key unlocks the stone.
        change("DELETE FROM eds_masterkey WHERE version = 3");
        change(STATE_IS + "RETIRED'" + OF_THE_OLD);
        assertTrue(give(NEW, null).isOk());
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
    }

    // =========================================================================
    // The two sources the other way round
    // =========================================================================

    /** What a start with the two sources the other way round tells, and an unlock by request with the two keys so. */
    private void assertTells(final String told, final String notTold, final boolean byRequest) throws IOException {
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            if (byRequest) {
                stop();
                assertTrue(give(NEW, OLD).isOk());
            } else {
                assertTrue(restartWith(NEW, OLD));
            }
            assertOne(log.warnings(), told);
            assertTrue(log.warnings().stream().noneMatch(line -> line.contains(notTold)), log.warnings().toString());
        }
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
    }

    /** Before a replacement is started, and while one is under way: nothing took over, so the old source is not to be left out. */
    @ParameterizedTest
    @CsvSource({ "false, false", "false, true", "true, false", "true, true" })
    void testTheSourcesTheOtherWayRoundAreNotCalledAReplacementWhichIsDone(final boolean underWay, final boolean byRequest) throws IOException {
        if (underWay) {
            startTheReplacement();
        }

        assertTells(OTHER_WAY_ROUND, DONE, byRequest);
    }

    /** A finished replacement is told as such, also if somebody put in a next version, which nobody sealed: he is not told to swap the sources. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAReplacementWhichIsDoneIsToldAsSuch(final boolean unsealed) throws IOException {
        replace();
        if (unsealed) {
            putInTheOldKeyAs(3, "NEXT");
        }

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(restartWith(OLD, NEW));
            assertOne(log.warnings(), DONE);
            assertTrue(log.warnings().stream().noneMatch(line -> line.contains(OTHER_WAY_ROUND)), log.warnings().toString());
        }
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
    }

    /** The limit which the documents state: without that row the old key is taken, but the genuine one is not loaded beside it. */
    @Test
    void testTheOldKeyIsAloneIfNothingTellsThatItWasUsed() throws IOException, GeneralSecurityException {
        replace();
        putInTheOldKeyAs(3, "ACTIVE");
        change("DELETE FROM eds_masterkey" + OF_THE_OLD);
        change(SEAL_IS + forged(2, 3, OLD, OLD) + "'" + OF_THE_NEW);

        assertTrue(restartWith(NEW, OLD));

        assertEquals(List.of(3), MasterKey.getInstance().loadedVersions());
    }

    /** A row of the old version which says that it is the next one does not make its key one which was never used. */
    @Test
    void testAnOldVersionWhichIsCalledTheNextOneIsStillAUsedKey() throws IOException {
        replace();
        change(STATE_IS + "NEXT'" + OF_THE_OLD);

        assertTrue(restartWith(NEW, OLD));

        assertFalse(MasterKey.getInstance().hasNextSecret());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), give(NEW, OLD).getReturnCode());
        assertFalse(MasterKey.getInstance().hasNextSecret());
    }

    // =========================================================================
    // On a stone which is in use
    // =========================================================================

    /** The row of the new version is deleted, the stone starts with the old key, and the row is put back later. */
    @ParameterizedTest
    @ValueSource(strings = { "NEXT", "ACTIVE" })
    void testARowWhichIsPutBackLaterDoesNotBringBothKeysTogether(final String state) throws IOException {
        replace();
        change(STATE_IS + "ACTIVE'" + OF_THE_OLD);
        change("UPDATE eds_masterkey SET version = 9, state = 'RETIRED'" + OF_THE_NEW);
        change("UPDATE eds_masterkey SET version = 0 WHERE version = 9");
        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
        // The start refused the next key, as its row is there under another version here; a deleted one would leave it with the stone.
        MasterKey.getInstance().setNextSecret(bytes(NEW));

        change("UPDATE eds_masterkey SET version = 2, state = '" + state + "' WHERE version = 0");
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            final boolean switched = new MasterKeyManager(settings, entityManager).refreshVersions();

            assertEquals("ACTIVE".equals(state), switched);
            assertEquals(switched ? 0 : 1, log.errors().stream().filter(line -> line.contains(UNSEALED)).count(), log.errors().toString());
            assertEquals(switched ? 1 : 0, log.warnings().stream().filter(line -> line.contains("version 1 is let go of")).count(), log.warnings().toString());
        }
        assertEquals(List.of(switched(state)), MasterKey.getInstance().loadedVersions());
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    private static int switched(final String state) {
        return "ACTIVE".equals(state) ? 2 : 1;
    }

    /** A next key which is given to a stone in use, for a row without the seal. */
    @Test
    void testANextKeyForAnUnsealedStartIsRefused() {
        startTheReplacement();
        change(SEAL_IS + "'" + OF_THE_NEW);
        stop();
        assertTrue(give(OLD, null).isOk());

        final MasterKeyResponse response = give(OLD, NEW);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains(UNSEALED), response.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertFalse(MasterKey.getInstance().hasNextSecret());
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
    }

    /** The same if only the part of the current key is right: that of the next key counts too. */
    @Test
    void testANextKeyForAStartWhichTheNextKeyDidNotSealIsRefused() throws GeneralSecurityException {
        startTheReplacement();
        change(SEAL_IS + forged(2, 1, OLD, OLD) + "'" + OF_THE_NEW);
        stop();
        assertTrue(give(OLD, null).isOk());

        final MasterKeyResponse response = give(OLD, NEW);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains(UNSEALED), response.getReturnMessage());
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
    }

    // =========================================================================
    // Genuine replacements
    // =========================================================================

    @Test
    void testTheSealOfTheStartIsThereUntilTheTakeOver() {
        startTheReplacement();
        assertEquals("", texts(SEALS).getFirst());
        assertTrue(texts(SEALS).getLast().startsWith("1.2."), texts(SEALS).toString());

        takeOver();

        assertTrue(texts(SEALS).getFirst().startsWith("1.2."), texts(SEALS).toString());
        assertEquals("", texts(SEALS).getLast());
    }

    /** A stone which is started, or a backup which is restored, at each point of a replacement: with both sources, and by request. */
    @ParameterizedTest
    @CsvSource({ "0, false", "1, false", "2, false", "0, true", "1, true", "2, true" })
    void testAReplacementGoesOnFromEachPoint(final int point, final boolean byRequest) throws IOException {
        if (point == 1) {
            replaceHalfWay();
        } else {
            startTheReplacement();
            if (point == 2) {
                takeOver();
            }
        }
        if (byRequest) {
            stop();
            assertTrue(give(OLD, NEW).isOk());
        } else {
            assertTrue(restartWith(OLD, NEW));
        }

        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertTheReplacementEnds();
        assertLogsIn(MEMBER_1);
    }

    /** Unlocked with the current key alone, the stone does not have the next version, and takes it with its key later. */
    @Test
    void testAnUnlockWithoutTheNextKeyAndTheNextKeyLater() {
        startTheReplacement();
        stop();

        assertTrue(give(OLD, null).isOk());
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());

        assertTrue(give(OLD, NEW).isOk());
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertTheReplacementEnds();
    }

    /** A stone which was off during the whole of it: with both sources, or with the new one as the main one. */
    @Test
    void testAStoneWhichWasOffDuringTheReplacementStarts() throws IOException {
        replace();

        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        stop();
        assertTrue(give(NEW, null).isOk());
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
    }

    /** The row of the next version was removed by hand before anything was sealed with it, and the replacement is started again. */
    @Test
    void testAReplacementWhichIsBegunAnew() throws IOException {
        startTheReplacement();
        change("DELETE FROM eds_masterkey" + OF_THE_NEW);
        assertTrue(restartWith(OLD, NEW));
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());

        startTheReplacement();
        assertTrue(restartWith(OLD, NEW));

        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertTheReplacementEnds();
    }

    /** A second stone, which holds the next key and has loaded the next version or not, meets the take-over at its look at the database. */
    @ParameterizedTest
    @CsvSource({ "true, true", "false, true", "true, false", "false, false" })
    void testASecondStoneKeepsTheOldVersionOnlyIfItIsSealed(final boolean loaded, final boolean sealed) {
        startTheReplacement();
        final MasterKey.Material old = deriveTestKey(bytes(OLD));
        final MasterKey.Material next = keysOf(NEW, 2);
        takeOver();
        if (!sealed) {
            change(SEAL_IS + "'" + OF_THE_OLD);
        }
        MasterKey.getInstance().install(old, 1);
        MasterKey.getInstance().setNextSecret(bytes(NEW));
        if (loaded) {
            assertTrue(MasterKey.getInstance().addVersion(next, 2, old.kcv()));
        }

        assertTrue(new MasterKeyManager(settings, entityManager).refreshVersions());

        assertEquals(sealed ? List.of(1, 2) : List.of(2), MasterKey.getInstance().loadedVersions());
        assertEquals(2, MasterKey.getInstance().getVersion());
    }

    /** A second stone which has both versions loaded, and looks at the database again. */
    private List<String> warningsOfTheLook(final MasterKey.Material old, final MasterKey.Material next) {
        MasterKey.getInstance().install(old, 1);
        assertTrue(MasterKey.getInstance().addVersion(next, 2, old.kcv()));
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertTrue(new MasterKeyManager(settings, entityManager).refreshVersions());
            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());

            return log.warnings();
        }
    }

    /** Who has the new key alone can't make a second stone keep the old version: that key did not seal it. */
    @Test
    void testASecondStoneLetsGoOfAnOldVersionWhichOnlyTheNewKeySealed() throws GeneralSecurityException {
        startTheReplacement();
        final MasterKey.Material next = keysOf(NEW, 2);
        takeOver();
        change(SEAL_IS + forged(1, 2, NEW, NEW) + "'" + OF_THE_OLD);

        assertOne(warningsOfTheLook(deriveTestKey(bytes(OLD)), next), "version 1 is let go of");
    }

    /** Nor does it keep an old version whose row somebody deleted. */
    @Test
    void testASecondStoneLetsGoOfAnOldVersionWhoseRowIsMissing() {
        startTheReplacement();
        final MasterKey.Material next = keysOf(NEW, 2);
        takeOver();
        change("DELETE FROM eds_masterkey" + OF_THE_OLD);

        assertOne(warningsOfTheLook(deriveTestKey(bytes(OLD)), next), "version 1 is let go of");
    }

    /** A second stone which looks at the database only when the old version is retired lets go of it, which is no failure. */
    @Test
    void testASecondStoneWhichMissedTheTakeOverLetsGoOfTheRetiredVersion() {
        startTheReplacement();
        final MasterKey.Material next = keysOf(NEW, 2);
        assertTheReplacementEnds();
        final long failures = RowSealAlarm.failures();

        assertEquals(List.of(), warningsOfTheLook(deriveTestKey(bytes(OLD)), next));

        assertEquals(failures, RowSealAlarm.failures());
    }

    /** A seal of the start which an older build left on the row goes with the retirement. */
    @Test
    void testTheRetirementClearsASealOfTheStartWhichWasLeft() {
        startTheReplacement();
        final String seal = texts(SEALS).getLast();
        takeOver();
        change(SEAL_IS + seal + "'" + OF_THE_NEW);

        assertTheReplacementEnds();
    }
}
