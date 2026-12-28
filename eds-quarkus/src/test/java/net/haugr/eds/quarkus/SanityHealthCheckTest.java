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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.persistence.EntityManager;
import jakarta.persistence.NoResultException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import net.haugr.eds.core.SanitizerBean;
import net.haugr.eds.core.model.DueObject;
import net.haugr.eds.core.model.Settings;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponse.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

/**
 * The health of the sanity checks: UP only if no Data Object is marked as failed and that is known. A count of the
 * marked Data Objects which failed, and a run which ended by an exception, say that it isn't. The database is a
 * stand-in, which counts what the test says, or fails.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ResourceLock("eds-sanity-report")
final class SanityHealthCheckTest {

    private static final String COUNT = "data.countWithStatus";
    private static final String BATCH = "data.findIdsForSanityCheck";

    private static final long DUE = 12;
    private static final LocalDateTime OLDEST = LocalDateTime.of(2020, 1, 2, 3, 4);

    private final SanityHealthCheck check = new SanityHealthCheck();

    /** The report is one for the JVM: each test begins and leaves it as after a run which found nothing. */
    @BeforeEach
    @AfterEach
    void runWhichFindsNothing() {
        bean(0, "").sanitize();
    }

    @Test
    void testUpAfterARunWhichFoundNothing() {
        assertHealth(Status.UP, 0, true, false);
    }

    @Test
    void testDownWhileADataObjectIsMarkedAsFailed() {
        bean(3, "").recount();

        assertHealth(Status.DOWN, 3, true, false);
    }

    @Test
    void testDownAfterACountWhichFailedUntilTheNextOneWhichSucceeds() {
        assertDoesNotThrow(() -> bean(0, COUNT).recount());
        assertHealth(Status.DOWN, 0, false, false);

        bean(0, "").recount();
        assertHealth(Status.UP, 0, true, false);
    }

    @Test
    void testDownAfterARunWhichFailedUntilTheNextOneWhichEnds() {
        final SanitizerBean failing = bean(0, BATCH);
        assertThrows(PersistenceException.class, failing::sanitize);
        assertHealth(Status.DOWN, 0, true, true);

        bean(0, "").recount();
        assertHealth(Status.DOWN, 0, true, true);

        bean(0, "").sanitize();
        assertHealth(Status.UP, 0, true, false);
    }

    /** The data of the group after a run which left some for the next one; what is left is no reason for DOWN. */
    @Test
    void testWhatIsLeftIsToldAndIsNoAlarm() {
        final Map<String, Object> data = check.call().getData().orElseThrow();
        assertEquals(0L, data.get("unresolvedLastRun"));
        assertEquals(DUE, data.get("dueObjects"));
        assertEquals("2020-01-02T03:04", data.get("oldestCheck"));
    }

    @Test
    void testDownWhileADataObjectCanNotBeChecked() {
        final SanitizerBean failing = bean(0, "data.findChecksum", List.of(new DueObject(7L, OLDEST)));

        failing.sanitize();
        assertHealth(Status.UP, 0, true, false);
        failing.sanitize();

        assertHealth(Status.DOWN, 0, true, false);
        final Map<String, Object> data = check.call().getData().orElseThrow();
        assertEquals(1L, data.get("uncheckableObjects"));
        assertEquals(Boolean.FALSE, data.get("moreUncheckable"));
        assertEquals(1L, data.get("unresolvedLastRun"));
    }

    @Test
    void testDownAtOnceWhileMoreCanNotBeCheckedThanAreRemembered() {
        // Every fifth one is gone, so there are never enough failures in a row to stop the run: 1002 of them fail.
        bean(0, "data.findChecksum", LongStream.rangeClosed(1, 1252).mapToObj(id -> new DueObject(id, OLDEST)).toList()).sanitize();

        assertHealth(Status.DOWN, 0, true, false);
        assertEquals(Boolean.TRUE, check.call().getData().orElseThrow().get("moreUncheckable"));
    }

    private void assertHealth(final Status status, final long failed, final boolean known, final boolean checkFailed) {
        final HealthCheckResponse response = check.call();
        final Map<String, Object> data = response.getData().orElseThrow();
        assertEquals(failed, data.get("failedObjects"));
        assertEquals(known, data.get("failedObjectsKnown"));
        assertEquals(checkFailed, data.get("checkFailed"));
        assertEquals(status, response.getStatus());
    }

    /** A bean of a database without content, which counts the given number of marked Data Objects, and fails at the query of the name; every fifth time it finds nothing there instead. */
    private static SanitizerBean bean(final long failed, final String failing) {
        return bean(failed, failing, List.of());
    }

    /** The first batch holds what is due; there is no second one. */
    private static SanitizerBean bean(final long failed, final String failing, final List<DueObject> due) {
        final AtomicInteger failures = new AtomicInteger();
        final EntityManager entityManager = proxy(EntityManager.class, (proxy, method, args) -> {
            if (failing.equals(args[0])) {
                if ((failures.incrementAndGet() % 5) == 0) {
                    throw new NoResultException("It is gone.");
                }
                throw new PersistenceException("The database failed.");
            }
            return switch (String.valueOf(args[0])) {
                case BATCH -> query(null, due);
                case "data.countDueForSanityCheck" -> query(DUE, List.of());
                case "data.findOldestSanityCheck" -> query(OLDEST, List.of());
                default -> query(failed, List.of());
            };
        });

        return new SanitizerBean(entityManager, Settings.independent());
    }

    private static Query query(final Object single, final List<DueObject> list) {
        final Object[] after = new Object[1];
        return proxy(Query.class, (proxy, method, args) -> switch (method.getName()) {
            case "getSingleResult" -> single;
            case "getResultList" -> Long.valueOf(0).equals(after[0]) ? list : List.of();
            case "setParameter" -> {
                after[0] = "lastId".equals(args[0]) ? args[1] : after[0];
                yield proxy;
            }
            case "executeUpdate" -> 0;
            default -> proxy;
        });
    }

    private static <T> T proxy(final Class<T> type, final InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(SanityHealthCheckTest.class.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
