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
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import net.haugr.eds.core.SanitizerBean;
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

    private void assertHealth(final Status status, final long failed, final boolean known, final boolean checkFailed) {
        final HealthCheckResponse response = check.call();
        final Map<String, Object> data = response.getData().orElseThrow();
        assertEquals(failed, data.get("failedObjects"));
        assertEquals(known, data.get("failedObjectsKnown"));
        assertEquals(checkFailed, data.get("checkFailed"));
        assertEquals(status, response.getStatus());
    }

    /** A bean of a database without content, which counts the given number of marked Data Objects, and fails at the query of the name. */
    private static SanitizerBean bean(final long failed, final String failing) {
        final EntityManager entityManager = proxy(EntityManager.class, (proxy, method, args) -> {
            if (failing.equals(args[0])) {
                throw new PersistenceException("The database failed.");
            }
            return query(failed);
        });

        return new SanitizerBean(entityManager, Settings.independent());
    }

    private static Query query(final long failed) {
        return proxy(Query.class, (proxy, method, args) -> switch (method.getName()) {
            case "getSingleResult" -> failed;
            case "getResultList" -> List.of();
            case "executeUpdate" -> 0;
            default -> proxy;
        });
    }

    private static <T> T proxy(final Class<T> type, final InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(SanityHealthCheckTest.class.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
