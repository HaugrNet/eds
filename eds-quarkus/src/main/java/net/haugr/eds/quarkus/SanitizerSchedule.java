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

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.LocalDateTime;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.SanitizerBean;
import net.haugr.eds.core.enums.SanityFrequency;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.peers.Claims;

/**
 * <p>Schedules the EDS Sanity checks, with the Quarkus Scheduler: one after
 * the start, if {@code eds.sanity.check.startup} is true, and then as often as
 * {@code eds.sanity.check.frequency} says. The cleaning of what has expired is
 * a job of its own, after the start and then each hour, so a check which reads
 * for hours doesn't hold it up. Both are made by the {@link SanitizerBean},
 * which has the transactions.</p>
 *
 * <p>This is the only part of the Sanity checks which is specific to Quarkus;
 * another runtime would schedule {@link SanitizerBean#sanitize()} and
 * {@link SanitizerBean#clean()} with its own means, e.g. Jakarta
 * Concurrency.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class SanitizerSchedule {

    private final SanitizerBean sanitizerBean;
    private final DatabaseStartup databaseStartup;
    private final Settings settings;
    private final Supplier<LocalDateTime> clock;
    // All in UTC, null before the first; volatile, as each tick may have another thread. No two ticks of one job overlap.
    private volatile LocalDateTime started = null;
    private volatile LocalDateTime lastBegan = null;
    private volatile LocalDateTime lastCleaned = null;

    /**
     * CDI Constructor.
     *
     * @param sanitizerBean   The EDS Sanitizer Bean
     * @param databaseStartup The start of the stone, which both jobs wait for
     */
    @Inject
    public SanitizerSchedule(final SanitizerBean sanitizerBean, final DatabaseStartup databaseStartup) {
        this(sanitizerBean, databaseStartup, Settings.getInstance(), Utilities::newDate);
    }

    /**
     * Constructor with all dependencies, for testing.
     *
     * @param sanitizerBean   The EDS Sanitizer Bean
     * @param databaseStartup The start of the stone, which both jobs wait for
     * @param settings        The EDS Settings
     * @param clock           The time in UTC
     */
    SanitizerSchedule(final SanitizerBean sanitizerBean, final DatabaseStartup databaseStartup, final Settings settings, final Supplier<LocalDateTime> clock) {
        this.sanitizerBean = sanitizerBean;
        this.databaseStartup = databaseStartup;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * <p>Asks each minute whether a Sanity check is due, and runs it, so the
     * start of the stone doesn't wait for a check, and a check which fails
     * can't stop the start.</p>
     *
     * <p>Nothing is done before the start is over
     * ({@link DatabaseStartup#isStartOver()}): on a new database the tables
     * may not exist yet, and the settings are not checked. The checks need no
     * key, so a locked stone runs them too.</p>
     *
     * <p>A run which fails is not repeated before the next one is due. One
     * which another stone has the claim of is asked for again each minute. A
     * run which is still going when the next one is due is not started
     * twice.</p>
     */
    @Scheduled(identity = "eds-sanitizer", every = "1m", delayed = "10s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void runSanitizing() {
        if (databaseStartup.isStartOver()) {
            final LocalDateTime now = clock.get();
            if (started == null) {
                started = now;
            }
            if (settings.getSanityFrequency().isDue(now, started, lastBegan, settings.hasSanityStartup())) {
                runWithClaim(now);
            }
        }
    }

    /**
     * Asks each minute whether the cleaning is due: after the start, and an
     * hour after the last one began. Not before the start is over, as the load
     * of the MasterKey may write the rows of Members which are deleted here.
     * Every stone of a database does it: what another one has deleted is gone.
     */
    @Scheduled(identity = "eds-cleaning", every = "1m", delayed = "10s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void runCleaning() {
        if (databaseStartup.isStartOver()) {
            final LocalDateTime now = clock.get();
            if (SanityFrequency.HOURLY.isDue(now, now, lastCleaned, true)) {
                // Before the cleaning, so one which fails is not repeated each minute.
                lastCleaned = now;
                sanitizerBean.clean();
            }
        }
    }

    /** One stone of the database checks at a time; the others leave it to that one. */
    private void runWithClaim(final LocalDateTime now) {
        try (Claims.Claim claim = Claims.tryClaim(Claims.SANITY, 0)) {
            if (claim != null) {
                // Before the run, so one which fails is not repeated each minute.
                lastBegan = now;
                sanitizerBean.sanitize();
            }
        }
    }
}
