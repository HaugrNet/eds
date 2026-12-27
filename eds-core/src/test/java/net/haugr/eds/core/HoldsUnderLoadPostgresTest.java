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
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager.StaleRow;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Table;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * <p>Requests of every kind which change what a holder of a Member or Trustee
 * row relies on, the rotations of the Circles and the job which replaces the
 * MasterKey, all at once for {@link #SECONDS} seconds, and longer on a busy
 * computer until {@link #ENOUGH} holds were compared, while others hold such
 * rows and compare. It is a net for what nobody thought of; that each guard
 * works is shown one by one in {@link HeldRowsPostgresTest}. It runs only with a
 * PostgreSQL test database ({@link StoreTestDatabases}), as in -Pit.</p>
 *
 * <p>Left out, as they fail for reasons of their own under such a load: the
 * deletion of a Circle or an account, a copy into the root of a Circle, and
 * thumbnails.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class HoldsUnderLoadPostgresTest extends AbstractCommittedRequestsTest {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int SECONDS = 15;
    private static final int SECONDS_AT_MOST = 90;
    private static final int REQUESTS = 6;
    private static final int HOLDERS = 4;
    /** Fewer holds which were compared than this prove nothing. */
    private static final int ENOUGH = 200;
    private static final String DEADLOCK = "40P01";
    private static final List<String> NAMES = List.of(MEMBER_1, MEMBER_2, MEMBER_3, MEMBER_4, MEMBER_5);
    private static final List<String> IDS = List.of(MEMBER_1_ID, MEMBER_2_ID, MEMBER_3_ID, MEMBER_4_ID, MEMBER_5_ID);
    private static final List<TrustLevel> LEVELS = List.of(TrustLevel.READ, TrustLevel.WRITE, TrustLevel.ADMIN, TrustLevel.ADMIN);

    /** A Circle of the test, with an object which the requests copy and a folder which they copy into. */
    private record Place(String circleId, String dataId, String folderId) {
    }

    private final List<Place> places = new ArrayList<>();
    private final ConcurrentLinkedQueue<String> failures = new ConcurrentLinkedQueue<>();
    private final AtomicInteger compared = new AtomicInteger();
    private final AtomicInteger names = new AtomicInteger();
    private final BlockingQueue<CircleRotations.Handoff> offered = new LinkedBlockingQueue<>();

    @BeforeAll
    static void openDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_holds_under_load");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-holds-under-load"));
        // The rotations offered are kept by the ID of the Circle in the JVM, which other classes may share.
        inTransaction(em -> em.createNativeQuery(LockSql.RESTART_CIRCLE_IDS_HOLDS_UNDER_LOAD.text(LockSql.Dialect.POSTGRESQL)).executeUpdate());
    }

    @Test
    void testWhatAHolderReliesOnStaysWhileRequestsRotationsAndTheJobRun() throws Exception {
        for (int i = 0; i < 3; i++) {
            places.add(newPlace("Circle under load " + i));
        }
        loadTheNextMasterKey();
        CircleRotations.install(offered::add);
        try (ExecutorService executor = Executors.newFixedThreadPool(REQUESTS + HOLDERS + 2)) {
            final long start = System.nanoTime();
            final List<Future<?>> all = new ArrayList<>();
            all.add(executor.submit(() -> repeat(start, this::rotate)));
            all.add(executor.submit(() -> repeat(start, this::sealAnew)));
            for (int i = 0; i < REQUESTS; i++) {
                all.add(executor.submit(() -> repeat(start, this::sendAny)));
            }
            for (int i = 0; i < HOLDERS; i++) {
                all.add(executor.submit(() -> repeat(start, this::holdAndCompare)));
            }
            for (final Future<?> each : all) {
                each.get(SECONDS_AT_MOST + (long) WAIT_SECONDS, TimeUnit.SECONDS);
            }
        } finally {
            CircleRotations.install(null);
        }

        assertEquals(List.of(), List.copyOf(failures));
        assertTrue(compared.get() >= ENOUGH, "Only " + compared + " holds were compared.");
        for (final Place place : places) {
            NAMES.forEach(name -> assertOpens(name, place));
        }
    }

    private Place newPlace(final String name) {
        final String circleId = newCircle(name, MEMBER_2_ID, TrustLevel.ADMIN);
        final String dataId = ok(send(prepareAddDataRequest(MEMBER_1, circleId, "the object", 10))).getDataId();
        final String folderId = ok(send(data(Action.ADD, null, request -> {
            request.setCircleId(circleId);
            request.setDataName("the folder");
            request.setTypeName(Constants.FOLDER_TYPENAME);
        }))).getDataId();

        return new Place(circleId, dataId, folderId);
    }

    /** The account opens the Circle with its keys, if it is a Trustee of it. */
    private void assertOpens(final String name, final Place place) {
        inTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            if (dao.findTrusteeByCircleAndMember(place.circleId(), IDS.get(NAMES.indexOf(name))) != null) {
                final FetchDataRequest request = prepareRequest(FetchDataRequest.class, name);
                request.setCircleId(place.circleId());
                request.setDataId(place.dataId());
                ok(prepareShareBean(em, settings).fetchData(request));
            }
            return dao;
        });
    }

    private void repeat(final long start, final Runnable step) {
        while (goesOn(System.nanoTime() - start)) {
            step.run();
        }
    }

    private boolean goesOn(final long nanos) {
        return (nanos < TimeUnit.SECONDS.toNanos(SECONDS)) || ((compared.get() < ENOUGH) && (nanos < TimeUnit.SECONDS.toNanos(SECONDS_AT_MOST)));
    }

    private static <T> T any(final List<T> list) {
        return list.get(RANDOM.nextInt(list.size()));
    }

    private static void pause(final int upToMillis) {
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(RANDOM.nextInt(upToMillis)));
    }

    /** Does the step; null if it conflicted with another, which is no failure but for a deadlock. */
    private <T> T orBusy(final String what, final Supplier<T> step) {
        T result = null;
        try {
            result = step.get();
        } catch (RuntimeException e) {
            if (!ConflictFailures.isConflict(e) || isDeadlock(e)) {
                failures.add(what + ": " + e);
            }
        }

        return result;
    }

    private static boolean isDeadlock(final Throwable failure) {
        Throwable cause = failure;
        while ((cause != null) && !((cause instanceof final SQLException sql) && DEADLOCK.equals(sql.getSQLState()))) {
            cause = cause.getCause();
        }

        return cause != null;
    }

    /** A request ends with success, a refusal or busy. */
    private void send(final String what, final Function<EntityManager, EDSResponse> request) {
        final EDSResponse response = orBusy(what, () -> inTransaction(request));
        if ((response != null) && !response.isOk() && !refused(response.getReturnCode())) {
            failures.add(what + ": " + response.getReturnCode() + ' ' + response.getReturnMessage());
        }
    }

    private static boolean refused(final int returnCode) {
        return (returnCode < ReturnCode.ERROR.getCode()) || (returnCode == ReturnCode.SERVICE_BUSY.getCode());
    }

    private void sendAny() {
        final String name = any(NAMES);
        final String other = any(IDS);
        final Place place = any(places);
        final String circleId = place.circleId();
        switch (RANDOM.nextInt(9)) {
            case 0 -> send("level", em -> send(em, trustee(name, Action.ALTER, circleId, other, any(LEVELS))));
            case 1 -> send("add", em -> send(em, trustee(name, Action.ADD, circleId, other, TrustLevel.ADMIN)));
            case 2 -> send("remove", em -> send(em, trustee(name, Action.REMOVE, circleId, other, null)));
            case 3 -> {
                final ProcessTrusteeRequest secret = trustee(name, Action.ALTER, circleId, other, null);
                secret.setSecret("a secret");
                send("secret", em -> send(em, secret));
            }
            case 4 -> send("role", em -> send(em, member(Constants.ADMIN_ACCOUNT, Action.ALTER, request -> {
                request.setMemberId(other);
                request.setMemberRole(any(List.of(MemberRole.ADMIN, MemberRole.STANDARD)));
            })));
            case 5 -> send("new keys", em -> send(em, member(name, Action.REKEY, request -> { })));
            case 6 -> send("invitation", em -> send(em, invitation(name, any(NAMES), circleId)));
            case 7 -> copy(name, place, any(places));
            default -> askForARotation(name, circleId);
        }
    }

    private void copy(final String name, final Place from, final Place into) {
        send("copy", em -> send(em, data(Action.COPY, from.dataId(), request -> {
            request.setAccountName(name);
            request.setCredential(credentialOf(name));
            request.setTargetCircleId(into.circleId());
            request.setTargetFolderId(into.folderId());
            request.setDataName("copy " + names.incrementAndGet());
        })));
    }

    /** A Circle Secret is only rotated by request once it is old enough, so it is made older first. */
    private void askForARotation(final String name, final String circleId) {
        orBusy("age", () -> inTransaction(em -> {
            assertTrue(new CommonDao(em).lockCircleIfThere(idOf(CircleEntity.class, circleId)));
            age(em, circleId, Duration.ofMinutes(11));
            return circleId;
        }));
        send("rotation", em -> {
            final ProcessCircleRequest request = circle(Action.ROTATE, circleId, null);
            request.setAccountName(name);
            request.setCredential(credentialOf(name));
            return send(em, request);
        });
    }

    /** The one thread of the rotations: it ends one Circle before it takes the next. */
    private void rotate() {
        final CircleRotations.Handoff handoff = next();
        if (handoff != null) {
            final RotationManager.Rotation rotation = orBusy("start of a rotation", () -> inTransaction(em -> new RotationManager(settings, em, null).begin(handoff)));
            boolean open = rotation != null;
            for (int round = 0; open && (round < 40); round++) {
                orBusy("content of a rotation", () -> {
                    inTransaction(em -> new RotationManager(settings, em, null).next(rotation, 100))
                            .forEach(id -> inTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, id)));
                    return rotation;
                });
                open = orBusy("end of a rotation", () -> inTransaction(em -> new RotationManager(settings, em, null).end(rotation))) != RotationManager.Outcome.DONE;
            }
            CircleRotations.finished(handoff);
        }
    }

    private CircleRotations.Handoff next() {
        try {
            return offered.poll(100, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** The job, to the next MasterKey and back: a batch, and single rows which it waits for. */
    private void sealAnew() {
        for (final int version : new int[] {2, 1}) {
            for (final Table table : List.of(Table.MEMBERS, Table.TRUSTEES)) {
                final MasterKeyRotationManager.Pass pass = orBusy("a batch of the job", () -> inTransaction(em -> new MasterKeyRotationManager(settings, em).rewrap(table, version, 0, 100)));
                if ((pass != null) && (pass.failed() > 0)) {
                    failures.add("the job left rows of " + table + " which fail their seal");
                }
            }
            final MasterKeyRotationManager.Left left = orBusy("what is left", () -> inTransaction(em -> new MasterKeyRotationManager(settings, em).left(version)));
            final List<StaleRow> rows = (left == null) ? List.of() : left.rows();
            rows.stream().filter(row -> (row.table() == Table.MEMBERS) || (row.table() == Table.TRUSTEES)).limit(5).forEach(row -> orBusy("one row of the job", () -> {
                rewrapHeld(row, version);
                return row;
            }));
        }
        pause(10);
    }

    /** Holds a row as a request does, and compares what a holder relies on with what is committed just before it lets go. */
    private void holdAndCompare() {
        orBusy("hold", () -> inTransaction(em -> RANDOM.nextBoolean() ? holdATrustee(em) : holdAMember(em)));
        pause(15);
    }

    private Boolean holdATrustee(final EntityManager em) {
        final CommonDao dao = new CommonDao(em);
        final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(any(places).circleId(), any(IDS));
        final boolean held = (trustee != null) && dao.holdTrusteeIfThere(trustee);
        if (held) {
            compare(trustee.getTrustLevel() + "|" + trustee.getKey().getId() + "|" + trustee.getRowMac(),
                    "SELECT trust_level || '|' || key_id || '|' || row_mac FROM eds_trustees WHERE id = ?", trustee.getId());
        }

        return held;
    }

    private Boolean holdAMember(final EntityManager em) {
        final CommonDao dao = new CommonDao(em);
        final MemberEntity member = dao.find(MemberEntity.class, any(IDS));
        final boolean held = dao.holdMemberIfThere(member);
        if (held) {
            compare(member.getMemberRole() + "|" + member.getPublicKey() + "|" + member.getRowMac(),
                    "SELECT member_role || '|' || public_key || '|' || row_mac FROM eds_members WHERE id = ?", member.getId());
        }

        return held;
    }

    private void compare(final String held, final String statement, final long id) {
        pause(12);
        try (Connection connection = database().dataSource().getConnection(); PreparedStatement select = connection.prepareStatement(statement)) {
            select.setLong(1, id);
            try (ResultSet row = select.executeQuery()) {
                String committed = "gone";
                if (row.next()) {
                    committed = row.getString(1);
                }
                if (!Objects.equals(held, committed)) {
                    failures.add("held " + held + ", committed " + committed + " (row " + id + ')');
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        compared.incrementAndGet();
    }
}
