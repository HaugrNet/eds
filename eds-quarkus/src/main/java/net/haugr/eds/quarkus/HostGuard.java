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

import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * <p>Refuses a request which has no usable authority, that is no {@code Host} header or one which can't be read, with 400,
 * before anything of it is handled. The HTTP layer refuses such a request of HTTP/1.1 itself, but lets one of
 * HTTP/1.0 through, and the JAX-RS layer, which builds the URI of the request from the authority, then fails with an internal
 * error (500, with an ERROR and a stack trace in the log) where the client is at fault. HTTP/1.0 without or with an illegal
 * {@code Host} is thereby refused as HTTP/1.1 is. The answer is the bare 400 of the HTTP layer, with no return code and without
 * the headers of the API.</p>
 *
 * <p>It runs before every other route filter of this module except {@link ClosedConnectionGuard} (the HTTP layer's own check of
 * the authority runs earlier still), so a plain request without a usable authority is told 400 and not 426 or the redirect of {@link SecureTransport}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class HostGuard {

    // Before every other route filter of this module except ClosedConnectionGuard, so nothing of a request without an authority is read.
    private static final int PRIORITY = 2600;
    private static final int BAD_REQUEST = 400;

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(HostGuard::check, PRIORITY);
    }

    static void check(final RoutingContext context) {
        if (context.request().authority() == null) {
            context.fail(BAD_REQUEST);
        } else {
            context.next();
        }
    }
}
