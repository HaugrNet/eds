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

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Metadata;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.FeatureDao;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Business Logic implementation for the EDS FetchData request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class FetchDataManager extends AbstractManager<DataDao, FetchDataResponse, FetchDataRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(FetchDataManager.class);
    /** The rows of a name which are read at a time; the second visible match ends the reading. */
    private static final int NAME_SCAN_PAGE = 8;
    private static final String AMBIGUOUS_IN_CIRCLE = "The name matches more than one Data Object in the Circle; give the dataId of the one you want.";
    /** How often a fetch looks again for content which was replaced by longer content between its check and its read. */
    private static final int MAX_REPLACED = 5;
    private static final String REPLACED = "The content was replaced while it was read; try again.";
    private static final String NOT_FOUND = "No information could be found for the given Id.";
    private static final String AMBIGUOUS = "The name matches more than one Data Object; give the dataId of the one you want, with the circleId if you know the Circle.";

    private final boolean metadataOnly;
    private final int nameScanPage;
    /** Whether this request changed a Data Object into FAILED: the Bean counts it once the transaction has committed. */
    private boolean markedFailed;

    public FetchDataManager(final Settings settings, final EntityManager entityManager) {
        this(settings, entityManager, false);
    }

    /**
     * Creates the manager.
     *
     * @param settings      EDS Settings
     * @param entityManager Entity Manager
     * @param metadataOnly  True to return only the metadata of a Data Object,
     *                      without reading its content (PLAN.md, L1);
     *                      folders are listed as usual
     */
    public FetchDataManager(final Settings settings, final EntityManager entityManager, final boolean metadataOnly) {
        this(settings, entityManager, metadataOnly, NAME_SCAN_PAGE);
    }

    /**
     * Creates the manager with its own page size for the rows of a name, so a
     * test can reach the end of a page with a few rows.
     *
     * @param settings      EDS Settings
     * @param entityManager Entity Manager
     * @param metadataOnly  True to return only the metadata of a Data Object
     * @param nameScanPage  The rows of a name which are read at a time, at least 1
     * @throws IllegalArgumentException if the page is smaller than 1
     */
    FetchDataManager(final Settings settings, final EntityManager entityManager, final boolean metadataOnly, final int nameScanPage) {
        super(settings, new DataDao(entityManager));
        this.metadataOnly = metadataOnly;
        this.nameScanPage = atLeastOne(nameScanPage);
    }

    /**
     * Whether the request changed a Data Object into FAILED, as its stored content failed its check. The change is
     * part of the transaction of the request, so the caller counts it for the health check when that has committed.
     *
     * @return True if the request marked a Data Object as failed
     */
    public boolean markedFailed() {
        return markedFailed;
    }

    private static int atLeastOne(final int nameScanPage) {
        if (nameScanPage < 1) {
            throw new IllegalArgumentException("A page of the rows of a name holds at least one row.");
        }

        return nameScanPage;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public FetchDataResponse perform(final FetchDataRequest request) {
        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.FETCH_DATA);
        Arrays.fill(request.getCredential(), (byte) 0);

        // It is not possible to directly compare a sub-object against a defined
        // value if the methods are all final - this is because it prevents the
        // Hibernate proxy, using ByteBuddy, to override the method. Hence, the
        // Object it should be compared against is first read out - since this
        // will help override the proxying.
        //   See: https://github.com/HaugrNet/eds/issues/45
        final MetadataEntity root = findRootMetadata(request);

        if (root == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NOT_FOUND);
        }

        final DataTypeEntity folder = dao.findDataTypeByName(Constants.FOLDER_TYPENAME);
        final FetchDataResponse response;

        if (Objects.equals(folder, root.getType())) {
            final int pageNumber = request.getPageNumber();
            final int pageSize = request.getPageSize();
            // Names starting with a dot are hidden, unless asked for, like
            // the folders of the features (FEATURES.md).
            final List<MetadataEntity> found;
            final long count;
            final Map<String, LocalDateTime> expiry = FeatureFolder.expiryOfFolder(dao, root);
            if (!expiry.isEmpty()) {
                // The folder of a feature leaves out the entries past their age.
                final FeatureDao features = new FeatureDao(dao.entityManager());
                final boolean hidden = request.includesHidden();
                found = features.findFolderPageWithoutExpired(member, root.getId(), hidden, expiry, pageNumber, pageSize);
                count = features.countFolderWithoutExpired(root.getId(), hidden, expiry);
            } else if (request.includesHidden()) {
                found = dao.findMetadataByMemberAndFolder(member, root.getId(), pageNumber, pageSize);
                count = dao.countListedFolderContent(root.getId());
            } else {
                found = dao.findVisibleMetadataByMemberAndFolder(member, root.getId(), pageNumber, pageSize);
                count = dao.countVisibleFolderContent(root.getId());
            }
            response = prepareResponse(root.getExternalId(), found, count);
        } else if (metadataOnly) {
            response = readMetadata(root);
        } else {
            response = readCompleteDataObject(root);
        }

        return response;
    }

    /**
     * <p>When getting a request, we first need to find out what data it is that
     * is being requested. As all we have to go on is Id's, the information can
     * be hard to specify. Hence, we simply start by looking up the base
     * Metadata entity for the request, which can be either the root (if only a
     * Circle is given) folder, a folder, or a Data record (if DataId is
     * given).</p>
     *
     * <p>A name is only unique within a folder, so a name never chooses
     * between objects: see {@link #findByName}.</p>
     *
     * <p>If no record is found, then a null value is returned.</p>
     *
     * @param request Request Object with Circle & Data ID's
     * @return Root Metadata Record to base the rest of the processing on
     */
    private MetadataEntity findRootMetadata(final FetchDataRequest request) {
        final String circleId = request.getCircleId();
        final String dataId = request.getDataId();
        final String dataName = (request.getDataName() != null) ? labelOf(request.getDataName()) : null;

        if ((dataId == null) && (dataName != null)) {
            return findByName(circleId, CaseFolding.of(dataName));
        }

        final MetadataEntity found = (dataId != null)
                ? dao.findMetadataByMemberAndExternalId(member.getId(), dataId)
                : dao.findRootByMemberCircle(member.getId(), circleId);

        // What belongs to a feature which is switched off in its Circle, and an entry past its age, isn't
        // read (FEATURES.md): it is as if it weren't there.
        return FeatureFolder.isHidden(dao, found) ? null : found;
    }

    /**
     * <p>The object or folder with the name, in the Circle if one is given,
     * else in the Circles of the Member. What belongs to a feature which is
     * switched off, and an entry past its age, is as if it weren't there, so
     * it neither is found nor makes the name ambiguous.</p>
     *
     * <p>The rows are read in pages by their ids, and the reading ends at the
     * second visible row: a name which matches more than one object is
     * refused, as nothing tells which one is meant. The Trustee row of every
     * row read is checked before it is counted.</p>
     *
     * @param circleId  External ID of the Circle, or null
     * @param nameLower The name, folded
     * @return The one object, or null if there is none
     * @throws EDSException VERIFICATION_WARNING, if the name matches more than one object
     */
    private MetadataEntity findByName(final String circleId, final String nameLower) {
        MetadataEntity first = null;
        long after = 0L;
        int read;
        do {
            final List<MetadataEntity> page = dao.findMetadataByMemberAndName(member.getId(), circleId, nameLower, after, nameScanPage);
            for (final MetadataEntity row : page) {
                after = row.getId();
                if (!FeatureFolder.isHidden(dao, row)) {
                    if (first != null) {
                        throw new EDSException(ReturnCode.VERIFICATION_WARNING, (circleId != null) ? AMBIGUOUS_IN_CIRCLE : AMBIGUOUS);
                    }
                    first = row;
                }
            }
            read = page.size();
        } while (read == nameScanPage);

        return first;
    }

    private FetchDataResponse readMetadata(final MetadataEntity metadata) {
        final MetadataEntity parent = dao.find(MetadataEntity.class, metadata.getParentId());
        final List<MetadataEntity> entities = List.of(metadata);
        final List<Metadata> metadataList = new ArrayList<>(1);
        metadataList.add(DataDao.convert(metadata, parent.getExternalId()));
        ContentSizes.fill(dao, entities, metadataList);
        Thumbnails.fill(dao, entities, metadataList);

        final FetchDataResponse response = new FetchDataResponse();
        response.setMetadata(metadataList);
        response.setRecords(1L);

        return response;
    }

    private FetchDataResponse readCompleteDataObject(final MetadataEntity metadata) {
        // Large content is not loaded into the JSON response (PLAN.md, Streaming,
        // S4): the size follows from the stored length and the header. The fetch
        // holds no row, so an upload may replace the content after it was
        // measured: the content is read only if it is still at most as long as
        // it was measured (the same statement checks it), and else it is
        // measured again, so what is loaded is never longer than what was checked.
        // The same statement reads nothing for a Data Object which is gone or which
        // the Member may no longer read: that is told apart by looking for it again.
        FetchDataResponse response = null;
        for (int tries = 0; (response == null) && (tries < MAX_REPLACED); tries++) {
            final Object[] info = dao.findContentInfo(metadata);
            if (info == null) {
                // No content when it was looked for: none is read.
                response = readSmallDataObject(metadata, null);
            } else {
                final long id = (Long) info[0];
                final long storedLength = dao.withConnection(connection -> EncryptedDataStore.length(connection, id));
                final long size = sizeOverTheLimit(id, storedLength);
                if (size >= 0) {
                    response = largeObjectResponse(metadata, size);
                } else {
                    final DataEntity entity = dao.findDataByMemberAndExternalId(member, metadata.getExternalId(), storedLength);
                    if (entity != null) {
                        response = readSmallDataObject(metadata, entity);
                    } else if (dao.findMetadataByMemberAndExternalId(member.getId(), metadata.getExternalId()) == null) {
                        // Nothing was read, and not because the content has grown: the Data Object was deleted, or the Member
                        // was taken out of its Circle, since the request found it. Answered as not found.
                        throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NOT_FOUND);
                    }
                }
            }
        }
        if (response == null) {
            throw new EDSException(ReturnCode.SERVICE_BUSY, REPLACED);
        }

        return response;
    }

    /**
     * The size of content which is too large for the JSON response, from its stored length and its header, without reading it.
     *
     * @param id           Internal ID of the content
     * @param storedLength The stored length of the content
     * @return The plaintext size if it is over the inline limit, else -1
     */
    private long sizeOverTheLimit(final long id, final long storedLength) {
        long over = -1;
        if (storedLength > settings.getDataMaxInlineSize()) {
            final byte[] header = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, DataFormat.HEADER_BYTES));
            final long size = DataFormat.plaintextLength(storedLength, DataFormat.Header.read(header).chunkSize());
            if (size > settings.getDataMaxInlineSize()) {
                over = size;
            }
        }

        return over;
    }

    private FetchDataResponse largeObjectResponse(final MetadataEntity metadata, final long size) {
        final MetadataEntity parent = dao.find(MetadataEntity.class, metadata.getParentId());
        final List<Metadata> metadataList = new ArrayList<>(1);
        final Metadata converted = DataDao.convert(metadata, parent.getExternalId());
        converted.setSize(size);
        metadataList.add(converted);
        Thumbnails.fill(dao, List.of(metadata), metadataList);

        final FetchDataResponse response = new FetchDataResponse(ReturnCode.CONTENT_TOO_LARGE, "The content has " + size
                + " bytes, more than the " + settings.getDataMaxInlineSize() + " bytes returned here; download it with the content endpoint (GET "
                + Constants.REST_DATA_BASE + Constants.REST_DATA_CONTENT + ").");
        response.setMetadata(metadataList);
        response.setRecords(1L);

        return response;
    }

    /**
     * The answer for a Data Object whose content is small enough for the JSON response.
     *
     * @param metadata The Data Object
     * @param entity   Its content as read with its parts, for a Member who may read it; null if it has none
     * @return The answer, with the content if it is sound
     */
    private FetchDataResponse readSmallDataObject(final MetadataEntity metadata, final DataEntity entity) {
        // The fetch of content ends with an update of the row (below), which skips a row an upload holds, so it never
        // waits for one. It is left out of the count, as a read is; the mark also satisfies the check of the lock.
        exemptFromTheCount();
        final FetchDataResponse response = new FetchDataResponse();
        final MetadataEntity parent = dao.find(MetadataEntity.class, metadata.getParentId());
        final Metadata metaData = DataDao.convert(metadata, parent.getExternalId());
        final List<Metadata> metadataList = new ArrayList<>(1);
        metadataList.add(metaData);
        Thumbnails.fill(dao, List.of(metadata), metadataList);
        if (entity != null) {
            // The content was read with its parts in one statement, so it
            // is one version of it, whatever is changed meanwhile.
            final byte[] stored = entity.getData();
            metaData.setSize(ContentSizes.size(new EncryptedDataStore.StoredHead(stored.length, stored)));
            // Verified with the algorithm the stored checksum names, never the
            // current setting; a value which names none fails the content.
            final HashAlgorithm algorithm = Checksum.algorithmOf(entity.getChecksum());
            final SanityStatus status;
            if ((algorithm != null) && Objects.equals(Crypto.generateChecksum(stored, algorithm), entity.getChecksum())) {
                // A secret which can't be had ends the request here, as it says nothing of the content.
                status = decryptInto(response, metadataList, entity, stored, extractCircleKey(entity));
            } else {
                // Note, no Exception is thrown here, so the status is saved.
                status = SanityStatus.FAILED;
                response.setReturnCode(ReturnCode.INTEGRITY_ERROR);
                response.setReturnMessage("The Encrypted Data Checksum is invalid, the data appears to have been corrupted.");
            }

            // The status is saved with a new check date, so the sanity run
            // does not pick the Object again for a while, unless the row is
            // held, replaced or deleted (below), or is FAILED and would be
            // marked FAILED again: then the first mark and its date stay,
            // and the change is told once. As an update by its id, it
            // changes nothing if the Object was deleted meanwhile, where
            // saving the read Entity would fail. A row which an upload
            // holds, or which was replaced after it was read, is left alone:
            // the upload writes the status itself.
            if (dao.updateSanityStatusIfFree(entity.getId(), status, entity.getChecksum()) && (status == SanityStatus.FAILED)) {
                // The change into FAILED is told to the Bean, which counts it once, when the transaction has committed: a mark which
                // is rolled back is not counted, and a sanity run which counts meanwhile does not lose it.
                markedFailed = true;
            }
        } else {
            response.setMetadata(metadataList);
        }

        return response;
    }

    /**
     * Decrypts content whose checksum fits. If that fails, the content is damaged all the same, and the answer is the
     * one of the failure, which is not thrown, so the status is saved.
     *
     * @return The status of the content
     */
    private static SanityStatus decryptInto(final FetchDataResponse response, final List<Metadata> metadataList, final DataEntity entity, final byte[] stored, final SecretEDSKey secret) {
        SanityStatus status;
        try {
            response.setData(DataFormat.decrypt(secret, dataContext(entity), stored));
            response.setMetadata(metadataList);
            response.setRecords(1L);
            // The Object may have the Status Failed, but was corrected.
            status = SanityStatus.OK;
        } catch (CryptoException e) {
            LOGGER.error("The content of the Data Object {} failed its check while it was fetched: {}", entity.getMetadata().getExternalId(), e.getMessage());
            LOGGER.debug("The failed check of the content of the Data Object {}.", entity.getMetadata().getExternalId(), e);
            response.setReturnCode(e.getReturnCode());
            response.setReturnMessage(e.getMessage());
            status = SanityStatus.FAILED;
        }

        return status;
    }

    private FetchDataResponse prepareResponse(final String folderId, final List<MetadataEntity> records, final long count) {
        final List<Metadata> list = new ArrayList<>(records.size());

        for (final MetadataEntity metadata : records) {
            final Metadata data = DataDao.convert(metadata, folderId);
            list.add(data);
        }
        ContentSizes.fill(dao, records, list);
        Thumbnails.fill(dao, records, list);

        final FetchDataResponse response = new FetchDataResponse();
        response.setMetadata(list);
        response.setRecords(count);

        return response;
    }
}
