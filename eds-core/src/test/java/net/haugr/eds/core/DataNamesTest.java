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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Metadata;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.Test;

/**
 * <p>The names of the Data Objects and folders are unique within their folder,
 * ignoring case, and the root folder of a Circle is a row like the others,
 * which is its own parent: so the root is never listed in itself, never
 * renamed or deleted, and every row has a parent which is a row.</p>
 *
 * <p>The races for a name, which the database decides, are in
 * {@code AbstractNameRaceTest}; here are the answers the checks give.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DataNamesTest extends DatabaseSetup {

    private static final String TAKEN = "Another record with the same name already exists.";
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";

    // =========================================================================
    // Names which differ by case only
    // =========================================================================

    @Test
    void testAddRefusesANameWhichDiffersByCaseOnly() {
        final ShareBean bean = prepareShareBean();
        assertTrue(add(bean, CIRCLE_1_ID, null, "Report.pdf", Constants.DATA_TYPENAME).isOk());

        for (final String name : List.of("report.pdf", "REPORT.PDF", "  rEpOrT.pDf  ")) {
            final ProcessDataResponse again = add(bean, CIRCLE_1_ID, null, name, Constants.DATA_TYPENAME);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), again.getReturnCode(), name);
            assertEquals(TAKEN, again.getReturnMessage());
        }
        // The same for a folder, and in another folder or Circle it is a free name.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(bean, CIRCLE_1_ID, null, "REPORT.pdf", Constants.FOLDER_TYPENAME).getReturnCode());
        final String folder = add(bean, CIRCLE_1_ID, null, "Folder", Constants.FOLDER_TYPENAME).getDataId();
        assertTrue(add(bean, CIRCLE_1_ID, folder, "report.pdf", Constants.DATA_TYPENAME).isOk());
        assertTrue(add(bean, CIRCLE_2_ID, null, "report.pdf", Constants.DATA_TYPENAME).isOk());
    }

    @Test
    void testRenameRefusesANameWhichDiffersByCaseOnly() {
        final ShareBean bean = prepareShareBean();
        add(bean, CIRCLE_1_ID, null, "Alpha", Constants.DATA_TYPENAME);
        final String beta = add(bean, CIRCLE_1_ID, null, "Beta", Constants.DATA_TYPENAME).getDataId();

        final ProcessDataResponse refused = update(bean, beta, "ALPHA", null);
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("The name 'ALPHA' provided is already being used in the given folder.", refused.getReturnMessage());

        // A new case of its own name is fine, and so is a free name.
        assertTrue(update(bean, beta, "BETA", null).isOk());
        assertTrue(update(bean, beta, "Gamma", null).isOk());
    }

    @Test
    void testCopyAndMoveRefuseANameWhichIsTakenInTheTarget() {
        final ShareBean bean = prepareShareBean();
        final String source = add(bean, CIRCLE_1_ID, null, "Source.txt", Constants.DATA_TYPENAME).getDataId();
        add(bean, CIRCLE_2_ID, null, "SOURCE.TXT", Constants.DATA_TYPENAME);

        for (final Action action : List.of(Action.COPY, Action.MOVE)) {
            final ProcessDataResponse refused = bean.processData(transfer(action, source, CIRCLE_2_ID, null));
            // The answer of ADD for the same name.
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode(), action.name());
            assertEquals(TAKEN, refused.getReturnMessage());
        }
        // Nothing was copied, and the source is where it was.
        assertEquals(1, count(Sql.COUNT_SOURCE_IN_2));
        assertEquals(1, count(Sql.COUNT_SOURCE_IN_1));

        // Into the same folder it came from: the name is taken, by itself.
        assertEquals(TAKEN, bean.processData(transfer(Action.COPY, source, CIRCLE_1_ID, null)).getReturnMessage());

        // A folder of the target is a free place for it, once.
        final String folder = add(bean, CIRCLE_2_ID, null, "Free", Constants.FOLDER_TYPENAME).getDataId();
        final ProcessDataResponse copied = bean.processData(transfer(Action.COPY, source, CIRCLE_2_ID, folder));
        assertTrue(copied.isOk(), copied.getReturnMessage());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.processData(transfer(Action.MOVE, source, CIRCLE_2_ID, folder)).getReturnCode());
    }

    /**
     * The way out of a name which is taken in the target: the request gives
     * the copy or the moved Data Object a name of its own, and the source keeps
     * its name.
     */
    @Test
    void testCopyAndMoveWithANameOfTheirOwnGetAwayFromATakenName() {
        final ShareBean bean = prepareShareBean();
        final String source = add(bean, CIRCLE_1_ID, null, "Source.txt", Constants.DATA_TYPENAME).getDataId();
        add(bean, CIRCLE_2_ID, null, "source.txt", Constants.DATA_TYPENAME);

        // Into the same folder it came from, under another name.
        final ProcessDataRequest sameFolder = transfer(Action.COPY, source, CIRCLE_1_ID, null);
        sameFolder.setDataName("  Source copy.txt  ");
        assertTrue(bean.processData(sameFolder).isOk());
        assertEquals(1, count(Sql.COUNT_SOURCE_COPY), "The name is trimmed.");

        // Into the other Circle, where the name is taken, and moved away from the source.
        final ProcessDataRequest copy = transfer(Action.COPY, source, CIRCLE_2_ID, null);
        copy.setDataName("Source in the other.txt");
        assertTrue(bean.processData(copy).isOk());
        final ProcessDataRequest move = transfer(Action.MOVE, source, CIRCLE_2_ID, null);
        move.setDataName("Moved.txt");
        final ProcessDataResponse moved = bean.processData(move);
        assertTrue(moved.isOk(), moved.getReturnMessage());
        assertEquals(0, count(Sql.COUNT_SOURCE_CASE_IN_1), "A move leaves nothing behind.");
        assertEquals(1, count(Sql.COUNT_MOVED_IN_2));

        // A name of their own which is taken is refused like any other.
        final ProcessDataRequest taken = transfer(Action.COPY, moved.getDataId(), CIRCLE_2_ID, null);
        taken.setDataName("SOURCE.TXT");
        assertEquals(TAKEN, bean.processData(taken).getReturnMessage());
    }

    @Test
    void testAMoveToAFolderRefusesANameWhichIsTakenThere() {
        final ShareBean bean = prepareShareBean();
        final String folder = add(bean, CIRCLE_1_ID, null, "Target", Constants.FOLDER_TYPENAME).getDataId();
        add(bean, CIRCLE_1_ID, folder, "File.txt", Constants.DATA_TYPENAME);
        final String file = add(bean, CIRCLE_1_ID, null, "FILE.TXT", Constants.DATA_TYPENAME).getDataId();

        final ProcessDataResponse refused = update(bean, file, null, folder);

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("The name 'FILE.TXT' provided is already being used in the given folder.", refused.getReturnMessage());
    }

    /** A name which starts with a dot is refused in a request; one which the store holds from before still blocks the feature of that name. */
    @Test
    void testADotNameFromBeforeStillBlocksTheSwitchOnOfTheFeature() {
        final ShareBean bean = prepareShareBean();
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(bean, CIRCLE_1_ID, null, ".BOARD", Constants.FOLDER_TYPENAME).getReturnCode());
        // A store which has the name from before the rule (no migration): made with SQL, as a request can't.
        storeUnderName(add(bean, CIRCLE_1_ID, null, "Board folder", Constants.FOLDER_TYPENAME).getDataId(), ".BOARD");
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());

        final CircleFeatureResponse refused = features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode());
        assertTrue(refused.getReturnMessage().contains("'.board' already"), refused.getReturnMessage());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(bean, CIRCLE_1_ID, null, ".Board", Constants.FOLDER_TYPENAME).getReturnCode());
        // In another Circle, it can be switched on.
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_2_ID, BOARD, FeatureState.ON).isOk());
        assertEquals(1, count(Sql.COUNT_BOARD_IN_2));
    }

    /**
     * Regression guard, which also passes without the rule (it is no proof of
     * it): a Data Object which the store holds under a dot name can still be
     * moved and have its content changed without a new name, and renamed to a name
     * without a dot.
     */
    @Test
    void testGuardADataObjectWithADotNameFromBeforeCanStillBeMovedChangedAndRenamed() {
        final ShareBean bean = prepareShareBean();
        final String folder = add(bean, CIRCLE_1_ID, null, "Target", Constants.FOLDER_TYPENAME).getDataId();
        final String file = add(bean, CIRCLE_1_ID, null, "old", Constants.DATA_TYPENAME).getDataId();
        storeUnderName(file, ".old");

        assertTrue(update(bean, file, null, folder).isOk());
        final ProcessDataRequest content = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        content.setAction(Action.UPDATE);
        content.setDataId(file);
        content.setData(generateData(20));
        assertTrue(prepareShareBean().processData(content).isOk());
        assertEquals(1, count(Sql.COUNT_NAME_DOT_OLD));
        assertTrue(update(bean, file, "older", null).isOk());
        assertEquals(0, count(Sql.COUNT_NAME_DOT_OLD));
    }

    // =========================================================================
    // Names with spaces which look the same
    // =========================================================================

    @Test
    void testALabelIsStoredWithPlainSpacesAndFoundByEitherSpelling() {
        final ShareBean bean = prepareShareBean();
        // A screenshot of a Mac has a narrow no-break space before AM.
        final ProcessDataResponse added = add(bean, CIRCLE_1_ID, null, "Screenshot 10.00\u202FAM", Constants.DATA_TYPENAME);
        assertTrue(added.isOk(), added.getReturnMessage());
        assertEquals(1, count(Sql.COUNT_SCREENSHOT));

        for (final String name : List.of("Screenshot 10.00 AM", "screenshot 10.00\u00A0\u00A0AM", "Screenshot\u3000 10.00 AM")) {
            final ProcessDataResponse again = add(bean, CIRCLE_1_ID, null, name, Constants.DATA_TYPENAME);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), again.getReturnCode(), name);
            final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
            // The lookup is by the exact name, as it always was; the spelling of the spaces is what changes.
            fetch.setDataName(name.replace("screenshot", "Screenshot"));
            final FetchDataResponse found = prepareShareBean().fetchData(fetch);
            assertEquals(ReturnCode.SUCCESS.getCode(), found.getReturnCode(), name);
        }
        // A rename to another spelling of a taken name is refused, and a rename keeps one plain space.
        final String other = add(bean, CIRCLE_1_ID, null, "Other", Constants.DATA_TYPENAME).getDataId();
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), update(bean, other, "Screenshot\u00A010.00 AM", null).getReturnCode());
        assertTrue(update(bean, other, "Two\u00A0\u00A0words", null).isOk());
        assertEquals(1, count(Sql.COUNT_TWO_WORDS));
    }

    @Test
    void testALineBreakInsideANameIsRefusedNotTurnedIntoASpace() {
        final ShareBean bean = prepareShareBean();

        for (final String name : List.of("a\nb", "a\tb", "a\u2028b")) {
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(bean, CIRCLE_1_ID, null, name, Constants.DATA_TYPENAME).getReturnCode(), name);
        }
        assertEquals(0, count(Sql.COUNT_NAME_A_B));
    }

    @Test
    void testARenameToADotNameWithASpaceBeforeItIsRefused() {
        final ShareBean bean = prepareShareBean();
        final String file = add(bean, CIRCLE_1_ID, null, "plain", Constants.DATA_TYPENAME).getDataId();

        // The no-break space is not trimmed by String.trim, but it is by the name which is stored.
        for (final String name : List.of("\u00A0.board", ".BOARD\u202F", "\u00A0.x", "\u001F.x", "\t.x", "   .x")) {
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), update(bean, file, name, null).getReturnCode(), name);
        }
        assertEquals(0, count(Sql.COUNT_BOARD_IN_1));
    }

    /** The name folds as a whole, not as English: a sharp s is two s, a dotless i is an i (which a label shares with an account name). */
    @Test
    void testALabelWhichFoldsToATakenLabelIsTaken() {
        final ShareBean bean = prepareShareBean();
        for (final String[] pair : new String[][] {{"Ma\u00DFe.txt", "Masse.txt"}, {"Ma\u00DFe2.txt", "MASSE2.TXT"}, {"Ma\u00DFe3.txt", "ma\u1E9Ee3.txt"},
                {"K\u0131rm\u0131z\u0131", "Kirmizi"}, {"\u0131s\u0131", "isi"}, {"\uFB01sh", "FISH"}, {"\u0130stanbul", "istanbul"}}) {
            assertTrue(add(bean, CIRCLE_1_ID, null, pair[0], Constants.DATA_TYPENAME).isOk(), pair[0]);
            final ProcessDataResponse again = add(bean, CIRCLE_1_ID, null, pair[1], Constants.DATA_TYPENAME);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), again.getReturnCode(), pair[1]);
            assertEquals(TAKEN, again.getReturnMessage(), pair[1]);
        }
        // A label has no skeleton: names which only look the same are different files.
        assertTrue(add(bean, CIRCLE_1_ID, null, "alice.txt", Constants.DATA_TYPENAME).isOk());
        assertTrue(add(bean, CIRCLE_1_ID, null, "\u0430lice.txt", Constants.DATA_TYPENAME).isOk());
    }

    /** A name which starts with a dot is refused however it is spelled, so no user's name can meet the name of a feature folder. */
    @Test
    void testADotNameInAnySpellingIsRefused() {
        final ShareBean bean = prepareShareBean();
        final String file = add(bean, CIRCLE_1_ID, null, "plain", Constants.DATA_TYPENAME).getDataId();

        for (final String name : List.of(".\u212Aiosk", ".k\u0131osk", ".KIOSK", ".\u0441hat")) {
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), update(bean, file, name, null).getReturnCode(), name);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(bean, CIRCLE_1_ID, null, name, Constants.FOLDER_TYPENAME).getReturnCode(), name);
        }
    }

    // =========================================================================
    // Names which are empty
    // =========================================================================

    @Test
    void testAnAddedNameWithNothingButControlCharactersIsRefused() {
        final ShareBean bean = prepareShareBean();

        for (final String name : List.of("\u0001", "\u0001\u0002\u001f", " \t\u0000 ", " \u0007")) {
            final ProcessDataResponse refused = add(bean, CIRCLE_1_ID, null, name, Constants.DATA_TYPENAME);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), name);
        }
        assertEquals(0, count(Sql.COUNT_EMPTY_NAMES));
        // A control character inside a name is refused as well: no name holds one.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(bean, CIRCLE_1_ID, null, "\u0001a\u0002", Constants.DATA_TYPENAME).getReturnCode());
        assertEquals(0, count(Sql.COUNT_NAME_A));
    }

    @Test
    void testARenameToABlankNameIsRefused() {
        final ShareBean bean = prepareShareBean();
        final String file = add(bean, CIRCLE_1_ID, null, "Named", Constants.DATA_TYPENAME).getDataId();

        for (final String name : List.of("", "   ", "\t", "\u0001\u0002")) {
            final ProcessDataResponse refused = update(bean, file, name, null);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), name);
        }
        assertEquals(1, count(Sql.COUNT_NAME_NAMED));
        assertEquals(0, count(Sql.COUNT_EMPTY_NAMES));
    }

    // =========================================================================
    // The root folder
    // =========================================================================

    @Test
    void testTheRootOfACircleIsItsOwnParent() {
        final MetadataEntity root = rootOf(CIRCLE_1_ID);

        assertEquals(root.getId(), root.getParentId());
        assertTrue(root.isRoot());
        assertEquals("/", root.getName());
        assertEquals("/", root.getNameLower());
        // A Circle which is made gets a root which is its own parent as well.
        final String circleId = createCircle("A new Circle");
        final MetadataEntity made = rootOf(circleId);
        assertEquals(made.getId(), made.getParentId());
        assertNotEquals(root.getId(), made.getId());
    }

    @Test
    void testTheRootCanNeitherBeDeletedNorRenamed() {
        final ShareBean bean = prepareShareBean();
        final String rootId = rootOf(CIRCLE_1_ID).getExternalId();

        // Whatever the trust: the Circle's administrator, and a Member with WRITE.
        for (final String account : List.of(MEMBER_1, MEMBER_2)) {
            final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, account);
            delete.setAction(Action.DELETE);
            delete.setDataId(rootId);
            final ProcessDataResponse deleted = bean.processData(delete);
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), deleted.getReturnCode(), account);
            assertEquals("The root folder of a Circle can't be renamed or deleted.", deleted.getReturnMessage());

            final ProcessDataResponse renamed = update(bean, rootId, "Renamed", null, account);
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), renamed.getReturnCode(), account);
        }
        assertEquals(1, count(Sql.COUNT_ROOT_NAMED_SLASH, rootId));
        // Adding to the root works as before.
        assertTrue(add(bean, CIRCLE_1_ID, null, "Still works", Constants.DATA_TYPENAME).isOk());
    }

    @Test
    void testTheRootIsNotListedInItself() {
        final ShareBean bean = prepareShareBean();
        add(bean, CIRCLE_1_ID, null, "Listed", Constants.DATA_TYPENAME);
        add(bean, CIRCLE_1_ID, null, "Folder", Constants.FOLDER_TYPENAME);
        final String root = rootOf(CIRCLE_1_ID).getExternalId();

        for (final boolean hidden : List.of(false, true)) {
            final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
            request.setCircleId(CIRCLE_1_ID);
            request.setIncludeHidden(hidden);
            final FetchDataResponse listed = bean.fetchData(request);

            assertTrue(listed.isOk(), listed.getReturnMessage());
            final List<String> names = listed.getMetadata().stream().map(Metadata::getDataName).toList();
            assertEquals(List.of("Folder", "Listed"), names.stream().sorted().toList());
            assertFalse(names.contains("/"));
            assertEquals(2, listed.getRecords());
            assertTrue(listed.getMetadata().stream().allMatch(metadata -> root.equals(metadata.getFolderId())));
        }
        // An empty Circle has nothing in its root, and the root can be asked for by its ID.
        final FetchDataRequest empty = prepareRequest(FetchDataRequest.class, MEMBER_1);
        empty.setCircleId(CIRCLE_3_ID);
        assertEquals(0, prepareShareBean().fetchData(empty).getRecords());
        assertEquals(0, count(Sql.COUNT_FOLDER_PARENTS_IN_3));
    }

    @Test
    void testTheNameOfTheRootIsTakenInItself() {
        // "/" is a name in the root, held by the root itself.
        final ProcessDataResponse refused = add(prepareShareBean(), CIRCLE_1_ID, null, "/", Constants.FOLDER_TYPENAME);

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode());
    }

    // =========================================================================
    // Every row has a parent which is a row
    // =========================================================================

    @Test
    void testEveryRowHasAParentWhichIsARowAfterABroadScenario() {
        final ShareBean bean = prepareShareBean();
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        final EntryRequest note = new EntryRequest();
        note.setKind("note");
        note.setContent(Base64.getEncoder().encodeToString("a note".getBytes(StandardCharsets.UTF_8)));
        assertTrue(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note).isOk());

        final String folder = add(bean, CIRCLE_1_ID, null, "Docs", Constants.FOLDER_TYPENAME).getDataId();
        final String sub = add(bean, CIRCLE_1_ID, folder, "Sub", Constants.FOLDER_TYPENAME).getDataId();
        final String file = add(bean, CIRCLE_1_ID, sub, "Deep.txt", Constants.DATA_TYPENAME).getDataId();
        final String other = add(bean, CIRCLE_1_ID, null, "Other.txt", Constants.DATA_TYPENAME).getDataId();
        assertTrue(update(bean, other, "Moved.txt", folder).isOk());
        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        copy.setAction(Action.COPY);
        copy.setDataId(file);
        copy.setTargetCircleId(CIRCLE_2_ID);
        final ProcessDataResponse copied = prepareShareBean().processData(copy);
        assertTrue(copied.isOk(), copied.getReturnMessage());
        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(other);
        move.setTargetCircleId(CIRCLE_2_ID);
        final ProcessDataResponse moved = prepareShareBean().processData(move);
        assertTrue(moved.isOk(), moved.getReturnMessage());
        assertTrue(bean.storeThumbnail(session(MEMBER_1), file, "image/png", new byte[] { 1, 2, 3 }).isOk());
        assertNotNull(createCircle("Another Circle"));

        assertEquals(0, count(Sql.COUNT_ORPHANS),
                "Every row of eds_metadata has a parent which is a row, and none has NULL.");
        assertTrue(count(Sql.COUNT_CHILDREN_ROWS) > 6, "Folders, files, thumbnails and the folders of features are there.");
        // Thumbnails have the Data Object they show for parent, the others a folder of their own Circle.
        assertEquals(0, count(Sql.COUNT_PARENT_OF_OTHER_CIRCLE));
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private ProcessDataResponse add(final ShareBean bean, final String circleId, final String folderId, final String name, final String typeName) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setFolderId(folderId);
        request.setDataName(name);
        request.setTypeName(typeName);
        if (Constants.DATA_TYPENAME.equals(typeName)) {
            request.setData(generateData(10));
        }

        return bean.processData(request);
    }

    private ProcessDataResponse update(final ShareBean bean, final String dataId, final String name, final String folderId) {
        return update(bean, dataId, name, folderId, MEMBER_1);
    }

    private ProcessDataResponse update(final ShareBean bean, final String dataId, final String name, final String folderId, final String account) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setDataId(dataId);
        request.setDataName(name);
        request.setFolderId(folderId);

        return bean.processData(request);
    }

    private static ProcessDataRequest transfer(final Action action, final String dataId, final String circleId, final String folderId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(dataId);
        request.setTargetCircleId(circleId);
        request.setTargetFolderId(folderId);

        return request;
    }

    private String createCircle(final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = prepareManagementBean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    /** Gives a stored Data Object another name, as the store of a stone from before the rule has it, and seals the row again. */
    private void storeUnderName(final String dataId, final String name) {
        final long id = ((Number) entityManager.createNativeQuery("SELECT id FROM eds_metadata WHERE external_id = ?").setParameter(1, dataId).getSingleResult()).longValue();
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_metadata SET name = ?, name_lower = ? WHERE id = ?")
                .setParameter(1, name).setParameter(2, CaseFolding.of(name)).setParameter(3, id).executeUpdate());
        Seals.reseal(entityManager, MetadataEntity.class, id);
    }

    private MetadataEntity rootOf(final String circleId) {
        return entityManager.createQuery("select m from MetadataEntity m where m.circle.externalId = :circle and m.name = '/' and m.parentId = m.id", MetadataEntity.class)
                .setParameter("circle", circleId)
                .getSingleResult();
    }

    /** The statements of the checks, a closed set of constants: the values are parameters. */
    private enum Sql {
        COUNT_SOURCE_IN_2, COUNT_SOURCE_IN_1,
        COUNT_SOURCE_COPY, COUNT_SOURCE_CASE_IN_1,
        COUNT_MOVED_IN_2, COUNT_BOARD_IN_2, COUNT_BOARD_IN_1, COUNT_SCREENSHOT, COUNT_TWO_WORDS, COUNT_NAME_A_B,
        COUNT_EMPTY_NAMES, COUNT_NAME_A,
        COUNT_NAME_NAMED, COUNT_NAME_DOT_OLD, COUNT_ROOT_NAMED_SLASH,
        COUNT_FOLDER_PARENTS_IN_3, COUNT_ORPHANS,
        COUNT_CHILDREN_ROWS, COUNT_PARENT_OF_OTHER_CIRCLE
    }

    private static String sql(final Sql statement) {
        return switch (statement) {
            case COUNT_SOURCE_IN_2 -> "SELECT COUNT(*) FROM eds_metadata WHERE name_lower = 'source.txt' AND circle_id = 2";
            case COUNT_SOURCE_IN_1 -> "SELECT COUNT(*) FROM eds_metadata WHERE name_lower = 'source.txt' AND circle_id = 1";
            case COUNT_SOURCE_COPY -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'Source copy.txt' AND circle_id = 1";
            case COUNT_SOURCE_CASE_IN_1 -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'Source.txt' AND circle_id = 1";
            case COUNT_MOVED_IN_2 -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'Moved.txt' AND circle_id = 2";
            case COUNT_BOARD_IN_2 -> "SELECT COUNT(*) FROM eds_metadata WHERE name_lower = '.board' AND circle_id = 2";
            case COUNT_BOARD_IN_1 -> "SELECT COUNT(*) FROM eds_metadata WHERE name_lower = '.board' AND circle_id = 1";
            case COUNT_SCREENSHOT -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'Screenshot 10.00 AM'";
            case COUNT_TWO_WORDS -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'Two words'";
            case COUNT_NAME_A_B -> "SELECT COUNT(*) FROM eds_metadata WHERE name_lower LIKE 'a_b'";
            case COUNT_EMPTY_NAMES -> "SELECT COUNT(*) FROM eds_metadata WHERE name_lower = ''";
            case COUNT_NAME_A -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'a'";
            case COUNT_NAME_NAMED -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'Named'";
            case COUNT_NAME_DOT_OLD -> "SELECT COUNT(*) FROM eds_metadata WHERE name = '.old'";
            case COUNT_ROOT_NAMED_SLASH -> "SELECT COUNT(*) FROM eds_metadata WHERE external_id = ? AND name = '/'";
            case COUNT_FOLDER_PARENTS_IN_3 -> "SELECT COUNT(*) FROM eds_metadata m WHERE m.parent_id = m.id AND m.circle_id = 3 AND m.name <> '/'";
            case COUNT_ORPHANS -> "SELECT COUNT(*) FROM eds_metadata m LEFT JOIN eds_metadata p ON p.id = m.parent_id WHERE p.id IS NULL";
            case COUNT_CHILDREN_ROWS -> "SELECT COUNT(*) FROM eds_metadata WHERE parent_id <> id";
            case COUNT_PARENT_OF_OTHER_CIRCLE -> "SELECT COUNT(*) FROM eds_metadata m JOIN eds_metadata p ON p.id = m.parent_id WHERE p.circle_id <> m.circle_id";
        };
    }

    private long count(final Sql statement, final Object... parameters) {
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
