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
import java.util.function.Supplier;

/**
 * <p>What the core knows of the request at hand and the HTTP layer needs for its answer: whose request it is, and whether it
 * changes something. The core is independent of the HTTP layer, so the layer keeps one of these with each request and installs
 * who finds it ({@link #install(Supplier)}), as for the {@link RequestSource}. A thread which handles no request (the stone's own
 * jobs, a frame of a WebSocket, the tests) is given one which nobody reads.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RequestFacts {

    /** The name the HTTP layer keeps the facts of a request under. */
    public static final String PARAMETER = "eds.facts";
    /** The ID of no Member. */
    public static final long NO_MEMBER = 0;

    private static final AtomicReference<Supplier<RequestFacts>> PROVIDER = new AtomicReference<>();

    // Set by the worker which handles the request, and read by the filters of its answer, which may run on another thread.
    private volatile long memberId = NO_MEMBER;
    private volatile boolean counted = false;
    private volatile boolean changing = false;

    /**
     * Installs who finds the facts of the request at hand; null removes it.
     *
     * @param provider Gives the facts of the request at hand, or null
     */
    public static void install(final Supplier<RequestFacts> provider) {
        PROVIDER.set(provider);
    }

    /**
     * The facts of the request at hand.
     *
     * @return The facts, never null
     */
    public static RequestFacts current() {
        final Supplier<RequestFacts> provider = PROVIDER.get();
        final RequestFacts found = (provider != null) ? provider.get() : null;

        return (found != null) ? found : new RequestFacts();
    }

    /**
     * The request is of this Member, whose credential was right.
     *
     * @param id The ID of the Member in the database
     */
    public void member(final long id) {
        memberId = id;
    }

    /**
     * Whose request it is.
     *
     * @return The ID of the Member in the database, {@link #NO_MEMBER} if it is of none, as with a status key
     */
    public long memberId() {
        return memberId;
    }

    /** The request is counted for the status of the stone when it is answered, with whose it is. */
    public void countedWithItsAnswer() {
        counted = true;
    }

    /**
     * Whether the request is counted when it is answered.
     *
     * @return True if it was told so
     */
    public boolean isCountedWithItsAnswer() {
        return counted;
    }

    /** The request asks for a change, with a method which also reads. */
    public void changes() {
        changing = true;
    }

    /**
     * Whether the request asks for a change.
     *
     * @return True if it was told so
     */
    public boolean isChanging() {
        return changing;
    }
}
