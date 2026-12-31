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

import java.util.EnumSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import jakarta.persistence.EntityManager;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.api.common.Utilities;
import java.sql.Connection;
import java.sql.SQLException;
import org.hibernate.Session;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Metadata;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;

/**
 * <p>Data Access Object functionality used explicitly for the fetching &amp;
 * processing of data.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.1
 */
public class DataDao extends CommonDao {

    private static final String METADATA = "metadata";
    // A Data Object as it is at one moment: its row, folder, thumbnail and content in one statement, which sees one snapshot of the
    // database, with the access of the Member. The content is joined twice: its length and first part always, all of it only up to the bound.
    private static final String WHOLE_OBJECT = """
            select m.parentId, m.name, m.nameKey, m.mediaType, f, n, c.id,
                   (select coalesce(sum(p.length), 0) from DataEntity e join e.parts p where e.id = c.id), h.bytes, d, c.checksum
            from MetadataEntity m
            join TrusteeEntity t on t.circle.id = m.circle.id and t.member = :member and t.trustLevel in :trustLevels
            join MetadataEntity f on f.id = m.parentId
            left join MetadataEntity n on n.parentId = m.id and n.type.name = 'thumbnail'
            left join DataEntity c on c.metadata.id = m.id
            left join c.parts h on h.start = 0
            left join DataEntity d on d.id = c.id
                and (select coalesce(sum(p.length), 0) from DataEntity e join e.parts p where e.id = d.id) <= :maxStored
            left join fetch d.parts
            where m.id = :id""";
    // What a folder lists: x is an object or folder in it.
    private static final String NOT_SWITCHED_OFF = "and not exists (select f.id from CircleFeatureEntity f where f.folderId = x.id and f.state = 'OFF')";
    static final String NOT_HIDDEN = "and x.name not like '.%'";
    private static final String CONDITION = "{condition}";
    // A page of a folder as it is at one moment: one statement, which sees one snapshot of the database, counts the folder, chooses the page by the
    // same condition, and reads the row, the length and first part of the content and the thumbnail of each on it. The count gives a row even for an empty page.
    // Anchor the count to the folder and the Member even for an empty page. The declaration used to calculate expiry must still
    // be the one in force at this statement. Its version alone need not change when the declaration is replaced.
    private static final String IN_FOLDER = """
            where x.parentId = :parentId and x.id <> x.parentId
              {condition}""";
    private static final String FOLDER_PAGE = """
            select a.total, m, n, c.id, (select coalesce(sum(p.length), 0) from DataEntity e join e.parts p where e.id = c.id), h.bytes
            from (select count(x.id) as total from MetadataEntity x
            """ + IN_FOLDER + """
            ) a
            join MetadataEntity o on o.id = :parentId
            join TrusteeEntity t on t.circle.id = o.circle.id and t.member = :member
            left join CircleFeatureEntity cf on cf.folderId = o.id
            left join cf.feature rule
            left join (select x.id as id from MetadataEntity x
            """ + IN_FOLDER + """

            order by x.id desc limit :size offset :offset) b on 1 = 1
            left join MetadataEntity m on m.id = b.id
            left join MetadataEntity n on n.parentId = m.id and n.type.name = 'thumbnail'
            left join DataEntity c on c.metadata.id = m.id
            left join c.parts h on h.start = 0
            where (cf.id is null or cf.state <> 'OFF') and coalesce(rule.declaration, '') = :declaration
            order by m.id desc""";
    private static final String SELECT_FREE = "SELECT id FROM eds_data WHERE id = ? AND checksum = ? FOR UPDATE SKIP LOCKED";
    private static final String SELECT_FREE_NOT_FAILED = "SELECT id FROM eds_data WHERE id = ? AND checksum = ? AND sanity_status <> ? FOR UPDATE SKIP LOCKED";

    public DataDao(final EntityManager entityManager) {
        super(entityManager);
    }

    /**
     * Work with the JDBC Connection of the current transaction.
     *
     * @param <T> Result type
     */
    @FunctionalInterface
    public interface ConnectionWork<T> {

