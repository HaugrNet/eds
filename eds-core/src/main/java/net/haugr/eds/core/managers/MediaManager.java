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
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.responses.DownloadTokenResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import javax.crypto.spec.SecretKeySpec;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.SessionEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.stream.ContentPolicy;

/**
 * <p>Media support for the PWA (BEHAVIOUR.md, "Sessions and download tokens" and
 * "Data"): download tokens and thumbnails.</p>
 *
 * <p>A download token lets a client without custom headers, like the
 * {@code <img>} and {@code <video>} elements of a browser, read the content
 * of one Data Object. It holds the key of that one content (not the Session
 * token and no key of the Member), the Member, the row of the Session it was
 * made with, the version of the Circle Secret, the ETag of the content and an
 * expiry, sealed with the MasterKey wrap key (DATA.md, "The download token"), with the
 * ID of the Data Object and the lookup hash of its Session in the AAD. The
 * AAD goes into the derivation of the subkey of the seal ({@code ValueSeal}),
 * and the lookup hash is in the database only for as long as the Session is:
 * so once the Session has ended, the token, the MasterKey and a copy of the
 * database made afterwards don't open it. Nothing else is stored: the token ends at its
 * expiry, when its Session ends, when the Member no longer reads the Circle,
 * when the content is replaced or re-encrypted, or when the MasterKey
 * changes.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class MediaManager extends AbstractManager<DataDao, EDSResponse, Authentication> {

    private static final String DOWNLOAD_AAD = "eds/download|";
    private static final int TOKEN_VERSION = 2;
    // The format of the token: the version, the row of its Session, then what is sealed.
    private static final int TOKEN_HEAD = 1 + Long.BYTES;
    private static final String INVALID_TOKEN = "The download token is invalid or has expired.";

    public MediaManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new DataDao(entityManager));
    }

    /**
     * Not used; see the methods for the single requests.
     */
    @Override
    public EDSResponse perform(final Authentication request) {
        throw new EDSException(ReturnCode.ILLEGAL_SERVICE, "Use the media methods.");
    }

    /**
     * Creates a download token for the content of a Data Object, which the
     * Member may read. The token holds the key of this one content, not the
     * Session token.
     *
     * @param sessionToken The Session token
     * @param dataId       The Data Object
     * @return The token and its expiry
     */
    public DownloadTokenResponse downloadToken(final byte[] sessionToken, final String dataId) {
        verifyRequest(request(sessionToken), Permission.FETCH_DATA);
        final MetadataEntity metadata = findDataObject(dataId);
        final TrusteeEntity trustee = findTrustee(metadata.getCircle().getExternalId());
        // An entry of a feature which is switched off, or past its age, isn't read (FEATURES.md).
        throwConditionalException(FeatureFolder.isHidden(dao, metadata),
                ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found.");
        final DownloadDataManager.Located located = DownloadDataManager.locate(dao, member, metadata);

        final LocalDateTime lifetime = Utilities.newDate().plusMinutes(settings.getDownloadTokenLifetime());
        final LocalDateTime sessionEnd = member.getSessionExpire();
        final LocalDateTime expires = ((sessionEnd != null) && sessionEnd.isBefore(lifetime)) ? sessionEnd : lifetime;

        final DataFormat.Context context = new DataFormat.Context(metadata.getCircle().getExternalId(), metadata.getExternalId(), located.keyId());
        final SecretEDSKey objectKey = DataFormat.objectKey(unwrapCircleKey(trustee, located.keyId()), context, located.header().salt());
        final byte[] encoded = objectKey.getEncoded();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(TOKEN_VERSION);
            out.writeLong(expires.toEpochSecond(ZoneOffset.UTC));
            out.writeLong(session.getId());
            out.writeUTF(member.getExternalId());
            out.writeLong(located.keyId());
            out.writeUTF(located.etag());
            out.writeInt(encoded.length);
            out.write(encoded);
        } catch (IOException e) {
            throw new EDSException(ReturnCode.CRYPTO_ERROR, "The download token could not be made.", e);
        }
        Arrays.fill(encoded, (byte) 0);
        final byte[] payload = bytes.toByteArray();
        final byte[] sealed = Base64.getDecoder().decode(crypto.sealWithMasterKey(aad(metadata.getExternalId(), session), payload));
        Arrays.fill(payload, (byte) 0);
        final byte[] token = ByteBuffer.allocate(TOKEN_HEAD + sealed.length).put((byte) TOKEN_VERSION).putLong(session.getId()).put(sealed).array();

        final DownloadTokenResponse response = new DownloadTokenResponse();
        response.setToken(Base64.getUrlEncoder().withoutPadding().encodeToString(token));
        response.setExpires(expires.withNano(0));

        return response;
    }

    /**
     * Opens a download token for the given Data Object.
     *
     * @param downloadToken The token, URL-safe Base64
     * @param dataId        The Data Object of the request
     * @return What the token holds
     * @throws EDSException with AUTHENTICATION_WARNING, if the token is
     *                      invalid, for another Data Object, or expired
     */
    public DownloadGrant openDownloadToken(final String downloadToken, final String dataId) {
        final byte[] token = decode(downloadToken);
        // A token whose Session is gone is only a bad token: its seal holds to the lookup hash of the Session, which went with it.
        final SessionEntity found = sessionOf(token);
        if ((token.length == 0) || (found == null)) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, INVALID_TOKEN);
        }
        final byte[] payload;
        try {
            final String sealed = Base64.getEncoder().encodeToString(Arrays.copyOfRange(token, TOKEN_HEAD, token.length));
            payload = crypto.openGivenWithMasterKey(aad(dataId, found), sealed);
        } catch (RuntimeException e) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, INVALID_TOKEN, e);
        }

        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            if (in.readByte() != TOKEN_VERSION) {
                throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, INVALID_TOKEN);
            }
            if (Utilities.newDate().toEpochSecond(ZoneOffset.UTC) >= in.readLong()) {
                throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, INVALID_TOKEN);
            }
            final long sessionId = in.readLong();
            if (sessionId != found.getId()) {
                throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, INVALID_TOKEN);
            }
            final Claims claims = new Claims(in.readUTF(), in.readLong(), in.readUTF());
            final byte[] encoded = new byte[in.readInt()];
            in.readFully(encoded);
            final KeyAlgorithm algorithm = KeyAlgorithm.AES_GCM_256;
            final SecretEDSKey objectKey = new SecretEDSKey(algorithm, new SecretKeySpec(encoded, algorithm.getName()));
            Arrays.fill(encoded, (byte) 0);

            return new DownloadGrant(sessionId, claims.memberId(), claims.keyId(), claims.etag(), objectKey);
        } catch (EDSException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, INVALID_TOKEN, e);
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
    }

    /**
     * Stores the thumbnail of a Data Object, replacing an existing one. The
     * client makes the image; it is stored encrypted like any content, and
     * the server never reads it.
     *
     * @param sessionToken The Session token
     * @param dataId       The Data Object
     * @param mediaType    Media type of the image
     * @param image        The image
     * @return The response, with the ID of the thumbnail
     */
    public ProcessDataResponse storeThumbnail(final byte[] sessionToken, final String dataId, final String mediaType, final byte[] image) {
        verifyRequest(request(sessionToken), Permission.PROCESS_DATA);
        enterWrite();
        final MetadataEntity metadata = findDataObject(dataId);
        FeatureFolder.refuseIf(FeatureFolder.isEntry(metadata));
        Thumbnails.refuseIf(Thumbnails.isThumbnail(metadata));
        final TrusteeEntity trustee = findTrustee(metadata.getCircle().getExternalId());
        final String type = (mediaType != null) ? mediaType.trim().toLowerCase(Locale.ROOT) : null;
        throwConditionalException((type == null) || !ContentPolicy.THUMBNAIL_TYPES.contains(type),
                ReturnCode.VERIFICATION_WARNING, "A thumbnail must be one of " + String.join(", ", ContentPolicy.THUMBNAIL_TYPES.stream().sorted().toList()) + '.');
        throwConditionalException((image == null) || (image.length == 0),
                ReturnCode.VERIFICATION_WARNING, "The thumbnail is empty.");
        throwConditionalException(image.length > Constants.MAX_THUMBNAIL_SIZE,
                ReturnCode.CONTENT_TOO_LARGE, "A thumbnail may have at most " + Constants.MAX_THUMBNAIL_SIZE + " bytes.");
        // The image of a chamber is sealed by its client: refused before any row is held.
        ChamberContent.refuseUnsealed(trustee.getCircle(), image);

        // The row of the Data Object is held, so two thumbnails of it at the
        // same moment come one after the other, the second replacing the
        // first, and a Data Object deleted meanwhile is answered as gone. The
        // content rows of the Data Object and its thumbnails come before it,
        // in the order of the locks (RUNTIME.md, "The one order"): the
        // thumbnail which is replaced goes with its content.
        dao.lockContentWithThumbnails(metadata);
        dao.lockObject(metadata);
        // The stored bytes are written once the Trustee row is held (RUNTIME.md, "The one order").
        dao.holdStoredBytes();
        dao.deleteThumbnails(metadata);
        final MetadataEntity thumbnail = new MetadataEntity();
        thumbnail.setCircle(metadata.getCircle());
        thumbnail.setParentId(metadata.getId());
        thumbnail.setType(dao.findDataTypeByName(Constants.THUMBNAIL_TYPENAME));
        thumbnail.setMediaType(type);
        thumbnail.setName(Constants.THUMBNAIL_PREFIX + metadata.getExternalId());
        dao.saveChecked(thumbnail, () -> new EDSException(ReturnCode.PRECONDITION_FAILED,
                        "A thumbnail of the Data Object was stored by another request at the same moment; try again."),
                () -> new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found, it was deleted meanwhile."));
        encryptAndSave(dao, trustee, thumbnail, image);
        confirmTrusteesAndWriteStoredBytes(dao);

        final ProcessDataResponse response = new ProcessDataResponse("The thumbnail of '" + metadata.getName() + "' was stored.");
        response.setDataId(thumbnail.getExternalId());

        return response;
    }

    /** What a token holds besides its expiry, Session and key. */
    private record Claims(String memberId, long keyId, String etag) {
    }

    /** The token as bytes, if it is one of this format: the version, the row of its Session, and something sealed; else empty. */
    private static byte[] decode(final String downloadToken) {
        if (downloadToken == null) {
            return new byte[0];
        }
        final byte[] token;
        try {
            token = Base64.getUrlDecoder().decode(downloadToken.trim());
        } catch (IllegalArgumentException _) {
            return new byte[0];
        }

        return ((token.length > TOKEN_HEAD) && (token[0] == TOKEN_VERSION)) ? token : new byte[0];
    }

    /** The Session which the token names, if it is still in the database. */
    private SessionEntity sessionOf(final byte[] token) {
        return (token.length == 0) ? null : dao.find(SessionEntity.class, ByteBuffer.wrap(token, 1, Long.BYTES).getLong());
    }

    /**
     * What the seal of a token holds to: the Data Object, and the lookup hash of the Session which the token was made
     * with. The hash is made from the Session token, which the stone doesn't keep, and is in the database only while
     * the Session is: as it goes into the subkey of the seal, a copy of the database made after the Session ended
     * doesn't open the token, with the MasterKey or without.
     */
    private static String aad(final String dataId, final SessionEntity session) {
        return DOWNLOAD_AAD + dataId + '|' + session.getChecksum();
    }

    private MetadataEntity findDataObject(final String dataId) {
        final MetadataEntity metadata = dao.findMetadataByMemberAndExternalId(member.getId(), dataId);
        throwConditionalNullException(metadata,
                ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found.");
        throwConditionalException(Objects.equals(Constants.FOLDER_TYPENAME, metadata.getType().getName()),
                ReturnCode.ILLEGAL_ACTION, "Folders have no content.");

        return metadata;
    }

    private static Authentication request(final byte[] token) {
        throwConditionalException((token == null) || (token.length == 0),
                ReturnCode.AUTHENTICATION_WARNING, "The Authorization header with a Session token is missing.");
        final Authentication request = new Authentication();
        request.setCredentialType(CredentialType.SESSION);
        request.setCredential(token);
        return request;
    }
}
