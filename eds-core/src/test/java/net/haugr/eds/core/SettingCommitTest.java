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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A change of the settings is set in the memory of the stone when its
 * transaction has committed, and never when it hasn't (R6-AUTHZ-11): a stone
 * which keeps a value which was not stored would differ from the database
 * until it is restarted, and the other stones are not told of it. The
 * transaction is the one of {@link FakeTransactionRegistry}.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SettingCommitTest extends DatabaseSetup {

    private static final String CUSTOM = "my.own.setting";
    private static final String OTHER = "my.other.setting";
    private static final String VALUE = "custom";

    private final FakeTransactionRegistry registry = new FakeTransactionRegistry();

    @AfterEach
    void alone() {
        SettingsSharing.install(null);
    }

    private static SettingRequest requestOf(final Map<String, String> values) {
        final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSettings(new HashMap<>(values));

        return request;
    }

    private SettingResponse change(final Settings stone, final Map<String, String> values) {
        return new ManagementBean(entityManager, stone, registry).settings(requestOf(values));
    }

    /** Stores a custom setting for good, as an earlier request did. */
    private void store(final Settings stone, final String key, final String value) {
        registry.begin();
        assertEquals(ReturnCode.SUCCESS.getCode(), change(stone, Map.of(key, value)).getReturnCode());
        registry.commit();
        assertEquals(value, stone.get(key));
    }

    @Test
    void testAChangeIsSetAtTheCommitAndNotBefore() {
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);
        final Settings mine = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        final String old = mine.get(key);
        registry.begin();

        final SettingResponse response = change(mine, Map.of(key, "123", CUSTOM, VALUE));

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals("123", response.getSettings().get(key), "the answer shows what was asked for");
        assertEquals(VALUE, response.getSettings().get(CUSTOM));
        assertEquals(old, mine.get(key), "nothing is set before the commit");
        assertNull(mine.get(CUSTOM));
        assertEquals(0, told.get());
        registry.commit();
        assertEquals("123", mine.get(key));
        assertEquals(VALUE, mine.get(CUSTOM));
        assertEquals(1, told.get());
    }

    @Test
    void testARolledBackChangeIsNeverSetAndToldToNobody() {
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);
        final Settings mine = newSettings();
        final String key = StandardSetting.SESSION_TIMEOUT.getKey();
        final String old = mine.get(key);
        registry.begin();
        assertEquals(ReturnCode.SUCCESS.getCode(), change(mine, Map.of(key, "123", CUSTOM, VALUE)).getReturnCode());

        registry.rollback();

        assertEquals(old, mine.get(key));
        assertNull(mine.get(CUSTOM));
        assertEquals(0, told.get());
    }

    @Test
    void testAChangeOfATransactionMarkedRollbackOnlyIsNeverSet() {
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);
        final Settings mine = newSettings();
        registry.begin();
        assertEquals(ReturnCode.SUCCESS.getCode(), change(mine, Map.of(CUSTOM, VALUE)).getReturnCode());

        registry.markRollbackOnly();
        registry.rollback();

        assertNull(mine.get(CUSTOM));
        assertEquals(0, told.get());
    }

    @Test
    void testARemovedSettingIsRemovedAtTheCommitAndNotShownByTheAnswer() {
        final Settings mine = newSettings();
        store(mine, CUSTOM, VALUE);
        store(mine, StandardSetting.STONE_NAME.getKey(), "the stone");
        registry.begin();

        final SettingResponse response = change(mine, Map.of(CUSTOM, "", StandardSetting.STONE_NAME.getKey(), ""));

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertFalse(response.getSettings().containsKey(CUSTOM), "the answer doesn't show a setting which was removed");
        assertFalse(response.getSettings().containsKey(StandardSetting.STONE_NAME.getKey()));
        assertEquals(VALUE, mine.get(CUSTOM), "nothing is removed before the commit");
        assertEquals("the stone", mine.get(StandardSetting.STONE_NAME.getKey()));
        registry.commit();
        assertNull(mine.get(CUSTOM));
        assertNull(mine.get(StandardSetting.STONE_NAME.getKey()));
    }

    @Test
    void testARemovalWhichIsRolledBackKeepsTheSetting() {
        final Settings mine = newSettings();
        store(mine, CUSTOM, VALUE);
        registry.begin();
        assertEquals(ReturnCode.SUCCESS.getCode(), change(mine, Map.of(CUSTOM, "")).getReturnCode());

        registry.rollback();

        assertEquals(VALUE, mine.get(CUSTOM));
    }

    @Test
    void testAChangeWhichFailsInItsSecondWriteSetsNothing() {
        final Settings mine = newSettings();
        final AtomicInteger persisted = new AtomicInteger();
        // Everything works as in the database, but the second setting which is written fails.
        final ManagementBean bean = new ManagementBean(failingOnTheSecondPersist(persisted), mine, registry);
        registry.begin();

        final SettingRequest request = requestOf(Map.of(CUSTOM, VALUE, OTHER, VALUE));
        assertThrows(PersistenceException.class, () -> bean.settings(request));

        assertEquals(2, persisted.get());
        assertNull(mine.get(CUSTOM));
        assertNull(mine.get(OTHER));
        registry.rollback();
    }

    @Test
    void testARefusedChangeSetsNothing() {
        final Settings mine = newSettings();
        final String key = StandardSetting.PBE_ITERATIONS.getKey();
        final String old = mine.get(key);
        registry.begin();

        final SettingResponse response = change(mine, Map.of(key, "5", CUSTOM, VALUE));

        assertNotEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        registry.rollback();
        assertEquals(old, mine.get(key));
        assertNull(mine.get(CUSTOM));
        assertTrue(response.getSettings().size() > 0);
    }

    @Test
    void testWithoutATransactionAChangeIsSetAtOnce() {
        final Settings mine = newSettings();

        assertEquals(ReturnCode.SUCCESS.getCode(), change(mine, Map.of(CUSTOM, VALUE)).getReturnCode());

        assertEquals(VALUE, mine.get(CUSTOM));
    }

    private EntityManager failingOnTheSecondPersist(final AtomicInteger persisted) {
        return (EntityManager) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { EntityManager.class },
                (proxy, method, args) -> {
                    if ("persist".equals(method.getName()) && (args[0] instanceof SettingEntity) && (persisted.incrementAndGet() == 2)) {
                        throw new PersistenceException("The database fails.");
                    }
                    try {
                        return method.invoke(entityManager, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
