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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.ContentDownload;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>The JSON data path for large content, and copy/move of streamed content
 * (RUNTIME.md, "Content in JSON").</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ShareBeanLargeDataTest extends DatabaseSetup {

    private static final int INLINE = 1000;
    /** Connections of their own to the test database, as EDS has them. */
    // The in-memory test database has H2's default account.
    @SuppressWarnings({"findsecbugs:HARD_CODE_PASSWORD", "findbugs:DMI_EMPTY_DB_PASSWORD"})
    private static final ConnectionSource READERS = () -> DriverManager.getConnection("jdbc:h2:mem:test;DB_CLOSE_DELAY=-1", "sa", "");

    @Test
    void testInlineLimitForAddAndUpdate() {
        final ShareBean bean = prepareShareBean(limited());

        final ProcessDataResponse tooLarge = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "too large", INLINE + 1));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), tooLarge.getReturnCode());

        final ProcessDataResponse added = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "small", INLINE));
        assertTrue(added.isOk(), added.getReturnMessage());
        final ProcessDataRequest update = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        update.setAction(Action.UPDATE);
        update.setDataId(added.getDataId());
        update.setData(generateData(INLINE + 1));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), bean.processData(update).getReturnCode());
    }

    @Test
    void testFetchDataRefusesLargeContent() {
        final ShareBean bean = prepareShareBean(limited());
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, CIRCLE_1_ID, "large", generateData(5_000));

        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataId(dataId);
        final FetchDataResponse response = bean.fetchData(request);
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains("5000 bytes"), response.getReturnMessage());
        assertEquals(1, response.getMetadata().size());
        assertEquals(dataId, response.getMetadata().getFirst().getDataId());
        assertNull(response.getData());
    }

    /**
     * The Metadata gives the size of the content (RUNTIME.md, "Content in
     * JSON"): of a small object, of a large one, and in a folder listing; a
     * folder has no size.
     */
    @Test
    void testMetadataHasContentSize() {
        final ShareBean bean = prepareShareBean(limited());
        final byte[] token = login(MEMBER_1);
        final String largeId = upload(bean, token, CIRCLE_1_ID, "sized large", generateData(5_000));
        final ProcessDataResponse small = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "sized small", 300));
        assertTrue(small.isOk(), small.getReturnMessage());

        final FetchDataRequest fetchSmall = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchSmall.setDataId(small.getDataId());
        assertEquals(300L, bean.fetchData(fetchSmall).getMetadata().getFirst().getSize());

        final FetchDataRequest fetchLarge = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchLarge.setDataId(largeId);
        assertEquals(5_000L, bean.fetchData(fetchLarge).getMetadata().getFirst().getSize());

        final FetchDataRequest list = prepareRequest(FetchDataRequest.class, MEMBER_1);
        list.setCircleId(CIRCLE_1_ID);
        final FetchDataResponse listed = bean.fetchData(list);
        assertTrue(listed.isOk(), listed.getReturnMessage());
        boolean foundSmall = false;
        boolean foundLarge = false;
        for (final net.haugr.eds.api.dtos.Metadata metadata : listed.getMetadata()) {
            if (metadata.getDataId().equals(small.getDataId())) {
                assertEquals(300L, metadata.getSize());
                foundSmall = true;
            } else if (metadata.getDataId().equals(largeId)) {
                assertEquals(5_000L, metadata.getSize());
                foundLarge = true;
            } else if ("folder".equals(metadata.getTypeName())) {
                assertNull(metadata.getSize());
            }
        }
        assertTrue(foundSmall && foundLarge);
    }

    /**
     * <p>Copy and move of streamed content to another Circle, re-encrypted
     * chunk by chunk. Above the (small) inline limit, the source is read on a
     * Connection of its own while the target is written, so it must be
     * committed first; the test removes its Data Objects again.</p>
     */
    @Test
    void testCopyAndMoveOfStreamedContent() throws IOException {
        final ShareBean bean = new ShareBean(entityManager, limited(), READERS);
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(300_000);
        final List<String> created = new ArrayList<>();

        try {
            final String dataId = upload(bean, token, CIRCLE_1_ID, "to copy", content);
            created.add(dataId);
            commit();

            final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            copy.setAction(Action.COPY);
            copy.setDataId(dataId);
            copy.setTargetCircleId(CIRCLE_2_ID);
            final ProcessDataResponse copied = bean.processData(copy);
            assertTrue(copied.isOk(), copied.getReturnMessage());
            created.add(copied.getDataId());
            assertArrayEquals(content, download(bean, token, copied.getDataId()));
            assertArrayEquals(content, download(bean, token, dataId));
            commit();

            final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            move.setAction(Action.MOVE);
            move.setDataId(copied.getDataId());
            move.setTargetCircleId(CIRCLE_1_ID);
            // Into a folder of its own: the original, with the same name, is in the root of the Circle still.
            final ProcessDataResponse folder = bean.processData(addFolder(CIRCLE_1_ID, "moved back to"));
            assertTrue(folder.isOk(), folder.getReturnMessage());
            move.setTargetFolderId(folder.getDataId());
            final ProcessDataResponse moved = bean.processData(move);
            assertTrue(moved.isOk(), moved.getReturnMessage());
            created.add(moved.getDataId());
            created.add(folder.getDataId());
            assertArrayEquals(content, download(bean, token, moved.getDataId()));
            assertFalse(bean.prepareContent(token, copied.getDataId(), null, null).isOk());
            final FetchDataRequest gone = prepareRequest(FetchDataRequest.class, MEMBER_1);
            gone.setDataId(copied.getDataId());
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.fetchData(gone).getReturnCode());
            commit();
        } finally {
            removeCommitted(bean, created);
        }
    }

    /**
     * Without Connections for reading the source, large content isn't copied
     * at all, rather than in memory.
     */
    @Test
    void testCopyOfLargeContentNeedsReaders() {
        final ShareBean bean = prepareShareBean(limited());
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, CIRCLE_1_ID, "too large to copy", generateData(5_000));

        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        copy.setAction(Action.COPY);
        copy.setDataId(dataId);
        copy.setTargetCircleId(CIRCLE_2_ID);
        assertEquals(ReturnCode.ERROR.getCode(), bean.processData(copy).getReturnCode());
    }

    /**
     * A copy or a move of large content is a counted write which takes two
     * write slots, one for its own connection and one for the connection which
     * reads the source (the streams have no place of theirs for it, by design):
     * two are in use while the source is read, and both are given back when the
     * transaction ends.
     */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = { "COPY", "MOVE" })
    void testALargeCopyAndMoveTakeTwoWriteSlots(final Action action) {
        final WriteLimit limit = WriteLimit.of(null, 4, 2, System::currentTimeMillis, true);
        final List<Integer> slotsWhileRead = new ArrayList<>();
        final ShareBean bean = counted(limit, () -> slotsWhileRead.add(limit.inUse()));
        final List<String> created = new ArrayList<>();

        try {
            created.add(upload(prepareShareBean(limited()), login(MEMBER_1), CIRCLE_1_ID, "two slots", generateData(5_000)));
            commit();

            final ProcessDataResponse done = bean.processData(largeCopy(action, created.getFirst()));
            assertTrue(done.isOk(), done.getReturnMessage());
            created.add(done.getDataId());
            // One reader connection was opened, and both slots were in use: the one of the transaction and the second.
            assertEquals(List.of(2), slotsWhileRead);
            assertEquals(2, limit.inUse());
            commit();
            assertEquals(0, limit.inUse());
        } finally {
            removeCommitted(prepareShareBean(limited()), created);
        }
    }

    /**
     * With room for one slot only, a large copy or move is answered busy
     * before the first byte of the source is read, and creates nothing.
     */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = { "COPY", "MOVE" })
    void testALargeCopyAndMoveAreRefusedBeforeAByteIsReadWithRoomForOneSlot(final Action action) {
        final WriteLimit limit = WriteLimit.of(null, 4, 1, System::currentTimeMillis, true);
        final List<Integer> slotsWhileRead = new ArrayList<>();
        final ShareBean bean = counted(limit, () -> slotsWhileRead.add(limit.inUse()));
        final List<String> created = new ArrayList<>();

        try {
            created.add(upload(prepareShareBean(limited()), login(MEMBER_1), CIRCLE_1_ID, "one slot", generateData(5_000)));
            commit();

            final ProcessDataResponse refused = bean.processData(largeCopy(action, created.getFirst()));
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), refused.getReturnCode());
            assertEquals(WriteLimit.STONE_BUSY, refused.getReturnMessage());
            assertEquals(List.of(), slotsWhileRead);
            if (entityManager.getTransaction().isActive()) {
                entityManager.getTransaction().rollback();
            }
            assertEquals(0, limit.inUse());
            // Nothing was created: the Circle holds the source and no copy.
            entityManager.clear();
            entityManager.getTransaction().begin();
            final FetchDataRequest list = prepareRequest(FetchDataRequest.class, MEMBER_1);
            list.setCircleId(CIRCLE_2_ID);
            assertTrue(prepareShareBean(limited()).fetchData(list).getMetadata().stream().noneMatch(metadata -> "one slot".equals(metadata.getDataName())));
        } finally {
            removeCommitted(prepareShareBean(limited()), created);
        }
    }

    /** A bean with the given limit of the writes, whose reader connections are counted by the given action when they are opened. */
    private ShareBean counted(final WriteLimit limit, final Runnable opened) {
        final ConnectionSource counting = () -> {
            opened.run();
            return READERS.open();
        };
        final Settings settings = limited();
        return new ShareBean(entityManager, settings, null, null, counting, new AuthLimitBean(entityManager, settings), limit);
    }

    private static ProcessDataRequest largeCopy(final Action action, final String dataId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(dataId);
        request.setTargetCircleId(CIRCLE_2_ID);
        return request;
    }

    /**
     * The ceiling for all stored content (eds.data.max.total.size) applies to
     * uploads, the JSON data and copies; a replaced content doesn't count, and
     * a move adds nothing.
     */
    @Test
    void testStorageCeiling() {
        final Settings settings = newSettings();
        final ShareBean bean = prepareShareBean(settings);
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, CIRCLE_1_ID, "below the ceiling", generateData(20_000));
        final List<String> created = new ArrayList<>();
        created.add(dataId);
        try {
            // The counted total, as the ceiling reads it: the stored bytes and the amount for each object.
            final long used = countedTotal();

            // Room for about 10.000 more bytes.
            settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE.getKey(), String.valueOf(used + 10_000));

            final ProcessDataResponse registered = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "above the ceiling", 0));
            assertTrue(registered.isOk(), registered.getReturnMessage());
            created.add(registered.getDataId());
            // The setup is committed. The steps which are refused are rolled back, as the container does with a
            // refused request (StoredBytesAfterRefusalTest shows that the Beans mark it): a write holds its change
            // of the stored bytes until its Trustee row is held, so what it wrote and was refused for must not
            // stay. The steps which succeed go on in one transaction, which this test never commits.
            commit();
            final byte[] large = generateData(15_000);
            final ProcessDataResponse refused = bean.uploadContent(token, registered.getDataId(), streamOf(large), large.length, null);
            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), refused.getReturnCode());
            assertEquals(507, ReturnCode.INSUFFICIENT_STORAGE.getHttpCode());
            rollBackTheRefused();
            // Without a length (a pipe), it is found while the content is read ...
            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), bean.uploadContent(token, registered.getDataId(), streamOf(large), -1, null).getReturnCode());
            rollBackTheRefused();
            // ... or afterwards: 9.990 bytes are below the room, but not once
            // stored, with the header and the tag.
            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), bean.uploadContent(token, registered.getDataId(), streamOf(generateData(9_990)), -1, null).getReturnCode());
            rollBackTheRefused();
            assertTrue(bean.uploadContent(token, registered.getDataId(), streamOf(generateData(5_000)), -1, null).isOk());
            assertTrue(bean.uploadContent(token, registered.getDataId(), streamOf(new byte[0]), 0, null).isOk());
            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "inline above", 15_000)).getReturnCode());
            rollBackTheRefused();

            // Replacing the 20.000 bytes with 25.000 adds only about 5.000.
            final byte[] replacement = generateData(25_000);
            final ProcessDataResponse replaced = bean.uploadContent(token, dataId, streamOf(replacement), replacement.length, null);
            assertTrue(replaced.isOk(), replaced.getReturnMessage());

            final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            copy.setAction(Action.COPY);
            copy.setDataId(dataId);
            copy.setTargetCircleId(CIRCLE_2_ID);
            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), bean.processData(copy).getReturnCode());
            rollBackTheRefused();

            final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            move.setAction(Action.MOVE);
            move.setDataId(dataId);
            move.setTargetCircleId(CIRCLE_2_ID);
            // Into a folder: the refused copy made its row in the root of the Circle, which a request which
            // fails has rolled back, but this test's transaction goes on.
            final ProcessDataResponse folder = bean.processData(addFolder(CIRCLE_2_ID, "moved to"));
            assertTrue(folder.isOk(), folder.getReturnMessage());
            move.setTargetFolderId(folder.getDataId());
            final ProcessDataResponse moved = bean.processData(move);
            assertTrue(moved.isOk(), moved.getReturnMessage());
        } finally {
            removeCommitted(bean, created);
        }
    }

    private static ProcessDataRequest addFolder(final String circleId, final String name) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, name, 0);
        request.setTypeName(Constants.FOLDER_TYPENAME);

        return request;
    }

    @Test
    void testDeleteStreamedContent() {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final String dataId = upload(bean, token, CIRCLE_1_ID, "deleted", generateData(200_000));

        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setDataId(dataId);
        assertTrue(bean.processData(delete).isOk());
        assertEquals(0L, (Long) entityManager.createQuery("select count(d) from DataEntity d where d.metadata.externalId = :id").setParameter("id", dataId).getSingleResult());
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private void commit() {
        entityManager.getTransaction().commit();
        entityManager.getTransaction().begin();
    }

    /** The content as a stream, made here so that no test body holds a resource it never has to close. */
    private static InputStream streamOf(final byte[] data) {
        return new ByteArrayInputStream(data);
    }

    /** What the container does with a request which is refused: its transaction is rolled back, and the next begins as committed. */
    private void rollBackTheRefused() {
        entityManager.getTransaction().rollback();
        entityManager.clear();
        entityManager.getTransaction().begin();
    }

    private void removeCommitted(final ShareBean bean, final List<String> dataIds) {
        if (entityManager.getTransaction().isActive()) {
            entityManager.getTransaction().rollback();
        }
        entityManager.clear();
        entityManager.getTransaction().begin();
        for (final String dataId : dataIds) {
            final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            delete.setAction(Action.DELETE);
            delete.setDataId(dataId);
            // Moved objects are already gone.
            bean.processData(delete);
        }
        commit();
    }

    private long countedTotal() {
        return new CommonDao(entityManager).storedBytes();
    }

    private Settings limited() {
        final Settings settings = newSettings();
        settings.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), String.valueOf(INLINE));
        return settings;
    }

    private static byte[] download(final ShareBean bean, final byte[] token, final String dataId) throws IOException {
        final ContentDownload download = bean.prepareContent(token, dataId, null, null);
        assertTrue(download.isOk(), download.isOk() ? "" : download.error().getReturnMessage());
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        bean.streamContent(download, output);
        return output.toByteArray();
    }

    private String upload(final ShareBean bean, final byte[] token, final String circleId, final String name, final byte[] content) {
        final ProcessDataResponse registered = bean.processData(prepareAddDataRequest(MEMBER_1, circleId, name, 0));
        assertTrue(registered.isOk(), registered.getReturnMessage());
        assertTrue(bean.uploadContent(token, registered.getDataId(), streamOf(content), content.length, null).isOk());
        return registered.getDataId();
    }

    private byte[] login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        return prepareManagementBean().processMember(request).getSession();
    }
}