        T execute(Connection connection) throws SQLException;
    }

    /**
     * <p>Runs the given work with the JDBC Connection of the EntityManager's
     * current transaction, e.g. to stream the encrypted data with
     * {@link EncryptedDataStore}. Pending JPA changes are flushed first, so
     * the work sees them.</p>
     *
     * @param work The work
     * @param <T>  Result type
     * @return Result of the work
     */
    public <T> T withConnection(final ConnectionWork<T> work) {
        entityManager.flush();
        return entityManager.unwrap(Session.class).doReturningWork(work::execute);
    }

    /**
     * <p>The internal Id and the Key (Circle Secret version) of the content of
     * a Data Object, without reading the content itself, which may be large
     * (RUNTIME.md, "Parts").</p>
     *
     * @param metadata The Data Object
     * @return {@code [Long dataId, Long keyId]}, or null if it has no content
     */
    public Object[] findContentInfo(final MetadataEntity metadata) {
        final Query query = entityManager
                .createNamedQuery("data.findContentInfoByMetadata")
                .setParameter(METADATA, metadata);

        return findSingleRecord(query);
    }

    /**
     * The stored checksum of the content.
     *
     * @param dataId Internal Id of the content, which exists
     * @return The checksum, as it is stored
     */
    public String findChecksum(final long dataId) {
        return (String) entityManager.createNamedQuery("data.findChecksum").setParameter("id", dataId).getSingleResult();
    }

    /**
     * Sets the Key of the content, before its content is replaced by a
     * streamed write, without loading the old content.
     *
     * @param dataId Internal Id of the content
     * @param key    The Key (current Circle Secret)
     * @return How many rows were changed: 0 if the row is gone, 1 otherwise
     */
    public int updateContentKey(final long dataId, final KeyEntity key) {
        return entityManager.createNamedQuery("data.updateContentKey")
                .setParameter("id", dataId)
                .setParameter("key", key)
                .setParameter("status", SanityStatus.OK)
                .setParameter("checked", Utilities.newDate())
                .executeUpdate();
    }

    /**
     * Sets the Sanity status of the content, e.g. when a chunk fails its
     * check while it is streamed.
     *
     * @param dataId Internal Id of the content
     * @param status New status
     */
    private void updateSanityStatus(final long dataId, final SanityStatus status) {
        entityManager.createNamedQuery("data.updateSanityStatus")
                .setParameter("id", dataId)
                .setParameter("status", status)
                .setParameter("checked", Utilities.newDate())
                .executeUpdate();
    }

    /**
     * Saves the sanity status of the content, but only if the row of the
     * content is free: a read which finds an upload holding the row (a
     * replacement of the content, which writes the status itself) leaves it
     * and goes on at once, so a read never waits for a row, and a loop of
     * reads can't hold the connections of the pool behind a slow upload.
     * The status is kept for the next read. It is saved only for the content
     * which the verdict was made for, the one with the given checksum: a
     * replacement in between (which sets the status itself) is not marked
     * for the damage of the content before. A status of OK over a mark of
     * FAILED is wanted here (the fetch of a small object takes the mark
     * back, if the content is sound), so the status of the row is not asked,
     * with one exception: a row which is marked FAILED is not marked again, so
     * the change into FAILED is saved, and told, once.
     *
     * @param dataId   Internal Id of the content
     * @param status   New status
     * @param checksum The stored checksum of the content the verdict was made for, never null
     * @return True if it was saved, false if the row was held by another transaction, replaced or deleted, or was FAILED already and is to be marked FAILED
     */
    public boolean updateSanityStatusIfFree(final long dataId, final SanityStatus status, final String checksum) {
        guarded("updateSanityStatusIfFree");
        final boolean toFailed = (status == SanityStatus.FAILED);
        final Query select = entityManager.createNativeQuery(toFailed ? SELECT_FREE_NOT_FAILED : SELECT_FREE)
                .setParameter(1, dataId)
                .setParameter(2, checksum);
        if (toFailed) {
            select.setParameter(3, SanityStatus.FAILED.name());
        }
        final List<?> free = select.getResultList();
        if (free.isEmpty()) {
            return false;
        }
        updateSanityStatus(dataId, status);

        return true;
    }

