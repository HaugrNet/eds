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

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.hibernate.orm.PersistenceUnit;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import org.hibernate.type.descriptor.jdbc.LocalDateTimeJdbcType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * The persistence unit {@code pg} of the stone maps the sealed times to a
 * direct java.time binding ({@link DirectTimeBinding}). The application starts
 * with the URL of a PostgreSQL which is not there (nothing listens at port 1), so
 * the unit is the one in use; it is only started, the mapping needs no connection.
 * The URL is a system property for as long as the application runs, set by the
 * test resource and cleared by it, so it does not reach another test class.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(DirectTimeBindingPgTest.PostgresUrl.class)
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class DirectTimeBindingPgTest {

    /** The profile which starts the application on the URL of a PostgreSQL. */
    public static final class PostgresUrl implements QuarkusTestProfile {

        @Override
        public List<TestResourceEntry> testResources() {
            return List.of(new TestResourceEntry(DatabaseUrl.class));
        }
    }

    /** Sets the URL of the database as a system property while the application runs. */
    public static final class DatabaseUrl implements QuarkusTestResourceLifecycleManager {

        private String before;

        @Override
        public Map<String, String> start() {
            before = System.getProperty(DatabaseSelection.URL_PROPERTY);
            System.setProperty(DatabaseSelection.URL_PROPERTY, "jdbc:postgresql://127.0.0.1:1/eds");

            return Map.of();
        }

        @Override
        public void stop() {
            if (before == null) {
                System.clearProperty(DatabaseSelection.URL_PROPERTY);
            } else {
                System.setProperty(DatabaseSelection.URL_PROPERTY, before);
            }
        }
    }

    @Inject
    @PersistenceUnit("pg")
    EntityManager entityManager;

    @Test
    void testTheSealedTimesOfThePgUnitAreBoundDirectly() {
        assertEquals(List.of(LocalDateTimeJdbcType.class, LocalDateTimeJdbcType.class),
                DirectTimeBinding.sealedTimeTypes(entityManager));
    }
}
