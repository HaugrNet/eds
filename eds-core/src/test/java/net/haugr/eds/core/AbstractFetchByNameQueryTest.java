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
import net.haugr.eds.core.model.entities.MetadataEntity;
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

    private long memberId(final String name) {
        return em.createQuery("select m.id from MemberEntity m where m.name = :name", Long.class).setParameter("name", name).getSingleResult();
    }

    private void add(final String circleId, final String name) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setDataName(name);
        request.setTypeName(Constants.DATA_TYPENAME);
        request.setData(generateData(10));
        final ProcessDataResponse response = bean.processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private FetchDataResponse fetch(final String circleId, final String name) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(circleId);
        request.setDataName(name);

        return bean.fetchData(request);
    }
}
