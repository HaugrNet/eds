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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.model.Settings;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class KeyEntityTest extends DatabaseSetup {

    /** Criterion 6 (R9-CRYPTO-1): the row is sealed when it is persisted and when its status changes. */
    @Test
    void testEntity() {
        final Settings mySettings = newSettings();
        final KeyEntity key = new KeyEntity();
        key.setCircle(find(CircleEntity.class, 1L));
        key.setAlgorithm(mySettings.getSymmetricAlgorithm());
        key.setStatus(Status.ACTIVE);
        persistAndDetach(key);
        assertNotNull(key.getId());
        assertTrue(key.isSealed(), "Sealed with its ID, which the insert gave it.");

        final KeyEntity found = find(KeyEntity.class, key.getId());
        assertNotNull(found);
        Assertions.assertEquals(key.getAlgorithm(), found.getAlgorithm());
        Assertions.assertEquals(key.getStatus(), found.getStatus());
        assertEquals(1L, found.getCircle().getId());
        assertTrue(found.isSealed());
        final String active = found.getRowMac();

        found.setStatus(Status.RETIRING);
        save(found);
        entityManager.flush();
        assertTrue(found.isSealed());
        assertNotEquals(active, found.getRowMac(), "The seal of an older status does not verify.");
        found.setRowMac(active);
        assertFalse(found.isSealed());
        found.reseal();

        entityManager.clear();
        final KeyEntity updated = find(KeyEntity.class, key.getId());
        Assertions.assertNotEquals(key.getStatus(), updated.getStatus());
        assertTrue(updated.isSealed());
    }

    /**
     * Criterion 6: a column which is not updatable (the Circle) set on a managed entity still fires the update
     * callback, which seals the new value while the column keeps the old one, so the row fails its seal at the next
     * load: fail closed, nothing does it.
     */
    @Test
    void testChangingTheCircleOfAManagedKeyPoisonsTheRow() {
        final KeyEntity key = prepareKey();
        entityManager.flush();
        key.setCircle(find(CircleEntity.class, 2L));
        persistAndDetach(key);

        assertEquals(1L, ((Number) entityManager.createNativeQuery("SELECT circle_id FROM eds_keys WHERE id = ?")
                .setParameter(1, key.getId()).getSingleResult()).longValue(), "The column is not changed.");
        final Long id = key.getId();
        assertThrows(RecordIntegrityException.class, () -> find(KeyEntity.class, id));
    }

    /**
     * Criterion 4 (R9-CRYPTO-1): the check of a key row reads the ID of its Circle from the lazy association, and
     * does not load the row of the Circle. It guards the hot path: every request which loads a Trustee loads its
     * key row.
     */
    @Test
    void testTheSealCheckDoesNotLoadTheCircle() {
        entityManager.clear();
        final Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class)
                .getStatistics();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            final KeyEntity key = find(KeyEntity.class, 1L);

            assertNotNull(key);
            assertEquals(1L, statistics.getPrepareStatementCount(), "One statement, on eds_keys.");
            assertEquals(0L, statistics.getEntityStatistics(CircleEntity.class.getName()).getLoadCount(),
                    "The Circle was not loaded.");
            assertEquals(1L, statistics.getEntityStatistics(KeyEntity.class.getName()).getLoadCount());
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }
}
