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
package net.haugr.eds.core;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.io.InputStream;
import jakarta.transaction.TransactionSynchronizationRegistry;
import jakarta.transaction.Transactional;
import jakarta.transaction.UserTransaction;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchDataTypeRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessDataTypeRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.FetchDataTypeResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessDataTypeResponse;
import net.haugr.eds.core.exceptions.DamagedContentException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.UploadDataManager;
import net.haugr.eds.core.managers.FetchDataManager;
import net.haugr.eds.core.managers.FetchDataTypeManager;
import net.haugr.eds.core.managers.ProcessDataManager;
import net.haugr.eds.core.managers.ProcessDataTypeManager;
import net.haugr.eds.core.model.Settings;
import jakarta.enterprise.event.Event;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.haugr.eds.core.socket.DataChange;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.sql.Connection;
import net.haugr.eds.api.responses.DownloadTokenResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.managers.DownloadDataManager;
import net.haugr.eds.core.managers.DownloadGrant;
import net.haugr.eds.core.managers.MediaManager;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.stream.ContentDownload;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.ContentStreamer;
import net.haugr.eds.core.stream.RateFloor;
import net.haugr.eds.core.stream.StreamLimit;
import net.haugr.eds.core.stream.WriteLimit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>CDI Bean for the Share functionality and final Error handling layer.
 * This is also the layer where transactions are controlled: a business method
 * runs in the transaction of the container (REQUIRED), or, as those which read
 * or write content, in one of its own ({@link StreamTransaction}). Even reading
 * requests may write, as the first who comes to a stone without accounts
 * becomes its Stone Administrator.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@ApplicationScoped
