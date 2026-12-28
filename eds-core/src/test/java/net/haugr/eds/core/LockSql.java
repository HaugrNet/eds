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
 * <p>The statements of the lock order tests and the name race tests, a closed
 * set of constants: no helper of the tests takes SQL text, and the ids and
 * values are parameters ({@code ?}). A few statements differ between H2 and
 * PostgreSQL (the lock mode, the date, how sessions are counted and told to
 * give up on a lock); the rest is the same.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
enum LockSql {
    DUE_YESTERDAY, LOCK_CIRCLE, LOCK_DATA_KEY,
    COUNT_OWN_QUEUES, TRY_ONE_NUMBER, WRITE_MEMBER, SHARE_MEMBER,
    LOWER_TRUSTEE, OTHER_KEY_OF_TRUSTEE, RAISE_MEMBER, OTHER_KEYS_OF_MEMBER, COUNT_FAILED_LOGIN,
    LOCK_MEMBER, LOCK_DATA, PROBE_DATA,
    GIVE_UP_AFTER_3S, GIVE_UP_AFTER_10S, RESTART_CIRCLE_IDS_NAME_RACE,
    RESTART_CIRCLE_IDS_ROTATION, RESTART_CIRCLE_IDS_KEY_SEAL, RESTART_CIRCLE_IDS_CLAIM, RESTART_CIRCLE_IDS_FEATURE_RACE, RESTART_CIRCLE_IDS_CHAMBER_CONTENT,
    RESTART_CIRCLE_IDS_HELD_ROWS, RESTART_CIRCLE_IDS_HOLDS_UNDER_LOAD, COUNT_RACED, COUNT_RENAMED,
    COUNT_MOVED_UNDER_TARGET, COUNT_MOVED_IN_CIRCLE, DELETE_MOVED,
    COUNT_BOARD, COUNT_METADATA_NAMED, METADATA_ID,
    DELETE_METADATA, COUNT_CHILDREN, COUNT_DATA_OF_OBJECT,
    COUNT_DATA_OF_METADATA, COUNT_PARTS_OF_METADATA, COUNT_CHILDREN_OF_OBJECT,
    DELETE_DATA_OF_METADATA, COUNT_MEMBER3, COUNT_MEMBERS_NAMED, COUNT_MEMBERS_LOOKING_LIKE, COUNT_CIRCLES_LOOKING_LIKE,
    COUNT_CIRCLES_NAMED, COUNT_CIRCLE_NAMED, ROOT_OF_CIRCLE,
    STORED_BYTES_OF_EXTERNAL_CIRCLE, SUM_OF_PARTS_OF_CIRCLE, COUNT_CIRCLE_BY_ID,
    COUNT_DATA_BY_ID, CLEAR_PREVIOUS_KEY, COUNT_TRUSTEES_WITH_PREVIOUS_KEY, HOLD_KEY, METADATA_OF_DATA,
    COUNT_PARTS_OF_DATA, STORED_BYTES_OF_CIRCLE, FIRST_KEY,
    DELETE_DATA_OF_CIRCLE, DELETE_TRUSTEES_OF_CIRCLE, DELETE_CIRCLE,
    MEMBER_ID, DELETE_TRUSTEE_OF_MEMBER_NAMED, COUNT_TRUSTEES_OF_CIRCLE,
    DELETE_MEMBER, DELETE_METADATA_OF_CIRCLE, COUNT_MEMBER_BY_EXTERNAL_ID,
    SALT_OF_MEMBER, AVATAR_OF_MEMBER, ROLE_OF_MEMBER,
    EXTERNAL_KEY_OF_MEMBER, COUNT_TRUSTEES_OF_MEMBER, LAST_DATA_OF_CIRCLE,
    DELETE_DATA_BY_ID, DELETE_PARTS_OF_DATA, EXTERNAL_KEY_OF_CIRCLE,
    STORE_EXTERNAL_KEY_OF_CIRCLE, AVATAR_OF_CIRCLE, LOCK_STORAGE,
    SUM_OF_STORED_BYTES, SUM_OF_OBJECT_COUNT, BLOCKED_SESSIONS_NAMED, COUNT_ADMINISTRATORS_OF_CIRCLE, TRUST_LEVEL_OF_MEMBER_IN_CIRCLE,
    COUNT_DATA_OF_CIRCLE, COUNT_DATA_OFF_THE_ACTIVE_KEY, COUNT_KEYS_OF_CIRCLE, LOCK_METADATA, ADD_STORED_BYTES, DATA_ID_OF_METADATA, CURRENT_LOCK_TIMEOUT, DAMAGE_CHECKSUM, SANITY_STATUS_OF_DATA, SET_SANITY_STATUS,
    OLDEST_SESSION_OF_MEMBER, COUNT_SESSIONS_OF_MEMBER, DELETE_SESSION,
    DELETE_SESSIONS_OF_MEMBER,
    INSERT_KEY_ROW, CHANGE_ALGORITHM_OF_KEY, LOCK_TRUSTEE_OF_MEMBER1,
    INSERT_DATATYPE, DELETE_DATATYPE, CIRCLE_ROW;

