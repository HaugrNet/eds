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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * <p>The identities of the rows are 64 bit: with the sequences of the
 * identity columns started above 2^32, an account, a Circle with its keys
 * and trustees, a login (a Session), a folder and a Data Object with content
 * are made, read back byte for byte and deleted, so every identity, the seal
 * of the rows which hold one, and the foreign keys between them are tried
 * with ids which don't fit 32 bit. The test has a database of its own, as the
 * sequences are started anew.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BigIdentityTest extends DatabaseSetup {

    private static final long ABOVE_INT_RANGE = Integer.MAX_VALUE;
    private static final int BYTES = 5000;

    private static LockDatabase database;
    private static EntityManagerFactory own;

    /** The tables whose identity the test starts above 2^32, one range for the test. */
    private enum Table {
        CIRCLES, MEMBERS, SESSIONS, KEYS, TRUSTEES, METADATA, DATA;

        String restart() {
            return switch (this) {
                case CIRCLES -> "ALTER TABLE eds_circles ALTER COLUMN id RESTART WITH 4297967297";
                case MEMBERS -> "ALTER TABLE eds_members ALTER COLUMN id RESTART WITH 4297967297";
                case SESSIONS -> "ALTER TABLE eds_sessions ALTER COLUMN id RESTART WITH 4297967297";
                case KEYS -> "ALTER TABLE eds_keys ALTER COLUMN id RESTART WITH 4297967297";
                case TRUSTEES -> "ALTER TABLE eds_trustees ALTER COLUMN id RESTART WITH 4297967297";
                case METADATA -> "ALTER TABLE eds_metadata ALTER COLUMN id RESTART WITH 4297967297";
                case DATA -> "ALTER TABLE eds_data ALTER COLUMN id RESTART WITH 4297967297";
            };
        }

        String highest() {
            return switch (this) {
                case CIRCLES -> "SELECT MAX(id) FROM eds_circles";
                case MEMBERS -> "SELECT MAX(id) FROM eds_members";
                case SESSIONS -> "SELECT MAX(id) FROM eds_sessions";
                case KEYS -> "SELECT MAX(id) FROM eds_keys";
                case TRUSTEES -> "SELECT MAX(id) FROM eds_trustees";
                case METADATA -> "SELECT MAX(id) FROM eds_metadata";
                case DATA -> "SELECT MAX(id) FROM eds_data";
            };
        }
    }

    private static final String PARTS_OF_THE_NEWEST_DATA = "SELECT COUNT(*) FROM eds_data_parts WHERE data_id = (SELECT MAX(id) FROM eds_data)";
    private static final String FOREIGN_KEYS_OF_THE_NEWEST_DATA = "SELECT COUNT(*) FROM eds_data d JOIN eds_metadata m ON m.id = d.metadata_id "
            + "JOIN eds_keys k ON k.id = d.key_id JOIN eds_circles c ON c.id = m.circle_id AND c.id = k.circle_id WHERE d.id = (SELECT MAX(id) FROM eds_data)";

    @BeforeAll
    static void startTheSequencesAbove32Bit() throws SQLException {
        database = LockDatabase.h2("big-identities");
        own = database.factory();
        try (Connection connection = database.dataSource().getConnection()) {
            for (final Table table : Table.values()) {
                try (PreparedStatement statement = connection.prepareStatement(table.restart())) {
                    statement.execute();
                }
            }
        }
    }

    @AfterAll
    static void close() {
        own.close();
    }

    @Test
    void testAnAccountACircleALoginAndAnObjectWithContentAreMadeReadAndDeletedWithIdsAbove32Bit() throws SQLException {
        final String name = "Big " + UUID.randomUUID();
        final ProcessMemberResponse member = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            request.setAction(Action.CREATE);
            request.setNewAccountName(name);
            request.setNewCredential(credentialOf(name));
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(member.isOk(), member.getReturnMessage());

        final ProcessMemberResponse login = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
            request.setAction(Action.LOGIN);
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(login.isOk(), login.getReturnMessage());

        final ProcessCircleResponse circle = inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName("Big circle " + UUID.randomUUID());
            return prepareManagementBean(em, settings).processCircle(request);
        });
        assertTrue(circle.isOk(), circle.getReturnMessage());

        final ProcessDataRequest add = prepareAddDataRequest(MEMBER_1, circle.getCircleId(), "Big content", BYTES);
        final byte[] content = add.getData().clone();
        final ProcessDataResponse added = inOwnTransaction(em -> prepareShareBean(em, settings).processData(add));
        assertTrue(added.isOk(), added.getReturnMessage());

        for (final Table table : Table.values()) {
            assertTrue(highest(table.highest()) > ABOVE_INT_RANGE, table + " has made an id above the range of an int");
        }
        assertTrue(highest(PARTS_OF_THE_NEWEST_DATA) > 0, "The parts refer to the id of the content row");
        assertEquals(1, highest(FOREIGN_KEYS_OF_THE_NEWEST_DATA), "Content, object, key and Circle are joined by their ids");

        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch.setDataId(added.getDataId());
        final FetchDataResponse fetched = inOwnTransaction(em -> prepareShareBean(em, settings).fetchData(fetch));
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertArrayEquals(content, fetched.getData());

        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setDataId(added.getDataId());
        final ProcessDataResponse deleted = inOwnTransaction(em -> prepareShareBean(em, settings).processData(delete));
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        assertEquals(0, highest(PARTS_OF_THE_NEWEST_DATA), "The parts of a deleted object are gone with it");
    }

    private static long highest(final String sql) throws SQLException {
        try (Connection connection = database.dataSource().getConnection(); PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                fail("No result of " + sql);
            }
            return result.getLong(1);
        }
    }

    private static <T extends EDSResponse> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T response = work.apply(em);
                if (response.isOk() && !em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return response;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }
}
