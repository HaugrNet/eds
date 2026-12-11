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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.setup.DatabaseSetup;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class DataTypeEntityTest extends DatabaseSetup {

    @Test
    void testEntity() {
        final DataTypeEntity entity = new DataTypeEntity();
        entity.setName("Name");
        entity.setType("Type");
        save(entity);

        entityManager.flush();
        entityManager.clear();

        final DataTypeEntity found = find(DataTypeEntity.class, entity.getId());
        assertNotNull(found);
    }

    @Test
    void testUpdateCircle() {
        final DataTypeEntity entity = new DataTypeEntity();
        entity.setName("Name 1");
        entity.setType("Type 1");
        save(entity);

        final DataTypeEntity found = find(DataTypeEntity.class, entity.getId());
        assertNotNull(found);
        found.setName("Name 2");
        found.setType("Type 2");
        save(found);
        assertEquals(found.getId(), entity.getId());
        assertEquals(found.getName(), entity.getName());
        assertEquals(found.getType(), entity.getType());
    }

    private void rename(final long id, final String name) {
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_datatypes SET datatype_name = ? WHERE id = ?").setParameter(1, name).setParameter(2, id).executeUpdate());
        entityManager.clear();
    }

    @Test
    void testTheFourStandardTypesHoldTheirNames() {
        final List<DataTypeEntity> types = entityManager.createQuery("select d from DataTypeEntity d order by d.id", DataTypeEntity.class).getResultList();
        assertEquals(List.of("folder", "data", "thumbnail", "entry"), types.stream().map(DataTypeEntity::getName).toList());
    }

    @Test
    void testTheStandardTypesCanNotBeGivenEachOthersNamesWithSql() {
        // Everything which decides what a row is reads the name of its type: the two names exchanged would make every
        // folder a Data Object and the other way round.
        rename(1, "parked");
        rename(2, "folder");
        rename(1, "data");
        final long failures = RowSealAlarm.failures();

        assertThrows(RecordIntegrityException.class, () -> entityManager.find(DataTypeEntity.class, 1L));
        entityManager.clear();
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(DataTypeEntity.class, 2L));
        entityManager.clear();
        final jakarta.persistence.TypedQuery<DataTypeEntity> every = entityManager.createQuery("select d from DataTypeEntity d", DataTypeEntity.class);
        assertThrows(RecordIntegrityException.class, every::getResultList);
        entityManager.clear();
        // A row of the data which is loaded loads its type: it fails as well.
        final jakarta.persistence.TypedQuery<MetadataEntity> everyRow = entityManager.createQuery("select m from MetadataEntity m", MetadataEntity.class);
        assertThrows(RecordIntegrityException.class, everyRow::getResultList);
        entityManager.clear();
        assertTrue(RowSealAlarm.failures() >= failures + 4);
    }

    @Test
    void testAStandardTypeWhichWasRenamedIsRefusedAndOthersAreNot() {
        rename(3, "thumbnails");
        assertThrows(RecordIntegrityException.class, () -> entityManager.find(DataTypeEntity.class, 3L));
        entityManager.clear();
        rename(3, "thumbnail");
        assertEquals("thumbnail", entityManager.find(DataTypeEntity.class, 3L).getName());
        entityManager.clear();

        // A type which an operator adds has no fixed name, and keeps none: the four standard ones are the ones the code knows by ID.
        final DataTypeEntity added = new DataTypeEntity();
        added.setName("recording");
        added.setType("Recording");
        save(added);
        entityManager.flush();
        entityManager.clear();
        assertEquals("recording", entityManager.find(DataTypeEntity.class, added.getId()).getName());
        entityManager.clear();
        rename(added.getId(), "other");
        assertEquals("other", entityManager.find(DataTypeEntity.class, added.getId()).getName());
    }

    @Test
    void testTheStartModeWhichSealsRowsAnewLoadsTheTypesWithoutTheCheck() {
        rename(4, "entries");
        final String[] name = new String[1];
        RowSealListener.withoutCheck(() -> name[0] = entityManager.find(DataTypeEntity.class, 4L).getName());
        assertEquals("entries", name[0]);
    }
}
