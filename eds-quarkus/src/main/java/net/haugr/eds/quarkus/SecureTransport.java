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
import io.vertx.core.http.HttpServerRequest;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.Config;

/**
 * <p>Redirects the requests which come over plain HTTP to HTTPS, and adds
 * {@code Strict-Transport-Security} to what is answered over HTTPS, as the
 * {@link TransportPolicy} says. The redirect goes to the public host name of
 * the configuration, never to the {@code Host} header, which the client
 * chooses: the redirect of the HTTP layer follows that header.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class SecureTransport {

    // Before every other filter, so nothing of a plain request is read.
    private static final int PRIORITY = 2000;
    private static final int PERMANENT_REDIRECT = 308;
    private static final int UPGRADE_REQUIRED = 426;
    private static final String STRICT_TRANSPORT_SECURITY = "Strict-Transport-Security";
    private static final String REFUSED = "This stone answers over HTTPS only.\n";

    private final TransportPolicy policy;

    /**
     * CDI Constructor.
     *
     * @param config The configuration: {@code eds.insecure.requests} ({@code EDS_INSECURE_REQUESTS}),
     *               {@code eds.public.host} ({@code EDS_PUBLIC_HOST}) and the TLS certificate files or key store, if any
     */
    @Inject
    public SecureTransport(final Config config) {
        this(TransportPolicy.of(valueOf(config, "eds.insecure.requests"),
                (valueOf(config, "quarkus.http.ssl.certificate.files") != null) || (valueOf(config, "quarkus.http.ssl.certificate.key-store-file") != null),
                valueOf(config, "eds.public.host")));
    }

    /** The value of the property, null if it is absent or blank. */
    private static String valueOf(final Config config, final String name) {
        return config.getOptionalValue(name, String.class).filter(value -> !value.isBlank()).orElse(null);
    }

    SecureTransport(final TransportPolicy policy) {
        this.policy = policy;
    }

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(this::check, PRIORITY);
    }

    void check(final RoutingContext context) {
        final HttpServerRequest request = context.request();
        if (request.isSSL()) {
            context.addHeadersEndHandler(_ -> context.response().headers().set(STRICT_TRANSPORT_SECURITY, TransportPolicy.STRICT_TRANSPORT_SECURITY));
            context.next();
            return;
        }

        final TransportPolicy.Answer answer = policy.plain(request.path(), request.query());
        switch (answer.plain()) {
            case REDIRECT:
                context.response().setStatusCode(PERMANENT_REDIRECT).putHeader(HttpHeaders.LOCATION, answer.location())
                        .putHeader(HttpHeaders.CONTENT_LENGTH, "0").end();
                break;
            case UPGRADE_REQUIRED:
                context.response().setStatusCode(UPGRADE_REQUIRED).putHeader(HttpHeaders.UPGRADE, "TLS/1.2, HTTP/1.1")
                        .putHeader(HttpHeaders.CONNECTION, "Upgrade").putHeader(HttpHeaders.CONTENT_TYPE, "text/plain").end(REFUSED);
                break;
            default:
                context.next();
                break;
        }
    }
}