    /**
     * Saves the verdict of the sanity job, and the date of its check, but only
     * if the row of the content is free, still has the content which was read,
     * and is not marked as FAILED: the job waits for no upload, and only a
     * replacement or a fetch takes a mark back.
     *
     * @param dataId   Internal Id of the content
     * @param status   The verdict
     * @param checksum The stored checksum of the content the verdict was made for, never null
     * @return True if it was saved, false if the row was held by another transaction, replaced, deleted, or marked as FAILED
     */
    public boolean updateSanityStatusIfFreeAndNotFailed(final long dataId, final SanityStatus status, final String checksum) {
        guarded("updateSanityStatusIfFreeAndNotFailed");
        final List<?> free = entityManager.createNativeQuery(SELECT_FREE_NOT_FAILED)
                .setParameter(1, dataId)
                .setParameter(2, checksum)
                .setParameter(3, SanityStatus.FAILED.name())
                .getResultList();
        final boolean saved = !free.isEmpty();
        if (saved) {
            updateSanityStatus(dataId, status);
        }

        return saved;
    }

    /**
     * Locks the content row until the end of the transaction, and tells the
     * secret it is on. Only the row of {@code eds_data} is locked: a locking
     * read of the entity would join its Data Object, key and Circle, and
     * some databases (H2) lock the rows of all of them. The rotation of the
     * Circle Secret holds it while it replaces the content and its secret,
     * so a copy which holds it reads the content with the secret it is on.
     *
     * @param id Internal ID of the content row
     * @return Key row of its secret, or null if the row is gone
     */
    public Long lockData(final long id) {
        guarded("lockData");
        final List<?> found = entityManager.createNativeQuery("SELECT key_id FROM eds_data WHERE id = ? FOR UPDATE")
                .setParameter(1, id)
                .getResultList();
        return found.isEmpty() ? null : ((Number) found.getFirst()).longValue();
    }

    /**
     * Locks the content rows of a Data Object and of its thumbnails, in the
     * order of their IDs, as the delete of its Circle takes them; a request
     * which replaces, moves or deletes the Data Object does so before it
     * changes anything, so two of them, or one and the delete of the Circle,
     * never hold one of the rows each while they wait for the other.
     *
     * @param metadata The Data Object
     */
    public void lockContentWithThumbnails(final MetadataEntity metadata) {
        guarded("lockContentWithThumbnails");
        // Find rows first, then lock them in ID order. In one statement, with "OR metadata_id IN (subquery)", the index of
        // metadata_id couldn't be used, and PostgreSQL read all content rows each time; and with "metadata_id IN (...) ORDER BY
        // id FOR UPDATE", H2 locks the rows in the order of that index, not of their IDs. A row which is gone when it is to be
        // locked may have been replaced by a new one, as an update with data does, while this request waited: that one is
        // looked for and locked too, as the content is locked before the Data Object.
        boolean complete;
        do {
            final List<Long> ids = new ArrayList<>();
            for (final Object id : entityManager.createNativeQuery("SELECT d.id FROM eds_data d WHERE d.metadata_id = ? "
                            + "UNION ALL SELECT d.id FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id "
                            + "JOIN eds_datatypes t ON t.id = m.datatype_id WHERE m.parent_id = ? AND t.datatype_name = 'thumbnail'")
                    .setParameter(1, metadata.getId())
                    .setParameter(2, metadata.getId())
                    .getResultList()) {
                ids.add(((Number) id).longValue());
            }
            ids.sort(null);
            complete = true;
            for (final Long id : ids) {
                final boolean gone = entityManager.createNativeQuery("SELECT id FROM eds_data WHERE id = ? FOR UPDATE")
                        .setParameter(1, id)
                        .getResultList().isEmpty();
                if (gone) {
                    complete = false;
                }
            }
        } while (!complete);
    }

