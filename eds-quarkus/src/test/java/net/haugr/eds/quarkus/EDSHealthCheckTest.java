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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import net.haugr.eds.core.EDSHealthCheck;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.Settings;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests that a stone whose MasterKey is locked is ready, so the request which
 * unlocks it can reach it and an orchestrator does not unroute or restart it,
 * and that the data item {@code masterKey} says whether the key is there.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EDSHealthCheckTest {

    private final Settings settings = Settings.getInstance();
    private String readyBefore;
    private boolean owned;

    @BeforeEach
    void requireALockedKey() {
        // The MasterKey is one for the JVM: what a running stone has unlocked is left alone.
        assumeFalse(MasterKey.getInstance().isUnlocked(), "The MasterKey is unlocked by a stone which runs in this JVM");
        readyBefore = settings.get(StandardSetting.IS_READY.getKey());
        owned = true;
    }

    @AfterEach
    void restore() {
        // JUnit runs this also after a skipped set-up: then nothing was changed, and nothing is put back.
        if (owned) {
            MasterKey.getInstance().lock();
            MasterKey.getInstance().setKnownVersions(List.of());
            settings.set(StandardSetting.IS_READY, readyBefore);
        }
    }

    @Test
    void testLockedStoneIsReady() {
        settings.set(StandardSetting.IS_READY, "true");

        final HealthCheckResponse response = new EDSHealthCheck().call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("locked", data(response).get("masterKey"));
    }

    @Test
    void testUnlockedStoneIsReady() {
        settings.set(StandardSetting.IS_READY, "true");
        MasterKey.getInstance().install(MasterKey.derive("a secret of the test of the health check".getBytes(StandardCharsets.UTF_8),
                "a salt of the test of the health check".getBytes(StandardCharsets.UTF_8), MasterKey.MIN_ITERATIONS), 1);

        final HealthCheckResponse response = new EDSHealthCheck().call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("unlocked", data(response).get("masterKey"));
    }

    @Test
    void testStoneWhichIsNotReadyIsDownAndSaysThatItIsLocked() {
        settings.set(StandardSetting.IS_READY, "false");

        final HealthCheckResponse response = new EDSHealthCheck().call();

        assertEquals(HealthCheckResponse.Status.DOWN, response.getStatus());
        assertEquals("locked", data(response).get("masterKey"));
    }

    private static Map<String, Object> data(final HealthCheckResponse response) {
        return response.getData().orElseThrow();
    }
}
