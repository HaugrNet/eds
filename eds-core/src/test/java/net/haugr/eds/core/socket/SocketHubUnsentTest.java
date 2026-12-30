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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.managers.FeatureManager;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.SerializedEntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The limits of the socket after AUTH: the connections of one
 * Member, and what all connections hold unsent. The connections are in
 * memory; the hub and the features are the real ones, on the test
 * database. A connection which does not read is one whose send blocks.</p>
 *
 * <p>In the test data, member1 administers circle1, member2 may write in
 * it, member3 may read.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SocketHubUnsentTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 20;
    private static final long AUTH_MILLIS = SocketHub.AUTH_TIMEOUT_SECONDS * 1000;
    private static final long BUDGET = 40_000;
    private static final int SIGNAL_CHARACTERS = 900;
    /** A signal of which one is more than what twelve readers are sent in a round. */
    private static final int LARGE_SIGNAL = 8000;
    private static final int FILL_CHARACTERS = 850;
    private static final String FAST = """
            {"feature": "fast", "version": 1, "signals": 0, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";

    private final AtomicReference<SocketHub> listening = new AtomicReference<>();
    private final AtomicInteger ids = new AtomicInteger();
    private final MovingClock clock = new MovingClock();
    private final List<SocketHub> hubs = new ArrayList<>();
    private final List<Peers> peerLinks = new ArrayList<>();
    private EntityManager shared = null;
    private FeatureBean features = null;
    private SocketHub hub = null;
    private ManualWork work = null;

    @BeforeEach
    void start() {
        shared = SerializedEntityManager.of(entityManager);
        features = new FeatureBean(shared, settings, event -> listening.get().featureChanged(event));
        use(new SocketHub(features, 200, clock, AUTH_MILLIS));
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "fast", FAST).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "fast", FeatureState.ON).isOk());
    }

    @AfterEach
    void stop() throws InterruptedException {
        peerLinks.forEach(Peers::disconnect);
        for (final SocketHub stopped : hubs) {
            assertTrue(stopped.shutdownAndWait(TimeUnit.SECONDS.toMillis(WAIT_SECONDS)), "The hub's work has ended");
        }
    }

    private void use(final SocketHub other) {
        hubs.add(other);
        hub = other;
        listening.set(other);
    }

    /** A hub whose frames are handled when the test says so, with the budget and the share of a Member given. */
    private void manual(final long budget, final long share, final long closeMillis) {
        work = new ManualWork();
        use(new SocketHub(features, closeMillis, clock, AUTH_MILLIS, work, new Peers(),
                new UnsentBudget(budget, share)));
    }

    // =========================================================================
    // The connections of one Member
    // =========================================================================

    @Test
    void testTheSeventeenthConnectionOfAMemberIsRefused() throws InterruptedException {
        final List<Peer> open = authenticatedTimes(MEMBER_2, SocketHub.MAX_CONNECTIONS_PER_MEMBER);
        try (LogCapture log = LogCapture.ofDebug(SocketHub.class)) {
            final Peer over = new Peer();
            over.stubborn = true;
            hub.open(over);
            over.token = session(MEMBER_2);
            over.auth("17");

            final JsonObject refused = over.expect("ERROR");
            assertEquals("17", refused.getString("ref"));
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), refused.getInt("returnCode"));
            assertTrue(over.aborted.await(5, TimeUnit.SECONDS), "abort() was not called, events: " + over.events);
            assertEquals(SocketConnection.TRY_AGAIN_LATER, over.code.get());
            assertEquals("Too many connections", over.reason);
            // Forced shut as an anonymous connection, on a virtual thread, after the close.
            assertEquals(List.of("close", "abort"), over.events);
            assertTrue(over.abortOnVirtualThread.get());
            assertEquals(SocketHub.MAX_CONNECTIONS_PER_MEMBER, hub.connections());
            assertEquals(SocketHub.MAX_CONNECTIONS_PER_MEMBER, hub.placesTaken(MEMBER_2_ID));
            assertTrue(log.debugs().stream().anyMatch(line -> line.contains("Too many connections")),
                    log.debugs().toString());
            assertEquals(List.of(), log.infos());
            assertEquals(List.of(), log.warnings());
            assertEquals(List.of(), log.errors());
        }
        // The sixteen work.
        final Peer last = open.getLast();
        last.tell(frame("JOIN", ""));
        last.expect("JOINED");
        last.tell(frame("COUNT", "\"feature\":\"fast\""));
        last.expect("COUNTED");
    }

    @Test
    void testAPlaceIsGivenBackAtEveryClose() throws InterruptedException {
        // Closed by the peer, refused (the limit of a message), dropped (expired), aborted.
        final List<Peer> open = authenticatedTimes(MEMBER_2, SocketHub.MAX_CONNECTIONS_PER_MEMBER);
        hub.closed(open.get(0).id);
        assertTrue(accepted(MEMBER_2, open), "after a close by the peer");
        hub.tooBig(open.get(1).id);
        assertTrue(open.get(1).closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertTrue(open.get(1).aborted.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertTrue(accepted(MEMBER_2, open), "after a refusal and its abort");
        assertEquals(SocketHub.MAX_CONNECTIONS_PER_MEMBER, hub.placesTaken(MEMBER_2_ID));

        clock.advance(Duration.ofMinutes(settings.getSessionTimeout() + 1L));
        hub.closeExpired();
        awaitTrue(() -> hub.connections() == 0);
        assertEquals(0, hub.placesTaken(MEMBER_2_ID));
        // After all connections of a Member have gone the hub keeps nothing for it, once the ERROR frames, which the
        // drop queued for the peers which read, have been sent.
        awaitTrue(() -> hub.membersKept() == 0);
        assertEquals(1, authenticatedTimes(MEMBER_2, 1).size());
    }

    /** Whether a new connection of the Member is accepted at once; it joins the list, as it is one of the open. */
    private boolean accepted(final String account, final List<Peer> open) {
        final Peer peer = new Peer();
        hub.open(peer);
        peer.token = session(account);
        peer.auth(null);
        final boolean ready = "READY".equals(peer.next().getString("type"));
        open.add(peer);
        return ready;
    }

    @Test
    void testTwoAuthsAtTheSameMomentWithOnePlaceLeftGiveOneReadyAndOneRefusal() {
        final CountDownLatch both = new CountDownLatch(2);
        final AtomicBoolean racing = new AtomicBoolean(false);
        use(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                final FeatureManager.Identity identity = super.identify(token);
                if (racing.get()) {
                    both.countDown();
                    awaitLatch(both);
                }
                return identity;
            }
        }, 200, clock, AUTH_MILLIS));
        authenticatedTimes(MEMBER_2, SocketHub.MAX_CONNECTIONS_PER_MEMBER - 1);
        final Peer first = new Peer();
        final Peer second = new Peer();
        hub.open(first);
        hub.open(second);
        // One Session for both: the two threads share one Entity Manager, and so one entity of the Member, in which two
        // Sessions would replace each other's expiry while they are checked.
        first.token = session(MEMBER_2);
        second.token = first.token;
        racing.set(true);
        first.auth(null);
        second.auth(null);

        final String one = first.next().getString("type");
        final String other = second.next().getString("type");
        assertEquals(List.of("ERROR", "READY"), List.of(one, other).stream().sorted().toList());
        assertEquals(SocketHub.MAX_CONNECTIONS_PER_MEMBER, hub.placesTaken(MEMBER_2_ID));
    }

    @Test
    void testTheCapIsOfTheMemberNotOfTheStone() {
        // Two Members with sixteen each, and a refused connection takes no place.
        final List<Peer> second = authenticatedTimes(MEMBER_2, SocketHub.MAX_CONNECTIONS_PER_MEMBER);
        authenticatedTimes(MEMBER_3, SocketHub.MAX_CONNECTIONS_PER_MEMBER);
        assertEquals(2 * SocketHub.MAX_CONNECTIONS_PER_MEMBER, hub.connections());
        final Peer over = new Peer();
        hub.open(over);
        over.token = session(MEMBER_2);
        over.auth(null);
        assertEquals("ERROR", over.next().getString("type"));
        assertEquals(SocketHub.MAX_CONNECTIONS_PER_MEMBER, hub.placesTaken(MEMBER_2_ID));
        assertEquals(SocketHub.MAX_CONNECTIONS_PER_MEMBER, hub.placesTaken(MEMBER_3_ID));

        // The refused one took none: one close makes room for exactly one.
        hub.closed(second.getFirst().id);
        assertEquals(SocketHub.MAX_CONNECTIONS_PER_MEMBER - 1, hub.placesTaken(MEMBER_2_ID));
        assertTrue(accepted(MEMBER_2, second));
        assertFalse(accepted(MEMBER_2, second));
    }

    @Test
    void testAConnectionWhichClosesWhileItAuthenticatesTakesNoPlace() {
        // The close on the event loop and the AUTH on the handler at the same moment, both interleavings.
        final AtomicReference<Runnable> during = new AtomicReference<>();
        work = new ManualWork();
        use(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                final FeatureManager.Identity identity = super.identify(token);
                final Runnable action = during.get();
                if (action != null) {
                    action.run();
                }
                return identity;
            }
        }, 200, clock, AUTH_MILLIS, work, new Peers(),
                new UnsentBudget(BUDGET, BUDGET)));
        for (int i = 0; i < SocketHub.MAX_CONNECTIONS_PER_MEMBER; i++) {
            // Between identify() and the take of the place.
            final Peer before = new Peer();
            hub.open(before);
            before.token = session(MEMBER_2);
            during.set(() -> hub.closed(before.id));
            before.auth(null);
            during.set(null);
            // Between the take and the check that the connection is still there: the next ask of its ID.
            final Peer after = new Peer();
            hub.open(after);
            after.token = session(MEMBER_2);
            during.set(() -> after.onId = () -> hub.closed(after.id));
            after.auth(null);
            during.set(null);
            assertEquals(0, hub.connections());
            assertEquals(0, hub.placesTaken(MEMBER_2_ID));
        }

        assertEquals(0, hub.placesTaken(MEMBER_2_ID));
        assertEquals(0, hub.membersKept());
        assertEquals(1, authenticatedTimes(MEMBER_2, 1).size());
    }

    @Test
    void testAMemberWithoutAnIdIsRefusedAsAFailedAuth() throws InterruptedException {
        use(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public FeatureManager.Identity identify(final byte[] token) {
                return new FeatureManager.Identity(null, MEMBER_3, null, null);
            }
        }, 200, clock, AUTH_MILLIS));
        final Peer peer = new Peer();
        hub.open(peer);

        peer.token = new byte[32];
        peer.auth("n");

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), peer.expect("ERROR").getInt("returnCode"));
        assertTrue(peer.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, peer.code.get());
        assertEquals(0, hub.membersKept());
        assertEquals(0, hub.connections());
    }

    // =========================================================================
    // What all connections hold unsent
    // =========================================================================

    @Test
    void testTheHogIsClosedAndTheBystanderIsNot() throws InterruptedException {
        // The connection which holds most pays, the one which asked gets its frame.
        manual(BUDGET, BUDGET, 200);
        final Peer sender = joined(MEMBER_1, true);
        final Peer bystander = joined(MEMBER_3, true);
        final long frame = frameLength(sender, bystander);
        // A signal to a Member is told to all its connections which joined: the first to join holds three more.
        final Peer bigger = joined(MEMBER_2, false);
        for (int i = 0; i < 3; i++) {
            signalTo(sender, MEMBER_2_ID);
        }
        final List<Peer> others = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            others.add(joined(MEMBER_2, false));
        }
        for (int i = 0; (hub.unsentHeld() + 4 * frame <= BUDGET) && (i < 200); i++) {
            signalTo(sender, MEMBER_2_ID);
        }
        // The gap which is left is filled with short signals, so that one frame of the bystander does not fit.
        final long shortFrame = frame - SIGNAL_CHARACTERS + 3;
        for (int i = 0; (hub.unsentHeld() + 4 * shortFrame <= BUDGET) && (i < 200); i++) {
            signalTo(sender, MEMBER_2_ID, 3);
        }
        assertTrue(hub.unsentHeld() <= BUDGET);
        assertTrue(hub.unsentHeld() + frame > BUDGET, "the budget is full: " + hub.unsentHeld() + " of " + frame);

        try (LogCapture log = LogCapture.ofDebug(SocketHub.class)) {
            signalTo(sender, MEMBER_3_ID);

            assertTrue(bigger.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.TRY_AGAIN_LATER, bigger.code.get());
            assertEquals("Too much is waiting", bigger.reason);
            assertFalse(bystander.text("SIGNAL").isEmpty());
            assertEquals(0, bystander.closes.get());
            assertEquals(0, others.stream().mapToInt(other -> other.closes.get()).sum());
            assertTrue(hub.unsentHeld() <= BUDGET);
            // A WARN for each would let an attacker fill the log: one INFO at most.
            assertEquals(List.of(), log.warnings());
            assertEquals(1, log.infos().size(), log.infos().toString());
            assertFalse(log.infos().getFirst().contains("xxx"));
        }
    }

    @Test
    void testTheRequesterWhichHoldsMostIsClosedItself() {
        // When it is the largest holder (or no larger than the others), its own connection pays,
        // and nobody else: of four equal holders exactly one is closed, and the reader is not.
        manual(BUDGET, BUDGET, 200);
        final Peer sender = joined(MEMBER_1, true);
        final Peer reader = joined(MEMBER_3, true);
        final long frame = frameLength(sender, reader);
        final List<Peer> holders = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            holders.add(joined(MEMBER_2, false));
        }
        for (int i = 0; (hub.unsentHeld() + 4 * frame <= BUDGET) && (i < 200); i++) {
            signalTo(sender, MEMBER_2_ID);
        }
        signalTo(sender, MEMBER_2_ID);

        // The connections leave the hub at once: one holder is gone, and only one.
        assertEquals(5, hub.connections());
        awaitTrue(() -> holders.stream().anyMatch(holder -> holder.closes.get() > 0));
        assertEquals(1, holders.stream().mapToInt(holder -> holder.closes.get()).sum());
        assertEquals(SocketConnection.TRY_AGAIN_LATER,
                holders.stream().filter(holder -> holder.closes.get() > 0).findFirst().orElseThrow().code.get());
        assertEquals(0, reader.closes.get());
        assertTrue(hub.unsentHeld() <= BUDGET);
    }

    @Test
    void testTheShareOfAMemberRefusesItsFrameBeforeTheStoneIsFull() {
        // The share counts all connections of the Member.
        final long share = BUDGET / 4;
        manual(BUDGET, share, 200);
        final Peer sender = joined(MEMBER_1, true);
        final Peer reader = joined(MEMBER_3, true);
        final long frame = frameLength(sender, reader);
        final Peer first = joined(MEMBER_2, false);
        final Peer second = joined(MEMBER_2, false);
        for (int i = 0; (hub.unsentOf(MEMBER_2_ID) + 2 * frame <= share) && (i < 200); i++) {
            signalTo(sender, MEMBER_2_ID);
        }
        assertTrue(hub.unsentHeld() < BUDGET / 2, "the stone is far from full");
        signalTo(sender, MEMBER_2_ID);

        awaitTrue(() -> (first.closes.get() + second.closes.get()) > 0);
        assertEquals(SocketConnection.TRY_AGAIN_LATER, (first.closes.get() > 0) ? first.code.get() : second.code.get());
        assertTrue(hub.unsentOf(MEMBER_2_ID) <= share);
        // Another Member is not touched.
        signalTo(sender, MEMBER_3_ID);
        assertFalse(reader.text("SIGNAL").isEmpty());
        assertEquals(0, reader.closes.get());
    }

    @Test
    void testTheFramesOfAClosedConnectionStillCountAgainstItsMemberUntilTheyAreReleased() {
        // A Member which reconnects at once can not pin more than its share through closed connections.
        final long share = BUDGET / 4;
        manual(BUDGET, share, 6000);
        final Peer sender = joined(MEMBER_1, true);
        final Peer reader = joined(MEMBER_3, true);
        final long frame = frameLength(sender, reader);
        long peak = 0;
        for (int round = 0; (round < 3 * (share / frame)); round++) {
            final Peer ghost = new Peer();
            ghost.stubborn = true;
            hub.open(ghost);
            ghost.token = session(MEMBER_2);
            ghost.auth(null);
            ghost.tell(frame("JOIN", ""));
            awaitTrue(() -> ghost.frames.stream().anyMatch(text -> text.contains("JOINED")) || (ghost.closes.get() > 0)
                    || ghost.frames.stream().anyMatch(text -> text.contains("ERROR")));
            if (ghost.frames.stream().anyMatch(text -> text.contains("JOINED"))) {
                // From now on it does not read: the next frame is the one in the hands of the library.
                ghost.reads = false;
                for (int i = 0; (i < 2 * share / frame) && (ghost.closes.get() == 0); i++) {
                    signalTo(sender, MEMBER_2_ID);
                }
            }
            peak = Math.max(peak, hub.unsentOf(MEMBER_2_ID));
            assertTrue(hub.unsentOf(MEMBER_2_ID) <= share, "the share of the Member holds");
            assertTrue(hub.unsentHeld() <= BUDGET);
        }
        // Each closed connection pinned the frame in the hands of the library, and the share counted them: the
        // Member's total filled up with frames of connections which were gone, and never passed the share.
        assertTrue(peak > 5 * frame, "peak " + peak + " frame " + frame);

        // After the forced close (6 s here) everything is given back.
        awaitTrue(() -> hub.unsentHeld() == 0 && hub.unsentOf(MEMBER_2_ID) == 0);
        assertFalse(hub.unsentUnderflowed());
        // And the Member is accepted again.
        final Peer again = joined(MEMBER_2, true);
        signalTo(sender, MEMBER_2_ID);
        assertEquals("SIGNAL", again.expect("SIGNAL").getString("type"));
    }

    // =========================================================================
    // Exactly once
    // =========================================================================

    @Test
    void testEveryWayAConnectionEndsGivesTheCharactersBackOnce() {
        // One case for each way: the held total is 0 once the connection is gone, and was never negative.
        for (final String way : List.of("peer", "refuse", "abort", "shutdown", "send-fails", "expire")) {
            manual(BUDGET, BUDGET, 200);
            final Peer sender = joined(MEMBER_1, true);
            final Peer victim = joined(MEMBER_2, false);
            victim.fails = "send-fails".equals(way);
            victim.stubborn = "abort".equals(way);
            for (int i = 0; i < 5; i++) {
                signalTo(sender, MEMBER_2_ID);
            }
            assertTrue(hub.unsentHeld() > 0, way);
            switch (way) {
                case "peer" -> hub.closed(victim.id);
                case "refuse" -> hub.tooBig(victim.id);
                case "expire" -> {
                    clock.advance(Duration.ofMinutes(settings.getSessionTimeout() + 1L));
                    hub.closeExpired();
                }
                case "abort" -> hub.tooBig(victim.id);
                case "shutdown" -> hub.shutdown();
                default -> victim.release();
            }
            if ("send-fails".equals(way)) {
                hub.closed(victim.id);
            }
            if (!"shutdown".equals(way)) {
                hub.closed(sender.id);
            }
            awaitTrue(() -> hub.unsentHeld() == 0);
            assertFalse(hub.unsentUnderflowed(), way);
            assertEquals(0, hub.unsentOf(MEMBER_2_ID), way);
        }
    }

    @Test
    void testManyConnectionsOnManyThreadsEndAtZeroAndStayWithinTheBudget() throws Exception {
        // At scale, four Members, sixteen hogs, sends and closes at random.
        final long budget = 20_000;
        // While transports are being shut the budget may be passed by a quarter.
        final long most = budget + (budget / 4);
        final long share = budget / 2;
        work = null;
        use(new SocketHub(features, 100, clock, AUTH_MILLIS, null, new Peers(),
                new UnsentBudget(budget, share)));
        final Peer sender = joined(MEMBER_1, true);
        final String[] accounts = {MEMBER_2, MEMBER_3, MEMBER_2, MEMBER_3};
        final String[] memberIds = {MEMBER_2_ID, MEMBER_3_ID, MEMBER_2_ID, MEMBER_3_ID};
        final List<Peer> peers = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 16; i++) {
            final Peer hog = new Peer();
            hog.stubborn = (i % 2 == 0);
            hub.open(hog);
            hog.token = session(accounts[i % 4]);
            hog.auth(null);
            hog.tell(frame("JOIN", ""));
            // Before the next login: the threads of this test share one Entity Manager, and so one entity for each
            // Member, in which a second login would replace the expiry which the AUTH of the first is checked with.
            awaitTrue(() -> hog.frames.stream().anyMatch(text -> text.contains("JOINED")), () -> "A connection did not join: " + hog.frames);
            peers.add(hog);
        }
        // From now on none reads.
        peers.forEach(hog -> hog.reads = false);
        final AtomicBoolean over = new AtomicBoolean(false);
        final AtomicBoolean negative = new AtomicBoolean(false);
        final Thread watcher = Thread.ofPlatform().start(() -> {
            while (!over.get()) {
                final long held = hub.unsentHeld();
                if ((held < 0) || (held > most)) {
                    negative.set(true);
                }
            }
        });
        // The budget is used by a fixed volume before anything is random: one signal to each of the two Members which
        // have connections is told to its eight connections, none of which reads (a frame of about 1,050 characters
        // each: 8,400 for a Member, under its share of 10,000, and 16,800 in all, above half the budget of 20,000).
        // What the random part then does, such as closing connections or having the stone close them, cannot lower
        // what was held at this moment.
        signalTo(sender, MEMBER_2_ID, FILL_CHARACTERS);
        signalTo(sender, MEMBER_3_ID, FILL_CHARACTERS);
        awaitTrue(() -> hub.unsentHeld() > budget / 2, () -> "The fill did not use half the budget: held " + hub.unsentHeld()
                + ", Member 2 " + hub.unsentOf(MEMBER_2_ID) + ", Member 3 " + hub.unsentOf(MEMBER_3_ID));
        assertTrue(hub.unsentHeld() <= budget, "the held total is above the budget: " + hub.unsentHeld());
        final SecureRandom random = new SecureRandom();
        for (int i = 0; i < 600; i++) {
            final int index = random.nextInt(16);
            final Peer target = peers.get(index);
            if (random.nextInt(25) == 0) {
                hub.closed(target.id);
            } else {
                sender.tell(frame("SIGNAL", "\"feature\":\"fast\",\"signal\":\"" + "y".repeat(random.nextInt(600))
                        + "\",\"to\":\"" + memberIds[index % 4] + "\""));
            }
            // Sampled here too, so the bounds are checked at least once for every step, whatever the watcher got to run.
            final long held = hub.unsentHeld();
            assertTrue((held >= 0) && (held <= most), "the held total was negative or above the bound: " + held);
        }
        // The frames of the sender are handled in order: when this one is answered, all signals have gone out. With
        // the budget full its answer may be refused, which closes the sender, as is its documented way; its frames
        // before the COUNT have then been handled too, or were discarded.
        sender.tell(frame("COUNT", "\"feature\":\"fast\""));
        awaitTrue(() -> (sender.closed.getCount() == 0)
                || sender.frames.stream().anyMatch(text -> text.contains("COUNTED")), () -> "The sender was neither answered nor closed.");
        peers.forEach(peer -> hub.closed(peer.id));
        hub.closed(sender.id);
        awaitTrue(() -> (hub.unsentHeld() == 0) && (hub.membersKept() == 0), () -> "Not all was given back: held " + hub.unsentHeld()
                + ", Members kept " + hub.membersKept());
        over.set(true);
        watcher.join();

        assertFalse(negative.get(), "the held total was negative or above the bound");
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testLostContactAndTheStopOfTheStoneGiveThePlacesAndTheCharactersBack() throws InterruptedException {
        final Peers peers = new Peers();
        peers.connect(texts -> { });
        peerLinks.add(peers);
        work = new ManualWork();
        use(new SocketHub(features, 200, clock, AUTH_MILLIS, work, peers, new UnsentBudget(BUDGET, BUDGET)));
        final Peer sender = joined(MEMBER_1, true);
        final Peer victim = joined(MEMBER_2, false);
        signalTo(sender, MEMBER_2_ID);
        assertEquals(1, hub.placesTaken(MEMBER_2_ID));
        assertTrue(hub.unsentOf(MEMBER_2_ID) > 0);

        hearAnother(peers);
        peers.gap();

        assertTrue(victim.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(0, hub.connections());
        awaitTrue(() -> (hub.unsentHeld() == 0) && (hub.membersKept() == 0));

        manual(BUDGET, BUDGET, 200);
        final Peer first = joined(MEMBER_1, true);
        joined(MEMBER_2, false);
        signalTo(first, MEMBER_2_ID);
        assertEquals(1, hub.placesTaken(MEMBER_2_ID));
        hub.shutdown();
        awaitTrue(() -> (hub.unsentHeld() == 0) && (hub.membersKept() == 0));
    }

    @Test
    void testAConnectionClosedForALimitCountsWhatItsTransportHoldsUntilItIsRead() throws InterruptedException {
        assertCountedUntilRead("limit");
    }

    @Test
    void testAFailedConnectionCountsWhatItsTransportHoldsUntilItIsReadAndIsGivenBackOnce() throws InterruptedException {
        assertCountedUntilRead("failed");
    }

    @Test
    void testASilentConnectionCountsWhatItsTransportHoldsUntilItIsRead() throws InterruptedException {
        assertCountedUntilRead("silent");
    }

    @Test
    void testAConnectionClosedForAGapBetweenTheStonesCountsWhatItsTransportHoldsUntilItIsRead() throws InterruptedException {
        assertCountedUntilRead("gap");
    }

    @Test
    void testAConnectionWhichItsPeerClosedCountsWhatItsTransportHoldsUntilItIsRead() throws InterruptedException {
        assertCountedUntilRead("peer");
    }

    /** Another stone says hello to this one: only a stone which has heard another closes its connections at a gap. */
    private void hearAnother(final Peers peers) {
        final Peers another = new Peers();
        peerLinks.add(another);
        another.connect(texts -> texts.forEach(peers::received));
        assertFalse(peers.alone());
    }

    /** The grace is a minute, so what is given back within the test is not given back by the forced close. */
    private void assertCountedUntilRead(final String way) throws InterruptedException {
        final AtomicLong nanos = new AtomicLong(1);
        final Peers peers = new Peers();
        peers.connect(texts -> { });
        peerLinks.add(peers);
        work = new ManualWork();
        use(new SocketHub(features, 60_000, clock, AUTH_MILLIS, work, peers,
                new SocketHub.Tuning(new UnsentBudget(BUDGET, BUDGET), new Heartbeat(nanos::get, Heartbeat.QUIET_MILLIS, Heartbeat.DEADLINE_MILLIS))));
        final Peer sender = joined(MEMBER_1, true);
        final Peer victim = holding(MEMBER_2);
        signalTo(sender, MEMBER_2_ID);
        assertTrue(victim.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        final long inTheTransport = hub.unsentOf(MEMBER_2_ID);
        signalTo(sender, MEMBER_2_ID);
        assertEquals(2 * inTheTransport, hub.unsentOf(MEMBER_2_ID));

        switch (way) {
            case "limit" -> hub.tooBig(victim.id);
            case "silent" -> {
                nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(Heartbeat.STUCK_MILLIS));
                victim.lastHeardAt(1);
                // The first step is late, as the clock was moved in one go, and closes nothing.
                hub.heartbeat();
                hub.heartbeat();
            }
            case "failed" -> {
                hub.failed(victim.id);
                // The library says both of one connection.
                hub.closed(victim.id);
            }
            case "gap" -> {
                hearAnother(peers);
                peers.gap();
            }
            default -> hub.closed(victim.id);
        }
        victim.awaitTheEndOfTheClose("peer".equals(way));

        // What was queued is given back, what the transport holds is not, although the connection is gone.
        assertEquals(0, hub.placesTaken(MEMBER_2_ID));
        assertEquals(inTheTransport, hub.unsentOf(MEMBER_2_ID));
        victim.read();
        assertTrue(victim.sendEnded.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertFalse(victim.interrupted.get(), "The send was interrupted while the transport held its frame.");
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) == 0, () -> "What was read is still counted.");
        assertEquals(1L, victim.aborted.getCount());
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testAFullBudgetEndsTheGraceOfTheClosedConnectionsAndLeavesTheOpenOnes() throws InterruptedException {
        // Four frames and a half fit: three which closed connections hold, one of a slow open one, and no fifth.
        manual(BUDGET, BUDGET, 200);
        final long frame = frameLength(joined(MEMBER_1, true), joined(MEMBER_3, true));
        final long budget = (4 * frame) + (frame / 2);
        manual(budget, 2 * budget, 60_000);
        final Peer sender = joined(MEMBER_1, true);
        final Peer reader = joined(MEMBER_1, true);
        final List<Peer> closed = List.of(joined(MEMBER_2, true), joined(MEMBER_2, true), joined(MEMBER_2, true));
        final Peer slow = holding(MEMBER_3);
        closed.forEach(Peer::hold);
        signalTo(sender, MEMBER_2_ID);
        signalTo(sender, MEMBER_3_ID);
        for (final Peer peer : closed) {
            assertTrue(peer.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
            hub.tooBig(peer.id);
            peer.awaitTheEndOfTheClose(false);
        }
        final long held = hub.unsentHeld();
        assertTrue((held <= budget) && (held + frame > budget), held + " of " + budget + " are held, a frame has " + frame);
        assertEquals(3, closed.stream().filter(peer -> peer.aborted.getCount() == 1).count(), "the grace was ended with room left");

        signalTo(sender, MEMBER_1_ID);

        for (final Peer peer : closed) {
            assertTrue(peer.aborted.await(WAIT_SECONDS, TimeUnit.SECONDS), "the grace was kept although the budget is full");
        }
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) == 0);
        // The frame which met the full budget is sent, and no open connection is closed for what the closed ones held.
        assertFalse(reader.text("SIGNAL").isEmpty());
        assertEquals(0, reader.closes.get());
        assertEquals(1, hub.placesTaken(MEMBER_3_ID));
        assertEquals(0, slow.closes.get());
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testNobodyIsClosedWhileTheTransportsOfTheClosedConnectionsAreBeingShut() throws InterruptedException {
        // With TLS the library waits for its close message.
        assertNobodyIsClosedDuring(peer -> peer.abortGate);
    }

    @Test
    void testNobodyIsClosedUntilTheSendsOfTheShutConnectionsHaveEnded() throws InterruptedException {
        assertNobodyIsClosedDuring(peer -> peer.sendGate);
    }

    /** What is slow of the end of the closed connections is said by the gate; meanwhile the others are sent to, and some come back. */
    private void assertNobodyIsClosedDuring(final Function<Peer, AtomicReference<CountDownLatch>> slow) throws InterruptedException {
        manual(BUDGET, BUDGET, 200);
        final long frame = frameLength(joined(MEMBER_1, true), joined(MEMBER_3, true), LARGE_SIGNAL);
        final long budget = (3 * frame) + 10;
        manual(budget, 2 * budget, 60_000);
        final Peer sender = joined(MEMBER_1, true);
        final List<Peer> readers = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            readers.add(joined(MEMBER_3, true));
        }
        final CountDownLatch gate = new CountDownLatch(1);
        final List<Peer> closed = List.of(joined(MEMBER_2, true), joined(MEMBER_2, true), joined(MEMBER_2, true));
        awaitTrue(() -> hub.unsentHeld() == 0);
        closed.forEach(peer -> {
            peer.hold();
            slow.apply(peer).set(gate);
        });
        try {
            signalTo(sender, MEMBER_2_ID, LARGE_SIGNAL);
            for (final Peer peer : closed) {
                assertTrue(peer.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
                hub.tooBig(peer.id);
            }
            assertEquals(3 * frame, hub.unsentOf(MEMBER_2_ID));

            for (int round = 0; round < 4; round++) {
                signalTo(sender, MEMBER_3_ID, 1);
                for (final Peer reader : readers) {
                    assertFalse(reader.text("SIGNAL").isEmpty());
                }
                // One goes and comes back.
                hub.closed(readers.removeFirst().id);
                readers.add(joined(MEMBER_3, true));
            }

            assertTrue(readers.stream().allMatch(reader -> reader.closes.get() == 0));
            assertEquals(12, hub.placesTaken(MEMBER_3_ID));
            assertEquals(3 * frame, hub.unsentOf(MEMBER_2_ID));
        } finally {
            gate.countDown();
        }
        awaitTrue(() -> hub.unsentHeld() == 0);
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testWhatIsLetInWhileTransportsAreBeingShutIsBounded() throws InterruptedException {
        // Every connection takes a large frame, is closed, and its transport takes long to be shut: each would make room
        // for the next.
        manual(BUDGET, BUDGET, 200);
        final long frame = frameLength(joined(MEMBER_1, true), joined(MEMBER_3, true), LARGE_SIGNAL);
        final long budget = (4 * frame) + (frame / 2);
        manual(budget, 100 * budget, 60_000);
        final Peer sender = joined(MEMBER_1, true);
        final Peer bystander = holding(MEMBER_3);
        signalTo(sender, MEMBER_3_ID, 1);
        assertTrue(bystander.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        final CountDownLatch gate = new CountDownLatch(1);
        long most = 0;
        try {
            for (int i = 0; i < 12; i++) {
                final Peer hostile = joined(MEMBER_2, true);
                hostile.hold();
                hostile.abortGate.set(gate);
                signalTo(sender, MEMBER_2_ID, LARGE_SIGNAL);
                awaitTrue(() -> (hostile.sending.getCount() == 0) || (hostile.closed.getCount() == 0));
                hub.tooBig(hostile.id);
                most = Math.max(most, hub.unsentHeld());
            }
            assertTrue(most > budget, "nothing was let in: " + most + " of " + budget);
            assertTrue(most <= budget + (budget / 4), most + " are held, the budget is " + budget);
            assertEquals(0, bystander.closes.get());
        } finally {
            gate.countDown();
        }
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) == 0);
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testTheLargestHolderIsShutAtOnceWhenItsOneFrameIsTheRoomWhichIsNeeded() throws InterruptedException {
        // The budget is twice the large frame, as a connection may hold half of it: the two smaller ones do not fit beside it.
        manual(BUDGET, BUDGET, 200);
        final long frame = frameLength(joined(MEMBER_1, true), joined(MEMBER_3, true), LARGE_SIGNAL);
        final int smaller = (LARGE_SIGNAL * 6) / 10;
        manual(2 * frame, 4 * frame, 60_000);
        final Peer sender = joined(MEMBER_1, true);
        final Peer reader = joined(MEMBER_1, true);
        final Peer largest = joined(MEMBER_2, true);
        final Peer other = holding(MEMBER_3);
        largest.hold();
        signalTo(sender, MEMBER_2_ID, LARGE_SIGNAL);
        signalTo(sender, MEMBER_3_ID, smaller);
        assertTrue(largest.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertTrue(other.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));

        signalTo(sender, MEMBER_1_ID, smaller);

        assertTrue(largest.aborted.await(WAIT_SECONDS, TimeUnit.SECONDS), "the grace was kept although the room is needed");
        assertFalse(reader.text("SIGNAL").isEmpty());
        assertEquals(0, reader.closes.get());
        assertEquals(0, other.closes.get());
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) == 0);
    }

    @Test
    void testTheStopGivesBackWhatAClosedConnectionHolds() throws InterruptedException {
        manual(BUDGET, BUDGET, 60_000);
        final Peer sender = joined(MEMBER_1, true);
        final Peer victim = holding(MEMBER_2);
        signalTo(sender, MEMBER_2_ID);
        assertTrue(victim.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        hub.tooBig(victim.id);
        victim.awaitTheEndOfTheClose(false);
        assertTrue(hub.unsentOf(MEMBER_2_ID) > 0);

        hub.shutdown();

        awaitTrue(() -> (hub.unsentHeld() == 0) && (hub.membersKept() == 0));
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testWhatIsHeldForConnectionsWithoutAuthRefusesNoFrameOfTheOthers() throws InterruptedException {
        // Their frames are not in the budget, so shutting them makes no room: the largest holder pays, as ever.
        manual(BUDGET, BUDGET, 200);
        final long frame = frameLength(joined(MEMBER_1, true), joined(MEMBER_3, true));
        final long budget = (4 * frame) + (frame / 2);
        manual(budget, 2 * budget, 60_000);
        final Peer sender = joined(MEMBER_1, true);
        final Peer reader = joined(MEMBER_3, true);
        final Peer hog = holding(MEMBER_2);
        final Peer other = holding(MEMBER_2);
        // They are closed after 2 s whatever the grace is: they are held until the test is done.
        final CountDownLatch gate = new CountDownLatch(1);
        for (int i = 0; i < 20; i++) {
            final Peer anonymous = new Peer();
            anonymous.hold();
            anonymous.abortGate.set(gate);
            hub.open(anonymous);
            anonymous.tell(frame("JOIN", ""));
            assertTrue(anonymous.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
        }
        try {
            signalTo(sender, MEMBER_2_ID);
            assertTrue(hog.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(other.sending.await(WAIT_SECONDS, TimeUnit.SECONDS));
            signalTo(sender, MEMBER_2_ID);
            assertEquals(4 * frame, hub.unsentHeld());

            signalTo(sender, MEMBER_3_ID);

            assertFalse(reader.text("SIGNAL").isEmpty());
            assertEquals(0, reader.closes.get());
            assertEquals(1, hub.placesTaken(MEMBER_2_ID));
        } finally {
            gate.countDown();
        }
    }

    @Test
    void testAFrameWhichIsQueuedBehindTheCloseFrameIsNotSent() {
        // The connection is closed while its COUNT is handled, and the close has sent its frame but not returned: the
        // sender still runs and takes the answer.
        final AtomicReference<Peer> victim = new AtomicReference<>();
        work = new ManualWork();
        use(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public EntryResponse count(final byte[] token, final String circleId, final String feature,
                                       final String kind, final Long after) {
                hub.tooBig(victim.get().id);
                awaitLatch(victim.get().closed);
                return super.count(token, circleId, feature, kind, after);
            }
        }, 60_000, clock, AUTH_MILLIS, work, new Peers(), new UnsentBudget(BUDGET, BUDGET)));
        final Peer peer = joined(MEMBER_2, true);
        awaitTrue(() -> hub.unsentHeld() == 0);
        victim.set(peer);
        peer.closeGate = new CountDownLatch(1);

        peer.tell(frame("COUNT", "\"feature\":\"fast\""));
        awaitTrue(() -> hub.unsentHeld() == 0);
        peer.closeGate.countDown();

        assertEquals(List.of(), List.copyOf(peer.frames));
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testAFrameWhichTheStoppedSenderRejectsIsGivenBackAtOnce() {
        // The way "executor rejected": the connection closes while its COUNT is handled, so the answer
        // finds the sender stopped. The close is made by the read of the entries, which is what a peer's close on the
        // event loop could do at that moment.
        final AtomicReference<String> victim = new AtomicReference<>();
        work = new ManualWork();
        use(new SocketHub(new FeatureBean(shared, settings) {
            @Override
            public EntryResponse count(final byte[] token, final String circleId, final String feature,
                                       final String kind, final Long after) {
                hub.closed(victim.get());
                return super.count(token, circleId, feature, kind, after);
            }
        }, 200, clock, AUTH_MILLIS, work, new Peers(),
                new UnsentBudget(BUDGET, BUDGET)));
        final Peer peer = joined(MEMBER_2, true);
        victim.set(peer.id);

        peer.tell(frame("COUNT", "\"feature\":\"fast\""));

        assertEquals(0, hub.connections());
        assertEquals(0, hub.placesTaken(MEMBER_2_ID));
        awaitTrue(() -> (hub.unsentHeld() == 0) && (hub.membersKept() == 0));
        assertFalse(hub.unsentUnderflowed());
    }

    @Test
    void testADropDiscardsWhatWasQueuedAndStillTellsWhy() throws InterruptedException {
        // The frames behind the blocked one are given back when the ERROR frame is queued.
        manual(BUDGET, BUDGET, 5000);
        final Peer sender = joined(MEMBER_1, true);
        final Peer slow = new Peer();
        slow.gate = new CountDownLatch(1);
        hub.open(slow);
        slow.token = session(MEMBER_2);
        slow.auth(null);
        slow.tell(frame("JOIN", ""));
        work.drain();
        for (int i = 0; i < 5; i++) {
            signalTo(sender, MEMBER_2_ID);
        }
        final long before = hub.unsentHeld();

        clock.advance(Duration.ofMinutes(settings.getSessionTimeout() + 1L));
        hub.closeExpired();

        // Held: the frame in the hands of the peer, and the ERROR frame: not the five signals nor the JOINED frame.
        assertTrue(hub.unsentHeld() < before / 2, hub.unsentHeld() + " of " + before);
        slow.gate.countDown();
        assertTrue(slow.closed.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(SocketConnection.POLICY_VIOLATION, slow.code.get());
        final List<String> types = slow.frames.stream().map(text -> {
            try (JsonReader reader = Json.createReader(new StringReader(text))) {
                return reader.readObject().getString("type");
            }
        }).toList();
        assertEquals(List.of("READY", "ERROR"), types);
        awaitTrue(() -> hub.unsentHeld() == 0);
    }

    @Test
    void testAPageTooLargeForAConnectionIsAnErrorAndTheConnectionStays() {
        // A connection holds 5,000 characters here, and an entry of a page counts for more than 550 of them.
        manual(10_000, 10_000, 200);
        final Peer writer = joined(MEMBER_2, true);
        for (int i = 0; i < 9; i++) {
            writer.tell(frame("ADD", "\"feature\":\"fast\",\"kind\":\"note\",\"content\":\""
                    + Base64.getEncoder().encodeToString(("n" + i).getBytes(StandardCharsets.UTF_8)) + "\""));
            writer.text("DONE");
        }

        writer.tell(frame("LIST", "\"feature\":\"fast\",\"limit\":8,\"ref\":\"fits\""));
        final JsonObject fits = writer.expect("ENTRIES");
        assertEquals(8, fits.getJsonArray("entries").size());
        writer.tell(frame("LIST", "\"feature\":\"fast\",\"limit\":9,\"ref\":\"over\""));
        final JsonObject over = writer.expect("ERROR");
        assertEquals("over", over.getString("ref"));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), over.getInt("returnCode"));
        assertTrue(over.getString("returnMessage").contains("too large"), over.toString());

        // The connection was not closed: the next page is answered.
        writer.tell(frame("LIST", "\"feature\":\"fast\",\"limit\":1,\"ref\":\"small\""));
        assertEquals("small", writer.expect("ENTRIES").getString("ref"));
        assertEquals(0, writer.closes.get());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static void awaitLatch(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void awaitUninterruptibly(final CountDownLatch latch) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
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

    private static void awaitTrue(final BooleanSupplier condition) {
        awaitTrue(condition, () -> "The condition did not come true.");
    }

    private static void awaitTrue(final BooleanSupplier condition, final Supplier<String> failure) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < until, failure);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
    }

    private List<Peer> authenticatedTimes(final String account, final int times) {
        final List<Peer> open = new ArrayList<>();
        for (int i = 0; i < times; i++) {
            final Peer peer = new Peer();
            hub.open(peer);
            peer.token = session(account);
            peer.auth(null);
            peer.expect("READY");
            open.add(peer);
        }
        return open;
    }

    /** A connection which authenticated and joined circle1 on a hub with manual work, which reads or does not. */
    private Peer joined(final String account, final boolean reads) {
        final Peer peer = new Peer();
        hub.open(peer);
        peer.token = session(account);
        peer.auth(null);
        peer.expect("READY");
        peer.reads = reads;
        peer.tell(frame("JOIN", ""));
        if (reads) {
            peer.expect("JOINED");
        }
        return peer;
    }

    /** A connection which joined circle1, has read all it was sent, and whose transport holds what it is sent from now on. */
    private Peer holding(final String account) {
        final Peer peer = joined(account, true);
        awaitTrue(() -> hub.unsentHeld() == 0);
        peer.hold();
        return peer;
    }

    /** Sends a signal to a Member; every connection of it which joined is told. */
    private void signalTo(final Peer sender, final String memberId) {
        signalTo(sender, memberId, SIGNAL_CHARACTERS);
    }

    private void signalTo(final Peer sender, final String memberId, final int characters) {
        sender.tell(frame("SIGNAL", "\"feature\":\"fast\",\"signal\":\"" + "x".repeat(characters)
                + "\",\"to\":\"" + memberId + "\""));
    }

    /** The length of one signal frame, measured on a reader which is sent one. */
    private long frameLength(final Peer sender, final Peer reader) {
        return frameLength(sender, reader, SIGNAL_CHARACTERS);
    }

    private long frameLength(final Peer sender, final Peer reader, final int characters) {
        signalTo(sender, MEMBER_3_ID, characters);
        return reader.text("SIGNAL").length();
    }

    private static String frame(final String type, final String fields) {
        return "{\"type\":\"" + type + "\",\"circleId\":\"" + CIRCLE_1_ID + "\""
                + (fields.isEmpty() ? "" : "," + fields) + "}";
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
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final CountDownLatch closed = new CountDownLatch(1);
        private final CountDownLatch aborted = new CountDownLatch(1);
        private final AtomicInteger code = new AtomicInteger();
        private final AtomicInteger closes = new AtomicInteger();
        private final AtomicBoolean abortOnVirtualThread = new AtomicBoolean(false);
        private final List<String> events = new CopyOnWriteArrayList<>();
        /** Whether it reads: if not, the send blocks until the close, or, if stubborn, the abort. */
        private volatile boolean reads = true;
        private volatile boolean stubborn = false;
        private volatile boolean fails = false;
        /**
         * As the library is: a frame stays in the transport until the peer reads it or the transport is shut. The close
         * does not take it out, and an interrupt ends the send only.
         */
        private volatile boolean holds = false;
        /** Ends a blocked send: the frame has left the transport. */
        private final CountDownLatch emptied = new CountDownLatch(1);
        /** A send which blocks has begun, and one has ended. */
        private final CountDownLatch sending = new CountDownLatch(1);
        private final CountDownLatch sendEnded = new CountDownLatch(1);
        private final AtomicBoolean interrupted = new AtomicBoolean(false);
        private volatile String reason = null;
        /** The close waits for this before it returns. */
        private volatile CountDownLatch closeGate = null;
        /** If set, the abort waits for the first before the transport is shut, and a blocked send for the second before it ends. */
        private final AtomicReference<CountDownLatch> abortGate = new AtomicReference<>();
        private final AtomicReference<CountDownLatch> sendGate = new AtomicReference<>();
        private final AtomicReference<Thread> closing = new AtomicReference<>();
        /** When it was last heard, for the heartbeat. */
        private volatile long heard = HEARD_UNSUPPORTED;
        /** The send waits for this before it returns. */
        private volatile CountDownLatch gate = null;
        /** Run once, when the hub next asks for the ID. */
        private volatile Runnable onId = null;
        private final CountDownLatch released = new CountDownLatch(1);
        private byte[] token = null;

        private void tell(final String text) {
            hub.receive(id, text);
            if (work != null) {
                work.drain();
            }
        }

        /** The AUTH frame of the connection's token, with the ref if one is given. */
        private void auth(final String ref) {
            tell("{\"type\":\"AUTH\"" + ((ref == null) ? "" : ",\"ref\":\"" + ref + "\"")
                    + ",\"token\":\"" + Base64.getEncoder().encodeToString(token) + "\"}");
        }

        private void release() {
            released.countDown();
        }

        /** From now on it does not read, and its transport holds what it is sent. */
        private void hold() {
            holds = true;
            reads = false;
        }

        /** It reads what its transport holds. */
        private void read() {
            emptied.countDown();
        }

        /** Waits until the hub has done all it does at the close: it does so on the thread of the close, or, if the peer closed, on the caller's. */
        private void awaitTheEndOfTheClose(final boolean byThePeer) throws InterruptedException {
            if (!byThePeer) {
                assertTrue(closed.await(WAIT_SECONDS, TimeUnit.SECONDS), "The connection was not closed.");
                assertTrue(closing.get().join(Duration.ofSeconds(WAIT_SECONDS)), "The close did not end.");
            }
        }

        private JsonObject expect(final String type) {
            for (;;) {
                final JsonObject frame = next();
                final String found = frame.getString("type");
                if (type.equals(found) || !("PRESENT".equals(found) || "ABSENT".equals(found))) {
                    assertEquals(type, found, frame.toString());
                    return frame;
                }
            }
        }

        /** The text of the next frame of the type, others (who came and went) passed over. */
        private String text(final String type) {
            for (;;) {
                final String text = nextText();
                if (text.contains("\"type\":\"" + type + "\"")) {
                    return text;
                }
            }
        }

        private String nextText() {
            final String text;
            try {
                text = frames.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            assertNotNull(text, "No frame came.");
            return text;
        }

        private JsonObject next() {
            final String text;
            try {
                text = frames.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            assertNotNull(text, "No frame came.");
            try (JsonReader reader = Json.createReader(new StringReader(text))) {
                return reader.readObject();
            }
        }

        @Override
        public String id() {
            final Runnable action = onId;
            if (action != null) {
                onId = null;
                action.run();
            }
            return id;
        }

        @Override
        public void send(final String part, final boolean last) {
            throw new UnsupportedOperationException("No answer of these tests is sent in parts.");
        }

        @Override
        public void send(final String text) throws IOException {
            final boolean block = !reads;
            frames.add(text);
            try {
                if (gate != null) {
                    awaitLatch(gate);
                }
                if (fails) {
                    released.await();
                    throw new IOException("The peer is gone.");
                }
                if (block && stubborn) {
                    // Not freed by an interrupt, as the stop of the sender gives one: only abort() frees it.
                    awaitUninterruptibly(aborted);
                    throw new IOException("The connection was aborted.");
                } else if (block) {
                    sending.countDown();
                    emptied.await();
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            } finally {
                if (block) {
                    if (sendGate.get() != null) {
                        awaitUninterruptibly(sendGate.get());
                    }
                    // The interrupt may come as the wait ends, and is then only a mark of the thread.
                    interrupted.compareAndSet(false, Thread.currentThread().isInterrupted());
                    sendEnded.countDown();
                }
            }
        }

        void lastHeardAt(final long nanos) {
            heard = nanos;
        }

        @Override
        public long lastHeard() {
            return heard;
        }

        @Override
        public SocketTransportGuard.Ping ping() {
            // A transport which holds a frame takes no ping.
            return SocketTransportGuard.Ping.UNWRITABLE;
        }

        @Override
        public void close(final int closeCode, final String text) {
            events.add("close");
            code.set(closeCode);
            reason = text;
            closes.incrementAndGet();
            closing.set(Thread.currentThread());
            if (!holds) {
                emptied.countDown();
            }
            closed.countDown();
            if (closeGate != null) {
                awaitLatch(closeGate);
            }
        }

        @Override
        public void abort() {
            events.add("abort");
            abortOnVirtualThread.set(Thread.currentThread().isVirtual());
            aborted.countDown();
            if (abortGate.get() != null) {
                awaitUninterruptibly(abortGate.get());
            }
            emptied.countDown();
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

        @Override
        public void execute(final Runnable task) {
            tasks.add(task);
        }

        /** Runs the tasks until none waits, also those which they give. */
        private void drain() {
            for (Runnable task = tasks.poll(); task != null; task = tasks.poll()) {
                task.run();
            }
        }
    }
}
