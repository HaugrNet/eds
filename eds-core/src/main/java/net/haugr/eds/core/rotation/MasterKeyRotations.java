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
package net.haugr.eds.core.rotation;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <p>Where the job which replaces the MasterKey is started and what it tells
 * (RUNTIME.md, "Replacing the MasterKey"), for the runtime to install: the
 * start of the job on a thread of its own, and the message to the other stones of
 * the database. One job runs on a stone at a time; across stones, the claim
 * of the database ({@link net.haugr.eds.core.peers.Claims#MASTERKEY}) says
 * which.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class MasterKeyRotations {

    private static final AtomicReference<Runnable> RUNNER = new AtomicReference<>();
    private static final AtomicReference<Runnable> TELLER = new AtomicReference<>();
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final AtomicLong REMAINING = new AtomicLong(-1);

    private MasterKeyRotations() {
        // Utility class.
    }

    /**
     * Installs what starts the job, on a thread of its own, which calls {@link #finished} when it ends.
     *
     * @param starter The start, or null for none
     */
    public static void install(final Runnable starter) {
        RUNNER.set(starter);
    }

    /**
     * Installs what tells the other stones of the database that the MasterKeys changed.
     *
     * @param teller The teller, or null for none
     */
    public static void installTeller(final Runnable teller) {
        TELLER.set(teller);
    }

    /**
     * Starts the job, unless it runs here already, or there is no runner. The job finds out for itself whether there is
     * anything for it to do.
     *
     * @return True if it was started
     */
    public static boolean start() {
        final Runnable starter = RUNNER.get();
        if ((starter == null) || !RUNNING.compareAndSet(false, true)) {
            return false;
        }
        try {
            starter.run();
        } catch (RuntimeException e) {
            RUNNING.set(false);
            throw e;
        }

        return true;
    }

    /** The job ended, or was not started after all. */
    public static void finished() {
        RUNNING.set(false);
    }

    /**
     * Whether the job runs on this stone.
     *
     * @return True if it does
     */
    public static boolean running() {
        return RUNNING.get();
    }

    /** Tells the other stones of the database that the MasterKeys changed: one is added, one took over or one is retired. */
    public static void tell() {
        final Runnable teller = TELLER.get();
        if (teller != null) {
            teller.run();
        }
    }

    /**
     * How many rows were left of another version at the end of the last pass of the job.
     *
     * @return The number, or -1 if no job has measured it
     */
    public static long remaining() {
        return REMAINING.get();
    }

    /**
     * Notes how many rows are left.
     *
     * @param remaining The number, or -1 if none is under way
     */
    public static void remaining(final long remaining) {
        REMAINING.set(remaining);
    }
}