    /** The databases the tests run on. */
    enum Dialect { H2, POSTGRESQL }

    /**
     * @param dialect The database
     * @return The SQL of this statement for the database
     */
    String text(final Dialect dialect) {
        return switch (dialect) {
            case H2 -> h2();
            case POSTGRESQL -> postgresql();
        };
    }

    private String h2() {
        return switch (this) {
            case DUE_YESTERDAY -> "UPDATE eds_circles SET rotate_circle_key_due = DATEADD('DAY', -1, CURRENT_TIMESTAMP) WHERE id = ?";
            case LOCK_CIRCLE -> "SELECT id FROM eds_circles WHERE id = ? FOR UPDATE";
            case LOCK_DATA_KEY -> "SELECT key_id FROM eds_data WHERE id = ? FOR UPDATE";
            case LOCK_DATA -> "SELECT id FROM eds_data WHERE id = ? FOR UPDATE";
            case LOCK_METADATA -> "SELECT id FROM eds_metadata WHERE id = ? FOR UPDATE";
            // H2 takes no key share for an insert which names the key: the row is locked as a whole.
            case HOLD_KEY -> "SELECT id FROM eds_keys WHERE id = ? FOR UPDATE";
            case LOCK_STORAGE -> "SELECT circle_id FROM eds_circle_storage WHERE circle_id = ? FOR UPDATE";
            // A database in memory of the test class alone: its sessions are the test's.
            case BLOCKED_SESSIONS_NAMED -> "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID IS NOT NULL AND CAST(? AS VARCHAR) IS NOT NULL";
            case CURRENT_LOCK_TIMEOUT -> "SELECT LOCK_TIMEOUT()";
            case GIVE_UP_AFTER_3S -> "SET LOCK_TIMEOUT 3000";
            case GIVE_UP_AFTER_10S -> "SET LOCK_TIMEOUT 10000";
            default -> common();
        };
    }

