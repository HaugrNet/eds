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
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.MasterKeyRotationBean;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Runs the job which replaces the MasterKey in the background (RUNTIME.md,
 * "Replacing the MasterKey"): when the Stone Administrator's request is
 * committed, and again each minute while a replacement is under way, so a job
 * which stopped (a failure, a restart, or the death of the stone which ran it)
 * is taken up by a stone of the database. The same check brings the MasterKeys
 * of the stone to what the database says, if a message of another stone was
 * missed.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class MasterKeyRotationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(MasterKeyRotationRunner.class);

    private final MasterKeyRotationBean bean;
    private final ManagementBean management;
    private final ExecutorService jobs = Executors.newVirtualThreadPerTaskExecutor();

    @Inject
    public MasterKeyRotationRunner(final MasterKeyRotationBean bean, final ManagementBean management) {
        this.bean = bean;
        this.management = management;
    }

    void start(@Observes final StartupEvent event) {
        MasterKeyRotations.install(this::run);
    }

    private void run() {
        try {
            jobs.execute(bean::run);
        } catch (RejectedExecutionException e) {
            // The stone stops; the replacement continues after its start.
            LOGGER.debug("The replacement of the MasterKey isn't started, as the stone stops.", e);
            MasterKeyRotations.finished();
        }
    }

    /**
     * Looks at what the database says about the MasterKeys, and takes up the replacement if there is one to take up.
     */
    @Scheduled(identity = "eds-masterkey-watch", every = "1m", delayed = "30s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void watch() {
        if (MasterKey.getInstance().isUnlocked() && management.reloadMasterKey()) {
            MasterKeyRotations.start();
        }
    }

    void stop(@Observes final ShutdownEvent event) {
        MasterKeyRotations.install(null);
        jobs.shutdownNow();
    }
}
