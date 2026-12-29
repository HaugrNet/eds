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

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>The queries of the rotation of a Circle Secret (RUNTIME.md, "Rotating a
 * Circle Secret"): the secrets of a Circle, its Trustees and entries, and its
 * Data Objects by the secret they are encrypted with.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RotationDao extends DataDao {

    private static final String CIRCLE = "circle";
    private static final String KEY = "key";
    private static final String FAILED = "failed";

    public RotationDao(final EntityManager entityManager) {
        super(entityManager);
    }

    /**
     * The Circle Secret of a Circle with the status, the newest first.
     *
     * @param circle The Circle
     * @param status ACTIVE or RETIRING
     * @return The key row, or null
     */
    public KeyEntity findKey(final CircleEntity circle, final Status status) {
        final List<KeyEntity> keys = entityManager.createNamedQuery("key.findByCircleAndStatus", KeyEntity.class)
                .setParameter(CIRCLE, circle)
                .setParameter("status", status)
                .setMaxResults(1)
                .getResultList();
        return keys.isEmpty() ? null : keys.getFirst();
    }

    /**
     * The Circle Secrets of the Circles with the status.
     *
     * @param circles The Circles
     * @param status  ACTIVE or RETIRING
     * @return Their key rows
     */
    public List<KeyEntity> findKeys(final Collection<CircleEntity> circles, final Status status) {
        return circles.isEmpty()
                ? List.of()
                : entityManager.createNamedQuery("key.findForCircles", KeyEntity.class)
                        .setParameter("circles", circles)
                        .setParameter("status", status)
                        .getResultList();
    }

    public List<TrusteeEntity> findTrustees(final CircleEntity circle) {
        return entityManager.createNamedQuery("trustee.findByCircle", TrusteeEntity.class)
                .setParameter(CIRCLE, circle)
                .getResultList();
    }

    /**
     * The next entries of features of the Circle, by their ID.
     *
     * @param circle  The Circle
     * @param afterId The last ID of the batch before
     * @param limit   How many at most
     * @return The entries
     */
    public List<EntryEntity> findEntries(final CircleEntity circle, final long afterId, final int limit) {
        return entityManager.createQuery("select e from EntryEntity e where e.circleFeature.circle = :circle and e.id > :after order by e.id asc", EntryEntity.class)
                .setParameter(CIRCLE, circle)
                .setParameter("after", afterId)
                .setMaxResults(limit)
                .getResultList();
    }

    /**
     * The kinds of one feature of a Circle which are removed when their author leaves.
     *
     * @param circleFeature The feature of the Circle
     * @param kinds         The names of the kinds which declare {@code leave: remove}
     */
    public record LeavingKinds(CircleFeatureEntity circleFeature, Set<String> kinds) {
    }

    /**
     * The next entries of the kinds which are removed when their author leaves, by their ID, but only those whose
     * owner tag is none of the given ones (of the Trustees): the author of such an entry is not a Trustee, as far as
     * the tag tells, and is confirmed by opening it. Without a lock mode: the caller holds the lock of the Circle.
     *
     * @param leaving The features of the Circle with their kinds which are removed
     * @param tags    The owner tags of the Trustees, with the current and the retiring secret
     * @param afterId The last ID of the batch before
     * @param limit   How many at most
     * @return The entries, with their Metadata
     */
    public List<EntryEntity> findLeaveCandidates(final List<LeavingKinds> leaving, final Set<String> tags, final long afterId, final int limit) {
        final StringBuilder jpql = new StringBuilder("select e from EntryEntity e join fetch e.metadata join fetch e.circleFeature where e.id > :after and e.ownerTag not in :tags and (");
        for (int i = 0; i < leaving.size(); i++) {
            jpql.append((i > 0) ? " or " : "").append("(e.circleFeature = :feature").append(i).append(" and e.kind in :kinds").append(i).append(')');
        }
        final TypedQuery<EntryEntity> query = entityManager.createQuery(jpql.append(") order by e.id asc").toString(), EntryEntity.class)
                .setParameter("after", afterId)
                .setParameter("tags", tags);
        int index = 0;
        for (final LeavingKinds feature : leaving) {
            query.setParameter("feature" + index, feature.circleFeature()).setParameter("kinds" + index, feature.kinds());
            index++;
        }
        return query.setMaxResults(limit).getResultList();
    }

    /**
     * The next Data Objects on a Circle Secret, by their content row.
     *
     * @param key   The key row of the secret
     * @param limit How many at most
     * @return Internal IDs of the content rows
     */
    public List<Long> findDataOnKey(final KeyEntity key, final int limit) {
        // Content which failed its check can't be re-encrypted, so it isn't tried again.
        return entityManager.createQuery("select d.id from DataEntity d where d.key = :key and d.sanityStatus <> :failed order by d.id asc", Long.class)
                .setParameter(KEY, key)
                .setParameter(FAILED, SanityStatus.FAILED)
                .setMaxResults(limit)
                .getResultList();
    }

    /**
     * Marks the content as failed, if it is still the content which failed:
     * on the retiring secret, and with the checksum it had then. What an
     * upload wrote into the row meanwhile is another content, also if the
     * upload began before the rotation did and wrote the retiring secret.
     * A row which is marked FAILED already is not marked again, so the first
     * mark and its date stay, and the change into FAILED is told once.
     *
     * @param dataId   Internal ID of the content row
     * @param key      The key row of the retiring secret
     * @param checksum The stored checksum of the content which failed
     * @return True if the row was marked, false if it has other content by now, is gone, or was FAILED already
     */
    public boolean markFailedOnKey(final long dataId, final KeyEntity key, final String checksum) {
        final int updated = entityManager.createNamedQuery("data.updateSanityStatusIfKeyAndChecksum")
                .setParameter("id", dataId)
                .setParameter(STATUS, SanityStatus.FAILED)
                .setParameter("checked", Utilities.newDate())
                .setParameter(KEY, key)
                .setParameter("checksum", checksum)
                .setParameter(FAILED, SanityStatus.FAILED)
                .executeUpdate();

        return updated > 0;
    }

    /** Whether the content is marked FAILED, as it is committed: for a caller which holds its row. */
    public boolean isFailed(final long dataId) {
        return entityManager.createQuery("select count(d.id) from DataEntity d where d.id = :id and d.sanityStatus = :failed", Long.class)
                .setParameter("id", dataId)
                .setParameter(FAILED, SanityStatus.FAILED)
                .getSingleResult() > 0;
    }

    public long countDataOnKey(final KeyEntity key) {
        return entityManager.createQuery("select count(d.id) from DataEntity d where d.key = :key", Long.class)
                .setParameter(KEY, key)
                .getSingleResult();
    }

    /**
     * The objects on each of the secrets, counted by one statement: an object which the rotation moves from one
     * secret to the other meanwhile is counted once, on one of them.
     *
     * @param keys The secrets
     * @return The number of objects by the ID of the secret; a secret with none is not in it
     */
    public Map<Long, Long> countDataOnKeys(final Collection<KeyEntity> keys) {
        final Map<Long, Long> counts = HashMap.newHashMap(keys.size());
        if (!keys.isEmpty()) {
            final List<Object[]> rows = entityManager.createQuery("select d.key.id, count(d.id) from DataEntity d where d.key in :keys group by d.key.id", Object[].class)
                    .setParameter("keys", keys)
                    .getResultList();
            for (final Object[] row : rows) {
                counts.put((Long) row[0], (Long) row[1]);
            }
        }

        return counts;
    }

    /**
     * The objects on the secret which failed their check.
     *
     * @param key The secret
     * @return The number of objects
     */
    public long countFailedOnKey(final KeyEntity key) {
        return entityManager.createQuery("select count(d.id) from DataEntity d where d.key = :key and d.sanityStatus = :failed", Long.class)
                .setParameter(KEY, key)
                .setParameter(FAILED, SanityStatus.FAILED)
                .getSingleResult();
    }

    /**
     * Locks the key row of a retiring Circle Secret, unless another transaction holds it: a write which put a row
     * on the secret holds a key share of the key row until it commits (PostgreSQL's foreign key check), and the
     * end of the rotation doesn't wait for it. It must be {@code FOR UPDATE}: a key share is a lock which only
     * {@code FOR UPDATE} conflicts with, so {@code FOR NO KEY UPDATE} would not skip the row, and the delete
     * of the key would wait for the write.
     *
     * @param keyId The key row
     * @return True if the row is locked by this transaction, false if another transaction holds it
     */
    public boolean lockKeyUnlessHeld(final long keyId) {
        return !entityManager.createNativeQuery("SELECT id FROM eds_keys WHERE id = ? FOR UPDATE SKIP LOCKED")
                .setParameter(1, keyId)
                .getResultList()
                .isEmpty();
    }

    /**
     * Deletes the row of a retired Circle Secret; with it go pending
     * invitations which were sealed with it (by the database). It fails if
     * content was written with it meanwhile.
     *
     * @param keyId The key row
     */
    public void deleteKey(final long keyId) {
        entityManager.createQuery("delete from KeyEntity k where k.id = :id")
                .setParameter("id", keyId)
                .executeUpdate();
    }

    /**
     * The external ID of the Data Object of a content row.
     *
     * @param id Internal ID of the content row
     * @return The Data Object's external ID
     */
    public String findObjectId(final long id) {
        return entityManager.createQuery("select d.metadata.externalId from DataEntity d where d.id = :id", String.class)
                .setParameter("id", id)
                .getSingleResult();
    }
}
