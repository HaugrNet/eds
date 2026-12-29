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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.persistence.EntityManager;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.SerializedEntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>Several stones on one database (RUNTIME.md, "Several stones on one
 * database"): two or three hubs, each with its own connections and its own
 * {@link Peers}, on a loopback for the channel of PostgreSQL, and the real
 * features on the test database. What happens through one stone reaches the
 * connections of the others: the changes of entries, signals (to all or to one
 * Member), files, rotations, the end of an access, and who is present in a
 * Circle.</p>
 *
 * <p>In the test data, member1 administers circle1, member2 may write in
 * it, member3 may read, and member4 isn't in it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SocketHubPeersTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 20;
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "signals": 0, "kinds": {
              "note": {"add": "WRITE", "change": ["author"], "remove": ["author"], "size": 100}
            }}""";

    private final AtomicInteger ids = new AtomicInteger();
    private final List<Peers> loopback = new CopyOnWriteArrayList<>();
    private final List<SocketHub> hubs = new CopyOnWriteArrayList<>();
    private final List<Peers> connected = new CopyOnWriteArrayList<>();
    private final AtomicReference<SocketHub> first = new AtomicReference<>();
    private EntityManager shared = null;
    private FeatureBean features = null;
    private Peers peersA = null;
    private Peers peersB = null;
    private SocketHub hubA = null;
    private SocketHub hubB = null;

    @BeforeEach
    void start() {
        shared = SerializedEntityManager.of(entityManager);
        features = new FeatureBean(shared, settings, event -> first.get().featureChanged(event));
        peersA = new Peers();
        peersB = new Peers();
        hubA = hub(peersA);
        hubB = hub(peersB);
        first.set(hubA);
        connect(peersA);
        connect(peersB);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
    }

    @AfterEach
    void stop() throws InterruptedException {
        connected.forEach(Peers::disconnect);
        // The hubs read through the test's Entity Manager, whose transaction
        // the end of the test rolls back: their work ends first.
        for (final SocketHub hub : hubs) {
            assertTrue(hub.shutdownAndWait(TimeUnit.SECONDS.toMillis(WAIT_SECONDS)), "The work of the hub has ended");
        }
    }

    private SocketHub hub(final Peers peers) {
        final SocketHub hub = new SocketHub(new FeatureBean(shared, settings, event -> { }), 200, peers);
        hubs.add(hub);
        return hub;
    }

    /** The channel as a loopback: what one stone sends, all of them hear. */
    private void connect(final Peers peers) {
        loopback.add(peers);
        connected.add(peers);
        final Consumer<List<String>> transport = texts -> {
            for (final Peers member : loopback) {
                texts.forEach(member::received);
            }
        };
        peers.connect(transport);
    }

    // =========================================================================
    // What is told
    // =========================================================================

    @Test
    void testAnEntryAddedThroughOneStoneIsToldToTheClientsOfBothAndOnce() {
        final Client here = joined(hubA, MEMBER_3);
        final Client there = joined(hubB, MEMBER_3);

        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setContent(b64("over the channel"));
        assertTrue(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, body).isOk());

        for (final Client client : new Client[] { here, there }) {
            final JsonObject added = client.expect("ADDED");
            assertEquals(CIRCLE_1_ID, added.getString("circleId"));
            assertEquals(b64("over the channel"), added.getJsonObject("entry").getString("content"));
        }
        // Once each: what the other stone told isn't told back.
        assertNull(here.none());
        assertNull(there.none());
    }

    @Test
    void testASignalGoesToOneMemberOrToAllOnTheOtherStone() {
        final Client sender = joined(hubA, MEMBER_2);
        final Client reader = joined(hubB, MEMBER_3);
        final Client admin = joined(hubB, MEMBER_1);

        sender.tell(frame("SIGNAL", "\"feature\":\"" + BOARD + "\",\"signal\":\"to all\""));
        assertEquals("to all", reader.expect("SIGNAL").getString("signal"));
        assertEquals("to all", admin.expect("SIGNAL").getString("signal"));

        sender.tell(frame("SIGNAL", "\"feature\":\"" + BOARD + "\",\"signal\":\"to one\",\"to\":\"" + MEMBER_3_ID + "\""));
        assertEquals("to one", reader.expect("SIGNAL").getString("signal"));
        assertNull(admin.none());
        // The sender isn't told its own signal.
        assertNull(sender.none());
    }

    @Test
    void testFilesAndRotationsAreToldToTheOtherStoneToo() {
        final Client reader = joined(hubB, MEMBER_3);

        hubA.dataChanged(new DataChange(CIRCLE_1_ID, MEMBER_1_ID));
        assertEquals(CIRCLE_1_ID, reader.expect("FILES").getString("circleId"));
        hubA.rotationChanged(new RotationChange(CIRCLE_1_ID, false));
        assertEquals(CIRCLE_1_ID, reader.expect("ROTATING").getString("circleId"));
        hubA.rotationChanged(new RotationChange(CIRCLE_1_ID, true));
        assertEquals(CIRCLE_1_ID, reader.expect("ROTATED").getString("circleId"));
    }

    @Test
    void testTheEndOfASessionOnOneStoneEndsTheConnectionOnTheOther() throws InterruptedException {
        final Client reader = joined(hubB, MEMBER_3);
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, reader.token);
        logout.setAction(Action.LOGOUT);
        assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
        shared.flush();

        // Only the hub of the other stone is told, as the request was made there.
        hubA.accessChanged(AccessChange.ofMember(MEMBER_3_ID));

        assertTrue(reader.closed.await(WAIT_SECONDS, TimeUnit.SECONDS), "the connection of the other stone is closed");
    }

    // =========================================================================
    // Who is present
    // =========================================================================

    @Test
    void testWhoComesAndGoesOnOneStoneIsToldToTheOtherAndIsAmongTheJoined() {
        final Client there = joined(hubB, MEMBER_3);

        final Client here = authenticated(hubA, MEMBER_2);
        here.tell(frame("JOIN", ""));
        final JsonObject joined = here.expect("JOINED");
        assertEquals(sorted(MEMBER_2_ID, MEMBER_3_ID), present(joined));
        assertEquals(MEMBER_2_ID, there.expect("PRESENT").getString("memberId"));

        here.tell(frame("LEAVE", ""));
        here.expect("LEFT");
        assertEquals(MEMBER_2_ID, there.expect("ABSENT").getString("memberId"));
    }

    /** Who joined another Circle is present there only, by a connection of the same stone as by one of the other. */
    @Test
    void testWhoIsInAnotherCircleIsNotPresentInThisOne() {
        final String joinOther = "{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_2_ID + "\"}";
        final Client here = authenticated(hubA, MEMBER_1);
        here.tell(joinOther);
        here.expect("JOINED");
        final Client there = authenticated(hubB, MEMBER_2);
        there.tell(joinOther);
        assertEquals(sorted(MEMBER_1_ID, MEMBER_2_ID), present(there.expect("JOINED")));
        assertEquals(MEMBER_2_ID, here.expect("PRESENT").getString("memberId"));

        final Client reader = authenticated(hubA, MEMBER_3);
        reader.tell(frame("JOIN", ""));
        assertEquals(List.of(MEMBER_3_ID), present(reader.expect("JOINED")));
        assertNull(here.none());

        // Nor does a change of the access to the one Circle touch those who joined the other.
        hubA.accessChanged(AccessChange.of(CIRCLE_2_ID));
        hubA.dataChanged(new DataChange(CIRCLE_1_ID, "told"));
        assertEquals("told", reader.expect("FILES").getString("dataId"));
    }

    @Test
    void testAMemberOnBothStonesIsAbsentOnlyWhenTheLastConnectionGoes() {
        final Client watcher = joined(hubA, MEMBER_1);
        final Client onB = joined(hubB, MEMBER_3);
        assertEquals(MEMBER_3_ID, watcher.expect("PRESENT").getString("memberId"));
        final Client onA = joined(hubA, MEMBER_3);
        // Member3 is present already: nothing is told when they come to the second stone.
        assertNull(watcher.none());

        onB.tell(frame("LEAVE", ""));
        onB.expect("LEFT");
        // They are present by the connection of the other stone.
        assertNull(watcher.none());

        onA.tell(frame("LEAVE", ""));
        onA.expect("LEFT");
        assertEquals(MEMBER_3_ID, watcher.expect("ABSENT").getString("memberId"));
    }

    @Test
    void testAStoneWhichStartsLaterIsToldWhoIsPresent() {
        joined(hubB, MEMBER_3);
        joined(hubA, MEMBER_2);

        final Peers peersC = new Peers();
        final SocketHub hubC = hub(peersC);
        connect(peersC);

        // The hello of the new stone is answered by the others with who is present on them.
        final Client late = authenticated(hubC, MEMBER_1);
        late.tell(frame("JOIN", ""));
        assertEquals(sorted(MEMBER_1_ID, MEMBER_2_ID, MEMBER_3_ID), present(late.expect("JOINED")));
    }

    @Test
    void testWhoIsPresentOnAStoneWhichIsGoneIsAbsent() {
        final Peers quick = new Peers(50, 400);
        final SocketHub hubQ = hub(quick);
        connect(quick);
        final Peers watching = new Peers(50, 400);
        final SocketHub hubW = hub(watching);
        connect(watching);
        joined(hubQ, MEMBER_3);
        final Client sees = authenticated(hubW, MEMBER_2);
        sees.tell(frame("JOIN", ""));
        // Member3 is present on the other stone.
        assertEquals(sorted(MEMBER_2_ID, MEMBER_3_ID), present(sees.expect("JOINED")));

        // The stone says nothing any more: after its time it is gone, and so is who was present by it.
        quick.disconnect();

        assertEquals(MEMBER_3_ID, sees.expect("ABSENT").getString("memberId"));
    }

    @Test
    void testAGapClosesTheConnectionsAndWhoIsPresentIsToldAgain() throws InterruptedException {
        final Client here = joined(hubA, MEMBER_2);
        joined(hubB, MEMBER_3);
        assertEquals(MEMBER_3_ID, here.expect("PRESENT").getString("memberId"));
        // The connection stops reading: what it is told next blocks the sender, which only abort() frees.
        here.stubborn = true;
        joined(hubB, MEMBER_1);
        assertTrue(here.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));

        // The channel of stone A was cut off and is good again.
        peersA.gap();

        // What it missed is unknown, so the connection is closed, to be opened again.
        assertTrue(here.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, here.code.get());
        assertEquals(0, hubA.connections());
        // And its transport is forced shut after the close timeout (200 ms here), as for any close.
        assertTrue(here.aborted.await(5, TimeUnit.SECONDS), "abort() was not called, events: " + here.events);
        assertTrue(here.sendEnded.await(5, TimeUnit.SECONDS), "The blocked send is still alive.");
        Settle.settle(500);
        assertEquals(1, here.aborts.get());
        assertEquals(List.of("close", "abort"), here.events);
        // The other stone's hello is answered, so a client which comes back sees who is present there.
        final Client again = authenticated(hubA, MEMBER_1);
        again.tell(frame("JOIN", ""));
        assertTrue(present(again.expect("JOINED")).contains(MEMBER_3_ID));
        assertNotEquals(0, hubB.connections());
    }

    @Test
    void testAGapOfAStoneWhichNeverHeardAnotherChecksTheAccessAndKeepsTheConnections() throws InterruptedException {
        final LoneStone lone = new LoneStone();
        final Client here = joined(lone.hub, MEMBER_3);
        assertTrue(lone.peers.alone());

        lone.peers.gap();

        assertTrue(lone.checks.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS), "the access is checked");
        addEntry("after the break");
        assertEquals(b64("after the break"), here.expect("ADDED").getJsonObject("entry").getString("content"));
        assertEquals(1, lone.hub.connections());
        assertEquals(1L, here.closed.getCount());
    }

    @Test
    void testAGapOfAStoneWhichNeverHeardAnotherClosesTheConnectionOfAnEndedSession() throws InterruptedException {
        final LoneStone lone = new LoneStone();
        final Client here = joined(lone.hub, MEMBER_3);
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, here.token);
        logout.setAction(Action.LOGOUT);
        assertTrue(prepareManagementBean(shared, settings).processMember(logout).isOk());
        shared.flush();

        // A stone which was started during the break ended the Session, and nobody told this one.
        lone.peers.gap();

        assertTrue(here.closed.await(WAIT_SECONDS, TimeUnit.SECONDS), "the connection is closed");
        assertEquals(SocketConnection.POLICY_VIOLATION, here.code.get());
    }

    @Test
    void testAGapOfAStoneWhichNeverHeardAnotherTellsARemovedTrusteeThatItLeft() {
        final LoneStone lone = new LoneStone();
        final Client here = joined(lone.hub, MEMBER_3);
        final ProcessTrusteeRequest remove = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        remove.setAction(Action.REMOVE);
        remove.setCircleId(CIRCLE_1_ID);
        remove.setMemberId(MEMBER_3_ID);
        assertTrue(prepareManagementBean(shared, settings).processTrustee(remove).isOk());
        shared.flush();

        lone.peers.gap();

        final JsonObject left = here.expect("LEFT");
        assertEquals(CIRCLE_1_ID, left.getString("circleId"));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), left.getInt("returnCode"));
        assertEquals(1, lone.hub.connections());
        assertEquals(1L, here.closed.getCount());
    }

    @Test
    void testNothingIsToldAfterAGapUntilTheAccessCouldBeChecked() throws InterruptedException {
        final LoneStone lone = new LoneStone();
        final Client here = joined(lone.hub, MEMBER_3);

        // The database can't be read.
        lone.failing.set(true);
        lone.peers.gap();
        assertTrue(lone.checks.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS), "the access is checked");
        addEntry("unchecked");
        assertTrue(lone.checks.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS), "it is checked again before the entry is told");
        lone.failing.set(false);
        addEntry("checked");

        // The first which is told is the one after a check which succeeded.
        assertEquals(b64("checked"), here.expect("ADDED").getJsonObject("entry").getString("content"));
        assertEquals(1, lone.hub.connections());
        assertEquals(1L, here.closed.getCount());
    }

    @Test
    void testAGapClosesTheConnectionsAlsoWhenTheOtherStoneWasForgotten() throws InterruptedException {
        final LoneStone lone = new LoneStone();
        final Client here = joined(lone.hub, MEMBER_3);
        final CountDownLatch gone = new CountDownLatch(1);
        lone.peers.onGone(_ -> gone.countDown());
        final Peers another = new Peers();
        connected.add(another);
        another.connect(texts -> texts.forEach(lone.peers::received));
        another.disconnect();
        assertTrue(gone.await(WAIT_SECONDS, TimeUnit.SECONDS), "the other stone is forgotten");
        assertTrue(lone.peers.stones().isEmpty());

        lone.peers.gap();

        assertTrue(here.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.TRY_AGAIN_LATER, here.code.get());
        assertEquals(0, lone.hub.connections());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** A stone which hears only itself; its checks of the access are counted, and fail if the test says so. */
    private final class LoneStone {

        private final Semaphore checks = new Semaphore(0);
        private final AtomicBoolean failing = new AtomicBoolean(false);
        private final Peers peers = new Peers(50, 400);
        private final SocketHub hub = new SocketHub(new FeatureBean(shared, settings, event -> { }) {
            @Override
            public Set<String> readableCircles(final byte[] token) {
                final boolean fails = failing.get();
                checks.release();
                if (fails) {
                    throw new EDSException(ReturnCode.DATABASE_ERROR, "The database can't be read.");
                }
                return super.readableCircles(token);
            }
        }, 200, peers);

        private LoneStone() {
            hubs.add(hub);
            connected.add(peers);
            first.set(hub);
            peers.connect(texts -> texts.forEach(peers::received));
        }
    }

    private void addEntry(final String content) {
        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setContent(b64(content));
        assertTrue(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, body).isOk());
    }

    private Client authenticated(final SocketHub hub, final String account) {
        final Client client = new Client(hub);
        hub.open(client);
        client.token = session(account);
        client.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(client.token) + "\"}");
        client.expect("READY");
        return client;
    }

    private Client joined(final SocketHub hub, final String account) {
        final Client client = authenticated(hub, account);
        client.tell(frame("JOIN", ""));
        client.expect("JOINED");
        return client;
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean(shared, settings).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private static String frame(final String type, final String fields) {
        return "{\"type\":\"" + type + "\",\"circleId\":\"" + CIRCLE_1_ID + "\"" + (fields.isEmpty() ? "" : ',' + fields) + "}";
    }

    private static String b64(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static List<String> present(final JsonObject joined) {
        return joined.getJsonArray("present").getValuesAs(JsonString.class).stream().map(JsonString::getString).toList();
    }

    private static List<String> sorted(final String... memberIds) {
        return java.util.Arrays.stream(memberIds).sorted().toList();
    }

    /** A connection in memory, which keeps what it is sent. */
    private final class Client implements SocketConnection {

        private final String id = "client-" + ids.incrementAndGet();
        private final SocketHub hub;
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final CountDownLatch closed = new CountDownLatch(1);
        private final AtomicInteger code = new AtomicInteger();
        private final CountDownLatch aborted = new CountDownLatch(1);
        private final CountDownLatch sending = new CountDownLatch(1);
        private final CountDownLatch sendEnded = new CountDownLatch(1);
        private final AtomicInteger aborts = new AtomicInteger();
        /** The calls of close and abort, in order. */
        private final List<String> events = new CopyOnWriteArrayList<>();
        /** The next send blocks until abort(), however often the thread is interrupted. */
        private volatile boolean stubborn = false;
        private byte[] token = null;

        private Client(final SocketHub hub) {
            this.hub = hub;
        }

        private void tell(final String text) {
            hub.receive(id, text);
        }

        /** The next frame of the type, passing over who came and went, unless that is what is asked for. */
        private JsonObject expect(final String type) {
            for (;;) {
                final JsonObject frame = next(WAIT_SECONDS * 1000);
                assertNotNull(frame, "No frame came, a " + type + " was expected.");
                final String found = frame.getString("type");
                if (type.equals(found)) {
                    return frame;
                }
                assertTrue("PRESENT".equals(found) || "ABSENT".equals(found), "A " + type + " was expected, not " + frame);
            }
        }

        /** The next frame of any type, which isn't about who came or went, if any comes soon; null if none. */
        private JsonObject none() {
            for (;;) {
                final JsonObject frame = next(300);
                if ((frame == null) || !List.of("PRESENT", "ABSENT").contains(frame.getString("type"))) {
                    return frame;
                }
            }
        }

        private JsonObject next(final long millis) {
            final String text;
            try {
                text = frames.poll(millis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            if (text == null) {
                return null;
            }
            try (JsonReader reader = Json.createReader(new StringReader(text))) {
                return reader.readObject();
            }
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public void send(final String part, final boolean last) {
            throw new UnsupportedOperationException("No answer of these tests is sent in parts.");
        }

        @Override
        public void send(final String text) {
            frames.add(text);
            if (stubborn) {
                sending.countDown();
                try {
                    final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    // Not freed by an interrupt: only abort() frees it, or, for the run which must fail, the time.
                    for (long left = until - System.nanoTime(); (left > 0) && (aborted.getCount() > 0); left = until - System.nanoTime()) {
                        try {
                            aborted.await(left, TimeUnit.NANOSECONDS);
                        } catch (InterruptedException _) {
                            // Waits on.
                        }
                    }
                } finally {
                    sendEnded.countDown();
                }
            }
        }

        @Override
        public void close(final int closeCode, final String reason) {
            events.add("close");
            code.set(closeCode);
            closed.countDown();
        }

        @Override
        public void abort() {
            events.add("abort");
            aborts.incrementAndGet();
            aborted.countDown();
        }
    }

    @Test
    void testWhatAnotherStoneSaysWhichIsNotInTheFormatIsIgnoredAndTheNextMessageIsHeard() {
        final Client watcher = joined(hubA, MEMBER_1);

        // Bodies which are not what the stones say to each other; no connection is told, none is closed.
        peersB.publish(SocketHub.PRESENCE, "not json");
        peersB.publish(SocketHub.PRESENCE, "{\"c\":\"" + CIRCLE_1_ID + "\"}");
        peersB.publish(SocketHub.PRESENCE_ALL, "not json");
        peersB.publish(SocketHub.PRESENCE_ALL, "[1, 2]");
        peersB.publish(SocketHub.ANNOUNCE, "no separator");
        peersB.publish(SocketHub.SIGNALLED, "one\ntwo");
        peersB.publish(SocketHub.ACCESS, "one");
        assertNull(watcher.none());

        // What is said after is heard.
        final Client there = joined(hubB, MEMBER_3);
        assertEquals(MEMBER_3_ID, watcher.expect("PRESENT").getString("memberId"));
        there.tell(frame("LEAVE", ""));
        there.expect("LEFT");
        assertEquals(MEMBER_3_ID, watcher.expect("ABSENT").getString("memberId"));
    }
}
