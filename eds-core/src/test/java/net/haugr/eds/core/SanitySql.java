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

/**
 * <p>The statements of the tests of the sanity check with a store which can't
 * be read, a closed set of constants: no helper of these tests takes SQL text,
 * and the ids are parameters ({@code ?}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
enum SanitySql {
    DELETE_ALL_DATA, COUNT_STILL_DUE, COUNT_CHECKED, COUNT_OK, COUNT_FAILED,
    KEEP_FIRST_PARTS, DELETE_FIRST_PARTS, PUT_FIRST_PART_BACK, DROP_KEPT_PARTS, CHECK_FAILED_AGAIN,
    H2_BROKEN_PART, H2_HIDE_PARTS, H2_VIEW_WITH_BROKEN_PARTS, H2_DROP_VIEW, H2_SHOW_PARTS,
    POSTGRESQL_CHECKPOINT, POSTGRESQL_DAMAGE_LAST_PAGE, POSTGRESQL_REINDEX_PARTS;

    /** @return The SQL of this statement */
    String text() {
        return switch (this) {
            case DELETE_ALL_DATA -> "DELETE FROM eds_data";
            case COUNT_STILL_DUE -> "SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'OK' AND sanity_checked < TIMESTAMP '2002-01-01 00:00:00' AND id = ?";
            case COUNT_CHECKED -> "SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'OK' AND sanity_checked > TIMESTAMP '2002-01-01 00:00:00'";
            case COUNT_OK -> "SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'OK' AND id = ?";
            case COUNT_FAILED -> "SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'FAILED' AND id = ?";
            case KEEP_FIRST_PARTS -> "CREATE TABLE kept_part AS SELECT * FROM eds_data_parts WHERE part_offset = 0";
            case DELETE_FIRST_PARTS -> "DELETE FROM eds_data_parts WHERE part_offset = 0";
            case PUT_FIRST_PART_BACK -> "INSERT INTO eds_data_parts SELECT * FROM kept_part WHERE data_id = ?";
            case DROP_KEPT_PARTS -> "DROP TABLE kept_part";
            // The statement which RUNNING.md tells; the test compares the two.
            case CHECK_FAILED_AGAIN -> "UPDATE eds_data SET sanity_status = 'OK', sanity_checked = '1970-01-01' WHERE sanity_status = 'FAILED'";
            case H2_BROKEN_PART -> "CREATE ALIAS IF NOT EXISTS broken_part FOR 'net.haugr.eds.core.SanityBrokenStoreH2Test.brokenPart'";
            case H2_HIDE_PARTS -> "ALTER TABLE eds_data_parts RENAME TO sound_parts";
            // The Data Object which was added last has the highest id.
            case H2_VIEW_WITH_BROKEN_PARTS -> "CREATE VIEW eds_data_parts AS SELECT data_id, part_offset, part_length, "
                    + "CASE WHEN data_id = (SELECT MAX(id) FROM eds_data) THEN broken_part() ELSE part END AS part FROM sound_parts";
            case H2_DROP_VIEW -> "DROP VIEW eds_data_parts";
            case H2_SHOW_PARTS -> "ALTER TABLE sound_parts RENAME TO eds_data_parts";
            case POSTGRESQL_CHECKPOINT -> "CHECKPOINT";
            // The index which finds the pieces of large values; with more than 4 pages, the last one belongs to the last value alone.
            case POSTGRESQL_DAMAGE_LAST_PAGE -> """
                    DO $$
                    DECLARE
                        pieces regclass;
                        pages bigint;
                    BEGIN
                        SELECT i.indexrelid INTO STRICT pieces FROM pg_class c JOIN pg_index i ON i.indrelid = c.reltoastrelid WHERE c.oid = 'eds_data_parts'::regclass;
                        pages := pg_relation_size(pieces) / 8192;
                        IF pages <= 4 THEN
                            RAISE EXCEPTION 'The index has no page of its own for the last value: % pages', pages;
                        END IF;
                        EXECUTE format('COPY (SELECT 1) TO PROGRAM %L', format(
                            'cat > /dev/null; head -c 8192 /dev/zero | tr "\\000" "\\377" | dd of=%s/%s bs=8192 seek=%s conv=notrunc',
                            current_setting('data_directory'), pg_relation_filepath(pieces), pages - 1));
                    END $$""";
            case POSTGRESQL_REINDEX_PARTS -> "REINDEX TABLE eds_data_parts";
        };
    }
}
