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

import jakarta.enterprise.context.ApplicationScoped;
import net.haugr.eds.quarkus.DatabaseSelection.Database;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/**
 * <p>Tells in the readiness check, {@code /q/health/ready} on the management
 * port, which database the stone uses, so an operator sees at once if it is
 * a test stone with an in-memory database. It is always UP: whether the
 * database works is reported by the check "EDS".</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Readiness
@ApplicationScoped
public class DatabaseHealthCheck implements HealthCheck {

    private final Database database;

    /**
     * CDI Constructor.
     */
    public DatabaseHealthCheck() {
        this(DatabaseSelection.selected());
    }

    /**
     * Constructor with the database, for testing.
     *
     * @param database The selected database
     */
    DatabaseHealthCheck(final Database database) {
        this.database = database;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public HealthCheckResponse call() {
        final boolean testStone = database == Database.H2;
        return HealthCheckResponse.named("EDS database")
                .up()
                .withData("database", testStone ? "H2, in memory" : "PostgreSQL")
                .withData("testStone", testStone)
                .withData("note", testStone ? "TEST STONE: all data is lost when it stops" : "data is kept in PostgreSQL")
                .build();
    }
}
