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
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The stone script reaches a stone which serves HTTPS itself on its TLS port,
 * and only after it has checked that the key the stone shows is the one of the
 * certificate it was given (curl's {@code --pinnedpubkey}): that stone answers
 * 308 or 426 on the plain port, so the script was told "no answer" for a healthy
 * stone, and what it sends (the passphrase, the MasterKey, the claim code) must
 * not go to whatever listens on the address. The script runs against stubs of
 * {@code podman} and {@code curl}, which record what they are asked.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StoneScriptTlsTest {

    private static final String CLAIM_CODE = "ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ";
    private static final String CERTIFICATE = "stone-test.crt";
    private static final String CERTS = "certs";
    private static final String TLS_CERT_FILE = "tls.crt";
    private static final String TLS_CERT_SETTING = "EDS_TLS_CERT=/app/certs/tls.crt";
    private static final String CURL_LOG = "curl.log";
    private static final String STUB_ANSWER = "stub answer";
    private static final String PINNED_KEY = "--pinnedpubkey";
    private static final String MASTERKEY = "masterkey";
    private static final String NEXT = "masterkey.next";
    private static final String PODMAN_LOG = "podman.log";
    private static final String LOAD = "load";
    private static final String STATUS = "status";
    private static final String VERSION_ANSWER = "{\"version\":\"2.0.0\",\"persistent\":true,\"database\":\"H2\"}";
    private static final String PODMAN = """
            #!/bin/bash
            echo "$*" >> "${STUBS}/podman.log"
            case "$*" in
                *"State.Running"*) echo true ;;
                *"container exists"* | *"image exists"*) exit 0 ;;
                *"ImageName"*) echo "localhost/eds-stone:local" ;;
                *"exec"*"9000"*) echo '{"status": "UP"}' ;;
                *"exec"*) echo '%s' ;;
            esac
            """.formatted(VERSION_ANSWER);
    private static final String CURL = """
            #!/bin/bash
            { echo "--- curl"; printf '%%s\\n' "$@"; } >> "${STUBS}/curl.log"
            cat >> "${STUBS}/curl.body"
            case "$*" in
                */version) echo '%s' ;;
                *) echo '{"returnCode":200,"returnMessage":"stub answer"}' ;;
            esac
            """.formatted(VERSION_ANSWER);

    @TempDir
    private Path temp;
    private Path stubs;
    private Path home;

    @BeforeEach
    void prepare() throws IOException {
        stubs = Files.createDirectories(temp.resolve("stubs"));
        home = Files.createDirectories(temp.resolve("home"));
        Files.createDirectories(home.resolve(CERTS));
        Files.writeString(home.resolve(MASTERKEY), "not a real MasterKey\n");
        Files.writeString(home.resolve(NEXT), "not a real next MasterKey\n");
        try (InputStream certificate = StoneScriptTlsTest.class.getResourceAsStream(CERTIFICATE)) {
            Files.copy(certificate, home.resolve(CERTS).resolve(TLS_CERT_FILE));
        }
        stub("podman", PODMAN);
        stub("curl", CURL);
    }

    @Test
    void testTheMasterKeyIsLoadedOverHttpsWithTheKeyOfTheCertificatePinned() throws IOException, GeneralSecurityException, InterruptedException {
        assumeOpenssl();
        settings(TLS_CERT_SETTING);

        final String output = run(MASTERKEY, LOAD);

        assertTrue(output.contains(STUB_ANSWER), output);
        final List<String> curl = curlArguments();
        assertEquals(List.of("-q", "--noproxy", "*"), curl.subList(1, 4), curl.toString());
        assertTrue(curl.contains("https://127.0.0.1:8444/api/v1/masterKey"), curl.toString());
        assertTrue(curl.contains("-k"), curl.toString());
        // The stone speaks TLS 1.3 only: curl asks for nothing older.
        assertTrue(curl.contains("--tlsv1.3"), curl.toString());
        assertEquals(pinOfTheCertificate(), curl.get(curl.indexOf(PINNED_KEY) + 1));
        assertFalse(curl.stream().anyMatch(argument -> argument.startsWith("http://")), curl.toString());
        assertTrue(Files.readString(stubs.resolve("curl.body")).contains(CLAIM_CODE));
    }

    @Test
    void testTheReplacementIsStartedOverHttpsWithTheKeyOfTheCertificatePinned() throws IOException, GeneralSecurityException, InterruptedException {
        assumeOpenssl();
        settings(TLS_CERT_SETTING);

        final String output = run(MASTERKEY, "rotate");

        assertTrue(output.contains(STUB_ANSWER), output);
        final List<String> curl = curlArguments();
        assertTrue(curl.contains("https://127.0.0.1:8444/api/v1/masterKey/rotation"), curl.toString());
        assertTrue(curl.contains("--tlsv1.3"), curl.toString());
        assertEquals(pinOfTheCertificate(), curl.get(curl.indexOf(PINNED_KEY) + 1));
    }

    @Test
    void testTheStatusAsksTheApiOverHttpsAndNotWithWgetInTheContainer() throws IOException, GeneralSecurityException, InterruptedException {
        assumeOpenssl();
        settings(TLS_CERT_SETTING);

        final String output = run(STATUS);

        assertTrue(output.contains("[OK]   EDS 2.0.0: the API at https://127.0.0.1:8444/api/v1"), output);
        assertTrue(output.contains("Database: H2"), output);
        assertFalse(output.contains("doesn't answer"), output);
        final List<String> curl = curlArguments();
        assertTrue(curl.contains("https://127.0.0.1:8444/api/v1/version"), curl.toString());
        assertTrue(curl.contains("--tlsv1.3"), curl.toString());
        assertEquals(pinOfTheCertificate(), curl.get(curl.indexOf(PINNED_KEY) + 1));
        // The health port is plain and stays with wget in the container; the API is not asked there.
        assertFalse(Files.readString(stubs.resolve("podman.log")).contains("8080"));
    }

    @Test
    void testAStoneWhichDoesNotAnswerIsToldToBeRestartedAfterACertificateIsRenewed() throws IOException, InterruptedException {
        assumeOpenssl();
        settings(TLS_CERT_SETTING);
        // curl's exit code for a key which is not the pinned one: nothing is printed.
        stub("curl", "#!/bin/bash\nexit 90\n");

        final String output = run(STATUS);

        assertTrue(output.contains("[FAIL] The API doesn't answer"), output);
        assertTrue(output.contains("the certificate file was replaced and the stone has not been restarted yet: restart the stone after renewing a certificate"), output);
        assertTrue(output.contains("TLS 1.3 only: a client without TLS 1.3 can't reach it"), output);
    }

    @Test
    void testTheCheckAcceptsACertificateOfAP384Key() throws IOException, InterruptedException {
        assumeOpenssl();
        certificateOfCurve("secp384r1");
        settings(TLS_CERT_SETTING);

        final String output = run("check");

        assertTrue(output.contains("[OK]   The certificate has an EC key on P-384 (secp384r1), the key of the baseline"), output);
        assertFalse(output.contains("is not the baseline"), output);
    }

    @Test
    void testTheCheckSaysWhichKeyACertificateOfAnotherTypeHasAndWhatToDoButDoesNotRefuseIt() throws IOException, InterruptedException {
        assumeOpenssl();
        // The certificate of the test is a P-256 one.
        settings(TLS_CERT_SETTING);

        final String output = run("check");

        assertTrue(output.contains("[--]   The certificate has an EC key of 256 bits (prime256v1), which is not the baseline: the stone serves it, TLS 1.3 all the same"), output);
        assertTrue(output.contains("openssl ecparam -name secp384r1 -genkey -noout"), output);
        assertTrue(output.contains("Stone check"), output);
    }

    @Test
    void testTheCheckSaysNothingOfACertificateWhenTheStoneServesNone() throws IOException, InterruptedException {
        settings("STONE_KIND=stone");

        final String output = run("check");

        assertFalse(output.contains("The certificate has"), output);
        assertFalse(output.contains("baseline"), output);
    }

    @Test
    void testACertificateWhichTheScriptCannotFindIsNotTrustedAndNothingIsSent() throws IOException, InterruptedException {
        settings("EDS_TLS_CERT=/somewhere/else/tls.crt");

        final String output = run(MASTERKEY, LOAD);

        assertTrue(output.contains("somewhere/else/tls.crt is not under /app/certs"), output);
        assertFalse(output.contains(STUB_ANSWER), output);
        assertFalse(Files.exists(stubs.resolve(CURL_LOG)), "curl was run although the stone was not verified");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../outside.crt", "sub/../tls.crt"})
    void testACertificateWithADotDotSegmentIsNotReadAndNothingIsSent(final String path) throws IOException, InterruptedException {
        // Without openssl the script also refuses, with another message, so the test would pass without the check.
        assumeOpenssl();
        // The files are there: the second path ends in the certificate of the stone, inside the directory, and
        // is refused as well, as no path is resolved; the first one is a file beside the directory.
        Files.createDirectories(home.resolve(CERTS).resolve("sub"));
        Files.copy(home.resolve(CERTS).resolve(TLS_CERT_FILE), home.resolve("outside.crt"));
        settings("EDS_TLS_CERT=/app/certs/" + path);

        final String output = run(MASTERKEY, LOAD);

        assertTrue(output.contains("/app/certs/" + path + " has a .. segment"), output);
        assertFalse(output.contains(STUB_ANSWER), output);
        assertFalse(Files.exists(stubs.resolve(CURL_LOG)), "curl was run although the certificate is named through a .. segment");
    }

    @Test
    void testTwoDotsInANameAreNoDotDotSegment() throws IOException, GeneralSecurityException, InterruptedException {
        assumeOpenssl();
        Files.copy(home.resolve(CERTS).resolve(TLS_CERT_FILE), home.resolve(CERTS).resolve("v1..tls.crt"));
        settings("EDS_TLS_CERT=/app/certs/v1..tls.crt");

        final String output = run(MASTERKEY, LOAD);

        assertTrue(output.contains(STUB_ANSWER), output);
        final List<String> curl = curlArguments();
        assertEquals(pinOfTheCertificate(), curl.get(curl.indexOf(PINNED_KEY) + 1));
    }

    @Test
    void testACertificateSettingOfBlanksIsNoCertificateAsForTheStone() throws IOException, InterruptedException {
        settings("EDS_TLS_CERT=   ");

        final String load = run(MASTERKEY, LOAD);
        final List<String> curl = curlArguments();

        assertTrue(load.contains(STUB_ANSWER), load);
        assertTrue(curl.contains("http://127.0.0.1:8081/api/v1/masterKey"), curl.toString());
        assertFalse(curl.contains("--tlsv1.3"), curl.toString());
    }

    @Test
    void testWithoutACertificateTheScriptAsksAsBefore() throws IOException, InterruptedException {
        settings("STONE_KIND=stone");

        final String load = run(MASTERKEY, LOAD);
        final List<String> curl = curlArguments();

        assertTrue(load.contains(STUB_ANSWER), load);
        assertEquals(List.of("-q", "--noproxy", "*", "-s", "-X"), curl.subList(1, 6), curl.toString());
        assertTrue(curl.contains("http://127.0.0.1:8081/api/v1/masterKey"), curl.toString());
        assertFalse(curl.contains("-k"), curl.toString());
        assertFalse(curl.contains(PINNED_KEY), curl.toString());
        // TLS 1.3 is the stone's own listener; plain http has no protocol to ask for.
        assertFalse(curl.contains("--tlsv1.3"), curl.toString());

        final String status = run(STATUS);
        assertTrue(status.contains("[OK]   EDS 2.0.0: the API at http://127.0.0.1:8081/api/v1"), status);
        // The version came from wget in the container, port 8080, and curl was not asked again.
        assertTrue(Files.readString(stubs.resolve("podman.log")).contains("http://localhost:8080/api/v1/version"));
        assertEquals(1, curlCalls());
    }

    // =========================================================================
    // The MasterKey files (made in the temporary STONE_HOME, never the real one)
    // =========================================================================

    @Test
    void testTheNextMasterKeyIsMadeBesideTheCurrentOneAndTheCurrentOneIsKept() throws IOException, InterruptedException {
        Files.delete(home.resolve(NEXT));

        final String output = run(MASTERKEY, "generate", "--next");

        assertTrue(output.contains("Created the MasterKey file " + home.resolve(NEXT)), output);
        assertTrue(Files.readString(home.resolve(NEXT)).matches("[A-Za-z0-9+/]{64}"), "48 random bytes as 64 characters of Base64, no line feed");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(home.resolve(NEXT))));
        assertEquals("not a real MasterKey\n", Files.readString(home.resolve(MASTERKEY)));
    }

    @Test
    void testAMasterKeyWhichIsThereIsKeptUnlessForced() throws IOException, InterruptedException {
        final String kept = run(MASTERKEY, "generate");
        final String keptNext = run(MASTERKEY, "generate", "--next");

        assertTrue(kept.contains("already exists, it is kept."), kept);
        assertTrue(keptNext.contains("already exists, it is kept."), keptNext);
        assertEquals("not a real MasterKey\n", Files.readString(home.resolve(MASTERKEY)));
        assertEquals("not a real next MasterKey\n", Files.readString(home.resolve(NEXT)));

        // --force replaces the file it is given, only that one (here the temporary home of the test, set as STONE_HOME).
        final String forced = run(MASTERKEY, "generate", "--force");
        assertTrue(forced.contains("Created the MasterKey file " + home.resolve(MASTERKEY)), forced);
        assertTrue(Files.readString(home.resolve(MASTERKEY)).matches("[A-Za-z0-9+/]{64}"));
        assertEquals("not a real next MasterKey\n", Files.readString(home.resolve(NEXT)));
    }

    @Test
    void testTheNextMasterKeyIsGivenToTheStoneBesideTheCurrentOneOnlyWhenItIsThere() throws IOException, InterruptedException {
        stub("podman", PODMAN.replace("echo true ;;", "echo false ;;"));

        run("start", "--no-wait");
        final String withNext = Files.readString(stubs.resolve(PODMAN_LOG));
        assertTrue(withNext.contains("-v " + home.resolve(NEXT) + ":/run/secrets/eds-masterkey-next:ro,z"), withNext);
        assertTrue(withNext.contains("-e EDS_MASTERKEY_NEXT_URL=file:///run/secrets/eds-masterkey-next"), withNext);
        assertTrue(withNext.contains("-e EDS_MASTERKEY_URL=file:///run/secrets/eds-masterkey"), withNext);

        Files.delete(stubs.resolve(PODMAN_LOG));
        Files.delete(home.resolve(NEXT));
        run("start", "--no-wait");
        final String without = Files.readString(stubs.resolve(PODMAN_LOG));
        assertTrue(without.contains("-e EDS_MASTERKEY_URL=file:///run/secrets/eds-masterkey"), without);
        assertFalse(without.contains("eds-masterkey-next"), without);
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private static void assumeOpenssl() {
        assumeTrue(onThePath("openssl"), "The script needs openssl to check the key of a stone which serves HTTPS");
    }

    /** The directories the test itself runs with: the script gets them after the stubs. */
    private static String systemPath() {
        final String path = System.getenv("PATH");
        return (path == null) ? "" : path;
    }

    /** Whether the script finds the program: the stubs come first on its PATH, then the PATH of the test. */
    private static boolean onThePath(final String program) {
        return Arrays.stream(systemPath().split(File.pathSeparator))
                .anyMatch(directory -> !directory.isEmpty() && Files.isExecutable(Path.of(directory, program)));
    }

    /** Replaces the certificate of the stone with a self-signed one of the curve, made by openssl. */
    private void certificateOfCurve(final String curve) throws IOException, InterruptedException {
        final Path key = temp.resolve("made.key");
        // The command is constant; the curve and the files come in the environment, as in run.
        final ProcessBuilder builder = new ProcessBuilder("bash", "-c",
                "exec openssl req -x509 -newkey ec -pkeyopt \"ec_paramgen_curve:$CURVE\" -nodes -keyout \"$KEY\" -out \"$CERT\" -days 2 -subj /CN=localhost")
                .redirectErrorStream(true).redirectOutput(temp.resolve("openssl.log").toFile());
        builder.environment().put("CURVE", curve);
        builder.environment().put("KEY", key.toString());
        builder.environment().put("CERT", home.resolve(CERTS).resolve(TLS_CERT_FILE).toString());
        final Process process = builder.start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "openssl did not end");
            assertEquals(0, process.exitValue(), Files.readString(temp.resolve("openssl.log")));
        } finally {
            process.destroyForcibly();
        }
    }

    private void stub(final String name, final String script) throws IOException {
        final Path file = stubs.resolve(name);
        Files.writeString(file, script);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
    }

    private void settings(final String line) throws IOException {
        Files.writeString(home.resolve("stone.env"), "STONE_PORT=8081\nSTONE_TLS_PORT=8444\n" + line + "\n");
    }

    /** Runs the script with the stubs first in the PATH and no proxy; what it prints, the standard error too. */
    private String run(final String... arguments) throws IOException, InterruptedException {
        final Path script = Path.of("..", "accessories", "podman", "stone");
        assumeTrue(onThePath("bash"), "The script needs bash");
        assumeTrue(Files.isRegularFile(script), "The script is not next to the module");
        final Path output = temp.resolve("output-" + System.nanoTime());
        // The command is constant, the script is next to the module; the arguments come in the environment, and the shell splits them.
        final ProcessBuilder builder = new ProcessBuilder("bash", "-c", "exec bash ../accessories/podman/stone $STONE_ARGUMENTS")
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        builder.environment().clear();
        builder.environment().putAll(Map.of(
                "PATH", stubs + File.pathSeparator + systemPath(),
                "STONE_ARGUMENTS", String.join(" ", arguments),
                "HOME", temp.toString(),
                "STUBS", stubs.toString(),
                "STONE_HOME", home.toString(),
                "STONE_STATE", temp.resolve("state").toString(),
                "EDS_ADMIN_ACCOUNT", "admin",
                "EDS_ADMIN_PASSPHRASE", "a passphrase for the test",
                "EDS_CLAIM_CODE", CLAIM_CODE));
        final Process process = builder.start();
        try {
            process.getOutputStream().close();
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "The script did not end");
        } finally {
            process.destroyForcibly();
        }
        return Files.readString(output, StandardCharsets.UTF_8);
    }

    /** The arguments of the one curl which was run, after its marker line. */
    private List<String> curlArguments() throws IOException {
        final List<String> lines = Files.readAllLines(stubs.resolve(CURL_LOG), StandardCharsets.UTF_8);
        final int last = lines.lastIndexOf("--- curl");
        return lines.subList(last, lines.size());
    }

    private long curlCalls() throws IOException {
        return Files.readAllLines(stubs.resolve(CURL_LOG), StandardCharsets.UTF_8).stream().filter("--- curl"::equals).count();
    }

    /** What curl wants as the pin: the SHA-256 of the DER of the public key of the certificate, in Base64. */
    private String pinOfTheCertificate() throws IOException, GeneralSecurityException {
        try (InputStream certificate = Files.newInputStream(home.resolve(CERTS).resolve(TLS_CERT_FILE))) {
            final byte[] key = CertificateFactory.getInstance("X.509").generateCertificate(certificate).getPublicKey().getEncoded();
            return "sha256//" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(key));
        }
    }
}
