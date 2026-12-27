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

import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.StartupBean;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.ClaimCode;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.quarkus.DatabaseSelection.Database;
import org.jboss.logging.Logger;

/**
 * <p>Starts EDS, by running the EDS StartupBean, which prepares the database
 * (creating the schema if it is missing), verifies it, and starts the
 * services.</p>
 *
 * <p>If the database cannot be reached, for example because PostgreSQL is
 * still starting, EDS stays running but not ready, and the startup is
 * repeated every {@code eds.db.retry-interval} (default 10 seconds), until
 * the database is reachable. The services are only started once, as the
 * StartupBean stops before them while the database is unreachable. The first
 * failure is logged as a warning, the following ones only at debug level, so
 * a long outage does not flood the log.</p>
 *
 * <p>Problems which waiting cannot solve, such as a schema which cannot be
 * created, or a schema version which does not match, are not retried; they
 * are logged, and EDS stays not ready.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class DatabaseStartup {

    private static final Logger LOGGER = Logger.getLogger(DatabaseStartup.class);

    /**
     * The state of the EDS startup.
     */
    public enum State {

        /** Not attempted yet. */
        PENDING,

        /** Waiting for the database to become reachable. */
        WAITING,

        /** The database was prepared and verified, EDS is ready. */
        STARTED,

        /** The database was reachable, but could not be prepared or verified. */
        FAILED
    }

    private final StartupBean startupBean;
    private final ManagementBean managementBean;
    private final Settings settings;
    private final Database database;
    // Volatile, as other threads read it without waiting for an attempt.
    private volatile State state = State.PENDING;
    private volatile boolean startOver = false;
    private int attempts = 0;

    /**
     * CDI Constructor.
     *
     * @param startupBean    The EDS StartupBean
     * @param managementBean The EDS ManagementBean, loads the MasterKey
     */
    @Inject
    public DatabaseStartup(final StartupBean startupBean, final ManagementBean managementBean) {
        this(startupBean, managementBean, Settings.getInstance(), DatabaseSelection.selected());
    }

    /**
     * Constructor with all dependencies, for testing.
     *
     * @param startupBean    The EDS StartupBean
     * @param managementBean The EDS ManagementBean, or null to skip loading the MasterKey
     * @param settings       The EDS Settings
     * @param database       The selected database
     */
    DatabaseStartup(final StartupBean startupBean, final ManagementBean managementBean, final Settings settings, final Database database) {
        this.startupBean = startupBean;
        this.managementBean = managementBean;
        this.settings = settings;
        this.database = database;
    }

    /**
     * Makes the first attempt, when Quarkus has started.
     *
     * @param event Quarkus Startup Event
     */
    void onStart(@Observes final StartupEvent event) {
        if (database != Database.H2) {
            // A claim code which is too short stops the stone, before anything is done.
            ClaimCode.validate(ClaimCode.configuredCode());
        }
        if (database == Database.POSTGRESQL) {
            if (DatabaseSelection.isTestFlagIgnored()) {
                LOGGER.warnf("%s=true is IGNORED, as %s is set: this is no test stone, and its claim needs the claim code.",
                        DatabaseSelection.TEST_VARIABLE, DatabaseSelection.URL_VARIABLE);
            }
            LOGGER.infof("Using the PostgreSQL database at %s", loggable(DatabaseSelection.configuredUrl()));
        } else {
            LOGGER.warnf("THIS IS A TEST STONE (%s=true): it uses the in-memory H2 database, and all data is lost when it stops!", DatabaseSelection.TEST_VARIABLE);
        }

        attempt();
    }

    /**
     * Retries while waiting for the database. Overlapping executions are
     * skipped, as an attempt may take longer than the interval, if the
     * connection attempt has to time out.
     */
    @Scheduled(identity = "eds-database-retry",
               every = "${eds.db.retry-interval:10s}",
               delayed = "${eds.db.retry-interval:10s}",
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void retry() {
        if (getState() == State.WAITING) {
            attempt();
        }
    }

    /**
     * Runs the EDS StartupBean, unless EDS has already started, or failed.
     * Synchronized, as the first attempt and the retries run in different
     * threads.
     */
    synchronized void attempt() {
        if (state == State.STARTED || state == State.FAILED) {
            return;
        }

        attempts++;
        final Outcome outcome = startupBean.startup();
        switch (outcome) {
            case UNREACHABLE -> waitForDatabase();
            case FAILED -> {
                state = State.FAILED;
                settings.set(StandardSetting.IS_READY, "false");
                LOGGER.error("The EDS database could not be prepared or is not valid, EDS is not ready. See the previous errors for details, correct the problem, and restart EDS.");
            }
            case READY -> {
                if (attempts > 1) {
                    LOGGER.infof("The database is reachable, after %d attempts.", attempts);
                }
                // The database chosen says whether this is a test stone: one with a database URL never is.
                startupBean.armClaim(database == Database.H2);
                state = State.STARTED;
                try {
                    if (managementBean != null) {
                        // Without a valid MasterKey source, EDS stays locked.
                        managementBean.loadMasterKey();
                    }
                } finally {
                    // Also after a load which failed: the stone runs on, locked.
                    startOver = true;
                }
            }
        }
    }

    private void waitForDatabase() {
        // The ready flag defaults to true, it must report not ready while
        // waiting (the StartupBean sets it as well, this is a safeguard).
        settings.set(StandardSetting.IS_READY, "false");
        state = State.WAITING;

        if (attempts == 1) {
            LOGGER.warnf("The database cannot be reached (%s). EDS is not ready, and retries until it is reachable.", startupBean.getLastConnectionError());
        } else {
            LOGGER.debugf("The database is still not reachable, attempt %d: %s", attempts, startupBean.getLastConnectionError());
        }
    }

    /**
     * Returns the current state, without waiting for an attempt in progress.
     *
     * @return The state
     */
    public State getState() {
        return state;
    }

    /**
     * Whether the start is over: the database is prepared, and the MasterKey
     * was loaded or could not be. Later than {@link State#STARTED}, as the load
     * may write rows of every Member (the start mode which seals them anew),
     * and what runs beside it could make it fail.
     *
     * @return True once the start is over
     */
    public boolean isStartOver() {
        return startOver;
    }

    /**
     * Returns the number of attempts made so far.
     *
     * @return Number of attempts
     */
    public synchronized int getAttempts() {
        return attempts;
    }

    /**
     * Returns the part of a JDBC URL which is safe to log. The URL itself may
     * be logged, but never a user name or a password: the parameters (after
     * the first {@code ?}) are removed, as they may hold {@code user=} and
     * {@code password=}, and so is the user information, everything before
     * the last {@code @} in front of the parameters.
     *
     * @param url The JDBC URL
     * @return The URL without user information and parameters
     */
    static String loggable(final String url) {
        final int parameters = url.indexOf('?');
        final String withoutParameters = (parameters < 0) ? url : url.substring(0, parameters);

        final int scheme = withoutParameters.indexOf("://");
        final int authority = (scheme < 0) ? 0 : (scheme + "://".length());
        final int userInfo = withoutParameters.lastIndexOf('@');

        return (userInfo < authority) ? withoutParameters : (withoutParameters.substring(0, authority) + withoutParameters.substring(userInfo + 1));
    }
}
