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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import net.haugr.eds.core.socket.DataChange;
import net.haugr.eds.core.stream.StreamLimit;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.Test;

/**
 * <p>What the stone refuses of the content of a chamber: content and entries which do not begin with the header of the
 * convention, inline content, and its own copy and move when the source or the target is a chamber; and what it leaves alone:
 * rooms, the content which is in a chamber already, a move into another folder. Each request is answered in a transaction of its
 * own which commits, as the stone's does, so a refusal which did not roll back would show in the rows. H2 in every build, PostgreSQL
 * in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractChamberContentTest extends DatabaseSetup {

    private static final String SHARED_VALUE = "{\"e2e\":1,\"version\":1}";
    private static final String FEATURE = "sealed";
    private static final String DECLARATION = """
            {"feature": "sealed", "version": 1, "kinds": {
              "chat": {"add": "WRITE", "change": ["author"], "size": 1000},
              "status": {"add": "WRITE", "change": ["author"], "keep": "member", "size": 1000}
            }}""";
    private static final String CROSSING = "A copy or move to or from a chamber is refused: its content is encrypted by its clients for one Circle and one Data Object. "
            + "Read it, open it and store it anew with a client.";
    private static final String TOO_SHORT = "The content of a chamber must be encrypted by a client (E2E.md): it is shorter than the convention's shortest content, 70 bytes.";
    private static final String NO_HEADER = "The content of a chamber must be encrypted by a client (E2E.md): it does not begin with the convention's header.";
    private static final String INLINE = "A chamber takes no content in addData or updateData: register the Data Object, then upload its content with "
            + "PUT /data/{dataId}/content, sealed for its ID (E2E.md).";
    private static final String NO_FOLDER_CONTENT = "Folders have no content.";
    private static final String PNG = "image/png";
    private static final String CIRCLE_ID = "SELECT id FROM eds_circles WHERE external_id = ?";
    private static final String STORED_BYTES = "SELECT stored_bytes FROM eds_circle_storage WHERE circle_id = ?";
    private static final String OBJECTS_IN_CIRCLE = "SELECT COUNT(*) FROM eds_metadata WHERE circle_id = ?";
    private static final String CONTENT_IN_CIRCLE = "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.circle_id = ?";
    private static final String OBJECT_NAMED = "SELECT COUNT(*) FROM eds_metadata WHERE external_id = ?";
    private static final String CONTENT_OF_OBJECT = "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.external_id = ?";
    private static final String CHILDREN_OF_OBJECT = "SELECT COUNT(*) FROM eds_metadata m JOIN eds_metadata p ON p.id = m.parent_id WHERE p.external_id = ? AND m.id <> p.id";
    private static final String ENTRIES_IN_CIRCLE = "SELECT COUNT(*) FROM eds_entries e JOIN eds_circle_features f ON f.id = e.circle_feature_id WHERE f.circle_id = ?";
    private static final String MAKE_A_CHAMBER = "UPDATE eds_circles SET chamber = 1 WHERE id = ?";

    private static EntityManagerFactory own;
    private static LockDatabase database;

    /** The limit of the writes of the beans of the tests. */
    private static WriteLimit limit() {
        return WriteLimit.of(null, 8, 16, System::currentTimeMillis, true);
    }

    /** The Circles of a test: two rooms and two chambers, of member1, with member2 to write and member3 to read in each. */
    private record Circles(String room, String otherRoom, String chamber, String otherChamber) {
    }

    /**
     * Opens the database the tests run on.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
        // The offers of the secrets of a Circle are kept by its internal ID in the JVM: this class has its own range.
        try (Connection connection = lockDatabase.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(LockSql.RESTART_CIRCLE_IDS_CHAMBER_CONTENT.text(lockDatabase.dialect()))) {
            statement.execute();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // =========================================================================
    // Copy and move
    // =========================================================================

    @Test
    void testACopyOrMoveWithAChamberOnEitherSideIsRefusedAndLeavesNothing() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String[][] routes = {
                { circles.room(), circles.chamber() }, { circles.chamber(), circles.room() },
                { circles.chamber(), circles.otherChamber() }, { circles.chamber(), circles.chamber() } };
        int counter = 0;
        for (final Action action : new Action[] { Action.COPY, Action.MOVE }) {
            for (final String[] route : routes) {
                for (final boolean hollow : new boolean[] { false, true }) {
                    final String where = action + " " + (route[0].equals(circles.room()) ? "room" : "chamber") + " to " + route[1] + ", hollow " + hollow;
                    final String source = object(token, route[0], "crossing " + counter++, hollow ? null : sealedLike(100, "EDSE"));
                    final long[] before = { stored(route[0]), stored(route[1]), objects(route[0]), objects(route[1]), content(route[0]), content(route[1]) };
                    final List<DataChange> announced = new ArrayList<>();

                    final ProcessDataResponse refused = crossing(action, source, route[1], announced);

                    assertRefused(ReturnCode.ILLEGAL_ACTION, CROSSING, refused, where);
                    assertEquals(List.of(), announced, where);
                    assertArrayEquals(before, new long[] { stored(route[0]), stored(route[1]), objects(route[0]), objects(route[1]), content(route[0]), content(route[1]) }, where);
                    assertEquals(1, single(OBJECT_NAMED, source), where);
                    assertEquals(hollow ? 0 : 1, single(CONTENT_OF_OBJECT, source), where);
                }
            }
        }
    }

    @Test
    void testACopyAndAMoveBetweenRoomsAndInsideOneRoomStillWork() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final byte[] bytes = generateData(300);
        final String source = object(token, circles.room(), "stays a room", bytes);

        final ProcessDataResponse inside = crossing(Action.COPY, source, circles.room(), new ArrayList<>(), "copy in the same room");
        assertTrue(inside.isOk(), inside.getReturnMessage());
        final ProcessDataResponse copied = crossing(Action.COPY, source, circles.otherRoom(), new ArrayList<>(), null);
        assertTrue(copied.isOk(), copied.getReturnMessage());
        final ProcessDataResponse moved = crossing(Action.MOVE, source, circles.otherRoom(), new ArrayList<>(), "moved here");
        assertTrue(moved.isOk(), moved.getReturnMessage());

        assertArrayEquals(bytes, read(token, copied.getDataId()));
        assertArrayEquals(bytes, read(token, moved.getDataId()));
        assertEquals(0, single(OBJECT_NAMED, source), "the source of the move is gone");
    }

    @Test
    void testAMoveToAnotherFolderInsideAChamberKeepsTheId() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final byte[] bytes = sealedLike(100, "EDSE");
        final String file = object(token, circles.chamber(), "to move", bytes);
        final ProcessDataRequest folderRequest = addRequest(circles.chamber(), "a folder", Constants.FOLDER_TYPENAME, null);
        final ProcessDataResponse folder = inOwn(em -> prepareShareBean(em, settings).processData(folderRequest));
        assertTrue(folder.isOk(), folder.getReturnMessage());

        final ProcessDataRequest update = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        update.setAction(Action.UPDATE);
        update.setDataId(file);
        update.setFolderId(folder.getDataId());
        final ProcessDataResponse moved = inOwn(em -> prepareShareBean(em, settings).processData(update));

        assertTrue(moved.isOk(), moved.getReturnMessage());
        assertEquals(file, moved.getDataId());
        assertArrayEquals(bytes, read(token, file));
    }

    @Test
    void testTheOldAnswersComeBeforeTheCrossingRefusal() {
        final Circles circles = circles();
        final byte[] owner = session(MEMBER_1);
        final String file = object(owner, circles.chamber(), "answered first", sealedLike(100, "EDSE"));
        final String folder = folder(circles.chamber(), "a folder to copy");
        final String thumbnail = thumbnailOf(owner, circles.room(), "thumbnailed");
        final String entry = entryIn(circles.room(), "chat", bytesOf(20));

        // Member3 reads the chamber and has no right to copy from it; member2 is no Trustee of the target.
        final ProcessDataResponse noRight = inOwn(em -> prepareShareBean(em, settings).processData(copyRequest(MEMBER_3, Action.COPY, file, circles.room(), null)));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), noRight.getReturnCode(), noRight.getReturnMessage());
        final String strangers = circle("only member1 chamber", true, false);
        final ProcessDataResponse noTrustee = inOwn(em -> prepareShareBean(em, settings).processData(copyRequest(MEMBER_2, Action.COPY, file, strangers, null)));
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), noTrustee.getReturnCode(), noTrustee.getReturnMessage());
        final ProcessDataResponse intoAChamber = inOwn(em -> prepareShareBean(em, settings).processData(copyRequest(MEMBER_1, Action.COPY, file, circles.chamber(), null)));
        assertRefused(ReturnCode.ILLEGAL_ACTION, CROSSING, intoAChamber, "a member with every right is told the refusal");

        for (final String source : List.of(folder, thumbnail, entry)) {
            final ProcessDataResponse answered = crossing(Action.COPY, source, circles.chamber(), new ArrayList<>());
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), answered.getReturnCode(), answered.getReturnMessage());
            assertNotEquals(CROSSING, answered.getReturnMessage(), "the old answer comes first for " + source);
        }
    }

    // =========================================================================
    // Content of known length
    // =========================================================================

    @Test
    void testContentOfKnownLengthIntoAChamberMustBeSeventyBytesWithTheHeader() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String hollow = object(token, circles.chamber(), "known length", null);
        final long stored = stored(circles.chamber());

        for (final int length : new int[] { 0, 69 }) {
            final ProcessDataResponse refused = upload(token, hollow, sealedLikeOrEmpty(length), length, null);
            assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, refused, "length " + length);
        }
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, upload(token, hollow, sealedLike(70, "EDSX"), 70, null), "wrong start");
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, upload(token, hollow, sealedLike(5000, "xEDS"), 5000, null), "wrong start, longer");
        assertEquals(0, single(CONTENT_OF_OBJECT, hollow), "the pending row of the first content is rolled back");
        assertEquals(stored, stored(circles.chamber()));
        assertEquals(0, StreamLimit.SHARED.running());

        final byte[] sealed = sealedLike(70, "EDSE");
        assertTrue(upload(token, hollow, sealed, 70, null).isOk());
        assertArrayEquals(sealed, read(token, hollow));
        final byte[] longer = sealedLike(100_000, "EDSE");
        assertTrue(upload(token, hollow, longer, longer.length, null).isOk());
        assertArrayEquals(longer, read(token, hollow));
    }

    @Test
    void testARefusedUploadLeavesThePreviousContentItsETagAndItsThumbnail() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final byte[] previous = sealedLike(200, "EDSE");
        final String file = object(token, circles.chamber(), "replaced", previous);
        final ProcessDataResponse thumbnail = inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, sealedLike(80, "EDSE")));
        assertTrue(thumbnail.isOk(), thumbnail.getReturnMessage());
        final String etag = upload(token, file, previous, previous.length, null).getEtag();
        // The upload replaced the thumbnail's content: the one above is the one which counts.
        final ProcessDataResponse again = inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, sealedLike(80, "EDSE")));
        assertTrue(again.isOk(), again.getReturnMessage());
        final long stored = stored(circles.chamber());

        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, upload(token, file, sealedLike(69, "EDSE"), 69, null), "short");
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, upload(token, file, sealedLike(300, "EDSX"), 300, null), "wrong start");
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, upload(token, file, sealedLike(300, "EDSX"), -1, null), "wrong start, unknown length");

        assertArrayEquals(previous, read(token, file));
        assertEquals(1, single(CHILDREN_OF_OBJECT, file), "the thumbnail is still there");
        assertEquals(stored, stored(circles.chamber()));
        // The ETag is the one it was: an upload which names it is accepted.
        assertTrue(upload(token, file, sealedLike(90, "EDSE"), 90, etag).isOk());
    }

    @Test
    void testTheLengthIsRefusedBeforeTheIfMatchAndTheStartAfterIt() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.chamber(), "if match", sealedLike(100, "EDSE"));

        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, upload(token, file, sealedLike(69, "EDSE"), 69, "\"wrong\""), "short, wrong If-Match");
        final ProcessDataResponse conflict = upload(token, file, sealedLike(100, "EDSX"), 100, "\"wrong\"");
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), conflict.getReturnCode(), conflict.getReturnMessage());
    }

    /** Criterion 5: in a chamber the length is refused before the star; a good body is 412 on content and stored on none. */
    @Test
    void testTheStarOfIfNoneMatchInAChamber() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final byte[] kept = sealedLike(100, "EDSE");
        final String with = object(token, circles.chamber(), "star, with content", kept);
        final String without = object(token, circles.chamber(), "star, without content", null);

        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, upload(token, with, sealedLike(69, "EDSE"), 69, null, "*"), "short, with content");
        final ProcessDataResponse exists = upload(token, with, sealedLike(100, "EDSE"), 100, null, "*");
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), exists.getReturnCode(), exists.getReturnMessage());
        assertArrayEquals(kept, read(token, with));
        final byte[] first = sealedLike(90, "EDSE");
        assertTrue(upload(token, without, first, 90, null, "*").isOk());
        assertArrayEquals(first, read(token, without));
        // Without a known length the check of the start comes while the body is read, after the precondition.
        final ProcessDataResponse again = upload(token, without, sealedLike(300, "EDSE"), -1, null, "*");
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), again.getReturnCode(), again.getReturnMessage());
    }

    /** Criterion 3b, the rest: a malformed value is 406 with its own text before the length of a chamber; a feature entry is 405 first. */
    @Test
    void testAMalformedIfNoneMatchComesBeforeTheLengthOfAChamberAndAfterTheEntry() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.chamber(), "malformed", sealedLike(100, "EDSE"));
        final String malformed = "If-None-Match is only understood as '*'";

        final ProcessDataResponse malformedShort = upload(token, file, sealedLike(69, "EDSE"), 69, null, "\"x\"");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), malformedShort.getReturnCode());
        assertTrue(malformedShort.getReturnMessage().startsWith(malformed), malformedShort.getReturnMessage());
        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, upload(token, file, sealedLike(69, "EDSE"), 69, null, "*"), "valid star, short");
        // A member who may only read here is refused with 403, never 406.
        final ProcessDataResponse reader = upload(session(MEMBER_3), file, sealedLike(100, "EDSE"), 100, null, "\"x\"");
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), reader.getReturnCode(), reader.getReturnMessage());
        // A feature entry has no content to upload: 405 whatever the header says.
        final String entry = entryIn(circles.room(), "chat", bytesOf(20));
        final ProcessDataResponse onEntry = upload(token, entry, bytesOf(20), 20, null, "\"x\"");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), onEntry.getReturnCode(), onEntry.getReturnMessage());
    }

    @Test
    void testARefusedUploadReleasesTheStreamPlaceOfTheMember() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.chamber(), "one at a time", null);
        final Settings one = newSettings();
        one.set(StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER.getKey(), "1");

        for (int i = 0; i < 3; i++) {
            final ProcessDataResponse refused = inOwn(em -> new ShareBean(em, one).uploadContent(copy(token), file, new ByteArrayInputStream(sealedLike(300, "EDSX")), 300, null));
            assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, refused, "refused " + i);
            final ProcessDataResponse unknown = inOwn(em -> new ShareBean(em, one).uploadContent(copy(token), file, new ByteArrayInputStream(sealedLike(30, "EDSE")), -1, null));
            assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, unknown, "refused, unknown length " + i);
        }
        final byte[] sealed = sealedLike(300, "EDSE");
        final ProcessDataResponse accepted = inOwn(em -> new ShareBean(em, one).uploadContent(copy(token), file, new ByteArrayInputStream(sealed), sealed.length, null));
        assertTrue(accepted.isOk(), accepted.getReturnMessage());
        assertEquals(0, StreamLimit.SHARED.running());
    }

    // =========================================================================
    // Content of unknown length
    // =========================================================================

    @Test
    void testContentOfUnknownLengthIntoAChamberIsJudgedWhenItHasEndedOrWhenItsFirstBytesHaveCome() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String hollow = object(token, circles.chamber(), "unknown length", null);
        final long stored = stored(circles.chamber());

        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, upload(token, hollow, sealedLike(69, "EDSE"), -1, null), "69 bytes");
        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, upload(token, hollow, new byte[0], -1, null), "no bytes");
        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, upload(token, hollow, "EDS".getBytes(StandardCharsets.US_ASCII), -1, null), "three bytes");
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, upload(token, hollow, sealedLike(70, "EDSX"), -1, null), "wrong start");
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, upload(token, hollow, sealedLike(400_000, "edse"), -1, null), "wrong start, several chunks");
        assertEquals(0, single(CONTENT_OF_OBJECT, hollow));
        assertEquals(stored, stored(circles.chamber()));

        final byte[] seventy = sealedLike(70, "EDSE");
        assertTrue(upload(token, hollow, seventy, -1, null).isOk());
        assertArrayEquals(seventy, read(token, hollow));
        final byte[] several = sealedLike(400_000, "EDSE");
        assertTrue(upload(token, hollow, several, -1, null).isOk());
        assertArrayEquals(several, read(token, hollow));
    }

    @Test
    void testTheFirstFourBytesAreJudgedAllTogetherWhateverTheSizeOfTheWrites() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.chamber(), "in small writes", null);
        final byte[] good = sealedLike(200, "EDSE");
        final byte[] bad = sealedLike(200, "EDSX");

        for (final long length : new long[] { -1, 200 }) {
            assertTrue(inOwn(em -> new ShareBean(em, settings).uploadContent(copy(token), file, new SmallWrites(good, 2), length, null)).isOk(), "length " + length);
            assertArrayEquals(good, read(token, file));
            assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER,
                    inOwn(em -> new ShareBean(em, settings).uploadContent(copy(token), file, new SmallWrites(bad, 2), length, null)), "length " + length);
            assertArrayEquals(good, read(token, file));
            assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER,
                    inOwn(em -> new ShareBean(em, settings).uploadContent(copy(token), file, new SmallWrites(bad, 1), length, null)), "length " + length + ", one byte at a time");
        }
    }

    @Test
    void testContentIntoARoomIsStoredWhateverItHolds() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.room(), "a room", null);

        for (final int length : new int[] { 0, 3, 69, 70, 5000 }) {
            final byte[] bytes = generateData(length);
            final byte[] expected = (bytes == null) ? new byte[0] : bytes;
            assertTrue(upload(token, file, expected, length, null).isOk(), "known " + length);
            assertArrayEquals(expected, read(token, file));
            assertTrue(upload(token, file, expected, -1, null).isOk(), "unknown " + length);
            assertArrayEquals(expected, read(token, file));
        }
    }

    // =========================================================================
    // Thumbnails
    // =========================================================================

    @Test
    void testAThumbnailOfAChamberNeedsTheHeader() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.chamber(), "thumbnailed", sealedLike(100, "EDSE"));
        assertTrue(inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, sealedLike(70, "EDSE"))).isOk());
        final long stored = stored(circles.chamber());

        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, sealedLike(69, "EDSE"))), "short");
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, sealedLike(300, "EDSX"))), "wrong start");
        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, new byte[] { 1 })), "one byte");

        assertEquals(1, single(CHILDREN_OF_OBJECT, file), "the previous thumbnail stays");
        assertEquals(stored, stored(circles.chamber()));
        assertTrue(inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, sealedLike(71, "EDSE"))).isOk());
    }

    @Test
    void testAThumbnailOfARoomIsStoredWhateverItHolds() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.room(), "room thumbnail", generateData(100));

        for (final int length : new int[] { 1, 3, 69, 70, 300 }) {
            final byte[] image = generateData(length);
            final ProcessDataResponse stored = inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, image));
            assertTrue(stored.isOk(), length + ": " + stored.getReturnMessage());
        }
    }

    // =========================================================================
    // Inline content
    // =========================================================================

    @Test
    void testInlineContentIsRefusedInAChamberAndNothingElseIs() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final long objects = objects(circles.chamber());
        final long stored = stored(circles.chamber());

        final ProcessDataResponse added = inOwn(em -> prepareShareBean(em, settings).processData(addRequest(circles.chamber(), "inline", null, sealedLike(100, "EDSE"))));
        assertRefused(ReturnCode.ILLEGAL_ACTION, INLINE, added, "add with data");
        final ProcessDataResponse empty = inOwn(em -> prepareShareBean(em, settings).processData(addRequest(circles.chamber(), "inline empty", null, new byte[0])));
        assertRefused(ReturnCode.ILLEGAL_ACTION, INLINE, empty, "add with empty data");
        assertEquals(objects, objects(circles.chamber()));
        assertEquals(stored, stored(circles.chamber()));

        final String registered = object(token, circles.chamber(), "registered", null);
        final ProcessDataRequest update = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        update.setAction(Action.UPDATE);
        update.setDataId(registered);
        update.setData(sealedLike(100, "EDSE"));
        assertRefused(ReturnCode.ILLEGAL_ACTION, INLINE, inOwn(em -> prepareShareBean(em, settings).processData(update)), "update with data");
        assertEquals(0, single(CONTENT_OF_OBJECT, registered));

        // As today: a folder with data is told what it is told, and the data of an added folder is ignored.
        final String folder = folder(circles.chamber(), "a folder");
        final ProcessDataRequest folderUpdate = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        folderUpdate.setAction(Action.UPDATE);
        folderUpdate.setDataId(folder);
        folderUpdate.setData(sealedLike(100, "EDSE"));
        assertRefused(ReturnCode.ILLEGAL_ACTION, NO_FOLDER_CONTENT, inOwn(em -> prepareShareBean(em, settings).processData(folderUpdate)), "folder with data");
        final ProcessDataResponse folderWithData = inOwn(em -> prepareShareBean(em, settings).processData(
                addRequest(circles.chamber(), "folder with data", Constants.FOLDER_TYPENAME, sealedLike(100, "EDSE"))));
        assertTrue(folderWithData.isOk(), folderWithData.getReturnMessage());
        assertEquals(0, single(CONTENT_OF_OBJECT, folderWithData.getDataId()));

        // A rename and a registration have no data.
        final ProcessDataRequest rename = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        rename.setAction(Action.UPDATE);
        rename.setDataId(registered);
        rename.setDataName("renamed");
        assertTrue(inOwn(em -> prepareShareBean(em, settings).processData(rename)).isOk());
    }

    /** The order of the checks (operations/data.md): addData answers a taken name first, updateData the inline content first. */
    @Test
    void testTheOrderOfTheInlineRefusalAndTheNameChecks() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        object(token, circles.chamber(), "taken", null);
        final String other = object(token, circles.chamber(), "other", null);

        final ProcessDataResponse added = inOwn(em -> prepareShareBean(em, settings).processData(addRequest(circles.chamber(), "taken", null, sealedLike(100, "EDSE"))));
        assertFalse(added.isOk());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), added.getReturnCode(), "add: a taken name is answered before the inline content");
        assertNotEquals(INLINE, added.getReturnMessage());

        final ProcessDataRequest update = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        update.setAction(Action.UPDATE);
        update.setDataId(other);
        update.setDataName("taken");
        update.setData(sealedLike(100, "EDSE"));
        assertRefused(ReturnCode.ILLEGAL_ACTION, INLINE, inOwn(em -> prepareShareBean(em, settings).processData(update)), "update: the inline content is answered before the name");
    }

    @Test
    void testInlineContentIntoARoomWorksAsToday() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final byte[] bytes = generateData(40);
        final String added = object(token, circles.room(), "inline in a room", bytes);
        assertArrayEquals(bytes, read(token, added));

        final byte[] next = generateData(10);
        final ProcessDataRequest update = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        update.setAction(Action.UPDATE);
        update.setDataId(added);
        update.setData(next.clone());
        assertTrue(inOwn(em -> prepareShareBean(em, settings).processData(update)).isOk());
        assertArrayEquals(next, read(token, added));
    }

    // =========================================================================
    // Entries
    // =========================================================================

    @Test
    void testAnEntryOfAChamberNeedsTheHeader() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String chamber = circles.chamber();

        for (final String kind : new String[] { "chat", "status" }) {
            assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, addEntry(token, chamber, kind, sealedLike(69, "EDSE")), kind + " short");
            assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, addEntry(token, chamber, kind, sealedLike(100, "EDSX")), kind + " wrong start");
            assertEquals(0, single(ENTRIES_IN_CIRCLE, circleKey(chamber)), kind);
        }
        final EntryResponse chat = addEntry(token, chamber, "chat", sealedLike(70, "EDSE"));
        assertTrue(chat.isOk(), chat.getReturnMessage());
    }

    @Test
    void testAChangeOfAnEntryOfAChamberNeedsTheHeader() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String chamber = circles.chamber();
        final EntryResponse chat = addEntry(token, chamber, "chat", sealedLike(70, "EDSE"));
        assertTrue(chat.isOk(), chat.getReturnMessage());
        final String chatId = chat.getEntries().getFirst().getEntryId();
        final byte[] kept = sealedLike(120, "EDSE");
        final EntryResponse status = addEntry(token, chamber, "status", kept);
        assertTrue(status.isOk(), status.getReturnMessage());
        final String statusId = status.getEntries().getFirst().getEntryId();
        final long entries = single(ENTRIES_IN_CIRCLE, circleKey(chamber));
        final long stored = stored(chamber);

        // A change: shape first, then the size, then the name; a new name together with a bad content leaves the old name.
        final EntryRequest bad = body("chat", sealedLike(69, "EDSE"));
        bad.setName("a new name");
        assertRefused(ReturnCode.VERIFICATION_WARNING, TOO_SHORT, changeEntry(token, chamber, chatId, bad), "change short");
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, changeEntry(token, chamber, chatId, body("chat", sealedLike(200, "EDSX"))), "change wrong start");
        // The own entry of a Member of a MEMBER kind is replaced by an add: the same refusal, the old one stays.
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, addEntry(token, chamber, "status", sealedLike(200, "EDSX")), "replace wrong start");
        assertEquals(entries, single(ENTRIES_IN_CIRCLE, circleKey(chamber)));
        assertEquals(stored, stored(chamber));
        assertArrayEquals(kept, entryContent(token, chamber, statusId));
        assertNotEquals("a new name", entryName(token, chamber, chatId), "the name was not changed by the refused change");

        final EntryRequest good = body("chat", sealedLike(300, "EDSE"));
        good.setName("a new name");
        assertTrue(changeEntry(token, chamber, chatId, good).isOk());
        assertEquals("a new name", entryName(token, chamber, chatId));
        final byte[] replacement = sealedLike(150, "EDSE");
        assertTrue(addEntry(token, chamber, "status", replacement).isOk());
        assertArrayEquals(replacement, entryContent(token, chamber, statusId));
    }

    @Test
    void testAnEntryOfARoomIsStoredWhateverItHoldsWithinItsSize() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);

        for (final int length : new int[] { 1, 69, 70, 300 }) {
            final EntryResponse added = addEntry(token, circles.room(), "chat", generateData(length));
            assertTrue(added.isOk(), length + ": " + added.getReturnMessage());
            final String id = added.getEntries().getFirst().getEntryId();
            assertTrue(changeEntry(token, circles.room(), id, body("chat", generateData(length))).isOk(), "change " + length);
        }
        assertTrue(addEntry(token, circles.room(), "status", generateData(3)).isOk());
        assertTrue(addEntry(token, circles.room(), "status", generateData(5)).isOk());
    }

    // =========================================================================
    // The texts, and what stays
    // =========================================================================

    @Test
    void testTheTextsAreFixedAndNameNothing() {
        final Circles circles = circles();
        final byte[] token = session(MEMBER_1);
        final String file = object(token, circles.chamber(), "a name which must not be told", sealedLike(100, "EDSE"));
        final List<String> ids = List.of(circles.room(), circles.otherRoom(), circles.chamber(), circles.otherChamber(), file, MEMBER_1_ID, MEMBER_2_ID, MEMBER_1);
        final List<String> answers = new ArrayList<>();
        answers.add(crossing(Action.COPY, file, circles.room(), new ArrayList<>()).getReturnMessage());
        answers.add(crossing(Action.MOVE, file, circles.otherChamber(), new ArrayList<>()).getReturnMessage());
        answers.add(upload(token, file, sealedLike(10, "EDSE"), 10, null).getReturnMessage());
        answers.add(upload(token, file, sealedLike(10, "EDSE"), -1, null).getReturnMessage());
        answers.add(upload(token, file, sealedLike(100, "EDSX"), 100, null).getReturnMessage());
        answers.add(upload(token, file, sealedLike(100, "EDSX"), -1, null).getReturnMessage());
        answers.add(inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, sealedLike(100, "EDSX"))).getReturnMessage());
        answers.add(addEntry(token, circles.chamber(), "chat", sealedLike(100, "EDSX")).getReturnMessage());
        answers.add(inOwn(em -> prepareShareBean(em, settings).processData(addRequest(circles.chamber(), "inline", null, sealedLike(100, "EDSE")))).getReturnMessage());

        for (final String answer : answers) {
            assertTrue(List.of(CROSSING, TOO_SHORT, NO_HEADER, INLINE).contains(answer), "not a fixed text: " + answer);
            for (final String id : ids) {
                assertFalse(answer.contains(id), "the answer names " + id + ": " + answer);
            }
        }
        assertEquals(List.of(CROSSING, CROSSING, TOO_SHORT, TOO_SHORT, NO_HEADER, NO_HEADER, NO_HEADER, NO_HEADER, INLINE), answers);
    }

    @Test
    void testClearContentWhichIsInAChamberAlreadyIsReadAsBefore() throws SQLException {
        final String room = circle("was a room", false, false);
        final byte[] token = session(MEMBER_1);
        final byte[] clear = generateData(500);
        final String file = object(token, room, "clear", clear);
        // What an earlier stone left: content with its stone layer and its checksum, in a Circle which is a chamber.
        try (Connection connection = database.dataSource().getConnection()) {
            connection.setAutoCommit(false);
            final long id = single(CIRCLE_ID, room);
            try (PreparedStatement update = connection.prepareStatement(MAKE_A_CHAMBER)) {
                update.setLong(1, id);
                assertEquals(1, update.executeUpdate());
            }
            Seals.resealCircle(connection, id);
            connection.commit();
        }

        assertArrayEquals(clear, read(token, file));
        final ProcessDataResponse renamed = inOwn(em -> {
            final ProcessDataRequest rename = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            rename.setAction(Action.UPDATE);
            rename.setDataId(file);
            rename.setDataName("still clear");
            return prepareShareBean(em, settings).processData(rename);
        });
        assertTrue(renamed.isOk(), renamed.getReturnMessage());
        assertArrayEquals(clear, read(token, file));
        // The content is not rewritten, so a read is all there is; a replacement must have the header.
        assertRefused(ReturnCode.VERIFICATION_WARNING, NO_HEADER, upload(token, file, clear, clear.length, null), "a replacement of clear content");
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Circles circles() {
        final String suffix = String.format("%08x", UUID.randomUUID().getMostSignificantBits() & 0xffffffffL);
        return new Circles(circle("room " + suffix, false, true), circle("other room " + suffix, false, true),
                circle("chamber " + suffix, true, true), circle("other chamber " + suffix, true, true));
    }

    /** A Circle of member1; with the Trustees member2 (WRITE) and member3 (READ), and with the feature on, if asked for. */
    private String circle(final String name, final boolean chamber, final boolean members) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        if (chamber) {
            request.setChamber(true);
            request.setCircleKey(SHARED_VALUE);
        }
        final ProcessCircleResponse response = inOwn(em -> prepareManagementBean(em, settings).processCircle(request));
        assertTrue(response.isOk(), response.getReturnMessage());
        if (members) {
            addTrustee(response.getCircleId(), MEMBER_2_ID, TrustLevel.WRITE);
            addTrustee(response.getCircleId(), MEMBER_3_ID, TrustLevel.READ);
            final byte[] admin = session(Constants.ADMIN_ACCOUNT);
            final byte[] owner = session(MEMBER_1);
            inOwn(em -> new FeatureBean(em, settings, null, limit()).putFeature(admin, FEATURE, DECLARATION));
            final EDSResponse on = inOwn(em -> new FeatureBean(em, settings, null, limit()).setCircleFeature(owner, response.getCircleId(), FEATURE, FeatureState.ON));
            assertTrue(on.isOk(), on.getReturnMessage());
        }

        return response.getCircleId();
    }

    private void addTrustee(final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        final ProcessTrusteeResponse response = inOwn(em -> prepareManagementBean(em, settings).processTrustee(request));
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    /** A Data Object of member1; with content of a room's kind (inline) if it is in a room, else uploaded; hollow if given none. */
    private String object(final byte[] token, final String circleId, final String name, final byte[] bytes) {
        final boolean chamber = single("SELECT chamber FROM eds_circles WHERE external_id = ?", circleId) == 1;
        final ProcessDataRequest request = addRequest(circleId, name, null, (chamber || (bytes == null)) ? null : bytes.clone());
        final ProcessDataResponse added = inOwn(em -> prepareShareBean(em, settings).processData(request));
        assertTrue(added.isOk(), added.getReturnMessage());
        if (chamber && (bytes != null)) {
            final ProcessDataResponse uploaded = upload(token, added.getDataId(), bytes, bytes.length, null);
            assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        }

        return added.getDataId();
    }

    private String folder(final String circleId, final String name) {
        final ProcessDataRequest request = addRequest(circleId, name, Constants.FOLDER_TYPENAME, null);
        final ProcessDataResponse added = inOwn(em -> prepareShareBean(em, settings).processData(request));
        assertTrue(added.isOk(), added.getReturnMessage());

        return added.getDataId();
    }

    /** The thumbnail of a new Data Object of a room, which is a Data Object of its own. */
    private String thumbnailOf(final byte[] token, final String circleId, final String name) {
        final String file = object(token, circleId, name, generateData(50));
        final ProcessDataResponse stored = inOwn(em -> new ShareBean(em, settings).storeThumbnail(copy(token), file, PNG, generateData(20)));
        assertTrue(stored.isOk(), stored.getReturnMessage());

        return stored.getDataId();
    }

    private String entryIn(final String circleId, final String kind, final byte[] content) {
        final EntryResponse added = addEntry(session(MEMBER_1), circleId, kind, content);
        assertTrue(added.isOk(), added.getReturnMessage());

        return added.getEntries().getFirst().getEntryId();
    }

    private static ProcessDataRequest addRequest(final String circleId, final String name, final String type, final byte[] data) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, name, 0);
        if (type != null) {
            request.setTypeName(type);
        }
        request.setData(data);

        return request;
    }

    private static ProcessDataRequest copyRequest(final String account, final Action action, final String dataId, final String target, final String name) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(action);
        request.setDataId(dataId);
        request.setTargetCircleId(target);
        request.setDataName(name);

        return request;
    }

    private ProcessDataResponse crossing(final Action action, final String dataId, final String target, final List<DataChange> announced) {
        return crossing(action, dataId, target, announced, "crossed " + UUID.randomUUID());
    }

    private ProcessDataResponse crossing(final Action action, final String dataId, final String target, final List<DataChange> announced, final String name) {
        final ProcessDataRequest request = copyRequest(MEMBER_1, action, dataId, target, name);

        return inOwn(em -> new ShareBean(em, null, null, null, new RecordingEvent(announced), new AuthLimitBean(em, settings)).processData(request));
    }

    private ProcessDataResponse upload(final byte[] token, final String dataId, final byte[] bytes, final long length, final String ifMatch) {
        return inOwn(em -> new ShareBean(em, settings).uploadContent(copy(token), dataId, new ByteArrayInputStream(bytes), length, ifMatch));
    }

    private ProcessDataResponse upload(final byte[] token, final String dataId, final byte[] bytes, final long length, final String ifMatch, final String ifNoneMatch) {
        return inOwn(em -> new ShareBean(em, settings).uploadContent(copy(token), dataId, new ByteArrayInputStream(bytes), length, ifMatch, ifNoneMatch));
    }

    private byte[] read(final byte[] token, final String dataId) {
        final FetchDataRequest request = prepareSessionRequest(FetchDataRequest.class, token);
        request.setDataId(dataId);
        final FetchDataResponse response = inOwn(em -> new ShareBean(em, settings).fetchData(request));
        assertTrue(response.isOk(), response.getReturnMessage());

        return (response.getData() != null) ? response.getData() : new byte[0];
    }

    private EntryResponse addEntry(final byte[] token, final String circleId, final String kind, final byte[] content) {
        return inOwn(em -> new FeatureBean(em, settings, null, limit()).addEntry(copy(token), circleId, FEATURE, body(kind, content)));
    }

    private EntryResponse changeEntry(final byte[] token, final String circleId, final String entryId, final EntryRequest body) {
        return inOwn(em -> new FeatureBean(em, settings, null, limit()).changeEntry(copy(token), circleId, FEATURE, entryId, body));
    }

    private byte[] entryContent(final byte[] token, final String circleId, final String entryId) {
        return Base64.getDecoder().decode(entryOf(token, circleId, entryId).getContent());
    }

    private String entryName(final byte[] token, final String circleId, final String entryId) {
        return entryOf(token, circleId, entryId).getName();
    }

    private net.haugr.eds.api.dtos.Entry entryOf(final byte[] token, final String circleId, final String entryId) {
        final EntryResponse response = inOwn(em -> new FeatureBean(em, settings, null, limit()).entry(copy(token), circleId, FEATURE, entryId));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getEntries().getFirst();
    }

    private static EntryRequest body(final String kind, final byte[] content) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setContent(Base64.getEncoder().encodeToString(content));

        return body;
    }

    private static byte[] bytesOf(final int length) {
        return generateData(length);
    }

    /** Bytes which begin with the given four, as the header of the convention does, and go on at random; the given length. */
    private static byte[] sealedLike(final int length, final String start) {
        final byte[] bytes = generateData(length);
        System.arraycopy(start.getBytes(StandardCharsets.US_ASCII), 0, bytes, 0, 4);

        return bytes;
    }

    private static byte[] sealedLikeOrEmpty(final int length) {
        return (length >= 4) ? sealedLike(length, "EDSE") : new byte[length];
    }

    private static void assertRefused(final ReturnCode code, final String text, final EDSResponse response, final String where) {
        assertEquals(code.getCode(), response.getReturnCode(), where + ": " + response.getReturnMessage());
        assertEquals(text, response.getReturnMessage(), where);
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = inOwn(em -> prepareManagementBean(em, settings).processMember(request));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }

    /** The Session token is overwritten by what uses it: each use has a copy. */
    private static byte[] copy(final byte[] token) {
        return Arrays.copyOf(token, token.length);
    }

    private static <T> T inOwn(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                // A request which fails is rolled back, as the stone's own transaction is.
                if (!(result instanceof EDSResponse response) || response.isOk()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static long circleKey(final String circleId) {
        return single(CIRCLE_ID, circleId);
    }

    private static long stored(final String circleId) {
        return single(STORED_BYTES, circleKey(circleId));
    }

    private static long objects(final String circleId) {
        return single(OBJECTS_IN_CIRCLE, circleKey(circleId));
    }

    private static long content(final String circleId) {
        return single(CONTENT_IN_CIRCLE, circleKey(circleId));
    }

    private static long single(final String statement, final Object... parameters) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement)) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No result of " + statement);
                }
                return result.getLong(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A body which gives its bytes in small parts, as a slow client does. */
    private static final class SmallWrites extends InputStream {

        private final byte[] bytes;
        private final int part;
        private int position = 0;

        private SmallWrites(final byte[] bytes, final int part) {
            this.bytes = bytes;
            this.part = part;
        }

        @Override
        public int read() {
            return (position < bytes.length) ? (bytes[position++] & 0xff) : -1;
        }

        @Override
        public int read(final byte[] target, final int offset, final int length) {
            if (position >= bytes.length) {
                return -1;
            }
            // The first four bytes come in parts, the rest as it is asked for.
            final int wanted = (position < 4) ? Math.min(part, length) : length;
            final int count = Math.min(wanted, bytes.length - position);
            System.arraycopy(bytes, position, target, offset, count);
            position += count;

            return count;
        }
    }
}
