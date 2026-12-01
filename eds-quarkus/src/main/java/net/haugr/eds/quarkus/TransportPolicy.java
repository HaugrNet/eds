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

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * <p>What the stone does with a request which comes over plain HTTP, and
 * what it tells over HTTPS. The rule, from the configuration only:</p>
 *
 * <ul>
 *   <li>Without a TLS certificate the stone is plain HTTP (a quick start, the
 *       tests, or a stone behind a proxy which does the TLS), and nothing is
 *       redirected.</li>
 *   <li>With a certificate, plain requests are redirected to HTTPS by default,
 *       to the configured public host name ({@code EDS_PUBLIC_HOST}) and never
 *       to the {@code Host} header of the request, which the client chooses.
 *       Without a public host name there is nowhere to redirect to, so a plain
 *       request is refused with 426. {@code EDS_INSECURE_REQUESTS} says
 *       otherwise: {@code enabled} keeps plain HTTP as it is, {@code disabled}
 *       opens no plain port at all, {@code redirect} is the default with a
 *       certificate.</li>
 *   <li>Answers over HTTPS carry {@code Strict-Transport-Security}, so a
 *       browser which was told once uses HTTPS only.</li>
 * </ul>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TransportPolicy {

    /** What to do with a request which came over plain HTTP. */
    enum Plain {
        /** Answer it as any other. */
        PASS,
        /** Redirect it to the public host name, over HTTPS. */
        REDIRECT,
        /** Refuse it: it can't be redirected, as the stone isn't told its public host name. */
        UPGRADE_REQUIRED
    }

    /** The answer to a plain request. */
    record Answer(Plain plain, String location) {
    }

    /** How long a browser is told to use HTTPS only: a year. */
    static final String STRICT_TRANSPORT_SECURITY = "max-age=31536000";

    // A host name or an IPv4 address; nothing a header or a URL could be broken by.
    private static final Pattern HOST_NAME = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?");
    // An IPv6 address, which stands in brackets in a host.
    private static final Pattern IPV6 = Pattern.compile("\\[[0-9A-Fa-f:.]{2,45}]");
    private static final Pattern PORT = Pattern.compile("\\d{1,5}");
    // The path and query of a request, as the client sent them, which go into the Location unchanged.
    private static final Pattern TARGET = Pattern.compile("/[\\x21-\\x7E]*");

    private final boolean redirect;
    private final String publicHost;

    private TransportPolicy(final boolean redirect, final String publicHost) {
        this.redirect = redirect;
        this.publicHost = publicHost;
    }

    /**
     * The policy of the configuration.
     *
     * @param insecureRequests {@code enabled}, {@code redirect}, {@code disabled}, or blank for the default
     * @param certificate      True if a TLS certificate is configured
     * @param publicHost       The public host name of the stone, with a port if it isn't 443, or blank
     * @return The policy
     * @throws IllegalStateException if a value is invalid, or the stone is to redirect without a certificate
     */
    static TransportPolicy of(final String insecureRequests, final boolean certificate, final String publicHost) {
        final String host = (publicHost != null) ? publicHost.trim() : "";
        if (!host.isEmpty() && !isHost(host)) {
            throw new IllegalStateException("EDS_PUBLIC_HOST is a host name, an IP address or an IPv6 address in brackets, with a port if it isn't 443; no scheme and no path.");
        }
        final String mode = (insecureRequests != null) ? insecureRequests.trim().toLowerCase(Locale.ROOT) : "";
        final boolean redirects;
        switch (mode) {
            case "":
                redirects = certificate;
                break;
            case "redirect":
                if (!certificate) {
                    throw new IllegalStateException("EDS_INSECURE_REQUESTS=redirect needs a TLS certificate (EDS_TLS_CERT and EDS_TLS_KEY).");
                }
                redirects = true;
                break;
            case "enabled", "disabled":
                redirects = false;
                break;
            default:
                throw new IllegalStateException("EDS_INSECURE_REQUESTS is enabled, redirect or disabled, not '" + mode + "'.");
        }

        return new TransportPolicy(redirects, host);
    }

    /** True for a host name, an IPv4 address or an IPv6 address in brackets, with an optional port. */
    private static boolean isHost(final String host) {
        final boolean bracketed = host.startsWith("[");
        // Where the address ends, and the port, if any, begins.
        final int end = bracketed ? (host.indexOf(']') + 1) : host.indexOf(':');
        if (bracketed && (end == 0)) {
            return false;
        }
        final String address = (end >= 0) ? host.substring(0, end) : host;
        final String rest = (end >= 0) ? host.substring(end) : "";
        final boolean addressIsValid = bracketed ? IPV6.matcher(address).matches() : HOST_NAME.matcher(address).matches();

        return addressIsValid && (rest.isEmpty() || ((rest.charAt(0) == ':') && PORT.matcher(rest.substring(1)).matches()));
    }

    /**
     * What to answer a request which came over plain HTTP.
     *
     * @param path  The path of the request, as it was sent
     * @param query The query of the request, as it was sent, or null
     * @return The answer, with the location to redirect to if it is a redirect
     */
    Answer plain(final String path, final String query) {
        if (!redirect) {
            return new Answer(Plain.PASS, null);
        }
        final String target = (query != null) ? (path + '?' + query) : path;
        if (publicHost.isEmpty() || (path == null) || !TARGET.matcher(target).matches()) {
            return new Answer(Plain.UPGRADE_REQUIRED, null);
        }

        return new Answer(Plain.REDIRECT, "https://" + publicHost + target);
    }
}
