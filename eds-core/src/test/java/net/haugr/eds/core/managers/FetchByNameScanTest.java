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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.AuthLimitBean;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.ShareBean;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The rows of a name are read in pages, which end at the second visible
 * row. What is hidden (an entry of a feature which is switched off) is read
 * past, whatever the size of the page, so the manager is made here with a
 * page of one row and a few rows reach the end of a page.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FetchByNameScanTest extends DatabaseSetup {

    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";

    private final ShareBean share = prepareShareBean();
    private FeatureBean features = null;

    @BeforeEach
    void offerTheBoardInTwoCircles() {
        features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_2_ID, BOARD, FeatureState.ON).isOk());
    }

    @Test
    void testHiddenRowsAreReadPastToTheVisibleOne() {
        entry(CIRCLE_1_ID, "report");
        entry(CIRCLE_2_ID, "report");
        switchOff();
        final String id = object(CIRCLE_1_ID, "report");

        for (final int page : new int[] { 1, 2, 3, 8 }) {
            assertEquals(id, found(page, "report"), "page " + page);
        }
    }

    @Test
    void testAVisibleRowAfterHiddenRowsMakesTheNameAmbiguous() {
        object(CIRCLE_1_ID, "twice");
        entry(CIRCLE_1_ID, "twice");
        entry(CIRCLE_2_ID, "twice");
        switchOff();
        object(CIRCLE_2_ID, "twice");

        for (final int page : new int[] { 1, 2, 3, 8 }) {
            final EDSException refused = assertThrows(EDSException.class, () -> found(page, "twice"), "page " + page);
            assertEquals(ReturnCode.VERIFICATION_WARNING, refused.getReturnCode());
        }
    }

    @Test
    void testOnlyHiddenRowsFindNothing() {
        entry(CIRCLE_1_ID, "ghost");
        entry(CIRCLE_2_ID, "ghost");
        switchOff();

        for (final int page : new int[] { 1, 2, 8 }) {
            final EDSException none = assertThrows(EDSException.class, () -> found(page, "ghost"), "page " + page);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING, none.getReturnCode());
        }
    }

    @Test
    void testAFullPageOfTheOneRowEndsWithAnEmptyPage() {
        final String id = object(CIRCLE_1_ID, "single");

        assertEquals(id, found(1, "single"));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING, assertThrows(EDSException.class, () -> found(1, "none")).getReturnCode());
    }

    @Test
    void testAPageSizeBelowOneIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new FetchDataManager(settings, entityManager, true, 0));
        assertThrows(IllegalArgumentException.class, () -> new FetchDataManager(settings, entityManager, true, -1));
    }

    @Test
    void testASecondTrusteeRowDoesNotShortenAPageOrHideASecondMatch() {
        final String folder = folder(CIRCLE_1_ID, "sub");
        object(CIRCLE_1_ID, "twin");
        object(CIRCLE_1_ID, folder, "twin");
        object(CIRCLE_2_ID, "alone");
        secondTrusteeRow(CIRCLE_1_ID);
        secondTrusteeRow(CIRCLE_2_ID);

        for (final int page : new int[] { 1, 2, 3, 8 }) {
            final EDSException refused = assertThrows(EDSException.class, () -> found(page, "twin"), "page " + page);
            assertEquals(ReturnCode.VERIFICATION_WARNING, refused.getReturnCode());
            assertNotNull(found(page, "alone"), "page " + page);
        }
    }

    // =========================================================================
    // Helper methods
    // =========================================================================

    /** The dataId of the object the manager finds; it fails as the answer does if it finds none, or more than one. */
    private String found(final int page, final String name) {
        entityManager.flush();
        entityManager.clear();
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataName(name);
        final FetchDataManager manager = new FetchDataManager(settings, entityManager, true, page);
        manager.limitAttempts(new AuthLimitBean(entityManager, settings));
        final FetchDataResponse response = manager.perform(request);
        return response.getMetadata().getFirst().getDataId();
    }

    private void switchOff() {
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_2_ID, BOARD, FeatureState.OFF).isOk());
    }

    private String object(final String circleId, final String name) {
        return object(circleId, null, name);
    }

    private String folder(final String circleId, final String name) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setDataName(name);
        request.setTypeName(Constants.FOLDER_TYPENAME);
        final ProcessDataResponse response = share.processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getDataId();
    }

    /** Gives member1 a second, properly sealed Trustee row in the Circle, which the schema allows when the key differs. */
    private void secondTrusteeRow(final String circleId) {
        final TrusteeEntity first = entityManager.createQuery("select t from TrusteeEntity t where t.member.name = :name and t.circle.externalId = :cid", TrusteeEntity.class)
                .setParameter("name", MEMBER_1).setParameter("cid", circleId).getSingleResult();
        final KeyEntity other = entityManager.createQuery("select k from KeyEntity k where k.id <> :id order by k.id", KeyEntity.class)
                .setParameter("id", first.getKey().getId()).setMaxResults(1).getSingleResult();
        final TrusteeEntity second = new TrusteeEntity();
        second.setMember(first.getMember());
        second.setCircle(first.getCircle());
        second.setKey(other);
        second.setTrustLevel(first.getTrustLevel());
        second.setCircleKey(first.getCircleKey());
        second.setAdded(first.getAdded());
        second.setAltered(first.getAltered());
        entityManager.persist(second);
        entityManager.flush();
    }

    private String object(final String circleId, final String folderId, final String name) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setFolderId(folderId);
        request.setDataName(name);
        request.setTypeName(Constants.DATA_TYPENAME);
        request.setData(generateData(10));
        final ProcessDataResponse response = share.processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertNotNull(response.getDataId());

        return response.getDataId();
    }

    private void entry(final String circleId, final String name) {
        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setName(name);
        body.setContent(Base64.getEncoder().encodeToString("text".getBytes(StandardCharsets.UTF_8)));
        assertTrue(features.addEntry(session(MEMBER_1), circleId, BOARD, body).isOk());
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }
}
