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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * <p>A reader which loads the Trustees of a Circle while the rotation of its
 * Circle Secret ends. Hibernate reads the Trustee rows first and the
 * keys they name in a statement of their own, and the end of the rotation deletes
 * the retiring key between the two. The tests are deterministic: a statement
 * inspector of the reader's session stops it before that second statement, the
 * rotation is ended for real, and the reader goes on.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractTrusteeStraddleTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 60;
    private static final String UNJOINED = "select t from TrusteeEntity t where t.circle.id = :circle";

    private static EntityManagerFactory own;

    /** The Circle which the reader loads, its public ID and the row of its Member. */
    private record Target(long circle, String externalId, long member) {
    }

    /** What the reader got, the statements it sent, and whether it asked for a key in a statement of its own. */
    private record Read(List<TrusteeEntity> trustees, RuntimeException failure, List<String> statements, boolean keysAsked) {
    }

    protected static void use(final LockDatabase lockDatabase) {
        own = lockDatabase.factory();
    }

    @AfterAll
    static void closeOwnDatabase() {
        if (own != null) {
            own.close();
        }
    }

    @Test
    void testAReaderOvertakenByTheEndOfARotationIsAnsweredBusyAndRaisesNoAlarm() throws Exception {
        final long failures = RowSealAlarm.failures();

        final Read read = straddle(target -> em -> em.createQuery(UNJOINED, TrusteeEntity.class)
                .setParameter("circle", target.circle()).getResultList(), true, false);

        assertTrue(read.keysAsked(), "The reader never asked for a key in a statement of its own: " + read.statements());
        assertNotNull(read.failure(), "The reader got rows which don't match the committed row");
        final EDSException failure = assertThrows(EDSException.class, () -> {
            throw read.failure();
        });
        assertEquals(ReturnCode.SERVICE_BUSY, failure.getReturnCode(), failure.getMessage());
        assertEquals(failures, RowSealAlarm.failures(), "A healthy database raised a seal alarm");
    }

    @Test
    void testEveryTrusteeQueryServesAReaderWhoseRotationEndsMeanwhile() throws Exception {
        final long failures = RowSealAlarm.failures();

        for (final String name : List.of("trustee.findByCircle", "trustee.findByExternalCircleId", "trustee.findByMemberId")) {
            final Read read = straddle(target -> em -> named(em, name, target).getResultList(), false, false);

            assertNull(read.failure(), name);
            assertFalse(read.keysAsked(), name + " reads a key in a statement of its own: " + read.statements());
            assertFalse(read.trustees().isEmpty(), name);
            for (final TrusteeEntity trustee : read.trustees()) {
                assertNotNull(trustee.getKey(), name);
            }
            assertTrue(read.trustees().stream().anyMatch(trustee -> trustee.getPreviousKey() != null),
                    name + " lost the retiring key of the rotation under way");
        }
        assertEquals(failures, RowSealAlarm.failures());
    }

    /** Another test class of the same JVM left its Circle of this internal ID waiting: the rotation here starts all the same. */
    @Test
    void testAWaitingCircleOfAnotherTestOfTheSameIdDoesNotStopTheRotation() throws Exception {
        final long failures = RowSealAlarm.failures();

        final Read read = straddle(target -> em -> em.createQuery(UNJOINED, TrusteeEntity.class)
                .setParameter("circle", target.circle()).getResultList(), true, false, true);

        assertTrue(read.keysAsked(), read.statements().toString());
        assertEquals(ReturnCode.SERVICE_BUSY, assertThrows(EDSException.class, () -> {
            throw read.failure();
        }).getReturnCode());
        assertEquals(failures, RowSealAlarm.failures());
    }

    /** The rows are being sealed anew (RowResealer): nothing is checked, so nothing is answered busy. */
    @Test
    void testARowSealedAnewIsLoadedWithoutBusyAndWithoutAlarm() throws Exception {
        final long failures = RowSealAlarm.failures();

        final Read read = straddle(target -> em -> em.createQuery(UNJOINED, TrusteeEntity.class)
                .setParameter("circle", target.circle()).getResultList(), true, true);

        assertTrue(read.keysAsked(), read.statements().toString());
        assertNull(read.failure());
        assertFalse(read.trustees().isEmpty());
        assertTrue(read.trustees().stream().allMatch(trustee -> trustee.getPreviousKey() == null));
        assertEquals(failures, RowSealAlarm.failures());
    }

    private static TypedQuery<TrusteeEntity> named(final EntityManager em, final String name, final Target target) {
        final TypedQuery<TrusteeEntity> query = em.createNamedQuery(name, TrusteeEntity.class);
        return switch (name) {
            case "trustee.findByCircle" -> query.setParameter("circle", em.find(CircleEntity.class, target.circle()));
            case "trustee.findByExternalCircleId" -> query.setParameter("externalCircleId", target.externalId());
            default -> query.setParameter("mid", target.member());
        };
    }

    /**
     * A Circle in the middle of a rotation and a reader which loads Trustees, stopped
     * before its first statement for a key (if {@code stop}); the rotation ends, the reader goes on.
     */
    private Read straddle(final Function<Target, Function<EntityManager, List<TrusteeEntity>>> load, final boolean stop, final boolean unchecked) throws Exception {
        return straddle(load, stop, unchecked, false);
    }

    private Read straddle(final Function<Target, Function<EntityManager, List<TrusteeEntity>>> load, final boolean stop, final boolean unchecked,
            final boolean leftover) throws Exception {
        final Target target = circleWithContent("straddled " + System.nanoTime());
        if (leftover) {
            // What a test of another class which shares the JVM leaves: the Circle of this ID waits in the static state.
            CircleRotations.waitHere(target.circle());
        }
        // The rotations offered are kept by the internal ID of the Circle, in the JVM, and the database of this class
        // hands out the IDs which a test of another class used: a Circle of that test must not stand for this one.
        CircleRotations.forget(target.circle());
        final RotationManager.Rotation rotation;
        try {
            rotation = beginRotation(target, settings);
        } finally {
            CircleRotations.forget(target.circle());
        }
        reencryptAll(rotation);

        final CountDownLatch atKeys = new CountDownLatch(1);
        final CountDownLatch ended = new CountDownLatch(1);
        final AtomicBoolean trusteesSeen = new AtomicBoolean();
        final AtomicBoolean keysAsked = new AtomicBoolean();
        final List<String> statements = new CopyOnWriteArrayList<>();
        final SessionFactory factory = own.unwrap(SessionFactory.class);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            final Future<Read> reader = executor.submit(() -> {
                try (Session session = factory.withOptions().statementInspector((StatementInspector) sql -> {
                    final String text = sql.toLowerCase(Locale.ROOT);
                    statements.add(text);
                    if (text.contains("from eds_trustees")) {
                        trusteesSeen.set(true);
                    } else if (trusteesSeen.get() && text.contains("from eds_keys") && keysAsked.compareAndSet(false, true) && stop) {
                        atKeys.countDown();
                        awaitQuietly(ended);
                    }
                    return sql;
                }).openSession()) {
                    session.getTransaction().begin();
                    try {
                        final List<TrusteeEntity> trustees = new ArrayList<>();
                        if (unchecked) {
                            RowSealListener.withoutCheck(() -> trustees.addAll(load.apply(target).apply(session)));
                        } else {
                            trustees.addAll(load.apply(target).apply(session));
                        }
                        return new Read(trustees, null, statements, keysAsked.get());
                    } catch (RuntimeException e) {
                        return new Read(List.of(), e, statements, keysAsked.get());
                    } finally {
                        session.getTransaction().rollback();
                    }
                }
            });
            try {
                if (stop) {
                    assertTrue(atKeys.await(WAIT_SECONDS, TimeUnit.SECONDS), "The reader didn't ask for a key: " + statements);
                } else {
                    // Nothing to stop: the reader is done before the rotation ends.
                    reader.get(WAIT_SECONDS, TimeUnit.SECONDS);
                }
                assertEquals(RotationManager.Outcome.DONE, inOwnTransaction(em -> new RotationManager(settings, em, null).end(rotation)));
            } finally {
                ended.countDown();
            }

            return reader.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    private static void awaitQuietly(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void reencryptAll(final RotationManager.Rotation rotation) {
        for (final Long id : inOwnTransaction(em -> new RotationManager(settings, em, null).next(rotation, 100))) {
            inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, id));
        }
    }

    /** A Circle of member1 with an object, committed. */
    private Target circleWithContent(final String name) {
        final String circleId = inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName(name);
            final ProcessCircleResponse response = prepareManagementBean(em, settings).processCircle(request);
            assertTrue(response.isOk(), response.getReturnMessage());
            return response.getCircleId();
        });
        final ProcessDataResponse added = inOwnTransaction(em ->
                prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, "object of " + name, 100)));
        assertTrue(added.isOk(), added.getReturnMessage());

        return inOwnTransaction(em -> {
            final CircleEntity circle = new DataDao(em).find(CircleEntity.class, circleId);
            final long member = em.createQuery("select t.member.id from TrusteeEntity t where t.circle = :circle", Long.class)
                    .setParameter("circle", circle).getResultList().getFirst();
            return new Target(circle.getId(), circleId, member);
        });
    }

    /** Starts a rotation of the Circle: the new secret is there, the content still on the retiring one. */
    private static RotationManager.Rotation beginRotation(final Target target, final Settings settings) {
        inOwnTransaction(em -> {
            askable(em, target.externalId());
            return null;
        });
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.ROTATE);
        request.setCircleId(target.externalId());
        final ProcessCircleResponse asked = inOwnTransaction(em -> new ManagementBean(em, null, settings, null, null).processCircle(request));
        assertTrue(asked.isOk(), asked.getReturnMessage());
        final CircleRotations.Handoff handoff = CircleRotations.pending(target.circle());
        assertNotNull(handoff);
        try {
            final RotationManager.Rotation rotation = inOwnTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
            assertNotNull(rotation);
            return rotation;
        } finally {
            CircleRotations.finished(handoff);
        }
    }

    private static <T> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                em.getTransaction().commit();
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }
}
