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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The rules of Rune's calendar declaration: an {@code event} is about
 * oneself, which anyone who may write adds and its author and the
 * Administrators change and remove; an {@code activity} is for other people
 * and for the group, which only Administrators add, change and remove.</p>
 *
 * <p>The declaration is Rune's file; without Rune's sources these tests are
 * skipped. In circle1, member1 is an Administrator, member2 may write and
 * member3 may only read.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class CalendarRulesTest extends DatabaseSetup {

    private static final Path DECLARATION = Path.of("..", "eds-quarkus", "src", "main", "webui", "src", "features", "declarations", "calendar.json");
    private static final String CALENDAR = "calendar";
    private static final String EVENT = "event";
    private static final String ACTIVITY = "activity";
    private static final String CONTENT = "{\"v\":1,\"ics\":\"BEGIN:VEVENT\\nEND:VEVENT\"}";
    private static final int FORBIDDEN = ReturnCode.AUTHORIZATION_WARNING.getCode();

    @Test
    void testAMemberWhoMayWriteAddsAnEventButNoActivity() throws IOException {
        final FeatureBean features = calendar(CIRCLE_1_ID, MEMBER_1);

        assertTrue(add(features, MEMBER_2, CIRCLE_1_ID, EVENT).isOk());
        assertEquals(FORBIDDEN, add(features, MEMBER_2, CIRCLE_1_ID, ACTIVITY).getReturnCode());
    }

    @Test
    void testAnAdministratorAddsBothKinds() throws IOException {
        final FeatureBean features = calendar(CIRCLE_1_ID, MEMBER_1);

        assertTrue(add(features, MEMBER_1, CIRCLE_1_ID, EVENT).isOk());
        assertTrue(add(features, MEMBER_1, CIRCLE_1_ID, ACTIVITY).isOk());
    }

    @Test
    void testAMemberWhoOnlyReadsAddsNothing() throws IOException {
        final FeatureBean features = calendar(CIRCLE_1_ID, MEMBER_1);

        assertEquals(FORBIDDEN, add(features, MEMBER_3, CIRCLE_1_ID, EVENT).getReturnCode());
        assertEquals(FORBIDDEN, add(features, MEMBER_3, CIRCLE_1_ID, ACTIVITY).getReturnCode());
    }

    @Test
    void testAMemberChangesAndRemovesOnlyHisOwnEvent() throws IOException {
        final FeatureBean features = calendar(CIRCLE_1_ID, MEMBER_1);
        final Entry own = entry(add(features, MEMBER_2, CIRCLE_1_ID, EVENT));
        final Entry other = entry(add(features, MEMBER_1, CIRCLE_1_ID, EVENT));

        assertEquals(FORBIDDEN, change(features, MEMBER_2, CIRCLE_1_ID, other).getReturnCode());
        assertEquals(FORBIDDEN, features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, CALENDAR, other.getEntryId()).getReturnCode());
        assertTrue(change(features, MEMBER_2, CIRCLE_1_ID, own).isOk());
        assertTrue(features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, CALENDAR, own.getEntryId()).isOk());
    }

    @Test
    void testAnAdministratorChangesAndRemovesAnyEventAndActivity() throws IOException {
        final FeatureBean features = calendar(CIRCLE_1_ID, MEMBER_1);
        final Entry event = entry(add(features, MEMBER_2, CIRCLE_1_ID, EVENT));
        final Entry activity = entry(add(features, MEMBER_1, CIRCLE_1_ID, ACTIVITY));

        assertTrue(change(features, MEMBER_1, CIRCLE_1_ID, event).isOk());
        assertTrue(change(features, MEMBER_1, CIRCLE_1_ID, activity).isOk());
        assertTrue(features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, CALENDAR, event.getEntryId()).isOk());
        assertTrue(features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, CALENDAR, activity.getEntryId()).isOk());
    }

    @Test
    void testAMemberWhoMayWriteNeitherChangesNorRemovesAnActivity() throws IOException {
        final FeatureBean features = calendar(CIRCLE_1_ID, MEMBER_1);
        final Entry activity = entry(add(features, MEMBER_1, CIRCLE_1_ID, ACTIVITY));

        assertEquals(FORBIDDEN, change(features, MEMBER_2, CIRCLE_1_ID, activity).getReturnCode());
        assertEquals(FORBIDDEN, features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, CALENDAR, activity.getEntryId()).getReturnCode());
    }

    @Test
    void testTheSystemAdministratorWhoAdministersARoomBehavesAsAnAdministrator() throws IOException {
        final String room = roomOfTheSystemAdministrator();
        final FeatureBean features = calendar(room, Constants.ADMIN_ACCOUNT);

        final Entry event = entry(add(features, MEMBER_2, room, EVENT));
        assertTrue(add(features, Constants.ADMIN_ACCOUNT, room, ACTIVITY).isOk());
        assertEquals(FORBIDDEN, add(features, MEMBER_2, room, ACTIVITY).getReturnCode());
        assertTrue(change(features, Constants.ADMIN_ACCOUNT, room, event).isOk());
        assertTrue(features.removeEntry(session(Constants.ADMIN_ACCOUNT), room, CALENDAR, event.getEntryId()).isOk());
    }

    @Test
    void testAStoneWithTheOldDeclarationDeclaresNoActivity() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        final String old = "{\"feature\":\"calendar\",\"version\":1,\"kinds\":{\"event\":{\"add\":\"WRITE\",\"change\":[\"adders\"],\"remove\":[\"adders\"],\"size\":32768}}}";
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), CALENDAR, old).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, CALENDAR, FeatureState.ON).isOk());

        final EntryResponse refused = add(features, MEMBER_1, CIRCLE_1_ID, ACTIVITY);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertTrue(refused.getReturnMessage().contains("declares no kind 'activity'"), refused.getReturnMessage());
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private FeatureBean calendar(final String room, final String administrator) throws IOException {
        assumeTrue(Files.exists(DECLARATION), "Rune's sources aren't here: " + DECLARATION);
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), CALENDAR, Files.readString(DECLARATION, StandardCharsets.UTF_8)).isOk());
        assertTrue(features.setCircleFeature(session(administrator), room, CALENDAR, FeatureState.ON).isOk());
        return features;
    }

    private String roomOfTheSystemAdministrator() {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setCircleName("administered by the System Administrator");
        final ProcessCircleResponse response = prepareManagementBean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        final ProcessTrusteeRequest trustee = prepareRequest(ProcessTrusteeRequest.class, Constants.ADMIN_ACCOUNT);
        trustee.setAction(Action.ADD);
        trustee.setCircleId(response.getCircleId());
        trustee.setMemberId(MEMBER_2_ID);
        trustee.setTrustLevel(TrustLevel.WRITE);
        final ProcessTrusteeResponse added = prepareManagementBean().processTrustee(trustee);
        assertTrue(added.isOk(), added.getReturnMessage());
        return response.getCircleId();
    }

    private EntryResponse add(final FeatureBean features, final String account, final String room, final String kind) {
        return features.addEntry(session(account), room, CALENDAR, body(kind));
    }

    private EntryResponse change(final FeatureBean features, final String account, final String room, final Entry entry) {
        return features.changeEntry(session(account), room, CALENDAR, entry.getEntryId(), body(null));
    }

    private static Entry entry(final EntryResponse response) {
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getEntries().getFirst();
    }

    private static EntryRequest body(final String kind) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setContent(Base64.getEncoder().encodeToString(CONTENT.getBytes(StandardCharsets.UTF_8)));
        return body;
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }
}
