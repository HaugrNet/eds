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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import java.util.stream.Stream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * <p>A Member who writes without a pause, with as many requests at once as one
 * Member may have, doesn't keep off the end of their account, the change of
 * their role, or the end of their place in a Circle. The requests are the real
 * ones, and nothing holds them back. It runs only with a PostgreSQL test
 * database ({@link StoreTestDatabases}), as in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class OverlappingWritesPostgresTest extends AbstractCommittedRequestsTest {

    private static final int TRIES = 5;
    /** For what the Member's own writes held off before they had a queue. */
    private static final int MANY_TRIES = 20;
    /** Each of these takes up to six seconds. */
    private static final int SLOW_TRIES = 10;
    /** What isn't through after this long, in seconds, is kept off; in a stone its transaction has 60. */
    private static final int PATIENCE = 20;
    private static final int WRITES = 4;
    private static final int UPLOADS = 6;
    private static final int SMALL = 1024;
    private static final int LARGE = 10 * 1024 * 1024;

    private static final String FEATURE = "notes";
    private static final String DECLARATION = "{\"feature\": \"notes\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"size\": 100}}}";
    private static final WriteLimit WRITE_LIMIT = WriteLimit.of(null, WRITES, 16, System::currentTimeMillis, true);

    private static final AtomicInteger NUMBERS = new AtomicInteger();

    @BeforeAll
    static void openDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_overlapping_writes");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-overlapping-writes"));
    }

    /** What is done to the Member. */
    private enum Act { DELETION, ROLE, REMOVAL, LEVEL }

    /** What takes the queue of the Member alone. */
    private static final List<Act> ENDS = List.of(Act.DELETION, Act.ROLE);

    /** What the Member does meanwhile. */
    private enum Load { NOTHING, CHANGES_OF_A_CIRCLE, SMALL_UPLOADS, LARGE_UPLOADS, SMALL_UPLOADS_AND_A_SLOW_ONE, SMALL_UPLOADS_AND_COPIES, LARGE_UPLOADS_AND_COPIES,
        CHANGES_AND_UPLOADS, NEW_ENTRIES, DELETIONS_BEHIND_A_SLOW_UPLOAD }

    private static Stream<Arguments> cases() {
        return Stream.of(Act.values()).flatMap(act -> Stream.of(Load.values())
                // Who administers a Circle can keep its row busy; what another administrator does in it waits for that row, not for a queue.
                .filter(load -> (load != Load.DELETIONS_BEHIND_A_SLOW_UPLOAD) || ENDS.contains(act))
                .map(load -> Arguments.of(act, load)));
    }

    @ParameterizedTest
    @MethodSource("cases")
    void testAMemberWhoWritesWithoutAPauseKeepsNothingOff(final Act act, final Load load) throws Exception {
        final List<String> outcomes = new ArrayList<>();
        int through = 0;
        final boolean many = ENDS.contains(act)
                && List.of(Load.CHANGES_OF_A_CIRCLE, Load.CHANGES_AND_UPLOADS, Load.NEW_ENTRIES, Load.DELETIONS_BEHIND_A_SLOW_UPLOAD).contains(load);
        final int most = (load == Load.DELETIONS_BEHIND_A_SLOW_UPLOAD) ? SLOW_TRIES : MANY_TRIES;
        final int tries = many ? most : TRIES;
        for (int i = 0; i < tries; i++) {
            final String outcome = attempt(act, load);
            outcomes.add(outcome);
            through += outcome.startsWith("ok") ? 1 : 0;
        }
        final String all = act + " beside " + load + ": " + through + " of " + tries + " through; " + String.join(" | ", outcomes);

        assertEquals(tries, through, all);
    }

    /** The wait has an end: then it is answered busy, with nothing changed, and succeeds when it is sent again. */
    @ParameterizedTest
    @EnumSource(value = Act.class, names = {"DELETION", "ROLE"})
    void testWhoWaitsTooLongForTheMemberIsToldAndNothingIsChanged(final Act act) {
        final Scene scene = newScene("held for long " + NUMBERS.incrementAndGet());
        final String busy;
        System.setProperty(LockTimeout.PROPERTY, "50");
        try (EntityManager em = database().factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                assertTrue(new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, scene.member())));
                busy = answerOf(act, scene.memberId(), scene.circleId());
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }
        } finally {
            System.clearProperty(LockTimeout.PROPERTY);
        }

        assertEquals("busy", busy);
        assertEquals(MemberRole.STANDARD, inTransaction(em -> em.find(MemberEntity.class, scene.member()).getMemberRole()));
        assertEquals(TrustLevel.WRITE, inTransaction(em -> em.find(TrusteeEntity.class, scene.trustee()).getTrustLevel()));
        assertEquals("ok", answerOf(act, scene.memberId(), scene.circleId()));
    }

    /** Each new Circle has the Member as its only Trustee, so there is always another one which would be left behind. */
    @Test
    void testAMemberWhoMakesCirclesWithoutAPauseIsDeletedIfTheyMayBeLeft() throws Exception {
        for (int i = 0; i < TRIES; i++) {
            final String name = "maker of circles " + NUMBERS.incrementAndGet();
            final String memberId = newMember(name);
            final byte[] token = session(name);
            final EDSResponse refused;
            final EDSResponse deleted;
            try (Writers writers = new Writers()) {
                for (int j = 0; j < WRITES; j++) {
                    writers.add(em -> send(em, newCircleOf(token)), true);
                }
                writers.awaitTheFirst();
                refused = inTransaction(em -> send(em, deletion(memberId, null)));
                deleted = inTransaction(em -> send(em, deletion(memberId, true)));
                writers.closed = true;
                assertTrue(writers.failures.isEmpty(), () -> "The writes failed: " + writers.failures);
            }

            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertTrue(refused.getReturnMessage().contains(Constants.FIELD_LEAVE_CIRCLES), refused.getReturnMessage());
            assertTrue(deleted.isOk(), deleted.getReturnMessage());
            assertTrue(deleted.getReturnMessage().contains("Left without a Member"), deleted.getReturnMessage());
        }
    }

    private static ProcessMemberRequest deletion(final String memberId, final Boolean leaveCircles) {
        return member(Constants.ADMIN_ACCOUNT, Action.DELETE, request -> {
            request.setMemberId(memberId);
            request.setLeaveCircles(leaveCircles);
        });
    }

    private static ProcessCircleRequest newCircleOf(final byte[] token) {
        final ProcessCircleRequest request = prepareSessionRequest(ProcessCircleRequest.class, token.clone());
        request.setAction(Action.CREATE);
        request.setCircleName("one of many " + NUMBERS.incrementAndGet());

        return request;
    }

    private static Stream<Arguments> endsOfTheOwnAccount() {
        return Stream.of(Arguments.of(Action.DELETE, Action.DELETE), Arguments.of(Action.DELETE, Action.INVALIDATE), Arguments.of(Action.INVALIDATE, Action.INVALIDATE));
    }

    /** Each takes the queue alone; if it had passed it before, as other writes do, the two would wait for each other. */
    @ParameterizedTest
    @MethodSource("endsOfTheOwnAccount")
    void testTwoRequestsWhichEndTheOwnAccountDoNotWaitForEachOther(final Action first, final Action second) throws Exception {
        final Scene scene = newScene("two ends " + NUMBERS.incrementAndGet());
        final List<String> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(2); EntityManager em = database().factory().createEntityManager()) {
            final List<Future<String>> ends = new ArrayList<>();
            em.getTransaction().begin();
            try {
                assertTrue(new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, scene.member())));
                for (final Action action : List.of(first, second)) {
                    ends.add(executor.submit(answer(other -> send(other, member(scene.name(), action, request -> { })))));
                }
                BlockedSessions.awaitStrict(database(), 2, ends.toArray(new Future<?>[0]));
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }
            for (final Future<String> end : ends) {
                answers.add(end.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }

        assertTrue(answers.contains("ok"), answers.toString());
        // The second one finds the account gone, or with the passphrase nobody knows.
        assertEquals(1, answers.stream().filter(List.of("No such Account exist.", "Cannot authenticate the Account from the given Credentials.")::contains).count(), answers.toString());
    }

    /** What another transaction changed in the Circle and the Trustee row while this waited for the Circle stays, and is not written back as it was. */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"DELETE", "INVALIDATE", "REKEY"})
    void testAllTheCirclesOfAnAccountAreReadAnewUnderTheirLocks(final Action action) throws Exception {
        final Scene scene = newScene("read anew " + NUMBERS.incrementAndGet());
        final byte[] owner = session(MEMBER_1);

        final EDSResponse answer = beside(em -> {
            ok(send(em, trustee(MEMBER_1, Action.ALTER, scene.circleId(), scene.memberId(), TrustLevel.READ)));
            final ProcessCircleRequest avatar = change(owner, scene.circleId());
            avatar.setAvatar("changed-meanwhile");
            ok(send(em, avatar));
        }, true, () -> inTransaction(em -> send(em, member(scene.name(), action, request -> { }))));

        assertTrue(answer.isOk(), answer.getReturnMessage());
        final CircleEntity circle = inTransaction(em -> em.find(CircleEntity.class, scene.circle()));
        assertEquals("changed-meanwhile", circle.getAvatar());
        final TrusteeEntity trustee = inTransaction(em -> em.find(TrusteeEntity.class, scene.trustee()));
        if (action == Action.REKEY) {
            assertEquals(TrustLevel.READ, trustee.getTrustLevel());
        } else {
            assertNull(trustee);
            assertNotNull(circle.getRotateCircleKeyDue());
        }
    }

    /** The upload holds its content, which the deletion of the Circle waits for, and the deletion of the account waits for the Circle: the upload must not wait for the account. */
    @Test
    void testAnUploadADeletionOfItsCircleAndOneOfTheAccountAllEnd() throws Exception {
        final Scene scene = newScene("three ends");
        final byte[] token = session(scene.name());
        final String file = newObject(token, scene.circleId(), "the file", 0);
        final byte[] content = generateData(SMALL);
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final InputStream held = new SequenceInputStream(new HeldInput(reading, release), new ByteArrayInputStream(content));
        try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
            final Future<String> upload;
            final Future<String> circle;
            final Future<String> account;
            try {
                upload = executor.submit(answer(em -> prepareShareBean(em, settings).uploadContent(token, file, held, content.length, null)));
                awaitLatch(reading);
                circle = executor.submit(answer(em -> send(em, circle(Action.DELETE, scene.circleId(), null))));
                BlockedSessions.awaitStrict(database(), 1, circle);
                account = executor.submit(answer(em -> send(em, member(Constants.ADMIN_ACCOUNT, Action.DELETE, request -> request.setMemberId(scene.memberId())))));
                BlockedSessions.awaitStrict(database(), 2, circle, account);
            } finally {
                release.countDown();
            }

            assertEquals("ok", upload.get(WAIT_SECONDS, TimeUnit.SECONDS), "The upload");
            assertEquals("ok", circle.get(WAIT_SECONDS, TimeUnit.SECONDS), "The deletion of the Circle");
            assertEquals("ok", account.get(WAIT_SECONDS, TimeUnit.SECONDS), "The deletion of the account");
        }
    }

    private String attempt(final Act act, final Load load) throws Exception {
        final int number = NUMBERS.incrementAndGet();
        final String name = "busy member " + number;
        final String memberId = newMember(name);
        final String circleId = newCircle("Circle of a busy member " + number, memberId, TrustLevel.ADMIN);
        final byte[] token = session(name);
        final List<String> files = new ArrayList<>();
        for (int i = 0; i < UPLOADS; i++) {
            files.add(newObject(token, circleId, "file " + i, 0));
        }
        final String source = newObject(token, circleId, "source", SMALL);

        final String outcome;
        try (Writers writers = new Writers(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            start(writers, load, name, token, circleId, files, source);
            writers.awaitTheFirst();
            final int before = writers.done.get();
            final long begun = System.nanoTime();
            final Future<String> answer = executor.submit(() -> answerOf(act, memberId, circleId));
            String result;
            try {
                result = answer.get(PATIENCE, TimeUnit.SECONDS);
            } catch (TimeoutException _) {
                result = "kept off";
            }
            final long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begun);
            outcome = result + " after " + millis + " ms, " + (writers.done.get() - before) + " writes meanwhile";
            writers.closed = true;
            answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertTrue(writers.failures.isEmpty(), () -> "The writes failed: " + writers.failures);
        }

        return outcome;
    }

    private String answerOf(final Act act, final String memberId, final String circleId) {
        String answer;
        try {
            final EDSResponse response = inTransaction(em -> switch (act) {
                case DELETION -> send(em, member(Constants.ADMIN_ACCOUNT, Action.DELETE, request -> request.setMemberId(memberId)));
                case ROLE -> send(em, member(Constants.ADMIN_ACCOUNT, Action.ALTER, request -> {
                    request.setMemberId(memberId);
                    request.setMemberRole(MemberRole.ADMIN);
                }));
                case REMOVAL -> send(em, trustee(MEMBER_1, Action.REMOVE, circleId, memberId, null));
                case LEVEL -> send(em, trustee(MEMBER_1, Action.ALTER, circleId, memberId, TrustLevel.READ));
            });
            answer = response.isOk() ? "ok" : (response.getReturnCode() + " " + response.getReturnMessage());
        } catch (RuntimeException e) {
            if (!ConflictFailures.isConflict(e)) {
                throw e;
            }
            answer = "busy";
        }

        return answer;
    }

    private void start(final Writers writers, final Load load, final String name, final byte[] token, final String circleId, final List<String> files, final String source) {
        final boolean uploads = !List.of(Load.NOTHING, Load.CHANGES_OF_A_CIRCLE, Load.NEW_ENTRIES, Load.DELETIONS_BEHIND_A_SLOW_UPLOAD).contains(load);
        final boolean large = (load == Load.LARGE_UPLOADS) || (load == Load.LARGE_UPLOADS_AND_COPIES);
        final byte[] content = generateData(large ? LARGE : SMALL);
        final int slow = (load == Load.SMALL_UPLOADS_AND_A_SLOW_ONE) ? 1 : 0;
        if ((load == Load.CHANGES_OF_A_CIRCLE) || (load == Load.CHANGES_AND_UPLOADS)) {
            for (int i = 0; i < WRITES; i++) {
                writers.add(em -> send(em, change(token, circleId)), true);
            }
        }
        if (load == Load.NEW_ENTRIES) {
            offerTheFeature(circleId);
            for (int i = 0; i < WRITES; i++) {
                writers.add(em -> new FeatureBean(em, settings, null, WRITE_LIMIT).addEntry(token.clone(), circleId, FEATURE, note()), true);
            }
        }
        if (load == Load.DELETIONS_BEHIND_A_SLOW_UPLOAD) {
            final CountDownLatch reading = new CountDownLatch(1);
            writers.add(em -> prepareShareBean(em, settings).uploadContent(token.clone(), files.getFirst(), new SlowInput(writers, reading), -1, null), false);
            awaitLatch(reading);
            for (int i = 0; i < WRITES; i++) {
                writers.add(em -> send(em, removal(name, circleId)), true);
            }
        }
        for (int i = 0; uploads && (i < UPLOADS); i++) {
            final String file = files.get(i);
            final boolean slowly = i < slow;
            writers.add(em -> prepareShareBean(em, settings).uploadContent(token.clone(), file,
                    slowly ? new SlowInput(writers, new CountDownLatch(1)) : new ByteArrayInputStream(content), slowly ? -1 : content.length, null), !slowly);
        }
        if ((load == Load.SMALL_UPLOADS_AND_COPIES) || (load == Load.LARGE_UPLOADS_AND_COPIES)) {
            for (int i = 0; i < WRITES; i++) {
                writers.add(em -> send(em, copy(token, circleId, source)), true);
            }
        }
    }

    /** The feature is there for the whole class, and is switched on in the Circle. */
    private void offerTheFeature(final String circleId) {
        final byte[] admin = session(Constants.ADMIN_ACCOUNT);
        final byte[] owner = session(MEMBER_1);
        ok(inTransaction(em -> new FeatureBean(em, settings, null, WRITE_LIMIT).putFeature(admin, FEATURE, DECLARATION)));
        ok(inTransaction(em -> new FeatureBean(em, settings, null, WRITE_LIMIT).setCircleFeature(owner, circleId, FEATURE, FeatureState.ON)));
    }

    private static EntryRequest note() {
        final EntryRequest note = new EntryRequest();
        note.setKind("note");
        note.setContent(Base64.getEncoder().encodeToString(generateData(50)));

        return note;
    }

    private static ProcessCircleRequest removal(final String name, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, name);
        request.setAction(Action.DELETE);
        request.setCircleId(circleId);

        return request;
    }

    private String newObject(final byte[] token, final String circleId, final String name, final int bytes) {
        final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, token.clone());
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setDataName(name);
        request.setTypeName(Constants.DATA_TYPENAME);
        if (bytes > 0) {
            request.setData(generateData(bytes));
        }

        return ok(send(request)).getDataId();
    }

    private static ProcessCircleRequest change(final byte[] token, final String circleId) {
        final ProcessCircleRequest request = prepareSessionRequest(ProcessCircleRequest.class, token.clone());
        request.setAction(Action.UPDATE);
        request.setCircleId(circleId);
        request.setAvatar("avatar" + NUMBERS.incrementAndGet());

        return request;
    }

    private static ProcessDataRequest copy(final byte[] token, final String circleId, final String source) {
        final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, token.clone());
        request.setAction(Action.COPY);
        request.setDataId(source);
        request.setTargetCircleId(circleId);
        request.setDataName("copy " + NUMBERS.incrementAndGet());

        return request;
    }

    /** Requests of one Member, each thread sending the next as soon as it has the answer, until the test closes them. */
    private static final class Writers implements AutoCloseable {

        private final ExecutorService threads = Executors.newCachedThreadPool();
        private final List<Future<?>> all = new ArrayList<>();
        private final List<CountDownLatch> firsts = new ArrayList<>();
        private final AtomicInteger done = new AtomicInteger();
        private final Map<String, Integer> failures = new ConcurrentHashMap<>();
        private volatile boolean closed = false;

        private void add(final Function<EntityManager, EDSResponse> request, final boolean ends) {
            final CountDownLatch first = new CountDownLatch(ends ? 1 : 0);
            firsts.add(first);
            all.add(threads.submit(() -> {
                boolean permitted = true;
                while (permitted && !closed) {
                    permitted = one(request);
                    first.countDown();
                }
            }));
        }

        /** One request; false once the Member is refused, as they may no longer write. */
        private boolean one(final Function<EntityManager, EDSResponse> request) {
            boolean permitted = true;
            try {
                final EDSResponse response = inTransaction(request);
                if (response.isOk()) {
                    done.incrementAndGet();
                } else if (response.getReturnCode() != ReturnCode.SERVICE_BUSY.getCode()) {
                    permitted = false;
                }
            } catch (RuntimeException e) {
                if (!ConflictFailures.isConflict(e) && !closed) {
                    failures.merge(e.toString(), 1, Integer::sum);
                }
            }

            return permitted;
        }

        private void awaitTheFirst() {
            firsts.forEach(AbstractCommittedRequestsTest::awaitLatch);
        }

        @Override
        public void close() throws InterruptedException, ExecutionException, TimeoutException {
            closed = true;
            threads.shutdown();
            for (final Future<?> each : all) {
                each.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        }
    }

    /** The begin of a body, which holds it back until the test releases it, and is empty. */
    private static final class HeldInput extends InputStream {

        private final CountDownLatch reading;
        private final CountDownLatch release;

        private HeldInput(final CountDownLatch reading, final CountDownLatch release) {
            this.reading = reading;
            this.release = release;
        }

        @Override
        public int read() {
            reading.countDown();
            awaitLatch(release);

            return -1;
        }
    }

    /** A body which arrives at about 160 KB a second until the test closes the requests. */
    private static final class SlowInput extends InputStream {

        private final Writers writers;
        private final CountDownLatch reading;

        private SlowInput(final Writers writers, final CountDownLatch reading) {
            this.writers = writers;
            this.reading = reading;
        }

        @Override
        public int read() {
            return writers.closed ? -1 : 'x';
        }

        @Override
        public int read(final byte[] bytes, final int offset, final int length) {
            reading.countDown();
            int count = -1;
            if (!writers.closed) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
                count = Math.min(length, 8192);
                Arrays.fill(bytes, offset, offset + count, (byte) 'x');
            }

            return count;
        }
    }
}
