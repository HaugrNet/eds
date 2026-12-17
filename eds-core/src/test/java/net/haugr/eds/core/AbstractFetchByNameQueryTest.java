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

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The queries which find an object by its name: in the Circles of a Member,
 * or in one of them, in pages by the id of the rows, and the answer of a
 * fetch by name which follows from them. The same tests run on H2 and on
 * PostgreSQL, the database of the release.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractFetchByNameQueryTest extends DatabaseSetup {

    private static EntityManagerFactory own;

    private EntityManager em;
    private ShareBean bean;

    /**
     * Opens the database the tests run on.
     *
     * @param database The database
     */
    protected static void use(final LockDatabase database) {
        own = database.factory();
    }

    @AfterAll
    static void closeOwnDatabase() {
        if (own != null) {
            own.close();
        }
    }

    // Every test works in a transaction of its own which is rolled back, so the database stays as it was made.
    @BeforeEach
    void beginOwnTransaction() {
        em = own.createEntityManager();
        em.getTransaction().begin();
        bean = prepareShareBean(em, settings);
    }

    @AfterEach
    void rollBackOwnTransaction() {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }

    @Test
    void testTheRowsOfAFoldedNameComeInPagesByTheirIds() {
        add(CIRCLE_1_ID, "Straße");
        add(CIRCLE_2_ID, "STRASSE");
        final long member = memberId(MEMBER_1);
        final DataDao dao = new DataDao(em);
        final String folded = CaseFolding.of("Straße");

        final List<MetadataEntity> all = dao.findMetadataByMemberAndName(member, null, folded, 0L, 8);
        assertEquals(2, all.size());
        assertTrue(all.get(0).getId() < all.get(1).getId());
        final List<MetadataEntity> first = dao.findMetadataByMemberAndName(member, null, folded, 0L, 1);
        assertEquals(List.of(all.get(0).getId()), first.stream().map(MetadataEntity::getId).toList());
        final List<MetadataEntity> second = dao.findMetadataByMemberAndName(member, null, folded, first.getFirst().getId(), 1);
        assertEquals(List.of(all.get(1).getId()), second.stream().map(MetadataEntity::getId).toList());
        assertEquals(List.of(), dao.findMetadataByMemberAndName(member, null, folded, second.getFirst().getId(), 1));
    }

    @Test
    void testACircleNarrowsTheRowsAndAnUnknownNameHasNone() {
        add(CIRCLE_1_ID, "twin");
        add(CIRCLE_2_ID, "twin");
        final long member = memberId(MEMBER_1);
        final DataDao dao = new DataDao(em);

        final List<MetadataEntity> inTwo = dao.findMetadataByMemberAndName(member, CIRCLE_2_ID, "twin", 0L, 8);
        assertEquals(1, inTwo.size());
        assertEquals(CIRCLE_2_ID, inTwo.getFirst().getCircle().getExternalId());
        assertEquals(List.of(), dao.findMetadataByMemberAndName(member, CIRCLE_3_ID, "twin", 0L, 8));
        assertEquals(List.of(), dao.findMetadataByMemberAndName(member, null, "no such name", 0L, 8));
    }

    @Test
    void testAFetchByANameInTwoCirclesIsRefusedUnlessACircleIsGiven() {
        add(CIRCLE_1_ID, "report");
        add(CIRCLE_2_ID, "report");

        final FetchDataResponse refused = fetch(null, "report");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(refused.getMetadata().isEmpty());
        final FetchDataResponse found = fetch(CIRCLE_2_ID, "REPORT");
        assertTrue(found.isOk(), found.getReturnMessage());
        assertEquals(CIRCLE_2_ID, found.getMetadata().getFirst().getCircleId());
    }

    @Test
    void testAMemberWithTwoTrusteeRowsInACircleSeesEachObjectOnce() {
        add(CIRCLE_1_ID, "single");
        add(CIRCLE_1_ID, "twin");
        final String folder = add(CIRCLE_1_ID, null, "sub", Constants.FOLDER_TYPENAME, null);
        add(CIRCLE_1_ID, folder, "twin", Constants.DATA_TYPENAME, generateData(10));
        addSecondTrusteeRow(MEMBER_1, CIRCLE_1_ID);
        final long member = memberId(MEMBER_1);
        final DataDao dao = new DataDao(em);

        assertEquals(1, dao.findMetadataByMemberAndName(member, null, "single", 0L, 8).size());
        assertEquals(1, dao.findMetadataByMemberAndName(member, CIRCLE_1_ID, "single", 0L, 8).size());
        // A page of two is two objects, not one object twice.
        assertEquals(2, dao.findMetadataByMemberAndName(member, null, "twin", 0L, 2).size());
        assertEquals(2, dao.findMetadataByMemberAndName(member, CIRCLE_1_ID, "twin", 0L, 2).size());
        final FetchDataResponse found = bean.fetchData(request(null, "single"), true);
        assertTrue(found.isOk(), found.getReturnMessage());
        assertEquals(CIRCLE_1_ID, found.getMetadata().getFirst().getCircleId());
        final FetchDataResponse twin = bean.fetchData(request(CIRCLE_1_ID, "twin"), true);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), twin.getReturnCode(), twin.getReturnMessage());
    }

    /** Gives the Member a second, properly sealed Trustee row in the Circle, which the schema allows when the key differs. */
    private void addSecondTrusteeRow(final String account, final String circleId) {
        final TrusteeEntity first = em.createQuery("select t from TrusteeEntity t where t.member.name = :name and t.circle.externalId = :cid", TrusteeEntity.class)
                .setParameter("name", account).setParameter("cid", circleId).getSingleResult();
        final KeyEntity other = em.createQuery("select k from KeyEntity k where k.id <> :id order by k.id", KeyEntity.class)
                .setParameter("id", first.getKey().getId()).setMaxResults(1).getSingleResult();
        final TrusteeEntity second = new TrusteeEntity();
        second.setMember(first.getMember());
        second.setCircle(first.getCircle());
        second.setKey(other);
        second.setTrustLevel(first.getTrustLevel());
        second.setCircleKey(first.getCircleKey());
        second.setAdded(first.getAdded());
        second.setAltered(first.getAltered());
        em.persist(second);
        em.flush();
        em.clear();
    }

    private long memberId(final String name) {
        return em.createQuery("select m.id from MemberEntity m where m.name = :name", Long.class).setParameter("name", name).getSingleResult();
    }

    private void add(final String circleId, final String name) {
        add(circleId, null, name, Constants.DATA_TYPENAME, generateData(10));
    }

    private String add(final String circleId, final String folderId, final String name, final String typeName, final byte[] content) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setFolderId(folderId);
        request.setDataName(name);
        request.setTypeName(typeName);
        request.setData(content);
        final ProcessDataResponse response = bean.processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getDataId();
    }

    private FetchDataRequest request(final String circleId, final String name) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(circleId);
        request.setDataName(name);

        return request;
    }

    private FetchDataResponse fetch(final String circleId, final String name) {
        return bean.fetchData(request(circleId, name));
    }
}
