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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.TypedQuery;
import java.util.UUID;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The seal of a Trustee is computed over the ids of the keys as they are in the row (R10-DATA-2): the
 * bytes are the ones of the association, the ids follow the setters and the write, and a row which was changed in
 * the database still fails.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TrusteeIdsTest extends DatabaseSetup {

    private static final String WRAP = "previous wrapped";

    @AfterEach
    void forget() {
        RowSealAlarm.reset();
    }

    private TrusteeEntity trustee(final KeyEntity key, final KeyEntity previous) {
        final KeyAlgorithm algorithm = settings.getAsymmetricAlgorithm();
        final TrusteeEntity entity = new TrusteeEntity();
        entity.setMember(prepareMember(UUID.randomUUID().toString(), "Ids Member " + System.nanoTime(), algorithm, "public Key", "private Key"));
        entity.setCircle(prepareCircle(UUID.randomUUID().toString(), "Ids Circle " + System.nanoTime()));
        entity.setKey(key);
        entity.setTrustLevel(TrustLevel.WRITE);
        entity.setCircleKey("wrapped");
        entity.setPreviousKey(previous);
        entity.setPreviousCircleKey((previous != null) ? WRAP : null);
        return entity;
    }

    private static String sealed(final TrusteeEntity trustee, final Long key, final Long previous) {
        // The bytes of the format, built from the plain numbers: what the seal was before the ids were columns of their own.
        return RowSeal.sign(RowSeal.row(TrusteeEntity.TABLE, trustee.getId()).number(trustee.getMember().getId())
                .number(trustee.getCircle().getId()).number(key).name(trustee.getTrustLevel()).number(previous)
                .text(trustee.getPreviousCircleKey()));
    }

    private TrusteeEntity reload(final long id) {
        entityManager.flush();
        entityManager.clear();
        return entityManager.createQuery("select t from TrusteeEntity t where t.id = :id", TrusteeEntity.class)
                .setParameter("id", id).getSingleResult();
    }

    /** The seal of a row is the one which the format gave before: an old row loads, a new row is the same bytes. */
    @Test
    void testTheSealIsTheBytesOfTheFormatForTheIdsOfTheKeys() {
        final KeyEntity key = prepareKey();
        final KeyEntity previous = prepareKey();
        final TrusteeEntity entity = trustee(key, previous);
        save(entity);
        entityManager.flush();

        assertEquals(sealed(entity, key.getId(), previous.getId()), entity.getRowMac());
        final TrusteeEntity loaded = reload(entity.getId());
        assertEquals(sealed(loaded, key.getId(), previous.getId()), loaded.getRowMac());
        assertTrue(loaded.isSealed());

        loaded.setPreviousKey(null);
        loaded.setPreviousCircleKey(null);
        save(loaded);
        final TrusteeEntity ended = reload(entity.getId());
        assertNull(ended.getPreviousKey());
        assertEquals(sealed(ended, key.getId(), null), ended.getRowMac());
    }

    /** The ids follow the setters: the end of a rotation, and the start of the next one. */
    @Test
    void testTheIdsFollowTheSettersAndAreSealedAtTheWrite() {
        final KeyEntity first = prepareKey();
        final KeyEntity next = prepareKey();
        final TrusteeEntity entity = trustee(first, null);
        save(entity);
        TrusteeEntity loaded = reload(entity.getId());

        loaded.setPreviousKey(first);
        loaded.setPreviousCircleKey(WRAP);
        loaded.setKey(next);
        save(loaded);
        loaded = reload(entity.getId());
        assertEquals(first.getId(), loaded.getPreviousKey().getId());
        assertEquals(next.getId(), loaded.getKey().getId());
        assertEquals(sealed(loaded, next.getId(), first.getId()), loaded.getRowMac());

        loaded.setPreviousKey(null);
        loaded.setPreviousCircleKey(null);
        save(loaded);
        loaded = reload(entity.getId());
        assertNull(loaded.getPreviousKey());
        assertEquals(sealed(loaded, next.getId(), null), loaded.getRowMac());
    }

    /** A key which has no id when it is set: it is persisted before the Trustee, and the row is sealed over its id. */
    @Test
    void testAKeyWithoutAnIdWhenItIsSetIsSealedOverItsIdAtThePersist() {
        final KeyEntity key = prepareKey();
        final KeyEntity fresh = new KeyEntity();
        fresh.setCircle(find(CircleEntity.class, 1L));
        fresh.setAlgorithm(settings.getSymmetricAlgorithm());
        fresh.setStatus(net.haugr.eds.core.enums.Status.ACTIVE);
        final TrusteeEntity entity = trustee(key, fresh);
        assertNull(fresh.getId());

        save(fresh);
        save(entity);
        final TrusteeEntity loaded = reload(entity.getId());

        assertNotNull(loaded.getPreviousKey());
        assertEquals(fresh.getId(), loaded.getPreviousKey().getId());
        assertTrue(loaded.isSealed());
        assertEquals(sealed(loaded, key.getId(), fresh.getId()), loaded.getRowMac());
    }

    /** A row which was changed in the database fails its seal when it is loaded, and is counted. */
    @ParameterizedTest
    @ValueSource(strings = { "key", "previous", "previousNull", "level", "wrap" })
    void testARowChangedInTheDatabaseStillFailsItsSeal(final String change) {
        final KeyEntity key = prepareKey();
        final KeyEntity previous = prepareKey();
        final KeyEntity other = prepareKey();
        final TrusteeEntity entity = trustee(key, previous);
        save(entity);
        entityManager.flush();
        final long id = entity.getId();
        final String update = switch (change) {
            case "key" -> "UPDATE eds_trustees SET key_id = " + other.getId() + " WHERE id = ?";
            case "previous" -> "UPDATE eds_trustees SET previous_key_id = " + other.getId() + " WHERE id = ?";
            case "previousNull" -> "UPDATE eds_trustees SET previous_key_id = NULL WHERE id = ?";
            case "level" -> "UPDATE eds_trustees SET trust_level = 'ADMIN' WHERE id = ?";
            default -> "UPDATE eds_trustees SET previous_circle_key = 'changed' WHERE id = ?";
        };
        entityManager.createNativeQuery(update).setParameter(1, id).executeUpdate();
        entityManager.clear();
        final long before = RowSealAlarm.failures();

        final TypedQuery<TrusteeEntity> query = entityManager.createQuery("select t from TrusteeEntity t where t.id = :id", TrusteeEntity.class)
                .setParameter("id", id);
        assertThrows(RecordIntegrityException.class, query::getSingleResult);
        assertEquals(before + 1, RowSealAlarm.failures());
    }
}
