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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The rows of a Circle are deleted with it, folders, Data Objects,
 * thumbnails and the folder and entries of a feature: the parent of a row is a
 * foreign key to a row of the same Circle, among them the root, which is its own
 * parent, and the database deletes them all in the one statement which deletes
 * the Circle. And a folder, or a Data Object with a thumbnail, is deleted on its
 * own only when nothing is left in it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class CircleDeleteWithContentTest extends DatabaseSetup {

    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";

    @Test
    void testACircleWithFoldersObjectsThumbnailsAndAFeatureCanBeDeleted() {
        final ShareBean bean = prepareShareBean();
        final ManagementBean management = prepareManagementBean();
        final String circleId = createCircle(management, "To be deleted");
        final String folder = add(bean, circleId, null, "Folder", Constants.FOLDER_TYPENAME);
        final String sub = add(bean, circleId, folder, "Sub", Constants.FOLDER_TYPENAME);
        final String file = add(bean, circleId, sub, "Deep.txt", Constants.DATA_TYPENAME);
        add(bean, circleId, folder, "Other.txt", Constants.DATA_TYPENAME);
        add(bean, circleId, null, "Top.txt", Constants.DATA_TYPENAME);
        assertTrue(bean.storeThumbnail(session(MEMBER_1), file, "image/png", new byte[] { 1, 2, 3 }).isOk());
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), circleId, BOARD, FeatureState.ON).isOk());
        final EntryRequest note = new EntryRequest();
        note.setKind("note");
        note.setContent(Base64.getEncoder().encodeToString("a note".getBytes(StandardCharsets.UTF_8)));
        assertTrue(features.addEntry(session(MEMBER_1), circleId, BOARD, note).isOk());
        // The root, three folders (one is the feature's), three objects, an entry and a thumbnail.
        assertEquals(9, count(Sql.COUNT_METADATA_OF_CIRCLE, circleId));
        assertTrue(count(Sql.COUNT_DATA_OF_CIRCLE, circleId) >= 5);
        final long rowsOfOthers = count(Sql.COUNT_METADATA_OF_OTHERS, circleId);

        final ProcessCircleRequest delete = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setCircleId(circleId);
        final ProcessCircleResponse deleted = management.processCircle(delete);

        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        assertEquals(0, count(Sql.COUNT_CIRCLE, circleId));
        assertEquals(rowsOfOthers, count(Sql.COUNT_METADATA), "Only the rows of the Circle went.");
        assertEquals(0, count(Sql.COUNT_ORPHAN_METADATA));
        assertEquals(0, count(Sql.COUNT_ORPHAN_DATA));
        assertEquals(0, count(Sql.COUNT_ORPHAN_PARTS));
    }

    @Test
    void testAFolderWithSomethingInItIsNotDeletedAndAnEmptyOneIs() {
        final ShareBean bean = prepareShareBean();
        final String folder = add(bean, CIRCLE_1_ID, null, "Full", Constants.FOLDER_TYPENAME);
        final String file = add(bean, CIRCLE_1_ID, folder, "In.txt", Constants.DATA_TYPENAME);

        assertEquals("The Folder cannot be removed as it is not empty.", delete(bean, folder).getReturnMessage());
        assertEquals(1, count(Sql.COUNT_FOLDER, folder));
        assertTrue(delete(bean, file).isOk());
        assertTrue(delete(bean, folder).isOk());
        assertEquals(0, count(Sql.COUNT_FULL_AND_IN));
    }

    @Test
    void testADataObjectWithAThumbnailIsDeletedWithIt() {
        final ShareBean bean = prepareShareBean();
        final String file = add(bean, CIRCLE_1_ID, null, "Shown.png", Constants.DATA_TYPENAME);
        assertTrue(bean.storeThumbnail(session(MEMBER_1), file, "image/png", new byte[] { 1, 2, 3 }).isOk());
        assertEquals(1, count(Sql.COUNT_CHILDREN_OF_FILE, file));

        assertTrue(delete(bean, file).isOk());

        assertEquals(0, count(Sql.COUNT_THUMBNAILS));
        assertEquals(0, count(Sql.COUNT_ORPHAN_METADATA));
    }

    private ProcessDataResponse delete(final ShareBean bean, final String dataId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.DELETE);
        request.setDataId(dataId);

        return bean.processData(request);
    }

    private String add(final ShareBean bean, final String circleId, final String folderId, final String name, final String typeName) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setFolderId(folderId);
        request.setDataName(name);
        request.setTypeName(typeName);
        if (Constants.DATA_TYPENAME.equals(typeName)) {
            request.setData(generateData(10));
        }
        final ProcessDataResponse response = bean.processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getDataId();
    }

    private String createCircle(final ManagementBean management, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = management.processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    /** The statements of the checks, a closed set of constants: the values are parameters. */
    private enum Sql {
        COUNT_METADATA_OF_CIRCLE, COUNT_DATA_OF_CIRCLE, COUNT_METADATA_OF_OTHERS, COUNT_CIRCLE, COUNT_METADATA, COUNT_ORPHAN_METADATA, COUNT_ORPHAN_DATA, COUNT_ORPHAN_PARTS, COUNT_FOLDER, COUNT_FULL_AND_IN, COUNT_CHILDREN_OF_FILE, COUNT_THUMBNAILS
    }

    private static String sql(final Sql statement) {
        return switch (statement) {
            case COUNT_METADATA_OF_CIRCLE -> "SELECT COUNT(*) FROM eds_metadata m JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id = ?";
            case COUNT_DATA_OF_CIRCLE -> "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id = ?";
            case COUNT_METADATA_OF_OTHERS -> "SELECT COUNT(*) FROM eds_metadata m JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id <> ?";
            case COUNT_CIRCLE -> "SELECT COUNT(*) FROM eds_circles WHERE external_id = ?";
            case COUNT_METADATA -> "SELECT COUNT(*) FROM eds_metadata";
            case COUNT_ORPHAN_METADATA -> "SELECT COUNT(*) FROM eds_metadata m LEFT JOIN eds_metadata p ON p.id = m.parent_id WHERE p.id IS NULL";
            case COUNT_ORPHAN_DATA -> "SELECT COUNT(*) FROM eds_data d LEFT JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.id IS NULL";
            case COUNT_ORPHAN_PARTS -> "SELECT COUNT(*) FROM eds_data_parts p LEFT JOIN eds_data d ON d.id = p.data_id WHERE d.id IS NULL";
            case COUNT_FOLDER -> "SELECT COUNT(*) FROM eds_metadata WHERE external_id = ?";
            case COUNT_FULL_AND_IN -> "SELECT COUNT(*) FROM eds_metadata WHERE name_lower IN ('full', 'in.txt')";
            case COUNT_CHILDREN_OF_FILE -> "SELECT COUNT(*) FROM eds_metadata m JOIN eds_metadata p ON p.id = m.parent_id WHERE p.external_id = ? AND m.id <> p.id";
            case COUNT_THUMBNAILS -> "SELECT COUNT(*) FROM eds_metadata m JOIN eds_datatypes t ON t.id = m.datatype_id WHERE t.datatype_name = 'thumbnail' OR m.name_lower = 'shown.png'";
        };
    }

    private long count(final Sql statement, final Object... parameters) {
        entityManager.flush();
        final jakarta.persistence.Query query = entityManager.createNativeQuery(sql(statement));
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        return ((Number) query.getSingleResult()).longValue();
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }
}
