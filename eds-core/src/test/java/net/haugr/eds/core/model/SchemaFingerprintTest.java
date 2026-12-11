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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * <p>The schema script may not change without a migration. The script of the
 * schema version of this EDS is kept in canonical form in a golden file of the
 * test resources (comments and white space are left out, so reformatting does
 * not fail the test), and the test fails when the script differs from it. A
 * change of the schema is made together with a migration from the version
 * before ({@link SchemaMigrations}), the new version number, and the new golden
 * file, in one change; while EDS 2.0 is being made, with no migration, only the
 * golden file is made anew.</p>
 *
 * <p>The golden file is made anew with {@code -Deds.schema.golden.update=true},
 * as the contract of the API is.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SchemaFingerprintTest {

    private static final String UPDATE = "eds.schema.golden.update";
    private static final Pattern VERSION_ROW = Pattern.compile("INSERT INTO eds_versions\\(schema_version,\\s*eds_version\\)\\s*VALUES\\((\\d+),", Pattern.CASE_INSENSITIVE);

    @Test
    void testTheSchemaScriptIsTheOneOfTheGoldenFile() throws IOException {
        final Path golden = goldenFile();
        final String canonical = canonical(readSchema());

        if (Boolean.getBoolean(UPDATE)) {
            Files.createDirectories(Objects.requireNonNull(golden.getParent()));
            Files.writeString(golden, canonical, StandardCharsets.UTF_8);
            return;
        }

        assertTrue(Files.exists(golden), "The golden file " + golden + " of the schema version " + SchemaMigrations.CURRENT_VERSION
                + " is missing; make it with -D" + UPDATE + "=true.");
        final List<String> expected = Files.readAllLines(golden, StandardCharsets.UTF_8);
        final List<String> actual = canonical.lines().toList();
        assertEquals(expected, actual, "The schema script eds-schema.sql differs from the golden file " + golden.getFileName()
                + " of the schema version " + SchemaMigrations.CURRENT_VERSION + ". Add a migration for the change (SchemaMigrations, with the new schema version)"
                + " AND update the golden file together, with -D" + UPDATE + "=true; see PLAN.md, \"The schema and its migrations\".");
    }

    /** The script creates the schema version the code expects, so a database made by it needs no upgrade. */
    @Test
    void testTheScriptCreatesTheCurrentSchemaVersion() throws IOException {
        final Matcher row = VERSION_ROW.matcher(canonical(readSchema()));

        assertTrue(row.find(), "The script registers its schema version.");
        assertEquals(SchemaMigrations.CURRENT_VERSION, Integer.parseInt(row.group(1)));
        assertTrue(SchemaMigrations.CURRENT_VERSION >= SchemaMigrations.FIRST_VERSION);
    }

    /** Reformatting is not a change: the canonical form leaves out comments and white space. */
    @Test
    void testCanonicalFormIgnoresCommentsAndWhiteSpace() {
        final String plain = "CREATE TABLE t (id INTEGER NOT NULL, name VARCHAR(5));";
        final String reformatted = "-- a comment\nCREATE   TABLE t (\n    id   INTEGER NOT NULL,   /* inline */\n    name VARCHAR( 5 )\n);\n\n-- the end";

        assertEquals(canonical(plain), canonical(reformatted));
        assertEquals("CREATE TABLE t(id INTEGER NOT NULL,\nname VARCHAR(5));\n", canonical(plain));
        assertNotEquals(canonical(plain), canonical("CREATE TABLE t (id INTEGER NOT NULL, name VARCHAR(6));"));
    }

    private static Path goldenFile() {
        return Path.of("src", "test", "resources", "schema", "eds-schema-v" + SchemaMigrations.CURRENT_VERSION + ".golden.sql");
    }

    /**
     * The statements of the script: without comments, the white space between
     * words as one space, and none around brackets and commas, with a line
     * after each comma so a change shows as a line of the golden file.
     */
    static String canonical(final String script) {
        final StringBuilder canonical = new StringBuilder();
        for (final String statement : SqlScript.split(script)) {
            canonical.append(statement.replaceAll("\\s+", " ").replaceAll(" ?([(),]) ?", "$1").replace(",", ",\n").strip()).append(";\n");
        }

        return canonical.toString();
    }

    private static String readSchema() throws IOException {
        try (InputStream stream = SchemaFingerprintTest.class.getClassLoader().getResourceAsStream("META-INF/eds-schema.sql")) {
            assertNotNull(stream, "The schema script must be on the class path");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
