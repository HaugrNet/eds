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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import net.haugr.eds.core.socket.SocketHub;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * The connection of a stone to the other stones of its database: a stone on H2 has none and is left as it is; on PostgreSQL what changes
 * (settings, MasterKeys, the wait of a rotation) is said to the others, the claims are the database's, and all of it is let go of when
 * the stone stops. The database is not reached: the connections fail, as they do while the database is away, and the channel tries again.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class PeerStartupTest {

    private static final long CIRCLE = 4711;

    private final List<String> said = new CopyOnWriteArrayList<>();
    private String testStone;
    private String url;

    /** A stone which keeps what it is asked to say. */
    private final class Saying extends Peers {
        @Override
        public boolean publish(final String type, final String body) {
            said.add(type + ':' + body);
            return true;
        }
    }

    private PeerStartup startup() {
        return new PeerStartup(new Saying(), () -> {
            throw new SQLException("The database is away.");
        }, new ManagementBean(), new SocketHub());
    }

    @BeforeEach
    void requireCleanEnvironment() {
        assumeTrue(System.getenv(DatabaseSelection.URL_VARIABLE) == null, "The environment variable " + DatabaseSelection.URL_VARIABLE + " is set");
        assumeTrue(System.getenv(DatabaseSelection.TEST_VARIABLE) == null, "The environment variable " + DatabaseSelection.TEST_VARIABLE + " is set");
        testStone = System.getProperty(DatabaseSelection.TEST_PROPERTY);
        url = System.getProperty(DatabaseSelection.URL_PROPERTY);
    }

    @AfterEach
    void restore() {
        restore(DatabaseSelection.TEST_PROPERTY, testStone);
        restore(DatabaseSelection.URL_PROPERTY, url);
        CircleRotations.forget(CIRCLE);
    }

    private static void restore(final String name, final String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }

    @Test
    void testAStoneOnH2HasNoOthersAndNothingIsInstalled() {
        System.clearProperty(DatabaseSelection.URL_PROPERTY);
        System.setProperty(DatabaseSelection.TEST_PROPERTY, "true");
        final PeerStartup startup = startup();

        startup.start(null);
        MasterKeyRotations.tell();
        SettingsSharing.changed(null);
        CircleRotations.retryLater(CIRCLE);
        startup.stop(null);

        assertTrue(said.isEmpty(), said.toString());
        try (Claims.Claim claim = Claims.tryClaim(Claims.ROTATION, 1)) {
            assertNotNull(claim, "a stone alone has every claim");
        }
    }

    @Test
    void testAStoneOnPostgreSqlSaysWhatChangesAndTheClaimsAreTheDatabasesUntilItStops() {
        System.setProperty(DatabaseSelection.URL_PROPERTY, "jdbc:postgresql://127.0.0.1:1/eds");
        final PeerStartup startup = startup();

        startup.start(null);
        try {
            MasterKeyRotations.tell();
            SettingsSharing.changed(null);
            CircleRotations.retryLater(CIRCLE);
            CircleRotations.stopWaiting(CIRCLE);

            assertEquals(List.of("masterkey:", "settings:", "rotation-wait:" + CIRCLE, "rotation-stop:" + CIRCLE), said);
            // The claims are the database's, which does not answer: the work is left.
            assertNull(Claims.tryClaim(Claims.ROTATION, 2));
        } finally {
            startup.stop(null);
        }

        said.clear();
        MasterKeyRotations.tell();
        SettingsSharing.changed(null);
        assertTrue(said.isEmpty(), "nothing is said after the stone stopped: " + said);
        try (Claims.Claim claim = Claims.tryClaim(Claims.ROTATION, 2)) {
            assertNotNull(claim, "the claims are let go of");
        }
        // Stopped twice, it is stopped.
        startup.stop(null);
        assertFalse(MasterKeyRotations.running());
    }
}