    /**
     * Deletes the content of a Data Object, without loading it. The content
     * row goes before its parts, which the database deletes with it (a bulk
     * delete of the entity would take the parts first), as the rotation of
     * the Circle Secret holds the row while it replaces the parts.
     *
     * @param metadata The Data Object
     */
    public void deleteContent(final MetadataEntity metadata) {
        guarded("deleteContent");
        // A managed instance of the content (e.g. written earlier in the same
        // persistence context) would re-persist the Metadata on flush, via
        // its cascade, after the bulk delete. It is detached first;
        // getReference doesn't load the content.
        final Object[] info = findContentInfo(metadata);
        if (info != null) {
            entityManager.detach(entityManager.getReference(DataEntity.class, info[0]));
            // The parts go with the row, so their length is taken from the
            // Circle's total before. The row is held first, so a rotation
            // can't replace the parts between the two.
            entityManager.createNativeQuery("SELECT id FROM eds_data WHERE metadata_id = ? ORDER BY id FOR UPDATE")
                    .setParameter(1, metadata.getId())
                    .getResultList();
            changeStoredBytes(metadata.getCircle().getId(), -storedLengthOfObject(metadata.getId()));
        }
        entityManager.createNativeQuery("DELETE FROM eds_data WHERE metadata_id = ?")
                .setParameter(1, metadata.getId())
                .executeUpdate();
    }

    /**
     * Writes the content of an existing row with the {@link EncryptedDataStore}
     * (an upload, a copy, a rotation), and changes the stored bytes of its
     * Circle by the difference of its stored length, measured before and
     * after: content which is replaced counts as removed.
     *
     * @param circleId Internal ID of the Circle of the content
     * @param dataId   Internal ID of the content row
     * @param write    The write, on the transaction's Connection
     * @param <T>      Result type
     * @return Result of the write
     */
    public <T> T writeContent(final long circleId, final long dataId, final ConnectionWork<T> write) {
        final long[] difference = new long[1];
        final T result = withConnection(connection -> {
            final long before = Math.max(0, EncryptedDataStore.length(connection, dataId));
            final T written = write.execute(connection);
            difference[0] = Math.max(0, EncryptedDataStore.length(connection, dataId)) - before;
            return written;
        });
        changeStoredBytes(circleId, difference[0]);

        return result;
    }

    /**
     * The content of each of the given Metadata, with its parts, in one
     * query.
     *
     * @param metadata The Metadata
     * @return The content found, by the internal ID of its Metadata
     */
    public Map<Long, DataEntity> findDataByMetadata(final Collection<MetadataEntity> metadata) {
        final Map<Long, DataEntity> found = HashMap.newHashMap(metadata.size());
        if (!metadata.isEmpty()) {
            for (final DataEntity data : entityManager.createQuery(
                            "select distinct d from DataEntity d left join fetch d.parts where d.metadata in :metadata", DataEntity.class)
                    .setParameter(METADATA, metadata)
                    .getResultList()) {
                found.put(data.getMetadata().getId(), data);
            }
        }
        return found;
    }

    public DataEntity findDataByMetadata(final MetadataEntity metadata) {
        final Query query = entityManager
                .createNamedQuery("data.findByMetadata")
                .setParameter(METADATA, metadata);

        return findSingleRecord(query);
    }

    /**
     * A Data Object as it was at one moment, see {@link #findWholeObject}.
     *
     * @param current     Whether the row which the caller holds is the one the rest belongs to: if not, the rest is not to be answered
     * @param folderId    External ID of the folder it is in
     * @param thumbnailId External ID of its thumbnail, or null
     * @param stored      The length of its content as stored, and the first bytes of it, which hold the header; null if it has none
     * @param content     Its content with its parts; null if it has none, is longer than the caller allows, or if the row is not current
     * @param dataId      Internal ID of the content, also when only its head was read, or null without content
     * @param checksum    The checksum from the same statement, or null without content
     */
    public record WholeObject(boolean current, String folderId, String thumbnailId, EncryptedDataStore.StoredHead stored, DataEntity content,
                              Long dataId, String checksum) {
    }

