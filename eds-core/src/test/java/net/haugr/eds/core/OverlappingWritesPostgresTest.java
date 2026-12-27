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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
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
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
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
    /** What isn't through after this long, in seconds, is kept off; in a stone its transaction has 60. */
    private static final int PATIENCE = 20;
    private static final int WRITES = 4;
    private static final int UPLOADS = 6;
    private static final int SMALL = 1024;
    private static final int LARGE = 10 * 1024 * 1024;

    private static final AtomicInteger NUMBERS = new AtomicInteger();

    @BeforeAll
    static void openDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_overlapping_writes");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-overlapping-writes"));
    }

    /** What is done to the Member. */
    private enum Act { DELETION, ROLE, REMOVAL, LEVEL }

    /** What the Member does meanwhile. */
    private enum Load { NOTHING, CHANGES_OF_A_CIRCLE, SMALL_UPLOADS, LARGE_UPLOADS, SMALL_UPLOADS_AND_A_SLOW_ONE, SMALL_UPLOADS_AND_COPIES, LARGE_UPLOADS_AND_COPIES }

    private static Stream<Arguments> cases() {
        return Stream.of(Act.values()).flatMap(act -> Stream.of(Load.values()).map(load -> Arguments.of(act, load)));
    }

    @ParameterizedTest
    @MethodSource("cases")
    void testAMemberWhoWritesWithoutAPauseKeepsNothingOff(final Act act, final Load load) throws Exception {
        final List<String> outcomes = new ArrayList<>();
        int through = 0;
        for (int i = 0; i < TRIES; i++) {
            final String outcome = attempt(act, load);
            outcomes.add(outcome);
            through += outcome.startsWith("ok") ? 1 : 0;
        }
        final String all = act + " beside " + load + ": " + through + " of " + TRIES + " through; " + String.join(" | ", outcomes);

        assertEquals(TRIES, through, all);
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
            start(writers, load, token, circleId, files, source);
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

    private void start(final Writers writers, final Load load, final byte[] token, final String circleId, final List<String> files, final String source) {
        final boolean uploads = (load != Load.NOTHING) && (load != Load.CHANGES_OF_A_CIRCLE);
        final boolean large = (load == Load.LARGE_UPLOADS) || (load == Load.LARGE_UPLOADS_AND_COPIES);
        final byte[] content = generateData(large ? LARGE : SMALL);
        final int slow = (load == Load.SMALL_UPLOADS_AND_A_SLOW_ONE) ? 1 : 0;
        if (load == Load.CHANGES_OF_A_CIRCLE) {
            for (int i = 0; i < WRITES; i++) {
                writers.add(em -> send(em, change(token, circleId)), true);
            }
        }
        for (int i = 0; uploads && (i < UPLOADS); i++) {
            final String file = files.get(i);
            final boolean slowly = i < slow;
            writers.add(em -> prepareShareBean(em, settings).uploadContent(token.clone(), file,
                    slowly ? new SlowInput(writers) : new ByteArrayInputStream(content), slowly ? -1 : content.length, null), !slowly);
        }
        if ((load == Load.SMALL_UPLOADS_AND_COPIES) || (load == Load.LARGE_UPLOADS_AND_COPIES)) {
            for (int i = 0; i < WRITES; i++) {
                writers.add(em -> send(em, copy(token, circleId, source)), true);
            }
        }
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

    /** A body which arrives at about 160 KB a second until the test closes the requests. */
    private static final class SlowInput extends InputStream {

        private final Writers writers;

        private SlowInput(final Writers writers) {
            this.writers = writers;
        }

        @Override
        public int read() {
            return writers.closed ? -1 : 'x';
        }

        @Override
        public int read(final byte[] bytes, final int offset, final int length) {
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
