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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Table;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>Who waits for a row which a request holds without writing it, and who
 * passes, on PostgreSQL. A request which relies on a Member or a Trustee holds
 * it {@code FOR SHARE}, and everybody waits who changes the row. Whoever refers to a row with a
 * foreign key holds it {@code FOR KEY SHARE}, which only a delete, {@code FOR UPDATE}
 * and a change of a column of a unique constraint wait for; PostgreSQL takes a
 * column which is written with its own value for changed when the stored value
 * is compressed or moved out of the row. They run only with a PostgreSQL test
 * database ({@link StoreTestDatabases}), as in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class HeldRowsPostgresTest extends AbstractCommittedRequestsTest {

    @BeforeAll
    static void openDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_held_rows");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-held-rows"));
        // The rotations offered are kept by the ID of the Circle in the JVM, which other classes may share.
        inTransaction(em -> em.createNativeQuery(LockSql.RESTART_CIRCLE_IDS_HELD_ROWS.text(LockSql.Dialect.POSTGRESQL)).executeUpdate());
    }

    /** What PostgreSQL tells of the name of a row in lower case, which is in a unique constraint. */
    private static boolean storedAs(final String condition, final String table, final long id) {
        return inTransaction(em -> (Boolean) em.createNativeQuery("SELECT " + condition + " FROM " + table + " WHERE id = ?")
                .setParameter(1, id).getSingleResult());
    }

    /** Different ideographs, which can't be compressed. */
    private static String ideographs(final int from, final int count) {
        return IntStream.range(0, count).mapToObj(i -> String.valueOf((char) (0x4E00 + ((from + i) * 7) % 20000))).collect(Collectors.joining());
    }

    /** Letters which can't be compressed, the same ones each time. */
    private static String randomLetters(final int count) {
        final Random random = new Random(count);

        return random.ints(count, 'a', 'z' + 1).mapToObj(Character::toString).collect(Collectors.joining());
    }

    private static long memberNamed(final String name) {
        return inTransaction(em -> new CommonDao(em).findMemberByName(name).getId());
    }

    /** A copy into the folder has added its row and is not committed, so it holds the folder. */
    private void assertTheSweepPassesAnOpenCopyInto(final String folderId) throws Exception {
        final long id = idOf(MetadataEntity.class, folderId);
        final String dataId = ok(send(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "copied into " + folderId, 10))).getDataId();
        final String seal = beside(em -> ok(send(em, data(Action.COPY, dataId, request -> {
            request.setTargetCircleId(CIRCLE_1_ID);
            request.setTargetFolderId(folderId);
        }))), false, () -> sealAnew(Table.METADATA, MetadataEntity.class, id));
        assertEquals(1, RowSeal.versionOf(seal));
    }

    @Test
    void testTheSweepPassesACopyIntoAFolderWhoseNameIsStoredCompressed() throws Exception {
        final String folderId = newFolder("\u9999".repeat(200) + ideographs(0, 312));
        assertTrue(storedAs("pg_column_compression(name_lower) IS NOT NULL", "eds_metadata", idOf(MetadataEntity.class, folderId)));

        assertTheSweepPassesAnOpenCopyInto(folderId);
    }

    @Test
    void testTheSweepPassesACopyIntoAFolderWhoseNameIsStoredOutOfTheRow() throws Exception {
        final String folderId = newFolder(ideographs(1000, 511) + "\u023A");
        assertTrue(storedAs("pg_column_compression(name_lower) IS NULL AND pg_column_size(name_lower) = octet_length(name_lower)", "eds_metadata",
                idOf(MetadataEntity.class, folderId)));

        assertTheSweepPassesAnOpenCopyInto(folderId);
    }

    @Test
    void testTheSweepPassesALoginOfAMemberWhoseNameIsStoredCompressed() throws Exception {
        final String name = "a".repeat(75);
        newMember(name);
        ok(send(member(name, Action.UPDATE, request -> request.setVault(randomLetters(1950)))));
        final long id = memberNamed(name);
        assertTrue(storedAs("pg_column_compression(name_lower) IS NOT NULL", "eds_members", id));

        assertEquals(1, RowSeal.versionOf(beside(em -> ok(send(em, member(name, Action.LOGIN, request -> { }))), false,
                () -> sealAnew(Table.MEMBERS, MemberEntity.class, id))));
    }

    /** An insert which refers to the Member, here the Session of a login, holds its row until it is committed. */
    @Test
    void testTheSweepPassesAnOpenInsertWhichRefersToTheMember() throws Exception {
        final String name = "logs in at the job";
        newMember(name);
        final long id = memberNamed(name);

        assertEquals(1, RowSeal.versionOf(beside(em -> ok(send(em, member(name, Action.LOGIN, request -> { }))), false,
                () -> sealAnew(Table.MEMBERS, MemberEntity.class, id))));
    }

    /**
     * What is done to a Member and its Trustee row while a request holds one of the two, and whether it waits: whatever
     * changes the held row does, and nothing else.
     */
    private enum Act {
        LEVEL(true, false), SECRET(true, false), SECRETS(true, false), REMOVAL(true, false), LEAVING(true, false),
        DELETE_OF_THE_CIRCLE(true, false), START_OF_A_ROTATION(true, false), END_OF_A_ROTATION(true, false),
        ROLE(false, true), NEW_KEYS(true, true), NEW_PASSPHRASE(false, true), LOGIN(false, false),
        DELETION(true, true), DELETION_BY_THE_MEMBER(true, true),
        SQL_LEVEL(true, false), SQL_CIRCLE_SECRET(true, false), SQL_ROLE(false, true), SQL_KEYS(false, true), SQL_COUNT_OF_LOGINS(false, true);

        private final boolean waitsForTheTrustee;
        private final boolean waitsForTheMember;

        Act(final boolean waitsForTheTrustee, final boolean waitsForTheMember) {
            this.waitsForTheTrustee = waitsForTheTrustee;
            this.waitsForTheMember = waitsForTheMember;
        }
    }

    @ParameterizedTest
    @EnumSource(Act.class)
    void testWhoWaitsForAHeldTrustee(final Act act) throws Exception {
        final Scene scene = newScene("trustee " + act.ordinal());

        assertAct(act, scene, act.waitsForTheTrustee, em -> assertTrue(new CommonDao(em).holdTrusteeIfThere(em.find(TrusteeEntity.class, scene.trustee()))));
    }

    @ParameterizedTest
    @EnumSource(Act.class)
    void testWhoWaitsForAHeldMember(final Act act) throws Exception {
        final Scene scene = newScene("member " + act.ordinal());

        assertAct(act, scene, act.waitsForTheMember, em -> assertTrue(new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, scene.member()))));
    }

    /** The act waits for the end of the hold, or ends while it stands; and it does what it was to do in both cases. */
    private void assertAct(final Act act, final Scene scene, final boolean waits, final Consumer<EntityManager> hold) throws Exception {
        assertEquals("ok", beside(hold, waits, work(act, scene)));
    }

    /** The act, prepared; it gives "ok", or why it was refused. */
    private Callable<String> work(final Act act, final Scene scene) {
        final String circleId = scene.circleId();
        final String memberId = scene.memberId();
        return switch (act) {
            case LEVEL -> answer(em -> send(em, trustee(MEMBER_1, Action.ALTER, circleId, memberId, TrustLevel.READ)));
            case SECRET -> {
                final ProcessTrusteeRequest request = trustee(MEMBER_1, Action.ALTER, circleId, memberId, null);
                request.setSecret("a secret");
                yield answer(em -> send(em, request));
            }
            case SECRETS -> {
                final ProcessTrusteeRequest request = trustee(MEMBER_1, Action.SECRETS, circleId, null, null);
                final TrusteeSecret secret = new TrusteeSecret();
                secret.setMemberId(memberId);
                secret.setSecret("one of the secrets");
                request.setSecrets(List.of(secret));
                yield answer(em -> send(em, request));
            }
            case REMOVAL -> answer(em -> send(em, trustee(MEMBER_1, Action.REMOVE, circleId, memberId, null)));
            case LEAVING -> answer(em -> send(em, trustee(scene.name(), Action.REMOVE, circleId, memberId, null)));
            case DELETE_OF_THE_CIRCLE -> answer(em -> send(em, circle(Action.DELETE, circleId, null)));
            case START_OF_A_ROTATION -> {
                final CircleRotations.Handoff handoff = offeredRotation(scene);
                yield () -> (begin(handoff) != null) ? "ok" : "no rotation";
            }
            case END_OF_A_ROTATION -> {
                final RotationManager.Rotation rotation = begin(offeredRotation(scene));
                leaveOnTheRetiringSecret(scene);
                yield () -> (inTransaction(em -> new RotationManager(settings, em, null).end(rotation)) == RotationManager.Outcome.DONE) ? "ok" : "not ended";
            }
            case ROLE -> ofMember(Constants.ADMIN_ACCOUNT, Action.ALTER, request -> {
                request.setMemberId(memberId);
                request.setMemberRole(MemberRole.ADMIN);
            });
            case NEW_KEYS -> ofMember(scene.name(), Action.REKEY, request -> { });
            case NEW_PASSPHRASE -> ofMember(scene.name(), Action.UPDATE, request -> request.setNewCredential(credentialOf("another")));
            case LOGIN -> ofMember(scene.name(), Action.LOGIN, request -> { });
            case DELETION -> ofMember(Constants.ADMIN_ACCOUNT, Action.DELETE, request -> request.setMemberId(memberId));
            case DELETION_BY_THE_MEMBER -> ofMember(scene.name(), Action.DELETE, request -> { });
            case SQL_LEVEL -> bare("UPDATE eds_trustees SET trust_level = 'READ' WHERE id = ?", scene.trustee());
            case SQL_CIRCLE_SECRET -> bare("UPDATE eds_trustees SET key_id = (SELECT MIN(id) FROM eds_keys) WHERE id = ?", scene.trustee());
            case SQL_ROLE -> bare("UPDATE eds_members SET member_role = 'ADMIN' WHERE id = ?", scene.member());
            case SQL_KEYS -> bare("UPDATE eds_members SET public_key = 'other keys' WHERE id = ?", scene.member());
            case SQL_COUNT_OF_LOGINS -> bare("UPDATE eds_members SET failed_logins = 1 WHERE id = ?", scene.member());
        };
    }

    private Callable<String> ofMember(final String account, final Action action, final Consumer<ProcessMemberRequest> more) {
        final ProcessMemberRequest request = member(account, action, more);

        return answer(em -> send(em, request));
    }

    private static Callable<String> answer(final Function<EntityManager, EDSResponse> request) {
        return () -> {
            final EDSResponse response = inTransaction(request);

            return response.isOk() ? "ok" : response.getReturnMessage();
        };
    }

    /** One statement on the row, which is taken back, as it leaves a seal which fails. */
    private static Callable<String> bare(final String statement, final long id) {
        return () -> {
            try (Connection connection = database().dataSource().getConnection(); PreparedStatement update = connection.prepareStatement(statement)) {
                connection.setAutoCommit(false);
                update.setLong(1, id);
                final int rows = update.executeUpdate();
                connection.rollback();

                return (rows == 1) ? "ok" : rows + " rows";
            }
        };
    }

    /** The rotation of the Circle Secret which a request of a Trustee offers. */
    private CircleRotations.Handoff offeredRotation(final Scene scene) {
        inTransaction(em -> {
            askable(em, scene.circleId());
            return ok(send(em, circle(Action.ROTATE, scene.circleId(), null)));
        });
        final CircleRotations.Handoff handoff = CircleRotations.pending(scene.circle());
        assertNotNull(handoff);

        return handoff;
    }

    private RotationManager.Rotation begin(final CircleRotations.Handoff handoff) {
        try {
            return inTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
        } finally {
            CircleRotations.finished(handoff);
        }
    }

    /** The Trustee has the retiring secret only, as one who was given it while the rotation started: the end gives it the new one. */
    private static void leaveOnTheRetiringSecret(final Scene scene) {
        inTransaction(em -> {
            final TrusteeEntity trustee = em.find(TrusteeEntity.class, scene.trustee());
            trustee.setKey(trustee.getPreviousKey());
            trustee.setCircleKey(trustee.getPreviousCircleKey());
            trustee.setPreviousKey(null);
            trustee.setPreviousCircleKey(null);
            return null;
        });
    }
}
