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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/**
 * <p>Every foreign key of the schema has an index which starts with its
 * columns. PostgreSQL doesn't create one for a foreign key, H2 does, so a
 * missing index only shows on PostgreSQL, and only when a table is large: a
 * delete which cascades reads the whole child table for each row it removes.
 * A load test found it, when a Circle with 19,441 Objects
 * took 205 seconds to delete (2 seconds with the index).</p>
 *
 * <p>The column name_lower, which a lookup reads alone, has an index which
 * starts with it in every table which has it.</p>
 *
 * <p>And what the start of a stone compares a database with is what the script
 * makes: every table and constraint has a name which the {@link SchemaManager}
 * reads from the script. {@code PostgresSchemaTest} asks the catalogue of
 * PostgreSQL the same, with the indexes.</p>
 *
 * <p>The first two tests read the script itself, so they need no PostgreSQL;
 * the others make an H2 database with it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SchemaIndexTest {

    private static final Pattern CREATE_TABLE = Pattern.compile("^CREATE TABLE (\\w+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CREATE_INDEX = Pattern.compile("^CREATE (?:UNIQUE )?INDEX \\w+ ON (\\w+) \\(([^)]+)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern INDEX_NAME = Pattern.compile("^CREATE (?:UNIQUE )?INDEX\\s+(\\w+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOREIGN_KEY = Pattern.compile("CONSTRAINT (\\w+)\\s+FOREIGN KEY \\(([^)]+)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_LOWER_COLUMN = Pattern.compile("[(,]\\s*name_lower\\s+\\w");
    private static final Pattern INDEXED = Pattern.compile("(?:PRIMARY KEY|UNIQUE) \\(([^)]+)\\)", Pattern.CASE_INSENSITIVE);

    @Test
    void testEveryForeignKeyHasAnIndex() throws IOException {
        final Map<String, List<String>> foreignKeys = new HashMap<>();
        final Map<String, String> foreignKeyTables = new HashMap<>();

        for (final String statement : SqlScript.split(readSchema())) {
            final String flat = statement.replaceAll("\\s+", " ").trim();
            final Matcher table = CREATE_TABLE.matcher(flat);
            if (table.find()) {
                final String name = table.group(1).toLowerCase(Locale.ROOT);
                final Matcher foreignKey = FOREIGN_KEY.matcher(flat);
                while (foreignKey.find()) {
                    foreignKeys.put(foreignKey.group(1), columns(foreignKey.group(2)));
                    foreignKeyTables.put(foreignKey.group(1), name);
                }
            }
        }
        final Map<String, List<List<String>>> indexes = readIndexes();

        assertTrue(foreignKeys.size() >= 16, "The script should have its foreign keys, found " + foreignKeys.size());
        final List<String> missing = new ArrayList<>();
        foreignKeys.forEach((constraint, columns) -> {
            final String table = foreignKeyTables.get(constraint);
            final boolean covered = indexes.getOrDefault(table, List.of()).stream()
                    .anyMatch(index -> index.size() >= columns.size() && index.subList(0, columns.size()).equals(columns));
            if (!covered) {
                missing.add(constraint + " on " + table + columns);
            }
        });
        assertEquals(List.of(), missing, "Foreign keys without an index which starts with their columns");
    }

    @Test
    void testEveryTableWithANameLowerHasAnIndexWhichStartsWithIt() throws IOException {
        final Map<String, List<List<String>>> indexes = readIndexes();
        final List<String> tables = new ArrayList<>();
        final List<String> missing = new ArrayList<>();

        for (final String statement : SqlScript.split(readSchema())) {
            final String flat = statement.replaceAll("\\s+", " ").trim();
            final Matcher table = CREATE_TABLE.matcher(flat);
            if (table.find() && NAME_LOWER_COLUMN.matcher(flat).find()) {
                final String name = table.group(1).toLowerCase(Locale.ROOT);
                tables.add(name);
                final boolean covered = indexes.getOrDefault(name, List.of()).stream()
                        .anyMatch(index -> "name_lower".equals(index.get(0)));
                if (!covered) {
                    missing.add(name);
                }
            }
        }

        assertTrue(tables.size() >= 3, "The script should have its tables with a name_lower, found " + tables.size());
        assertEquals(List.of(), missing, "Tables with a name_lower and no index which starts with it");
    }

    @Test
    void testTheNameIndexOfAMetadataRowIsInTheDatabaseOfH2() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("schema_index_h2");
        StoreTestDatabases.freshSchema(database);

        try (Connection connection = database.getConnection()) {
            final Map<String, Map<Integer, String>> indexes = new HashMap<>();
            final DatabaseMetaData metaData = connection.getMetaData();
            try (ResultSet rows = metaData.getIndexInfo(null, null, "EDS_METADATA", false, false)) {
                while (rows.next()) {
                    final String index = rows.getString("INDEX_NAME");
                    if (index != null) {
                        indexes.computeIfAbsent(index, k -> new TreeMap<>())
                                .put(rows.getInt("ORDINAL_POSITION"), rows.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                    }
                }
            }
            final boolean found = indexes.values().stream()
                    .map(index -> List.copyOf(index.values()))
                    .anyMatch(index -> index.size() >= 2 && "name_lower".equals(index.get(0)) && "id".equals(index.get(1)));
            assertTrue(found, "eds_metadata should have an index on (name_lower, id), found " + indexes);
        }
    }

    @Test
    void testTheNamesOfTheScriptAreTheTablesAndConstraintsOfTheDatabaseOfH2() throws SQLException, IOException {
        final DataSource database = StoreTestDatabases.h2("schema_names_h2");
        StoreTestDatabases.freshSchema(database);

        final Set<String> made = new TreeSet<>();
        try (Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT table_name FROM information_schema.tables WHERE table_schema = 'PUBLIC' "
                     + "UNION SELECT constraint_name FROM information_schema.table_constraints WHERE table_schema = 'PUBLIC'");
             ResultSet names = statement.executeQuery()) {
            while (names.next()) {
                made.add(names.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        for (final String statement : SqlScript.split(readSchema())) {
            // H2 makes indexes of its own for the constraints, so those of the script are counted by their statements.
            final Matcher index = INDEX_NAME.matcher(statement);
            if (index.find()) {
                made.add(index.group(1).toLowerCase(Locale.ROOT));
            }
        }

        assertEquals(made, SchemaManager.scriptNames());
    }

    private static Map<String, List<List<String>>> readIndexes() throws IOException {
        final Map<String, List<List<String>>> indexes = new HashMap<>();

        for (final String statement : SqlScript.split(readSchema())) {
            final String flat = statement.replaceAll("\\s+", " ").trim();
            final Matcher table = CREATE_TABLE.matcher(flat);
            final Matcher index = CREATE_INDEX.matcher(flat);
            if (table.find()) {
                final String name = table.group(1).toLowerCase(Locale.ROOT);
                final Matcher indexed = INDEXED.matcher(flat);
                while (indexed.find()) {
                    indexes.computeIfAbsent(name, k -> new ArrayList<>()).add(columns(indexed.group(1)));
                }
            } else if (index.find()) {
                indexes.computeIfAbsent(index.group(1).toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(columns(index.group(2)));
            }
        }

        return indexes;
    }

    private static List<String> columns(final String list) {
        final List<String> columns = new ArrayList<>();
        for (final String column : list.split(",")) {
            columns.add(column.trim().toLowerCase(Locale.ROOT));
        }
        return columns;
    }

    private static String readSchema() throws IOException {
        try (InputStream stream = SchemaIndexTest.class.getClassLoader().getResourceAsStream("META-INF/eds-schema.sql")) {
            assertNotNull(stream, "The schema script must be on the class path");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