    /**
     * A Data Object which the Member may read, its folder, its thumbnail and
     * its content, in one statement, so all of it was committed together,
     * whatever is changed meanwhile. The content is read only if it is at
     * most as long as given, which the same statement checks, so content
     * which an upload made longer is never loaded into memory.
     *
     * <p>The row of the Data Object is one the caller has read before, and
     * Hibernate doesn't renew a row it holds. So what may change of it is
     * read again and compared: if it was changed, the caller reads the row
     * anew ({@link #refresh}, which checks its seal) and looks again. The
     * content of such a look is let go, as an upload replaces content in the
     * row it has: the next look would be given the old one from memory.</p>
     *
     * @param member    The Member who reads
     * @param metadata  The Data Object, as read before
     * @param maxStored The most bytes the content may have as stored; -1 to read none
     * @return The Data Object; null if it is gone, or the Member is no Trustee of its Circle (any more)
     */
    public WholeObject findWholeObject(final MemberEntity member, final MetadataEntity metadata, final long maxStored) {
        // A row for each part of the content, all with the same Data Object; the parts are put together by Hibernate.
        final List<Object[]> rows = entityManager.createQuery(WHOLE_OBJECT, Object[].class)
                .setParameter(MEMBER, member)
                .setParameter("id", metadata.getId())
                .setParameter("maxStored", maxStored)
                .setParameter("trustLevels", EnumSet.of(TrustLevel.ADMIN, TrustLevel.WRITE, TrustLevel.READ))
                .getResultList();
        WholeObject whole = null;
        if (!rows.isEmpty()) {
            verifyMembership(member.getId(), metadata.getCircle().getId());
            whole = wholeObject(metadata, rows.getFirst());
        }

        return whole;
    }

    private WholeObject wholeObject(final MetadataEntity metadata, final Object[] row) {
        final boolean current = Objects.equals(metadata.getParentId(), row[0])
                && Objects.equals(metadata.getName(), row[1])
                && Objects.equals(metadata.getNameKey(), row[2])
                && Objects.equals(metadata.getMediaType(), row[3]);
        final String folderId = ((MetadataEntity) row[4]).getExternalId();
        final String thumbnailId = (row[5] instanceof MetadataEntity thumbnail) ? thumbnail.getExternalId() : null;
        final EncryptedDataStore.StoredHead stored = storedHead(row[6], row[7], row[8]);
        DataEntity content = (row[9] instanceof DataEntity data) ? data : null;
        if (!current && (content != null)) {
            detach(content);
            content = null;
        }

        return new WholeObject(current, folderId, thumbnailId, stored, content, (Long) row[6], (String) row[10]);
    }

    public MetadataEntity findMetadataByMemberAndExternalId(final Long memberId, final String externalId) {
        final Query query = entityManager
                .createNamedQuery("metadata.findByMemberAndExternalId")
                .setParameter("mid", memberId)
                .setParameter("eid", externalId);

        return membershipChecked(memberId, findSingleRecord(query));
    }

    /**
     * A page of the objects and folders with the name, in the Circles the
     * Member is a Trustee of, or in one of them, in the order of their ids.
     * The name is matched in its folded form, as the names are made unique.
     * Nothing is chosen here: the caller reads the pages until it has what it
     * needs. The Trustee row of the Circle of every row returned is checked,
     * before the caller counts them.
     *
     * @param memberId   Internal ID of the Member
     * @param circleId   External ID of the Circle to search, or null for all
     *                   the Circles of the Member
     * @param nameLower  The name, folded with {@link CaseFolding#of}
     * @param afterId    Only rows with a higher internal ID, 0 for the first page
     * @param maxResults The size of the page
     * @return The rows, an empty list if there are none
     */
    public List<MetadataEntity> findMetadataByMemberAndName(final Long memberId, final String circleId, final String nameLower, final long afterId,
            final int maxResults) {
        final Query query = entityManager
                .createNamedQuery((circleId != null) ? "metadata.findByMemberCircleAndNameLower" : "metadata.findByMemberAndNameLower")
                .setParameter("mid", memberId)
                .setParameter("nameLower", nameLower)
                .setParameter("after", afterId)
                .setMaxResults(maxResults);
        if (circleId != null) {
            query.setParameter("cid", circleId);
        }
        final List<MetadataEntity> found = findList(query);
        for (final MetadataEntity row : found) {
            verifyMembership(memberId, row.getCircle().getId());
        }

        return found;
    }

