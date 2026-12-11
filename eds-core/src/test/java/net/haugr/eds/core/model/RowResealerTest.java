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
package net.haugr.eds.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The one-shot start mode which seals the rows anew: an operator's repair
 * is sealed, and the log says what was wrong before.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RowResealerTest extends DatabaseSetup {

    @AfterEach
    void forget() {
        System.clearProperty(RowResealer.PROPERTY);
    }

    @Test
    void testTheModeIsAskedForByASystemProperty() {
        assertFalse(RowResealer.requested());
        System.setProperty(RowResealer.PROPERTY, "false");
        assertFalse(RowResealer.requested());
        System.setProperty(RowResealer.PROPERTY, "true");
        assertTrue(RowResealer.requested());
    }

    @Test
    void testRowsWhichAnOperatorChangedAreSealedAnewAndSaidInTheLog() {
        entityManager.createNativeQuery("UPDATE eds_members SET member_role = 'ADMIN' WHERE name_lower = ?").setParameter(1, MEMBER_1).executeUpdate();
        entityManager.createNativeQuery("UPDATE eds_trustees SET trust_level = 'READ' WHERE member_id = 2 AND circle_id = 1").executeUpdate();
        // A Circle sealed before its name and avatar were covered fails as one whose avatar was changed: both are sealed anew.
        entityManager.createNativeQuery("UPDATE eds_circles SET rotate_circle_key_due = DATEADD('DAY', 1, CURRENT_TIMESTAMP), avatar = 'owl' WHERE id = 3").executeUpdate();
        entityManager.flush();
        entityManager.clear();
        final jakarta.persistence.TypedQuery<MemberEntity> everyMember = entityManager.createQuery("select m from MemberEntity m", MemberEntity.class);
        assertThrows(RecordIntegrityException.class, everyMember::getResultList);
        entityManager.clear();

        final List<RowResealer.Count> counts;
        try (LogCapture log = LogCapture.of(RowResealer.class)) {
            counts = RowResealer.reseal(entityManager);
            assertEquals(1, log.warnings().stream().filter(line -> line.contains("table=eds_members")).count(), log.warnings().toString());
            assertEquals(1, log.warnings().stream().filter(line -> line.contains("table=eds_trustees")).count(), log.warnings().toString());
            assertEquals(1, log.warnings().stream().filter(line -> line.contains("table=eds_circles")).count(), log.warnings().toString());
            assertFalse(log.warnings().toString().contains("ADMIN"));
        }

        assertEquals(List.of(new RowResealer.Count("eds_members", 6, 1), new RowResealer.Count("eds_trustees", 11, 1),
                new RowResealer.Count("eds_invitations", 0, 0), new RowResealer.Count("eds_circles", 3, 1),
                new RowResealer.Count("eds_keys", 3, 0),
                new RowResealer.Count("eds_features", 0, 0),
                new RowResealer.Count("eds_circle_features", 0, 0), new RowResealer.Count("eds_metadata", 3, 0), new RowResealer.Count("eds_entries", 0, 0), new RowResealer.Count("eds_settings", StandardSetting.values().length + 1, 0)), counts);
        entityManager.clear();
        assertEquals(MemberRole.ADMIN, entityManager.createQuery("select m from MemberEntity m where m.nameLower = :n", MemberEntity.class)
                .setParameter("n", MEMBER_1).getSingleResult().getMemberRole());
        assertEquals(11, entityManager.createQuery("select t from TrusteeEntity t", TrusteeEntity.class).getResultList().size());
        assertEquals("owl", entityManager.find(CircleEntity.class, 3L).getAvatar());
    }

    /**
     * Criterion 10 (R9-CRYPTO-1): a key row which was changed with SQL is sealed anew, and the log names the table and
     * the row.
     */
    @Test
    void testAForgedKeyRowIsSealedAnewAndSaidInTheLog() {
        entityManager.createNativeQuery("UPDATE eds_keys SET status = 'RETIRING' WHERE id = 3").executeUpdate();
        entityManager.clear();
        final jakarta.persistence.TypedQuery<KeyEntity> everyKey =
                entityManager.createQuery("select k from KeyEntity k", KeyEntity.class);
        assertThrows(RecordIntegrityException.class, everyKey::getResultList);
        entityManager.clear();

        final List<RowResealer.Count> counts;
        try (LogCapture log = LogCapture.of(RowResealer.class)) {
            counts = RowResealer.reseal(entityManager);
            assertEquals(1, log.warnings().stream()
                    .filter(line -> line.contains("table=eds_keys") && line.contains("key=3")).count(),
                    log.warnings().toString());
        }

        assertTrue(counts.contains(new RowResealer.Count("eds_keys", 3, 1)), counts.toString());
        entityManager.clear();
        assertEquals(3, entityManager.createQuery("select k from KeyEntity k", KeyEntity.class).getResultList().size());
    }

    @Test
    void testADataObjectWhichWasMovedWithSqlIsSealedAnewAndSaidInTheLog() {
        final String dataId = prepareShareBean().processData(prepareAddDataRequest(MEMBER_2, CIRCLE_1_ID, "moved", 10)).getDataId();
        entityManager.createNativeQuery("UPDATE eds_metadata SET circle_id = 2 WHERE external_id = ?").setParameter(1, dataId).executeUpdate();
        entityManager.clear();
        final jakarta.persistence.TypedQuery<MetadataEntity> everyRow = entityManager.createQuery("select m from MetadataEntity m", MetadataEntity.class);
        assertThrows(RecordIntegrityException.class, everyRow::getResultList);
        entityManager.clear();

        final List<RowResealer.Count> counts;
        try (LogCapture log = LogCapture.of(RowResealer.class)) {
            counts = RowResealer.reseal(entityManager);
            assertEquals(1, log.warnings().stream().filter(line -> line.contains("table=eds_metadata") && line.contains("key=" + dataId)).count(), log.warnings().toString());
        }
        assertTrue(counts.contains(new RowResealer.Count("eds_metadata", 4, 1)), counts.toString());
        entityManager.clear();
        assertEquals(4, entityManager.createQuery("select m from MetadataEntity m", MetadataEntity.class).getResultList().size());
    }

    @Test
    void testTheStartModeCompletesWithASwappedStandardType() {
        entityManager.createNativeQuery("UPDATE eds_datatypes SET datatype_name = 'parked' WHERE id = 2").executeUpdate();
        entityManager.createNativeQuery("UPDATE eds_datatypes SET datatype_name = 'data' WHERE id = 1").executeUpdate();
        entityManager.createNativeQuery("UPDATE eds_datatypes SET datatype_name = 'folder' WHERE id = 2").executeUpdate();
        entityManager.clear();

        final List<RowResealer.Count> counts = RowResealer.reseal(entityManager);

        assertTrue(counts.contains(new RowResealer.Count("eds_metadata", 3, 0)), counts.toString());
        // The type is not repaired by sealing: a load without the bypass still fails.
        entityManager.clear();
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(net.haugr.eds.core.model.entities.DataTypeEntity.class, 1L));
    }

    @Test
    void testAValueOutOfItsBoundsIsSaidInTheLogAndNotRepairedBySealing() {
        entityManager.createNativeQuery("UPDATE eds_members SET pbe_iterations = 30000000 WHERE name_lower = ?").setParameter(1, MEMBER_1).executeUpdate();
        entityManager.clear();

        try (LogCapture log = LogCapture.of(RowResealer.class)) {
            RowResealer.reseal(entityManager);
            assertEquals(1, log.warnings().stream().filter(line -> line.contains("out of its bounds") && line.contains("table=eds_members")).count(), log.warnings().toString());
        }
        entityManager.clear();
        final jakarta.persistence.TypedQuery<MemberEntity> everyMember = entityManager.createQuery("select m from MemberEntity m", MemberEntity.class);
        assertThrows(RecordIntegrityException.class, everyMember::getResultList);
        entityManager.clear();

        // Corrected and sealed again, the row is whole.
        entityManager.createNativeQuery("UPDATE eds_members SET pbe_iterations = 1024 WHERE name_lower = ?").setParameter(1, MEMBER_1).executeUpdate();
        entityManager.clear();
        RowResealer.reseal(entityManager);
        entityManager.clear();
        assertEquals(6, entityManager.createQuery("select m from MemberEntity m", MemberEntity.class).getResultList().size());
    }

    @Test
    void testManyRowsAreSealedInBatches() {
        for (int i = 0; i < 520; i++) {
            entityManager.createNativeQuery("INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_iterations, public_key, private_key, display_name) "
                    + "VALUES (?, ?, ?, ?, ?, 1, 'p', 'q', ?)")
                    .setParameter(1, "bulk-" + i).setParameter(2, "bulk" + i).setParameter(3, "bulk" + i).setParameter(4, "bulk" + i).setParameter(5, "salt-" + i).setParameter(6, "bulk" + i).executeUpdate();
        }
        entityManager.clear();

        final List<RowResealer.Count> counts = RowResealer.reseal(entityManager);
        assertEquals(new RowResealer.Count("eds_members", 526, 520), counts.getFirst());
        entityManager.clear();
        assertEquals(526, entityManager.createQuery("select m from MemberEntity m", MemberEntity.class).getResultList().size());
    }
}