    private String postgresql() {
        return switch (this) {
            case DUE_YESTERDAY -> "UPDATE eds_circles SET rotate_circle_key_due = CURRENT_TIMESTAMP - INTERVAL '1 day' WHERE id = ?";
            case LOCK_CIRCLE -> "SELECT id FROM eds_circles WHERE id = ? FOR NO KEY UPDATE";
            case LOCK_DATA_KEY -> "SELECT key_id FROM eds_data WHERE id = ? FOR NO KEY UPDATE";
            case LOCK_DATA -> "SELECT id FROM eds_data WHERE id = ? FOR NO KEY UPDATE";
            // A native FOR UPDATE (CommonDao.lockMetadata), not what Hibernate takes.
            case LOCK_METADATA -> "SELECT id FROM eds_metadata WHERE id = ? FOR UPDATE";
            // What an insert of a row which names the key holds on the key row until it commits (a foreign key check).
            case HOLD_KEY -> "SELECT id FROM eds_keys WHERE id = ? FOR KEY SHARE";
            case LOCK_STORAGE -> "SELECT circle_id FROM eds_circle_storage WHERE circle_id = ? FOR NO KEY UPDATE";
            // The queues before rows (Turnstile) which the transaction has passed: the advisory locks with two numbers.
            case COUNT_OWN_QUEUES -> "SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' AND objsubid = 2 AND pid = pg_backend_pid()";
            // The one number with the same bits as the two of the queue of a Member (turnstile-guard.sql has eds_space).
            case TRY_ONE_NUMBER -> "SELECT pg_try_advisory_xact_lock((eds_space(1162104130)::BIGINT << 32) | CAST(? AS BIGINT))";
            case BLOCKED_SESSIONS_NAMED -> "SELECT COUNT(*) FROM pg_stat_activity WHERE application_name = ? AND wait_event_type = 'Lock'";
            // In milliseconds, as H2 tells it: the setting is read in its own unit.
            case CURRENT_LOCK_TIMEOUT -> "SELECT CAST(setting AS BIGINT) FROM pg_settings WHERE name = 'lock_timeout'";
            case GIVE_UP_AFTER_3S -> "SELECT set_config('lock_timeout', '3000', false)";
            case GIVE_UP_AFTER_10S -> "SELECT set_config('lock_timeout', '10000', false)";
            // One range for each test class and database: the classes of both databases may share a JVM, and a rotation offered is kept by the Circle's ID there.
            case RESTART_CIRCLE_IDS_NAME_RACE -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4346967297";
            case RESTART_CIRCLE_IDS_ROTATION -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4345967297";
            case RESTART_CIRCLE_IDS_KEY_SEAL -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4356967297";
            case RESTART_CIRCLE_IDS_CLAIM -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4348967297";
            case RESTART_CIRCLE_IDS_FEATURE_RACE -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4350967297";
            case RESTART_CIRCLE_IDS_CHAMBER_CONTENT -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4354967297";
            case RESTART_CIRCLE_IDS_HELD_ROWS -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4358967297";
            case RESTART_CIRCLE_IDS_HOLDS_UNDER_LOAD -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4360967297";
            default -> common();
        };
    }

