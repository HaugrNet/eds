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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.Test;

/**
 * <p>The second wave of authenticated rows: someone who can write the database
 * but has no MasterKey changes the due date of a Circle's rotation, a
 * feature's declaration, the state of a feature in a Circle, or what an entry
 * is (its author, its owner tag, its kind, its place, whether it is closed).
 * Each of these does it with SQL, after the same request worked with the honest
 * row, and is refused with the fixed answer of an integrity failure and counted;
 * nothing is changed by the refused request.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RowSealSecondWaveTest extends DatabaseSetup {

    private static final int INTEGRITY = ReturnCode.INTEGRITY_ERROR.getCode();
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "change": ["author"], "remove": ["author", "administrators"], "close": ["administrators"], "size": 100}
            }}""";
    private static final String ENTRY_ROW = "SELECT e.author, e.owner_tag FROM eds_entries e JOIN eds_metadata m ON m.id = e.metadata_id WHERE m.external_id = ?";
    private static final String ENTRY_WHERE = " WHERE metadata_id = (SELECT id FROM eds_metadata WHERE external_id = ?)";

    private void sql(final String statement, final Object... parameters) {
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, query.executeUpdate(), statement);
        entityManager.flush();
        entityManager.clear();
    }

    private void assertIntegrity(final EDSResponse response) {
        assertEquals(INTEGRITY, response.getReturnCode(), response.getReturnMessage());
        assertEquals(RecordIntegrityException.MESSAGE, response.getReturnMessage());
        entityManager.clear();
    }

    private FeatureBean features() {
        return new FeatureBean(entityManager, settings);
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    /** The stone offers the board, and circle1 has it on. */
    private FeatureBean on() {
        final FeatureBean features = features();
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        return features;
    }

    private static EntryRequest note(final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        return body;
    }

    private Entry add(final FeatureBean features, final String account, final String text) {
        final EntryResponse response = features.addEntry(session(account), CIRCLE_1_ID, BOARD, note(text));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getEntries().getFirst();
    }

    private static EntryRequest changed(final String text) {
        return note(text);
    }

    // -------------------------------------------------------------------------
    // The Circle: the date its Circle Secret is due to be rotated
    // -------------------------------------------------------------------------

    @Test
    void testTheDueDateOfARotationWhichWasChangedWithSqlIsRefused() {
        // Every request which unwraps the Circle Secret reads the Circle, to see whether its rotation is due.
        final FeatureBean features = on();
        add(features, MEMBER_2, "honest");
        // Honest: the due date was set when the Circle was made, and the seal was made with it.
        final String sealed = (String) entityManager.createNativeQuery("SELECT row_mac FROM eds_circles WHERE external_id = ?")
                .setParameter(1, CIRCLE_1_ID).getSingleResult();
        assertTrue(sealed.startsWith("1.1."));

        // A Trustee was removed: the stone made the Circle due now, as it does, through the entity.
        final CircleEntity circle = entityManager.createQuery("select c from CircleEntity c where c.externalId = :id", CircleEntity.class)
                .setParameter("id", CIRCLE_1_ID).getSingleResult();
        circle.setRotateCircleKeyDue(net.haugr.eds.api.common.Utilities.newDate().plusYears(10));
        entityManager.flush();
        entityManager.clear();
        add(features, MEMBER_2, "with a date");

        // The session is made before: a login of a Member of the Circle reads the Circle too, and fails with it.
        final byte[] token = session(MEMBER_2);
        final long failures = RowSealAlarm.failures();
        // An attacker takes the date away, or puts it far off.
        sql("UPDATE eds_circles SET rotate_circle_key_due = NULL WHERE external_id = ?", CIRCLE_1_ID);
        assertIntegrity(features.addEntry(token, CIRCLE_1_ID, BOARD, note("after the date was taken away")));

        sql("UPDATE eds_circles SET rotate_circle_key_due = DATEADD('YEAR', 50, CURRENT_TIMESTAMP) WHERE external_id = ?", CIRCLE_1_ID);
        assertIntegrity(features.addEntry(token, CIRCLE_1_ID, BOARD, note("after the date was put off")));
        assertEquals(failures + 2, RowSealAlarm.failures());
    }

    @Test
    void testTheSealOfACircleIsOfItsIdentity() {
        // The seal of one Circle on another: the identity is in it. And no seal at all fails.
        final String other = (String) entityManager.createNativeQuery("SELECT row_mac FROM eds_circles WHERE external_id = ?")
                .setParameter(1, CIRCLE_3_ID).getSingleResult();
        sql("UPDATE eds_circles SET row_mac = ? WHERE external_id = ?", other, CIRCLE_1_ID);

        assertThrowsIntegrity(() -> entityManager.createQuery("select c from CircleEntity c where c.externalId = :id", CircleEntity.class)
                .setParameter("id", CIRCLE_1_ID).getSingleResult());
        sql("UPDATE eds_circles SET row_mac = '' WHERE external_id = ?", CIRCLE_1_ID);
        assertThrowsIntegrity(() -> entityManager.createQuery("select c from CircleEntity c where c.externalId = :id", CircleEntity.class)
                .setParameter("id", CIRCLE_1_ID).getSingleResult());
    }

    @Test
    void testTheNameOfACircleIsNotCoveredSoItCanBeChangedByTheStone() {
        sql("UPDATE eds_circles SET name = 'Shown Name' WHERE external_id = ?", CIRCLE_1_ID);

        final CircleEntity circle = entityManager.createQuery("select c from CircleEntity c where c.externalId = :id", CircleEntity.class)
                .setParameter("id", CIRCLE_1_ID).getSingleResult();
        assertEquals("Shown Name", circle.getName());
        assertTrue(circle.isSealed());
    }

    private void assertThrowsIntegrity(final Runnable action) {
        try {
            action.run();
            throw new AssertionError("The row was not refused");
        } catch (RecordIntegrityException expected) {
            assertEquals(RecordIntegrityException.MESSAGE, expected.getMessage());
        } finally {
            entityManager.clear();
        }
    }

    // -------------------------------------------------------------------------
    // The feature and the feature of the Circle
    // -------------------------------------------------------------------------

    @Test
    void testADeclarationWhichWasRewrittenWithSqlIsRefused() {
        final FeatureBean features = on();
        add(features, MEMBER_2, "before");
        assertTrue(features.entries(session(MEMBER_2), CIRCLE_1_ID, BOARD, EntryQuery.all()).isOk());
        // Honest: a reader can't add a note.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.addEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, note("by a reader")).getReturnCode());

        // Who may add what is in the declaration: the attacker lets READ do what only WRITE did.
        sql("UPDATE eds_features SET declaration = REPLACE(declaration, '\"add\": \"WRITE\"', '\"add\": \"READ\"') WHERE name = ?", BOARD);

        assertIntegrity(features.addEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, note("by a reader")));
        assertIntegrity(features.entries(session(MEMBER_2), CIRCLE_1_ID, BOARD, EntryQuery.all()));
        assertIntegrity(features.features(session(MEMBER_2)));
        entityManager.clear();
        assertEquals(1L, ((Number) entityManager.createNativeQuery("SELECT COUNT(*) FROM eds_entries").getSingleResult()).longValue());
    }

    @Test
    void testTheVersionOfADeclarationIsSealedToo() {
        final FeatureBean features = on();
        assertTrue(features.features(session(MEMBER_2)).isOk());

        sql("UPDATE eds_features SET version = 2 WHERE name = ?", BOARD);

        assertIntegrity(features.features(session(MEMBER_2)));
    }

    @Test
    void testAFeatureWhichWasSwitchedOnWithSqlIsRefused() {
        final FeatureBean features = on();
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());
        // Honest: switched off, nothing is written.
        assertFalse(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note("while off")).isOk());

        sql("UPDATE eds_circle_features SET state = 'ON'");

        assertIntegrity(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note("switched on by SQL")));
        assertIntegrity(features.circleFeatures(session(MEMBER_1), CIRCLE_1_ID));
    }

    @Test
    void testAFeatureOfACircleWhichHasNoSealIsRefused() {
        final FeatureBean features = on();
        assertTrue(features.circleFeatures(session(MEMBER_1), CIRCLE_1_ID).isOk());

        sql("UPDATE eds_circle_features SET row_mac = ''");

        assertIntegrity(features.circleFeatures(session(MEMBER_1), CIRCLE_1_ID));
    }

    @Test
    void testTheNextPositionOfAFeatureIsNotSealedSoEntriesCanBeAdded() {
        final FeatureBean features = on();
        add(features, MEMBER_2, "one");
        add(features, MEMBER_2, "two");
        // Each entry took the next position of the feature, which isn't covered: the row of the feature still holds.
        final long next = ((Number) entityManager.createNativeQuery("SELECT next_position FROM eds_circle_features").getSingleResult()).longValue();
        assertTrue(next >= 3);
        assertTrue(features.circleFeatures(session(MEMBER_1), CIRCLE_1_ID).isOk());
    }

    // -------------------------------------------------------------------------
    // The entry: author, owner tag, kind, place, closed
    // -------------------------------------------------------------------------

    @Test
    void testTheAuthorAndTheOwnerTagOfAnotherEntryGiveNoAuthorship() {
        final FeatureBean features = on();
        final Entry admins = add(features, MEMBER_1, "by the administrator");
        final Entry members = add(features, MEMBER_2, "by a member");
        // Honest: only the author changes a note.
        assertFalse(features.changeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, members.getEntryId(), changed("not mine")).isOk());

        final List<?> row = entityManager.createNativeQuery(ENTRY_ROW).setParameter(1, admins.getEntryId()).getResultList();
        final Object[] stolen = (Object[]) row.getFirst();
        sql("UPDATE eds_entries SET author = ?, owner_tag = ?" + ENTRY_WHERE, stolen[0], stolen[1], members.getEntryId());

        final long failures = RowSealAlarm.failures();
        assertIntegrity(features.changeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, members.getEntryId(), changed("mine now")));
        assertIntegrity(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()));
        assertIntegrity(features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, members.getEntryId()));
        assertEquals(failures + 3, RowSealAlarm.failures());
        // The entry of the administrator is untouched, and so is the content of the other.
        assertEquals(2L, ((Number) entityManager.createNativeQuery("SELECT COUNT(*) FROM eds_entries").getSingleResult()).longValue());
    }

    @Test
    void testTheAuthorOfOneEntryGivenToAnotherDoesNotOpenEvenWithTheRowSealedAnew() {
        final FeatureBean features = on();
        final Entry first = add(features, MEMBER_1, "first");
        final Entry second = add(features, MEMBER_2, "second");
        final Object[] firstRow = (Object[]) entityManager.createNativeQuery(ENTRY_ROW).setParameter(1, first.getEntryId()).getResultList().getFirst();
        sql("UPDATE eds_entries SET author = ?" + ENTRY_WHERE, firstRow[0], second.getEntryId());
        // What only the MasterKey does: the seal of the row made anew. The author of the first entry is sealed to the first
        // entry, so it doesn't open as the author of the second: it is shown without one, and counted as a row which fails.
        final Long id = ((Number) entityManager.createNativeQuery("SELECT e.id FROM eds_entries e JOIN eds_metadata m ON m.id = e.metadata_id WHERE m.external_id = ?")
                .setParameter(1, second.getEntryId()).getSingleResult()).longValue();
        Seals.reseal(entityManager, EntryEntity.class, id);

        final long failures = RowSealAlarm.failures();
        final List<Entry> listed = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().oldestFirst(true)).getEntries();
        assertEquals(2, listed.size());
        assertEquals(MEMBER_1, listed.getFirst().getAccountName());
        assertNull(listed.get(1).getMemberId());
        assertNull(listed.get(1).getAccountName());
        assertTrue(RowSealAlarm.failures() >= failures + 1);
    }

    private static final String CLOSE = "UPDATE eds_entries SET closed = 1" + ENTRY_WHERE;
    private static final String MOVE = "UPDATE eds_entries SET position = position + 100" + ENTRY_WHERE;
    private static final String RENAME_KIND = "UPDATE eds_entries SET kind = 'pin'" + ENTRY_WHERE;
    private static final String RETAG = "UPDATE eds_entries SET owner_tag = 'x'" + ENTRY_WHERE;
    private static final String UNSEAL = "UPDATE eds_entries SET row_mac = ''" + ENTRY_WHERE;
    private static final String ABOUT = "UPDATE eds_entries SET about_id = id" + ENTRY_WHERE;
    private static final String RESTORE = "UPDATE eds_entries SET closed = ?, position = ?, kind = ?, owner_tag = ?, about_id = NULL, row_mac = ?" + ENTRY_WHERE;

    @Test
    void testWhatAnEntryIsCanNotBeChangedWithSql() {
        final FeatureBean features = on();
        final Entry note = add(features, MEMBER_2, "a note");
        assertTrue(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()).isOk());
        final Object[] honest = (Object[]) entityManager.createNativeQuery("SELECT e.closed, e.position, e.kind, e.owner_tag, e.row_mac FROM eds_entries e "
                + "JOIN eds_metadata m ON m.id = e.metadata_id WHERE m.external_id = ?").setParameter(1, note.getEntryId()).getResultList().getFirst();

        for (final String change : new String[] { CLOSE, MOVE, RENAME_KIND, RETAG, UNSEAL, ABOUT }) {
            sql(change, note.getEntryId());
            assertIntegrity(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()));
            assertIntegrity(features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), Boolean.FALSE));
            // Put back as it was, with the seal it had: the row is honest again.
            sql(RESTORE, honest[0], honest[1], honest[2], honest[3], honest[4], note.getEntryId());
            assertTrue(features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()).isOk(), change);
        }
    }

    @Test
    void testTheRowsOfTheFeaturesAreSealedWhenTheyAreWritten() {
        final FeatureBean features = on();
        add(features, MEMBER_2, "sealed when written");
        entityManager.flush();
        entityManager.clear();

        for (final String table : new String[] { "eds_features", "eds_circle_features", "eds_entries" }) {
            final String sealed = (String) entityManager.createNativeQuery("SELECT row_mac FROM " + table).getResultList().getFirst();
            assertTrue(sealed.startsWith("1.1."), table);
        }
    }
}
