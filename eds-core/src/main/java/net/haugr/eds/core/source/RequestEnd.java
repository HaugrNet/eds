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
package net.haugr.eds.core.source;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * <p>What is to be done when the request which is being handled has ended: the
 * core is independent of the HTTP layer, so the layer tells it, as it does the
 * {@link RequestSource}. The HTTP layer of the stone installs a registrar
 * ({@link #install(Consumer)}); {@link #onEnd(Runnable)} gives it an action.</p>
 *
 * <p>The request has ended when its response has ended, or the connection was
 * closed before: whichever comes first, and not when the last byte is on the
 * wire. The action runs once, on the thread which ends the response, or on the
 * thread of the connection which closed. It must be short and take no lock which
 * a request thread may hold while it waits for the end of a response. If the
 * connection was closed, the thread which handles the request may still be at
 * work: the action tells it to end, and leaves to it what it still uses.</p>
 *
 * <p>Without a registrar (the tests, a thread which handles no request) nothing
 * is registered, and whoever asked must see to the end of its work itself.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RequestEnd {

    private static final AtomicReference<Consumer<Runnable>> REGISTRAR = new AtomicReference<>();

    private RequestEnd() {
        // Utility class.
    }

    /**
     * Installs who runs an action when the request at hand has ended, for the
     * HTTP layer; null removes it.
     *
     * @param registrar Takes the action and runs it when the request at hand has ended, or null
     */
    public static void install(final Consumer<Runnable> registrar) {
        REGISTRAR.set(registrar);
    }

    /**
     * Has the action run when the request at hand has ended, answered or not.
     * The action must be safe to run again, as the caller may do the same itself
     * (and one which is registered after the request has ended runs at once);
     * nothing is done if no registrar is installed. If the registrar
     * fails, the action is run at once and the failure passes on.
     *
     * @param action What to do when the request has ended
     */
    public static void onEnd(final Runnable action) {
        final Consumer<Runnable> registrar = REGISTRAR.get();
        if (registrar != null) {
            try {
                registrar.accept(action);
            } catch (RuntimeException e) {
                // A registrar which failed has not kept the action: the caller's work must not wait for an end which is not told.
                action.run();
                throw e;
            }
        }
    }
}
