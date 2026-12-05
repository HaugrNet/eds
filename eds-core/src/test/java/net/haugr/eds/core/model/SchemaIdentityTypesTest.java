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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/**
 * <p>An identity is 64 bit: every primary key made by the database, and every
 * column which holds one, is BIGINT, so a database which has made more than
 * two billion rows doesn't stop, and no id is narrowed on its way. The test
 * reads the types from the database which the schema script made, on H2 in
 * every build and on PostgreSQL where a test database is given.</p>
 *
 * <p>The schema has 16 tables with an identity key, and 22 columns which
 * refer to one; the counts are asserted, so a rename can't make the test
 * pass without looking at anything. The columns {@code external_id} are
 * text, and are no identities.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SchemaIdentityTypesTest {

    private static final int IDENTITY_KEYS = 16;
    private static final int ID_COLUMNS = 38;
    private static final String COLUMNS = "SELECT table_name, column_name, data_type, is_identity FROM information_schema.columns "
            + "WHERE table_schema = CURRENT_SCHEMA AND LOWER(table_name) LIKE 'eds%'";
    private static final String SEQUENCES = "SELECT COUNT(*) FROM pg_sequence s JOIN pg_class c ON c.oid = s.seqrelid "
            + "JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = CURRENT_SCHEMA AND s.seqtypid = 'bigint'::regtype";
    private static final String OTHER_SEQUENCES = "SELECT COUNT(*) FROM pg_sequence s JOIN pg_class c ON c.oid = s.seqrelid "
            + "JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = CURRENT_SCHEMA AND s.seqtypid <> 'bigint'::regtype";

    @Test
    void testEveryIdentityAndEveryColumnWhichHoldsOneIsBigintOnH2() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("identity_types");
        StoreTestDatabases.freshSchema(database);

        assertAllIdentitiesAreBigint(database);
    }

    @Test
    void testEveryIdentityAndEveryColumnWhichHoldsOneIsBigintOnPostgresql() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_schema_identity_types");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);

        assertAllIdentitiesAreBigint(database);
        // The sequence of an identity column has the type of the column; with an INTEGER column it ends at 2147483647.
        assertEquals(IDENTITY_KEYS, count(database, true));
        assertEquals(0, count(database, false));
    }

    private static void assertAllIdentitiesAreBigint(final DataSource database) throws SQLException {
        final List<String> idColumns = new ArrayList<>();
        final List<String> identities = new ArrayList<>();
        final List<String> wrong = new ArrayList<>();
        try (Connection connection = database.getConnection(); PreparedStatement statement = connection.prepareStatement(COLUMNS);
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                final String name = result.getString("column_name").toLowerCase(Locale.ROOT);
                final String where = result.getString("table_name").toLowerCase(Locale.ROOT) + '.' + name;
                final boolean bigint = "bigint".equalsIgnoreCase(result.getString("data_type"));
                final boolean identity = "YES".equalsIgnoreCase(result.getString("is_identity"));
                final boolean holdsAnId = "id".equals(name) || (name.endsWith("_id") && !"external_id".equals(name));
                if (holdsAnId) {
                    idColumns.add(where);
                }
                if (identity) {
                    identities.add(where);
                }
                if ((holdsAnId || identity) && !bigint) {
                    wrong.add(where + " is " + result.getString("data_type"));
                }
            }
        }

        assertEquals(ID_COLUMNS, idColumns.size(), idColumns.toString());
        assertEquals(IDENTITY_KEYS, identities.size(), identities.toString());
        assertTrue(wrong.isEmpty(), "Not BIGINT: " + wrong);
    }

    /** The number of the sequences which are BIGINT, or of those which are not. */
    private static long count(final DataSource database, final boolean bigint) throws SQLException {
        try (Connection connection = database.getConnection(); PreparedStatement statement = connection.prepareStatement(bigint ? SEQUENCES : OTHER_SEQUENCES);
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                fail("No count of the sequences");
            }
            return result.getLong(1);
        }
    }
}
