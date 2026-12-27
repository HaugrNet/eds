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
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.haugr.eds.core.SanitizerBean;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.peers.Claims;

/**
 * <p>Schedules the EDS Sanity checks, with the Quarkus Scheduler: one after
 * the start, if {@code eds.sanity.check.startup} is true, and then one an
 * hour. The checks themselves are made by the {@link SanitizerBean}, each in
 * a transaction of its own.</p>
 *
 * <p>This is the only part of the Sanity checks which is specific to Quarkus;
 * another runtime would schedule {@link SanitizerBean#sanitize()} with its own
 * means, e.g. Jakarta Concurrency.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class SanitizerSchedule {

    /** The time from the begin of a run to the next one. */
    static final long INTERVAL_NANOS = TimeUnit.HOURS.toNanos(1);

    private final SanitizerBean sanitizerBean;
    private final DatabaseStartup databaseStartup;
    private final Settings settings;
    private final LongSupplier nanos;
    // Volatile, as each tick may have another thread; no two ticks overlap.
    private volatile boolean begun = false;
    private volatile long lastBegan = 0;

    /**
     * CDI Constructor.
     *
     * @param sanitizerBean   The EDS Sanitizer Bean
     * @param databaseStartup The start of the stone, which the checks wait for
     */
    @Inject
    public SanitizerSchedule(final SanitizerBean sanitizerBean, final DatabaseStartup databaseStartup) {
        this(sanitizerBean, databaseStartup, Settings.getInstance(), System::nanoTime);
    }

    /**
     * Constructor with all dependencies, for testing.
     *
     * @param sanitizerBean   The EDS Sanitizer Bean
     * @param databaseStartup The start of the stone, which the checks wait for
     * @param settings        The EDS Settings
     * @param nanos           The clock, as {@link System#nanoTime()}
     */
    SanitizerSchedule(final SanitizerBean sanitizerBean, final DatabaseStartup databaseStartup, final Settings settings, final LongSupplier nanos) {
        this.sanitizerBean = sanitizerBean;
        this.databaseStartup = databaseStartup;
        this.settings = settings;
        this.nanos = nanos;
    }

    /**
     * <p>Asks each minute whether a Sanity check is due, and runs it, so the
     * start of the stone doesn't wait for a check, and a check which fails
     * can't stop the start.</p>
     *
     * <p>Nothing is done before the start is over
     * ({@link DatabaseStartup#isStartOver()}): on a new database the tables
     * may not exist yet, and the load of the MasterKey may write rows which a
     * run deletes. The checks need no key, so a locked stone runs them too.</p>
     *
     * <p>A run which fails is not repeated before the next one is due. One
     * which another stone has the claim of is asked for again each minute.</p>
     */
    @Scheduled(identity = "eds-sanitizer", every = "1m", delayed = "10s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void runSanitizing() {
        if (databaseStartup.isStartOver()) {
            if (!begun && !settings.hasSanityStartup()) {
                // No check after the start: the first one is due an hour from now.
                begin();
            }
            if (!begun || (nanos.getAsLong() - lastBegan >= INTERVAL_NANOS)) {
                runWithClaim();
            }
        }
    }

    /** One stone of the database does it at a time; the others leave it to that one. */
    private void runWithClaim() {
        try (Claims.Claim claim = Claims.tryClaim(Claims.SANITY, 0)) {
            if (claim != null) {
                // Before the run, so one which fails is not repeated each minute.
                begin();
                sanitizerBean.sanitize();
            }
        }
    }

    private void begin() {
        lastBegan = nanos.getAsLong();
        begun = true;
    }
}
