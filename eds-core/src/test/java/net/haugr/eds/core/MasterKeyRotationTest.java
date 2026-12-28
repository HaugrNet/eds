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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.Query;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import jakarta.persistence.TypedQuery;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.dtos.Member;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.managers.MediaManager;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * <p>The replacement of the MasterKey: a populated database (Members, Trustees, a pending invitation, settings, Circles
 * with features and entries, Sessions) is sealed anew, and everything still opens with the new MasterKey alone and
 * nothing with the old; the job stops in the middle and goes on; what is written and read while it runs works; a
 * tampered row is refused during and after; and the request is refused where it must be.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyRotationTest extends DatabaseSetup {

    private static final String BOARD = "board";
    private static final String UNDER_WAY =
            "SELECT COUNT(*) FROM eds_trustees WHERE circle_id = 1 AND previous_circle_key IS NOT NULL";
    private static final String TRUSTEES_OF_CIRCLE_1 = "select t from TrusteeEntity t where t.circle.id = 1";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "change": ["author"], "remove": ["author", "administrators"], "close": ["administrators"], "size": 100}
            }}""";
    private static final String INVITED = "invited guest";
    private static final String CHAMBER = "a chamber of the job";
    private static final String CHAMBER_VALUE = "{\"e2e\":1,\"version\":1}";
    private static final String LAST_NOTE = "written while the job runs";
    // Requests are made between the first batches; a stream which never ends would keep the job from ending, as it should.
    private static final int WRITES_UNTIL = 12;
    private static final Pattern HEAD = Pattern.compile("substring\\(\\w+\\.(\\w+),1,\\d+\\)");
    private static final Pattern COLUMN = Pattern.compile("\\w+\\.(\\w+)");

    /** The files of the MasterKey sources, gone after each test. */
    @TempDir
    java.nio.file.Path sources;

    @AfterEach
    void forgetTheNextSource() {
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.setNewerDelayMillis(MasterKey.DEFAULT_NEWER_DELAY_MILLIS);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private MasterKeyRotationResponse start() {
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response;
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

        private final List<Integer> flipped = new ArrayList<>();
        private final List<Integer> retired = new ArrayList<>();

        @Override
        public void flipped(final int version) {
            MasterKey.getInstance().switchTo(version);
            flipped.add(version);
        }

        @Override
        public void retired(final List<Integer> versions) {
            versions.forEach(MasterKey.getInstance()::retire);
            retired.addAll(versions);
        }
    }

    private MasterKeyRotationJob job(final Told told, final java.util.function.IntConsumer afterBatch) {
        return new MasterKeyRotationJob(new Here(), told, afterBatch, 0, millis -> { });
    }

    private MasterKeyRotationJob.Result runToTheEnd(final Told told) {
        return job(told, batches -> { }).run();
    }

    private byte[] login(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), name + ": " + response.getReturnMessage());
        return response.getSession();
    }

    private FeatureBean features() {
        return new FeatureBean(entityManager, settings);
    }

    private static EntryRequest note(final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setContent(Base64.getEncoder().encodeToString(bytes(text)));
        return body;
    }

    private void addNote(final String account, final String text) {
        final EntryResponse response = features().addEntry(login(account), CIRCLE_1_ID, BOARD, note(text));
        assertTrue(response.isOk(), response.getReturnMessage());
        // The end of the request: its transaction is written with the version it seals with. A new row gets its final
        // seal at the flush (once the insert gave it its ID), so the flush is part of the write, as the commit is.
        entityManager.flush();
    }

    private String notes(final String account) {
        final EntryResponse response = features().entries(login(account), CIRCLE_1_ID, BOARD, EntryQuery.all().oldestFirst(true));
        assertTrue(response.isOk(), response.getReturnMessage());
        final StringBuilder text = new StringBuilder();
        for (final Entry entry : response.getEntries()) {
            text.append(new String(Base64.getDecoder().decode(entry.getContent()), StandardCharsets.UTF_8)).append('|');
        }
        return text.toString();
    }

    /** A database with something of everything which is sealed under the MasterKey. */
    private byte[] populate() {
        final FeatureBean features = features();
        assertTrue(features.putFeature(login(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(login(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        addNote(MEMBER_2, "first note");
        addNote(MEMBER_1, "second note");

        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName(INVITED);
        invite.setCircleId(CIRCLE_1_ID);
        invite.setTrustLevel(TrustLevel.WRITE);
        final ProcessMemberResponse invited = prepareManagementBean().processMember(invite);
        assertTrue(invited.isOk(), invited.getReturnMessage());
        // A chamber, whose kind and shared value the replacement of the MasterKey must leave as they are.
        final ProcessCircleRequest chamber = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        chamber.setAction(Action.CREATE);
        chamber.setCircleName(CHAMBER);
        chamber.setChamber(true);
        chamber.setCircleKey(CHAMBER_VALUE);
        assertTrue(prepareManagementBean().processCircle(chamber).isOk());
        entityManager.flush();
        entityManager.clear();

        // The Sessions of all the Members.
        for (final String name : List.of(Constants.ADMIN_ACCOUNT, MEMBER_1, MEMBER_2, MEMBER_3, MEMBER_4, MEMBER_5)) {
            login(name);
        }
        return invited.getInvitation();
    }

    private long count(final String statement, final Object... parameters) {
        entityManager.flush();
        final Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        return ((Number) query.getSingleResult()).longValue();
    }

    private long stale(final int version) {
        entityManager.flush();
        entityManager.clear();
        return new MasterKeyRotationManager(settings, entityManager).stale(version);
    }

    private MasterKey.Material materialOf(final int version) {
        final MasterKeyEntity row = dao.findAllMasterKeys().stream().filter(stored -> stored.getVersion() == version).findFirst().orElseThrow();
        return MasterKey.derive(bytes(NEW_MASTERKEY_SECRET), Base64.getDecoder().decode(row.getKdfSalt()), row.getKdfIterations());
    }

    /** A stone which has only the MasterKey version 1 loaded, as one which hasn't loaded the next one yet. */
    private static void onlyTheCurrentKey() {
        final MasterKey masterKey = MasterKey.getInstance();
        final List<Integer> known = List.of(1, 2);
        masterKey.install(deriveTestKey(bytes(TEST_MASTERKEY_SECRET)), 1);
        masterKey.setKnownVersions(known);
    }

    /** What a restart with only the new source does: the new MasterKey alone is loaded. */
    private void restartWithTheNewSourceOnly(final int version) {
        final MasterKey.Material material = materialOf(version);
        MasterKey.getInstance().install(material, version);
        MasterKey.getInstance().setKnownVersions(dao.findAllMasterKeys().stream().map(MasterKeyEntity::getVersion).toList());
        entityManager.clear();
    }

    private void assertIntegrity(final EDSResponse response) {
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), response.getReturnCode(), response.getReturnMessage());
        entityManager.clear();
    }

    // =========================================================================
    // The replacement of a populated database
    // =========================================================================

    @Test
    void testTheStartOfAReplacementStoresTheNextMasterKeyBesideTheCurrent() {
        populate();
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_members WHERE private_key = 'INVITATION'"));
        assertTrue(count("SELECT COUNT(*) FROM eds_sessions") >= 6);

        final MasterKeyRotationResponse started = start();
        assertEquals(1, started.getVersion());
        assertEquals(2, started.getNextVersion());
        final MasterKeyEntity next = dao.findNextMasterKey();
        assertEquals(2, next.getVersion());
        assertEquals(MasterKey.DEFAULT_ITERATIONS, next.getKdfIterations());
        assertNotEquals(dao.findCurrentMasterKey().getKdfSalt(), next.getKdfSalt());
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        // Until it takes over, what is written is sealed with the current version.
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    /** The rows of a Circle without a Trustee are sealed anew like all others, and it can be deleted afterwards. */
    @Test
    void testACircleWhichNobodyIsLeftInDoesNotStopTheJob() {
        populate();
        final ProcessCircleRequest create = prepareRequest(ProcessCircleRequest.class, MEMBER_4);
        create.setAction(Action.CREATE);
        create.setCircleName("nobody is left here");
        final String circleId = prepareManagementBean().processCircle(create).getCircleId();
        // As in the stone, where the deletion has an EntityManager of its own, without the Session of the login.
        entityManager.flush();
        entityManager.clear();
        final ProcessMemberRequest delete = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        delete.setAction(Action.DELETE);
        delete.setMemberId(MEMBER_4_ID);
        delete.setLeaveCircles(true);
        assertTrue(prepareManagementBean().processMember(delete).isOk());
        entityManager.flush();
        entityManager.clear();
        start();

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        assertEquals(0L, stale(2));
        final ProcessCircleRequest remove = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
        remove.setAction(Action.DELETE);
        remove.setCircleId(circleId);
        final EDSResponse removed = prepareManagementBean().processCircle(remove);
        assertTrue(removed.isOk(), removed.getReturnMessage());
    }

    @Test
    void testWhenTheJobIsDoneTheNewMasterKeyIsCurrentAndTheOldIsRetired() {
        populate();
        start();

        final Told told = new Told();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));

        assertEquals(List.of(2), told.flipped);
        assertEquals(List.of(1), told.retired);
        assertEquals(2, MasterKey.getInstance().getVersion());
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        entityManager.clear();
        assertEquals(MasterKeyState.RETIRED, dao.findAllMasterKeys().get(1).getState());
        assertEquals(2, dao.findCurrentMasterKey().getVersion());
        assertNull(dao.findNextMasterKey());
        assertEquals(0L, stale(2));
    }

    @Test
    void testWhenTheJobIsDoneEverySealOfEveryTableNamesTheNewVersion() {
        populate();
        final long members = count("SELECT COUNT(*) FROM eds_members");
        final long trustees = count("SELECT COUNT(*) FROM eds_trustees");
        start();

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        for (final String table : List.of("eds_members", "eds_trustees", "eds_circles", "eds_settings", "eds_features", "eds_circle_features", "eds_metadata", "eds_entries")) {
            assertEquals(0L, count("SELECT COUNT(*) FROM " + table + " WHERE row_mac NOT LIKE '1.2.%'"), table);
        }
        assertEquals(members, count("SELECT COUNT(*) FROM eds_members WHERE row_mac LIKE '1.2.%'"));
        assertEquals(trustees, count("SELECT COUNT(*) FROM eds_trustees WHERE row_mac LIKE '1.2.%'"));
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_trustees WHERE circle_key NOT LIKE 'AQAC%'"));
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_members WHERE private_key <> 'INVITATION' AND private_key NOT LIKE 'AQAC%'"));
        // The chamber is still one, and its shared value reads as it did.
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_circles WHERE chamber = 1"));
        entityManager.clear();
        final Circle listed = prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_1)).getCircles().stream()
                .filter(circle -> CHAMBER.equals(circle.getCircleName())).findFirst().orElseThrow();
        assertNull(listed.getCircleKey());
        final FetchCircleRequest one = prepareRequest(FetchCircleRequest.class, MEMBER_1);
        one.setCircleId(listed.getCircleId());
        final Circle read = prepareManagementBean().fetchCircles(one).getCircles().getFirst();
        assertTrue(read.isChamber());
        assertEquals(CHAMBER_VALUE, read.getCircleKey());
    }

    /** A second statement for what the rows of the first refer to could come after a rotation or a deletion which took it away. */
    @Test
    void testWhatIsLeftIsReadInOneStatementForTheRowsOfATable() {
        populate();
        entityManager.flush();
        entityManager.clear();
        final Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        final boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            final MasterKeyRotationManager.Left left = new MasterKeyRotationManager(settings, entityManager).left(2);
            assertEquals(List.of(MasterKeyRotationManager.Table.values()), left.rows().stream().map(MasterKeyRotationManager.StaleRow::table).distinct().toList(),
                    "the tables with a row");
            assertEquals(2L * MasterKeyRotationManager.Table.values().length, statistics.getPrepareStatementCount(), "the rows of each table, and that there are no more");
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    /** The shared value of a Circle and the keys of a Member are large, and a Circle has thousands of rows: the count takes the columns below, and the head of a value. */
    @Test
    void testTheCountOfWhatIsLeftReadsNoLargeColumn() {
        final List<String> statements = new ArrayList<>();
        final UnaryOperator<String> inspector = sql -> {
            statements.add(sql);
            return sql;
        };
        try (Session session = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).withOptions().statementInspector(inspector).openSession()) {
            new MasterKeyRotationManager(settings, session).left(2);
        }

        final Set<String> whole = new TreeSet<>();
        final Map<String, Set<String>> heads = new TreeMap<>();
        for (final String statement : statements) {
            final String[] parts = statement.split(" from ", 2);
            final String selected = parts[0];
            final String table = parts[1].substring(0, parts[1].indexOf(' '));
            HEAD.matcher(selected).results().forEach(head -> heads.computeIfAbsent(table, name -> new TreeSet<>()).add(head.group(1)));
            COLUMN.matcher(HEAD.matcher(selected).replaceAll("")).results().forEach(column -> whole.add(column.group(1)));
        }
        assertEquals(Set.of("circle_id", "external_id", "feature_id", "id", "member_id", "name", "row_mac"), whole);
        assertEquals(Map.of("eds_members", Set.of("private_key", "recovery_key", "salt"), "eds_trustees", Set.of("circle_key", "previous_circle_key"),
                "eds_invitations", Set.of("circle_key"), "eds_settings", Set.of("setting")), heads);
    }

    /**
     * The key rows are sealed anew with the rest: every one carries the new version and
     * verifies.
     */
    @Test
    void testKeyRowsAreSealedAnewWithTheNewVersion() {
        populate();
        final long keys = count("SELECT COUNT(*) FROM eds_keys");
        assertTrue(keys >= 4, "The Circles of the test data and the chamber: " + keys);
        assertEquals(keys, count("SELECT COUNT(*) FROM eds_keys WHERE row_mac LIKE '1.1.%'"));
        assertTrue(stale(2) >= keys, "The status counts the key rows.");
        start();

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        assertEquals(keys, count("SELECT COUNT(*) FROM eds_keys WHERE row_mac LIKE '1.2.%'"));
        entityManager.clear();
        final List<KeyEntity> rows = entityManager.createQuery("select k from KeyEntity k", KeyEntity.class)
                .getResultList();
        assertEquals(keys, rows.size());
        assertTrue(rows.stream().allMatch(KeyEntity::isSealed));
    }

    /**
     * The replacement of the MasterKey during a rotation of a Circle
     * Secret wraps the previous secret of the Trustees anew and seals the rows again, with the previous key and its
     * wrap in the seal; the rotation then ends.
     */
    @Test
    void testATrusteeRowWithARotationUnderWayIsSealedAnewWithTheNewVersion() {
        CircleRotations.install(null);
        // The key of the test data was made when the test database was; a request does nothing for a young one.
        age(CIRCLE_1_ID, Duration.ofMinutes(11));
        final ProcessCircleRequest rotate = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        rotate.setAction(Action.ROTATE);
        rotate.setCircleId(CIRCLE_1_ID);
        assertTrue(prepareManagementBean().processCircle(rotate).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(1L);
        assertNotNull(handoff);
        final RotationManager.Rotation rotation = new RotationManager(settings, entityManager, null).begin(handoff);
        assertNotNull(rotation);
        CircleRotations.finished(handoff);
        entityManager.flush();
        assertEquals(3L, count(UNDER_WAY));
        start();

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        assertEquals(3L, count(UNDER_WAY + " AND row_mac LIKE '1.2.%'"));
        entityManager.clear();
        final List<TrusteeEntity> trustees = entityManager.createQuery(TRUSTEES_OF_CIRCLE_1, TrusteeEntity.class)
                .getResultList();
        assertEquals(3, trustees.size());
        assertTrue(trustees.stream().allMatch(TrusteeEntity::isSealed));

        // The rotation of the Circle Secret goes on and ends, with the secrets the Trustees' rows were rewrapped with.
        new RotationBean(entityManager, settings, null).rotate(new CircleRotations.Handoff(rotation.circleId(),
                rotation.externalId(), rotation.keyId(), rotation.current(), rotation.previousKeyId(),
                rotation.previous()));
        entityManager.flush();
        entityManager.clear();
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_trustees WHERE circle_id = 1 "
                + "AND (previous_key_id IS NOT NULL OR previous_circle_key IS NOT NULL)"));
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_keys WHERE circle_id = 1"));
        assertTrue(entityManager.createQuery(TRUSTEES_OF_CIRCLE_1, TrusteeEntity.class).getResultList().stream()
                .allMatch(TrusteeEntity::isSealed));
    }

    /**
     * PQC-1a: the values of a post-quantum suite (hybrid ML-KEM-1024 + P-384, the real sizes) are sealed anew with
     * the rest and read as they were: the E2E public key (two suites in one field) and the vault of a Member, the secret of a
     * Trustee which still opens to the room key, and a shared value with 300 earlier keys.
     */
    @Test
    void testValuesOfAPostQuantumSuiteReadAsTheyWereAfterTheReplacement() {
        final PqcValues.Keys keys = PqcValues.newKeys();
        final String publicKey = keys.suite2Entry() + PqcValues.SEPARATOR + keys.suite1Entry();
        final String vault = PqcValues.vault(3168 + 4896 + 48);
        final byte[] roomKey = PqcValues.random(32);
        final String secret = PqcValues.wrap(keys, roomKey, 1);
        final String id = createChamber("a chamber of suite 2");
        for (int version = 2; version <= 301; version++) {
            final ProcessTrusteeRequest change = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
            change.setAction(Action.SECRETS);
            change.setCircleId(id);
            change.setCircleKey(PqcValues.chamberValue(version));
            change.setKeyVersion(version - 1);
            assertTrue(prepareManagementBean().processTrustee(change).isOk(), "Version " + version);
        }
        final String shared = PqcValues.chamberValue(302);
        final ProcessTrusteeRequest last = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        last.setAction(Action.SECRETS);
        last.setCircleId(id);
        last.setCircleKey(shared);
        last.setKeyVersion(301);
        last.setSecrets(List.of(new TrusteeSecret(MEMBER_1_ID, secret)));
        assertTrue(prepareManagementBean().processTrustee(last).isOk());
        final ProcessMemberRequest own = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        own.setAction(Action.UPDATE);
        own.setPublicKey(publicKey);
        own.setVault(vault);
        assertTrue(prepareManagementBean().processMember(own).isOk());
        entityManager.flush();
        entityManager.clear();
        start();

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        assertEquals(0L, stale(2));
        final FetchMemberRequest member = prepareRequest(FetchMemberRequest.class, MEMBER_1);
        member.setMemberId(MEMBER_1_ID);
        final Member read = prepareManagementBean().fetchMembers(member).getMembers().getFirst();
        assertEquals(publicKey, read.getPublicKey());
        assertEquals(vault, read.getVault());
        final FetchTrusteeRequest trustee = prepareRequest(FetchTrusteeRequest.class, MEMBER_1);
        trustee.setCircleId(id);
        final String stored = prepareManagementBean().fetchTrustees(trustee).getTrustees().stream()
                .filter(t -> MEMBER_1_ID.equals(t.getMemberId())).findFirst().orElseThrow().getSecret();
        assertEquals(secret, stored);
        assertArrayEquals(roomKey, PqcValues.unwrap(keys, stored));
        final FetchCircleRequest one = prepareRequest(FetchCircleRequest.class, MEMBER_1);
        one.setCircleId(id);
        assertEquals(shared, prepareManagementBean().fetchCircles(one).getCircles().getFirst().getCircleKey());
    }

    private String createChamber(final String name) {
        final ProcessCircleRequest chamber = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        chamber.setAction(Action.CREATE);
        chamber.setCircleName(name);
        chamber.setChamber(true);
        chamber.setCircleKey(PqcValues.chamberValue(1));
        final ProcessCircleResponse created = prepareManagementBean().processCircle(chamber);
        assertTrue(created.isOk(), created.getReturnMessage());
        return created.getCircleId();
    }

    @Test
    void testTheSessionsAndTheOpenInvitationEndWhenTheMasterKeyIsReplaced() {
        final byte[] token = populate();
        start();

        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        assertEquals(0L, count("SELECT COUNT(*) FROM eds_sessions"));
        final ProcessMemberRequest accept = new ProcessMemberRequest();
        accept.setAccountName(INVITED);
        accept.setAction(Action.UPDATE);
        accept.setCredentialType(CredentialType.INVITATION);
        accept.setCredential(token.clone());
        accept.setNewCredential(bytes("a passphrase for the guest, in the year 2026!"));
        assertFalse(prepareManagementBean().processMember(accept).isOk());
    }

    @Test
    void testAfterARestartWithTheNewSourceOnlyEveryMemberLogsInAndReadsWhatWasWritten() {
        populate();
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));

        restartWithTheNewSourceOnly(2);
        for (final String name : List.of(Constants.ADMIN_ACCOUNT, MEMBER_1, MEMBER_2, MEMBER_3, MEMBER_4, MEMBER_5)) {
            assertNotNull(login(name));
        }
        assertEquals("first note|second note|", notes(MEMBER_3));
        addNote(MEMBER_2, "after");
        assertEquals("first note|second note|after|", notes(MEMBER_1));
    }

    @Test
    void testTheOldSourceOpensNothingOnceTheMasterKeyIsReplaced() {
        populate();
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        restartWithTheNewSourceOnly(2);

        // The old source opens nothing: what the database holds is sealed with the new one.
        MasterKey.getInstance().install(deriveTestKey(bytes(TEST_MASTERKEY_SECRET)), 1);
        MasterKey.getInstance().setKnownVersions(List.of(1, 2));
        MasterKey.getInstance().setNextSecret(null);
        final String sealed = (String) entityManager.createNativeQuery("SELECT circle_key FROM eds_trustees WHERE id = 1").getSingleResult();
        assertThrows(CryptoException.class, () -> crypto.openWithMasterKey("eds/trustee-outer|x", sealed));
        assertFalse(MasterKey.getInstance().isUnlocked(), "A stone which meets what the MasterKey it lacks sealed is locked");
    }

    @Test
    void testTheNewSourceIsStretchedWithSaltsOfItsOwn() {
        start();
        entityManager.clear();
        final MasterKeyEntity current = dao.findCurrentMasterKey();
        final MasterKeyEntity next = dao.findNextMasterKey();

        assertNotEquals(current.getKcv(), next.getKcv());
        assertEquals(MasterKey.SALT_BYTES, Base64.getDecoder().decode(next.getKdfSalt()).length);
        assertEquals(MasterKeyState.ACTIVE, current.getState());
        assertEquals(MasterKeyState.NEXT, next.getState());
    }

    // =========================================================================
    // A job which stops, and goes on
    // =========================================================================

    @Test
    void testAJobWhichFailsInTheMiddleGoesOnWhereItStopped() {
        populate();
        start();
        final long before = stale(2);
        assertTrue(before > 0);

        final Told told = new Told();
        final MasterKeyRotationJob stopping = job(told, batches -> {
            if (batches == 4) {
                throw new IllegalStateException("The stone stops after four batches.");
            }
        });
        assertThrows(IllegalStateException.class, stopping::run);

        // Some is done, not all, and nothing took over.
        final long left = stale(2);
        assertTrue(left < before, left + " of " + before);
        assertTrue(left > 0);
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertTrue(told.flipped.isEmpty());
        // Both versions open meanwhile: every Member logs in, and the entries are read.
        for (final String name : List.of(Constants.ADMIN_ACCOUNT, MEMBER_1, MEMBER_2, MEMBER_3)) {
            assertNotNull(login(name));
        }
        assertEquals("first note|second note|", notes(MEMBER_3));

        // The next run, from what is stored, ends it.
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(List.of(2), told.flipped);
        assertEquals(0L, stale(2));
        restartWithTheNewSourceOnly(2);
        assertEquals("first note|second note|", notes(MEMBER_3));
    }

    @Test
    void testRequestsAndWritesWhileTheJobRunsSucceedAndAreSealedAnew() {
        populate();
        start();
        final byte[] session = login(MEMBER_2);
        final Told told = new Told();
        final List<String> failures = new ArrayList<>();

        // Between the batches: a login, a read with a Session made before, and a write; each with both versions loaded.
        final MasterKeyRotationJob running = job(told, batches -> {
            if ((batches <= WRITES_UNTIL) && (batches % 2 == 0)) {
                try {
                    login(MEMBER_3);
                    final FetchCircleRequest fetch = prepareSessionRequest(FetchCircleRequest.class, session);
                    if (!prepareManagementBean().fetchCircles(fetch).isOk()) {
                        failures.add("fetch after batch " + batches);
                    }
                    final EntryResponse added = features().addEntry(login(MEMBER_2), CIRCLE_1_ID, BOARD, note(LAST_NOTE + ' ' + batches));
                    if (!added.isOk()) {
                        failures.add("write after batch " + batches + ": " + added.getReturnMessage());
                    }
                } catch (RuntimeException e) {
                    failures.add("batch " + batches + ": " + e);
                }
            }
        });
        assertEquals(MasterKeyRotationJob.Result.DONE, running.run());

        assertEquals(List.of(), failures);
        assertEquals(0L, stale(2));
        restartWithTheNewSourceOnly(2);
        final String all = notes(MEMBER_1);
        assertTrue(all.startsWith("first note|second note|" + LAST_NOTE), all);
    }

    // =========================================================================
    // A job which can't end, or finds the work done or taken
    // =========================================================================

    @Test
    void testAJobWhichFindsTheClaimOfAnotherStoneDoesNothing() {
        populate();
        start();
        final Told told = new Told();

        Claims.install((kind, id) -> null);
        try {
            assertEquals(MasterKeyRotationJob.Result.ELSEWHERE, runToTheEnd(told));
        } finally {
            Claims.install(null);
        }

        assertTrue(told.flipped.isEmpty());
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertTrue(stale(2) > 0);
    }

    @Test
    void testAJobWhichWritersKeepFromEndingIsTakenUpAgainAndEnds() {
        populate();
        start();
        final Told told = new Told();
        // One write in each round, sealed with the version which is current, so something is always left of it.
        final int perRound = MasterKeyRotationManager.Table.values().length;
        final MasterKeyRotationJob running = job(told, batches -> {
            if (batches % perRound == 0) {
                addNote(MEMBER_2, "written in round " + (batches / perRound));
            }
        });

        assertEquals(MasterKeyRotationJob.Result.MORE, running.run());

        assertTrue(told.flipped.isEmpty());
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertTrue(stale(2) > 0);
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(List.of(2), told.flipped);
        assertEquals(0L, stale(2));
    }

    @Test
    void testAWriterWhichDidNotKnowTheNewMasterKeyYetKeepsTheOldOneFromBeingLetGoOf() {
        populate();
        start();
        final Told told = new Told();
        final int perRound = MasterKeyRotationManager.Table.values().length;
        // After the take-over, a stone which does not know it yet writes with the old version, in every round.
        final MasterKeyRotationJob running = job(told, batches -> {
            if (!told.flipped.isEmpty() && (batches % perRound == 0)) {
                MasterKey.getInstance().sealingWith(1, () -> addNote(MEMBER_2, "written with the old version in round " + batches));
            }
        });

        assertEquals(MasterKeyRotationJob.Result.MORE, running.run());

        assertEquals(List.of(2), told.flipped);
        assertTrue(told.retired.isEmpty());
        assertEquals(List.of(1), new MasterKeyRotationManager(settings, entityManager).olderVersions());
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(List.of(1), told.retired);
        assertEquals(0L, stale(2));
    }

    /**
     * A Session which a login wrote behind the flip, as the row holds it, and whether its token was found once the stone
     * which wrote it switched.
     */
    private record LateSession(byte[] token, String checksum, String crypto, boolean foundOnceSwitched) {
    }

    /**
     * Runs the job; after the take-over, a stone which has not switched yet (its current version is still the old one)
     * makes a login, then switches, and a stone which has switched makes another.
     */
    private LateSession loginBehindTheFlip(final Told told) {
        final List<LateSession> late = new ArrayList<>();
        final MasterKeyRotationJob running = job(told, batches -> {
            if (!told.flipped.isEmpty() && late.isEmpty()) {
                MasterKey.getInstance().switchTo(1);
                final byte[] token = login(MEMBER_2);
                MasterKey.getInstance().switchTo(2);
                entityManager.flush();
                final Object[] row = (Object[]) entityManager.createNativeQuery("SELECT checksum, crypto FROM eds_sessions ORDER BY id DESC")
                        .setMaxResults(1).getSingleResult();
                final boolean found = features().entries(token, CIRCLE_1_ID, BOARD, EntryQuery.all()).isOk();
                late.add(new LateSession(token, (String) row[0], (String) row[1], found));
                login(MEMBER_3);
            }
        });

        assertEquals(MasterKeyRotationJob.Result.DONE, running.run());
        assertEquals(List.of(1), told.retired);

        return late.getFirst();
    }

    @Test
    void testASessionWhichALoginWroteWithTheOldVersionAfterTheTakeOverIsNotFoundOnceItsStoneSwitchedAndEndsWhenTheOldOneIsLetGoOf() {
        populate();
        start();

        // The stone which had not switched still wrote with the old version (its wait for the newer one was not over).
        final LateSession late = loginBehindTheFlip(new Told());

        assertEquals(MasterKey.headerOf(1), late.crypto().substring(0, 4));
        // The lookup token is a keyed hash under the old version: not found once the stone switched, before the retirement.
        assertFalse(late.foundOnceSwitched());
        // Its row, with the old version's checksum and crypto, is gone with the old version.
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_sessions WHERE checksum = ?1", late.checksum()));
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_sessions WHERE crypto NOT LIKE 'AQAC%'"));
        // The Session of the stone which had switched stays.
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_sessions WHERE crypto LIKE 'AQAC%'"));
    }

    @Test
    void testASessionWhoseChecksumIsOfTheOldVersionButWhoseCryptoIsOfTheNewOneIsNotFoundAndWaitsForItsExpiry() {
        populate();
        MasterKey.setNewerDelayMillis(0);
        start();

        // The stone which had not switched wrote with the newer version already (its wait was over), the lookup token under the old one.
        final LateSession late = loginBehindTheFlip(new Told());

        assertEquals(MasterKey.headerOf(2), late.crypto().substring(0, 4));
        assertFalse(late.foundOnceSwitched());
        // The limit: the row stays after the retirement, holds only ciphertext of the new version, and is never found; it ends when it expires.
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_sessions WHERE checksum = ?1", late.checksum()));
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_sessions WHERE crypto NOT LIKE 'AQAC%'"));
        assertFalse(features().entries(late.token(), CIRCLE_1_ID, BOARD, EntryQuery.all()).isOk());
    }

    @Test
    void testAJobWhichFindsTheMasterKeyTakenOverByAnotherStoneGoesOnToLetGoOfTheOldOne() {
        populate();
        start();
        final Told told = new Told();
        // Another stone made the new MasterKey the current one while this job sealed.
        final MasterKeyRotationJob running = job(told, batches -> {
            if (batches == 2) {
                entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'ACTIVE' WHERE version = 2").executeUpdate();
            }
        });

        assertEquals(MasterKeyRotationJob.Result.DONE, running.run());

        assertTrue(told.flipped.isEmpty());
        assertEquals(List.of(1), told.retired);
    }

    @Test
    void testTheTakeOverWaitsForWhatIsLeftAndIsNothingWhenNoReplacementIsUnderWay() {
        populate();
        final MasterKeyRotationManager manager = new MasterKeyRotationManager(settings, entityManager);
        assertEquals(MasterKeyRotationManager.Outcome.LOST, manager.flip(2), "neither the next one nor the current one");
        assertEquals(MasterKeyRotationManager.Outcome.NOTHING, manager.flip(1), "the current one already");
        assertTrue(manager.retire(1).isEmpty());

        start();

        assertEquals(MasterKeyRotationManager.Outcome.LOST, manager.flip(5));
        assertEquals(MasterKeyRotationManager.Outcome.MORE, manager.flip(2));
        assertTrue(manager.retire(2).isEmpty());
        assertEquals(1, dao.findCurrentMasterKey().getVersion());
        assertEquals(MasterKeyState.NEXT, dao.findNextMasterKey().getState());
    }

    @Test
    void testADatabaseWhichHasHadAllTheVersionsThereAreRefusesAReplacement() {
        final MasterKeyEntity last = new MasterKeyEntity();
        last.setVersion(0xFFFF);
        last.setKcv("a key check value");
        last.setKdfSalt(Base64.getEncoder().encodeToString(MasterKey.newSalt()));
        last.setKdfIterations(MasterKey.MIN_ITERATIONS);
        last.setState(MasterKeyState.RETIRED);
        dao.save(last);
        entityManager.flush();
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);

        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(request);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains("as many MasterKeys"), response.getReturnMessage());
        assertNull(dao.findNextMasterKey());
    }

    // =========================================================================
    // What a stone does with the database's word on the MasterKeys
    // =========================================================================

    @Test
    void testALockedStoneDoesNotReloadAndSeesNoReplacementUnderWay() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        MasterKey.getInstance().lock();

        assertFalse(manager.refreshVersions());
        assertFalse(manager.replacementUnderWay());
        assertFalse(prepareManagementBean().reloadMasterKey());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testADatabaseWithoutAMasterKeyRowChangesNothingInTheStone() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        entityManager.createNativeQuery("DELETE FROM eds_masterkey").executeUpdate();
        entityManager.clear();

        assertFalse(manager.refreshVersions());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    @Test
    void testAReplacementUnderWayIsSeenByTheStoneWhichReloads() {
        start();
        entityManager.clear();

        assertTrue(prepareManagementBean().reloadMasterKey());
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
    }

    // =========================================================================
    // Tampered rows
    // =========================================================================

    @Test
    void testATamperedRowIsRefusedDuringTheJob() {
        populate();
        start();
        final byte[] member3 = login(MEMBER_3);
        final Told told = new Told();
        // The job stops after the Members, before the Trustees.
        final MasterKeyRotationJob stopping = job(told, batches -> {
            if (batches == 2) {
                throw new IllegalStateException("stop");
            }
        });
        assertThrows(IllegalStateException.class, stopping::run);
        assertTrue(features().circleFeatures(member3, CIRCLE_1_ID).isOk());

        // A row of the old version which is changed with SQL: the request is refused...
        entityManager.createNativeQuery("UPDATE eds_trustees SET trust_level = 'ADMIN' WHERE member_id = 4 AND circle_id = 1").executeUpdate();
        entityManager.clear();
        assertIntegrity(features().circleFeatures(member3, CIRCLE_1_ID));
        // ...and the job does not seal it anew, which would bless the change: it seals the others, and stops and says why.
        final long failures = RowSealAlarm.failures();
        assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd(told));
        entityManager.clear();
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertTrue(told.flipped.isEmpty());
        assertTrue(RowSealAlarm.failures() > failures, "the row is named by the alarm");
        assertEquals(1L, stale(2), "only the changed row is left");
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_trustees WHERE member_id = 4 AND circle_id = 1 AND row_mac NOT LIKE '1.2.%'"));
        assertIntegrity(features().circleFeatures(member3, CIRCLE_1_ID));

        // Put back as it was, the row is sealed anew by the next run, which ends the replacement.
        entityManager.createNativeQuery("UPDATE eds_trustees SET trust_level = 'READ' WHERE member_id = 4 AND circle_id = 1").executeUpdate();
        entityManager.clear();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(List.of(2), told.flipped);
        assertEquals(0L, stale(2));
    }

    @Test
    void testADataObjectWhichWasMovedWithSqlIsNotSealedAnewByTheJob() {
        populate();
        final String dataId = prepareShareBean(entityManager, settings).processData(prepareAddDataRequest(MEMBER_2, CIRCLE_1_ID, "a file", 10)).getDataId();
        entityManager.clear();
        start();
        final long metadata = count("SELECT COUNT(*) FROM eds_metadata");
        assertTrue(metadata > 3, "the entries and the Data Object are rows of the metadata");
        // The rows of the metadata are part of what is left to seal.
        assertEquals(metadata, count("SELECT COUNT(*) FROM eds_metadata WHERE row_mac LIKE '1.1.%'"));

        entityManager.createNativeQuery("UPDATE eds_metadata SET datatype_id = 3 WHERE external_id = ?").setParameter(1, dataId).executeUpdate();
        entityManager.clear();
        final Told told = new Told();
        final long failures = RowSealAlarm.failures();
        assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd(told));
        entityManager.clear();

        assertTrue(told.flipped.isEmpty());
        assertTrue(RowSealAlarm.failures() > failures, "the row is named by the alarm");
        assertEquals(1L, stale(2), "only the changed row is left");
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_metadata WHERE row_mac NOT LIKE '1.2.%'"));

        // Put back as it was, the row is sealed anew by the next run, which ends the replacement.
        entityManager.createNativeQuery("UPDATE eds_metadata SET datatype_id = 2 WHERE external_id = ?").setParameter(1, dataId).executeUpdate();
        entityManager.clear();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(List.of(2), told.flipped);
        assertEquals(0L, stale(2));
    }

    @Test
    void testASealInAnotherSpellingIsAFailedSealToTheJob() {
        populate();
        start();
        // The same MAC and the same MasterKey version, written with a leading zero: one seal has one spelling, so this is no seal.
        entityManager.createNativeQuery("UPDATE eds_trustees SET row_mac = REPLACE(row_mac, '1.1.', '1.01.') WHERE member_id = 4 AND circle_id = 1").executeUpdate();
        entityManager.clear();
        final String spelled = (String) entityManager.createNativeQuery("SELECT row_mac FROM eds_trustees WHERE member_id = 4 AND circle_id = 1").getSingleResult();
        assertTrue(spelled.startsWith("1.01."), spelled);

        final Told told = new Told();
        final long failures = RowSealAlarm.failures();
        assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd(told));
        entityManager.clear();

        assertTrue(RowSealAlarm.failures() > failures, "the row is named by the alarm");
        assertTrue(told.flipped.isEmpty());
        assertEquals(spelled, entityManager.createNativeQuery("SELECT row_mac FROM eds_trustees WHERE member_id = 4 AND circle_id = 1").getSingleResult());
    }

    @Test
    void testAChangedSettingIsNotSealedAnewByTheJob() {
        start();
        entityManager.createNativeQuery("UPDATE eds_settings SET setting = '1000' WHERE name = 'eds.crypto.pbe.iterations'").executeUpdate();
        entityManager.clear();
        final Told told = new Told();

        assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd(told));

        assertTrue(told.flipped.isEmpty());
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_settings WHERE name = 'eds.crypto.pbe.iterations' AND row_mac LIKE '1.1.%'"));
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_settings WHERE name = 'eds.seal.manifest' AND setting LIKE '1.1.%'"), "the manifest is not made anew");
        assertFalse(new MasterKeyManager(settings, entityManager).settingsHold());
    }

    /** A manifest which is gone cannot be locked: the step takes no lock, answers false, and the alarm names the check. */
    @Test
    void testRenewManifestWithoutAManifestAnswersFalseAndRaisesTheAlarm() {
        assertEquals(1, entityManager.createQuery("delete from SettingEntity s where s.name = :name").setParameter("name", SettingsSeal.MANIFEST).executeUpdate());
        entityManager.clear();
        final long failures = RowSealAlarm.failures();

        assertFalse(new MasterKeyRotationManager(settings, entityManager).renewManifest(MasterKey.getInstance().getVersion()));

        assertEquals(failures + 1, RowSealAlarm.failures());
    }

    /** A manifest which was changed is not blessed anew: the step answers false, the alarm is raised and nothing is written. */
    @Test
    void testRenewManifestWithATamperedManifestAnswersFalse() {
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_settings SET setting = 'x' WHERE name = 'eds.seal.manifest'").executeUpdate());
        entityManager.clear();
        final long failures = RowSealAlarm.failures();

        assertFalse(new MasterKeyRotationManager(settings, entityManager).renewManifest(MasterKey.getInstance().getVersion()));

        assertTrue(RowSealAlarm.failures() >= failures + 2, "the alarm names the manifest twice at least: its own seal, and the seal of the names");
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_settings WHERE name = 'eds.seal.manifest' AND setting = 'x'"), "a failed check writes nothing");
    }

    @Test
    void testASettingWhichIsPutInIsNotSealedAnewByTheJob() {
        start();
        entityManager.createNativeQuery("INSERT INTO eds_settings (name, setting, row_mac) VALUES ('eds.cors.extra', 'https://evil.example', "
                + "'1.1.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=')").executeUpdate();
        entityManager.clear();
        final Told told = new Told();

        assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd(told));

        assertTrue(told.flipped.isEmpty());
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_settings WHERE name = 'eds.cors.extra' AND row_mac LIKE '1.1.%'"));
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_settings WHERE name = 'eds.seal.manifest' AND setting LIKE '1.1.%'"));
        assertFalse(new MasterKeyManager(settings, entityManager).settingsHold());
    }

    @Test
    void testASettingWhichIsDeletedIsNotForgottenByANewManifestAndTheJobEndsWhenItIsBack() {
        start();
        final Object[] row = (Object[]) entityManager.createNativeQuery("SELECT id, name, setting, row_mac FROM eds_settings WHERE name = 'eds.auth.lockout.minutes'")
                .getSingleResult();
        entityManager.createNativeQuery("DELETE FROM eds_settings WHERE name = 'eds.auth.lockout.minutes'").executeUpdate();
        entityManager.clear();
        final Told told = new Told();

        assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd(told));

        assertTrue(told.flipped.isEmpty());
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_settings WHERE name = 'eds.seal.manifest' AND setting LIKE '1.1.%'"), "the manifest still names the row");
        assertFalse(new MasterKeyManager(settings, entityManager).settingsHold());

        // Put back as it was, with its id (the seal holds to it): the job seals it anew with the others, and ends.
        entityManager.createNativeQuery("INSERT INTO eds_settings (id, name, setting, row_mac) VALUES (?, ?, ?, ?)")
                .setParameter(1, row[0]).setParameter(2, row[1]).setParameter(3, row[2]).setParameter(4, row[3]).executeUpdate();
        entityManager.clear();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(List.of(2), told.flipped);
        assertTrue(new MasterKeyManager(settings, entityManager).settingsHold());
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_settings WHERE row_mac NOT LIKE '1.2.%'"));
    }

    @Test
    void testAValueWhichDoesNotOpenWhereItIsLeavesItsRowAsItIsAndTheOthersAreSealedAnew() {
        populate();
        start();
        // The Circle Secret of one Trustee is moved to another (it is bound to its place): the seal of the row still holds.
        final String moved = (String) entityManager.createNativeQuery("SELECT circle_key FROM eds_trustees WHERE member_id = 3 AND circle_id = 1").getSingleResult();
        final String own = (String) entityManager.createNativeQuery("SELECT circle_key FROM eds_trustees WHERE member_id = 4 AND circle_id = 1").getSingleResult();
        entityManager.createNativeQuery("UPDATE eds_trustees SET circle_key = ? WHERE member_id = 4 AND circle_id = 1").setParameter(1, moved).executeUpdate();
        entityManager.clear();
        final Told told = new Told();

        assertEquals(MasterKeyRotationJob.Result.MORE, runToTheEnd(told));

        assertTrue(told.flipped.isEmpty());
        assertEquals(1L, stale(2));
        assertEquals(moved, entityManager.createNativeQuery("SELECT circle_key FROM eds_trustees WHERE member_id = 4 AND circle_id = 1").getSingleResult());
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_trustees WHERE member_id = 4 AND circle_id = 1 AND row_mac LIKE '1.1.%'"));
        assertEquals(1L, count("SELECT COUNT(*) FROM eds_trustees WHERE member_id = 3 AND circle_id = 1 AND row_mac LIKE '1.2.%'"));

        entityManager.createNativeQuery("UPDATE eds_trustees SET circle_key = ? WHERE member_id = 4 AND circle_id = 1").setParameter(1, own).executeUpdate();
        entityManager.clear();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(0L, stale(2));
    }

    @Test
    void testWritersWhichWriteWithTheNewVersionDoNotKeepTheJobFromEnding() {
        populate();
        start();
        MasterKey.setNewerDelayMillis(0);
        final Told told = new Told();
        // One write in each round, as in the test before; the job makes this stone write with the new version, as the others do.
        final int perRound = MasterKeyRotationManager.Table.values().length;
        final MasterKeyRotationJob running = job(told, batches -> {
            if (batches % perRound == 0) {
                addNote(MEMBER_2, "written in round " + (batches / perRound));
            }
        });

        assertEquals(MasterKeyRotationJob.Result.DONE, running.run());

        assertEquals(List.of(2), told.flipped);
        assertEquals(List.of(1), told.retired);
        assertEquals(0L, stale(2));
    }

    @Test
    void testAStoneWhichKnowsOfTheNextVersionWritesWithItAlsoBeforeItHearsOfTheTakeOver() {
        populate();
        start();
        MasterKey.setNewerDelayMillis(0);
        // This stone is another one: it has the next source and learns of the replacement from the database, not from the job.
        MasterKey.getInstance().retire(2);
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
        entityManager.clear();
        assertFalse(new MasterKeyManager(settings, entityManager).refreshVersions());

        addNote(MEMBER_2, "written by a stone which is not told of the take-over");

        assertEquals(1, MasterKey.getInstance().getVersion(), "the old one is still the current one");
        assertEquals(2, MasterKey.getInstance().getWriteVersion());
        assertEquals(0L, count("SELECT COUNT(*) FROM eds_entries WHERE row_mac NOT LIKE '1.2.%' AND id = (SELECT MAX(id) FROM eds_entries)"));
    }

    @Test
    void testAStartWithBothSourcesAfterTheReplacementNeverLoadsTheOldOneAgain() throws java.io.IOException {
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        assertFalse(MasterKey.getInstance().hasNextSecret(), "the next source is the current one: its secret is let go of");
        // Whoever has the database says the old MasterKey is in use again.
        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'ACTIVE' WHERE version = 1").executeUpdate();
        entityManager.clear();
        try {
            writeSource("eds.masterkey.url", TEST_MASTERKEY_SECRET);
            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, NEW_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();

            try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
                assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
                // As the table tells, version 1 is not retired: the operator is not told the replacement is done.
                assertTrue(log.warnings().stream().anyMatch(line -> line.contains("the version(s) [1] it replaces are not retired yet")), String.valueOf(log.warnings()));
                assertTrue(log.warnings().stream().noneMatch(line -> line.contains("the replacement is done")), String.valueOf(log.warnings()));
            }

            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
            // A seal which the old key makes is a bad seal, and the stone stays as it is.
            final MasterKey.Material old = deriveTestKey(bytes(TEST_MASTERKEY_SECRET));
            assertFalse(RowSeal.verify(RowSeal.of("eds_settings").text("eds.show.trustees").text("true"), forgedSeal(old)));
            assertTrue(MasterKey.getInstance().isUnlocked());

            // A stone which runs, and is given the old source as the next one, doesn't load it either when it looks at the database.
            MasterKey.getInstance().setNextSecret(bytes(TEST_MASTERKEY_SECRET));
            assertFalse(new MasterKeyManager(settings, entityManager).refreshVersions());
            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        } finally {
            System.clearProperty("eds.masterkey.url");
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }

    /** A seal of the fields of a setting row, made with the given material as version 1, as the holder of a leaked old source would make it. */
    private static String forgedSeal(final MasterKey.Material material) throws java.io.IOException {
        try {
            final Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(material.rowKey(), HMAC));
            final byte[] input = RowSeal.of("eds_settings").text("eds.show.trustees").text("true").input();
            return "1.1." + Base64.getEncoder().encodeToString(Arrays.copyOf(mac.doFinal(input), 32));
        } catch (GeneralSecurityException e) {
            throw new java.io.IOException(e);
        }
    }

    private static final String HMAC = "HmacSHA512";

    @Test
    void testTheDatabaseCanNotTakeAStoneBackToAnOlderMasterKey() throws java.io.IOException {
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        // The new one is made the next one again, and the old one the current one.
        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 2").executeUpdate();
        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'ACTIVE' WHERE version = 1").executeUpdate();
        entityManager.clear();

        assertFalse(new MasterKeyManager(settings, entityManager).refreshVersions());

        assertEquals(2, MasterKey.getInstance().getVersion());
        assertTrue(MasterKey.getInstance().isUnlocked());

        // The newest marked as retired, which no replacement does: a stone doesn't start on it.
        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'RETIRED' WHERE version = 2").executeUpdate();
        entityManager.clear();
        try {
            writeSource("eds.masterkey.url", TEST_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();
            assertFalse(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertFalse(MasterKey.getInstance().isUnlocked());
        } finally {
            System.clearProperty("eds.masterkey.url");
        }
    }

    @Test
    void testATokenOrAMessageWhichNamesAVersionTheStoneLacksDoesNotLockIt() {
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        // A stone which runs with the old MasterKey alone, and doesn't have the source of the new one.
        MasterKey.getInstance().install(deriveTestKey(bytes(TEST_MASTERKEY_SECRET)), 1);
        MasterKey.getInstance().setKnownVersions(List.of(1, 2));
        MasterKey.getInstance().setNextSecret(null);
        // The header of a sealed value of the version 2, and nothing which anybody sealed.
        final byte[] crafted = new byte[3 + 16 + 16];
        crafted[0] = 1;
        crafted[2] = 2;
        final String token = Base64.getUrlEncoder().withoutPadding().encodeToString(crafted);

        final MediaManager media = new MediaManager(settings, entityManager);
        final EDSException refused = assertThrows(EDSException.class, () -> media.openDownloadToken(token, CIRCLE_1_ID));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING, refused.getReturnCode());
        assertTrue(MasterKey.getInstance().isUnlocked());
        final MasterKey instance = MasterKey.getInstance();
        final byte[] peersAad = bytes("eds/peers");
        assertThrows(CryptoException.class, () -> instance.openFromPeers(peersAad, crafted));
        assertTrue(MasterKey.getInstance().isUnlocked());

        // The same value read from the database locks it: the database uses a key the stone lacks.
        final String stored = Base64.getEncoder().encodeToString(crafted);
        assertThrows(CryptoException.class, () -> crypto.openWithMasterKey("eds/download|x", stored));
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testTheManifestOfTheOldVersionHoldsWhileWritersWriteWithTheNewOne() {
        start();
        MasterKey.setNewerDelayMillis(0);
        MasterKey.getInstance().writeNewer(2);
        entityManager.clear();

        assertEquals(2, MasterKey.getInstance().getWriteVersion());
        assertTrue(new MasterKeyManager(settings, entityManager).settingsHold());
    }

    @Test
    void testATamperedRowAfterTheReplacementIsRefused() {
        populate();
        start();
        final byte[] member3 = login(MEMBER_3);
        final Told told = new Told();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        // The Sessions ended with the take-over: a new one, and then the change.
        final byte[] session = login(MEMBER_3);
        assertNotEquals(Base64.getEncoder().encodeToString(member3), Base64.getEncoder().encodeToString(session));
        assertTrue(features().circleFeatures(session, CIRCLE_1_ID).isOk());

        entityManager.createNativeQuery("UPDATE eds_trustees SET trust_level = 'ADMIN' WHERE member_id = 4 AND circle_id = 1").executeUpdate();
        entityManager.clear();

        assertIntegrity(features().circleFeatures(session, CIRCLE_1_ID));
    }

    @Test
    void testASealOfAVersionWhichIsNotLoadedIsNotTheMasterKeyWhichIsMissing() {
        // A version which the database doesn't have: a bad seal, not a stone which lacks a key.
        entityManager.createNativeQuery("UPDATE eds_settings SET row_mac = '1.9.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=' WHERE name = 'eds.show.trustees'")
                .executeUpdate();
        entityManager.clear();

        assertFalse(new MasterKeyManager(settings, entityManager).settingsHold());
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    // =========================================================================
    // What refuses the request
    // =========================================================================

    @Test
    void testTheRequestIsRefusedWithoutTheNextSource() {
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);

        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(request);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains("EDS_MASTERKEY_NEXT_URL"));
        assertNull(dao.findNextMasterKey());
    }

    @Test
    void testTheRequestIsRefusedForAnyoneButTheStoneAdministrator() {
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyRotationResponse member = prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, MEMBER_1));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), member.getReturnCode());

        final MasterKeyRotationRequest wrong = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
        wrong.setCredential(bytes("not the passphrase of the Stone Administrator, but long"));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), prepareManagementBean().masterKeyRotation(wrong).getReturnCode());
        entityManager.clear();
        assertNull(dao.findNextMasterKey());
    }

    @Test
    void testTheRequestIsRefusedForAnotherAdministratorAndForASession() {
        final String second = "second administrator";
        final byte[] own = credentialOf("the own passphrase of the second administrator");
        final ProcessMemberRequest create = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        create.setAction(Action.CREATE);
        create.setNewAccountName(second);
        create.setNewCredential(credentialOf(second));
        create.setMemberRole(net.haugr.eds.api.common.MemberRole.ADMIN);
        assertTrue(prepareManagementBean().processMember(create).isOk());
        final ProcessMemberRequest choose = prepareRequest(ProcessMemberRequest.class, second);
        choose.setAction(Action.UPDATE);
        choose.setNewCredential(own.clone());
        assertTrue(prepareManagementBean().processMember(choose).isOk());

        // The role is checked before the next source: on a stone which has none, another administrator is told its role, not the missing source.
        final MasterKeyRotationRequest withoutSource = prepareRequest(MasterKeyRotationRequest.class, second);
        withoutSource.setCredential(own.clone());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), prepareManagementBean().masterKeyRotation(withoutSource).getReturnCode());
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));

        // Another account with the role, with its passphrase.
        final MasterKeyRotationRequest byPassphrase = prepareRequest(MasterKeyRotationRequest.class, second);
        byPassphrase.setCredential(own.clone());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), prepareManagementBean().masterKeyRotation(byPassphrase).getReturnCode());

        // Another account with the role is told its role, a wrong passphrase is told first.
        final MasterKeyRotationRequest wrongPassphrase = prepareRequest(MasterKeyRotationRequest.class, second);
        wrongPassphrase.setCredential(bytes("a wrong passphrase of the second administrator"));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), prepareManagementBean().masterKeyRotation(wrongPassphrase).getReturnCode());

        // A Session of the other administrator, and one of the Stone Administrator, which is not accepted.
        final MasterKeyRotationRequest bySecondSession = prepareSessionRequest(MasterKeyRotationRequest.class, loginWith(second, own));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), prepareManagementBean().masterKeyRotation(bySecondSession).getReturnCode());
        final MasterKeyRotationRequest byOwnSession = prepareSessionRequest(MasterKeyRotationRequest.class, login(Constants.ADMIN_ACCOUNT));
        final MasterKeyRotationResponse refused = prepareManagementBean().masterKeyRotation(byOwnSession);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode());
        assertTrue(refused.getReturnMessage().contains("passphrase"), refused.getReturnMessage());
        entityManager.clear();
        assertNull(dao.findNextMasterKey());

        // The Stone Administrator, with the passphrase, may.
        assertTrue(prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
    }

    private byte[] loginWith(final String name, final byte[] passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
        request.setCredential(passphrase.clone());
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), name + ": " + response.getReturnMessage());
        return response.getSession();
    }

    @Test
    void testOnlyOneReplacementRunsAtATime() {
        start();

        final MasterKeyRotationResponse second = prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), second.getReturnCode());
        assertTrue(second.getReturnMessage().contains("already under way"));
        entityManager.clear();
        assertEquals(1L, dao.findAllMasterKeys().stream().filter(row -> row.getState() == MasterKeyState.NEXT).count());
    }

    @Test
    void testAReplacementIsRefusedWhileTheLastOneIsNotComplete() {
        start();
        // The new one took over, and the old one is not let go of yet.
        final Told told = new Told();
        final AtomicInteger pauses = new AtomicInteger();
        final MasterKeyRotationJob waiting = new MasterKeyRotationJob(new Here(), told, batches -> { }, 1, millis -> {
            if (pauses.incrementAndGet() == 2) {
                throw new IllegalStateException("stops in the wait after the take-over");
            }
        });
        assertThrows(IllegalStateException.class, waiting::run);
        assertEquals(List.of(2), told.flipped);
        entityManager.clear();

        MasterKey.getInstance().setNextSecret(bytes(passphraseOf("A third MasterKey")));
        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains("not complete"));
        // The job goes on and finishes, and then a third replacement is possible.
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        entityManager.clear();
        final MasterKeyRotationResponse third = prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(third.isOk(), third.getReturnMessage());
        assertEquals(3, third.getNextVersion());
    }

    @Test
    void testAStoneWithoutTheNextKeyCanNotRunTheJob() {
        start();
        onlyTheCurrentKey();

        assertEquals(MasterKeyRotationJob.Result.NO_KEY, runToTheEnd(new Told()));
    }

    /**
     * A database writer marks the version which replaces the current one as retired while the job seals with it: the job
     * doesn't take over and says so (it used to end as done, without a word), the stone keeps the key, so what is sealed
     * with it still opens, and when the row is the next one again the job goes on to the end.
     */
    @Test
    void testTheNextVersionRetiredInTheDatabaseWhileTheJobSealsIsNoTakeOver() {
        populate();
        start();
        final Told told = new Told();
        final MasterKeyRotationJob running = job(told, batches -> {
            if (batches == 2) {
                entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'RETIRED' WHERE version = 2").executeUpdate();
            }
        });

        try (LogCapture log = LogCapture.of(MasterKeyRotationJob.class)) {
            assertEquals(MasterKeyRotationJob.Result.LOST, running.run());
            assertEquals(1, log.errors().size(), log.errors().toString());
        }
        assertTrue(told.flipped.isEmpty());
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        entityManager.clear();
        assertEquals(1, dao.findCurrentMasterKey().getVersion());

        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 2").executeUpdate();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        assertEquals(List.of(2), told.flipped);
        assertEquals(2, MasterKey.getInstance().getVersion());
    }

    /**
     * The same, seen by a stone which looks at the database: a newer version it has loaded, and writes with, which the table
     * calls retired or which is missing from it, is kept, and the change is an error in the log and counted as a row which
     * failed its seal. Fails without the change, as the stone let go of the key, and every row sealed with it failed.
     */
    @Test
    void testAStoneKeepsTheNewerVersionItUsesWhateverTheTableSays() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        populate();
        start();
        MasterKey.setNewerDelayMillis(0);
        assertFalse(manager.refreshVersions());
        final String sealed = crypto.sealWithMasterKey("eds/test|kept", bytes("sealed with the newer version"));
        assertEquals(2, MasterKey.versionOf(sealed));
        final long failures = RowSealAlarm.failures();

        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'RETIRED' WHERE version = 2").executeUpdate();
        entityManager.clear();
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertFalse(manager.refreshVersions());
            assertEquals(1, log.errors().size(), log.errors().toString());
            assertTrue(log.errors().getFirst().contains("retired"), log.errors().getFirst());
        }
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(2, MasterKey.getInstance().getWriteVersion());
        assertArrayEquals(bytes("sealed with the newer version"), crypto.openWithMasterKey("eds/test|kept", sealed));
        assertEquals(failures + 1, RowSealAlarm.failures());

        entityManager.createNativeQuery("DELETE FROM eds_masterkey WHERE version = 2").executeUpdate();
        entityManager.clear();
        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            manager.refreshVersions();
            assertTrue(log.errors().getFirst().contains("missing"), log.errors().toString());
        }
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
    }

    /**
     * The source of the next MasterKey may be no MasterKey this EDS used: not the current one, and not one which a
     * replacement retired (a source which leaked), also after a restart, as the rows of the retired versions are kept.
     * Fails without the change, as the old source was taken and a replacement went back to it.
     */
    @Test
    void testTheNextSourceMayNotBeAMasterKeyWhichWasReplaced() throws java.io.IOException {
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        entityManager.clear();
        assertEquals(MasterKeyState.RETIRED, dao.findAllMasterKeys().getLast().getState());
        try {
            writeSource("eds.masterkey.url", NEW_MASTERKEY_SECRET);
            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, TEST_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();
            try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
                assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
                assertTrue(log.errors().stream().anyMatch(error -> error.contains("version 1") && error.contains("RETIRED")), log.errors().toString());
            }
            assertEquals(2, MasterKey.getInstance().getVersion());
            assertFalse(MasterKey.getInstance().hasNextSecret(), "a retired MasterKey is no next one");
            final MasterKeyRotationResponse refused = prepareManagementBean().masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT));
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode());
            assertTrue(refused.getReturnMessage().contains("used before"), refused.getReturnMessage());

            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, passphraseOf("A third MasterKey"));
            MasterKey.getInstance().lock();
            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertTrue(MasterKey.getInstance().hasNextSecret());
        } finally {
            System.clearProperty("eds.masterkey.url");
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }

    @Test
    void testNothingIsToBeDoneWithoutAReplacement() {
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    // =========================================================================
    // The other stones
    // =========================================================================

    @Test
    void testAStoneWhichIsToldLoadsTheNewKeySwitchesAndLetsGo() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        populate();
        start();
        final Told told = new Told();
        // This stone is the other: it has the next source, and only the current MasterKey loaded.
        onlyTheCurrentKey();
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
        assertTrue(manager.replacementUnderWay());

        assertFalse(manager.refreshVersions());
        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
        assertEquals(1, MasterKey.getInstance().getVersion());

        // The job runs on another stone: the database says the new one is current, and the other is retired.
        MasterKey.getInstance().addVersion(materialOf(2), 2, MasterKey.getInstance().getKcv());
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(told));
        MasterKey.getInstance().install(deriveTestKey(bytes(TEST_MASTERKEY_SECRET)), 1);
        MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
        MasterKey.getInstance().setKnownVersions(List.of(1, 2));
        entityManager.clear();

        assertTrue(manager.refreshVersions());
        assertEquals(2, MasterKey.getInstance().getVersion());
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        assertFalse(manager.replacementUnderWay());
    }

    /**
     * A stone whose next MasterKey is another one than the replacement was started with says so when it looks at the
     * database, and what comes of it: it can't open what is sealed with the new version, but is not locked by it, as a
     * stone without a next MasterKey is; that is left to the take-over. Fails without the change, as the look says nothing.
     */
    @Test
    void testAStoneWithAnotherNextKeyThanTheReplacementSaysSo() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        start();
        MasterKey.setNewerDelayMillis(0);
        assertFalse(manager.refreshVersions());
        final String sealed = crypto.sealWithMasterKey(OF_THE_NEW, bytes("sealed with the newer version"));
        assertEquals(2, MasterKey.versionOf(sealed));
        onlyTheCurrentKey();
        MasterKey.getInstance().setNextSecret(bytes(passphraseOf("A third MasterKey")));

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertFalse(manager.refreshVersions());
            assertEquals(1, log.warnings().size(), String.valueOf(log.warnings()));
            assertTrue(log.warnings().getFirst().startsWith("The next MasterKey of this stone is not the key of the MasterKey version 2 (NEXT)"),
                    log.warnings().getFirst());
        }

        assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
        assertThrows(CryptoException.class, () -> crypto.openWithMasterKey(OF_THE_NEW, sealed));
        assertTrue(MasterKey.getInstance().isUnlocked());

        entityManager.createNativeQuery("UPDATE eds_masterkey SET state = 'ACTIVE' WHERE version = 2").executeUpdate();
        entityManager.clear();
        assertFalse(manager.refreshVersions());
        assertFalse(MasterKey.getInstance().isUnlocked(), "the take-over locks it");
    }

    private static final String OF_THE_NEW = "eds/test|of the new version";

    /**
     * The start of such a stone says it once: neither that it has no source, nor that the next source is loaded and the
     * replacement under way here. Fails without the change, as the start says all three.
     */
    @Test
    void testAStartWithAnotherNextSourceThanTheReplacementSaysOnlyThat() throws java.io.IOException {
        start();
        entityManager.flush();
        try {
            writeSource(MasterKeyManager.MASTERKEY_URL_PROPERTY, TEST_MASTERKEY_SECRET);
            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, passphraseOf("A third MasterKey"));
            MasterKey.getInstance().lock();
            entityManager.clear();

            try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
                assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
                assertAll(() -> assertEquals(1, log.warnings().size(), String.valueOf(log.warnings())),
                        () -> assertTrue(log.warnings().getFirst().startsWith("The next MasterKey of this stone is not the key of the MasterKey version 2 (NEXT)"),
                                log.warnings().getFirst()),
                        () -> assertTrue(log.infos().stream().noneMatch(line -> line.contains("source of the next MasterKey")), String.valueOf(log.infos())));
            }

            assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
        } finally {
            System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }

    /**
     * With no next key, which the job tells, and with the one of the replacement, the look at the database warns of
     * nothing. A guard: it holds without the change too, and fails if the warning comes where it does not belong.
     */
    @Test
    void testAStoneWithoutANextKeyOrWithTheOneOfTheReplacementWarnsOfNoOther() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        start();
        onlyTheCurrentKey();
        MasterKey.getInstance().setNextSecret(null);

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            assertFalse(manager.refreshVersions());
            assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
            MasterKey.getInstance().setNextSecret(bytes(NEW_MASTERKEY_SECRET));
            assertFalse(manager.refreshVersions());
            assertEquals(List.of(), log.warnings());
        }

        assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
    }

    @Test
    void testAStoneWithoutTheNewSourceIsLockedWhenTheNewMasterKeyIsCurrent() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        MasterKey.getInstance().install(deriveTestKey(bytes(TEST_MASTERKEY_SECRET)), 1);
        MasterKey.getInstance().setNextSecret(null);
        entityManager.clear();

        assertFalse(manager.refreshVersions());

        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testAStoneWhichMeetsAValueOfTheKeyItLacksIsLocked() {
        populate();
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        // Started with the old source alone, in a database which has moved on: the first row it reads says so.
        MasterKey.getInstance().install(deriveTestKey(bytes(TEST_MASTERKEY_SECRET)), 1);
        MasterKey.getInstance().setKnownVersions(List.of(1, 2));
        MasterKey.getInstance().setNextSecret(null);
        entityManager.clear();

        final TypedQuery<MemberEntity> query = entityManager.createQuery("select m from MemberEntity m where m.nameLower = :n", MemberEntity.class)
                .setParameter("n", MEMBER_1);
        final CryptoException refused = assertThrows(CryptoException.class, query::getSingleResult);

        assertTrue(refused.getMessage().contains("version 2"));
        assertTrue(refused.getMessage().contains("locked"));
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    // =========================================================================
    // The sources at the start
    // =========================================================================

    private void writeSource(final String property, final String secret) throws java.io.IOException {
        final java.nio.file.Path file = java.nio.file.Files.createTempFile(sources, "masterkey-", ".txt");
        java.nio.file.Files.write(file, bytes(secret));
        System.setProperty(property, file.toUri().toString());
    }

    @Test
    void testTheNextSourceMustBeStrongAndNotTheCurrentOne() throws java.io.IOException {
        try {
            writeSource("eds.masterkey.url", TEST_MASTERKEY_SECRET);

            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, TEST_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();
            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertFalse(MasterKey.getInstance().hasNextSecret(), "the next source is the current MasterKey");

            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, "password");
            MasterKey.getInstance().lock();
            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertFalse(MasterKey.getInstance().hasNextSecret(), "the next source is weak");

            System.setProperty(MasterKeyManager.NEXT_URL_PROPERTY, "file:///nowhere/at/all");
            MasterKey.getInstance().lock();
            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup(), "a next source which can't be read doesn't lock the stone");
            assertFalse(MasterKey.getInstance().hasNextSecret());

            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, NEW_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();
            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertTrue(MasterKey.getInstance().hasNextSecret());
        } finally {
            System.clearProperty("eds.masterkey.url");
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }

    @Test
    void testTheJobWaitsForTheOtherStonesBeforeItSealsWithTheNewVersion() {
        start();
        final List<Integer> batchesAtPause = new ArrayList<>();
        final int[] batches = new int[1];
        final MasterKeyRotationJob job = new MasterKeyRotationJob(new Here(), new Told(), count -> batches[0] = count, 5, millis -> batchesAtPause.add(batches[0]));

        assertEquals(MasterKeyRotationJob.Result.DONE, job.run());

        // The first wait comes before the first batch, the second after the take-over.
        assertEquals(2, batchesAtPause.size());
        assertEquals(0, batchesAtPause.getFirst());
        assertTrue(batchesAtPause.getLast() > 0);
    }

    @Test
    void testAStoneWithTheNextSourceIsNotLockedByAValueOfTheVersionItHasNotLoadedYet() {
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        entityManager.clear();
        final String sealed = (String) entityManager.createNativeQuery("SELECT circle_key FROM eds_trustees WHERE id = 1").getSingleResult();
        // This stone only has the old key loaded; it has the next source, and the database has the version: it will load it.
        final MasterKey masterKey = MasterKey.getInstance();
        masterKey.install(deriveTestKey(bytes(TEST_MASTERKEY_SECRET)), 1);
        masterKey.setKnownVersions(List.of(1, 2));
        masterKey.setNextSecret(bytes(NEW_MASTERKEY_SECRET));

        assertThrows(CryptoException.class, () -> crypto.openWithMasterKey("eds/trustee-outer|x", sealed));
        assertTrue(masterKey.isUnlocked(), "a stone which has the source of the next MasterKey is not locked");

        // A stone without that source is locked, as before.
        masterKey.setNextSecret(null);
        assertThrows(CryptoException.class, () -> crypto.openWithMasterKey("eds/trustee-outer|x", sealed));
        assertFalse(masterKey.isUnlocked());
    }

    @Test
    void testTheFirstStartOnAnEmptyDatabaseKeepsTheNextSourceToo() throws java.io.IOException {
        try {
            // An empty database: a first MasterKey is set up on one without accounts and Circles only.
            entityManager.createNativeQuery("DELETE FROM eds_members").executeUpdate();
            deleteCircles(entityManager);
            entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
            entityManager.clear();
            writeSource("eds.masterkey.url", TEST_MASTERKEY_SECRET);
            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, NEW_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();

            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());

            assertEquals(1, MasterKey.getInstance().getVersion());
            assertTrue(MasterKey.getInstance().hasNextSecret(), "a replacement can be started on the stone which set the database up");
        } finally {
            System.clearProperty("eds.masterkey.url");
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }

    @Test
    void testAStartWithBothSourcesWhileTheReplacementIsUnderWayLoadsBoth() throws java.io.IOException {
        start();
        try {
            writeSource("eds.masterkey.url", TEST_MASTERKEY_SECRET);
            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, NEW_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();
            entityManager.clear();

            try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
                assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
                // Not "can be started": one runs.
                assertTrue(log.infos().stream().anyMatch(line -> line.contains("the replacement of the MasterKey by version 2 is under way")), String.valueOf(log.infos()));
            }

            assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
            assertEquals(1, MasterKey.getInstance().getVersion());
            assertTrue(MasterKey.getInstance().hasNextSecret(), "the next source is the version which the replacement under way makes");

            // Without the next source, only the current one: the replacement can't be run here.
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
            MasterKey.getInstance().lock();
            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
        } finally {
            System.clearProperty("eds.masterkey.url");
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }

    @Test
    void testAStartAfterTheReplacementWithTheNewSourceAloneOrWithBoth() throws java.io.IOException {
        start();
        assertEquals(MasterKeyRotationJob.Result.DONE, runToTheEnd(new Told()));
        entityManager.clear();
        try {
            // The new source alone.
            writeSource("eds.masterkey.url", NEW_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();
            assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertEquals(2, MasterKey.getInstance().getVersion());
            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());

            // The old as the source and the new as the next: the new is the current MasterKey, and is used.
            writeSource("eds.masterkey.url", TEST_MASTERKEY_SECRET);
            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, NEW_MASTERKEY_SECRET);
            MasterKey.getInstance().lock();
            try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
                assertTrue(new MasterKeyManager(settings, entityManager).loadAtStartup());
                assertTrue(log.warnings().stream().anyMatch(line -> line.contains("the replacement is done")), String.valueOf(log.warnings()));
            }
            assertEquals(2, MasterKey.getInstance().getVersion());

            // The old source alone does not open the database any more.
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
            MasterKey.getInstance().lock();
            assertFalse(new MasterKeyManager(settings, entityManager).loadAtStartup());
            assertFalse(MasterKey.getInstance().isUnlocked());
        } finally {
            System.clearProperty("eds.masterkey.url");
            System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
        }
    }
}
