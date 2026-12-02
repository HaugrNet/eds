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

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.peers.PostgresClaims;
import net.haugr.eds.core.peers.PostgresPeers;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import net.haugr.eds.core.socket.PeerBodies;
import net.haugr.eds.core.socket.SocketHub;
import net.haugr.eds.core.status.StatusCollector;
import net.haugr.eds.quarkus.DatabaseSelection.Database;
import org.jboss.logging.Logger;

/**
 * <p>Connects the stone to the other stones of its database (PLAN.md, Several
 * stones on one database), if the database is PostgreSQL: a connection which
 * listens and one which sends over {@code LISTEN}/{@code NOTIFY}, the claims
 * of the rotations and of the sanity job as advisory locks, and what the
 * stones tell each other about the settings and the waits of rotations. A
 * stone on H2 has no others, and is left as it is.</p>
 *
 * <p>The connections are made when the stone starts, and again if the database
 * can't be reached, until it can; what the stones say needs the MasterKey, so
 * it is heard once the stone is unlocked.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class PeerStartup {

    private static final Logger LOGGER = Logger.getLogger(PeerStartup.class);
    private static final String SETTINGS = "settings";
    private static final String MASTERKEY = "masterkey";
    private static final String ROTATION_WAIT = "rotation-wait";
    private static final String ROTATION_STOP = "rotation-stop";

    private final Peers peers;
    private final ConnectionSource connections;
    private final ManagementBean management;
    private final SocketHub hub;
    private PostgresPeers channel = null;

    @Inject
    public PeerStartup(final Peers peers, final ConnectionSource connections, final ManagementBean management, final SocketHub hub) {
        this.peers = peers;
        this.connections = connections;
        this.management = management;
        this.hub = hub;
    }

    // The hub is called only to make it: it listens to the stones when it is made, and the count isn't needed.
    @SuppressWarnings("findbugs:RV_RETURN_VALUE_IGNORED_NO_SIDE_EFFECT")
    void start(@Observes final StartupEvent event) {
        if (DatabaseSelection.selected() != Database.POSTGRESQL) {
            return;
        }
        // The hub listens to the stones when it is made; made now, so it hears from the first.
        hub.connections();

        peers.on(SETTINGS, message -> management.reloadSettings());
        // What was said while the stone was cut off, or locked, wasn't heard.
        peers.onGap(management::reloadSettings);
        // The MasterKeys: one is added, one takes over, one is retired.
        peers.on(MASTERKEY, message -> management.reloadMasterKey());
        peers.onGap(management::reloadMasterKey);
        MasterKeyRotations.installTeller(() -> peers.publish(MASTERKEY, ""));
        SettingsSharing.install(() -> peers.publish(SETTINGS, ""));

        // A body which isn't a number is ignored, with a line in the log.
        peers.on(ROTATION_WAIT, message -> PeerBodies.withId(message, CircleRotations::waitHere));
        peers.on(ROTATION_STOP, message -> PeerBodies.withId(message, CircleRotations::stopWaitingHere));
        CircleRotations.installTellers(id -> peers.publish(ROTATION_WAIT, String.valueOf(id)), id -> peers.publish(ROTATION_STOP, String.valueOf(id)));
        final PostgresClaims claims = new PostgresClaims(connections);
        Claims.install(claims);
        StatusCollector.getInstance().claimsOverdue(claims::overdue);

        channel = new PostgresPeers(connections, peers);
        channel.start();
        LOGGER.infof("The stone %s listens for the other stones of its database.", peers.stone());
    }

    void stop(@Observes final ShutdownEvent event) {
        if (channel != null) {
            channel.close();
            channel = null;
        }
        SettingsSharing.install(null);
        CircleRotations.installTellers(null, null);
        MasterKeyRotations.installTeller(null);
        Claims.install(null);
        StatusCollector.getInstance().claimsOverdue(null);
    }
}
