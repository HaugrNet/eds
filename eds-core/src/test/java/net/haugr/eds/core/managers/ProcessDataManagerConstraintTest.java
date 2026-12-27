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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * What the database says when a row is written under a Data Type or a Circle
 * which is gone, and that the answer picks the right thing: the real text of
 * the database's failure, through the real mapping.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ProcessDataManagerConstraintTest extends DatabaseSetup {

    private static final String NO_TYPE = "The Data Type was deleted meanwhile.";
    private static final String NO_CIRCLE = "The Circle was deleted meanwhile.";
    private static final String NAME = "a file";

    @Test
    void testADeletedDataTypeIsAnsweredAsADataType() {
        final CircleEntity circle = dao.find(CircleEntity.class, CIRCLE_1_ID);
        final DataTypeEntity type = new DataTypeEntity();
        type.setName("custom");
        type.setType("text/plain");
        dao.save(type);
        entityManager.flush();
        entityManager.createNativeQuery("DELETE FROM eds_datatypes WHERE id = ?").setParameter(1, type.getId()).executeUpdate();
        final MetadataEntity entity = metadataOf(circle, 1L, type);

        final String[] captured = new String[1];
        assertThrows(IllegalStateException.class, () -> dao.saveCheckedByConstraint(entity, () -> new IllegalArgumentException("taken"), violated -> {
            captured[0] = violated;
            return new IllegalStateException(violated);
        }));

        assertTrue(captured[0].contains("metadata_datatype_fk"), captured[0]);
        assertEquals(NO_TYPE, ProcessDataManager.gone(captured[0], true));
    }

    @Test
    void testADeletedCircleIsAnsweredAsACircle() {
        final CircleEntity circle = dao.find(CircleEntity.class, CIRCLE_1_ID);
        final DataTypeEntity type = dao.findDataTypeByName("data");
        // The parent is the root folder of another Circle, so the Circle is the only key which can fail.
        final MetadataEntity entity = metadataOf(circle, 2L, type);
        entityManager.flush();
        entityManager.createNativeQuery("DELETE FROM eds_trustees WHERE circle_id = ?").setParameter(1, circle.getId()).executeUpdate();
        entityManager.createNativeQuery("DELETE FROM eds_circles WHERE id = ?").setParameter(1, circle.getId()).executeUpdate();

        final String[] captured = new String[1];
        assertThrows(IllegalStateException.class, () -> dao.saveCheckedByConstraint(entity, () -> new IllegalArgumentException("taken"), violated -> {
            captured[0] = violated;
            return new IllegalStateException(violated);
        }));

        assertTrue(captured[0].contains("metadata_circle_fk"), captured[0]);
        assertEquals(NO_CIRCLE, ProcessDataManager.gone(captured[0], true));
    }

    private static MetadataEntity metadataOf(final CircleEntity circle, final Long parentId, final DataTypeEntity type) {
        final MetadataEntity entity = new MetadataEntity();
        entity.setCircle(circle);
        entity.setName(NAME);
        entity.setParentId(parentId);
        entity.setType(type);

        return entity;
    }
}
