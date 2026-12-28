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
package net.haugr.eds.quarkus;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import io.vertx.ext.web.RoutingContext;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.LargeContent;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The places of the large answers ({@link AnswerPlaces}) in the running stone, which has eight workers here: clients which do not
 * read their answers get some of them and never all, only a read is refused, and every place comes back. A list is made large by a
 * filter of the tests ({@link SizedAnswerFilter}); the content of an entry is large as it is stored.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(EdsLargeAnswerTest.EightWorkers.class)
final class EdsAnswerPlacesTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("answer places member tkvfr.wzupb-48c17.6md2q_5x");
    private static final int LARGE = 4_000_000;
    private static final int LARGEST_WITHOUT_A_PLACE = 48 * 1024;
    // The entries without their content.
    private static final String SMALL = "?content=false";
    private static final int WORKERS = 8;
    // More than a worker writes without a place.
    private static final int LARGE_LIST = 60_000;
    private static final int SETTINGS = 140;
    private static final String OK = "HTTP/1.1 200";
    private static final String BUSY = "HTTP/1.1 503";
    private static final long NOBODY = -1;
    private static final long HOUR = 3600;

    @TestHTTPResource("/")
    URL plain;

    @TestHTTPResource(value = "/", tls = true)
    URL secure;

    @Inject
    AnswerPlaces places;

    @BeforeEach
    void start() {
        RestAssured.basePath = Constants.REST_API;
        assertNoPlaceIsTaken();
    }

    @AfterEach
    void everyPlaceIsGivenBack() {
        places.places(32, 6);
        LargeContent.install(AnswerPlaces::contentGate);
        assertNoPlaceIsTaken();
    }

    @Test
    void testAMemberWhoReadsNoAnswerHoldsHisShareOfTheWorkersAndNoMore() throws IOException, GeneralSecurityException {
        places.places(6, 3);
        try (EntryRoom room = new EntryRoom("places-reader", "placesa");
             EntryRoom other = new EntryRoom("places-other", "placesb");
             UnreadAnswers unread = new UnreadAnswers(plain)) {
            for (int i = 0; i < (WORKERS + 4); i++) {
                unread.send(list(plain, room, LARGE, ""));
            }

            assertEquals(3, StreamLimit.ANSWERS.running());
            BodyTestSupport.waitFor(() -> UnreadAnswers.waitingWorkers() <= 3);
            // Whoever is refused is told so, with the status of the code, and is asked to try again.
            sized(room, LARGE).then().statusCode(503)
                    .body("returnCode", equalTo(ReturnCode.SERVICE_BUSY.getCode()))
                    .body("returnMessage", equalTo("You have as many large answers under way as are allowed at once, try again shortly."));
            room.request().header(SizedAnswerFilter.HEADER, LARGE).when().head(room.entries() + SMALL).then().statusCode(503);
            // What is small needs no place, and another Member has places of his own.
            sized(room, LARGEST_WITHOUT_A_PLACE).then().statusCode(200);
            assertEquals(LARGE, sized(other, LARGE).then().statusCode(200).extract().asByteArray().length);
            assertLoginWorks(other);
            for (int i = 0; i < (WORKERS + 4); i++) {
                assertEquals((i < 3) ? OK : BUSY, unread.status(i), "answer " + i);
            }
        }
    }

    /**
     * The place of an answer which nobody reads goes to a Member who holds fewer: the connection is closed, which wakes the worker,
     * and the request which waits on it never begins.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testAPlaceWhichGoesToSomebodyElseEndsTheAnswerAndFreesItsWorker(final boolean tls) throws IOException, GeneralSecurityException {
        places.places(2, 2);
        final URL stone = tls ? secure : plain;
        try (EntryRoom room = new EntryRoom("places-holder", "placesc");
             EntryRoom other = new EntryRoom("places-asker", "placesd");
             UnreadAnswers unread = new UnreadAnswers(stone)) {
            final String id = note(room, EntryRoom.content(10));
            unread.send(list(stone, room, LARGE, ""));
            unread.send(list(stone, room, LARGE, ""));
            assertEquals(2, StreamLimit.ANSWERS.running());
            unread.write(0, rename(stone, room, id));

            assertEquals(LARGE, sized(other, LARGE).then().statusCode(200).extract().asByteArray().length);

            assertCut(unread, room, StreamLimit.ANSWERS);
        }
    }

    /**
     * A worker is done with an answer nobody reads if the thread of the connection is slower than it: the answer then lies in the
     * memory of the stone. It keeps its place, also over a garbage collection, and its connection is closed when the place goes.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testAnAnswerWhoseWorkerIsDoneKeepsItsPlaceUntilItIsSent(final boolean tls) throws IOException, GeneralSecurityException {
        places.places(2, 2);
        final URL stone = tls ? secure : plain;
        final String slow = HoldingResponseFilter.HOLD_CONNECTION + ": yes\r\n";
        try (EntryRoom room = new EntryRoom("places-sleeper", "placesn");
             EntryRoom other = new EntryRoom("places-waker", "placeso");
             UnreadAnswers unread = new UnreadAnswers(stone)) {
            note(room, EntryRoom.content(10));
            sendAndFinish(unread, list(stone, room, LARGE, slow), 1);
            sendAndFinish(unread, list(stone, room, LARGE, slow), 2);
            final AtomicBoolean collected = new AtomicBoolean();
            BodyReceiver.CLEANER.register(new Object(), () -> collected.set(true));
            collectUntil(collected::get);
            assertEquals(2, StreamLimit.ANSWERS.running());

            assertEquals(LARGE, sized(other, LARGE).then().statusCode(200).extract().asByteArray().length);

            assertCut(unread, room, StreamLimit.ANSWERS);
            // The other is read to its end, on a connection which stays open, and the client of one more leaves.
            unread.read(1, LARGE);
            assertNoPlaceIsTaken();
            sendAndFinish(unread, list(stone, room, LARGE, slow), 1);
            unread.leave();
            assertNoPlaceIsTaken();
        } finally {
            HoldingResponseFilter.letGo();
        }
    }

    // The worker is done before the thread of the connection takes anything, and so many places are held then.
    private static void sendAndFinish(final UnreadAnswers unread, final String request, final int held) throws IOException, GeneralSecurityException {
        unread.sendOnly(request);
        BodyTestSupport.waitFor(HoldingResponseFilter::isDone);
        HoldingResponseFilter.letGo();
        assertEquals(0, UnreadAnswers.waitingWorkers());
        assertEquals(held, StreamLimit.ANSWERS.running());
    }

    /** The same for the places of the answers with large content, whose holder is asked while the other places are being loaded. */
    @Test
    void testAPlaceOfLargeContentGoesToSomebodyElseOnlyWhenItIsWritten() throws IOException, GeneralSecurityException {
        final List<StreamLimit.Place> others = new ArrayList<>();
        try (EntryRoom room = new EntryRoom("places-photos", "placesg");
             EntryRoom other = new EntryRoom("places-scans", "placesh");
             UnreadAnswers unread = new UnreadAnswers(plain)) {
            final String content = EntryRoom.content(LARGE);
            final String id = note(room, content);
            final String scan = note(other, content);
            others.addAll(allPlacesOfContent());
            others.removeFirst().release();
            others.removeFirst().release();
            unread.send(read(plain, room, id, ""));
            unread.send(read(plain, room, id, ""));
            assertEquals(others.size() + 2, StreamLimit.CONTENT.running());
            unread.write(0, rename(plain, room, id));

            other.request().when().get(other.entries() + '/' + scan).then().statusCode(200).body("entries[0].content", equalTo(content));

            others.forEach(StreamLimit.Place::release);
            assertCut(unread, room, StreamLimit.CONTENT);
        } finally {
            others.forEach(StreamLimit.Place::release);
        }
    }

    /**
     * Whoever holds no place gets the one of an answer whose time to be read is over, and that time comes from the stored bytes. So
     * that nobody has to wait for it here, the bytes are given as a number below zero, with which the time was over an hour ago.
     */
    @Test
    void testTheTimeToReadAnAnswerComesFromItsStoredBytes() throws IOException, GeneralSecurityException {
        final long overForAnHour = -TimeUnit.HOURS.toSeconds(1) * 64 * 1024;
        try (EntryRoom room = new EntryRoom("places-late", "placesl");
             EntryRoom other = new EntryRoom("places-later", "placesm")) {
            final String content = EntryRoom.content(LARGE);
            final String held = note(room, content);
            final String asked = other.entries() + '/' + note(other, content);

            assertEquals(503, statusWhileAllAreHeld(room, held, other, asked));

            LargeContent.install(() -> {
                final ContentGate gate = AnswerPlaces.contentGate();
                return (memberId, _) -> gate.loading(memberId, overForAnHour);
            });
            assertEquals(200, statusWhileAllAreHeld(room, held, other, asked));
        }
    }

    // One place is held by an answer which is not read, and the others by Members who load.
    private int statusWhileAllAreHeld(final EntryRoom room, final String held, final EntryRoom other, final String asked) throws IOException, GeneralSecurityException {
        final List<StreamLimit.Place> others = allPlacesOfContent();
        final int status;
        try (UnreadAnswers unread = new UnreadAnswers(plain)) {
            others.removeFirst().release();
            unread.send(read(plain, room, held, ""));
            status = other.request().when().get(asked).statusCode();
        } finally {
            others.forEach(StreamLimit.Place::release);
        }
        assertNoPlaceIsTaken();

        return status;
    }

    /** With every place for large content taken, whoever asks for it is told so before it is loaded; everything else goes on, large lists too. */
    @Test
    void testAllPlacesOfLargeContentLeaveTheListsAlone() {
        final List<StreamLimit.Place> all = new ArrayList<>();
        try (EntryRoom room = new EntryRoom("places-lists", "placesi")) {
            final String content = EntryRoom.content(LARGE);
            final String id = note(room, content);
            all.addAll(allPlacesOfContent());
            final int taken = all.size();
            final String busy = "The stone is answering as many large requests as it can, try again shortly.";

            room.request().when().get(room.entries() + '/' + id).then().statusCode(503)
                    .body("returnCode", equalTo(ReturnCode.SERVICE_BUSY.getCode())).body("returnMessage", equalTo(busy));
            room.request().when().get(room.entries()).then().statusCode(503).body("returnMessage", equalTo(busy));
            assertEquals(taken, StreamLimit.CONTENT.running());

            room.request().when().get(room.entries() + "?content=false").then().statusCode(200).body("entries[0].entryId", equalTo(id));
            assertEquals(LARGE_LIST, sized(room, LARGE_LIST).then().statusCode(200).extract().asByteArray().length);
            assertLoginWorks(room);

            all.forEach(StreamLimit.Place::release);
            room.request().when().get(room.entries()).then().statusCode(200).body("entries[0].content", equalTo(content));
        } finally {
            all.forEach(StreamLimit.Place::release);
        }
    }

    /** The same for the fetch of a Data Object, whose answer is 200 with the code in it. */
    @Test
    void testAFetchOfLargeContentIsBusyWithoutAPlace() {
        final List<StreamLimit.Place> all = new ArrayList<>();
        try (EntryRoom room = new EntryRoom("places-fetch", "placeso")) {
            final String content = EntryRoom.content(300_000);
            final String asked = "\"dataId\": \"" + note(room, content) + '"';
            all.addAll(allPlacesOfContent());

            fetchData(room, asked).body("returnCode", equalTo(ReturnCode.SERVICE_BUSY.getCode())).body("data", nullValue())
                    .body("returnMessage", equalTo("The stone is answering as many large requests as it can, try again shortly."));

            all.forEach(StreamLimit.Place::release);
            fetchData(room, asked).body("returnCode", equalTo(200)).body("data", equalTo(content));
        } finally {
            all.forEach(StreamLimit.Place::release);
        }
    }

    /**
     * Another request takes the name from the entry with large content which a fetch by name has found, and gives it to another
     * entry: the place of the first one is given back at once, a place is taken again only if the other one needs it, and nothing
     * is left when the answer is out.
     */
    @ParameterizedTest
    @ValueSource(ints = { 100, 300_000 })
    void testAFetchByNameGivesThePlaceBackWhenAnotherOneHasTheName(final int size) {
        final List<Integer> running = new ArrayList<>();
        try (EntryRoom room = new EntryRoom("places-names", "placesn")) {
            final String content = EntryRoom.content(size);
            final String draft = "{\"kind\": \"note\", \"name\": \"draft\", \"content\": \"";
            final ValidatableResponse first = room.request().body(draft + EntryRoom.content(LARGE) + "\"}").when().post(room.entries()).then().statusCode(200);
            final String id = first.extract().path("entries[0].entryId");
            final String circleId = first.extract().path("entries[0].circleId");
            LargeContent.install(() -> new NotingGate(AnswerPlaces.contentGate(), running, () -> {
                room.change(id, "", "{\"name\": \"final\"}");
                room.request().body(draft + content + "\"}").when().post(room.entries()).then().statusCode(200);
            }));

            fetchData(room, "\"circleId\": \"" + circleId + "\", \"dataName\": \"draft\"").body("returnCode", equalTo(200))
                    .body("metadata[0].dataName", equalTo("draft")).body("data", equalTo(content));

            assertEquals((size < 1000) ? List.of(1, 0) : List.of(1, 0, 1), running);
            assertNoPlaceIsTaken();
        }
    }

    /** Notes the places which are taken after each thing the gate is told, and takes a step after the first. */
    private record NotingGate(ContentGate gate, List<Integer> running, Runnable afterTheFirst) implements ContentGate {

        @Override
        public void loading(final long memberId, final long storedBytes) {
            gate.loading(memberId, storedBytes);
            running.add(StreamLimit.CONTENT.running());
            if (running.size() == 1) {
                afterTheFirst.run();
            }
        }

        @Override
        public void giveBack() {
            gate.giveBack();
            running.add(StreamLimit.CONTENT.running());
        }
    }

    @Test
    void testAnAnswerWhichHasEndedHasGivenItsPlaceBackHoweverItEnded() {
        places.places(1, 1);
        try (EntryRoom room = new EntryRoom("places-ends", "placese")) {
            final String content = EntryRoom.content(LARGE);
            final String id = note(room, content);
            for (int i = 0; i < 2; i++) {
                sized(room, LARGE).then().statusCode(200);
                assertNoPlaceIsTaken();
                room.request().when().get(room.entries() + '/' + id).then().statusCode(200).body("entries[0].content", equalTo(content));
                assertNoPlaceIsTaken();
                // The answer of a filter which fails replaces the large one, after its place was taken.
                room.request().header(SizedAnswerFilter.HEADER, LARGE).header(FailingResponseFilter.HEADER, "yes").when().get(room.entries() + SMALL).then().statusCode(500);
                assertNoPlaceIsTaken();
                room.request().header(FailingResponseFilter.HEADER, "yes").when().get(room.entries() + '/' + id).then().statusCode(500);
                assertNoPlaceIsTaken();
            }
        }
    }

    /** The end of the connection is told at once, but the worker still has the answer, and its thread is not free. */
    @Test
    void testAWorkerWhoseClientHasLeftKeepsThePlaceUntilItIsDone() throws IOException, GeneralSecurityException {
        final String hold = HoldingResponseFilter.HOLD + ": yes\r\n";
        try (EntryRoom room = new EntryRoom("places-leaver", "placesf")) {
            final String id = note(room, EntryRoom.content(LARGE));
            assertKeptUntilTheWorkerIsDone(list(plain, room, LARGE, hold), StreamLimit.ANSWERS);
            assertKeptUntilTheWorkerIsDone(read(plain, room, id, hold), StreamLimit.CONTENT);
        }
    }

    /** The same while the content is loaded: right after the place was taken, with the transaction of the request open. */
    @Test
    void testAWorkerWhoseClientLeavesWhileItLoadsKeepsThePlaceUntilItIsDone() throws IOException, GeneralSecurityException {
        try (EntryRoom room = new EntryRoom("places-loader", "placesj")) {
            final String id = note(room, EntryRoom.content(LARGE));
            LargeContent.install(() -> {
                final ContentGate gate = AnswerPlaces.contentGate();
                return (memberId, stored) -> {
                    gate.loading(memberId, stored);
                    try {
                        HoldingResponseFilter.holdHere();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                };
            });
            assertKeptUntilTheWorkerIsDone(read(plain, room, id, ""), StreamLimit.CONTENT);
        }
    }

    /** A request asks for its gate at each look at the row, and has one place all the same; without a request there is no gate. */
    @Test
    void testARequestWhichAsksTwiceHasOnePlace() {
        assertNull(AnswerPlaces.contentGate());
        final AtomicInteger most = new AtomicInteger();
        try (EntryRoom room = new EntryRoom("places-twice", "placesp")) {
            final String content = EntryRoom.content(LARGE);
            final String id = note(room, content);
            LargeContent.install(() -> {
                final ContentGate first = AnswerPlaces.contentGate();
                final ContentGate second = AnswerPlaces.contentGate();
                return (memberId, stored) -> {
                    first.loading(memberId, stored);
                    second.loading(memberId, stored);
                    most.accumulateAndGet(StreamLimit.CONTENT.running(), Math::max);
                };
            });
            room.request().when().get(room.entries() + '/' + id).then().statusCode(200).body("entries[0].content", equalTo(content));
        }

        assertEquals(1, most.get());
    }

    /** The order to end an answer can come when the answer is out already: its connection, which may have the next one, stays open. */
    @Test
    void testAnAnswerWhichIsOutIsNotCutAnyMore() throws IOException, GeneralSecurityException {
        final AtomicReference<RoutingContext> answered = new AtomicReference<>();
        try (EntryRoom room = new EntryRoom("places-out", "placesq");
             UnreadAnswers client = new UnreadAnswers(plain)) {
            final String content = EntryRoom.content(LARGE);
            final String id = note(room, content);
            LargeContent.install(() -> {
                answered.set(SourceFilter.context());
                return AnswerPlaces.contentGate();
            });
            client.send(read(plain, room, id, ""));
            assertTrue(client.whole(0) > LARGE);
            assertNoPlaceIsTaken();
            assertTrue(answered.get().response().ended());

            AnswerPlaces.closer(answered.get()).run();

            client.write(0, read(plain, room, id, ""));
            assertTrue(client.whole(0) > LARGE);
        }
    }

    /**
     * The last write of an answer fails without memory, when its client has left: nobody is told then that the work is over, and
     * the garbage collection finds that nothing holds the answer.
     */
    @Test
    void testThePlaceOfAnAnswerWhichEndsWithAnErrorIsGivenBack() throws IOException, GeneralSecurityException {
        final String breaking = HoldingResponseFilter.HOLD + ": yes\r\n" + BusyWorkerFilter.HEADER + ": " + BusyWorkerFilter.BREAK + "\r\n";
        try (EntryRoom room = new EntryRoom("places-errors", "placesk")) {
            final String id = note(room, EntryRoom.content(LARGE));
            for (final String request : List.of(list(plain, room, LARGE, breaking), read(plain, room, id, breaking))) {
                leaveWhileTheWorkerIsHeld(request, request.contains(SizedAnswerFilter.HEADER) ? StreamLimit.ANSWERS : StreamLimit.CONTENT);
                collectUntil(() -> (StreamLimit.ANSWERS.running() == 0) && (StreamLimit.CONTENT.running() == 0));
            }
        }
    }

    private void assertKeptUntilTheWorkerIsDone(final String request, final StreamLimit limit) throws IOException, GeneralSecurityException {
        leaveWhileTheWorkerIsHeld(request, limit);
        assertNoPlaceIsTaken();
    }

    // The place is kept while the worker is held, which goes on at the end.
    private void leaveWhileTheWorkerIsHeld(final String request, final StreamLimit limit) throws IOException, GeneralSecurityException {
        try (UnreadAnswers unread = new UnreadAnswers(plain)) {
            unread.sendOnly(request);
            BodyTestSupport.waitFor(HoldingResponseFilter::isHolding);
            unread.leave();
            BodyTestSupport.waitFor(HoldingResponseFilter::isClosed);
            assertEquals(1, limit.running());
        } finally {
            HoldingResponseFilter.letGo();
        }
    }

    /** A change of the settings was done when its answer is made, so it is given whole; the same list, only read, may be refused. */
    @Test
    void testTheAnswerToAChangeIsNeverRefused() {
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
        places.places(1, 1);
        final StreamLimit.Place all = StreamLimit.ANSWERS.take(NOBODY, null, 1, 1, HOUR, () -> { });
        try {
            final ValidatableResponse changed = settings(custom("x".repeat(250)));
            changed.body("returnCode", equalTo(200)).body("settings", hasKey("places.test.0"));
            assertTrue(changed.extract().asByteArray().length > LARGE_LIST);

            settings("").body("returnCode", equalTo(ReturnCode.SERVICE_BUSY.getCode()))
                    .body("returnMessage", equalTo("The stone has as many large answers under way as it allows, try again shortly."));
            // It took no place either, and a read has one again once there is one.
            assertEquals(1, StreamLimit.ANSWERS.running());
            all.release();
            settings("").body("returnCode", equalTo(200)).body("settings", hasKey("places.test.0"));
        } finally {
            all.release();
            settings(custom("")).body("returnCode", equalTo(200));
        }
    }

    @Test
    void testTheMemberOfARequestIsKnownWithEachCredential() {
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
        final String memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, "places-known", MadeMembers.madeWith(MEMBER_CREDENTIAL));
        try {
            MadeMembers.choose("places-known", MEMBER_CREDENTIAL);
            final String session = EntryRoom.login("places-known", MEMBER_CREDENTIAL);
            final String circleId = asked(session).body("{\"circleName\": \"Places known\"}").when().post("/circles").then().statusCode(200).extract().path("circleId");
            final String known = asked(session).when().get("/circles").then().statusCode(200).extract().header(HoldingResponseFilter.MEMBER);
            assertNotEquals("0", known);

            final String login = "\"accountName\": \"places-known\", \"credential\": \"" + MEMBER_CREDENTIAL + "\"";
            assertEquals(known, memberOf("/circles/fetchCircles", login));
            assertEquals(known, memberOf("/data/fetchData", login + ", \"circleId\": \"" + circleId + "\""));
            assertEquals("0", memberOf("/circles/fetchCircles", login.replace(MEMBER_CREDENTIAL, encode("wrong"))));
            PassphraseActs.deleteCircle("places-known", MEMBER_CREDENTIAL, circleId);

            // A status key is of nobody.
            final String admin = EntryRoom.login("admin", ADMIN_CREDENTIAL);
            final String key = asked(admin).body("{\"label\": \"places\"}").when().post("/status/keys").then().statusCode(200).extract().path("key");
            assertEquals("0", asked(key).when().get("/status").then().statusCode(200).extract().header(HoldingResponseFilter.MEMBER));
            asked(admin).when().delete("/status/keys/places").then().statusCode(200);
        } finally {
            PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /**
     * Asks for garbage collections until the condition is reached, on purpose: after an error nothing else tells that the work is over,
     * and a collection must not take the place of an answer which still waits.
     */
    private static void collectUntil(final BooleanSupplier reached) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(BodyTestSupport.WAIT_SECONDS);
        do {
            System.gc();
        } while (!reached.getAsBoolean() && (System.nanoTime() < until));
        assertTrue(reached.getAsBoolean(), "The garbage collection did not find it.");
    }

    private static void assertNoPlaceIsTaken() {
        // The client has the whole answer a moment before the worker is done with it.
        BodyTestSupport.waitFor(() -> (StreamLimit.ANSWERS.running() == 0) && (StreamLimit.CONTENT.running() == 0) && (UnreadAnswers.waitingWorkers() == 0));
    }

    /** The first of two unread answers has ended, with its worker, and the write which waited behind it was never done. */
    private static void assertCut(final UnreadAnswers unread, final EntryRoom room, final StreamLimit limit) throws IOException {
        // The other answer may be out of the hands of its worker, if the connection was slower than it.
        BodyTestSupport.waitFor(() -> (UnreadAnswers.waitingWorkers() <= 1) && (limit.running() == 1));
        final String cut = unread.untilClosed(0);
        assertTrue(cut.startsWith(OK), cut.substring(0, Math.min(100, cut.length())));
        assertTrue(cut.length() < LARGE, "The answer was cut after " + cut.length());
        room.request().when().get(room.entries() + SMALL).then().statusCode(200).body("entries[0].changed", nullValue());
    }

    private static void assertLoginWorks(final EntryRoom room) {
        given().contentType(ContentType.JSON).body(room.loginBody()).when().post("/members/login").then().statusCode(200).body("returnCode", equalTo(200));
    }

    /** Takes what is left of the places for large content, for Members who load theirs, from the address of the tests. */
    private static List<StreamLimit.Place> allPlacesOfContent() {
        final List<StreamLimit.Place> taken = new ArrayList<>();
        boolean free = true;
        while (free) {
            try {
                taken.add(LargeContent.take(NOBODY - taken.size(), "127.0.0.1", Settings.getInstance().getDataMaxInlineSize()));
            } catch (EDSException e) {
                assertEquals(ReturnCode.SERVICE_BUSY, e.getReturnCode());
                free = false;
            }
        }

        return taken;
    }

    private static String note(final EntryRoom room, final String content) {
        return room.note(content).extract().path("entries[0].entryId");
    }

    /** Fetches a Data Object, asked for by the given fields, with its content in the answer. */
    private static ValidatableResponse fetchData(final EntryRoom room, final String asked) {
        final String login = room.loginBody();
        return given().contentType(ContentType.JSON).body(login.substring(0, login.length() - 1) + ", " + asked + '}').when().post("/data/fetchData").then().statusCode(200);
    }

    /** A list of the room which is made as large as the number of bytes. */
    private static Response sized(final EntryRoom room, final int size) {
        return room.request().header(SizedAnswerFilter.HEADER, size).when().get(room.entries() + SMALL);
    }

    private static String memberOf(final String operation, final String fields) {
        return given().header(HoldingResponseFilter.MEMBER, "?").contentType(ContentType.JSON).body('{' + fields + '}').when().post(operation)
                .then().statusCode(200).extract().header(HoldingResponseFilter.MEMBER);
    }

    private static RequestSpecification asked(final String token) {
        return given().header("Authorization", "Bearer " + token).header(HoldingResponseFilter.MEMBER, "?").contentType(ContentType.JSON);
    }

    /** The request about the settings of the Stone Administrator, who changes these; none only reads them. */
    private static ValidatableResponse settings(final String changes) {
        return given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"admin\", \"credential\": \"" + ADMIN_CREDENTIAL + "\", \"settings\": {" + changes + "}}")
                .when().post("/settings").then().statusCode(200);
    }

    private static String custom(final String value) {
        return IntStream.range(0, SETTINGS).mapToObj(i -> "\"places.test." + i + "x".repeat((i == 0) ? 0 : 200) + "\": \"" + value + '"').collect(Collectors.joining(", "));
    }

    private static String list(final URL stone, final EntryRoom room, final int size, final String headers) {
        return get(stone, room, SMALL, SizedAnswerFilter.HEADER + ": " + size + "\r\n" + headers);
    }

    private static String read(final URL stone, final EntryRoom room, final String id, final String headers) {
        return get(stone, room, '/' + id, headers);
    }

    private static String get(final URL stone, final EntryRoom room, final String path, final String headers) {
        return "GET /api/v1" + room.entries() + path + " HTTP/1.1\r\nHost: " + stone.getAuthority() + "\r\nAuthorization: Bearer " + room.session() + "\r\n" + headers + "\r\n";
    }

    private static String rename(final URL stone, final EntryRoom room, final String id) {
        final String body = "{\"name\": \"never\"}";
        return "PUT /api/v1" + room.entries() + '/' + id + " HTTP/1.1\r\nHost: " + stone.getAuthority() + "\r\nAuthorization: Bearer " + room.session()
                + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
