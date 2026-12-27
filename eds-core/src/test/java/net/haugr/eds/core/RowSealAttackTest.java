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

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.MemberDao;
import net.haugr.eds.core.model.SanityDao;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/**
 * <p>Someone who can write to the database but doesn't have the MasterKey
 * (a database user, a backup, an administrator of the server who doesn't
 * hold the key source) changes the rows which grant authority with SQL. Each
 * of these tests does it, and a request then, with what the honest row
 * allowed before: it is refused with the fixed answer of an integrity
 * failure, and counted.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RowSealAttackTest extends DatabaseSetup {

    private static final int INTEGRITY = ReturnCode.INTEGRITY_ERROR.getCode();
    private static final String SET_ROLE = "UPDATE eds_members SET member_role = 'ADMIN' WHERE name_lower = ?";
    private static final String SET_LEVEL = "UPDATE eds_trustees SET trust_level = 'ADMIN' WHERE member_id = ? AND circle_id = ?";
    private static final int CIRCLE_1 = 1;
    private static final int CIRCLE_3 = 3;
    private static final String RENAME_CIRCLE = "UPDATE eds_circles SET name = ?, name_lower = ? WHERE name_lower = ?";
    private static final String CIRCLE_1_NAME = DatabaseSetup.CIRCLE_1;
    private static final String CIRCLE_2_NAME = DatabaseSetup.CIRCLE_2;
    private static final String CIRCLE_3_NAME = DatabaseSetup.CIRCLE_3;
    private static final String GUEST = "late guest";
    private static final String PASSPHRASE = "a fresh passphrase for the guest, 2026 edition!";

    private long memberId(final String name) {
        return ((Number) entityManager.createNativeQuery("SELECT id FROM eds_members WHERE name_lower = ?").setParameter(1, name).getSingleResult()).longValue();
    }

    private void sql(final String statement, final Object... parameters) {
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, query.executeUpdate(), statement);
        entityManager.clear();
    }

    private String stored(final String statement, final Object... parameters) {
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        return (String) query.getSingleResult();
    }

    /**
     * The answer of a request which found a row which failed its seal. The context holds the entity of the load which
     * failed (a request which fails is rolled back and its context is gone in the container), so it is cleared.
     */
    private void assertIntegrity(final EDSResponse response) {
        assertEquals(INTEGRITY, response.getReturnCode(), response.getReturnMessage());
        assertEquals(RecordIntegrityException.MESSAGE, response.getReturnMessage());
        entityManager.clear();
    }

    private byte[] sessionOf(final ManagementBean bean, final String name) {
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, name);
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse response = bean.processMember(login);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private static ProcessCircleRequest rotate(final byte[] session) {
        final ProcessCircleRequest request = prepareSessionRequest(ProcessCircleRequest.class, session);
        request.setAction(Action.ROTATE);
        request.setCircleId(CIRCLE_1_ID);
        return request;
    }

    private static ProcessTrusteeRequest addTrustee(final byte[] session) {
        final ProcessTrusteeRequest request = prepareSessionRequest(ProcessTrusteeRequest.class, session);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(MEMBER_5_ID);
        request.setTrustLevel(TrustLevel.ADMIN);
        return request;
    }

    private static FetchTrusteeRequest fetchTrustees(final byte[] session) {
        final FetchTrusteeRequest request = prepareSessionRequest(FetchTrusteeRequest.class, session);
        request.setCircleId(CIRCLE_1_ID);
        return request;
    }

    private static ProcessMemberRequest invite(final String name, final TrustLevel level) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(CIRCLE_1_ID);
        request.setTrustLevel(level);
        return request;
    }

    private static ProcessMemberRequest accept(final String name, final byte[] token) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(name);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token.clone());
        request.setNewCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    // -------------------------------------------------------------------------
    // The attack: raise a trust level, a role
    // -------------------------------------------------------------------------

    /**
     * A key row which a writer put in or changed fails the list of the Circles of every
     * Member of the Circle, which reads the ACTIVE and the RETIRING rows, as it would fail for any sealed row.
     */
    @Test
    void testAKeyRowPutInOrChangedWithSqlFailsTheListOfCircles() {
        assertTrue(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)).isOk());

        sql("INSERT INTO eds_keys (circle_id, algorithm, status) VALUES (3, 'AES_GCM_256', 'RETIRING')");
        assertIntegrity(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)));

        sql("DELETE FROM eds_keys WHERE status = 'RETIRING'");
        assertTrue(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)).isOk());

        sql("UPDATE eds_keys SET status = 'RETIRING' WHERE circle_id = 2");
        assertIntegrity(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)));
    }

    @Test
    void testATrustLevelWhichWasRaisedWithSqlGivesNothing() {
        final ManagementBean bean = prepareManagementBean();
        final byte[] member3 = sessionOf(bean, MEMBER_3);
        final byte[] member1 = sessionOf(bean, MEMBER_1);
        // The honest row: a READ Trustee is no Administrator.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.processCircle(rotate(member3)).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.processTrustee(addTrustee(member3)).getReturnCode());
        assertTrue(bean.fetchTrustees(fetchTrustees(member1)).isOk());

        final long failures = RowSealAlarm.failures();
        sql(SET_LEVEL, memberId(MEMBER_3), CIRCLE_1);

        assertIntegrity(bean.processCircle(rotate(member3)));
        assertIntegrity(bean.processTrustee(addTrustee(member3)));
        assertIntegrity(bean.fetchTrustees(fetchTrustees(member3)));
        // The whole call fails for an honest Administrator who lists the Circle, too: a bad row in a listing is not left out.
        assertIntegrity(bean.fetchTrustees(fetchTrustees(member1)));
        assertEquals(failures + 4, RowSealAlarm.failures());
        // Nothing was changed by the refused requests.
        assertEquals("ADMIN", stored("SELECT trust_level FROM eds_trustees WHERE member_id = ? AND circle_id = ?", memberId(MEMBER_3), CIRCLE_1));
        assertEquals(0L, ((Number) entityManager.createNativeQuery("SELECT count(*) FROM eds_trustees WHERE member_id = ? AND circle_id = ?")
                .setParameter(1, memberId(MEMBER_5)).setParameter(2, CIRCLE_1).getSingleResult()).longValue());
    }

    @Test
    void testATrusteeWhoseRowFailsIsNotToldFromAWrongPassphraseBeforeTheLogin() {
        sql(SET_LEVEL, memberId(MEMBER_3), CIRCLE_1);

        // With the passphrase the Circle is named before the passphrase is checked, so the answer is that of a wrong one.
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_3);
        request.setAction(Action.ROTATE);
        request.setCircleId(CIRCLE_1_ID);
        final EDSResponse response = prepareManagementBean().processCircle(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, response.getReturnMessage());
    }

    @Test
    void testARoleWhichWasRaisedWithSqlIsAnsweredAsAWrongPassphrase() {
        final ManagementBean bean = prepareManagementBean();
        final SettingRequest honest = prepareRequest(SettingRequest.class, MEMBER_1);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.settings(honest).getReturnCode());

        sql(SET_ROLE, MEMBER_1);

        final SettingRequest attack = prepareRequest(SettingRequest.class, MEMBER_1);
        final SettingResponseView tampered = view(bean.settings(attack));
        final SettingRequest wrong = prepareRequest(SettingRequest.class, MEMBER_2);
        wrong.setCredential("not the passphrase of member2, but long enough".getBytes(StandardCharsets.UTF_8));
        final SettingResponseView mistaken = view(bean.settings(wrong));
        // Not told apart from a wrong passphrase: neither the code nor the text says that the account was changed.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), tampered.code());
        assertEquals(mistaken.code(), tampered.code());
        assertEquals(mistaken.message(), tampered.message());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, tampered.message());
        // No settings are given.
        assertFalse(bean.settings(prepareRequest(SettingRequest.class, MEMBER_1)).isOk());
    }

    private record SettingResponseView(int code, String message) {
    }

    private static SettingResponseView view(final EDSResponse response) {
        return new SettingResponseView(response.getReturnCode(), response.getReturnMessage());
    }

    @Test
    void testASessionOfAMemberWhoseRoleWasRaisedIsRefused() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse session = bean.processMember(login);
        assertTrue(session.isOk(), session.getReturnMessage());
        final FetchCircleRequest before = prepareSessionRequest(FetchCircleRequest.class, session.getSession());
        assertTrue(bean.fetchCircles(before).isOk());

        sql(SET_ROLE, MEMBER_1);

        // The caller holds a valid session, so it is told what is wrong.
        assertIntegrity(bean.fetchCircles(prepareSessionRequest(FetchCircleRequest.class, session.getSession())));
    }

    @Test
    void testTheKeysOfAMemberCanNotBeSubstituted() {
        final ManagementBean bean = prepareManagementBean();
        final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, MEMBER_2);
        assertTrue(bean.fetchMembers(request).isOk());

        // The public key, to which the Circle Secrets of a Member added later are wrapped.
        final String otherKey = stored("SELECT public_key FROM eds_members WHERE name_lower = ?", MEMBER_3);
        sql("UPDATE eds_members SET public_key = ? WHERE name_lower = ?", otherKey, MEMBER_1);
        final FetchMemberRequest second = prepareRequest(FetchMemberRequest.class, MEMBER_2);
        second.setMemberId(MEMBER_1_ID);
        assertIntegrity(bean.fetchMembers(second));

        // The key of a client, which others seal their messages to.
        sql("UPDATE eds_members SET external_key = 'substituted' WHERE name_lower = ?", MEMBER_4);
        final FetchMemberRequest third = prepareRequest(FetchMemberRequest.class, MEMBER_2);
        third.setMemberId(MEMBER_4_ID);
        assertIntegrity(bean.fetchMembers(third));
    }

    /**
     * What others know a Member by is sealed too: a database writer can't
     * show one Member under the account name, the display name or the
     * avatar of another, the Stone Administrator's included.
     */
    @Test
    void testTheNamesOfAMemberCanNotBeChangedWithSql() {
        sql("UPDATE eds_members SET name = ?, display_name = ? WHERE name_lower = ?", Constants.ADMIN_ACCOUNT, Constants.ADMIN_ACCOUNT, MEMBER_1);
        final long first = memberId(MEMBER_1);
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, first));

        sql("UPDATE eds_members SET display_name = ? WHERE name_lower = ?", "Administrator", MEMBER_3);
        final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, MEMBER_2);
        request.setMemberId(MEMBER_3_ID);
        assertIntegrity(prepareManagementBean().fetchMembers(request));

        sql("UPDATE eds_members SET avatar = ? WHERE name_lower = ?", "owl", MEMBER_4);
        final long fourth = memberId(MEMBER_4);
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, fourth));
    }

    /**
     * The cost of the passphrase of a Member is what a login derives: a writer of the database who raised it would
     * have every login of the Member, and every unknown name, take as long as he likes.
     */
    @Test
    void testThePassphraseCostOfAMemberCanNotBeChangedWithSql() {
        final long first = memberId(MEMBER_1);
        sql("UPDATE eds_members SET pbe_iterations = 50000 WHERE name_lower = ?", MEMBER_1);
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, first));

        // A valid algorithm of the wrong type is no passphrase algorithm.
        sql("UPDATE eds_members SET pbe_iterations = 1024, pbe_algorithm = 'AES_GCM_256' WHERE name_lower = ?", MEMBER_1);
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, first));
    }

    @Test
    void testALoginOfAMemberWhoseCostWasChangedIsAnsweredAsAWrongPassphraseAtTheVerifiedCost() {
        sql("UPDATE eds_members SET pbe_iterations = 50000 WHERE name_lower = ?", MEMBER_1);

        Crypto.takePasswordIterationsOfThisThread();
        final EDSResponse response = prepareManagementBean().authenticated(prepareRequest(Authentication.class, MEMBER_1));
        final long derived = Crypto.takePasswordIterationsOfThisThread();

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, response.getReturnMessage());
        // The work is that of the verified rows, not the cost which was written.
        assertEquals(1024, derived);
    }

    /** Resealed by someone who holds the MasterKey, a cost out of its bounds is still refused at the load. */
    @Test
    void testACostOutOfItsBoundsIsRefusedAlsoWithAValidSeal() {
        final long first = memberId(MEMBER_1);
        for (final int cost : new int[] { 30_000_000, 0, -5 }) {
            sql("UPDATE eds_members SET pbe_iterations = ? WHERE name_lower = ?", cost, MEMBER_1);
            Seals.reseal(entityManager, MemberEntity.class, first);

            assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, first), Integer.toString(cost));
            entityManager.clear();
        }
    }

    /**
     * A Member chooses the Circle to post into by its name and avatar: a writer of the database who swaps the names of
     * two Circles would have the Member post private content into the other one.
     */
    @Test
    void testTheNamesOfTwoCirclesCanNotBeSwappedWithSql() {
        assertTrue(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_2)).isOk());
        // The session is made before: a login of a Member of the Circle reads the Circle too, and fails with it.
        final byte[] session = sessionOf(prepareManagementBean(), MEMBER_2);
        entityManager.clear();

        sql(RENAME_CIRCLE, "swapping", "swapping", CIRCLE_1_NAME);
        sql(RENAME_CIRCLE, CIRCLE_1_NAME, CIRCLE_1_NAME, CIRCLE_2_NAME);
        sql(RENAME_CIRCLE, CIRCLE_2_NAME, CIRCLE_2_NAME, "swapping");
        assertIntegrity(prepareManagementBean().fetchCircles(prepareSessionRequest(FetchCircleRequest.class, session)));
        // The Member posts into the Circle shown under the other's name: refused, nothing is stored.
        final ProcessDataRequest post = prepareSessionRequest(ProcessDataRequest.class, session);
        post.setAction(Action.ADD);
        post.setCircleId(CIRCLE_2_ID);
        post.setDataName("diary.txt");
        post.setTypeName(Constants.DATA_TYPENAME);
        post.setData(generateData(16));
        assertIntegrity(prepareShareBean().processData(post));
        assertEquals(0L, ((Number) entityManager.createNativeQuery("SELECT COUNT(*) FROM eds_metadata WHERE name = 'diary.txt'").getSingleResult()).longValue());
    }

    /** The kind of a Circle and the shared value of a chamber are sealed: a database writer can't make a room of a chamber, or the reverse. */
    @Test
    void testTheKindOfACircleCanNotBeChangedWithSql() {
        sql("UPDATE eds_circles SET chamber = 1 WHERE name_lower = ?", CIRCLE_3_NAME);
        assertIntegrity(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)));
    }

    @Test
    void testTheSharedValueOfACircleCanNotBePutBackWithSql() {
        sql("UPDATE eds_circles SET external_key = ? WHERE name_lower = ?", new byte[] { 1, 2, 3 }, CIRCLE_3_NAME);
        assertIntegrity(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)));
    }

    @Test
    void testTheAvatarOfACircleCanNotBeChangedWithSql() {
        sql("UPDATE eds_circles SET avatar = ? WHERE name_lower = ?", "owl", CIRCLE_3_NAME);
        assertIntegrity(prepareManagementBean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)));
    }

    @Test
    void testTheForcedChangeOfAPassphraseCanNotBeClearedWithSql() {
        sql("UPDATE eds_members SET must_change_passphrase = TRUE WHERE name_lower = ?", MEMBER_5);
        // Honest or not, the flag is covered: the row now fails.
        final long id = memberId(MEMBER_5);
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, id));
    }

    // -------------------------------------------------------------------------
    // Forged rows, rows moved from one to another
    // -------------------------------------------------------------------------

    @Test
    void testATrusteeRowWhichWasInsertedIsRefusedWhateverItsSeal() {
        // Content in the Circle, so the folder has something to list.
        assertTrue(prepareShareBean().processData(prepareAddDataRequest(MEMBER_2, CIRCLE_3_ID, "a file", 10)).isOk());
        final long member = memberId(MEMBER_1);
        final String copied = stored("SELECT row_mac FROM eds_trustees WHERE member_id = ? AND circle_id = ?", memberId(MEMBER_2), CIRCLE_3);
        final String circleKey = stored("SELECT circle_key FROM eds_trustees WHERE member_id = ? AND circle_id = ?", memberId(MEMBER_2), CIRCLE_3);

        for (final String seal : new String[] { "", copied, "1.AAAA" }) {
            entityManager.createNativeQuery("INSERT INTO eds_trustees (member_id, circle_id, key_id, trust_level, circle_key, row_mac) VALUES (?, ?, ?, 'ADMIN', ?, ?)")
                    .setParameter(1, member).setParameter(2, CIRCLE_3).setParameter(3, CIRCLE_3).setParameter(4, circleKey).setParameter(5, seal).executeUpdate();
            entityManager.clear();

            final ManagementBean bean = prepareManagementBean();
            final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, MEMBER_3);
            request.setCircleId(CIRCLE_3_ID);
            assertIntegrity(bean.fetchTrustees(request));

            // Each of the queries which use the Trustee row only to say that the Member belongs to the Circle.
            final MemberEntity forged = entityManager.find(MemberEntity.class, member);
            final DataDao data = new DataDao(entityManager);
            assertThrows(RecordIntegrityException.class, () -> data.findRootByMemberCircle(member, CIRCLE_3_ID));
            entityManager.clear();
            assertThrows(RecordIntegrityException.class, () -> data.findMetadataByMemberAndName(member, CIRCLE_3_ID, "/", 0L, 2));
            entityManager.clear();
            final String root = rootOf(CIRCLE_3);
            assertThrows(RecordIntegrityException.class, () -> data.findMetadataByMemberAndExternalId(member, root));
            entityManager.clear();
            final MemberEntity again = entityManager.find(MemberEntity.class, forged.getId());
            final long rootId = rootIdOf(CIRCLE_3);
            assertThrows(RecordIntegrityException.class, () -> data.findMetadataByMemberAndFolder(again, rootId, 1, 10));
            entityManager.clear();
            final MemberEntity third = entityManager.find(MemberEntity.class, forged.getId());
            assertThrows(RecordIntegrityException.class, () -> data.findVisibleMetadataByMemberAndFolder(third, rootId, 1, 10));
            entityManager.clear();
            entityManager.createNativeQuery("DELETE FROM eds_trustees WHERE member_id = ? AND circle_id = ?").setParameter(1, member).setParameter(2, CIRCLE_3).executeUpdate();
            entityManager.clear();
        }
    }

    private String rootOf(final int circle) {
        return stored("SELECT external_id FROM eds_metadata WHERE circle_id = ? AND parent_id = id", circle);
    }

    private long rootIdOf(final int circle) {
        return ((Number) entityManager.createNativeQuery("SELECT id FROM eds_metadata WHERE circle_id = ? AND parent_id = id")
                .setParameter(1, circle).getSingleResult()).longValue();
    }

    @Test
    void testTheDataQueriesOfAMemberRefuseAForgedTrusteeToo() {
        final String dataId = prepareShareBean().processData(prepareAddDataRequest(MEMBER_2, CIRCLE_3_ID, "a file", 10)).getDataId();
        entityManager.createNativeQuery("UPDATE eds_data SET sanity_status = 'FAILED', sanity_checked = CURRENT_TIMESTAMP").executeUpdate();
        final long outsider = memberId(MEMBER_1);
        entityManager.createNativeQuery("INSERT INTO eds_trustees (member_id, circle_id, key_id, trust_level, circle_key) VALUES (?, ?, ?, 'ADMIN', 'x')")
                .setParameter(1, outsider).setParameter(2, CIRCLE_3).setParameter(3, CIRCLE_3).executeUpdate();
        entityManager.clear();

        final DataDao data = new DataDao(entityManager);
        final MemberEntity forged = entityManager.find(MemberEntity.class, outsider);
        final MetadataEntity object = entityManager.createQuery("select m from MetadataEntity m where m.externalId = :id", MetadataEntity.class)
                .setParameter("id", dataId).getSingleResult();
        assertThrows(RecordIntegrityException.class, () -> data.findWholeObject(forged, object, Long.MAX_VALUE));
        entityManager.clear();
        assertThrows(RecordIntegrityException.class, () -> data.findMetadataByMemberAndExternalId(outsider, dataId));
        entityManager.clear();
        // The Circles a Member is said to belong to, to others and in the sanity check.
        final MemberDao members = new MemberDao(entityManager);
        final MemberEntity again = entityManager.find(MemberEntity.class, outsider);
        assertThrows(RecordIntegrityException.class, () -> members.findCirclesForMember(again));
        entityManager.clear();
        final MemberEntity third = entityManager.find(MemberEntity.class, outsider);
        final SanityDao sanity = new SanityDao(entityManager);
        final LocalDateTime since = LocalDateTime.now().minusYears(1);
        assertThrows(RecordIntegrityException.class, () -> sanity.findFailedRecords(third, since));
        entityManager.clear();
        final MemberEntity fourth = entityManager.find(MemberEntity.class, outsider);
        final MemberEntity sharing = entityManager.find(MemberEntity.class, memberId(MEMBER_2));
        assertThrows(RecordIntegrityException.class, () -> members.findCirclesBothBelongTo(sharing, fourth));
    }

    @Test
    void testTheSealOfOneRowIsNoSealOfAnother() {
        // The seal of member2 put on member1 (the same role and values would not help: the identity is sealed too).
        final String seal = stored("SELECT row_mac FROM eds_members WHERE name_lower = ?", MEMBER_2);
        sql("UPDATE eds_members SET row_mac = ? WHERE name_lower = ?", seal, MEMBER_1);
        final long memberOne = memberId(MEMBER_1);
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, memberOne));

        // The seal of one Trustee on another.
        final String trusteeSeal = stored("SELECT row_mac FROM eds_trustees WHERE member_id = ? AND circle_id = ?", memberId(MEMBER_2), CIRCLE_1);
        sql("UPDATE eds_trustees SET row_mac = ? WHERE member_id = ? AND circle_id = ?", trusteeSeal, memberId(MEMBER_3), CIRCLE_1);
        final jakarta.persistence.TypedQuery<TrusteeEntity> trustees = entityManager.createQuery("select t from TrusteeEntity t where t.circle.id = 1", TrusteeEntity.class);
        assertThrows(RecordIntegrityException.class, trustees::getResultList);
    }

    @Test
    void testAnOldRowWithItsOldSealStillHoldsWhichIsTheKnownLimit() {
        // The seal can't tell a row from an older version of itself: a rollback of one row, with its seal, is not
        // seen (SECURITY.md, what a database writer can still do). If this changes, say so there.
        final long member = memberId(MEMBER_2);
        final String level = stored("SELECT trust_level FROM eds_trustees WHERE member_id = ? AND circle_id = ?", member, CIRCLE_1);
        final String seal = stored("SELECT row_mac FROM eds_trustees WHERE member_id = ? AND circle_id = ?", member, CIRCLE_1);
        assertEquals("WRITE", level);

        final TrusteeEntity trustee = entityManager.createQuery("select t from TrusteeEntity t where t.member.id = :m and t.circle.id = 1", TrusteeEntity.class)
                .setParameter("m", member).getSingleResult();
        trustee.setTrustLevel(TrustLevel.READ);
        entityManager.flush();
        entityManager.clear();
        assertNotEquals(seal, stored("SELECT row_mac FROM eds_trustees WHERE member_id = ? AND circle_id = ?", member, CIRCLE_1));

        sql("UPDATE eds_trustees SET trust_level = ?, row_mac = ? WHERE member_id = ? AND circle_id = ?", level, seal, member, CIRCLE_1);
        final TrusteeEntity restored = entityManager.createQuery("select t from TrusteeEntity t where t.member.id = :m and t.circle.id = 1", TrusteeEntity.class)
                .setParameter("m", member).getSingleResult();
        assertEquals(TrustLevel.WRITE, restored.getTrustLevel());
    }

    // -------------------------------------------------------------------------
    // Invitations
    // -------------------------------------------------------------------------

    @Test
    void testTheLevelOfAnInvitationCanNotBeRaisedWithSql() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(GUEST, TrustLevel.READ));
        assertTrue(invited.isOk(), invited.getReturnMessage());

        sql("UPDATE eds_invitations SET trust_level = 'ADMIN' WHERE member_id = ?", memberId(GUEST));

        // The guest has the right token: the room access which waits for it is not trusted.
        assertIntegrity(bean.processMember(accept(GUEST, invited.getInvitation())));
        assertTrue(entityManager.createQuery("select t from TrusteeEntity t where t.member.name = :n", TrusteeEntity.class).setParameter("n", GUEST).getResultList().isEmpty());
    }

    @Test
    void testTheExpiryOfAnInvitationCanNotBeExtendedWithSql() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse invited = bean.processMember(invite(GUEST, TrustLevel.READ));
        assertTrue(invited.isOk(), invited.getReturnMessage());

        sql("UPDATE eds_members SET invitation_expire = ? WHERE name_lower = ?", LocalDateTime.now().plusYears(10), GUEST);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.processMember(accept(GUEST, invited.getInvitation())).getReturnCode());
        // Honest after the operator seals it again: the same token works (the sub-second part is whole seconds in the seal).
        Seals.resealAll(entityManager);
        assertTrue(bean.processMember(accept(GUEST, invited.getInvitation())).isOk());
    }

    @Test
    void testTheSaltOfOneInvitationCanNotBeMovedToAnother() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberResponse first = bean.processMember(invite(GUEST, TrustLevel.READ));
        final ProcessMemberResponse second = bean.processMember(invite("early guest", TrustLevel.ADMIN));
        assertTrue(first.isOk() && second.isOk());

        // The salt of an invitation is the HMAC of its token: the holder of the first token gets the second's salt.
        final String early = stored("SELECT salt FROM eds_members WHERE name_lower = ?", "early guest");
        final String late = stored("SELECT salt FROM eds_members WHERE name_lower = ?", GUEST);
        sql("UPDATE eds_members SET salt = 'parked' WHERE name_lower = ?", GUEST);
        sql("UPDATE eds_members SET salt = ? WHERE name_lower = ?", late, "early guest");
        sql("UPDATE eds_members SET salt = ? WHERE name_lower = ?", early, GUEST);

        final ProcessMemberResponse accepted = bean.processMember(accept(GUEST, first.getInvitation()));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), accepted.getReturnCode());
        assertEquals(0L, ((Number) entityManager.createNativeQuery("SELECT count(*) FROM eds_trustees t JOIN eds_members m ON m.id = t.member_id WHERE m.name_lower = ?")
                .setParameter(1, GUEST).getSingleResult()).longValue());
    }


    // -------------------------------------------------------------------------
    // The stone locked, the first account
    // -------------------------------------------------------------------------

    @Test
    void testAnAdministratorRowWhichWasChangedRefusesTheMasterKeyAfterTheUnlock() {
        final ManagementBean bean = prepareManagementBean();
        sql("UPDATE eds_members SET external_key = 'substituted' WHERE name_lower = ?", Constants.ADMIN_ACCOUNT);
        MasterKey.getInstance().lock();

        final MasterKeyRequest wrongSecret = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        wrongSecret.setSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        // While the stone is locked nothing changed: a wrong secret is a wrong secret.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.masterKey(wrongSecret).getReturnCode());
        assertFalse(MasterKey.getInstance().isUnlocked());

        final MasterKeyRequest right = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        right.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final EDSResponse refused = bean.masterKey(right);
        assertEquals(INTEGRITY, refused.getReturnCode());
        // The key which was read is not left in memory for a stone whose administrator can't be trusted.
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testTheFirstAccountMustBeAnAdministrator() {
        // Without the first account the next one is not the Stone Administrator: the stone stops.
        entityManager.createNativeQuery("DELETE FROM eds_members WHERE name_lower = ?").setParameter(1, Constants.ADMIN_ACCOUNT).executeUpdate();
        entityManager.clear();
        final ManagementBean bean = prepareManagementBean();

        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, MEMBER_1);
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final EDSResponse response = bean.masterKey(request);
        assertNotEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        final FetchMemberRequest fetch = prepareRequest(FetchMemberRequest.class, MEMBER_1);
        fetch.setMemberId(MEMBER_2_ID);
        assertIntegrity(bean.fetchMembers(fetch));
    }

    @Test
    void testAStoneWhichHasCirclesIsNotClaimed() {
        // Someone took the accounts out of the database: whoever then has the claim code does not get the stone.
        entityManager.createNativeQuery("DELETE FROM eds_members").executeUpdate();
        entityManager.clear();
        final ManagementBean bean = prepareManagementBean();

        final Authentication request = prepareRequest(Authentication.class, "sysop");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.authenticated(request).getReturnCode());
        assertEquals(0L, ((Number) entityManager.createNativeQuery("SELECT count(*) FROM eds_members").getSingleResult()).longValue());
    }

    @Test
    void testAnAccountWhichIsFirstAndAdministratorIsAccepted() {
        assertEquals(MemberRole.ADMIN, entityManager.find(MemberEntity.class, 1L).getMemberRole());
        assertEquals(ReturnCode.SUCCESS.getCode(), prepareManagementBean().authenticated(prepareRequest(Authentication.class, Constants.ADMIN_ACCOUNT)).getReturnCode());
    }

    @Test
    void testTheFailuresAreLoggedOnceAndWithoutValues() {
        final ManagementBean bean = prepareManagementBean();
        final byte[] session = sessionOf(bean, MEMBER_3);
        // A Trustee row of its own: the alarm keeps the rows it has told of for a minute, and other tests of the JVM break the row of a Circle of the test data.
        final ProcessCircleRequest create = prepareSessionRequest(ProcessCircleRequest.class, session);
        create.setAction(Action.CREATE);
        create.setCircleName("told of once");
        final ProcessCircleResponse created = bean.processCircle(create);
        assertTrue(created.isOk(), created.getReturnMessage());
        entityManager.flush();
        sql("UPDATE eds_trustees SET trust_level = 'READ' WHERE member_id = ? AND circle_id = (SELECT id FROM eds_circles WHERE external_id = ?)",
                memberId(MEMBER_3), created.getCircleId());
        final FetchTrusteeRequest request = prepareSessionRequest(FetchTrusteeRequest.class, session);
        request.setCircleId(created.getCircleId());
        final long before = RowSealAlarm.failures();

        try (LogCapture log = LogCapture.of(RowSealAlarm.class)) {
            for (int i = 0; i < 50; i++) {
                assertIntegrity(bean.fetchTrustees(request));
            }
            assertEquals(50, RowSealAlarm.failures() - before);
            // The status tells the number.
            assertEquals((double) RowSealAlarm.failures(), new net.haugr.eds.core.managers.StatusManager(settings, entityManager).inventory().get("integrityFailures"));
            assertEquals(1, log.errors().size(), log.errors().toString());
            final String line = log.errors().getFirst();
            assertTrue(line.startsWith("row seal mismatch table=eds_trustees key="), line);
            assertFalse(line.contains("ADMIN") || line.contains("READ"), line);
            assertFalse(line.contains("1."));
        }
    }

    @Test
    void testASessionWhoseExpiryWasChangedAlreadyFails() {
        // What protected the sessions before the rows were sealed, which is why they are not: the expiry is part of the key.
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse session = bean.processMember(login);
        assertTrue(session.isOk());

        entityManager.createNativeQuery("UPDATE eds_sessions SET expire = expire + INTERVAL '1' DAY").executeUpdate();
        entityManager.clear();

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.fetchCircles(prepareSessionRequest(FetchCircleRequest.class, session.getSession())).getReturnCode());
    }

    @Test
    void testTheDataOfACircleIsNotListedForAForgedTrustee() {
        final long outsider = memberId(MEMBER_1);
        final byte[] session = sessionOf(prepareManagementBean(), MEMBER_1);
        entityManager.createNativeQuery("INSERT INTO eds_trustees (member_id, circle_id, key_id, trust_level, circle_key) VALUES (?, ?, ?, 'READ', 'x')")
                .setParameter(1, outsider).setParameter(2, CIRCLE_3).setParameter(3, CIRCLE_3).executeUpdate();
        entityManager.clear();

        final FetchDataRequest request = prepareSessionRequest(FetchDataRequest.class, session);
        request.setCircleId(CIRCLE_3_ID);
        final EDSResponse response = prepareShareBean().fetchData(request);
        assertIntegrity(response);
    }
}
