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
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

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
     * @param insecureRequests {@code EDS_INSECURE_REQUESTS}, or empty
     * @param publicHost       {@code EDS_PUBLIC_HOST}, or empty
     * @param certificates     The TLS certificate files of the configuration, if any
     * @param keyStore         The TLS key store of the configuration, if any
     */
    @Inject
    public SecureTransport(@ConfigProperty(name = "eds.insecure.requests") final Optional<String> insecureRequests,
                           @ConfigProperty(name = "eds.public.host") final Optional<String> publicHost,
                           @ConfigProperty(name = "quarkus.http.ssl.certificate.files") final Optional<String> certificates,
                           @ConfigProperty(name = "quarkus.http.ssl.certificate.key-store-file") final Optional<String> keyStore) {
        this(TransportPolicy.of(insecureRequests.orElse(null), certificates.filter(files -> !files.isBlank()).isPresent()
                || keyStore.filter(file -> !file.isBlank()).isPresent(), publicHost.orElse(null)));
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
