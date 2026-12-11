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
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpHeaders;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.Map;
import java.util.regex.Pattern;
import net.haugr.eds.api.common.Constants;

/**
 * <p>The security headers of every answer under {@code /api}, the errors of
 * the HTTP layer (404, 413) included: the answers hold session tokens, public
 * keys and vaults, so no cache keeps them, nothing sniffs them for another
 * type, and no page frames them or sends the address they came from.</p>
 *
 * <p>A header is only set where the endpoint set none, so the content
 * endpoints keep their own ({@code Cache-Control: private, no-store}, a
 * policy which locks the content down, {@code Referrer-Policy}), and an
 * answer is never given a header twice. The headers of the PWA are of its own
 * paths (application.properties).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class ApiHeaders {

    // After the transport (which refuses plain requests first), before the body limit, which answers some of them.
    private static final int PRIORITY = 1500;
    private static final String PREFIX = Constants.REST_API + '/';
    private static final String WEBSOCKET = "websocket";
    private static final Pattern SLASHES = Pattern.compile("/{2,}");
    private static final Map<String, String> HEADERS = Map.of(
            "Cache-Control", "no-store",
            "X-Content-Type-Options", "nosniff",
            "Referrer-Policy", "no-referrer",
            "X-Frame-Options", "DENY",
            // JSON is no page: nothing of it is loaded or run, and it can't be framed.
            "Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(this::check, PRIORITY);
    }

    void check(final RoutingContext context) {
        if (isApi(context.request().path(), context.normalizedPath()) && !isSocketUpgrade(context)) {
            // When the headers are written, which is after the endpoint chose its own.
            context.addHeadersEndHandler(_ -> add(context.response().headers()));
        }
        context.next();
    }

    /**
     * Whether a request is of the API. The router takes the path after it is
     * normalised ({@code //api/v1}, {@code /./api/v1}, {@code /x/../api/v1}
     * and {@code /%61pi/v1} reach the endpoints of {@code /api/v1}), so the
     * decision is made on that, with repeated slashes collapsed, and on the
     * path as it was sent: either of the API is enough.
     * Such a path is refused by {@link PlainPath} before this runs, which sets these headers on its answer itself.
     *
     * @param raw        The path as the request has it
     * @param normalized The path as the router takes it
     * @return True if the answer gets the headers of the API
     */
    static boolean isApi(final String raw, final String normalized) {
        return under(raw) || under(normalized);
    }

    private static boolean under(final String path) {
        if (path == null) {
            return false;
        }
        final String collapsed = SLASHES.matcher(path).replaceAll("/");

        return collapsed.startsWith(PREFIX) || collapsed.equals(Constants.REST_API);
    }

    /**
     * Only the upgrade of the WebSocket of the stone is left alone: its 101
     * answer is no answer of the API. Any other request with an Upgrade
     * header is answered as any other.
     */
    private static boolean isSocketUpgrade(final RoutingContext context) {
        final String upgrade = context.request().getHeader(HttpHeaders.UPGRADE);
        return (upgrade != null) && WEBSOCKET.equalsIgnoreCase(upgrade.trim())
                && Constants.WS_SOCKET.equals(SLASHES.matcher(context.normalizedPath()).replaceAll("/"));
    }

    static void add(final MultiMap headers) {
        for (final Map.Entry<String, String> header : HEADERS.entrySet()) {
            if (!headers.contains(header.getKey())) {
                headers.set(header.getKey(), header.getValue());
            }
        }
    }
}
