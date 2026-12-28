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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.entities.DataPart;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.hibernate.Session;
import org.hibernate.jdbc.ReturningWork;
import org.junit.jupiter.api.Test;

/**
 * The digest which the sanity check makes over the stored parts of content:
 * a failure of the database is thrown, never taken for a gap, and only a
 * stored value which ends early is a gap.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityDigestTest extends DatabaseSetup {

    private static final int SIZE = 300_000;
    private static final int BATCH = 4096;

    @Test
    void testDigestOfSoundContentIsTheChecksum() {
        final long id = addObject();
        final String checksum = (String) entityManager.createQuery("select d.checksum from DataEntity d where d.id = :id").setParameter("id", id).getSingleResult();
        final DataDao data = new DataDao(entityManager);

        assertEquals(checksum, data.withConnection(connection -> SanityManager.digest(connection, id, EncryptedDataStore.length(connection, id), HashAlgorithm.SHA_512, BATCH)));
    }

    @Test
    void testFailureOfTheDatabaseIsThrownNotTakenForAGap() {
        final long id = addObject();
        final DataDao data = new DataDao(entityManager);

        // The work is run by the persistence layer, which tells a failure of the database as its own exception with the SQLException as its cause.
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> data.withConnection(connection -> SanityManager.digest(failingPartReads(connection), id, EncryptedDataStore.length(connection, id), HashAlgorithm.SHA_512, BATCH)));

        assertInstanceOf(SQLException.class, thrown.getCause());
    }

    /** The length can be read and the content can't: no verdict is made of it, and nothing is stored. */
    @Test
    void testAFailedReadOfTheContentMarksNothing() {
        final long id = addObject();
        final Object[] before = markOf(id);
        final SanityManager manager = new SanityManager(settings, withFailingPartReads());

        assertThrows(PersistenceException.class, () -> manager.processEntity(id));

        assertEquals(SanityStatus.OK, before[0]);
        assertArrayEquals(before, markOf(id));
    }

    @Test
    void testMissingPartIsAGap() {
        final long id = addObject();
        final int removed = entityManager.createNativeQuery("delete from eds_data_parts where data_id = ? and part_offset = ?")
                .setParameter(1, id)
                .setParameter(2, DataPart.HEAD_SIZE)
                .executeUpdate();
        assertEquals(1, removed);
        final DataDao data = new DataDao(entityManager);

        assertNull(data.withConnection(connection -> SanityManager.digest(connection, id, EncryptedDataStore.length(connection, id), HashAlgorithm.SHA_512, BATCH)));
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private long addObject() {
        final ProcessDataResponse added = prepareShareBean().processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "digest", SIZE));
        assertTrue(added.isOk(), added.getReturnMessage());
        final DataDao data = new DataDao(entityManager);
        final long id = (Long) data.findContentInfo(data.findMetadataByMemberAndExternalId(data.findMemberByName(MEMBER_1).getId(), added.getDataId()))[0];

        // The content is stored again in parts of the smallest size, so it has a middle.
        final byte[] stored = data.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, SIZE + 100_000));
        final String checksum = data.withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length,
                HashAlgorithm.SHA_512, DataPart.MIN_SIZE));
        entityManager.createQuery("update DataEntity d set d.checksum = :checksum where d.id = :id")
                .setParameter("checksum", checksum)
                .setParameter("id", id)
                .executeUpdate();

        return id;
    }

    /** The status and the date of the last check. */
    private Object[] markOf(final long id) {
        return entityManager.createQuery("select d.sanityStatus, d.sanityChecked from DataEntity d where d.id = :id", Object[].class).setParameter("id", id).getSingleResult();
    }

    /** The entity manager, but its connection fails at the read of a part of the content. */
    private EntityManager withFailingPartReads() {
        return proxy(EntityManager.class, entityManager, arguments -> withFailingPartReads(entityManager.unwrap(Session.class)), "unwrap");
    }

    private static Session withFailingPartReads(final Session session) {
        return proxy(Session.class, session, arguments -> {
            final ReturningWork<?> work = (ReturningWork<?>) arguments[0];
            return session.doReturningWork(connection -> work.execute(failingPartReads(connection)));
        }, "doReturningWork");
    }

    private interface Answer {
        Object of(Object[] arguments);
    }

    /** The target, but the method of the name is answered by the test. */
    private static <T> T proxy(final Class<T> type, final T target, final Answer answer, final String name) {
        return type.cast(Proxy.newProxyInstance(SanityDigestTest.class.getClassLoader(), new Class<?>[] { type }, (proxy, method, arguments) -> {
            try {
                return name.equals(method.getName()) ? answer.of(arguments) : method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }

    /** The connection, but the read of a part of the content fails, as the database does when it fails. */
    private static Connection failingPartReads(final Connection connection) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] { Connection.class }, (proxy, method, arguments) -> {
            if ("prepareStatement".equals(method.getName()) && ((String) arguments[0]).contains("part_offset <=")) {
                throw new SQLException("The database failed.");
            }
            try {
                return method.invoke(connection, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }
}
