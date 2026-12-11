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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.VersionResponse;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>This Test Class is testing the Authenticated Service Class.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ManagementBeanVersionTest extends DatabaseSetup {

    private byte[] session(final ManagementBean bean) {
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse response = bean.processMember(login);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }

    @Test
    void testAnonymousGetsTheVersionAndWhetherItIsPersistent() {
        // As at the startup of EDS, which makes the database known.
        schemaManager.prepare();
        final ManagementBean bean = prepareManagementBean();

        for (final VersionResponse response : new VersionResponse[] { bean.version(), bean.version(null), bean.version(new byte[0]),
                bean.version(new byte[] { 1, 2, 3 }) }) {
            assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
            assertEquals("Ok", response.getReturnMessage());
            assertEquals(Constants.EDS_VERSION, response.getVersion());
            // INPUT-10: not the database, nor the storage ceiling; whether it keeps the data is for anybody (B).
            assertNull(response.getDatabase());
            assertSame(Boolean.FALSE, response.getPersistent());
            assertNull(response.getStorageCeiling());
        }
    }

    @Test
    void testAValidSessionGetsTheDatabaseToo() {
        schemaManager.prepare();
        final ManagementBean bean = prepareManagementBean();
        final byte[] session = session(bean);
        final byte[] kept = session.clone();
        final VersionResponse response = bean.version(session);

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals(Constants.EDS_VERSION, response.getVersion());
        // The tests run on in-memory H2, which makes this a test system.
        assertEquals("H2", response.getDatabase());
        assertSame(Boolean.FALSE, response.getPersistent());
        assertNotNull(response.getStorageCeiling());
        // The token of the caller is left as it was (a copy is checked), so it works again.
        assertArrayEquals(kept, session);
        assertEquals("H2", bean.version(session).getDatabase());
    }

    @Test
    void testVersionWithoutTheSchemaManager() {
        final ManagementBean bean = new ManagementBean(entityManager, settings);
        final VersionResponse response = bean.version(session(prepareManagementBean()));

        assertEquals(Constants.EDS_VERSION, response.getVersion());
        assertNull(response.getDatabase());
        assertNull(response.getPersistent());
        assertNull(response.getStorageCeiling());
    }

    @Test
    void testPersistentIsLeftOutUntilTheDatabaseWasReached() {
        // No schemaManager.prepare(): the database has not been reached since the start.
        final VersionResponse response = prepareManagementBean().version();

        assertEquals(Constants.EDS_VERSION, response.getVersion());
        assertNull(response.getPersistent());
    }

    @Test
    @SuppressWarnings("PMD.CloseResource") // The proxy stands for the EntityManager of the test, which the test setup closes.
    void testTheStorageCeilingIsLeftOutWhenTheDatabaseFails() {
        schemaManager.prepare();
        final byte[] session = session(prepareManagementBean());
        // Everything works but the unwrap of the Hibernate Session, which the query of the ceiling needs.
        final EntityManager failing = (EntityManager) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { EntityManager.class },
                (proxy, method, args) -> {
                    if ("unwrap".equals(method.getName())) {
                        throw new IllegalStateException("The database fails.");
                    }
                    try {
                        return method.invoke(entityManager, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        final VersionResponse response = new ManagementBean(failing, schemaManager, settings, null, null).version(session);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals("H2", response.getDatabase());
        assertNull(response.getStorageCeiling());
    }

    @Test
    void testTheDatabaseIsLeftOutWhenTheSessionCanNotBeChecked() {
        schemaManager.prepare();
        final byte[] session = session(prepareManagementBean());
        final VersionResponse response = new ManagementBean(closedEntityManager(), schemaManager, settings, null, null).version(session);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertNull(response.getDatabase());
        assertNull(response.getStorageCeiling());
    }
}
