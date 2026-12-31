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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Prepares the EDS database, before the StartupBean verifies it. If the
 * EDS schema does not exist yet, it is created from the shared schema script
 * (META-INF/eds-schema.sql), in a single transaction. An existing schema is
 * brought to the schema version of this EDS by the upgrades of
 * {@link SchemaMigrations}, in order, under the same lock as the creation. A
 * database of a version older than the first supported one, or newer than
 * this EDS knows, is refused: {@link Outcome#FAILED}, with the reason in the
 * log. EDS 2.0 has no upgrade yet, as it is the first release of its
 * schema. A creation or an upgrade which fails is undone, whatever ends it,
 * as far as the database can ({@link LocalTransaction}).</p>
 *
 * <p>The database is then compared with the schema script: a table, constraint
 * or index of the script which the database doesn't have by its name, as after a
 * restore which was cut or had errors, is refused as well, with all their names
 * in the log. What the database has besides is left alone. Not compared are the
 * columns, and whether a part which is there is in force.</p>
 *
 * <p>A PostgreSQL older than EDS supports is refused before all of this.</p>
 *
 * <p>The database, user and password are a prerequisite, as creating them
 * requires administrative rights, which EDS should not have.</p>
 *
 * <p>Several EDS instances may start at the same time against an empty
 * database, or one which is to be upgraded. For PostgreSQL, the schema creation
 * and the upgrade are therefore serialized with a transaction scoped advisory
 * lock, and the schema, or its version, is checked again once the lock is held,
 * so only the first instance creates or upgrades it. As a safety net for
 * all databases, a failed creation is treated as success, if the schema
 * exists afterwards, i.e. it was created by another instance.</p>
 *
 * <p>The connection is taken directly from the datasource, outside of any
 * container managed transaction, as the schema is committed explicitly.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class SchemaManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(SchemaManager.class);
    private static final String SCHEMA_SCRIPT = "META-INF/eds-schema.sql";
    private static final String VERSION_TABLE = "eds_versions";
    private static final String POSTGRESQL = "PostgreSQL";
    private static final int OLDEST_POSTGRESQL = 16;
    // The PostgreSQL advisory lock which serializes the schema creation
    // between EDS instances; its key is arbitrary, but fixed ("EDSSCHMA").
    private static final String SCHEMA_LOCK = "SELECT pg_advisory_xact_lock(" + 0x4544535343484D41L + ')';

    // What the schema script names: each of its tables, indexes and constraints has a name, which a test holds it to.
    private static final Pattern NAMED = Pattern.compile("\\b(?:CREATE TABLE|CREATE INDEX|CONSTRAINT)\\s+(\\w+)", Pattern.CASE_INSENSITIVE);
    // The names of the tables, indexes and constraints of the Connection's current schema. The catalogue of PostgreSQL
    // is asked, as its information_schema shows only what the role has rights on.
    private static final String NAMES_IN_POSTGRESQL = "SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
            + "WHERE n.nspname = current_schema() UNION SELECT o.conname FROM pg_constraint o JOIN pg_namespace n ON n.oid = o.connamespace "
            + "WHERE n.nspname = current_schema()";
    private static final String NAMES_IN_H2 = "SELECT table_name FROM information_schema.tables WHERE table_schema = CURRENT_SCHEMA "
            + "UNION SELECT constraint_name FROM information_schema.table_constraints WHERE table_schema = CURRENT_SCHEMA "
            + "UNION SELECT index_name FROM information_schema.indexes WHERE table_schema = CURRENT_SCHEMA";

    /**
     * The outcome of preparing the database.
     */
    public enum Outcome {

        /** The database is reachable, and the schema exists. */
        READY,

        /** No connection could be obtained, the attempt can be retried. */
        UNREACHABLE,

        /** Connected, but the schema could not be checked or created. */
        FAILED
    }

    private final DataSource dataSource;
    private final SchemaMigrations migrations;
    private final AtomicReference<SQLException> lastConnectionFailure = new AtomicReference<>();
    private volatile String databaseProduct = null;
    private volatile Boolean persistent = null;

    /**
     * Creates a new Schema Manager for the given datasource.
     *
     * @param dataSource The datasource of the EDS database
     */
    public SchemaManager(final DataSource dataSource) {
        this(dataSource, SchemaMigrations.standard());
    }

    /**
     * Creates a new Schema Manager with the given upgrades, which tests use
     * to try the mechanism with a list of their own.
     *
     * @param dataSource The datasource of the EDS database
     * @param migrations The schema versions and upgrades
     */
    public SchemaManager(final DataSource dataSource, final SchemaMigrations migrations) {
        this.dataSource = dataSource;
        this.migrations = migrations;
    }

    /**
     * Prepares the database. Failing to obtain a connection is reported as
     * {@link Outcome#UNREACHABLE}, without logging, so the caller decides how
     * to report and retry it. All other problems are logged, and reported as
     * {@link Outcome#FAILED}.
     *
     * @return The outcome
     */
    // A refused connection is kept for the caller, who decides how to report
    // and retry it, rather than logged here at every attempt.
    public Outcome prepare() {
        final Connection connection;
        try {
            connection = dataSource.getConnection();
        } catch (SQLException e) {
            lastConnectionFailure.set(e);
            return Outcome.UNREACHABLE;
        }

        try (connection) {
            final DatabaseMetaData metaData = connection.getMetaData();
            final String product = metaData.getDatabaseProductName();
            databaseProduct = product;
            // H2 is persistent when it is file based, and not when it is
            // in-memory; everything else is PostgreSQL, which persists.
            persistent = persistentDatabase(connection);
            return (supported(metaData) && usable(connection)) ? Outcome.READY : Outcome.FAILED;
        } catch (SQLException | IOException e) {
            LOGGER.error("Cannot prepare the EDS database.", e);
            return Outcome.FAILED;
        }
    }

    /**
     * Whether EDS supports the version of the database, asked before anything is made or changed.
     *
     * @return False for a PostgreSQL which is too old, which the log tells
     */
    private static boolean supported(final DatabaseMetaData metaData) throws SQLException {
        final boolean tooOld = POSTGRESQL.equalsIgnoreCase(metaData.getDatabaseProductName()) && (metaData.getDatabaseMajorVersion() < OLDEST_POSTGRESQL);
        if (tooOld) {
            LOGGER.error("The database is {} {}, and EDS needs {} {} or later. Nothing was changed. Upgrade the database server and start EDS again, "
                    + "see \"PostgreSQL Database Setup\" in RUNNING.md.", POSTGRESQL, metaData.getDatabaseProductVersion(), POSTGRESQL, OLDEST_POSTGRESQL);
        }

        return !tooOld;
    }

    /** Creates or upgrades the schema, and checks it. What is wrong is in the log. */
    private boolean usable(final Connection connection) throws SQLException, IOException {
        if (tableExists(connection.getMetaData(), VERSION_TABLE)) {
            LOGGER.info("The EDS schema exists.");
        } else {
            createSchema(connection);
        }

        return upgrade(connection) && chamberFlagExists(connection) && keySealExists(connection) && objectCountExists(connection) && complete(connection);
    }

    /** The ceiling of a test system, unless eds.data.max.total.size sets one. */
    public static final long TEST_SYSTEM_BYTES = 2L << 30;

    /** The ceiling of a production system, unless eds.data.max.total.size sets one. */
    public static final long PRODUCTION_SYSTEM_BYTES = 250L << 30;

    /**
     * What the ceiling counts for each object (a file, folder, thumbnail or entry, whatever the data it holds), on top of
     * its stored bytes: an amount which is meant to be near what the stone stores around an object, rounded. The
     * Circles keep the number of their objects, not this amount, so it can change without a recount.
     */
    public static final long OBJECT_BYTES = 1024;

    /** How many objects a new Circle counts, its root folder included: it has rows of its own which an object has not. */
    public static final long CIRCLE_OBJECTS = 5;

    /**
     * The ceiling that applies for all stored content together: the setting
     * {@code eds.data.max.total.size} if it is positive, otherwise the default
     * for the kind of system (2 GiB test, 250 GiB production).
     *
     * @param settings   EDS Settings
     * @param connection Connection of the EDS database
     * @return Ceiling in bytes of encrypted content
     */
    public static long ceiling(final Settings settings, final Connection connection) throws SQLException {
        final long configured = settings.getDataMaxTotalSize();
        if (configured > 0) {
            return configured;
        }
        return persistentDatabase(connection) ? PRODUCTION_SYSTEM_BYTES : TEST_SYSTEM_BYTES;
    }

    /**
     * Whether the database keeps its data over a restart: everything except
     * in-memory H2.
     *
     * @param connection Connection of the EDS database
     * @return True if the data survives a restart
     */
    public static boolean persistentDatabase(final Connection connection) throws SQLException {
        final DatabaseMetaData metaData = connection.getMetaData();
        final String url = metaData.getURL();
        return !(url != null && url.toLowerCase(Locale.ROOT).startsWith("jdbc:h2:mem:"));
    }

    /**
     * Returns the message of the last failed connection attempt.
     *
     * @return Message of the last connection failure, or null
     */
    public String getLastConnectionError() {
        final SQLException failure = lastConnectionFailure.get();
        if (failure == null) {
            return null;
        }
        return failure.getMessage();
    }

    /**
     * Returns the product name of the database, e.g. "H2" or "PostgreSQL".
     *
     * @return Database product name, or null if the database has not been
     *         reached since EDS started
     */
    public String getDatabaseProduct() {
        return databaseProduct;
    }

    /**
     * Returns whether the data survives a restart of EDS. In-memory H2 means
     * a test system, as it loses everything when it stops.
     *
     * @return True if persistent, false if not, null if the database has not
     *         been reached since EDS started
     */
    public Boolean isPersistent() {
        return persistent;
    }

    // The statements are those of the schema script in the EDS JAR, never
    // anything from outside. They run one by one, not as a batch: they are
    // DDL, run once, a failure stops at its statement, and drivers differ in
    // what they allow in a batch.
    @SuppressWarnings({"findsecbugs:SQL_INJECTION_JDBC", "java:S6912"})
    private static void createSchema(final Connection connection) throws SQLException, IOException {
        final List<String> statements = SqlScript.split(readSchema());
        final boolean postgresql = POSTGRESQL.equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());

        try (LocalTransaction transaction = LocalTransaction.begin(connection); Statement statement = connection.createStatement()) {
            if (postgresql) {
                // Blocks while another instance holds the lock, i.e. while it
                // creates the schema. The lock is released by the commit or
                // rollback, or if the connection is lost.
                statement.execute(SCHEMA_LOCK);
                if (tableExists(connection.getMetaData(), VERSION_TABLE)) {
                    transaction.commit();
                    LOGGER.info("The EDS schema was created by another EDS instance.");
                    return;
                }
            }

            LOGGER.info("Creating the EDS schema ({} statements).", statements.size());
            for (final String sql : statements) {
                statement.execute(sql);
            }
            transaction.commit();
            LOGGER.info("The EDS schema was created.");
        } catch (SQLException e) {
            // Safety net: if another instance created the schema at the same
            // time, the creation fails here, but the schema is fine.
            if (existsDespite(e, connection)) {
                LOGGER.info("The EDS schema was created by another EDS instance ({}).", e.getMessage());
                return;
            }
            throw e;
        }
    }

    /** Whether the schema exists although its creation failed. If that can't be asked either, the first failure stays the one which is told. */
    private static boolean existsDespite(final SQLException failure, final Connection connection) {
        boolean exists = false;
        try {
            // H2 commits each CREATE separately. The version table alone
            // can be the first part of our own failed attempt.
            exists = tableExists(connection.getMetaData(), VERSION_TABLE) && missingObjects(connection).isEmpty();
        } catch (SQLException | IOException e) {
            failure.addSuppressed(e);
        }

        return exists;
    }

    /**
     * The start-up probe of the chamber flag of the Circle: EDS 2.0 is not released, the schema version stays 4
     * and a development database made before the flag is created anew, not repaired, so without a version to tell it
     * the missing column is what is looked for. It goes when 2.0 is out, as migrations do the work then.
     *
     * @return False if the database was made before the chamber flag, which the log tells
     */
    private static boolean chamberFlagExists(final Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT chamber FROM eds_circles WHERE 1 = 0");
            return true;
        } catch (SQLException e) {
            LOGGER.error("The database was made before the chamber flag of eds_circles: create it anew (RUNNING.md). {}", e.getMessage());
            return false;
        }
    }

    /**
     * The start-up probe of the seal of the key rows, as {@link #chamberFlagExists}: a development
     * database made before {@code eds_keys} had a seal is created anew, as the reseal mode needs the column to seal
     * the rows. It goes with the other probe when 2.0 is out.
     *
     * @return False if the database was made before the seal of the key rows, which the log tells
     */
    private static boolean keySealExists(final Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT row_mac FROM eds_keys WHERE 1 = 0");
            return true;
        } catch (SQLException e) {
            LOGGER.error("The database was made before the seal of eds_keys: create it anew (RUNNING.md). {}",
                    e.getMessage());
            return false;
        }
    }

    /**
     * The start-up probe of the object count of the storage rows, as {@link #chamberFlagExists}: a development
     * database made before {@code eds_circle_storage} counted objects is created anew, as nothing recounts them. It goes
     * with the other probes when 2.0 is out.
     *
     * @return False if the database was made before the object count, which the log tells
     */
    private static boolean objectCountExists(final Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT object_count FROM eds_circle_storage WHERE 1 = 0");
            return true;
        } catch (SQLException e) {
            LOGGER.error("The database was made before the object count of eds_circle_storage: create it anew (RUNNING.md). {}",
                    e.getMessage());
            return false;
        }
    }

    /**
     * Compares the names of the tables, constraints and indexes with the schema script.
     *
     * @return False if the database lacks some, which the log names
     */
    private static boolean complete(final Connection connection) throws SQLException, IOException {
        final Set<String> missing = missingObjects(connection);
        if (!missing.isEmpty()) {
            LOGGER.error("The database lacks {} of the tables, constraints and indexes of the EDS schema: {}. If it is new, and nothing was ever stored in it, its first "
                    + "creation was cut: delete it and create it anew. If it was restored, the restore was cut or had errors: "
                    + "restore the whole backup into an empty database. If it was in use, somebody removed them: don't restore, which would lose the newer data, "
                    + "but make them again as eds-schema.sql does. See \"Restore\" in RUNNING.md.", missing.size(), missing);
        }
        return missing.isEmpty();
    }

    private static Set<String> missingObjects(final Connection connection) throws SQLException, IOException {
        final boolean postgresql = POSTGRESQL.equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
        final Set<String> missing = scriptNames();
        try (Statement statement = connection.createStatement();
             ResultSet found = statement.executeQuery(postgresql ? NAMES_IN_POSTGRESQL : NAMES_IN_H2)) {
            while (found.next()) {
                missing.remove(found.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        return missing;
    }

    /**
     * The names of the tables, constraints and indexes which the schema script makes.
     *
     * @return The names in lower case, sorted
     */
    static Set<String> scriptNames() throws IOException {
        final Set<String> names = new TreeSet<>();
        for (final String statement : SqlScript.split(readSchema())) {
            final Matcher named = NAMED.matcher(statement);
            while (named.find()) {
                names.add(named.group(1).toLowerCase(Locale.ROOT));
            }
        }

        return names;
    }

    /**
     * Brings the schema to the version of this EDS. The version is read
     * first without a lock, which is all that is needed when it is the
     * current one, as it is at nearly every start.
     *
     * @return False if the database can't be used, as its version is older
     *         than the first supported one, or newer than this EDS knows
     */
    private boolean upgrade(final Connection connection) throws SQLException {
        final int found = schemaVersion(connection);
        final int current = migrations.currentVersion();
        boolean usable = true;

        if (found == 0 || found == current) {
            // No version at all is refused by the StartupBean, which reads it too.
            LOGGER.debug("The EDS schema has the version {}.", found);
        } else if (found > current) {
            LOGGER.error("The database has the schema version {}, which is newer than the version {} this EDS knows. "
                    + "Start the newer EDS which made it; a database is never taken back to an older version, "
                    + "restore the backup made before the upgrade for that.", found, current);
            usable = false;
        } else if (found < migrations.firstVersion()) {
            LOGGER.error("The database has the schema version {}, from a development build before EDS 2.0, and the oldest version "
                    + "that can be upgraded is {}. There is no upgrade from it: create the database anew.", found, migrations.firstVersion());
            usable = false;
        } else {
            migrate(connection);
        }

        return usable;
    }

    /**
     * Runs the upgrades from the version of the database to the current
     * one, in one transaction which holds the lock of the schema. The version
     * is read again once the lock is held, as another instance which got the
     * lock first has upgraded the database then, and nothing is left to do.
     * The upgrades and the rows of their versions are committed together, or
     * not at all, where the database can undo a change of the schema.
     */
    private void migrate(final Connection connection) throws SQLException {
        try (LocalTransaction transaction = LocalTransaction.begin(connection); Statement statement = connection.createStatement()) {
            if (POSTGRESQL.equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
                statement.execute(SCHEMA_LOCK);
            }
            final int found = schemaVersion(connection);
            for (final SchemaMigrations.Migration migration : migrations.from(found)) {
                LOGGER.info("Upgrading the EDS schema from the version {} to {}: {}", migration.from(), migration.to(), migration.description());
                migration.step().run(connection);
                recordVersion(connection, migration);
            }
            transaction.commit();
            LOGGER.info("The EDS schema has the version {}.", migrations.currentVersion());
        } catch (SQLException | RuntimeException e) {
            // A failure of the rollback was added to the one which ended the upgrade.
            final String undone = (e.getSuppressed().length == 0) ? "is undone as far as the database can" : "undoing it failed as well";
            throw new SQLException("The upgrade of the EDS schema failed, and " + undone + ": " + e.getMessage(), e);
        }
    }

    private static void recordVersion(final Connection connection, final SchemaMigrations.Migration migration) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO eds_versions (schema_version, eds_version) VALUES (?, ?)")) {
            statement.setInt(1, migration.to());
            statement.setString(2, migration.edsVersion());
            statement.executeUpdate();
        }
    }

    /**
     * The schema version in force: that of the row of the version table with
     * the highest ID, as the StartupBean reads it.
     *
     * @return The version, or 0 if the table has no row
     */
    private static int schemaVersion(final Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT schema_version FROM " + VERSION_TABLE + " ORDER BY id DESC")) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    /**
     * Databases differ in how they store unquoted identifiers (PostgreSQL in
     * lower case, H2 in upper case), so the metadata is asked for both. Only
     * the Connection's current schema counts, where the tables are created;
     * EDS tables in another schema of the same database are not this EDS.
     */
    private static boolean tableExists(final DatabaseMetaData metaData, final String table) throws SQLException {
        final String schema = metaData.getConnection().getSchema();
        for (final String name : List.of(table.toLowerCase(Locale.ROOT), table.toUpperCase(Locale.ROOT))) {
            try (ResultSet tables = metaData.getTables(null, schema, name, new String[] { "TABLE" })) {
                if (tables.next()) {
                    return true;
                }
            }
        }

        return false;
    }

    private static String readSchema() throws IOException {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = SchemaManager.class.getClassLoader();
        }

        try (InputStream stream = loader.getResourceAsStream(SCHEMA_SCRIPT)) {
            if (stream == null) {
                throw new IOException("The EDS schema script " + SCHEMA_SCRIPT + " is missing.");
            }

            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
