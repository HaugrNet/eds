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
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.SerializedEntityManager;
import net.haugr.eds.core.socket.SocketTransportGuard.Ping;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The heartbeat of the socket: the steps of the hub are called by the test, and the time is a counter of
 * nanoseconds which the test moves, so nothing waits. The wall clock of the hub is fixed and never moves: a
 * heartbeat which read it would never see time pass, and the tests would fail. The connections are in memory; the
 * hub and the features are the real ones, on the test database. In the test data member2 may write in circle1 and
 * member3 may read.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SocketHubHeartbeatTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 20;
    private static final long AUTH_MILLIS = 3_600_000;
    private static final long ORIGIN = 5_000_000_000_000L;
    private static final long QUIET = Heartbeat.QUIET_MILLIS;
    private static final long DEADLINE = Heartbeat.DEADLINE_MILLIS;

    private final AtomicInteger ids = new AtomicInteger();
    private final MovingNanos nanos = new MovingNanos();
    private final List<SocketHub> hubs = new ArrayList<>();
    private final AtomicReference<SocketHub> listening = new AtomicReference<>();
    private EntityManager shared = null;
    private FeatureBean features = null;
    private SocketHub hub = null;

    @BeforeEach
    void start() {
        shared = SerializedEntityManager.of(entityManager);
        features = new FeatureBean(shared, settings, event -> listening.get().featureChanged(event));
        use(hubWith(new Heartbeat(nanos, QUIET, DEADLINE)));
    }

    @AfterEach
    void stop() throws InterruptedException {
        for (final SocketHub stopped : hubs) {
            assertTrue(stopped.shutdownAndWait(TimeUnit.SECONDS.toMillis(WAIT_SECONDS)), "The hub's work has ended");
        }
    }

    private SocketHub hubWith(final Heartbeat heartbeat) {
        // The wall clock is fixed on purpose, see the class comment.
        return new SocketHub(features, 200, Clock.fixed(Instant.now(), ZoneOffset.UTC), AUTH_MILLIS, null, new Peers(),
                new SocketHub.Tuning(UnsentBudget.forHeap(Runtime.getRuntime().maxMemory()), heartbeat));
    }

    private void use(final SocketHub other) {
        hubs.add(other);
        hub = other;
        listening.set(other);
    }

    // =========================================================================
    // The ping
    // =========================================================================

    @Test
    void testAQuietConnectionIsPingedAtThirtySecondsAndNotEarlier() {
        final Beat beat = authenticated(MEMBER_2);
        nanos.advance(QUIET - 1);
        hub.heartbeat();
        assertEquals(0, beat.pings.get());
        nanos.advance(1);
        hub.heartbeat();
        assertEquals(1, beat.pings.get());
        assertEquals(1, hub.pingsSent());
        // The ping is outstanding: the next step neither pings again nor closes.
        nanos.advance(QUIET - 1);
        hub.heartbeat();
        assertEquals(1, beat.pings.get());
        assertEquals(0, beat.closes.get());
    }

    @Test
    void testAnyFrameAnswersThePingAndTheQuietStartsAgain() {
        final Beat beat = authenticated(MEMBER_2);
        nanos.advance(QUIET);
        hub.heartbeat();
        assertEquals(1, beat.pings.get());
        nanos.advance(DEADLINE - 1);
        // Anything which comes on the transport will do, here no pong but a frame of another kind.
        beat.speak();
        nanos.advance(QUIET - 1);
        hub.heartbeat();
        assertEquals(0, beat.closes.get());
        assertEquals(1, beat.pings.get());
        nanos.advance(1);
        hub.heartbeat();
        assertEquals(2, beat.pings.get());
        assertEquals(0, beat.closes.get());
    }

    @Test
    void testAFrameWhichTheHubReceivesIsAlsoAnAnswer() {
        // The transport of this connection stamps nothing after its open: only the hub sees what comes.
        final Beat beat = authenticated(MEMBER_2);
        nanos.advance(QUIET - 1);
        beat.tell(frame("JOIN"));
        beat.expect("JOINED");
        nanos.advance(QUIET - 1);
        hub.heartbeat();
        assertEquals(0, beat.pings.get());
        nanos.advance(1);
        hub.heartbeat();
        assertEquals(1, beat.pings.get());
    }

    // =========================================================================
    // The close
    // =========================================================================

    @Test
    void testAPingWhichIsNotAnsweredCloses() throws InterruptedException {
        final Beat watcher = authenticated(MEMBER_3);
        watcher.tell(frame("JOIN"));
        watcher.expect("JOINED");
        final Beat ghost = authenticated(MEMBER_2);
        ghost.tell(frame("JOIN"));
        ghost.expect("JOINED");
        watcher.expect("PRESENT");
        nanos.advance(QUIET);
        // The watcher answers, the ghost does not.
        watcher.speak();
        hub.heartbeat();
        assertEquals(1, ghost.pings.get());
        nanos.advance(DEADLINE - 1);
        watcher.speak();
        hub.heartbeat();
        assertEquals(0, ghost.closes.get());
        assertEquals(1, hub.placesTaken(MEMBER_2_ID));
        nanos.advance(1);
        watcher.speak();
        hub.heartbeat();
        hub.heartbeat();
        awaitTrue(() -> ghost.closes.get() == 1);
        assertEquals(SocketConnection.GOING_AWAY, ghost.code.get());
        assertEquals(0, hub.placesTaken(MEMBER_2_ID));
        assertEquals(1, hub.connections());
        assertEquals(MEMBER_2_ID, watcher.expect("ABSENT").getString("memberId"));
        assertTrue(ghost.aborted.await(WAIT_SECONDS, TimeUnit.SECONDS), "The transport is forced shut after the close timeout");
    }

    @Test
    void testAConnectionWhichIsBeingSentFramesIsNotClosedUntilTheyAreSent() {
        final Beat ghost = authenticated(MEMBER_2);
        ghost.tell(frame("JOIN"));
        ghost.expect("JOINED");
        nanos.advance(QUIET);
        hub.heartbeat();
        assertEquals(1, ghost.pings.get());
        // The transport takes the next frame slowly: the stone holds it, and the peer has not read what it needs to.
        ghost.gate = new CountDownLatch(1);
        final Beat watcher = authenticated(MEMBER_3);
        watcher.tell(frame("JOIN"));
        watcher.expect("JOINED");
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) > 0);
        nanos.advance(DEADLINE);
        hub.heartbeat();
        assertEquals(0, ghost.closes.get(), "it is busy with what it was sent");
        ghost.gate.countDown();
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) == 0);
        hub.heartbeat();
        awaitTrue(() -> ghost.closes.get() == 1);
    }

    @Test
    void testAQuietConnectionWhichAnswersIsPingedWithinOneAndAHalfQuietTimes() {
        final Beat beat = authenticated(MEMBER_2);
        final long step = Heartbeat.QUIET_MILLIS / 2;
        long lastPing = 0;
        long longest = 0;
        long now = 0;
        int pings = 0;
        for (int i = 0; i < 80; i++) {
            nanos.advance(step);
            now += step;
            final long before = hub.pingsSent();
            hub.heartbeat();
            if (hub.pingsSent() > before) {
                pings++;
                longest = Math.max(longest, now - lastPing);
                lastPing = now;
                // The answer comes a moment later than the ping was sent, as it does on a network.
                nanos.advance(5);
                beat.speak();
                now += 5;
            }
        }
        assertTrue(pings >= 25, "a ping at least every 45 seconds: " + pings);
        assertTrue(longest <= Heartbeat.QUIET_MILLIS * 3 / 2 + 5, "the longest gap was " + longest);
        assertEquals(0, beat.closes.get());
    }

    @Test
    void testTheStepIsShorterThanTheQuietTime() {
        assertEquals(Heartbeat.QUIET_MILLIS / 2, new Heartbeat(() -> 0, Heartbeat.QUIET_MILLIS, Heartbeat.DEADLINE_MILLIS).stepMillis());
    }

    @Test
    void testTheCloseCodeIsNotThePolicyViolationWhichEndsTheSessionOfRune() {
        assertEquals(1001, SocketConnection.GOING_AWAY);
        assertNotEquals(SocketConnection.POLICY_VIOLATION, SocketConnection.GOING_AWAY);
    }

    @Test
    void testAnUnwritableConnectionIsNeverPingedAndNotClosedBeforeTheStuckTime() {
        final Beat slow = authenticated(MEMBER_2);
        slow.result.set(Ping.UNWRITABLE);
        for (int i = 0; i < 12; i++) {
            nanos.advance(QUIET);
            hub.heartbeat();
        }
        assertEquals(0, hub.pingsSent());
        assertEquals(0, slow.closes.get());
        assertEquals(1, hub.connections());
        assertEquals(1, hub.placesTaken(MEMBER_2_ID));
        // When it takes a ping again it is pinged, and judged from that ping on.
        slow.result.set(Ping.SENT);
        hub.heartbeat();
        assertEquals(1, hub.pingsSent());
        nanos.advance(DEADLINE - 1);
        hub.heartbeat();
        assertEquals(0, slow.closes.get());
    }

    @Test
    void testAnUnwritableConnectionWhichHasSaidNothingForTenMinutesIsClosed() {
        final Beat gone = authenticated(MEMBER_2);
        gone.result.set(Ping.UNWRITABLE);
        final Beat speaks = authenticated(MEMBER_3);
        speaks.result.set(Ping.UNWRITABLE);
        final long step = QUIET / 2;
        for (long elapsed = step; elapsed < Heartbeat.STUCK_MILLIS; elapsed += step) {
            nanos.advance(step);
            // A frame now and then is enough to stay: the time counts from the last one.
            if ((elapsed % (4 * QUIET)) == 0) {
                speaks.speak();
            }
            hub.heartbeat();
        }
        assertEquals(0, gone.closes.get(), "not before ten minutes");
        nanos.advance(step);
        speaks.speak();
        hub.heartbeat();
        awaitTrue(() -> gone.closes.get() == 1);
        assertEquals(SocketConnection.GOING_AWAY, gone.code.get());
        assertEquals(0, hub.placesTaken(MEMBER_2_ID));
        assertEquals(0, speaks.closes.get());
        assertEquals(0, hub.pingsSent());
    }

    @Test
    void testAConnectionWhoseTransportFailsToPingIsClosedAfterTenMinutesOfSilenceButNotAtALateStep() {
        final Beat broken = authenticated(MEMBER_2);
        broken.result.set(Ping.FAILED);
        final long step = QUIET / 2;
        for (long elapsed = step; elapsed < Heartbeat.STUCK_MILLIS; elapsed += step) {
            nanos.advance(step);
            hub.heartbeat();
        }
        assertEquals(0, broken.closes.get());
        // The stone was stopped for longer than the deadline: nothing is closed at the step which comes late.
        nanos.advance(DEADLINE + 1);
        hub.heartbeat();
        assertEquals(0, broken.closes.get());
        nanos.advance(step);
        hub.heartbeat();
        awaitTrue(() -> broken.closes.get() == 1);
    }

    @Test
    void testAConnectionWhichIsBeingSentFramesIsClosedWhenItHasSaidNothingForTenMinutes() {
        final Beat ghost = authenticated(MEMBER_2);
        ghost.tell(frame("JOIN"));
        ghost.expect("JOINED");
        nanos.advance(QUIET);
        hub.heartbeat();
        assertEquals(1, ghost.pings.get());
        ghost.gate = new CountDownLatch(1);
        final Beat watcher = authenticated(MEMBER_3);
        watcher.tell(frame("JOIN"));
        watcher.expect("JOINED");
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) > 0);
        final long step = QUIET / 2;
        for (long elapsed = QUIET + step; elapsed < Heartbeat.STUCK_MILLIS; elapsed += step) {
            nanos.advance(step);
            hub.heartbeat();
        }
        assertEquals(0, ghost.closes.get(), "frames which it does not take are an excuse for a while");
        nanos.advance(step);
        hub.heartbeat();
        ghost.gate.countDown();
        awaitTrue(() -> ghost.closes.get() == 1);
    }

    @Test
    void testAPingWhichFailedIsNotRecordedAndTheConnectionIsNotClosed() {
        final Beat beat = authenticated(MEMBER_2);
        beat.result.set(Ping.FAILED);
        for (int i = 0; i < 10; i++) {
            nanos.advance(QUIET);
            hub.heartbeat();
        }
        assertEquals(10, beat.pings.get());
        assertEquals(0, hub.pingsSent());
        assertEquals(0, beat.closes.get());
        // The next step which succeeds starts the 60 seconds, not before.
        beat.result.set(Ping.SENT);
        hub.heartbeat();
        assertEquals(1, hub.pingsSent());
        nanos.advance(DEADLINE - 1);
        hub.heartbeat();
        assertEquals(0, beat.closes.get());
        nanos.advance(1);
        hub.heartbeat();
        awaitTrue(() -> beat.closes.get() == 1);
    }

    @Test
    void testAConnectionWhichCannotBePingedOrTimedIsNeverClosedForBeingQuiet() {
        final Beat cannotPing = authenticated(MEMBER_2);
        cannotPing.result.set(Ping.UNSUPPORTED);
        final Beat cannotTell = authenticated(MEMBER_3);
        cannotTell.timed = false;
        for (int i = 0; i < 24 * 60 * 2; i++) {
            nanos.advance(QUIET);
            hub.heartbeat();
        }
        assertEquals(0, cannotPing.closes.get());
        assertEquals(0, cannotTell.closes.get());
        assertEquals(0, cannotTell.pings.get());
        assertEquals(0, hub.pingsSent());
        assertEquals(2, hub.connections());
    }

    @Test
    void testAConnectionWhichThrowsDoesNotStopTheStepForTheOthers() {
        final Beat broken = authenticated(MEMBER_2);
        broken.throwing = true;
        final Beat sound = authenticated(MEMBER_3);
        nanos.advance(QUIET);
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            hub.heartbeat();
            assertEquals(1, broken.pings.get());
            assertEquals(1, sound.pings.get());
            assertEquals(1, log.warnings().size(), log.warnings().toString());
            assertTrue(log.warnings().getFirst().contains(broken.id), log.warnings().toString());
        }
        assertEquals(0, broken.closes.get());
    }

    @Test
    void testAStallOfTheClockClosesNothingWhichWasNotPingedAndUnansweredForItsOwnDeadline() {
        final Beat beat = authenticated(MEMBER_2);
        // The stone slept for 100 seconds (a pause, a suspended machine): every connection looks quiet for that long.
        nanos.advance(100_000);
        hub.heartbeat();
        hub.heartbeat();
        assertEquals(0, beat.closes.get());
        assertEquals(1, beat.pings.get());
        // The ping which the step sent is judged from its own time.
        nanos.advance(DEADLINE - 1);
        hub.heartbeat();
        assertEquals(0, beat.closes.get());
        nanos.advance(1);
        hub.heartbeat();
        awaitTrue(() -> beat.closes.get() == 1);
    }

    @Test
    void testAStopOfTheStoneBetweenAPingAndItsJudgementClosesNothingAtTheStepWhichComesAfterIt() {
        final Beat answers = authenticated(MEMBER_2);
        final Beat silent = authenticated(MEMBER_3);
        nanos.advance(QUIET);
        hub.heartbeat();
        assertEquals(1, answers.pings.get());
        // The stone stops for longer than the deadline: the answer is waiting to be read, which the next step does.
        nanos.advance(DEADLINE + 1);
        answers.speak();
        hub.heartbeat();
        assertEquals(0, answers.closes.get());
        assertEquals(0, silent.closes.get(), "not at the step which comes late, even one which did not answer");
        nanos.advance(QUIET / 2);
        answers.speak();
        hub.heartbeat();
        assertEquals(0, answers.closes.get());
        awaitTrue(() -> silent.closes.get() == 1);
    }

    @Test
    void testAConnectionBeforeItsAuthIsLeftToTheAuthTimeout() {
        final Beat early = new Beat();
        hub.open(early);
        for (int i = 0; i < 20; i++) {
            nanos.advance(QUIET);
            hub.heartbeat();
        }
        assertEquals(0, early.pings.get());
        assertEquals(0, early.closes.get());
        assertEquals(1, hub.connections());
        assertEquals(0, hub.pingsSent());
    }

    // =========================================================================
    // The warning of a proxy which swallows the pings
    // =========================================================================

    @Test
    void testOneWarningIsGivenWhenNoConnectionEverAnswersAPingAndAnotherAnHourLater() {
        final List<Beat> ghosts = List.of(authenticated(MEMBER_2), authenticated(MEMBER_2), authenticated(MEMBER_2));
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            nanos.advance(QUIET);
            hub.heartbeat();
            nanos.advance(DEADLINE);
            hub.heartbeat();
            awaitTrue(() -> ghosts.stream().allMatch(ghost -> ghost.closes.get() == 1));
            nanos.advance(Heartbeat.WARN_AFTER_MILLIS - DEADLINE - 1);
            hub.heartbeat();
            assertEquals(0, log.warnings().size(), "not before five minutes after the first ping");
            nanos.advance(1);
            hub.heartbeat();
            assertEquals(1, log.warnings().size(), log.warnings().toString());
            assertTrue(log.warnings().getFirst().contains("proxy"), log.warnings().toString());
            nanos.advance(Heartbeat.WARN_EVERY_MILLIS - 1);
            hub.heartbeat();
            assertEquals(1, log.warnings().size(), "once, then not for an hour");
            nanos.advance(1);
            hub.heartbeat();
            assertEquals(2, log.warnings().size());
        }
    }

    @Test
    void testNoWarningIsGivenWhenAConnectionSpokeAfterAPing() {
        final List<Beat> beats = List.of(authenticated(MEMBER_2), authenticated(MEMBER_2), authenticated(MEMBER_2));
        try (LogCapture log = LogCapture.of(SocketHub.class)) {
            nanos.advance(QUIET);
            hub.heartbeat();
            assertEquals(3, hub.pingsSent());
            beats.forEach(Beat::speak);
            hub.heartbeat();
            assertEquals(3, hub.pingsAnswered());
            // Past the time of the warning, with three pings sent and every one of them answered.
            for (int i = 0; i < 2 * Heartbeat.WARN_AFTER_MILLIS / QUIET; i++) {
                nanos.advance(QUIET);
                beats.forEach(Beat::speak);
                hub.heartbeat();
            }
            assertEquals(List.of(), log.warnings());
            assertEquals(0, beats.stream().mapToInt(beat -> beat.closes.get()).sum());
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static void awaitTrue(final BooleanSupplier condition) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < until, "The condition did not come true.");
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
    }

    private Beat authenticated(final String account) {
        final Beat beat = new Beat();
        hub.open(beat);
        beat.token = session(account);
        beat.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(beat.token) + "\"}");
        beat.expect("READY");
        return beat;
    }

    private static String frame(final String type) {
        return "{\"type\":\"" + type + "\",\"circleId\":\"" + CIRCLE_1_ID + "\"}";
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean(shared, settings).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    /** The nanoseconds which the heartbeat reads, moved by the test. */
    private static final class MovingNanos implements LongSupplier {

        private final AtomicLong now = new AtomicLong(ORIGIN);

        private void advance(final long millis) {
            now.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
        }

        @Override
        public long getAsLong() {
            return now.get();
        }
    }

    /** A connection in memory: it keeps what it is sent, says when it was last heard, and takes a ping as the test says. */
    private final class Beat implements SocketConnection {

        private final String id = "beat-" + ids.incrementAndGet();
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final AtomicInteger pings = new AtomicInteger();
        private final AtomicInteger closes = new AtomicInteger();
        private final AtomicInteger code = new AtomicInteger();
        private final CountDownLatch aborted = new CountDownLatch(1);
        private volatile CountDownLatch gate = null;
        private final AtomicReference<Ping> result = new AtomicReference<>(Ping.SENT);
        private final AtomicLong heard = new AtomicLong(nanos.getAsLong());
        private volatile boolean timed = true;
        private volatile boolean throwing = false;
        private byte[] token = null;

        /** A frame of any kind came on the transport. */
        private void speak() {
            heard.set(nanos.getAsLong());
        }

        private void tell(final String text) {
            hub.receive(id, text);
        }

        /** The next frame of the type; presence frames of others are passed over unless that is what is asked for. */
        private JsonObject expect(final String type) {
            for (;;) {
                final String text;
                try {
                    text = frames.poll(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                assertNotNull(text, "No frame came, wanted " + type);
                try (JsonReader reader = Json.createReader(new StringReader(text))) {
                    final JsonObject object = reader.readObject();
                    if (type.equals(object.getString("type"))) {
                        return object;
                    }
                }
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
        public void send(final String text) throws IOException {
            final CountDownLatch held = gate;
            if (held != null) {
                try {
                    held.await(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            frames.add(text);
        }

        @Override
        public void close(final int closeCode, final String text) {
            code.set(closeCode);
            closes.incrementAndGet();
        }

        @Override
        public void abort() {
            aborted.countDown();
        }

        @Override
        public long lastHeard() {
            return timed ? heard.get() : HEARD_UNSUPPORTED;
        }

        @Override
        public Ping ping() {
            pings.incrementAndGet();
            if (throwing) {
                throw new IllegalStateException("The transport broke.");
            }
            return result.get();
        }
    }
}
