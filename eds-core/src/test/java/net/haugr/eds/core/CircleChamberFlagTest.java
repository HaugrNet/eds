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
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The kind of a Circle: a room or a chamber from its creation,
 * kept by the stone for the life of the Circle, answered to everybody who
 * sees it, and the rules of the shared value which follow from it. In the
 * test data circle1 is a room, which member1 administers.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class CircleChamberFlagTest extends DatabaseSetup {

    private static final int ILLEGAL = ReturnCode.ILLEGAL_ACTION.getCode();
    private static final int INVALID = ReturnCode.VERIFICATION_WARNING.getCode();
    private static final int PRECONDITION = ReturnCode.PRECONDITION_FAILED.getCode();
    private static final String SECRET_1 = "wrapped-for-member1:AAAA";
    private static final String SECRET_2 = "wrapped-for-member2:BBBB";
    private static final String SECRET_3 = "wrapped-for-member3:CCCC";

    // =========================================================================
    // The creation
    // =========================================================================

    @Test
    void testAChamberIsMadeWithItsKindAndItsFirstSharedValueAndEveryoneSeesTheKind() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessCircleResponse created = bean.processCircle(create(MEMBER_1, "a chamber", true, chamber(1)));
        assertTrue(created.isOk(), created.getReturnMessage());

        // The Trustee: the kind and the shared value.
        final Circle own = circleOf(bean, MEMBER_1, created.getCircleId());
        assertTrue(own.isChamber());
        assertNull(own.getCircleKey(), "A list carries no shared value.");
        assertEquals(chamber(1), singleOf(bean, MEMBER_1, created.getCircleId()).getCircleKey());
        // The Stone Administrator, who is no Trustee: the kind, not the value.
        final Circle administrators = circleOf(bean, Constants.ADMIN_ACCOUNT, created.getCircleId());
        assertTrue(administrators.isChamber());
        assertNull(administrators.getCircleKey());
        assertNull(singleOf(bean, Constants.ADMIN_ACCOUNT, created.getCircleId()).getCircleKey());

        // Another Member who sees the Circle without being in it.
        final Settings showAll = newSettings();
        showAll.set(StandardSetting.SHOW_CIRCLES.getKey(), "true");
        final Circle other = circleOf(prepareManagementBean(showAll), MEMBER_4, created.getCircleId());
        assertTrue(other.isChamber());
        assertNull(other.getCircleKey());
        final Circle otherAlone = singleOf(prepareManagementBean(showAll), MEMBER_4, created.getCircleId());
        assertTrue(otherAlone.isChamber());
        assertNull(otherAlone.getCircleKey());
    }

    @Test
    void testARoomIsMadeWithoutTheKindOrWithFalseAndIsNoChamberInEveryAnswer() {
        final ManagementBean bean = prepareManagementBean();
        final String absent = bean.processCircle(create(MEMBER_1, "room one", null, null)).getCircleId();
        final String no = bean.processCircle(create(MEMBER_1, "room two", false, null)).getCircleId();

        for (final String id : List.of(absent, no, CIRCLE_1_ID)) {
            assertFalse(circleOf(bean, MEMBER_1, id).isChamber());
            assertFalse(circleOf(bean, Constants.ADMIN_ACCOUNT, id).isChamber());
        }
    }

    @Test
    void testARoomTakesNoSharedValueAndNothingIsLeftBehind() {
        final ManagementBean bean = prepareManagementBean();

        // Absent and false, with any text and with a value of the convention.
        assertEquals(ILLEGAL, bean.processCircle(create(MEMBER_1, "no chamber", null, "any text")).getReturnCode());
        assertEquals(ILLEGAL, bean.processCircle(create(MEMBER_1, "no chamber", false, chamber(1))).getReturnCode());

        // No Circle, and the name was not taken: the next request may use it.
        assertTrue(circles(bean, Constants.ADMIN_ACCOUNT).stream().noneMatch(circle -> "no chamber".equals(circle.getCircleName())));
        assertTrue(bean.processCircle(create(MEMBER_1, "no chamber", false, null)).isOk());
    }

    @Test
    void testAChamberNeedsItsFirstSharedValueOfTheConvention() {
        final ManagementBean bean = prepareManagementBean();

        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "bad chamber", true, null)).getReturnCode());
        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "bad chamber", true, "not json")).getReturnCode());
        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "bad chamber", true, "{\"free\":\"text\"}")).getReturnCode());
        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "bad chamber", true, chamber(0))).getReturnCode());
        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "bad chamber", true, chamber(2))).getReturnCode());
        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "bad chamber", true, "")).getReturnCode());
        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "bad chamber", true, "{\"\":".repeat(1001))).getReturnCode());

        assertTrue(circles(bean, Constants.ADMIN_ACCOUNT).stream().noneMatch(circle -> "bad chamber".equals(circle.getCircleName())));
        assertTrue(bean.processCircle(create(MEMBER_1, "bad chamber", true, chamber(1))).isOk());
    }

    /** The version and the tag are read exactly: nothing wraps around an int, and only the number 1 is the tag. */
    @Test
    void testTheSharedValueIsReadExactly() {
        final ManagementBean bean = prepareManagementBean();

        for (final String bad : List.of("{\"e2e\":1,\"version\":4294967297}", "{\"e2e\":1,\"version\":4294967298}", "{\"e2e\":1,\"version\":1.5}",
                "{\"e2e\":1.5,\"version\":1}", "{\"e2e\":\"1\",\"version\":1}", "{\"e2e\":4294967297,\"version\":1}", "{\"e2e\":1,\"version\":\"1\"}",
                "{\"e2e\":1,\"version\":-1}", "{\"e2e\":1,\"version\":0}", "{\"e2e\":1,\"version\":null}", "{\"e2e\":null,\"version\":1}", "[1]")) {
            assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "exact", true, bad)).getReturnCode(), bad);
        }
        // The next version too: 4294967298 is not 2, and nothing is stored.
        final String id = bean.processCircle(create(MEMBER_1, "exact", true, chamber(1))).getCircleId();
        assertEquals(INVALID, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, "{\"e2e\":1,\"version\":4294967298}")).getReturnCode());
        assertEquals(chamber(1), singleOf(bean, MEMBER_1, id).getCircleKey());
    }

    /** A key given twice is read as JavaScript reads it: the last one counts (Parsson); pinned, so a change of parser is noticed. */
    @Test
    void testADuplicateKeyIsReadAsTheLastOne() {
        final ManagementBean bean = prepareManagementBean();

        assertTrue(bean.processCircle(create(MEMBER_1, "twice", true, "{\"e2e\":1,\"version\":2,\"version\":1}")).isOk());
        assertEquals(INVALID, bean.processCircle(create(MEMBER_1, "twice again", true, "{\"e2e\":1,\"version\":1,\"version\":2}")).getReturnCode());
    }

    @Test
    void testTheStoneAdministratorMakesAChamberForThemselves() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessCircleResponse created = bean.processCircle(create(Constants.ADMIN_ACCOUNT, "admin own chamber", true, chamber(1)));
        assertTrue(created.isOk(), created.getReturnMessage());
        assertTrue(circleOf(bean, Constants.ADMIN_ACCOUNT, created.getCircleId()).isChamber());
    }

    /** The Stone Administrator is no Trustee of a Circle it did not make: no secrets of it (E2E: it has no keys). */
    @Test
    void testTheStoneAdministratorWhoIsNoTrusteeSetsNoSecrets() {
        final ManagementBean bean = prepareManagementBean();
        final String id = bean.processCircle(create(MEMBER_1, "no admin secrets", true, chamber(1))).getCircleId();

        assertEquals(ILLEGAL, bean.processTrustee(secrets(Constants.ADMIN_ACCOUNT, id, SECRET_1, chamber(2))).getReturnCode());
        assertEquals(chamber(1), singleOf(bean, MEMBER_1, id).getCircleKey());
    }

    /** The window of option B: a chamber with its value, one Trustee and no secret; it reads, and the first secret may still follow. */
    @Test
    void testAChamberWhoseCreatorHasNoSecretYetReadsAndTakesTheFirstSecret() {
        final ManagementBean bean = prepareManagementBean();
        final String id = bean.processCircle(create(MEMBER_1, "unfinished", true, chamber(1))).getCircleId();

        assertNull(secretOf(bean, MEMBER_1, id));
        assertEquals(chamber(1), singleOf(bean, MEMBER_1, id).getCircleKey());
        // A stale belief is refused, the first secret with keyVersion 1 is taken, and so is a repeat of it.
        final ProcessTrusteeRequest stale = secrets(MEMBER_1, id, SECRET_1, null);
        stale.setKeyVersion(0);
        assertEquals(PRECONDITION, bean.processTrustee(stale).getReturnCode());
        final ProcessTrusteeRequest first = secrets(MEMBER_1, id, SECRET_1, null);
        first.setKeyVersion(1);
        assertTrue(bean.processTrustee(first).isOk());
        final ProcessTrusteeRequest again = secrets(MEMBER_1, id, SECRET_2, null);
        again.setKeyVersion(1);
        assertTrue(bean.processTrustee(again).isOk());
        assertEquals(SECRET_2, secretOf(bean, MEMBER_1, id));
    }

    @Test
    void testTheStoneAdministratorMakesNoChamberForAnotherMember() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessCircleRequest chamberForMember = create(Constants.ADMIN_ACCOUNT, "admin chamber", true, chamber(1));
        chamberForMember.setMemberId(MEMBER_2_ID);
        assertEquals(ILLEGAL, bean.processCircle(chamberForMember).getReturnCode());

        // A room for another Member is as before.
        final ProcessCircleRequest roomForMember = create(Constants.ADMIN_ACCOUNT, "admin room", false, null);
        roomForMember.setMemberId(MEMBER_2_ID);
        assertTrue(bean.processCircle(roomForMember).isOk());
    }

    // =========================================================================
    // updateCircle
    // =========================================================================

    @Test
    void testTheKindIsNeverChangedByAnUpdate() {
        final ManagementBean bean = prepareManagementBean();
        final String chamberId = bean.processCircle(create(MEMBER_1, "kept chamber", true, chamber(1))).getCircleId();

        // The kind it has: accepted, as an idempotent full body.
        assertTrue(bean.processCircle(update(MEMBER_1, chamberId, true, null)).isOk());
        assertTrue(bean.processCircle(update(MEMBER_1, CIRCLE_1_ID, false, null)).isOk());
        // Another kind, in both directions: refused, and the stored kind is the same afterwards.
        assertEquals(ILLEGAL, bean.processCircle(update(MEMBER_1, chamberId, false, null)).getReturnCode());
        assertEquals(ILLEGAL, bean.processCircle(update(MEMBER_1, CIRCLE_1_ID, true, null)).getReturnCode());

        assertTrue(circleOf(prepareManagementBean(), MEMBER_1, chamberId).isChamber());
        assertFalse(circleOf(prepareManagementBean(), MEMBER_1, CIRCLE_1_ID).isChamber());
    }

    @Test
    void testAnUpdateNeverCarriesASharedValue() {
        final ManagementBean bean = prepareManagementBean();
        final String chamberId = bean.processCircle(create(MEMBER_1, "fixed chamber", true, chamber(1))).getCircleId();

        // A room, and a chamber (also with the next version, and with the stored one).
        assertEquals(ILLEGAL, bean.processCircle(update(MEMBER_1, CIRCLE_1_ID, null, chamber(1))).getReturnCode());
        assertEquals(ILLEGAL, bean.processCircle(update(MEMBER_1, chamberId, null, chamber(2))).getReturnCode());
        assertEquals(ILLEGAL, bean.processCircle(update(MEMBER_1, chamberId, true, chamber(1))).getReturnCode());
        assertEquals(ILLEGAL, bean.processCircle(update(MEMBER_1, chamberId, null, "")).getReturnCode());

        assertNull(circleOf(bean, MEMBER_1, CIRCLE_1_ID).getCircleKey());
        assertEquals(chamber(1), singleOf(bean, MEMBER_1, chamberId).getCircleKey());
        // A rename goes on as before.
        final ProcessCircleRequest rename = update(MEMBER_1, chamberId, null, null);
        rename.setCircleName("renamed chamber");
        assertTrue(bean.processCircle(rename).isOk());
    }

    // =========================================================================
    // setSecrets
    // =========================================================================

    @Test
    void testASharedValueIsNotSetOnARoomAndNothingOfTheRequestIsSet() {
        final ManagementBean bean = prepareManagementBean();

        // As the old Rune made a chamber: the room first, the value after (with a version or without).
        final ProcessTrusteeRequest withVersion = secrets(MEMBER_1, CIRCLE_1_ID, SECRET_1, chamber(1));
        withVersion.setKeyVersion(0);
        assertEquals(ILLEGAL, bean.processTrustee(withVersion).getReturnCode());
        assertEquals(ILLEGAL, bean.processTrustee(secrets(MEMBER_1, CIRCLE_1_ID, SECRET_1, chamber(1))).getReturnCode());
        assertEquals(ILLEGAL, bean.processTrustee(secrets(MEMBER_1, CIRCLE_1_ID, SECRET_1, "free text")).getReturnCode());

        assertNull(circleOf(bean, MEMBER_1, CIRCLE_1_ID).getCircleKey());
        assertFalse(circleOf(bean, MEMBER_1, CIRCLE_1_ID).isChamber());
        // The secret of the same requests was not set (all or nothing).
        assertNull(secretOf(bean, MEMBER_1, CIRCLE_1_ID));
        // The secrets of a room stay free, as before.
        assertTrue(bean.processTrustee(secrets(MEMBER_1, CIRCLE_1_ID, SECRET_1, null)).isOk());
        assertEquals(SECRET_1, secretOf(bean, MEMBER_1, CIRCLE_1_ID));
    }

    @Test
    void testAChamberTakesOnlyItsStoredVersionOrTheNextWithOrWithoutTheKeyVersion() {
        final ManagementBean bean = prepareManagementBean();
        final String id = bean.processCircle(create(MEMBER_1, "versions", true, chamber(1))).getCircleId();

        // Two or more above the stored, and below it, without a keyVersion.
        assertEquals(PRECONDITION, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, chamber(3))).getReturnCode());
        assertEquals(PRECONDITION, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, chamber(5))).getReturnCode());
        // The stored version with another value.
        assertEquals(PRECONDITION, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, "{\"e2e\":1,\"version\":1,\"other\":true}")).getReturnCode());
        assertEquals(chamber(1), singleOf(bean, MEMBER_1, id).getCircleKey());

        // The next version, secrets and value together.
        assertTrue(bean.processTrustee(secrets(MEMBER_1, id, SECRET_2, chamber(2))).isOk());
        assertEquals(chamber(2), singleOf(bean, MEMBER_1, id).getCircleKey());
        assertEquals(SECRET_2, secretOf(bean, MEMBER_1, id));
        // And never down.
        assertEquals(PRECONDITION, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, chamber(1))).getReturnCode());
        // The stored one again with the same value is accepted.
        assertTrue(bean.processTrustee(secrets(MEMBER_1, id, SECRET_3, chamber(2))).isOk());
    }

    @Test
    void testAChamberRefusesAValueWhichIsNotOfTheConventionAndNothingIsSet() {
        final ManagementBean bean = prepareManagementBean();
        final String id = bean.processCircle(create(MEMBER_1, "convention", true, chamber(1))).getCircleId();

        assertEquals(INVALID, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, "")).getReturnCode());
        assertEquals(INVALID, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, chamber(0))).getReturnCode());
        assertEquals(INVALID, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, "free text")).getReturnCode());
        assertEquals(INVALID, bean.processTrustee(secrets(MEMBER_1, id, SECRET_1, "{\"e2e\":2,\"version\":2}")).getReturnCode());
        final ProcessTrusteeRequest versioned = secrets(MEMBER_1, id, SECRET_1, "{\"\":".repeat(1001));
        versioned.setKeyVersion(1);
        assertEquals(INVALID, bean.processTrustee(versioned).getReturnCode());

        assertEquals(chamber(1), singleOf(bean, MEMBER_1, id).getCircleKey());
        assertNull(secretOf(bean, MEMBER_1, id));
    }

    @Test
    void testTheKeyVersionOfANewChamberIsOneAndAFirstSecretFollowsTheCreation() {
        final ManagementBean bean = prepareManagementBean();
        final String id = bean.processCircle(create(MEMBER_1, "two steps", true, chamber(1))).getCircleId();

        // 0 is a belief which is wrong against a chamber at version 1.
        final ProcessTrusteeRequest zero = secrets(MEMBER_1, id, SECRET_1, null);
        zero.setKeyVersion(0);
        assertEquals(PRECONDITION, bean.processTrustee(zero).getReturnCode());
        assertNull(secretOf(bean, MEMBER_1, id));

        // Rune's creation: the first secret, version 1, no shared value (null leaves the stored one).
        final ProcessTrusteeRequest one = secrets(MEMBER_1, id, SECRET_1, null);
        one.setKeyVersion(1);
        final ProcessTrusteeResponse response = bean.processTrustee(one);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(SECRET_1, secretOf(bean, MEMBER_1, id));
        assertEquals(chamber(1), singleOf(bean, MEMBER_1, id).getCircleKey());
    }

    @Test
    void testASecondRequestOnTheOldVersionIsRefusedOnceTheFirstMovedOn() {
        final ManagementBean bean = prepareManagementBean();
        final String id = bean.processCircle(create(MEMBER_1, "stale", true, chamber(1))).getCircleId();

        final ProcessTrusteeRequest first = secrets(MEMBER_1, id, SECRET_1, chamber(2));
        first.setKeyVersion(1);
        assertTrue(bean.processTrustee(first).isOk());
        final ProcessTrusteeRequest second = secrets(MEMBER_1, id, SECRET_2, chamber(2));
        second.setKeyVersion(1);

        assertEquals(PRECONDITION, bean.processTrustee(second).getReturnCode());
        assertEquals(SECRET_1, secretOf(bean, MEMBER_1, id));
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private static String chamber(final int version) {
        return "{\"e2e\":1,\"version\":" + version + "}";
    }

    private static ProcessCircleRequest create(final String account, final String name, final Boolean chamber, final String circleKey) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        request.setChamber(chamber);
        request.setCircleKey(circleKey);
        return request;
    }

    private static ProcessCircleRequest update(final String account, final String circleId, final Boolean chamber, final String circleKey) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setCircleId(circleId);
        request.setChamber(chamber);
        request.setCircleKey(circleKey);
        return request;
    }

    private static ProcessTrusteeRequest secrets(final String account, final String circleId, final String secret, final String circleKey) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.SECRETS);
        request.setCircleId(circleId);
        request.setSecrets(List.of(new TrusteeSecret(MEMBER_1_ID, secret)));
        request.setCircleKey(circleKey);
        return request;
    }

    private static List<Circle> circles(final ManagementBean bean, final String account) {
        final FetchCircleResponse response = bean.fetchCircles(prepareRequest(FetchCircleRequest.class, account));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getCircles();
    }

    private static Circle circleOf(final ManagementBean bean, final String account, final String circleId) {
        return circles(bean, account).stream().filter(circle -> circleId.equals(circle.getCircleId())).findFirst().orElseThrow();
    }

    /** The answer for one Circle, which carries the shared value to a Trustee. */
    private static Circle singleOf(final ManagementBean bean, final String account, final String circleId) {
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, account);
        request.setCircleId(circleId);
        final FetchCircleResponse response = bean.fetchCircles(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getCircles().getFirst();
    }

    /** The secret of member1 in the Circle, as member1 reads it; null if there is none. */
    private static String secretOf(final ManagementBean bean, final String account, final String circleId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setCircleId(circleId);
        final FetchTrusteeResponse response = bean.fetchTrustees(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        for (final Trustee trustee : response.getTrustees()) {
            if (MEMBER_1_ID.equals(trustee.getMemberId())) {
                return trustee.getSecret();
            }
        }
        return null;
    }
}