@Transactional
public class ShareBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(ShareBean.class);

    private final EntityManager entityManager;
    private final Settings settings;
    private final TransactionSynchronizationRegistry transactions;
    private final UserTransaction userTransaction;
    private final ConnectionSource readers;
    private final AuthLimitBean authLimit;
    private final WriteLimit writes;
    // Committed changes of a Circle's files, for the socket; null outside CDI.
    private Event<DataChange> dataChanges = null;

    public ShareBean() {
        this(null, (TransactionSynchronizationRegistry) null, null, null, null, null, null);
    }

    @Inject
    public ShareBean(final EntityManager entityManager, final TransactionSynchronizationRegistry transactions, final UserTransaction userTransaction,
                     final ConnectionSource readers, final Event<DataChange> dataChanges, final AuthLimitBean authLimit, final WriteLimit writes) {
        this(entityManager, Settings.getInstance(), transactions, userTransaction, readers, authLimit, writes);
        this.dataChanges = dataChanges;
    }

    /**
     * For tests without CDI, which see the changes of the files of a Circle: with a limit of the writes which refuses nothing.
     *
     * @param entityManager   Entity Manager
     * @param transactions    The registry of the transactions of the container, or null
     * @param userTransaction The transaction of the streams, or null
     * @param readers         Opens the connection which reads the source of a large copy, or null
     * @param dataChanges     Told what changed
     * @param authLimit       The count of the attempts at a passphrase
     */
    public ShareBean(final EntityManager entityManager, final TransactionSynchronizationRegistry transactions, final UserTransaction userTransaction,
                     final ConnectionSource readers, final Event<DataChange> dataChanges, final AuthLimitBean authLimit) {
        this(entityManager, Settings.getInstance(), transactions, userTransaction, readers, authLimit, WriteLimit.permissive(transactions));
        this.dataChanges = dataChanges;
    }

    public ShareBean(final EntityManager entityManager, final Settings settings) {
        this(entityManager, settings, null, null);
    }

    public ShareBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions) {
        this(entityManager, settings, transactions, null);
    }

    public ShareBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions, final UserTransaction userTransaction) {
        this(entityManager, settings, transactions, userTransaction, null);
    }

    public ShareBean(final EntityManager entityManager, final Settings settings, final ConnectionSource readers) {
        this(entityManager, settings, null, null, readers);
    }

    public ShareBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions,
                     final UserTransaction userTransaction, final ConnectionSource readers) {
        this(entityManager, settings, transactions, userTransaction, readers, new AuthLimitBean(entityManager, settings));
    }

    public ShareBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions,
                     final UserTransaction userTransaction, final ConnectionSource readers, final AuthLimitBean authLimit) {
        this(entityManager, settings, transactions, userTransaction, readers, authLimit, WriteLimit.permissive(transactions));
    }

    /**
     * The constructor of all: with the limit of the writes, which the stone has once for all its Beans. The
     * constructors without it, for the tests, count with a limit which refuses nothing, so the tests also
     * check that every write is counted.
     *
     * @param entityManager   Entity Manager
     * @param settings        EDS Settings
     * @param transactions    The registry of the transactions of the container, or null
     * @param userTransaction The transaction of the streams, or null
     * @param readers         Opens the connection which reads the source of a large copy, or null
     * @param authLimit       The count of the attempts at a passphrase
     * @param writes          The limit of the writes in the write path
     */
    public ShareBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions,
                     final UserTransaction userTransaction, final ConnectionSource readers, final AuthLimitBean authLimit, final WriteLimit writes) {
        this.writes = writes;
        this.entityManager = entityManager;
        this.settings = settings;
        this.transactions = transactions;
        this.userTransaction = userTransaction;
        this.readers = readers;
        this.authLimit = authLimit;
    }

    /**
     * Converts the failure of a request into its response, and rolls the
     * transaction back. The attempts at a passphrase are counted by the
     * manager, with the {@link AuthLimitBean}, in transactions of their own,
     * so the rollback doesn't undo them.
     *
     * @param e       The failure
     * @param onError Builds the typed error response from code and message
     * @param <R>     Response type
     * @return The error response
     */
    private <R> R failed(final EDSException e, final BiFunction<ReturnCode, String, R> onError) {
        // The Exception doesn't reach the transaction interceptor, so
        // anything written before the failure must be rolled back here.
        Transactions.markRollbackOnly(transactions);
        // Any Warning or Error thrown by the EDS contain enough information,
        // so it can be dealt with by the requesting System.
        LOGGER.debug("The request failed.", e);

        return onError.apply(e.getReturnCode(), e.getMessage());
    }

    /**
     * Run a read with the ordinary transaction timeout. A malformed header or length can be found before
     * the body is read. Let the failed transaction end before trying to mark the version which was read.
     * Only what the read itself refused is an answer: a transaction which can't begin or commit is thrown, as everywhere.
     */
    private <R> R readContent(final Supplier<R> read, final BiFunction<ReturnCode, String, R> onError) {
        final AtomicReference<EDSException> refusal = new AtomicReference<>();
        final R result = StreamTransaction.run(userTransaction, 0, () -> {
            R answer;
            try {
                answer = read.get();
            } catch (EDSException e) {
                refusal.set(e);
                answer = failed(e, onError);
            }

            return answer;
        }, answer -> refusal.get() != null);
        if (refusal.get() instanceof DamagedContentException damage) {
            LOGGER.error("The content of the Data Object {} failed its check before it was read: {}", damage.objectId(), damage.getMessage());
            markDamaged(new DataDao(entityManager), damage.dataId(), damage.objectId(), damage.checksum());
        }

        return result;
    }

    private static ContentDownload refusedDownload(final ReturnCode code, final String message) {
        return ContentDownload.failed(new EDSResponse(code, message));
    }

    /**
     * <p>Prepares a content download (RUNTIME.md, "Download"), in a short
     * transaction: everything which can fail before the response starts.</p>
     *
     * @param sessionToken The Session token from the Authorization header
     * @param dataId       The Data Object
     * @param range        Range header, or null
     * @param ifRange      If-Range header, or null
     * @return The prepared download, or the error
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ContentDownload prepareContent(final byte[] sessionToken, final String dataId, final String range, final String ifRange) {
        return readContent(() -> new DownloadDataManager(settings, entityManager).prepare(sessionToken, dataId, range, ifRange), ShareBean::refusedDownload);
    }

    /**
     * <p>Prepares a content download with a download token (BEHAVIOUR.md,
     * "Sessions and download tokens") instead of the Authorization header; the
     * token holds the key of the one content, not the Session token.</p>
     *
     * @param downloadToken The token from the query
     * @param dataId        The Data Object
     * @param range         Range header, or null
     * @param ifRange       If-Range header, or null
     * @return The prepared download, or the error
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ContentDownload prepareContentWithToken(final String downloadToken, final String dataId, final String range, final String ifRange) {
        return readContent(() -> {
            final DownloadGrant grant = new MediaManager(settings, entityManager).openDownloadToken(downloadToken, dataId);
            return new DownloadDataManager(settings, entityManager).prepare(grant, dataId, range, ifRange);
        }, ShareBean::refusedDownload);
    }

    /**
     * Creates a download token for the content of one Data Object
     * (BEHAVIOUR.md, "Sessions and download tokens").
     *
     * @param sessionToken The Session token
     * @param dataId       The Data Object
     * @return The token, or the error
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public DownloadTokenResponse downloadToken(final byte[] sessionToken, final String dataId) {
        return readContent(() -> new MediaManager(settings, entityManager).downloadToken(sessionToken, dataId), DownloadTokenResponse::new);
    }

    /**
     * Stores the thumbnail of a Data Object (BEHAVIOUR.md, "Data").
     *
     * @param sessionToken The Session token
     * @param dataId       The Data Object
     * @param mediaType    Media type of the image
     * @param image        The image
     * @return The response with the thumbnail's ID, or the error
     */
    public ProcessDataResponse storeThumbnail(final byte[] sessionToken, final String dataId, final String mediaType, final byte[] image) {
        try {
            final MediaManager manager = new MediaManager(settings, entityManager);
            manager.limitWrites(writes);
            final ProcessDataResponse response = manager.storeThumbnail(sessionToken, dataId, mediaType, image);
            // Delivered after the commit (an AFTER_SUCCESS observer).
            dataChanged(response, new DataDao(entityManager).findCircleIdOfData(dataId), dataId);
            return response;
        } catch (EDSException e) {
            Transactions.markRollbackOnly(transactions);
            LOGGER.debug("The request failed.", e);
            return new ProcessDataResponse(e.getReturnCode(), e.getMessage());
        }
    }

    /**
     * Takes the place of a download in the limits of the stone and of the
     * Member, before its response starts, so a refusal is a clean
     * answer. The place is given back by releasing it, when the download ends.
     *
     * @param download The prepared download
     * @return The place
     * @throws EDSException with SERVICE_BUSY, if the stone or the Member has as many downloads as allowed
     */
    public StreamLimit.Place reserveStream(final ContentDownload download) {
        return StreamLimit.SHARED.take(download.memberId(), settings.getStreamMaxDownloads(), settings.getStreamMaxDownloadsPerMember(),
                settings.getStreamTransactionTimeout());
    }

    /**
     * <p>Streams a prepared download to the response (RUNTIME.md, "Download"),
     * in a read-only transaction of its own with the stream timeout. If a chunk
     * fails its check, the object is marked as failed and an IOException is
     * thrown, which aborts the response: the client never receives
     * unverified data.</p>
     *
     * @param download The prepared download
     * @param output   The response body
     * @throws IOException if the stream failed, or the client went away
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void streamContent(final ContentDownload download, final OutputStream output) throws IOException {
        streamContent(download, output, null);
    }

    /**
     * Streams a prepared download to the response as above, in its place of
     * the streams, which ends it if the place goes to another request
     * (StreamLimit).
     *
     * @param download The prepared download
     * @param output   The response body
     * @param place    The place of the download, null for none
     * @throws IOException if the stream failed, the client went away, or the place went elsewhere
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void streamContent(final ContentDownload download, final OutputStream output, final StreamLimit.Place place) throws IOException {
        final DataDao dao = new DataDao(entityManager);
        try {
            StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(),
                    () -> dao.withConnection(connection -> stream(connection, download, output, place)),
                    // A read has nothing to lose: what was streamed is not undone by a mark.
                    result -> true);
        } catch (UncheckedIOException e) {
            if ((e.getCause() instanceof ContentStreamer.ContentException content) && content.isDamaged()) {
                LOGGER.error("The content of the Data Object {} failed its check while streaming: {}", download.objectId(), content.getMessage());
                markDamaged(dao, download.dataId(), download.objectId(), content.damagedChecksum());
            }
            throw e.getCause();
        }
    }

    /**
     * Marks the damage for the content with the checksum which was seen, in a transaction of its own after the one of the request, and
     * counts it. If the row was held or replaced, or the mark failed, the sanity report gets no alarm either, as nothing was stored;
     * the next request which finds the damage marks it.
     */
    private void markDamaged(final DataDao dao, final long dataId, final String objectId, final String checksum) {
        try {
            // A row which an upload holds, or which it replaced, is left alone: the upload writes the status itself.
            final boolean marked = StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(),
                    () -> dao.updateSanityStatusIfFree(dataId, SanityStatus.FAILED, checksum));
            if (marked) {
                SanityReport.contentFailed();
            }
        } catch (RuntimeException failure) {
            // What the client gets is the failure of the stream or the copy, not this one.
            LOGGER.warn("The damaged content of the Data Object {} could not be marked: {}", objectId, failure.getMessage());
        }
    }

    /** Streams within the transaction; an IOException is carried out of it unchecked, and unwrapped above. */
    private Void stream(final Connection connection, final ContentDownload download, final OutputStream output, final StreamLimit.Place place) {
        try {
            final int timeout = settings.getStreamWriteTimeoutSeconds();
            ContentStreamer.stream(connection, download, output, settings.getStreamReadBatchSize(), timeout, RateFloor.start(timeout, settings.getStreamMinRate()),
                    place);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return null;
    }

    /**
     * <p>Uploads the content of a Data Object as a stream (RUNTIME.md, "Upload").
     * It runs in its own transaction with the stream timeout
     * ({@code eds.stream.transaction.timeout.seconds}), not the default one,
     * so the container's transaction is suspended. Any failure, including an
     * interrupted upload, rolls the transaction back, so the previous content
     * stays.</p>
     *
     * @param sessionToken The Session token from the Authorization header
     * @param dataId       The Data Object
     * @param content      The raw content
     * @param length       Content-Length, or -1 if not given
     * @param ifMatch      If-Match header, or null
     * @param ifNoneMatch  If-None-Match header, or null; only "*" is understood: store only if the Data Object has no content
     * @return Response, with the new ETag
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ProcessDataResponse uploadContent(final byte[] sessionToken, final String dataId, final InputStream content, final long length, final String ifMatch,
            final String ifNoneMatch) {
        final AtomicReference<String> circleId = new AtomicReference<>();
        final ProcessDataResponse result = StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(), () -> {
            ProcessDataResponse response;

            try {
                final UploadDataManager manager = new UploadDataManager(settings, entityManager, content, length, ifMatch, ifNoneMatch);
                manager.limitWrites(writes);
                response = manager.perform(UploadDataManager.request(sessionToken, dataId));
                if (response.isOk()) {
                    circleId.set(manager.circleId());
                }
            } catch (EDSException e) {
                Transactions.markRollbackOnly(transactions);
                LOGGER.debug("The request failed.", e);
                response = new ProcessDataResponse(e.getReturnCode(), e.getMessage());
            }

            return response;
        }, response -> !response.isOk());
        dataChanged(result, circleId.get(), dataId);

        return result;
    }

    /**
     * An upload without If-None-Match: for the tests of this package, which call it with the five arguments they had before the
     * header. It is not part of the API of the bean and is not meant to be called through the container: the bean is transactional, so a call
     * through its proxy would enter this method in a transaction and then the form with six, which suspends it. It is package-private and
     * the resource (another package) calls the form with six, so that cannot happen in production; the tests of this package use {@code new ShareBean}.
     *
     * @param sessionToken The Session token from the Authorization header
     * @param dataId       The Data Object
     * @param content      The raw content
     * @param length       Content-Length, or -1 if not given
     * @param ifMatch      If-Match header, or null
     * @return Response, with the new ETag
     */
    ProcessDataResponse uploadContent(final byte[] sessionToken, final String dataId, final InputStream content, final long length, final String ifMatch) {
        return uploadContent(sessionToken, dataId, content, length, ifMatch, null);
    }

    public ProcessDataTypeResponse processDataType(final ProcessDataTypeRequest request) {
        ProcessDataTypeResponse response;

        try {
            final ProcessDataTypeManager manager = new ProcessDataTypeManager(settings, entityManager);
            manager.limitAttempts(authLimit);
            manager.limitWrites(writes);
            response = manager.perform(request);
        } catch (EDSException e) {
            response = failed(e, ProcessDataTypeResponse::new);
        }

        return response;
    }

    public FetchDataTypeResponse fetchDataTypes(final FetchDataTypeRequest request) {
        FetchDataTypeResponse response;

        try {
            final FetchDataTypeManager manager = new FetchDataTypeManager(settings, entityManager);
            manager.limitAttempts(authLimit);
            response = manager.perform(request);
        } catch (EDSException e) {
            response = failed(e, FetchDataTypeResponse::new);
        }

        return response;
    }

    /**
     * <p>Processes a Data Object. It runs in its own transaction with the
     * stream timeout ({@code eds.stream.transaction.timeout.seconds}), as a
     * copy or move of large content re-encrypts all of it (RUNTIME.md, "Content
     * in JSON").</p>
     *
     * @param request The request
     * @return Response
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ProcessDataResponse processData(final ProcessDataRequest request) {
        final ProcessDataManager manager = new ProcessDataManager(settings, entityManager, readers);
        final ProcessDataResponse result = StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(), () -> {
            ProcessDataResponse response;

            try {
                manager.limitAttempts(authLimit);
                manager.limitWrites(writes);
                response = manager.perform(request);
            } catch (EDSException e) {
                response = failed(e, ProcessDataResponse::new);
            }

            return response;
        }, response -> !response.isOk());
        final ProcessDataManager.DamagedSource damaged = manager.damagedSource();
        if (damaged != null) {
            LOGGER.error("The content of the Data Object {} failed its check while it was copied: {}", damaged.objectId(), result.getReturnMessage());
            markDamaged(new DataDao(entityManager), damaged.dataId(), damaged.objectId(), damaged.checksum());
        }
        // The Circle of the Data Object was read by the manager before the change; a deleted or moved one is gone afterwards.
        announce(request, result, manager.sourceCircleId());

        return result;
    }

    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public FetchDataResponse fetchData(final FetchDataRequest request) {
        return fetchData(request, false);
    }

    /**
     * Fetches a Data Object as {@link #fetchData(FetchDataRequest)}, for who counts the large content which is loaded.
     *
     * @param request The request
     * @param gate    Asked before large content is loaded
     * @return The response
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public FetchDataResponse fetchData(final FetchDataRequest request, final ContentGate gate) {
        return fetchData(request, false, gate);
    }

    /**
     * Fetches a Data Object as {@link #fetchData(FetchDataRequest)}, but
     * optionally only its metadata, without reading its content; used by
     * {@code GET /data/{dataId}} (RUNTIME.md, "Content in JSON").
     *
     * @param request      The request
     * @param metadataOnly True for the metadata only
     * @return The response
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public FetchDataResponse fetchData(final FetchDataRequest request, final boolean metadataOnly) {
        return fetchData(request, metadataOnly, ContentGate.OPEN);
    }

    private FetchDataResponse fetchData(final FetchDataRequest request, final boolean metadataOnly, final ContentGate gate) {
        return readContent(() -> {
            final FetchDataManager manager = new FetchDataManager(settings, entityManager, metadataOnly);
            manager.askBeforeLoading(gate);
            manager.limitAttempts(authLimit);
            manager.limitWrites(writes);
            final FetchDataResponse response = manager.perform(request);
            if (manager.markedFailed()) {
                // Counted when the mark has committed, so a rollback leaves no count, and at once where there is no transaction.
                SettingsSharing.afterCommit(transactions, SanityReport::contentFailed);
            }
            return response;
        }, FetchDataResponse::new);
    }

    // =========================================================================
    // Changes of the files of a Circle, for the socket (Rune, Tolk)
    // =========================================================================

    /**
     * Tells those who joined a Circle which Data Object a request changed in it: the Circle of the Data Object the request
     * names, the one it adds to, or the one a copy goes to, which changes nothing where it was copied from. A move makes a new
     * Data Object, so the Circle it left is told the id which is gone, and the one it went to the new id. A Circle id which the
     * request carries without the action using it (the {@code circleId} of an update, the target of an update, the Data Object
     * of an add) is left out, so a Member can't make the stone tell the members of a Circle he has no access to that its files
     * changed. Only a request which succeeded is told, and it succeeds only in Circles its Member has the trust level for.
     */
    private void announce(final ProcessDataRequest request, final ProcessDataResponse response, final String sourceCircleId) {
        // The action is there, as the request succeeded.
        if (response.isOk()) {
            switch (request.getAction()) {
                case ADD -> dataChanged(response, request.getCircleId(), response.getDataId());
                case COPY -> dataChanged(response, request.getTargetCircleId(), response.getDataId());
                case MOVE -> {
                    dataChanged(response, sourceCircleId, request.getDataId());
                    dataChanged(response, request.getTargetCircleId(), response.getDataId());
                }
                default -> dataChanged(response, sourceCircleId, request.getDataId());
            }
        }
    }

    private void dataChanged(final EDSResponse response, final String circleId, final String dataId) {
        if ((dataChanges != null) && response.isOk() && (circleId != null)) {
            dataChanges.fire(new DataChange(circleId, dataId));
        }
    }
}
