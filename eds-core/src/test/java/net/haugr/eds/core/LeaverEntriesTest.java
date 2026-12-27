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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.NotificationOptions;
import jakarta.enterprise.util.TypeLiteral;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.features.FeatureEvent;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>What goes when a Member leaves a Circle: the entries of the kinds which declare
 * {@code leave: remove} (a position, a track) are removed by the rotation of the Circle Secret which every
 * way of leaving sets due, whoever the leaver was and whoever made them leave; the other entries stay.
 * The rotation is run as the stone runs it (a Trustee's listing offers the secrets, the job runs), or the
 * step is called, with the rotation of the Circle begun, where the test needs the batches apart.</p>
 *
 * <p>The room: member1 administers it (bob), member3 writes (carol, who leaves), member2 reads (dave).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LeaverEntriesTest extends DatabaseSetup {

    private static final String PINS = "pins";
    private static final String PLAIN = "plain";
    private static final String PINS_DECLARATION = """
            {"feature": "pins", "version": 1, "kinds": {
              "position": {"add": "READ", "change": ["author"], "remove": ["author", "administrators"], "keep": "member", "leave": "remove", "size": 1000},
              "track": {"add": "READ", "remove": ["author", "administrators"], "keep": "age:86400", "leave": "remove", "size": 1000},
              "message": {"add": "WRITE", "remove": ["author", "administrators"], "size": 1000},
              "reaction": {"add": "WRITE", "remove": ["author"], "about": "message", "keep": "member-about", "size": 100}
            }}""";
    /** The same kind name as in the feature above, without the rule. */
    private static final String PLAIN_DECLARATION = """
            {"feature": "plain", "version": 1, "kinds": {
              "position": {"add": "READ", "remove": ["author"], "keep": "member", "size": 1000}
            }}""";
    private static final String POSITION = "position";
    private static final String TRACK = "track";
    private static final String MESSAGE = "message";
    private static final String REACTION = "reaction";

    private final Settings mine = newSettings();
    private final Told told = new Told();

    /** What a room has after the setup: the room, and the feature bean which wrote into it. */
    private record Scene(String room, FeatureBean features) {
    }

    /** What is told to the sockets of the stone, kept. */
    private static final class Told implements Event<FeatureEvent> {
        private final List<FeatureEvent> events = new ArrayList<>();

        @Override
        public void fire(final FeatureEvent event) {
            events.add(event);
        }

        @Override
        public <U extends FeatureEvent> CompletionStage<U> fireAsync(final U event) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <U extends FeatureEvent> CompletionStage<U> fireAsync(final U event, final NotificationOptions options) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Event<FeatureEvent> select(final Annotation... qualifiers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <U extends FeatureEvent> Event<U> select(final Class<U> subtype, final Annotation... qualifiers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <U extends FeatureEvent> Event<U> select(final TypeLiteral<U> subtype, final Annotation... qualifiers) {
            throw new UnsupportedOperationException();
        }
    }

    @BeforeEach
    void noRunner() {
        CircleRotations.install(null);
    }

    // =========================================================================
    // The four ways of leaving, each with the real trigger: the next listing of
    // a Trustee offers the secrets, and the job removes the leaver's entries.
    // =========================================================================

    @Test
    void testAnAdministratorRemovesAMemberAndTheirPositionAndTracksGoInTheNextRotation() {
        final Scene scene = scene("administrator removes");
        final long before = storedBytes(scene.room());
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());

        // Until a Trustee reads and the job runs, the leaver's pin shows: the window which is tolerated.
        assertEquals(ids(MEMBER_1_ID, MEMBER_2_ID, MEMBER_3_ID), authors(scene, POSITION));
        assertTrue(offered(scene.room()));
        rotate(scene.room());

        assertOnlyTheLeaversPinsAreGone(scene, before);
        assertEquals(1, told.events.size());
        assertEquals(PINS, told.events.getFirst().feature());
        assertEquals(scene.room(), told.events.getFirst().circleId());
        assertEquals(FeatureEvent.Change.FEATURE, told.events.getFirst().change());
        assertNull(told.events.getFirst().entry());

        // Run again, it finds nothing and tells nothing.
        askable(scene.room());
        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, scene.room())).isOk());
        rotate(scene.room());
        assertOnlyTheLeaversPinsAreGone(scene, before);
        assertEquals(1, told.events.size());
    }

    @Test
    void testAMemberWhoLeavesLosesThePositionAndTracks() {
        final Scene scene = scene("member leaves");
        final long before = storedBytes(scene.room());
        assertTrue(bean().processTrustee(remove(MEMBER_3, scene.room(), MEMBER_3_ID)).isOk());

        assertEquals(3, authors(scene, POSITION).size());
        assertTrue(offered(scene.room()));
        rotate(scene.room());

        assertOnlyTheLeaversPinsAreGone(scene, before);
    }

    @Test
    void testTheStoneAdministratorDeletesTheAccountOfAMember() {
        final Scene scene = scene("account deleted");
        final long before = storedBytes(scene.room());
        // The Stone Administrator is no Trustee and unwraps no Circle Secret: the job of the next Trustee's request does it.
        final ProcessMemberRequest delete = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        delete.setAction(Action.DELETE);
        delete.setMemberId(MEMBER_3_ID);
        final ProcessMemberResponse deleted = bean().processMember(delete);
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        entityManager.flush();
        entityManager.clear();

        assertEquals(3, authors(scene, POSITION).size());
        assertTrue(offered(scene.room()));
        rotate(scene.room());

        assertOnlyTheLeaversPinsAreGone(scene, before);
    }

    @Test
    void testAnInvalidatedAccountLeavesItsRoomsAndItsPinsGo() {
        final Scene scene = scene("account invalidated");
        final long before = storedBytes(scene.room());
        final ProcessMemberRequest invalidate = prepareRequest(ProcessMemberRequest.class, MEMBER_3);
        invalidate.setAction(Action.INVALIDATE);
        final ProcessMemberResponse invalidated = bean().processMember(invalidate);
        assertTrue(invalidated.isOk(), invalidated.getReturnMessage());
        entityManager.flush();
        entityManager.clear();

        assertEquals(3, authors(scene, POSITION).size());
        assertTrue(offered(scene.room()));
        rotate(scene.room());

        assertOnlyTheLeaversPinsAreGone(scene, before);
    }

    // =========================================================================
    // The step itself
    // =========================================================================

    @Test
    void testAFeatureWhichDoesNotDeclareTheRuleKeepsItsEntriesOfTheSameKindName() {
        final Scene scene = scene("same kind name");
        assertTrue(scene.features().putFeature(session(Constants.ADMIN_ACCOUNT), PLAIN, PLAIN_DECLARATION).isOk());
        assertTrue(scene.features().setCircleFeature(session(MEMBER_1), scene.room(), PLAIN, FeatureState.ON).isOk());
        add(scene.features(), MEMBER_3, scene.room(), PLAIN, POSITION, null, "carol, plain");
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());

        sweep(begin(scene.room()), 0, 100);

        assertEquals(ids(MEMBER_1_ID, MEMBER_2_ID), authors(scene, POSITION));
        assertEquals(ids(MEMBER_3_ID), authors(scene.features(), scene.room(), PLAIN, POSITION));
    }

    @Test
    void testAMemberWhoIsOnlyLoweredKeepsTheirEntries() {
        final Scene scene = scene("only lowered");
        final ProcessTrusteeRequest lower = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        lower.setAction(Action.ALTER);
        lower.setCircleId(scene.room());
        lower.setMemberId(MEMBER_3_ID);
        lower.setTrustLevel(TrustLevel.READ);
        assertTrue(bean().processTrustee(lower).isOk());

        final RotationManager.Swept swept = sweep(begin(scene.room()), 0, 100);

        assertEquals(-1, swept.last());
        assertEquals(ids(MEMBER_1_ID, MEMBER_2_ID, MEMBER_3_ID), authors(scene, POSITION));
        assertEquals(ids(MEMBER_2_ID, MEMBER_3_ID, MEMBER_3_ID, MEMBER_3_ID), authors(scene, TRACK));
    }

    @Test
    void testEntriesWrittenWithTheRetiringSecretAndWithTheCurrentOneAreBothSwept() {
        final Scene scene = scene("both secrets");
        // The rotation has begun: carol's entries so far are sealed with the retiring secret, the next with the current.
        final RotationManager.Rotation rotation = begin(scene.room());
        add(scene.features(), MEMBER_3, scene.room(), PINS, TRACK, null, "carol, after the begin");
        add(scene.features(), MEMBER_2, scene.room(), PINS, TRACK, null, "dave, after the begin");
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());

        final RotationManager.Swept swept = sweep(rotation, 0, 100);

        // Her position and four tracks.
        assertEquals(5, swept.removed());
        assertEquals(List.of(PINS), List.copyOf(swept.features()));
        assertEquals(ids(MEMBER_1_ID, MEMBER_2_ID), authors(scene, POSITION));
        assertEquals(ids(MEMBER_2_ID, MEMBER_2_ID), authors(scene, TRACK));
        assertEquals(ids(MEMBER_3_ID), authors(scene, MESSAGE));
    }

    @Test
    void testAnAuthorWhichOpensWithNeitherSecretStaysAndIsCounted() {
        final Scene scene = scene("garbled author");
        final Entry garbled = add(scene.features(), MEMBER_3, scene.room(), PINS, TRACK, null, "garbled");
        final EntryEntity entity = entityManager.createQuery("select e from EntryEntity e where e.metadata.externalId = :id", EntryEntity.class)
                .setParameter("id", garbled.getEntryId()).getSingleResult();
        entity.setAuthor(new byte[48]);
        entityManager.flush();
        entityManager.clear();
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        final long failures = RowSealAlarm.failures();

        final RotationManager.Swept swept = sweep(begin(scene.room()), 0, 100);

        // Its tag matches no Trustee, which would look as if its author had left; the author says nothing, so it stays.
        assertEquals(4, swept.removed());
        assertEquals(2, stored(scene.room(), PINS, TRACK), "Dave's track, and the garbled one.");
        assertTrue(RowSealAlarm.failures() > failures, "The entry which can't be read is counted as a failed row.");
    }

    @Test
    void testAnEntryWhoseTagNamesNoTrusteeButWhoseAuthorIsOneStays() {
        final Scene scene = scene("stale tag");
        final Entry dave = add(scene.features(), MEMBER_2, scene.room(), PINS, TRACK, null, "dave, another point");
        final EntryEntity entity = entityManager.createQuery("select e from EntryEntity e where e.metadata.externalId = :id", EntryEntity.class)
                .setParameter("id", dave.getEntryId()).getSingleResult();
        entity.setOwnerTag("0".repeat(entity.getOwnerTag().length()));
        entityManager.flush();
        entityManager.clear();
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());

        final RotationManager.Swept swept = sweep(begin(scene.room()), 0, 100);

        // The tag alone would say that dave left; the author, opened, says he is a Trustee, and that decides.
        assertEquals(4, swept.removed(), "Carol's position and three tracks.");
        assertEquals(2, stored(scene.room(), PINS, TRACK), "Dave's two tracks.");
    }

    @Test
    void testTheTrusteesAreReadAnewForEveryBatch() {
        final Scene scene = scene("trustees per batch");
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        final RotationManager.Rotation rotation = begin(scene.room());

        // Carol's position and three tracks are four candidates: two a batch.
        final RotationManager.Swept first = sweep(rotation, 0, 2);
        assertEquals(2, first.removed());
        addTrustee(scene.room(), MEMBER_3_ID, TrustLevel.WRITE);
        final RotationManager.Swept second = sweep(rotation, first.last(), 2);

        // She is a Trustee again before the second batch, so what is left of hers is left.
        assertEquals(-1, second.last());
        assertEquals(2, count(scene, PINS, MEMBER_3_ID, POSITION, TRACK));
    }

    @ParameterizedTest
    @EnumSource(value = FeatureState.class, names = {"READONLY", "OFF"})
    void testAFeatureWhichIsReadOnlyOrOffIsSweptToo(final FeatureState state) {
        final Scene scene = scene("state " + state);
        assertTrue(scene.features().setCircleFeature(session(MEMBER_1), scene.room(), PINS, state).isOk());
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());

        final RotationManager.Swept swept = sweep(begin(scene.room()), 0, 100);

        assertEquals(4, swept.removed());
        // In an OFF feature nothing is listed, so the rows are counted.
        assertEquals(2, stored(scene.room(), PINS, POSITION));
        assertEquals(1, stored(scene.room(), PINS, TRACK));
        assertEquals(1, stored(scene.room(), PINS, MESSAGE));
    }

    @Test
    void testADeclarationWhichDoesNotParseAndAKindWhichIsNoLongerDeclaredDontStopTheStep() {
        final Scene scene = scene("bad declaration");
        assertTrue(scene.features().putFeature(session(Constants.ADMIN_ACCOUNT), PLAIN, PLAIN_DECLARATION.replace("\"keep\": \"member\"", "\"keep\": \"member\", \"leave\": \"remove\"")).isOk());
        assertTrue(scene.features().setCircleFeature(session(MEMBER_1), scene.room(), PLAIN, FeatureState.ON).isOk());
        add(scene.features(), MEMBER_3, scene.room(), PLAIN, POSITION, null, "carol, plain");
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        // The stored declaration of one feature is damaged, and the kind of another is gone from its declaration.
        final FeatureEntity plain = entityManager.createQuery("select f from FeatureEntity f where f.name = :name", FeatureEntity.class).setParameter("name", PLAIN).getSingleResult();
        plain.setDeclaration("{ not a declaration");
        save(plain);
        final RotationManager.Rotation rotation = begin(scene.room());
        final FeatureEntity pins = entityManager.createQuery("select f from FeatureEntity f where f.name = :name", FeatureEntity.class).setParameter("name", PINS).getSingleResult();
        pins.setDeclaration(PINS_DECLARATION.replace("\"keep\": \"member\", \"leave\": \"remove\"", "\"keep\": \"member\""));
        save(pins);

        try (LogCapture log = LogCapture.of(RotationManager.class)) {
            final RotationManager.Swept swept = sweep(rotation, 0, 100);

            assertEquals(3, swept.removed(), "Only the tracks, as the position is no longer declared to go.");
            assertTrue(log.warnings().stream().anyMatch(warning -> warning.contains("doesn't parse")), log.warnings().toString());
        }
        assertEquals(3, stored(scene.room(), PINS, POSITION), "The position of every one of the three is still there.");
        assertEquals(1, stored(scene.room(), PLAIN, POSITION));
    }

    @Test
    void testTwoFeaturesWhichLoseEntriesAreToldOneEventEach() {
        final Scene scene = scene("two features");
        assertTrue(scene.features().putFeature(session(Constants.ADMIN_ACCOUNT), PLAIN, PLAIN_DECLARATION.replace("\"keep\": \"member\"", "\"keep\": \"member\", \"leave\": \"remove\"")).isOk());
        assertTrue(scene.features().setCircleFeature(session(MEMBER_1), scene.room(), PLAIN, FeatureState.ON).isOk());
        add(scene.features(), MEMBER_3, scene.room(), PLAIN, POSITION, null, "carol, plain");
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        // The listing of a Trustee offers the secrets, as in the tests above.
        assertEquals(3, authors(scene, POSITION).size());
        assertTrue(offered(scene.room()));
        rotate(scene.room());

        assertEquals(List.of(PINS, PLAIN), told.events.stream().map(FeatureEvent::feature).sorted().toList());
        assertTrue(told.events.stream().allMatch(event -> scene.room().equals(event.circleId()) && (event.change() == FeatureEvent.Change.FEATURE) && (event.entry() == null)));
        assertEquals(0, stored(scene.room(), PLAIN, POSITION));
    }

    @Test
    void testADeclarationWhichDoesNotParseIsLoggedOnceForASweepAndNotForEveryBatch() {
        final Scene scene = scene("log once");
        assertTrue(scene.features().putFeature(session(Constants.ADMIN_ACCOUNT), PLAIN, PLAIN_DECLARATION.replace("\"keep\": \"member\"", "\"keep\": \"member\", \"leave\": \"remove\"")).isOk());
        assertTrue(scene.features().setCircleFeature(session(MEMBER_1), scene.room(), PLAIN, FeatureState.ON).isOk());
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        final FeatureEntity plain = entityManager.createQuery("select f from FeatureEntity f where f.name = :name", FeatureEntity.class).setParameter("name", PLAIN).getSingleResult();
        plain.setDeclaration("{ not a declaration");
        save(plain);
        final RotationManager.Rotation rotation = begin(scene.room());

        try (LogCapture log = LogCapture.of(RotationManager.class)) {
            long last = 0;
            int batches = 0;
            while (last >= 0) {
                last = sweep(rotation, last, 1).last();
                batches++;
            }

            assertTrue(batches > 2, "The sweep takes several batches.");
            assertEquals(1, log.warnings().stream().filter(warning -> warning.contains("doesn't parse")).count(), log.warnings().toString());
        }
    }

    @Test
    void testACircleWithoutTrusteesAndACircleWhichIsGoneAreLeftAlone() {
        final Scene scene = scene("no trustees");
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        final RotationManager.Rotation rotation = begin(scene.room());

        // Nothing says who left without a Trustee, so nothing is removed.
        entityManager.createQuery("delete from TrusteeEntity t where t.circle = :circle").setParameter("circle", circle(scene.room())).executeUpdate();
        assertEquals(-1, sweep(rotation, 0, 100).last());
        assertEquals(3, stored(scene.room(), PINS, POSITION));

        final RotationManager.Rotation gone = new RotationManager.Rotation(Long.MAX_VALUE, "gone", 1, null, 1, null);
        final RotationManager.Swept swept = new RotationManager(mine, entityManager, null).removeLeft(gone, 0, 100);
        assertEquals(-1, swept.last());
        assertEquals(0, swept.removed());
        assertTrue(swept.features().isEmpty());
    }

    // =========================================================================
    // The job: a sweep which fails is tried again, and holds the end of the
    // rotation back, so the next due date is not set before it went through.
    // =========================================================================

    @Test
    void testASweepWhichFailsOnceIsRepeatedInTheSameJob() {
        final Scene scene = scene("fails once");
        final long before = storedBytes(scene.room());
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        assertEquals(3, authors(scene, POSITION).size());
        final CircleRotations.Handoff handoff = pending(scene.room());

        try (LogCapture log = LogCapture.of(RotationBean.class)) {
            new RotationBean(failingToDelete(new AtomicInteger(1)), null, null, mine, null, told).rotate(handoff);

            assertTrue(log.warnings().stream().anyMatch(warning -> warning.contains("could not be removed yet")), log.warnings().toString());
            assertEquals(List.of(), log.errors());
        }
        entityManager.flush();
        entityManager.clear();

        assertOnlyTheLeaversPinsAreGone(scene, before);
        assertEquals(1, keyIds(scene.room()).size(), "The rotation ended in the same job.");
        assertFalse(CircleRotations.isWaiting(circle(scene.room()).getId()));
    }

    @Test
    void testASweepWhichFailsInEveryRoundEndsAsMoreAndIsTriedAgainLater() {
        final Scene scene = scene("fails every round");
        final long before = storedBytes(scene.room());
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        assertEquals(3, authors(scene, POSITION).size());
        final CircleRotations.Handoff handoff = pending(scene.room());
        final long circleId = circle(scene.room()).getId();

        try {
            new RotationBean(failingToDelete(new AtomicInteger(Integer.MAX_VALUE)), null, null, mine, null, told).rotate(handoff);
            entityManager.flush();
            entityManager.clear();

            // Not ended: the retiring secret stays, and the next try waits as it does for an object which failed.
            assertEquals(2, keyIds(scene.room()).size());
            assertTrue(CircleRotations.isWaiting(circleId));
            assertEquals(3, authors(scene, POSITION).size());
            assertTrue(told.events.isEmpty());

            // The next try, later, goes through.
            CircleRotations.stopWaitingHere(circleId);
            assertEquals(3, authors(scene, POSITION).size());
            rotate(scene.room());

            assertOnlyTheLeaversPinsAreGone(scene, before);
            assertEquals(1, keyIds(scene.room()).size());
        } finally {
            CircleRotations.forget(circleId);
        }
    }

    /** What the sweep removed is committed, so the sockets are told of it, also when the rest of the job fails. */
    @Test
    void testAJobWhichFailsAfterTheSweepTellsWhatTheSweepRemoved() {
        final Scene scene = scene("fails after the sweep");
        assertTrue(bean().processTrustee(remove(MEMBER_1, scene.room(), MEMBER_3_ID)).isOk());
        assertEquals(3, authors(scene, POSITION).size());
        final CircleRotations.Handoff handoff = pending(scene.room());

        try {
            new RotationBean(failingOn("createQuery", "select d.id from DataEntity d where d.key", new AtomicInteger(Integer.MAX_VALUE)), null, null, mine, null, told).rotate(handoff);
            entityManager.flush();
            entityManager.clear();

            assertEquals(2, keyIds(scene.room()).size(), "The job failed.");
            assertEquals(ids(MEMBER_1_ID, MEMBER_2_ID), authors(scene, POSITION));
            assertEquals(List.of(new FeatureEvent(FeatureEvent.Change.FEATURE, scene.room(), PINS, null)), told.events);
        } finally {
            CircleRotations.forget(handoff.circleId());
        }
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private void assertOnlyTheLeaversPinsAreGone(final Scene scene, final long bytesBefore) {
        assertEquals(ids(MEMBER_1_ID, MEMBER_2_ID), authors(scene, POSITION));
        assertEquals(ids(MEMBER_2_ID), authors(scene, TRACK));
        // Her message stays, with the reaction to it.
        assertEquals(ids(MEMBER_3_ID), authors(scene, MESSAGE));
        assertEquals(ids(MEMBER_1_ID), authors(scene, REACTION));
        assertEquals(sumOfParts(scene.room()), storedBytes(scene.room()), "The stored bytes are the bytes of the parts which are left.");
        assertTrue(storedBytes(scene.room()) < bytesBefore);
    }

    /** A room, and what the three wrote in it: position, three tracks and a message with a reaction of bob's. */
    private Scene scene(final String name) {
        final String room = room(name);
        final FeatureBean features = new FeatureBean(entityManager, mine);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), PINS, PINS_DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), room, PINS, FeatureState.ON).isOk());

        add(features, MEMBER_3, room, PINS, POSITION, null, "carol here");
        for (int i = 0; i < 3; i++) {
            add(features, MEMBER_3, room, PINS, TRACK, null, "carol, point " + i);
        }
        final Entry message = add(features, MEMBER_3, room, PINS, MESSAGE, null, "carol's message");
        add(features, MEMBER_1, room, PINS, REACTION, message.getEntryId(), "+1");
        add(features, MEMBER_1, room, PINS, POSITION, null, "bob here");
        add(features, MEMBER_2, room, PINS, POSITION, null, "dave here");
        add(features, MEMBER_2, room, PINS, TRACK, null, "dave, point");
        // The sessions of the writers, which name their Members, are let go of: a Member who is deleted later is not referenced by one.
        entityManager.flush();
        entityManager.clear();

        return new Scene(room, features);
    }

    private List<String> authors(final Scene scene, final String kind) {
        return authors(scene.features(), scene.room(), PINS, kind);
    }

    private List<String> authors(final FeatureBean features, final String room, final String feature, final String kind) {
        return features.entries(session(MEMBER_1), room, feature, EntryQuery.all().kind(kind)).getEntries().stream()
                .map(Entry::getMemberId).sorted().toList();
    }

    /** How many entries of the kinds the Member has in the feature. */
    private long count(final Scene scene, final String feature, final String memberId, final String... kinds) {
        long found = 0;
        for (final String kind : kinds) {
            found += authors(scene.features(), scene.room(), feature, kind).stream().filter(memberId::equals).count();
        }
        return found;
    }

    /** How many entries of the kind the feature has in the room, of any author. */
    private long stored(final String room, final String feature, final String kind) {
        return entityManager.createQuery("select count(e.id) from EntryEntity e where e.circleFeature.circle.externalId = :room and e.circleFeature.feature.name = :feature and e.kind = :kind", Long.class)
                .setParameter("room", room).setParameter("feature", feature).setParameter("kind", kind).getSingleResult();
    }

    /** The IDs in the order the listings give them. */
    private static List<String> ids(final String... ids) {
        return Arrays.stream(ids).sorted().toList();
    }

    private Entry add(final FeatureBean features, final String account, final String room, final String feature, final String kind, final String about, final String text) {
        final EntryResponse response = features.addEntry(session(account), room, feature, entry(kind, about, text));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getEntries().getFirst();
    }

    private ManagementBean bean() {
        return prepareManagementBean(mine);
    }

    /** A room: member1 administers it, member3 writes (carol) and member2 reads (dave). */
    private String room(final String name) {
        final String circleId = createCircle(MEMBER_1, name);
        addTrustee(circleId, MEMBER_3_ID, TrustLevel.WRITE);
        addTrustee(circleId, MEMBER_2_ID, TrustLevel.READ);
        // An offer of another test's Circle of the same internal ID, in the JVM, is none of this room's.
        CircleRotations.forget(circle(circleId).getId());
        return circleId;
    }

    private String createCircle(final String account, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = bean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getCircleId();
    }

    private void addTrustee(final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        final ProcessTrusteeResponse response = bean().processTrustee(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private static ProcessTrusteeRequest remove(final String account, final String circleId, final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.REMOVE);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        return request;
    }

    private static ProcessCircleRequest rotateRequest(final String account, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.ROTATE);
        request.setCircleId(circleId);
        return request;
    }

    private static EntryRequest entry(final String kind, final String about, final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setAbout(about);
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        return body;
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = bean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private CircleEntity circle(final String externalId) {
        return dao.find(CircleEntity.class, externalId);
    }

    private boolean offered(final String room) {
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(room).getId());
        return (handoff != null) && room.equals(handoff.externalId());
    }

    private CircleRotations.Handoff pending(final String room) {
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(room).getId());
        assertNotNull(handoff, "A Trustee's request should have handed the secrets over.");
        return handoff;
    }

    /** Runs the job the last listing of a Trustee offered, as the stone's runner does. */
    private void rotate(final String room) {
        new RotationBean(entityManager, null, null, mine, null, told).rotate(pending(room));
        entityManager.flush();
        entityManager.clear();
    }

    /** Puts the Circle as a request to rotate it is acted on: not due (a removal made it due), and a secret old enough. */
    private void askable(final String room) {
        entityManager.flush();
        askable(entityManager, room);
        entityManager.clear();
    }

    /** Starts a rotation of the Circle, without re-encrypting anything yet. */
    private RotationManager.Rotation begin(final String room) {
        askable(room);
        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        final CircleRotations.Handoff handoff = pending(room);
        final RotationManager.Rotation rotation = new RotationManager(mine, entityManager, null).begin(handoff);
        assertNotNull(rotation);
        CircleRotations.finished(handoff);
        entityManager.flush();
        return rotation;
    }

    private RotationManager.Swept sweep(final RotationManager.Rotation rotation, final long after, final int limit) {
        final RotationManager.Swept swept = new RotationManager(mine, entityManager, null).removeLeft(rotation, after, limit);
        entityManager.flush();
        entityManager.clear();
        return swept;
    }

    private List<Long> keyIds(final String room) {
        return entityManager.createQuery("select k.id from KeyEntity k where k.circle.externalId = :circle and k.status in :status order by k.id", Long.class)
                .setParameter("circle", room).setParameter("status", List.of(Status.ACTIVE, Status.RETIRING)).getResultList();
    }

    private long storedBytes(final String room) {
        return ((Number) entityManager.createNativeQuery("SELECT s.stored_bytes FROM eds_circle_storage s JOIN eds_circles c ON c.id = s.circle_id WHERE c.external_id = ?")
                .setParameter(1, room).getSingleResult()).longValue();
    }

    private long sumOfParts(final String room) {
        return ((Number) entityManager.createNativeQuery("SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id "
                + "JOIN eds_metadata m ON m.id = d.metadata_id JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id = ?")
                .setParameter(1, room).getSingleResult()).longValue();
    }

    /** An Entity Manager whose statement which deletes the content rows of entries fails, the given number of times. */
    private EntityManager failingToDelete(final AtomicInteger failures) {
        return failingOn("createNativeQuery", "DELETE FROM eds_data WHERE", failures);
    }

    /** An Entity Manager whose statement which is made by the method and starts so fails, the given number of times. */
    private EntityManager failingOn(final String creator, final String start, final AtomicInteger failures) {
        return (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(), new Class<?>[] { EntityManager.class }, (proxy, method, arguments) -> {
            if (creator.equals(method.getName()) && (arguments[0] instanceof String sql) && sql.startsWith(start) && (failures.getAndDecrement() > 0)) {
                throw new PersistenceException("The statement fails, for the test.");
            }
            try {
                return method.invoke(entityManager, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }
}
