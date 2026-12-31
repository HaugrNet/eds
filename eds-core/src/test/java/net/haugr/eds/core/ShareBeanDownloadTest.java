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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import jakarta.transaction.RollbackException;
import org.junit.jupiter.api.function.Executable;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.managers.DownloadDataManager;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.services.DataService;
import net.haugr.eds.core.source.RequestEnd;
import net.haugr.eds.core.stream.ContentDownload;
import net.haugr.eds.core.stream.ContentStreamer;
import net.haugr.eds.core.stream.RateFloor;
import net.haugr.eds.core.stream.StreamLimit;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeUserTransaction;
import org.junit.jupiter.api.Test;

/**
 * <p>Tests for the content download (RUNTIME.md, "Download"), via the
 * ShareBean: full content, ranges at and around chunk boundaries, If-Range,
 * errors, the serving headers, and a tampered chunk. The HTTP layer is tested
 * in eds-quarkus.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ShareBeanDownloadTest extends DatabaseSetup {

    private static final int CHUNK = DataFormat.DEFAULT_CHUNK_SIZE;
    private static final int SIZE = 3 * CHUNK + 1000;

    @Test
    void testAStreamWhoseTransactionIsMarkedRollbackOnlyAfterTheStreamIsStillDelivered() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(SIZE);
        final ContentDownload download = bean.prepareContent(token, upload(bean, token, "marked", null, content), null, null);
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final ShareBean streaming = new ShareBean(entityManager, settings, null, transaction);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        streaming.streamContent(download, new OutputStream() {
            @Override
            public void write(final int b) {
                output.write(b);
                transaction.setRollbackOnly();
            }

            @Override
            public void write(final byte[] b, final int off, final int len) {
                output.write(b, off, len);
                transaction.setRollbackOnly();
            }
        });

        assertArrayEquals(content, output.toByteArray());
        assertEquals(1, transaction.rollbacks());
        assertEquals(0, transaction.commits());
    }

    @Test
    void testFullAndRanges() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(SIZE);
        final String dataId = upload(bean, token, "ranges", null, content);

        final ContentDownload full = bean.prepareContent(token, dataId, null, null);
        assertTrue(full.isOk());
        assertEquals(200, full.status());
        assertEquals(SIZE, full.contentLength());
        assertArrayEquals(content, stream(bean, full));

        // First byte, last byte, one byte, a whole chunk, across two chunks,
        // around a boundary, open-ended and the suffix range.
        final long[][] ranges = {
                { 0, 0 }, { SIZE - 1, SIZE - 1 }, { 12345, 12345 }, { CHUNK, 2L * CHUNK - 1 },
                { CHUNK - 10, CHUNK + 9 }, { CHUNK - 1, CHUNK }, { 2L * CHUNK, SIZE - 1 }, { 1, 3L * CHUNK + 5 } };
        for (final long[] range : ranges) {
            final ContentDownload partial = bean.prepareContent(token, dataId, "bytes=" + range[0] + '-' + range[1], null);
            assertEquals(206, partial.status());
            assertEquals("bytes " + range[0] + '-' + range[1] + '/' + SIZE, partial.contentRange());
            assertArrayEquals(Arrays.copyOfRange(content, (int) range[0], (int) range[1] + 1), stream(bean, partial), "Range " + range[0] + '-' + range[1]);
        }
        final ContentDownload suffix = bean.prepareContent(token, dataId, "bytes=-100", null);
        assertArrayEquals(Arrays.copyOfRange(content, SIZE - 100, SIZE), stream(bean, suffix));
        final ContentDownload open = bean.prepareContent(token, dataId, "bytes=" + (SIZE - 5) + '-', null);
        assertArrayEquals(Arrays.copyOfRange(content, SIZE - 5, SIZE), stream(bean, open));
    }

    @Test
    void testIfRangeAndUnsatisfiable() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(1000);
        final String dataId = upload(bean, token, "if-range", null, content);
        final String etag = bean.prepareContent(token, dataId, null, null).etag();

        final ContentDownload matching = bean.prepareContent(token, dataId, "bytes=0-9", etag);
        assertEquals(206, matching.status());
        final ContentDownload stale = bean.prepareContent(token, dataId, "bytes=0-9", "\"other\"");
        assertEquals(200, stale.status());
        assertArrayEquals(content, stream(bean, stale));

        final ContentDownload unsatisfiable = bean.prepareContent(token, dataId, "bytes=1000-", null);
        assertFalse(unsatisfiable.isOk());
        assertEquals(ReturnCode.RANGE_NOT_SATISFIABLE.getCode(), unsatisfiable.error().getReturnCode());
        assertEquals("bytes */1000", unsatisfiable.contentRange());
    }

    @Test
    void testEmptyContent() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "empty", null, new byte[0]);

        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        assertEquals(0, download.contentLength());
        assertArrayEquals(new byte[0], stream(bean, download));
        assertFalse(bean.prepareContent(token, dataId, "bytes=0-", null).isOk());
    }

    @Test
    void testServingHeaders() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final ContentDownload video = bean.prepareContent(token, upload(bean, token, "clip.mp4", "video/mp4", generateData(10)), null, null);
        assertEquals("video/mp4", video.contentType());
        assertTrue(video.contentDisposition().startsWith("inline;"));

        final ContentDownload svg = bean.prepareContent(token, upload(bean, token, "image.svg", "image/svg+xml", generateData(10)), null, null);
        assertEquals("application/octet-stream", svg.contentType());
        assertTrue(svg.contentDisposition().startsWith("attachment;"));
    }

    @Test
    void testDownloadErrors() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "errors", null, generateData(10));

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.prepareContent(null, dataId, null, null).error().getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.prepareContent(token, "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f", null, null).error().getReturnCode());
        // A registered Data Object without content.
        final ProcessDataResponse registered = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "no content", 0));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.prepareContent(token, registered.getDataId(), null, null).error().getReturnCode());
        // member3 has READ access in circle1, which is enough; member5 has none.
        assertTrue(bean.prepareContent(login(MEMBER_3), dataId, null, null).isOk());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.prepareContent(login(MEMBER_5), dataId, null, null).error().getReturnCode());
    }

    /**
     * What can't be downloaded at all: without a Session token, a folder,
     * stored content shorter than a header, and the one-step request, which
     * downloads don't use.
     */
    @Test
    void testDownloadRefusals() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "refusals", null, generateData(10));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.prepareContent(new byte[0], dataId, null, null).error().getReturnCode());

        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataName("a folder to download");
        request.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse folder = bean.processData(request);
        assertTrue(folder.isOk(), folder.getReturnMessage());
        final ContentDownload ofFolder = bean.prepareContent(token, folder.getDataId(), null, null);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), ofFolder.error().getReturnCode());
        assertEquals("Folders have no content.", ofFolder.error().getReturnMessage());

        final long id = bean.prepareContent(token, dataId, null, null).dataId();
        final byte[] damaged = new byte[DataFormat.HEADER_BYTES - 1];
        new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(damaged), damaged.length, HashAlgorithm.SHA_512));
        final ContentDownload ofDamaged = bean.prepareContent(token, dataId, null, null);
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), ofDamaged.error().getReturnCode());
        assertEquals("The stored content is damaged.", ofDamaged.error().getReturnMessage());
        assertEquals(SanityStatus.FAILED, statusOf(id));

        final DownloadDataManager manager = new DownloadDataManager(settings, entityManager);
        final FetchDataRequest fetch = new FetchDataRequest();
        final EDSException oneStep = assertThrows(EDSException.class, () -> manager.perform(fetch));
        assertEquals(ReturnCode.ILLEGAL_SERVICE, oneStep.getReturnCode());
    }

    /**
     * The stored content is checked before the download token is: a token for
     * content which has been replaced, over content which is truncated, is
     * answered with the damage and not with the stale token, so the order of
     * the answers does not change.
     */
    @Test
    void testTruncatedContentIsAnsweredBeforeTheStaleToken() {
        final ShareBean bean = prepareShareBean();
        final byte[] session = login(MEMBER_1);
        final String dataId = upload(bean, session.clone(), "truncated", null, generateData(100));
        final String token = bean.downloadToken(session.clone(), dataId).getToken();
        final byte[] next = generateData(120);
        assertTrue(bean.uploadContent(session.clone(), dataId, new ByteArrayInputStream(next), next.length, null).isOk());
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.prepareContentWithToken(token, dataId, null, null).error().getReturnCode());

        final long id = bean.prepareContent(session.clone(), dataId, null, null).dataId();
        final DataDao dao = new DataDao(entityManager);
        final byte[] header = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, DataFormat.HEADER_BYTES));
        dao.withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(header), header.length, HashAlgorithm.SHA_512));

        final ContentDownload answer = bean.prepareContentWithToken(token, dataId, null, null);
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), answer.error().getReturnCode());
        assertEquals("The stored data is truncated.", answer.error().getReturnMessage());
        assertEquals(SanityStatus.FAILED, statusOf(id));
    }

    @Test
    void testATokenIsRefusedForTruncatedContentAndTheDamageIsCountedOnce() {
        final ShareBean bean = prepareShareBean();
        final byte[] session = login(MEMBER_1);
        final String dataId = upload(bean, session.clone(), "short body", null, generateData(100));
        final long id = bean.prepareContent(session.clone(), dataId, null, null).dataId();
        final byte[] header = new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.read(connection, id, 0, DataFormat.HEADER_BYTES));
        rewrite(id, header);

        final long before = SanityReport.current().failedTotal();
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), bean.downloadToken(session.clone(), dataId).getReturnCode());
        assertEquals(SanityStatus.FAILED, statusOf(id));
        assertEquals(before + 1, SanityReport.current().failedTotal());
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), bean.prepareContent(session, dataId, null, null).error().getReturnCode());
        assertEquals(before + 1, SanityReport.current().failedTotal());
    }

    /** What the read refuses is an answer; a transaction which can't be committed is not, and is told as busy (RUNTIME.md, "Transactions"). */
    @Test
    void testAReadWhoseCommitFailsIsThrownAndToldAsBusy() {
        final byte[] session = login(MEMBER_1);
        final String dataId = upload(prepareShareBean(), session.clone(), "commit fails", null, generateData(100));
        final RollbackException rolledBack = new RollbackException("The transaction was rolled back.");
        rolledBack.initCause(new SQLException("could not serialize access", "40001"));
        final ShareBean bean = new ShareBean(entityManager, settings, null, new FakeUserTransaction().failingCommit(rolledBack));
        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch.setDataId(dataId);

        final List<Executable> reads = List.of(
                () -> bean.fetchData(fetch),
                () -> bean.prepareContent(session.clone(), dataId, null, null),
                () -> bean.downloadToken(session.clone(), dataId));
        for (final Executable read : reads) {
            final EDSException thrown = assertThrows(EDSException.class, read);
            assertNotNull(ConflictFailures.busyMessage(thrown), "the client is told to try again");
        }
    }

    /** The answer is good, but something else, as the timeout, ended its transaction: it is not given. */
    @Test
    void testAReadWhoseTransactionWasMarkedMeanwhileIsNotAnswered() {
        final byte[] session = login(MEMBER_1);
        final String dataId = upload(prepareShareBean(), session, "marked meanwhile", null, generateData(300_000));
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final ShareBean bean = new ShareBean(entityManager, settings, null, transaction);
        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch.setDataId(dataId);

        assertThrows(EDSException.class, () -> bean.fetchData(fetch, (member, length) -> transaction.setRollbackOnly()));
        assertEquals(1, transaction.rollbacks());
        assertEquals(0, transaction.commits());
    }

    @Test
    void testAnUnknownVersionAloneIsNotDamage() {
        final ShareBean bean = prepareShareBean();
        final byte[] session = login(MEMBER_1);
        final String dataId = upload(bean, session.clone(), "another version", null, generateData(100));
        final ContentDownload download = bean.prepareContent(session.clone(), dataId, null, null);
        final long id = download.dataId();
        final byte[] stored = new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.read(connection, id, 0, (int) download.storedLength()));
        stored[0] = DataFormat.VERSION + 1;
        rewrite(id, stored);

        final long before = SanityReport.current().failedTotal();
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), bean.prepareContent(session, dataId, null, null).error().getReturnCode());
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), fetchInline(bean, dataId).getReturnCode());
        assertNotEquals(SanityStatus.FAILED, statusOf(id));
        assertEquals(before, SanityReport.current().failedTotal());
    }

    /**
     * A chunk which fails its check aborts the stream: the bytes of the
     * chunks before it may have been sent, but nothing of the tampered chunk
     * or after it, and the Data Object is marked as failed.
     */
    @Test
    void testTamperedChunkAbortsTheStream() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(SIZE);
        final String dataId = upload(bean, token, "tampered", null, content);
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);

        // Flip one byte in the third chunk of the stored data.
        final DataDao dao = new DataDao(entityManager);
        final long id = download.dataId();
        final byte[] stored = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, (int) download.storedLength()));
        final int position = DataFormat.HEADER_BYTES + 2 * (CHUNK + DataFormat.TAG_BYTES) + 100;
        stored[position] ^= 1;
        dao.withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final ContentStreamer.ContentException cause = assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, output));
        assertTrue(cause.isDamaged());
        assertFalse(cause.isRetryable(), "Damage is never retried.");
        assertTrue(output.size() <= 2 * CHUNK, "Only verified chunks were written: " + output.size());
        assertArrayEquals(Arrays.copyOf(content, output.size()), output.toByteArray());

        entityManager.clear();
        final DataEntity entity = entityManager.find(DataEntity.class, id);
        assertEquals(SanityStatus.FAILED, entity.getSanityStatus());
    }

    /** The damage of a download names the checksum which the row had when the damage was seen. */
    @Test
    void testDamageNamesTheChecksumItWasSeenWith() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final ContentDownload download = bean.prepareContent(token, upload(bean, token, "named", null, generateData(SIZE)), null, null);
        flipInTheThirdChunk(download);
        final String stored = entityManager.createQuery("select d.checksum from DataEntity d where d.id = :id", String.class)
                .setParameter("id", download.dataId()).getSingleResult();

        final ContentStreamer.ContentException cause = assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, new ByteArrayOutputStream()));
        assertTrue(cause.isDamaged());
        assertEquals(stored, cause.damagedChecksum());
    }

    /** Two downloads of one damaged object count the damage once: only the change into FAILED is counted. */
    @Test
    void testRepeatedDamageIsCountedOnce() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final ContentDownload download = bean.prepareContent(token, upload(bean, token, "twice", null, generateData(SIZE)), null, null);
        flipInTheThirdChunk(download);
        final long before = SanityReport.current().failedTotal();

        assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, new ByteArrayOutputStream()));
        assertEquals(before + 1, SanityReport.current().failedTotal());
        assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, new ByteArrayOutputStream()));
        assertEquals(before + 1, SanityReport.current().failedTotal());
    }

    /** An inline fetch which finds the damage counts the change into FAILED once; a stream which reads the object afterwards does not count it again. */
    @Test
    void testDamageFoundByAnInlineFetchIsCountedOnceBeforeAStream() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "inline first", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        damage(download);
        final long before = SanityReport.current().failedTotal();

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetchInline(bean, dataId).getReturnCode());
        assertEquals(SanityStatus.FAILED, statusOf(download.dataId()));
        assertEquals(before + 1, SanityReport.current().failedTotal());
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetchInline(bean, dataId).getReturnCode());
        assertEquals(before + 1, SanityReport.current().failedTotal());
        assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, new ByteArrayOutputStream()));
        assertEquals(before + 1, SanityReport.current().failedTotal());
    }

    /** A stream which finds the damage counts the change into FAILED once; an inline fetch which reads the object afterwards does not count it again. */
    @Test
    void testDamageFoundByAStreamIsCountedOnceBeforeAnInlineFetch() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "stream first", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        damage(download);
        final long before = SanityReport.current().failedTotal();

        assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, new ByteArrayOutputStream()));
        assertEquals(SanityStatus.FAILED, statusOf(download.dataId()));
        assertEquals(before + 1, SanityReport.current().failedTotal());
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetchInline(bean, dataId).getReturnCode());
        assertEquals(before + 1, SanityReport.current().failedTotal());
    }

    /**
     * Damage which was seen in the content of one version is not marked on
     * the row if an upload replaced the content before the mark is written.
     */
    @Test
    void testTheMarkOfDamageIsNotWrittenForContentReplacedAfterTheStream() {
        final ShareBean prepared = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final ContentDownload download = prepared.prepareContent(token, upload(prepared, token, "marked late", null, generateData(SIZE)), null, null);
        final byte[] sound = flipInTheThirdChunk(download);
        final long id = download.dataId();
        final ShareBean bean = prepareShareBean(acting("SKIP LOCKED", false,
                () -> rewrite(id, sound)), settings);
        final long failedBefore = SanityReport.current().failedTotal();

        final ContentStreamer.ContentException cause = assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, new ByteArrayOutputStream()));
        assertTrue(cause.isDamaged());
        assertEquals(SanityStatus.OK, statusOf(id));
        assertEquals(failedBefore, SanityReport.current().failedTotal());
    }

    /**
     * A download prepared before an upload replaced the content is aborted,
     * not mixed with the new content.
     */
    @Test
    void testContentChangedAfterPrepare() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "changed", null, generateData(1000));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(1000)), 1000, null).isOk());

        final ContentStreamer.ContentException cause = assertThrows(ContentStreamer.ContentException.class, () -> bean.streamContent(download, new ByteArrayOutputStream()));
        assertFalse(cause.isDamaged());
        assertTrue(cause.isRetryable(), "Nothing was written, so the download may be prepared again.");
        assertNotEquals(SanityStatus.FAILED, statusOf(download.dataId()));
    }

    /**
     * A client which goes away is no problem of the content, also when it is
     * first seen at the flush, as for content smaller than the buffers: the
     * Data Object is not marked as failed.
     */
    @Test
    void testClientGoneAtTheFlushIsNotDamage() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "gone", null, generateData(1000));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);

        final ByteArrayOutputStream gone = new ByteArrayOutputStream() {
            @Override
            public void flush() throws IOException {
                throw new IOException("Broken pipe");
            }
        };
        assertThrows(ContentStreamer.ClientAbortException.class, () -> bean.streamContent(download, gone));
        assertNotEquals(SanityStatus.FAILED, statusOf(download.dataId()));
    }

    /**
     * A client which goes away while a large content is written to it is no
     * problem of the content either.
     */
    @Test
    void testClientGoneWhileWritingIsNotDamage() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "left", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);

        try (OutputStream gone = new OutputStream() {
            @Override
            public void write(final int value) throws IOException {
                throw new IOException("Connection reset by peer");
            }

            @Override
            public void write(final byte[] bytes, final int offset, final int length) throws IOException {
                throw new IOException("Connection reset by peer");
            }
        }) {
                assertThrows(ContentStreamer.ClientAbortException.class, () -> bean.streamContent(download, gone));
            }
            assertNotEquals(SanityStatus.FAILED, statusOf(download.dataId()));
        }

        /**
         * A client which doesn't take what is written to it is ended
         * after the write timeout, instead of holding the connection of the
         * database for good. It is no damage of the content, the interrupt
         * which ended the write doesn't stay with the thread, and the next
         * download runs as before.
         */
        @Test
        void testClientWhichDoesNotReadIsEnded() throws IOException {
            final ShareBean bean = prepareShareBean();
            final byte[] token = login(MEMBER_1);
            final byte[] content = generateData(SIZE);
            final String dataId = upload(bean, token, "stuck", null, content);
            final ContentDownload download = bean.prepareContent(token, dataId, null, null);

            final CountDownLatch never = new CountDownLatch(1);
            try (OutputStream stuck = new OutputStream() {
                @Override
                public void write(final int value) throws IOException {
                    block();
                }

                @Override
                public void write(final byte[] bytes, final int offset, final int length) throws IOException {
                    block();
                }

                private void block() throws IOException {
                    try {
                        never.await();
                    } catch (InterruptedException _) {
                        throw new java.io.InterruptedIOException("Interrupted while writing");
                    }
                }
            }) {
            final String key = StandardSetting.STREAM_WRITE_TIMEOUT.getKey();
            settings.set(key, "1");
            try {
                final long start = System.nanoTime();
                final ContentStreamer.ClientAbortException aborted = assertThrows(ContentStreamer.ClientAbortException.class, () -> bean.streamContent(download, stuck));
                final long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);
                assertTrue(seconds < 30, "Ended after " + seconds + " s.");
                assertTrue(aborted.getMessage().contains("did not take the content within 1000 ms"), aborted.getMessage());
                assertFalse(Thread.currentThread().isInterrupted(), "The interrupt of the deadline is cleared.");
                assertNotEquals(SanityStatus.FAILED, statusOf(download.dataId()));

                assertArrayEquals(content, stream(bean, bean.prepareContent(token, dataId, null, null)));
            } finally {
                settings.set(key, StandardSetting.STREAM_WRITE_TIMEOUT.getValue());
            }
        }
    }

    /**
     * A download whose place goes to somebody who held fewer, while the stone
     * streams all it allows, is ended at once, also while it waits for a
     * client which doesn't read; it is no damage, and the interrupt doesn't
     * stay with the thread.
     */
    @Test
    void testADownloadWhichLosesItsPlaceIsEnded() throws Exception {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "revoked", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);

        final CountDownLatch writing = new CountDownLatch(1);
        final CountDownLatch never = new CountDownLatch(1);
        final StreamLimit.Place place = StreamLimit.SHARED.take(download.memberId(), "198.51.100.1", 2, 0, 3600);
        final StreamLimit.Place other = StreamLimit.SHARED.take(download.memberId(), "198.51.100.1", 2, 0, 3600);
        other.moved(1000);
        StreamLimit.Place newcomer = null;
        try (OutputStream stuck = new OutputStream() {
            @Override
            public void write(final int value) throws IOException {
                block();
            }

            @Override
            public void write(final byte[] bytes, final int offset, final int length) throws IOException {
                block();
            }

            private void block() throws IOException {
                writing.countDown();
                try {
                    never.await();
                } catch (InterruptedException _) {
                    throw new java.io.InterruptedIOException("Interrupted while writing");
                }
            }
        }) {
            final CompletableFuture<StreamLimit.Place> taken = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                try {
                    if (writing.await(30, TimeUnit.SECONDS)) {
                        taken.complete(StreamLimit.SHARED.take(-2, "203.0.113.2", 2, 0, 3600));
                    } else {
                        taken.completeExceptionally(new AssertionError("The download never wrote."));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    taken.completeExceptionally(e);
                }
            });
            final ContentStreamer.ClientAbortException aborted = assertThrows(ContentStreamer.ClientAbortException.class,
                    () -> bean.streamContent(download, stuck, place));
            newcomer = taken.get(30, TimeUnit.SECONDS);
            assertTrue(aborted.getMessage().contains("its place went to somebody who held fewer"), aborted.getMessage());
            assertFalse(Thread.currentThread().isInterrupted(), "The interrupt of the revocation is cleared.");
            assertNotEquals(SanityStatus.FAILED, statusOf(download.dataId()));
        } finally {
            place.release();
            other.release();
            if (newcomer != null) {
                newcomer.release();
            }
        }
        assertEquals(0, StreamLimit.SHARED.running());
    }

    /**
     * The places of the downloads are taken for the Member who
     * downloads, as many as the limits allow, and come back when they are closed.
     */
    @Test
    void testDownloadsAtOnceAreLimited() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "limited", null, generateData(1000));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        assertNotEquals(0, download.memberId());
        final ContentDownload byToken = bean.prepareContentWithToken(bean.downloadToken(token, dataId).getToken(), dataId, null, null);
        assertEquals(download.memberId(), byToken.memberId());

        final String member = StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER.getKey();
        final String stone = StandardSetting.STREAM_MAX_DOWNLOADS.getKey();
        settings.set(member, "2");
        settings.set(stone, "3");
        try {
            final StreamLimit.Place first = bean.reserveStream(download);
            final StreamLimit.Place second = bean.reserveStream(byToken);
            final EDSException refused = assertThrows(EDSException.class, () -> bean.reserveStream(download));
            assertEquals(ReturnCode.SERVICE_BUSY, refused.getReturnCode());
            assertEquals(2, StreamLimit.SHARED.running());

            second.release();
            assertEquals(1, StreamLimit.SHARED.running());
            // The place of the second is back.
            bean.reserveStream(download).release();
            first.release();
        } finally {
            settings.set(member, StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER.getValue());
            settings.set(stone, StandardSetting.STREAM_MAX_DOWNLOADS.getValue());
        }
        assertEquals(0, StreamLimit.SHARED.running());
    }

    /**
     * The request ends (its client has left) within the first write, which returns normally, as the HTTP layer drops what is
     * written to a closed connection: there is no second write, and the end is not damage.
     */
    @Test
    void testADownloadWhoseRequestEndsWritesNoMore() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "left early", null, generateData(SIZE));
        final int before = StreamLimit.SHARED.running();
        final List<Runnable> ends = new ArrayList<>();
        RequestEnd.install(ends::add);
        try (Response response = new DataService(bean).downloadContent(dataId, bearer(token), null, null, null);
             AtTheFirstWrite output = new AtTheFirstWrite(() -> ends.getFirst().run())) {
            final StreamingOutput stream = (StreamingOutput) response.getEntity();
            final ContentStreamer.ClientAbortException ended = assertThrows(ContentStreamer.ClientAbortException.class, () -> stream.write(output));
            assertEquals(1, output.writes);
            assertEquals("The stream was ended: its request had ended.", ended.getMessage());
            assertFalse(Thread.currentThread().isInterrupted(), "The interrupt of the end is cleared.");
            assertEquals(before, StreamLimit.SHARED.running());
            assertNotEquals(SanityStatus.FAILED, statusOf(bean.prepareContent(token, dataId, null, null).dataId()));
        } finally {
            RequestEnd.install(null);
        }
    }

    /**
     * The place of a download whose request has ended is counted until its stream is over: it holds its thread and its
     * connection of the database until then, and the next download is refused. Then the next one gets the place.
     */
    @Test
    void testThePlaceOfADownloadWhoseRequestEndedIsCountedUntilItsStreamIsOver() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "still counted", null, generateData(SIZE));
        final ContentDownload next = bean.prepareContent(token, dataId, null, null);
        final int before = StreamLimit.SHARED.running();
        final List<Integer> counted = new ArrayList<>();
        final List<ReturnCode> second = new ArrayList<>();
        final List<Runnable> ends = new ArrayList<>();
        final String member = StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER.getKey();
        settings.set(member, "1");
        RequestEnd.install(ends::add);
        try (Response response = new DataService(bean).downloadContent(dataId, bearer(token), null, null, null);
             AtTheFirstWrite output = new AtTheFirstWrite(() -> {
                 ends.getFirst().run();
                 counted.add(StreamLimit.SHARED.running());
                 second.add(reserved(bean, next));
             })) {
            final StreamingOutput stream = (StreamingOutput) response.getEntity();
            assertThrows(ContentStreamer.ClientAbortException.class, () -> stream.write(output));
            assertEquals(List.of(before + 1), counted);
            assertEquals(List.of(ReturnCode.SERVICE_BUSY), second);
            assertEquals(before, StreamLimit.SHARED.running());
            assertEquals(ReturnCode.SUCCESS, reserved(bean, next));
        } finally {
            RequestEnd.install(null);
            settings.set(member, StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER.getValue());
        }
    }

    /** The request ends as every request does, after the download is written: nobody notices, however often it is told. */
    @Test
    void testTheEndOfTheRequestAfterAWholeDownloadChangesNothing() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(SIZE);
        final String dataId = upload(bean, token, "whole", null, content);
        final int before = StreamLimit.SHARED.running();
        final List<Runnable> ends = new ArrayList<>();
        RequestEnd.install(ends::add);
        try (Response response = new DataService(bean).downloadContent(dataId, bearer(token), null, null, null);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ((StreamingOutput) response.getEntity()).write(output);
            assertEquals(before, StreamLimit.SHARED.running());

            ends.getFirst().run();
            ends.getFirst().run();
            assertArrayEquals(content, output.toByteArray());
            assertFalse(Thread.currentThread().isInterrupted());
            assertEquals(before, StreamLimit.SHARED.running());
        } finally {
            RequestEnd.install(null);
        }
    }

    /** The request ends in another thread, that of the connection, while a write waits: the write is woken, and told why. */
    @Test
    void testTheEndOfTheRequestWakesAWriteWhichWaits() throws Exception {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "waits", null, generateData(SIZE));
        final int before = StreamLimit.SHARED.running();
        final CountDownLatch writing = new CountDownLatch(1);
        final CountDownLatch never = new CountDownLatch(1);
        final List<Runnable> ends = new ArrayList<>();
        final CompletableFuture<Boolean> told = new CompletableFuture<>();
        final String timeout = StandardSetting.STREAM_WRITE_TIMEOUT.getKey();
        // Low, so that a write which nobody wakes ends soon, with another text.
        settings.set(timeout, "5");
        RequestEnd.install(ends::add);
        try (Response response = new DataService(bean).downloadContent(dataId, bearer(token), null, null, null);
             AtTheFirstWrite output = new AtTheFirstWrite(() -> {
                 writing.countDown();
                 waitFor(never);
             })) {
            final StreamingOutput stream = (StreamingOutput) response.getEntity();
            final Thread connection = Thread.ofVirtual().start(() -> {
                try {
                    final boolean waited = writing.await(30, TimeUnit.SECONDS);
                    ends.getFirst().run();
                    told.complete(waited);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    told.completeExceptionally(e);
                }
            });
            final ContentStreamer.ClientAbortException ended = assertThrows(ContentStreamer.ClientAbortException.class, () -> stream.write(output));
            assertTrue(told.get(30, TimeUnit.SECONDS), "The download never wrote.");
            connection.join();
            assertEquals("The stream was ended: its request had ended.", ended.getMessage());
            assertFalse(Thread.currentThread().isInterrupted(), "The interrupt of the end is cleared.");
            assertEquals(before, StreamLimit.SHARED.running());
        } finally {
            RequestEnd.install(null);
            settings.set(timeout, StandardSetting.STREAM_WRITE_TIMEOUT.getValue());
        }
    }

    /**
     * The place of a download is taken before the response is written, and the writer gives it back; a response which is never
     * written (a filter failed, the client went) is told by the HTTP layer to the core, which gives it back when the request ends.
     */
    @Test
    void testThePlaceOfADownloadWhichIsNeverWrittenIsGivenBackWhenTheRequestEnds() throws IOException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "never written", null, generateData(1000));
        final int before = StreamLimit.SHARED.running();
        final List<Runnable> ends = new ArrayList<>();
        RequestEnd.install(ends::add);
        try (Response response = new DataService(bean).downloadContent(dataId, "Bearer " + Base64.getEncoder().encodeToString(token), null, null, null);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            assertEquals(200, response.getStatus());
            assertEquals(before + 1, StreamLimit.SHARED.running());
            assertEquals(1, ends.size());

            ends.getFirst().run();
            assertEquals(before, StreamLimit.SHARED.running());
            // A writer which comes all the same writes nothing, as its request is over; nothing is given back twice.
            final StreamingOutput late = (StreamingOutput) response.getEntity();
            assertThrows(ContentStreamer.ClientAbortException.class, () -> late.write(output));
            assertEquals(0, output.size());
            assertEquals(before, StreamLimit.SHARED.running());
        } finally {
            RequestEnd.install(null);
        }
    }

    /** A download which was answered without a body (HEAD, a range which can't be satisfied) holds no place and registers nothing. */
    @Test
    void testAResponseWithoutABodyRegistersNoEndOfTheRequest() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "no body", null, generateData(1000));
        final int before = StreamLimit.SHARED.running();
        final List<Runnable> ends = new ArrayList<>();
        RequestEnd.install(ends::add);
        try (Response head = new DataService(bean).contentHeaders(dataId, "Bearer " + Base64.getEncoder().encodeToString(token), null, null, null);
             Response unsatisfiable = new DataService(bean).downloadContent(dataId, "Bearer " + Base64.getEncoder().encodeToString(token), "bytes=1000-", null, null)) {
            assertEquals(200, head.getStatus());
            assertEquals(416, unsatisfiable.getStatus());
            assertEquals(List.of(), ends);
            assertEquals(before, StreamLimit.SHARED.running());
        } finally {
            RequestEnd.install(null);
        }
    }

    /**
     * A database which gives up (lost connection, transaction timeout) tells
     * nothing about the content: that is not damage either.
     */
    @Test
    void testDatabaseFailureIsNotDamage() throws SQLException {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "lost", null, generateData(1000));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);

        // Every call fails, except closing it, which the test does as the
        // stone does with a borrowed connection.
        try (Connection lost = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, arguments) -> {
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new SQLException("The connection was lost.");
                })) {
            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            final ContentStreamer.ContentException cause = assertThrows(ContentStreamer.ContentException.class,
                    () -> ContentStreamer.stream(lost, download, output, 1024));
            assertFalse(cause.isDamaged());
        }
    }

    /**
     * A chunk which fails its check, while the database fails too, so it
     * can't be told whether the content was replaced meanwhile: that isn't
     * called damage, and the failure of the database is kept with it.
     */
    @Test
    void testFailedCheckWhileTheDatabaseFailsIsNotDamage() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "failed check, lost database", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        final DataDao dao = new DataDao(entityManager);
        final long id = download.dataId();

        // The third chunk fails its check. The stored bytes after the short
        // first part are one part, read before the first chunk goes out.
        final byte[] stored = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, (int) download.storedLength()));
        stored[DataFormat.HEADER_BYTES + 2 * (CHUNK + DataFormat.TAG_BYTES) + 100] ^= 1;
        dao.withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));
        final AtomicBoolean lost = new AtomicBoolean(false);

        final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> dao.withConnection(connection -> {
            final Connection losing = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, arguments) -> {
                        if (lost.get() && method.getName().endsWith("Statement")) {
                            throw new SQLException("The connection was lost.");
                        }
                        try {
                            return method.invoke(connection, arguments);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
            final ByteArrayOutputStream output = new ByteArrayOutputStream() {
                @Override
                public synchronized void write(final byte[] bytes, final int offset, final int length) {
                    super.write(bytes, offset, length);
                    lost.set(true);
                }
            };
            try {
                ContentStreamer.stream(losing, download, output, CHUNK);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        }));
        final ContentStreamer.ContentException cause = assertInstanceOf(ContentStreamer.ContentException.class, thrown.getCause());
        assertFalse(cause.isDamaged());
        assertTrue(cause.getMessage().startsWith("The content changed while it was streamed"), cause.getMessage());
        final Throwable[] suppressed = cause.getCause().getSuppressed();
        assertEquals(1, suppressed.length);
        assertInstanceOf(SQLException.class, suppressed[0]);
    }

    /**
     * A database which is lost after the first chunk went out tells nothing
     * about the content either.
     */
    @Test
    void testDatabaseLostWhileStreamingIsNotDamage() {
        // Stored in parts of the smallest size, so later parts are read
        // after the first chunk went out.
        final net.haugr.eds.core.model.Settings small = newSettings();
        small.set(net.haugr.eds.core.enums.StandardSetting.STREAM_READ_BATCH_SIZE.getKey(), String.valueOf(net.haugr.eds.core.model.entities.DataPart.MIN_SIZE));
        final ShareBean bean = prepareShareBean(small);
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "lost later", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        final DataDao dao = new DataDao(entityManager);
        final AtomicBoolean lost = new AtomicBoolean(false);

        final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> dao.withConnection(connection -> {
            final Connection losing = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, arguments) -> {
                        if (lost.get() && method.getName().endsWith("Statement")) {
                            throw new SQLException("The connection was lost.");
                        }
                        try {
                            return method.invoke(connection, arguments);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
            final ByteArrayOutputStream output = new ByteArrayOutputStream() {
                @Override
                public synchronized void write(final byte[] bytes, final int offset, final int length) {
                    super.write(bytes, offset, length);
                    lost.set(true);
                }
            };
            try {
                ContentStreamer.stream(losing, download, output, CHUNK);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        }));
        final ContentStreamer.ContentException cause = assertInstanceOf(ContentStreamer.ContentException.class, thrown.getCause());
        assertFalse(cause.isDamaged());
        assertNotEquals(SanityStatus.FAILED, statusOf(download.dataId()));
    }

    /** Content which is deleted after its download was prepared: nothing goes out, and the download may be prepared again. */
    @Test
    void testContentDeletedBeforeTheStreamBeginsIsNotDamage() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "deleted before the stream", null, generateData(1000));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setDataId(dataId);
        assertTrue(bean.processData(delete).isOk());

        final DataDao dao = new DataDao(entityManager);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> dao.withConnection(connection -> {
            try {
                ContentStreamer.stream(connection, download, output, 1024);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        }));
        final ContentStreamer.ContentException cause = assertInstanceOf(ContentStreamer.ContentException.class, thrown.getCause());
        assertFalse(cause.isDamaged());
        assertEquals("The content changed while the download started.", cause.getMessage());
        assertEquals(0, output.size());
    }

    /**
     * Without a snapshot (H2) content which is replaced while it is streamed
     * ends early or fails a tag. That is a change, not damage.
     */
    @Test
    void testContentChangedWhileStreamingIsNotDamage() {
        // Stored in parts of the smallest size, so the content is several of
        // them, and those after the first chunk are read after the change.
        final net.haugr.eds.core.model.Settings small = newSettings();
        small.set(net.haugr.eds.core.enums.StandardSetting.STREAM_READ_BATCH_SIZE.getKey(), String.valueOf(net.haugr.eds.core.model.entities.DataPart.MIN_SIZE));
        final ShareBean bean = prepareShareBean(small);
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "replaced", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        final DataDao dao = new DataDao(entityManager);
        final long id = download.dataId();
        final byte[] stored = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, (int) download.storedLength()));
        final byte[] shorter = Arrays.copyOf(stored, stored.length / 2);

        final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> dao.withConnection(connection -> {
            // The first chunk is on its way when the content is replaced.
            final ByteArrayOutputStream output = new ByteArrayOutputStream() {
                private boolean replaced = false;

                @Override
                public synchronized void write(final byte[] bytes, final int offset, final int length) {
                    super.write(bytes, offset, length);
                    if (!replaced) {
                        replaced = true;
                        replace(connection, id, shorter);
                    }
                }
            };
            try {
                ContentStreamer.stream(connection, download, output, CHUNK);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        }));
        final ContentStreamer.ContentException cause = assertInstanceOf(ContentStreamer.ContentException.class, thrown.getCause());
        assertFalse(cause.isDamaged());
        assertNull(cause.damagedChecksum());
    }

    /**
     * A client which takes a little now and then, each write in time, is
     * ended once it falls behind the slowest pace: it held its place and its
     * connection for the whole transaction before. The clock is the test's,
     * and moves a second with each write.
     */
    @Test
    void testAClientWhichTakesTheContentTooSlowlyIsEnded() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, "slow", null, generateData(SIZE));
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        final AtomicLong clock = new AtomicLong(0);
        final ByteArrayOutputStream slow = new ByteArrayOutputStream() {
            @Override
            public synchronized void write(final byte[] bytes, final int offset, final int length) {
                super.write(bytes, offset, length);
                clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
            }
        };
        // No grace, 128 KiB a second: the second write of 64 KiB is due a second after the start, which has passed with the first.
        final RateFloor floor = RateFloor.start(0, 128 * 1024, clock::get);

        final DataDao dao = new DataDao(entityManager);
        final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> dao.withConnection(connection -> {
            try {
                ContentStreamer.stream(connection, download, slow, CHUNK, 60, floor);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        }));
        final ContentStreamer.ClientAbortException aborted = assertInstanceOf(ContentStreamer.ClientAbortException.class, thrown.getCause());
        assertTrue(aborted.getMessage().contains("slower than 131072 bytes a second"), aborted.getMessage());
        assertTrue(slow.size() < SIZE, "Taken: " + slow.size());

        // At the pace, all of it comes.
        final ByteArrayOutputStream fast = new ByteArrayOutputStream();
        dao.withConnection(connection -> {
            try {
                ContentStreamer.stream(connection, download, fast, CHUNK, 60, RateFloor.start(0, 64 * 1024, () -> 0L));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        });
        assertEquals(SIZE, fast.size());
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /** Takes all which is written, and does something within the first write; counts the writes. */
    private static final class AtTheFirstWrite extends OutputStream {

        private final Runnable action;
        private int writes = 0;

        private AtTheFirstWrite(final Runnable action) {
            this.action = action;
        }

        @Override
        public void write(final int value) throws IOException {
            written();
        }

        @Override
        public void write(final byte[] bytes, final int offset, final int length) throws IOException {
            written();
        }

        private void written() throws IOException {
            writes++;
            if (writes == 1) {
                try {
                    action.run();
                } catch (UncheckedIOException e) {
                    throw e.getCause();
                }
            }
        }
    }

    /** Waits as a write to a client which does not read, until it is interrupted. */
    private static void waitFor(final CountDownLatch never) {
        try {
            never.await();
        } catch (InterruptedException e) {
            throw new UncheckedIOException(new InterruptedIOException(e.getMessage()));
        }
    }

    /** Asks for a place for the download, and gives it back if there is one: SUCCESS, or the refusal. */
    private static ReturnCode reserved(final ShareBean bean, final ContentDownload download) {
        ReturnCode told;
        try {
            bean.reserveStream(download).release();
            told = ReturnCode.SUCCESS;
        } catch (EDSException e) {
            told = e.getReturnCode();
        }
        return told;
    }

    private static String bearer(final byte[] token) {
        return "Bearer " + Base64.getEncoder().encodeToString(token);
    }

    private static void replace(final Connection connection, final long id, final byte[] stored) {
        try {
            EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Flips a byte in the third chunk of the stored content, and returns the stored bytes as they were. */
    private byte[] flipInTheThirdChunk(final ContentDownload download) {
        final long id = download.dataId();
        final byte[] stored = new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.read(connection, id, 0, (int) download.storedLength()));
        final byte[] damaged = stored.clone();
        damaged[DataFormat.HEADER_BYTES + 2 * (CHUNK + DataFormat.TAG_BYTES) + 100] ^= 1;
        rewrite(id, damaged);
        return stored;
    }

    /** Damages the stored content so both a stream (a chunk fails its tag) and an inline fetch (the checksum is not the one of the content) find it. */
    private void damage(final ContentDownload download) {
        flipInTheThirdChunk(download);
        assertEquals(1, entityManager.createQuery("update DataEntity d set d.checksum = :checksum where d.id = :id")
                .setParameter("checksum", "not a checksum of the content").setParameter("id", download.dataId()).executeUpdate());
        entityManager.clear();
    }

    private FetchDataResponse fetchInline(final ShareBean bean, final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataId(dataId);

        return bean.fetchData(request);
    }

    /** Writes the stored bytes of the content, with the checksum of them, as an upload does. */
    private void rewrite(final long id, final byte[] stored) {
        new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));
    }

    private SanityStatus statusOf(final long id) {
        entityManager.clear();
        return entityManager.find(DataEntity.class, id).getSanityStatus();
    }

    private static byte[] stream(final ShareBean bean, final ContentDownload download) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        bean.streamContent(download, output);
        return output.toByteArray();
    }

    private String upload(final ShareBean bean, final byte[] token, final String name, final String mediaType, final byte[] content) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 0);
        request.setMediaType(mediaType);
        final ProcessDataResponse registered = bean.processData(request);
        assertTrue(registered.isOk(), registered.getReturnMessage());
        final ProcessDataResponse uploaded = bean.uploadContent(token, registered.getDataId(), new ByteArrayInputStream(content), content.length, null);
        assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        return registered.getDataId();
    }

    private byte[] login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        return prepareManagementBean().processMember(request).getSession();
    }
}
