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
import io.vertx.core.http.HttpHeaders;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * <p>The caching of the files of the PWA in {@code assets/}: they have a hash
 * of their content in their name and never change, so a browser or a cache
 * may keep them for a year. Only an answer with the file is kept so; an
 * answer without it (404 of a name this build doesn't have, an error) is not
 * kept at all, or a name asked for before its build was live, or of a stone
 * of an older build during an update, would stay missing for a year.</p>
 *
 * <p>The decision is made when the headers are written, by the status of the
 * answer, which a header filter of the configuration can't see.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class AssetCache {

    // After the transport, as the headers of the API.
    private static final int PRIORITY = 1500;
    private static final String ASSETS = "/assets/";
    static final String KEPT = "public, immutable, max-age=31536000";
    static final String NOT_KEPT = "no-store";
    private static final int OK = 200;
    private static final int PARTIAL = 206;
    private static final int NOT_MODIFIED = 304;

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(this::check, PRIORITY);
    }

    void check(final RoutingContext context) {
        final String path = context.normalizedPath();
        if ((path != null) && path.startsWith(ASSETS)) {
            context.addHeadersEndHandler(_ -> context.response().headers().set(HttpHeaders.CACHE_CONTROL, cacheControl(context.response().getStatusCode())));
        }
        context.next();
    }

    /**
     * The caching of an answer for a file of {@code assets/}.
     *
     * @param status The status of the answer
     * @return The value of Cache-Control
     */
    static String cacheControl(final int status) {
        return ((status == OK) || (status == PARTIAL) || (status == NOT_MODIFIED)) ? KEPT : NOT_KEPT;
    }
}
