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

import jakarta.persistence.Column;
import jakarta.persistence.Table;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.hibernate.annotations.DynamicUpdate;
import org.junit.jupiter.api.Test;

/**
 * <p>Whoever refers to a row holds it on PostgreSQL, and only a change of a
 * column of a unique constraint waits for that. PostgreSQL takes such a column
 * for changed too when it is written with its own value and the stored one is
 * compressed or moved out of the row, which happens once a row has about 2,000
 * bytes. So an entity whose row others hold, whose row can get that long, and
 * which has a text in a unique constraint, writes its changed columns only
 * ({@code @DynamicUpdate}), or never updates the text ({@code updatable = false}).
 * Read from the schema script and the entities, so a new table or column is
 * found by the build.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class KeyColumnUpdateGuardTest extends DatabaseSetup {

    /** The bytes of text from which on PostgreSQL may compress a row, with some room for the other columns. */
    private static final int LONG_ROW = 1900;
    private static final int BYTES_OF_A_CHARACTER = 4;
    private static final Pattern CREATE_TABLE = Pattern.compile("^CREATE TABLE (\\w+)");
    private static final Pattern REFERS_TO = Pattern.compile("REFERENCES (\\w+)");
    private static final Pattern BOUNDED = Pattern.compile("[(,] ?\\w+ VARCHAR\\((\\d+)\\)");
    private static final Pattern UNBOUNDED = Pattern.compile("[(,] ?\\w+ (?:TEXT|BYTEA)\\b");
    private static final Pattern UNIQUE = Pattern.compile("UNIQUE \\(([^)]+)\\)");

    @Test
    void testAnEntityWhoseKeyColumnsMayBeCompressedWritesTheChangedColumnsOnly() throws IOException {
        final List<String> tables = tables();
        final Set<String> held = new HashSet<>(Set.of("eds_trustees"));
        for (final String table : tables) {
            REFERS_TO.matcher(table).results().map(match -> match.group(1)).forEach(held::add);
        }

        final Set<String> withUpdatedTexts = new TreeSet<>();
        final Set<String> withFixedTexts = new TreeSet<>();
        final Set<String> writingEveryColumn = new TreeSet<>();
        for (final String table : tables) {
            final Class<?> entity = entityOf(nameOf(table));
            if (held.contains(nameOf(table)) && mayBeLong(table) && (entity != null)) {
                final List<Field> texts = keyTexts(table, entity);
                if (texts.stream().anyMatch(field -> field.getAnnotation(Column.class).updatable())) {
                    withUpdatedTexts.add(entity.getSimpleName());
                    if (!entity.isAnnotationPresent(DynamicUpdate.class)) {
                        writingEveryColumn.add(entity.getSimpleName());
                    }
                } else if (!texts.isEmpty()) {
                    withFixedTexts.add(entity.getSimpleName());
                }
            }
        }

        // The rule finds what it is about, and nothing else.
        assertEquals(Set.of("CircleEntity", "MemberEntity", "MetadataEntity"), withUpdatedTexts);
        assertEquals(Set.of("FeatureEntity"), withFixedTexts);
        assertEquals(Set.of(), writingEveryColumn, "Entities which write a text of a unique constraint with its own value: they need @DynamicUpdate");
    }

    /** The statements which make the tables, each on one line. */
    private static List<String> tables() throws IOException {
        try (InputStream stream = Objects.requireNonNull(KeyColumnUpdateGuardTest.class.getResourceAsStream("/META-INF/eds-schema.sql"), "The schema script is missing.")) {
            return SqlScript.split(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).stream()
                    .map(statement -> statement.replaceAll("\\s+", " ").trim())
                    .filter(statement -> CREATE_TABLE.matcher(statement).find()).toList();
        }
    }

    private static String nameOf(final String table) {
        final Matcher matcher = CREATE_TABLE.matcher(table);

        return matcher.find() ? matcher.group(1) : "";
    }

    private static boolean mayBeLong(final String table) {
        return UNBOUNDED.matcher(table).find()
                || (BOUNDED.matcher(table).results().mapToInt(match -> Integer.parseInt(match.group(1))).sum() * BYTES_OF_A_CHARACTER > LONG_ROW);
    }

    /** The entity of the table, or null for a table which has none. */
    private Class<?> entityOf(final String table) {
        Class<?> found = null;
        for (final var type : entityManager.getMetamodel().getEntities()) {
            if (table.equals(type.getJavaType().getAnnotation(Table.class).name())) {
                found = type.getJavaType();
            }
        }

        return found;
    }

    /** The fields of type String of the columns which are in a unique constraint; the names of an enum are too short to be compressed. */
    private static List<Field> keyTexts(final String table, final Class<?> entity) {
        final Set<String> unique = UNIQUE.matcher(table).results()
                .flatMap(match -> Arrays.stream(match.group(1).split(","))).map(String::trim).collect(Collectors.toSet());
        final List<Field> texts = new ArrayList<>();
        for (Class<?> type = entity; type != null; type = type.getSuperclass()) {
            for (final Field field : type.getDeclaredFields()) {
                final Column column = field.getAnnotation(Column.class);
                if ((column != null) && (field.getType() == String.class) && unique.contains(column.name())) {
                    texts.add(field);
                }
            }
        }

        return texts;
    }
}
