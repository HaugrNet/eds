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
package net.haugr.eds.core.model.entities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import jakarta.persistence.TypedQuery;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What Hibernate does with the callbacks of {@link RowSealListener}, which
 * the design of the seals relies on, proven on the real persistence unit: the
 * change which a pre-update callback makes is written, the post-load callback
 * runs for a query, a find, a refresh and an association, and what it throws
 * reaches the caller as it is.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RowSealListenerTest extends DatabaseSetup {

    private static final String MEMBER_ID_OF = "SELECT id FROM eds_members WHERE name_lower = ?";

    @AfterEach
    void forget() {
        RowSealAlarm.reset();
        RowSealAlarm.install(null);
    }

    private long memberId(final String name) {
        return ((Number) entityManager.createNativeQuery(MEMBER_ID_OF).setParameter(1, name).getSingleResult()).longValue();
    }

    private String storedSeal(final String table, final long id) {
        return Seals.seal(entityManager, table, id);
    }

    private void tamperTrustLevel(final long memberId, final long circleId, final String level) {
        entityManager.createNativeQuery("UPDATE eds_trustees SET trust_level = ? WHERE member_id = ? AND circle_id = ?")
                .setParameter(1, level).setParameter(2, memberId).setParameter(3, circleId).executeUpdate();
        entityManager.clear();
    }

    private TrusteeEntity trusteeOf(final String member, final long circleId) {
        final TypedQuery<TrusteeEntity> query = entityManager.createQuery(
                "select t from TrusteeEntity t where t.member.id = :m and t.circle.id = :c", TrusteeEntity.class);
        return query.setParameter("m", memberId(member)).setParameter("c", circleId).getSingleResult();
    }

    /**
     * R9-CRYPTO-1: a row which should be there and is not is counted and refused, unless the rows are being sealed
     * anew.
     */
    @Test
    void testAMissingRowIsCountedAndRefusedUnlessTheRowsAreSealedAnew() {
        final long before = RowSealAlarm.failures();

        assertThrows(RecordIntegrityException.class, () -> RowSealListener.missing("eds_keys", "a-circle"));
        assertEquals(before + 1, RowSealAlarm.failures());

        final AtomicInteger returned = new AtomicInteger();
        RowSealListener.withoutCheck(() -> {
            RowSealListener.missing("eds_keys", "a-circle");
            returned.incrementAndGet();
        });
        assertEquals(1, returned.get());
        assertEquals(before + 1, RowSealAlarm.failures());
    }

    @Test
    void testTheTestDataIsSealed() {
        entityManager.clear();
        final List<TrusteeEntity> trustees = entityManager.createQuery("select t from TrusteeEntity t", TrusteeEntity.class).getResultList();
        assertEquals(11, trustees.size());
        assertEquals(6, entityManager.createQuery("select m from MemberEntity m", MemberEntity.class).getResultList().size());
    }

    @Test
    void testAFieldChangedByThePreUpdateCallbackIsWritten() {
        final TrusteeEntity trustee = trusteeOf(MEMBER_3, 1);
        final String before = storedSeal("eds_trustees", trustee.getId());
        trustee.setTrustLevel(TrustLevel.WRITE);
        entityManager.flush();

        final String after = storedSeal("eds_trustees", trustee.getId());
        assertNotEquals(before, after);
        entityManager.clear();
        assertEquals(TrustLevel.WRITE, trusteeOf(MEMBER_3, 1).getTrustLevel());
    }

    @Test
    void testAnUpdateOfAnUncoveredColumnKeepsTheSeal() {
        final MemberEntity member = entityManager.createQuery("select m from MemberEntity m where m.nameLower = :n", MemberEntity.class)
                .setParameter("n", MEMBER_1).getSingleResult();
        final String before = storedSeal("eds_members", member.getId());
        member.setSettings("{\"theme\":\"dark\"}");
        entityManager.flush();
        assertEquals(before, storedSeal("eds_members", member.getId()));

        entityManager.createNativeQuery("UPDATE eds_members SET failed_logins = 3, locked_until = CURRENT_TIMESTAMP WHERE id = ?")
                .setParameter(1, member.getId()).executeUpdate();
        entityManager.clear();
        assertEquals(before, storedSeal("eds_members", member.getId()));
        assertEquals(MemberRole.STANDARD, entityManager.find(MemberEntity.class, member.getId()).getMemberRole());
    }

    @Test
    void testAQueryRefusesATamperedRow() {
        final long circleId = 1;
        tamperTrustLevel(memberId(MEMBER_3), circleId, "ADMIN");

        final TypedQuery<TrusteeEntity> query = entityManager.createQuery("select t from TrusteeEntity t where t.circle.id = :c", TrusteeEntity.class)
                .setParameter("c", circleId);
        final EDSException e = assertThrows(EDSException.class, query::getResultList);
        assertTrue(e instanceof RecordIntegrityException, e.getClass().getName());
        assertEquals(ReturnCode.INTEGRITY_ERROR, e.getReturnCode());
        assertEquals(RecordIntegrityException.MESSAGE, e.getMessage());
        assertEquals(1, RowSealAlarm.failures());
    }

    @Test
    void testAFindAndARefreshRefuseATamperedRow() {
        final TrusteeEntity trustee = trusteeOf(MEMBER_3, 1);
        final long id = trustee.getId();
        entityManager.clear();
        tamperTrustLevel(memberId(MEMBER_3), 1, "ADMIN");
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(TrusteeEntity.class, id));

        // A refresh of an entity which is managed reads the row again.
        entityManager.clear();
        tamperTrustLevel(memberId(MEMBER_3), 1, "READ");
        final TrusteeEntity loaded = entityManager.find(TrusteeEntity.class, id);
        assertEquals(TrustLevel.READ, loaded.getTrustLevel());
        entityManager.createNativeQuery("UPDATE eds_trustees SET trust_level = 'ADMIN' WHERE id = ?").setParameter(1, id).executeUpdate();
        assertThrows(RecordIntegrityException.class, () -> entityManager.refresh(loaded));
    }

    @Test
    void testAnEntityLoadedThroughAnAssociationIsChecked() {
        final MemberEntity member = entityManager.createQuery("select m from MemberEntity m where m.nameLower = :n", MemberEntity.class)
                .setParameter("n", MEMBER_2).getSingleResult();
        entityManager.clear();
        // The Trustee row is intact, its Member is not: the Member comes with the Trustee.
        entityManager.createNativeQuery("UPDATE eds_members SET member_role = 'ADMIN' WHERE id = ?").setParameter(1, member.getId()).executeUpdate();
        final long trusteeId = ((Number) entityManager.createNativeQuery("SELECT id FROM eds_trustees WHERE member_id = ? AND circle_id = 1")
                .setParameter(1, member.getId()).getSingleResult()).longValue();
        entityManager.clear();

        assertThrows(RecordIntegrityException.class, () -> entityManager.find(TrusteeEntity.class, trusteeId));
    }

    @Test
    void testAMemberWhoseRoleWasChangedIsRefusedWithoutTheMasterKeyToo() {
        final long id = memberId(MEMBER_1);
        entityManager.createNativeQuery("UPDATE eds_members SET member_role = 'ADMIN' WHERE id = ?").setParameter(1, id).executeUpdate();
        entityManager.clear();
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, id));

        // Sealed again by the operator's tool, the row is read.
        Seals.reseal(entityManager, MemberEntity.class, id);
        entityManager.clear();
        assertEquals(MemberRole.ADMIN, entityManager.find(MemberEntity.class, id).getMemberRole());
    }

    @Test
    void testALockedStoneCanNotCheckARow() {
        final long id = memberId(MEMBER_1);
        entityManager.clear();
        MasterKey.getInstance().lock();
        try {
            final EDSException e = assertThrows(EDSException.class, () -> entityManager.find(MemberEntity.class, id));
            assertEquals(ReturnCode.CRYPTO_ERROR, e.getReturnCode());
            assertEquals(0, RowSealAlarm.failures());
        } finally {
            installTestMasterKey();
        }
        entityManager.clear();
        assertFalse(entityManager.find(MemberEntity.class, id).getName().isEmpty());
    }

    @Test
    void testTheContextKeepsTheEntityOfALoadWhichFailed() {
        final long id = memberId(MEMBER_1);
        entityManager.createNativeQuery("UPDATE eds_members SET member_role = 'ADMIN' WHERE id = ?").setParameter(1, id).executeUpdate();
        entityManager.clear();
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, id));

        // What the spike found: the entity of the failed load stays in the context, and a second find answers with it
        // unchecked. A request which fails is rolled back and its context is gone; code which went on in the same
        // context after catching the failure would read a row which failed. The callers clear the context (CommonDao).
        final MemberEntity again = entityManager.find(MemberEntity.class, id);
        assertEquals(MemberRole.ADMIN, again.getMemberRole());
        entityManager.clear();
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(MemberEntity.class, id));
    }

    @Test
    void testAnEntityWhichIsInTheContextIsNotCheckedAgain() {
        final long id = memberId(MEMBER_1);
        final MemberEntity member = entityManager.find(MemberEntity.class, id);
        entityManager.createNativeQuery("UPDATE eds_members SET member_role = 'ADMIN' WHERE id = ?").setParameter(1, id).executeUpdate();

        // The context returns the entity it has: no load, so no check (it was checked when it was loaded).
        assertEquals(MemberRole.STANDARD, entityManager.find(MemberEntity.class, id).getMemberRole());
        assertEquals(MemberRole.STANDARD, member.getMemberRole());
    }

    @Test
    void testTheAlarmIsCalledAndRateLimited() {
        // The alarm is shared by the whole JVM: only what this thread causes is counted.
        final Thread own = Thread.currentThread();
        final AtomicInteger calls = new AtomicInteger();
        RowSealAlarm.install(() -> {
            if (Thread.currentThread() == own) {
                calls.incrementAndGet();
            }
        });
        tamperTrustLevel(memberId(MEMBER_3), 1, "ADMIN");
        final long before = RowSealAlarm.failures();
        for (int i = 0; i < 3; i++) {
            assertThrows(RecordIntegrityException.class, () -> trusteeOf(MEMBER_3, 1));
            entityManager.clear();
        }
        assertEquals(3, calls.get());
        assertTrue(RowSealAlarm.failures() - before >= 3);
    }

    @Test
    void testASubSecondTimeIsMadeAWholeSecondBeforeItIsSealed() {
        final MemberEntity member = entityManager.createQuery("select m from MemberEntity m where m.nameLower = :n", MemberEntity.class)
                .setParameter("n", MEMBER_4).getSingleResult();
        member.setInvitationExpire(LocalDateTime.of(2030, 1, 2, 3, 4, 5, 987_654_321));
        entityManager.flush();
        entityManager.clear();

        final MemberEntity loaded = entityManager.find(MemberEntity.class, member.getId());
        assertEquals(LocalDateTime.of(2030, 1, 2, 3, 4, 5), loaded.getInvitationExpire());
    }

    private MetadataEntity newRow(final String name) {
        final MetadataEntity metadata = new MetadataEntity();
        metadata.setCircle(find(CircleEntity.class, 1L));
        metadata.setType(find(DataTypeEntity.class, 2L));
        metadata.setParentId(rootOfCircle1());
        metadata.setName(name);
        return metadata;
    }

    private long rootOfCircle1() {
        return ((Number) entityManager.createNativeQuery("SELECT id FROM eds_metadata WHERE circle_id = 1 AND parent_id = id").getSingleResult()).longValue();
    }

    @Test
    void testARowOfTheMetadataIsSealedWithItsIdWhenItIsInsertedAndSealedAgainWhenItBecomesRoot() {
        final MetadataEntity metadata = newRow("sealed on insert");
        save(metadata);
        entityManager.flush();

        // The seal was made before the insert had given the row its ID, and again after: the stored one covers the ID.
        assertTrue(metadata.isSealed());
        assertEquals(metadata.getRowMac(), storedSeal("eds_metadata", metadata.getId()));
        assertTrue(metadata.getRowMac().startsWith("1."));
        final String first = metadata.getRowMac();

        // A move to another folder is written with its seal.
        metadata.setParentId(metadata.getId());
        save(metadata);
        entityManager.flush();
        assertNotEquals(first, storedSeal("eds_metadata", metadata.getId()));
        entityManager.clear();

        final MetadataEntity found = entityManager.find(MetadataEntity.class, metadata.getId());
        assertTrue(found.isSealed());
        assertTrue(found.isRoot());
        entityManager.clear();
        final TypedQuery<MetadataEntity> query = entityManager.createQuery("select m from MetadataEntity m where m.externalId = :e", MetadataEntity.class);
        assertEquals(metadata.getId(), query.setParameter("e", metadata.getExternalId()).getSingleResult().getId());
    }

    @Test
    void testEveryColumnOfARowOfTheMetadataWhichIsSealedMakesItFailWhenItIsChangedWithSql() {
        final String[] statements = {
                "UPDATE eds_metadata SET external_id = '00000000-0000-4000-8000-000000000001' WHERE id = ?",
                "UPDATE eds_metadata SET circle_id = 2 WHERE id = ?",
                "UPDATE eds_metadata SET parent_id = id WHERE id = ?",
                "UPDATE eds_metadata SET datatype_id = 3 WHERE id = ?" };
        for (final String statement : statements) {
            final MetadataEntity metadata = newRow("tampered " + statement.length());
            save(metadata);
            entityManager.flush();
            final long id = metadata.getId();
            entityManager.clear();

            assertEquals(1, entityManager.createNativeQuery(statement).setParameter(1, id).executeUpdate());
            entityManager.clear();
            assertThrows(RecordIntegrityException.class, () -> entityManager.find(MetadataEntity.class, id), statement);
            entityManager.clear();
            final TypedQuery<MetadataEntity> everyRow = entityManager.createQuery("select m from MetadataEntity m", MetadataEntity.class);
            assertThrows(RecordIntegrityException.class, everyRow::getResultList, statement);
            entityManager.clear();
            // The columns which are not covered change without a failure.
            assertEquals(1, entityManager.createNativeQuery("DELETE FROM eds_metadata WHERE id = ?").setParameter(1, id).executeUpdate());
            entityManager.clear();
        }
        // The names, the media type and the key of the name are not covered.
        final MetadataEntity open = newRow("open");
        save(open);
        entityManager.flush();
        entityManager.clear();
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_metadata SET name = 'renamed', name_lower = 'renamed', media_type = 'image/png', name_key = 'k' WHERE id = ?")
                .setParameter(1, open.getId()).executeUpdate());
        entityManager.clear();
        assertEquals("renamed", entityManager.find(MetadataEntity.class, open.getId()).getName());
    }
}
