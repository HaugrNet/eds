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
package net.haugr.eds.core.model;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * <p>The versions of the schema, and the upgrades between them. The schema
 * version is a number of the schema alone, not of the EDS release: it is
 * stored in {@code eds_versions} (the row with the highest ID is the one in
 * force), and the schema script ({@code META-INF/eds-schema.sql}) creates a
 * new database at {@link #CURRENT_VERSION}.</p>
 *
 * <p>Version {@value #FIRST_VERSION} is the schema of EDS 2.0, the first
 * release of this model. The versions below it were made while 2.0 was
 * developed and cannot be upgraded: a database of such a version is refused
 * with a message, and has to be created anew. From 2.0 on, each change of the
 * schema script raises the version by one and adds a {@link Migration} from
 * the version before it to the list of this class, in order, and the golden
 * file of the schema test is renewed in the same change.</p>
 *
 * <p>A migration is run by the {@link SchemaManager} at startup, in one
 * transaction with the row of its version, and where the database holds the
 * lock of the setup (PostgreSQL), so of several stones which start on one
 * database, the first migrates and the others find the new version. Where the
 * database commits a schema change at once (H2), the step is not undone by a
 * rollback, which is why a step is written to be run again.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class SchemaMigrations {

    /** The first schema version which is supported: the schema of EDS 2.0. */
    public static final int FIRST_VERSION = 5;

    /** The upgrades, each from the version before it. EDS 2.0 has none: there is nothing older to upgrade. */
    private static final List<Migration> MIGRATIONS = List.of();

    /** The schema version of this EDS: the one its schema script creates. */
    public static final int CURRENT_VERSION = FIRST_VERSION + MIGRATIONS.size();

    /**
     * The work of a migration, on the connection of its transaction.
     */
    @FunctionalInterface
    public interface Step {

        /**
         * Changes the schema, and the data which goes with it.
         *
         * @param connection The connection, not in auto-commit mode
         * @throws SQLException If the change fails, which undoes the migration
         */
        void run(Connection connection) throws SQLException;
    }

    /**
     * One upgrade, from a schema version to the next.
     *
     * @param from        The schema version it upgrades from; it makes {@code from + 1}
     * @param edsVersion  The EDS release which needs the new schema, as stored in {@code eds_versions} (10 characters at most)
     * @param description What it does, for the log
     * @param step        The work
     */
    public record Migration(int from, String edsVersion, String description, Step step) {

        /**
         * A migration made of SQL statements, run in order.
         *
         * @param from        The schema version it upgrades from
         * @param edsVersion  The EDS release which needs the new schema
         * @param description What it does, for the log
         * @param statements  The statements, without a closing semicolon
         * @return The migration
         */
        public static Migration sql(final int from, final String edsVersion, final String description, final String... statements) {
            return new Migration(from, edsVersion, description, connection -> {
                try (Statement statement = connection.createStatement()) {
                    for (final String sql : statements) {
                        statement.execute(sql);
                    }
                }
            });
        }

        /**
         * The schema version it makes.
         *
         * @return {@code from + 1}
         */
        public int to() {
            return from + 1;
        }
    }

    private final int first;
    private final List<Migration> migrations;

    private SchemaMigrations(final int first, final List<Migration> migrations) {
        this.first = first;
        this.migrations = migrations;
    }

    /**
     * The versions and upgrades of this EDS.
     *
     * @return The standard list
     */
    public static SchemaMigrations standard() {
        return new SchemaMigrations(FIRST_VERSION, MIGRATIONS);
    }

    /**
     * Another list, for a test of the mechanism. The upgrades must follow each
     * other without a gap, from the first version.
     *
     * @param first      The first version supported
     * @param migrations The upgrades, in order
     * @return The list
     * @throws IllegalArgumentException If an upgrade is not from the version after the one before it
     */
    public static SchemaMigrations of(final int first, final List<Migration> migrations) {
        int expected = first;
        for (final Migration migration : migrations) {
            if (migration.from() != expected) {
                throw new IllegalArgumentException("The migration from the schema version " + migration.from() + " should be from " + expected + '.');
            }
            expected++;
        }

        return new SchemaMigrations(first, List.copyOf(migrations));
    }

    /**
     * The oldest schema version which is upgraded.
     *
     * @return The version
     */
    public int firstVersion() {
        return first;
    }

    /**
     * The schema version of the code: the one all upgrades end in.
     *
     * @return The version
     */
    public int currentVersion() {
        return first + migrations.size();
    }

    /**
     * The upgrades which bring a database of the given version to the current
     * one.
     *
     * @param version The schema version of the database, from the first to the current
     * @return The upgrades in order, empty if the version is the current one
     */
    public List<Migration> from(final int version) {
        return migrations.subList(Math.max(0, version - first), migrations.size());
    }
}
