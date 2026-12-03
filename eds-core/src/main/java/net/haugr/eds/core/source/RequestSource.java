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
 * <p>The source of the request which is being handled: the address it comes
 * from, as {@link TrustedProxies} says it, e.g. {@code 203.0.113.7} or, for
 * IPv6, the /64 prefix {@code 2001:db8:1:2::/64}. The core is independent of
 * the HTTP layer, so the layer tells it: the HTTP layer of the stone installs
 * a provider which reads the source from the request at hand
 * ({@link #install(Supplier)}); {@link #with(String)} sets it for the calling
 * thread, as the tests do. The socket layer does not call it: it keeps the
 * source of a connection from the request parameter
 * {@value #PARAMETER}.</p>
 *
 * <p>The source is what the limits of the stone for requests nobody has
 * authenticated are kept by (the passphrase places, the WebSockets which wait
 * for their AUTH). Nothing which is of any other account depends on it. A
 * thread which handles no request of a source (the stone's own jobs, the
 * tests) has none: {@link #current()} is null, and the limits by source do
 * not apply.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RequestSource {

    /** The name the HTTP layer keeps the source of a request under, also as the request parameter of a WebSocket. */
    public static final String PARAMETER = "eds.source";

    private static final ThreadLocal<String> LOCAL = new ThreadLocal<>();
    private static final AtomicReference<Supplier<String>> PROVIDER = new AtomicReference<>();

    private RequestSource() {
        // Utility class.
    }

    /** A source set for the calling thread; closing it sets back what was. */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Installs where the source of the request at hand is read from, for the
     * HTTP layer, which has the request on the threads it chooses; null
     * removes it.
     *
     * @param provider Gives the source of the request at hand, or null
     */
    public static void install(final Supplier<String> provider) {
        PROVIDER.set(provider);
    }

    /**
     * The source of the request at hand.
     *
     * @return The source, or null if the thread handles no request of one
     */
    public static String current() {
        final String set = LOCAL.get();
        if (set != null) {
            return set;
        }
        final Supplier<String> provider = PROVIDER.get();

        return (provider != null) ? provider.get() : null;
    }

    /**
     * Sets the source for the calling thread until the scope is closed.
     *
     * @param source The source, or null for none
     * @return The scope, to close when the work for the source is done
     */
    public static Scope with(final String source) {
        final String before = LOCAL.get();
        LOCAL.set(source);

        return () -> {
            if (before == null) {
                LOCAL.remove();
            } else {
                LOCAL.set(before);
            }
        };
    }
}
