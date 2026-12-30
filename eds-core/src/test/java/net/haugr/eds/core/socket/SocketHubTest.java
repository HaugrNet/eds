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
package net.haugr.eds.core.socket;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.Consumer;
import net.haugr.eds.core.JsonFactories;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.FeatureManager;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.SerializedEntityManager;
import net.haugr.eds.core.status.StatusCollector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The socket (RUNTIME.md, "The socket"): connections authenticate, join
 * Circles, work with the entries of their features, and are told what changed.
 * The connections of these tests are in memory; the hub and the features are
 * the real ones, on the test database.</p>
 *
 * <p>In the test data, member1 administers circle1, member2 may write in
 * it, member3 may read, and member4 isn't in it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SocketHubTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 20;
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "signals": 500, "kinds": {
              "note": {"add": "WRITE", "change": ["author"], "remove": ["author"], "close": ["administrators"], "size": 100},
              "big":  {"add": "WRITE", "size": 20000},
              "reply": {"add": "WRITE", "about": "note", "size": 100}
            }}""";
    private static final String FAST = """
            {"feature": "fast", "version": 1, "signals": 0, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";
    private static final String PACED = """
            {"feature": "paced", "version": 1, "signals": 100, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";
    private static final String QUIET = """
            {"feature": "quiet", "version": 1, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";
    /** A kind with content of 2 MiB: thirteen entries of it are 26 MiB, more than the content of a page may be. */
    private static final String ALBUM = """
            {"feature": "album", "version": 1, "kinds": {"photo": {"add": "WRITE", "size": 2097152}}}""";

    private final AtomicReference<SocketHub> listening = new AtomicReference<>();
    private final AtomicInteger ids = new AtomicInteger();
    private final MovingClock clock = new MovingClock();
    private EntityManager shared = null;
    private FeatureBean features = null;
    private SocketHub hub = null;
    /** The hubs which the test stopped or replaced, whose work may still run. */
    private final List<SocketHub> stoppedHubs = new ArrayList<>();

    @BeforeEach
    void start() {
        // Outside CDI the features tell the hub at once what changed.
        // The hub works on threads of its own, which must see the changes
        // of the test's transaction, so they share its Entity Manager; in
        // the stone each has one of its own.
        shared = SerializedEntityManager.of(entityManager);
        features = new FeatureBean(shared, settings, event -> listening.get().featureChanged(event));
        hub = new SocketHub(features, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000);
        listening.set(hub);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "quiet", QUIET).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "quiet", FeatureState.ON).isOk());
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "fast", FAST).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "fast", FeatureState.ON).isOk());
    }

    @AfterEach
    void stop() throws InterruptedException {
        // The hubs work on threads of their own, through the test's Entity
        // Manager, whose transaction the end of the test rolls back: a check
        // which still runs then would use it at the same time.
        stoppedHubs.add(hub);
        for (final SocketHub stopped : stoppedHubs) {
            assertTrue(stopped.shutdownAndWait(TimeUnit.SECONDS.toMillis(WAIT_SECONDS)), "The work of the hub has ended");
        }
    }

    // =========================================================================
    // Authenticating and joining
    // =========================================================================

    @Test
    void testTheFirstFrameAuthenticates() {
        final Peer peer = open();

        peer.tell("{\"type\":\"AUTH\",\"ref\":\"1\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_2)) + "\"}");

        final JsonObject ready = peer.expect("READY");
        assertEquals("1", ready.getString("ref"));
        assertEquals(MEMBER_2_ID, ready.getString("memberId"));
        assertEquals(MEMBER_2, ready.getString("accountName"));
        // Only once.
        peer.tell("{\"type\":\"AUTH\",\"ref\":\"2\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_2)) + "\"}");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), peer.expect("ERROR").getInt("returnCode"));
        assertEquals(1, hub.connections());
    }

    @Test
    void testWithoutAuthenticationTheConnectionIsClosed() throws InterruptedException {
        final Peer first = open();
        first.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), first.expect("ERROR").getInt("returnCode"));
        assertTrue(first.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, first.code.get());

        // A token which isn't a Session's is answered, and the connection
        // closed: the first frame must be a valid AUTH.
        final Peer second = open();
        second.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(new byte[32]) + "\"}");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), second.expect("ERROR").getInt("returnCode"));
        // At once, not by the deadline for AUTH: the hub let go of it before it answered.
        assertEquals(0, hub.connections());
        assertTrue(second.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, second.code.get());
        // The answer names the frame, so a client learns why.
        final Peer third = open();
        third.tell("{\"type\":\"AUTH\",\"ref\":\"a\",\"token\":\"\"}");
        final JsonObject noToken = third.expect("ERROR");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), noToken.getInt("returnCode"));
        assertEquals("a", noToken.getString("ref"));
        assertTrue(third.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        // A first frame which isn't even one closes it too.
        final Peer fourth = open();
        fourth.tell("not a frame");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), fourth.expect("ERROR").getInt("returnCode"));
        assertEquals(0, hub.connections());
        assertTrue(fourth.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, fourth.code.get());
        assertEquals(0, hub.connections());
    }

    @Test
    void testWithoutAuthWithinTheDeadlineTheConnectionIsClosed() throws InterruptedException {
        final SocketHub hurried = new SocketHub(features, 200, clock, 100);
        stoppedHubs.add(hurried);
        try {
            final Peer peer = new Peer(true);
            hurried.open(peer);

            final JsonObject refused = peer.expect("ERROR");
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getInt("returnCode"));
            assertTrue(refused.getString("returnMessage").startsWith("No AUTH frame within"), refused.toString());
            assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.POLICY_VIOLATION, peer.code.get());
            assertEquals(0, hurried.connections());
        } finally {
            hurried.shutdown();
        }
    }

    @Test
    void testASlowAuthIsClosedAtTheDeadlineForALaterTryNotAsAnEndedSession() throws InterruptedException {
        slowAuthHub();
        final Peer peer = openHeld();
        peer.token = session(MEMBER_3);
        peer.tell(authFrame(peer));
        peer.deadline.countDown();

        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        final JsonObject busy = peer.expect("ERROR");
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getInt("returnCode"));
        assertTrue(busy.getString("returnMessage").contains("did not answer"), busy.toString());
        assertEquals(SocketConnection.TRY_AGAIN_LATER, peer.code.get());
    }

    @Test
    void testAFrameWhichWaitsWhenItsClientWasDroppedAtTheDeadlineIsNotHandled() throws InterruptedException {
        final ManualWork work = slowAuthHub();
        final Peer peer = openHeld();
        peer.token = session(MEMBER_3);
        peer.tell(authFrame(peer));
        peer.deadline.countDown();
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));

        // The frame is taken from the queue only now, on this thread, and finds the connection gone: it is not identified.
        work.drain();

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), peer.expect("ERROR").getInt("returnCode"));
        assertTrue(peer.frames.isEmpty());
        assertEquals(0, hub.connections());
        assertEquals(0, hub.placesTaken(MEMBER_3_ID));

        final Peer later = openHeld();
        later.token = session(MEMBER_3);
        later.tell(authFrame(later));
        work.drain();
        later.expect("READY");
    }

    @Test
    void testAFrameWhichWaitsWhenItsClientClosesIsNotHandled() {
        final ManualWork work = slowAuthHub();
        final Peer peer = openHeld();
        peer.token = session(MEMBER_3);
        peer.tell(authFrame(peer));
        hub.closed(peer.id());

        work.drain();

        assertTrue(peer.frames.isEmpty());
        assertEquals(0, hub.connections());
        assertEquals(0, hub.placesTaken(MEMBER_3_ID));
    }

    @Test
    void testAnExpiredSessionEndsTheConnection() throws InterruptedException {
        final Peer asking = joined(MEMBER_1);
        final Peer hearing = joined(MEMBER_3);
        final Peer idle = authenticated(MEMBER_2);
        clock.advance(Duration.ofMinutes(settings.getSessionTimeout() + 1L));

        // A frame of an expired Session is refused.
        asking.tell(frame("COUNT", "\"feature\":\"" + BOARD + "\",\"kind\":\"note\""));
        assertExpired(asking);

        // An announcement isn't sent to it, which ends it as well.
        final net.haugr.eds.api.requests.EntryRequest body = new net.haugr.eds.api.requests.EntryRequest();
        body.setKind("note");
        body.setContent(b64("after the end"));
        assertTrue(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, body).isOk());
        assertExpired(hearing);

        // A connection which sends nothing is ended by the sweep.
        hub.closeExpired();
        assertExpired(idle);
        assertEquals(0, hub.connections());
    }

    private static void assertExpired(final Peer peer) throws InterruptedException {
        final JsonObject refused = peer.expect("ERROR");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getInt("returnCode"));
        assertEquals("The Session has expired.", refused.getString("returnMessage"));
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, peer.code.get());
    }

    @Test
    void testAFrameAfterTheSessionEndedClosesTheConnection() throws InterruptedException {
        final Peer peer = joined(MEMBER_2);
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, peer.token);
        logout.setAction(Action.LOGOUT);
        assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
        shared.flush();

        // The hub isn't told; the next frame finds that the Session is gone.
        peer.tell(frame("COUNT", "\"feature\":\"" + BOARD + "\",\"kind\":\"note\""));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), peer.expect("ERROR").getInt("returnCode"));
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, peer.code.get());
    }

    @Test
    void testASignalMayBeEmpty() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);

        writer.tell(frame("SIGNAL", "\"feature\":\"fast\""));
        assertEquals("", reader.expect("SIGNAL").getString("signal"));
    }

    @Test
    void testAChangeOfNoCircleIsToldToNobody() {
        final Peer reader = joined(MEMBER_3);

        hub.dataChanged(new DataChange(null, MEMBER_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, MEMBER_1_ID));
        assertEquals(CIRCLE_1_ID, reader.expect("FILES").getString("circleId"));
    }

    @Test
    void testTheRotationOfTheCircleSecretIsTold() {
        final Peer reader = joined(MEMBER_3);

        hub.rotationChanged(new RotationChange(CIRCLE_1_ID, false));
        assertEquals(CIRCLE_1_ID, reader.expect("ROTATING").getString("circleId"));
        hub.rotationChanged(new RotationChange(CIRCLE_1_ID, true));
        assertEquals(CIRCLE_1_ID, reader.expect("ROTATED").getString("circleId"));
    }

    @Test
    void testTheTokenIsBase64() {
        final Peer peer = open();

        peer.tell("{\"type\":\"AUTH\",\"token\":\"not *Base64*\"}");
        final JsonObject refused = peer.expect("ERROR");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getInt("returnCode"));
        assertEquals("The token is not Base64.", refused.getString("returnMessage"));

        // The URL safe alphabet is taken too; this one names no Session.
        final Peer other = open();
        other.tell("{\"type\":\"AUTH\",\"token\":\"____-___\"}");
        final JsonObject unknown = other.expect("ERROR");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), unknown.getInt("returnCode"));
        assertNotEquals("The token is not Base64.", unknown.getString("returnMessage"));
        assertEquals(0, hub.connections());
    }

    @Test
    void testJoiningACircleTellsItsFeatures() {
        final Peer reader = authenticated(MEMBER_3);
        final Peer outsider = authenticated(MEMBER_4);

        reader.tell("{\"type\":\"JOIN\",\"ref\":\"j\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        final JsonObject joined = reader.expect("JOINED");
        assertEquals("j", joined.getString("ref"));
        assertEquals(CIRCLE_1_ID, joined.getString("circleId"));
        assertEquals(3, joined.getJsonArray("features").size());
        assertEquals(BOARD, joined.getJsonArray("features").getJsonObject(0).getString("name"));
        assertEquals("ON", joined.getJsonArray("features").getJsonObject(0).getString("state"));

        // Not a Trustee, not joined; and without joining, nothing is asked.
        outsider.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), outsider.expect("ERROR").getInt("returnCode"));
        outsider.tell(frame("LIST", "\"feature\":\"board\""));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), outsider.expect("ERROR").getInt("returnCode"));
        outsider.tell("{\"type\":\"JOIN\",\"circleId\":\"not an id\"}");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), outsider.expect("ERROR").getInt("returnCode"));
    }

    // =========================================================================
    // Entries
    // =========================================================================

    @Test
    void testAnAddedEntryIsAnnouncedToAllWhoJoined() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final Peer admin = joined(MEMBER_1);

        // The answer to the one who asked, the announcement to all.
        writer.tell(frame("ADD", "\"ref\":\"a\",\"feature\":\"board\",\"kind\":\"note\",\"name\":\"first\",\"content\":\"" + b64("hello") + "\""));
        final JsonObject done = writer.answer("ADDED");
        assertEquals("a", done.getString("ref"));
        final JsonObject entry = done.getJsonArray("entries").getJsonObject(0);
        final String entryId = entry.getString("entryId");
        assertEquals("note", entry.getString("kind"));
        assertEquals(MEMBER_2_ID, entry.getString("memberId"));
        assertEquals(1, entry.getJsonNumber("position").longValue());
        for (final Peer peer : new Peer[] { reader, admin }) {
            final JsonObject added = peer.expect("ADDED");
            assertEquals(CIRCLE_1_ID, added.getString("circleId"));
            assertEquals(BOARD, added.getString("feature"));
            assertEquals(entryId, added.getJsonObject("entry").getString("entryId"));
            assertEquals(b64("hello"), added.getJsonObject("entry").getString("content"));
            assertEquals(MEMBER_2, added.getJsonObject("entry").getString("accountName"));
            assertFalse(added.containsKey("ref"));
        }
    }

    @Test
    void testAChangedOrClosedEntryIsAnnouncedToAllWhoJoined() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final Peer admin = joined(MEMBER_1);
        final String entryId = added(writer, reader, admin);

        // Changed, by its author.
        writer.tell(frame("CHANGE", "\"feature\":\"board\",\"entryId\":\"" + entryId + "\",\"content\":\"" + b64("hello again") + "\""));
        writer.answer("CHANGED");
        assertEquals(b64("hello again"), reader.expect("CHANGED").getJsonObject("entry").getString("content"));
        admin.expect("CHANGED");

        // Closed, by an administrator.
        admin.tell(frame("CLOSE", "\"feature\":\"board\",\"entryId\":\"" + entryId + "\",\"closed\":true"));
        assertTrue(admin.answer("CHANGED").getJsonArray("entries").getJsonObject(0).getBoolean("closed"));
        assertTrue(reader.expect("CHANGED").getJsonObject("entry").getBoolean("closed"));
        writer.expect("CHANGED");
        admin.tell(frame("CLOSE", "\"feature\":\"board\",\"entryId\":\"" + entryId + "\",\"closed\":false"));
        admin.answer("CHANGED");
        reader.expect("CHANGED");
        writer.expect("CHANGED");
    }

    @Test
    void testARemovedEntryIsAnnouncedWithoutItsContent() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final Peer admin = joined(MEMBER_1);
        final Peer elsewhere = authenticated(MEMBER_2);
        final String entryId = added(writer, reader, admin);
        writer.tell(frame("CHANGE", "\"feature\":\"board\",\"entryId\":\"" + entryId + "\",\"content\":\"" + b64("hello again") + "\""));
        writer.answer("CHANGED");
        reader.expect("CHANGED");
        admin.expect("CHANGED");

        writer.tell(frame("REMOVE", "\"feature\":\"board\",\"entryId\":\"" + entryId + "\""));
        writer.answer("REMOVED");
        final JsonObject removed = reader.expect("REMOVED");
        assertEquals(entryId, removed.getJsonObject("entry").getString("entryId"));
        assertFalse(removed.getJsonObject("entry").containsKey("content"));
        admin.expect("REMOVED");

        // A connection which didn't join the Circle heard nothing of it all.
        elsewhere.tell("{\"type\":\"JOIN\",\"ref\":\"late\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals("late", elsewhere.expect("JOINED").getString("ref"));
    }


    @Test
    void testTheRulesOfTheFeatureHoldOnTheSocket() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);

        // A note needs WRITE.
        reader.tell(frame("ADD", "\"ref\":\"no\",\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("x") + "\""));
        final JsonObject refused = reader.expect("ERROR");
        assertEquals("no", refused.getString("ref"));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getInt("returnCode"));

        writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("mine") + "\""));
        final String entryId = writer.answer("ADDED").getJsonArray("entries").getJsonObject(0).getString("entryId");
        reader.expect("ADDED");
        // Only its author changes it; only administrators close it.
        reader.tell(frame("CHANGE", "\"feature\":\"board\",\"entryId\":\"" + entryId + "\",\"content\":\"" + b64("no") + "\""));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), reader.expect("ERROR").getInt("returnCode"));
        writer.tell(frame("CLOSE", "\"feature\":\"board\",\"entryId\":\"" + entryId + "\",\"closed\":true"));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));

        // What isn't a request.
        writer.tell(frame("ADD", "\"feature\":\"Not A Feature\",\"kind\":\"note\",\"content\":\"\""));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
        writer.tell(frame("CHANGE", "\"feature\":\"board\",\"entryId\":\"nope\",\"content\":\"\""));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
        writer.tell(frame("ADDED", "\"feature\":\"board\""));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
        writer.tell("this is not JSON");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
        writer.tell("{\"type\":\"NOPE\"}");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
        writer.tell(frame("LIST", "\"feature\":\"board\",\"limit\":\"ten\""));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
        assertEquals(2, hub.connections());
    }

    @Test
    void testListingCountingAndReading() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        for (int i = 1; i <= 3; i++) {
            writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("note " + i) + "\""));
            writer.answer("ADDED");
            reader.expect("ADDED");
        }

        reader.tell(frame("LIST", "\"ref\":\"l\",\"feature\":\"board\",\"kind\":\"note\",\"oldestFirst\":true,\"after\":1,\"limit\":5"));
        final JsonObject page = reader.expect("ENTRIES");
        assertEquals("l", page.getString("ref"));
        assertEquals(2, page.getJsonArray("entries").size());
        assertEquals(b64("note 2"), page.getJsonArray("entries").getJsonObject(0).getString("content"));
        assertEquals(3, page.getJsonArray("entries").getJsonObject(1).getJsonNumber("position").longValue());

        reader.tell(frame("LIST", "\"feature\":\"board\",\"bare\":true,\"limit\":1"));
        final JsonObject bare = reader.expect("ENTRIES").getJsonArray("entries").getJsonObject(0);
        assertFalse(bare.containsKey("content"));

        reader.tell(frame("COUNT", "\"ref\":\"c\",\"feature\":\"board\",\"kind\":\"note\",\"after\":1"));
        final JsonObject counted = reader.expect("COUNTED");
        assertEquals("c", counted.getString("ref"));
        assertEquals(2, counted.getJsonNumber("count").longValue());

        reader.tell(frame("GET", "\"feature\":\"board\",\"entryId\":\"" + bare.getString("entryId") + "\""));
        assertEquals(b64("note 3"), reader.expect("DONE").getJsonArray("entries").getJsonObject(0).getString("content"));
    }

    @Test
    void testAPageWithMoreContentThanAPageMayHoldIsRefusedByTheListingAndTheConnectionReadsOn() {
        // The photos are added before anybody has joined, so nothing is announced.
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "album", ALBUM).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "album", FeatureState.ON).isOk());
        final EntryRequest photo = new EntryRequest();
        photo.setKind("photo");
        photo.setContent(Base64.getEncoder().encodeToString(new byte[2 * 1024 * 1024]));
        final byte[] writer = session(MEMBER_2);
        for (int i = 0; i < 13; i++) {
            final EntryResponse added = features.addEntry(writer, CIRCLE_1_ID, "album", photo);
            assertTrue(added.isOk(), added.getReturnMessage());
        }
        // The test holds none of the content.
        shared.flush();
        shared.clear();
        final Peer reader = joined(MEMBER_3);

        // The answer is the one of the listing, which has read none of the content: not the one of the hub, which counts a page it was given.
        reader.tell(frame("LIST", "\"ref\":\"all\",\"feature\":\"album\""));
        final JsonObject refused = reader.expect("ERROR");
        assertEquals("all", refused.getString("ref"));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), refused.getInt("returnCode"));
        assertEquals("The page is too large: its content is more than 16 MiB as it is stored; ask for fewer entries, or without the content.",
                refused.getString("returnMessage"));

        // The connection stays: the same page without the content, and a smaller one with it.
        reader.tell(frame("LIST", "\"feature\":\"album\",\"bare\":true"));
        final JsonObject bare = reader.expect("ENTRIES");
        assertEquals(13, bare.getJsonArray("entries").size());
        assertFalse(bare.getJsonArray("entries").getJsonObject(0).containsKey("content"));
        reader.tell(frame("LIST", "\"feature\":\"album\",\"limit\":2"));
        final JsonObject fewer = reader.expect("ENTRIES");
        assertEquals(2, fewer.getJsonArray("entries").size());
        assertEquals(photo.getContent().length(), fewer.getJsonArray("entries").getJsonObject(1).getString("content").length());
        assertEquals(1, hub.connections());
    }

    @Test
    void testAPageWhichIsTooLargeForTheConnectionIsRefusedWithTheCodeOfAListingWhichIsTooLarge() {
        // A connection which may hold 1000 characters: each entry of a page counts for more than 512 of them.
        replace(new SocketHub(features, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000, null, new Peers(), new UnsentBudget(2000, 1000)));
        // The notes are added before anybody has joined, so nothing is announced.
        final byte[] writer = session(MEMBER_2);
        for (int i = 1; i <= 3; i++) {
            final EntryRequest note = new EntryRequest();
            note.setKind("note");
            note.setContent(b64("note " + i));
            assertTrue(features.addEntry(writer, CIRCLE_1_ID, BOARD, note).isOk());
        }
        final Peer reader = joined(MEMBER_3);

        reader.tell(frame("LIST", "\"ref\":\"all\",\"feature\":\"board\""));
        final JsonObject refused = reader.expect("ERROR");
        assertEquals("all", refused.getString("ref"));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), refused.getInt("returnCode"));
        assertEquals("The page is too large; ask for fewer entries, or without the content.", refused.getString("returnMessage"));

        reader.tell(frame("LIST", "\"feature\":\"board\",\"limit\":1"));
        assertEquals(1, reader.expect("ENTRIES").getJsonArray("entries").size());
        assertEquals(1, hub.connections());
    }

    @Test
    void testALongContentIsAnnouncedWithoutIt() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final String large = Base64.getEncoder().encodeToString(new byte[15000]);
        assertTrue(large.length() > Constants.MAX_ANNOUNCED_CONTENT);

        writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":\"big\",\"content\":\"" + large + "\""));
        // The announcement leaves the content out, the answer to the writer
        // doesn't: it is built from the same entry.
        final JsonObject answer = writer.answer("ADDED");
        assertEquals(large, answer.getJsonArray("entries").getJsonObject(0).getString("content"));

        final JsonObject added = reader.expect("ADDED").getJsonObject("entry");
        assertFalse(added.containsKey("content"));
        // It is fetched instead.
        reader.tell(frame("GET", "\"feature\":\"board\",\"entryId\":\"" + added.getString("entryId") + "\""));
        assertEquals(large, reader.expect("DONE").getJsonArray("entries").getJsonObject(0).getString("content"));
    }

    // =========================================================================
    // Signals
    // =========================================================================

    @Test
    void testSignalsArePassedOnAndNotStored() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final Peer admin = joined(MEMBER_1);

        // Every Trustee may signal; the others hear it, the sender doesn't.
        reader.tell(frame("SIGNAL", "\"feature\":\"board\",\"signal\":\"typing\""));
        for (final Peer peer : new Peer[] { writer, admin }) {
            final JsonObject signal = peer.expect("SIGNAL");
            assertEquals("typing", signal.getString("signal"));
            assertEquals(MEMBER_3_ID, signal.getString("memberId"));
            assertEquals(MEMBER_3, signal.getString("accountName"));
            assertEquals(BOARD, signal.getString("feature"));
            assertEquals(CIRCLE_1_ID, signal.getString("circleId"));
        }
        // One which comes too soon is dropped; the next one after the interval isn't.
        reader.tell(frame("SIGNAL", "\"feature\":\"board\",\"signal\":\"too soon\""));
        // The frames of a connection are handled in order, so once the count
        // is answered, the signal before it was dropped; then the interval of
        // the board (500 ms) passes on the clock of the hub.
        reader.tell(frame("COUNT", "\"feature\":\"board\""));
        assertEquals(0, reader.expect("COUNTED").getJsonNumber("count").longValue());
        clock.advance(Duration.ofMillis(700));
        reader.tell(frame("SIGNAL", "\"feature\":\"board\",\"signal\":\"again\""));
        assertEquals("again", writer.expect("SIGNAL").getString("signal"));
        assertEquals("again", admin.expect("SIGNAL").getString("signal"));

        // Nothing was stored, and the sender got nothing back.
        reader.tell(frame("COUNT", "\"feature\":\"board\""));
        assertEquals(0, reader.expect("COUNTED").getJsonNumber("count").longValue());

        // Too long, and a feature which declares no signals.
        writer.tell(frame("SIGNAL", "\"feature\":\"board\",\"signal\":\"" + "x".repeat(Constants.MAX_SIGNAL_LENGTH + 1) + "\""));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
        writer.tell(frame("SIGNAL", "\"feature\":\"quiet\",\"signal\":\"psst\""));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), writer.expect("ERROR").getInt("returnCode"));
    }

    // =========================================================================
    // Who is present, and signals to one Member
    // =========================================================================

    @Test
    void testJoiningTellsWhoIsPresent() {
        final Peer first = authenticated(MEMBER_2);
        first.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(List.of(MEMBER_2_ID), present(first.next("JOINED")));

        // The second Member gets the list, and the first is told.
        final Peer second = authenticated(MEMBER_3);
        second.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(sorted(MEMBER_2_ID, MEMBER_3_ID), present(second.next("JOINED")));
        final JsonObject came = first.next("PRESENT");
        assertEquals(MEMBER_3_ID, came.getString("memberId"));
        assertEquals(MEMBER_3, came.getString("accountName"));
        assertEquals(CIRCLE_1_ID, came.getString("circleId"));

        // A further connection of a Member who is present changes nothing,
        // and neither does joining again.
        final Peer further = authenticated(MEMBER_3);
        further.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(sorted(MEMBER_2_ID, MEMBER_3_ID), present(further.next("JOINED")));
        second.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        second.next("JOINED");
        // One of the two leaves: the Member is still there.
        second.tell("{\"type\":\"LEAVE\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        second.next("LEFT");
        first.tell(frame("COUNT", "\"feature\":\"board\""));
        first.next("COUNTED");

        // The last one leaves: the Member went.
        further.tell("{\"type\":\"LEAVE\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        further.next("LEFT");
        final JsonObject went = first.next("ABSENT");
        assertEquals(MEMBER_3_ID, went.getString("memberId"));
        assertEquals(MEMBER_3, went.getString("accountName"));
        assertEquals(CIRCLE_1_ID, went.getString("circleId"));

        // Who left hears no more of it; who comes back is told anew.
        second.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(sorted(MEMBER_2_ID, MEMBER_3_ID), present(second.next("JOINED")));
        assertEquals(MEMBER_3_ID, first.next("PRESENT").getString("memberId"));
    }

    @Test
    void testAMemberGoesWithTheirLastConnection() throws InterruptedException {
        final Peer watcher = joined(MEMBER_1);
        final Peer closing = joined(MEMBER_2);
        final Peer removed = joined(MEMBER_3);
        final Peer loggedOut = joined(member5InCircle());
        for (final String memberId : new String[] { MEMBER_2_ID, MEMBER_3_ID, MEMBER_5_ID }) {
            assertEquals(memberId, watcher.next("PRESENT").getString("memberId"));
        }

        // The connection closes.
        hub.closed(closing.id());
        assertEquals(MEMBER_2_ID, watcher.next("ABSENT").getString("memberId"));

        // The access to the Circle is taken away.
        final ProcessTrusteeRequest remove = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        remove.setAction(Action.REMOVE);
        remove.setCircleId(CIRCLE_1_ID);
        remove.setMemberId(MEMBER_3_ID);
        assertTrue(prepareManagementBean(shared, settings).processTrustee(remove).isOk());
        shared.flush();
        hub.accessChanged(AccessChange.EVERYONE);
        assertEquals(MEMBER_3_ID, watcher.next("ABSENT").getString("memberId"));
        removed.expect("LEFT");

        // The Session ends.
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, loggedOut.token);
        logout.setAction(Action.LOGOUT);
        assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
        shared.flush();
        hub.accessChanged(AccessChange.EVERYONE);
        assertEquals(MEMBER_5_ID, watcher.next("ABSENT").getString("memberId"));
        assertTrue(loggedOut.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));

        // Only the watcher is left.
        watcher.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(List.of(MEMBER_1_ID), present(watcher.next("JOINED")));
    }

    @Test
    void testJoiningUnseen() {
        final Peer watcher = joined(MEMBER_2);
        final Peer unseen = authenticated(MEMBER_3);

        // Unseen, the Member isn't in the list and nobody is told; they see the others.
        unseen.tell("{\"type\":\"JOIN\",\"unseen\":true,\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(List.of(MEMBER_2_ID), present(unseen.next("JOINED")));
        watcher.tell(frame("COUNT", "\"feature\":\"board\""));
        watcher.next("COUNTED");
        final Peer third = joined(MEMBER_1);
        assertEquals(MEMBER_1_ID, unseen.next("PRESENT").getString("memberId"));
        assertEquals(MEMBER_1_ID, watcher.next("PRESENT").getString("memberId"));

        // Joining again decides anew: shown, and unseen again.
        unseen.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(sorted(MEMBER_1_ID, MEMBER_2_ID, MEMBER_3_ID), present(unseen.next("JOINED")));
        assertEquals(MEMBER_3_ID, watcher.next("PRESENT").getString("memberId"));
        assertEquals(MEMBER_3_ID, third.next("PRESENT").getString("memberId"));
        unseen.tell("{\"type\":\"JOIN\",\"unseen\":true,\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(sorted(MEMBER_1_ID, MEMBER_2_ID), present(unseen.next("JOINED")));
        assertEquals(MEMBER_3_ID, watcher.next("ABSENT").getString("memberId"));

        // A connection which closes unseen tells nothing.
        hub.closed(unseen.id());
        watcher.tell(frame("COUNT", "\"feature\":\"board\""));
        watcher.next("COUNTED");
    }

    @Test
    void testASignalToOneMember() {
        final Peer sender = joined(MEMBER_2);
        final Peer other = joined(MEMBER_1);
        final Peer one = joined(MEMBER_3);
        final Peer unseen = authenticated(MEMBER_3);
        unseen.tell("{\"type\":\"JOIN\",\"unseen\":true,\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        unseen.expect("JOINED");
        final Peer own = joined(MEMBER_2);

        // Every connection of the Member gets it, shown or not; nobody else does.
        sender.tell(frame("SIGNAL", "\"feature\":\"fast\",\"to\":\"" + MEMBER_3_ID + "\",\"signal\":\"for you\""));
        for (final Peer peer : new Peer[] { one, unseen }) {
            final JsonObject signal = peer.expect("SIGNAL");
            assertEquals("for you", signal.getString("signal"));
            assertEquals(MEMBER_2_ID, signal.getString("memberId"));
            assertEquals(MEMBER_3_ID, signal.getString("to"));
        }
        // The sender's other connections, by naming the sender; not the sender's own.
        sender.tell(frame("SIGNAL", "\"feature\":\"fast\",\"to\":\"" + MEMBER_2_ID + "\",\"signal\":\"for me\""));
        assertEquals("for me", own.expect("SIGNAL").getString("signal"));

        // Without a least time between two, none is dropped; one for everyone has no "to".
        sender.tell(frame("SIGNAL", "\"feature\":\"fast\",\"signal\":\"for all\""));
        for (final Peer peer : new Peer[] { other, one, unseen, own }) {
            final JsonObject signal = peer.expect("SIGNAL");
            assertEquals("for all", signal.getString("signal"), "Only the signal for everyone reaches everyone.");
            assertFalse(signal.containsKey("to"));
        }
        sender.tell(frame("COUNT", "\"feature\":\"board\""));
        sender.expect("COUNTED");

        // A Member who isn't there gets nothing, and it isn't an error; a "to" which is no ID is one.
        sender.tell(frame("SIGNAL", "\"feature\":\"fast\",\"to\":\"" + MEMBER_5_ID + "\",\"signal\":\"nobody\""));
        sender.tell(frame("SIGNAL", "\"feature\":\"fast\",\"to\":\"someone\",\"signal\":\"x\""));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), sender.expect("ERROR").getInt("returnCode"));
    }

    // =========================================================================
    // What else is told
    // =========================================================================

    @Test
    void testChangesByOtherRequestsAreToldToo() {
        final Peer reader = joined(MEMBER_3);

        // An entry added through the resource API.
        final net.haugr.eds.api.requests.EntryRequest body = new net.haugr.eds.api.requests.EntryRequest();
        body.setKind("note");
        body.setContent(b64("by REST"));
        assertTrue(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, body).isOk());
        assertEquals(b64("by REST"), reader.expect("ADDED").getJsonObject("entry").getString("content"));

        // A feature switched.
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.READONLY).isOk());
        final JsonObject feature = reader.expect("FEATURE");
        assertEquals(BOARD, feature.getString("feature"));
        assertEquals(CIRCLE_1_ID, feature.getString("circleId"));
        assertFalse(feature.containsKey("entry"));

        // The files of the Circle.
        hub.dataChanged(new DataChange(CIRCLE_1_ID, MEMBER_1_ID));
        final JsonObject files = reader.expect("FILES");
        assertEquals(CIRCLE_1_ID, files.getString("circleId"));
        assertEquals(MEMBER_1_ID, files.getString("dataId"));
        hub.dataChanged(new DataChange(CIRCLE_2_ID, MEMBER_1_ID));
    }

    @Test
    void testLeavingEndsTheAnnouncements() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);

        reader.tell("{\"type\":\"LEAVE\",\"ref\":\"bye\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals("bye", reader.expect("LEFT").getString("ref"));
        writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("unheard") + "\""));
        writer.answer("ADDED");

        // The next thing the reader hears is its own answer.
        reader.tell("{\"type\":\"JOIN\",\"ref\":\"back\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals("back", reader.expect("JOINED").getString("ref"));
    }

    @Test
    void testAccessEndsPromptly() throws InterruptedException {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final Peer gone = joined(member5InCircle());

        // member3 is removed from the Circle.
        final ProcessTrusteeRequest remove = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        remove.setAction(Action.REMOVE);
        remove.setCircleId(CIRCLE_1_ID);
        remove.setMemberId(MEMBER_3_ID);
        assertTrue(prepareManagementBean(shared, settings).processTrustee(remove).isOk());
        // In the stone the hub is told after the commit; here the change
        // is flushed, so the hub's thread reads it.
        shared.flush();
        hub.accessChanged(AccessChange.EVERYONE);

        final JsonObject left = reader.expect("LEFT");
        assertEquals(CIRCLE_1_ID, left.getString("circleId"));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), left.getInt("returnCode"));
        reader.tell(frame("LIST", "\"feature\":\"board\""));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), reader.expect("ERROR").getInt("returnCode"));

        // A Session which ended closes its connection.
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, gone.token);
        logout.setAction(Action.LOGOUT);
        assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
        shared.flush();
        hub.accessChanged(AccessChange.ofMember(MEMBER_5_ID));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), gone.expect("ERROR").getInt("returnCode"));
        assertTrue(gone.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, gone.code.get());

        // The others go on.
        writer.tell(frame("COUNT", "\"feature\":\"board\""));
        writer.expect("COUNTED");
    }

    @Test
    void testAConnectionWhichDoesNotReadIsClosed() throws InterruptedException {
        final Peer deaf = new Peer(false);
        hub.open(deaf);
        // The answer to the AUTH frame blocks the connection.
        hub.receive(deaf.id(), "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        assertTrue(deaf.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        for (int i = 0; i <= SocketHub.MAX_PENDING_FRAMES; i++) {
            hub.receive(deaf.id(), "not a frame");
        }

        assertTrue(deaf.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, deaf.code.get());
        assertEquals(0, hub.connections());
    }

    @Test
    void testAnEntryAboutAnotherIsAddedAndListed() {
        final Peer writer = joined(MEMBER_2);
        final String noteId = added(writer);

        writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":\"reply\",\"about\":\"" + noteId + "\",\"content\":\"" + b64("a reply") + "\""));
        final JsonObject reply = writer.answer("ADDED").getJsonArray("entries").getJsonObject(0);
        assertEquals(noteId, reply.getString("about"));

        // Listed by what it is about; an about which is no ID is refused.
        writer.tell(frame("LIST", "\"feature\":\"board\",\"about\":\"" + noteId + "\""));
        final JsonObject page = writer.expect("ENTRIES");
        assertEquals(1, page.getJsonArray("entries").size());
        assertEquals(reply.getString("entryId"), page.getJsonArray("entries").getJsonObject(0).getString("entryId"));
        writer.tell(frame("LIST", "\"feature\":\"board\",\"about\":\"nope\""));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), writer.expect("ERROR").getInt("returnCode"));
    }

    // =========================================================================
    // What a frame lacks, and what fails
    // =========================================================================

    @Test
    void testAFrameMustNameWhatItIsAbout() {
        final Peer peer = open();

        // An AUTH frame without a token.
        peer.tell("{\"type\":\"AUTH\"}");
        final JsonObject refused = peer.expect("ERROR");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getInt("returnCode"));
        assertEquals("The AUTH frame has no token.", refused.getString("returnMessage"));
        // The URL safe alphabet, known by an underscore alone.
        final Peer urlSafe = open();
        urlSafe.tell("{\"type\":\"AUTH\",\"token\":\"____\"}");
        assertNotEquals("The token is not Base64.", urlSafe.expect("ERROR").getString("returnMessage"));

        // A JOIN without a Circle.
        final Peer joining = authenticated(MEMBER_3);
        joining.tell("{\"type\":\"JOIN\",\"ref\":\"j\"}");
        final JsonObject noCircle = joining.expect("ERROR");
        assertEquals("j", noCircle.getString("ref"));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), noCircle.getInt("returnCode"));
        assertEquals(1, hub.connections());
    }

    @Test
    void testAFrameOfAnUnknownConnectionIsIgnored() {
        final Peer peer = authenticated(MEMBER_3);

        assertDoesNotThrow(() -> hub.receive("unknown", "{\"type\":\"AUTH\"}"));
        assertEquals(1, hub.connections());
        // The known connection goes on, and heard nothing in between.
        peer.tell("{\"type\":\"JOIN\",\"ref\":\"j\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals("j", peer.expect("JOINED").getString("ref"));
    }

    @Test
    void testAFailureOfTheStoneIsAnswered() {
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
                throw new IllegalStateException("The database is gone.");
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer peer = authenticated(MEMBER_3);

        peer.tell("{\"type\":\"JOIN\",\"ref\":\"j\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        final JsonObject failed = peer.expect("ERROR");
        assertEquals("j", failed.getString("ref"));
        assertEquals(ReturnCode.ERROR.getCode(), failed.getInt("returnCode"));
        // The client is told nothing of the cause, only a reference to the log.
        assertTrue(failed.getString("returnMessage").startsWith("An unexpected error occurred;"), failed.getString("returnMessage"));
        assertFalse(failed.getString("returnMessage").contains("database"), failed.getString("returnMessage"));
        assertEquals(1, hub.connections());
    }

    @Test
    void testALockWhichWasGivenUpOnIsAnsweredAsBusyNotAsAnError() {
        // The database gave up on a row which a long write holds: as the REST path says it, the stone is busy.
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
                throw new jakarta.persistence.PessimisticLockException("The row is held.");
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer peer = authenticated(MEMBER_3);

        peer.tell("{\"type\":\"JOIN\",\"ref\":\"j\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        final JsonObject busy = peer.expect("ERROR");
        assertEquals("j", busy.getString("ref"));
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getInt("returnCode"));
        assertEquals(net.haugr.eds.core.services.ConflictFailures.MESSAGE, busy.getString("returnMessage"));
        // The connection goes on.
        assertEquals(1, hub.connections());
    }

    @Test
    void testACharacterTheDatabaseCanNotStoreIsRefusedNotAnsweredAsAnError() {
        // PostgreSQL refuses U+0000 in a value (SQLState 22021), at the statement or, wrapped, when the transaction commits.
        final java.sql.SQLException refused = new java.sql.SQLException("invalid byte sequence", "22021");
        final AtomicInteger asked = new AtomicInteger();
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
                final jakarta.persistence.PersistenceException failure = new jakarta.persistence.PersistenceException("The statement failed.", refused);
                throw (asked.incrementAndGet() == 1) ? failure : new jakarta.persistence.RollbackException("The commit failed.", failure);
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer peer = authenticated(MEMBER_3);

        for (final String ref : new String[] { "at the statement", "at the commit" }) {
            peer.tell("{\"type\":\"JOIN\",\"ref\":\"" + ref + "\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
            final JsonObject answer = peer.expect("ERROR");
            assertEquals(ref, answer.getString("ref"));
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), answer.getInt("returnCode"));
            assertEquals(net.haugr.eds.core.services.ConflictFailures.UNSTORABLE, answer.getString("returnMessage"));
            // The connection goes on.
            assertEquals(1, hub.connections());
        }
        assertEquals(2, asked.get());
    }

    @Test
    void testAStarvedPoolIsAnsweredAsBusyNotAsAnErrorOfAFrame() {
        // The pool of the database had no connection for the frame: the stone is busy, with the text of that cause.
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
                throw new PersistenceException("Unable to acquire JDBC Connection", new SQLException("Sorry, acquisition timeout!"));
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer peer = authenticated(MEMBER_3);

        peer.tell("{\"type\":\"JOIN\",\"ref\":\"j\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        final JsonObject busy = peer.expect("ERROR");
        assertEquals("j", busy.getString("ref"));
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getInt("returnCode"));
        assertEquals(ConflictFailures.STARVED, busy.getString("returnMessage"));
        assertEquals(1, hub.connections());
    }

    @Test
    void testTheBusyAnswerOfAFrameIsLoggedWithoutTheTextOfTheDatabase() {
        final ManualWork work = new ManualWork();
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
                throw new PersistenceException("could not execute statement", new SQLException("Key (name_lower)=(secret name) already exists.", "23505"));
            }
        }, new Given<>(work), new Peers()));
        final Peer peer = open();
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        work.drain();
        peer.expect("READY");

        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            peer.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
            work.drain();
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), peer.expect("ERROR").getInt("returnCode"));
            // The class and a fixed word: the text of the exception can hold the values of a key.
            assertEquals(List.of("Socket frame was answered as busy, conflict: PersistenceException"), log.infos());
        }
    }

    @Test
    void testTheBusyAnswerOfTheFirstFrameIsLoggedWithoutTheTextOfTheException() {
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                throw new PersistenceException("could not execute statement, Key (name_lower)=(secret name) already exists.", new SQLException("deadlock detected", "40P01"));
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer peer = open();

        try (LogCapture log = LogCapture.ofDebug(SocketHub.class)) {
            peer.tell("{\"type\":\"AUTH\",\"ref\":\"a\",\"token\":\"AAAA\"}");
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), peer.expect("ERROR").getInt("returnCode"));
            // The class only: the text of the exception can hold the values of a key, and so can its stack.
            assertEquals(List.of("The first socket frame was answered as busy: PersistenceException"), log.debugs());
        }
    }

    @Test
    void testAStarvedPoolAtTheAuthFrameIsAnsweredAsBusyAndTheConnectionIsClosedForALaterTry() throws InterruptedException {
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                throw new PersistenceException("Unable to acquire JDBC Connection", new SQLException("Sorry, acquisition timeout!"));
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer peer = open();

        peer.tell("{\"type\":\"AUTH\",\"ref\":\"a\",\"token\":\"AAAA\"}");
        final JsonObject busy = peer.expect("ERROR");
        assertEquals("a", busy.getString("ref"));
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getInt("returnCode"));
        assertEquals(ConflictFailures.STARVED, busy.getString("returnMessage"));
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, peer.code.get());
    }

    @Test
    void testASessionWithoutAnExpiryIsTakenAsExpired() throws InterruptedException {
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                return new FeatureManager.Identity(MEMBER_3_ID, MEMBER_3, null, null);
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer peer = open();

        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(new byte[32]) + "\"}");
        assertEquals(MEMBER_3_ID, peer.expect("READY").getString("memberId"));
        peer.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertExpired(peer);
        assertEquals(0, hub.connections());
    }

    @Test
    void testTheSweepKeepsSessionsWhichHaveNotExpired() {
        final Peer peer = joined(MEMBER_3);
        // Nor does it close one which hasn't authenticated yet.
        final Peer waiting = open();

        hub.closeExpired();
        assertEquals(2, hub.connections());
        peer.tell(frame("COUNT", "\"feature\":\"board\""));
        assertEquals(0, peer.expect("COUNTED").getJsonNumber("count").longValue());
        waiting.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_2)) + "\"}");
        assertEquals(MEMBER_2_ID, waiting.expect("READY").getString("memberId"));
    }

    @Test
    void testOnlyConnectionsWithoutAuthAreClosedAtTheDeadline() throws InterruptedException {
        // The timer runs one task after the other, in the order of their
        // time: when the last connection is closed, the deadlines of those
        // before it have passed.
        replace(new SocketHub(features, 200, clock, 2000));
        final byte[] token = session(MEMBER_3);
        final Peer authenticating = open();
        authenticating.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(token) + "\"}");
        authenticating.expect("READY");
        final Peer leaving = open();
        hub.closed(leaving.id());
        final Peer silent = open();

        assertTrue(silent.expect("ERROR").getString("returnMessage").startsWith("No AUTH frame within"));
        assertTrue(silent.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, hub.connections());
        // The authenticated one heard nothing of it; the closed one neither.
        authenticating.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(token) + "\"}");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), authenticating.expect("ERROR").getInt("returnCode"));
        assertTrue(leaving.frames.isEmpty());
    }

    @Test
    void testAnAccessCheckPassesOverConnectionsWithoutAuth() throws InterruptedException {
        final Peer waiting = open();
        final Peer gone = joined(member5InCircle());
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, gone.token);
        logout.setAction(Action.LOGOUT);
        assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
        shared.flush();

        hub.accessChanged(AccessChange.EVERYONE);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), gone.expect("ERROR").getInt("returnCode"));
        assertTrue(gone.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));

        // The connection which hadn't authenticated yet still may.
        waiting.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        assertEquals(MEMBER_3_ID, waiting.expect("READY").getString("memberId"));
        assertEquals(1, hub.connections());
    }

    @Test
    void testAFailedAccessCheckEndsOnlyAConnectionWhichLostItsAccess() throws InterruptedException {
        final AtomicReference<RuntimeException> failure = new AtomicReference<>();
        final ManualWork work = new ManualWork();
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public Set<String> readableCircles(final byte[] token) {
                throw failure.get();
            }
        }, new Given<>(work), new Peers()));
        final Peer peer = open();
        peer.token = session(MEMBER_3);
        final String auth = "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(peer.token) + "\"}";
        peer.tell(auth);
        work.drain();
        peer.expect("READY");

        // A check which fails for another reason keeps the connection.
        for (final RuntimeException kept : new RuntimeException[] {
                new EDSException(ReturnCode.DATABASE_ERROR, "The database is busy."), new IllegalStateException("Something broke.") }) {
            failure.set(kept);
            hub.accessChanged(AccessChange.EVERYONE);
            work.next().run();
            peer.tell(auth);
            work.drain();
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), peer.expect("ERROR").getInt("returnCode"), kept.getMessage());
        }

        // One which finds the access gone ends it.
        failure.set(new EDSException(ReturnCode.AUTHORIZATION_WARNING, "No more."));
        hub.accessChanged(AccessChange.EVERYONE);
        work.next().run();
        final JsonObject ended = peer.expect("ERROR");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), ended.getInt("returnCode"));
        assertEquals("No more.", ended.getString("returnMessage"));
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(0, hub.connections());
    }

    @Test
    void testAFrameAnsweredWithAnErrorIsLoggedAsWarn() {
        final ManualWork work = new ManualWork();
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
                throw new EDSException(ReturnCode.DATABASE_ERROR, "The database is busy.");
            }
        }, new Given<>(work), new Peers()));
        final Peer peer = open();
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        work.drain();
        peer.expect("READY");

        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            peer.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
            work.drain();
            assertEquals(ReturnCode.DATABASE_ERROR.getCode(), peer.expect("ERROR").getInt("returnCode"));
            assertEquals(List.of("Socket frame failed with DATABASE_ERROR: The database is busy."), log.warnings());

            // A frame refused for what it asks is not the stone's error.
            peer.tell("{\"type\":\"JOIN\",\"circleId\":\"no id\"}");
            work.drain();
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), peer.expect("ERROR").getInt("returnCode"));
            assertEquals(1, log.warnings().size());
        }
    }

    /**
     * The parser throws a plain RuntimeException at 1000 levels, which the
     * hub answered with 500 and logged as an error with its stack: it is a
     * frame which is not one, answered 406, and logged at no level the log of
     * the operator shows.
     */
    @Test
    void testAFrameNestedTooDeeplyIsRefusedAndNotLogged() throws InterruptedException {
        final ManualWork work = manualWork();
        final String deep = "{\"type\":\"GET\",\"x\":" + "{\"a\":".repeat(1500);
        final Peer first = open();
        final Peer peer = open();
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        work.drain();
        peer.expect("READY");

        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            peer.tell(deep);
            work.drain();
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), peer.expect("ERROR").getInt("returnCode"));
            assertEquals(List.of(), log.errors());
            assertEquals(List.of(), log.warnings());

            // As the first frame it closes the connection, with the same answer.
            first.tell(deep);
            work.drain();
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), first.expect("ERROR").getInt("returnCode"));
            assertTrue(first.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(List.of(), log.errors());
        }
        assertEquals(1, hub.connections());
    }

    @Test
    void testAnErrorBeforeAuthIsNotLoggedAsWarn() throws InterruptedException {
        final ManualWork work = new ManualWork();
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                throw new EDSException(ReturnCode.CRYPTO_ERROR, "EDS is locked, the MasterKey is not loaded.");
            }
        }, new Given<>(work), new Peers()));
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            // A locked stone fails every AUTH; an unknown client can try many
            // times, each with a connection of its own, which is closed.
            for (int i = 0; i < 3; i++) {
                final Peer peer = open();
                peer.tell("{\"type\":\"AUTH\",\"token\":\"AAAA\"}");
                work.drain();
                assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), peer.expect("ERROR").getInt("returnCode"));
                // The stone failed, not the Session: the client may try again
                // later, and doesn't take it for an ended Session (1008).
                assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
                assertEquals(SocketConnection.TRY_AGAIN_LATER, peer.code.get());
            }
            assertEquals(List.of(), log.warnings());
            assertEquals(0, hub.connections());
        }
    }

    @Test
    void testAConnectionWhichClosedWhileItsJoinWaitedJoinsNothing() {
        final ManualWork work = manualWork();
        final Peer closing = open();
        closing.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        closing.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");

        // Closed before its frames are handled, which still are.
        hub.closed(closing.id());
        work.drain();
        assertEquals(0, hub.connections());

        // Nobody else sees it present.
        final Peer watcher = open();
        watcher.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_1)) + "\"}");
        watcher.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        work.drain();
        watcher.expect("READY");
        assertEquals(List.of(MEMBER_1_ID), present(watcher.next("JOINED")));
        assertTrue(closing.frames.isEmpty());
    }

    @Test
    void testWhatWaitsForAConnectionWhichClosedDoesNothing() {
        final ManualWork work = manualWork();
        final Peer joining = open();
        final Peer checked = open();
        for (final Peer peer : new Peer[] { joining, checked }) {
            peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
            work.drain();
            peer.expect("READY");
        }

        // A frame waits while its connection closes: the token is gone, so
        // it asks for nothing.
        joining.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        final Runnable join = work.next();
        hub.closed(joining.id());
        join.run();
        // And so does a check of the access.
        hub.accessChanged(AccessChange.EVERYONE);
        final Runnable check = work.next();
        hub.closed(checked.id());
        check.run();
        work.drain();

        assertEquals(0, hub.connections());
        assertTrue(joining.frames.isEmpty());
        assertTrue(checked.frames.isEmpty());
    }

    @Test
    void testAFrameWhichTheExecutorRefusesIsDropped() {
        final ManualWork work = manualWork();
        final Peer peer = open();
        final String auth = "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}";

        work.refusing = true;
        peer.tell(auth);
        work.refusing = false;
        peer.tell(auth);
        work.drain();

        // Only the second AUTH was handled: the next one is refused as a repetition.
        peer.expect("READY");
        peer.tell(auth);
        work.drain();
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), peer.expect("ERROR").getInt("returnCode"));
    }

    @Test
    void testTheHubRunsWithOrWithoutAnExecutorOfTheRuntime() {
        // Without one, each frame gets a virtual thread.
        replace(new SocketHub(features, new Given<>(null), new Peers()));
        assertJoins(authenticated(MEMBER_3));
        replace(new SocketHub(features, 200));
        assertJoins(authenticated(MEMBER_2));
    }

    private static void assertJoins(final Peer peer) {
        peer.tell("{\"type\":\"JOIN\",\"ref\":\"j\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals("j", peer.expect("JOINED").getString("ref"));
    }

    @Test
    void testAHubOutsideCdiDoesNothing() {
        final SocketHub proxy = new SocketHub();

        assertDoesNotThrow(() -> proxy.accessChanged(AccessChange.EVERYONE));
        assertDoesNotThrow(proxy::shutdown);
        assertEquals(0, proxy.connections());
    }

    @Test
    void testAnAccessChangeAfterTheShutdownIsNotChecked() {
        final Peer peer = authenticated(MEMBER_3);
        hub.shutdown();

        assertDoesNotThrow(() -> hub.accessChanged(AccessChange.EVERYONE));
        assertDoesNotThrow(() -> hub.accessChanged(AccessChange.EVERYONE));
        assertEquals(0, hub.connections());
        assertTrue(peer.frames.isEmpty());
    }

    @Test
    void testAConnectionWhichSendsTooMuchIsClosed() throws InterruptedException {
        final Peer flooding = authenticated(MEMBER_3);

        hub.receive(flooding.id(), "x".repeat((int) SocketHub.MAX_PENDING_RECEIVED + 1));
        assertTrue(flooding.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, flooding.code.get());
        assertEquals(0, hub.connections());
    }

    @Test
    void testAFailedSendDoesNotEndTheConnection() {
        final Peer failing = new Peer(true, true);
        hub.open(failing);
        final String auth = "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}";

        failing.tell(auth);
        failing.expect("READY");
        // The next answer is sent all the same.
        failing.tell(auth);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), failing.expect("ERROR").getInt("returnCode"));
        assertEquals(1, hub.connections());
    }


    // =========================================================================
    // A connection which the hub closes is ended on the wire
    // =========================================================================

    /** Long enough for the close timeout of these tests (200 ms) and then some, short enough for a test which must fail on the base. */
    private static final long ABORT_WAIT_SECONDS = 5;

    @Test
    void testTheAuthTimeoutAbortsAConnectionWhichDoesNotRead() throws InterruptedException {
        // Before AUTH, a stubborn peer, whose ERROR frame blocks the sender.
        final SocketHub hurried = new SocketHub(features, 200, clock, 100);
        stoppedHubs.add(hurried);
        try (LogCapture log = LogCapture.ofDebug(SocketHub.class)) {
            final Peer peer = new Peer(false);
            peer.stubborn = true;
            peer.source = "198.51.100.7";
            hurried.open(peer);

            assertAborted(peer, SocketConnection.POLICY_VIOLATION);
            assertEquals(0, hurried.connections());
            assertEquals(0, hurried.waitingForAuth());
            // The send in progress ended with an exception, which is logged at DEBUG only.
            assertTrue(logged(log, "Sending to the socket connection " + peer.id() + " failed."), log.debugs().toString());
            // What a thread of the hub logs after the last check is not seen: a moment to settle.
            Settle.settle(300);
            assertEquals(List.of(), log.infos());
            assertEquals(List.of(), log.warnings());
            assertEquals(List.of(), log.errors());
        } finally {
            hurried.shutdown();
        }
    }

    @Test
    void testAWrongAuthAbortsAConnectionWhichDoesNotRead() throws InterruptedException {
        // The way of drop().
        final Peer peer = new Peer(false);
        peer.stubborn = true;
        hub.open(peer);
        peer.tell("{\"type\":\"AUTH\",\"ref\":\"a\",\"token\":\"AAAA\"}");

        assertAborted(peer, SocketConnection.POLICY_VIOLATION);
        assertEquals(0, hub.connections());
        assertEquals(0, hub.waitingForAuth());
    }

    @Test
    void testAnOverloadedConnectionWhichDoesNotReadIsAbortedAndLeavesNothing() throws InterruptedException {
        // For an authenticated peer with a backlog and a blocked sender.
        final Peer observer = joined(MEMBER_1);
        final Peer deaf = new Peer(false);
        deaf.stubborn = true;
        hub.open(deaf);
        hub.receive(deaf.id(), "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        assertTrue(deaf.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        hub.receive(deaf.id(), "{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertEquals(MEMBER_3_ID, observer.next("PRESENT").getString("memberId"));
        for (int i = 0; i <= SocketHub.MAX_PENDING_FRAMES; i++) {
            hub.receive(deaf.id(), "not a frame");
        }

        assertAborted(deaf, SocketConnection.TRY_AGAIN_LATER);
        assertEquals(1, hub.connections());
        assertEquals(0, hub.waitingForAuth());
        // No presence is left.
        assertEquals(MEMBER_3_ID, observer.next("ABSENT").getString("memberId"));
    }

    @Test
    void testAMessageTooBigAbortsOffTheCallingThread() throws InterruptedException {
        // tooBig() runs on the event loop, where the library's close would throw.
        final Peer peer = new Peer(false);
        peer.stubborn = true;
        hub.open(peer);
        hub.tooBig(peer.id());

        assertAborted(peer, SocketConnection.MESSAGE_TOO_BIG);
        assertEquals(List.of("close", "abort"), peer.events);
        assertEquals(0, hub.connections());
    }

    @Test
    void testAnExpiredSessionAbortsAConnectionWhichDoesNotRead() throws InterruptedException {
        // The way of closeExpired().
        final Peer deaf = new Peer(false);
        deaf.stubborn = true;
        hub.open(deaf);
        hub.receive(deaf.id(), "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        assertTrue(deaf.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        clock.advance(Duration.ofMinutes(settings.getSessionTimeout() + 1L));
        hub.closeExpired();

        assertAborted(deaf, SocketConnection.POLICY_VIOLATION);
        assertEquals(0, hub.connections());
    }

    @Test
    void testAConnectionRefusedAtTheDoorIsAbortedToo() throws InterruptedException {
        // Refused for the places of its source before AUTH, it has no Client.
        for (int i = 0; i < SocketHub.MAX_WAITING_PER_SOURCE; i++) {
            openFrom("203.0.113.9");
        }
        final Peer over = new Peer(false);
        over.stubborn = true;
        over.source = "203.0.113.9";
        hub.open(over);

        assertTrue(over.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, over.code.get());
        assertEquals(1, over.aborts.get());
        assertTrue(over.abortOnVirtualThread.get());
    }

    @Test
    void testAConnectionRefusedAfterTheShutdownIsAbortedAtOnce() throws InterruptedException {
        // The timers are stopped: scheduling the forced close is rejected, and the abort is made at once instead.
        final SocketHub stopped = new SocketHub(features, 200, clock, 100);
        stoppedHubs.add(stopped);
        stopped.shutdown();
        for (int i = 0; i < SocketHub.MAX_WAITING_PER_SOURCE; i++) {
            final Peer waiting = new Peer(true);
            waiting.source = "203.0.113.10";
            stopped.open(waiting);
        }
        final Peer over = new Peer(false);
        over.stubborn = true;
        over.source = "203.0.113.10";
        stopped.open(over);

        assertTrue(over.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, over.aborts.get());
    }

    @Test
    void testAConnectionOpenedAfterTheShutdownIsDroppedAtOnce() throws InterruptedException {
        // The AUTH timer can't be scheduled: the connection which would wait for it is dropped now.
        final SocketHub stopped = new SocketHub(features, 200, clock, 100);
        stoppedHubs.add(stopped);
        stopped.shutdown();
        final Peer peer = new Peer(false);
        peer.stubborn = true;
        stopped.open(peer);

        assertTrue(peer.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(0, stopped.connections());
    }

    @Test
    void testAnAbortWhichFailsIsLoggedAtDebugOnly() throws InterruptedException {
        // abort() may throw a RuntimeException; the hub still lets the connection go.
        final SocketHub hurried = new SocketHub(features, 200, clock, 100);
        stoppedHubs.add(hurried);
        try (LogCapture log = LogCapture.ofDebug(SocketHub.class)) {
            final Peer peer = new Peer(false);
            peer.stubborn = true;
            peer.abortFails = true;
            hurried.open(peer);

            assertTrue(peer.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(peer.sendEnded.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(0, hurried.connections());
            assertTrue(logged(log, "Aborting the socket connection " + peer.id() + " failed."), log.debugs().toString());
            Settle.settle(300);
            assertEquals(List.of(), log.warnings());
            assertEquals(List.of(), log.errors());
        } finally {
            hurried.shutdown();
        }
    }

    @Test
    void testAConnectionWhoseCloseFailsIsStillAbortedAndLetGo() throws InterruptedException {
        // close() may throw a RuntimeException; abort() and the clearing follow all the same,
        // and nothing is logged above DEBUG for the anonymous connection.
        final SocketHub hurried = new SocketHub(features, 200, clock, 100);
        stoppedHubs.add(hurried);
        try (LogCapture log = LogCapture.ofDebug(SocketHub.class)) {
            final Peer peer = new Peer(false);
            peer.stubborn = true;
            peer.closeFails = true;
            hurried.open(peer);

            assertTrue(peer.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS), "abort() was not called, events: " + peer.events);
            assertEquals(List.of("close", "abort"), peer.events);
            // The cleared connection has no sender any more: the blocked send ended.
            assertTrue(peer.sendEnded.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(0, hurried.connections());
            assertEquals(0, hurried.waitingForAuth());
            assertTrue(logged(log, "Closing the socket connection " + peer.id() + " failed."), log.debugs().toString());
            // What a thread of the hub logs after the last check is not seen: a moment to settle.
            Settle.settle(300);
            assertEquals(List.of(), log.infos());
            assertEquals(List.of(), log.warnings());
            assertEquals(List.of(), log.errors());
        } finally {
            hurried.shutdown();
        }
    }

    @Test
    void testAnAbortIsMadeOnceAlsoWhenTheGracefulCloseHasFinished() throws InterruptedException {
        // A client which reads is closed as it was, and the forced close after it
        // is the connection's no-op; the hub calls it once all the same.
        final Peer peer = new Peer(true);
        hub.open(peer);
        peer.tell("{\"type\":\"AUTH\",\"ref\":\"a\",\"token\":\"AAAA\"}");
        peer.expect("ERROR");
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));

        assertTrue(peer.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
        Settle.settle(500);
        assertEquals(1, peer.aborts.get());
        assertEquals(List.of("close", "abort"), peer.events);
        assertEquals(SocketConnection.POLICY_VIOLATION, peer.code.get());
    }

    @Test
    void testAConnectionWhichItsClientClosedIsAbortedAfterTheGrace() throws InterruptedException {
        // The client sent a Close frame and does not read the answer: the library keeps the channel, and the hub forces it shut.
        final Peer peer = new Peer(true);
        hub.open(peer);
        final long start = System.nanoTime();
        hub.closed(peer.id());

        assertEquals(0, hub.connections());
        assertEquals(1L, peer.aborted.getCount(), "The transport was forced shut before the grace.");
        assertTrue(peer.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS), "The stone never aborted the connection, events: " + peer.events);
        final long millis = TimeUnit.NANOSECONDS.toMillis(peer.abortedAt - start);
        assertTrue(millis >= 150, "Aborted after " + millis + " ms, before the grace of 200 ms");
        assertTrue(peer.abortOnVirtualThread.get(), "abort() ran on a platform thread");
        Settle.settle(500);
        // The hub did not close it: the client did, and the hub only forces the transport shut, once.
        assertEquals(List.of("abort"), peer.events);
        assertEquals(1, peer.aborts.get());
    }

    @Test
    void testAConnectionWhichTheHubClosedIsAbortedOnceAlthoughTheLibraryAnnouncesItsClose() throws InterruptedException {
        // After the hub's own close the library calls closed() too: the hub has removed the connection, so nothing is scheduled again.
        final Peer peer = new Peer(false);
        peer.stubborn = true;
        hub.open(peer);
        hub.tooBig(peer.id());
        hub.closed(peer.id());

        assertAborted(peer, SocketConnection.MESSAGE_TOO_BIG);
        assertEquals(0, hub.connections());
    }

    @Test
    void testTheForcedCloseOfAClosedConnectionLeavesAnotherOneAlone() throws InterruptedException {
        final Peer gone = new Peer(true);
        hub.open(gone);
        hub.closed(gone.id());
        final Peer other = new Peer(true);
        hub.open(other);

        assertTrue(gone.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
        Settle.settle(300);
        assertEquals(0, other.aborts.get());
        assertEquals(1L, other.closed.getCount());
        assertEquals(1, hub.connections());
    }

    @Test
    void testTheCloseTimeoutIsTwoSecondsBeforeAuthAndTheHubsAfter() throws InterruptedException {
        // T is 2 s before AUTH and the close timeout of the hub (10 s; 3 s here) after.
        assertEquals(2_000, SocketHub.PRE_AUTH_CLOSE_TIMEOUT_MILLIS);
        assertEquals(10_000, SocketHub.CLOSE_TIMEOUT_MILLIS);
        final SocketHub slow = new SocketHub(features, 3_000, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000);
        stoppedHubs.add(slow);
        try {
            final Peer before = new Peer(false);
            before.stubborn = true;
            slow.open(before);
            final long start = System.nanoTime();
            slow.tooBig(before.id());
            assertTrue(before.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
            final long beforeMillis = TimeUnit.NANOSECONDS.toMillis(before.abortedAt - start);
            assertTrue((beforeMillis >= 1_900) && (beforeMillis < 2_900), "Before AUTH after " + beforeMillis + " ms");

            final Peer after = new Peer(false);
            after.stubborn = true;
            slow.open(after);
            slow.receive(after.id(), "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
            assertTrue(after.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
            final long authenticated = System.nanoTime();
            slow.tooBig(after.id());
            assertTrue(after.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS));
            final long afterMillis = TimeUnit.NANOSECONDS.toMillis(after.abortedAt - authenticated);
            assertTrue((afterMillis >= 2_900) && (afterMillis < 4_500), "After AUTH after " + afterMillis + " ms");
        } finally {
            slow.shutdown();
        }
    }

    /** Whether the line is logged at DEBUG, which the thread of the hub may do a moment after the test saw its effect. */
    private static boolean logged(final LogCapture log, final String line) throws InterruptedException {
        for (int i = 0; (i < 100) && !loggedNow(log, line); i++) {
            Settle.settle(50);
        }
        return loggedNow(log, line);
    }

    /** The captured text of a line which has a cause starts with the line. */
    private static boolean loggedNow(final LogCapture log, final String line) {
        return log.debugs().stream().anyMatch(text -> text.startsWith(line));
    }

    /**
     * The connection was closed gracefully first, then aborted once, on a virtual thread, and nothing of it is left:
     * its blocked send has ended.
     */
    private void assertAborted(final Peer peer, final int closeCode) throws InterruptedException {
        assertTrue(peer.aborted.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS), "The stone never aborted the connection, events: " + peer.events);
        assertEquals(closeCode, peer.code.get());
        assertEquals("close", peer.events.getFirst());
        assertTrue(peer.abortOnVirtualThread.get(), "abort() ran on a platform thread");
        if (peer.sending.getCount() == 0) {
            assertTrue(peer.sendEnded.await(ABORT_WAIT_SECONDS, TimeUnit.SECONDS), "The blocked send is still alive.");
        }
        // Once: nothing aborts again.
        Settle.settle(500);
        assertEquals(1, peer.aborts.get());
        assertEquals(List.of("close", "abort"), peer.events);
    }

    // =========================================================================
    // Limits before AUTH, the access versions and the budgets
    // =========================================================================

    @Test
    void testOnlySoManyConnectionsWaitForTheirAuth() throws InterruptedException {
        assertEquals(5, SocketHub.AUTH_TIMEOUT_SECONDS);
        final List<Peer> waiting = new ArrayList<>();
        for (int i = 0; i < SocketHub.MAX_WAITING_FOR_AUTH; i++) {
            waiting.add(open());
        }
        assertEquals(SocketHub.MAX_WAITING_FOR_AUTH, hub.connections());

        // One more is closed at once, and not kept.
        final Peer refused = open();
        assertTrue(refused.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, refused.code.get());
        assertEquals(SocketHub.MAX_WAITING_FOR_AUTH, hub.connections());

        // One which authenticates no longer waits, so another may come; so
        // may one when a waiting one goes.
        final Peer first = waiting.getFirst();
        first.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        first.expect("READY");
        final Peer next = open();
        hub.closed(waiting.get(1).id());
        final Peer last = open();
        assertEquals(1L, next.closed.getCount());
        assertEquals(1L, last.closed.getCount());
        assertEquals(SocketHub.MAX_WAITING_FOR_AUTH + 1, hub.connections());
    }

    @Test
    void testOneSourceHoldsOnlyAFewPlacesBeforeAuthAndAnotherStillGetsIn() throws InterruptedException {
        final List<Peer> flood = new ArrayList<>();
        for (int i = 0; i < SocketHub.MAX_WAITING_PER_SOURCE; i++) {
            flood.add(openFrom("203.0.113.9"));
        }
        // The next one of the same source is refused at once, though the stone is far from full.
        final Peer over = openFrom("203.0.113.9");
        assertTrue(over.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, over.code.get());
        assertEquals(SocketHub.MAX_WAITING_PER_SOURCE, hub.connections());

        final Peer real = openFrom("198.51.100.4");
        assertEquals(1L, real.closed.getCount());
        assertEquals(SocketHub.MAX_WAITING_PER_SOURCE + 1, hub.connections());
        flood.forEach(peer -> hub.closed(peer.id()));
        hub.closed(real.id());
    }

    @Test
    void testARealUserIsNotRefusedWhenAnonymousSourcesHoldAllTheSlots() {
        // 32 sources hold 8 each: every place.
        final List<Peer> held = new ArrayList<>();
        for (int source = 0; source < SocketHub.MAX_WAITING_FOR_AUTH / SocketHub.MAX_WAITING_PER_SOURCE; source++) {
            for (int i = 0; i < SocketHub.MAX_WAITING_PER_SOURCE; i++) {
                held.add(openFrom("10.0.0." + source));
            }
        }
        assertEquals(SocketHub.MAX_WAITING_FOR_AUTH, hub.connections());

        final Peer real = openFrom("198.51.100.4");
        // The oldest connection of a source which holds many was closed for it, at once and not by the timeout of the AUTH.
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        List<Peer> evicted = evicted(held);
        while (evicted.isEmpty() && (System.nanoTime() < until)) {
            Thread.onSpinWait();
            evicted = evicted(held);
        }
        assertEquals(1, evicted.size());
        assertEquals(0L, evicted.getFirst().closed.getCount());
        assertEquals(1L, real.closed.getCount());
        assertEquals(SocketHub.MAX_WAITING_FOR_AUTH, hub.connections());
        real.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        real.expect("READY");
        // None is left to the timers of the AUTH, which would run in the tests which follow.
        held.forEach(peer -> hub.closed(peer.id()));
    }

    @Test
    void testAConnectionWhichLostItsPlaceBeforeItWasRegisteredIsClosedAtOnce() throws InterruptedException {
        // The timer of the AUTH is far off: only the check after the registration can close it in time.
        replace(new SocketHub(features, 200, clock, 60_000));
        final List<Peer> held = new ArrayList<>();
        for (int i = 0; i < SocketHub.MAX_WAITING_FOR_AUTH - 1; i++) {
            held.add(open());
        }
        // The only connection with a source: the one which another connection takes the place of.
        final Peer victim = new Peer(true);
        victim.source = "198.51.100.1";
        final Peer racer = new Peer(true);
        racer.source = "198.51.100.2";
        // The ID is asked three times by open: for the place, by the new Client, and for the registration; the racer opens at the second.
        victim.onId = () -> victim.onId = () -> hub.open(racer);
        hub.open(victim);

        assertTrue(victim.closed.await(5, TimeUnit.SECONDS), "The connection was not closed at once");
        assertEquals(SocketConnection.TRY_AGAIN_LATER, victim.code.get());
        assertEquals(1L, racer.closed.getCount());
        assertEquals(SocketHub.MAX_WAITING_FOR_AUTH, hub.connections());
        racer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        racer.expect("READY");
        held.forEach(peer -> hub.closed(peer.id()));
    }

    private static List<Peer> evicted(final List<Peer> held) {
        return held.stream().filter(peer -> peer.code.get() == SocketConnection.TRY_AGAIN_LATER).toList();
    }

    @Test
    void testBeforeAuthOnlyALittleMayWait() throws InterruptedException {
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            final Peer peer = open();
            peer.tell("x".repeat((int) SocketHub.MAX_PENDING_RECEIVED_BEFORE_AUTH + 1));

            assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.TRY_AGAIN_LATER, peer.code.get());
            assertEquals(0, hub.connections());
            // Anyone could do it, so it isn't a WARN.
            assertEquals(List.of(), log.warnings());
        }
    }

    @Test
    void testTheLimitOfAMessageIsLittleBeforeAuthMoreAfterAndNothingForAConnectionWhichIsGone() {
        final Peer waiting = open();
        assertEquals(SocketHub.MAX_PENDING_RECEIVED_BEFORE_AUTH, hub.messageLimit(waiting.id()));
        assertEquals(64L * 1024, hub.messageLimit(waiting.id()));

        final Peer authenticated = authenticated(MEMBER_3);
        assertEquals(SocketHub.MAX_MESSAGE_CHARACTERS, hub.messageLimit(authenticated.id()));
        assertEquals(256L * 1024, hub.messageLimit(authenticated.id()));
        // The limit of a message is the size of a frame.
        assertEquals(SocketEndpoint.MAX_FRAME_BYTES, hub.messageLimit(authenticated.id()));

        hub.closed(authenticated.id());
        assertEquals(0L, hub.messageLimit(authenticated.id()));
        assertEquals(0L, hub.messageLimit("never-opened"));
        hub.closed(waiting.id());
    }

    @Test
    void testAMessageWhichIsTooBigClosesTheConnectionOnceWithoutAWarningBeforeAuth() throws InterruptedException {
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            final Peer peer = open();

            hub.tooBig(peer.id());
            hub.tooBig(peer.id());
            assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.MESSAGE_TOO_BIG, peer.code.get());
            assertEquals(1009, peer.code.get());
            assertEquals(0, hub.connections());
            // Anyone could do it, so it isn't a WARN; and it is closed once.
            assertEquals(List.of(), log.warnings());
            assertEquals(1, peer.closes.get());
            // The connection is not known any more.
            assertEquals(0L, hub.messageLimit(peer.id()));
        }
    }

    @Test
    void testAMessageWhichIsTooBigFreesThePlaceForTheAuth() throws InterruptedException {
        final List<Peer> held = new ArrayList<>();
        for (int i = 0; i < SocketHub.MAX_WAITING_PER_SOURCE; i++) {
            held.add(openFrom("203.0.113.7"));
        }

        hub.tooBig(held.getFirst().id());
        assertTrue(held.getFirst().closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        // The source holds 7 places now, so one more of it is let in and not refused at once.
        final Peer next = openFrom("203.0.113.7");
        assertEquals(1L, next.closed.getCount());
        assertEquals(SocketHub.MAX_WAITING_PER_SOURCE, hub.connections());
        held.stream().skip(1).forEach(peer -> hub.closed(peer.id()));
        hub.closed(next.id());
    }

    @Test
    void testAMessageWhichIsTooBigAfterAuthIsAWarnWithoutItsContent() throws InterruptedException {
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            final Peer peer = authenticated(MEMBER_3);

            hub.tooBig(peer.id());
            assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.MESSAGE_TOO_BIG, peer.code.get());
            assertEquals(0, hub.connections());
            assertEquals(List.of("A message is too big for the socket connection " + peer.id() + ", it is closed."), log.warnings());
        }
    }

    @Test
    void testNothingOfACircleIsSentBeforeTheAccessIsCheckedAgain() throws InterruptedException {
        final ManualWork work = manualWork();
        final Peer reader = joinedBy(work, MEMBER_3);

        // member3 is removed from the Circle, and the hub is told; the check
        // of the connection waits for the work.
        final ProcessTrusteeRequest remove = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        remove.setAction(Action.REMOVE);
        remove.setCircleId(CIRCLE_1_ID);
        remove.setMemberId(MEMBER_3_ID);
        assertTrue(prepareManagementBean(shared, settings).processTrustee(remove).isOk());
        shared.flush();
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));

        // An entry added now isn't sent to it before it was checked.
        final net.haugr.eds.api.requests.EntryRequest body = new net.haugr.eds.api.requests.EntryRequest();
        body.setKind("note");
        body.setContent(b64("not for member3"));
        assertTrue(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, body).isOk());
        assertNull(reader.frames.poll(300, TimeUnit.MILLISECONDS));

        // Checked, it is told that it left, and never gets the entry.
        work.drain();
        assertEquals(CIRCLE_1_ID, reader.expect("LEFT").getString("circleId"));
        assertNull(reader.frames.poll(300, TimeUnit.MILLISECONDS));
    }

    @Test
    void testWhatIsHeldIsSentInOrder() {
        final ManualWork work = manualWork();
        final Peer reader = joinedBy(work, MEMBER_3);

        // The access to the Circle changes, but member3 keeps it: what is
        // told meanwhile waits behind the check. Once checked, what comes
        // next still waits behind what was held, so the order is kept.
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "first"));
        work.next().run();
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "second"));
        work.drain();
        assertEquals("first", reader.expect("FILES").getString("dataId"));
        assertEquals("second", reader.expect("FILES").getString("dataId"));
    }

    @Test
    void testWhatWaitsForACheckCountsAsUnsentUntilItIsSentOrDropped() {
        final Set<String> readable = ConcurrentHashMap.newKeySet();
        readable.add(CIRCLE_1_ID);
        final ManualWork work = checking(() -> { }, () -> Set.copyOf(readable));
        final Peer reader = joinedBy(work, MEMBER_3);
        // The answer to the JOIN counts until its sending has ended, which is a moment after it came.
        awaitNothingUnsent();

        // Two wait for a check, and are sent once it is made.
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "first"));
        final long one = hub.unsentHeld();
        assertTrue(one > 0);
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "other"));
        assertEquals(List.of(2 * one, 2 * one), List.of(hub.unsentHeld(), hub.unsentOf(MEMBER_3_ID)));
        work.drain();
        assertEquals("first", reader.expect("FILES").getString("dataId"));
        assertEquals("other", reader.expect("FILES").getString("dataId"));
        awaitNothingUnsent();

        // The access has ended: it is not told, and no longer counted.
        readable.clear();
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "third"));
        assertEquals(one, hub.unsentHeld());
        work.drain();
        reader.expect("LEFT");
        awaitNothingUnsent();
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void testWhatWaitsForACheckIsNoLongerCountedOnceTheConnectionIsClosed(final boolean byThePeer) {
        final ManualWork work = manualWork();
        final Peer reader = joinedBy(work, MEMBER_3);
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "never told"));
        assertTrue(hub.unsentHeld() > 0);

        if (byThePeer) {
            hub.closed(reader.id());
        } else {
            hub.failed(reader.id());
        }
        awaitNothingUnsent();
        // The task which was to send it finds nothing, and gives nothing back a second time.
        work.drain();
        assertEquals(List.of(0L, 0L), List.of(hub.unsentHeld(), hub.unsentOf(MEMBER_3_ID)));
    }

    /** What waits for a check passes the limits as anything which waits to be sent: the connection is closed for it. */
    @Test
    void testTooMuchWhichWaitsForACheckClosesTheConnection() throws InterruptedException {
        final ManualWork work = manualWork();
        final Peer reader = joinedBy(work, MEMBER_3);
        awaitNothingUnsent();
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        for (int i = 0; i < SocketHub.MAX_PENDING_FRAMES; i++) {
            hub.dataChanged(new DataChange(CIRCLE_1_ID, "id"));
        }
        assertEquals(1, hub.connections());
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "id"));
        assertEquals(0, hub.connections());
        awaitNothingUnsent();
        work.drain();
        assertEquals(0, hub.unsentHeld());
        assertNull(reader.frames.poll(100, TimeUnit.MILLISECONDS));
    }

    private void awaitNothingUnsent() {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while ((hub.unsentHeld() != 0) && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
        assertEquals(0, hub.unsentHeld());
    }

    @Test
    void testTheLastTwoConnectionsOfAMemberWhichCloseTogetherAreToldAsOneWhichGoes() throws InterruptedException {
        final CountDownLatch inside = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        // Whoever joins last holds the lock of the presence, until both others were closed.
        final Peers link = new Peers() {
            @Override
            public boolean publish(final String type, final String body) {
                if (SocketHub.PRESENCE.equals(type) && body.contains(MEMBER_1_ID)) {
                    inside.countDown();
                    try {
                        release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                }
                return true;
            }
        };
        replace(new SocketHub(features, 200, link));
        final Peer watcher = joined(MEMBER_3);
        final Peer first = joined(MEMBER_2);
        final Peer second = joined(MEMBER_2);
        watcher.next("PRESENT");
        authenticated(MEMBER_1).tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        assertTrue(inside.await(WAIT_SECONDS, TimeUnit.SECONDS));
        final List<Thread> closing = List.of(Thread.startVirtualThread(() -> hub.closed(first.id())), Thread.startVirtualThread(() -> hub.closed(second.id())));
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while ((hub.connections() > 2) && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
        release.countDown();
        for (final Thread thread : closing) {
            thread.join();
        }

        assertEquals(MEMBER_1_ID, watcher.next("PRESENT").getString("memberId"));
        assertEquals(MEMBER_2_ID, watcher.next("ABSENT").getString("memberId"));
        // Nothing more was told of it, and it is not among those who are present.
        watcher.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        final JsonArray present = watcher.next("JOINED").getJsonArray("present");
        assertEquals(Set.of(MEMBER_1_ID, MEMBER_3_ID), Set.copyOf(present.getValuesAs(JsonString::getString)));
    }

    /** What this stone says of who is present here, in its order, gives another stone who is: also if it is asked while they come and go. */
    @Test
    void testAnotherStoneWhichAsksWhileAMemberComesBackHearsThatItIsPresent() throws InterruptedException {
        final CountDownLatch inside = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Consumer<Peers.Message>> asked = new AtomicReference<>();
        final Set<String> heard = ConcurrentHashMap.newKeySet();
        final Peers link = new Peers() {
            @Override
            public void on(final String type, final Consumer<Peers.Message> handler) {
                if (Peers.HELLO.equals(type)) {
                    asked.set(handler);
                }
            }

            @Override
            public boolean publish(final String type, final String body) {
                hear(heard, type, body);
                if (SocketHub.PRESENCE.equals(type) && body.contains(MEMBER_1_ID)) {
                    inside.countDown();
                    try {
                        release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                }
                return true;
            }
        };
        replace(new SocketHub(features, 200, link));
        final Peer first = joined(MEMBER_2);
        final Peer second = authenticated(MEMBER_2);
        final Peer holder = authenticated(MEMBER_1);
        final String join = "{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}";
        holder.tell(join);
        assertTrue(inside.await(WAIT_SECONDS, TimeUnit.SECONDS));

        // The lock of the presence is held: the Member comes with a second connection, its first one goes, and the other stone asks.
        second.tell(join);
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(300));
        final Thread closing = Thread.startVirtualThread(() -> hub.closed(first.id()));
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
        final Thread asking = Thread.startVirtualThread(() -> asked.get().accept(new Peers.Message("other", Peers.HELLO, "")));
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
        release.countDown();
        closing.join();
        asking.join();
        second.next("JOINED");
        holder.next("JOINED");
        assertEquals(Set.of(MEMBER_1_ID, MEMBER_2_ID), heard);
    }

    /** Who is present on a stone, for another one which hears what it says. */
    private static void hear(final Set<String> members, final String type, final String body) {
        final JsonObject said = JsonFactories.readObject(body.isEmpty() ? "{}" : body);
        if (SocketHub.PRESENCE_ALL.equals(type)) {
            members.clear();
            said.getJsonArray("all").getValuesAs(JsonObject.class).forEach(seat -> members.add(seat.getString("m")));
        } else if (SocketHub.PRESENCE.equals(type) && said.getBoolean("p")) {
            members.add(said.getString("m"));
        } else if (SocketHub.PRESENCE.equals(type)) {
            members.remove(said.getString("m"));
        }
    }

    @Test
    void testAWriterHearsOfItsChangesBeforeItsAnswersAlsoIfTheAccessIsToBeChecked() {
        final ManualWork work = manualWork();
        final Peer writer = joinedBy(work, MEMBER_2);
        listening.set(hub);

        // Two frames wait to be handled as the access to the Circle changes, so what they announce is held for a check behind them.
        writer.tell(frame("ADD", "\"ref\":\"a\",\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("first") + "\""));
        writer.tell(frame("ADD", "\"ref\":\"b\",\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("second") + "\""));
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        work.drain();

        final String first = writer.next(null).getJsonObject("entry").getString("entryId");
        final JsonObject firstDone = writer.next(null);
        assertEquals("a", firstDone.getString("ref"));
        assertEquals(first, firstDone.getJsonArray("entries").getJsonObject(0).getString("entryId"));
        assertEquals("ADDED", writer.next(null).getString("type"));
        assertEquals("b", writer.next(null).getString("ref"));

        // A removal with what is about it: each is told, then it is done.
        writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":\"reply\",\"about\":\"" + first + "\",\"content\":\"" + b64("reply") + "\""));
        work.drain();
        assertEquals(List.of("ADDED", "DONE"), List.of(writer.next(null).getString("type"), writer.next(null).getString("type")));
        writer.tell(frame("REMOVE", "\"feature\":\"board\",\"entryId\":\"" + first + "\""));
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        work.drain();
        assertEquals(List.of("REMOVED", "REMOVED", "DONE"),
                List.of(writer.next(null).getString("type"), writer.next(null).getString("type"), writer.next(null).getString("type")));
    }

    @Test
    void testTheAnswerToAWriteWaitsForOneCheckWhichFailsNotForOneOfEachAnnouncement() {
        final AtomicInteger checks = new AtomicInteger();
        final AtomicReference<Set<String>> readable = new AtomicReference<>();
        final ManualWork work = checking(() -> {
            checks.incrementAndGet();
            if (readable.get() == null) {
                throw new EDSException(ReturnCode.DATABASE_ERROR, "The database is busy.");
            }
        }, readable::get);
        final Peer writer = joinedBy(work, MEMBER_2);
        final String note = noteWithReplies(work, writer);

        // The removal of three is not told, as the access can't be checked, but it is answered.
        writer.tell(frame("REMOVE", "\"feature\":\"board\",\"entryId\":\"" + note + "\""));
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        work.next().run();
        assertEquals("DONE", writer.next(null).getString("type"));
        assertEquals(1, checks.get());
        work.drain();

        // The access has ended: one check says so for all three.
        final String other = noteWithReplies(work, writer);
        checks.set(0);
        readable.set(Set.of());
        writer.tell(frame("REMOVE", "\"feature\":\"board\",\"entryId\":\"" + other + "\""));
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        work.next().run();
        assertEquals("LEFT", writer.next(null).getString("type"));
        assertEquals("DONE", writer.next(null).getString("type"));
        assertEquals(1, checks.get());
    }

    @Test
    void testAnAnnouncementIsSentAlsoIfTheAccessChangesDuringItsCheck() throws InterruptedException {
        final AtomicInteger changes = new AtomicInteger();
        final ManualWork work = checking(() -> {
            if (changes.getAndDecrement() > 0) {
                hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
            }
        }, () -> Set.of(CIRCLE_1_ID));
        final Peer reader = joinedBy(work, MEMBER_3);

        changes.set(2);
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "kept"));
        work.next().run();
        work.next().run();
        assertEquals("kept", reader.expect("FILES").getString("dataId"));
        work.drain();

        // If it changes during each check, that ends: the announcement is dropped, and the connection stays.
        changes.set(100);
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "dropped"));
        work.next().run();
        work.next().run();
        // One was the check which the change asked for itself.
        assertEquals(94, changes.get());
        assertNull(reader.frames.poll(300, TimeUnit.MILLISECONDS));
        assertEquals(1, hub.connections());
    }

    /** The hub is replaced by one whose frames are handled when the test says so, and whose checks of the access do and find what it says. */
    private ManualWork checking(final Runnable check, final Supplier<Set<String>> readable) {
        final ManualWork work = new ManualWork();
        replace(new SocketHub(new FeatureBean(shared, settings, event -> listening.get().featureChanged(event)) {
            @Override
            public Set<String> readableCircles(final byte[] token) {
                check.run();
                return readable.get();
            }
        }, new Given<>(work), new Peers()));

        return work;
    }

    /** A note with two replies, by a connection which hears of them itself; its ID. */
    private String noteWithReplies(final ManualWork work, final Peer writer) {
        // Joined anew, so the access is as it was checked last.
        writer.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        work.drain();
        writer.expect("JOINED");
        String note = null;
        for (int i = 0; i < 3; i++) {
            final String kind = (note == null) ? "\"note\"" : ("\"reply\",\"about\":\"" + note + '"');
            writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":" + kind + ",\"content\":\"" + b64("text") + "\""));
            work.drain();
            final String added = writer.next(null).getJsonObject("entry").getString("entryId");
            assertEquals("DONE", writer.next(null).getString("type"));
            note = (note == null) ? added : note;
        }

        return note;
    }

    @Test
    void testAChangeOfOneCircleChecksOnlyItsConnections() throws InterruptedException {
        final AtomicReference<byte[]> outside = new AtomicReference<>();
        final CountDownLatch insideChecked = new CountDownLatch(1);
        final CountDownLatch outsideChecked = new CountDownLatch(1);
        final FeatureBean counting = new FeatureBean(shared, settings, event -> listening.get().featureChanged(event)) {
            @Override
            public Set<String> readableCircles(final byte[] token) {
                (Arrays.equals(token, outside.get()) ? outsideChecked : insideChecked).countDown();
                return super.readableCircles(token);
            }
        };
        replace(new SocketHub(counting, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        joined(MEMBER_2);
        outside.set(authenticated(MEMBER_3).token);

        // The connection in the Circle is checked, the other one isn't.
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        assertTrue(insideChecked.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertFalse(outsideChecked.await(1, TimeUnit.SECONDS));

        // A change which may touch everyone checks it too.
        hub.accessChanged(AccessChange.EVERYONE);
        assertTrue(outsideChecked.await(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    void testAChangeOfOneMemberHoldsOnlyItsConnections() throws InterruptedException {
        // A login or logout of one Member is no change of everyone.
        final ManualWork work = manualWork();
        final Peer other = joinedBy(work, MEMBER_2);
        final Peer own = joinedBy(work, MEMBER_3);

        // member3 changes, and keeps its access: what is told now reaches
        // the other Member at once, with no check waiting for the work, and
        // member3 only behind its check.
        hub.accessChanged(AccessChange.ofMember(MEMBER_3_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "told"));
        assertEquals("told", other.expect("FILES").getString("dataId"));
        assertNull(own.frames.poll(300, TimeUnit.MILLISECONDS));

        work.drain();
        assertEquals("told", own.expect("FILES").getString("dataId"));
        // Checked, it is told at once again.
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "next"));
        assertEquals("next", own.expect("FILES").getString("dataId"));
        assertEquals("next", other.expect("FILES").getString("dataId"));
    }

    @Test
    void testAChangeOfOneMemberChecksOnlyItsConnections() throws InterruptedException {
        final AtomicReference<byte[]> outside = new AtomicReference<>();
        final CountDownLatch ownChecked = new CountDownLatch(2);
        final CountDownLatch outsideChecked = new CountDownLatch(1);
        final FeatureBean counting = new FeatureBean(shared, settings, event -> listening.get().featureChanged(event)) {
            @Override
            public Set<String> readableCircles(final byte[] token) {
                (Arrays.equals(token, outside.get()) ? outsideChecked : ownChecked).countDown();
                return super.readableCircles(token);
            }
        };
        replace(new SocketHub(counting, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        // Two connections of member3, one which joined the Circle and one
        // which joined nothing, and one of member2 in the Circle.
        joined(MEMBER_3);
        authenticated(MEMBER_3);
        outside.set(joined(MEMBER_2).token);

        // Both connections of the Member are checked, the other Member's isn't.
        hub.accessChanged(AccessChange.ofMember(MEMBER_3_ID));
        assertTrue(ownChecked.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertFalse(outsideChecked.await(1, TimeUnit.SECONDS));

        // A change of no Member named is one of everyone.
        hub.accessChanged(AccessChange.ofMember(null));
        assertTrue(outsideChecked.await(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    void testNothingIsSentToAMemberWhoseSessionEndedBeforeItIsChecked() throws InterruptedException {
        final ManualWork work = manualWork();
        final Peer other = joinedBy(work, MEMBER_2);
        final Peer gone = joinedBy(work, MEMBER_3);

        // The Session of member3 ends, and the hub is told; the check of
        // its connection waits for the work.
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, gone.token.clone());
        logout.setAction(Action.LOGOUT);
        assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
        shared.flush();
        hub.accessChanged(AccessChange.ofMember(MEMBER_3_ID));

        // What is told now isn't sent to it before it was checked.
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "not for member3"));
        assertEquals("not for member3", other.expect("FILES").getString("dataId"));
        assertNull(gone.frames.poll(300, TimeUnit.MILLISECONDS));

        // Checked, it is closed, and never gets it.
        work.drain();
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), gone.expect("ERROR").getInt("returnCode"));
        assertTrue(gone.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertNull(gone.frames.poll(300, TimeUnit.MILLISECONDS));
    }

    @Test
    void testASessionWhichEndsDuringItsAuthClosesTheConnection() throws InterruptedException {
        // The Session ends right after the AUTH read it, before the
        // connection is known as the Member's: the change finds no
        // connection, so the connection checks itself.
        final AtomicReference<byte[]> ending = new AtomicReference<>();
        replace(new SocketHub(new FeatureBean(shared, settings, event -> listening.get().featureChanged(event)) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                final byte[] session = token.clone();
                final FeatureManager.Identity identity = super.identify(token);
                if (Arrays.equals(session, ending.get())) {
                    final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, session);
                    logout.setAction(Action.LOGOUT);
                    assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
                    shared.flush();
                    listening.get().accessChanged(AccessChange.ofMember(MEMBER_3_ID));
                }
                return identity;
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        // Without a change meanwhile, an AUTH brings no check with it.
        authenticated(MEMBER_2);

        final Peer peer = open();
        peer.token = session(MEMBER_3);
        ending.set(peer.token);
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(peer.token) + "\"}");
        peer.expect("READY");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), peer.expect("ERROR").getInt("returnCode"));
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    void testTheFramesAfterAFailedAuthAreNotHandled() {
        final ManualWork work = new ManualWork();
        final AtomicInteger identified = new AtomicInteger();
        replace(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                identified.incrementAndGet();
                return super.identify(token);
            }
        }, new Given<>(work), new Peers()));
        final Peer peer = open();
        // A bad AUTH, and a good one right behind it, before either is handled.
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(new byte[32]) + "\"}");
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(session(MEMBER_3)) + "\"}");
        work.drain();

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), peer.expect("ERROR").getInt("returnCode"));
        // The second AUTH, which came before the first was handled, isn't.
        assertEquals(1, identified.get());
        assertEquals(0, hub.connections());
    }

    @Test
    void testJoiningUnknownCirclesKeepsNoVersions() {
        final Peer peer = authenticated(MEMBER_3);
        for (int i = 0; i < 3; i++) {
            peer.tell(frame("JOIN", "\"ref\":\"x\"").replace(CIRCLE_1_ID, java.util.UUID.randomUUID().toString()));
            peer.expect("ERROR");
        }
        assertEquals(0, hub.versionsKept());

        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        assertEquals(1, hub.versionsKept());
    }

    @Test
    void testNothingIsSentWhenTheCheckFails() throws InterruptedException {
        final ManualWork work = new ManualWork();
        final AtomicBoolean failing = new AtomicBoolean(false);
        final FeatureBean flaky = new FeatureBean(shared, settings, event -> listening.get().featureChanged(event)) {
            @Override
            public Set<String> readableCircles(final byte[] token) {
                if (failing.get()) {
                    throw new EDSException(ReturnCode.DATABASE_ERROR, "The database can't be read.");
                }
                return super.readableCircles(token);
            }
        };
        replace(new SocketHub(flaky, new Given<>(work), new Peers()));
        final Peer reader = joinedBy(work, MEMBER_3);

        failing.set(true);
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "unchecked"));
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            work.drain();
            // The failed check is the stone's, so it is a WARN.
            assertFalse(log.warnings().isEmpty());
        }
        assertNull(reader.frames.poll(300, TimeUnit.MILLISECONDS));

        // Once the database can be read, the next one is sent.
        failing.set(false);
        hub.dataChanged(new DataChange(CIRCLE_1_ID, "checked"));
        work.drain();
        assertEquals("checked", reader.expect("FILES").getString("dataId"));
    }

    @Test
    void testASignalOverTheBudgetDoesNotUseUpTheInterval() {
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "paced", PACED).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "paced", FeatureState.ON).isOk());
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final String large = "x".repeat(Constants.MAX_SIGNAL_LENGTH);
        final int fit = (int) (SocketHub.SIGNAL_BURST / Constants.MAX_SIGNAL_LENGTH);

        // One a tenth of a second, the interval of "paced": the budget runs out.
        for (int i = 0; i <= fit; i++) {
            if (i > 0) {
                clock.advance(Duration.ofMillis(100));
            }
            writer.tell(frame("SIGNAL", "\"feature\":\"paced\",\"signal\":\"" + large + "\""));
            writer.tell(frame("COUNT", "\"feature\":\"paced\""));
            writer.expect("COUNTED");
        }
        for (int i = 0; i < fit; i++) {
            assertEquals(large, reader.expect("SIGNAL").getString("signal"));
        }
        // The last one went over the budget and was dropped; a small one at
        // the same moment is a tenth of a second after the last one which
        // went, so the interval has passed.
        writer.tell(frame("SIGNAL", "\"feature\":\"paced\",\"signal\":\"small\""));
        assertEquals("small", reader.expect("SIGNAL").getString("signal"));
    }

    @Test
    void testSignalsHaveABudget() {
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final String large = "x".repeat(Constants.MAX_SIGNAL_LENGTH);
        final int fit = (int) (SocketHub.SIGNAL_BURST / Constants.MAX_SIGNAL_LENGTH);

        // The feature "fast" has no interval, so only the budget holds them.
        for (int i = 0; i <= fit; i++) {
            writer.tell(frame("SIGNAL", "\"feature\":\"fast\",\"signal\":\"" + large + "\""));
        }
        writer.tell(frame("SIGNAL", "\"feature\":\"fast\",\"signal\":\"marker\""));
        // The frames of a connection are handled in order: once the count is
        // answered, the signals before it went or were dropped.
        writer.tell(frame("COUNT", "\"feature\":\"fast\""));
        writer.expect("COUNTED");
        for (int i = 0; i < fit; i++) {
            assertEquals(large, reader.expect("SIGNAL").getString("signal"));
        }
        // The one over the budget was dropped, and so was the small one after
        // it; a small one fits what came back after a second.
        clock.advance(Duration.ofSeconds(1));
        writer.tell(frame("SIGNAL", "\"feature\":\"fast\",\"signal\":\"after a second\""));
        assertEquals("after a second", reader.expect("SIGNAL").getString("signal"));
    }

    @Test
    void testSignalFramesHaveARateAndTheDatabaseIsAskedForThoseWhichPass() throws InterruptedException {
        final AtomicInteger checked = new AtomicInteger();
        replace(new SocketHub(new FeatureBean(shared, settings, event -> listening.get().featureChanged(event)) {
            @Override
            public long signal(final byte[] token, final String circleId, final String feature) {
                checked.incrementAndGet();
                return super.signal(token, circleId, feature);
            }
        }, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000));
        final Peer writer = joined(MEMBER_2);
        final Peer reader = joined(MEMBER_3);
        final int burst = (int) SocketHub.SIGNAL_FRAME_BURST;

        // Empty signals cost no characters of the budget; the frames over the burst are dropped before the access is looked up.
        for (int i = 0; i < burst + 1; i++) {
            writer.tell(frame("SIGNAL", "\"feature\":\"fast\""));
        }
        writer.tell(frame("COUNT", "\"feature\":\"fast\""));
        writer.expect("COUNTED");
        assertEquals(burst, checked.get());
        for (int i = 0; i < burst; i++) {
            reader.expect("SIGNAL");
        }

        // Half a second gives back a part of the burst.
        clock.advance(Duration.ofMillis(500));
        final int back = (int) (SocketHub.SIGNAL_FRAME_RATE / 2);
        for (int i = 0; i < back + 10; i++) {
            writer.tell(frame("SIGNAL", "\"feature\":\"fast\""));
        }
        writer.tell(frame("COUNT", "\"feature\":\"fast\""));
        writer.expect("COUNTED");
        assertEquals(burst + back, checked.get());
        for (int i = 0; i < back; i++) {
            reader.expect("SIGNAL");
        }
        assertNull(reader.frames.poll(300, TimeUnit.MILLISECONDS));
    }

    @Test
    void testChangesOfEntriesHaveABudget() {
        final Peer writer = joined(MEMBER_2);
        for (int i = 0; i < SocketHub.ENTRY_BURST; i++) {
            writer.tell(frame("ADD", "\"feature\":\"fast\",\"kind\":\"note\",\"content\":\"" + b64("n" + i) + "\""));
            writer.answer("ADDED");
        }

        writer.tell(frame("ADD", "\"ref\":\"over\",\"feature\":\"fast\",\"kind\":\"note\",\"content\":\"" + b64("over") + "\""));
        final JsonObject busy = writer.expect("ERROR");
        assertEquals("over", busy.getString("ref"));
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getInt("returnCode"));

        // The budget comes back over time.
        clock.advance(Duration.ofSeconds(1));
        writer.tell(frame("ADD", "\"feature\":\"fast\",\"kind\":\"note\",\"content\":\"" + b64("later") + "\""));
        writer.answer("ADDED");
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /** member5 isn't in circle1 in the test data; here it is added, to read. */
    private String member5InCircle() {
        final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        add.setAction(Action.ADD);
        add.setCircleId(CIRCLE_1_ID);
        add.setMemberId(MEMBER_5_ID);
        add.setTrustLevel(net.haugr.eds.api.common.TrustLevel.READ);
        assertTrue(prepareManagementBean(shared, settings).processTrustee(add).isOk());
        return MEMBER_5;
    }

    /** The hub is replaced by another one, which the features tell too. */
    private void replace(final SocketHub other) {
        hub.shutdown();
        stoppedHubs.add(hub);
        hub = other;
        listening.set(other);
    }

    /** The hub is replaced by one whose frames are handled when the test says so. */
    private ManualWork manualWork() {
        final ManualWork work = new ManualWork();
        replace(new SocketHub(features, new Given<>(work), new Peers()));
        return work;
    }

    /** The hub is replaced by one with a deadline of one second for the AUTH, whose frames are handled when the test says so. */
    private ManualWork slowAuthHub() {
        final ManualWork work = new ManualWork();
        replace(new SocketHub(features, 200, clock, 1000, work, new Peers(), UnsentBudget.forHeap(Runtime.getRuntime().maxMemory())));
        return work;
    }

    private static String authFrame(final Peer peer) {
        return "{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(peer.token) + "\"}";
    }

    private Peer open() {
        final Peer peer = new Peer(true);
        hub.open(peer);
        return peer;
    }

    /** A connection whose deadline of the AUTH comes when the test lets it, however long the login before the AUTH takes. */
    private Peer openHeld() {
        final Peer peer = new Peer(true);
        peer.deadline = new CountDownLatch(1);
        hub.open(peer);
        return peer;
    }

    private Peer openFrom(final String source) {
        final Peer peer = new Peer(true);
        peer.source = source;
        hub.open(peer);
        return peer;
    }

    private Peer authenticated(final String account) {
        final Peer peer = open();
        peer.token = session(account);
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(peer.token) + "\"}");
        peer.expect("READY");
        return peer;
    }

    /** A connection which joined circle1, with its frames handled by the given work. */
    private Peer joinedBy(final ManualWork work, final String account) {
        final Peer peer = open();
        peer.token = session(account);
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(peer.token) + "\"}");
        work.drain();
        peer.expect("READY");
        peer.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        work.drain();
        peer.expect("JOINED");
        return peer;
    }

    private Peer joined(final String account) {
        final Peer peer = authenticated(account);
        peer.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        peer.expect("JOINED");
        return peer;
    }

    /** The writer adds a note, of which the others are told; its id. */
    private static String added(final Peer writer, final Peer... others) {
        writer.tell(frame("ADD", "\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("hello") + "\""));
        final String entryId = writer.answer("ADDED").getJsonArray("entries").getJsonObject(0).getString("entryId");
        for (final Peer peer : others) {
            peer.expect("ADDED");
        }
        return entryId;
    }

    /** The Members a JOINED frame names as present. */
    private static List<String> present(final JsonObject joined) {
        return joined.getJsonArray("present").getValuesAs(JsonString.class).stream().map(JsonString::getString).toList();
    }

    private static List<String> sorted(final String... memberIds) {
        return Arrays.stream(memberIds).sorted().toList();
    }

    private static String frame(final String type, final String fields) {
        return "{\"type\":\"" + type + "\",\"circleId\":\"" + CIRCLE_1_ID + "\"," + fields + "}";
    }

    private static String b64(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean(shared, settings).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    /** A connection in memory, which keeps what it is sent. */
    private final class Peer implements SocketConnection {

        private final String id = "peer-" + ids.incrementAndGet();
        private final boolean reads;
        private final boolean fails;
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final StringBuilder parts = new StringBuilder();
        private final CountDownLatch sending = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);
        private final AtomicInteger code = new AtomicInteger();
        private final AtomicInteger closes = new AtomicInteger();
        /** The calls of close and abort, in order. */
        private final List<String> events = new CopyOnWriteArrayList<>();
        private final CountDownLatch aborted = new CountDownLatch(1);
        private final CountDownLatch sendEnded = new CountDownLatch(1);
        private final AtomicInteger aborts = new AtomicInteger();
        private final AtomicBoolean abortOnVirtualThread = new AtomicBoolean(false);
        private volatile long abortedAt = 0;
        /** A peer which doesn't read and which only a forced close frees: the send waits for abort(), not close(). */
        private volatile boolean stubborn = false;
        /** abort() throws, as a library may. */
        private volatile boolean abortFails = false;
        /** close() throws, as a library may. */
        private volatile boolean closeFails = false;
        /** Runs once, at the next ask of the ID, as another connection may open between two steps of an open. */
        private volatile Runnable onId = null;
        /** The timer of the hub, which begins the deadline of the AUTH with the ID, waits for it there. */
        private volatile CountDownLatch deadline = new CountDownLatch(0);
        private byte[] token = null;
        private String source = null;

        private Peer(final boolean reads) {
            this(reads, false);
        }

        /** A peer which fails to send keeps what it was to be sent all the same. */
        private Peer(final boolean reads, final boolean fails) {
            this.reads = reads;
            this.fails = fails;
        }

        /** Sends a frame to the hub, as a client would. */
        private void tell(final String text) {
            hub.receive(id, text);
        }

        /**
         * The answer to a request which changed something. The change is
         * announced when it is committed, which is before the answer is
         * sent, so the one who asked hears the announcement first.
         */
        private JsonObject answer(final String announcement) {
            expect(announcement);
            return expect("DONE");
        }

        /**
         * The next frame, which must be of the given type. Who came and
         * went is passed over, as most tests aren't about it; those which
         * are use {@link #next(String)}.
         */
        private JsonObject expect(final String type) {
            for (;;) {
                final JsonObject frame = next(null);
                final String found = frame.getString("type");
                if (type.equals(found) || !("PRESENT".equals(found) || "ABSENT".equals(found))) {
                    assertEquals(type, found, frame.toString());
                    return frame;
                }
            }
        }

        /** The very next frame, which must be of the given type, if one is given. */
        private JsonObject next(final String type) {
            final String text;
            try {
                text = frames.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            assertNotNull(text, "No frame came, a " + type + " was expected.");
            try (JsonReader reader = Json.createReader(new StringReader(text))) {
                final JsonObject frame = reader.readObject();
                if (type != null) {
                    assertEquals(type, frame.getString("type"), text);
                }
                return frame;
            }
        }

        @Override
        public String id() {
            final Runnable action = onId;
            if (action != null) {
                onId = null;
                action.run();
            }
            if ("eds-socket-timer".equals(Thread.currentThread().getName())) {
                try {
                    deadline.await();
                } catch (InterruptedException _) {
                    // The hub is stopped.
                    Thread.currentThread().interrupt();
                }
            }
            return id;
        }

        @Override
        public String source() {
            return source;
        }

        @Override
        public void send(final String part, final boolean last) throws IOException {
            // Only the sender of the connection comes here.
            parts.append(part);
            if (last) {
                send(parts.toString());
                parts.setLength(0);
            }
        }

        @Override
        public void send(final String text) throws IOException {
            frames.add(text);
            sending.countDown();
            try {
                if (fails) {
                    throw new IOException("The peer is gone.");
                }
                if (!reads) {
                    // A peer which doesn't read: the send blocks until the
                    // connection is closed, or, if it is stubborn, aborted.
                    if (stubborn) {
                        // Not freed by an interrupt, as dispose() gives one: only abort() frees it (or, for the test
                        // which must fail on the base, the time, long enough for the test's wait to end first).
                        awaitUninterruptibly(aborted, 10_000);
                        throw new IOException("The connection was aborted.");
                    }
                    try {
                        closed.await();
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                }
            } finally {
                sendEnded.countDown();
            }
        }

        /** Waits for the latch, however often the thread is interrupted, for at most the time. */
        private static void awaitUninterruptibly(final CountDownLatch latch, final long millis) {
            final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            boolean interrupted = false;
            try {
                for (long left = until - System.nanoTime(); left > 0; left = until - System.nanoTime()) {
                    try {
                        if (latch.await(left, TimeUnit.NANOSECONDS)) {
                            return;
                        }
                    } catch (InterruptedException _) {
                        interrupted = true;
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        public void close(final int closeCode, final String reason) {
            events.add("close");
            code.set(closeCode);
            closes.incrementAndGet();
            closed.countDown();
            if (closeFails) {
                throw new IllegalStateException("The library failed to close.");
            }
        }

        @Override
        public void abort() {
            events.add("abort");
            abortedAt = System.nanoTime();
            abortOnVirtualThread.set(Thread.currentThread().isVirtual());
            aborts.incrementAndGet();
            aborted.countDown();
            if (abortFails) {
                throw new IllegalStateException("The library failed to abort.");
            }
        }
    }

    /** A clock which the test moves forward. */
    private static final class MovingClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());

        private void advance(final Duration duration) {
            now.updateAndGet(instant -> instant.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    /** An Executor whose tasks run when the test runs them, on its thread. */
    private static final class ManualWork implements Executor {

        private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        private volatile boolean refusing = false;

        @Override
        public void execute(final Runnable task) {
            if (refusing) {
                throw new RejectedExecutionException("The pool is gone.");
            }
            tasks.add(task);
        }

        /** The next task, which may be given by another thread. */
        private Runnable next() {
            final Runnable task;
            try {
                task = tasks.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            assertNotNull(task, "No task came.");
            return task;
        }

        /** Runs the tasks until none waits, also those which they give. */
        private void drain() {
            for (Runnable task = tasks.poll(); task != null; task = tasks.poll()) {
                task.run();
            }
        }
    }

    @Test
    void testTheStatusCountsTheMembersLeaveAndNotTheStonesAccessCheck() {
        final ManualWork work = manualWork();
        final Peer reader = joinedBy(work, MEMBER_3);
        final StatusCollector counts = StatusCollector.getInstance();
        counts.sampleLoad(System.nanoTime());
        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
        work.drain();
        final double idle = counts.sampleLoad(System.nanoTime()).getValues().get("accounts");
        reader.tell("{\"type\":\"LEAVE\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        work.drain();
        reader.expect("LEFT");
        final double active = counts.sampleLoad(System.nanoTime()).getValues().get("accounts");
        assertEquals(List.of(0.0, 1.0), List.of(idle, active));

        reader.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
        work.drain();
        reader.expect("JOINED");
        assertEquals(1.0, counts.sampleLoad(System.nanoTime()).getValues().get("accounts"));
    }
}
