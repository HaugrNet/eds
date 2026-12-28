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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>What ends an account or gives it new keys touches each of its Circles, and
 * the work grows with their number, not with its square: nothing limits how
 * many Circles a Member makes, and the request has the time of one transaction.
 * What is counted are the entities which Hibernate checks for changes, in all
 * flushes together, and the statements; never the time.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ManyCirclesTest extends DatabaseSetup {

    private static final int FEW = 20;
    private static final int MANY = 200;
    /** Ten times the Circles may cost this many times the work; with the square of them it is up to a hundred times. */
    private static final int LINEAR = 15;

    private static final class Counter implements SessionEventListener {

        private int statements = 0;
        private int checked = 0;

        @Override
        public void jdbcExecuteStatementStart() {
            statements++;
        }

        @Override
        public void flushEnd(final int entities, final int collections) {
            checked += entities;
        }

        @Override
        public void partialFlushEnd(final int entities, final int collections) {
            checked += entities;
        }
    }

    private byte[] login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);

        return prepareManagementBean().processMember(request).getSession();
    }

    /** Makes the Circles, each with its maker as its Administrator, and with the other Member, if there is one. */
    private List<String> circles(final String maker, final String otherId, final int count) {
        final byte[] token = login(maker);
        final List<String> made = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            final ProcessCircleRequest create = prepareSessionRequest(ProcessCircleRequest.class, token.clone());
            create.setAction(Action.CREATE);
            create.setCircleName("one of many " + count + ' ' + i);
            final ProcessCircleResponse circle = prepareManagementBean().processCircle(create);
            assertTrue(circle.isOk(), circle.getReturnMessage());
            made.add(circle.getCircleId());
            if (otherId != null) {
                final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, maker);
                add.setAction(Action.ADD);
                add.setCircleId(circle.getCircleId());
                add.setMemberId(otherId);
                add.setTrustLevel(TrustLevel.WRITE);
                final ProcessTrusteeResponse added = prepareManagementBean().processTrustee(add);
                assertTrue(added.isOk(), added.getReturnMessage());
            }
            entityManager.flush();
            entityManager.clear();
        }

        return made;
    }

    private Counter count(final ProcessMemberRequest request, final String message) {
        final Counter counter = new Counter();
        entityManager.unwrap(Session.class).addEventListeners(counter);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains(message), response.getReturnMessage());
        entityManager.flush();
        final Counter counted = new Counter();
        counted.checked = counter.checked;
        counted.statements = counter.statements;
        entityManager.clear();

        return counted;
    }

    private static void assertLinear(final Counter few, final Counter many) {
        assertTrue(few.checked > 0, "The flushes are counted.");
        assertTrue(many.checked < (LINEAR * few.checked), "Entities checked for changes: " + few.checked + ", then " + many.checked);
        assertTrue(many.statements < (LINEAR * few.statements), "Statements: " + few.statements + ", then " + many.statements);
    }

    private static ProcessMemberRequest own(final String account, final Action action) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(action);

        return request;
    }

    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"DELETE", "INVALIDATE", "REKEY"})
    void testTheWorkForTheOwnAccountGrowsWithItsCircles(final Action action) {
        circles(MEMBER_1, MEMBER_2_ID, FEW);
        circles(MEMBER_1, MEMBER_5_ID, MANY);

        assertLinear(count(own(MEMBER_2, action), ""), count(own(MEMBER_5, action), ""));
    }

    @Test
    void testTheWorkToDeleteWhoMadeManyCirclesGrowsWithThem() {
        circles(MEMBER_2, null, FEW);
        circles(MEMBER_5, null, MANY);
        final ProcessMemberRequest few = own(Constants.ADMIN_ACCOUNT, Action.DELETE);
        few.setMemberId(MEMBER_2_ID);
        few.setLeaveCircles(true);
        final ProcessMemberRequest many = own(Constants.ADMIN_ACCOUNT, Action.DELETE);
        many.setMemberId(MEMBER_5_ID);
        many.setLeaveCircles(true);

        assertLinear(count(few, "Left without a Member"), count(many, " more. The Stone Administrator can only delete them."));
    }

    /** The Circles are named to the database in groups: one of the second group loses its invitations too. */
    @Test
    void testTheInvitationsOfAllTheCirclesAreDeleted() {
        final List<String> made = circles(MEMBER_1, null, 2);
        final ProcessMemberRequest invite = own(MEMBER_1, Action.INVITE);
        invite.setNewAccountName("invited into the last");
        invite.setCircleId(made.getLast());
        invite.setTrustLevel(TrustLevel.READ);
        final ProcessMemberResponse invited = prepareManagementBean().processMember(invite);
        assertTrue(invited.isOk(), invited.getReturnMessage());
        final List<CircleEntity> circles = new ArrayList<>(Collections.nCopies(500, dao.find(CircleEntity.class, made.getFirst())));

        assertEquals(0, dao.deleteInvitations(circles));
        circles.add(dao.find(CircleEntity.class, made.getLast()));
        assertEquals(1, dao.deleteInvitations(circles));
    }
}
