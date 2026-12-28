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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.core.Response;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.services.DataService;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeUserTransaction;
import net.haugr.eds.core.socket.DataChange;
import net.haugr.eds.core.source.RequestEnd;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>Tests for the streamed content upload (RUNTIME.md, "Upload"), via the
 * ShareBean. The HTTP layer is tested in eds-quarkus.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ShareBeanUploadTest extends DatabaseSetup {

    /** The one statement which checking a Session needs. */
    private static final String SESSION_LOOKUP = "session.findByChecksum";

    /**
     * Empty, one chunk, exactly one chunk, an exact multiple of the chunk
     * size, and a partial last chunk.
     */
    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 1000, DataFormat.DEFAULT_CHUNK_SIZE, 2 * DataFormat.DEFAULT_CHUNK_SIZE, 200_000 })
    void testUploadRoundTrip(final int size) {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "upload " + size);
        final byte[] content = (size == 0) ? new byte[0] : generateData(size);

        final ProcessDataResponse response = bean.uploadContent(login(MEMBER_1), dataId, new ByteArrayInputStream(content), size, null);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(dataId, response.getDataId());
        assertNotNull(response.getEtag());
        assertArrayEquals(content, fetch(bean, MEMBER_2, dataId));
    }

    @Test
    void testUploadReplacesContentAndChangesETag() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "replaced");
        final byte[] token = login(MEMBER_1);

        final ProcessDataResponse first = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(100)), 100, null);
        final byte[] second = generateData(300);
        final ProcessDataResponse replaced = bean.uploadContent(token, dataId, new ByteArrayInputStream(second), 300, first.getEtag());
        assertTrue(replaced.isOk(), replaced.getReturnMessage());
        assertNotEquals(first.getEtag(), replaced.getEtag());
        assertArrayEquals(second, fetch(bean, MEMBER_1, dataId));

        // The old ETag no longer matches; "*" matches any existing content.
        final ProcessDataResponse stale = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(10)), 10, first.getEtag());
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), stale.getReturnCode());
        assertArrayEquals(second, fetch(bean, MEMBER_1, dataId));
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(10)), 10, "*").isOk());
    }

    /** An If-Match with a list of ETags (RFC 9110) replaces the content if one of them is the current one. */
    @Test
    void testIfMatchWithAListOfETags() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "list of tags");
        final byte[] token = login(MEMBER_1);
        String current = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(100)), 100, null).getEtag();

        // The current one anywhere in the list, with or without blanks, replaces it.
        for (final String list : new String[] { "\"x\", %s", "%s, \"x\"", "\"x\",%s,\"y\"", "  \"x\" ,  %s  " }) {
            final byte[] replacement = generateData(50);
            final ProcessDataResponse replaced = bean.uploadContent(token, dataId, new ByteArrayInputStream(replacement), 50, list.formatted(current));
            assertTrue(replaced.isOk(), list + ": " + replaced.getReturnMessage());
            assertNotEquals(current, replaced.getEtag());
            current = replaced.getEtag();
            entityManager.clear();
            assertArrayEquals(replacement, fetch(bean, MEMBER_1, dataId));
        }

        // A list without it, a weak tag of it and a star inside a list are refused; the content stays.
        entityManager.clear();
        final byte[] kept = fetch(bean, MEMBER_1, dataId);
        for (final String list : new String[] { "\"x\", \"y\"", "W/" + current, "\"x\", W/" + current, "*, \"x\"", "\"x\", *", "," }) {
            final ProcessDataResponse refused = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(10)), 10, list);
            assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), refused.getReturnCode(), list);
        }
        entityManager.clear();
        assertArrayEquals(kept, fetch(bean, MEMBER_1, dataId));
        // The star alone still means any existing content.
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(10)), 10, " * ").isOk());
    }

    @Test
    void testIfMatchWithAListWithoutContent() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "no content, list");

        final ProcessDataResponse response = bean.uploadContent(login(MEMBER_1), dataId, new ByteArrayInputStream(generateData(10)), 10, "\"x\", \"y\"");
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), response.getReturnCode());
    }

    @Test
    void testIfMatchWithoutContent() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "no content yet");

        final ProcessDataResponse response = bean.uploadContent(login(MEMBER_1), dataId, new ByteArrayInputStream(generateData(10)), 10, "*");
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), response.getReturnCode());
    }

    // =========================================================================
    // If-None-Match: * (a create-only upload)
    // =========================================================================

    /** Criterion 1: the star on a file without content stores it, with or without blanks around it. */
    @Test
    void testIfNoneMatchStarOnAFileWithoutContent() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        for (final String value : new String[] { "*", " * " }) {
            final String dataId = register(bean, "create only '" + value + "'");
            final byte[] content = generateData(120);

            final ProcessDataResponse response = bean.uploadContent(token, dataId, new ByteArrayInputStream(content), content.length, null, value);
            assertTrue(response.isOk(), response.getReturnMessage());
            assertNotNull(response.getEtag());
            assertArrayEquals(content, fetch(bean, MEMBER_1, dataId));
        }
    }

    /** Criterion 2: the star on a file with content is 412; the content, its ETag and the thumbnail stay. */
    @Test
    void testIfNoneMatchStarOnAFileWithContent() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = register(bean, "created already");
        final byte[] first = generateData(100);
        final String etag = bean.uploadContent(token, dataId, new ByteArrayInputStream(first), first.length, null).getEtag();
        assertTrue(bean.storeThumbnail(token, dataId, "image/png", new byte[] { 1, 2, 3 }).isOk());

        final ProcessDataResponse refused = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(50)), 50, null, "*");
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), refused.getReturnCode());
        assertEquals(412, ReturnCode.PRECONDITION_FAILED.getHttpCode());
        assertTrue(refused.getReturnMessage().contains("If-None-Match"), refused.getReturnMessage());
        assertNull(refused.getEtag());
        entityManager.clear();
        assertArrayEquals(first, fetch(bean, MEMBER_1, dataId));
        assertEquals(1, thumbnailsOf(dataId), "the thumbnail is still there");
        // The ETag is the one it was: an upload which names it is accepted.
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(20)), 20, etag, null).isOk());
    }

    /** Criterion 3: any other value is 406 on a file with and on one without content, and nothing is stored or changed. */
    @Test
    void testIfNoneMatchOtherValues() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String with = register(bean, "other values, with content");
        final byte[] kept = generateData(100);
        final String etag = bean.uploadContent(token, with, new ByteArrayInputStream(kept), kept.length, null).getEtag();
        final String without = register(bean, "other values, without content");

        for (final String value : new String[] { "\"x\"", "W/\"x\"", "*, \"x\"", "", " ", etag }) {
            final ProcessDataResponse onContent = bean.uploadContent(token, with, new ByteArrayInputStream(generateData(30)), 30, null, value);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), onContent.getReturnCode(), "'" + value + "' " + onContent.getReturnMessage());
            assertTrue(onContent.getReturnMessage().contains("If-None-Match is only understood as '*'"), onContent.getReturnMessage());
            final ProcessDataResponse onNothing = bean.uploadContent(token, without, new ByteArrayInputStream(generateData(30)), 30, null, value);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), onNothing.getReturnCode(), "'" + value + "' " + onNothing.getReturnMessage());
        }
        entityManager.clear();
        assertArrayEquals(kept, fetch(bean, MEMBER_1, with));
        // Nothing was stored for the file without content: the star still creates it.
        assertTrue(bean.uploadContent(token, without, new ByteArrayInputStream(generateData(30)), 30, null, "*").isOk());
    }

    /**
     * Criterion 3b: a malformed value is 406 only for a Member who may write here; every other refusal keeps its answer. The thumbnail and
     * the feature entry are in {@code AbstractChamberContentTest}, which has a Circle with the feature on.
     */
    @Test
    void testIfNoneMatchErrorOrder() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String file = register(bean, "order");
        final String thumbnail = bean.storeThumbnail(token, file, "image/png", new byte[] { 1, 2, 3 }).getDataId();
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataName("a folder");
        request.setTypeName(Constants.FOLDER_TYPENAME);
        final String folder = bean.processData(request).getDataId();
        final ByteArrayInputStream body = new ByteArrayInputStream(generateData(10));
        final String bad = "\"x\"";

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), bean.uploadContent(token, folder, body, 10, null, bad).getReturnCode(), "folder");
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(),
                bean.uploadContent(token, "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f", body, 10, null, bad).getReturnCode(), "unknown id");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.uploadContent(generateData(32), file, body, 10, null, bad).getReturnCode(), "bad token");
        // member5 may write nowhere; member3 may write in circle3 but only read here.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.uploadContent(login(MEMBER_5), file, body, 10, null, bad).getReturnCode(), "no WRITE anywhere");
        final ProcessDataResponse reader = bean.uploadContent(login(MEMBER_3), file, body, 10, null, bad);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), reader.getReturnCode(), "READ here: " + reader.getReturnMessage());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), bean.uploadContent(token, thumbnail, body, 10, null, bad).getReturnCode(), "thumbnail");

        final Settings small = newSettings();
        small.set(StandardSetting.STREAM_MAX_OBJECT_SIZE.getKey(), "100");
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), prepareShareBean(small).uploadContent(token, file, body, 101, null, bad).getReturnCode(), "too large");

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.uploadContent(token, file, new ByteArrayInputStream(generateData(10)), 10, null, bad).getReturnCode(), "writer");
    }

    /** Criterion 4: both headers cannot hold at once, with content or without. */
    @Test
    void testIfMatchAndIfNoneMatchTogether() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String with = register(bean, "both, with content");
        final String etag = bean.uploadContent(token, with, new ByteArrayInputStream(generateData(100)), 100, null).getEtag();
        final String without = register(bean, "both, without content");

        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(),
                bean.uploadContent(token, with, new ByteArrayInputStream(generateData(10)), 10, etag, "*").getReturnCode());
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(),
                bean.uploadContent(token, without, new ByteArrayInputStream(generateData(10)), 10, "*", "*").getReturnCode());
        assertTrue(bean.uploadContent(token, without, new ByteArrayInputStream(generateData(10)), 10, null, "*").isOk());
    }

    /**
     * An upload which fails half way leaves the previous content intact.
     */
    @Test
    void testInterruptedUploadKeepsPreviousContent() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "interrupted");
        final byte[] token = login(MEMBER_1);
        final byte[] original = generateData(1000);
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(original), original.length, null).isOk());

        final ProcessDataResponse failed = bean.uploadContent(token, dataId, new FailingStream(150_000), 300_000, null);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), failed.getReturnCode());
        assertTrue(failed.getReturnMessage().startsWith("The upload failed and was rolled back"), failed.getReturnMessage());

        // A body shorter than its Content-Length fails the same way.
        final ProcessDataResponse shorter = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(100)), 200, null);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), shorter.getReturnCode());

        entityManager.clear();
        assertArrayEquals(original, fetch(bean, MEMBER_1, dataId));
    }

    /**
     * An upload holds a connection of the database while its body arrives,
     * as a download does while it is written: it holds a place of the
     * streams meanwhile, and gives it back.
     */
    @Test
    void testAnUploadHoldsAPlaceOfTheStreamsWhileItsBodyIsRead() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "placed");
        final byte[] token = login(MEMBER_1);
        final int before = StreamLimit.SHARED.running();
        final int[] during = { -1 };
        final InputStream body = new ByteArrayInputStream(generateData(1000)) {
            @Override
            public synchronized int read(final byte[] bytes, final int offset, final int length) {
                if (during[0] < 0) {
                    during[0] = StreamLimit.SHARED.running();
                }
                return super.read(bytes, offset, length);
            }
        };

        assertTrue(bean.uploadContent(token, dataId, body, 1000, null).isOk());
        assertEquals(before + 1, during[0]);
        assertEquals(before, StreamLimit.SHARED.running());
    }

    /**
     * When the stone streams as many as it allows, an upload is answered busy
     * before a byte of its body is read; the uploads of one Member slowly
     * took every connection of the pool before.
     */
    @Test
    void testAnUploadBeyondTheLimitIsBusyBeforeItsBodyIsRead() throws IOException {
        final Settings mySettings = newSettings();
        final ShareBean bean = prepareShareBean(mySettings);
        final String dataId = register(bean, "busy");
        final byte[] token = login(MEMBER_1);
        final StreamLimit.Place taken = StreamLimit.SHARED.take(-1, 0, 0, 60);
        mySettings.set(StandardSetting.STREAM_MAX_DOWNLOADS.getKey(), String.valueOf(StreamLimit.SHARED.running()));
        try (InputStream unread = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("The body of a refused upload was read.");
            }
        }) {
            final ProcessDataResponse busy = bean.uploadContent(token, dataId, unread, 1000, null);
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getReturnCode());
            assertTrue(busy.getReturnMessage().contains("downloads and uploads"), busy.getReturnMessage());
        } finally {
            taken.release();
            mySettings.set(StandardSetting.STREAM_MAX_DOWNLOADS.getKey(), StandardSetting.STREAM_MAX_DOWNLOADS.getValue());
        }
        // With the place back, it is taken.
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(10)), 10, null).isOk());
    }

    @Test
    void testUploadErrors() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "errors");
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(10);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.uploadContent(null, dataId, new ByteArrayInputStream(content), 10, null).getReturnCode());
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.uploadContent(generateData(32), dataId, new ByteArrayInputStream(content), 10, null).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.uploadContent(token, "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f", new ByteArrayInputStream(content), 10, null).getReturnCode());

        // member3 has only READ access in circle1.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.uploadContent(login(MEMBER_3), dataId, new ByteArrayInputStream(content), 10, null).getReturnCode());
    }

    /**
     * Content without a length (-1, as from a pipe) is read to its end, and
     * stored in the same format as content with one.
     */
    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 1000, DataFormat.DEFAULT_CHUNK_SIZE, DataFormat.DEFAULT_CHUNK_SIZE + 1, 2 * DataFormat.DEFAULT_CHUNK_SIZE, 200_000 })
    void testUploadWithoutLength(final int size) {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "piped " + size);
        final byte[] content = (size == 0) ? new byte[0] : generateData(size);

        final ProcessDataResponse response = bean.uploadContent(login(MEMBER_1), dataId, new ByteArrayInputStream(content), -1, null);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertNotNull(response.getEtag());
        entityManager.clear();
        assertArrayEquals(content, fetch(bean, MEMBER_2, dataId));
    }

    /**
     * Without a length, content above the size limit is cut off while it is
     * read; the upload is rolled back, and the previous content stays.
     */
    @Test
    void testUploadWithoutLengthTooLarge() {
        final Settings mySettings = newSettings();
        final ShareBean bean = prepareShareBean(mySettings);
        final String dataId = register(bean, "piped too large");
        final byte[] token = login(MEMBER_1);
        final byte[] original = generateData(100);
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(original), -1, null).isOk());

        mySettings.set(StandardSetting.STREAM_MAX_OBJECT_SIZE.getKey(), "100000");
        final ProcessDataResponse response = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(100_001)), -1, null);
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("The content is larger than the allowed 100000 bytes.", response.getReturnMessage());
        // Exactly the limit is fine.
        final byte[] atTheLimit = generateData(100_000);
        mySettings.set(StandardSetting.STREAM_MAX_OBJECT_SIZE.getKey(), "50");
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), bean.uploadContent(token, dataId, new ByteArrayInputStream(atTheLimit), -1, null).getReturnCode());
        entityManager.clear();
        assertArrayEquals(original, fetch(bean, MEMBER_1, dataId));

        mySettings.set(StandardSetting.STREAM_MAX_OBJECT_SIZE.getKey(), "100000");
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(atTheLimit), -1, null).isOk());
        entityManager.clear();
        assertArrayEquals(atTheLimit, fetch(bean, MEMBER_1, dataId));
    }

    /** A failing source without a length is rolled back as one with. */
    @Test
    void testInterruptedUploadWithoutLength() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "piped interrupted");
        final byte[] token = login(MEMBER_1);
        final byte[] original = generateData(1000);
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(original), -1, null).isOk());

        final ProcessDataResponse failed = bean.uploadContent(token, dataId, new FailingStream(150_000), -1, null);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), failed.getReturnCode());
        assertTrue(failed.getReturnMessage().startsWith("The upload failed and was rolled back"), failed.getReturnMessage());
        entityManager.clear();
        assertArrayEquals(original, fetch(bean, MEMBER_1, dataId));
    }

    @Test
    void testUploadTooLarge() {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.STREAM_MAX_OBJECT_SIZE.getKey(), "100");
        final ShareBean bean = prepareShareBean(mySettings);
        final String dataId = register(prepareShareBean(), "too large");

        final ProcessDataResponse response = bean.uploadContent(login(MEMBER_1), dataId, new ByteArrayInputStream(generateData(101)), 101, null);
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), response.getReturnCode());
        assertEquals(413, ReturnCode.CONTENT_TOO_LARGE.getHttpCode());
    }

    @Test
    void testUploadWithAnEmptySessionToken() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "empty token");

        final ProcessDataResponse response = bean.uploadContent(new byte[0], dataId, new ByteArrayInputStream(generateData(10)), 10, null);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
    }

    /**
     * Without a length, content is refused before any of it is read, if the
     * storage ceiling is already reached.
     */
    @Test
    void testUploadWithoutLengthWhenTheCeilingIsReached() {
        final Settings mySettings = newSettings();
        final ShareBean bean = prepareShareBean(mySettings);
        final byte[] token = login(MEMBER_1);
        final String stored = register(bean, "below the ceiling");
        assertTrue(bean.uploadContent(token, stored, new ByteArrayInputStream(generateData(100)), 100, null).isOk());
        // Made before the ceiling is set: an empty object counts too, and would be refused at it.
        final String dataId = register(bean, "no room");

        mySettings.set(StandardSetting.DATA_MAX_TOTAL_SIZE.getKey(), "1");
        final ByteArrayInputStream content = new ByteArrayInputStream(generateData(10));
        final ProcessDataResponse response = bean.uploadContent(token, dataId, content, -1, null);
        assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(10, content.available());
    }

    /**
     * Stored content too short for a header has no ETag, so it matches no
     * If-Match, not even "*".
     */
    @Test
    void testIfMatchWithDamagedContent() {
        final ShareBean bean = prepareShareBean();
        final String dataId = register(bean, "damaged");
        final byte[] token = login(MEMBER_1);
        assertTrue(bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(100)), 100, null).isOk());
        final long id = bean.prepareContent(token, dataId, null, null).dataId();
        final byte[] damaged = new byte[DataFormat.HEADER_BYTES - 1];
        new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(damaged), damaged.length, HashAlgorithm.SHA_512));

        final ProcessDataResponse response = bean.uploadContent(token, dataId, new ByteArrayInputStream(generateData(10)), 10, "*");
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), response.getReturnCode());
    }

    @Test
    void testUploadToFolder() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataName("a folder");
        request.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse folder = bean.processData(request);
        assertTrue(folder.isOk(), folder.getReturnMessage());

        final ProcessDataResponse response = bean.uploadContent(login(MEMBER_1), folder.getDataId(), new ByteArrayInputStream(generateData(10)), 10, null);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
    }

    // =========================================================================
    // Nothing is read from the Data Objects before the Session is checked
    // =========================================================================

    @Test
    void testAnUploadWhichIsNotVerifiedRunsNoQueryOverTheDataObjects() {
        final String dataId = register(prepareShareBean(), "not verified");
        final List<String> statements = new ArrayList<>();
        final ShareBean bean = new ShareBean(recording(statements), settings);

        final ProcessDataResponse response = bean.uploadContent(generateData(32), dataId, new ByteArrayInputStream(generateData(10)), 10, null);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(List.of(SESSION_LOOKUP), statements);
    }

    @ParameterizedTest
    @EnumSource(value = Action.class, names = { "UPDATE", "COPY", "MOVE", "DELETE" })
    void testProcessDataWithABadSessionRunsNoQueryOverTheDataObjects(final Action action) {
        final String dataId = register(prepareShareBean(), "not verified " + action);
        final List<String> statements = new ArrayList<>();
        final ShareBean bean = new ShareBean(recording(statements), settings);
        final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, generateData(32));
        request.setAction(action);
        request.setDataId(dataId);
        request.setTargetCircleId(CIRCLE_2_ID);

        final ProcessDataResponse response = bean.processData(request);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(List.of(SESSION_LOOKUP), statements);
    }

    /** A Data Id which is no Id is refused by the validation, before the Session and the database, whatever the database can store. */
    @Test
    void testAnIdWhichIsNoIdIsRefusedBeforeAnyQuery() {
        final List<String> statements = new ArrayList<>();
        final ShareBean bean = new ShareBean(recording(statements), settings);
        final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, generateData(32));
        request.setAction(Action.UPDATE);
        request.setDataId("a\u0000b");

        final ProcessDataResponse response = bean.processData(request);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(List.of(), statements);
    }

    /**
     * An upload whose body has arrived is stored, though its client has gone and the request has ended: the end of the request
     * ends a download, never an upload, whose place its own thread gives back.
     */
    @Test
    void testAnUploadWhoseBodyHasArrivedIsStoredThoughItsRequestEnded() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = register(bean, "client gone");
        final byte[] content = generateData(1000);
        final int before = StreamLimit.SHARED.running();
        // Whatever is asked for at the end of the request happens at once: it has ended already.
        RequestEnd.install(Runnable::run);
        try (Response response = new DataService(bean).uploadContent(dataId, "Bearer " + Base64.getEncoder().encodeToString(token), "1000", null, null,
                new ByteArrayInputStream(content))) {
            assertEquals(200, response.getStatus());
        } finally {
            RequestEnd.install(null);
        }
        assertArrayEquals(content, fetch(bean, MEMBER_1, dataId));
        assertEquals(before, StreamLimit.SHARED.running());
    }

    @Test
    void testAnUploadTellsTheCircleOfItsObject() {
        final List<DataChange> announced = new ArrayList<>();
        final ShareBean bean = announcing(announced);
        final String dataId = register(bean, "told");
        announced.clear();

        assertTrue(bean.uploadContent(login(MEMBER_1), dataId, new ByteArrayInputStream(generateData(10)), 10, null).isOk());

        assertEquals(List.of(new DataChange(CIRCLE_1_ID, dataId)), announced);
    }

    @Test
    void testAChangeOfATransactionMarkedRollbackOnlyIsNotTold() {
        final List<DataChange> announced = new ArrayList<>();
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final ShareBean bean = new ShareBean(acting("", false, transaction::setRollbackOnly), null, transaction, null, new RecordingEvent(announced),
                new AuthLimitBean(entityManager, settings));

        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "marked", 0);

        final EDSException thrown = assertThrows(EDSException.class, () -> bean.processData(request));

        assertEquals(ReturnCode.DATABASE_ERROR, thrown.getReturnCode());
        assertEquals(1, transaction.rollbacks());
        assertEquals(0, transaction.commits());
        assertEquals(List.of(), announced);
    }

    @Test
    void testARefusalOfATransactionMarkedRollbackOnlyIsAnsweredAsItIs() {
        final List<DataChange> announced = new ArrayList<>();
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final ShareBean bean = new ShareBean(acting("", false, transaction::setRollbackOnly), null, transaction, null, new RecordingEvent(announced),
                new AuthLimitBean(entityManager, settings));
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, UUID.randomUUID().toString(), "refused", 0);

        final ProcessDataResponse response = bean.processData(request);

        assertFalse(response.isOk());
        assertNotEquals(ReturnCode.DATABASE_ERROR.getCode(), response.getReturnCode());
        assertEquals(1, transaction.rollbacks());
        assertEquals(List.of(), announced);
    }

    /** The path id of an upload is not lower-cased; the Data Object is found all the same, and its Circle is told. */
    @Test
    void testAnUploadToAnUpperCaseIdTellsTheCircleOfItsObject() {
        final List<DataChange> announced = new ArrayList<>();
        final ShareBean bean = announcing(announced);
        final String dataId = register(bean, "told in upper case");
        announced.clear();
        final String upper = dataId.toUpperCase(Locale.ROOT);

        final ProcessDataResponse response = bean.uploadContent(login(MEMBER_1), upper, new ByteArrayInputStream(generateData(10)), 10, null);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(List.of(CIRCLE_1_ID), announced.stream().map(DataChange::circleId).toList());
    }

    /** A delete and a move tell the Circle the object left, although it is gone from it when the change is told. */
    @Test
    void testADeleteAndAMoveTellTheCircleTheObjectLeft() {
        final List<DataChange> announced = new ArrayList<>();
        final ShareBean bean = announcing(announced);
        final String moved = register(bean, "moved away");
        final String deleted = register(bean, "deleted");
        announced.clear();

        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(moved);
        move.setTargetCircleId(CIRCLE_2_ID);
        final ProcessDataResponse gone = bean.processData(move);
        assertTrue(gone.isOk(), gone.getReturnMessage());
        // The Circle it left knows the old id only, and the one it went to the new one only.
        assertEquals(List.of(new DataChange(CIRCLE_1_ID, moved), new DataChange(CIRCLE_2_ID, gone.getDataId())), announced);

        announced.clear();
        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setDataId(deleted);
        assertTrue(bean.processData(delete).isOk());
        assertEquals(List.of(new DataChange(CIRCLE_1_ID, deleted)), announced);
    }

    /** A move inside a Circle makes a new Data Object as well: the Circle is told both ids. */
    @Test
    void testAMoveInsideACircleTellsItTheOldIdAndTheNewOne() {
        final List<DataChange> announced = new ArrayList<>();
        final ShareBean bean = announcing(announced);
        final String moved = register(bean, "moved inside");
        announced.clear();

        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(moved);
        move.setTargetCircleId(CIRCLE_1_ID);
        move.setDataName("moved inside, with a new name");
        final ProcessDataResponse response = bean.processData(move);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(List.of(new DataChange(CIRCLE_1_ID, moved), new DataChange(CIRCLE_1_ID, response.getDataId())), announced);
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private ShareBean announcing(final List<DataChange> announced) {
        return new ShareBean(entityManager, null, null, null, new RecordingEvent(announced), new AuthLimitBean(entityManager, settings));
    }

    /** The EntityManager of the test, which tells the statements it is asked to prepare: the text of a query, the name of a named one. */
    private EntityManager recording(final List<String> statements) {
        return (EntityManager) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { EntityManager.class }, (proxy, method, args) -> {
            if (method.getName().startsWith("create") && method.getName().endsWith("Query")) {
                statements.add(String.valueOf(args[0]));
            }
            try {
                return method.invoke(entityManager, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private long thumbnailsOf(final String dataId) {
        return ((Number) entityManager.createNativeQuery("SELECT COUNT(*) FROM eds_metadata m JOIN eds_metadata p ON p.id = m.parent_id WHERE p.external_id = ? AND m.id <> p.id")
                .setParameter(1, dataId).getSingleResult()).longValue();
    }

    private String register(final ShareBean bean, final String name) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 0);
        final ProcessDataResponse response = bean.processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getDataId();
    }

    private byte[] login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private static byte[] fetch(final ShareBean bean, final String account, final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, account);
        request.setDataId(dataId);
        final FetchDataResponse response = bean.fetchData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return (response.getData() != null) ? response.getData() : new byte[0];
    }

    /** Delivers some bytes, then fails like a dropped connection. */
    private static final class FailingStream extends InputStream {
        private int remaining;

        private FailingStream(final int before) {
            this.remaining = before;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                throw new IOException("Connection reset");
            }
            remaining--;
            return 42;
        }
    }
}
