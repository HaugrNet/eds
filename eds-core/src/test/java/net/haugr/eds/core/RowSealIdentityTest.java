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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.Test;

/**
 * <p>Someone who writes the database without the MasterKey keeps every seal
 * as it is, and moves the rows instead: he exchanges the contents of two rows,
 * or their internal IDs, by which the other rows name them; he gives a second
 * administrator the lowest ID, or the mark of the Stone Administrator; he
 * exchanges the content rows of two entries. The seal of every row covers its
 * own ID, the Stone Administrator is a sealed mark of its row, and an entry's
 * seal covers its content row, so each of these fails.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RowSealIdentityTest extends DatabaseSetup {

    private static final int INTEGRITY = ReturnCode.INTEGRITY_ERROR.getCode();
    private static final int WRONG_PASSPHRASE = ReturnCode.AUTHENTICATION_WARNING.getCode();
    private static final String SECOND_ADMIN = "second admin";
    private static final String MEMBER_COLUMNS = "external_id, name, name_lower, name_skeleton, salt, public_key, private_key, member_role, display_name, row_mac";
    private static final String SET_MEMBER = "UPDATE eds_members SET external_id = ?, name = ?, name_lower = ?, name_skeleton = ?, salt = ?, public_key = ?, private_key = ?, "
            + "member_role = ?, display_name = ?, row_mac = ? WHERE id = ?";
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "change": ["author"], "remove": ["author", "administrators"], "close": ["administrators"], "size": 100}
            }}""";

    private KeyEntity unreferencedKeyRow(final long circle) {
        final KeyEntity key = new KeyEntity();
        key.setCircle(find(CircleEntity.class, circle));
        key.setAlgorithm(settings.getSymmetricAlgorithm());
        key.setStatus(Status.ACTIVE);
        persistAndDetach(key);
        return key;
    }

    /**
     * Criterion 4 (R9-CRYPTO-1): a key row moved to another Circle, a seal copied from one key row to another, and
     * two key rows which exchanged their IDs fail their seal. The key rows which a Trustee or a content row names
     * can't be moved or deleted with SQL (the foreign keys have no cascade), so these are rows of their own which
     * nothing references.
     */
    @Test
    void testKeyRowsCannotBeMovedOrExchanged() {
        final long first = unreferencedKeyRow(1).getId();
        final long second = unreferencedKeyRow(1).getId();
        assertEquals(first, find(KeyEntity.class, first).getId(), "Honest rows load.");
        entityManager.clear();

        // Moved to another Circle, which the seal names.
        assertEquals(1, sql("UPDATE eds_keys SET circle_id = 3 WHERE id = ?", first));
        assertThrows(RecordIntegrityException.class, () -> find(KeyEntity.class, first));
        entityManager.clear();
        assertEquals(1, sql("UPDATE eds_keys SET circle_id = 1 WHERE id = ?", first));
        assertEquals(first, find(KeyEntity.class, first).getId(), "Put back, it is the row which was sealed.");
        entityManager.clear();

        // The seal of one row, copied to the other: the rows have the same Circle, algorithm and status, but not
        // the ID.
        final String firstSeal = Seals.seal(entityManager, KeyEntity.TABLE, first);
        final String secondSeal = Seals.seal(entityManager, KeyEntity.TABLE, second);
        assertEquals(1, sql("UPDATE eds_keys SET row_mac = ? WHERE id = ?", secondSeal, first));
        assertThrows(RecordIntegrityException.class, () -> find(KeyEntity.class, first));
        entityManager.clear();
        assertEquals(second, find(KeyEntity.class, second).getId());
        entityManager.clear();

        // Two rows which exchanged their IDs: each keeps the seal which was made for the ID it had.
        assertEquals(1, sql("UPDATE eds_keys SET row_mac = ? WHERE id = ?", firstSeal, first));
        final long parked = second + 1_000_000;
        assertEquals(1, sql("UPDATE eds_keys SET id = ? WHERE id = ?", parked, second));
        assertEquals(1, sql("UPDATE eds_keys SET id = ? WHERE id = ?", second, first));
        assertEquals(1, sql("UPDATE eds_keys SET id = ? WHERE id = ?", first, parked));
        assertThrows(RecordIntegrityException.class, () -> find(KeyEntity.class, first));
        assertThrows(RecordIntegrityException.class, () -> find(KeyEntity.class, second));
    }

    private long memberId(final String name) {
        return ((Number) entityManager.createNativeQuery("SELECT id FROM eds_members WHERE name_lower = ?").setParameter(1, name).getSingleResult()).longValue();
    }

    private int sql(final String statement, final Object... parameters) {
        final Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        final int changed = query.executeUpdate();
        entityManager.clear();
        return changed;
    }

    private Object[] memberRow(final long id) {
        return (Object[]) entityManager.createNativeQuery("SELECT " + MEMBER_COLUMNS + " FROM eds_members WHERE id = ?").setParameter(1, id).getSingleResult();
    }

    private void writeMemberRow(final long id, final Object[] row) {
        final Object[] parameters = new Object[row.length + 1];
        System.arraycopy(row, 0, parameters, 0, row.length);
        parameters[row.length] = id;
        assertEquals(1, sql(SET_MEMBER, parameters));
    }

    private void assertIntegrity(final EDSResponse response) {
        assertEquals(INTEGRITY, response.getReturnCode(), response.getReturnMessage());
        assertEquals(RecordIntegrityException.MESSAGE, response.getReturnMessage());
        entityManager.clear();
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private EDSResponse login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final EDSResponse response = prepareManagementBean().processMember(request);
        entityManager.clear();
        return response;
    }

    private static FetchTrusteeRequest trusteesOfCircle1(final byte[] session) {
        final FetchTrusteeRequest request = prepareSessionRequest(FetchTrusteeRequest.class, session);
        request.setCircleId(CIRCLE_1_ID);
        return request;
    }

    private void createSecondAdministrator() {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(SECOND_ADMIN);
        request.setNewCredential(credentialOf(SECOND_ADMIN));
        request.setMemberRole(MemberRole.ADMIN);
        final EDSResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        hasChosenPassphrase(SECOND_ADMIN);
        entityManager.flush();
        entityManager.clear();
    }

    private EDSResponse deleteTheStoneAdministratorAs(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.DELETE);
        request.setMemberId(ADMIN_ID);
        final EDSResponse response = prepareManagementBean().processMember(request);
        entityManager.clear();
        return response;
    }

    private long members() {
        return ((Number) entityManager.createNativeQuery("SELECT COUNT(*) FROM eds_members WHERE name_lower = ?")
                .setParameter(1, Constants.ADMIN_ACCOUNT).getSingleResult()).longValue();
    }

    // -------------------------------------------------------------------------
    // The rows of the Members: their contents and their IDs
    // -------------------------------------------------------------------------

    @Test
    void testTheContentsOfTwoMemberRowsCanNotBeExchanged() {
        // member1 is the administrator of circle1; member5 is no Trustee of it. The writer exchanges every column of
        // the two rows, each with its seal, so the Trustee rows of member1 now name the row which holds member5.
        final byte[] member2 = session(MEMBER_2);
        assertTrue(prepareManagementBean().fetchTrustees(trusteesOfCircle1(member2)).isOk());
        final long first = memberId(MEMBER_1);
        final long fifth = memberId(MEMBER_5);
        final Object[] firstRow = memberRow(first);
        final Object[] fifthRow = memberRow(fifth);
        sql("UPDATE eds_members SET external_id = 'parked', name_lower = 'parked', name_skeleton = 'parked', salt = 'parked' WHERE id = ?", first);
        writeMemberRow(fifth, firstRow);
        writeMemberRow(first, fifthRow);

        final long failures = RowSealAlarm.failures();
        // member5 can't log in through the row of member1: its seal is of the other ID.
        assertEquals(WRONG_PASSPHRASE, login(MEMBER_5).getReturnCode());
        assertEquals(WRONG_PASSPHRASE, login(MEMBER_1).getReturnCode());
        // And the Trustees of circle1 aren't given with another Member as their administrator.
        assertIntegrity(prepareManagementBean().fetchTrustees(trusteesOfCircle1(member2)));
        assertTrue(RowSealAlarm.failures() > failures);
    }

    @Test
    void testAMemberRowWhichWasGivenAnotherIdFails() {
        final long id = memberId(MEMBER_5);
        assertEquals(MEMBER_5, entityManager.find(MemberEntity.class, id).getName());
        entityManager.clear();
        // member5 has no Session; its Trustee row (circle3) goes with the old ID, so it is moved first.
        sql("DELETE FROM eds_trustees WHERE member_id = ?", id);
        assertEquals(1, sql("UPDATE eds_members SET id = ? WHERE id = ?", 1000L, id));

        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, 1000L));
        entityManager.clear();
        assertEquals(WRONG_PASSPHRASE, login(MEMBER_5).getReturnCode());
    }

    @Test
    void testTheIdsOfTwoTrusteeRowsCanNotBeExchanged() {
        final byte[] member2 = session(MEMBER_2);
        final long[] ids = entityManager.createQuery("select t.id from TrusteeEntity t where t.circle.id = 1 order by t.id", Long.class)
                .getResultList().stream().mapToLong(Long::longValue).toArray();
        assertTrue(ids.length >= 2);
        sql("UPDATE eds_trustees SET id = ? WHERE id = ?", 1000L, ids[0]);
        sql("UPDATE eds_trustees SET id = ? WHERE id = ?", ids[0], ids[1]);
        sql("UPDATE eds_trustees SET id = ? WHERE id = ?", ids[1], 1000L);

        assertIntegrity(prepareManagementBean().fetchTrustees(trusteesOfCircle1(member2)));
        final jakarta.persistence.TypedQuery<TrusteeEntity> trustees = entityManager.createQuery("select t from TrusteeEntity t where t.circle.id = 1", TrusteeEntity.class);
        assertThrows(RecordIntegrityException.class, trustees::getResultList);
    }

    @Test
    void testTheContentsOfTwoCircleRowsCanNotBeExchanged() {
        final byte[] member2 = session(MEMBER_2);
        final Object[] one = (Object[]) entityManager.createNativeQuery("SELECT external_id, row_mac FROM eds_circles WHERE id = 1").getSingleResult();
        final Object[] two = (Object[]) entityManager.createNativeQuery("SELECT external_id, row_mac FROM eds_circles WHERE id = 2").getSingleResult();
        sql("UPDATE eds_circles SET external_id = 'parked' WHERE id = 1");
        sql("UPDATE eds_circles SET external_id = ?, row_mac = ? WHERE id = 2", one[0], one[1]);
        sql("UPDATE eds_circles SET external_id = ?, row_mac = ? WHERE id = 1", two[0], two[1]);

        // The Trustee rows of circle2 now name the row which holds the identity of circle1, and the other way round.
        assertIntegrity(prepareManagementBean().fetchTrustees(trusteesOfCircle1(member2)));
    }

    // -------------------------------------------------------------------------
    // The Stone Administrator
    // -------------------------------------------------------------------------

    @Test
    void testASecondAdministratorWithTheLowestIdIsNotTheStoneAdministrator() {
        createSecondAdministrator();
        assertEquals(1, sql("UPDATE eds_members SET id = -1 WHERE name_lower = ?", SECOND_ADMIN));

        // The row fails its seal: the second administrator isn't let in, let alone delete the Stone Administrator. A login
        // with a failed row is answered as a wrong passphrase, whichever row the work of the answer is taken from.
        assertEquals(WRONG_PASSPHRASE, deleteTheStoneAdministratorAs(SECOND_ADMIN).getReturnCode());
        assertEquals(1L, members());
        assertEquals(Constants.ADMIN_ACCOUNT, dao.findStoneAdministrator().getName());
        entityManager.clear();
        assertEquals(ReturnCode.SUCCESS.getCode(), prepareManagementBean().authenticated(prepareRequest(Authentication.class, Constants.ADMIN_ACCOUNT)).getReturnCode());
    }

    @Test
    void testOnlyTheMarkedAccountIsTheStoneAdministrator() {
        // Another account with the role is an administrator, not the Stone Administrator: the claim marked one account.
        createSecondAdministrator();
        final MemberEntity second = dao.findMemberByName(SECOND_ADMIN);
        assertFalse(second.isStoneAdministrator());
        assertTrue(dao.findMemberByName(Constants.ADMIN_ACCOUNT).isStoneAdministrator());

        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, SECOND_ADMIN);
        request.setAction(Action.DELETE);
        request.setMemberId(ADMIN_ID);
        final EDSResponse response = prepareManagementBean().processMember(request);
        // Only the Stone Administrator deletes another account: refused before anything is looked up.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(AbstractManager.STONE_ADMINISTRATOR_ONLY, response.getReturnMessage());
        entityManager.clear();

        final FetchMemberResponseView members = view(prepareManagementBean().fetchMembers(prepareRequest(FetchMemberRequest.class, MEMBER_1)));
        assertEquals(1, members.first());
        assertTrue(members.firstIsTheAdmin());
    }

    @Test
    void testTheMarkOfTheStoneAdministratorCanNotBeMovedWithSql() {
        createSecondAdministrator();
        sql("UPDATE eds_members SET stone_administrator = NULL WHERE name_lower = ?", Constants.ADMIN_ACCOUNT);
        sql("UPDATE eds_members SET stone_administrator = TRUE WHERE name_lower = ?", SECOND_ADMIN);

        final long failures = RowSealAlarm.failures();
        assertEquals(WRONG_PASSPHRASE, deleteTheStoneAdministratorAs(SECOND_ADMIN).getReturnCode());
        assertEquals(1L, members());
        final MasterKeyRequest masterKey = prepareRequest(MasterKeyRequest.class, SECOND_ADMIN);
        masterKey.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        assertNotEquals(ReturnCode.SUCCESS.getCode(), prepareManagementBean().masterKey(masterKey).getReturnCode());
        entityManager.clear();
        // Who is the Stone Administrator can't be told, so the stone stops for everybody who asks.
        assertIntegrity(prepareManagementBean().fetchMembers(prepareRequest(FetchMemberRequest.class, MEMBER_1)));
        assertTrue(RowSealAlarm.failures() > failures);
    }

    @Test
    void testTheDatabaseHoldsOneStoneAdministratorAtMost() {
        createSecondAdministrator();
        final Query second = entityManager.createNativeQuery("UPDATE eds_members SET stone_administrator = TRUE WHERE name_lower = ?").setParameter(1, SECOND_ADMIN);
        assertThrows(PersistenceException.class, second::executeUpdate);
        final Query notTrue = entityManager.createNativeQuery("UPDATE eds_members SET stone_administrator = FALSE WHERE name_lower = ?").setParameter(1, SECOND_ADMIN);
        assertThrows(PersistenceException.class, notTrue::executeUpdate);
    }

    @Test
    void testAStoneWhoseStoneAdministratorWasTakenOutStops() {
        sql("DELETE FROM eds_members WHERE name_lower = ?", Constants.ADMIN_ACCOUNT);
        final long failures = RowSealAlarm.failures();

        assertIntegrity(prepareManagementBean().fetchMembers(prepareRequest(FetchMemberRequest.class, MEMBER_1)));
        assertTrue(RowSealAlarm.failures() >= failures + 1);
    }

    @Test
    void testAStoneAdministratorWhichIsNoAdministratorStopsTheStone() {
        // Only a repair with the MasterKey (the row sealed anew) can take the role; the stone doesn't go on with it.
        sql("UPDATE eds_members SET member_role = 'STANDARD' WHERE name_lower = ?", Constants.ADMIN_ACCOUNT);
        Seals.reseal(entityManager, MemberEntity.class, memberId(Constants.ADMIN_ACCOUNT));
        final long failures = RowSealAlarm.failures();

        assertIntegrity(prepareManagementBean().fetchMembers(prepareRequest(FetchMemberRequest.class, MEMBER_1)));
        assertTrue(RowSealAlarm.failures() >= failures + 1);
    }

    private record FetchMemberResponseView(long first, boolean firstIsTheAdmin) {
    }

    private static FetchMemberResponseView view(final net.haugr.eds.api.responses.FetchMemberResponse response) {
        assertTrue(response.isOk(), response.getReturnMessage());
        final long first = response.getMembers().stream().filter(net.haugr.eds.api.dtos.Member::isFirstAdministrator).count();
        final boolean admin = response.getMembers().stream().filter(net.haugr.eds.api.dtos.Member::isFirstAdministrator).allMatch(m -> ADMIN_ID.equals(m.getMemberId()));
        return new FetchMemberResponseView(first, admin);
    }

    // -------------------------------------------------------------------------
    // The entries: their content rows
    // -------------------------------------------------------------------------

    private FeatureBean board() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        return features;
    }

    private Entry add(final FeatureBean features, final String account, final String text) {
        final EntryResponse response = features.addEntry(session(account), CIRCLE_1_ID, BOARD, note(text));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getEntries().getFirst();
    }

    private static EntryRequest note(final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        return body;
    }

    private void resealMetadata(final String externalId) {
        final long id = ((Number) entityManager.createNativeQuery("SELECT id FROM eds_metadata WHERE external_id = ?").setParameter(1, externalId).getSingleResult()).longValue();
        Seals.reseal(entityManager, MetadataEntity.class, id);
    }

    @Test
    void testTheContentRowsOfTwoEntriesCanNotBeExchanged() {
        final FeatureBean features = board();
        final Entry mine = add(features, MEMBER_1, "by member1");
        final Entry theirs = add(features, MEMBER_2, "member2 says: transfer it all");
        assertTrue(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()).isOk());

        // The external IDs of the two content rows exchanged: the content, bound to the external ID, still opens.
        sql("UPDATE eds_metadata SET external_id = 'parked' WHERE external_id = ?", mine.getEntryId());
        sql("UPDATE eds_metadata SET external_id = ? WHERE external_id = ?", mine.getEntryId(), theirs.getEntryId());
        sql("UPDATE eds_metadata SET external_id = ? WHERE external_id = 'parked'", theirs.getEntryId());
        // The seal of the rows themselves is made anew, as somebody who holds the MasterKey would: the seal of the entry is what stands alone.
        resealMetadata(mine.getEntryId());
        resealMetadata(theirs.getEntryId());

        final long failures = RowSealAlarm.failures();
        assertIntegrity(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()));
        // member1 doesn't get to change what member2 wrote, nor member2 what is now under its entry.
        assertIntegrity(features.changeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, mine.getEntryId(), note("changed")));
        assertIntegrity(features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, theirs.getEntryId()));
        assertTrue(RowSealAlarm.failures() >= failures + 3);
    }

    @Test
    void testTheContentRowOfAnEntryCanNotBeMovedToAnotherCircle() {
        final FeatureBean features = board();
        final Entry note = add(features, MEMBER_2, "stays in circle1");
        sql("UPDATE eds_metadata SET circle_id = 2 WHERE external_id = ?", note.getEntryId());
        resealMetadata(note.getEntryId());

        assertIntegrity(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()));
    }

    @Test
    void testTheContentRowOfAnEntryWhichFailsItsOwnSealIsRefusedThroughTheEntry() {
        final FeatureBean features = board();
        final Entry note = add(features, MEMBER_2, "its row is moved, and not sealed again");
        // The row is read with the entry (an association): its own seal fails first, before the seal of the entry is checked.
        sql("UPDATE eds_metadata SET parent_id = id WHERE external_id = ?", note.getEntryId());

        final long failures = RowSealAlarm.failures();
        assertIntegrity(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()));
        assertTrue(RowSealAlarm.failures() >= failures + 1);
    }
}
