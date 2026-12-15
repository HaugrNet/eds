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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Self-signed certificates, made when a test runs with the {@code keytool} of
 * the JDK of the test, in a folder which is removed at the end. Nothing of
 * the key material is in the repository.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TestCertificates {

    private static final String ALIAS = "test";
    private static final int TIMEOUT_SECONDS = 60;

    /** What was made: the certificate and key as the product reads them (PEM files), and the certificate itself. */
    record Made(Path certFile, Path keyFile, X509Certificate certificate) {
    }

    private TestCertificates() {
    }

    /** A certificate of an EC key on a named curve (secp384r1, secp256r1), signed with the algorithm given. */
    static Made ec(final String curve, final String signature) throws IOException, GeneralSecurityException, InterruptedException {
        return make("-keyalg", "EC", "-groupname", curve, "-sigalg", signature);
    }

    /** A certificate of an EC key on secp384r1 which is valid from the given start (keytool's -startdate) for the given days. */
    static Made ec384(final String startDate, final int days) throws IOException, GeneralSecurityException, InterruptedException {
        return make(days, "-keyalg", "EC", "-groupname", "secp384r1", "-sigalg", "SHA384withECDSA", "-startdate", startDate);
    }

    /** A certificate of an RSA key of the size given. */
    static Made rsa(final int bits) throws IOException, GeneralSecurityException, InterruptedException {
        return make("-keyalg", "RSA", "-keysize", Integer.toString(bits), "-sigalg", "SHA384withRSA");
    }

    private static Made make(final String... keyArguments) throws IOException, GeneralSecurityException, InterruptedException {
        return make(400, keyArguments);
    }

    private static Made make(final int days, final String... keyArguments) throws IOException, GeneralSecurityException, InterruptedException {
        final Path directory = Files.createTempDirectory("eds-tls-");
        final Path store = directory.resolve("store.p12");
        final Path cert = directory.resolve("tls.crt");
        final Path key = directory.resolve("tls.key");
        // Removed in the reverse order of registration: the folder is registered first, so it is removed last, when it is empty.
        for (final Path file : new Path[] { directory, store, cert, key }) {
            file.toFile().deleteOnExit();
        }
        // Not a secret of anything: the key store of the tool is a transient file of the test.
        final String storePassword = UUID.randomUUID().toString();

        // The command is constant; the tool, the files and the key arguments come in the environment, as in StoneScriptTlsTest.
        final ProcessBuilder builder = new ProcessBuilder("bash", "-c",
                "exec \"$KEYTOOL\" -genkeypair -alias test -dname CN=localhost -ext san=dns:localhost,ip:127.0.0.1 -validity \"$VALIDITY\" -storetype PKCS12"
                        + " -keystore \"$STORE\" -storepass \"$STORE_PASSWORD\" $KEY_ARGUMENTS").redirectErrorStream(true);
        builder.environment().put("KEYTOOL", Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        builder.environment().put("VALIDITY", String.valueOf(days));
        builder.environment().put("STORE", store.toString());
        builder.environment().put("STORE_PASSWORD", storePassword);
        builder.environment().put("KEY_ARGUMENTS", String.join(" ", keyArguments));
        final Process process = builder.start();
        try {
            final byte[] output;
            try (InputStream in = process.getInputStream()) {
                output = in.readAllBytes();
            }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS) || (process.exitValue() != 0)) {
                throw new IOException("keytool failed: " + new String(output, StandardCharsets.UTF_8));
            }
        } finally {
            process.destroy();
        }

        final KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keyStore.load(in, storePassword.toCharArray());
        }
        final X509Certificate certificate = (X509Certificate) keyStore.getCertificate(ALIAS);
        final PrivateKey privateKey = (PrivateKey) keyStore.getKey(ALIAS, storePassword.toCharArray());
        Files.writeString(cert, pem("CERTIFICATE", certificate.getEncoded()));
        Files.writeString(key, pem("PRIVATE KEY", privateKey.getEncoded()));

        return new Made(cert, key, certificate);
    }

    private static String pem(final String type, final byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(der) + "\n-----END " + type + "-----\n";
    }
}
