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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Metadata;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.setup.DatabaseSetup;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * <p>Common test class for the Process & Fetch Data Services.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class ShareBeanDataTest extends DatabaseSetup {

    @Test
    void testEmptyProcessRequest() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = new ProcessDataRequest();

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("""
                Request Object contained errors:
                Key: credential, Error: The Session (Credential) is missing.
                Key: action, Error: No action has been provided.""", response.getReturnMessage());
    }

    @Test
    void testANullPageSizeOrNumberIsAnInvalidRequestNotAnError() {
        final ShareBean bean = prepareShareBean();
        for (final boolean size : new boolean[] { true, false }) {
            final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
            request.setCircleId(CIRCLE_1_ID);
            if (size) {
                request.setPageSize(null);
            } else {
                request.setPageNumber(null);
            }

            final FetchDataResponse response = bean.fetchData(request);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
            assertTrue(response.getReturnMessage().contains(size ? "The Page Size must be" : "The Page Number must be"), response.getReturnMessage());
        }
    }

    @Test
    void testEmptyFetchRequest() {
        final ShareBean bean = prepareShareBean();
        final FetchDataRequest request = new FetchDataRequest();

        final FetchDataResponse response = bean.fetchData(request);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("""
                Request Object contained errors:
                Key: credential, Error: The Session (Credential) is missing.
                Key: circle & data Id, Error: Either a Circle Id, Data Id, or Data Name must be provided.""", response.getReturnMessage());
    }

    @Test
    void testAPageNumberBeyondWhatAnIntCanOffsetIsAnEmptyPage() {
        // The offset of a page is page number and size in int, which
        // overflowed: to a negative offset (an error with a stack trace),
        // or to the first page again, silently.
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest add = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        add.setAction(Action.ADD);
        add.setCircleId(CIRCLE_1_ID);
        add.setDataName("a page of the root");
        add.setTypeName(Constants.DATA_TYPENAME);
        add.setData(generateData(10));
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(add).getReturnCode());
        final FetchDataRequest first = prepareRequest(FetchDataRequest.class, MEMBER_1);
        first.setCircleId(CIRCLE_1_ID);
        final FetchDataResponse firstPage = bean.fetchData(first);
        assertTrue(firstPage.isOk());
        assertTrue(firstPage.getRecords() > 0);

        // Offset 2147483646 * 100: negative in int; and 2^30 * 4 is 2^32, 0 in int.
        for (final boolean hidden : new boolean[] { false, true }) {
            for (final int[] page : new int[][] { { Integer.MAX_VALUE, 100 }, { 1_073_741_825, 4 } }) {
                final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
                request.setCircleId(CIRCLE_1_ID);
                request.setPageNumber(page[0]);
                request.setPageSize(page[1]);
                request.setIncludeHidden(hidden);
                final FetchDataResponse response = bean.fetchData(request);
                assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
                assertTrue(response.getMetadata().isEmpty());
                assertEquals(firstPage.getRecords(), response.getRecords());
            }
        }
    }

    private ProcessDataResponse add(final ShareBean bean, final String name, final String typeName) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataName(name);
        request.setTypeName(typeName);
        if (Constants.DATA_TYPENAME.equals(typeName)) {
            request.setData(generateData(10));
        }

        return bean.processData(request);
    }

    @Test
    void testAddedNameIsTrimmedWhereItIsCheckedStoredAndAnswered() {
        // The request is verified by the trimmed length, so 500 characters
        // and 100 spaces are accepted, and the 500 are what is stored (the
        // spaces were beyond the 512 of the column).
        final ShareBean bean = prepareShareBean();
        final String name = "T".repeat(500);

        final ProcessDataResponse stored = add(bean, name + " ".repeat(100), Constants.DATA_TYPENAME);
        assertEquals(ReturnCode.SUCCESS.getCode(), stored.getReturnCode(), stored.getReturnMessage());
        assertTrue(stored.getReturnMessage().startsWith("The Data Object '" + name + "' was"), stored.getReturnMessage());
        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch.setDataId(stored.getDataId());
        assertEquals(name, bean.fetchData(fetch).getMetadata().getFirst().getDataName());

        final ProcessDataResponse folder = add(bean, "  a folder  ", Constants.FOLDER_TYPENAME);
        assertEquals(ReturnCode.SUCCESS.getCode(), folder.getReturnCode(), folder.getReturnMessage());
        assertTrue(folder.getReturnMessage().startsWith("The Folder 'a folder' was"), folder.getReturnMessage());
        // Fetching a folder lists it, so it is found in the root folder.
        final FetchDataRequest root = prepareRequest(FetchDataRequest.class, MEMBER_1);
        root.setCircleId(CIRCLE_1_ID);
        assertEquals("a folder", bean.fetchData(root).getMetadata().stream()
                .filter(metadata -> metadata.getDataId().equals(folder.getDataId())).findFirst().orElseThrow().getDataName());
    }

    @Test
    void testAddedNamesWhichDifferOnlyInSpacesCollide() {
        final ShareBean bean = prepareShareBean();

        assertEquals(ReturnCode.SUCCESS.getCode(), add(bean, "report", Constants.DATA_TYPENAME).getReturnCode());
        final ProcessDataResponse trailing = add(bean, "report ", Constants.DATA_TYPENAME);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), trailing.getReturnCode());
        assertEquals("Another record with the same name already exists.", trailing.getReturnMessage());

        assertEquals(ReturnCode.SUCCESS.getCode(), add(bean, " notes", Constants.DATA_TYPENAME).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(bean, "notes", Constants.DATA_TYPENAME).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(bean, "notes", Constants.FOLDER_TYPENAME).getReturnCode());
    }

    @Test
    void testStoredNameMayHoldAnEncryptedName() {
        // A client of a chamber (E2E.md) stores the file name encrypted, so
        // the stored name is longer than the 75 a person may type: up to
        // MAX_DATA_NAME_LENGTH. The stone only stores it, and gives it back.
        final ShareBean bean = prepareShareBean();
        final String longName = "E".repeat(Constants.MAX_DATA_NAME_LENGTH);

        final ProcessDataRequest add = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        add.setAction(Action.ADD);
        add.setCircleId(CIRCLE_1_ID);
        add.setDataName(longName);
        add.setTypeName(Constants.DATA_TYPENAME);
        add.setData(generateData(100));
        final ProcessDataResponse stored = bean.processData(add);
        assertEquals(ReturnCode.SUCCESS.getCode(), stored.getReturnCode(), stored.getReturnMessage());

        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch.setDataId(stored.getDataId());
        assertEquals(longName, bean.fetchData(fetch).getMetadata().getFirst().getDataName());

        // One character more is refused.
        final ProcessDataRequest tooLong = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        tooLong.setAction(Action.ADD);
        tooLong.setCircleId(CIRCLE_1_ID);
        tooLong.setDataName(longName + "E");
        tooLong.setTypeName(Constants.DATA_TYPENAME);
        tooLong.setData(generateData(10));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processData(tooLong).getReturnCode());
    }

    @Test
    void testNameKeyKeepsAnEncryptedNameUnique() {
        // In a chamber (E2E.md) the stored name is ciphertext which differs
        // each time, so the client sends a Name Key, a keyed hash of the
        // name, and the stone keeps that unique within the folder.
        final ShareBean bean = prepareShareBean();
        final String key = nameKey();

        final ProcessDataResponse first = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, key, Constants.DATA_TYPENAME));
        assertEquals(ReturnCode.SUCCESS.getCode(), first.getReturnCode(), first.getReturnMessage());
        assertEquals(key, fetchNameKey(bean, first.getDataId()));

        // The same name, encrypted again: a different stored name, the same Name Key.
        final ProcessDataResponse again = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, key, Constants.DATA_TYPENAME));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), again.getReturnCode());
        assertEquals("Another record with the same name already exists.", again.getReturnMessage());
        final ProcessDataResponse folder = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, key, Constants.FOLDER_TYPENAME));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), folder.getReturnCode());

        // Another name, or the same Name Key in another folder or Circle, is fine.
        final ProcessDataResponse other = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, nameKey(), Constants.DATA_TYPENAME));
        assertEquals(ReturnCode.SUCCESS.getCode(), other.getReturnCode(), other.getReturnMessage());
        final ProcessDataResponse subFolder = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, nameKey(), Constants.FOLDER_TYPENAME));
        assertEquals(ReturnCode.SUCCESS.getCode(), subFolder.getReturnCode(), subFolder.getReturnMessage());
        final ProcessDataResponse inFolder = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, subFolder.getDataId(), key, Constants.DATA_TYPENAME));
        assertEquals(ReturnCode.SUCCESS.getCode(), inFolder.getReturnCode(), inFolder.getReturnMessage());
        final ProcessDataResponse inCircle2 = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_2_ID, null, key, Constants.DATA_TYPENAME));
        assertEquals(ReturnCode.SUCCESS.getCode(), inCircle2.getReturnCode(), inCircle2.getReturnMessage());

        // Without a Name Key, nothing changes for a client which doesn't know chambers.
        final ProcessDataResponse plain = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, null, Constants.DATA_TYPENAME));
        assertEquals(ReturnCode.SUCCESS.getCode(), plain.getReturnCode(), plain.getReturnMessage());
        assertNull(fetchNameKey(bean, plain.getDataId()));
    }

    @Test
    void testNameKeyOnUpdate() {
        final ShareBean bean = prepareShareBean();
        final String taken = nameKey();
        final String own = nameKey();
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, taken, Constants.DATA_TYPENAME)).getReturnCode());
        final String dataId = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, own, Constants.DATA_TYPENAME)).getDataId();

        // A rename to a name which is used is refused.
        final ProcessDataRequest toTaken = updateWithNameKey(dataId, "renamed-" + UUID.randomUUID(), taken);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.processData(toTaken).getReturnCode());
        assertEquals(own, fetchNameKey(bean, dataId));

        // Keeping its own Name Key, e.g. when only the content changes, is fine.
        final ProcessDataRequest content = updateWithNameKey(dataId, null, null);
        content.setData(generateData(64));
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(content).getReturnCode());
        assertEquals(own, fetchNameKey(bean, dataId));

        // A new name without a Name Key drops the old one, which was made from the old name.
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(updateWithNameKey(dataId, "renamed-" + UUID.randomUUID(), null)).getReturnCode());
        assertNull(fetchNameKey(bean, dataId));

        // A Name Key alone is added to the present name, if it isn't used.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.processData(updateWithNameKey(dataId, null, taken)).getReturnCode());
        final String added = nameKey();
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(updateWithNameKey(dataId, null, added)).getReturnCode());
        assertEquals(added, fetchNameKey(bean, dataId));

        // A move to a folder where the Name Key is used is refused.
        final String folderId = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, nameKey(), Constants.FOLDER_TYPENAME)).getDataId();
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, folderId, added, Constants.DATA_TYPENAME)).getReturnCode());
        final ProcessDataRequest move = updateWithNameKey(dataId, null, null);
        move.setFolderId(folderId);
        final ProcessDataResponse moved = bean.processData(move);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), moved.getReturnCode());
        assertEquals("Another record with the same name already exists.", moved.getReturnMessage());
    }

    @Test
    void testIdsInUpperCaseAreTheSameIds() {
        final String upperCircle1 = CIRCLE_1_ID.toUpperCase(Locale.ROOT);
        final String upperCircle2 = CIRCLE_2_ID.toUpperCase(Locale.ROOT);
        // NEW-2: an id in upper or mixed case is the id, in every request (it was 'not found').
        final ShareBean bean = prepareShareBean();
        final String folderId = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, nameKey(), Constants.FOLDER_TYPENAME)).getDataId();

        final ProcessDataRequest add = addWithNameKey(MEMBER_1, upperCircle1, folderId.toUpperCase(Locale.ROOT), nameKey(), Constants.DATA_TYPENAME);
        final ProcessDataResponse added = bean.processData(add);
        assertEquals(ReturnCode.SUCCESS.getCode(), added.getReturnCode(), added.getReturnMessage());
        assertEquals(added.getDataId(), added.getDataId().toLowerCase());

        final ProcessDataRequest update = updateWithNameKey(added.getDataId().toUpperCase(Locale.ROOT), null, nameKey());
        update.setFolderId(folderId.toUpperCase(Locale.ROOT));
        final ProcessDataResponse updated = bean.processData(update);
        assertEquals(ReturnCode.SUCCESS.getCode(), updated.getReturnCode(), updated.getReturnMessage());

        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        copy.setAction(Action.COPY);
        copy.setDataId(added.getDataId().toUpperCase(Locale.ROOT));
        copy.setTargetCircleId(upperCircle2);
        final ProcessDataResponse copied = bean.processData(copy);
        assertEquals(ReturnCode.SUCCESS.getCode(), copied.getReturnCode(), copied.getReturnMessage());

        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch.setDataId(copied.getDataId().toUpperCase(Locale.ROOT));
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.fetchData(fetch).getReturnCode());
    }

    @Test
    void testNameKeyOnCopyToAnotherCircle() {
        // The Name Key is made with a key of the Circle, so a copy or a move
        // only has the one the request gives for the target Circle.
        final ShareBean bean = prepareShareBean();
        final String key = nameKey();
        final String dataId = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, key, Constants.DATA_TYPENAME)).getDataId();

        final ProcessDataRequest withoutKey = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        withoutKey.setAction(Action.COPY);
        withoutKey.setDataId(dataId);
        withoutKey.setTargetCircleId(CIRCLE_2_ID);
        final ProcessDataResponse copied = bean.processData(withoutKey);
        assertEquals(ReturnCode.SUCCESS.getCode(), copied.getReturnCode(), copied.getReturnMessage());
        assertNull(fetchNameKey(bean, copied.getDataId()));

        final String targetKey = nameKey();
        final ProcessDataRequest withKey = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        withKey.setAction(Action.COPY);
        withKey.setDataId(dataId);
        withKey.setTargetCircleId(CIRCLE_2_ID);
        // Into a folder of its own: the name is taken in the root of the Circle by the copy before.
        final String target = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_2_ID, null, nameKey(), Constants.FOLDER_TYPENAME)).getDataId();
        withKey.setTargetFolderId(target);
        withKey.setNameKey(targetKey);
        final ProcessDataResponse keyed = bean.processData(withKey);
        assertEquals(ReturnCode.SUCCESS.getCode(), keyed.getReturnCode(), keyed.getReturnMessage());
        assertEquals(targetKey, fetchNameKey(bean, keyed.getDataId()));

        // Another object, of another name, cannot take the Name Key which is used in the target folder.
        final String otherKey = nameKey();
        final String otherId = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, otherKey, Constants.DATA_TYPENAME)).getDataId();
        final ProcessDataRequest moveSame = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        moveSame.setAction(Action.MOVE);
        moveSame.setDataId(otherId);
        moveSame.setTargetCircleId(CIRCLE_2_ID);
        moveSame.setTargetFolderId(target);
        moveSame.setNameKey(targetKey);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.processData(moveSame).getReturnCode());
        assertEquals(otherKey, fetchNameKey(bean, otherId));
    }

    @Test
    void testInvalidNameKey() {
        final ShareBean bean = prepareShareBean();
        for (final String invalid : new String[] { "", "with=padding", "with space", "K".repeat(Constants.MAX_NAME_KEY_LENGTH + 1) }) {
            final ProcessDataResponse response = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, invalid, Constants.DATA_TYPENAME));
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), invalid);
        }
        final ProcessDataResponse longest = bean.processData(addWithNameKey(MEMBER_1, CIRCLE_1_ID, null, "K".repeat(Constants.MAX_NAME_KEY_LENGTH), Constants.DATA_TYPENAME));
        assertEquals(ReturnCode.SUCCESS.getCode(), longest.getReturnCode(), longest.getReturnMessage());
    }

    /** A Name Key as a client would send it: Base64url, here random. */
    private static String nameKey() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "_").substring(0, 43);
    }

    /** An encrypted name differs each time, so a random stored name stands in for it. */
    private static ProcessDataRequest addWithNameKey(final String account, final String circleId, final String folderId, final String nameKey, final String typeName) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setFolderId(folderId);
        request.setDataName("ciphertext-" + UUID.randomUUID());
        request.setNameKey(nameKey);
        request.setTypeName(typeName);
        if (Constants.DATA_TYPENAME.equals(typeName)) {
            request.setData(generateData(32));
        }
        return request;
    }

    private static ProcessDataRequest updateWithNameKey(final String dataId, final String dataName, final String nameKey) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setDataId(dataId);
        request.setDataName(dataName);
        request.setNameKey(nameKey);
        return request;
    }

    private static String fetchNameKey(final ShareBean bean, final String dataId) {
        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch.setDataId(dataId);
        final FetchDataResponse response = bean.fetchData(fetch);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        return response.getMetadata().getFirst().getNameKey();
    }

    @Test
    void testSavingAndReadingData() {
        final ShareBean bean = prepareShareBean();

        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "My Data", LARGE_SIZE_BYTES);
        // Since the logic is deliberately clearing data post-encryption, and
        // it means that the bytes from the request will be overwritten by
        // zeroes. To ensure that the check works, a String representing the
        // byte array is stored prior.
        final String toSave = Crypto.bytesToString(saveRequest.getData());
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());

        final FetchDataRequest fetchRequest = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchRequest.setDataId(saveResponse.getDataId());
        final FetchDataResponse fetchResponse = bean.fetchData(fetchRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), fetchResponse.getReturnCode());
        assertEquals(toSave, Crypto.bytesToString(fetchResponse.getData()));
    }

    @Test
    void testSavingAndReadingDataByName() {
        final ShareBean bean = prepareShareBean();
        final String name = "My Data";

        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, LARGE_SIZE_BYTES);
        final String toSave = Crypto.bytesToString(saveRequest.getData());
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());

        final FetchDataRequest fetchRequest = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchRequest.setDataName(name);
        final FetchDataResponse fetchResponse = bean.fetchData(fetchRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), fetchResponse.getReturnCode());
        assertEquals(toSave, Crypto.bytesToString(fetchResponse.getData()));
    }

    @Test
    void testSaveAndUpdateData() {
        final ShareBean bean = prepareShareBean();

        // 1 MB large Data
        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "My Data", LARGE_SIZE_BYTES);
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());

        final FetchDataRequest fetchRequest1 = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchRequest1.setDataId(saveResponse.getDataId());
        final FetchDataResponse fetchResponse1 = bean.fetchData(fetchRequest1);
        assertEquals(ReturnCode.SUCCESS.getCode(), fetchResponse1.getReturnCode());

        final ProcessDataRequest updateRequest = prepareUpdateRequest(MEMBER_1, saveResponse.getDataId());
        updateRequest.setDataName("New Name");
        updateRequest.setData(generateData(LARGE_SIZE_BYTES));
        final ProcessDataResponse updateResponse = bean.processData(updateRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), updateResponse.getReturnCode());

        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());
        final FetchDataRequest fetchRequest2 = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchRequest2.setDataId(saveResponse.getDataId());
        final FetchDataResponse fetchResponse2 = bean.fetchData(fetchRequest2);
        assertEquals(ReturnCode.SUCCESS.getCode(), fetchResponse2.getReturnCode());
        assertEquals(fetchResponse2.getMetadata().getFirst().getDataId(), fetchResponse1.getMetadata().getFirst().getDataId());
        assertEquals("My Data", fetchResponse1.getMetadata().getFirst().getDataName());
        assertEquals("New Name", fetchResponse2.getMetadata().getFirst().getDataName());
    }

    @Test
    void testSaveAndUpdateSimpleData() {
        final ShareBean bean = prepareShareBean();
        final String dataName = "status";
        final String initContent = "NEW";
        final String updateContent = "ACCEPTED";

        final ProcessDataRequest saveRequest = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        saveRequest.setAction(Action.ADD);
        saveRequest.setCircleId(CIRCLE_1_ID);
        saveRequest.setDataName(dataName);
        saveRequest.setData(initContent.getBytes(StandardCharsets.UTF_8));
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());

        final ProcessDataRequest updateRequest = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        updateRequest.setAction(Action.UPDATE);
        updateRequest.setCircleId(CIRCLE_1_ID);
        updateRequest.setDataId(saveResponse.getDataId());
        updateRequest.setDataName(dataName);
        updateRequest.setData(updateContent.getBytes(StandardCharsets.UTF_8));
        final ProcessDataResponse updateResponse = bean.processData(updateRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), updateResponse.getReturnCode());

        final FetchDataRequest fetchRequest = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchRequest.setDataId(saveResponse.getDataId());
        final FetchDataResponse fetchResponse = bean.fetchData(fetchRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), fetchResponse.getReturnCode());
        assertEquals(dataName, fetchResponse.getMetadata().getFirst().getDataName());
        assertEquals(updateContent, new String(fetchResponse.getData(), StandardCharsets.UTF_8));
    }

    @Test
    void testAddingAndFetchingData() {
        final ShareBean bean = prepareShareBean();

        final FetchDataRequest fetchRequest = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetchRequest.setCircleId(CIRCLE_1_ID);
        final FetchDataResponse emptyResponse = bean.fetchData(fetchRequest);
        assertTrue(emptyResponse.isOk());
        assertEquals(0L, emptyResponse.getRecords());

        // Add some data...
        assertTrue(bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "My Data 1", LARGE_SIZE_BYTES)).isOk());
        assertTrue(bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "My Data 2", LARGE_SIZE_BYTES)).isOk());
        assertTrue(bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "My Data 3", LARGE_SIZE_BYTES)).isOk());

        fetchRequest.setCredential(credentialOf(MEMBER_1));
        final FetchDataResponse fullResponse = bean.fetchData(fetchRequest);
        assertTrue(fullResponse.isOk());
        assertEquals(3L, fullResponse.getRecords());
    }

    @Test
    void testAddEmptyData() {
        final String dataName = "The Data";
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, dataName, 0);

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals("The Data Object '" + dataName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", response.getReturnMessage());

        final FetchDataRequest readRequest = prepareReadRequest(MEMBER_1, CIRCLE_1_ID, response.getDataId());
        final FetchDataResponse readResponse = bean.fetchData(readRequest);
        assertTrue(readResponse.isOk());
    }

    @Test
    void testAddDataWithInvalidChecksum() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "The Data", 524288);

        final ProcessDataResponse response = bean.processData(request);
        assertTrue(response.isOk());
        falsifyChecksum(response, Utilities.newDate(), SanityStatus.FAILED);

        // Now to the actual test - reading the data with invalid checksum
        final FetchDataRequest readRequest = prepareReadRequest(MEMBER_1, CIRCLE_1_ID, response.getDataId());
        final FetchDataResponse readResponse = bean.fetchData(readRequest);
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), readResponse.getReturnCode());
        assertEquals("The Encrypted Data Checksum is invalid, the data appears to have been corrupted.", readResponse.getReturnMessage());
    }

    @Test
    void testTheMarkOfAnInlineFetchIsNotWrittenForReplacedContent() {
        final ProcessDataResponse response = prepareShareBean().processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "The Data", 524288));
        assertTrue(response.isOk());
        falsifyChecksum(response, Utilities.newDate(), SanityStatus.OK);
        final long id = entityManager.createQuery("select d.id from DataEntity d where d.metadata.externalId = :id", Long.class)
                .setParameter("id", response.getDataId()).getSingleResult();
        // An upload which replaces the content, after the fetch has read it, gives it a checksum of its own and the status OK.
        final ShareBean bean = prepareShareBean(acting("SKIP LOCKED", false, () -> entityManager.createQuery(
                        "update DataEntity d set d.checksum = :checksum, d.sanityStatus = :status where d.id = :id")
                .setParameter("checksum", UUID.randomUUID().toString()).setParameter("status", SanityStatus.OK).setParameter("id", id).executeUpdate()), settings);

        final FetchDataResponse fetched = bean.fetchData(prepareReadRequest(MEMBER_1, CIRCLE_1_ID, response.getDataId()));
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetched.getReturnCode(), "the content which was read is judged as it was");
        assertEquals(SanityStatus.OK, entityManager.createQuery("select d.sanityStatus from DataEntity d where d.id = :id", SanityStatus.class)
                .setParameter("id", id).getSingleResult(), "the replacement is not marked for the damage of the content before");
    }

    @Test
    void testAddEmptyAndUpdateData() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "The Data", 0);

        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());

        final ProcessDataRequest updateRequest = prepareUpdateRequest(MEMBER_1, saveResponse.getDataId());
        updateRequest.setData(generateData(LARGE_SIZE_BYTES));
        final ProcessDataResponse updateResponse = bean.processData(updateRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), updateResponse.getReturnCode());
    }

    @Test
    void testAddAndMoveToInvalidFolder() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "The Data", LARGE_SIZE_BYTES);

        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());

        final ProcessDataRequest updateRequest = prepareUpdateRequest(MEMBER_1, saveResponse.getDataId());
        updateRequest.setFolderId(UUID.randomUUID().toString());

        final ProcessDataResponse response = bean.processData(updateRequest);
        assertEquals(ReturnCode.INTEGRITY_WARNING.getCode(), response.getReturnCode());
        assertEquals("No existing Folder could be found.", response.getReturnMessage());
    }

    @Test
    void testAddDataWithoutPermission() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_5, CIRCLE_3_ID, "The Data", LARGE_SIZE_BYTES);

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The requesting Account is not permitted to Process Data.", response.getReturnMessage());
    }

    @Test
    void testUpdatingDataWithoutPermission() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_2, CIRCLE_2_ID, "The Data", LARGE_SIZE_BYTES);
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertTrue(saveResponse.isOk());

        final ProcessDataRequest updateRequest = prepareUpdateRequest(MEMBER_3, saveResponse.getDataId());
        updateRequest.setDataName("New Name");

        final ProcessDataResponse response = bean.processData(updateRequest);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The current Account is not allowed to perform the given action.", response.getReturnMessage());
    }

    @Test
    void testAddDataWithInvalidDataType() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "The Data", 512);
        request.setTypeName("Weird");

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.INTEGRITY_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot find a matching DataType for the Object.", response.getReturnMessage());
    }

    @Test
    void testDeletingDataWithoutPermission() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_2, CIRCLE_2_ID, "The Data", LARGE_SIZE_BYTES);
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);

        final ProcessDataRequest updateRequest = prepareDeleteRequest(MEMBER_3, saveResponse.getDataId());
        final ProcessDataResponse response = bean.processData(updateRequest);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The current Account is not allowed to perform the given action.", response.getReturnMessage());
    }

    @Test
    void testFetchingInvalidDataId() {
        final ShareBean bean = prepareShareBean();
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_4);
        request.setCircleId(CIRCLE_3_ID);
        request.setDataId(UUID.randomUUID().toString());

        final FetchDataResponse response = bean.fetchData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("No information could be found for the given Id.", response.getReturnMessage());
    }

    @Test
    void testAddDataToUnknownFolder() {
        final ShareBean bean = prepareShareBean();
        final String folderId = UUID.randomUUID().toString();

        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Data File", 512);
        request.setFolderId(folderId);

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Provided FolderId '" + folderId + "' is not a folder.", response.getReturnMessage());
    }

    @Test
    void testAddDataToInvalidFolder() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Data File", 512);
        final ProcessDataResponse saveResponse = bean.processData(request);
        assertTrue(saveResponse.isOk());
        final String folderId = saveResponse.getDataId();

        // We're taking the previously generated Data ID and uses that as a folder.
        request.setCredential(credentialOf(MEMBER_4));
        request.setFolderId(folderId);

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Provided FolderId '" + folderId + "' is not a folder.", response.getReturnMessage());
    }

    @Test
    void testUpdateNotExistingData() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_4);
        request.setAction(Action.UPDATE);
        request.setCircleId(CIRCLE_2_ID);
        request.setDataId(UUID.randomUUID().toString());
        request.setDataName("New Name for our not existing Data");
        request.setData(generateData(512));

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The Data Object could not be found.", response.getReturnMessage());
    }

    @Test
    void testSaveAndDeleteData() {
        final ShareBean bean = prepareShareBean();
        final String name = "The Data";

        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 524288);
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());
        assertEquals("The Data Object '" + name + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", saveResponse.getReturnMessage());

        final ProcessDataRequest deleteRequest = prepareDeleteRequest(MEMBER_1, saveResponse.getDataId());
        final ProcessDataResponse deleteResponse = bean.processData(deleteRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), deleteResponse.getReturnCode());
        assertEquals("The Data Object '" + name + "' has been removed from the Circle '" + CIRCLE_1 + "'.", deleteResponse.getReturnMessage());
    }

    @Test
    void testSaveAndDeleteDataWithoutPermission() {
        final ShareBean bean = prepareShareBean();
        final String name = "Known Data";

        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 524288);
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());
        assertEquals("The Data Object '" + name + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", saveResponse.getReturnMessage());

        final ProcessDataRequest deleteRequest = prepareDeleteRequest(MEMBER_3, saveResponse.getDataId());
        final ProcessDataResponse response = bean.processData(deleteRequest);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The current Account is not allowed to perform the given action.", response.getReturnMessage());
    }

    @Test
    void testSaveAndDeleteDataWithoutAccess() {
        final ShareBean bean = prepareShareBean();
        final String dataName = "More Data";

        final ProcessDataRequest saveRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, dataName, 524288);
        final ProcessDataResponse saveResponse = bean.processData(saveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), saveResponse.getReturnCode());
        assertEquals("The Data Object '" + dataName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", saveResponse.getReturnMessage());

        final ProcessDataRequest deleteRequest = prepareDeleteRequest(MEMBER_4, saveResponse.getDataId());
        final ProcessDataResponse response = bean.processData(deleteRequest);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The Data Object could not be found.", response.getReturnMessage());
    }

    @Test
    void testDeleteNotExistingData() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareDeleteRequest(MEMBER_1, UUID.randomUUID().toString());

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The Data Object could not be found.", response.getReturnMessage());
    }

    @Test
    void testAddUpdateAndDeleteFolder() {
        final ShareBean bean = prepareShareBean();
        final String folderName = "folder";

        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, folderName, 0);
        request.setTypeName("folder");
        final ProcessDataResponse addResponse = bean.processData(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), addResponse.getReturnCode());
        assertEquals("The Folder '" + folderName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addResponse.getReturnMessage());
        assertNotNull(addResponse.getDataId());

        final String newFolderName = "updated Folder Name";
        final ProcessDataRequest updateRequest = prepareUpdateRequest(MEMBER_1, addResponse.getDataId());
        updateRequest.setDataName(newFolderName);
        final ProcessDataResponse updateResponse = bean.processData(updateRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), updateResponse.getReturnCode());
        assertEquals("The Data Object '" + newFolderName + "' was successfully updated.", updateResponse.getReturnMessage());
        assertEquals(addResponse.getDataId(), updateResponse.getDataId());

        final ProcessDataRequest deleteRequest = prepareDeleteRequest(MEMBER_1, addResponse.getDataId());
        final ProcessDataResponse deleteResponse = bean.processData(deleteRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), deleteResponse.getReturnCode());
        assertEquals("The Data Object '" + newFolderName + "' has been removed from the Circle '" + CIRCLE_1 + "'.", deleteResponse.getReturnMessage());
        assertNull(deleteResponse.getDataId());
    }

    @Test
    void testAFolderHasNoContent() {
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest add = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "no content", 0);
        add.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse folder = bean.processData(add);
        assertEquals(ReturnCode.SUCCESS.getCode(), folder.getReturnCode());

        for (final byte[] content : new byte[][] { generateData(10), new byte[0] }) {
            final ProcessDataRequest update = prepareUpdateRequest(MEMBER_1, folder.getDataId());
            update.setData(content);
            final ProcessDataResponse response = bean.processData(update);
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
            assertEquals("Folders have no content.", response.getReturnMessage());
        }
        assertEquals(0, contentRows(folder.getDataId()));

        // Without content a folder is still renamed.
        final ProcessDataRequest rename = prepareUpdateRequest(MEMBER_1, folder.getDataId());
        rename.setDataName("renamed");
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(rename).getReturnCode());
    }

    @Test
    void testTheRootFolderHasNoContent() {
        final ShareBean bean = prepareShareBean();
        final String rootId = entityManager.createQuery("select m.externalId from MetadataEntity m where m.circle.externalId = :circle and m.name = '/' and m.parentId = m.id", String.class)
                .setParameter("circle", CIRCLE_1_ID)
                .getSingleResult();

        final ProcessDataRequest update = prepareUpdateRequest(MEMBER_1, rootId);
        update.setData(generateData(10));
        final ProcessDataResponse response = bean.processData(update);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertEquals("Folders have no content.", response.getReturnMessage());
        assertEquals(0, contentRows(rootId));
    }

    @Test
    void testAddSameFolder() {
        final ShareBean bean = prepareShareBean();
        final String folderName = "folder1";

        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, folderName, 0);
        request.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse addResponse = bean.processData(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), addResponse.getReturnCode());
        assertEquals("The Folder '" + folderName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addResponse.getReturnMessage());
        assertNotNull(addResponse.getDataId());

        request.setCredential(credentialOf(MEMBER_1));

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Another record with the same name already exists.", response.getReturnMessage());
    }

    @Test
    void testCopyData() {
        final ShareBean bean = prepareShareBean();
        final String toCopy = "toCopy";

        final ProcessDataRequest copyAddRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, toCopy, 524288);
        final ProcessDataResponse copyAddResponse = bean.processData(copyAddRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), copyAddResponse.getReturnCode());
        assertEquals("The Data Object '" + toCopy + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", copyAddResponse.getReturnMessage());
        assertNotNull(copyAddResponse.getDataId());

        final ProcessDataRequest copyRequest = prepareCopyDataRequest(MEMBER_1, copyAddResponse.getDataId(), CIRCLE_2_ID, null);
        final ProcessDataResponse copyResponse = bean.processData(copyRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), copyResponse.getReturnCode());
        assertEquals("The Data Object '" + toCopy + "' was successfully copied from '" + CIRCLE_1 + "' to '" + CIRCLE_2 + "'.", copyResponse.getReturnMessage());
        assertNotNull(copyResponse.getDataId());
        assertNotEquals(copyAddResponse.getDataId(), copyResponse.getDataId());

        final FetchDataRequest copyFetchRequest1 = prepareReadRequest(MEMBER_1, null, copyAddResponse.getDataId());
        final FetchDataResponse copyFetchResponse1 = bean.fetchData(copyFetchRequest1);
        assertEquals(ReturnCode.SUCCESS.getCode(), copyFetchResponse1.getReturnCode());
        final Metadata metadata1 = copyFetchResponse1.getMetadata().getFirst();

        final FetchDataRequest copyFetchRequest2 = prepareReadRequest(MEMBER_1, null, copyResponse.getDataId());
        final FetchDataResponse copyFetchResponse2 = bean.fetchData(copyFetchRequest2);
        assertEquals(ReturnCode.SUCCESS.getCode(), copyFetchResponse2.getReturnCode());
        final Metadata copyMetadata2 = copyFetchResponse2.getMetadata().getFirst();

        // Comparing the first Object with the copied Object, name, type and
        // data must be the same, the ID's not.
        assertEquals(metadata1.getDataName(), copyMetadata2.getDataName());
        assertEquals(metadata1.getTypeName(), copyMetadata2.getTypeName());
        assertNotEquals(metadata1.getDataId(), copyMetadata2.getDataId());
        assertEquals(CIRCLE_1_ID, metadata1.getCircleId());
        assertEquals(CIRCLE_2_ID, copyMetadata2.getCircleId());
        assertArrayEquals(copyFetchResponse1.getData(), copyFetchResponse2.getData());
    }

    @Test
    void testMoveData() {
        final ShareBean bean = prepareShareBean();
        final String toMove = "toMove";

        final ProcessDataRequest moveAddRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, toMove, 524288);
        final ProcessDataResponse moveAddResponse = bean.processData(moveAddRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), moveAddResponse.getReturnCode());
        assertEquals("The Data Object '" + toMove + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", moveAddResponse.getReturnMessage());
        assertNotNull(moveAddResponse.getDataId());

        final ProcessDataRequest moveRequest = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        moveRequest.setAction(Action.MOVE);
        moveRequest.setDataId(moveAddResponse.getDataId());
        moveRequest.setTargetCircleId(CIRCLE_2_ID);

        final ProcessDataResponse moveResponse = bean.processData(moveRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), moveResponse.getReturnCode());
        assertEquals("The Data Object '" + toMove + "' was successfully moved from '" + CIRCLE_1 + "' to '" + CIRCLE_2 + "'.", moveResponse.getReturnMessage());
        assertNotNull(moveResponse.getDataId());
        assertNotEquals(moveAddResponse.getDataId(), moveResponse.getDataId());

        final FetchDataRequest moveFetchRequest1 = prepareReadRequest(MEMBER_1, null, moveResponse.getDataId());
        final FetchDataResponse moveFetchResponse1 = bean.fetchData(moveFetchRequest1);
        assertEquals(ReturnCode.SUCCESS.getCode(), moveFetchResponse1.getReturnCode());

        final FetchDataRequest moveFetchRequest2 = prepareReadRequest(MEMBER_1, null, moveAddResponse.getDataId());
        final FetchDataResponse response = bean.fetchData(moveFetchRequest2);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("No information could be found for the given Id.", response.getReturnMessage());
    }

    @Test
    void testCopyFolder() {
        final ShareBean bean = prepareShareBean();
        final String folderName = "folderToCopy";

        final ProcessDataRequest addRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, folderName, 0);
        addRequest.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse addResponse = bean.processData(addRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addResponse.getReturnCode());
        assertEquals("The Folder '" + folderName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addResponse.getReturnMessage());
        assertNotNull(addResponse.getDataId());

        final ProcessDataRequest copyRequest = prepareCopyDataRequest(MEMBER_1, addResponse.getDataId(), CIRCLE_2_ID, null);
        final ProcessDataResponse response = bean.processData(copyRequest);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertEquals("It is not permitted to copy or move folders.", response.getReturnMessage());
    }

    @Test
    void testCopyEmptyData() {
        final ShareBean bean = prepareShareBean();
        final String dataName = "emptyData";

        final ProcessDataRequest emptyAddRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, dataName, 0);
        final ProcessDataResponse emptyAddResponse = bean.processData(emptyAddRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), emptyAddResponse.getReturnCode());
        assertEquals("The Data Object '" + dataName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", emptyAddResponse.getReturnMessage());
        assertNotNull(emptyAddResponse.getDataId());

        final ProcessDataRequest emptyCopyRequest = prepareCopyDataRequest(MEMBER_1, emptyAddResponse.getDataId(), CIRCLE_2_ID, null);
        final ProcessDataResponse emptyCopyResponse = bean.processData(emptyCopyRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), emptyCopyResponse.getReturnCode());
        assertEquals("The Data Object '" + dataName + "' was successfully copied from '" + CIRCLE_1 + "' to '" + CIRCLE_2 + "'.", emptyCopyResponse.getReturnMessage());
        assertNotNull(emptyCopyResponse.getDataId());
        assertNotEquals(emptyAddResponse.getDataId(), emptyCopyResponse.getDataId());

        final FetchDataRequest emptyFetchRequest1 = prepareReadRequest(MEMBER_1, null, emptyAddResponse.getDataId());
        final FetchDataResponse emptyFetchResponse1 = bean.fetchData(emptyFetchRequest1);
        assertEquals(ReturnCode.SUCCESS.getCode(), emptyFetchResponse1.getReturnCode());
        final Metadata metadata1 = emptyFetchResponse1.getMetadata().getFirst();

        final FetchDataRequest emptyFetchRequest2 = prepareReadRequest(MEMBER_1, null, emptyCopyResponse.getDataId());
        final FetchDataResponse emptyFetchResponse2 = bean.fetchData(emptyFetchRequest2);
        assertEquals(ReturnCode.SUCCESS.getCode(), emptyFetchResponse2.getReturnCode());
        final Metadata emptyMetadata2 = emptyFetchResponse2.getMetadata().getFirst();

        // Comparing the first Object with the copied Object, name, type and
        // data must be the same, the ID's not.
        assertEquals(metadata1.getDataName(), emptyMetadata2.getDataName());
        assertEquals(metadata1.getTypeName(), emptyMetadata2.getTypeName());
        assertNotEquals(metadata1.getDataId(), emptyMetadata2.getDataId());
        assertEquals(CIRCLE_1_ID, metadata1.getCircleId());
        assertEquals(CIRCLE_2_ID, emptyMetadata2.getCircleId());
        assertArrayEquals(emptyFetchResponse1.getData(), emptyFetchResponse2.getData());
    }

    @Test
    void testCopyDataNotExistingData() {
        final ShareBean bean = prepareShareBean();
        final String dataId = UUID.randomUUID().toString();

        final ProcessDataRequest request = prepareCopyDataRequest(MEMBER_1, dataId, CIRCLE_2_ID, null);
        assertTrue(request.validate().isEmpty());

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("No data could be found for the given Data Id '" + dataId + "'.", response.getReturnMessage());
    }

    @Test
    void testCopyDataToNotExistingFolder() {
        final ShareBean bean = prepareShareBean();
        final String folderId = UUID.randomUUID().toString();
        final String dataName = "toCopy";

        final ProcessDataRequest addRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, dataName, 524288);
        final ProcessDataResponse addResponse = bean.processData(addRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addResponse.getReturnCode());
        assertEquals("The Data Object '" + dataName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addResponse.getReturnMessage());
        assertNotNull(addResponse.getDataId());

        final ProcessDataRequest copyRequest = prepareCopyDataRequest(MEMBER_1, addResponse.getDataId(), CIRCLE_2_ID, folderId);
        final ProcessDataResponse response = bean.processData(copyRequest);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Provided FolderId '" + folderId + "' is not a folder.", response.getReturnMessage());
    }

    @Test
    void testCopyDataToNonTrusteeCircle() {
        final ShareBean bean = prepareShareBean();
        final String dataId = UUID.randomUUID().toString();

        final ProcessDataRequest request = prepareCopyDataRequest(MEMBER_4, dataId, CIRCLE_1_ID, null);
        assertTrue(request.validate().isEmpty());

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The member has no trustee relationship with the target Circle '" + CIRCLE_1_ID + "'.", response.getReturnMessage());
    }

    @Test
    void testCopyDataWithoutPermissionInTarget() {
        final ShareBean bean = prepareShareBean();
        final String dataName = "emptyData";

        final ProcessDataRequest addRequest = prepareAddDataRequest(MEMBER_3, CIRCLE_3_ID, dataName, 512);
        final ProcessDataResponse addResponse = bean.processData(addRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addResponse.getReturnCode());
        assertEquals("The Data Object '" + dataName + "' was successfully added to the Circle '" + CIRCLE_3 + "'.", addResponse.getReturnMessage());
        assertNotNull(addResponse.getDataId());

        final ProcessDataRequest copyRequest = prepareCopyDataRequest(MEMBER_3, addResponse.getDataId(), CIRCLE_1_ID, null);
        final ProcessDataResponse response = bean.processData(copyRequest);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Member is not permitted to perform this action for the target Circle.", response.getReturnMessage());
    }

    @Test
    void testAReadTrusteeCannotMoveOrCopyAnObjectWithoutContent() {
        // The WRITE check of the source ran only for content, so a
        // READ Trustee could move an object without it out of the Circle.
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest addRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "metadataOnly", 0);
        addRequest.setData(null);
        final ProcessDataResponse addResponse = bean.processData(addRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addResponse.getReturnCode());

        // member3 can READ in circle1, and WRITE in circle3.
        final ProcessDataRequest moveRequest = prepareRequest(ProcessDataRequest.class, MEMBER_3);
        moveRequest.setAction(Action.MOVE);
        moveRequest.setDataId(addResponse.getDataId());
        moveRequest.setTargetCircleId(CIRCLE_3_ID);
        final ProcessDataResponse moveResponse = bean.processData(moveRequest);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), moveResponse.getReturnCode());
        assertEquals("The current Account is not allowed to perform the given action.", moveResponse.getReturnMessage());

        final ProcessDataResponse copyResponse = bean.processData(prepareCopyDataRequest(MEMBER_3, addResponse.getDataId(), CIRCLE_3_ID, null));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), copyResponse.getReturnCode());
        assertEquals("The current Account is not allowed to perform the given action.", copyResponse.getReturnMessage());

        final FetchDataResponse stillThere = bean.fetchData(prepareReadRequest(MEMBER_1, null, addResponse.getDataId()));
        assertEquals(ReturnCode.SUCCESS.getCode(), stillThere.getReturnCode());
        assertEquals(CIRCLE_1_ID, stillThere.getMetadata().getFirst().getCircleId());
    }

    @Test
    void testAFolderOfAnotherCircleIsNeverAParent() {
        // ADD, COPY and MOVE took a folder of another Circle as the
        // parent; UPDATE already refused one.
        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest folderRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, "foreignFolder", 0);
        folderRequest.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse folderResponse = bean.processData(folderRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), folderResponse.getReturnCode());
        final String foreignFolder = folderResponse.getDataId();

        final ProcessDataRequest addRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "planted", 512);
        addRequest.setFolderId(foreignFolder);
        final ProcessDataResponse addResponse = bean.processData(addRequest);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), addResponse.getReturnCode());
        assertEquals("The folder belongs to another Circle.", addResponse.getReturnMessage());

        final ProcessDataRequest folderAddRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "plantedFolder", 0);
        folderAddRequest.setTypeName(Constants.FOLDER_TYPENAME);
        folderAddRequest.setFolderId(foreignFolder);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), bean.processData(folderAddRequest).getReturnCode());

        final ProcessDataResponse sourceResponse = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "source", 512));
        assertEquals(ReturnCode.SUCCESS.getCode(), sourceResponse.getReturnCode());
        final ProcessDataResponse copyResponse = bean.processData(prepareCopyDataRequest(MEMBER_1, sourceResponse.getDataId(), CIRCLE_1_ID, foreignFolder));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), copyResponse.getReturnCode());
        assertEquals("The folder belongs to another Circle.", copyResponse.getReturnMessage());

        final ProcessDataRequest moveRequest = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        moveRequest.setAction(Action.MOVE);
        moveRequest.setDataId(sourceResponse.getDataId());
        moveRequest.setTargetCircleId(CIRCLE_1_ID);
        moveRequest.setTargetFolderId(foreignFolder);
        final ProcessDataResponse moveResponse = bean.processData(moveRequest);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), moveResponse.getReturnCode());
        assertEquals("The folder belongs to another Circle.", moveResponse.getReturnMessage());

        // Nothing went into the folder, so it can still be deleted.
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.fetchData(prepareReadRequest(MEMBER_1, null, sourceResponse.getDataId())).getReturnCode());
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.processData(prepareDeleteRequest(MEMBER_1, foreignFolder)).getReturnCode());
    }

    @Test
    void testDeleteFolderWithData() {
        final ShareBean bean = prepareShareBean();
        final String folderName = "folder1";

        final ProcessDataRequest addFolderRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, folderName, 0);
        addFolderRequest.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse addFolderResponse = bean.processData(addFolderRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addFolderResponse.getReturnCode());
        assertEquals("The Folder '" + folderName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addFolderResponse.getReturnMessage());
        assertNotNull(addFolderResponse.getDataId());

        final String moreData = "More Data";
        final ProcessDataRequest addDataRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, moreData, 524288);
        addDataRequest.setFolderId(addFolderResponse.getDataId());
        final ProcessDataResponse addDataResponse = bean.processData(addDataRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addDataResponse.getReturnCode());
        assertEquals("The Data Object '" + moreData + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addDataResponse.getReturnMessage());

        final ProcessDataRequest deleteFolderRequest = prepareDeleteRequest(MEMBER_1, addFolderResponse.getDataId());
        assertTrue(deleteFolderRequest.validate().isEmpty());

        final ProcessDataResponse response = bean.processData(deleteFolderRequest);
        assertEquals(ReturnCode.INTEGRITY_WARNING.getCode(), response.getReturnCode());
        assertEquals("The Folder cannot be removed as it is not empty.", response.getReturnMessage());
    }

    @Test
    void testMoveFolderWithAddRequest() {
        final ShareBean bean = prepareShareBean();
        final String folderName1 = "folder1";

        final ProcessDataRequest addFolderRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, folderName1, 0);
        addFolderRequest.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse addFolderResponse1 = bean.processData(addFolderRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addFolderResponse1.getReturnCode());
        assertEquals("The Folder '" + folderName1 + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addFolderResponse1.getReturnMessage());
        assertNotNull(addFolderResponse1.getDataId());
        final String folderId1 = addFolderResponse1.getDataId();

        final String folderName2 = "folder2";
        addFolderRequest.setCredential(credentialOf(MEMBER_1));
        addFolderRequest.setDataName(folderName2);
        final ProcessDataResponse addFolderResponse2 = bean.processData(addFolderRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addFolderResponse2.getReturnCode());
        assertEquals("The Folder '" + folderName2 + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addFolderResponse2.getReturnMessage());
        assertNotNull(addFolderResponse2.getDataId());
        final String folderId2 = addFolderResponse2.getDataId();

        final ProcessDataRequest moveFolderRequest = prepareUpdateRequest(MEMBER_1, folderId2);
        moveFolderRequest.setFolderId(folderId1);

        final ProcessDataResponse response = bean.processData(moveFolderRequest);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertEquals("It is not permitted to move Folders.", response.getReturnMessage());
    }

    @Test
    void testMoveDataWithAddRequest() {
        final ShareBean bean = prepareShareBean();
        final String folderName = "folder1";

        final ProcessDataRequest createFolderRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, folderName, 0);
        createFolderRequest.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse createFolderResponse = bean.processData(createFolderRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), createFolderResponse.getReturnCode());
        assertEquals("The Folder '" + folderName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", createFolderResponse.getReturnMessage());
        assertNotNull(createFolderResponse.getDataId());

        final String myData = "My Data";
        final ProcessDataRequest addDataRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, myData, 512);
        final ProcessDataResponse addDataResponse = bean.processData(addDataRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addDataResponse.getReturnCode());
        assertEquals("The Data Object '" + myData + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addDataResponse.getReturnMessage());
        assertNotNull(addDataResponse.getDataId());

        final ProcessDataRequest moveDataRequest = prepareUpdateRequest(MEMBER_1, addDataResponse.getDataId());
        moveDataRequest.setFolderId(createFolderResponse.getDataId());
        final ProcessDataResponse moveFolderResponse = bean.processData(moveDataRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), moveFolderResponse.getReturnCode());
        assertEquals("The Data Object '" + myData + "' was successfully updated.", moveFolderResponse.getReturnMessage());
        assertEquals(addDataResponse.getDataId(), moveFolderResponse.getDataId());
    }

    @Test
    void testMovingDataToFolderWhereSameNameDataExist() {
        final ShareBean bean = prepareShareBean();

        // Step 1, create 2 folders
        final ProcessDataRequest folderRequest1 = prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "First Folder", 0);
        folderRequest1.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse folderResponse1 = bean.processData(folderRequest1);
        assertTrue(folderResponse1.isOk());
        final ProcessDataRequest folderRequest2 = prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Second Folder", 0);
        folderRequest2.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse folderResponse2 = bean.processData(folderRequest2);
        assertTrue(folderResponse2.isOk());

        // Step 2, Create 1 data record for each folder, with the same name
        final String dataName = "The Data";
        final ProcessDataRequest dataRequest1 = prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, dataName, 524288);
        dataRequest1.setFolderId(folderResponse1.getDataId());
        final ProcessDataResponse dataResponse1 = bean.processData(dataRequest1);
        assertTrue(dataResponse1.isOk());
        final ProcessDataRequest dataRequest2 = prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, dataName, 524288);
        dataRequest2.setFolderId(folderResponse2.getDataId());
        final ProcessDataResponse dataResponse2 = bean.processData(dataRequest2);
        assertTrue(dataResponse2.isOk());

        // Step 3, Verify that we have the correct data structure.
        final FetchDataRequest readRootRequest = prepareReadRequest(MEMBER_4, CIRCLE_3_ID, null);
        final FetchDataResponse readRootResponse = bean.fetchData(readRootRequest);
        assertTrue(readRootResponse.isOk());
        assertEquals(2, readRootResponse.getMetadata().size());
        assertEquals(folderResponse2.getDataId(), readRootResponse.getMetadata().getFirst().getDataId());
        assertEquals(folderResponse1.getDataId(), readRootResponse.getMetadata().get(1).getDataId());

        final FetchDataRequest readFolder1Request = prepareReadRequest(MEMBER_4, CIRCLE_3_ID, folderResponse1.getDataId());
        final FetchDataResponse readFolder1Response = bean.fetchData(readFolder1Request);
        assertTrue(readFolder1Response.isOk());
        assertEquals(1, readFolder1Response.getMetadata().size());
        assertEquals(dataResponse1.getDataId(), readFolder1Response.getMetadata().getFirst().getDataId());

        final FetchDataRequest readFolder2Request = prepareReadRequest(MEMBER_4, CIRCLE_3_ID, folderResponse2.getDataId());
        final FetchDataResponse readFolder2Response = bean.fetchData(readFolder2Request);
        assertTrue(readFolder2Response.isOk());
        assertEquals(1, readFolder2Response.getMetadata().size());
        assertEquals(dataResponse2.getDataId(), readFolder2Response.getMetadata().getFirst().getDataId());

        // Step 4, Move the data from folder 1 to folder 2.
        final ProcessDataRequest moveRequest = prepareUpdateRequest(MEMBER_4, CIRCLE_3_ID);
        moveRequest.setDataId(dataResponse1.getDataId());
        moveRequest.setFolderId(folderResponse2.getDataId());

        final ProcessDataResponse response = bean.processData(moveRequest);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("The name '" + dataName + "' provided is already being used in the given folder.", response.getReturnMessage());
    }

    @Test
    void testMoveDataToDifferentCircleWithAddRequest() {
        final ShareBean bean = prepareShareBean();
        final String folderName = "folder1";

        final ProcessDataRequest addFolderRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, folderName, 0);
        addFolderRequest.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse addFolderResponse = bean.processData(addFolderRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addFolderResponse.getReturnCode());
        assertEquals("The Folder '" + folderName + "' was successfully added to the Circle '" + CIRCLE_1 + "'.", addFolderResponse.getReturnMessage());
        assertNotNull(addFolderResponse.getDataId());

        final String dataName = "My Data";
        final ProcessDataRequest addDataRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, dataName, 512);
        final ProcessDataResponse addDataResponse = bean.processData(addDataRequest);
        assertEquals(ReturnCode.SUCCESS.getCode(), addDataResponse.getReturnCode());
        assertEquals("The Data Object '" + dataName + "' was successfully added to the Circle '" + CIRCLE_2 + "'.", addDataResponse.getReturnMessage());
        assertNotNull(addDataResponse.getDataId());

        final ProcessDataRequest moveDataRequest = prepareUpdateRequest(MEMBER_1, addDataResponse.getDataId());
        moveDataRequest.setFolderId(addFolderResponse.getDataId());

        final ProcessDataResponse response = bean.processData(moveDataRequest);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertEquals("Moving Data from one Circle to another is not permitted.", response.getReturnMessage());
    }

    /**
     * <p>See <a href="https://github.com/HaugrNet/eds/issues/57">Github</a>.</p>
     *
     * <p>From the stacktrace with a build using a snapshot from 2019-07-24:</p>
     * <pre>
     * Caused by: java.lang.NullPointerException
     *         at deployment.eds.war//ProcessDataService.processAddData(ProcessDataService.java:98)
     * </pre>
     *
     * <p>From the description, how it was caused: <i>It might happen when
     * adding a file and then again trying to add the same file with the
     * same id.</i></p>
     *
     * <p>The Python code to add the data is:</p>
     * <pre>
     * def add_file(url, login, pw, circle_id, blob, uid):
     *     data = dict(circleId=circle_id,
     *                 dataName=uid,
     *                 data=base64.b64encode(blob))
     *     response = _post(url, login, pw, 'data/addData', data)
     *     return response
     * </pre>
     *
     * <p>The tests that appear to fail:</p>
     * <pre>
     *     # ... upload file
     *     blob = 'ABC'
     *     uid = u'123'
     *     data = pyeds.add_file(
     *         URL, 'admin', 'admin', circle_id, blob, uid)
     *     assert data["returnCode"] == 200
     *     file_id = data.get('dataId')
     * </pre>
     */
    @Test
    void testBugReport57() {
        // It should be noted, that for a normal DB status, it was not possible
        // to replicate the error. Hence, this attempt to corrupt the database
        // before adding new data.
        final int deleted = entityManager
                .createQuery("delete from MetadataEntity where circle.id = :cid")
                .setParameter("cid", 1L)
                .executeUpdate();
        assertEquals(1, deleted);

        final ShareBean bean = prepareShareBean();
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "My Object", 1024);

        final ProcessDataResponse response = bean.processData(request);
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), response.getReturnCode());
        assertTrue(response.getReturnMessage().contains("No Parent could be found for the Circle"));
    }

    @Test
    void testTheStoneAdministratorWithoutTheTrusteeRightGetsTheAuthorizationAnswer() {
        final ShareBean bean = prepareShareBean();

        // An unknown Circle, a root add: the Trustee is checked before the
        // parent is looked for.
        final ProcessDataRequest unknown = prepareAddDataRequest(Constants.ADMIN_ACCOUNT, UUID.randomUUID().toString(), "Not Allowed", 16);
        final ProcessDataResponse unknownResponse = bean.processData(unknown);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), unknownResponse.getReturnCode(), unknownResponse.getReturnMessage());

        // A Circle which exists, and the Stone Administrator is no Trustee of.
        final ProcessDataRequest known = prepareAddDataRequest(Constants.ADMIN_ACCOUNT, CIRCLE_1_ID, "Not Allowed", 16);
        final ProcessDataResponse knownResponse = bean.processData(known);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), knownResponse.getReturnCode(), knownResponse.getReturnMessage());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private long contentRows(final String dataId) {
        return entityManager.createQuery("select count(d.id) from DataEntity d where d.metadata.externalId = :id", Long.class)
                .setParameter("id", dataId)
                .getSingleResult();
    }

    private static FetchDataRequest prepareReadRequest(final String account, final String circleId, final String dataId) {
        final FetchDataRequest dataRequest = prepareRequest(FetchDataRequest.class, account);
        dataRequest.setCircleId(circleId);
        dataRequest.setDataId(dataId);

        return dataRequest;
    }

    private static ProcessDataRequest prepareUpdateRequest(final String account, final String dataId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setDataId(dataId);

        return request;
    }

    private static ProcessDataRequest prepareCopyDataRequest(final String account, final String dataId, final String targetCircleId, final String targetFolderId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(Action.COPY);
        request.setDataId(dataId);
        request.setTargetCircleId(targetCircleId);
        request.setTargetFolderId(targetFolderId);

        return request;
    }

    private static ProcessDataRequest prepareDeleteRequest(final String account, final String dataId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(Action.DELETE);
        request.setDataId(dataId);

        return request;
    }
}
