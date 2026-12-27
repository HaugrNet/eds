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

import jakarta.ws.rs.container.ContainerRequestContext;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;
import org.jboss.resteasy.reactive.server.core.CurrentRequestManager;

/**
 * A response filter of the test application which keeps the worker thread of a request that has the header {@value #HEADER}, before the
 * answer is written, until the test lets it go on; with the value {@value #BREAK} the last write of the answer then ends with an error,
 * as it does without memory. For every other request it does nothing.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public class BusyWorkerFilter {

    static final String HEADER = "X-Eds-Test-Busy";
    static final String BREAK = "break";

    private static final AtomicReference<CountDownLatch> GO_ON = new AtomicReference<>(new CountDownLatch(0));
    private static final AtomicReference<CountDownLatch> BUSY = new AtomicReference<>(new CountDownLatch(0));

    /**
     * Keeps the thread of a request which has the header.
     *
     * @param request The request, whose answer is not written yet
     */
    @ServerResponseFilter
    public void keep(final ContainerRequestContext request) throws InterruptedException {
        final String how = request.getHeaderString(HEADER);
        if (how != null) {
            final CountDownLatch until = GO_ON.get();
            BUSY.get().countDown();
            if (!until.await(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The test did not let the thread go on.");
            }
            if (BREAK.equals(how)) {
                CurrentRequestManager.get().setOutputStream(new Broken());
            }
        }
    }

    /** From now on requests are kept, and so many are waited for. */
    static void expect(final int requests) {
        GO_ON.set(new CountDownLatch(1));
        BUSY.set(new CountDownLatch(requests));
    }

    /** Waits until the expected requests are kept. */
    static boolean busy() throws InterruptedException {
        return BUSY.get().await(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    /** Lets them go on. */
    static void goOn() {
        GO_ON.get().countDown();
    }

    private static final class Broken extends OutputStream {

        @Override
        public void write(final int value) {
            // Nothing is written.
        }

        @Override
        public void close() {
            throw new OutOfMemoryError("The error of a test: the last write of an answer");
        }
    }
}
