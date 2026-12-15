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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

/**
 * The stone warns at its start when the certificate it serves has no P-384
 * key, and does not refuse it: a certificate of an RSA or P-256 key works with
 * the TLS 1.3 settings of the stone, it only is not the baseline.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TlsCertificateCheckTest {

    // Held by the class: the logger manager keeps a logger weakly, and the handler would be lost.
    private static final Logger LOGGER = Logger.getLogger(TlsCertificateCheck.class.getName());

    @Test
    void testACertificateOfAP384KeyIsNotWarnedAbout() throws Exception {
        assertNull(TlsCertificateCheck.warningFor(TestCertificates.ec("secp384r1", "SHA384withECDSA").certFile()));
        // What signs the certificate is the CA's choice, not the operator's.
        assertNull(TlsCertificateCheck.warningFor(TestCertificates.ec("secp384r1", "SHA256withECDSA").certFile()));
    }

    @Test
    void testACertificateOfAP256KeyIsWarnedAboutNamingTheKey() throws Exception {
        final String warning = TlsCertificateCheck.warningFor(TestCertificates.ec("secp256r1", "SHA256withECDSA").certFile());

        assertTrue(warning.contains("EC key of 256 bits"), warning);
        assertTrue(warning.contains("P-384"), warning);
    }

    @Test
    void testACertificateOfAnRsaKeyIsWarnedAboutNamingTheKey() throws Exception {
        final String warning = TlsCertificateCheck.warningFor(TestCertificates.rsa(3072).certFile());

        assertTrue(warning.contains("RSA key of 3072 bits"), warning);
    }

    @Test
    void testACertificateWhichHasExpiredIsWarnedAboutAndSoIsOneNotValidYet() throws Exception {
        final String expired = TlsCertificateCheck.warningFor(TestCertificates.ec384("-10d", 5).certFile());
        assertTrue(expired.contains("expired on") && expired.contains("HSTS"), expired);

        final String early = TlsCertificateCheck.warningFor(TestCertificates.ec384("+10d", 400).certFile());
        assertTrue(early.contains("not valid before"), early);
    }

    @Test
    void testACertificateWhichEndsWithinThirtyDaysIsWarnedAboutAndOneWhichEndsLaterIsNot() throws Exception {
        final String soon = TlsCertificateCheck.warningFor(TestCertificates.ec384("-380d", 400).certFile());
        assertTrue(soon.contains("expires on") && soon.contains("within 30 days"), soon);

        assertNull(TlsCertificateCheck.warningFor(TestCertificates.ec384("-340d", 400).certFile()));
        // At a time long after, the same certificate has ended.
        assertTrue(TlsCertificateCheck.warningFor(TestCertificates.ec384("-340d", 400).certFile(), Instant.now().plus(Duration.ofDays(100))).contains("expired on"));
    }

    @Test
    void testACertificateWhichCanNotBeReadIsWarnedAbout() throws Exception {
        final Path garbage = Files.createTempFile("eds-tls-garbage", ".crt");
        garbage.toFile().deleteOnExit();
        Files.writeString(garbage, "not a certificate\n");

        assertTrue(TlsCertificateCheck.warningFor(garbage).contains("can not be read"));
        assertTrue(TlsCertificateCheck.warningFor(garbage.resolveSibling("eds-tls-missing.crt")).contains("can not be read"));
    }

    @Test
    void testTheFirstCertificateOfAChainIsTheOneWhichIsServed() throws Exception {
        final Path chain = Files.createTempFile("eds-tls-chain", ".crt");
        chain.toFile().deleteOnExit();
        Files.writeString(chain, Files.readString(TestCertificates.ec("secp384r1", "SHA384withECDSA").certFile()) + Files.readString(TestCertificates.rsa(3072).certFile()));

        assertNull(TlsCertificateCheck.warningFor(chain));
    }

    @Test
    void testTheStartLogsTheWarningAndIsSilentForABaselineCertificate() throws Exception {
        final List<String> messages = new ArrayList<>();
        final Handler handler = new Handler() {
            @Override
            public void publish(final LogRecord entry) {
                messages.add(entry.getLevel() + " " + entry.getMessage());
            }

            @Override
            public void flush() {
                // nothing is buffered
            }

            @Override
            public void close() {
                // nothing is held
            }
        };
        LOGGER.addHandler(handler);
        try {
            final Function<Path, TlsCertificateCheck> check = file -> new TlsCertificateCheck(
                    new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(
                            Map.of(TlsKeySelection.CERT_KEY, " " + file + " "), "test", 100)).build());
            check.apply(TestCertificates.ec("secp384r1", "SHA384withECDSA").certFile()).start(null);
            assertTrue(messages.isEmpty(), messages.toString());
            check.apply(TestCertificates.rsa(3072).certFile()).start(null);
            assertEquals(1, messages.size(), messages.toString());
            assertTrue(messages.get(0).startsWith("WARN") && messages.get(0).contains("RSA key of 3072 bits"), messages.get(0));

            // A value which is no file name is a warning too, never a failed start.
            new TlsCertificateCheck(new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(Map.of(TlsKeySelection.CERT_KEY, "a\0b"), "test", 100)).build()).start(null);
            assertEquals(2, messages.size(), messages.toString());
            assertTrue(messages.get(1).contains("is no file name"), messages.get(1));

            // No certificate, no check.
            new TlsCertificateCheck(new SmallRyeConfigBuilder().build()).start(null);
            assertEquals(2, messages.size());
        } finally {
            LOGGER.removeHandler(handler);
        }
    }
}
