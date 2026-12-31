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

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.UnsupportedFormatException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.stream.ContentCopier;
import net.haugr.eds.core.stream.WriteLimit;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>Business Logic implementation for the EDS ProcessData request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class ProcessDataManager extends AbstractManager<DataDao, ProcessDataResponse, ProcessDataRequest> {

    /** How often a copy looks again for content replaced while it waited for it. */
    private static final int MAX_REPLACED = 5;

    /** The answer for a name which is taken in the folder: ADD, COPY and MOVE, before and after the database's own check. */
    private static final String NAME_TAKEN = "Another record with the same name already exists.";

    /** The answer for a folder which is gone, when something is made in it. */
    private static final String NO_FOLDER = "The folder is gone, it was deleted meanwhile.";

    /** The answer for a Data Type which is gone, when a Data Object of it is made. */
    private static final String NO_TYPE = "The Data Type was deleted meanwhile.";

    /** The answer for a Circle which is gone, when something is made in it. */
    private static final String NO_CIRCLE = "The Circle was deleted meanwhile.";

    /** The foreign key of the metadata table to the Data Type, in lower case: the text of the database's failure is lower cased before it is searched. */
    private static final String DATATYPE_KEY = "metadata_datatype_fk";

    /** The answer for the root folder of a Circle, which can't be renamed or deleted. */
    private static final String ROOT_FIXED = "The root folder of a Circle can't be renamed or deleted.";

    private final ConnectionSource readers;
    private String sourceCircleId = null;
    private DamagedSource damagedSource = null;
    /** The row of the Data Object which a copy or a move made, which is sealed again as the request ends. */
    private MetadataEntity copied;

    public ProcessDataManager(final Settings settings, final EntityManager entityManager) {
        this(settings, entityManager, null);
    }

    /**
     * @param settings      EDS Settings
     * @param entityManager EntityManager
     * @param readers       Opens the Connection which reads the source of a
     *                      large copy, or null if large content can't be copied
     */
    public ProcessDataManager(final Settings settings, final EntityManager entityManager, final ConnectionSource readers) {
        super(settings, new DataDao(entityManager));
        this.readers = readers;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ProcessDataResponse perform(final ProcessDataRequest request) {
        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.PROCESS_DATA);
        Arrays.fill(request.getCredential(), (byte) 0);
        // Every action writes, and may wait for a row which a long upload holds: counted before the first lock.
        enterWrite();
        // The stored bytes of every action are held until the Trustee rows are (RUNTIME.md, "The one order"), and written then.
        dao.holdStoredBytes();
        // The Circle the Data Object is in now, for the announcement of the change: read here, as DELETE and MOVE remove the
        // object, and after the count, as a query may flush and take a row before the count is made. Nothing is read for
        // a request whose Session was not verified.
        if ((request.getAction() != Action.ADD) && (request.getDataId() != null)) {
            sourceCircleId = dao.findCircleIdOfData(request.getDataId());
        }

        // Since the verification above is of a more general nature, it is
        // important that the processing is being double-checked against the
        // actual Circle.
        final ProcessDataResponse response = switch (request.getAction()) {
            case ADD -> processAddData(request);
            case UPDATE -> processUpdateData(request);
            case COPY -> processCopyData(request);
            case MOVE -> processMoveData(request);
            case DELETE -> processDeleteData(request);
            // Unreachable Code by design.
            default -> throw new IllegalActionException("Unsupported Action.");
        };
        // The checks before the commit: the Member may still write in the
        // Circles the request used (a large copy may take long), the stored
        // bytes are written once the Trustee rows are held, and what was added
        // still fits under the storage ceiling, with what other writes
        // committed meanwhile.
        confirmTrusteesAndWriteStoredBytes(dao);
        // A copy may have copied content for long, and the row of the new Data Object was sealed when it was made. It is
        // sealed again here, after the last wait of the request, with the MasterKey version which seals what is written
        // now: a replacement of the MasterKey which ran meanwhile then finds no row of the version it let go of. A seal
        // of the same version is the same text, and nothing is written.
        if (copied != null) {
            copied.reseal();
        }

        return response;
    }

    /**
     * The Circle the Data Object was in before the change, for the announcement of it.
     *
     * @return The Circle's Id, or null if the request names no Data Object, or it was not found
     */
    public String sourceCircleId() {
        return sourceCircleId;
    }

    /**
     * Content which a copy or a move found damaged.
     *
     * @param dataId   Internal Id of the content
     * @param objectId The Data Object
     * @param checksum The stored checksum of the content which was read
     */
    public record DamagedSource(long dataId, String objectId, String checksum) {
    }

    /**
     * The source of the copy or move, if the request failed because its content is damaged. The request is rolled back,
     * so the caller marks the content afterwards.
     *
     * @return The damaged content, or null if none was found
     */
    public DamagedSource damagedSource() {
        return damagedSource;
    }

    private ProcessDataResponse processAddData(final ProcessDataRequest request) {
        // The name is trimmed once, and that is the name which is checked,
        // stored and answered, as UPDATE has it.
        final String name = trimmedName(request.getDataName());
        final TrusteeEntity trustee = findTrustee(request.getCircleId());
        final MetadataEntity parent = findParent(request.getCircleId(), request.getFolderId());
        FeatureFolder.refuseIf(FeatureFolder.isFeatureFolder(dao, parent));
        checkNameIsFree(name, parent.getId());
        checkNameKey(null, request.getNameKey(), parent.getId());

        final DataTypeEntity type = findDataType(request.getTypeName());
        FeatureFolder.refuseIf(Objects.equals(Constants.ENTRY_TYPENAME, type.getName()));
        Thumbnails.refuseIf(Objects.equals(Constants.THUMBNAIL_TYPENAME, type.getName()));
        final byte[] bytes = request.getData();
        final boolean folder = Objects.equals(Constants.FOLDER_TYPENAME, type.getName());
        // A chamber takes no inline content; the data of a folder is ignored, as it always was.
        ChamberContent.refuseInline(trustee.getCircle(), folder ? null : bytes);
        checkInlineSize(bytes);
        final ProcessDataResponse response;

        if (folder) {
            response = createFolder(trustee, request, name);
        } else {
            final MetadataEntity metadataEntity = createMetadata(trustee, name, request.getNameKey(), parent, type, request.getMediaType());
            encryptAndSaveData(trustee, metadataEntity, bytes);
            response = buildProcessDataResponse(metadataEntity.getExternalId(), theDataObject(metadataEntity) + " was successfully added to the Circle '" + trustee.getCircle().getName() + "'.");
        }

        return response;
    }

    private ProcessDataResponse processUpdateData(final ProcessDataRequest request) {
        final MetadataEntity entity = findMetadataAndTrustee(request);
        FeatureFolder.refuseIf(FeatureFolder.isFeature(dao, entity));
        Thumbnails.refuseIf(Thumbnails.isThumbnail(entity));
        if (request.getDataName() != null) {
            refuseRoot(entity);
        }
        throwConditionalException((request.getData() != null) && Objects.equals(Constants.FOLDER_TYPENAME, entity.getType().getName()),
                ReturnCode.ILLEGAL_ACTION, "Folders have no content.");
        if (request.getData() != null) {
            // Before the first row is held: a chamber takes no inline content.
            ChamberContent.refuseInline(entity.getCircle(), request.getData());
            // The content and thumbnails are replaced; their rows are held
            // before the Data Object's own row changes, as a move or delete
            // takes them.
            dao.lockContentWithThumbnails(entity);
            // The first content of an object: its row is held, so a second
            // first write waits, and finds the content of this one.
            dao.findContentInfoForWrite(entity);
        }

        // Lock, then read anew: the seal is made from the whole row, so what was committed to it while this request
        // waited (a rename, a move, a media type) is read here, and the checks below see the row as it is.
        dao.lockObject(entity);
        dao.refresh(entity);

        // First, let's identify the folder if we're not updating it yet, only
        // after the name has also been checked.
        Long folderId = entity.getParentId();
        if (request.getFolderId() != null) {
            final MetadataEntity folder = checkFolder(entity, request.getFolderId());
            FeatureFolder.refuseIf(FeatureFolder.isFeatureFolder(dao, folder));
            folderId = folder.getId();
        }

        final String name = checkName(entity, request.getDataName(), folderId);
        // A new name comes with its own Name Key, or with none, so the old
        // one never outlives the name it was made from. A Name Key alone is
        // added to the present name, e.g. for an object stored before it.
        // Checked before anything is set, as the query flushes the managed entity.
        final String nameKey = ((request.getDataName() != null) || (request.getNameKey() != null)) ? request.getNameKey() : entity.getNameKey();
        checkNameKey(entity.getId(), nameKey, folderId);
        entity.setName(name);
        entity.setNameKey(nameKey);
        if (request.getMediaType() != null) {
            entity.setMediaType(request.getMediaType());
        }
        entity.setParentId(folderId);
        dao.save(entity);
        // Written here, before anything else is read: a name or Name Key which
        // another request took at the same moment, or a folder which was deleted
        // meanwhile, is answered as the checks before answer it.
        dao.flushChecked(() -> nameUsed(name), () -> new EDSException(ReturnCode.IDENTIFICATION_WARNING, NO_FOLDER));
        checkInlineSize(request.getData());
        checkData(entity, request.getData());

        return buildProcessDataResponse(entity.getExternalId(), theDataObject(entity) + " was successfully updated.");
    }

    private ProcessDataResponse processCopyData(final ProcessDataRequest request) {
        final TrusteeEntity targetTrustee = findTargetTrustee(request.getTargetCircleId());
        final MetadataEntity metadataEntity = findSourceEntity(request.getDataId());
        Thumbnails.refuseIf(Thumbnails.isThumbnail(metadataEntity));
        // By the kind of the Circles alone, also for an object without content, before the first lock.
        ChamberContent.refuseCrossing(metadataEntity.getCircle(), targetTrustee.getCircle());
        final String externalDataId = copyDataToTargetCircle(targetTrustee, metadataEntity, request, true);

        return buildProcessDataResponse(externalDataId, theDataObject(metadataEntity) + " was successfully copied from '"
                + metadataEntity.getCircle().getName() + "' to '" + targetTrustee.getCircle().getName() + "'.");
    }

    private ProcessDataResponse processMoveData(final ProcessDataRequest request) {
        final TrusteeEntity targetTrustee = findTargetTrustee(request.getTargetCircleId());
        final MetadataEntity metadataEntity = findSourceEntity(request.getDataId());
        Thumbnails.refuseIf(Thumbnails.isThumbnail(metadataEntity));
        // A move is a copy and a delete, which makes a new Data Object: refused as a copy is, before the first lock.
        ChamberContent.refuseCrossing(metadataEntity.getCircle(), targetTrustee.getCircle());
        // The move deletes the content and thumbnails at its end; their rows
        // are held from the start, in the order every such request takes them.
        dao.lockContentWithThumbnails(metadataEntity);
        // The row of the object follows, so the content which is being written
        // as its first is seen when it is copied, and not lost with the delete.
        dao.lockObject(metadataEntity);
        // The stored bytes of both Circles are written at the end, in the order
        // of their IDs, so two moves between them can't wait for each other.
        final String externalDataId = copyDataToTargetCircle(targetTrustee, metadataEntity, request, false);
        deleteMetaDataAndDataEntities(metadataEntity);

        return buildProcessDataResponse(externalDataId, theDataObject(metadataEntity) + " was successfully moved from '"
                + metadataEntity.getCircle().getName() + "' to '" + targetTrustee.getCircle().getName() + "'.");
    }

    private static ProcessDataResponse buildProcessDataResponse(final String externalDataId, final String returnMessage) {
        final ProcessDataResponse response = new ProcessDataResponse(returnMessage);
        response.setDataId(externalDataId);

        return response;
    }

    private MetadataEntity findMetadataAndTrustee(final ProcessDataRequest request) {
        final MetadataEntity entity = dao.findMetadataByMemberAndExternalId(member.getId(), request.getDataId());

        if (entity == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found.");
        }

        // Now, check if the member account is allowed to perform the requested
        // action. If not allowed, then an Exception is thrown.
        findTrustee(entity.getCircle().getExternalId());

        return entity;
    }

    private ProcessDataResponse processDeleteData(final ProcessDataRequest request) {
        final MetadataEntity entity = findMetadataAndTrustee(request);
        FeatureFolder.refuseIf(FeatureFolder.isFeature(dao, entity));
        refuseRoot(entity);

        if (Objects.equals(Constants.FOLDER_TYPENAME, entity.getType().getName())) {
            // If the Entity is a Folder, then we must check if it
            // currently has content, if so - then we cannot delete it. Its row
            // is held first, so what is added to it at this moment is either
            // seen by the count, or waits for the delete and finds the folder gone.
            dao.lockMetadata(entity);
            if (dao.countFolderContent(entity.getId()) > 0) {
                throw notEmpty();
            }
        }

        deleteMetaDataAndDataEntities(entity);
        // Written here, so what is added to the Data Object between the check
        // and the delete (a thumbnail) is answered as the check answers it.
        dao.flushChecked(null, ProcessDataManager::notEmpty);
        return new ProcessDataResponse(theDataObject(entity) + " has been removed from the Circle '" + entity.getCircle().getName() + "'.");
    }

    private TrusteeEntity findTargetTrustee(final String externalCircleId) {
        final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(externalCircleId, member.getExternalId());

        if (trustee == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The member has no trustee relationship with the target Circle '" + externalCircleId + "'.");
        }

        final Set<TrustLevel> trustLevels = EnumSet.of(TrustLevel.ADMIN, TrustLevel.WRITE);
        if (!trustLevels.contains(trustee.getTrustLevel())) {
            throw new EDSException(ReturnCode.AUTHORIZATION_WARNING, "Member is not permitted to perform this action for the target Circle.");
        }

        // Confirmed before the commit, as the source's row: the content is
        // written with the Circle Secret taken from it.
        return useTrustee(trustee);
    }

    /**
     * The Data Object to copy or move. A Member may see it with READ, but
     * copying or moving it needs WRITE or ADMIN in its Circle, checked here
     * before anything else, whether it has content or not; before, a move of
     * an object without content deleted it from a Circle the Member could
     * only read.
     */
    private MetadataEntity findSourceEntity(final String externalDataId) {
        final MetadataEntity entity = dao.findMetadataByMemberAndExternalId(member.getId(), externalDataId);
        if (entity == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "No data could be found for the given Data Id '" + externalDataId + "'.");
        }
        findTrustee(entity.getCircle().getExternalId());
        if (Objects.equals(Constants.FOLDER_TYPENAME, entity.getType().getName())) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "It is not permitted to copy or move folders.");
        }
        FeatureFolder.refuseIf(FeatureFolder.isEntry(entity));

        return entity;
    }

    /**
     * Copies the content to a new Data Object in the target Circle,
     * re-encrypted chunk by chunk (RUNTIME.md, "Content in JSON"), so large
     * content is never held in memory as a whole. A move removes the source
     * afterwards, so only a copy counts against the storage ceiling.
     */
    private String copyDataToTargetCircle(final TrusteeEntity trustee, final MetadataEntity oldMetadataEntity, final ProcessDataRequest request, final boolean addsContent) {
        final MetadataEntity folder = findParent(request.getTargetCircleId(), request.getTargetFolderId());
        FeatureFolder.refuseIf(FeatureFolder.isFeatureFolder(dao, folder));
        // The content row of the source before the row which is added: the delete of a Circle takes the content rows, and then
        // the rows of the Data Objects and folders, which this adds to and holds a key share of. With the content held, the row
        // of the Data Object is read anew: the name and the media type below are those committed with the content which is copied.
        final SourceContent locked = lockSourceAndReadAnew(oldMetadataEntity);
        final String name = nameInTarget(request, oldMetadataEntity);
        // A name which is taken in the target folder is refused as ADD refuses it.
        checkNameIsFree(name, folder.getId());
        // The Name Key is made with a key of the Circle, so the old one is
        // meaningless in the target Circle; only the request can give one.
        checkNameKey(null, request.getNameKey(), folder.getId());
        final MetadataEntity metadataEntity = createMetadata(trustee, name, request.getNameKey(), folder, oldMetadataEntity.getType(), oldMetadataEntity.getMediaType());
        copied = metadataEntity;
        if (locked != null) {
            final long sourceId = locked.id();
            final long sourceKeyId = locked.keyId();
            final TrusteeEntity sourceTrustee = findTrustee(oldMetadataEntity.getCircle().getExternalId());
            // Read again once the content is held: a rotation which began
            // while this waited gave the Trustee the secret the content may
            // now be on.
            refreshTrustee(sourceTrustee);
            final DataFormat.Context sourceContext = new DataFormat.Context(oldMetadataEntity.getCircle().getExternalId(), oldMetadataEntity.getExternalId(), sourceKeyId);
            final long lockedId = sourceId;
            final long sourceLength = dao.withConnection(connection -> EncryptedDataStore.length(connection, lockedId));
            // Read while the content is held, so a mark of damage is made for the content which is copied, and no other.
            final String sourceChecksum = dao.findChecksum(lockedId);
            if (addsContent) {
                StorageCeiling.check(settings, dao, 0, sourceLength);
            }
            final ContentCopier.Source source = new ContentCopier.Source(lockedId, sourceLength, unwrapCircleKey(sourceTrustee, sourceKeyId), sourceContext);

            final DataEntity target = new DataEntity();
            target.setMetadata(metadataEntity);
            target.setKey(trustee.getKey());
            target.setData(new byte[0]);
            target.setChecksum("pending");
            target.setSanityStatus(SanityStatus.OK);
            target.setSanityChecked(Utilities.newDate());
            dao.saveContent(target);
            final long targetId = target.getId();
            final DataFormat.Context targetContext = dataContext(target);
            final SecretEDSKey targetSecret = unwrapCircleKey(trustee);
            final HashAlgorithm algorithm = settings.getHashAlgorithm();
            final boolean large = sourceLength > settings.getDataMaxInlineSize();
            if (large) {
                takeTheSecondConnection();
            }
            dao.writeContent(trustee.getCircle().getId(), targetId, connection -> {
                dao.detach(target);
                try {
                    final String checksum = ContentCopier.copy(connection, readers, source, new ContentCopier.Target(targetId, targetSecret, targetContext),
                            settings.getStreamReadBatchSize(), algorithm, settings.getDataMaxInlineSize());
                    // Large content may have taken minutes, as an upload may.
                    return large ? LockTimeout.waitLongerAtTheEnd(connection, checksum) : checksum;
                } catch (EDSException e) {
                    // Content of a format which only a newer stone knows is no damage.
                    if (ContentCopier.isDamage(e) && !(e.getCause() instanceof UnsupportedFormatException)) {
                        damagedSource = new DamagedSource(lockedId, oldMetadataEntity.getExternalId(), sourceChecksum);
                    }
                    throw e;
                }
            });
        }

        return metadataEntity.getExternalId();
    }

    /** The name the Data Object has, unless the request gives it another: the way out of a name which is taken in the target. */
    private static String nameInTarget(final ProcessDataRequest request, final MetadataEntity source) {
        return (request.getDataName() != null) ? trimmedName(request.getDataName()) : source.getName();
    }

    /** The content row of a Data Object, held, and the key row of the secret it is on. */
    private record SourceContent(long id, long keyId) {
    }

    /**
     * Holds the content of the Data Object ({@link #lockSourceContent}) and then reads its row anew, without a lock. Whoever
     * replaces the content takes the content row before it changes the name or the media type, so what is read once the row is
     * held was committed with the content which is copied; what was read before may be older than the content. A Data Object
     * without content holds nothing, so it is looked at once more after the read: content is never taken from a Data Object
     * again, so if there is still none, there was none when the row was read; content which has come is held, and the row
     * read once more.
     *
     * @param object The Data Object to copy, which is read anew
     * @return The content row, or null if the Data Object has no content
     * @throws EDSException If the Data Object or its content was deleted meanwhile
     */
    private SourceContent lockSourceAndReadAnew(final MetadataEntity object) {
        SourceContent locked = lockSourceContent(object);
        readAnew(object);
        if (locked == null) {
            locked = lockSourceContent(object);
            if (locked != null) {
                readAnew(object);
            }
        }

        return locked;
    }

    /**
     * Reads the row of the Data Object anew, without a lock. A row which was deleted meanwhile ends the request, with the
     * answer of a request which waited for the row: the transaction can't go on after the failed read.
     *
     * @param object The Data Object, as read before
     * @throws EDSException If the Data Object was deleted meanwhile
     */
    private void readAnew(final MetadataEntity object) {
        try {
            dao.refresh(object);
        } catch (EntityNotFoundException e) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found, it was deleted meanwhile.", e);
        }
    }

    /**
     * Holds the content row of the Data Object while it is read: the rotation of the Circle Secret replaces the
     * content and its secret together, and without it, could do so between reading the secret and the content.
     * A row which was replaced by an update while this waited is looked for again, so the new content of the same
     * Data Object is copied.
     *
     * @param object The Data Object to copy
     * @return The content row, or null if the Data Object has no content
     * @throws EDSException If the content was deleted while this waited
     */
    private SourceContent lockSourceContent(final MetadataEntity object) {
        Object[] info = dao.findContentInfo(object);
        if (info == null) {
            return null;
        }
        long sourceId = (Long) info[0];
        Long sourceKeyId = dao.lockData(sourceId);
        for (int tries = 0; (sourceKeyId == null) && (info != null) && (tries < MAX_REPLACED); tries++) {
            info = dao.findContentInfo(object);
            if (info != null) {
                sourceId = (Long) info[0];
                sourceKeyId = dao.lockData(sourceId);
            }
        }
        if (sourceKeyId == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The content of " + theDataObject(object) + " was deleted meanwhile.");
        }

        return new SourceContent(sourceId, sourceKeyId);
    }

    /**
     * A copy of large content reads its source with a connection of its own, besides the one it writes with, and
     * takes as long as the content: so it counts two slots, and keeps them for as long as a stream may take. Over the
     * limit, it is answered busy before the first byte is read, and the transaction is rolled back.
     */
    private void takeTheSecondConnection() {
        final WriteLimit.Token slot = writeToken();
        if (slot != null) {
            slot.addSecond();
            slot.extend(settings.getStreamTransactionTimeout() * 1000L);
        }
    }

    private void checkData(final MetadataEntity metadata, final byte[] bytes) {
        if (bytes != null) {
            final TrusteeEntity trustee = findTrustee(metadata.getCircle().getExternalId());
            // The old content is replaced, without loading it; its thumbnail
            // no longer matches.
            dao.deleteThumbnails(metadata);
            dao.deleteContent(metadata);
            encryptAndSaveData(trustee, metadata, bytes);
        }
    }

    private void checkInlineSize(final byte[] bytes) {
        if ((bytes != null) && (bytes.length > settings.getDataMaxInlineSize())) {
            throw new EDSException(ReturnCode.CONTENT_TOO_LARGE, "The data is larger than the " + settings.getDataMaxInlineSize()
                    + " bytes allowed in the request; upload it with the content endpoint (PUT " + Constants.REST_DATA_BASE + Constants.REST_DATA_CONTENT + ").");
        }
    }

    private void encryptAndSaveData(final TrusteeEntity trustee, final MetadataEntity metadataEntity, final byte[] bytes) {
        if (bytes != null) {
            final KeyEntity keyEntity = trustee.getKey();
            final SecretEDSKey circleSecret = unwrapCircleKey(trustee);

            // A new object key (random HKDF salt) on every write, see
            // DataFormat and DATA.md, "Format, version 1".
            try {
                final DataEntity toSave = new DataEntity();
                toSave.setMetadata(metadataEntity);
                toSave.setKey(keyEntity);
                toSave.setData(DataFormat.encrypt(circleSecret, dataContext(toSave), bytes));
                // An update has removed the old content already.
                StorageCeiling.check(settings, dao, 0, toSave.getData().length);
                toSave.setChecksum(crypto.generateChecksum(toSave.getData()));
                toSave.setSanityStatus(SanityStatus.OK);
                toSave.setSanityChecked(Utilities.newDate());
                dao.saveContent(toSave);
            } finally {
                // Actively overwrite the raw Object bytes, so it no longer
                // can be read unencrypted.
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    private DataTypeEntity findDataType(final String typeName) {
        DataTypeEntity entity = null;

        if (typeName != null) {
            entity = dao.findDataTypeByName(typeName);
            if (entity == null) {
                throw new EDSException(ReturnCode.INTEGRITY_WARNING, "Cannot find a matching DataType for the Object.");
            }
        }

        if (entity == null) {
            entity = dao.findDataTypeByName(Constants.DATA_TYPENAME);
        }

        return entity;
    }

    private MetadataEntity findParent(final String circleId, final String folderId) {
        final MetadataEntity entity;

        if (folderId != null) {
            entity = dao.findMetadataByMemberAndExternalId(member.getId(), folderId);
            if ((entity == null) || !Objects.equals(Constants.FOLDER_TYPENAME, entity.getType().getName())) {
                throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "Provided FolderId '" + folderId + "' is not a folder.");
            }
            // A folder of another Circle is never a parent, as UPDATE has it
            // (checkFolder); before, ADD, COPY and MOVE took one.
            throwConditionalException(!Objects.equals(entity.getCircle().getExternalId(), circleId),
                    ReturnCode.ILLEGAL_ACTION, "The folder belongs to another Circle.");
        } else {
            entity = dao.findRootByMemberCircle(member.getId(), circleId);
            // The root is only found for a Trustee: a Member who was removed from the Circle since the request was authorized
            // finds none, and that says nothing about the Circle.
            if (entity == null) {
                throwConditionalNullException(dao.findTrusteeByCircleAndMember(circleId, member.getExternalId()),
                        ReturnCode.AUTHORIZATION_WARNING, NO_LONGER_PERMITTED);
            }
            // BugReport #57 states that an NPE was thrown. However, it
            // seems that the database might have entered into a strange
            // inconsistency, hence this Exception.
            //   The Circle must be manually corrected, which can be done
            // by simply adding a metadata record with the root folder
            throwConditionalNullException(entity,
                    ReturnCode.INTEGRITY_ERROR, "No Parent could be found for the Circle '" + circleId + "', please contact the administrators.");
        }

        return entity;
    }

    private ProcessDataResponse createFolder(final TrusteeEntity trustee, final ProcessDataRequest request, final String name) {
        final MetadataEntity parent = findParent(request.getCircleId(), request.getFolderId());
        final DataTypeEntity folderType = dao.findDataTypeByName(Constants.FOLDER_TYPENAME);
        final MetadataEntity folder = createMetadata(trustee, name, request.getNameKey(), parent, folderType, null);

        final ProcessDataResponse response = new ProcessDataResponse("The Folder '" + name + "' was successfully added to the Circle '" + trustee.getCircle().getName() + "'.");
        response.setDataId(folder.getExternalId());

        return response;
    }

    private MetadataEntity createMetadata(final TrusteeEntity trustee, final String name, final String nameKey, final MetadataEntity parent, final DataTypeEntity dataType, final String mediaType) {
        final MetadataEntity entity = new MetadataEntity();
        entity.setMediaType(mediaType);
        entity.setCircle(trustee.getCircle());
        entity.setName(name);
        entity.setNameKey(nameKey);
        entity.setParentId(parent.getId());
        entity.setType(dataType);
        // Written at once, so a name which another request took at the same
        // moment, or a folder, a Data Type or a Circle which was deleted
        // meanwhile, is answered with a warning which says what it was, and not
        // as an error of the database: the name and the folder as the checks
        // before answer them, the Data Type and the Circle with the same code
        // and a text of their own.
        dao.saveCheckedByConstraint(entity, () -> new EDSException(ReturnCode.IDENTIFICATION_WARNING, NAME_TAKEN),
                violated -> new EDSException(ReturnCode.IDENTIFICATION_WARNING, gone(violated, parent.isRoot())));

        return entity;
    }

    /**
     * What is gone, by the foreign key which the database says was violated.
     * The row has three: the Data Type, the Circle and the folder. A Circle
     * which is deleted takes its folders with it, and the database names one of the two
     * keys, PostgreSQL by the text of the internal numbers of its triggers. So the
     * folder decides and not the key: the root folder goes only with its Circle.
     *
     * @param violated The lower case text of the database's failure
     * @param inRoot   Whether the row was to be made in the root folder of the Circle
     * @return The answer
     */
    static String gone(final String violated, final boolean inRoot) {
        final String text;
        if (violated.contains(DATATYPE_KEY)) {
            text = NO_TYPE;
        } else if (inRoot) {
            text = NO_CIRCLE;
        } else {
            text = NO_FOLDER;
        }

        return text;
    }

    /**
     * The name, trimmed and with its spaces made plain once ({@link #labelOf(String)}): what is stored is what was checked, and a
     * name which has nothing but white space or control characters (all
     * below U+0021 go) is no name.
     *
     * @param name The name of the request
     * @return The name without what surrounds it
     * @throws EDSException With VERIFICATION_WARNING if nothing is left
     */
    private static String trimmedName(final String name) {
        final String trimmed = labelOf(name);
        throwConditionalException(trimmed.isEmpty(),
                ReturnCode.VERIFICATION_WARNING, "The name of the Data Object is invalid: it is empty.");

        return trimmed;
    }

    /**
     * Refuses a name which is taken in the folder, ignoring case, with the
     * answer ADD, COPY and MOVE give, and the database's own check gives, to
     * the request which loses a race for the name.
     */
    private void checkNameIsFree(final String name, final Long folderId) {
        if (dao.checkIfNameIsUsed(null, name, folderId)) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NAME_TAKEN);
        }
    }

    private static EDSException nameUsed(final String name) {
        return new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The name '" + name + "' provided is already being used in the given folder.");
    }

    private static EDSException notEmpty() {
        return new EDSException(ReturnCode.INTEGRITY_WARNING, "The Folder cannot be removed as it is not empty.");
    }

    private static void refuseRoot(final MetadataEntity entity) {
        throwConditionalException(entity.isRoot(), ReturnCode.ILLEGAL_ACTION, ROOT_FIXED);
    }

    private void deleteMetaDataAndDataEntities(final MetadataEntity entity) {
        // The content may be large; it is deleted without loading it. A
        // thumbnail goes with its Data Object (a moved one doesn't keep it).
        dao.lockContentWithThumbnails(entity);
        // Then the row of the Data Object, after the content rows (the order of
        // the locks): where the first content is being written, it holds the row,
        // and what is stored for the object is read once that is committed.
        dao.lockObject(entity);
        dao.deleteThumbnails(entity);
        dao.deleteContent(entity);
        dao.delete(entity);
    }

    /**
     * <p>It is possible to move Data from one Folder to another. However,
     * it is not permitted to move a Folder, as this is fairly problematic
     * due to the restraints in the Data Model, which has been added to
     * prevent looping models.</p>
     *
     * <p>For the same reason, the FolderId must internally remain a number, so
     * it can be checked for consistency - although the externally exposed Id
     * is the UUID or ExternalId value.</p>
     *
     * @param entity   Data Entity to check the Folder of
     * @param folderId The External ID of the Folder to check
     * @return Metadata Entity of the Folder
     */
    private MetadataEntity checkFolder(final MetadataEntity entity, final String folderId) {
        final MetadataEntity folder = dao.findMetadataByMemberAndExternalId(member.getId(), folderId);
        throwConditionalNullException(folder,
                ReturnCode.INTEGRITY_WARNING, "No existing Folder could be found.");
        // Only a folder is a parent, as for ADD, COPY and MOVE (findParent):
        // under a Data Object, its thumbnail or an entry, an object is in no
        // listing, and the row it is under can't be deleted.
        throwConditionalException(!Objects.equals(Constants.FOLDER_TYPENAME, folder.getType().getName()),
                ReturnCode.IDENTIFICATION_WARNING, "Provided FolderId '" + folderId + "' is not a folder.");

        final Long currentCircleId = entity.getCircle().getId();
        final Long foundCircleId = folder.getCircle().getId();

        throwConditionalException(!Objects.equals(currentCircleId, foundCircleId),
                ReturnCode.ILLEGAL_ACTION, "Moving Data from one Circle to another is not permitted.");
        throwConditionalException(Objects.equals(Constants.FOLDER_TYPENAME, entity.getType().getName()),
                ReturnCode.ILLEGAL_ACTION, "It is not permitted to move Folders.");

        return folder;
    }

    private String checkName(final MetadataEntity entity, final String name, final Long folderId) {
        final String theName = (name != null) ? trimmedName(name) : entity.getName();

        if (dao.checkIfNameIsUsed(entity.getId(), theName, folderId)) {
            throw nameUsed(theName);
        }

        return theName;
    }

    /**
     * In a chamber (E2E.md) the name is ciphertext which differs each time, so
     * {@link #checkName(MetadataEntity, String, Long)} can't find a repeated
     * name; the client sends a Name Key, a keyed hash of the name, and that
     * is kept unique within the folder instead.
     *
     * @param metadataId The Data Object which may keep its own Name Key, or
     *                   null for a new one
     * @param nameKey    The Name Key, or null if none was given
     * @param folderId   The folder the Data Object is or goes in
     */
    private void checkNameKey(final Long metadataId, final String nameKey, final Long folderId) {
        if ((nameKey != null) && dao.checkIfNameKeyIsUsed(metadataId, nameKey, folderId)) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NAME_TAKEN);
        }
    }

    /**
     * <p>Wrapper method to ensure that the data object is always presented the
     * same way. The method simply returns the Data Object plus the data name.</p>
     *
     * @param metadata Metadata Entity to read the name from
     * @return String starting with 'the Data Object' and then the data name quoted
     */
    private static String theDataObject(final MetadataEntity metadata) {
        return "The Data Object '" + metadata.getName() + "'";
    }
}
