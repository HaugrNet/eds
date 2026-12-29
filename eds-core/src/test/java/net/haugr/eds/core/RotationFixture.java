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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.Query;
import java.time.Duration;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.BeforeEach;

/**
 * <p>What the tests of the seal of the rotation state (the key rows and the previous key of a Trustee)
 * share: a room of their own, a rotation which is due or begun, and the SQL of a database writer who doesn't have
 * the MasterKey. The rooms are new for each test, so nothing else offers their secrets.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class RotationFixture extends DatabaseSetup {

    private static final String INSERT_KEY =
            "INSERT INTO eds_keys (circle_id, algorithm, status) VALUES (?, 'AES_GCM_256', ?)";
    private static final String LAST_KEY = "SELECT MAX(id) FROM eds_keys WHERE circle_id = ?";

    /** Settings of this test's own, as other tests in the same JVM may change the shared ones. */
    protected final Settings mine = newSettings();

    @BeforeEach
    void noRunner() {
        CircleRotations.install(null);
    }

    protected ManagementBean bean() {
        return prepareManagementBean(mine);
    }

    protected ShareBean share() {
        return prepareShareBean(mine);
    }

    /** A room: member1 administers it, member2 writes and member3 reads. */
    protected String room(final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = bean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        // A Circle of another test class in this JVM, in a database of its own, may have had the same internal ID.
        CircleRotations.forget(internalId(response.getCircleId()));
        addTrustee(response.getCircleId(), MEMBER_2_ID, TrustLevel.WRITE);
        addTrustee(response.getCircleId(), MEMBER_3_ID, TrustLevel.READ);
        return response.getCircleId();
    }

    protected void addTrustee(final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        final ProcessTrusteeResponse response = bean().processTrustee(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    /** Adds a Data Object, and returns its ID. */
    protected String add(final String account, final String circleId, final String name) {
        final ProcessDataRequest request = prepareAddDataRequest(account, circleId, name, 300);
        final ProcessDataResponse response = share().processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getDataId();
    }

    protected FetchDataResponse read(final String account, final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, account);
        request.setDataId(dataId);
        return share().fetchData(request);
    }

    protected static ProcessCircleRequest rotateRequest(final String account, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.ROTATE);
        request.setCircleId(circleId);
        return request;
    }

    /**
     * Asks for the rotation of the Circle, which offers the administrator's secrets at once; returns the offer. The
     * Circle Secret is made old enough first: a request does nothing for a secret less than 10 minutes old.
     */
    protected CircleRotations.Handoff due(final String circleId) {
        age(circleId, Duration.ofMinutes(11));
        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, circleId)).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(circleId).getId());
        assertNotNull(handoff);
        return handoff;
    }

    /** Starts a rotation of the Circle, without re-encrypting anything yet; the Circle is free for another offer. */
    protected RotationManager.Rotation begin(final String circleId) {
        final CircleRotations.Handoff handoff = due(circleId);
        final RotationManager.Rotation rotation = new RotationManager(mine, entityManager, null).begin(handoff);
        assertNotNull(rotation);
        CircleRotations.finished(handoff);
        entityManager.flush();
        return rotation;
    }

    protected static CircleRotations.Handoff handoff(final RotationManager.Rotation rotation) {
        return new CircleRotations.Handoff(rotation.circleId(), rotation.externalId(), rotation.keyId(),
                rotation.current(), rotation.previousKeyId(), rotation.previous());
    }

    protected boolean offered(final String circleId) {
        return CircleRotations.pending(circle(circleId).getId()) != null;
    }

    protected CircleEntity circle(final String externalId) {
        return dao.find(CircleEntity.class, externalId);
    }

    protected List<KeyEntity> keys(final String circleId) {
        return entityManager
                .createQuery("select k from KeyEntity k where k.circle.externalId = :circle order by k.id",
                        KeyEntity.class)
                .setParameter("circle", circleId).getResultList();
    }

    /** How many key rows the Circle has, counted by SQL: a row which fails its seal is not loaded. */
    protected long keyRows(final long circle) {
        return ((Number) entityManager.createNativeQuery("SELECT COUNT(*) FROM eds_keys WHERE circle_id = ?")
                .setParameter(1, circle).getSingleResult()).longValue();
    }

    protected KeyEntity activeKey(final String circleId) {
        return keys(circleId).stream().filter(k -> k.getStatus() == Status.ACTIVE).findFirst().orElseThrow();
    }

    protected List<TrusteeEntity> trustees(final String circleId) {
        return entityManager
                .createQuery("select t from TrusteeEntity t where t.circle.externalId = :circle order by t.id",
                        TrusteeEntity.class)
                .setParameter("circle", circleId).getResultList();
    }

    protected long internalId(final String circleId) {
        return circle(circleId).getId();
    }

    /** What a database writer does: a row which no entity wrote, with an empty seal. */
    protected long insertKeyRow(final long circle, final Status status) {
        entityManager.flush();
        entityManager.createNativeQuery(INSERT_KEY).setParameter(1, circle).setParameter(2, status.name())
                .executeUpdate();
        final long id = ((Number) entityManager.createNativeQuery(LAST_KEY).setParameter(1, circle)
                .getSingleResult()).longValue();
        entityManager.clear();
        return id;
    }

    /**
     * A statement of a database writer, which changes one row; the persistence context is let go of, as it holds the
     * old row.
     */
    protected void sql(final String statement, final Object... parameters) {
        entityManager.flush();
        final Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, query.executeUpdate(), statement);
        entityManager.clear();
    }
}
