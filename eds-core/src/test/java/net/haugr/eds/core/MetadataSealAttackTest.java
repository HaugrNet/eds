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

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.setup.DatabaseSetup;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * <p>Someone who can write to the database but doesn't hold the MasterKey
 * changes where a Data Object is, what it is or the ID by which clients name it
 * with SQL. Each of these tests does it to an object which was made by a
 * request, and the next request which loads the row is refused with the fixed
 * answer of an integrity failure, and counted.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MetadataSealAttackTest extends DatabaseSetup {

    private static final int INTEGRITY = ReturnCode.INTEGRITY_ERROR.getCode();
    private static final String SET_CIRCLE = "UPDATE eds_metadata SET circle_id = 2 WHERE external_id = ?";
    private static final String SET_SEAL = "UPDATE eds_metadata SET row_mac = ? WHERE external_id = ?";
    private static final String A_FILE = "a file";

    private void sql(final String statement, final Object... parameters) {
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, query.executeUpdate(), statement);
        entityManager.clear();
    }

    private String text(final String statement, final Object... parameters) {
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        return (String) query.getSingleResult();
    }

    private long number(final String statement) {
        return ((Number) entityManager.createNativeQuery(statement).getSingleResult()).longValue();
    }

    private void assertIntegrity(final EDSResponse response) {
        assertEquals(INTEGRITY, response.getReturnCode(), response.getReturnMessage());
        assertEquals(RecordIntegrityException.MESSAGE, response.getReturnMessage());
        entityManager.clear();
    }

    private String add(final String name, final String typeName) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_2, CIRCLE_1_ID, name, 16);
        request.setTypeName(typeName);
        if (Constants.FOLDER_TYPENAME.equals(typeName)) {
            request.setData(null);
        }
        final ProcessDataResponse response = prepareShareBean().processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        entityManager.clear();
        return response.getDataId();
    }

    private EDSResponse fetch(final String dataId) {
        return fetch(CIRCLE_1_ID, dataId);
    }

    private EDSResponse fetch(final String circleId, final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_2);
        request.setCircleId(circleId);
        request.setDataId(dataId);
        return prepareShareBean().fetchData(request);
    }

    private EDSResponse list() {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_2);
        request.setCircleId(CIRCLE_1_ID);
        return prepareShareBean().fetchData(request);
    }

    @Test
    void testADataObjectCanNotBeMovedToAnotherCircleWithSql() {
        final String dataId = add(A_FILE, Constants.DATA_TYPENAME);
        final long contents = number("SELECT MAX(id) FROM eds_data");
        sql(SET_CIRCLE, dataId);
        final long failures = RowSealAlarm.failures();

        // The member belongs to both Circles, and the object is now asked for in the one the row says it is in.
        assertIntegrity(fetch(CIRCLE_2_ID, dataId));
        // The content is not replaced with what is sealed by the secret of the other Circle.
        final ProcessDataRequest replace = prepareRequest(ProcessDataRequest.class, MEMBER_2);
        replace.setAction(Action.UPDATE);
        replace.setCircleId(CIRCLE_2_ID);
        replace.setDataId(dataId);
        replace.setData(generateData(32));
        assertIntegrity(prepareShareBean().processData(replace));
        assertEquals(contents, number("SELECT MAX(id) FROM eds_data"));
        assertTrue(RowSealAlarm.failures() >= failures + 2);
    }

    @Test
    void testADataObjectCanNotBeMovedToAnotherFolderWithSql() {
        final String folderId = add("docs", Constants.FOLDER_TYPENAME);
        final String dataId = add(A_FILE, Constants.DATA_TYPENAME);
        sql("UPDATE eds_metadata SET parent_id = (SELECT id FROM eds_metadata WHERE external_id = ?) WHERE external_id = ?", folderId, dataId);

        assertIntegrity(fetch(folderId));
    }

    @Test
    void testTheTypeOfADataObjectCanNotBeChangedWithSql() {
        for (final int type : new int[] { 1, 3 }) {
            final String dataId = add(A_FILE + type, Constants.DATA_TYPENAME);
            sql("UPDATE eds_metadata SET datatype_id = " + type + " WHERE external_id = ?", dataId);

            assertIntegrity(fetch(dataId));
        }
    }

    @Test
    void testTheExternalIdOfADataObjectCanNotBeChangedWithSql() {
        final String dataId = add(A_FILE, Constants.DATA_TYPENAME);
        final String free = UUID.randomUUID().toString();
        sql("UPDATE eds_metadata SET external_id = ? WHERE external_id = ?", free, dataId);

        assertIntegrity(fetch(free));
    }

    @Test
    void testTheExternalIdsOfTwoDataObjectsCanNotBeExchangedWithSql() {
        final String first = add(A_FILE, Constants.DATA_TYPENAME);
        final String second = add("another file", Constants.DATA_TYPENAME);
        assertTrue(list().isOk());
        sql("UPDATE eds_metadata SET external_id = 'parked' WHERE external_id = ?", first);
        sql("UPDATE eds_metadata SET external_id = ? WHERE external_id = ?", first, second);
        sql("UPDATE eds_metadata SET external_id = ? WHERE external_id = 'parked'", second);

        assertIntegrity(list());
    }

    @Test
    void testARowWithoutItsSealOrWithTheSealOfAnotherRowIsRefused() {
        final String dataId = add(A_FILE, Constants.DATA_TYPENAME);
        final String other = add("another file", Constants.DATA_TYPENAME);
        final String otherSeal = text("SELECT row_mac FROM eds_metadata WHERE external_id = ?", other);
        final String rootSeal = text("SELECT row_mac FROM eds_metadata WHERE circle_id = 1 AND parent_id = id");
        for (final String seal : new String[] { "", otherSeal, rootSeal, "1.AAAA" }) {
            sql(SET_SEAL, seal, dataId);

            assertIntegrity(fetch(dataId));
        }
    }

    /** What a fetch tells of the folder and of the thumbnail comes from their rows, which have seals of their own. */
    @Test
    void testAFetchRefusesTheChangedRowOfItsFolderAndOfItsThumbnail() {
        final String folderId = add("docs", Constants.FOLDER_TYPENAME);
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_2, CIRCLE_1_ID, A_FILE, 16);
        request.setFolderId(folderId);
        final String dataId = prepareShareBean().processData(request).getDataId();
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        login.setAction(Action.LOGIN);
        final byte[] session = prepareManagementBean().processMember(login).getSession();
        final String thumbnailId = prepareShareBean().storeThumbnail(session, dataId, "image/png", generateData(16)).getDataId();
        entityManager.clear();
        assertTrue(fetch(dataId).isOk());
        entityManager.clear();

        for (final String changed : new String[] { folderId, thumbnailId }) {
            final String seal = text("SELECT row_mac FROM eds_metadata WHERE external_id = ?", changed);
            sql(SET_SEAL, "", changed);
            assertIntegrity(fetch(dataId));
            sql(SET_SEAL, seal, changed);
        }
        assertTrue(fetch(dataId).isOk());
    }
}
