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

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.persistence.Query;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>A request for the features of one Circle, and the fetch of one Circle,
 * load the one membership of the Member which they are about: they cost the
 * same however many Circles the Member is in, and what is wrong with the row
 * of another Circle does not concern them. Who is no Trustee of the Circle is
 * refused as before.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class OneMembershipTest extends DatabaseSetup {

    private static final String FEATURE = "rooms";
    private static final String KIND = "note";
    private static final String DECLARATION = """
            {"feature": "rooms", "version": 1, "signals": 1000, "kinds": {
              "note": {"add": "WRITE", "change": ["author"], "remove": ["author"], "close": ["author"], "size": 100}
            }}""";
    private static final String UNKNOWN_ID = "00000000-0000-4000-8000-000000000001";
    private static final int MORE_ROOMS = 9;
    private static final String ANSWERED = "Ok";
    /** Literal, as the clients match it. */
    private static final String NO_TRUSTEE = "The current Account is not allowed to perform the given action.";
    private static final Path RUNE_MESSAGES = Path.of("..", "eds-quarkus", "src", "main", "webui", "src", "messages.json");
    private static final String NO_PERMISSION_IN_RUNE = "You don't have permission to do that in this room.";
    private static final String NO_CIRCLE = "No Circle could be found with the given Id.";

    /** Each request which names one Circle beside the Session. */
    private enum Call {
        CIRCLE_FEATURES, SET_FEATURE, REMOVE_FEATURE, ADD, CHANGE, REMOVE, CLOSE, ENTRY, ENTRIES, COUNT, SIGNAL, FETCH_CIRCLE
    }

    /** What a request answered: the code, and the text of a refusal. */
    private record Answer(int code, String message) {
    }

    /** The rows a request loaded. */
    private record Loads(long trustees, long circles, long keys) {
    }

    private final FeatureBean features = new FeatureBean(entityManager, settings);

    // =========================================================================
    // The cost
    // =========================================================================

    @ParameterizedTest
    @EnumSource
    void testARequestForOneCircleLoadsTheSameRowsHoweverManyCirclesTheMemberIsIn(final Call call) {
        offer();
        outOfAllRooms();
        final String circleId = room(MEMBER_5, "first room");
        final byte[] token = session(MEMBER_5);
        final Loads alone = loadsOf(call, token, circleId);
        for (int i = 0; i < MORE_ROOMS; i++) {
            room(MEMBER_5, "further room " + i);
        }

        assertEquals(alone, loadsOf(call, token, circleId));
    }

    // =========================================================================
    // Who may
    // =========================================================================

    @ParameterizedTest
    @EnumSource
    void testAMemberWhoWasRemovedIsRefusedAtTheNextRequestOfTheSameSession(final Call call) {
        offer();
        final String circleId = room(MEMBER_5, "shared room");
        // The Member keeps another room, so a refusal is about this one.
        room(MEMBER_4, "room of their own");
        trustee(Action.ADD, circleId, TrustLevel.ADMIN);
        final byte[] token = session(MEMBER_4);
        final String entryId = prepared(token, circleId);
        assertEquals(ReturnCode.SUCCESS.getCode(), answerOf(call, token, circleId, entryId).code());

        prepared(session(MEMBER_5), circleId);
        trustee(Action.REMOVE, circleId, null);

        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, token, circleId, entryId));
    }

    @ParameterizedTest
    @EnumSource
    void testWhoIsNoTrusteeIsRefusedAlikeForACircleOfOthersAndForOneWhichIsNotThere(final Call call) {
        offer();
        final String circleId = room(MEMBER_1, "room of member1");
        final String entryId = prepared(session(MEMBER_1), circleId);

        // Without any room, and then with one.
        outOfAllRooms();
        final byte[] stranger = session(MEMBER_5);
        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, stranger, circleId, entryId));
        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, stranger, UNKNOWN_ID, entryId));
        room(MEMBER_5, "room of the stranger");
        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, stranger, circleId, entryId));
        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, stranger, UNKNOWN_ID, entryId));
    }

    @ParameterizedTest
    @EnumSource
    void testTheRoleOfAnAdministratorOpensNoFeatureOfACircle(final Call call) {
        offer();
        final String circleId = room(MEMBER_5, "room without the administrator");
        final String entryId = prepared(session(MEMBER_5), circleId);
        final byte[] administrator = session(createAdministrator(prepareManagementBean()));

        // The Circle itself is shown to them, as before, but not its features.
        final Answer expected = (call == Call.FETCH_CIRCLE) ? new Answer(ReturnCode.SUCCESS.getCode(), ANSWERED) : refusal(call, NO_TRUSTEE);
        assertEquals(expected, answerOf(call, administrator, circleId, entryId));
        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, administrator, UNKNOWN_ID, entryId));
    }

    /** The table of Rune, which Tolk has a copy of, has a text for the refusal; what it does not know is shown in the stone's words. */
    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "FETCH_CIRCLE")
    void testTheClientsKnowTheRefusalOfAMemberWhoIsInNoCircleOrInOthers(final Call call) throws IOException {
        offer();
        final String circleId = room(MEMBER_1, "room the clients ask for");
        final String entryId = prepared(session(MEMBER_1), circleId);

        outOfAllRooms();
        final byte[] stranger = session(MEMBER_5);
        assertEquals(NO_PERMISSION_IN_RUNE, inRune(answerOf(call, stranger, circleId, entryId).message()));
        room(MEMBER_5, "other room");
        assertEquals(NO_PERMISSION_IN_RUNE, inRune(answerOf(call, stranger, circleId, entryId).message()));
    }

    @ParameterizedTest
    @EnumSource
    void testALoweredLevelCountsAtTheNextRequestOfTheSameSession(final Call call) {
        offer();
        final String circleId = room(MEMBER_5, "room with a reader");
        trustee(Action.ADD, circleId, TrustLevel.ADMIN);
        final byte[] token = session(MEMBER_4);
        final String entryId = prepared(token, circleId);

        trustee(Action.ALTER, circleId, TrustLevel.READ);

        final Answer expected = switch (call) {
            case SET_FEATURE, REMOVE_FEATURE -> refusal(call, "Only an administrator of the Circle decides about its features.");
            case ADD -> refusal(call, "Adding an entry of the kind 'note' needs the trust level WRITE in the Circle.");
            // Who may no longer add an entry of the kind is no author of one any more.
            case CHANGE, REMOVE, CLOSE -> refusal(call, "The requesting Account may not " + call.name().toLowerCase(Locale.ROOT) + " this entry.");
            default -> new Answer(ReturnCode.SUCCESS.getCode(), ANSWERED);
        };
        assertEquals(expected, answerOf(call, token, circleId, entryId));
    }

    @ParameterizedTest
    @EnumSource
    void testADeletedCircleIsRefusedLikeOneWhichWasNeverThere(final Call call) {
        offer();
        final String circleId = room(MEMBER_5, "room to delete");
        final byte[] token = session(MEMBER_5);
        final String entryId = prepared(token, circleId);
        room(MEMBER_5, "room which stays");

        circle(Action.DELETE, circleId);

        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, token, circleId, entryId));
    }

    /** The filter of the addresses and the setters of the frames and requests lower an ID; the features are asked with it as it is stored. */
    @ParameterizedTest
    @EnumSource
    void testAnIdInUpperCaseIsReadOnlyWhereARequestLowersIt(final Call call) {
        offer();
        final String circleId = room(MEMBER_5, "room in capitals");
        final byte[] token = session(MEMBER_5);
        final String entryId = prepared(token, circleId);

        final Answer expected = (call == Call.FETCH_CIRCLE) ? new Answer(ReturnCode.SUCCESS.getCode(), ANSWERED) : refusal(call, NO_TRUSTEE);
        assertEquals(expected, answerOf(call, token, circleId.toUpperCase(Locale.ROOT), entryId));
    }

    @ParameterizedTest
    @EnumSource
    void testACircleWhoseSecretIsBeingRotatedIsAnswered(final Call call) {
        offer();
        final String circleId = room(MEMBER_5, "room in rotation");
        room(MEMBER_5, "room at rest");
        final byte[] token = session(MEMBER_5);
        final String before = prepared(token, circleId);
        askable(entityManager, circleId);

        circle(Action.ROTATE, circleId);
        final CircleRotations.Handoff handoff = CircleRotations.pending(dao.find(CircleEntity.class, circleId).getId());
        assertNotNull(handoff);
        assertNotNull(new RotationManager(settings, entityManager, null).begin(handoff));
        CircleRotations.finished(handoff);
        entityManager.flush();
        entityManager.clear();

        assertEquals(1L, entityManager.createQuery("select count(k) from KeyEntity k where k.circle.externalId = :id and k.status = :status", Long.class)
                .setParameter("id", circleId).setParameter("status", Status.RETIRING).getSingleResult());
        // The entry is still under the previous secret.
        assertEquals(new Answer(ReturnCode.SUCCESS.getCode(), ANSWERED), answerOf(call, token, circleId, before));
    }

    // =========================================================================
    // The fetch of Circles
    // =========================================================================

    @Test
    void testAFetchOfCirclesWithoutARequestIsRefusedAsBefore() {
        final FetchCircleResponse response = prepareManagementBean().fetchCircles(null);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot Process a NULL Object.", response.getReturnMessage());
    }

    @Test
    void testAFetchWithoutAnIdStillGivesAllCirclesOfTheMember() {
        outOfAllRooms();
        final List<String> rooms = List.of(room(MEMBER_5, "room a"), room(MEMBER_5, "room b"), room(MEMBER_5, "room c"));
        entityManager.flush();
        entityManager.clear();

        final FetchCircleResponse response = prepareManagementBean().fetchCircles(prepareSessionRequest(FetchCircleRequest.class, session(MEMBER_5)));

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(rooms, response.getCircles().stream().map(Circle::getCircleId).toList());
    }

    @Test
    void testACircleOfOthersIsFetchedWhereAllCirclesAreShown() {
        final String circleId = room(MEMBER_5, "shown room");
        final Settings showAll = newSettings();
        showAll.set(StandardSetting.SHOW_CIRCLES.getKey(), "true");
        final FetchCircleRequest request = prepareSessionRequest(FetchCircleRequest.class, session(MEMBER_4));
        request.setCircleId(circleId);

        final FetchCircleResponse response = prepareManagementBean(showAll).fetchCircles(request);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(circleId, response.getCircles().getFirst().getCircleId());
    }

    // =========================================================================
    // A damaged row
    // =========================================================================

    @ParameterizedTest
    @EnumSource
    void testADamagedCircleFailsItsOwnRequestsAndNotThoseOfTheOtherCircles(final Call call) {
        offer();
        final String sound = room(MEMBER_5, "sound room");
        final String damaged = room(MEMBER_5, "damaged room");
        final byte[] token = session(MEMBER_5);
        final String inTheSound = prepared(token, sound);
        final String inTheDamaged = prepared(token, damaged);
        // The name is under the seal, and no request for a Circle is searched by it.
        sql("UPDATE eds_circles SET name = 'renamed' WHERE external_id = ?", damaged);

        final long failures = RowSealAlarm.failures();
        assertEquals(new Answer(ReturnCode.SUCCESS.getCode(), ANSWERED), answerOf(call, token, sound, inTheSound));
        assertEquals(failures, RowSealAlarm.failures());

        final Answer integrity = new Answer(ReturnCode.INTEGRITY_ERROR.getCode(), RecordIntegrityException.MESSAGE);
        assertEquals(integrity, answerOf(call, token, damaged, inTheDamaged));
        assertEquals(failures + 1, RowSealAlarm.failures());
        // What reads all Circles of the Member still fails, and is counted.
        final EDSResponse list = prepareManagementBean().fetchCircles(prepareSessionRequest(FetchCircleRequest.class, token.clone()));
        entityManager.clear();
        assertEquals(integrity.code(), list.getReturnCode());
        assertEquals(integrity.code(), login(MEMBER_5).getReturnCode());
        entityManager.clear();
        assertTrue(RowSealAlarm.failures() >= (failures + 3));
    }

    @ParameterizedTest
    @EnumSource
    void testACircleWhoseIdWasChangedIsNotFoundByItsOldIdAndFailsByItsNewOne(final Call call) {
        offer();
        final String circleId = room(MEMBER_5, "moved room");
        final byte[] token = session(MEMBER_5);
        final String entryId = prepared(token, circleId);
        sql("UPDATE eds_circles SET external_id = '" + UNKNOWN_ID + "' WHERE external_id = ?", circleId);

        assertEquals(refusal(call, NO_TRUSTEE), answerOf(call, token, circleId, entryId));
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), answerOf(call, token, UNKNOWN_ID, entryId).code());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void offer() {
        final EDSResponse offered = features.putFeature(session(Constants.ADMIN_ACCOUNT), FEATURE, DECLARATION);
        assertTrue(offered.isOk(), offered.getReturnMessage());
    }

    /** The feature is on in the Circle, and has an entry of the Member, whose ID is returned; nothing is kept in the memory. */
    private String prepared(final byte[] token, final String circleId) {
        final EDSResponse on = features.setCircleFeature(token.clone(), circleId, FEATURE, FeatureState.ON);
        assertTrue(on.isOk(), on.getReturnMessage());
        final EntryResponse added = features.addEntry(token.clone(), circleId, FEATURE, body(KIND));
        assertTrue(added.isOk(), added.getReturnMessage());
        entityManager.flush();
        entityManager.clear();

        return added.getEntries().getFirst().getEntryId();
    }

    private Loads loadsOf(final Call call, final byte[] token, final String circleId) {
        final String entryId = prepared(token, circleId);
        final Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        final boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            assertEquals(new Answer(ReturnCode.SUCCESS.getCode(), ANSWERED), answerOf(call, token, circleId, entryId));

            return new Loads(loaded(statistics, TrusteeEntity.class), loaded(statistics, CircleEntity.class), loaded(statistics, KeyEntity.class));
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    private static long loaded(final Statistics statistics, final Class<?> entity) {
        return statistics.getEntityStatistics(entity.getName()).getLoadCount();
    }

    /** The answer of the request, after which nothing is kept in the memory, as at the end of a request of the stone. */
    private Answer answerOf(final Call call, final byte[] session, final String circleId, final String entryId) {
        final byte[] token = session.clone();
        Answer answer;
        try {
            final EDSResponse response = switch (call) {
                case CIRCLE_FEATURES -> features.circleFeatures(token, circleId);
                case SET_FEATURE -> features.setCircleFeature(token, circleId, FEATURE, FeatureState.READONLY);
                case REMOVE_FEATURE -> features.removeCircleFeature(token, circleId, FEATURE);
                case ADD -> features.addEntry(token, circleId, FEATURE, body(KIND));
                case CHANGE -> features.changeEntry(token, circleId, FEATURE, entryId, body(null));
                case REMOVE -> features.removeEntry(token, circleId, FEATURE, entryId);
                case CLOSE -> features.closeEntry(token, circleId, FEATURE, entryId, true);
                case ENTRY -> features.entry(token, circleId, FEATURE, entryId);
                case ENTRIES -> features.entries(token, circleId, FEATURE, EntryQuery.all().content(true));
                case COUNT -> features.count(token, circleId, FEATURE, KIND, null);
                case SIGNAL -> signalled(token, circleId);
                case FETCH_CIRCLE -> fetched(token, circleId);
            };
            answer = new Answer(response.getReturnCode(), response.isOk() ? ANSWERED : response.getReturnMessage());
        } catch (EDSException e) {
            // The signal is for the socket, which answers a refusal itself.
            answer = new Answer(e.getReturnCode().getCode(), e.getMessage());
        }
        if (answer.code() == ReturnCode.SUCCESS.getCode()) {
            entityManager.flush();
        }
        entityManager.clear();

        return answer;
    }

    private EDSResponse signalled(final byte[] token, final String circleId) {
        assertEquals(1000L, features.signal(token, circleId, FEATURE));

        return new EDSResponse();
    }

    private EDSResponse fetched(final byte[] token, final String circleId) {
        final FetchCircleRequest request = prepareSessionRequest(FetchCircleRequest.class, token);
        request.setCircleId(circleId);

        return prepareManagementBean().fetchCircles(request);
    }

    private static Answer refusal(final Call call, final String text) {
        return (call == Call.FETCH_CIRCLE)
                ? new Answer(ReturnCode.IDENTIFICATION_WARNING.getCode(), NO_CIRCLE)
                : new Answer(ReturnCode.AUTHORIZATION_WARNING.getCode(), text);
    }

    /** In the test data, member5 is in one Circle. */
    private void outOfAllRooms() {
        sql("DELETE FROM eds_trustees WHERE member_id = (SELECT id FROM eds_members WHERE external_id = ?)", MEMBER_5_ID);
    }

    private String room(final String account, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = prepareManagementBean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    /** Member5 adds member4 to their Circle, changes their level or removes them. */
    private void trustee(final Action action, final String circleId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_5);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(MEMBER_4_ID);
        request.setTrustLevel(level);
        final EDSResponse response = prepareManagementBean().processTrustee(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
    }

    /** Member5 deletes their Circle, or asks for a new secret of it. */
    private void circle(final Action action, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_5);
        request.setAction(action);
        request.setCircleId(circleId);
        final ProcessCircleResponse response = prepareManagementBean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
    }

    /** The text Rune shows for a message of the stone, or null if its table has none. */
    private static String inRune(final String message) throws IOException {
        String text = null;
        try (JsonReader reader = Json.createReader(Files.newBufferedReader(RUNE_MESSAGES))) {
            for (final JsonObject row : reader.readObject().getJsonArray("messages").getValuesAs(JsonObject.class)) {
                if ((text == null) && Pattern.compile(row.getString("pattern")).matcher(message).find()) {
                    text = row.getString("text");
                }
            }
        }

        return text;
    }

    private void sql(final String statement, final String externalId) {
        final Query query = entityManager.createNativeQuery(statement).setParameter(1, externalId);
        assertEquals(1, query.executeUpdate(), statement);
        entityManager.clear();
    }

    private static EntryRequest body(final String kind) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setContent(Base64.getEncoder().encodeToString("content".getBytes(StandardCharsets.UTF_8)));

        return body;
    }

    private ProcessMemberResponse login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);

        return prepareManagementBean().processMember(request);
    }

    private byte[] session(final String account) {
        final ProcessMemberResponse response = login(account);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }
}
