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
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.core.model.StoreTestDatabases;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

/**
 * <p>The sanity check and a really damaged page of an index of PostgreSQL: a
 * page of the index which finds the pieces of large values is overwritten in
 * the file of a running server, which is then restarted, as it has the sound
 * page in its memory, and {@code REINDEX} mends it. The server is
 * a container of this test alone, which it starts on the port after the one
 * of the test database and removes at its end; the other tests share theirs. It
 * runs only with a PostgreSQL test database ({@link StoreTestDatabases}), as
 * in -Pit, unless that is told to start no container.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityDamagedPagePostgresTest extends AbstractSanityBrokenStoreTest {

    private static final String LOGIN = "eds_it";
    private static final int PAGE_SIZE = 8192;

    private static final String SESSIONS = "eds-damaged-page";

    private static int port = 0;
    private static LockDatabase opened;

    @BeforeAll
    static void openDatabase() throws SQLException, IOException, InterruptedException {
        final String shared = StoreTestDatabases.postgresqlUrl();
        assumeTrue((shared != null) && !Boolean.parseBoolean(System.getenv("EDS_IT_PG_SKIP")), "No PostgreSQL container is to be started");
        port = URI.create(shared.replaceFirst("^jdbc:", "")).getPort() + 1;
        assertEquals(0, container("start"));
        open(LockDatabase.postgresql(url(), SESSIONS));
    }

    private static void open(final LockDatabase database) {
        opened = database;
        use(database);
    }

    private static String url() {
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + LOGIN + "?user=" + LOGIN + "&password=" + LOGIN + "&currentSchema=eds_damaged_page";
    }

    private static void restart() {
        opened.factory().close();
        assertEquals(0, assertDoesNotThrow(() -> container("restart")));
        open(LockDatabase.connectPostgresql(url(), SESSIONS));
    }

    @AfterAll
    static void removeContainer() throws IOException, InterruptedException {
        if (port > 0) {
            assertEquals(0, container("stop"));
        }
    }

    private static int container(final String what) throws IOException, InterruptedException {
        final Path output = Files.createDirectories(Path.of("target")).resolve("damaged-page-" + what + ".log");
        final ProcessBuilder builder = new ProcessBuilder("bash", "../accessories/test/postgres.sh", what).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("EDS_IT_PG_NAME", "eds-damaged-page-pg");
        builder.environment().put("EDS_IT_PG_PORT", String.valueOf(port));
        final Process process = builder.start();
        if (!process.waitFor(5, TimeUnit.MINUTES)) {
            process.destroy();
        }

        return process.waitFor();
    }

    @Override
    protected String lockTimeout() {
        return "SET LOCAL lock_timeout = 1000";
    }

    /** The last page of the index holds the pieces of the value which was written last, and of no other one. */
    @Override
    protected void breakTheLast(final long id) throws SQLException {
        final String index = text("SELECT i.indexrelid::regclass::text FROM pg_class c JOIN pg_index i ON i.indrelid = c.reltoastrelid WHERE c.oid = 'eds_data_parts'::regclass");
        final long pages = count("SELECT pg_relation_size('" + index + "') / " + PAGE_SIZE);
        assertTrue(pages > 4, "the index has pages of its own for the last value: " + pages);
        final String file = text("SELECT current_setting('data_directory') || '/' || pg_relation_filepath('" + index + "')");

        execute("CHECKPOINT");
        execute("COPY (SELECT 1) TO PROGRAM 'cat > /dev/null; head -c " + PAGE_SIZE + " /dev/zero | tr \"\\000\" \"\\377\" | dd of=" + file + " bs=" + PAGE_SIZE + " seek=" + (pages - 1) + " conv=notrunc'");
        restart();
    }

    @Override
    protected void mend() throws SQLException {
        execute("REINDEX TABLE eds_data_parts");
    }

    @Override
    protected String state() {
        return "XX001";
    }
}