    public MetadataEntity findRootByMemberCircle(final Long memberId, final String circleId) {
        final Query query = entityManager
                .createNamedQuery("metadata.findRootByMemberAndCircle")
                .setParameter("mid", memberId)
                .setParameter("cid", circleId);

        return membershipChecked(memberId, findSingleRecord(query));
    }

    /**
     * The queries of this class which find by Member join the Trustee rows to
     * say that the Member belongs to the Circle, so the Trustee row is
     * checked here, for the Circle of what was found.
     */
    private MetadataEntity membershipChecked(final Long memberId, final MetadataEntity found) {
        if (found != null) {
            verifyMembership(memberId, found.getCircle().getId());
        }

        return found;
    }

    /**
     * What is listed of an object or folder in a folder.
     *
     * @param metadata    The object or folder
     * @param stored      The length of its content as stored, and the first bytes of it, which hold the header; null if it has none
     * @param thumbnailId External ID of its thumbnail, or null
     */
    public record Listed(MetadataEntity metadata, EncryptedDataStore.StoredHead stored, String thumbnailId) {
    }

    /**
     * A page of a folder as it was at one moment, see {@link #findFolderPage}.
     *
     * @param listed What is on the page, the one made last first
     * @param total  The number in the whole folder
     */
    public record FolderPage(List<Listed> listed, long total) {
    }

    /**
     * A page of an ordinary folder. The folder of a feature which is switched off in
     * the Circle is as if it weren't there.
     *
     * @param member        The requesting Member
     * @param folderId      The folder
     * @param includeHidden True to list names starting with a dot too
     * @param pageNumber    Page number, from 1
     * @param pageSize      Page size
     * @return The page, or null if the folder is gone, unavailable or belongs to a feature
     */
    public FolderPage findFolderPage(final MemberEntity member, final Long folderId, final boolean includeHidden, final int pageNumber, final int pageSize) {
        return findFolderPage(member, folderId, includeHidden ? NOT_SWITCHED_OFF : NOT_HIDDEN, Map.of("declaration", ""), pageNumber, pageSize);
    }

    /**
     * Reads a page of a folder, the number in the whole folder, and of each on the page the size of its content and its thumbnail, in
     * one statement, so all of it was committed together, whatever is changed meanwhile. A current folder always gives a row,
     * including the number when nothing is on the page.
     *
     * <p>The offset of a page is worked out in long: in int, a large page number wrapped to a wrong or a negative offset. A folder
     * has nothing at an offset which an int can't hold, so the highest one is asked for then.</p>
     *
     * @param member     The requesting Member
     * @param folderId   The folder
     * @param condition  What is listed of the folder: JPQL about the object {@code x}, which begins with "and"
     * @param parameters The parameters including the declaration used for expiry, or an empty string for an ordinary folder
     * @param pageNumber Page number, from 1
     * @param pageSize   Page size
     * @return The page, or null to repeat the lookup if the folder, membership or declaration no longer matches
     */
    protected final FolderPage findFolderPage(final MemberEntity member, final Long folderId, final String condition, final Map<String, Object> parameters,
                                              final int pageNumber, final int pageSize) {
        final TypedQuery<Object[]> query = entityManager.createQuery(FOLDER_PAGE.replace(CONDITION, condition), Object[].class)
                .setParameter(MEMBER, member)
                .setParameter(PARENT_ID, folderId)
                .setParameter("size", pageSize)
                .setParameter("offset", (int) Math.min(((long) pageNumber - 1) * pageSize, Integer.MAX_VALUE));
        parameters.forEach(query::setParameter);
        final List<Object[]> rows = query.getResultList();
        final List<Listed> listed = new ArrayList<>(rows.size());
        for (final Object[] row : rows) {
            if (row[1] instanceof MetadataEntity metadata) {
                final String thumbnailId = (row[2] instanceof MetadataEntity thumbnail) ? thumbnail.getExternalId() : null;
                listed.add(new Listed(metadata, storedHead(row[3], row[4], row[5]), thumbnailId));
            }
        }
        if (!listed.isEmpty()) {
            // A folder is in one Circle, so is its content.
            verifyMembership(member.getId(), listed.getFirst().metadata().getCircle().getId());
        }

        return rows.isEmpty() ? null : new FolderPage(listed, ((Number) rows.getFirst()[0]).longValue());
    }

