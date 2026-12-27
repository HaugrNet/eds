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
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Objects;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.DataStreams;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.stream.PacedInput;
import net.haugr.eds.core.stream.RateFloor;
import net.haugr.eds.core.stream.StreamLimit;

/**
 * <p>Uploads the content of a Data Object as a stream (PLAN.md, S2).
 * The content is encrypted chunk by chunk in the §4 format while the
 * database reads it, with the SHA-512 of the ciphertext computed on the way.
 * Any existing content is replaced; the caller's transaction decides, so a
 * failed or interrupted upload leaves the previous content in place.</p>
 *
 * <p>The length of the content is normally given (Content-Length), which
 * allows refusing content that is too large before reading it, and writing
 * it to the database as it arrives. Without a length, e.g. from a pipe, the
 * content is read to its end; see {@link #writeToTheEnd}.</p>
 *
 * <p>Authentication is by Session only (the token from the Authorization
 * header), as the body is the raw content.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class UploadDataManager extends AbstractManager<DataDao, ProcessDataResponse, ProcessDataRequest> {

    /** The answer to an upload which the database failed, without the database's own text. */
    static final String DATABASE_FAILED = "The upload failed and was rolled back, as the database failed; the stone's log has the cause.";
    /** The answer to an upload which failed while its body was read, the same for every cause, which is not told. */
    static final String ROLLED_BACK = "The upload failed and was rolled back: the body ended early, it arrived too slowly, or the connection failed.";
    /** The answer to an If-None-Match which is not the star. */
    static final String IF_NONE_MATCH_STAR_ONLY = "If-None-Match is only understood as '*' (store only if the Data Object has no content); "
            + "a list or an ETag is not read.";
    /** The answer to an upload with If-None-Match: * to a Data Object which has content. */
    static final String CONTENT_EXISTS = "The content exists already (If-None-Match).";
    private static final int MAX_CAUSES = 12;
    /** How long the end of an upload waits for a lock, at least: the work of hours must not be lost for a row held a few seconds. */
    private static final long TAIL_LOCK_WAIT_MILLIS = 30_000;

    private final InputStream content;
    private final long length;
    private final String ifMatch;
    private final String ifNoneMatch;
    private String circleExternalId = null;

    public UploadDataManager(final Settings settings, final EntityManager entityManager, final InputStream content, final long length, final String ifMatch,
            final String ifNoneMatch) {
        super(settings, new DataDao(entityManager));
        this.content = content;
        this.length = length;
        this.ifMatch = ifMatch;
        this.ifNoneMatch = ifNoneMatch;
    }

    /**
     * Builds the internal request for the upload.
     *
     * @param sessionToken The Session token
     * @param dataId       The Data Object
     * @return Request
     */
    public static ProcessDataRequest request(final byte[] sessionToken, final String dataId) {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setCredentialType(CredentialType.SESSION);
        request.setCredential(sessionToken);
        request.setAction(Action.UPDATE);
        request.setDataId(dataId);

        return request;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ProcessDataResponse perform(final ProcessDataRequest request) {
        if ((request.getCredential() == null) || (request.getCredential().length == 0)) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "The Authorization header with a Session token is missing.");
        }
        // With a length, content that is too large is refused before any of
        // it is read; without one (a pipe), while it is read.
        final boolean lengthKnown = length >= 0;
        final long maxSize = settings.getStreamMaxObjectSize();
        if (lengthKnown && (length > maxSize)) {
            throw tooLarge(maxSize);
        }
        verifyRequest(request, Permission.PROCESS_DATA);
        // The holder of rows, not a waiter: not counted, so a Member's writes and uploads don't lock each other out; the
        // writes which wait for its rows are what is counted. It is told how long it waits for a lock all the same.
        exemptFromTheCount();

        final MetadataEntity metadata = dao.findMetadataByMemberAndExternalId(member.getId(), request.getDataId());
        if (metadata == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Data Object could not be found.");
        }
        if (Objects.equals(Constants.FOLDER_TYPENAME, metadata.getType().getName())) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "Folders have no content.");
        }
        FeatureFolder.refuseIf(FeatureFolder.isEntry(metadata));
        Thumbnails.refuseIf(Thumbnails.isThumbnail(metadata));

        // An upload holds a connection of the database while its body
        // arrives, as a download does while it is written: it takes a place
        // of the same limits, of the stone and of the Member, before the
        // body is read, and the body must arrive at the slowest pace.
        final StreamLimit.Place place = StreamLimit.SHARED.take(member.getId(), settings.getStreamMaxDownloads(), settings.getStreamMaxDownloadsPerMember(),
                settings.getStreamTransactionTimeout());
        // The body is the request's, which the HTTP layer closes: closing the paced input leaves it open.
        try (PacedInput paced = new PacedInput(content, RateFloor.start(settings.getStreamWriteTimeoutSeconds(), settings.getStreamMinRate()), place)) {
            return store(metadata, lengthKnown, maxSize, paced);
        } finally {
            place.release();
        }
    }

    /**
     * The Circle of the Data Object, for the announcement of the change.
     *
     * @return The Circle's Id, or null before the upload has reached the Data Object
     */
    public String circleId() {
        return circleExternalId;
    }

    private ProcessDataResponse store(final MetadataEntity metadata, final boolean lengthKnown, final long maxSize, final InputStream body) {
        circleExternalId = metadata.getCircle().getExternalId();
        final TrusteeEntity trustee = findTrustee(circleExternalId);
        // Only the star is understood: a value which is not is refused, as ignoring it would drop a protection the caller thinks it has.
        // After the refusals of the Data Object and the Member, so that a caller who may not write here is told nothing of the header.
        throwConditionalException((ifNoneMatch != null) && !"*".equals(ifNoneMatch.trim()), ReturnCode.VERIFICATION_WARNING, IF_NONE_MATCH_STAR_ONLY);
        // A chamber takes only content which begins as the convention's does: a body of known length which is too short is
        // refused here, before any row is held; any other is checked as it is read.
        ChamberContent.refuseShort(metadata.getCircle(), length);
        // The thumbnail no longer matches the new content, and is deleted
        // once it is written; if the upload fails, the rollback restores it.
        // The rows of both are held first, in the order every request which
        // replaces or deletes them takes them.
        dao.lockContentWithThumbnails(metadata);

        // The existing content is never loaded, it may be large; only its
        // Id, and the Key is switched to the current Circle Secret. For the
        // first content, the row of the Data Object is held while it is made,
        // so a second upload at the same moment waits, and then finds it.
        final Object[] existing = dao.findContentInfoForWrite(metadata);
        final long id;
        if (existing != null) {
            id = (Long) existing[0];
            checkIfMatch(id);
            // Create-only: the content exists, so the first writer was another (the rows are held, so this is the answer to the later one).
            throwConditionalException(ifNoneMatch != null, ReturnCode.PRECONDITION_FAILED, CONTENT_EXISTS);
            // An update with data makes a new row for the content: one which came after this looked for the row has taken it away,
            // and the Data Object is still there.
            throwConditionalException(dao.updateContentKey(id, trustee.getKey()) == 0, ReturnCode.SERVICE_BUSY, EncryptedDataStore.REPLACED_MEANWHILE);
        } else {
            checkIfMatch(-1);
            final DataEntity entity = new DataEntity();
            entity.setMetadata(metadata);
            entity.setKey(trustee.getKey());
            // Replaced by the streamed write below, in the same transaction.
            entity.setData(new byte[0]);
            entity.setChecksum("pending");
            entity.setSanityStatus(SanityStatus.OK);
            entity.setSanityChecked(Utilities.newDate());
            dao.saveContent(entity);
            id = entity.getId();
            // Detached, so a later flush can't overwrite the streamed content.
            dao.withConnection(_ -> {
                dao.detach(entity);
                return null;
            });
        }

        final SecretEDSKey circleSecret = unwrapCircleKey(trustee);
        final long circleId = metadata.getCircle().getId();
        // The stored bytes are written after the Trustee row is held, not as the content is: the Trustee row comes first
        // (PLAN.md, The order of the locks), and nothing is held on the stored bytes while the body is streamed.
        dao.holdStoredBytes();
        final DataFormat.Context context = new DataFormat.Context(metadata.getCircle().getExternalId(), metadata.getExternalId(), trustee.getKey().getId());
        final HashAlgorithm algorithm = settings.getHashAlgorithm();
        final ChamberContent.Verdict verdict = new ChamberContent.Verdict(metadata.getCircle());
        // The content is replaced, and its thumbnails are deleted once it is written, so what they count is given back. Read
        // only now: the content row is held since it was made or its Key switched, and may be another than the one this waited for.
        final long replaced = dao.countedOfContent(metadata);
        // The stream reads the body of the request, which the HTTP layer
        // owns and closes; closing it here would close that body.
        @SuppressWarnings("PMD.CloseResource")
        final DataStreams.EncryptingStream encrypting;
        if (lengthKnown) {
            encrypting = DataStreams.encrypt(circleSecret, context, verdict.watch(body), length);
            StorageCeiling.check(settings, dao, replaced, encrypting.storedLength());
            try {
                dao.writeContent(circleId, id, connection -> waitLongerAtTheEnd(connection,
                        EncryptedDataStore.write(connection, id, encrypting, encrypting.storedLength(), algorithm, settings.getStreamReadBatchSize())));
            } catch (EDSException e) {
                throw e;
            } catch (RuntimeException e) {
                // The body ended early, or the client or the database failed:
                // the transaction is rolled back, the previous content stays.
                throw refusedOrRolledBack(verdict, e);
            }
        } else {
            encrypting = writeToTheEnd(body, verdict, new Target(circleId, id, replaced, circleSecret, context), maxSize, algorithm);
        }
        // After the write, as the delete changes the stored bytes of the
        // Circle, which are held with those of the content until the Trustee
        // row is; the content is not streamed while any row is held.
        dao.deleteThumbnails(metadata);
        // The upload may have streamed for long: the Member must still be
        // allowed to write in the Circle as it is committed (the Trustee row is
        // held now, before the stored bytes are written, as the entry writes
        // of the Member hold it first), and the content must still fit under the
        // storage ceiling, with what other writes committed meanwhile.
        confirmTrusteesAndWriteStoredBytes(dao);

        final ProcessDataResponse response = new ProcessDataResponse("The content of " + theDataObject(metadata) + " was successfully uploaded.");
        response.setDataId(metadata.getExternalId());
        response.setEtag(DataFormat.etag(encrypting.header()));

        return response;
    }

    /**
     * Stores content of unknown length. Neither the size limit nor the
     * storage ceiling can be checked up front, so the plaintext is cut off
     * where it passes the smaller of the two (of the ceiling, what may still
     * be written, at least as much as is replaced, see
     * {@link StorageCeiling#remaining}), and the stored length is
     * checked against the ceiling afterwards; either way the transaction is
     * rolled back, and the previous content stays. Nothing is spooled on
     * the way: each part is written as it has arrived.
     */
    private DataStreams.EncryptingStream writeToTheEnd(final InputStream body, final ChamberContent.Verdict verdict, final Target target, final long maxSize, final HashAlgorithm algorithm) {
        final long room = StorageCeiling.remaining(settings, dao, target.replaced());
        if (room <= 0) {
            throw new EDSException(ReturnCode.INSUFFICIENT_STORAGE, StorageCeiling.REACHED);
        }
        // The stored content is longer than the plaintext, so plaintext
        // beyond the room can't fit either.
        // The stream reads the body of the request, which the HTTP layer
        // owns and closes; closing it here would close that body.
        final BoundedStream bounded = new BoundedStream(verdict.watch(body), Math.min(maxSize, room));
        final DataStreams.EncryptingStream encrypting = DataStreams.encrypt(target.circleSecret(), target.context(), bounded);
        final long id = target.id();
        final long stored;
        try {
            stored = dao.writeContent(target.circleId(), id, connection -> waitLongerAtTheEnd(connection,
                    EncryptedDataStore.writeToTheEnd(connection, id, encrypting, algorithm, settings.getStreamReadBatchSize())));
        } catch (EDSException e) {
            throw e;
        } catch (RuntimeException e) {
            if (verdict.refused()) {
                throw ChamberContent.noHeader(e);
            }
            if (bounded.exceeded()) {
                throw (maxSize <= room) ? tooLarge(maxSize) : new EDSException(ReturnCode.INSUFFICIENT_STORAGE, StorageCeiling.REACHED, e);
            }
            throw rolledBack(e);
        }
        if (stored > room) {
            throw new EDSException(ReturnCode.INSUFFICIENT_STORAGE, StorageCeiling.REACHED);
        }
        // Known only now: a body which ended before the shortest content of a chamber; the transaction is rolled back.
        if (verdict.tooShort()) {
            throw ChamberContent.tooShort();
        }

        return encrypting;
    }

    /**
     * Once the last byte is written, and before the first statement which waits for a row again (the hold of the
     * Trustee row, which comes before the change of the stored bytes of the Circle), the upload is told to wait
     * long for a lock: it has streamed for as long as its client took, and must not be rolled back, and so lost,
     * because a short change of a trustee holds a row a few seconds. The wait for a lock at its start was the
     * short one of a request.
     */
    private static <T> T waitLongerAtTheEnd(final Connection connection, final T written) throws SQLException {
        LockTimeout.apply(connection, Math.max(LockTimeout.millis(), TAIL_LOCK_WAIT_MILLIS));

        return written;
    }

    /** Where content of unknown length is written to, and the counted bytes which go with what it replaces. */
    private record Target(long circleId, long id, long replaced, SecretEDSKey circleSecret, DataFormat.Context context) {
    }

    private static EDSException tooLarge(final long maxSize) {
        return new EDSException(ReturnCode.CONTENT_TOO_LARGE, "The content is larger than the allowed " + maxSize + " bytes.");
    }

    /** The answer to a body of a chamber which did not begin with the convention's header, else to an upload which failed as {@link #rolledBack} says. */
    private static EDSException refusedOrRolledBack(final ChamberContent.Verdict verdict, final RuntimeException e) {
        return verdict.refused() ? ChamberContent.noHeader(e) : rolledBack(e);
    }

    /**
     * The answer to an upload which failed while it was written: a place which
     * went to another request as busy, with the fixed text of the stream
     * limit; a conflict with another request (a deadlock, a lock given up) as busy, try again;
     * any other failure of the database without its text, which tells of the
     * database's inside; else (the body ended early, the client failed) with
     * a fixed text, {@link #ROLLED_BACK}, and the cause only in the exception (logged at debug).
     */
    static EDSException rolledBack(final RuntimeException e) {
        // First: a driver may wrap the interruption of a revocation in an SQLException.
        if (isRevoked(e)) {
            return new EDSException(ReturnCode.SERVICE_BUSY, StreamLimit.REVOKED, e);
        }
        final String busy = ConflictFailures.busyMessage(e);
        if (busy != null) {
            return new EDSException(ReturnCode.SERVICE_BUSY, busy, e);
        }
        if (rootCause(e) instanceof SQLException) {
            return new EDSException(ReturnCode.DATABASE_ERROR, DATABASE_FAILED, e);
        }
        return new EDSException(ReturnCode.VERIFICATION_WARNING, ROLLED_BACK, e);
    }

    /**
     * Passes on at most the given number of bytes; a source with more fails
     * the read, and remembers why.
     */
    private static final class BoundedStream extends FilterInputStream {

        private long left;
        private boolean exceeded = false;

        private BoundedStream(final InputStream source, final long limit) {
            super(source);
            this.left = limit;
        }

        private boolean exceeded() {
            return exceeded;
        }

        @Override
        public int read() throws IOException {
            final int value = super.read();
            if (value != -1) {
                count(1);
            }

            return value;
        }

        @Override
        public int read(final byte[] bytes, final int offset, final int length) throws IOException {
            final int read = super.read(bytes, offset, length);
            if (read > 0) {
                count(read);
            }

            return read;
        }

        private void count(final int read) throws IOException {
            left -= read;
            if (left < 0) {
                exceeded = true;
                throw new IOException("The content is larger than allowed.");
            }
        }
    }

    private void checkIfMatch(final long dataId) {
        if (ifMatch != null) {
            final String current = (dataId >= 0) ? etagOf(dataId) : null;
            // A list of ETags (RFC 9110); an ETag of ours holds no comma. The star is a value of its own, not a member of a list.
            final boolean matches = "*".equals(ifMatch.trim()) ? (current != null)
                    : ((current != null) && Arrays.stream(ifMatch.split(",")).anyMatch(tag -> current.equals(tag.trim())));
            if (!matches) {
                throw new EDSException(ReturnCode.PRECONDITION_FAILED, "The content has changed (If-Match).");
            }
        }
    }

    private String etagOf(final long id) {
        final byte[] header = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, DataFormat.HEADER_BYTES));
        return (header.length == DataFormat.HEADER_BYTES) ? DataFormat.etag(DataFormat.Header.read(header)) : null;
    }

    private static boolean isRevoked(final Throwable throwable) {
        Throwable cause = throwable;
        for (int depth = 0; (cause != null) && (depth < MAX_CAUSES); depth++) {
            if (cause instanceof StreamLimit.Revoked) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** The first failure of EDS or of the JCE in the chain, else its root. */
    private static Throwable rootCause(final Throwable throwable) {
        Throwable cause = throwable;
        while (!(cause instanceof EDSException) && !(cause instanceof GeneralSecurityException) && (cause.getCause() != null)) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static String theDataObject(final MetadataEntity metadata) {
        return "the Data Object '" + metadata.getName() + '\'';
    }
}