    private String common() {
        return switch (this) {
            // Every restart is above 2^32 (4294967296), so the ids of the tests need 64 bit; one range for each test class, as the rotations offered are kept by the Circle's ID in the JVM.
            case RESTART_CIRCLE_IDS_NAME_RACE -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4296967297";
            case RESTART_CIRCLE_IDS_ROTATION -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4295967297";
            case RESTART_CIRCLE_IDS_KEY_SEAL -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4306967297";
            case RESTART_CIRCLE_IDS_CLAIM -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4298967297";
            case RESTART_CIRCLE_IDS_FEATURE_RACE -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4300967297";
            case RESTART_CIRCLE_IDS_CHAMBER_CONTENT -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4304967297";
            case WRITE_MEMBER -> "UPDATE eds_members SET altered = altered WHERE id = ?";
            case SHARE_MEMBER -> "SELECT id FROM eds_members WHERE id = ? FOR SHARE";
            case LOWER_TRUSTEE -> "UPDATE eds_trustees SET trust_level = 'READ' WHERE id = ?";
            case OTHER_KEY_OF_TRUSTEE -> "UPDATE eds_trustees SET key_id = (SELECT MIN(id) FROM eds_keys) WHERE id = ?";
            case RAISE_MEMBER -> "UPDATE eds_members SET member_role = 'ADMIN' WHERE id = ?";
            case OTHER_KEYS_OF_MEMBER -> "UPDATE eds_members SET public_key = 'other keys' WHERE id = ?";
            case COUNT_FAILED_LOGIN -> "UPDATE eds_members SET failed_logins = 1 WHERE id = ?";
            case DAMAGE_CHECKSUM -> "UPDATE eds_data SET checksum = 'damaged' WHERE id = ?";
            case SANITY_STATUS_OF_DATA -> "SELECT sanity_status FROM eds_data WHERE id = ?";
            case SET_SANITY_STATUS -> "UPDATE eds_data SET sanity_status = ? WHERE id = ?";
            // Nothing comes back for a row which another transaction holds: what a probe asks, without waiting and without keeping the row.
            case PROBE_DATA -> "SELECT id FROM eds_data WHERE id = ? FOR UPDATE SKIP LOCKED";
            case COUNT_RACED -> "SELECT COUNT(*) FROM eds_metadata WHERE parent_id = ? AND name_lower = 'raced'";
            case COUNT_RENAMED -> "SELECT COUNT(*) FROM eds_metadata WHERE parent_id = ? AND name = 'Renamed'";
            case COUNT_MOVED_UNDER_TARGET -> "SELECT COUNT(*) FROM eds_metadata WHERE parent_id = ? AND name_lower = 'moved.txt'";
            case COUNT_MOVED_IN_CIRCLE -> "SELECT COUNT(*) FROM eds_metadata WHERE name = 'Moved.txt' AND circle_id = (SELECT id FROM eds_circles WHERE external_id = ?)";
            case DELETE_MOVED -> "DELETE FROM eds_metadata WHERE parent_id = ? AND name_lower = 'moved.txt'";
            case COUNT_BOARD -> "SELECT COUNT(*) FROM eds_metadata WHERE parent_id = ? AND name_lower = '.board'";
            case COUNT_METADATA_NAMED -> "SELECT COUNT(*) FROM eds_metadata WHERE parent_id = ? AND name_lower = ?";
            case METADATA_ID -> "SELECT id FROM eds_metadata WHERE external_id = ?";
            case DELETE_METADATA -> "DELETE FROM eds_metadata WHERE id = ?";
            case COUNT_CHILDREN -> "SELECT COUNT(*) FROM eds_metadata WHERE parent_id = ? AND id <> parent_id";
            case COUNT_DATA_OF_OBJECT -> "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.external_id = ?";
            case DATA_ID_OF_METADATA -> "SELECT id FROM eds_data WHERE metadata_id = ?";
            case COUNT_DATA_OF_METADATA -> "SELECT COUNT(*) FROM eds_data WHERE metadata_id = ?";
            case COUNT_PARTS_OF_METADATA -> "SELECT COUNT(*) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id WHERE d.metadata_id = ?";
            case COUNT_CHILDREN_OF_OBJECT -> "SELECT COUNT(*) FROM eds_metadata m JOIN eds_metadata p ON p.id = m.parent_id WHERE p.external_id = ? AND m.id <> p.id";
            case DELETE_DATA_OF_METADATA -> "DELETE FROM eds_data WHERE metadata_id = ?";
            case COUNT_MEMBER3 -> "SELECT COUNT(*) FROM eds_members WHERE name_lower = 'member3'";
            case COUNT_MEMBERS_NAMED -> "SELECT COUNT(*) FROM eds_members WHERE name_lower = ?";
            case COUNT_MEMBERS_LOOKING_LIKE -> "SELECT COUNT(*) FROM eds_members WHERE name_skeleton = ?";
            case COUNT_CIRCLES_LOOKING_LIKE -> "SELECT COUNT(*) FROM eds_circles WHERE name_skeleton = ?";
            case COUNT_CIRCLES_NAMED -> "SELECT COUNT(*) FROM eds_circles WHERE name_lower = ?";
            case COUNT_CIRCLE_NAMED -> "SELECT COUNT(*) FROM eds_circles WHERE external_id = ? AND name_lower = ?";
            case ROOT_OF_CIRCLE -> "SELECT m.id FROM eds_metadata m JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id = ? AND m.id = m.parent_id";
            case STORED_BYTES_OF_EXTERNAL_CIRCLE -> "SELECT s.stored_bytes FROM eds_circle_storage s JOIN eds_circles c ON c.id = s.circle_id WHERE c.external_id = ?";
            case SUM_OF_PARTS_OF_CIRCLE -> "SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id JOIN eds_metadata m ON m.id = d.metadata_id "
                    + "JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id = ?";
            case COUNT_CIRCLE_BY_ID -> "SELECT COUNT(*) FROM eds_circles WHERE id = ?";
            case COUNT_DATA_BY_ID -> "SELECT COUNT(*) FROM eds_data WHERE id = ?";
            case CLEAR_PREVIOUS_KEY -> "UPDATE eds_trustees SET previous_key_id = NULL WHERE circle_id = ?";
            case COUNT_TRUSTEES_WITH_PREVIOUS_KEY -> "SELECT COUNT(*) FROM eds_trustees WHERE circle_id = ? AND previous_key_id IS NOT NULL";
            case METADATA_OF_DATA -> "SELECT metadata_id FROM eds_data WHERE id = ?";
            case COUNT_PARTS_OF_DATA -> "SELECT COUNT(*) FROM eds_data_parts WHERE data_id = ?";
            case STORED_BYTES_OF_CIRCLE -> "SELECT stored_bytes FROM eds_circle_storage WHERE circle_id = ?";
            case FIRST_KEY -> "SELECT MIN(id) FROM eds_keys WHERE circle_id = ?";
            case DELETE_DATA_OF_CIRCLE -> "DELETE FROM eds_data WHERE metadata_id IN (SELECT id FROM eds_metadata WHERE circle_id = ?)";
            case DELETE_TRUSTEES_OF_CIRCLE -> "DELETE FROM eds_trustees WHERE circle_id = ?";
            case DELETE_CIRCLE -> "DELETE FROM eds_circles WHERE id = ?";
            case MEMBER_ID -> "SELECT id FROM eds_members WHERE external_id = ?";
            case DELETE_TRUSTEE_OF_MEMBER_NAMED -> "DELETE FROM eds_trustees WHERE circle_id = ? AND member_id = (SELECT id FROM eds_members WHERE name = ?)";
            case COUNT_TRUSTEES_OF_CIRCLE -> "SELECT COUNT(*) FROM eds_trustees WHERE circle_id = ?";
            case DELETE_MEMBER -> "DELETE FROM eds_members WHERE id = ?";
            case INSERT_DATATYPE -> "INSERT INTO eds_datatypes (datatype_name, datatype_value) VALUES (?, ?)";
            case DELETE_DATATYPE -> "DELETE FROM eds_datatypes WHERE datatype_name = ?";
            case CIRCLE_ROW -> "SELECT id FROM eds_circles WHERE external_id = ?";
            case DELETE_METADATA_OF_CIRCLE -> "DELETE FROM eds_metadata WHERE circle_id = ?";
            case COUNT_MEMBER_BY_EXTERNAL_ID -> "SELECT COUNT(*) FROM eds_members WHERE external_id = ?";
            case SALT_OF_MEMBER -> "SELECT salt FROM eds_members WHERE id = ?";
            case AVATAR_OF_MEMBER -> "SELECT avatar FROM eds_members WHERE id = ?";
            case ROLE_OF_MEMBER -> "SELECT member_role FROM eds_members WHERE id = ?";
            case EXTERNAL_KEY_OF_MEMBER -> "SELECT external_key FROM eds_members WHERE id = ?";
            case COUNT_TRUSTEES_OF_MEMBER -> "SELECT COUNT(*) FROM eds_trustees WHERE member_id = ?";
            case LAST_DATA_OF_CIRCLE -> "SELECT MAX(d.id) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.circle_id = ?";
            case DELETE_DATA_BY_ID -> "DELETE FROM eds_data WHERE id = ?";
            case DELETE_PARTS_OF_DATA -> "DELETE FROM eds_data_parts WHERE data_id = ?";
            case EXTERNAL_KEY_OF_CIRCLE -> "SELECT external_key FROM eds_circles WHERE id = ?";
            case AVATAR_OF_CIRCLE -> "SELECT avatar FROM eds_circles WHERE id = ?";
            case STORE_EXTERNAL_KEY_OF_CIRCLE -> "UPDATE eds_circles SET external_key = ? WHERE id = ?";
            case SUM_OF_STORED_BYTES -> "SELECT COALESCE(SUM(stored_bytes), 0) FROM eds_circle_storage WHERE circle_id >= ?";
            case SUM_OF_OBJECT_COUNT -> "SELECT COALESCE(SUM(object_count), 0) FROM eds_circle_storage WHERE circle_id >= ?";
            case COUNT_ADMINISTRATORS_OF_CIRCLE -> "SELECT COUNT(*) FROM eds_trustees t JOIN eds_circles c ON c.id = t.circle_id "
                    + "WHERE c.external_id = ? AND t.trust_level IN ('ADMIN', 'SYSOP')";
            case TRUST_LEVEL_OF_MEMBER_IN_CIRCLE -> "SELECT t.trust_level FROM eds_trustees t JOIN eds_circles c ON c.id = t.circle_id "
                    + "JOIN eds_members m ON m.id = t.member_id WHERE c.external_id = ? AND m.external_id = ?";
            case COUNT_DATA_OF_CIRCLE -> "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.circle_id = ?";
            // Content on a secret which isn't the Circle's current one, or on none (a key row which is gone).
            case COUNT_DATA_OFF_THE_ACTIVE_KEY -> "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id "
                    + "LEFT JOIN eds_keys k ON k.id = d.key_id AND k.circle_id = m.circle_id AND k.status = 'ACTIVE' WHERE m.circle_id = ? AND k.id IS NULL";
            case ADD_STORED_BYTES -> "UPDATE eds_circle_storage SET stored_bytes = stored_bytes + ? WHERE circle_id = ?";
            case COUNT_KEYS_OF_CIRCLE -> "SELECT COUNT(*) FROM eds_keys WHERE circle_id = ?";
            // The stone's lock of an account which is changed (CommonDao.lockMemberIfThere): a row naming it by a foreign key waits for it on PostgreSQL.
            case LOCK_MEMBER -> "SELECT id FROM eds_members WHERE id = ? FOR UPDATE";
            case OLDEST_SESSION_OF_MEMBER -> "SELECT s.id FROM eds_sessions s JOIN eds_members m ON m.id = s.member_id "
                    + "WHERE m.external_id = ? ORDER BY s.expire, s.id FETCH FIRST 1 ROWS ONLY";
            case COUNT_SESSIONS_OF_MEMBER -> "SELECT COUNT(*) FROM eds_sessions s JOIN eds_members m ON m.id = s.member_id WHERE m.external_id = ?";
            case DELETE_SESSION -> "DELETE FROM eds_sessions WHERE id = ?";
            case DELETE_SESSIONS_OF_MEMBER -> "DELETE FROM eds_sessions WHERE member_id = ?";
            // What a database writer does to the key rows: a row without a seal, and a changed algorithm.
            case INSERT_KEY_ROW -> "INSERT INTO eds_keys (circle_id, algorithm, status) VALUES (?, 'AES_GCM_256', ?)";
            case CHANGE_ALGORITHM_OF_KEY -> "UPDATE eds_keys SET algorithm = 'PBE_GCM_256' WHERE id = ?";
            // The row that a removal of the Trustee waits for, and that a write holds at its end. It is exclusive on both databases.
            case LOCK_TRUSTEE_OF_MEMBER1 -> "SELECT t.id FROM eds_trustees t JOIN eds_members m ON m.id = t.member_id WHERE t.circle_id = ? AND m.name_lower = 'member1' FOR UPDATE";
            default -> throw new IllegalStateException("The statement is database specific: " + name());
        };
    }
}
