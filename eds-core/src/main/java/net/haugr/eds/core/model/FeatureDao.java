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

import net.haugr.eds.core.features.EntryQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayList;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import org.hibernate.jpa.HibernateHints;

/**
 * <p>Data access for the features (FEATURES.md): the features a stone offers, the
 * features of a Circle, and their entries.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class FeatureDao extends DataDao {

    // Every query of entries reads their Metadata and feature in the same
    // statement: read one by one afterwards, an entry which was removed
    // meanwhile would have lost them (EntityNotFoundException).
    private static final String FROM_ENTRIES = " from EntryEntity e join fetch e.metadata join fetch e.circleFeature";
    private static final String ENTRIES = "select e" + FROM_ENTRIES;
    private static final String OF_FEATURE = " where e.circleFeature = :feature";
    private static final String ENTRIES_OF_FEATURE = ENTRIES + OF_FEATURE;
    // The external ID of what an entry is about is read with the entry too, as afterwards it could be gone. An entry about nothing is there as well.
    private static final String ENTRIES_WITH_ABOUT = "select e, am.externalId" + FROM_ENTRIES + " left join EntryEntity a on a.id = e.aboutId left join a.metadata am";
    // Entries and their content as they are at one moment, in one statement, which sees one snapshot of the database: it chooses the
    // entries (the conditions and the order come between the two texts, the order again at the end), measures the stored length of
    // their content (the sum of the part_length column, as it is for the stored bytes of a Circle), and reads both. The left join
    // gives the content only while the sum is within the bound.
    private static final String CHOSEN = "with page as (select e.id as entryId, e.metadata.id as objectId from EntryEntity e";
    private static final String WITH_CONTENT = """
             limit :limit),
            total as (select coalesce(sum(p.length), 0) as stored
                      from DataEntity x join x.parts p where x.metadata.id in (select q.objectId from page q))
            select t.stored, e, am.externalId, d
            from page q
            join EntryEntity e on e.id = q.entryId
            join fetch e.metadata
            join fetch e.circleFeature
            cross join total t
            left join EntryEntity a on a.id = e.aboutId
            left join a.metadata am
            left join DataEntity d on d.metadata.id = q.objectId and t.stored <= :maximum
            left join fetch d.parts""";
    private static final String FIND_OWN_ENTRY = ENTRIES_OF_FEATURE + " and e.kind = :kind and e.ownerTag in :owners order by e.position desc";
    private static final String FIND_OWN_ENTRY_ABOUT = ENTRIES_OF_FEATURE + " and e.kind = :kind and e.ownerTag in :owners and e.aboutId = :about order by e.position desc";
    private static final String BY_EXTERNAL_ID = " and e.metadata.externalId = :id";
    private static final String FEATURE = "feature";
    private static final String ABOUT = "about";
    /** The most ids in one statement, so the bind parameters of a statement are never near the limit of a database. */
    private static final int BATCH = 500;
    private static final String IDS = "ids";
    // The statements which delete the rows of entries, once for all the entries of a feature and once for the entries of a list of IDs: constants.
    private static final String OBJECTS_OF_FEATURE = "SELECT metadata_id FROM eds_entries WHERE circle_feature_id = :ids";
    private static final String OBJECTS_OF_ENTRIES = "SELECT metadata_id FROM eds_entries WHERE id IN (:ids)";
    private static final String LOCKED_IN_ORDER = ") ORDER BY id FOR UPDATE";
    private static final String SUM_OF_PARTS = "SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data d JOIN eds_data_parts p ON p.data_id = d.id WHERE d.metadata_id IN (";
    private static final Rows ROWS_OF_FEATURE = new Rows(
            "SELECT id, metadata_id FROM eds_entries WHERE circle_feature_id = :ids",
            "SELECT id FROM eds_data WHERE metadata_id IN (" + OBJECTS_OF_FEATURE + LOCKED_IN_ORDER,
            "SELECT id FROM eds_metadata WHERE id IN (" + OBJECTS_OF_FEATURE + LOCKED_IN_ORDER,
            SUM_OF_PARTS + OBJECTS_OF_FEATURE + ")",
            "DELETE FROM eds_data WHERE metadata_id IN (" + OBJECTS_OF_FEATURE + ")",
            "DELETE FROM eds_metadata WHERE id IN (" + OBJECTS_OF_FEATURE + ")");
    private static final Rows ROWS_OF_ENTRIES = new Rows(
            "SELECT id, metadata_id FROM eds_entries WHERE id IN (:ids)",
            "SELECT id FROM eds_data WHERE metadata_id IN (" + OBJECTS_OF_ENTRIES + LOCKED_IN_ORDER,
            "SELECT id FROM eds_metadata WHERE id IN (" + OBJECTS_OF_ENTRIES + LOCKED_IN_ORDER,
            SUM_OF_PARTS + OBJECTS_OF_ENTRIES + ")",
            "DELETE FROM eds_data WHERE metadata_id IN (" + OBJECTS_OF_ENTRIES + ")",
            "DELETE FROM eds_metadata WHERE id IN (" + OBJECTS_OF_ENTRIES + ")");

    /** The statements of {@link #deleteRows}, in the order they are run. */
    private record Rows(String keys, String lockContent, String lockMetadata, String sum, String deleteContent, String deleteMetadata) {
    }

    public FeatureDao(final EntityManager entityManager) {
        super(entityManager);
    }

    // =========================================================================
    // The features of the stone
    // =========================================================================

    public List<FeatureEntity> findFeatures() {
        return entityManager.createQuery("select t from FeatureEntity t order by t.name asc", FeatureEntity.class).getResultList();
    }

    public FeatureEntity findFeature(final String name) {
        return first(entityManager.createQuery("select t from FeatureEntity t where t.name = :name", FeatureEntity.class)
                .setParameter("name", name));
    }

    public long countCirclesUsing(final FeatureEntity feature) {
        return entityManager.createQuery("select count(c.id) from CircleFeatureEntity c where c.feature = :feature", Long.class)
                .setParameter(FEATURE, feature)
                .getSingleResult();
    }

    // =========================================================================
    // The features of a Circle
    // =========================================================================

    public List<CircleFeatureEntity> findCircleFeatures(final CircleEntity circle) {
        return entityManager.createQuery("select c from CircleFeatureEntity c where c.circle = :circle order by c.feature.name asc", CircleFeatureEntity.class)
                .setParameter("circle", circle)
                .getResultList();
    }

    public CircleFeatureEntity findCircleFeature(final CircleEntity circle, final String feature) {
        return first(entityManager.createQuery("select c from CircleFeatureEntity c where c.circle = :circle and c.feature.name = :feature", CircleFeatureEntity.class)
                .setParameter("circle", circle)
                .setParameter(FEATURE, feature));
    }

    /**
     * The feature whose entries are kept in the given folder.
     *
     * @param folderId Internal ID of a folder
     * @return The feature of the Circle, or null if it isn't a feature's folder
     */
    public CircleFeatureEntity findCircleFeatureByFolder(final Long folderId) {
        return first(entityManager.createQuery("select c from CircleFeatureEntity c where c.folderId = :folder", CircleFeatureEntity.class)
                .setParameter("folder", folderId));
    }

    // =========================================================================
    // Entries
    // =========================================================================

    public EntryEntity findEntry(final CircleFeatureEntity circleFeature, final String externalId) {
        return findEntry(circleFeature, externalId, Map.of());
    }

    /**
     * An entry by its external ID, without the entries which are past their age.
     *
     * @param circleFeature The feature of the Circle
     * @param externalId    External ID of the entry
     * @param cutoffs       For each kind which is kept up to an age, the time before which its entries are expired; empty for none
     * @return The entry, or null if there is none, or it is expired
     */
    public EntryEntity findEntry(final CircleFeatureEntity circleFeature, final String externalId, final Map<String, LocalDateTime> cutoffs) {
        final StringBuilder jpql = new StringBuilder(ENTRIES_OF_FEATURE).append(BY_EXTERNAL_ID);
        notExpired(jpql, cutoffs);
        final TypedQuery<EntryEntity> query = entityManager.createQuery(jpql.toString(), EntryEntity.class)
                .setParameter(FEATURE, circleFeature)
                .setParameter("id", externalId);
        bind(query, cutoffs);

        return first(query);
    }

    public EntryEntity findEntryById(final Long id) {
        return (id != null) ? entityManager.find(EntryEntity.class, id) : null;
    }

    /**
     * The external IDs of the entries of the given internal IDs, in one
     * query.
     *
     * @param ids Internal IDs of entries
     * @return The external ID of each entry found, by its internal ID
     */
    public Map<Long, String> findEntryExternalIds(final Collection<Long> ids) {
        final Map<Long, String> found = HashMap.newHashMap(ids.size());
        if (!ids.isEmpty()) {
            for (final Object[] row : entityManager.createQuery("select e.id, e.metadata.externalId from EntryEntity e where e.id in :ids", Object[].class)
                    .setParameter("ids", ids)
                    .getResultList()) {
                found.put((Long) row[0], (String) row[1]);
            }
        }
        return found;
    }

    public EntryEntity findEntryByMetadata(final MetadataEntity metadata) {
        return first(entityManager.createQuery(ENTRIES + " where e.metadata = :metadata", EntryEntity.class)
                .setParameter("metadata", metadata));
    }

    /**
     * The entry of a kind which a Member wrote, for the kinds which keep
     * one per Member, or one per Member about each entry.
     *
     * @param circleFeature The feature of the Circle
     * @param kind       The kind
     * @param ownerTags  The owner tags of the Member: one, and while the Circle
     *                   Secret is rotated also the one of the retiring secret
     * @param aboutId    Internal ID of the entry it is about, or null for any
     * @return The entry, or null if the Member has none
     */
    public EntryEntity findOwnEntry(final CircleFeatureEntity circleFeature, final String kind, final Collection<String> ownerTags, final Long aboutId) {
        final TypedQuery<EntryEntity> query = entityManager.createQuery((aboutId != null) ? FIND_OWN_ENTRY_ABOUT : FIND_OWN_ENTRY, EntryEntity.class)
                .setParameter(FEATURE, circleFeature)
                .setParameter("kind", kind)
                .setParameter("owners", ownerTags);
        if (aboutId != null) {
            query.setParameter(ABOUT, aboutId);
        }

        return first(query);
    }

    /**
     * Entries, what they are about and their content, all as it was at one moment; none of it if the content is more than was asked for.
     *
     * @param entries The entries, in their order
     * @param abouts  The external ID of what each is about, by the internal ID of that; none for an entry about nothing, or about one which isn't there
     * @param content The content of each which has any, by the internal ID of its Metadata
     * @param stored  The stored length of all the content together, also if it was not read
     */
    public record EntriesWithContent(List<EntryEntity> entries, Map<Long, String> abouts, Map<Long, DataEntity> content, long stored) {
    }

    /**
     * An entry by its external ID, as {@link #findEntry}, with its content: both as they were at one moment, whatever is
     * written meanwhile. The stored length of the content is measured by the same statement, which reads the content only if
     * it is within the bound. Everything is read only: see {@link #letGo}.
     *
     * @param circleFeature The feature of the Circle
     * @param externalId    External ID of the entry
     * @param cutoffs       For each kind which is kept up to an age, the time before which its entries are expired; empty for none
     * @param maximum       The most stored bytes of content to read
     * @return The entry with its content, or none if there is none, or it is expired, or its content is over the bound
     */
    public EntriesWithContent findEntryWithContent(final CircleFeatureEntity circleFeature, final String externalId, final Map<String, LocalDateTime> cutoffs,
                                                   final long maximum) {
        final StringBuilder jpql = new StringBuilder(CHOSEN).append(OF_FEATURE).append(BY_EXTERNAL_ID);
        notExpired(jpql, cutoffs);
        // There is one entry at most; a limit in a query within a query needs an order.
        final TypedQuery<Object[]> query = entityManager.createQuery(jpql.append(" order by e.id").append(WITH_CONTENT).toString(), Object[].class)
                .setParameter(FEATURE, circleFeature)
                .setParameter("id", externalId);
        bind(query, cutoffs);

        return withContent(query, 1, maximum);
    }

    /**
     * A page of the entries of a feature in a Circle, as {@link #findEntries}, with their content: both as they were at one
     * moment, whatever is written meanwhile. The stored length of all the content together is measured by the same
     * statement, which reads the content only if the length is within the bound. Everything is read only: see {@link #letGo}.
     *
     * @param circleFeature The feature of the Circle
     * @param filter        The kind, name, positions and order asked for
     * @param aboutId       Only entries about this entry (internal ID), or null
     * @param limit         The most entries to return
     * @param cutoffs       For each kind which is kept up to an age, the time before which its entries are expired and not given; empty for none
     * @param maximum       The most stored bytes of content to read
     * @return The entries with their content, or none if the content of the page is over the bound
     */
    public EntriesWithContent findEntryPage(final CircleFeatureEntity circleFeature, final EntryQuery filter, final Long aboutId, final int limit,
                                            final Map<String, LocalDateTime> cutoffs, final long maximum) {
        final String order = order(filter);
        final StringBuilder jpql = new StringBuilder(CHOSEN).append(conditions(filter, aboutId, cutoffs)).append(order).append(WITH_CONTENT).append(order);
        final TypedQuery<Object[]> query = entityManager.createQuery(jpql.toString(), Object[].class);
        bind(query, circleFeature, filter, aboutId, cutoffs);

        return withContent(query, limit, maximum);
    }

    private EntriesWithContent withContent(final TypedQuery<Object[]> query, final int limit, final long maximum) {
        // A row for each part of a content, all with the same entry and content; the parts are put together by Hibernate.
        final Map<Long, EntryEntity> entries = new LinkedHashMap<>();
        final Map<Long, String> abouts = new HashMap<>();
        final Map<Long, DataEntity> content = new HashMap<>();
        long stored = 0;
        for (final Object[] row : query
                .setParameter("limit", limit)
                .setParameter("maximum", maximum)
                .setHint(HibernateHints.HINT_READ_ONLY, true)
                .getResultList()) {
            stored = ((Number) row[0]).longValue();
            final EntryEntity entry = (EntryEntity) row[1];
            entries.putIfAbsent(entry.getId(), entry);
            if (row[2] instanceof String about) {
                abouts.put(entry.getAboutId(), about);
            }
            if (row[3] instanceof DataEntity data) {
                content.put(entry.getMetadata().getId(), data);
            }
        }
        final EntriesWithContent found = new EntriesWithContent(List.copyOf(entries.values()), abouts, content, stored);
        if (stored > maximum) {
            // Else the entries of a later look would be these, and not as they are stored then.
            letGo(found);
        }

        return (stored > maximum) ? new EntriesWithContent(List.of(), Map.of(), Map.of(), stored) : found;
    }

    /**
     * Takes entries which were read with their content out of the persistence context, with their Metadata: they were read
     * only, which saves a second copy of the content, and a change of one which stayed would not be written, without a word.
     * The type of the Data Object and the row of the key which came along stay, read only; nothing writes them with entries.
     *
     * @param found The entries, which have no change which isn't written yet
     */
    public void letGo(final EntriesWithContent found) {
        detach(found.content().values());
        detach(found.entries());
        detach(found.entries().stream().map(EntryEntity::getMetadata).toList());
    }

    /**
     * Entries which were read without their content, and what they are about, as both were at one moment.
     *
     * @param entries The entries, in their order
     * @param abouts  The external ID of what each is about, as in {@link EntriesWithContent}
     */
    public record EntriesWithoutContent(List<EntryEntity> entries, Map<Long, String> abouts) {
    }

    /**
     * A page of the entries of a feature in a Circle, without their content.
     *
     * @param circleFeature The feature of the Circle
     * @param filter     The kind, name, positions and order asked for
     * @param aboutId    Only entries about this entry (internal ID), or null
     * @param limit      The most entries to return
     * @param cutoffs    For each kind which is kept up to an age, the time before which its entries are expired and not given; empty for none
     * @return The entries, and what they are about
     */
    public EntriesWithoutContent findEntries(final CircleFeatureEntity circleFeature, final EntryQuery filter, final Long aboutId, final int limit, final Map<String, LocalDateTime> cutoffs) {
        final StringBuilder jpql = new StringBuilder(ENTRIES_WITH_ABOUT).append(conditions(filter, aboutId, cutoffs)).append(order(filter));
        final TypedQuery<Object[]> query = entityManager.createQuery(jpql.toString(), Object[].class);
        bind(query, circleFeature, filter, aboutId, cutoffs);

        final List<EntryEntity> entries = new ArrayList<>();
        final Map<Long, String> abouts = new HashMap<>();
        for (final Object[] row : query.setMaxResults(limit).getResultList()) {
            final EntryEntity entry = (EntryEntity) row[0];
            entries.add(entry);
            if (row[1] instanceof String about) {
                abouts.put(entry.getAboutId(), about);
            }
        }

        return new EntriesWithoutContent(entries, abouts);
    }

    /** What a page of entries is chosen by; {@link #bind(TypedQuery, CircleFeatureEntity, EntryQuery, Long, Map)} gives the values. */
    private static String conditions(final EntryQuery filter, final Long aboutId, final Map<String, LocalDateTime> cutoffs) {
        final StringBuilder jpql = new StringBuilder(OF_FEATURE);
        if (filter.kind() != null) {
            jpql.append(" and e.kind = :kind");
        }
        if (aboutId != null) {
            jpql.append(" and e.aboutId = :about");
        }
        if (filter.namePrefix() != null) {
            jpql.append(" and e.metadata.name like :name escape '!'");
        }
        if (filter.after() != null) {
            jpql.append(" and e.position > :after");
        }
        if (filter.before() != null) {
            jpql.append(" and e.position < :before");
        }
        notExpired(jpql, cutoffs);

        return jpql.toString();
    }

    private static String order(final EntryQuery filter) {
        return " order by e.position " + (filter.oldestFirst() ? "asc" : "desc");
    }

    private static void bind(final TypedQuery<?> query, final CircleFeatureEntity circleFeature, final EntryQuery filter, final Long aboutId,
                             final Map<String, LocalDateTime> cutoffs) {
        query.setParameter(FEATURE, circleFeature);
        if (filter.kind() != null) {
            query.setParameter("kind", filter.kind());
        }
        if (aboutId != null) {
            query.setParameter(ABOUT, aboutId);
        }
        if (filter.namePrefix() != null) {
            query.setParameter("name", filter.namePrefix().replace("!", "!!").replace("%", "!%").replace("_", "!_") + '%');
        }
        if (filter.after() != null) {
            query.setParameter("after", filter.after());
        }
        if (filter.before() != null) {
            query.setParameter("before", filter.before());
        }
        bind(query, cutoffs);
    }

    /**
     * Counts the entries of a feature, without those which are past their age.
     *
     * @param circleFeature The feature of the Circle
     * @param kind          Only this kind, or null
     * @param after         Only entries after this position, or null
     * @param cutoffs       For each kind which is kept up to an age, the time before which its entries are expired; empty for none
     * @return The number of entries
     */
    public long countEntries(final CircleFeatureEntity circleFeature, final String kind, final Long after, final Map<String, LocalDateTime> cutoffs) {
        final StringBuilder jpql = new StringBuilder("select count(e.id) from EntryEntity e where e.circleFeature = :feature");
        if (kind != null) {
            jpql.append(" and e.kind = :kind");
        }
        if (after != null) {
            jpql.append(" and e.position > :after");
        }
        notExpired(jpql, cutoffs);
        final TypedQuery<Long> query = entityManager.createQuery(jpql.toString(), Long.class).setParameter(FEATURE, circleFeature);
        if (kind != null) {
            query.setParameter("kind", kind);
        }
        if (after != null) {
            query.setParameter("after", after);
        }
        bind(query, cutoffs);

        return query.getSingleResult();
    }

    public List<EntryEntity> findEntriesOlderThan(final CircleFeatureEntity circleFeature, final String kind, final LocalDateTime before) {
        return entityManager.createQuery(ENTRIES_OF_FEATURE + " and e.kind = :kind and e.added < :before order by e.position", EntryEntity.class)
                .setParameter(FEATURE, circleFeature)
                .setParameter("kind", kind)
                .setParameter("before", before)
                .getResultList();
    }

    /**
     * The entries of a kind beyond the newest ones.
     *
     * @param circleFeature The feature of the Circle
     * @param kind       The kind
     * @param keep       The number of the newest entries to pass over
     * @return The older entries
     */
    public List<EntryEntity> findEntriesBeyond(final CircleFeatureEntity circleFeature, final String kind, final int keep) {
        return entityManager.createQuery(ENTRIES_OF_FEATURE + " and e.kind = :kind order by e.position desc", EntryEntity.class)
                .setParameter(FEATURE, circleFeature)
                .setParameter("kind", kind)
                .setFirstResult(keep)
                .getResultList();
    }

    /**
     * The entries about any of the given entries, in as few queries as the ids need.
     *
     * @param entryIds Internal IDs of entries
     * @return The entries about them
     */
    public List<EntryEntity> findEntriesAboutAny(final List<Long> entryIds) {
        final List<EntryEntity> found = new ArrayList<>();
        for (int from = 0; from < entryIds.size(); from += BATCH) {
            found.addAll(entityManager.createQuery(ENTRIES + " where e.aboutId in :ids", EntryEntity.class)
                    .setParameter(IDS, entryIds.subList(from, Math.min(entryIds.size(), from + BATCH)))
                    .getResultList());
        }

        return found;
    }

    /**
     * Whether an entry is past its age.
     *
     * @param circleFeature The feature of the Circle
     * @param cutoffs       For each kind which is kept up to an age, the time before which its entries are expired
     * @return True if there is an expired entry
     */
    public boolean existsExpired(final CircleFeatureEntity circleFeature, final Map<String, LocalDateTime> cutoffs) {
        if (cutoffs.isEmpty()) {
            return false;
        }
        final StringBuilder jpql = new StringBuilder("select e.id from EntryEntity e where e.circleFeature = :feature and (");
        terms(jpql, cutoffs);
        final TypedQuery<Long> query = entityManager.createQuery(jpql.append(')').toString(), Long.class)
                .setParameter(FEATURE, circleFeature);
        bind(query, cutoffs);

        return !query.setMaxResults(1).getResultList().isEmpty();
    }

    /**
     * Deletes all entries of a feature with their content, in the same statements whatever their number: the
     * rows of their content and Data Objects are locked in the order of the locks, the stored bytes of the Circle
     * are taken down by the sum of their parts, and the rows go (the database deletes the entries with their Data
     * Objects). No entity is loaded.
     *
     * @param circleFeature The feature of the Circle
     */
    public void deleteEntriesOf(final CircleFeatureEntity circleFeature) {
        guarded("deleteEntriesOf");
        deleteRows(circleFeature.getCircle().getId(), ROWS_OF_FEATURE, circleFeature.getId());
    }

    /**
     * Deletes the given entries with their content, in the same statements for each batch of them, as
     * {@link #deleteEntriesOf}.
     *
     * @param entries The entries, with their Metadata
     */
    public void deleteEntries(final List<EntryEntity> entries) {
        guarded("deleteEntries");
        // The stored bytes are held until the last batch: written after each, the row of the Circle's storage would be held
        // while the next batch locks its content rows, which is the order of the locks the wrong way round.
        holdStoredBytes();
        for (int from = 0; from < entries.size(); from += BATCH) {
            final List<EntryEntity> batch = entries.subList(from, Math.min(entries.size(), from + BATCH));
            deleteRows(batch.getFirst().getMetadata().getCircle().getId(), ROWS_OF_ENTRIES, batch.stream().map(EntryEntity::getId).toList());
        }
        writeStoredBytes();
    }

    // The content rows are locked first and the rows of the Data Objects next, each in the order of their IDs (the
    // rotation of the Circle Secret holds a content row while it replaces its parts); the stored bytes follow, and the
    // rows are deleted last (PLAN.md, The order of the locks).
    private void deleteRows(final long circleId, final Rows rows, final Object ids) {
        guarded("deleteRows");
        entityManager.flush();
        final List<?> content = entityManager.createNativeQuery(rows.lockContent())
                .setParameter(IDS, ids)
                .getResultList();
        // A managed instance of a content row would re-persist its Metadata on a flush, via its cascade: they go first.
        for (final Object id : content) {
            entityManager.detach(entityManager.getReference(DataEntity.class, ((Number) id).longValue()));
        }
        final int objects = entityManager.createNativeQuery(rows.lockMetadata())
                .setParameter(IDS, ids)
                .getResultList()
                .size();
        // Whatever of them the persistence context holds is let go of: it would be written again, or name what is gone, at the next flush.
        // getReference doesn't load them.
        for (final Object row : entityManager.createNativeQuery(rows.keys())
                .setParameter(IDS, ids)
                .getResultList()) {
            final Object[] keys = (Object[]) row;
            entityManager.detach(entityManager.getReference(EntryEntity.class, ((Number) keys[0]).longValue()));
            entityManager.detach(entityManager.getReference(MetadataEntity.class, ((Number) keys[1]).longValue()));
        }
        final long stored = ((Number) entityManager.createNativeQuery(rows.sum())
                .setParameter(IDS, ids)
                .getSingleResult()).longValue();
        changeStoredBytes(circleId, -stored);
        changeObjects(circleId, -objects);
        entityManager.createNativeQuery(rows.deleteContent())
                .setParameter(IDS, ids)
                .executeUpdate();
        entityManager.createNativeQuery(rows.deleteMetadata())
                .setParameter(IDS, ids)
                .executeUpdate();
    }

    /**
     * A page of a feature's folder, without the entries which are past their age (and, unless asked for, the hidden names).
     *
     * @param member        The requesting Member
     * @param folderId      The folder of the feature
     * @param includeHidden True to list names starting with a dot too
     * @param cutoffs       For each kind which is kept up to an age, the time before which its entries are expired
     * @param pageNumber    Page number, from 1
     * @param pageSize      Page size
     * @return The page
     */
    public List<MetadataEntity> findFolderPageWithoutExpired(final MemberEntity member, final Long folderId, final boolean includeHidden,
                                                             final Map<String, LocalDateTime> cutoffs, final int pageNumber, final int pageSize) {
        final long firstResult = ((long) pageNumber - 1) * pageSize;
        if (firstResult > Integer.MAX_VALUE) {
            return List.of();
        }
        final StringBuilder jpql = new StringBuilder("select m from MetadataEntity m, TrusteeEntity t where m.circle.id = t.circle.id and t.member = :member")
                .append(" and m.parentId = :parentId and m.id <> m.parentId");
        withoutExpired(jpql, includeHidden, cutoffs);
        final TypedQuery<MetadataEntity> query = entityManager.createQuery(jpql.append(" order by m.id desc").toString(), MetadataEntity.class)
                .setParameter(MEMBER, member)
                .setParameter(PARENT_ID, folderId)
                .setMaxResults(pageSize)
                .setFirstResult((int) firstResult);
        bind(query, cutoffs);
        final List<MetadataEntity> found = findList(query);
        if (!found.isEmpty()) {
            // A folder is in one Circle, so is its content.
            verifyMembership(member.getId(), found.getFirst().getCircle().getId());
        }

        return found;
    }

    /**
     * Counts what {@link #findFolderPageWithoutExpired} lists.
     *
     * @param folderId      The folder of the feature
     * @param includeHidden True to count names starting with a dot too
     * @param cutoffs       For each kind which is kept up to an age, the time before which its entries are expired
     * @return The number of entries
     */
    public long countFolderWithoutExpired(final Long folderId, final boolean includeHidden, final Map<String, LocalDateTime> cutoffs) {
        final StringBuilder jpql = new StringBuilder("select count(m.id) from MetadataEntity m where m.parentId = :parentId and m.id <> m.parentId");
        withoutExpired(jpql, includeHidden, cutoffs);
        final TypedQuery<Long> query = entityManager.createQuery(jpql.toString(), Long.class).setParameter(PARENT_ID, folderId);
        bind(query, cutoffs);

        return query.getSingleResult();
    }

    private static void withoutExpired(final StringBuilder jpql, final boolean includeHidden, final Map<String, LocalDateTime> cutoffs) {
        if (!includeHidden) {
            jpql.append(" and m.name not like '.%'");
        }
        jpql.append(" and not exists (select e.id from EntryEntity e where e.metadata = m and (");
        terms(jpql, cutoffs);
        jpql.append("))");
    }

    // The entries which are past their age: of a kind, and added before the time of the kind.
    private static void terms(final StringBuilder jpql, final Map<String, LocalDateTime> cutoffs) {
        for (int i = 0; i < cutoffs.size(); i++) {
            jpql.append((i > 0) ? " or " : "").append("(e.kind = :kind").append(i).append(" and e.added < :cutoff").append(i).append(')');
        }
    }

    private static void notExpired(final StringBuilder jpql, final Map<String, LocalDateTime> cutoffs) {
        if (!cutoffs.isEmpty()) {
            jpql.append(" and not (");
            terms(jpql, cutoffs);
            jpql.append(')');
        }
    }

    private static void bind(final TypedQuery<?> query, final Map<String, LocalDateTime> cutoffs) {
        int i = 0;
        for (final Map.Entry<String, LocalDateTime> cutoff : cutoffs.entrySet()) {
            query.setParameter("kind" + i, cutoff.getKey());
            query.setParameter("cutoff" + i, cutoff.getValue());
            i++;
        }
    }

    private static <T> T first(final TypedQuery<T> query) {
        final List<T> found = query.setMaxResults(1).getResultList();
        return found.isEmpty() ? null : found.getFirst();
    }
}
