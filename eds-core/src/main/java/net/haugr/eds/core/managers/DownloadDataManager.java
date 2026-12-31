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

import jakarta.persistence.EntityManager;
import java.util.Objects;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.DamagedContentException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.stream.ByteRange;
import net.haugr.eds.core.stream.ContentDownload;

/**
 * <p>Prepares a content download (RUNTIME.md, "Download"): authenticates the
 * Session, checks the access, reads the header and size of the stored
 * content (not the content), and resolves Range and If-Range. Everything
 * that can fail before the response starts fails here; the streaming itself
 * is {@link net.haugr.eds.core.stream.ContentStreamer}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class DownloadDataManager extends AbstractManager<DataDao, EDSResponse, FetchDataRequest> {

    private static final String NOT_FOUND = "The Data Object could not be found.";

    public DownloadDataManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new DataDao(entityManager));
    }

    /**
     * Prepares the download.
     *
     * @param sessionToken The Session token
     * @param dataId       The Data Object
     * @param rangeHeader  Range header, or null
     * @param ifRange      If-Range header, or null
     * @return The prepared download
     */
    public ContentDownload prepare(final byte[] sessionToken, final String dataId, final String rangeHeader, final String ifRange) {
        if ((sessionToken == null) || (sessionToken.length == 0)) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "The Authorization header with a Session token is missing.");
        }
        final FetchDataRequest request = new FetchDataRequest();
        request.setCredentialType(CredentialType.SESSION);
        request.setCredential(sessionToken);
        request.setDataId(dataId);
        verifyRequest(request, Permission.FETCH_DATA);

        return prepareContent(null, dataId, rangeHeader, ifRange);
    }

    /**
     * Prepares the download of a request which came with a download token
     * (BEHAVIOUR.md, "Sessions and download tokens"): the Session of the token
     * must still be there, the Member must still read the Circle, and the
     * content must still be the one which the token was made for. No key of the
     * Member is opened.
     *
     * @param grant       What the token holds
     * @param dataId      The Data Object
     * @param rangeHeader Range header, or null
     * @param ifRange     If-Range header, or null
     * @return The prepared download
     */
    public ContentDownload prepare(final DownloadGrant grant, final String dataId, final String rangeHeader, final String ifRange) {
        verifyGrant(grant.sessionId(), grant.memberId(), Permission.FETCH_DATA);

        return prepareContent(grant, dataId, rangeHeader, ifRange);
    }

    /**
     * What is stored of the content of a Data Object, and how it is described, both as they were at one moment.
     *
     * @param id           Internal ID of the content
     * @param keyId        The key row of the Circle Secret it is encrypted with
     * @param storedLength Length of what is stored, header included
     * @param size         Length of the plaintext
     * @param header       Header of the stored format
     * @param etag         Quoted ETag
     * @param described    The ID, media type and name of the Data Object
     */
    record Located(long id, long keyId, long storedLength, long size, DataFormat.Header header, String etag, ContentDownload.Described described) {
    }

    /**
     * Finds the stored content of a Data Object, and reads its header (not the
     * content), its name and its media type, all with one statement, which
     * also asks for the Trustee row of the Member: so the headers of a
     * download belong to its content, and a Member who was taken out of the
     * Circle since the Data Object was looked up is told nothing of it.
     *
     * @param dao      The Dao
     * @param member   The Member who reads
     * @param metadata The Data Object
     * @return The stored content
     * @throws EDSException if there is no content, or it is damaged, or the Data Object is gone for the Member
     */
    static Located locate(final DataDao dao, final MemberEntity member, final MetadataEntity metadata) {
        final EncryptedDataStore.Location found = dao.withConnection(connection ->
                EncryptedDataStore.locate(connection, metadata.getId(), member.getId(), DataFormat.HEADER_BYTES));
        if (found == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NOT_FOUND);
        }
        final EncryptedDataStore.StoredHead stored = found.stored();
        if (stored == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Data Object has no content.");
        }
        if (stored.storedLength() < DataFormat.HEADER_BYTES) {
            throw new DamagedContentException(found.dataId(), metadata.getExternalId(), found.checksum(),
                    new EDSException(ReturnCode.INTEGRITY_ERROR, "The stored content is damaged."));
        }
        final ContentSizes.Checked checked = ContentSizes.check(stored, found.dataId(), metadata.getExternalId(), found.checksum());
        final DataFormat.Header header = checked.header();
        final ContentDownload.Described described = new ContentDownload.Described(metadata.getExternalId(), found.mediaType(), found.name());

        return new Located(found.dataId(), found.keyId(), stored.storedLength(), checked.size(), header, DataFormat.etag(header), described);
    }

    /**
     * The access of the Member and the stored content of a Data Object.
     *
     * @param trustee The Trustee of the Member in the Circle
     * @param located The stored content, with its header and size
     */
    private record Access(TrusteeEntity trustee, Located located) {
    }

    private Access access(final MetadataEntity metadata) {
        // Finding the Trustee checks the access, so it comes before anything
        // about the content is looked at or told.
        final TrusteeEntity trustee = findTrustee(metadata.getCircle().getExternalId());
        return new Access(trustee, locate(dao, member, metadata));
    }

    private ContentDownload prepareContent(final DownloadGrant grant, final String dataId, final String rangeHeader, final String ifRange) {
        final MetadataEntity metadata = dao.findMetadataByMemberAndExternalId(member.getId(), dataId);
        // An entry of a feature which is switched off, or past its age, isn't read (FEATURES.md).
        if ((metadata == null) || FeatureFolder.isHidden(dao, metadata)) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NOT_FOUND);
        }
        if (Objects.equals(Constants.FOLDER_TYPENAME, metadata.getType().getName())) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "Folders have no content.");
        }
        // Damaged content is refused before the token is checked.
        final Access access = access(metadata);
        final Located located = access.located();
        final String etag = located.etag();
        // A token holds the key of the content it was made for, so it isn't
        // used for other content, and it ends when the content is replaced or
        // re-encrypted.
        if ((grant != null) && ((located.keyId() != grant.keyId()) || !Objects.equals(etag, grant.etag()))) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "The download token is for content which has changed.");
        }
        final long storedLength = located.storedLength();
        final DataFormat.Header header = located.header();
        final long size = located.size();

        // If-Range: only serve the range if the content hasn't changed.
        final boolean useRange = (ifRange == null) || Objects.equals(ifRange.trim(), etag);
        final ByteRange range = ByteRange.parse(useRange ? rangeHeader : null, size);
        if (range.kind() == ByteRange.Kind.UNSATISFIABLE) {
            final EDSResponse error = new EDSResponse(ReturnCode.RANGE_NOT_SATISFIABLE, "The range is outside the " + size + " bytes of the content.");
            return ContentDownload.unsatisfiable(error, header, storedLength, etag);
        }

        final long keyId = located.keyId();
        final DataFormat.Context context = new DataFormat.Context(metadata.getCircle().getExternalId(), metadata.getExternalId(), keyId);
        final long id = located.id();
        final ContentDownload.Stored stored = new ContentDownload.Stored(id, header, storedLength, etag);
        final ContentDownload.Described described = located.described();
        if (grant != null) {
            return ContentDownload.preparedWithObjectKey(stored, described, context, range, grant.objectKey()).byMember(member.getId());
        }
        final TrusteeEntity trustee = access.trustee();
        final ContentDownload download = ContentDownload.prepared(stored, described, context, range, unwrapCircleKey(trustee, keyId)).byMember(member.getId());
        // Content on the retiring secret may be re-encrypted before it is
        // streamed (RUNTIME.md, "Rotating a Circle Secret"), so the new secret
        // goes with it.
        return (trustee.getKey().getId() == keyId) ? download : download.rotating(new ContentDownload.Rotated(trustee.getKey().getId(), unwrapCircleKey(trustee)));
    }

    /**
     * Not used, the download has two steps; see {@link #prepare}.
     */
    @Override
    public EDSResponse perform(final FetchDataRequest request) {
        throw new EDSException(ReturnCode.ILLEGAL_SERVICE, "Use prepare for downloads.");
    }
}
