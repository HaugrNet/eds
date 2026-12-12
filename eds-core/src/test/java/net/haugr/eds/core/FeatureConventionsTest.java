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

import net.haugr.eds.core.features.EntryQuery;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.features.FeatureDeclaration;
import org.junit.jupiter.api.Test;

/**
 * <p>The declarations which Rune and Tolk bring along (FEATURES.md, "The
 * features"): the stone accepts them, and the chat's declaration lets a
 * client do what the chat of the stone did, with the stone knowing nothing
 * of a chat.</p>
 *
 * <p>The declarations are Rune's files; without Rune's sources these tests
 * are skipped.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FeatureConventionsTest extends DatabaseSetup {

    private static final Path DECLARATIONS = Path.of("..", "eds-quarkus", "src", "main", "webui", "src", "features", "declarations");
    private static final String TALK = "chat";
    private static final String LOCATION = "location";

    @Test
    void testTheStoneAcceptsTheFourDeclarations() throws IOException {
        final int largest = (int) settings.getDataMaxInlineSize();

        final FeatureDeclaration chat = FeatureDeclaration.parse(read("chat"), largest);
        assertEquals("chat", chat.name());
        assertEquals(List.of("message", "reaction", "receipt"), List.copyOf(chat.kinds().keySet()));
        assertEquals(2000, chat.signals());
        assertEquals(FeatureDeclaration.Keep.MEMBER_ABOUT, chat.kind("reaction").keep());
        assertEquals("message", chat.kind("reaction").about());
        assertEquals(FeatureDeclaration.Keep.MEMBER, chat.kind("receipt").keep());
        assertEquals(TrustLevel.READ, chat.kind("receipt").add());

        final FeatureDeclaration calendar = FeatureDeclaration.parse(read("calendar"), largest);
        assertEquals(List.of("event", "activity"), List.copyOf(calendar.kinds().keySet()));
        assertFalse(calendar.hasSignals());
        assertTrue(calendar.kind("event").change().contains(FeatureDeclaration.Who.AUTHOR));
        assertEquals(TrustLevel.ADMIN, calendar.kind("activity").add());

        final FeatureDeclaration location = FeatureDeclaration.parse(read("location"), largest);
        assertEquals(List.of("position", "track"), List.copyOf(location.kinds().keySet()));
        assertEquals(FeatureDeclaration.Keep.MEMBER, location.kind("position").keep());
        assertEquals(FeatureDeclaration.Keep.AGE, location.kind("track").keep());
        assertEquals(86400, location.kind("track").keepValue());
        assertTrue(location.kind("track").change().isEmpty());
        assertEquals(TrustLevel.READ, location.kind("position").add());

        final FeatureDeclaration plans = FeatureDeclaration.parse(read("plans"), largest);
        assertEquals(List.of("plan", "item", "expense", "payment", "confirmation"), List.copyOf(plans.kinds().keySet()));
        assertEquals(List.of(FeatureDeclaration.Who.AUTHOR, FeatureDeclaration.Who.ADMINISTRATORS), List.copyOf(plans.kind("plan").close()));
        assertEquals("plan", plans.kind("expense").about());
        assertEquals("payment", plans.kind("confirmation").about());
        assertEquals(List.of(FeatureDeclaration.Who.AUTHOR), List.copyOf(plans.kind("expense").change()));
        assertTrue(plans.kind("confirmation").change().isEmpty());
    }

    /** The Tickets feature (R-TICKETS-1) needs no change of the stone: its file is a declaration the stone parses as it is. */
    @Test
    void testTheStoneAcceptsTheTicketsDeclaration() throws IOException {
        final FeatureDeclaration tickets = FeatureDeclaration.parse(read("tickets"), (int) settings.getDataMaxInlineSize());
        assertEquals("tickets", tickets.name());
        assertEquals(1, tickets.version());
        assertFalse(tickets.hasSignals());
        assertEquals(List.of("ticket", "comment", "link"), List.copyOf(tickets.kinds().keySet()));
        assertTrue(read("tickets").length() < 16384);

        final EnumSet<FeatureDeclaration.Who> authorAndAdministrators = EnumSet.of(FeatureDeclaration.Who.AUTHOR, FeatureDeclaration.Who.ADMINISTRATORS);
        final FeatureDeclaration.Kind ticket = tickets.kind("ticket");
        assertEquals(TrustLevel.WRITE, ticket.add());
        assertEquals(EnumSet.of(FeatureDeclaration.Who.ADDERS), EnumSet.copyOf(ticket.change()));
        assertEquals(authorAndAdministrators, EnumSet.copyOf(ticket.remove()));
        assertEquals(FeatureDeclaration.Keep.ALL, ticket.keep());
        assertEquals(65536, ticket.size());

        final FeatureDeclaration.Kind comment = tickets.kind("comment");
        assertEquals(TrustLevel.WRITE, comment.add());
        assertEquals(EnumSet.of(FeatureDeclaration.Who.AUTHOR), EnumSet.copyOf(comment.change()));
        assertEquals(authorAndAdministrators, EnumSet.copyOf(comment.remove()));
        assertEquals("ticket", comment.about());
        assertEquals(16384, comment.size());

        // A link is made or removed, never changed; everyone who may add one may remove one.
        final FeatureDeclaration.Kind link = tickets.kind("link");
        assertEquals(TrustLevel.WRITE, link.add());
        assertTrue(link.change().isEmpty());
        assertEquals(EnumSet.of(FeatureDeclaration.Who.ADDERS), EnumSet.copyOf(link.remove()));
        assertEquals("ticket", link.about());
        assertEquals(512, link.size());
    }

    // =========================================================================
    // What the chat of the stone did (PLAN.md, L4 and "After L5"), with the
    // chat's declaration: sending, the history in pages, editing and
    // deleting by the author only, reactions, read markers and unread
    // messages, and typing.
    // =========================================================================

    @Test
    void testTheChatSendsAndReadsTheHistoryInPages() throws IOException {
        final FeatureBean features = chat();

        // Sending needs WRITE; the stone notes who and when.
        final Messages messages = messages(features);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), add(features, MEMBER_3, "message", null, "{\"v\":1,\"text\":\"Not allowed\"}").getReturnCode());
        assertEquals(MEMBER_2_ID, messages.first().getMemberId());
        assertEquals(MEMBER_2, messages.first().getAccountName());
        assertNotNull(messages.first().getAdded());

        // The history is read with READ, in pages which go backwards.
        final List<Entry> newest = features.entries(session(MEMBER_3), CIRCLE_1_ID, TALK, EntryQuery.all().kind("message").limit(2)).getEntries();
        assertEquals(List.of(messages.third().getEntryId(), messages.second().getEntryId()), newest.stream().map(Entry::getEntryId).toList());
        final List<Entry> earlier = features.entries(session(MEMBER_3), CIRCLE_1_ID, TALK, EntryQuery.all().kind("message").before(messages.second().getPosition()).limit(2)).getEntries();
        assertEquals(List.of(messages.first().getEntryId()), earlier.stream().map(Entry::getEntryId).toList());
    }

    @Test
    void testOnlyItsAuthorEditsAMessageAndAnAdministratorMayDeleteIt() throws IOException {
        final FeatureBean features = chat();
        final Entry second = messages(features).second();

        // Not an administrator.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.changeEntry(session(MEMBER_1), CIRCLE_1_ID, TALK, second.getEntryId(), body(null, null, "{}")).getReturnCode());
        final Entry edited = features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, TALK, second.getEntryId(), body(null, null, "{\"v\":1,\"text\":\"Fixed\"}")).getEntries().getFirst();
        assertNotNull(edited.getChanged());
        assertEquals(second.getPosition(), edited.getPosition());
        // Deleting is for the author and the administrators (R5-FEAT-4), not for another Member who may write, nor for a reader.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, TALK, second.getEntryId()).getReturnCode());
        final EntryResponse deleted = features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, TALK, second.getEntryId());
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
    }

    // =========================================================================
    // Who removes what (R5-FEAT-4): the administrators of the room remove a
    // position, a track and a message of another Member; the author's rule
    // stays. What goes when the author leaves is LeaverEntriesTest.
    // =========================================================================

    @Test
    void testTheShippedDeclarationsSayWhoRemovesAndWhatGoesWhenTheAuthorLeaves() throws IOException {
        final int largest = (int) settings.getDataMaxInlineSize();
        final EnumSet<FeatureDeclaration.Who> authorAndAdministrators = EnumSet.of(FeatureDeclaration.Who.AUTHOR, FeatureDeclaration.Who.ADMINISTRATORS);

        final FeatureDeclaration location = FeatureDeclaration.parse(read(LOCATION), largest);
        final FeatureDeclaration chat = FeatureDeclaration.parse(read(TALK), largest);
        // A new version, so the Stone Administrators are offered the update.
        assertEquals(2, location.version());
        assertEquals(2, chat.version());
        for (final String kind : List.of("position", "track")) {
            assertEquals(authorAndAdministrators, EnumSet.copyOf(location.kind(kind).remove()), kind);
            assertEquals(FeatureDeclaration.Leave.REMOVE, location.kind(kind).leave(), kind);
        }
        assertEquals(authorAndAdministrators, EnumSet.copyOf(chat.kind("message").remove()));
        // The messages of a Member who left stay: only an administrator removes them.
        assertEquals(EnumSet.of(FeatureDeclaration.Who.AUTHOR), EnumSet.copyOf(chat.kind("reaction").remove()));
        assertTrue(chat.kind("receipt").remove().isEmpty());
        for (final FeatureDeclaration.Kind kind : chat.kinds().values()) {
            assertEquals(FeatureDeclaration.Leave.KEEP, kind.leave(), kind.name());
        }
        for (final String name : List.of("calendar", "plans", "calls", "tickets", "documents")) {
            for (final FeatureDeclaration.Kind kind : FeatureDeclaration.parse(read(name), largest).kinds().values()) {
                assertEquals(FeatureDeclaration.Leave.KEEP, kind.leave(), name + "." + kind.name());
            }
        }
    }

    /**
     * The presence line of the Documents pane (R-DOCS-1) needs the stone's signal relay and so a feature, but no stone code:
     * its file is a declaration the stone parses as it is. A feature needs a kind, so it has one which is never written.
     */
    @Test
    void testTheStoneAcceptsTheDocumentsDeclaration() throws IOException {
        final FeatureDeclaration documents = FeatureDeclaration.parse(read("documents"), (int) settings.getDataMaxInlineSize());
        assertEquals("documents", documents.name());
        assertEquals(1, documents.version());
        assertTrue(documents.hasSignals());
        assertEquals(2000, documents.signals());
        assertEquals(List.of("unused"), List.copyOf(documents.kinds().keySet()));
        // Only an administrator can add an entry of it, and it keeps one at most: it is a declaration, not data.
        assertEquals(TrustLevel.ADMIN, documents.kind("unused").add());
        assertEquals(64, documents.kind("unused").size());
    }

    @Test
    void testAnAdministratorRemovesThePositionTheTrackAndTheMessageOfAnother() throws IOException {
        final FeatureBean features = chat();
        locationOn(features);
        final Entry position = addTo(features, LOCATION, MEMBER_2, "position", "{\"v\":1}").getEntries().getFirst();
        final Entry track = addTo(features, LOCATION, MEMBER_2, "track", "{\"v\":1}").getEntries().getFirst();
        final Entry message = messages(features).first();
        add(features, MEMBER_1, "reaction", message.getEntryId(), "{\"v\":1,\"reactions\":[\"+1\"]}");

        final EntryResponse removedPosition = features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, LOCATION, position.getEntryId());
        assertTrue(removedPosition.isOk(), removedPosition.getReturnMessage());
        final EntryResponse removedTrack = features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, LOCATION, track.getEntryId());
        assertTrue(removedTrack.isOk(), removedTrack.getReturnMessage());
        // The message goes with the reaction to it.
        final EntryResponse removedMessage = features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, TALK, message.getEntryId());
        assertTrue(removedMessage.isOk(), removedMessage.getReturnMessage());
        assertEquals(2, removedMessage.getEntries().size());
        assertTrue(features.entries(session(MEMBER_1), CIRCLE_1_ID, LOCATION, EntryQuery.all()).getEntries().isEmpty());
    }

    @Test
    void testAnotherMemberWhoWritesAndAReaderRemoveNoPositionTrackOrMessageOfAnother() throws IOException {
        final FeatureBean features = chat();
        locationOn(features);
        final Entry position = addTo(features, LOCATION, MEMBER_2, "position", "{\"v\":1}").getEntries().getFirst();
        final Entry track = addTo(features, LOCATION, MEMBER_2, "track", "{\"v\":1}").getEntries().getFirst();
        final Entry readers = addTo(features, LOCATION, MEMBER_3, "position", "{\"v\":1}").getEntries().getFirst();
        final Entry message = messages(features).first();

        // MEMBER_2 writes, MEMBER_3 reads: neither is an administrator, and neither is the author.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, LOCATION, readers.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, LOCATION, position.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, LOCATION, track.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, TALK, message.getEntryId()).getReturnCode());
        assertEquals(3, features.entries(session(MEMBER_1), CIRCLE_1_ID, LOCATION, EntryQuery.all()).getEntries().size());
    }

    @Test
    void testAnotherMemberWhoMayWriteButIsNeitherAuthorNorAdministratorRemovesNoMessage() throws IOException {
        final FeatureBean features = chat();
        locationOn(features);
        final Entry message = messages(features).first();
        final Entry position = addTo(features, LOCATION, MEMBER_2, "position", "{\"v\":1}").getEntries().getFirst();
        final ProcessTrusteeRequest raise = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        raise.setAction(Action.ALTER);
        raise.setCircleId(CIRCLE_1_ID);
        raise.setMemberId(MEMBER_3_ID);
        raise.setTrustLevel(TrustLevel.WRITE);
        assertTrue(prepareManagementBean().processTrustee(raise).isOk());

        // MEMBER_3 may write now, so the refusal is for what they are not: the author, or an administrator.
        final Entry own = add(features, MEMBER_3, "message", null, "{\"v\":1,\"text\":\"Mine\"}").getEntries().getFirst();
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, TALK, message.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, LOCATION, position.getEntryId()).getReturnCode());
        assertTrue(features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, TALK, own.getEntryId()).isOk());
    }

    @Test
    void testAMemberLoweredToReadRemovesTheirPositionAndTrackButNotTheirMessage() throws IOException {
        final FeatureBean features = chat();
        locationOn(features);
        final Entry position = addTo(features, LOCATION, MEMBER_2, "position", "{\"v\":1}").getEntries().getFirst();
        final Entry track = addTo(features, LOCATION, MEMBER_2, "track", "{\"v\":1}").getEntries().getFirst();
        final Entry message = messages(features).first();
        final ProcessTrusteeRequest lower = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        lower.setAction(Action.ALTER);
        lower.setCircleId(CIRCLE_1_ID);
        lower.setMemberId(MEMBER_2_ID);
        lower.setTrustLevel(TrustLevel.READ);
        assertTrue(prepareManagementBean().processTrustee(lower).isOk());

        // Adding a position or a track needs READ, so the author keeps the right to remove them; a message needs WRITE.
        assertTrue(features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, LOCATION, position.getEntryId()).isOk());
        assertTrue(features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, LOCATION, track.getEntryId()).isOk());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, TALK, message.getEntryId()).getReturnCode());
        assertTrue(features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, TALK, message.getEntryId()).isOk());
    }

    @Test
    void testAnAdministratorRemovesNothingInAReadOnlyFeature() throws IOException {
        // This is why the entries of a Member who left are also swept in a read-only feature (LeaverEntriesTest).
        final FeatureBean features = chat();
        locationOn(features);
        final Entry position = addTo(features, LOCATION, MEMBER_2, "position", "{\"v\":1}").getEntries().getFirst();
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, LOCATION, FeatureState.READONLY).isOk());

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, LOCATION, position.getEntryId()).getReturnCode());
    }

    @Test
    void testOneReactionPerMemberAndMessage() throws IOException {
        final FeatureBean features = chat();
        final Entry second = messages(features).second();

        // A reaction: one entry per Member about each message, which they
        // change to give another or take one back.
        final Entry reaction = add(features, MEMBER_1, "reaction", second.getEntryId(), "{\"v\":1,\"reactions\":[\"+1\"]}").getEntries().getFirst();
        final Entry again = add(features, MEMBER_1, "reaction", second.getEntryId(), "{\"v\":1,\"reactions\":[\"+1\",\"heart\"]}").getEntries().getFirst();
        assertEquals(reaction.getEntryId(), again.getEntryId());
        // Reactions need WRITE, as they did.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), add(features, MEMBER_3, "reaction", second.getEntryId(), "{\"v\":1,\"reactions\":[\"+1\"]}").getReturnCode());
        assertEquals(1, features.entries(session(MEMBER_3), CIRCLE_1_ID, TALK, EntryQuery.all().kind("reaction").about(second.getEntryId())).getEntries().size());
    }

    @Test
    void testReadMarkersAndUnreadMessages() throws IOException {
        final FeatureBean features = chat();
        final Messages messages = messages(features);
        final Entry first = messages.first();
        final Entry third = messages.third();

        // A read marker per Member, also for one who may only read; what is
        // unread is counted after it.
        assertEquals(3L, features.count(session(MEMBER_3), CIRCLE_1_ID, TALK, "message", null).getCount());
        final Entry receipt = add(features, MEMBER_3, "receipt", null, "{\"v\":1,\"received\":" + third.getPosition() + ",\"read\":" + first.getPosition() + "}").getEntries().getFirst();
        assertEquals(2L, features.count(session(MEMBER_3), CIRCLE_1_ID, TALK, "message", first.getPosition()).getCount());
        final Entry moved = add(features, MEMBER_3, "receipt", null, "{\"v\":1,\"received\":" + third.getPosition() + ",\"read\":" + third.getPosition() + "}").getEntries().getFirst();
        assertEquals(receipt.getEntryId(), moved.getEntryId());
        assertEquals(0L, features.count(session(MEMBER_3), CIRCLE_1_ID, TALK, "message", third.getPosition()).getCount());
        // The markers of all, for "read by all".
        add(features, MEMBER_2, "receipt", null, "{\"v\":1,\"received\":1,\"read\":1}");
        assertEquals(2, features.entries(session(MEMBER_1), CIRCLE_1_ID, TALK, EntryQuery.all().kind("receipt")).getEntries().size());
    }

    @Test
    void testADeletedMessageTakesItsReactionsAlong() throws IOException {
        final FeatureBean features = chat();
        final Messages messages = messages(features);
        final Entry second = messages.second();
        add(features, MEMBER_1, "reaction", second.getEntryId(), "{\"v\":1,\"reactions\":[\"+1\"]}");
        add(features, MEMBER_3, "receipt", null, "{\"v\":1,\"received\":" + messages.third().getPosition() + ",\"read\":" + messages.third().getPosition() + "}");
        add(features, MEMBER_2, "receipt", null, "{\"v\":1,\"received\":1,\"read\":1}");

        // The message and its reaction go; the markers stay.
        final EntryResponse deleted = features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, TALK, second.getEntryId());
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        assertEquals(2, deleted.getEntries().size());
        assertEquals(2L, features.count(session(MEMBER_3), CIRCLE_1_ID, TALK, "message", null).getCount());
        assertEquals(2L, features.count(session(MEMBER_3), CIRCLE_1_ID, TALK, "receipt", null).getCount());
    }

    @Test
    void testTypingIsASignal() throws IOException {
        final FeatureBean features = chat();

        // At most one in two seconds.
        assertEquals(2000L, features.signal(session(MEMBER_3), CIRCLE_1_ID, TALK));
    }


    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /** The three messages the chat tests start with; the third replies to the first. */
    private record Messages(Entry first, Entry second, Entry third) {}

    /** The stone offers the chat, and circle1 has it switched on. */
    private FeatureBean chat() throws IOException {
        final FeatureBean features = new FeatureBean(entityManager, settings);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), TALK, read("chat")).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, TALK, FeatureState.ON).isOk());
        return features;
    }

    /** The stone offers the location, and circle1 has it switched on. */
    private void locationOn(final FeatureBean features) throws IOException {
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), LOCATION, read(LOCATION)).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, LOCATION, FeatureState.ON).isOk());
    }

    private EntryResponse addTo(final FeatureBean features, final String feature, final String account, final String kind, final String text) {
        final EntryResponse added = features.addEntry(session(account), CIRCLE_1_ID, feature, body(kind, null, text));
        assertTrue(added.isOk(), added.getReturnMessage());
        return added;
    }

    private Messages messages(final FeatureBean features) {
        final Entry first = add(features, MEMBER_2, "message", null, "{\"v\":1,\"text\":\"Hello Circle\"}").getEntries().getFirst();
        final Entry second = add(features, MEMBER_2, "message", null, "{\"v\":1,\"text\":\"Second\"}").getEntries().getFirst();
        final Entry third = add(features, MEMBER_1, "message", null, "{\"v\":1,\"text\":\"Third\",\"reply\":\"" + first.getEntryId() + "\"}").getEntries().getFirst();
        return new Messages(first, second, third);
    }

    private static String read(final String feature) throws IOException {
        final Path file = DECLARATIONS.resolve(feature + ".json");
        assumeTrue(Files.exists(file), "Rune's sources aren't here: " + file);
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private EntryResponse add(final FeatureBean features, final String account, final String kind, final String about, final String text) {
        return features.addEntry(session(account), CIRCLE_1_ID, TALK, body(kind, about, text));
    }

    private static EntryRequest body(final String kind, final String about, final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setAbout(about);
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        return body;
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }
}
