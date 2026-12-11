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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.setup.DatabaseSetup;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class CircleEntityTest extends DatabaseSetup {

    @Test
    void testEntity() {
        final CircleEntity entity = prepareCircle(UUID.randomUUID().toString(), "Circle 1");
        entityManager.flush();
        entityManager.clear();

        final CircleEntity found = find(CircleEntity.class, entity.getId());
        assertNotNull(found);
        assertEquals(entity.getName(), found.getName());

        found.setName("Circle 2");
        save(found);
        entityManager.flush();
        entityManager.clear();

        final CircleEntity updated = find(CircleEntity.class, entity.getId());
        assertNotNull(updated);
        assertNotEquals(entity.getName(), updated.getName());
    }

    /** The kind is written once, with the insert: a second set after it changes nothing in the row (updatable = false). */
    @Test
    void testTheChamberFlagIsWrittenOnceAndNeverUpdated() {
        final CircleEntity chamber = new CircleEntity();
        chamber.setExternalId(UUID.randomUUID().toString());
        chamber.setName("Chamber 1");
        chamber.setChamber(true);
        save(chamber);
        entityManager.flush();
        entityManager.clear();
        assertTrue(find(CircleEntity.class, chamber.getId()).isChamber());

        final CircleEntity found = find(CircleEntity.class, chamber.getId());
        found.setChamber(false);
        found.setName("Chamber 2");
        save(found);
        entityManager.flush();
        entityManager.clear();

        // The column was not written: it is still 1. The seal of the write holds the flag as the entity had it, so the
        // row no longer verifies, which is the safe end: nothing reads a chamber as a room.
        final long chamberId = chamber.getId();
        assertEquals(1, ((Number) entityManager.createNativeQuery("SELECT chamber FROM eds_circles WHERE id = ?").setParameter(1, chamberId)
                .getSingleResult()).intValue());
        assertThrows(RecordIntegrityException.class, () -> find(CircleEntity.class, chamberId));
        entityManager.clear();

        final CircleEntity room = prepareCircle(UUID.randomUUID().toString(), "Room 1");
        entityManager.flush();
        entityManager.clear();
        assertFalse(find(CircleEntity.class, room.getId()).isChamber());
    }

    /** The flag and the external key are in the seal: a change by SQL fails the next load (criterion 13). */
    @Test
    void testAChangeOfTheFlagOrOfTheKeyBySqlFailsTheSeal() {
        final CircleEntity first = prepareCircle(UUID.randomUUID().toString(), "Circle sealed 1");
        final CircleEntity second = prepareCircle(UUID.randomUUID().toString(), "Circle sealed 2");
        second.setCircleKey(new byte[] { 1, 2, 3 });
        entityManager.flush();
        final long firstId = first.getId();
        final long secondId = second.getId();
        entityManager.clear();

        entityManager.createNativeQuery("UPDATE eds_circles SET chamber = 1 WHERE id = ?").setParameter(1, firstId).executeUpdate();
        entityManager.createNativeQuery("UPDATE eds_circles SET external_key = ? WHERE id = ?").setParameter(1, new byte[] { 9, 9 }).setParameter(2, secondId).executeUpdate();
        entityManager.clear();

        assertThrows(RecordIntegrityException.class, () -> find(CircleEntity.class, firstId));
        entityManager.clear();
        assertThrows(RecordIntegrityException.class, () -> find(CircleEntity.class, secondId));
    }
}
