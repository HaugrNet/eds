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
package net.haugr.eds.core.stream;

import java.io.IOException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The time a client has to take what is written to it (AVAIL-1). A write
 * to the response blocks while the client's receive window is full, and a
 * client which doesn't read keeps it full for good, and the thread, and the
 * connection of the database of its download, blocked with it. A deadline
 * interrupts the thread which writes if the write isn't done in time, which
 * ends the write with an exception.</p>
 *
 * <p>The thread is only interrupted while it is in the write: the deadline
 * is ended under the same lock which the interrupt takes, and if the
 * interrupt came, it is cleared there, so it doesn't reach the database
 * which follows.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class WriteDeadline {

    private static final Logger LOGGER = LoggerFactory.getLogger(WriteDeadline.class);
    private static final WriteDeadline NONE = new WriteDeadline(null, 0);

    /** The thread which waits for the deadlines, as there is only ever need of one. */
    private static final class Timer {
        private static final ScheduledThreadPoolExecutor EXECUTOR = new ScheduledThreadPoolExecutor(1, task -> {
            final Thread thread = new Thread(task, "eds-stream-write-deadline");
            thread.setDaemon(true);
            return thread;
        });

        static {
            // A write which ends in time is the rule, and takes its deadline with it.
            EXECUTOR.setRemoveOnCancelPolicy(true);
        }

        private Timer() {
            // Holder of the executor.
        }
    }

    private final Thread thread;
    private final long timeoutNanos;
    private ScheduledFuture<?> future = null;
    private boolean ended = false;
    private boolean expired = false;

    private WriteDeadline(final Thread thread, final long timeoutNanos) {
        this.thread = thread;
        this.timeoutNanos = timeoutNanos;
    }

    /**
     * Starts the deadline of a write by the calling thread.
     *
     * @param timeoutNanos How long the write may take; 0 or less for no limit
     * @return The deadline, to end when the write is done
     */
    static WriteDeadline start(final long timeoutNanos) {
        if (timeoutNanos <= 0) {
            return NONE;
        }

        final WriteDeadline deadline = new WriteDeadline(Thread.currentThread(), timeoutNanos);
        deadline.future = Timer.EXECUTOR.schedule(deadline::expire, timeoutNanos, TimeUnit.NANOSECONDS);
        return deadline;
    }

    private synchronized void expire() {
        if (!ended) {
            expired = true;
            thread.interrupt();
        }
    }

    /**
     * Ends the deadline: the write is over, however it ended. An interrupt
     * of the deadline is cleared.
     *
     * @return Whether the deadline passed before the write was over
     */
    synchronized boolean end() {
        if (this == NONE) {
            return false;
        }
        ended = true;
        future.cancel(false);
        if (expired) {
            // Ours, and not for the database which follows.
            Thread.interrupted();
        }
        return expired;
    }

    /**
     * The exception for a failed write, which ends the deadline.
     *
     * @param cause What the write threw
     * @return The client going away, or not taking the content in time
     */
    ContentStreamer.ClientAbortException failed(final IOException cause) {
        if (end()) {
            LOGGER.info("A download was ended: the client did not take the content within {} seconds (eds.stream.write.timeout.seconds).",
                    TimeUnit.NANOSECONDS.toSeconds(timeoutNanos));
            return new ContentStreamer.ClientAbortException(new IOException("The client did not take the content within " + TimeUnit.NANOSECONDS.toSeconds(timeoutNanos)
                    + " seconds.", cause));
        }
        return new ContentStreamer.ClientAbortException(cause);
    }
}