    /** The length and the first bytes of content; content without a part, which only a damaged database has, has a length of 0 and no first bytes. */
    private static EncryptedDataStore.StoredHead storedHead(final Object dataId, final Object length, final Object first) {
        final byte[] head = (first instanceof byte[] bytes) ? bytes : new byte[0];

        return (dataId == null) ? null : new EncryptedDataStore.StoredHead(((Number) length).longValue(), head);
    }

    /**
     * Reads the thumbnails of the given Data Objects (BEHAVIOUR.md, "Data");
     * the parent of a thumbnail is the Data Object it shows.
     *
     * @param parentIds Internal IDs of the Data Objects
     * @return The thumbnails
     */
    public List<MetadataEntity> findThumbnails(final Collection<Long> parentIds) {
        if (parentIds.isEmpty()) {
            return List.of();
        }
        final Query query = entityManager
                .createNamedQuery("metadata.findThumbnails")
                .setParameter("parentIds", parentIds);

        return findList(query);
    }

    /**
     * Removes the thumbnails of a Data Object, with their content.
     *
     * @param metadata The Data Object
     */
    public void deleteThumbnails(final MetadataEntity metadata) {
        for (final MetadataEntity thumbnail : findThumbnails(List.of(metadata.getId()))) {
            deleteContent(thumbnail);
            delete(thumbnail);
        }
        // Written at once: a new thumbnail of the same name follows, and the
        // insert of it comes before a delete which is only scheduled.
        entityManager.flush();
    }

    /**
     * What the content of a Data Object and its thumbnails count for the
     * storage ceiling, and so what goes when the content is replaced: the
     * stored length of the content, and for each thumbnail its stored length
     * and {@link SchemaManager#OBJECT_BYTES}. The Data Object itself stays,
     * and isn't counted here. Nothing is loaded or locked.
     *
     * @param metadata The Data Object
     * @return Counted bytes, 0 if it has neither content nor thumbnails
     */
    public long countedOfContent(final MetadataEntity metadata) {
        long counted = storedLengthOfObject(metadata.getId());
        for (final Object thumbnail : entityManager.createNativeQuery("SELECT m.id FROM eds_metadata m JOIN eds_datatypes t ON t.id = m.datatype_id "
                        + "WHERE m.parent_id = ? AND t.datatype_name = 'thumbnail'")
                .setParameter(1, metadata.getId())
                .getResultList()) {
            counted += storedLengthOfObject(((Number) thumbnail).longValue()) + SchemaManager.OBJECT_BYTES;
        }

        return counted;
    }

    /**
     * Saves the content row of a Data Object which has none. The database
     * holds one content row for an object, and a request which still made a
     * second one at the same moment as another (it should have waited, see
     * {@link #findContentInfoForWrite}) is answered with
     * {@code PRECONDITION_FAILED}, so its client may read the object again and
     * write anew, and not with an error of the database.
     *
     * @param content The content, new
     */
    public void saveContent(final DataEntity content) {
        saveChecked(content, () -> new EDSException(ReturnCode.PRECONDITION_FAILED,
                "The content of the Data Object was written by another request at the same moment; read it again and retry."), null);
    }

    /**
     * The content of a Data Object which is about to be written: its internal
     * Id and Key. Where it has none, the row of the Data Object is locked
     * first and the content looked for again, so of two requests which write
     * the first content of an object at once, the second waits, and then finds
     * the row of the first, instead of making a second one (the database holds
     * one content row for an object, and would refuse it).
     *
     * @param metadata The Data Object
     * @return {@code [Long dataId, Long keyId]}, or null if it has none still
     * @throws EDSException With IDENTIFICATION_WARNING if the Data Object was deleted meanwhile
     */
    public Object[] findContentInfoForWrite(final MetadataEntity metadata) {
        Object[] info = findContentInfo(metadata);
        if (info == null) {
            lockObject(metadata);
            info = findContentInfo(metadata);
        }

        return info;
    }

