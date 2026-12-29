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
import net.haugr.eds.core.features.FeatureDeclaration;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.dtos.Metadata;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.requests.DeclareFeatureRequest;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.FeatureResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.FeatureManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.stream.WriteLimit;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.features.FeatureEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>Features (FEATURES.md): a feature is a declaration, and the stone stores and
 * guards its entries by the rules of it, without knowing what they are.
 * These tests go through every rule of the fixed set.</p>
 *
 * <p>In the test data, member1 administers circle1, member2 may write in
 * it, member3 may read, and member4 isn't in it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FeaturesTest extends DatabaseSetup {

    private static final String BOARD = "board";
    private static final String REPLACED = "The feature 'board' was successfully replaced.";
    private static final String PHOTO = "photo";
    private static final String THREAD = "thread";
    private static final String TURNS = "turns";
    private static final String THREAD_DECLARATION = """
            {"feature": "thread", "version": 1, "kinds": {
              "topic": {"add": "WRITE", "close": ["administrators"], "size": 100},
              "reply": {"add": "WRITE", "about": "topic", "close": ["administrators"], "size": 100}
            }}""";
    private static final String CALLS_DECLARATION = """
            {"feature": "calls", "version": 1, "kinds": {
              "relay": {"add": "WRITE", "size": 100}
            }}""";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "signals": 1000, "kinds": {
              "note":   {"add": "WRITE", "change": ["author"], "remove": ["author", "administrators"], "close": ["administrators"], "size": 100},
              "pin":    {"add": "ADMIN", "change": ["adders"], "remove": ["adders"], "size": 100},
              "vote":   {"add": "READ", "change": ["author"], "remove": ["author"], "about": "note", "keep": "member-about", "size": 10},
              "status": {"add": "READ", "change": ["author"], "keep": "member", "size": 50},
              "log":    {"add": "WRITE", "keep": "count:3", "size": 50},
              "tick":   {"add": "WRITE", "keep": "age:3600", "size": 50}
            }}""";

    /** The board which keeps a note for one second only: a listing deletes those which are there. */
    private static final String KEEPS_LESS = DECLARATION.replace("\"note\":   {", "\"note\":   {\"keep\": \"age:1\", ");

    private static final String ALBUM = "album";
    private static final int MIB = 1024 * 1024;
    /** The content of a photo: thirteen of them are 26 MiB, more than the content of a page may be. */
    private static final int PHOTO_BYTES = 2 * MIB;
    private static final int PHOTOS = 13;
    private static final String ALBUM_DECLARATION = """
            {"feature": "album", "version": 1, "kinds": {
              "photo":   {"add": "WRITE", "size": 2097152},
              "caption": {"add": "WRITE", "size": 100},
              "cover":   {"add": "WRITE", "change": ["author"], "keep": "member", "size": 100}
            }}""";

    // =========================================================================
    // The features of the stone
    // =========================================================================

    @Test
    void testOnlyTheStoneAdministratorDeclaresFeatures() {
        final FeatureBean features = features();

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.putFeature(session(MEMBER_1), BOARD, DECLARATION).getReturnCode());
        final FeatureResponse added = features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION);
        assertTrue(added.isOk(), added.getReturnMessage());
        assertEquals("The feature 'board' was successfully added.", added.getReturnMessage());

        // Every Member reads what the stone offers.
        final FeatureResponse offered = features.features(session(MEMBER_3));
        assertTrue(offered.isOk());
        assertEquals(1, offered.getFeatures().size());
        assertEquals(BOARD, offered.getFeatures().getFirst().getName());
        assertEquals(1, offered.getFeatures().getFirst().getVersion());
        assertEquals(DECLARATION, offered.getFeatures().getFirst().getDeclaration());

        // A declaration is replaced, and counts from then on.
        final FeatureResponse replaced = features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION.replace("\"version\": 1", "\"version\": 2"));
        assertEquals(REPLACED, replaced.getReturnMessage());
        assertEquals(2, features.features(session(MEMBER_3)).getFeatures().getFirst().getVersion());
    }

    @Test
    void testAReplacementAsksForThePassphraseWhenTheSwitchIsOn() {
        final FeatureBean features = asking();
        // The feature is new, so a Session is enough to offer it.
        on(features);
        final Entry first = add(features, MEMBER_2, "note", null, null, "first").getEntries().getFirst();
        final Entry second = add(features, MEMBER_2, "note", null, null, "second").getEntries().getFirst();
        entityManager.flush();
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added)").executeUpdate();
        entityManager.clear();

        assertAsksForThePassphrase(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, KEEPS_LESS));
        assertAsksForThePassphrase(features.declareFeature(bySession(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS)));

        entityManager.flush();
        entityManager.clear();
        assertEquals(DECLARATION, features.features(session(MEMBER_3)).getFeatures().getFirst().getDeclaration());
        final List<Entry> listed = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().oldestFirst(true)).getEntries();
        assertEquals(List.of(first.getEntryId(), second.getEntryId()), listed.stream().map(Entry::getEntryId).toList());
    }

    @Test
    void testThePassphraseReplacesADeclarationWhenTheSwitchIsOn() {
        final FeatureBean features = asking();
        offer(features);

        final FeatureResponse replaced = features.declareFeature(byPassphrase(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS));

        assertTrue(replaced.isOk(), replaced.getReturnMessage());
        assertEquals(REPLACED, replaced.getReturnMessage());
        assertEquals(KEEPS_LESS, replaced.getFeatures().getFirst().getDeclaration());
        assertEquals(KEEPS_LESS, features.features(session(MEMBER_3)).getFeatures().getFirst().getDeclaration());
    }

    @Test
    void testAWrongPassphraseReplacesNothingAndIsCountedAsAFailedLogin() {
        final Settings mine = switchedOn();
        mine.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "1");
        final FeatureBean features = new FeatureBean(entityManager, mine);
        offer(features);
        final DeclareFeatureRequest wrong = byPassphrase(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS);
        wrong.setCredential(credentialOf("a wrong passphrase"));

        final FeatureResponse refused = features.declareFeature(wrong);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        // One failure locks the account here: now the right passphrase is refused as well.
        final FeatureResponse locked = features.declareFeature(byPassphrase(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), locked.getReturnCode(), locked.getReturnMessage());
        assertEquals(DECLARATION, features.features(session(MEMBER_3)).getFeatures().getFirst().getDeclaration());
    }

    @Test
    void testTheCredentialOfADeclarationIsClearedWhateverTheAnswer() {
        final FeatureBean features = asking();
        offer(features);
        final DeclareFeatureRequest wrong = byPassphrase(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS);
        wrong.setCredential(credentialOf("a wrong passphrase"));

        assertClearsTheCredential(features, byPassphrase(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS), ReturnCode.SUCCESS);
        assertClearsTheCredential(features, bySession(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS), ReturnCode.VERIFICATION_WARNING);
        assertClearsTheCredential(features, wrong, ReturnCode.AUTHENTICATION_WARNING);
    }

    @Test
    void testNobodyIsAskedForThePassphraseForNothing() {
        final FeatureBean features = asking();

        // A new feature has no entries: the Session adds it, by either way.
        final FeatureResponse added = features.declareFeature(bySession(Constants.ADMIN_ACCOUNT, BOARD, DECLARATION));
        assertEquals("The feature 'board' was successfully added.", added.getReturnMessage());
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "calls", CALLS_DECLARATION).isOk());

        // Who may not replace it at all is told so.
        for (final FeatureResponse refused : List.of(features.putFeature(session(MEMBER_1), BOARD, KEEPS_LESS),
                features.declareFeature(bySession(MEMBER_1, BOARD, KEEPS_LESS)), features.declareFeature(byPassphrase(MEMBER_1, BOARD, KEEPS_LESS)))) {
            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        }

        // What is no declaration of the feature is refused with its own text.
        for (final String declaration : List.of("{}", CALLS_DECLARATION)) {
            final FeatureResponse refused = features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, declaration);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
            assertFalse(refused.getReturnMessage().contains("Passphrase"), refused.getReturnMessage());
            assertEquals(refused.getReturnMessage(), features.declareFeature(bySession(Constants.ADMIN_ACCOUNT, BOARD, declaration)).getReturnMessage());
        }
    }

    @Test
    void testASessionAndThePassphraseReplaceADeclarationWhenTheSwitchIsOff() {
        final FeatureBean features = features();
        offer(features);

        assertEquals(REPLACED, features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, KEEPS_LESS).getReturnMessage());
        for (final DeclareFeatureRequest request : List.of(bySession(Constants.ADMIN_ACCOUNT, BOARD, DECLARATION), byPassphrase(Constants.ADMIN_ACCOUNT, BOARD, KEEPS_LESS))) {
            final String declaration = request.getDeclaration();
            assertEquals(REPLACED, features.declareFeature(request).getReturnMessage());
            assertEquals(declaration, features.features(session(MEMBER_3)).getFeatures().getFirst().getDeclaration());
        }
    }

    @Test
    void testADeclarationNeedsARequestWithTheNameOfTheFeature() {
        final FeatureBean features = features();

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.declareFeature(null).getReturnCode());
        for (final String name : new String[] { null, "", "n".repeat(Constants.MAX_FEATURE_NAME_LENGTH + 1) }) {
            final FeatureResponse refused = features.declareFeature(byPassphrase(Constants.ADMIN_ACCOUNT, name, DECLARATION));
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
            assertTrue(refused.getReturnMessage().contains("The name of the feature is missing or too long."), refused.getReturnMessage());
        }
        assertTrue(features.features(session(MEMBER_3)).getFeatures().isEmpty());
    }

    @Test
    void testDeclarationsWhichAreRefused() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);

        // The name in the path is the name in the declaration.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(admin, "other", DECLARATION).getReturnCode());
        // Not a declaration.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(admin, BOARD, "{}").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(admin, BOARD, null).getReturnCode());
        assertTrue(features.features(admin).getFeatures().isEmpty());
    }

    @Test
    void testReservedNamesAreRefused() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);

        for (final String name : List.of("file", "thumbnail", "name")) {
            final FeatureResponse refused = features.putFeature(admin, name, DECLARATION.replace("\"board\"", "\"" + name + "\""));
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), name);
            final String message = refused.getReturnMessage();
            assertTrue(message.contains("reserved"), message);
            for (final String word : List.of("file", "thumbnail", "name")) {
                assertTrue(message.contains(word), message);
            }
            // An invalid declaration is refused too, with the text of its own refusal first.
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(admin, name, "{}").getReturnCode());
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(admin, name, null).getReturnCode());
            // The name of the declaration is another one than the path: the refusal of that comes first.
            final FeatureResponse other = features.putFeature(admin, name, DECLARATION);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), other.getReturnCode());
            assertFalse(other.getReturnMessage().contains("reserved"), other.getReturnMessage());
        }
        assertTrue(features.features(admin).getFeatures().isEmpty());

        // A refused put left nothing behind.
        assertEquals("The feature 'board' was successfully added.", features.putFeature(admin, BOARD, DECLARATION).getReturnMessage());
    }

    @Test
    void testTheKindSignalOfCallsIsRefused() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final String calls = CALLS_DECLARATION.replace("\"relay\"", "\"signal\"");

        final FeatureResponse refused = features.putFeature(admin, "calls", calls);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("The kind 'signal' of the feature 'calls' is reserved: its context 'calls|signal' is the one of the signal of a call.",
                refused.getReturnMessage());
        assertTrue(features.features(admin).getFeatures().isEmpty());
        assertEquals("calls|signal", String.join(",", FeatureDeclaration.RESERVED_CONTEXTS));
        assertEquals("signal", FeatureDeclaration.reservedContext("calls", List.of("relay", "signal")));
        assertNull(FeatureDeclaration.reservedContext("calls", List.of("relay")));
    }

    @Test
    void testTheKindsWhichAreNotReservedAreAccepted() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);

        // calls with relay, another feature with a kind signal, and a replaced declaration of a stored feature.
        assertTrue(features.putFeature(admin, "calls", CALLS_DECLARATION).isOk());
        assertTrue(features.putFeature(admin, "other", CALLS_DECLARATION.replace("\"calls\"", "\"other\"").replace("\"relay\"", "\"signal\"")).isOk());
        final FeatureResponse replaced = features.putFeature(admin, "calls", CALLS_DECLARATION.replace("\"version\": 1", "\"version\": 2"));
        assertEquals("The feature 'calls' was successfully replaced.", replaced.getReturnMessage());
        assertEquals(2, features.features(admin).getFeatures().size());
    }

    @Test
    void testNamesWhichAreNotReservedAreAccepted() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);

        final List<String> names = List.of("files", "name2", "thumbnail-2", "file-share", "chat", "calendar", "plans", "location", "calls", "documents", "tickets");
        for (final String name : names) {
            final FeatureResponse response = features.putFeature(admin, name, DECLARATION.replace("\"board\"", "\"" + name + "\""));
            assertTrue(response.isOk(), name + ": " + response.getReturnMessage());
        }
        assertEquals(names.size(), features.features(admin).getFeatures().size());
    }

    @Test
    void testReservedLookAlikesAreNotNames() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);

        for (final String name : List.of("File", "NAME", "Thumbnail", "file ", "fi​le", "fíle")) {
            final FeatureResponse response = features.putFeature(admin, name, DECLARATION.replace("\"board\"", "\"" + name + "\""));
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), name);
            assertTrue(response.getReturnMessage().contains("name"), response.getReturnMessage());
            assertFalse(response.getReturnMessage().contains("reserved"), response.getReturnMessage());
        }
        assertTrue(features.features(admin).getFeatures().isEmpty());
    }

    @Test
    void testNobodyButTheStoneAdministratorMeetsTheReservedRefusal() {
        final FeatureBean features = features();

        final FeatureResponse response = features.putFeature(session(MEMBER_1), "file", DECLARATION.replace("\"board\"", "\"file\""));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
    }

    @Test
    void testAStoredReservedFeatureStaysUsable() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final String declaration = DECLARATION.replace("\"board\"", "\"file\"");

        // Stored before the rule: it can't be put through putFeature any more.
        final FeatureEntity stored = new FeatureEntity();
        stored.setName("file");
        stored.setAdded(java.time.LocalDateTime.now());
        stored.setAltered(java.time.LocalDateTime.now());
        stored.setVersion(1);
        stored.setDeclaration(declaration);
        entityManager.persist(stored);
        entityManager.flush();

        assertEquals("file", features.features(admin).getFeatures().getFirst().getName());
        assertEquals(1, FeatureDeclaration.parse(declaration, 1_000_000).version());
        // Replacing it is refused as well.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(admin, "file", declaration).getReturnCode());
        assertTrue(features.deleteFeature(admin, "file").isOk());
        assertTrue(features.features(admin).getFeatures().isEmpty());
    }

    @Test
    void testAFeatureWhichACircleHasCantBeRemoved() {
        final FeatureBean features = features();
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        offer(features);
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.deleteFeature(session(MEMBER_1), BOARD).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.deleteFeature(admin, BOARD).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.deleteFeature(admin, "unknown").getReturnCode());

        assertTrue(features.removeCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD).isOk());
        assertTrue(features.deleteFeature(admin, BOARD).isOk());
        assertTrue(features.features(admin).getFeatures().isEmpty());
    }

    // =========================================================================
    // The features of a Circle
    // =========================================================================

    @Test
    void testAdministratorsOfACircleSwitchItsFeatures() {
        final FeatureBean features = features();
        offer(features);

        // member2 may write in circle1, which isn't enough; member4 isn't in it.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.setCircleFeature(session(MEMBER_2), CIRCLE_1_ID, BOARD, FeatureState.ON).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.setCircleFeature(session(MEMBER_4), CIRCLE_1_ID, BOARD, FeatureState.ON).getReturnCode());
        // Only what the stone offers.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "unknown", FeatureState.ON).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, null).getReturnCode());
        assertTrue(features.circleFeatures(session(MEMBER_3), CIRCLE_1_ID).getFeatures().isEmpty());

        final CircleFeatureResponse on = features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON);
        assertTrue(on.isOk(), on.getReturnMessage());
        assertEquals("The feature 'board' is switched on in the Circle 'circle1'.", on.getReturnMessage());

        // Every Trustee sees it, and it has its hidden folder.
        final CircleFeatureResponse seen = features.circleFeatures(session(MEMBER_3), CIRCLE_1_ID);
        assertEquals(1, seen.getFeatures().size());
        assertEquals(BOARD, seen.getFeatures().getFirst().getName());
        assertEquals(FeatureState.ON, seen.getFeatures().getFirst().getState());
        assertNotNull(folder());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.circleFeatures(session(MEMBER_4), CIRCLE_1_ID).getReturnCode());
    }

    @Test
    void testDataRequestsDontWriteWhatBelongsToAFeature() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "a note").getEntries().getFirst();
        final ShareBean share = prepareShareBean();

        // Nothing is added to the folder of the feature.
        final ProcessDataRequest into = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "smuggled", 10);
        into.setFolderId(folder().getExternalId());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), share.processData(into).getReturnCode());
        // No name starts with a dot, so the name of the folder is not one a request can use.
        final ProcessDataRequest named = prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, ".Board", 10);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), share.processData(named).getReturnCode());
        // An entry is neither updated nor deleted by the data requests.
        final ProcessDataRequest update = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        update.setAction(Action.UPDATE);
        update.setDataId(note.getEntryId());
        update.setDataName("renamed");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), share.processData(update).getReturnCode());
        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setDataId(note.getEntryId());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), share.processData(delete).getReturnCode());

        // They may read it, while the feature isn't switched off.
        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_3);
        fetch.setDataId(note.getEntryId());
        assertTrue(share.fetchData(fetch).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());
        final FetchDataRequest hidden = prepareRequest(FetchDataRequest.class, MEMBER_3);
        hidden.setDataId(note.getEntryId());
        assertFalse(share.fetchData(hidden).isOk());
    }

    @Test
    void testReadOnlyIsAnArchive() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "a note").getEntries().getFirst();

        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.READONLY).isOk());
        assertEquals(1, features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()).getEntries().size());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), add(features, MEMBER_2, "note", null, null, "another").getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, null, "changed")).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), true).getReturnCode());
    }

    @Test
    void testSwitchedOffIsKeptAndHidden() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "a note").getEntries().getFirst();

        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entries(session(MEMBER_1), CIRCLE_1_ID, BOARD, EntryQuery.all()).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.count(session(MEMBER_1), CIRCLE_1_ID, BOARD, null, null).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, null, "another").getReturnCode());
        assertEquals(FeatureState.OFF, features.circleFeatures(session(MEMBER_3), CIRCLE_1_ID).getFeatures().getFirst().getState());

        // Switched on again, everything is as it was.
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        final Entry back = features.entry(session(MEMBER_3), CIRCLE_1_ID, BOARD, note.getEntryId()).getEntries().getFirst();
        assertEquals("a note", text(back));
        assertEquals(note.getPosition(), back.getPosition());
    }

    @Test
    void testTheRootListingLeavesOutTheFolderOfAFeatureWhichIsSwitchedOff() {
        final FeatureBean features = features();
        on(features);
        final ShareBean share = prepareShareBean();
        final String name = folder().getName();

        assertEquals(List.of(name), hiddenOfTheRoot(share));
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());
        assertEquals(List.of(), hiddenOfTheRoot(share));
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.READONLY).isOk());
        assertEquals(List.of(name), hiddenOfTheRoot(share));
    }

    @Test
    void testRemovingAFeatureFromACircleTakesItsEntries() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "a note").getEntries().getFirst();
        add(features, MEMBER_3, "vote", note.getEntryId(), null, "yes");

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeCircleFeature(session(MEMBER_2), CIRCLE_1_ID, BOARD).getReturnCode());
        final CircleFeatureResponse removed = features.removeCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD);
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertEquals("The feature 'board' was removed from the Circle 'circle1', with 2 entries.", removed.getReturnMessage());

        entityManager.flush();
        entityManager.clear();
        assertTrue(features.circleFeatures(session(MEMBER_1), CIRCLE_1_ID).getFeatures().isEmpty());
        assertNull(folder());
        assertEquals(0, count(Sql.COUNT_CIRCLE_FEATURES));
        assertEquals(0, count(Sql.COUNT_BOARDS));
        assertTrue(entityManager.createQuery("select e from EntryEntity e", EntryEntity.class).getResultList().isEmpty());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.removeCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD).getReturnCode());

        // It starts anew when it is switched on again.
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        assertEquals(1L, add(features, MEMBER_2, "note", null, null, "first again").getEntries().getFirst().getPosition());
    }

    // =========================================================================
    // Adding entries
    // =========================================================================

    @Test
    void testWhoMayAdd() {
        final FeatureBean features = features();
        on(features);

        // A note needs WRITE, a pin ADMIN, a status only READ.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), add(features, MEMBER_3, "note", null, null, "x").getReturnCode());
        assertTrue(add(features, MEMBER_2, "note", null, null, "x").isOk());
        assertTrue(add(features, MEMBER_1, "note", null, null, "x").isOk());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), add(features, MEMBER_2, "pin", null, null, "x").getReturnCode());
        assertTrue(add(features, MEMBER_1, "pin", null, null, "x").isOk());
        assertTrue(add(features, MEMBER_3, "status", null, null, "x").isOk());
        // Not in the Circle.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), add(features, MEMBER_4, "status", null, null, "x").getReturnCode());
    }

    @Test
    void testAnEntryNeedsAKindAndAContent() {
        final FeatureBean features = features();
        on(features);
        final byte[] member2 = session(MEMBER_2);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "unknown", null, null, "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, null, null, null, "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.addEntry(member2, CIRCLE_1_ID, BOARD, null).getReturnCode());
        // The content: there, Base64, and within the size of the kind.
        final EntryRequest without = body("note", null, null, null);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.addEntry(member2, CIRCLE_1_ID, BOARD, without).getReturnCode());
        final EntryRequest garbled = body("note", null, null, null);
        garbled.setContent("not base64 !!");
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.addEntry(member2, CIRCLE_1_ID, BOARD, garbled).getReturnCode());
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), add(features, MEMBER_2, "note", null, null, "x".repeat(101)).getReturnCode());
        assertTrue(add(features, MEMBER_2, "note", null, null, "x".repeat(100)).isOk());
        assertTrue(add(features, MEMBER_2, "note", null, null, "").isOk());
    }

    @Test
    void testWhatAnEntryIsAbout() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "a note").getEntries().getFirst();
        final Entry status = add(features, MEMBER_2, "status", null, null, "here").getEntries().getFirst();

        // A vote is about a note, a note about nothing.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "vote", null, null, "yes").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "vote", status.getEntryId(), null, "yes").getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "vote", MEMBER_1_ID, null, "yes").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", note.getEntryId(), null, "x").getReturnCode());
        assertTrue(add(features, MEMBER_2, "vote", note.getEntryId(), null, "yes").isOk());
    }

    @Test
    void testAPageIsReadWithTheSameQueriesWhateverItsSize() {
        // What each entry is about, its author and its content were
        // read with a query for each entry, and each query first checked all
        // entities read so far for changes.
        final FeatureBean features = features();
        final Listed listed = listed(features);
        entityManager.flush();
        entityManager.clear();
        final long[] few = statementsOfAPage(features, 5);

        for (int i = 0; i < 6; i++) {
            final Entry note = add(features, (i % 2 == 0) ? MEMBER_1 : MEMBER_2, "note", null, null, "more " + i).getEntries().getFirst();
            add(features, MEMBER_3, "vote", note.getEntryId(), null, "vote " + i);
        }
        assertTrue(add(features, MEMBER_1, "vote", listed.n1().getEntryId(), null, "one more").isOk());
        entityManager.flush();
        entityManager.clear();
        final long[] many = statementsOfAPage(features, 18);

        assertEquals(few[0], many[0], "the statements of a page of 5 and of 18 entries");
        // No flush before each of the page's queries: so the entities read
        // for an entry (it, its Metadata, ...) are checked for changes once,
        // not again before every later query. Without it, 11 checks more for
        // each entry; with it, 3.
        assertTrue(many[1] - few[1] <= 4L * (18 - 5),
                "checks for changes of a page of 5 and of 18 entries: " + few[1] + " and " + many[1]);
    }

    @Test
    void testAReadPageKeepsTheRestOfTheTransactionAsItWas() {
        // The read runs without a flush before each query; afterwards the
        // flush mode is the one before, and a change is written as usual.
        final FeatureBean features = features();
        final Listed listed = listed(features);
        entityManager.flush();
        entityManager.clear();
        final jakarta.persistence.FlushModeType before = entityManager.getFlushMode();
        assertEquals(5, features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().content(true)).getEntries().size());
        assertEquals(before, entityManager.getFlushMode());
        // The content read for the page isn't kept in the persistence context.
        assertTrue(entityManager.unwrap(org.hibernate.Session.class).getStatistics().getEntityKeys().stream()
                .noneMatch(key -> (key instanceof org.hibernate.engine.spi.EntityKey entity)
                        && entity.getEntityName().endsWith(".DataEntity")), "content kept after the page was read");

        assertTrue(features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, listed.n1().getEntryId(), body(null, null, null, "changed")).isOk());
        entityManager.flush();
        entityManager.clear();
        final List<Entry> read = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().kind("note").oldestFirst(true).content(true)).getEntries();
        assertEquals("changed", text(read.getFirst()));
    }

    /** The statements and the checks for changes (dirty checks) of reading the page of all entries of the board with their content, which must have the given size. */
    private long[] statementsOfAPage(final FeatureBean features, final int size) {
        final byte[] token = session(MEMBER_3);
        final org.hibernate.stat.Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(org.hibernate.SessionFactory.class).getStatistics();
        final boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        final long[] dirtyChecks = new long[1];
        entityManager.unwrap(org.hibernate.engine.spi.SharedSessionContractImplementor.class).getEventListenerManager()
                .addListener(new org.hibernate.SessionEventListener() {
                    @Override
                    public void dirtyCalculationStart() {
                        dirtyChecks[0]++;
                    }
                });
        try {
            final List<Entry> page = features.entries(token, CIRCLE_1_ID, BOARD, EntryQuery.all().content(true)).getEntries();
            assertEquals(size, page.size());
            assertTrue(page.stream().allMatch(entry -> (entry.getAccountName() != null) && (text(entry) != null)));
            assertTrue(page.stream().filter(entry -> "vote".equals(entry.getKind())).allMatch(entry -> entry.getAbout() != null));
            return new long[]{statistics.getPrepareStatementCount(), dirtyChecks[0]};
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    @Test
    void testNamesAreUniqueInTheFeatureOfTheCircle() {
        final FeatureBean features = features();
        on(features);

        assertTrue(add(features, MEMBER_2, "note", null, "2026-11/first", "x").isOk());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "2026-11/first", "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "n".repeat(76), "x").getReturnCode());
        // Not an invisible look-alike of a name, nor a name empty to the eye.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "2026-11/first\u034F", "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "2026-11/\u202Efirst", "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "\u3164", "x").getReturnCode());
        // A control character at an end is not trimmed away: the name is refused, not stored as another one.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "2026-11/first\u0000", "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "\u0000x", "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "2026-11/second\u0001", "x").getReturnCode());
        // Blanks around a name are still dropped.
        assertEquals("x", add(features, MEMBER_2, "note", null, " x ", "x").getEntries().getFirst().getName());
    }

    /**
     * What FEATURES.md says of a replaced declaration which drops a kind: the entries stay, readable, and can be neither changed nor
     * removed until the kind is declared again, which revives them; an Administrator of the Circle who removes the feature deletes them.
     */
    @Test
    void testEntriesOfADroppedKindAreStrandedUntilTheKindIsDeclaredAgain() {
        final FeatureBean features = features();
        on(features);
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final Entry first = add(features, MEMBER_2, "note", null, "2026-11/a", "n1").getEntries().getFirst();
        final Entry second = add(features, MEMBER_2, "note", null, "2026-11/b", "n2").getEntries().getFirst();
        final String withoutNotes = "{\"feature\": \"board\", \"version\": 2, \"kinds\": {\"pin\": {\"add\": \"ADMIN\", \"size\": 100}}}";
        assertTrue(features.putFeature(admin, BOARD, withoutNotes).isOk());

        // Stranded: read, but neither changed nor removed, by the author or by the Administrator of the Circle.
        assertEquals(2, features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()).getEntries().size());
        final EntryResponse changed = features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, first.getEntryId(), body(null, null, null, "changed"));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), changed.getReturnCode());
        assertEquals("The feature 'board' declares no kind 'note'.", changed.getReturnMessage());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, first.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, first.getEntryId()).getReturnCode());

        // The kind put back revives them: the declaration is parsed anew on each use.
        assertTrue(features.putFeature(admin, BOARD, DECLARATION).isOk());
        assertTrue(features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, first.getEntryId(), body(null, null, null, "changed")).isOk());
        assertTrue(features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, first.getEntryId()).isOk());

        // Dropped again, the Administrator of the Circle removes the feature with what is left of the entries.
        assertTrue(features.putFeature(admin, BOARD, withoutNotes).isOk());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, second.getEntryId()).getReturnCode());
        final CircleFeatureResponse removed = features.removeCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD);
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertTrue(removed.getReturnMessage().endsWith("with 1 entries."), removed.getReturnMessage());
    }

    @Test
    void testWhiteSpaceControlsAtAnEndOfANameAreTrimmed() {
        final FeatureBean features = features();
        on(features);
        assertTrue(add(features, MEMBER_2, "note", null, "x", "x").isOk());

        // What features.md says: white space controls at an end (TAB, LF, VT, FF, CR, U+001C to U+001F) are trimmed like blanks, so
        // these names are the stored "x" (404: it exists), and a fresh name is stored without them. A pin: it fails if the ends become strict.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "x\t", "x").getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "\u001Fx", "x").getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "\n\u000Bx\f\r", "x").getReturnCode());
        assertEquals("y", add(features, MEMBER_2, "note", null, "\ty\u001C", "x").getEntries().getFirst().getName());
        // A control which is left after the trimming is still refused.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "x\u0000\t", "x").getReturnCode());
    }

    @Test
    void testAnEntryNameIsStoredInNormalFormC() {
        final FeatureBean features = features();
        on(features);

        final String decomposed = "2026-11/caf\u0065\u0301";
        final String composed = "2026-11/caf\u00E9";
        final Entry added = add(features, MEMBER_2, "note", null, decomposed, "x").getEntries().getFirst();

        assertEquals(composed, added.getName());
        assertEquals(composed, features.entry(session(MEMBER_3), CIRCLE_1_ID, BOARD, added.getEntryId()).getEntries().getFirst().getName());
        // The two ways of writing one name are one name.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, composed, "y").getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, decomposed, "y").getReturnCode());
    }

    @Test
    void testAnEntryNameHasPlainSpacesAndIsFoundByEitherSpelling() {
        final FeatureBean features = features();
        on(features);

        final Entry added = add(features, MEMBER_2, "note", null, "2026-11/Screenshot 10.00\u202FAM", "x").getEntries().getFirst();

        assertEquals("2026-11/Screenshot 10.00 AM", added.getName());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "2026-11/Screenshot\u00A010.00  AM", "y").getReturnCode());
        // A prefix is read the same way, so either spelling finds the entry.
        final byte[] reader = session(MEMBER_3);
        assertEquals(1, features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("2026-11/Screenshot\u202F10")).getEntries().size());
        assertEquals(1, features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("2026-11/Screenshot 10")).getEntries().size());
        // A prefix is not trimmed: a space at its end asks for a space there.
        assertTrue(add(features, MEMBER_2, "note", null, "2026-11/Screenshot10", "x").isOk());
        assertEquals(1, features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("2026-11/Screenshot ")).getEntries().size());
        assertEquals(1, features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("2026-11/Screenshot\u00A0\u00A0")).getEntries().size());
        assertEquals(2, features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("2026-11/Screenshot")).getEntries().size());
        assertTrue(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix(" ")).getEntries().isEmpty());
        assertTrue(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("\u00A0")).getEntries().isEmpty());
        // A tab or line break inside a name is refused, not turned into a space.
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "a\tb", "x").getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "a\u2028b", "x").getReturnCode());
    }

    @Test
    void testALongRunOfSpacesInAnEntryNameIsOneSpace() {
        final FeatureBean features = features();
        on(features);

        final Entry added = add(features, MEMBER_2, "note", null, "e\u0301" + " ".repeat(3_000) + "b", "x").getEntries().getFirst();

        assertEquals("\u00E9 b", added.getName());
        final byte[] reader = session(MEMBER_3);
        assertEquals(1, features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("e\u0301" + "\u00A0".repeat(3_000) + "b")).getEntries().size());
        assertEquals(1, features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("\u00E9 b")).getEntries().size());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "\u00E9 b", "y").getReturnCode());
    }

    @Test
    void testAVeryLongEntryNameIsRefusedAtOnce() {
        final FeatureBean features = features();
        on(features);
        final byte[] writer = session(MEMBER_2);

        final EntryResponse added = assertTimeout(MANY_MARKS_LIMIT, () -> features.addEntry(writer, CIRCLE_1_ID, BOARD, body("note", null, MANY_MARKS, "x")));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), added.getReturnCode());
    }

    @Test
    void testAVeryLongNewNameOfAnEntryIsRefusedAtOnce() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, "a", "x").getEntries().getFirst();
        final byte[] writer = session(MEMBER_2);

        final EntryResponse changed = assertTimeout(MANY_MARKS_LIMIT,
                () -> features.changeEntry(writer, CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, MANY_MARKS, null)));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), changed.getReturnCode());
    }

    @Test
    void testAVeryLongPrefixFindsNothingAtOnce() {
        final FeatureBean features = features();
        on(features);
        assertTrue(add(features, MEMBER_2, "note", null, "a", "x").isOk());
        final byte[] reader = session(MEMBER_3);

        final EntryResponse listed = assertTimeout(MANY_MARKS_LIMIT, () -> features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix(MANY_MARKS)));
        assertTrue(listed.isOk(), listed.getReturnMessage());
        assertTrue(listed.getEntries().isEmpty());
    }

    @Test
    void testAnEntryNeedsAFeatureOfTheCircle() {
        final FeatureBean features = features();
        on(features);

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.addEntry(session(MEMBER_2), CIRCLE_1_ID, "unknown", body("note", null, null, "x")).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.addEntry(session(MEMBER_2), CIRCLE_2_ID, BOARD, body("note", null, null, "x")).getReturnCode());
    }

    @Test
    void testTheStoneNotesAuthorTimeAndPosition() {
        final FeatureBean features = features();
        on(features);

        final Entry first = add(features, MEMBER_2, "note", null, "a name", "the first").getEntries().getFirst();
        final Entry second = add(features, MEMBER_1, "note", null, null, "the second").getEntries().getFirst();

        assertEquals(1L, first.getPosition());
        assertEquals(2L, second.getPosition());
        assertEquals(MEMBER_2_ID, first.getMemberId());
        assertEquals(MEMBER_2, first.getAccountName());
        assertEquals(MEMBER_1_ID, second.getMemberId());
        assertEquals("note", first.getKind());
        assertEquals(BOARD, first.getFeature());
        assertEquals(CIRCLE_1_ID, first.getCircleId());
        assertEquals("a name", first.getName());
        assertNotNull(second.getName());
        assertNotNull(first.getAdded());
        assertNull(first.getChanged());
        assertNull(first.getAbout());
        assertFalse(first.getClosed());
        assertEquals("the first", text(first));

        // Read again, by someone else.
        final Entry read = features.entry(session(MEMBER_3), CIRCLE_1_ID, BOARD, first.getEntryId()).getEntries().getFirst();
        assertEquals("the first", text(read));
        assertEquals(MEMBER_2_ID, read.getMemberId());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entry(session(MEMBER_3), CIRCLE_1_ID, BOARD, MEMBER_1_ID).getReturnCode());
    }

    @Test
    void testTheDatabaseShowsNeitherAuthorNorContent() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "nobody reads this in the database").getEntries().getFirst();
        entityManager.flush();
        entityManager.clear();

        final EntryEntity entry = entityManager.createQuery("select e from EntryEntity e where e.metadata.externalId = :id", EntryEntity.class)
                .setParameter("id", note.getEntryId()).getSingleResult();
        final String author = new String(entry.getAuthor(), StandardCharsets.ISO_8859_1);
        assertFalse(author.contains(MEMBER_2_ID));
        assertFalse(author.contains(MEMBER_2));
        assertFalse(entry.getOwnerTag().contains(MEMBER_2_ID));
        final DataEntity data = entityManager.createQuery("select d from DataEntity d where d.metadata.externalId = :id", DataEntity.class)
                .setParameter("id", note.getEntryId()).getSingleResult();
        assertFalse(new String(data.getData(), StandardCharsets.ISO_8859_1).contains("nobody reads this"));

        // The same Member has the same tag in a Circle, and another one elsewhere.
        final Entry again = add(features, MEMBER_2, "note", null, null, "x").getEntries().getFirst();
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_2_ID, BOARD, FeatureState.ON).isOk());
        final Entry elsewhere = features.addEntry(session(MEMBER_2), CIRCLE_2_ID, BOARD, body("note", null, null, "x")).getEntries().getFirst();
        entityManager.flush();
        entityManager.clear();
        assertEquals(entry.getOwnerTag(), ownerTag(again));
        assertNotEquals(entry.getOwnerTag(), ownerTag(elsewhere));
    }

    // =========================================================================
    // Changing, removing and closing
    // =========================================================================

    @Test
    void testOnlyItsAuthorChangesANote() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "by member2").getEntries().getFirst();

        // Not even an administrator.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.changeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, null, "no")).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.changeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, null, "no")).getReturnCode());
        final EntryResponse changed = features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, "renamed", "changed"));
        assertTrue(changed.isOk(), changed.getReturnMessage());
        final Entry after = features.entry(session(MEMBER_3), CIRCLE_1_ID, BOARD, note.getEntryId()).getEntries().getFirst();
        assertEquals("changed", text(after));
        assertEquals("renamed", after.getName());
        assertNotNull(after.getChanged());
        // The position and the author stay.
        assertEquals(note.getPosition(), after.getPosition());
        assertEquals(MEMBER_2_ID, after.getMemberId());
    }

    @Test
    void testOnlyTheNameOrOnlyTheContentIsChanged() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "by member2").getEntries().getFirst();
        assertTrue(features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, "renamed", "changed")).isOk());

        assertTrue(features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, "renamed again", null)).isOk());
        assertEquals("changed", text(features.entry(session(MEMBER_3), CIRCLE_1_ID, BOARD, note.getEntryId()).getEntries().getFirst()));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, null, null)).getReturnCode());
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, null, "x".repeat(101))).getReturnCode());
    }

    @Test
    void testWhoMayChangePinsAndLogs() {
        final FeatureBean features = features();
        on(features);
        final Entry pin = add(features, MEMBER_1, "pin", null, null, "by member1").getEntries().getFirst();
        final Entry log = add(features, MEMBER_2, "log", null, null, "nobody changes a log").getEntries().getFirst();

        // A pin: everyone who may add one, which are the administrators.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, pin.getEntryId(), body(null, null, null, "no")).getReturnCode());
        assertTrue(features.changeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, pin.getEntryId(), body(null, null, null, "yes")).isOk());

        // A log: nobody, also not its author.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, log.getEntryId(), body(null, null, null, "no")).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, log.getEntryId()).getReturnCode());
    }

    @Test
    void testWhoMayRemoveAndWhatGoesAlong() {
        final FeatureBean features = features();
        on(features);
        final Entry mine = add(features, MEMBER_2, "note", null, null, "by member2").getEntries().getFirst();
        final Entry theirs = add(features, MEMBER_1, "note", null, null, "by member1").getEntries().getFirst();
        add(features, MEMBER_3, "vote", mine.getEntryId(), null, "yes");
        add(features, MEMBER_1, "vote", mine.getEntryId(), null, "no");
        final Entry other = add(features, MEMBER_3, "vote", theirs.getEntryId(), null, "yes").getEntries().getFirst();

        // A note: its author and the administrators.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, theirs.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, mine.getEntryId()).getReturnCode());

        // What is about an entry goes with it.
        final EntryResponse removed = features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, mine.getEntryId());
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertEquals(3, removed.getEntries().size());
        assertEquals(mine.getEntryId(), removed.getEntries().getLast().getEntryId());
        assertNull(removed.getEntries().getFirst().getContent());
        entityManager.flush();
        entityManager.clear();
        final List<Entry> left = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().oldestFirst(true)).getEntries();
        assertEquals(List.of(theirs.getEntryId(), other.getEntryId()), left.stream().map(Entry::getEntryId).toList());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, mine.getEntryId()).getReturnCode());

        // An administrator removes the note of another.
        final Entry again = add(features, MEMBER_2, "note", null, null, "by member2").getEntries().getFirst();
        assertTrue(features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, again.getEntryId()).isOk());
    }

    @Test
    void testAnAdministratorRemovesTheEntriesOfAMemberWhoLeft() {
        // The author is the only one who may remove a vote, and when the author has left, nobody could.
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_1, "note", null, null, "a note").getEntries().getFirst();
        final Entry vote = add(features, MEMBER_2, "vote", note.getEntryId(), null, "yes").getEntries().getFirst();
        final Entry log = add(features, MEMBER_2, "log", null, null, "a log line").getEntries().getFirst();
        final Entry mine = add(features, MEMBER_1, "log", null, null, "my log line").getEntries().getFirst();

        // While the author is a Trustee, an administrator is no author: as before.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, vote.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, vote.getEntryId()).getReturnCode());

        final ProcessTrusteeRequest leave = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        leave.setAction(Action.REMOVE);
        leave.setCircleId(CIRCLE_1_ID);
        leave.setMemberId(MEMBER_2_ID);
        assertTrue(prepareManagementBean().processTrustee(leave).isOk());

        // The author has left: an administrator may remove the entry, another Trustee may not.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, vote.getEntryId()).getReturnCode());
        final EntryResponse removed = features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, vote.getEntryId());
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertEquals(List.of(vote.getEntryId()), removed.getEntries().stream().map(Entry::getEntryId).toList());
        // A kind which nobody may remove stays so, also for an entry of a Member who left.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, log.getEntryId()).getReturnCode());
        // The entry of a Trustee who is still there is not reachable this way.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, mine.getEntryId()).getReturnCode());
    }

    @Test
    void testAnAdministratorDoesNotRemoveTheEntriesOfATrusteeWhoIsOnlyLowered() {
        // A Member lowered to READ is still a Trustee: the rule of the kind decides, not the exception for those who left.
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_1, "note", null, null, "a note").getEntries().getFirst();
        final Entry vote = add(features, MEMBER_2, "vote", note.getEntryId(), null, "yes").getEntries().getFirst();
        final ProcessTrusteeRequest lower = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        lower.setAction(Action.ALTER);
        lower.setCircleId(CIRCLE_1_ID);
        lower.setMemberId(MEMBER_2_ID);
        lower.setTrustLevel(TrustLevel.READ);
        assertTrue(prepareManagementBean().processTrustee(lower).isOk());

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, vote.getEntryId()).getReturnCode());
    }

    @Test
    void testWhoMayClose() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "settled").getEntries().getFirst();
        final Entry vote = add(features, MEMBER_3, "vote", note.getEntryId(), null, "yes").getEntries().getFirst();

        // A note is closed by the administrators; a vote by nobody.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.closeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), true).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.closeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, vote.getEntryId(), true).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), null).getReturnCode());
        final EntryResponse closed = features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), true);
        assertTrue(closed.isOk(), closed.getReturnMessage());
        assertTrue(closed.getEntries().getFirst().getClosed());
    }

    @Test
    void testAClosedEntryStaysAsItIs() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "settled").getEntries().getFirst();
        final Entry vote = add(features, MEMBER_3, "vote", note.getEntryId(), null, "yes").getEntries().getFirst();
        assertTrue(features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), true).isOk());

        // Neither it nor what is about it changes, and nothing new is about it.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId(), body(null, null, null, "no")).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.changeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, vote.getEntryId(), body(null, null, null, "no")).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, vote.getEntryId()).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), add(features, MEMBER_2, "vote", note.getEntryId(), null, "late").getReturnCode());
        // Also not by replacing one's own vote.
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), add(features, MEMBER_3, "vote", note.getEntryId(), null, "no").getReturnCode());
        assertEquals("yes", text(features.entry(session(MEMBER_1), CIRCLE_1_ID, BOARD, vote.getEntryId()).getEntries().getFirst()));
    }

    @Test
    void testTheClosedEntryOfAMemberIsNotReplaced() {
        final FeatureBean features = features();
        declare(features, kind("spot", ", \"keep\": \"member\""));
        final String spot = turn(features, "spot", null);
        assertTrue(features.closeEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, spot, true).isOk());

        final EntryResponse refused = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, body("spot", null, "moved", "moved"));

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("The entry is closed.", refused.getReturnMessage());
        final Entry kept = turnOf(features, spot);
        assertEquals("spot", text(kept));
        assertEquals(1L, kept.getPosition());
        // Opened again, it is.
        assertTrue(features.closeEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, spot, false).isOk());
        assertEquals(spot, turn(features, "spot", null));
        assertEquals(2L, turnOf(features, spot).getPosition());
    }

    @Test
    void testAnEntryOpenedAgainWorksAsBefore() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "settled").getEntries().getFirst();
        final Entry vote = add(features, MEMBER_3, "vote", note.getEntryId(), null, "yes").getEntries().getFirst();
        assertTrue(features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), true).isOk());

        // Opened again, all that a closed entry refuses works.
        assertTrue(features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, BOARD, note.getEntryId(), false).isOk());
        assertTrue(features.changeEntry(session(MEMBER_3), CIRCLE_1_ID, BOARD, vote.getEntryId(), body(null, null, null, "no")).isOk());
        assertTrue(add(features, MEMBER_2, "vote", note.getEntryId(), null, "late").isOk());
        assertTrue(features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, BOARD, note.getEntryId()).isOk());
    }

    @Test
    void testWhatIsAboutAClosedEntryStaysAsItIs() {
        final FeatureBean features = features();
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), THREAD, THREAD_DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, THREAD, FeatureState.ON).isOk());
        final Entry topic = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, THREAD, body("topic", null, null, "a question")).getEntries().getFirst();
        final Entry reply = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, THREAD, body("reply", topic.getEntryId(), null, "an answer")).getEntries().getFirst();

        // While the topic is open, a reply to it is closed and opened again.
        assertTrue(features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, THREAD, reply.getEntryId(), true).isOk());
        assertTrue(features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, THREAD, reply.getEntryId(), false).isOk());

        // Once the topic is closed, the reply is neither closed nor opened.
        assertTrue(features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, THREAD, topic.getEntryId(), true).isOk());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.closeEntry(session(MEMBER_1), CIRCLE_1_ID, THREAD, reply.getEntryId(), true).getReturnCode());
    }

    // =========================================================================
    // What is kept
    // =========================================================================

    @Test
    void testOnePerMember() {
        final FeatureBean features = features();
        on(features);
        final Entry first = add(features, MEMBER_3, "status", null, null, "here").getEntries().getFirst();
        final Entry other = add(features, MEMBER_2, "status", null, null, "there").getEntries().getFirst();

        final EntryResponse replaced = add(features, MEMBER_3, "status", null, null, "elsewhere");

        // The entry keeps its ID, and stands at the end.
        assertTrue(replaced.isOk(), replaced.getReturnMessage());
        assertEquals("The entry was successfully replaced.", replaced.getReturnMessage());
        final Entry second = replaced.getEntries().getFirst();
        assertEquals(first.getEntryId(), second.getEntryId());
        assertEquals("elsewhere", text(second));
        assertTrue(second.getPosition() > other.getPosition());
        assertNotNull(second.getChanged());
        assertEquals(2L, features.count(session(MEMBER_1), CIRCLE_1_ID, BOARD, "status", null).getCount());
        assertEquals("there", text(features.entry(session(MEMBER_1), CIRCLE_1_ID, BOARD, other.getEntryId()).getEntries().getFirst()));

        // A name given with the new one is the name of the entry.
        final EntryResponse renamed = add(features, MEMBER_3, "status", null, "away", "gone");
        assertTrue(renamed.isOk(), renamed.getReturnMessage());
        assertEquals("away", renamed.getEntries().getFirst().getName());
    }

    @Test
    void testAReplacementUnderOnePerMemberIsAboutTheEntryItNames() {
        final String declaration = "{\"feature\": \"reading\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"size\": 10}, "
                + "\"seen\": {\"add\": \"READ\", \"about\": \"note\", \"keep\": \"member\", \"size\": 10}}}";
        final FeatureBean features = features();
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "reading", declaration).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "reading", FeatureState.ON).isOk());
        final byte[] writer = session(MEMBER_2);
        final String one = features.addEntry(writer, CIRCLE_1_ID, "reading", body("note", null, null, "one")).getEntries().getFirst().getEntryId();
        final String two = features.addEntry(writer, CIRCLE_1_ID, "reading", body("note", null, null, "two")).getEntries().getFirst().getEntryId();

        final Entry first = features.addEntry(writer, CIRCLE_1_ID, "reading", body("seen", one, null, "x")).getEntries().getFirst();
        final EntryResponse replaced = features.addEntry(writer, CIRCLE_1_ID, "reading", body("seen", two, null, "y"));

        assertTrue(replaced.isOk(), replaced.getReturnMessage());
        assertEquals(first.getEntryId(), replaced.getEntries().getFirst().getEntryId());
        assertEquals(two, replaced.getEntries().getFirst().getAbout());
        final Entry read = features.entry(session(MEMBER_1), CIRCLE_1_ID, "reading", first.getEntryId()).getEntries().getFirst();
        assertEquals(two, read.getAbout());
    }

    @Test
    void testAReplacementAboutAnotherEntryIsReadBackInANewPersistenceContext() {
        final String declaration = "{\"feature\": \"reading\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"size\": 10}, "
                + "\"seen\": {\"add\": \"READ\", \"about\": \"note\", \"keep\": \"member\", \"size\": 10}, "
                + "\"state\": {\"add\": \"READ\", \"keep\": \"member\", \"size\": 10}}}";
        final FeatureBean features = features();
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "reading", declaration).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "reading", FeatureState.ON).isOk());
        final byte[] writer = session(MEMBER_2);
        final String one = features.addEntry(writer, CIRCLE_1_ID, "reading", body("note", null, null, "one")).getEntries().getFirst().getEntryId();
        final String two = features.addEntry(writer, CIRCLE_1_ID, "reading", body("note", null, null, "two")).getEntries().getFirst().getEntryId();
        final String seen = features.addEntry(writer, CIRCLE_1_ID, "reading", body("seen", one, null, "x")).getEntries().getFirst().getEntryId();

        // The same entry again: the about stays.
        assertTrue(features.addEntry(writer, CIRCLE_1_ID, "reading", body("seen", one, null, "y")).isOk());
        entityManager.flush();
        entityManager.clear();
        assertEquals(one, aboutOf(features, seen));

        // Another entry: the stored about follows, as the seal covers it.
        final EntryResponse replaced = features.addEntry(writer, CIRCLE_1_ID, "reading", body("seen", two, null, "z"));
        assertTrue(replaced.isOk(), replaced.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
        assertEquals(two, aboutOf(features, seen));

        // A kind which is about nothing is replaced as before.
        final String status = features.addEntry(writer, CIRCLE_1_ID, "reading", body("state", null, null, "a")).getEntries().getFirst().getEntryId();
        assertTrue(features.addEntry(writer, CIRCLE_1_ID, "reading", body("state", null, null, "b")).isOk());
        entityManager.flush();
        entityManager.clear();
        assertNull(aboutOf(features, status));
    }

    private String aboutOf(final FeatureBean features, final String entryId) {
        final EntryResponse listing = features.entries(session(MEMBER_3), CIRCLE_1_ID, "reading", EntryQuery.all());
        assertTrue(listing.isOk(), listing.getReturnMessage());
        assertFalse(listing.getEntries().isEmpty());
        return listing.getEntries().stream().filter(e -> e.getEntryId().equals(entryId)).findFirst().orElseThrow().getAbout();
    }

    @Test
    void testOnePerMemberAboutEachEntry() {
        final FeatureBean features = features();
        on(features);
        final Entry one = add(features, MEMBER_2, "note", null, null, "one").getEntries().getFirst();
        final Entry two = add(features, MEMBER_2, "note", null, null, "two").getEntries().getFirst();

        final Entry first = add(features, MEMBER_3, "vote", one.getEntryId(), null, "yes").getEntries().getFirst();
        final Entry elsewhere = add(features, MEMBER_3, "vote", two.getEntryId(), null, "yes").getEntries().getFirst();
        add(features, MEMBER_1, "vote", one.getEntryId(), null, "no");
        final Entry again = add(features, MEMBER_3, "vote", one.getEntryId(), null, "no").getEntries().getFirst();

        assertEquals(first.getEntryId(), again.getEntryId());
        assertNotEquals(first.getEntryId(), elsewhere.getEntryId());
        assertEquals(one.getEntryId(), again.getAbout());
        final List<Entry> about = features.entries(session(MEMBER_2), CIRCLE_1_ID, BOARD, EntryQuery.all().kind("vote").about(one.getEntryId()).oldestFirst(true)).getEntries();
        assertEquals(2, about.size());
        assertEquals(List.of("no", "no"), about.stream().map(FeaturesTest::text).toList());
        assertEquals(3L, features.count(session(MEMBER_2), CIRCLE_1_ID, BOARD, "vote", null).getCount());
    }

    @Test
    void testTheNewestUpToANumber() {
        final FeatureBean features = features();
        on(features);
        for (int i = 1; i <= 5; i++) {
            assertTrue(add(features, MEMBER_2, "log", null, null, "line " + i).isOk());
        }
        entityManager.flush();
        entityManager.clear();

        final List<Entry> kept = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().kind("log").oldestFirst(true)).getEntries();
        assertEquals(List.of("line 3", "line 4", "line 5"), kept.stream().map(FeaturesTest::text).toList());
    }

    @Test
    void testEntriesUpToAnAge() {
        final FeatureBean features = features();
        on(features);
        final Entry old = add(features, MEMBER_2, "tick", null, null, "old").getEntries().getFirst();
        add(features, MEMBER_2, "tick", null, null, "older");
        final Entry note = add(features, MEMBER_2, "note", null, null, "notes stay").getEntries().getFirst();
        entityManager.flush();
        // Two hours ago; a tick is kept for one.
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added) where kind = 'tick'").executeUpdate();
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added) where kind = 'note'").executeUpdate();
        entityManager.clear();
        final Entry fresh = add(features, MEMBER_2, "tick", null, null, "fresh").getEntries().getFirst();
        entityManager.flush();
        entityManager.clear();

        final List<Entry> kept = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().oldestFirst(true)).getEntries();
        assertEquals(List.of(note.getEntryId(), fresh.getEntryId()), kept.stream().map(Entry::getEntryId).toList());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entry(session(MEMBER_3), CIRCLE_1_ID, BOARD, old.getEntryId()).getReturnCode());
        // Also when the entries of the kind are asked for.
        final List<Entry> ticks = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().kind("tick")).getEntries();
        assertEquals(List.of(fresh.getEntryId()), ticks.stream().map(Entry::getEntryId).toList());
    }

    @Test
    void testAnEntryPastItsAgeIsNotFoundOnTheDataRequestsEither() {
        final FeatureBean features = features();
        on(features);
        final ShareBean share = prepareShareBean();
        final Entry old = add(features, MEMBER_2, "tick", null, null, "old").getEntries().getFirst();
        final Entry note = add(features, MEMBER_2, "note", null, null, "notes stay").getEntries().getFirst();
        entityManager.flush();
        // The token is made while the entry is still kept.
        final String token = share.downloadToken(session(MEMBER_3), old.getEntryId()).getToken();
        assertNotNull(token);
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added) where kind = 'tick'").executeUpdate();
        entityManager.clear();

        // Not the metadata, by its ID or by its name.
        final FetchDataRequest byId = prepareRequest(FetchDataRequest.class, MEMBER_3);
        byId.setDataId(old.getEntryId());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), share.fetchData(byId).getReturnCode());
        final FetchDataRequest byIdOnly = prepareRequest(FetchDataRequest.class, MEMBER_3);
        byIdOnly.setDataId(old.getEntryId());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), share.fetchData(byIdOnly, true).getReturnCode());
        // Not the content, with the Session or with a token.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), share.prepareContent(session(MEMBER_3), old.getEntryId(), null, null).error().getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), share.prepareContentWithToken(token, old.getEntryId(), null, null).error().getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), share.downloadToken(session(MEMBER_3), old.getEntryId()).getReturnCode());
        // Not in the listing of the folder, nor in its count; what is kept is.
        final FetchDataRequest listing = prepareRequest(FetchDataRequest.class, MEMBER_1);
        listing.setDataId(folder().getExternalId());
        listing.setIncludeHidden(true);
        final FetchDataResponse listed = share.fetchData(listing);
        assertEquals(1L, listed.getRecords());
        assertEquals(List.of(note.getEntryId()), listed.getMetadata().stream().map(Metadata::getDataId).toList());
        // What is kept is read as before.
        final FetchDataRequest kept = prepareRequest(FetchDataRequest.class, MEMBER_3);
        kept.setDataId(note.getEntryId());
        assertTrue(share.fetchData(kept).isOk());
        assertTrue(share.prepareContent(session(MEMBER_3), note.getEntryId(), null, null).isOk());

        // It is hidden, not deleted: the Feature API prunes it at the next listing, which the data requests did not.
        assertEquals(1L, entityManager.createQuery("select count(e) from EntryEntity e where e.kind = 'tick'", Long.class).getSingleResult());
        assertEquals(1, features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all()).getEntries().size());
        assertEquals(0L, entityManager.createQuery("select count(e) from EntryEntity e where e.kind = 'tick'", Long.class).getSingleResult());
    }

    // =========================================================================
    // Listing and counting
    // =========================================================================

    @Test
    void testListingInOrderAndFiltered() {
        final FeatureBean features = features();
        final Listed listed = listed(features);
        final byte[] reader = session(MEMBER_3);

        // The newest first, unless asked otherwise.
        assertEquals(List.of(5L, 4L, 3L, 2L, 1L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all())));
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().oldestFirst(true))));
        // By kind, by what an entry is about, by the start of the name.
        assertEquals(List.of(3L, 2L, 1L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().kind("note"))));
        assertEquals(List.of(5L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().about(listed.n2().getEntryId()))));
        assertTrue(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().about(listed.n1().getEntryId())).getEntries().isEmpty());
        assertEquals(List.of(2L, 1L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("2026-11/"))));
        // The name is taken as it is, not as a pattern.
        assertEquals(List.of(4L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("100%_"))));
        assertTrue(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().namePrefix("%")).getEntries().isEmpty());
    }

    @Test
    void testListingInPages() {
        final FeatureBean features = features();
        listed(features);
        final byte[] reader = session(MEMBER_3);

        // From a position.
        assertEquals(List.of(5L, 4L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().limit(2))));
        assertEquals(List.of(3L, 2L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().before(4L).limit(2))));
        assertEquals(List.of(4L, 5L), positions(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().after(3L).oldestFirst(true))));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().limit(0)).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().limit(Constants.MAX_ENTRY_PAGE + 1)).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().about(MEMBER_1_ID)).getReturnCode());
    }

    @Test
    void testListingWithTheContentOrWithout() {
        final FeatureBean features = features();
        final Listed listed = listed(features);
        final byte[] reader = session(MEMBER_3);

        assertEquals("p", text(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().kind("pin")).getEntries().getFirst()));
        assertNull(features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().kind("pin").content(false)).getEntries().getFirst().getContent());
        assertEquals(listed.pin().getEntryId(), features.entries(reader, CIRCLE_1_ID, BOARD, EntryQuery.all().kind("pin").content(false)).getEntries().getFirst().getEntryId());
    }

    @Test
    void testAPageWithMoreContentThanAPageMayHoldIsRefused() {
        final FeatureBean features = features();
        album(features);
        final byte[] reader = session(MEMBER_3);
        assertTrue(count(Sql.STORED_BYTES_OF_ENTRIES) > Constants.MAX_ENTRY_PAGE_BYTES, "the content of the album is more than a page may hold");

        // The page of all of it, and the page of the photos alone, in either order.
        final String message = "The page is too large: its content is more than 16 MiB as it is stored; ask for fewer entries, or without the content.";
        final EntryResponse[] answered = new EntryResponse[1];
        final long[] loads = loadsOf(() -> answered[0] = features.entries(reader, CIRCLE_1_ID, ALBUM, EntryQuery.all()));
        final EntryResponse all = answered[0];
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), all.getReturnCode());
        assertEquals(message, all.getReturnMessage());
        assertTrue(all.getEntries().isEmpty());
        // The entries of the page were found; the statement which measured the content did not read any of it.
        assertEquals(PHOTOS + 2, loads[0], "the entries which were loaded for the refused page");
        assertEquals(0, loads[1], "the content which was loaded for the refused page");
        final EntryResponse photos = features.entries(reader, CIRCLE_1_ID, ALBUM, EntryQuery.all().kind(PHOTO).oldestFirst(true).limit(Constants.MAX_ENTRY_PAGE));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), photos.getReturnCode());
        assertEquals(message, photos.getReturnMessage());
    }

    @Test
    void testWhatIsTooMuchForOnePageIsReadWithFewerEntriesOrWithoutTheContent() {
        final FeatureBean features = features();
        album(features);
        final byte[] reader = session(MEMBER_3);
        final byte[] photo = new byte[PHOTO_BYTES];

        // Fewer entries: the page is given, each entry with its content.
        final EntryResponse[] answered = new EntryResponse[1];
        final long[] loads = loadsOf(() -> answered[0] = features.entries(reader, CIRCLE_1_ID, ALBUM, EntryQuery.all().kind(PHOTO).limit(5)));
        final EntryResponse fewer = answered[0];
        assertEquals(List.of(13L, 12L, 11L, 10L, 9L), positions(fewer));
        // They are looked for twice: to measure their content, and to read it.
        assertEquals(10, loads[0], "the entries which were loaded for the page of five");
        assertEquals(5, loads[1], "the content which was loaded for the page of five");
        fewer.getEntries().forEach(entry -> assertArrayEquals(photo, Base64.getDecoder().decode(entry.getContent()), "the content of the photo at " + entry.getPosition()));
        // Without the content: the page of all entries is given, and an entry is read by itself.
        final EntryResponse bare = features.entries(reader, CIRCLE_1_ID, ALBUM, EntryQuery.all().content(false));
        assertEquals(PHOTOS + 2, positions(bare).size());
        assertTrue(bare.getEntries().stream().allMatch(entry -> entry.getContent() == null));
        final EntryResponse one = features.entry(reader, CIRCLE_1_ID, ALBUM, bare.getEntries().getLast().getEntryId());
        assertTrue(one.isOk(), one.getReturnMessage());
        assertArrayEquals(photo, Base64.getDecoder().decode(one.getEntries().getFirst().getContent()));
    }

    @Test
    void testOnlyTheContentOfThePageCountsForItsSize() {
        final FeatureBean features = features();
        album(features);
        final byte[] reader = session(MEMBER_3);

        // The captions are a page of their own, whatever else the feature holds.
        final EntryResponse captions = features.entries(reader, CIRCLE_1_ID, ALBUM, EntryQuery.all().kind("caption").oldestFirst(true));
        assertEquals(List.of(14L, 15L), positions(captions));
        assertEquals("first caption", text(captions.getEntries().getFirst()));
        assertEquals("second caption", text(captions.getEntries().getLast()));
    }

    @Test
    void testAPageGivesTheSameEntriesWithTheirContentAsWithout() {
        final FeatureBean features = features();
        on(features);
        final byte[] reader = session(MEMBER_3);
        final Entry note = add(features, MEMBER_2, "note", null, "a%1", "a%1").getEntries().getFirst();
        for (final String name : List.of("a_1", "a!1", "ab", "a%2")) {
            assertTrue(add(features, MEMBER_2, "note", null, name, name).isOk());
        }
        assertTrue(add(features, MEMBER_3, "vote", note.getEntryId(), "a%vote", "a%vote").isOk());
        assertTrue(add(features, MEMBER_2, "tick", null, "a%old", "a%old").isOk());
        entityManager.flush();
        entityManager.createNativeQuery("update eds_entries set added = dateadd('HOUR', -2, added) where kind = 'tick'").executeUpdate();
        entityManager.clear();
        assertTrue(add(features, MEMBER_2, "note", null, "a%last", "a%last").isOk());
        // Read-only, so the expired tick at position 7 is hidden by the statement and not deleted before it.
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.READONLY).isOk());
        entityManager.flush();
        entityManager.clear();

        assertPage(features, reader, List.of(8L, 6L, 5L, 4L, 3L, 2L, 1L), EntryQuery::all);
        assertPage(features, reader, List.of(1L, 2L, 3L, 4L, 5L, 6L, 8L), () -> EntryQuery.all().oldestFirst(true));
        assertPage(features, reader, List.of(8L, 5L, 4L), () -> EntryQuery.all().kind("note").limit(3));
        assertPage(features, reader, List.of(6L), () -> EntryQuery.all().about(note.getEntryId()));
        assertPage(features, reader, List.of(8L, 6L, 5L, 1L), () -> EntryQuery.all().namePrefix("a%"));
        assertPage(features, reader, List.of(2L), () -> EntryQuery.all().namePrefix("a_"));
        assertPage(features, reader, List.of(3L), () -> EntryQuery.all().namePrefix("a!"));
        assertPage(features, reader, List.of(3L, 4L), () -> EntryQuery.all().after(2L).before(6L).oldestFirst(true).limit(2));
        assertPage(features, reader, List.of(5L), () -> EntryQuery.all().kind("note").namePrefix("a%").after(1L).before(8L));
        assertPage(features, reader, List.of(6L), () -> EntryQuery.all().kind("vote").about(note.getEntryId()).namePrefix("a%").after(5L).before(7L).oldestFirst(true));
        assertPage(features, reader, List.of(), () -> EntryQuery.all().kind("tick"));
        assertPage(features, reader, List.of(), () -> EntryQuery.all().after(8L));
    }

    /** Each entry has its name as its content, so a content with a wrong entry shows. */
    private static void assertPage(final FeatureBean features, final byte[] reader, final List<Long> positions, final Supplier<EntryQuery> query) {
        final EntryResponse with = features.entries(reader, CIRCLE_1_ID, BOARD, query.get());
        assertEquals(positions, positions(with));
        assertEquals(positions, positions(features.entries(reader, CIRCLE_1_ID, BOARD, query.get().content(false))), "the page without the content");
        with.getEntries().forEach(entry -> assertEquals(entry.getName(), text(entry), "the content of the entry at " + entry.getPosition()));
    }

    @Test
    void testAContentOfSeveralPartsIsOneEntryOfThePage() {
        final FeatureBean features = features();
        declare(features, kindOf("scan", 5 * MIB));
        // As they are stored: a content of nothing and a small one in one part, then two and three parts.
        final List<byte[]> contents = List.of(filled(0, 0), filled(5 * MIB, 1), filled(100, 2), filled(5000, 3));
        for (final byte[] content : contents) {
            assertTrue(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, scan(content)).isOk());
        }
        entityManager.flush();
        entityManager.clear();
        assertEquals(List.of(1, 3, 1, 2), entityManager.createQuery(
                "select size(d.parts) from DataEntity d join EntryEntity e on e.metadata = d.metadata order by e.position", Integer.class).getResultList());

        final EntryResponse page = features.entries(session(MEMBER_3), CIRCLE_1_ID, TURNS, EntryQuery.all().oldestFirst(true));

        assertEquals(List.of(1L, 2L, 3L, 4L), positions(page));
        for (int i = 0; i < contents.size(); i++) {
            assertArrayEquals(contents.get(i), Base64.getDecoder().decode(page.getEntries().get(i).getContent()), "the content of the entry at " + (i + 1));
        }
        assertEquals(List.of(4L, 3L, 2L), positions(features.entries(session(MEMBER_3), CIRCLE_1_ID, TURNS, EntryQuery.all().limit(3))), "the newest three entries");
        assertArrayEquals(contents.get(1), Base64.getDecoder().decode(turnOf(features, page.getEntries().get(1).getEntryId()).getContent()), "the entry of three parts by itself");
        assertEquals("", turnOf(features, page.getEntries().getFirst().getEntryId()).getContent(), "the entry without a byte by itself");
    }

    @Test
    void testAnEntryWhichIsMoreThanAPageMayHoldIsReadByItself() {
        final Settings larger = Settings.independent();
        larger.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), String.valueOf(20 * MIB));
        final FeatureBean features = new FeatureBean(entityManager, larger);
        declare(features, kindOf("scan", 17 * MIB));
        final byte[] content = filled(17 * MIB, 7);
        final EntryResponse added = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, scan(content));
        assertTrue(added.isOk(), added.getReturnMessage());
        entityManager.flush();
        entityManager.clear();

        assertArrayEquals(content, Base64.getDecoder().decode(turnOf(features, added.getEntries().getFirst().getEntryId()).getContent()));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), features.entries(session(MEMBER_3), CIRCLE_1_ID, TURNS, EntryQuery.all()).getReturnCode());
    }

    /** Entries are read only when they are read with their content: what is written after a read, in the same persistence context, is stored all the same. */
    @Test
    void testWhatIsWrittenAfterARead() {
        final FeatureBean features = features();
        declare(features, kind("spot", ", \"change\": [\"author\"], \"keep\": \"member\""));
        final String spot = turn(features, "spot", null);
        entityManager.flush();
        entityManager.clear();
        final byte[] reader = session(MEMBER_3);

        assertWritten(features, TURNS, "spot", spot, () -> features.entries(reader, CIRCLE_1_ID, TURNS, EntryQuery.all()));
        assertWritten(features, TURNS, "spot", spot, () -> features.entry(reader, CIRCLE_1_ID, TURNS, spot));
        assertWritten(features, TURNS, "spot", spot, () -> features.entries(reader, CIRCLE_1_ID, TURNS, EntryQuery.all().content(false)));

        // The content which was just written is still at hand: a page without the content leaves its entry there too.
        turn(features, "spot", null);
        assertTrue(features.entries(reader, CIRCLE_1_ID, TURNS, EntryQuery.all().content(false)).isOk());
        entityManager.flush();
        entityManager.clear();
        assertEquals("spot", text(turnOf(features, spot)));
    }

    @Test
    void testWhatIsWrittenAfterAPageWasRefused() {
        final FeatureBean features = features();
        album(features);
        final byte[] reader = session(MEMBER_3);
        final EntryResponse added = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, ALBUM, body("cover", null, null, "cover"));
        assertTrue(added.isOk(), added.getReturnMessage());
        entityManager.flush();
        entityManager.clear();

        assertWritten(features, ALBUM, "cover", added.getEntries().getFirst().getEntryId(), () -> assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(),
                features.entries(reader, CIRCLE_1_ID, ALBUM, EntryQuery.all()).getReturnCode()));
    }

    /** The one entry which member2 has of the kind is changed after a read, and replaced after another; each is stored. */
    private void assertWritten(final FeatureBean features, final String feature, final String kind, final String entryId, final Runnable read) {
        read.run();
        final EntryResponse changed = features.changeEntry(session(MEMBER_2), CIRCLE_1_ID, feature, entryId, body(null, null, "changed", "changed"));
        assertTrue(changed.isOk(), changed.getReturnMessage());
        assertStored(features, feature, entryId, changed.getEntries().getFirst(), "changed");

        read.run();
        final EntryResponse replaced = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, feature, body(kind, null, "replaced", "replaced"));
        assertTrue(replaced.isOk(), replaced.getReturnMessage());
        assertStored(features, feature, entryId, replaced.getEntries().getFirst(), "replaced");
    }

    private void assertStored(final FeatureBean features, final String feature, final String entryId, final Entry answered, final String text) {
        entityManager.flush();
        entityManager.clear();
        final Entry stored = features.entry(session(MEMBER_3), CIRCLE_1_ID, feature, entryId).getEntries().getFirst();
        entityManager.clear();
        assertEquals(text, stored.getName());
        assertEquals(text, text(stored));
        assertEquals(answered.getPosition(), stored.getPosition());
        // The database keeps microseconds.
        assertTrue(Duration.between(answered.getChanged().atOffset(ZoneOffset.UTC), stored.getChanged().atOffset(ZoneOffset.UTC)).abs().toMillis() < 1,
                "changed at " + answered.getChanged() + ", stored " + stored.getChanged());
    }

    private static String kindOf(final String name, final int size) {
        return '"' + name + "\": {\"add\": \"WRITE\", \"size\": " + size + '}';
    }

    private static byte[] filled(final int size, final int with) {
        final byte[] content = new byte[size];
        Arrays.fill(content, (byte) with);

        return content;
    }

    private static EntryRequest scan(final byte[] content) {
        final EntryRequest scan = body("scan", null, null, null);
        scan.setContent(Base64.getEncoder().encodeToString(content));

        return scan;
    }

    @Test
    void testCounting() {
        final FeatureBean features = features();
        final Listed listed = listed(features);
        final byte[] reader = session(MEMBER_3);

        // Counting, which is how a client finds what wasn't seen yet.
        assertEquals(5L, features.count(reader, CIRCLE_1_ID, BOARD, null, null).getCount());
        assertEquals(3L, features.count(reader, CIRCLE_1_ID, BOARD, "note", null).getCount());
        assertEquals(2L, features.count(reader, CIRCLE_1_ID, BOARD, "note", listed.n1().getPosition()).getCount());
        assertEquals(0L, features.count(reader, CIRCLE_1_ID, BOARD, "note", listed.n3().getPosition()).getCount());
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.count(session(MEMBER_4), CIRCLE_1_ID, BOARD, null, null).getReturnCode());
    }

    // =========================================================================
    // What the others are told
    // =========================================================================

    /** A manager made by hand takes the limit of the writes which the Bean would give it. */
    private static FeatureManager counted(final FeatureManager manager) {
        manager.limitWrites(WriteLimit.permissive(null));

        return manager;
    }

    @Test
    void testWhatHappenedIsCollected() {
        on(features());
        final String circleId = CIRCLE_1_ID;

        final FeatureManager adding = counted(new FeatureManager(settings, entityManager));
        final Entry note = adding.addEntry(session(MEMBER_2), circleId, BOARD, body("note", null, null, "x")).getEntries().getFirst();
        assertEquals(1, adding.events().size());
        assertEquals(FeatureEvent.Change.ADDED, adding.events().getFirst().change());
        assertEquals(note.getEntryId(), adding.events().getFirst().entry().getEntryId());
        assertEquals(BOARD, adding.events().getFirst().feature());
        assertEquals(circleId, adding.events().getFirst().circleId());
        counted(new FeatureManager(settings, entityManager)).addEntry(session(MEMBER_3), circleId, BOARD, body("vote", note.getEntryId(), null, "yes"));

        final FeatureManager changing = counted(new FeatureManager(settings, entityManager));
        changing.changeEntry(session(MEMBER_2), circleId, BOARD, note.getEntryId(), body(null, null, null, "y"));
        assertEquals(List.of(FeatureEvent.Change.CHANGED), changing.events().stream().map(FeatureEvent::change).toList());

        // Removing tells about what went along, the deepest first.
        final FeatureManager removing = counted(new FeatureManager(settings, entityManager));
        removing.removeEntry(session(MEMBER_2), circleId, BOARD, note.getEntryId());
        assertEquals(List.of(FeatureEvent.Change.REMOVED, FeatureEvent.Change.REMOVED), removing.events().stream().map(FeatureEvent::change).toList());
        assertEquals("vote", removing.events().getFirst().entry().getKind());
        assertEquals(note.getEntryId(), removing.events().getLast().entry().getEntryId());

        final FeatureManager switching = counted(new FeatureManager(settings, entityManager));
        switching.setCircleFeature(session(MEMBER_1), circleId, BOARD, FeatureState.OFF);
        assertEquals(List.of(FeatureEvent.Change.FEATURE), switching.events().stream().map(FeatureEvent::change).toList());
        assertNull(switching.events().getFirst().entry());

        // A refused request tells nothing.
        final FeatureBean refused = features();
        assertFalse(refused.addEntry(session(MEMBER_2), circleId, BOARD, body("note", null, null, "x")).isOk());
    }

    @Test
    void testADeclarationWhichCouldNotWorkIsRefused() {
        final FeatureBean features = features();
        final byte[] administrator = session(Constants.ADMIN_ACCOUNT);
        final String aged = "{\"feature\": \"aged\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"keep\": \"age:9223372036854775807\", \"size\": 10}}}";
        final String circle = "{\"feature\": \"circle\", \"version\": 1, \"kinds\": {\"a\": {\"add\": \"WRITE\", \"about\": \"b\", \"size\": 10}, "
                + "\"b\": {\"add\": \"WRITE\", \"about\": \"a\", \"size\": 10}}}";

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(administrator, "aged", aged).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.putFeature(administrator, "circle", circle).getReturnCode());
    }

    @Test
    void testRemovingTakesAlongWhatIsAboutItAsDeepAsItGoes() {
        // The longest chain of kinds a declaration may have, each about the one before: removing looks as deep as that.
        final StringBuilder kinds = new StringBuilder();
        for (int i = 0; i < FeatureDeclaration.MAX_ABOUT_DEPTH; i++) {
            final String about = (i > 0) ? ", \"about\": \"k" + (i - 1) + '"' : "";
            kinds.append((i > 0) ? ", " : "").append("\"k").append(i).append("\": {\"add\": \"WRITE\", \"remove\": [\"author\"]").append(about).append(", \"size\": 10}");
        }
        final String declaration = "{\"feature\": \"chain\", \"version\": 1, \"kinds\": {" + kinds + "}}";
        final FeatureBean features = features();
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "chain", declaration).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "chain", FeatureState.ON).isOk());
        final byte[] writer = session(MEMBER_2);
        String about = null;
        String first = null;
        for (int i = 0; i < FeatureDeclaration.MAX_ABOUT_DEPTH; i++) {
            final EntryResponse added = features.addEntry(writer, CIRCLE_1_ID, "chain", body("k" + i, about, null, "x"));
            assertTrue(added.isOk(), added.getReturnMessage());
            about = added.getEntries().getFirst().getEntryId();
            first = (first != null) ? first : about;
        }

        final EntryResponse removed = features.removeEntry(writer, CIRCLE_1_ID, "chain", first);
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertEquals(0L, features.count(writer, CIRCLE_1_ID, "chain", null, null).getCount());
    }

    @Test
    void testRemovingAnEntryRefusesWhileSomethingAboutItIsClosed() {
        // A closed entry can't be removed, so it does not go with its open parent either.
        final String declaration = """
                {"feature": "tree", "version": 1, "kinds": {
                  "post":    {"add": "WRITE", "remove": ["author"], "size": 100},
                  "comment": {"add": "WRITE", "remove": ["author"], "close": ["author"], "about": "post", "size": 100},
                  "reply":   {"add": "WRITE", "remove": ["author"], "close": ["author"], "about": "comment", "size": 100}
                }}""";
        final FeatureBean features = features();
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), "tree", declaration).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "tree", FeatureState.ON).isOk());
        final byte[] author = session(MEMBER_2);
        final byte[] other = session(MEMBER_1);
        final String post = features.addEntry(author, CIRCLE_1_ID, "tree", body("post", null, null, "a post")).getEntries().getFirst().getEntryId();
        final String comment = features.addEntry(other, CIRCLE_1_ID, "tree", body("comment", post, null, "a comment")).getEntries().getFirst().getEntryId();
        final String reply = features.addEntry(author, CIRCLE_1_ID, "tree", body("reply", comment, null, "a reply")).getEntries().getFirst().getEntryId();

        // The comment is closed by its author: the post stays.
        assertTrue(features.closeEntry(other, CIRCLE_1_ID, "tree", comment, true).isOk());
        final EntryResponse refused = features.removeEntry(author, CIRCLE_1_ID, "tree", post);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("An entry about this one is closed; open it first.", refused.getReturnMessage());
        assertEquals(3L, features.count(author, CIRCLE_1_ID, "tree", null, null).getCount());

        // Open again, and a closed entry deeper down holds the removal back too.
        assertTrue(features.closeEntry(other, CIRCLE_1_ID, "tree", comment, false).isOk());
        assertTrue(features.closeEntry(author, CIRCLE_1_ID, "tree", reply, true).isOk());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(author, CIRCLE_1_ID, "tree", post).getReturnCode());
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), features.removeEntry(other, CIRCLE_1_ID, "tree", comment).getReturnCode());
        assertEquals(3L, features.count(author, CIRCLE_1_ID, "tree", null, null).getCount());

        // Nothing closed below: the post goes with everything about it.
        assertTrue(features.closeEntry(author, CIRCLE_1_ID, "tree", reply, false).isOk());
        final EntryResponse removed = features.removeEntry(author, CIRCLE_1_ID, "tree", post);
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertEquals(3, removed.getEntries().size());
        assertEquals(0L, features.count(author, CIRCLE_1_ID, "tree", null, null).getCount());
    }

    @Test
    void testWhatARequestLacks() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "a note").getEntries().getFirst();
        final byte[] member2 = session(MEMBER_2);

        // No Session token.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), features.entries(null, CIRCLE_1_ID, BOARD, EntryQuery.all()).getReturnCode());
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), features.entries(new byte[0], CIRCLE_1_ID, BOARD, EntryQuery.all()).getReturnCode());
        // A name which can't be a feature's.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, "Not A Feature", FeatureState.ON).getReturnCode());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entries(member2, CIRCLE_1_ID, "Not A Feature", EntryQuery.all()).getReturnCode());
        // No entry, no change, and a name of blanks only.
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.entry(member2, CIRCLE_1_ID, BOARD, null).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), features.changeEntry(member2, CIRCLE_1_ID, BOARD, note.getEntryId(), null).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), add(features, MEMBER_2, "note", null, "   ", "x").getReturnCode());
        assertEquals("a note", text(features.entry(member2, CIRCLE_1_ID, BOARD, note.getEntryId()).getEntries().getFirst()));
    }

    @Test
    void testADamagedEntryDoesntHideTheOthers() {
        final FeatureBean features = features();
        on(features);
        final Entry garbled = add(features, MEMBER_2, "note", null, null, "garbled").getEntries().getFirst();
        final Entry emptied = add(features, MEMBER_2, "note", null, null, "emptied").getEntries().getFirst();
        add(features, MEMBER_2, "note", null, null, "whole");
        entityManager.flush();

        // The content and the author of one are garbled; the content of another is gone.
        final DataEntity data = data(garbled);
        data.setData(new byte[data.getData().length]);
        entity(garbled).setAuthor(new byte[48]);
        entityManager.remove(data(emptied));
        entityManager.flush();
        entityManager.clear();

        final List<Entry> listed = features.entries(session(MEMBER_3), CIRCLE_1_ID, BOARD, EntryQuery.all().oldestFirst(true)).getEntries();
        assertEquals(3, listed.size());
        assertEquals(garbled.getEntryId(), listed.getFirst().getEntryId());
        assertNull(listed.getFirst().getContent());
        assertNull(listed.getFirst().getMemberId());
        assertNull(listed.getFirst().getAccountName());
        assertEquals(emptied.getEntryId(), listed.get(1).getEntryId());
        assertNull(listed.get(1).getContent());
        assertEquals(MEMBER_2, listed.get(1).getAccountName());
        assertEquals("whole", text(listed.get(2)));
    }

    @Test
    void testDeletingTheFolderOfAFeatureTakesTheFeatureWithIt() {
        final FeatureBean features = features();
        on(features);
        assertEquals(1, count(Sql.COUNT_CIRCLE_FEATURES));
        entityManager.remove(folder());
        entityManager.flush();
        entityManager.clear();

        // The folder is the feature's: the database doesn't leave a feature which names a folder that is gone.
        assertEquals(0, count(Sql.COUNT_CIRCLE_FEATURES));
        assertTrue(features.circleFeatures(session(MEMBER_1), CIRCLE_1_ID).getFeatures().isEmpty());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), features.removeCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD).getReturnCode());
    }

    @Test
    void testAFeatureNeedsItsOwnExistingFolder() {
        final FeatureBean features = features();
        on(features);
        final String insert = "INSERT INTO eds_circle_features (circle_id, feature_id, state, folder_id) "
                + "SELECT 2, feature_id, 'ON', %s FROM eds_circle_features WHERE circle_id = 1";

        // A folder which is no row.
        final Query query = entityManager.createNativeQuery(insert.formatted("2000000"));

        assertThrows(PersistenceException.class, query::executeUpdate);
    }

    @Test
    void testAFolderIsTheFolderOfOneFeatureOnly() {
        final FeatureBean features = features();
        on(features);
        final String insert = "INSERT INTO eds_circle_features (circle_id, feature_id, state, folder_id) "
                + "SELECT 2, feature_id, 'ON', folder_id FROM eds_circle_features WHERE circle_id = 1";

        final Query query = entityManager.createNativeQuery(insert);

        assertThrows(PersistenceException.class, query::executeUpdate);
    }

    @Test
    void testSwitchingAFeatureOffAndOnKeepsItsFolderAndEntries() {
        final FeatureBean features = features();
        on(features);
        final Entry note = add(features, MEMBER_2, "note", null, null, "a note").getEntries().getFirst();
        final long folder = count(Sql.FEATURE_FOLDER);

        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.OFF).isOk());
        assertEquals(1, count(Sql.COUNT_CIRCLE_FEATURES));
        assertEquals(folder, count(Sql.FEATURE_FOLDER));
        assertEquals(1, count(Sql.COUNT_ENTRIES));

        assertTrue(features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
        assertEquals(1, count(Sql.COUNT_CIRCLE_FEATURES));
        assertEquals(folder, count(Sql.FEATURE_FOLDER));
        assertEquals(1, count(Sql.COUNT_METADATA_BY_ID, folder));
        assertEquals(1, features.entries(session(MEMBER_1), CIRCLE_1_ID, BOARD, EntryQuery.all()).getEntries().size());
        assertEquals(note.getEntryId(), features.entries(session(MEMBER_1), CIRCLE_1_ID, BOARD, EntryQuery.all()).getEntries().getFirst().getEntryId());
    }

    // =========================================================================
    // Cycles: no declaration has one, the entries stored under two could
    // =========================================================================

    @Test
    void testAnEntryIsNotMovedUnderOneWhichIsAboutIt() {
        final FeatureBean features = features();
        declare(features, kind("plan", ""), kind("step", about("plan")));
        final String plan = turn(features, "plan", null);
        final String step = turn(features, "step", plan);
        declare(features, kind("plan", movedUnder("step")), kind("step", ""));
        final Entry before = turnOf(features, plan);

        assertRefusedAsCycle(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, body("plan", step, "moved", "moved")));

        // Nothing of it is written: the transaction of the test is not rolled back by the refusal.
        entityManager.flush();
        entityManager.clear();
        final Entry after = turnOf(features, plan);
        assertNull(after.getAbout());
        assertEquals(before.getPosition(), after.getPosition());
        assertEquals(before.getName(), after.getName());
        assertEquals("plan", text(after));
    }

    @Test
    void testAnEntryIsNotMovedUnderOneWhichIsAboutItThroughAThird() {
        final FeatureBean features = features();
        declare(features, kind("plan", ""), kind("step", about("plan")), kind("note", about("step")));
        final String plan = turn(features, "plan", null);
        final String note = turn(features, "note", turn(features, "step", plan));
        declare(features, kind("plan", movedUnder("note")), kind("step", ""), kind("note", about("step")));

        assertRefusedAsCycle(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, body("plan", note, null, "moved")));
        assertNull(turnOf(features, plan).getAbout());
    }

    @Test
    void testAnEntryIsNotMovedUnderTheEndOfAChainLongerThanADeclarationAllows() {
        final FeatureBean features = features();
        final List<String> chain = chain(features);

        assertRefusedAsCycle(features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, body("k0", chain.getLast(), null, "moved")));
        assertNull(turnOf(features, chain.getFirst()).getAbout());
    }

    @Test
    void testAnEntryIsAboutAClosedOneHoweverFarAboveItIs() {
        final FeatureBean features = features();
        final List<String> chain = chain(features);
        final String last = chain.getLast();
        final String lastKind = turnOf(features, last).getKind();
        declare(features, kind(lastKind, ""), kind("note", about(lastKind)));
        final byte[] author = session(MEMBER_2);
        // The closed one is one level above the last entry, then two, and so on, up to the first of the chain.
        for (int above = chain.size() - 2; above >= 0; above--) {
            close(chain.get(above), true);
            assertRefusedAsAboutAClosedOne(features.closeEntry(author, CIRCLE_1_ID, TURNS, last, true));
            assertRefusedAsAboutAClosedOne(features.removeEntry(author, CIRCLE_1_ID, TURNS, last));
            assertRefusedAsAboutAClosedOne(features.addEntry(author, CIRCLE_1_ID, TURNS, body("note", last, null, "late")));
            close(chain.get(above), false);
        }
        assertEquals(chain.size(), count(Sql.COUNT_ENTRIES));
    }

    @Test
    void testAClosedEntryBelowRefusesTheRemovalAsDeepAsItGoes() {
        final FeatureBean features = features();
        final List<String> chain = chain(features);
        final byte[] author = session(MEMBER_2);
        for (int depth = 1; depth < chain.size(); depth++) {
            close(chain.get(depth), true);
            final EntryResponse refused = features.removeEntry(author, CIRCLE_1_ID, TURNS, chain.getFirst());
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), "depth " + depth);
            assertEquals("An entry about this one is closed; open it first.", refused.getReturnMessage());
            assertEquals(chain.size(), count(Sql.COUNT_ENTRIES), "depth " + depth);
            close(chain.get(depth), false);
        }

        final EntryResponse removed = features.removeEntry(author, CIRCLE_1_ID, TURNS, chain.getFirst());
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertEquals(chain.reversed(), removed.getEntries().stream().map(Entry::getEntryId).toList());
    }

    @Test
    void testAClosedEntryBesideAnOldCycleRefusesTheRemoval() {
        final FeatureBean features = features();
        final OldCycle cycle = oldCycle(features);
        final String beside = turn(features, "note", cycle.plan());
        close(beside, true);

        for (final String entryId : List.of(cycle.plan(), cycle.step())) {
            final EntryResponse refused = features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, entryId);
            assertEquals("An entry about this one is closed; open it first.", refused.getReturnMessage());
        }
        assertEquals(3L, count(Sql.COUNT_ENTRIES));
    }

    @Test
    void testARemovalTakesTheSameStatementsWhateverItsNumberOfEntries() {
        final FeatureBean features = features();
        declare(features, kind("post", ""), kind("comment", about("post")), kind("reply", about("comment")));

        final long few = statementsOfARemoval(features, 1);
        final long many = statementsOfARemoval(features, 6);

        assertEquals(few, many, "the statements of a removal of 3 and of 43 entries");
    }

    /** The statements of the removal of a post with the given number of comments, each with as many replies. */
    private long statementsOfARemoval(final FeatureBean features, final int each) {
        final String post = turn(features, "post", null);
        for (int i = 0; i < each; i++) {
            final String comment = turn(features, "comment", post);
            for (int j = 0; j < each; j++) {
                turn(features, "reply", comment);
            }
        }
        final byte[] author = session(MEMBER_2);
        entityManager.flush();
        entityManager.clear();
        final org.hibernate.stat.Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(org.hibernate.SessionFactory.class).getStatistics();
        final boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            final EntryResponse removed = features.removeEntry(author, CIRCLE_1_ID, TURNS, post);
            assertTrue(removed.isOk(), removed.getReturnMessage());
            assertEquals(1 + each + each * each, removed.getEntries().size());
            return statistics.getPrepareStatementCount();
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    private void close(final String entryId, final boolean closed) {
        entity(entryId).setClosed(closed);
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void testAnOldCycleLongerThanADeclarationAllowsIsRemovedAsAWhole() {
        final FeatureBean features = features();
        final List<String> chain = chain(features);
        link(chain.getFirst(), chain.getLast());

        final EntryResponse removed = features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, chain.getFirst());
        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertEquals(chain.reversed(), removed.getEntries().stream().map(Entry::getEntryId).toList());
        assertEquals(0L, count(Sql.COUNT_ENTRIES));
        assertEquals(count(Sql.PARTS_OF_CIRCLE, CIRCLE_1_ID), count(Sql.STORED_BYTES_OF_CIRCLE, CIRCLE_1_ID));
    }

    @Test
    void testAnEntryOfAnOldCycleIsOpenedAndMovedOutOfIt() {
        final FeatureBean features = features();
        final OldCycle cycle = oldCycle(features);
        final byte[] author = session(MEMBER_2);
        assertTrue(features.closeEntry(author, CIRCLE_1_ID, TURNS, cycle.plan(), true).isOk());

        final EntryResponse opened = features.closeEntry(author, CIRCLE_1_ID, TURNS, cycle.plan(), false);
        assertTrue(opened.isOk(), opened.getReturnMessage());
        assertFalse(turnOf(features, cycle.plan()).getClosed());

        // About a new entry, the plan leaves the cycle, and there is none any more: the way back is refused.
        final String other = turn(features, "step", null);
        assertEquals(cycle.plan(), turn(features, "plan", other));
        assertEquals(other, turnOf(features, cycle.plan()).getAbout());
        assertEquals(cycle.plan(), turnOf(features, cycle.step()).getAbout());
        assertRefusedAsCycle(features.addEntry(author, CIRCLE_1_ID, TURNS, body("plan", cycle.step(), null, "back")));
    }

    @Test
    void testAnEntryUnderAnotherClosedOneIsNotOpened() {
        final FeatureBean features = features();
        final byte[] author = session(MEMBER_2);
        declare(features, kind("plan", ""), kind("step", about("plan")), kind("note", about("step")));
        final String plan = turn(features, "plan", null);
        final String step = turn(features, "step", plan);
        final String note = turn(features, "note", step);
        for (final String entry : List.of(note, step, plan)) {
            assertTrue(features.closeEntry(author, CIRCLE_1_ID, TURNS, entry, true).isOk());
        }

        assertRefusedAsAboutAClosedOne(features.closeEntry(author, CIRCLE_1_ID, TURNS, step, false));
        assertRefusedAsAboutAClosedOne(features.closeEntry(author, CIRCLE_1_ID, TURNS, note, false));
        // From above, each is opened.
        for (final String entry : List.of(plan, step, note)) {
            final EntryResponse opened = features.closeEntry(author, CIRCLE_1_ID, TURNS, entry, false);
            assertTrue(opened.isOk(), opened.getReturnMessage());
        }
    }

    @Test
    void testAnEntryOfAnOldCycleUnderAnotherClosedOneIsNotOpened() {
        final FeatureBean features = features();
        final OldCycle cycle = oldCycle(features);
        final byte[] author = session(MEMBER_2);
        assertTrue(features.closeEntry(author, CIRCLE_1_ID, TURNS, cycle.plan(), true).isOk());

        assertRefusedAsAboutAClosedOne(features.closeEntry(author, CIRCLE_1_ID, TURNS, cycle.step(), true));
        // Both closed, as no request leaves them: each stands in the way of the other.
        entity(cycle.step()).setClosed(Boolean.TRUE);
        entityManager.flush();
        entityManager.clear();
        assertRefusedAsAboutAClosedOne(features.closeEntry(author, CIRCLE_1_ID, TURNS, cycle.step(), false));
        assertRefusedAsAboutAClosedOne(features.closeEntry(author, CIRCLE_1_ID, TURNS, cycle.plan(), false));
    }

    @Test
    void testAnAddUnderAnOldCycleIsDone() {
        final FeatureBean features = features();
        final OldCycle cycle = oldCycle(features);
        final String under = turn(features, "note", cycle.plan());

        // A new entry, and the same one moved to another parent under the cycle and back.
        final String mark = turn(features, "mark", under);
        final String other = turn(features, "note", cycle.plan());
        assertEquals(mark, turn(features, "mark", other));
        assertEquals(other, turnOf(features, mark).getAbout());
        assertEquals(mark, turn(features, "mark", under));
    }

    @Test
    void testAnAddAboutTheSameEntryIsDoneInAnOldCycleToo() {
        final FeatureBean features = features();
        final OldCycle cycle = oldCycle(features);
        final long before = turnOf(features, cycle.plan()).getPosition();

        assertEquals(cycle.plan(), turn(features, "plan", cycle.step()));

        final Entry replaced = turnOf(features, cycle.plan());
        assertEquals(cycle.step(), replaced.getAbout());
        assertTrue(replaced.getPosition() > before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"member", "member-about"})
    void testAKindWhichBecomesOneForEachMemberKeepsTheOlderEntries(final String keep) {
        final FeatureBean features = features();
        declare(features, kind("post", ""), kind("vote", about("post")), kind("reply", about("vote")));
        final String post = turn(features, "post", null);
        final String older = turn(features, "vote", post);
        final String newer = turn(features, "vote", post);
        final String reply = turn(features, "reply", older);

        declare(features, kind("post", ""), kind("vote", about("post") + ", \"keep\": \"" + keep + "\""), kind("reply", about("vote")));

        // Each new one replaces the newest; the older one stays, with what is about it, until it is removed.
        assertEquals(newer, turn(features, "vote", post));
        assertEquals(newer, turn(features, "vote", post));
        assertEquals(List.of(newer, reply, older, post), features.entries(session(MEMBER_2), CIRCLE_1_ID, TURNS, EntryQuery.all()).getEntries().stream().map(Entry::getEntryId).toList());
        assertTrue(features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, older).isOk());
        assertEquals(newer, turn(features, "vote", post));
        assertEquals(2L, count(Sql.COUNT_ENTRIES));
    }

    @Test
    void testAnOldCycleIsPruned() {
        final FeatureBean features = features();
        oldCycle(features);
        declare(features, kind("plan", movedUnder("step")), kind("step", ", \"keep\": \"count:1\""));

        final String newest = turn(features, "step", null);

        assertEquals(1L, count(Sql.COUNT_ENTRIES));
        assertNull(turnOf(features, newest).getAbout());
        assertEquals(count(Sql.PARTS_OF_CIRCLE, CIRCLE_1_ID), count(Sql.STORED_BYTES_OF_CIRCLE, CIRCLE_1_ID));
    }

    @Test
    void testOfWhatIsPrunedTogetherEachIsToldBeforeTheEntryItIsAbout() {
        final List<FeatureEvent> events = new ArrayList<>();
        final FeatureBean features = new FeatureBean(entityManager, settings, events::add);
        // Two plans, one about a step which is about the other; then plans are about nothing, and only the newest is kept.
        declare(features, kind("plan", ""), kind("step", about("plan")));
        final String root = turn(features, "plan", null);
        final String middle = turn(features, "step", root);
        declare(features, kind("plan", about("step")), kind("step", ""));
        final String leaf = turn(features, "plan", middle);
        declare(features, kind("plan", ", \"keep\": \"count:1\""), kind("step", about("plan")));
        events.clear();

        final String added = turn(features, "plan", null);

        assertEquals(1L, count(Sql.COUNT_ENTRIES));
        assertEquals(List.of(leaf, middle, root, added), events.stream().map(event -> event.entry().getEntryId()).toList());
    }

    @Test
    void testTheTimeAnEntryTellsIsTheOneItsAgeIsCountedFrom() {
        final FeatureBean features = features();
        declare(features, kind("post", ", \"keep\": \"age:60\""));
        final EntryResponse response = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, body("post", null, null, "post"));
        assertTrue(response.isOk(), response.getReturnMessage());
        final Entry added = response.getEntries().getFirst();
        final EntryEntity stored = entity(added);
        assertEquals(stored.getAdded(), added.getAdded());

        // Its metadata was made 30 seconds before, as storing the content took so long.
        stored.getMetadata().setAdded(stored.getAdded().minusSeconds(30));
        entityManager.flush();
        entityManager.clear();
        // As the database has it, which keeps microseconds.
        final LocalDateTime kept = entity(added).getAdded();

        assertEquals(kept, turnOf(features, added.getEntryId()).getAdded());
        assertEquals(List.of(kept), features.entries(session(MEMBER_2), CIRCLE_1_ID, TURNS, EntryQuery.all()).getEntries().stream().map(Entry::getAdded).toList());
    }

    @Test
    void testOnlyWhoMayRemovesAnEntryOfAnOldCycle() {
        final FeatureBean features = features();
        final OldCycle cycle = oldCycle(features);

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_1), CIRCLE_1_ID, TURNS, cycle.plan()).getReturnCode());
        assertEquals(2L, count(Sql.COUNT_ENTRIES));
    }

    @Test
    void testAnOldCycleIsRemovedWithWhatIsAboutIt() {
        final List<FeatureEvent> events = new ArrayList<>();
        final FeatureBean features = new FeatureBean(entityManager, settings, events::add);
        final OldCycle cycle = oldCycle(features);
        final String beside = turn(features, "note", cycle.plan());
        entityManager.flush();
        entityManager.clear();
        events.clear();

        final EntryResponse removed = features.removeEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, cycle.plan());

        assertTrue(removed.isOk(), removed.getReturnMessage());
        final List<String> told = removed.getEntries().stream().map(Entry::getEntryId).toList();
        assertEquals(3, told.size());
        assertEquals(Set.of(cycle.plan(), cycle.step(), beside), Set.copyOf(told));
        assertTrue(told.indexOf(beside) < told.indexOf(cycle.plan()), "what is about an entry is told before it");
        assertEquals(told, events.stream().filter(event -> event.change() == FeatureEvent.Change.REMOVED).map(event -> event.entry().getEntryId()).toList());
        assertEquals(3, events.size());
        assertEquals(0L, count(Sql.COUNT_ENTRIES));
        assertEquals(count(Sql.PARTS_OF_CIRCLE, CIRCLE_1_ID), count(Sql.STORED_BYTES_OF_CIRCLE, CIRCLE_1_ID));
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private FeatureBean features() {
        return new FeatureBean(entityManager, settings);
    }

    /** The features of a stone which asks for the passphrase when a declaration is replaced. */
    private FeatureBean asking() {
        return new FeatureBean(entityManager, switchedOn());
    }

    private Settings switchedOn() {
        final Settings mine = newSettings();
        mine.set(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE, "true");
        return mine;
    }

    private static DeclareFeatureRequest byPassphrase(final String account, final String name, final String declaration) {
        final DeclareFeatureRequest request = prepareRequest(DeclareFeatureRequest.class, account);
        request.setFeature(name);
        request.setDeclaration(declaration);
        return request;
    }

    private DeclareFeatureRequest bySession(final String account, final String name, final String declaration) {
        final DeclareFeatureRequest request = prepareSessionRequest(DeclareFeatureRequest.class, session(account));
        request.setFeature(name);
        request.setDeclaration(declaration);
        return request;
    }

    private static void assertClearsTheCredential(final FeatureBean features, final DeclareFeatureRequest request, final ReturnCode expected) {
        final byte[] held = request.getCredential();
        assertFalse(Arrays.equals(new byte[held.length], held), "The request holds the credential before");

        final FeatureResponse response = features.declareFeature(request);

        assertEquals(expected.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertArrayEquals(new byte[held.length], held, "The credential is cleared, answered " + response.getReturnCode());
    }

    private static void assertAsksForThePassphrase(final FeatureResponse response) {
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("It is only permitted to replace the declaration of a feature when authenticating with Passphrase.", response.getReturnMessage());
    }

    private void offer(final FeatureBean features) {
        final FeatureResponse response = features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    /** The stone offers the board, and circle1 has it switched on. */
    private void on(final FeatureBean features) {
        offer(features);
        final CircleFeatureResponse response = features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, BOARD, FeatureState.ON);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    /** The entries the listing tests list: three notes, a pin, and a vote about the second note. */
    private record Listed(Entry n1, Entry n2, Entry n3, Entry pin) {}

    private Listed listed(final FeatureBean features) {
        on(features);
        final Entry n1 = add(features, MEMBER_2, "note", null, "2026-11/a", "n1").getEntries().getFirst();
        final Entry n2 = add(features, MEMBER_2, "note", null, "2026-11/b", "n2").getEntries().getFirst();
        final Entry n3 = add(features, MEMBER_2, "note", null, "2026-12/a", "n3").getEntries().getFirst();
        final Entry pin = add(features, MEMBER_1, "pin", null, "100%_sure", "p").getEntries().getFirst();
        add(features, MEMBER_3, "vote", n2.getEntryId(), null, "yes");
        return new Listed(n1, n2, n3, pin);
    }

    private EntryResponse add(final FeatureBean features, final String account, final String kind, final String about, final String name, final String text) {
        return features.addEntry(session(account), CIRCLE_1_ID, BOARD, body(kind, about, name, text));
    }

    /**
     * The stone offers the album, circle1 has it switched on, and member2 has added the photos (positions 1 to 13) and two captions
     * (14 and 15). The persistence context is emptied, so the test holds none of the content.
     */
    private void album(final FeatureBean features) {
        final FeatureResponse offered = features.putFeature(session(Constants.ADMIN_ACCOUNT), ALBUM, ALBUM_DECLARATION);
        assertTrue(offered.isOk(), offered.getReturnMessage());
        final CircleFeatureResponse on = features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, ALBUM, FeatureState.ON);
        assertTrue(on.isOk(), on.getReturnMessage());
        final byte[] writer = session(MEMBER_2);
        final EntryRequest photo = new EntryRequest();
        photo.setKind(PHOTO);
        photo.setContent(Base64.getEncoder().encodeToString(new byte[PHOTO_BYTES]));
        for (int i = 0; i < PHOTOS; i++) {
            final EntryResponse added = features.addEntry(writer, CIRCLE_1_ID, ALBUM, photo);
            assertTrue(added.isOk(), added.getReturnMessage());
        }
        for (final String caption : List.of("first caption", "second caption")) {
            final EntryResponse added = features.addEntry(writer, CIRCLE_1_ID, ALBUM, body("caption", null, null, caption));
            assertTrue(added.isOk(), added.getReturnMessage());
        }
        entityManager.flush();
        entityManager.clear();
    }

    /** A plan and a step which are about each other, as an older stone let them become. */
    private record OldCycle(String plan, String step) {}

    /** Member2's plan is about their step; the link the other way is written past the rules, with a right seal. */
    private OldCycle oldCycle(final FeatureBean features) {
        declare(features, kind("plan", movedUnder("step")), kind("step", ""), kind("note", about("plan")), kind("mark", movedUnder("note")));
        final String step = turn(features, "step", null);
        final String plan = turn(features, "plan", step);
        link(step, plan);

        return new OldCycle(plan, step);
    }

    /**
     * Eighteen entries, each about the one before: two more than one declaration lets a chain have, so they are
     * stored under two. At last the first kind is one which moves, under the last.
     */
    private List<String> chain(final FeatureBean features) {
        final int length = FeatureDeclaration.MAX_ABOUT_DEPTH + 2;
        final List<String> chain = new ArrayList<>();
        while (chain.size() < length) {
            // The kind of the last entry is declared again, about nothing.
            final int first = Math.max(0, chain.size() - 1);
            final int end = Math.min(length, first + FeatureDeclaration.MAX_ABOUT_DEPTH);
            declare(features, IntStream.range(first, end).mapToObj(i -> kind("k" + i, (i > first) ? about("k" + (i - 1)) : "")).toArray(String[]::new));
            for (int i = chain.size(); i < end; i++) {
                chain.add(turn(features, "k" + i, chain.isEmpty() ? null : chain.getLast()));
            }
        }
        final String last = "k" + (length - 1);
        declare(features, kind("k0", movedUnder(last)), kind(last, ""));

        return chain;
    }

    /** The declaration of the feature is replaced by one of these kinds. */
    private void declare(final FeatureBean features, final String... kinds) {
        final FeatureResponse declared = features.putFeature(session(Constants.ADMIN_ACCOUNT), TURNS,
                "{\"feature\": \"turns\", \"version\": 1, \"kinds\": {" + String.join(", ", kinds) + "}}");
        assertTrue(declared.isOk(), declared.getReturnMessage());
        final CircleFeatureResponse on = features.setCircleFeature(session(MEMBER_1), CIRCLE_1_ID, TURNS, FeatureState.ON);
        assertTrue(on.isOk(), on.getReturnMessage());
    }

    private static String kind(final String name, final String rules) {
        return '"' + name + "\": {\"add\": \"WRITE\", \"remove\": [\"author\"], \"close\": [\"author\"], \"size\": 100" + rules + '}';
    }

    private static String about(final String kind) {
        return ", \"about\": \"" + kind + '"';
    }

    /** The one entry of a Member, which each add moves under the entry it names. */
    private static String movedUnder(final String kind) {
        return about(kind) + ", \"keep\": \"member\"";
    }

    /** An entry of member2, with its kind as its content. */
    private String turn(final FeatureBean features, final String kind, final String about) {
        final EntryResponse added = features.addEntry(session(MEMBER_2), CIRCLE_1_ID, TURNS, body(kind, about, null, kind));
        assertTrue(added.isOk(), added.getReturnMessage());

        return added.getEntries().getFirst().getEntryId();
    }

    private Entry turnOf(final FeatureBean features, final String entryId) {
        final EntryResponse read = features.entry(session(MEMBER_3), CIRCLE_1_ID, TURNS, entryId);
        assertTrue(read.isOk(), read.getReturnMessage());

        return read.getEntries().getFirst();
    }

    private void link(final String entryId, final String aboutId) {
        entity(entryId).setAboutId(entity(aboutId).getId());
        entityManager.flush();
        entityManager.clear();
    }

    private static void assertRefusedAsCycle(final EntryResponse response) {
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("The entry would be about itself, through what it is about.", response.getReturnMessage());
    }

    private static void assertRefusedAsAboutAClosedOne(final EntryResponse response) {
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals("The entry is about a closed one.", response.getReturnMessage());
    }

    private static EntryRequest body(final String kind, final String about, final String name, final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setAbout(about);
        body.setName(name);
        body.setContent((text != null) ? Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)) : null);
        return body;
    }

    /** The entries and the content (the rows of {@code DataEntity}) which a request loads, by the statistics of Hibernate. */
    private long[] loadsOf(final Runnable request) {
        final org.hibernate.stat.Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(org.hibernate.SessionFactory.class).getStatistics();
        final boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            request.run();
            return new long[]{statistics.getEntityStatistics(EntryEntity.class.getName()).getLoadCount(),
                    statistics.getEntityStatistics(DataEntity.class.getName()).getLoadCount()};
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    private static String text(final Entry entry) {
        return new String(Base64.getDecoder().decode(entry.getContent()), StandardCharsets.UTF_8);
    }

    private static List<Long> positions(final EntryResponse response) {
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getEntries().stream().map(Entry::getPosition).toList();
    }

    private String ownerTag(final Entry entry) {
        return entityManager.createQuery("select e from EntryEntity e where e.metadata.externalId = :id", EntryEntity.class)
                .setParameter("id", entry.getEntryId()).getSingleResult().getOwnerTag();
    }

    private EntryEntity entity(final Entry entry) {
        return entity(entry.getEntryId());
    }

    private EntryEntity entity(final String entryId) {
        return entityManager.createQuery("select e from EntryEntity e where e.metadata.externalId = :id", EntryEntity.class)
                .setParameter("id", entryId).getSingleResult();
    }

    private DataEntity data(final Entry entry) {
        return entityManager.createQuery("select d from DataEntity d where d.metadata.externalId = :id", DataEntity.class)
                .setParameter("id", entry.getEntryId()).getSingleResult();
    }

    /** The statements of the checks, a closed set of constants: the values are parameters. */
    private enum Sql {
        COUNT_CIRCLE_FEATURES, COUNT_BOARDS,
        FEATURE_FOLDER, COUNT_ENTRIES,
        COUNT_METADATA_BY_ID, STORED_BYTES_OF_ENTRIES,
        STORED_BYTES_OF_CIRCLE, PARTS_OF_CIRCLE
    }

    private static String sql(final Sql statement) {
        return switch (statement) {
            case COUNT_CIRCLE_FEATURES -> "SELECT COUNT(*) FROM eds_circle_features";
            case COUNT_BOARDS -> "SELECT COUNT(*) FROM eds_metadata WHERE name = '.board'";
            case FEATURE_FOLDER -> "SELECT folder_id FROM eds_circle_features";
            case COUNT_ENTRIES -> "SELECT COUNT(*) FROM eds_entries";
            case COUNT_METADATA_BY_ID -> "SELECT COUNT(*) FROM eds_metadata WHERE id = ?";
            case STORED_BYTES_OF_ENTRIES -> "SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id"
                    + " JOIN eds_entries e ON e.metadata_id = d.metadata_id";
            case STORED_BYTES_OF_CIRCLE -> "SELECT s.stored_bytes FROM eds_circle_storage s JOIN eds_circles c ON c.id = s.circle_id WHERE c.external_id = ?";
            case PARTS_OF_CIRCLE -> "SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id"
                    + " JOIN eds_metadata m ON m.id = d.metadata_id JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id = ?";
        };
    }

    private long count(final Sql statement, final Object... parameters) {
        entityManager.flush();
        final jakarta.persistence.Query query = entityManager.createNativeQuery(sql(statement));
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        return ((Number) query.getSingleResult()).longValue();
    }

    /** The names starting with a dot which a root listing shows when asked for the hidden ones, and its count of them. */
    private List<String> hiddenOfTheRoot(final ShareBean share) {
        final FetchDataRequest listing = prepareRequest(FetchDataRequest.class, MEMBER_1);
        listing.setCircleId(CIRCLE_1_ID);
        listing.setIncludeHidden(true);
        final FetchDataResponse listed = share.fetchData(listing);
        assertTrue(listed.isOk(), listed.getReturnMessage());
        final List<String> names = listed.getMetadata().stream().map(Metadata::getDataName).filter(n -> n.startsWith(".")).toList();
        assertEquals(listed.getMetadata().size(), listed.getRecords());

        return names;
    }

    private MetadataEntity folder() {
        final List<MetadataEntity> found = entityManager.createQuery("select m from MetadataEntity m where m.name = '.board' and m.circle.externalId = :circle", MetadataEntity.class)
                .setParameter("circle", CIRCLE_1_ID).getResultList();
        return found.isEmpty() ? null : found.getFirst();
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }
}
