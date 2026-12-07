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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.FetchDataTypeRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataTypeRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.FeatureResponse;
import net.haugr.eds.api.responses.FetchDataTypeResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataTypeResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>Who may do what in the stone (ACCESS-1): the role ADMIN is no longer
 * enough for the acts of the stone as a whole, which only the Stone
 * Administrator (the account with the mark) does: changing the settings,
 * deleting another account, making a Circle for another Member, offering
 * or withdrawing a feature, and processing or deleting a Data Type. And it
 * is no longer enough for the acts on a Circle (update, rotate, delete,
 * change the level of a Trustee, remove another Member), which need the
 * trust level ADMIN in that Circle, or the mark. Reading stays open to every
 * administrator.</p>
 *
 * <p>In the test data, the Stone Administrator is {@code admin}, member1
 * administers circle1 and circle2, member4 administers circle2 and circle3,
 * member2 writes in all three, member3 reads in circle1. The second
 * administrator ({@code second admin}) is in none of them, unless the test
 * makes it a Trustee.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StoneAdministratorRuleTest extends DatabaseSetup {

    private static final String ONLY_THE_STONE_ADMINISTRATOR = "Cannot complete this request, as it is only allowed for the Stone Administrator.";
    private static final String ONLY_A_CIRCLE_ADMINISTRATOR = "Only a Circle Administrator may perform this action.";
    private static final String NOT_PERMITTED_TO_PROCESS_A_TRUSTEE = "The requesting Account is not permitted to Process a Trustee";
    private static final String ONLY_THE_STONE_ADMINISTRATOR_FEATURES = "Only the Stone Administrator decides which features the stone offers.";

    private static final String FEATURE = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "size": 100}
            }}""";

    // =========================================================================
    // The stone as a whole: only the Stone Administrator
    // =========================================================================

    @Test
    void testASecondAdministratorReadsTheSettingsButDoesNotChangeThem() {
        final ManagementBean bean = prepareManagementBean(newSettings());
        final String other = createAdministrator(bean);

        final SettingResponse read = bean.settings(prepareRequest(SettingRequest.class, other));
        assertTrue(read.isOk(), read.getReturnMessage());
        assertEquals(StandardSetting.values().length, read.getSettings().size());
        assertEquals("EN", read.getSettings().get(StandardSetting.EDS_LOCALE.getKey()));

        // A change, also one which does not change anything, and also one with a value which
        // would be refused: the answer tells nothing about the values.
        for (final String value : new String[] { "DA", "EN", "not a locale" }) {
            final SettingResponse refused = bean.settings(settingRequest(other, StandardSetting.EDS_LOCALE.getKey(), value));
            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode(), value);
            assertEquals(ONLY_THE_STONE_ADMINISTRATOR, refused.getReturnMessage(), value);
        }
        final SettingResponse invalid = bean.settings(settingRequest(other, StandardSetting.PBE_ITERATIONS.getKey(), "-100000"));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), invalid.getReturnCode());
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR, invalid.getReturnMessage());
        final SettingResponse custom = bean.settings(settingRequest(other, "my.setting.key", "value"));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), custom.getReturnCode());
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR, custom.getReturnMessage());

        final SettingResponse after = bean.settings(prepareRequest(SettingRequest.class, other));
        assertEquals("EN", after.getSettings().get(StandardSetting.EDS_LOCALE.getKey()));
        assertEquals(StandardSetting.values().length, after.getSettings().size());

        // The Stone Administrator changes them.
        final SettingResponse changed = bean.settings(settingRequest(Constants.ADMIN_ACCOUNT, StandardSetting.EDS_LOCALE.getKey(), "DA"));
        assertTrue(changed.isOk(), changed.getReturnMessage());
        assertEquals("DA", changed.getSettings().get(StandardSetting.EDS_LOCALE.getKey()));
    }

    @Test
    void testOnlyTheStoneAdministratorDeletesAnotherAccount() {
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);
        final String otherId = dao.findMemberByName(other).getExternalId();

        // A user, an administrator, the Stone Administrator, an account which does not exist, itself:
        // all refused alike, before anything is looked up.
        for (final String id : new String[] { MEMBER_3_ID, ADMIN_ID, UUID.randomUUID().toString(), otherId }) {
            final ProcessMemberResponse refused = bean.processMember(deleteMember(other, id));
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), id);
            assertEquals(ONLY_THE_STONE_ADMINISTRATOR, refused.getReturnMessage(), id);
        }
        assertNotNull(dao.findMemberByName(MEMBER_3));
        assertNotNull(dao.findMemberByName(Constants.ADMIN_ACCOUNT));
        assertNotNull(dao.findMemberByName(other));

        // The Stone Administrator deletes a user, and an administrator; not itself.
        assertTrue(bean.processMember(deleteMember(Constants.ADMIN_ACCOUNT, MEMBER_5_ID)).isOk());
        assertTrue(bean.processMember(deleteMember(Constants.ADMIN_ACCOUNT, otherId)).isOk());
        final ProcessMemberResponse itself = bean.processMember(deleteMember(Constants.ADMIN_ACCOUNT, ADMIN_ID));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), itself.getReturnCode());
        assertEquals("It is not permitted to delete yourself.", itself.getReturnMessage());
    }

    @Test
    void testAnAdministratorWhoIsNotTheStoneAdministratorMayLeave() {
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);

        final ProcessMemberRequest leave = prepareRequest(ProcessMemberRequest.class, other);
        leave.setAction(Action.DELETE);
        final ProcessMemberResponse response = bean.processMember(leave);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertNull(dao.findMemberByName(other));
    }

    @Test
    void testASecondAdministratorMakesACircleOfItsOwn() {
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);
        final String otherId = dao.findMemberByName(other).getExternalId();

        // The Member it names is ignored: it owns the Circle.
        final ProcessCircleRequest request = createCircle(other, "Made by the other", MEMBER_2_ID);
        final ProcessCircleResponse response = bean.processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(otherId, onlyTrusteeOf(bean, other, response.getCircleId()));

        // The same for a user, as before.
        final ProcessCircleResponse user = bean.processCircle(createCircle(MEMBER_1, "Made by a user", MEMBER_2_ID));
        assertTrue(user.isOk(), user.getReturnMessage());
        assertEquals(MEMBER_1_ID, onlyTrusteeOf(bean, MEMBER_1, user.getCircleId()));

        // The Stone Administrator makes a Circle for another Member.
        final ProcessCircleResponse named = bean.processCircle(createCircle(Constants.ADMIN_ACCOUNT, "Made for another", MEMBER_2_ID));
        assertTrue(named.isOk(), named.getReturnMessage());
        assertEquals(MEMBER_2_ID, onlyTrusteeOf(bean, MEMBER_2, named.getCircleId()));
    }

    @Test
    void testOnlyTheStoneAdministratorDeclaresFeatures() {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);

        final FeatureResponse put = features.putFeature(session(other), FEATURE, DECLARATION);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), put.getReturnCode());
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR_FEATURES, put.getReturnMessage());
        assertTrue(features.features(session(Constants.ADMIN_ACCOUNT)).getFeatures().isEmpty());

        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), FEATURE, DECLARATION).isOk());

        final FeatureResponse replaced = features.putFeature(session(other), FEATURE, DECLARATION.replace("\"version\": 1", "\"version\": 2"));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), replaced.getReturnCode());
        final FeatureResponse deleted = features.deleteFeature(session(other), FEATURE);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), deleted.getReturnCode());
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR_FEATURES, deleted.getReturnMessage());
        final FeatureResponse missing = features.deleteFeature(session(other), "unknown");
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), missing.getReturnCode());

        // The catalogue is as the Stone Administrator left it, and every administrator reads it.
        final FeatureResponse offered = features.features(session(other));
        assertTrue(offered.isOk(), offered.getReturnMessage());
        assertEquals(1, offered.getFeatures().size());
        assertEquals(1, offered.getFeatures().getFirst().getVersion());

        assertTrue(features.deleteFeature(session(Constants.ADMIN_ACCOUNT), FEATURE).isOk());
    }

    @Test
    void testOnlyTheStoneAdministratorChangesDataTypes() {
        final ShareBean bean = prepareShareBean();
        final String other = createAdministrator(prepareManagementBean());
        final String name = "The Data Type";

        final ProcessDataTypeRequest request = prepareRequest(ProcessDataTypeRequest.class, other);
        request.setType("MyDataType");
        request.setTypeName(name);
        final ProcessDataTypeResponse refused = bean.processDataType(request);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR, refused.getReturnMessage());
        final int before = dataTypes(bean, other).size();

        final ProcessDataTypeRequest create = prepareRequest(ProcessDataTypeRequest.class, Constants.ADMIN_ACCOUNT);
        create.setType("MyDataType");
        create.setTypeName(name);
        assertTrue(bean.processDataType(create).isOk());

        final ProcessDataTypeRequest delete = prepareRequest(ProcessDataTypeRequest.class, other);
        delete.setAction(Action.DELETE);
        delete.setTypeName(name);
        final ProcessDataTypeResponse deleted = bean.processDataType(delete);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), deleted.getReturnCode());
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR, deleted.getReturnMessage());
        // Every administrator reads them: the new one is there.
        assertEquals(before + 1, dataTypes(bean, other).size());

        final ProcessDataTypeRequest remove = prepareRequest(ProcessDataTypeRequest.class, Constants.ADMIN_ACCOUNT);
        remove.setAction(Action.DELETE);
        remove.setTypeName(name);
        assertTrue(bean.processDataType(remove).isOk());
    }

    // =========================================================================
    // A Circle: the mark, or the trust level ADMIN in that Circle
    // =========================================================================

    @Test
    void testASecondAdministratorOutsideTheCircleRunsNothingInIt() {
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);

        final LocalDateTime due = dao.find(CircleEntity.class, CIRCLE_1_ID).getRotateCircleKeyDue();
        assertNothingOfCircle1IsDone(bean, other);
        assertCircle1Intact(due);
    }

    @Test
    void testAWritingTrusteeWhichIsAnAdministratorRunsNothingInTheCircle() {
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);
        addTrustee(bean, MEMBER_1, CIRCLE_1_ID, other, TrustLevel.WRITE);

        final LocalDateTime due = dao.find(CircleEntity.class, CIRCLE_1_ID).getRotateCircleKeyDue();
        assertNothingOfCircle1IsDone(bean, other);
        assertCircle1Intact(due);
    }

    @Test
    void testAnAdministratorOfAnotherCircleRunsNothingInThisOne() {
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);
        // Administrator of circle3, where member4 is one; circle1 is another Circle.
        addTrustee(bean, MEMBER_4, CIRCLE_3_ID, other, TrustLevel.ADMIN);

        final LocalDateTime due = dao.find(CircleEntity.class, CIRCLE_1_ID).getRotateCircleKeyDue();
        assertNothingOfCircle1IsDone(bean, other);
        assertCircle1Intact(due);
    }

    @Test
    void testAnAdministratorWhoIsAlsoAdministratorOfTheCircleRunsIt() {
        final ManagementBean bean = prepareManagementBean();
        final String other = createAdministrator(bean);
        addTrustee(bean, MEMBER_4, CIRCLE_3_ID, other, TrustLevel.ADMIN);

        // The trust level ADMIN in that Circle is enough, also for an account with the role ADMIN.
        final ProcessCircleResponse updated = bean.processCircle(updateCircle(other, CIRCLE_3_ID, "Circle Three"));
        assertTrue(updated.isOk(), updated.getReturnMessage());
        assertEquals("Circle Three", dao.find(CircleEntity.class, CIRCLE_3_ID).getName());

        final ProcessTrusteeResponse altered = bean.processTrustee(trusteeRequest(other, Action.ALTER, CIRCLE_3_ID, MEMBER_3_ID, TrustLevel.ADMIN));
        assertTrue(altered.isOk(), altered.getReturnMessage());
        final ProcessTrusteeResponse removed = bean.processTrustee(trusteeRequest(other, Action.REMOVE, CIRCLE_3_ID, MEMBER_5_ID, null));
        assertTrue(removed.isOk(), removed.getReturnMessage());

        final ProcessCircleRequest rotate = circleRequest(other, Action.ROTATE, CIRCLE_3_ID);
        assertTrue(bean.processCircle(rotate).isOk());
        final ProcessCircleResponse deleted = bean.processCircle(circleRequest(other, Action.DELETE, CIRCLE_3_ID));
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        assertNull(dao.find(CircleEntity.class, CIRCLE_3_ID));
    }

    @Test
    void testTheStoneAdministratorRunsAnyCircleWithoutATrustLevelInIt() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessCircleResponse updated = bean.processCircle(updateCircle(Constants.ADMIN_ACCOUNT, CIRCLE_1_ID, "Circle One"));
        assertTrue(updated.isOk(), updated.getReturnMessage());
        assertTrue(bean.processCircle(circleRequest(Constants.ADMIN_ACCOUNT, Action.ROTATE, CIRCLE_1_ID)).isOk());
        final ProcessTrusteeResponse altered = bean.processTrustee(trusteeRequest(Constants.ADMIN_ACCOUNT, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, TrustLevel.ADMIN));
        assertTrue(altered.isOk(), altered.getReturnMessage());
        final ProcessTrusteeResponse removed = bean.processTrustee(trusteeRequest(Constants.ADMIN_ACCOUNT, Action.REMOVE, CIRCLE_1_ID, MEMBER_3_ID, null));
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertTrue(bean.processCircle(circleRequest(Constants.ADMIN_ACCOUNT, Action.DELETE, CIRCLE_1_ID)).isOk());
        assertNull(dao.find(CircleEntity.class, CIRCLE_1_ID));
    }

    @Test
    void testTheStoneAdministratorWhoOnlyReadsInTheCircleRunsIt() {
        final ManagementBean bean = prepareManagementBean();
        // The mark passes the gate, not the row: the Stone Administrator is a Trustee with the lowest level.
        addTrustee(bean, MEMBER_1, CIRCLE_1_ID, Constants.ADMIN_ACCOUNT, TrustLevel.READ);

        assertTrue(bean.processCircle(updateCircle(Constants.ADMIN_ACCOUNT, CIRCLE_1_ID, "Circle One")).isOk());
        assertTrue(bean.processCircle(circleRequest(Constants.ADMIN_ACCOUNT, Action.ROTATE, CIRCLE_1_ID)).isOk());
        assertTrue(bean.processCircle(circleRequest(Constants.ADMIN_ACCOUNT, Action.DELETE, CIRCLE_1_ID)).isOk());
    }

    @Test
    void testTheStoneAdministratorDeletesACircleWhichHasNoAdministrator() {
        final ManagementBean bean = prepareManagementBean();
        // Not reachable through the stone (a Circle keeps an administrator): the rows are changed under it.
        for (final TrusteeEntity trustee : dao.findTrusteesByCircle(CIRCLE_1_ID)) {
            if (trustee.getTrustLevel() == TrustLevel.ADMIN) {
                trustee.setTrustLevel(TrustLevel.WRITE);
                dao.save(trustee);
            }
        }
        entityManager.flush();
        entityManager.clear();

        final String other = createAdministrator(bean);
        final ProcessCircleResponse refused = bean.processCircle(circleRequest(other, Action.DELETE, CIRCLE_1_ID));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals(ONLY_A_CIRCLE_ADMINISTRATOR, refused.getReturnMessage());

        final ProcessCircleResponse deleted = bean.processCircle(circleRequest(Constants.ADMIN_ACCOUNT, Action.DELETE, CIRCLE_1_ID));
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        assertNull(dao.find(CircleEntity.class, CIRCLE_1_ID));
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    /** Every act on circle1 which only the mark, or the trust level ADMIN in it, allows, by an account which has neither. */
    private void assertNothingOfCircle1IsDone(final ManagementBean bean, final String account) {
        for (final Action action : new Action[] { Action.DELETE, Action.ROTATE }) {
            final ProcessCircleResponse refused = bean.processCircle(circleRequest(account, action, CIRCLE_1_ID));
            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode(), action.name());
            assertEquals(ONLY_A_CIRCLE_ADMINISTRATOR, refused.getReturnMessage(), action.name());
        }
        final ProcessCircleRequest rename = updateCircle(account, CIRCLE_1_ID, "Taken over");
        final ProcessCircleResponse renamed = bean.processCircle(rename);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), renamed.getReturnCode());
        assertEquals(ONLY_A_CIRCLE_ADMINISTRATOR, renamed.getReturnMessage());
        final ProcessCircleRequest avatar = circleRequest(account, Action.UPDATE, CIRCLE_1_ID);
        avatar.setAvatar("longship");
        final ProcessCircleResponse pictured = bean.processCircle(avatar);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), pictured.getReturnCode());
        assertEquals(ONLY_A_CIRCLE_ADMINISTRATOR, pictured.getReturnMessage());

        // The Circle is not looked up first: one which is not there is answered alike.
        final String unknown = UUID.randomUUID().toString();
        for (final Action action : new Action[] { Action.DELETE, Action.ROTATE, Action.UPDATE }) {
            final ProcessCircleRequest request = circleRequest(account, action, unknown);
            if (action == Action.UPDATE) {
                request.setCircleName("Nothing");
            }
            final ProcessCircleResponse response = bean.processCircle(request);
            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode(), action.name());
            assertEquals(ONLY_A_CIRCLE_ADMINISTRATOR, response.getReturnMessage(), action.name());
        }

        final ProcessTrusteeResponse promoted = bean.processTrustee(trusteeRequest(account, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, TrustLevel.ADMIN));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), promoted.getReturnCode());
        assertEquals(NOT_PERMITTED_TO_PROCESS_A_TRUSTEE, promoted.getReturnMessage());
        final ProcessTrusteeResponse removed = bean.processTrustee(trusteeRequest(account, Action.REMOVE, CIRCLE_1_ID, MEMBER_3_ID, null));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), removed.getReturnCode());
        assertEquals(NOT_PERMITTED_TO_PROCESS_A_TRUSTEE, removed.getReturnMessage());
        for (final Action action : new Action[] { Action.ALTER, Action.REMOVE }) {
            final ProcessTrusteeResponse response = bean.processTrustee(trusteeRequest(account, action, unknown, MEMBER_3_ID, TrustLevel.READ));
            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode(), action.name());
            assertEquals(NOT_PERMITTED_TO_PROCESS_A_TRUSTEE, response.getReturnMessage(), action.name());
        }
    }

    /** circle1 as the test data has it: its name, no avatar, the rotation as it was, and the levels of its Trustees. */
    private void assertCircle1Intact(final LocalDateTime due) {
        entityManager.flush();
        entityManager.clear();
        final CircleEntity circle = dao.find(CircleEntity.class, CIRCLE_1_ID);
        assertNotNull(circle);
        assertEquals(CIRCLE_1, circle.getName());
        assertNull(circle.getAvatar());
        assertEquals(due, circle.getRotateCircleKeyDue());
        for (final TrusteeEntity trustee : dao.findTrusteesByCircle(CIRCLE_1_ID)) {
            final TrustLevel expected = switch (trustee.getMember().getName()) {
                case MEMBER_1 -> TrustLevel.ADMIN;
                case MEMBER_2 -> TrustLevel.WRITE;
                case MEMBER_3 -> TrustLevel.READ;
                default -> trustee.getTrustLevel();
            };
            assertEquals(expected, trustee.getTrustLevel(), trustee.getMember().getName());
        }
        assertEquals(3, dao.findTrusteesByCircle(CIRCLE_1_ID).stream()
                .filter(t -> t.getMember().getName().startsWith("member")).count());
    }

    private void addTrustee(final ManagementBean bean, final String by, final String circleId, final String account, final TrustLevel level) {
        final ProcessTrusteeRequest request = trusteeRequest(by, Action.ADD, circleId, dao.findMemberByName(account).getExternalId(), level);
        final ProcessTrusteeResponse response = bean.processTrustee(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private String onlyTrusteeOf(final ManagementBean bean, final String account, final String circleId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setCircleId(circleId);
        final FetchTrusteeResponse response = bean.fetchTrustees(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(1, response.getTrustees().size());
        assertEquals(TrustLevel.ADMIN, response.getTrustees().getFirst().getTrustLevel());
        return response.getTrustees().getFirst().getMemberId();
    }

    private List<?> dataTypes(final ShareBean bean, final String account) {
        final FetchDataTypeResponse response = bean.fetchDataTypes(prepareRequest(FetchDataTypeRequest.class, account));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getDataTypes();
    }

    private static SettingRequest settingRequest(final String account, final String key, final String value) {
        final SettingRequest request = prepareRequest(SettingRequest.class, account);
        final Map<String, String> map = new HashMap<>();
        map.put(key, value);
        request.setSettings(map);
        return request;
    }

    private static ProcessMemberRequest deleteMember(final String account, final String memberId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.DELETE);
        request.setMemberId(memberId);
        return request;
    }

    private static ProcessCircleRequest createCircle(final String account, final String name, final String memberId) {
        final ProcessCircleRequest request = circleRequest(account, Action.CREATE, null);
        request.setCircleName(name);
        request.setMemberId(memberId);
        return request;
    }

    private static ProcessCircleRequest updateCircle(final String account, final String circleId, final String name) {
        final ProcessCircleRequest request = circleRequest(account, Action.UPDATE, circleId);
        request.setCircleName(name);
        return request;
    }

    private static ProcessCircleRequest circleRequest(final String account, final Action action, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(action);
        request.setCircleId(circleId);
        return request;
    }

    private static ProcessTrusteeRequest trusteeRequest(final String account, final Action action, final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        return request;
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }
}
