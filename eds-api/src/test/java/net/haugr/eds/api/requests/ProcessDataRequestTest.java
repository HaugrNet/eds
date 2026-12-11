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
package net.haugr.eds.api.requests;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.TestUtilities;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class ProcessDataRequestTest {

    @Test
    void testClassFlow() {
        final String dataId = UUID.randomUUID().toString();
        final String circleId = UUID.randomUUID().toString();
        final String targetCircleId = UUID.randomUUID().toString();
        final String dataName = "Data Name";
        final String folderId = UUID.randomUUID().toString();
        final String targetFolderId = UUID.randomUUID().toString();
        final String typeName = "The Type";
        final byte[] data = { (byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5 };

        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.ADD);
        request.setDataId(dataId);
        request.setCircleId(circleId);
        request.setTargetCircleId(targetCircleId);
        request.setDataName(dataName);
        request.setFolderId(folderId);
        request.setTargetFolderId(targetFolderId);
        request.setTypeName(typeName);
        request.setData(data);
        final Map<String, String> errors = request.validate();

        assertTrue(errors.isEmpty());
        assertEquals(Constants.ADMIN_ACCOUNT, request.getAccountName());
        assertEquals(Constants.ADMIN_ACCOUNT, TestUtilities.convert(request.getCredential()));
        assertEquals(Action.ADD, request.getAction());
        assertEquals(dataId, request.getDataId());
        assertEquals(circleId, request.getCircleId());
        assertEquals(targetCircleId, request.getTargetCircleId());
        assertEquals(dataName, request.getDataName());
        assertEquals(folderId, request.getFolderId());
        assertEquals(targetFolderId, request.getTargetFolderId());
        assertEquals(typeName, request.getTypeName());
        assertArrayEquals(data, request.getData());
    }

    @Test
    void testEmptyClass() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAction(null);
        final Map<String, String> errors = request.validate();

        assertEquals(2, errors.size());
        assertEquals("The Session (Credential) is missing.", errors.get(Constants.FIELD_CREDENTIAL));
        assertEquals("No action has been provided.", errors.get(Constants.FIELD_ACTION));
    }

    @Test
    void testInvalidAction() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.PROCESS);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("Not supported Action has been provided.", errors.get(Constants.FIELD_ACTION));
    }

    @Test
    void testActionAdd() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setCircleId(UUID.randomUUID().toString());
        request.setFolderId(UUID.randomUUID().toString());
        request.setDataName("New Data");
        request.setTypeName("Data Type name");
        request.setAction(Action.ADD);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionAddFail() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setCircleId(null);
        request.setFolderId("Invalid folder Id");
        request.setAction(Action.ADD);

        final Map<String, String> errors = request.validate();
        assertEquals(3, errors.size());
        assertEquals("The Circle Id is missing or invalid.", errors.get(Constants.FIELD_CIRCLE_ID));
        assertEquals("The Folder Id is invalid.", errors.get(Constants.FIELD_FOLDER_ID));
    }

    @Test
    void testActionUpdate() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(UUID.randomUUID().toString());
        request.setFolderId(UUID.randomUUID().toString());
        request.setDataName("Updated Data Name");
        request.setAction(Action.UPDATE);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionUpdateFail() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(null);
        request.setFolderId("Invalid Folder Id");
        // The stored name may hold a client-encrypted name (E2E.md), so the
        // limit is MAX_DATA_NAME_LENGTH, not the 75 a person may type; a name
        // past it is still refused.
        request.setDataName("x".repeat(Constants.MAX_DATA_NAME_LENGTH + 1));
        request.setAction(Action.UPDATE);

        final Map<String, String> errors = request.validate();
        assertEquals(3, errors.size());
        assertEquals("The Data Id to update is missing or invalid.", errors.get(Constants.FIELD_DATA_ID));
        assertEquals("The Folder Id is invalid.", errors.get(Constants.FIELD_FOLDER_ID));
        assertEquals("The new name of the Data Object is invalid.", errors.get(Constants.FIELD_DATA_NAME));
    }

    @Test
    void testActionCopy() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(UUID.randomUUID().toString());
        request.setTargetCircleId(UUID.randomUUID().toString());
        request.setTargetFolderId(UUID.randomUUID().toString());
        request.setAction(Action.COPY);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionCopyFail() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(null);
        request.setAction(Action.COPY);

        final Map<String, String> errors = request.validate();
        assertEquals(2, errors.size());
        assertEquals("The Data Id to copy is missing or invalid.", errors.get(Constants.FIELD_DATA_ID));
        assertEquals("The target Circle Id is missing or invalid.", errors.get(Constants.FIELD_TARGET_CIRCLE_ID));
    }

    @Test
    void testActionMove() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(UUID.randomUUID().toString());
        request.setTargetCircleId(UUID.randomUUID().toString());
        request.setTargetFolderId(UUID.randomUUID().toString());
        request.setAction(Action.MOVE);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionMoveFail() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(null);
        request.setAction(Action.MOVE);

        final Map<String, String> errors = request.validate();
        assertEquals(2, errors.size());
        assertEquals("The Data Id to move is missing or invalid.", errors.get(Constants.FIELD_DATA_ID));
        assertEquals("The target Circle Id is missing or invalid.", errors.get(Constants.FIELD_TARGET_CIRCLE_ID));
    }

    @Test
    void testCopyAndMoveTakeAnOptionalNameWhichIsNotBlankOrTooLong() {
        for (final Action action : List.of(Action.COPY, Action.MOVE)) {
            final ProcessDataRequest request = new ProcessDataRequest();
            request.setAccountName(Constants.ADMIN_ACCOUNT);
            request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
            request.setDataId(UUID.randomUUID().toString());
            request.setTargetCircleId(UUID.randomUUID().toString());
            request.setAction(action);

            request.setDataName("A name of its own");
            assertTrue(request.validate().isEmpty(), action.name());
            request.setDataName("  padded  ");
            assertTrue(request.validate().isEmpty(), action.name());

            request.setDataName("   ");
            assertEquals(1, request.validate().size(), action.name() + " blank");
            assertTrue(request.validate().containsKey(Constants.FIELD_DATA_NAME));
            request.setDataName("x".repeat(Constants.MAX_DATA_NAME_LENGTH + 1));
            assertTrue(request.validate().containsKey(Constants.FIELD_DATA_NAME), action.name() + " too long");
        }
    }

    @Test
    void testActionDelete() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(UUID.randomUUID().toString());
        request.setAction(Action.DELETE);

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testActionDeleteFail() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setDataId(null);
        request.setAction(Action.DELETE);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The Data Id to delete is missing or invalid.", errors.get(Constants.FIELD_DATA_ID));
    }

    /** The stone stores the trimmed name, and trimming takes control characters too: nothing left is no name. */
    @Test
    void testANameWithNothingLeftWhenTrimmedIsInvalid() {
        for (final String name : new String[] { "\u0001", "\u0001\u0002\u001f", " \u0007 ", "  " }) {
            final ProcessDataRequest add = new ProcessDataRequest();
            add.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
            add.setCircleId(UUID.randomUUID().toString());
            add.setDataName(name);
            add.setAction(Action.ADD);
            assertEquals("The name of the new Data Object is invalid.", add.validate().get(Constants.FIELD_DATA_NAME), name);

            final ProcessDataRequest update = new ProcessDataRequest();
            update.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
            update.setDataId(UUID.randomUUID().toString());
            update.setDataName(name);
            update.setAction(Action.UPDATE);
            assertEquals("The new name of the Data Object is invalid.", update.validate().get(Constants.FIELD_DATA_NAME), name);
        }
        // Not giving a new name is fine, a name with a control character inside it is not.
        final ProcessDataRequest keep = new ProcessDataRequest();
        keep.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        keep.setDataId(UUID.randomUUID().toString());
        keep.setAction(Action.UPDATE);
        assertTrue(keep.validate().isEmpty());
        keep.setDataName("\u0001a\u0002");
        assertTrue(keep.validate().containsKey(Constants.FIELD_DATA_NAME));
        keep.setDataName("a b");
        assertTrue(keep.validate().isEmpty());
    }

    private static final String DOT_NAME_REFUSED = "A name must not start with a dot; names starting with a dot are kept for the stone.";

    private static ProcessDataRequest requestWithName(final Action action, final String name) {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setCircleId(UUID.randomUUID().toString());
        request.setDataId(UUID.randomUUID().toString());
        request.setTargetCircleId(UUID.randomUUID().toString());
        request.setDataName(name);
        request.setAction(action);

        return request;
    }

    /**
     * A name which starts with a dot, as it is stored (trimmed of every space
     * and control character around it), is refused for the four actions
     * which give a name. The inputs tell {@code trim}, {@code strip} and the
     * normalising apart: the stone stores what is left after the latter.
     */
    @Test
    void testANameStartingWithADotIsRefused() {
        final String[] names = { ".x", " .x", "\u00A0.x", "\u001F.x", "\t.x", "   .x", "\u2028.x", "\u202F.x", ".", "..", ".\u0441hat" };
        for (final Action action : new Action[] { Action.ADD, Action.UPDATE, Action.COPY, Action.MOVE }) {
            for (final String name : names) {
                assertEquals(DOT_NAME_REFUSED, requestWithName(action, name).validate().get(Constants.FIELD_DATA_NAME), action + " " + name);
            }
        }
    }

    /** Dots elsewhere in a name, and what looks like a dot but is none, are names as before; no name given keeps the old one. */
    @Test
    void testANameWithADotNotAtTheStartIsAccepted() {
        final String[] names = { "x.y", "a.b", "x.", "a.b.c", "x .y", "\u2026x", "\uFF0Ex", "\u2024x" };
        for (final Action action : new Action[] { Action.ADD, Action.UPDATE, Action.COPY, Action.MOVE }) {
            for (final String name : names) {
                assertTrue(requestWithName(action, name).validate().isEmpty(), action + " " + name);
            }
        }
        for (final Action action : new Action[] { Action.UPDATE, Action.COPY, Action.MOVE }) {
            assertTrue(requestWithName(action, null).validate().isEmpty(), action.toString());
        }
    }
}