    /**
     * Locks the row of a Data Object until the end of the transaction, for
     * a request which must not write beside another to the same object (the
     * first content, a thumbnail).
     *
     * @param metadata The Data Object
     * @throws EDSException With IDENTIFICATION_WARNING if the Data Object was deleted meanwhile
     */
    public void lockObject(final MetadataEntity metadata) {
        if (!lockMetadata(metadata)) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found, it was deleted meanwhile.");
        }
    }

    public long countFolderContent(final Long parentId) {
        final Query query = entityManager
                .createNamedQuery("metadata.countFolderContent")
                .setParameter(PARENT_ID, parentId);

        return (long) query.getSingleResult();
    }

    /**
     * Checks if another row in the folder has the name, ignoring case, as the
     * database holds names unique (the lower case form is what is compared). The
     * root folder, which is its own child, counts, so "/" is taken in it.
     *
     * @param metadataId The row which may keep its own name, or null for a new one
     * @param name       The name
     * @param parentId   The folder
     * @return True if another row in the folder has the name
     */
    public boolean checkIfNameIsUsed(final Long metadataId, final String name, final Long parentId) {
        final Query query = entityManager
                .createNamedQuery("metadata.findByNameAndFolder")
                .setParameter("id", (metadataId != null) ? metadataId : -1L)
                .setParameter("nameLower", CaseFolding.of(name))
                .setParameter(PARENT_ID, parentId);

        return findSingleRecord(query) != null;
    }

    /**
     * Checks if another Data Object in the folder has the Name Key, the keyed
     * hash of a name a client of a chamber sends (E2E.md).
     *
     * @param metadataId The Data Object which may keep its own Name Key, or
     *                   null for a new one
     * @param nameKey    The Name Key
     * @param parentId   The folder
     * @return True if another Data Object in the folder has the Name Key
     */
    public boolean checkIfNameKeyIsUsed(final Long metadataId, final String nameKey, final Long parentId) {
        final Query query = entityManager
                .createNamedQuery("metadata.findByNameKeyInFolder")
                .setParameter("id", (metadataId != null) ? metadataId : -1L)
                .setParameter("nameKey", nameKey)
                .setParameter(PARENT_ID, parentId);

        return findSingleRecord(query) != null;
    }

    /**
     * <p>Converts a Metadata Entity to a DTO. As the relation between folders
     * and their content is made with a foreign key and not with the external
     * Id, the external folder Id is added as the second parameter.</p>
     *
     * @param entity   The Metadata Entity to convert to a DTO
     * @param folderId The external folder ID
     * @return Converted Metadata DTO
     */
    public static Metadata convert(final MetadataEntity entity, final String folderId) {
        final Metadata metaData = new Metadata();

        metaData.setDataId(entity.getExternalId());
        metaData.setCircleId(entity.getCircle().getExternalId());
        metaData.setDataName(entity.getName());
        metaData.setNameKey(entity.getNameKey());
        metaData.setTypeName(entity.getType().getName());
        metaData.setMediaType(entity.getMediaType());
        metaData.setAdded(entity.getAdded());
        metaData.setFolderId(folderId);

        return metaData;
    }

    /**
     * Reads the ID of the Circle of a Data Object, without a check of the
     * access; for the change events of the chat hub.
     *
     * @param externalDataId The Data Object
     * @return The Circle's ID, or null if the Data Object doesn't exist
     */
    public String findCircleIdOfData(final String externalDataId) {
        final List<String> found = entityManager
                .createQuery("select m.circle.externalId from MetadataEntity m where m.externalId = :eid", String.class)
                .setParameter("eid", externalDataId)
                .getResultList();
        return found.isEmpty() ? null : found.getFirst();
    }
}
