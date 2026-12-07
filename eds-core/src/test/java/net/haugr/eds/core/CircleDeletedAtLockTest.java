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

import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.Test;

/**
 * <p>A Circle which another request deleted while this one waited for its
 * lock is answered, not failed: "no such Circle" for a request which names
 * the Circle, "busy, try again" for the passphrase choice and the rotation of
 * the keys, which name none and work if they are made again. The deletion is
 * made just before the lock, in the transaction of the test, after the
 * Circle was read.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class CircleDeletedAtLockTest extends DatabaseSetup {

    /** A limit which deletes the Circle when the first lock of a Circle asks to be counted, which is before the lock. */
    private static final class DeletesAtLock extends WriteLimit {
        private final EntityManager manager;
        private final String circleId;
        private boolean done;

        DeletesAtLock(final EntityManager manager, final String circleId) {
            super(null);
            this.manager = manager;
            this.circleId = circleId;
        }

        @Override
        public void requireCounted(final EntityManager em, final String what) {
            super.requireCounted(em, what);
            if (!done && ("lockCircle".equals(what) || "lockCircles".equals(what))) {
                done = true;
                final Number id = (Number) manager.createNativeQuery("SELECT id FROM eds_circles WHERE external_id = ?").setParameter(1, circleId).getSingleResult();
                manager.flush();
                manager.createNativeQuery("DELETE FROM eds_trustees WHERE circle_id = ?").setParameter(1, id).executeUpdate();
                manager.createNativeQuery("DELETE FROM eds_circles WHERE id = ?").setParameter(1, id).executeUpdate();
            }
        }
    }

    private ManagementBean beanDeleting(final String circleId) {
        return new ManagementBean(entityManager, schemaManager, settings, null, null, new AuthLimitBean(entityManager, settings),
                new DeletesAtLock(entityManager, circleId));
    }

    @Test
    void testAnUpdateOfACircleDeletedAtTheLockIsNoSuchCircle() {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setCircleId(CIRCLE_1_ID);
        request.setCircleName("renamed while it was deleted");

        final ProcessCircleResponse response = beanDeleting(CIRCLE_1_ID).processCircle(request);

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("No Circle could be found with the given Id.", response.getReturnMessage());
    }

    @Test
    void testTheRotationOfTheKeysWithACircleDeletedAtTheLockIsBusy() {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.REKEY);

        final ProcessMemberResponse response = beanDeleting(CIRCLE_1_ID).processMember(request);

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("A Circle of the account was deleted at the same moment; try again.", response.getReturnMessage());
    }

    @Test
    void testTheFirstChoiceOfAPassphraseWithACircleDeletedAtTheLockIsBusy() {
        // MEMBER_2 is a Trustee of Circle One, and has not chosen a passphrase of their own yet.
        final MemberEntity account = dao.findMemberByName(MEMBER_2);
        account.setMustChangePassphrase(true);
        save(account);
        entityManager.flush();

        final ProcessMemberRequest choose = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        choose.setAction(Action.UPDATE);
        choose.setNewCredential(credentialOf("own choice of a passphrase"));
        final ProcessMemberResponse response = beanDeleting(CIRCLE_1_ID).processMember(choose);

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("A Circle of the account was deleted at the same moment; try again.", response.getReturnMessage());
    }
}
