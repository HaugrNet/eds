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

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.eclipse.microprofile.config.Config;
import org.jboss.logging.Logger;

/**
 * <p>Warns once at the start if the certificate the stone serves is expired, is
 * not valid yet or expires within 30 days (browsers refuse it, and HSTS, which
 * lasts a year, keeps them out), or has no P-384 key. The baseline of EDS is 384 bits (P-384, SHA-384, AES-256), but a
 * certificate of an RSA or P-256 key works with the TLS 1.3 settings of the
 * stone, and the certificate is often what a certificate authority gives:
 * the stone does not refuse it. Only the public key of the certificate which
 * is served (the first of the file) is looked at: what signs it is the
 * choice of the authority, not of the operator.</p>
 *
 * <p>The stone does not restrict the signature schemes of the handshake
 * ({@code jdk.tls.server.SignatureSchemes}): with it a certificate of another
 * key type makes every handshake fail while the stone starts.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class TlsCertificateCheck {

    private static final Logger LOGGER = Logger.getLogger(TlsCertificateCheck.class);
    /** The warning of a certificate which ends within this time. */
    private static final Duration SOON = Duration.ofDays(30);

    private final Config config;

    /**
     * CDI Constructor.
     *
     * @param config The configuration, which holds the certificate file of the TLS bucket if there is one
     */
    @Inject
    public TlsCertificateCheck(final Config config) {
        this.config = config;
    }

    void start(@Observes final StartupEvent event) {
        final String file = config.getConfigValue(TlsKeySelection.CERT_KEY).getValue();
        if ((file != null) && !file.isBlank()) {
            final String warning = warningOf(file.trim());
            if (warning != null) {
                LOGGER.warn(warning);
            }
        }
    }

    private static String warningOf(final String name) {
        try {
            return warningFor(Path.of(name));
        } catch (InvalidPathException _) {
            return TlsKeySelection.CERT_VARIABLE + " is no file name, so the certificate can not be read.";
        }
    }

    /**
     * The warning for the certificate of a file.
     *
     * @param file The certificate file, the certificate which is served first
     * @return The warning, null if the certificate is valid for more than 30 days and its public key is an EC key on secp384r1
     */
    static String warningFor(final Path file) {
        return warningFor(file, Instant.now());
    }

    /**
     * The warning for the certificate of a file, at a given time.
     *
     * @param file The certificate file, the certificate which is served first
     * @param now  The time to check the dates against
     * @return The warning, null if there is none
     */
    static String warningFor(final Path file, final Instant now) {
        try (InputStream in = Files.newInputStream(file)) {
            final X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
            final String warning = Stream.of(datesWarning(certificate, now), keyWarning(certificate.getPublicKey()))
                    .filter(Objects::nonNull).collect(Collectors.joining("; "));

            return warning.isEmpty() ? null : warning;
        } catch (IOException | GeneralSecurityException e) {
            return TlsKeySelection.CERT_VARIABLE + " (" + file + ") can not be read as an X.509 certificate: " + e;
        }
    }

    private static String keyWarning(final PublicKey key) throws GeneralSecurityException {
        if (isP384(key)) {
            return null;
        }

        return TlsKeySelection.CERT_VARIABLE + " holds " + describe(key) + ", the baseline is an EC key on P-384 (secp384r1): the stone serves it all the"
                + " same (TLS 1.3, AES-256-GCM, P-384 key exchange), but the certificate is not of the baseline; a proxy which terminates TLS may serve another one";
    }

    private static String datesWarning(final X509Certificate certificate, final Instant now) {
        final Instant notAfter = certificate.getNotAfter().toInstant();
        if (now.isAfter(notAfter)) {
            return TlsKeySelection.CERT_VARIABLE + " holds a certificate which expired on " + notAfter
                    + ": browsers refuse it, and the HSTS header keeps them out for a year";
        }
        final Instant notBefore = certificate.getNotBefore().toInstant();
        if (now.isBefore(notBefore)) {
            return TlsKeySelection.CERT_VARIABLE + " holds a certificate which is not valid before " + notBefore;
        }
        if (now.plus(SOON).isAfter(notAfter)) {
            return TlsKeySelection.CERT_VARIABLE + " holds a certificate which expires on " + notAfter + ", within 30 days";
        }

        return null;
    }

    private static boolean isP384(final PublicKey key) throws GeneralSecurityException {
        if (!(key instanceof ECPublicKey ec)) {
            return false;
        }
        final AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp384r1"));
        final ECParameterSpec p384 = parameters.getParameterSpec(ECParameterSpec.class);
        final ECParameterSpec actual = ec.getParams();

        return p384.getCurve().equals(actual.getCurve()) && p384.getGenerator().equals(actual.getGenerator()) && p384.getOrder().equals(actual.getOrder());
    }

    private static String describe(final PublicKey key) {
        if (key instanceof ECPublicKey ec) {
            return "an EC key of " + ec.getParams().getOrder().bitLength() + " bits (" + ec.getParams() + ")";
        }
        if (key instanceof RSAPublicKey rsa) {
            return "an RSA key of " + rsa.getModulus().bitLength() + " bits";
        }

        return "a key of the type " + key.getAlgorithm();
    }
}
