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
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.SocketFrameType;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.dtos.SocketFrame;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.SerializedEntityManager;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.LargeContent;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The answers of the socket with large content: the places they take while the content is loaded, how they are sent in parts, what
 * they count while they wait, and what happens when the connection ends in the middle of one.</p>
 *
 * <p>The connections are in memory, and the entries are made here, not read: what is large asks for a place as the managers do. The
 * inline limit is set so high that the stone has two places, and a Member one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SocketHubPageTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 20;
    private static final long LARGE = 256L * 1024;
    private static final long INLINE_LIMIT = 1L << 32;
    private static final int PLACES_OF_THE_STONE = 2;
    private static final int ENTRIES = 4;
    private static final String FAST = """
            {"feature": "fast", "version": 1, "signals": 0, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";
    /** What an entry of the pages has: Base64, as the stone gives it. */
    private static final String CONTENT = "QUJD".repeat(65_536);
    /** Outside Latin-1, and characters of two halves. */
    private static final String NAME = "\u0142\uD83D\uDE00".repeat(200);

    private final AtomicInteger ids = new AtomicInteger();
    private final AtomicLong nanos = new AtomicLong(5_000_000_000_000L);
    private final AtomicInteger loading = new AtomicInteger();
    private final AtomicInteger mostLoading = new AtomicInteger();
    private final AtomicReference<CountDownLatch> loadingGate = new AtomicReference<>(new CountDownLatch(0));
    private final AtomicBoolean small = new AtomicBoolean(false);
    /** How many characters the content has; 0 for {@link #CONTENT}. */
    private final AtomicLong huge = new AtomicLong(0);
    private final AtomicInteger removed = new AtomicInteger(1);
    private final AtomicReference<String> writtenName = new AtomicReference<>(NAME);
    private EntityManager shared = null;
    private FeatureBean features = null;
    private SocketHub hub = null;

    @BeforeEach
    void start() {
        shared = SerializedEntityManager.of(entityManager);
        features = new MadeEntries();
        hub = hub(60_000);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "fast", FAST).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "fast", FeatureState.ON).isOk());
    }

    private SocketHub hub(final long closeTimeoutMillis) {
        return new SocketHub(features, closeTimeoutMillis, Clock.fixed(Instant.now(), ZoneOffset.UTC), 3_600_000, null, new Peers(),
                new SocketHub.Tuning(new UnsentBudget(SocketHub.MAX_PENDING_SENT * 4, SocketHub.MAX_PENDING_SENT * 2),
                        new Heartbeat(nanos::get, Heartbeat.QUIET_MILLIS, Heartbeat.DEADLINE_MILLIS)));
    }

    @AfterEach
    void stop() throws InterruptedException {
        loadingGate.get().countDown();
        assertTrue(hub.shutdownAndWait(TimeUnit.SECONDS.toMillis(WAIT_SECONDS)), "The hub's work has ended");
        assertFalse(hub.unsentUnderflowed());
        assertEquals(0, StreamLimit.CONTENT.running(), "a place was not given back");
    }

    /** The features, which make the entries they are asked for: as the managers they ask for a place before they load what is large. */
    private final class MadeEntries extends FeatureBean {

        private MadeEntries() {
            super(shared, settings);
        }

        @Override
        public long inlineLimit() {
            return INLINE_LIMIT;
        }

        @Override
        public EntryResponse entries(final byte[] token, final String circleId, final String feature, final EntryQuery query, final ContentGate gate,
                                     final Consumer<EntryResponse> check) {
            final EntryResponse page = load(token, ENTRIES, gate);
            check.accept(page);
            return page;
        }

        @Override
        public EntryResponse entry(final byte[] token, final String circleId, final String feature, final String entryId, final ContentGate gate) {
            return load(token, 1, gate);
        }

        @Override
        public EntryResponse changeEntry(final byte[] token, final String circleId, final String feature, final String entryId, final EntryRequest request) {
            return written(1, contentNow());
        }

        @Override
        public EntryResponse closeEntry(final byte[] token, final String circleId, final String feature, final String entryId, final Boolean closed) {
            return written(1, contentNow());
        }

        @Override
        public EntryResponse removeEntry(final byte[] token, final String circleId, final String feature, final String entryId) {
            return written(removed.get(), null);
        }

        private EntryResponse written(final int count, final String content) {
            final EntryResponse response = new EntryResponse("Written.");
            response.setEntries(made(count, content));
            response.getEntries().forEach(entry -> entry.setName(writtenName.get()));
            return response;
        }

        private EntryResponse load(final byte[] token, final int count, final ContentGate gate) {
            if (!small.get()) {
                gate.loading(numberOf(identify(token).memberId()), 2 * LARGE);
                // It has grown meanwhile: the place is kept.
                gate.loading(1, 3 * LARGE);
                mostLoading.accumulateAndGet(loading.incrementAndGet(), Math::max);
                awaitLatch(loadingGate.get());
                loading.decrementAndGet();
            }
            final EntryResponse response = new EntryResponse();
            response.setEntries(made(count, contentNow()));
            return response;
        }
    }

    private String contentNow() {
        final String large = (huge.get() > 0) ? "QUJD".repeat((int) (huge.get() / 4)) : CONTENT;

        return small.get() ? "QUJD" : large;
    }

    private static List<Entry> made(final int count, final String content) {
        final List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            final Entry entry = new Entry();
            entry.setEntryId("8e9c7a10-6f0b-4d1e-9a51-3c2f4b6d7e8" + i);
            entry.setName(NAME);
            entry.setContent(content);
            entries.add(entry);
        }
        return entries;
    }

    // =========================================================================
    // The places
    // =========================================================================

    @Test
    void testAMemberLoadsNoMorePagesAtOnceThanHeHasPlaces() {
        assertPlaces("LIST", "\"feature\":\"fast\"", "ENTRIES");
    }

    @Test
    void testAMemberLoadsNoMoreLargeEntriesAtOnceThanHeHasPlaces() {
        assertPlaces("GET", "\"feature\":\"fast\",\"entryId\":\"8e9c7a10-6f0b-4d1e-9a51-3c2f4b6d7e81\"", "DONE");
    }

    private void assertPlaces(final String type, final String fields, final String answer) {
        final List<Peer> peers = allOf(MEMBER_2);
        loadingGate.set(new CountDownLatch(1));
        for (final Peer peer : peers) {
            peer.tell(frame(type, fields + ",\"ref\":\"" + peer.id + "\""));
        }
        // All but the one who loads are told, and none of them is closed.
        awaitTrue(() -> peers.stream().filter(peer -> !peer.frames.isEmpty()).count() == peers.size() - 1);
        final List<Peer> busy = peers.stream().filter(peer -> !peer.frames.isEmpty()).toList();
        for (final Peer peer : busy) {
            final JsonObject refused = peer.next();
            assertEquals("ERROR", refused.getString("type"));
            assertEquals(peer.id, refused.getString("ref"));
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), refused.getInt("returnCode"));
        }
        assertEquals(1, StreamLimit.CONTENT.running());
        loadingGate.get().countDown();
        awaitTrue(() -> StreamLimit.CONTENT.running() == 0);

        for (final Peer peer : busy) {
            peer.tell(frame(type, fields));
            assertEquals(answer, peer.next().getString("type"));
        }
        assertEquals(1, mostLoading.get());
        peers.forEach(peer -> assertEquals(List.of(), peer.events));
    }

    @Test
    void testTheAnswersOverRestAndOverTheSocketTakeTheSamePlaces() {
        final Peer first = joined(MEMBER_2);
        final Peer other = joined(MEMBER_3);
        final StreamLimit.Place rest = LargeContent.take(numberOf(MEMBER_2_ID), null, INLINE_LIMIT);
        try {
            first.tell(frame("LIST", "\"feature\":\"fast\""));
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), first.next().getInt("returnCode"));
            other.tell(frame("LIST", "\"feature\":\"fast\""));
            assertEquals("ENTRIES", other.next().getString("type"));
        } finally {
            rest.release();
        }
    }

    /** The source of a connection holds two places, one over REST and one over the socket, so another source gets the one which can go. */
    @Test
    void testAPlaceIsCountedForTheSourceOfTheConnection() {
        final Peer first = joined(session(MEMBER_2), "203.0.113.10");
        final Peer other = joined(session(MEMBER_3), "203.0.113.20");
        final AtomicInteger ended = new AtomicInteger();
        final StreamLimit.Place rest = LargeContent.take(100, "203.0.113.10", INLINE_LIMIT);
        rest.loaded(LARGE, ended::incrementAndGet);
        loadingGate.set(new CountDownLatch(1));
        try {
            first.tell(frame("LIST", "\"feature\":\"fast\""));
            awaitTrue(() -> loading.get() == 1);
            other.tell(frame("LIST", "\"feature\":\"fast\""));
            awaitTrue(() -> (loading.get() == PLACES_OF_THE_STONE) || !other.frames.isEmpty());
            assertEquals(PLACES_OF_THE_STONE, loading.get());
            assertEquals(1, ended.get());
        } finally {
            loadingGate.get().countDown();
            rest.release();
        }
        assertEquals("ENTRIES", first.next().getString("type"));
        assertEquals("ENTRIES", other.next().getString("type"));
    }

    @Test
    void testASmallPageNeedsNoPlaceAndIsOneFrame() {
        final Peer peer = joined(MEMBER_2);
        small.set(true);
        final List<StreamLimit.Place> all = new ArrayList<>();
        for (int i = 0; i < PLACES_OF_THE_STONE; i++) {
            all.add(LargeContent.take(100L + i, null, INLINE_LIMIT));
        }
        try {
            peer.tell(frame("LIST", "\"feature\":\"fast\""));
            assertEquals(ENTRIES, peer.next().getJsonArray("entries").size());
            assertEquals(List.of(), peer.parts);
        } finally {
            all.forEach(StreamLimit.Place::release);
        }
    }

    /** Its content alone is as much as the connection may hold, so with its name it is more. */
    @Test
    void testAnEntryWhichIsMoreThanTheConnectionMayHoldIsRefusedAndTheConnectionStays() {
        final Peer peer = joined(MEMBER_2);
        final String entry = "\"feature\":\"fast\",\"entryId\":\"8e9c7a10-6f0b-4d1e-9a51-3c2f4b6d7e81\"";
        huge.set(SocketHub.MAX_PENDING_SENT);
        peer.tell(frame("GET", entry + ",\"ref\":\"huge\""));
        awaitTrue(() -> !peer.frames.isEmpty() || !peer.events.isEmpty());

        assertEquals(List.of(), peer.events);
        final JsonObject refused = peer.next();
        assertEquals("ERROR", refused.getString("type"));
        assertEquals("huge", refused.getString("ref"));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), refused.getInt("returnCode"));
        assertEquals("The entry is too large for this connection; read it with GET /circles/{circleId}/features/{feature}/entries/{entryId}.",
                refused.getString("returnMessage"));
        assertEquals(0, hub.unsentHeld());

        huge.set(0);
        peer.tell(frame("GET", entry + ",\"ref\":\"large\""));
        assertEquals("large", peer.next().getString("ref"));
        assertEquals(List.of(), peer.events);
    }

    /** The name is outside Latin-1, so half of what the connection may hold is all of it: the write is done, and is answered without its content. */
    @ParameterizedTest
    @ValueSource(strings = { "\"type\":\"CLOSE\",\"closed\":true", "\"type\":\"CHANGE\",\"name\":\"other\"" })
    void testTheAnswerToAWriteWhichIsMoreThanTheConnectionMayHoldLeavesTheContentOut(final String write) {
        final Peer peer = joined(MEMBER_2);
        huge.set(SocketHub.MAX_PENDING_SENT / 2);
        final JsonObject done = answerTo(peer, write);

        final JsonObject entry = done.getJsonArray("entries").getJsonObject(0);
        assertEquals(NAME, entry.getString("name"));
        assertFalse(entry.containsKey("content"));

        // What fits is told with its content: the same one, if a character takes one byte and not two, and a smaller one.
        writtenName.set("In Latin-1");
        tellWrite(peer, write);
        assertTrue(peer.nextText().length() > huge.get(), "it has its content; it is too long for the reader of this test");
        writtenName.set(NAME);
        huge.set(0);
        assertEquals(CONTENT, answerTo(peer, write).getJsonArray("entries").getJsonObject(0).getString("content"));
        assertEquals(List.of(), peer.events);
    }

    @Test
    void testTheAnswerToARemovalOfTooManyHasNoEntries() {
        final Peer peer = joined(MEMBER_2);
        removed.set(30_000);
        assertFalse(answerTo(peer, "\"type\":\"REMOVE\"").containsKey("entries"));

        removed.set(2);
        assertEquals(2, answerTo(peer, "\"type\":\"REMOVE\"").getJsonArray("entries").size());
        assertEquals(List.of(), peer.events);
    }

    private static void tellWrite(final Peer peer, final String write) {
        peer.tell("{" + write + ",\"circleId\":\"" + CIRCLE_1_ID + "\",\"feature\":\"fast\",\"entryId\":\"8e9c7a10-6f0b-4d1e-9a51-3c2f4b6d7e81\"}");
    }

    private static JsonObject answerTo(final Peer peer, final String write) {
        tellWrite(peer, write);
        awaitTrue(() -> !peer.frames.isEmpty() || !peer.events.isEmpty());
        assertEquals(List.of(), peer.events);
        final JsonObject answer = peer.next();
        assertEquals("DONE", answer.getString("type"));

        return answer;
    }

    // =========================================================================
    // The parts
    // =========================================================================

    @Test
    void testALargePageIsSentInPartsWhichAreTheTextOfTheFrame() {
        final Peer peer = joined(MEMBER_2);
        peer.tell(frame("LIST", "\"feature\":\"fast\",\"ref\":\"7\""));
        final String text = peer.nextText();

        final SocketFrame whole = new SocketFrame(SocketFrameType.ENTRIES);
        whole.setRef("7");
        whole.setCircleId(CIRCLE_1_ID);
        whole.setFeature("fast");
        whole.setEntries(made(ENTRIES, CONTENT));
        assertEquals(SocketCodec.write(whole), text);
        assertTrue(peer.parts.size() >= text.length() / PartWriter.PART_CHARACTERS);
        peer.parts.forEach(part -> assertTrue(part.length() <= PartWriter.PART_CHARACTERS));
        assertEquals(1, peer.lasts.get());
    }

    @Test
    void testWhatIsQueuedWhileAPageIsSentWaitsBehindIt() {
        final Peer peer = joined(MEMBER_2);
        final CountDownLatch gate = peer.holdAt(3);
        peer.tell(frame("LIST", "\"feature\":\"fast\",\"ref\":\"page\""));
        awaitTrue(() -> peer.parts.size() == 3);
        small.set(true);
        peer.tell(frame("LIST", "\"feature\":\"fast\",\"ref\":\"behind\""));
        // It is queued: more is counted than the page.
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) > pageCount(ENTRIES));
        assertEquals(3, peer.parts.size());
        gate.countDown();

        assertEquals("page", peer.next().getString("ref"));
        assertEquals("behind", peer.next().getString("ref"));
    }

    @Test
    void testAPageWhichWaitsHoldsNoPlaceAndCountsItsCharactersOnce() {
        final Peer peer = joined(MEMBER_2);
        final CountDownLatch gate = peer.holdAt(1);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> !peer.parts.isEmpty());

        awaitTrue(() -> StreamLimit.CONTENT.running() == 0);
        // The names are outside Latin-1, the contents are not.
        assertEquals(pageCount(ENTRIES), hub.unsentOf(MEMBER_2_ID));
        gate.countDown();
        assertEquals("ENTRIES", peer.next().getString("type"));
        awaitTrue(() -> hub.unsentHeld() == 0);
    }

    @Test
    void testATextCountsTwoForEachCharacterIfOneIsOutsideLatin1() {
        assertEquals(4, SocketHub.cost("abc\u00FF"));
        assertEquals(8, SocketHub.cost("abc\u0100"));
        assertEquals(0, SocketHub.cost(""));

        final Peer peer = joined(MEMBER_2);
        small.set(true);
        final CountDownLatch gate = peer.holdAtText();
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> !peer.frames.isEmpty());
        assertEquals(2L * peer.frames.element().length(), hub.unsentOf(MEMBER_2_ID));
        gate.countDown();
        awaitTrue(() -> hub.unsentHeld() == 0);
    }

    /**
     * The characters of a text are looked at once, however many connections are told it: otherwise telling 16 of them takes the time
     * of 16 looks. The time is that of the processor for this thread, the least of 20 rounds, and of more on a busy computer.
     */
    @Test
    void testATextWhichIsToldToManyIsLookedAtOnce() {
        final List<Peer> told = allOf(MEMBER_2);
        final String text = "x".repeat(2 * 1024 * 1024);
        final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        final long most = told.size() / 2;
        long look = Long.MAX_VALUE;
        long tell = Long.MAX_VALUE;
        for (int round = 0; (round < 20) || ((round < 200) && (tell >= most * look)); round++) {
            final long start = threads.getCurrentThreadCpuTime();
            assertEquals(text.length(), SocketHub.cost(text));
            final long between = threads.getCurrentThreadCpuTime();
            hub.tellJoined(CIRCLE_1_ID, text, null);
            tell = Math.min(tell, threads.getCurrentThreadCpuTime() - between);
            look = Math.min(look, between - start);
            told.forEach(peer -> assertEquals(text.length(), peer.nextText().length()));
            awaitTrue(() -> hub.unsentHeld() == 0);
        }

        assertTrue(tell < most * look, "Telling " + told.size() + " took " + tell + " ns, one look " + look + " ns.");
    }

    // =========================================================================
    // The connection ends in the middle of a page
    // =========================================================================

    @Test
    void testAPageStopsWhenTheConnectionIsClosedAndTheClientGetsTheCode() {
        final Peer peer = joined(MEMBER_2);
        final CountDownLatch gate = peer.holdAt(3);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> peer.parts.size() == 3);
        hub.tooBig(peer.id);
        awaitTrue(() -> !peer.events.isEmpty());
        gate.countDown();

        awaitTrue(() -> (hub.unsentHeld() == 0) && (hub.membersKept() == 0));
        assertEquals(3, peer.parts.size(), "nothing is sent behind the Close frame");
        assertEquals(0, peer.lasts.get());
        // Not forced shut: the Close frame may still wait in the transport.
        assertEquals(List.of("close " + SocketConnection.MESSAGE_TOO_BIG), peer.events);
    }

    @Test
    void testAPageWhosePartFailsShutsTheTransport() {
        assertShutAfter(new IOException("The transport broke."));
    }

    @Test
    void testAPageWhichFailsWithAnErrorShutsTheTransport() {
        assertShutAfter(new AssertionError("As a lack of memory, an Error ends the page."));
    }

    /** The transport is shut before the library tells that the connection is closed: only then the Member is absent. */
    @Test
    void testAMemberWhosePageFailsIsToldAsAbsentOnceTheConnectionIsClosed() {
        hub.shutdown();
        hub = hub(100);
        final Peer watcher = joined(MEMBER_3);
        final Peer reader = joined(MEMBER_2);
        reader.tell(frame("JOIN", "\"unseen\":false"));
        assertEquals("JOINED", reader.next().getString("type"));
        assertEquals("PRESENT", watcher.next().getString("type"));
        reader.failure.set(new IOException("The transport broke."));
        reader.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> reader.events.contains("abort") && (hub.unsentHeld() == 0) && (StreamLimit.CONTENT.running() == 0));
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(200));
        assertTrue(watcher.frames.isEmpty());

        hub.closed(reader.id);
        final JsonObject gone = watcher.next();
        assertEquals(List.of("ABSENT", MEMBER_2_ID), List.of(gone.getString("type"), gone.getString("memberId")));
        // Nothing of it is kept once the grace of a close is over.
        awaitTrue(() -> hub.endingConnections() == 0);
    }

    /** The transport is shut on a thread of its own: until it is, nothing may follow the page which was cut. */
    @Test
    void testNothingFollowsAPageWhichWasCutUntilTheTransportIsShut() {
        final Peer peer = joined(MEMBER_2);
        final CountDownLatch shut = new CountDownLatch(1);
        peer.shutGate.set(shut);
        peer.failure.set(new IOException("The transport broke."));
        final CountDownLatch gate = peer.holdAt(3);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> peer.parts.size() == 3);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) == 2 * pageCount(ENTRIES));
        small.set(true);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> hub.unsentOf(MEMBER_2_ID) > 2 * pageCount(ENTRIES));
        gate.countDown();

        // The transport is still open, and both frames behind the page have had their turn.
        awaitTrue(() -> hub.unsentHeld() == 0);
        assertEquals(3, peer.parts.size());
        assertEquals(0, peer.lasts.get());
        assertTrue(peer.frames.isEmpty());
        shut.countDown();
        awaitTrue(() -> peer.events.equals(List.of("abort")));
        hub.closed(peer.id);
    }

    private void assertShutAfter(final Throwable failure) {
        final Peer peer = joined(MEMBER_2);
        peer.failure.set(failure);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));

        awaitTrue(() -> peer.events.contains("abort"));
        assertEquals(3, peer.parts.size());
        assertEquals(0, peer.lasts.get(), "a message which was cut must not look like a whole one");
        assertEquals(List.of("abort"), peer.events);
        awaitTrue(() -> hub.unsentHeld() == 0);
        // The thread which queued the page gives its place back, and may do so after the page has ended.
        awaitTrue(() -> StreamLimit.CONTENT.running() == 0);
        // As the library tells when its channel is closed.
        hub.closed(peer.id);
        assertEquals(0, hub.placesTaken(MEMBER_2_ID));
    }

    // =========================================================================
    // The heartbeat
    // =========================================================================

    @Test
    void testAReaderWhichAnswersThePingsGetsAPageWhichTakesLongerThanTenMinutes() {
        final Peer peer = joined(MEMBER_2);
        final CountDownLatch gate = peer.holdAt(3);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> peer.parts.size() == 3);
        for (long passed = 0; passed < 2 * Heartbeat.STUCK_MILLIS; passed += Heartbeat.QUIET_MILLIS) {
            step(Heartbeat.QUIET_MILLIS);
            peer.heard.set(nanos.incrementAndGet());
        }
        assertTrue(peer.pings.get() > 20, "pinged while the page is under way: " + peer.pings.get());
        gate.countDown();
        assertEquals("ENTRIES", peer.next().getString("type"));
        assertEquals(List.of(), peer.events);
    }

    @Test
    void testAReaderWhichAnswersNoPingIsClosedAfterTenMinutesAndNotBefore() {
        final Peer peer = joined(MEMBER_2);
        final CountDownLatch gate = peer.holdAt(3);
        peer.tell(frame("LIST", "\"feature\":\"fast\""));
        awaitTrue(() -> peer.parts.size() == 3);
        for (long passed = Heartbeat.QUIET_MILLIS; passed < Heartbeat.STUCK_MILLIS; passed += Heartbeat.QUIET_MILLIS) {
            step(Heartbeat.QUIET_MILLIS);
        }
        assertEquals(1, peer.pings.get());
        assertEquals(1, hub.connections());
        step(Heartbeat.QUIET_MILLIS);
        assertEquals(0, hub.connections());
        awaitTrue(() -> peer.events.equals(List.of("close " + SocketConnection.GOING_AWAY)));
        gate.countDown();
        awaitTrue(() -> hub.unsentHeld() == 0);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void step(final long millis) {
        nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
        hub.heartbeat();
    }

    private static long pageCount(final int entries) {
        return entries * (CONTENT.length() + NAME.length() + SocketHub.ENTRY_FRAME_OVERHEAD);
    }

    /** A number of a Member for the places, which know him by one. */
    private static long numberOf(final String memberId) {
        return memberId.hashCode();
    }

    private static void awaitLatch(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void awaitTrue(final BooleanSupplier condition) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < until, "The condition did not come true.");
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
    }

    /** All connections which a Member may have, with one Session, as he may have fewer of those. */
    private List<Peer> allOf(final String account) {
        final byte[] token = session(account);
        final List<Peer> peers = new ArrayList<>();
        for (int i = 0; i < SocketHub.MAX_CONNECTIONS_PER_MEMBER; i++) {
            peers.add(joined(token, null));
        }
        return peers;
    }

    private Peer joined(final String account) {
        return joined(session(account), null);
    }

    private Peer joined(final byte[] token, final String source) {
        final Peer peer = new Peer(source);
        hub.open(peer);
        peer.tell("{\"type\":\"AUTH\",\"token\":\"" + Base64.getEncoder().encodeToString(token) + "\"}");
        assertEquals("READY", peer.next().getString("type"));
        // Unseen, so the others are not told of it.
        peer.tell(frame("JOIN", "\"unseen\":true"));
        assertEquals("JOINED", peer.next().getString("type"));
        awaitTrue(() -> hub.unsentHeld() == 0);
        return peer;
    }

    private static String frame(final String type, final String fields) {
        return "{\"type\":\"" + type + "\",\"circleId\":\"" + CIRCLE_1_ID + "\"," + fields + "}";
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean(shared, settings).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    /** A connection in memory, which keeps what it is sent, and puts the parts of a message together as a client does. */
    private final class Peer implements SocketConnection {

        private final String id = "peer-" + ids.incrementAndGet();
        private final String source;
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final List<String> parts = new CopyOnWriteArrayList<>();
        private final AtomicInteger lasts = new AtomicInteger();
        private final List<String> events = new CopyOnWriteArrayList<>();
        private final AtomicInteger pings = new AtomicInteger();
        private final AtomicLong heard = new AtomicLong(nanos.get());
        private final AtomicReference<CountDownLatch> shutGate = new AtomicReference<>(new CountDownLatch(0));
        /** Thrown at the third part. */
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicInteger heldPart = new AtomicInteger();
        private final AtomicBoolean textHeld = new AtomicBoolean(false);
        private final CountDownLatch gate = new CountDownLatch(1);

        private Peer(final String source) {
            this.source = source;
        }

        private void tell(final String text) {
            hub.receive(id, text);
        }

        /** The sending of this part waits until the latch is opened. */
        private CountDownLatch holdAt(final int part) {
            heldPart.set(part);
            return gate;
        }

        private CountDownLatch holdAtText() {
            textHeld.set(true);
            return gate;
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
            try (JsonReader reader = Json.createReader(new StringReader(nextText()))) {
                return reader.readObject();
            }
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String source() {
            return source;
        }

        @Override
        public void send(final String text) {
            frames.add(text);
            if (textHeld.get()) {
                awaitLatch(gate);
            }
        }

        @Override
        public void send(final String part, final boolean last) throws IOException {
            parts.add(part);
            if (parts.size() == heldPart.get()) {
                awaitLatch(gate);
            }
            if ((parts.size() == 3) && (failure.get() instanceof IOException broken)) {
                throw broken;
            } else if ((parts.size() == 3) && (failure.get() instanceof Error error)) {
                throw error;
            } else if (last) {
                lasts.incrementAndGet();
                frames.add(String.join("", parts));
            }
        }

        @Override
        public long lastHeard() {
            return heard.get();
        }

        @Override
        public SocketTransportGuard.Ping ping() {
            pings.incrementAndGet();
            return SocketTransportGuard.Ping.SENT;
        }

        @Override
        public void close(final int code, final String reason) {
            events.add("close " + code);
        }

        @Override
        public void abort() {
            awaitLatch(shutGate.get());
            events.add("abort");
        }
    }
}
