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

import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The Stone Administrator deletes an account although Circles are left
 * without an Administrator, or without anybody who can read them: only if the
 * request says so, and what is left behind can be cleaned up.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LeaveCirclesTest extends DatabaseSetup {

    private static final String UNREADABLE = "a circle of one";
    private static final String UNMANAGED = "circle1";

    private long storedBefore;
    private String unreadableId;

    /** The first Member is the only Administrator of the first Circle, which has others, and is alone in one of their own, with content. */
    @BeforeEach
    void aCircleOfOne() {
        entityManager.flush();
        storedBefore = dao.storedBytes();
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(UNREADABLE);
        unreadableId = prepareManagementBean().processCircle(request).getCircleId();
        assertTrue(prepareShareBean().processData(prepareAddDataRequest(MEMBER_1, unreadableId, "lost", 5000)).isOk());
        entityManager.flush();
        entityManager.clear();
    }

    private static ProcessMemberRequest deletion(final String account, final String memberId, final Boolean leaveCircles) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.DELETE);
        request.setMemberId(memberId);
        request.setLeaveCircles(leaveCircles);

        return request;
    }

    private FetchTrusteeResponse trusteesOf(final String account, final String circleId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setCircleId(circleId);

        return prepareManagementBean().fetchTrustees(request);
    }

    private List<String> circles() {
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, Constants.ADMIN_ACCOUNT);

        return prepareManagementBean().fetchCircles(request).getCircles().stream().map(Circle::getCircleName).toList();
    }

    private void leaveThem() {
        final ProcessMemberResponse deleted = prepareManagementBean().processMember(deletion(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, true));
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
    }

    private void assertRefused(final ProcessMemberRequest request, final ReturnCode code, final String message) {
        final ProcessMemberResponse refused = prepareManagementBean().processMember(request);
        assertEquals(code.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(refused.getReturnMessage().contains(message), refused.getReturnMessage());
        assertFalse(dao.findTrusteesByCircle(unreadableId).isEmpty());
    }

    @Test
    void testWithoutTheFieldBothKindsAreNamedApartAndNothingIsDone() {
        final String both = "The Member 'member1' is the last Member of '" + UNREADABLE + "', whose data nobody could read again. "
                + "Delete these Circles or add another Member to them first. The Member 'member1' is the last Administrator of '" + UNMANAGED + "', which nobody could manage then. "
                + "Make another Member an Administrator of these Circles, or delete them, first.";

        assertRefused(deletion(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, null), ReturnCode.ILLEGAL_ACTION, both + " With 'leaveCircles' the account is deleted all the same.");
        assertRefused(deletion(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, false), ReturnCode.ILLEGAL_ACTION, both);
        assertRefused(deletion(MEMBER_1, null, null), ReturnCode.ILLEGAL_ACTION, both);
    }

    /** Who names the Circles doesn't decide what the Stone Administrator is told: the longest names push nothing else out of the message. */
    @Test
    void testLongNamesLeaveRoomForBothKindsAndForWhatCanBeDone() {
        for (int i = 0; i < 24; i++) {
            final ProcessCircleRequest create = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            create.setAction(Action.CREATE);
            create.setCircleName("x".repeat(Constants.MAX_NAME_LENGTH - 2) + (10 + i));
            final String circleId = prepareManagementBean().processCircle(create).getCircleId();
            if (i < 12) {
                final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
                add.setAction(Action.ADD);
                add.setCircleId(circleId);
                add.setMemberId(MEMBER_2_ID);
                add.setTrustLevel(TrustLevel.WRITE);
                assertTrue(prepareManagementBean().processTrustee(add).isOk());
            }
        }
        entityManager.flush();
        entityManager.clear();

        final String refused = prepareManagementBean().processMember(deletion(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, null)).getReturnMessage();
        final String deleted = prepareManagementBean().processMember(deletion(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, true)).getReturnMessage();

        // The name of the Member is in the refusal twice, and may be as long.
        assertTrue((refused.length() + (2 * Constants.MAX_NAME_LENGTH)) <= Constants.MAX_RETURN_MESSAGE_LENGTH, refused);
        assertTrue(refused.contains(" more, whose data nobody could read again"), refused);
        assertTrue(refused.contains(" more, which nobody could manage then"), refused);
        assertTrue(refused.endsWith("With 'leaveCircles' the account is deleted all the same."), refused);
        assertTrue(deleted.contains(" more. The Stone Administrator can only delete them."), deleted);
        assertTrue(deleted.endsWith(" more. The Stone Administrator can make another Member of each one its Administrator, or delete it."), deleted);
    }

    @Test
    void testTheOwnAccountDoesNotLeaveCirclesBehind() {
        assertRefused(deletion(MEMBER_1, null, true), ReturnCode.VERIFICATION_WARNING, "needs a memberId");
        assertRefused(deletion(MEMBER_1, MEMBER_1_ID, true), ReturnCode.AUTHORIZATION_WARNING, "");
    }

    @Test
    void testTheAnswerNamesBothKindsApart() {
        final ProcessMemberResponse deleted = prepareManagementBean().processMember(deletion(Constants.ADMIN_ACCOUNT, MEMBER_1_ID, true));

        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        assertEquals("The Member 'member1' has successfully been deleted. Left without a Member, so nobody can read the data again: '" + UNREADABLE
                + "'. The Stone Administrator can only delete them. Left without an Administrator: '" + UNMANAGED
                + "'. The Stone Administrator can make another Member of each one its Administrator, or delete it.", deleted.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
        assertNull(dao.find(MemberEntity.class, MEMBER_1_ID));
    }

    @Test
    void testAnAccountWhichLeavesNothingBehindIsDeletedWithTheFieldToo() {
        final ProcessMemberResponse deleted = prepareManagementBean().processMember(deletion(Constants.ADMIN_ACCOUNT, MEMBER_5_ID, true));

        assertEquals("The Member 'member5' has successfully been deleted.", deleted.getReturnMessage());
    }

    @Test
    void testACircleWithoutAnAdministratorGetsAnotherOne() {
        leaveThem();
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.ALTER);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(MEMBER_2_ID);
        request.setTrustLevel(TrustLevel.ADMIN);

        final EDSResponse raised = prepareManagementBean().processTrustee(request);

        assertTrue(raised.isOk(), raised.getReturnMessage());
        assertEquals(TrustLevel.ADMIN, dao.findTrusteeByCircleAndMember(CIRCLE_1_ID, MEMBER_2_ID).getTrustLevel());
    }

    @Test
    void testACircleWithoutATrusteeIsListedAndCountedUntilItIsDeleted() {
        leaveThem();

        final FetchTrusteeResponse nobody = trusteesOf(Constants.ADMIN_ACCOUNT, unreadableId);
        assertTrue(nobody.isOk(), nobody.getReturnMessage());
        assertEquals(List.of(), nobody.getTrustees());
        assertFalse(trusteesOf(MEMBER_2, unreadableId).isOk(), "Who isn't in the Circle is told nothing of it.");
        assertTrue(circles().contains(UNREADABLE));
        assertTrue(dao.storedBytes() > storedBefore);
        prepareSanitizerBean().sanitize();

        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.DELETE);
        request.setCircleId(unreadableId);
        final EDSResponse removed = prepareManagementBean().processCircle(request);

        assertTrue(removed.isOk(), removed.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
        assertEquals(storedBefore, dao.storedBytes());
        assertFalse(circles().contains(UNREADABLE));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), trusteesOf(Constants.ADMIN_ACCOUNT, unreadableId).getReturnCode());
    }
}
