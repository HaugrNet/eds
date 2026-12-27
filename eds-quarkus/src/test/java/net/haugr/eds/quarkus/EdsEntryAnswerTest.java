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

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.hamcrest.Matcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The answers of the resource API to the writes of entries are small: a
 * long content is left out of them, and so is a long list of what a delete
 * removed. What is left out is a null which stands in the answer, never an
 * empty text or list, and the content is read with a GET.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsEntryAnswerTest {

    private static final int LARGEST_ANSWER = 48 * 1024;
    /** The bytes whose Base64 is as long as a content in an answer may be; with one more it is too long. */
    private static final int LONGEST_BYTES = Constants.MAX_ANNOUNCED_CONTENT / 4 * 3;
    private static final String CONTENT = "entries[0].content";
    private static final String ENTRY_ID = "entries[0].entryId";
    private static final String NAMED = "{\"name\": \"%s\"}";
    private static final String CLOSED = "{\"closed\": %s}";

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @Test
    void testALongContentIsLeftOutOfTheAnswerToEachWriteAndIsReadWithAGet() {
        try (EntryRoom room = new EntryRoom("answer-long", "longanswers")) {
            final String first = EntryRoom.content(LONGEST_BYTES + 1);
            final String second = EntryRoom.content(LONGEST_BYTES + 4);

            final String id = leftOut(room.note(first)).extract().path(ENTRY_ID);
            assertEquals(first, read(room, id));
            leftOut(room.change(id, "", "{\"content\": \"" + second + "\"}"));
            assertEquals(second, read(room, id));
            leftOut(room.change(id, "", NAMED.formatted("another name"))).body("entries[0].name", equalTo("another name"));
            leftOut(room.change(id, "/closed", CLOSED.formatted(true))).body("entries[0].closed", equalTo(true));
            leftOut(room.change(id, "/closed", CLOSED.formatted(false))).body("entries[0].closed", equalTo(false));
            // A null which is sent back keeps the content.
            leftOut(room.change(id, "", "{\"name\": \"a third name\", \"content\": null}"));
            assertEquals(second, read(room, id));
        }
    }

    @Test
    void testAContentOfTheLongestLengthIsInTheAnswerToEachWrite() {
        try (EntryRoom room = new EntryRoom("answer-short", "shortanswers")) {
            final String content = EntryRoom.content(LONGEST_BYTES);
            assertEquals(Constants.MAX_ANNOUNCED_CONTENT, content.length());

            final String id = room.note(content).body(CONTENT, equalTo(content)).extract().path(ENTRY_ID);
            room.change(id, "", "{\"content\": \"" + content + "\"}").body(CONTENT, equalTo(content));
            room.change(id, "", NAMED.formatted("another name")).body(CONTENT, equalTo(content));
            room.change(id, "/closed", CLOSED.formatted(true)).body(CONTENT, equalTo(content));
            room.change(id, "/closed", CLOSED.formatted(false)).body(CONTENT, equalTo(content));
        }
    }

    @Test
    void testALongListOfWhatADeleteRemovedIsNullAndAShortOneIsGiven() {
        try (EntryRoom room = new EntryRoom("answer-delete", "deleteanswers")) {
            final String few = noteWithReplies(room, 3);
            room.request().when().delete(room.entries() + '/' + few).then().statusCode(200)
                    .body("entries", hasSize(4)).body("entries[3].entryId", equalTo(few));

            final String many = noteWithReplies(room, 200);
            final Matcher<Map<? extends String, ?>> isNull = hasEntry(equalTo("entries"), nullValue());
            room.request().when().delete(room.entries() + '/' + many).then().statusCode(200)
                    .body("returnCode", equalTo(ReturnCode.SUCCESS.getCode())).body("$", isNull);
            room.request().when().get(room.entries()).then().statusCode(200).body("entries", hasSize(0));
        }
    }

    /** Names of the longest length, each character of three bytes, and the longest content which is not left out. */
    @Test
    void testTheLargestAnswerToAWriteIsSmall() {
        final String longest = "\\u8a9e".repeat(Constants.MAX_NAME_LENGTH);
        try (EntryRoom room = new EntryRoom(longest, "a".repeat(Constants.MAX_FEATURE_NAME_LENGTH))) {
            final String about = room.note("").extract().path(ENTRY_ID);
            for (final int bytes : List.of(LONGEST_BYTES, 1_000_000)) {
                final String id = small(room.note(EntryRoom.content(bytes))).extract().path(ENTRY_ID);
                final byte[] renamed = small(room.change(id, "", NAMED.formatted(longest))).extract().asByteArray();
                // The name of the entry and the one of its author.
                assertEquals(2, new String(renamed, StandardCharsets.UTF_8).split("\u8a9e".repeat(Constants.MAX_NAME_LENGTH), -1).length - 1);
                small(room.change(id, "/closed", CLOSED.formatted(true)));
                small(room.change(id, "/closed", CLOSED.formatted(false)));
                small(room.change(id, "", NAMED.formatted("free again " + bytes)));
            }
            assertEquals("", read(room, about));
        }
    }

    @Test
    void testARefusedWriteIsAnsweredAsBefore() {
        try (EntryRoom room = new EntryRoom("answer-refused", "refusedanswers")) {
            final String content = EntryRoom.content(LONGEST_BYTES + 1);
            final String id = room.note(content).extract().path(ENTRY_ID);
            final int invalid = ReturnCode.VERIFICATION_WARNING.getHttpCode();
            final Matcher<Map<? extends String, ?>> answer = hasEntry("entries", (Object) List.of());

            room.request().body("{\"kind\": \"note\", \"content\": \"no Base64!\"}").when().post(room.entries())
                    .then().statusCode(invalid).body("$", answer);
            room.request().body("{}").when().put(room.entries() + '/' + id).then().statusCode(invalid).body("$", answer);
            room.request().body("{}").when().put(room.entries() + '/' + id + "/closed").then().statusCode(invalid).body("$", answer);
            room.change(id, "/closed", CLOSED.formatted(true));
            room.request().when().delete(room.entries() + '/' + id)
                    .then().statusCode(ReturnCode.ILLEGAL_ACTION.getHttpCode()).body("$", answer);
            assertEquals(content, read(room, id));
        }
    }

    /** What was sent is not repeated, however long it is, and of a refusal which names something only a little is. */
    @Test
    void testTheRefusalOfAWriteWithLongInputIsSmall() {
        try (EntryRoom room = new EntryRoom("answer-long-refusal", "longrefusals")) {
            final String text = "x".repeat(2_000_000);
            final String note = "{\"kind\": \"note\", \"content\": \"\", %s}";
            final String id = room.note("").extract().path(ENTRY_ID);

            refused(room, "", note.replace("note", text).formatted("\"about\": null"), ReturnCode.VERIFICATION_WARNING,
                    "The feature 'longrefusals' declares no such kind, as what is given is not the name of one.");
            refused(room, "", note.replace("note", "reply").formatted("\"about\": \"" + text + '"'), ReturnCode.IDENTIFICATION_WARNING,
                    "What a new entry is about must be given as the ID of an entry.");
            refused(room, "", note.formatted("\"about\": \"" + text + '"'), ReturnCode.VERIFICATION_WARNING, "isn't about another entry.");
            refused(room, "", note.formatted("\"name\": \"" + text + '"'), ReturnCode.VERIFICATION_WARNING, "The name is too long");
            refused(room, "", "{\"kind\": \"note\", \"content\": \"" + text + "!\"}", ReturnCode.VERIFICATION_WARNING, "Base64");
            refused(room, '/' + id, NAMED.formatted(text), ReturnCode.VERIFICATION_WARNING, "The name is too long");
            refused(room, "", "{\"content\": \"\"}", ReturnCode.VERIFICATION_WARNING, "An entry of the feature 'longrefusals' needs a kind, and none is given.");
            // The names of a kind and the IDs which a client may have wrong are named as before.
            refused(room, "", note.replace("note", "photo").formatted("\"about\": null"), ReturnCode.VERIFICATION_WARNING,
                    "The feature 'longrefusals' declares no kind 'photo'.");
            refused(room, "", note.replace("note", "reply").formatted("\"about\": \"5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a\""), ReturnCode.IDENTIFICATION_WARNING,
                    "The entry '5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a' is not an entry of the feature in the Circle.");
        }
    }

    /** A write (a POST, or a PUT with the path of an entry) is refused with an answer below 1 KiB, whose message has this text. */
    private static void refused(final EntryRoom room, final String path, final String body, final ReturnCode code, final String message) {
        final RequestSpecification request = room.request().body(body);
        final Response answer = path.isEmpty() ? request.when().post(room.entries()) : request.when().put(room.entries() + path);
        final int length = answer.asByteArray().length;
        assertTrue(length < 1024, () -> "The answer is of " + length + " bytes.");
        answer.then().statusCode(code.getHttpCode()).body("returnMessage", containsString(message)).body("entries", hasSize(0));
    }

    /** The answer has the field of the content, and it is null. */
    private static ValidatableResponse leftOut(final ValidatableResponse answer) {
        final Matcher<Map<? extends String, ?>> isNull = hasEntry(equalTo("content"), nullValue());
        return answer.body("entries", hasSize(1)).body("entries[0]", isNull);
    }

    private static ValidatableResponse small(final ValidatableResponse answer) {
        final int length = answer.extract().asByteArray().length;
        assertTrue(length <= LARGEST_ANSWER, () -> "The answer is of " + length + " bytes.");
        return answer;
    }

    private static String read(final EntryRoom room, final String entryId) {
        return room.request().when().get(room.entries() + '/' + entryId).then().statusCode(200).extract().path(CONTENT);
    }

    private static String noteWithReplies(final EntryRoom room, final int replies) {
        final String id = room.note("").extract().path(ENTRY_ID);
        for (int i = 0; i < replies; i++) {
            room.request().body("{\"kind\": \"reply\", \"content\": \"\", \"about\": \"" + id + "\"}").when().post(room.entries()).then().statusCode(200);
        }
        return id;
    }
}
