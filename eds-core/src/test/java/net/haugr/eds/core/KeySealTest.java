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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.TreeSet;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/**
 * <p>The key rows of a Circle (R9-CRYPTO-1) are sealed, so a row which a writer without the MasterKey put in or
 * changed with SQL fails when it is loaded, and the rotation which is due is never told "nothing to do" because
 * of it. Each test is a criterion of the ticket, named in its comment.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class KeySealTest extends RotationFixture {

    private static final String CHANGE_ALGORITHM = "UPDATE eds_keys SET algorithm = 'PBE_GCM_256' WHERE id = ?";
    private static final String CHANGE_STATUS = "UPDATE eds_keys SET status = 'RETIRING' WHERE id = ?";
    private static final String MOVE_ROW = "UPDATE eds_keys SET circle_id = ? WHERE id = ?";
    private static final String DELETE_ROW = "DELETE FROM eds_keys WHERE id = ?";
    private static final String REPLAY_ROW =
            "INSERT INTO eds_keys (id, circle_id, algorithm, status, row_mac) VALUES (?, ?, ?, ?, ?)";
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "remove": ["author", "administrators"], "leave": "remove", "size": 100}
            }}""";

    /** Criterion 1: a row put in by SQL, ACTIVE or RETIRING, in a Circle whose rotation is due. */
    @ParameterizedTest
    @ValueSource(strings = { "ACTIVE", "RETIRING" })
    void testAKeyRowPutInBySqlFailsTheBeginAndIsCounted(final String status) {
        final String room = room("testAKeyRowPutInBySqlFailsTheBeginAndIsCounted " + status);
        final CircleRotations.Handoff handoff = due(room);
        final long before = activeKey(room).getId();
        final long rows = keyRows(internalId(room));
        insertKeyRow(internalId(room), Status.valueOf(status));
        final long failures = RowSealAlarm.failures();
        final RotationManager manager = new RotationManager(mine, entityManager, null);

        assertThrows(RecordIntegrityException.class, () -> manager.begin(handoff));

        assertEquals(failures + 1, RowSealAlarm.failures());
        CircleRotations.finished(handoff);
        entityManager.clear();
        assertEquals(rows + 1, keyRows(internalId(room)), "No rotation started: only the forged row was added.");
        for (final TrusteeEntity trustee : trustees(room)) {
            assertEquals(before, trustee.getKey().getId());
            assertNull(trustee.getPreviousKey());
        }
    }

    /** Criterion 3 (a): a changed algorithm of the ACTIVE row. */
    @Test
    void testAChangedAlgorithmFailsTheBegin() {
        final String room = room("testAChangedAlgorithmFailsTheBegin");
        final CircleRotations.Handoff handoff = due(room);
        sql(CHANGE_ALGORITHM, handoff.keyId());
        final long failures = RowSealAlarm.failures();
        final RotationManager manager = new RotationManager(mine, entityManager, null);

        assertThrows(RecordIntegrityException.class, () -> manager.begin(handoff));

        assertEquals(failures + 1, RowSealAlarm.failures());
        CircleRotations.finished(handoff);
    }

    /** Criterion 3 (b): the status of the only ACTIVE row changed, or the row moved to another Circle. */
    @ParameterizedTest
    @ValueSource(strings = { "status", "circle" })
    void testAChangedStatusOrCircleFailsTheListAndTheBegin(final String change) {
        final String room = room("testAChangedStatusOrCircleFailsTheListAndTheBegin " + change);
        final String other = room("the other of " + change);
        final CircleRotations.Handoff handoff = due(room);
        if ("status".equals(change)) {
            sql(CHANGE_STATUS, handoff.keyId());
        } else {
            sql(MOVE_ROW, internalId(other), handoff.keyId());
        }
        final long failures = RowSealAlarm.failures();
        final RotationManager manager = new RotationManager(mine, entityManager, null);

        assertThrows(RecordIntegrityException.class, () -> manager.begin(handoff));
        assertEquals(failures + 1, RowSealAlarm.failures());
        CircleRotations.finished(handoff);
        entityManager.clear();

        final FetchCircleResponse listed = bean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_1));
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), listed.getReturnCode(), listed.getReturnMessage());
        entityManager.clear();
    }

    /** Criterion 3a2: no ACTIVE row is an integrity failure; an ACTIVE row of another id is a race which is legal. */
    @Test
    void testNoActiveRowIsAnIntegrityFailureButAnotherIdIsNot() {
        final String room = room("testNoActiveRowIsAnIntegrityFailureButAnotherIdIsNot");
        final CircleRotations.Handoff handoff = due(room);
        final RotationManager manager = new RotationManager(mine, entityManager, null);
        final long failures = RowSealAlarm.failures();

        // Rotated meanwhile by another stone: the ACTIVE row is another one than the request read.
        final CircleRotations.Handoff stale = new CircleRotations.Handoff(handoff.circleId(),
                handoff.externalId(), handoff.keyId() + 1000, handoff.current(), null, null);
        assertNull(manager.begin(stale));
        assertEquals(failures, RowSealAlarm.failures());

        sql(CHANGE_STATUS, handoff.keyId());
        assertThrows(RecordIntegrityException.class, () -> manager.begin(handoff));
        assertEquals(failures + 1, RowSealAlarm.failures());
        CircleRotations.finished(handoff);
    }

    /** Criterion 8: a bad seal in a due rotation stops the job loudly once, and the Circle is held back for an hour. */
    @Test
    void testTheRotationJobStopsLoudlyOnceAndIsHeldBack() {
        final String room = room("testTheRotationJobStopsLoudlyOnceAndIsHeldBack");
        final String dataId = add(MEMBER_1, room, "object");
        final CircleRotations.Handoff handoff = due(room);
        insertKeyRow(internalId(room), Status.RETIRING);
        final long failures = RowSealAlarm.failures();

        try (LogCapture log = LogCapture.of(RotationBean.class)) {
            new RotationBean(entityManager, mine, null).rotate(handoff);

            assertEquals(1, log.errors().size(), log.errors().toString());
            assertTrue(log.errors().getFirst().contains("failed its seal"), log.errors().getFirst());
        }

        assertEquals(failures + 1, RowSealAlarm.failures());
        assertFalse(CircleRotations.isRunning(handoff.circleId()), "The Circle is free.");
        assertTrue(CircleRotations.isWaiting(handoff.circleId()), "The Circle waits for an hour.");
        entityManager.clear();
        assertTrue(read(MEMBER_2, dataId).isOk());
        assertFalse(offered(room), "A second offer within the hour starts no job.");
        assertEquals(failures + 1, RowSealAlarm.failures(),
                "Nothing was loaded and nothing counted by the second request.");
    }

    /**
     * Criterion 8b: a tampered retiring row in the middle of a rotation is not hidden by the end step, with a
     * feature whose entries are swept for the Members who left and without one.
     */
    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void testATamperedRetiringRowMidRotationEndsLoudly(final boolean withFeature) {
        final String room = room("testATamperedRetiringRowMidRotationEndsLoudly " + withFeature);
        if (withFeature) {
            final FeatureBean features = new FeatureBean(entityManager, mine);
            final byte[] session = sessionOf(Constants.ADMIN_ACCOUNT);
            assertTrue(features.putFeature(session, BOARD, DECLARATION).isOk());
            assertTrue(features.setCircleFeature(sessionOf(MEMBER_1), room, BOARD, FeatureState.ON).isOk());
        }
        final RotationManager.Rotation rotation = begin(room);
        sql(CHANGE_ALGORITHM, rotation.previousKeyId());
        final long failures = RowSealAlarm.failures();
        final RotationBean job = new RotationBean(entityManager, mine, null);

        final long now = System.currentTimeMillis();
        final TreeSet<String> done = new TreeSet<>();

        assertThrows(RecordIntegrityException.class, () -> job.rounds(rotation, now, done));

        assertTrue(RowSealAlarm.failures() > failures);
    }

    /**
     * Criterion 5: creation seals the first row, the start seals the new one and the old one as RETIRING, the end
     * deletes it; twice in a row.
     */
    @Test
    void testTheRotationKeepsEveryKeyRowSealed() {
        final String room = room("testTheRotationKeepsEveryKeyRowSealed");
        assertEveryKeyRowIsSealed(room, 1);

        final RotationManager.Rotation rotation = begin(room);
        assertEveryKeyRowIsSealed(room, 2);
        new RotationBean(entityManager, mine, null).rotate(handoff(rotation));
        entityManager.flush();
        assertEveryKeyRowIsSealed(room, 1);

        final RotationManager.Rotation second = begin(room);
        assertEveryKeyRowIsSealed(room, 2);
        new RotationBean(entityManager, mine, null).rotate(handoff(second));
        entityManager.flush();
        assertEveryKeyRowIsSealed(room, 1);
        assertTrue(second.keyId() > rotation.keyId());
    }

    /**
     * Criterion 9: a whole old row put back with its old seal verifies; the limit is accepted (R5-CRYPTO-1), and this
     * documents it.
     */
    @Test
    void testAReplayedKeyRowVerifiesAsAccepted() {
        final String room = room("testAReplayedKeyRowVerifiesAsAccepted");
        final KeyEntity key = new KeyEntity();
        key.setCircle(circle(room));
        key.setAlgorithm(mine.getSymmetricAlgorithm());
        key.setStatus(Status.RETIRING);
        persistAndDetach(key);
        final long id = key.getId();
        final String seal = Seals.seal(entityManager, KeyEntity.TABLE, id);
        sql(DELETE_ROW, id);

        sql(REPLAY_ROW, id, internalId(room), "AES_GCM_256", "RETIRING", seal);

        final KeyEntity back = find(KeyEntity.class, id);
        assertTrue(back.isSealed());
        assertEquals(Status.RETIRING, back.getStatus());
    }

    private void assertEveryKeyRowIsSealed(final String room, final int rows) {
        entityManager.flush();
        entityManager.clear();
        final List<KeyEntity> found = keys(room);
        assertEquals(rows, found.size());
        for (final KeyEntity key : found) {
            assertTrue(key.isSealed(), "Key row " + key.getId());
        }
    }

    private byte[] sessionOf(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = bean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }
}
