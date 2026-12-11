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

    // The key stores of the TLS bucket: PEM files, a PKCS#12 or a JKS file.
    private static final String[] KEY_STORES = { "quarkus.tls.stone.key-store.pem.0.cert", "quarkus.tls.stone.key-store.p12.path", "quarkus.tls.stone.key-store.jks.path" };
    // The keys of the HTTP layer for a certificate, which the TLS bucket ignores.
    private static final String[] LEGACY = { "quarkus.http.ssl.certificate.files", "quarkus.http.ssl.certificate.key-files", "quarkus.http.ssl.certificate.key-store-file" };

    private final TransportPolicy policy;

    /**
     * CDI Constructor.
     *
     * @param config The configuration: {@code eds.insecure.requests} ({@code EDS_INSECURE_REQUESTS}),
     *               {@code eds.public.host} ({@code EDS_PUBLIC_HOST}) and the key store of the TLS bucket of the stone, if any
     *               ({@code EDS_TLS_CERT} and {@code EDS_TLS_KEY}, see {@link TlsKeySelection})
     * @throws IllegalStateException If a key of the HTTP layer sets the certificate ({@code quarkus.http.ssl.certificate.*}, which the
     *                               TLS bucket ignores: the stone would have no HTTPS port), or if only one of the two variables is set
     */
    @Inject
    public SecureTransport(final Config config) {
        this(TransportPolicy.of(valueOf(config, "eds.insecure.requests"), certificateOf(config), valueOf(config, "eds.public.host")));
    }

    /**
     * Whether the stone has a certificate. The TLS bucket decides it: the
     * keys of the HTTP layer are silently ignored once the bucket is
     * selected, so a stone configured with them would answer plain requests
     * and have no HTTPS port, or the other way round.
     */
    private static boolean certificateOf(final Config config) {
        for (final String name : LEGACY) {
            if (valueOf(config, name) != null) {
                throw new IllegalStateException("The setting " + name + " is not used: the certificate of the stone is the files of " + TlsKeySelection.CERT_VARIABLE + " and "
                        + TlsKeySelection.KEY_VARIABLE + " (the TLS configuration 'stone' reads them).");
            }
        }
        if ((valueOf(config, TlsKeySelection.CERT_VARIABLE) == null) != (valueOf(config, TlsKeySelection.KEY_VARIABLE) == null)) {
            throw new IllegalStateException(TlsKeySelection.CERT_VARIABLE + " and " + TlsKeySelection.KEY_VARIABLE + " go together: set both for HTTPS, or none for plain HTTP.");
        }
        // Asked by name, not scanned: a value given by the environment is found by its name only.
        for (final String name : KEY_STORES) {
            if (valueOf(config, name) != null) {
                return true;
            }
        }

        return false;
    }

    /** The value of the property, null if it is absent or blank. */
    private static String valueOf(final Config config, final String name) {
        final String value = config.getConfigValue(name).getValue();

        return ((value == null) || value.isBlank()) ? null : value;
    }

    SecureTransport(final TransportPolicy policy) {
        this.policy = policy;
    }

    TransportPolicy policy() {
        return policy;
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
                context.response().setStatusCode(UPGRADE_REQUIRED).putHeader(HttpHeaders.UPGRADE, "TLS/1.3, HTTP/1.1")
                        .putHeader(HttpHeaders.CONNECTION, "Upgrade").putHeader(HttpHeaders.CONTENT_TYPE, "text/plain").end(REFUSED);
                break;
            default:
                context.next();
                break;
        }
    }
}
