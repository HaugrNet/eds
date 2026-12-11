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
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * <p>The seal of a Trustee covers the previous key of a rotation which is under way (R9-CRYPTO-1, the extension,
 * criteria 19 to 21), so a writer who cuts the rotation short with SQL is not believed.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TrusteeSealTest extends RotationFixture {

    private static final String NULL_THE_PREVIOUS_KEY = "UPDATE eds_trustees SET previous_key_id = NULL WHERE id = ?";
    private static final String CHANGE_THE_PREVIOUS_WRAP =
            "UPDATE eds_trustees SET previous_circle_key = 'not the wrap which was sealed' WHERE id = ?";
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "remove": ["author", "administrators"], "leave": "remove", "size": 100}
            }}""";

    /**
     * Criterion 19: the previous key set to NULL, or its wrap changed, in the middle of a rotation: the request of
     * the Trustee fails, and so does the job, loudly, with and without a feature whose entries are swept.
     */
    @ParameterizedTest
    @CsvSource({ "true,key", "false,key", "true,wrap", "false,wrap" })
    void testTheRotationInProgressCannotBeCut(final boolean withFeature, final String cut) {
        final String room = room("testTheRotationInProgressCannotBeCut " + withFeature + " " + cut);
        final String dataId = add(MEMBER_1, room, "object");
        if (withFeature) {
            final FeatureBean features = new FeatureBean(entityManager, mine);
            assertTrue(features.putFeature(sessionOf(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
            assertTrue(features.setCircleFeature(sessionOf(MEMBER_1), room, BOARD, FeatureState.ON).isOk());
        }
        final RotationManager.Rotation rotation = begin(room);
        final long trustee = trustees(room).stream().filter(t -> MEMBER_2_ID.equals(t.getMember().getExternalId()))
                .map(TrusteeEntity::getId).findFirst().orElseThrow();
        sql("key".equals(cut) ? NULL_THE_PREVIOUS_KEY : CHANGE_THE_PREVIOUS_WRAP, trustee);
        final long failures = RowSealAlarm.failures();

        final FetchDataResponse refused = read(MEMBER_2, dataId);
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(failures + 1, RowSealAlarm.failures());
        entityManager.clear();

        final CircleRotations.Handoff handoff = handoff(rotation);
        try (LogCapture log = LogCapture.of(RotationBean.class)) {
            new RotationBean(entityManager, mine, null).rotate(handoff);

            assertEquals(1, log.errors().size(), log.errors().toString());
        }
        assertEquals(failures + 2, RowSealAlarm.failures());
        assertTrue(CircleRotations.isWaiting(handoff.circleId()));
        assertFalse(CircleRotations.isRunning(handoff.circleId()));
    }

    /**
     * Criterion 20: the honest writers of the previous key keep every Trustee row sealed: a Trustee added while a
     * rotation is under way, a Member who changes their keys during it, and the end of the rotation.
     */
    @Test
    void testEveryHonestWriterOfThePreviousKeyKeepsTheSeal() {
        final String room = room("testEveryHonestWriterOfThePreviousKeyKeepsTheSeal");
        final String dataId = add(MEMBER_1, room, "object");
        final RotationManager.Rotation rotation = begin(room);
        assertEveryTrusteeIsSealed(room, 3, true);

        addTrustee(room, MEMBER_4_ID, TrustLevel.WRITE);
        assertEveryTrusteeIsSealed(room, 4, true);

        final ProcessMemberRequest rekey = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        rekey.setAction(Action.REKEY);
        final ProcessMemberResponse rekeyed = bean().processMember(rekey);
        assertTrue(rekeyed.isOk(), rekeyed.getReturnMessage());
        assertEveryTrusteeIsSealed(room, 4, true);
        assertTrue(read(MEMBER_2, dataId).isOk());
        assertTrue(read(MEMBER_4, dataId).isOk());

        new RotationBean(entityManager, mine, null).rotate(handoff(rotation));
        entityManager.flush();
        assertEveryTrusteeIsSealed(room, 4, false);
        assertTrue(read(MEMBER_4, dataId).isOk());
    }

    private void assertEveryTrusteeIsSealed(final String room, final int rows, final boolean underWay) {
        entityManager.flush();
        entityManager.clear();
        final List<TrusteeEntity> found = trustees(room);
        assertEquals(rows, found.size());
        for (final TrusteeEntity trustee : found) {
            assertTrue(trustee.isSealed(), "Trustee row " + trustee.getId());
            assertEquals(underWay, trustee.getPreviousKey() != null, "Trustee row " + trustee.getId());
            assertEquals(underWay, trustee.getPreviousCircleKey() != null, "Trustee row " + trustee.getId());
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
