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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Metadata;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.UnsupportedFormatException;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.FeatureDao;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.LargeContent;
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
    /** How often a fetch looks for a Data Object which another request changes before each look. */
    private static final int MAX_LOOKS = 6;
    private static final String CHANGED = "The Data Object was changed while it was read; try again.";
    /** The bound of the stored length which no content is within: nothing of it is loaded. */
    private static final long NO_CONTENT = -1;
    private static final long NOT_OVER = -1;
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
     *                      without reading its content (RUNTIME.md, "Content in
     *                      JSON"); folders are listed as usual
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

        return readWhatIsMeant(request, lookUp(request, false));
    }

    private boolean isFolder(final MetadataEntity root) {
        // It is not possible to directly compare a sub-object against a defined
        // value if the methods are all final - this is because it prevents the
        // Hibernate proxy, using ByteBuddy, to override the method. Hence, the
        // Object it should be compared against is first read out - since this
        // will help override the proxying.
        //   See: https://github.com/HaugrNet/eds/issues/45
        final DataTypeEntity folder = dao.findDataTypeByName(Constants.FOLDER_TYPENAME);

        return Objects.equals(folder, root.getType());
    }

    /** The page of the folder, or null if the folder or the rules for listing it have changed. */
    private FetchDataResponse listFolder(final FetchDataRequest request, final MetadataEntity root) {
        final int pageNumber = request.getPageNumber();
        final int pageSize = request.getPageSize();
        final boolean hidden = request.includesHidden();
        final CircleFeatureEntity feature = FeatureFolder.featureOfFolder(dao, root);
        final DataDao.FolderPage page = (feature == null)
                ? dao.findFolderPage(member, root.getId(), hidden, pageNumber, pageSize)
                : new FeatureDao(dao.entityManager()).findFeatureFolderPage(member, feature, hidden, FeatureManager.expiry(feature), pageNumber, pageSize);

        return (page == null) ? null : prepareResponse(root.getExternalId(), page);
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
     * @param again   Whether the request looked before: features are read anew then
     * @return Root Metadata Record to base the rest of the processing on
     */
    private MetadataEntity findRootMetadata(final FetchDataRequest request, final boolean again) {
        final String circleId = request.getCircleId();
        final String dataName = (request.getDataName() != null) ? labelOf(request.getDataName()) : null;

        if (isByName(request)) {
            return findByName(circleId, CaseFolding.of(dataName), again);
        }

        final String dataId = request.getDataId();
        final MetadataEntity found = (dataId != null)
                ? dao.findMetadataByMemberAndExternalId(member.getId(), dataId)
                : dao.findRootByMemberCircle(member.getId(), circleId);

        // What belongs to a feature which is switched off in its Circle, and an entry past its age, isn't
        // read (FEATURES.md): it is as if it weren't there.
        return FeatureFolder.isHidden(dao, found) ? null : found;
    }

    /** Whether the request names what it wants, and gives no ID of it, which would come first. */
    private static boolean isByName(final FetchDataRequest request) {
        return (request.getDataId() == null) && (request.getDataName() != null);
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
     * @param again     Whether the request looked before: a feature is read anew then, as it may have been switched on or off since
     * @return The one object, or null if there is none
     * @throws EDSException VERIFICATION_WARNING, if the name matches more than one object
     */
    private MetadataEntity findByName(final String circleId, final String nameLower, final boolean again) {
        MetadataEntity first = null;
        long after = 0L;
        int read;
        do {
            final List<MetadataEntity> page = dao.findMetadataByMemberAndName(member.getId(), circleId, nameLower, after, nameScanPage);
            for (final MetadataEntity row : page) {
                after = row.getId();
                if (!isHidden(row, again)) {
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

    private boolean isHidden(final MetadataEntity row, final boolean again) {
        return again ? FeatureFolder.isHiddenNow(dao, row) : FeatureFolder.isHidden(dao, row);
    }

    /**
     * Answers a page of the folder, or the Data Object, with its content unless only its metadata is wanted. The request holds no
     * row, so another one may change it at any time: what is answered of a Data Object is read by one statement
     * ({@link DataDao#findWholeObject}), so its name, folder, media type, thumbnail, size and content were committed together. If
     * the row was changed since it was looked up, what the request asks for is looked up again ({@link #lookUpAgain}), which can be
     * another Data Object, or a folder, if it asks by name.
     *
     * <p>What was read for a name is answered only if the name still means the same one afterwards ({@link #isStillMeant}): it may have
     * been given to a second object, or have been taken from the folder, before the content or the page was read.</p>
     *
     * <p>The first look is for small content; more than that is announced to who gives the answer before it is loaded
     * ({@link ContentGate}), and looked for again. Large content is not loaded into the JSON response (RUNTIME.md, "Content in
     * JSON"): the statement gives the content only if it is no longer than content of the inline limit is as stored, in chunks of
     * the default size. The size of longer content follows from its length and header; if that is within the limit all the same,
     * as its chunks are smaller, it is looked for with the length it has.</p>
     *
     * @param request The request
     * @param found   The folder or Data Object, as it was looked up
     * @return The answer
     * @throws EDSException If there is nothing any more for the Member, the name matches more than one now, or it was changed at each look
     */
    private FetchDataResponse readWhatIsMeant(final FetchDataRequest request, final MetadataEntity found) {
        final long mostStored = DataFormat.ciphertextLength(settings.getDataMaxInlineSize(), DataFormat.DEFAULT_CHUNK_SIZE);
        final long atFirst = metadataOnly ? NO_CONTENT : Math.min(LargeContent.WITHOUT_A_PLACE, mostStored);
        long maxStored = atFirst;
        MetadataEntity metadata = found;
        FetchDataResponse response = null;
        for (int looks = 0; (response == null) && (looks < MAX_LOOKS); looks++) {
            final Look look = lookAt(request, metadata, maxStored);
            final long missing = lengthOfMissingContent(look);
            if (missing > 0) {
                announce(missing);
                maxStored = Math.max(missing, mostStored);
            } else if (isStillMeant(request, look)) {
                response = answer(look);
            } else {
                metadata = lookUpAgain(request, look.read());
                if (!isSame(look.read(), metadata)) {
                    // Another one has the name now: it is read as if it had been found at first, and has nothing of the place of the other one.
                    contentGate().giveBack();
                    maxStored = atFirst;
                }
            }
        }
        if (response == null) {
            throw new EDSException(ReturnCode.SERVICE_BUSY, CHANGED);
        }

        return response;
    }

    /** A folder page or a whole object. Both are null when a folder needs a fresh lookup. */
    private record Look(MetadataEntity read, FetchDataResponse page, DataDao.WholeObject whole) {
    }

    private static boolean isSame(final MetadataEntity one, final MetadataEntity other) {
        return Objects.equals(one.getId(), other.getId());
    }

    private Look lookAt(final FetchDataRequest request, final MetadataEntity metadata, final long maxStored) {
        return isFolder(metadata)
                ? new Look(metadata, listFolder(request, metadata), null)
                : new Look(metadata, null, findWholeObject(metadata, maxStored));
    }

    private DataDao.WholeObject findWholeObject(final MetadataEntity metadata, final long maxStored) {
        final DataDao.WholeObject whole = dao.findWholeObject(member, metadata, maxStored);
        if (whole == null) {
            // The Data Object was deleted, or the Member was taken out of its Circle, since the request found it.
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NOT_FOUND);
        }

        return whole;
    }

    /** Tells who gives the answer that content of the length is about to be loaded, if it is large. */
    private void announce(final long storedLength) {
        if (storedLength > LargeContent.WITHOUT_A_PLACE) {
            contentGate().loading(member.getId(), storedLength);
        }
    }

    /** The stored length of content which is wanted and within the limit, but was not read, as it is longer than was asked for; else 0. */
    private long lengthOfMissingContent(final Look look) {
        final DataDao.WholeObject whole = look.whole();
        final EncryptedDataStore.StoredHead stored = (whole != null) ? whole.stored() : null;
        final boolean missing = !metadataOnly && (stored != null) && whole.current() && (whole.content() == null);

        return (missing && (sizeOverTheLimit(whole, look.read()) == NOT_OVER)) ? stored.storedLength() : 0;
    }

    private FetchDataResponse answer(final Look look) {
        return (look.page() != null) ? look.page() : answer(look.read(), look.whole());
    }

    private FetchDataResponse answer(final MetadataEntity metadata, final DataDao.WholeObject whole) {
        final EncryptedDataStore.StoredHead stored = whole.stored();
        final long over = (metadataOnly || (stored == null)) ? NOT_OVER : sizeOverTheLimit(whole, metadata);
        final FetchDataResponse response;
        if (metadataOnly) {
            response = new FetchDataResponse();
            response.setMetadata(metadataOf(metadata, whole));
            response.setRecords(1L);
        } else if (over == NOT_OVER) {
            response = readSmallDataObject(metadata, whole);
        } else {
            response = largeObjectResponse(metadata, whole, over);
        }

        return response;
    }

    /**
     * Whether what was read may be answered: the row of a Data Object is still the one which was looked up, and for a request by
     * name, that still means the same one, by the same rules as at first.
     *
     * @throws EDSException If nothing has the name any more, or more than one
     */
    private boolean isStillMeant(final FetchDataRequest request, final Look look) {
        final boolean current = (look.whole() == null) ? (look.page() != null) : look.whole().current();

        return current && (!isByName(request) || isSame(look.read(), lookUp(request, true)));
    }

    /**
     * Looks up again what the request asks for. By ID that is the same Data Object or folder, whatever it is called now. By name it
     * is what has the name now, by the same rules as at first: it can be another one, or none. For a name and for a folder, all that
     * was read before is forgotten, as anything of it (an object of a page, the folder of an object, the feature of a folder) may be
     * read again, and must not be given from memory, as it was.
     *
     * @param request The request
     * @param read    What was read, and is not to be answered
     * @return What the request asks for, as it is now
     * @throws EDSException If there is nothing any more, or the name matches more than one now
     */
    private MetadataEntity lookUpAgain(final FetchDataRequest request, final MetadataEntity read) {
        MetadataEntity found = read;
        // A folder may have gone or its feature may have changed, even on a request by ID.
        if (isByName(request) || isFolder(read)) {
            dao.startAnew();
            // The rows of the access too: one is read anew if the content has a new Circle Secret by now, which one that is forgotten can't be.
            trustees = dao.findTrusteesByMember(member, TrustLevel.getLevels(Permission.FETCH_DATA.getTrustLevel()));
            found = lookUp(request, false);
        } else {
            readAnew(read);
        }

        return found;
    }

    private MetadataEntity lookUp(final FetchDataRequest request, final boolean again) {
        final MetadataEntity found = findRootMetadata(request, again);
        if (found == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NOT_FOUND);
        }

        return found;
    }

    /** Reads the row of the Data Object anew, without a lock; one which is gone is answered as a request which comes afterwards. */
    private void readAnew(final MetadataEntity metadata) {
        try {
            dao.refresh(metadata);
        } catch (EntityNotFoundException e) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NOT_FOUND, e);
        }
    }

    /**
     * The size of content which is too large for the JSON response, from its stored length and its header.
     *
     * @param whole    The stored length and header with the ID and checksum of their row
     * @param metadata The Data Object
     * @return The plaintext size if it is over the inline limit, else {@link #NOT_OVER}
     */
    private long sizeOverTheLimit(final DataDao.WholeObject whole, final MetadataEntity metadata) {
        final EncryptedDataStore.StoredHead stored = whole.stored();
        long over = NOT_OVER;
        if (stored.storedLength() > settings.getDataMaxInlineSize()) {
            final long size = ContentSizes.check(stored, whole.dataId(), metadata.getExternalId(), whole.checksum()).size();
            if (size > settings.getDataMaxInlineSize()) {
                over = size;
            }
        }

        return over;
    }

    /** The metadata of the Data Object as it was at one moment; without a size if it has no content, or its header can't be read. */
    private static List<Metadata> metadataOf(final MetadataEntity metadata, final DataDao.WholeObject whole) {
        final Metadata converted = DataDao.convert(metadata, whole.folderId());
        converted.setThumbnailId(whole.thumbnailId());
        if (whole.stored() != null) {
            converted.setSize(ContentSizes.size(whole.stored()));
        }
        final List<Metadata> list = new ArrayList<>(1);
        list.add(converted);

        return list;
    }

    private FetchDataResponse largeObjectResponse(final MetadataEntity metadata, final DataDao.WholeObject whole, final long size) {
        final FetchDataResponse response = new FetchDataResponse(ReturnCode.CONTENT_TOO_LARGE, "The content has " + size
                + " bytes, more than the " + settings.getDataMaxInlineSize() + " bytes returned here; download it with the content endpoint (GET "
                + Constants.REST_DATA_BASE + Constants.REST_DATA_CONTENT + ").");
        response.setMetadata(metadataOf(metadata, whole));
        response.setRecords(1L);

        return response;
    }

    /**
     * The answer for a Data Object whose content is small enough for the JSON response.
     *
     * @param metadata The Data Object
     * @param whole    What belongs to it, for a Member who may read it, with its content if it has any
     * @return The answer, with the content if it is sound
     */
    private FetchDataResponse readSmallDataObject(final MetadataEntity metadata, final DataDao.WholeObject whole) {
        // The fetch of content ends with an update of the row (below), which skips a row an upload holds, so it never
        // waits for one. It is left out of the count, as a read is; the mark also satisfies the check of the lock.
        exemptFromTheCount();
        final FetchDataResponse response = new FetchDataResponse();
        final List<Metadata> metadataList = metadataOf(metadata, whole);
        final DataEntity entity = whole.content();
        if (entity != null) {
            // The content was read with its parts in one statement, so it
            // is one version of it, whatever is changed meanwhile.
            final byte[] stored = entity.getData();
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
        } catch (UnsupportedFormatException e) {
            // The checksum fits, and a newer stone may know this format.
            throw e;
        } catch (CryptoException e) {
            LOGGER.error("The content of the Data Object {} failed its check while it was fetched: {}", entity.getMetadata().getExternalId(), e.getMessage());
            LOGGER.debug("The failed check of the content of the Data Object {}.", entity.getMetadata().getExternalId(), e);
            response.setReturnCode(e.getReturnCode());
            response.setReturnMessage(e.getMessage());
            status = SanityStatus.FAILED;
        }

        return status;
    }

    /** What is answered of a page of a folder; the size is that of the plain content (RUNTIME.md, "Content in JSON"). */
    private static FetchDataResponse prepareResponse(final String folderId, final DataDao.FolderPage page) {
        final List<Metadata> list = new ArrayList<>(page.listed().size());
        for (final DataDao.Listed listed : page.listed()) {
            final Metadata data = DataDao.convert(listed.metadata(), folderId);
            if (listed.stored() != null) {
                data.setSize(ContentSizes.size(listed.stored()));
            }
            data.setThumbnailId(listed.thumbnailId());
            list.add(data);
        }

        final FetchDataResponse response = new FetchDataResponse();
        response.setMetadata(list);
        response.setRecords(page.total());

        return response;
    }
}
