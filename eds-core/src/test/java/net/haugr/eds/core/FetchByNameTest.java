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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>A fetch by name never resolves to an object the requester did not mean.
 * A name is unique only within a folder, so the same name can be found in
 * other folders and in other Circles, where another Member may write. With a
 * Circle only that Circle is searched; without one, a name which matches more
 * than one object is refused and nothing is chosen.</p>
 *
 * <p>Circle 1 (A) is read by member3 and written by member1. Circle 3 (B) is
 * written by member3 and, after the Administrator of the Circle raises the
 * level, by member5, who has no Trustee row in A. Member1 is in the Circles 1
 * and 2 and not in B.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FetchByNameTest extends DatabaseSetup {

    private static final String WITH_CIRCLE = "The name matches more than one Data Object in the Circle; give the dataId of the one you want.";
    private static final String WITHOUT_CIRCLE = "The name matches more than one Data Object; give the dataId of the one you want, with the circleId if you know the Circle.";
    private static final String NOT_FOUND = "No information could be found for the given Id.";
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "size": 100},
              "tick": {"add": "WRITE", "keep": "age:3600", "size": 50}
            }}""";
    private static final int LARGE = 5000;

    /** The kinds of object a name can be. */
    private enum Kind { SMALL, EMPTY, LARGE, FOLDER }

    // =========================================================================
    // Without a Circle, a name which is found twice is refused
    // =========================================================================

    @ParameterizedTest
    @EnumSource(Kind.class)
    void testANameInTwoCirclesIsRefusedWhateverTheKind(final Kind kind) {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        put(bean, MEMBER_1, CIRCLE_1_ID, "Plan", kind, 'A');
        put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", kind, 'M');

        assertRefused(lowered(kind, () -> fetch(bean, MEMBER_3, null, "Plan")), WITHOUT_CIRCLE);
    }

    @Test
    void testTheMetadataOnlyRouteRefusesToo() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        put(bean, MEMBER_1, CIRCLE_1_ID, "Plan", Kind.SMALL, 'A');
        put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", Kind.SMALL, 'M');

        assertRefused(bean.fetchData(request(MEMBER_3, null, "Plan"), true), WITHOUT_CIRCLE);
        final FetchDataResponse found = bean.fetchData(request(MEMBER_3, CIRCLE_1_ID, "Plan"), true);
        assertTrue(found.isOk(), found.getReturnMessage());
        assertEquals(CIRCLE_1_ID, found.getMetadata().getFirst().getCircleId());
    }

    @Test
    void testTheRefusalTellsNoNameNoIdAndNoCircle() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        final Made mine = put(bean, MEMBER_1, CIRCLE_1_ID, "Secret Plan", Kind.SMALL, 'A');
        final Made theirs = put(bean, MEMBER_5, CIRCLE_3_ID, "Secret Plan", Kind.SMALL, 'M');
        final String folder = add(bean, MEMBER_1, CIRCLE_1_ID, null, "sub", Constants.FOLDER_TYPENAME, null).getDataId();
        add(bean, MEMBER_1, CIRCLE_1_ID, folder, "Secret Plan", Constants.DATA_TYPENAME, generateData(10));

        final FetchDataResponse withoutCircle = fetch(bean, MEMBER_3, null, "Secret Plan");
        final FetchDataResponse withCircle = fetch(bean, MEMBER_3, CIRCLE_1_ID, "Secret Plan");
        assertRefused(withoutCircle, WITHOUT_CIRCLE);
        assertRefused(withCircle, WITH_CIRCLE);
        for (final FetchDataResponse refused : List.of(withoutCircle, withCircle)) {
            for (final String secret : List.of("Secret", "Plan", mine.id(), theirs.id(), CIRCLE_1_ID, CIRCLE_3_ID, CIRCLE_1, CIRCLE_3, "2", "3")) {
                assertFalse(refused.getReturnMessage().contains(secret), secret);
            }
        }
    }

    @Test
    void testTwoCirclesOfOneMemberWithoutAHostileMemberAreAmbiguousToo() {
        final ShareBean bean = prepareShareBean();
        final String first = put(bean, MEMBER_1, CIRCLE_1_ID, "Report", Kind.SMALL, 'A').id();
        final String second = put(bean, MEMBER_1, CIRCLE_2_ID, "Report", Kind.SMALL, 'B').id();

        assertRefused(fetch(bean, MEMBER_1, null, "Report"), WITHOUT_CIRCLE);
        assertEquals(first, fetch(bean, MEMBER_1, CIRCLE_1_ID, "Report").getMetadata().getFirst().getDataId());
        assertEquals(second, fetch(bean, MEMBER_1, CIRCLE_2_ID, "Report").getMetadata().getFirst().getDataId());
    }

    @Test
    void testAUniqueNameIsFoundWithAndWithoutACircle() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        final byte[] content = put(bean, MEMBER_1, CIRCLE_1_ID, "Only Here", Kind.SMALL, 'A').content();
        put(bean, MEMBER_5, CIRCLE_3_ID, "Only There", Kind.SMALL, 'M');

        for (final String circleId : new String[] { null, CIRCLE_1_ID }) {
            final FetchDataResponse found = fetch(bean, MEMBER_3, circleId, "Only Here");
            assertTrue(found.isOk(), found.getReturnMessage());
            assertArrayEquals(content, found.getData());
            assertEquals(CIRCLE_1_ID, found.getMetadata().getFirst().getCircleId());
        }
        final FetchDataResponse there = fetch(bean, MEMBER_3, null, "Only There");
        assertTrue(there.isOk(), there.getReturnMessage());
        assertEquals(CIRCLE_3_ID, there.getMetadata().getFirst().getCircleId());
    }

    // =========================================================================
    // With a Circle, only that Circle is searched
    // =========================================================================

    @ParameterizedTest
    @EnumSource(Kind.class)
    void testACircleIsTheOnlyOneSearchedWhateverTheKind(final Kind kind) {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        final byte[] original = put(bean, MEMBER_1, CIRCLE_1_ID, "Plan", kind, 'A').content();
        final byte[] hostile = put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", kind, 'M').content();

        final FetchDataResponse mine = lowered(kind, () -> fetch(bean, MEMBER_3, CIRCLE_1_ID, "Plan"));
        assertEquals(CIRCLE_1_ID, onlyOf(kind, mine, original));
        final FetchDataResponse theirs = lowered(kind, () -> fetch(bean, MEMBER_3, CIRCLE_3_ID, "Plan"));
        assertEquals(CIRCLE_3_ID, onlyOf(kind, theirs, hostile));
    }

    @Test
    void testAHostileNewerObjectNoLongerAnswersWithAnAuthorizationWarning() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        final byte[] original = put(bean, MEMBER_1, CIRCLE_1_ID, "Plan", Kind.SMALL, 'A').content();
        put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", Kind.SMALL, 'M');

        final FetchDataResponse found = fetch(bean, MEMBER_3, CIRCLE_1_ID, "Plan");
        assertEquals(ReturnCode.SUCCESS.getCode(), found.getReturnCode(), found.getReturnMessage());
        assertArrayEquals(original, found.getData());
    }

    @Test
    void testACircleWithoutATrusteeRowIsAnsweredAsBefore() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", Kind.SMALL, 'M');

        // Member1 has no Trustee row in B: the Circle is refused before any name is looked at, so the answer is the same for both.
        final FetchDataResponse existing = fetch(bean, MEMBER_1, CIRCLE_3_ID, "Plan");
        final FetchDataResponse missing = fetch(bean, MEMBER_1, CIRCLE_3_ID, "No Such Name");
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), existing.getReturnCode());
        assertEquals(existing.getReturnCode(), missing.getReturnCode());
        assertEquals(existing.getReturnMessage(), missing.getReturnMessage());
        assertTrue(existing.getMetadata().isEmpty());
    }

    @Test
    void testAnObjectOfACircleWithoutATrusteeRowDoesNotMakeANameAmbiguous() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        final byte[] mine = put(bean, MEMBER_1, CIRCLE_1_ID, "Plan", Kind.SMALL, 'A').content();
        put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", Kind.SMALL, 'M');

        // Member1 is not in B, so only the own object counts, and it is found, not refused.
        final FetchDataResponse found = fetch(bean, MEMBER_1, null, "Plan");
        assertTrue(found.isOk(), found.getReturnMessage());
        assertArrayEquals(mine, found.getData());
    }

    // =========================================================================
    // Inside one Circle
    // =========================================================================

    @Test
    void testObjectInRootAndObjectInSubfolderAreAmbiguousAndEachIdStillWorks() {
        final ShareBean bean = prepareShareBean();
        final String folder = add(bean, MEMBER_1, CIRCLE_1_ID, null, "sub", Constants.FOLDER_TYPENAME, null).getDataId();
        final String inRoot = add(bean, MEMBER_1, CIRCLE_1_ID, null, "plan.pdf", Constants.DATA_TYPENAME, generateData(10)).getDataId();
        final String inFolder = add(bean, MEMBER_1, CIRCLE_1_ID, folder, "plan.pdf", Constants.DATA_TYPENAME, generateData(10)).getDataId();

        assertRefused(fetch(bean, MEMBER_1, CIRCLE_1_ID, "plan.pdf"), WITH_CIRCLE);
        assertRefused(fetch(bean, MEMBER_1, null, "plan.pdf"), WITHOUT_CIRCLE);
        for (final String id : List.of(inRoot, inFolder)) {
            final FetchDataRequest byId = prepareRequest(FetchDataRequest.class, MEMBER_1);
            byId.setDataId(id);
            assertEquals(id, bean.fetchData(byId).getMetadata().getFirst().getDataId());
        }

        // Once one of the two is gone, the name is the other.
        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setCircleId(CIRCLE_1_ID);
        delete.setDataId(inFolder);
        assertTrue(bean.processData(delete).isOk());
        entityManager.clear();
        assertEquals(inRoot, fetch(bean, MEMBER_1, CIRCLE_1_ID, "plan.pdf").getMetadata().getFirst().getDataId());
        assertEquals(inRoot, fetch(bean, MEMBER_1, null, "plan.pdf").getMetadata().getFirst().getDataId());
    }

    @Test
    void testAFolderAndAnObjectOfTheSameNameAreAmbiguous() {
        final ShareBean bean = prepareShareBean();
        final String folder = add(bean, MEMBER_1, CIRCLE_1_ID, null, "sub", Constants.FOLDER_TYPENAME, null).getDataId();
        add(bean, MEMBER_1, CIRCLE_1_ID, null, "dir", Constants.FOLDER_TYPENAME, null);
        add(bean, MEMBER_1, CIRCLE_1_ID, folder, "dir", Constants.DATA_TYPENAME, generateData(10));

        assertRefused(fetch(bean, MEMBER_1, CIRCLE_1_ID, "dir"), WITH_CIRCLE);
    }

    @Test
    void testTheRootOfACircleIsFoundByItsNameWithACircle() {
        final ShareBean bean = prepareShareBean();

        final FetchDataResponse root = fetch(bean, MEMBER_1, CIRCLE_1_ID, "/");
        assertTrue(root.isOk(), root.getReturnMessage());
        // Without a Circle the member is in two, so the name of the root is in both.
        assertRefused(fetch(bean, MEMBER_1, null, "/"), WITHOUT_CIRCLE);
    }

    // =========================================================================
    // How a name is matched
    // =========================================================================

    @Test
    void testTheNameIsMatchedIgnoringCase() {
        final ShareBean bean = prepareShareBean();
        add(bean, MEMBER_1, CIRCLE_1_ID, null, "Plan.pdf", Constants.DATA_TYPENAME, generateData(10));
        for (final String name : List.of("Plan.pdf", "plan.pdf", "PLAN.PDF", "  pLAN.pdf ")) {
            final FetchDataResponse found = fetch(bean, MEMBER_1, CIRCLE_1_ID, name);
            assertTrue(found.isOk(), name + ": " + found.getReturnMessage());
            assertEquals("Plan.pdf", found.getMetadata().getFirst().getDataName(), name);
            assertTrue(fetch(bean, MEMBER_1, null, name).isOk(), name);
        }
    }

    @Test
    void testTheFullCaseFoldIsUsed() {
        final ShareBean bean = prepareShareBean();
        add(bean, MEMBER_1, CIRCLE_1_ID, null, "Straße", Constants.DATA_TYPENAME, generateData(10));

        for (final String name : List.of("Straße", "STRASSE", "strasse")) {
            final FetchDataResponse found = fetch(bean, MEMBER_1, CIRCLE_1_ID, name);
            assertTrue(found.isOk(), name + ": " + found.getReturnMessage());
            assertEquals("Straße", found.getMetadata().getFirst().getDataName(), name);
        }
    }

    @Test
    void testTheSpacesOfANameAreMadePlainAndSingle() {
        final ShareBean bean = prepareShareBean();
        add(bean, MEMBER_1, CIRCLE_1_ID, null, "Screenshot 10.00 AM", Constants.DATA_TYPENAME, generateData(10));

        for (final String name : List.of("Screenshot 10.00 AM", "screenshot 10.00  AM", "Screenshot　 10.00 AM")) {
            assertTrue(fetch(bean, MEMBER_1, CIRCLE_1_ID, name).isOk(), name);
        }
    }

    @Test
    void testTheLongestNameIsFoundByItsLongestSpelling() {
        final ShareBean bean = prepareShareBean();
        final String name = "\u1E2F".repeat(Constants.MAX_DATA_NAME_LENGTH);
        add(bean, MEMBER_1, CIRCLE_1_ID, null, name, Constants.DATA_TYPENAME, generateData(10));

        // The capital I with a dot above folds to an i without one, so four characters stand for one of the name.
        final String spelling = "I\u0307\u0308\u0301";
        final FetchDataResponse found = fetch(bean, MEMBER_1, CIRCLE_1_ID, spelling.repeat(Constants.MAX_DATA_NAME_LENGTH));
        assertTrue(found.isOk(), found.getReturnMessage());
        assertEquals(name, found.getMetadata().getFirst().getDataName());
        assertRefused(fetch(bean, MEMBER_1, CIRCLE_1_ID, spelling.repeat(Constants.MAX_DATA_NAME_LENGTH + 1)), "The name " + NameForms.TOO_LONG_FOLDED + ".");
    }

    @Test
    void testAVeryLongNameIsRefusedAtOnce() {
        final ShareBean bean = prepareShareBean();
        final FetchDataRequest request = prepareSessionRequest(FetchDataRequest.class, session(MEMBER_1));
        request.setCircleId(CIRCLE_1_ID);
        request.setDataName(MANY_MARKS);

        assertRefused(assertTimeout(MANY_MARKS_LIMIT, () -> bean.fetchData(request)), "The name " + NameForms.TOO_LONG_FOLDED + ".");
    }

    @Test
    void testTheDataIdWinsOverTheName() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        final String mine = put(bean, MEMBER_1, CIRCLE_1_ID, "Plan", Kind.SMALL, 'A').id();
        final String theirs = put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", Kind.SMALL, 'M').id();
        final String other = add(bean, MEMBER_1, CIRCLE_1_ID, null, "Other", Constants.DATA_TYPENAME, generateData(10)).getDataId();

        // The name is ignored, even when it is ambiguous or names another object.
        for (final String name : List.of("Plan", "Other", "No Such Name")) {
            final FetchDataRequest request = request(MEMBER_3, null, name);
            request.setDataId(mine);
            assertEquals(mine, bean.fetchData(request).getMetadata().getFirst().getDataId(), name);
            final FetchDataRequest inB = request(MEMBER_3, CIRCLE_3_ID, name);
            inB.setDataId(theirs);
            assertEquals(theirs, bean.fetchData(inB).getMetadata().getFirst().getDataId(), name);
        }
        final FetchDataRequest otherOne = request(MEMBER_1, null, "Plan");
        otherOne.setDataId(other);
        assertEquals(other, bean.fetchData(otherOne).getMetadata().getFirst().getDataId());
    }

    // =========================================================================
    // What belongs to a feature
    // =========================================================================

    @Test
    void testAnEntryOfASwitchedOffFeatureIsNotAMatch() {
        final ShareBean bean = prepareShareBean();
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        add(bean, MEMBER_1, CIRCLE_1_ID, null, "memo", Constants.DATA_TYPENAME, generateData(10));
        // The entries are newer than the object.
        assertTrue(entry(features, MEMBER_2, "note", "memo").isOk());
        assertTrue(entry(features, MEMBER_2, "note", "ghost").isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());

        for (final String circleId : new String[] { null, CIRCLE_1_ID }) {
            final FetchDataResponse found = fetch(bean, MEMBER_1, circleId, "memo");
            assertTrue(found.isOk(), found.getReturnMessage());
            assertEquals(Constants.DATA_TYPENAME, found.getMetadata().getFirst().getTypeName());
            // Only hidden matches is as if there were none.
            final FetchDataResponse none = fetch(bean, MEMBER_1, circleId, "ghost");
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), none.getReturnCode());
            assertEquals(NOT_FOUND, none.getReturnMessage());
        }
    }

    @Test
    void testAnEntryPastItsAgeIsNotAMatch() {
        final ShareBean bean = prepareShareBean();
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        add(bean, MEMBER_1, CIRCLE_1_ID, null, "stamp", Constants.DATA_TYPENAME, generateData(10));
        assertTrue(entry(features, MEMBER_2, "tick", "stamp").isOk());
        assertTrue(entry(features, MEMBER_2, "tick", "alone").isOk());
        entityManager.flush();
        // Two hours ago; a tick is kept for one.
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added) where kind = 'tick'").executeUpdate();
        entityManager.clear();

        final FetchDataResponse found = fetch(bean, MEMBER_1, CIRCLE_1_ID, "stamp");
        assertTrue(found.isOk(), found.getReturnMessage());
        assertEquals(Constants.DATA_TYPENAME, found.getMetadata().getFirst().getTypeName());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), fetch(bean, MEMBER_1, CIRCLE_1_ID, "alone").getReturnCode());
    }

    @Test
    void testAVisibleEntryOfTheSameNameMakesTheNameAmbiguous() {
        final ShareBean bean = prepareShareBean();
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        add(bean, MEMBER_1, CIRCLE_1_ID, null, "plan.pdf", Constants.DATA_TYPENAME, generateData(10));
        assertTrue(entry(features, MEMBER_2, "note", "plan.pdf").isOk());

        assertRefused(fetch(bean, MEMBER_1, CIRCLE_1_ID, "plan.pdf"), WITH_CIRCLE);
        assertRefused(fetch(bean, MEMBER_1, null, "plan.pdf"), WITHOUT_CIRCLE);
    }

    // =========================================================================
    // What the answer tells
    // =========================================================================

    @Test
    void testAnObjectOnlyInACircleTheRequesterCannotReadIsAnsweredAsAMissingName() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        put(bean, MEMBER_5, CIRCLE_3_ID, "Hidden Plan", Kind.SMALL, 'M');
        put(bean, MEMBER_5, CIRCLE_3_ID, "Hidden Twin", Kind.SMALL, 'M');
        final String sub = add(bean, MEMBER_4, CIRCLE_3_ID, null, "sub", Constants.FOLDER_TYPENAME, null).getDataId();
        add(bean, MEMBER_4, CIRCLE_3_ID, sub, "Hidden Twin", Constants.DATA_TYPENAME, generateData(10));

        // Member1 is no Trustee of B: what is there is neither found nor counted, and the answer is the one of a name which exists nowhere.
        final FetchDataResponse nowhere = fetch(bean, MEMBER_1, null, "No Such Name");
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), nowhere.getReturnCode());
        for (final String name : List.of("Hidden Plan", "Hidden Twin")) {
            final FetchDataResponse hidden = fetch(bean, MEMBER_1, null, name);
            assertEquals(nowhere.getReturnCode(), hidden.getReturnCode(), name);
            assertEquals(nowhere.getReturnMessage(), hidden.getReturnMessage(), name);
            assertTrue(hidden.getMetadata().isEmpty(), name);
            assertNull(hidden.getData(), name);
        }
    }

    @Test
    void testAForeignAndANonExistentCircleAreAnsweredAlike() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", Kind.SMALL, 'M');
        put(bean, MEMBER_1, CIRCLE_1_ID, "Mine", Kind.SMALL, 'A');
        final String nonExistent = "11111111-2222-4333-8444-555555555555";

        final FetchDataResponse reference = fetch(bean, MEMBER_1, nonExistent, "No Such Name");
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), reference.getReturnCode());
        // The text names the Circle which was given, which the requester knows; nothing else differs.
        final String expected = reference.getReturnMessage().replace(nonExistent, "<circle>");
        assertTrue(expected.contains("<circle>"), expected);
        for (final String name : List.of("Plan", "Mine", "No Such Name")) {
            final FetchDataResponse foreign = fetch(bean, MEMBER_1, CIRCLE_3_ID, name);
            final FetchDataResponse unknown = fetch(bean, MEMBER_1, nonExistent, name);
            assertEquals(reference.getReturnCode(), foreign.getReturnCode(), name);
            assertEquals(reference.getReturnCode(), unknown.getReturnCode(), name);
            assertEquals(expected, foreign.getReturnMessage().replace(CIRCLE_3_ID, "<circle>"), name);
            assertEquals(expected, unknown.getReturnMessage().replace(nonExistent, "<circle>"), name);
            assertTrue(foreign.getMetadata().isEmpty(), name);
            assertTrue(unknown.getMetadata().isEmpty(), name);
        }
    }

    @Test
    void testARequesterWithTheAdminLevelIsAnsweredAsOneWithRead() {
        final ShareBean bean = prepareShareBean();
        raiseMalloryInB();
        put(bean, MEMBER_1, CIRCLE_1_ID, "Plan", Kind.SMALL, 'A');
        put(bean, MEMBER_5, CIRCLE_3_ID, "Plan", Kind.SMALL, 'M');
        put(bean, MEMBER_1, CIRCLE_1_ID, "Single", Kind.SMALL, 'A');

        final List<FetchDataResponse> read = answersOfMember3(bean);
        assertEquals(TrustLevel.READ, levelOf(MEMBER_3_ID, CIRCLE_1_ID));
        setLevel(MEMBER_1, CIRCLE_1_ID, MEMBER_3_ID, TrustLevel.ADMIN);
        setLevel(MEMBER_4, CIRCLE_3_ID, MEMBER_3_ID, TrustLevel.ADMIN);
        final List<FetchDataResponse> admin = answersOfMember3(bean);

        assertEquals(read.size(), admin.size());
        for (int i = 0; i < read.size(); i++) {
            assertEquals(read.get(i).getReturnCode(), admin.get(i).getReturnCode(), "answer " + i);
            assertEquals(read.get(i).getReturnMessage(), admin.get(i).getReturnMessage(), "answer " + i);
        }
        assertRefused(admin.get(0), WITHOUT_CIRCLE);
        assertTrue(admin.get(1).isOk(), admin.get(1).getReturnMessage());
        assertEquals(CIRCLE_1_ID, admin.get(1).getMetadata().getFirst().getCircleId());
        assertTrue(admin.get(2).isOk(), admin.get(2).getReturnMessage());
    }

    @Test
    void testANameInAChamberIsMatchedAsStoredTextAndNotAsAPlainName() {
        final ShareBean bean = prepareShareBean();
        final ProcessCircleRequest create = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        create.setAction(Action.CREATE);
        create.setCircleName("a chamber");
        create.setChamber(true);
        create.setCircleKey("{\"e2e\":1,\"version\":1}");
        final ProcessCircleResponse created = prepareManagementBean().processCircle(create);
        assertTrue(created.isOk(), created.getReturnMessage());
        final String chamber = created.getCircleId();
        // What a client of a chamber sends as the name: text which the stone cannot read.
        final String sealed = "EDSE-sealed-name-1";
        final String stored = add(bean, MEMBER_1, chamber, null, sealed, Constants.DATA_TYPENAME, null).getDataId();

        // Found only by the text which is stored, so the plain name the client meant finds nothing; the dataId is the way.
        final FetchDataResponse byStored = fetch(bean, MEMBER_1, chamber, sealed);
        assertTrue(byStored.isOk(), byStored.getReturnMessage());
        assertEquals(stored, byStored.getMetadata().getFirst().getDataId());
        final FetchDataResponse byPlain = fetch(bean, MEMBER_1, chamber, "report.pdf");
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), byPlain.getReturnCode());
        assertEquals(NOT_FOUND, byPlain.getReturnMessage());
    }

    @Test
    void testTheRootNameIsAmbiguousWithoutACircleForAMemberOfTwoCircles() {
        final ShareBean bean = prepareShareBean();

        assertRefused(fetch(bean, MEMBER_1, null, "/"), WITHOUT_CIRCLE);
        assertTrue(fetch(bean, MEMBER_1, CIRCLE_1_ID, "/").isOk());
    }

    @Test
    void testTheFolderOfAFeatureIsFoundByItsDotName() {
        final ShareBean bean = prepareShareBean();
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        assertTrue(entry(features, MEMBER_2, "note", "memo").isOk());

        // A fetch does not refuse a name which starts with a dot, as an add does: the folder of a feature, which is on, is found by it.
        final FetchDataResponse folder = fetch(bean, MEMBER_1, CIRCLE_1_ID, ".board");
        assertTrue(folder.isOk(), folder.getReturnMessage());
        assertEquals(1L, folder.getRecords());
        assertEquals("memo", folder.getMetadata().getFirst().getDataName());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** Member4, who administers B, raises member5 to WRITE there; member5 has no Trustee row in A. */
    private void raiseMalloryInB() {
        final ProcessTrusteeRequest alter = prepareRequest(ProcessTrusteeRequest.class, MEMBER_4);
        alter.setAction(Action.ALTER);
        alter.setCircleId(CIRCLE_3_ID);
        alter.setMemberId(MEMBER_5_ID);
        alter.setTrustLevel(TrustLevel.WRITE);
        assertTrue(prepareManagementBean().processTrustee(alter).isOk());
    }

    /** The answers of member3 to four fetches: a name in two Circles, in one of them, a name found once, and the root without a Circle. */
    private List<FetchDataResponse> answersOfMember3(final ShareBean bean) {
        return List.of(fetch(bean, MEMBER_3, null, "Plan"), fetch(bean, MEMBER_3, CIRCLE_1_ID, "Plan"), fetch(bean, MEMBER_3, null, "Single"),
                fetch(bean, MEMBER_3, null, "/"));
    }

    private void setLevel(final String administrator, final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest alter = prepareRequest(ProcessTrusteeRequest.class, administrator);
        alter.setAction(Action.ALTER);
        alter.setCircleId(circleId);
        alter.setMemberId(memberId);
        alter.setTrustLevel(level);
        final var response = prepareManagementBean().processTrustee(alter);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private TrustLevel levelOf(final String memberId, final String circleId) {
        return entityManager.createQuery("select t.trustLevel from TrusteeEntity t where t.member.externalId = :m and t.circle.externalId = :c", TrustLevel.class)
                .setParameter("m", memberId).setParameter("c", circleId).getSingleResult();
    }

    private FetchDataRequest request(final String account, final String circleId, final String name) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, account);
        request.setCircleId(circleId);
        request.setDataName(name);

        return request;
    }

    private FetchDataResponse fetch(final ShareBean bean, final String account, final String circleId, final String name) {
        return bean.fetchData(request(account, circleId, name));
    }

    private ProcessDataResponse add(final ShareBean bean, final String account, final String circleId, final String folderId, final String name,
            final String typeName, final byte[] content) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setFolderId(folderId);
        request.setDataName(name);
        request.setTypeName(typeName);
        request.setData(content);
        final ProcessDataResponse response = bean.processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response;
    }

    /**
     * Adds an object of the kind to the root folder of the Circle, as the member.
     * The content is a run of the given letter; a folder and an empty object
     * have none, and the large content is uploaded.
     */
    private Made put(final ShareBean bean, final String account, final String circleId, final String name, final Kind kind, final char letter) {
        final byte[] content = new byte[(kind == Kind.LARGE) ? LARGE : 16];
        Arrays.fill(content, (byte) letter);
        final String type = (kind == Kind.FOLDER) ? Constants.FOLDER_TYPENAME : Constants.DATA_TYPENAME;
        final ProcessDataResponse added = add(bean, account, circleId, null, name, type, (kind == Kind.SMALL) ? content.clone() : null);
        if (kind == Kind.FOLDER) {
            add(bean, account, circleId, added.getDataId(), "child.txt", Constants.DATA_TYPENAME, content.clone());
        }
        if (kind == Kind.LARGE) {
            final ProcessDataResponse uploaded = bean.uploadContent(session(account), added.getDataId(), new ByteArrayInputStream(content), content.length, null);
            assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        }

        return new Made(added.getDataId(), (kind == Kind.SMALL) ? content : new byte[0]);
    }

    /** An object which was added: its dataId and the content it has. */
    private record Made(String id, byte[] content) {}

    /** The Circle of the object an answer is about, after checking that the answer is what the kind of object gives. */
    private String onlyOf(final Kind kind, final FetchDataResponse response, final byte[] content) {
        switch (kind) {
            case SMALL -> {
                assertTrue(response.isOk(), response.getReturnMessage());
                assertArrayEquals(content, response.getData());
            }
            case EMPTY -> {
                assertTrue(response.isOk(), response.getReturnMessage());
                assertEquals(0L, response.getRecords());
            }
            case LARGE -> assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), response.getReturnCode());
            case FOLDER -> assertTrue(response.isOk(), response.getReturnMessage());
        }

        return response.getMetadata().getFirst().getCircleId();
    }

    /** Runs the call with the largest content the answer holds inline lowered, so the content of a large object is not returned. */
    private FetchDataResponse lowered(final Kind kind, final Supplier<FetchDataResponse> call) {
        final String key = StandardSetting.DATA_MAX_INLINE_SIZE.getKey();
        final String before = settings.get(key);
        if (kind == Kind.LARGE) {
            settings.set(key, "1000");
        }
        try {
            return call.get();
        } finally {
            settings.set(key, before);
        }
    }

    private static void assertRefused(final FetchDataResponse response, final String message) {
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(message, response.getReturnMessage());
        assertTrue(response.getMetadata().isEmpty());
        assertNull(response.getData());
    }

    private EntryResponse entry(final FeatureBean features, final String account, final String kind, final String name) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setName(name);
        body.setContent(Base64.getEncoder().encodeToString("text".getBytes(StandardCharsets.UTF_8)));

        return features.addEntry(session(account), CIRCLE_1_ID, BOARD, body);
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }
}
