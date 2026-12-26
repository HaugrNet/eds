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

    // Before every other route filter of this module except ClosedConnectionGuard, HostGuard and SourceFilter, so nothing more of a plain request is read.
    private static final int PRIORITY = 2000;
    private static final int PERMANENT_REDIRECT = 308;
    private static final int UPGRADE_REQUIRED = 426;
    private static final String STRICT_TRANSPORT_SECURITY = "Strict-Transport-Security";
    private static final String REFUSED = "This stone answers over HTTPS only.\n";

    // The key stores of the TLS bucket: PEM files, a PKCS#12 or a JKS file.
    private static final String[] KEY_STORES = { "quarkus.tls.stone.key-store.pem.0.cert", "quarkus.tls.stone.key-store.p12.path", "quarkus.tls.stone.key-store.jks.path" };
    // The keys of the HTTP layer for a certificate, which the TLS bucket ignores.
    private static final String[] LEGACY = { "quarkus.http.ssl.certificate.files", "quarkus.http.ssl.certificate.key-files", "quarkus.http.ssl.certificate.key-store-file" };

    private static final String HTTP2 = "quarkus.http.http2";
    private static final String PROXY_PROTOCOL = "quarkus.http.proxy.use-proxy-protocol";

    private final TransportPolicy policy;

    /**
     * CDI Constructor.
     *
     * @param config The configuration: {@code eds.insecure.requests} ({@code EDS_INSECURE_REQUESTS}),
     *               {@code eds.public.host} ({@code EDS_PUBLIC_HOST}) and the key store of the TLS bucket
     *               of the stone, if any ({@code EDS_TLS_CERT} and {@code EDS_TLS_KEY}, see {@link TlsKeySelection})
     * @throws IllegalStateException If a key of the HTTP layer sets the certificate
     *                               ({@code quarkus.http.ssl.certificate.*}, which the TLS bucket ignores: the stone
     *                               would have no HTTPS port); if only one of the two variables is set; if
     *                               {@code EDS_INSECURE_REQUESTS=disabled} and the HTTP layer would still open the
     *                               plain port ({@code quarkus.http.insecure-requests} is not {@code disabled}: the
     *                               value is in a file of {@code quarkus.config.locations}, or
     *                               {@code QUARKUS_HTTP_INSECURE_REQUESTS} contradicts it); if both variables are set
     *                               and the TLS configuration of the stone has no key store (the same file); or if
     *                               {@code EDS_INSECURE_REQUESTS=disabled} and there is no certificate, which leaves
     *                               nothing to serve; or if {@code quarkus.http.http2} or {@code quarkus.http.proxy.use-proxy-protocol}
     *                               is not {@code false}
     */
    @Inject
    public SecureTransport(final Config config) {
        this(policyOf(config));
    }

    private static TransportPolicy policyOf(final Config config) {
        checkTheProtocol(config);
        checkCertificateSettings(config);
        final String choice = valueOf(config, PlainHttpSelection.PROPERTY);
        final boolean disabled = "disabled".equals(PlainHttpSelection.forHttpLayer(choice));
        if (disabled) {
            checkThePlainPortCloses(config);
        }
        final boolean certificate = certificateOf(config);
        if (disabled && !certificate) {
            throw new IllegalStateException(PlainHttpSelection.VARIABLE + "=disabled needs a TLS certificate ("
                    + TlsKeySelection.CERT_VARIABLE + " and " + TlsKeySelection.KEY_VARIABLE
                    + "): without one the stone would serve nothing.");
        }

        return TransportPolicy.of(choice, certificate, valueOf(config, "eds.public.host"));
    }

    /**
     * The stone speaks HTTP/1.1 only: its limits do not bound the streams of a connection of HTTP/2. The setting of the
     * HTTP layer can be changed at the start, so a stone which was told to speak HTTP/2 does not start. Nor does one which was
     * told to read the PROXY protocol: its first bytes are not HTTP, and {@link HeadGuard} would be off without a word.
     */
    private static void checkTheProtocol(final Config config) {
        if (config.getOptionalValue(HTTP2, Boolean.class).orElse(false)) {
            throw new IllegalStateException("The stone speaks HTTP/1.1 only, and " + HTTP2 + " is not false:"
                    + " remove the setting (QUARKUS_HTTP_HTTP2 in the environment).");
        }
        if (config.getOptionalValue(PROXY_PROTOCOL, Boolean.class).orElse(false)) {
            throw new IllegalStateException("The stone does not read the PROXY protocol, and " + PROXY_PROTOCOL + " is not false:"
                    + " remove the setting (QUARKUS_HTTP_PROXY_USE_PROXY_PROTOCOL in the environment)"
                    + " and let the proxy name the client in X-Forwarded-For (EDS_TRUSTED_PROXIES).");
        }
    }

    /**
     * The policy was told no plain HTTP: the HTTP layer must say the same. A file of quarkus.config.locations is
     * seen by this configuration and not by the factory which tells the HTTP layer, so without this the plain
     * port would be open.
     */
    private static void checkThePlainPortCloses(final Config config) {
        final String found = valueOf(config, PlainHttpSelection.HTTP_LAYER);
        if (!"disabled".equals(PlainHttpSelection.forHttpLayer(found))) {
            throw new IllegalStateException(PlainHttpSelection.VARIABLE
                    + "=disabled would not close the plain port: the HTTP layer has "
                    + PlainHttpSelection.HTTP_LAYER + "=" + ((found == null) ? "(not set)" : found) + ". Set "
                    + PlainHttpSelection.VARIABLE + " in the environment, in a .env file in the working directory"
                    + " of the process (that is where it is read from, not beside the JAR),"
                    + " in config/application.properties there or in application.properties;"
                    + " a file given by quarkus.config.locations is not read in time for it."
                    + " If QUARKUS_HTTP_INSECURE_REQUESTS is set, remove it or set it to disabled.");
        }
    }

    /**
     * The settings of the certificate which stop the start: the old keys of the HTTP layer, which the TLS bucket
     * ignores (the stone would answer plain requests and have no HTTPS port, or the other way round), and only
     * one of the two variables.
     */
    private static void checkCertificateSettings(final Config config) {
        for (final String name : LEGACY) {
            if (valueOf(config, name) != null) {
                throw new IllegalStateException("The setting " + name
                        + " is not used: the certificate of the stone is the files of "
                        + TlsKeySelection.CERT_VARIABLE + " and " + TlsKeySelection.KEY_VARIABLE
                        + " (the TLS configuration 'stone' reads them).");
            }
        }
        if ((valueOf(config, TlsKeySelection.CERT_VARIABLE) == null)
                != (valueOf(config, TlsKeySelection.KEY_VARIABLE) == null)) {
            throw new IllegalStateException(TlsKeySelection.CERT_VARIABLE + " and " + TlsKeySelection.KEY_VARIABLE
                    + " go together: set both for HTTPS, or none for plain HTTP.");
        }
    }

    /**
     * Whether the stone has a certificate: the TLS bucket decides it. Both variables set and no key store in the
     * bucket means the files were given where the factory of the bucket does not look (a file of
     * quarkus.config.locations): the stone would serve plain HTTP and no HTTPS, silently.
     */
    private static boolean certificateOf(final Config config) {
        // Asked by name, not scanned: a value given by the environment is found by its name only.
        for (final String name : KEY_STORES) {
            if (valueOf(config, name) != null) {
                return true;
            }
        }
        if (valueOf(config, TlsKeySelection.CERT_VARIABLE) != null) {
            throw new IllegalStateException(TlsKeySelection.CERT_VARIABLE + " and " + TlsKeySelection.KEY_VARIABLE
                    + " are set but the TLS configuration 'stone' has no key store: set them in the environment,"
                    + " in a .env file in the working directory of the process, in config/application.properties"
                    + " or in application.properties; a file given by quarkus.config.locations"
                    + " is not read in time for them.");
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
