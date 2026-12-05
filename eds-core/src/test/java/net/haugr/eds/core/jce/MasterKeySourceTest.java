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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.LocalListener;
import net.haugr.eds.core.exceptions.EDSException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * The source of the MasterKey may be given before anyone is authenticated,
 * so it is read within limits: only {@code file:} (a regular
 * file) and {@code https:}, a secret of a bounded size, within timeouts, and
 * a failure never repeats the URL.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeySourceTest {

    @TempDir
    Path directory;

    @Test
    void testASecretOfTheLimitIsRead() throws IOException {
        final byte[] secret = new byte[MasterKey.MAX_SECRET_BYTES];
        final String url = Files.write(directory.resolve("secret"), secret).toUri().toString();

        assertArrayEquals(secret, MasterKey.readMasterKeySecretFromUrl(url));
    }

    @Test
    void testOnlyPublicAddressesAreAllowedForASourceOfARequest() throws IOException {
        for (final String address : List.of("127.0.0.1", "127.1.2.3", "::1", "0.0.0.0", "::", "10.0.0.1", "172.16.5.4", "172.31.255.255", "192.168.1.1",
                "169.254.169.254", "100.64.0.1", "100.127.255.255", "224.0.0.1", "fc00::1", "fd12:3456::1", "fe80::1", "ff02::1", "0.1.2.3", "::ffff:10.0.0.1")) {
            assertFalse(MasterKey.isPublic(InetAddress.getByName(address)), address);
        }
        for (final String address : List.of("8.8.8.8", "93.184.216.34", "100.63.255.255", "100.128.0.1", "172.32.0.1", "192.169.0.1", "2606:4700::1111",
                "2a00:1450:4001::200e")) {
            assertTrue(MasterKey.isPublic(InetAddress.getByName(address)), address);
        }
    }

    /**
     * An IPv6 address which carries an IPv4 address (NAT64, 6to4, the old IPv4-compatible form) is public only if the
     * IPv4 address is, and the special-purpose ranges which the internet doesn't route are not public. Fails without
     * the change, as each of the first list was taken for a public address.
     */
    @Test
    void testAddressesWhichCarryOrAreSpecialAreNotPublic() throws IOException {
        for (final String address : List.of("64:ff9b::a9fe:a9fe", "64:ff9b::7f00:1", "64:ff9b::a00:1", "64:ff9b:1::808:808", "2002:a9fe:a9fe::1",
                "2002:7f00:1::1", "2002:c0a8:101::1", "::127.0.0.1", "::8.8.8.8", "100::1", "2001::1", "2001:db8::1", "3fff::1", "fec0::1",
                "198.18.0.1", "198.19.255.255", "192.0.0.1", "192.0.2.1", "198.51.100.1", "203.0.113.1", "192.88.99.1", "240.0.0.1", "255.255.255.255")) {
            assertFalse(MasterKey.isPublic(InetAddress.getByName(address)), address);
        }
        for (final String address : List.of("64:ff9b::808:808", "2002:808:808::1", "198.17.255.255", "198.20.0.1", "192.0.1.1", "192.88.98.1",
                "223.255.255.255", "2001:200::1", "2c0f:fb50::1")) {
            assertTrue(MasterKey.isPublic(InetAddress.getByName(address)), address);
        }
    }

    @Test
    void testARangeIsAValue() {
        final MasterKey.Range range = MasterKey.Range.of(12, 172, 16);
        assertEquals(MasterKey.Range.of(12, 172, 16), range);
        assertEquals(MasterKey.Range.of(12, 172, 16).hashCode(), range.hashCode());
        assertNotEquals(MasterKey.Range.of(16, 172, 16), range);
        assertNotEquals(MasterKey.Range.of(12, 172, 17), range);
        assertEquals("Range[[-84, 16]/12]", range.toString());
    }

    @Test
    void testASourceOfARequestAtAPrivateAddressIsRefusedWithoutAConnection() throws IOException {
        // A read of another test of the same JVM may still hold a place to read sources, until its deadline.
        awaitUntil(() -> MasterKey.availableFetches() == MasterKey.MAX_FETCHES);
        try (LocalListener listener = LocalListener.answering()) {
            for (final String host : List.of("127.0.0.1", "localhost", "[::1]", "0.0.0.0")) {
                final String url = "https://" + host + ":" + listener.port() + "/secret";
                final EDSException e = refusedWhenAPlaceIsFree(() -> MasterKey.readMasterKeySecretFromUrl(url, false));
                assertEquals(ReturnCode.NETWORK_ERROR, e.getReturnCode());
                assertEquals("The MasterKey source could not be read (the address is not a public one).", e.getMessage());
            }
            assertEquals(0, listener.accepted());

            // The source of the operator is read wherever it is, and so is one which an operator allows.
            final String secret = "https://127.0.0.1:" + listener.port() + "/secret";
            // A read which got no place is refused as busy without a connection, so each is repeated until it got one.
            refusedWhenAPlaceIsFree(() -> MasterKey.readMasterKeySecretFromUrl(secret));
            refusedWhenAPlaceIsFree(() -> MasterKey.readMasterKeySecretFromUrl(secret, true));
            // The listener counts on a thread of its own.
            final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while ((listener.accepted() < 2) && (System.nanoTime() < until)) {
                Thread.onSpinWait();
            }
            assertEquals(2, listener.accepted());
        }
    }

    @Test
    void testOnlyOneReadForAnUnauthenticatedRequestStartsInAWhile() {
        MasterKey.forgetUnauthenticatedRead();
        assertTrue(MasterKey.startUnauthenticatedRead());
        assertFalse(MasterKey.startUnauthenticatedRead());
        assertFalse(MasterKey.startUnauthenticatedRead());
        MasterKey.forgetUnauthenticatedRead();
        assertTrue(MasterKey.startUnauthenticatedRead());
        MasterKey.forgetUnauthenticatedRead();
        assertEquals(MasterKey.DEADLINE_MILLIS, MasterKey.unauthenticatedFailureMillis());
    }

    @Test
    void testASourceAboveTheLimitIsRefused() throws IOException {
        final String url = Files.write(directory.resolve("large"), new byte[MasterKey.MAX_SECRET_BYTES + 1]).toUri().toString();

        final EDSException e = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url));
        assertEquals(ReturnCode.NETWORK_ERROR, e.getReturnCode());
        assertEquals("The MasterKey source could not be read (it holds more than 16384 bytes).", e.getMessage());
    }

    @Test
    void testADeviceIsNotRead() {
        // Before, file:///dev/zero was read until the memory ran out.
        final EDSException e = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl("file:///dev/zero")));
        assertEquals("The MasterKey source could not be read (not a regular file).", e.getMessage());
    }

    @Test
    void testADirectoryIsNotRead() {
        final String url = directory.toUri().toString();
        final EDSException e = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url));
        assertEquals("The MasterKey source could not be read (not a regular file).", e.getMessage());
    }

    @Test
    void testTheMessageDoesNotRepeatTheUrl() {
        final String url = directory.resolve("token-a1b2c3").toUri() + "?key=s3cr3t";
        final EDSException e = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url));
        assertEquals(ReturnCode.NETWORK_ERROR, e.getReturnCode());
        assertFalse(e.getMessage().contains("token-a1b2c3"), e.getMessage());
        assertFalse(e.getMessage().contains("s3cr3t"), e.getMessage());
        assertNull(e.getCause());
    }

    @Test
    void testAnInvalidUrlIsRefused() {
        final EDSException e = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl("file://host name/secret"));
        assertEquals("The MasterKey source could not be read (URISyntaxException).", e.getMessage());
    }

    @Test
    void testOtherSchemesAreRefusedWithoutAConnection() throws IOException {
        try (LocalListener listener = LocalListener.answering()) {
            for (final String url : List.of("http://127.0.0.1:" + listener.port() + "/secret",
                    "ftp://127.0.0.1:" + listener.port() + "/secret",
                    "jar:file:///tmp/a.jar!/secret",
                    "file://127.0.0.1:" + listener.port() + "/secret",
                    "file://localhost/etc/hostname",
                    "/etc/hostname")) {
                final EDSException e = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url), url);
                assertEquals("The MasterKey source must be a file: URL without a host, or an https: URL.", e.getMessage(), url);
            }
            assertEquals(0, listener.accepted(), "Nothing may be fetched by another scheme.");
        }
    }

    @Test
    void testASilentServerTimesOut() throws IOException {
        // Before, there was no timeout: a server which never answers held
        // the request, and its database connection, for ever.
        try (LocalListener listener = LocalListener.silent()) {
            final String url = "https://127.0.0.1:" + listener.port() + "/secret";
            final long started = System.nanoTime();
            final EDSException e = assertTimeoutPreemptively(Duration.ofSeconds(20),
                    () -> assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url)));
            final long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();

            assertEquals("The MasterKey source could not be read (SocketTimeoutException).", e.getMessage());
            assertTrue((millis >= MasterKey.TIMEOUT_MILLIS - 100) && (millis < MasterKey.DEADLINE_MILLIS), "Timed out after " + millis + " ms");
            assertEquals(1, listener.accepted());
        }
    }

    @Test
    void testASourceWhichDripsStopsAtTheDeadline() throws IOException {
        // One byte a second never lets a read time out; before, such a
        // server held the request for as long as it liked, the TLS
        // handshake and the headers included.
        try (LocalListener listener = LocalListener.dripping()) {
            final String url = "https://127.0.0.1:" + listener.port() + "/secret";
            final long started = System.nanoTime();
            final EDSException e = assertTimeoutPreemptively(Duration.ofSeconds(30),
                    () -> assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url)));
            final long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();

            assertEquals("The MasterKey source could not be read (it took longer than 10000 ms).", e.getMessage());
            assertTrue((millis >= MasterKey.DEADLINE_MILLIS - 100) && (millis < MasterKey.DEADLINE_MILLIS + 5_000), "Stopped after " + millis + " ms");
            // The reading thread is interrupted, and gives its slot back.
            awaitUntil(() -> MasterKey.availableFetches() == MasterKey.MAX_FETCHES);
        }
    }

    @Test
    void testOnlyAFewSourcesAreReadAtATime() throws Exception {
        // Slow sources can't hold all the database connections: beyond the
        // limit, a request is refused at once.
        // A reading which a test before stopped ends in its own thread.
        awaitUntil(() -> MasterKey.availableFetches() == MasterKey.MAX_FETCHES);
        try (LocalListener listener = LocalListener.silent()) {
            final String url = "https://127.0.0.1:" + listener.port() + "/secret";
            final List<Thread> readers = new ArrayList<>();
            for (int i = 0; i < MasterKey.MAX_FETCHES; i++) {
                readers.add(Thread.ofVirtual().start(() -> assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url))));
            }
            awaitUntil(() -> listener.accepted() == MasterKey.MAX_FETCHES);
            assertEquals(MasterKey.MAX_FETCHES, listener.accepted());

            final long started = System.nanoTime();
            final EDSException e = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url));
            assertEquals(MasterKey.SOURCES_BUSY, e.getMessage());
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 1_000);
            assertEquals(MasterKey.MAX_FETCHES, listener.accepted());

            for (final Thread reader : readers) {
                reader.join(Duration.ofSeconds(20));
            }
        }
    }

    @Test
    void testAnEmptySourceGivesNoBytes() throws IOException {
        assertEquals(0, MasterKey.readLimited(new ByteArrayInputStream(new byte[0])).length);
    }

    /**
     * Polls the condition, and fails if it doesn't hold within 10 seconds.
     */
    // The places to read sources are shared by the whole JVM (a read of a stone's own refresh or of another test may hold
    // one for a moment): the refusal under test is the answer of a read which got a place.
    private static EDSException refusedWhenAPlaceIsFree(final Executable read) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        EDSException refused = assertThrows(EDSException.class, read);
        while (MasterKey.SOURCES_BUSY.equals(refused.getMessage()) && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            refused = assertThrows(EDSException.class, read);
        }
        return refused;
    }

    /** The protocol versions which the ClientHello in a TLS record offers in its supported_versions extension. */
    private static List<Integer> offeredVersions(final byte[] hello) {
        // Record header 5, handshake header 4, version 2, random 32, then the session id, cipher suites, compression methods and extensions.
        int at = 5 + 4 + 2 + 32;
        at += 1 + (hello[at] & 0xff);
        at += 2 + (((hello[at] & 0xff) << 8) | (hello[at + 1] & 0xff));
        at += 1 + (hello[at] & 0xff);
        final int end = at + 2 + (((hello[at] & 0xff) << 8) | (hello[at + 1] & 0xff));
        at += 2;
        final List<Integer> versions = new ArrayList<>();
        while (at + 4 <= end) {
            final int type = ((hello[at] & 0xff) << 8) | (hello[at + 1] & 0xff);
            final int length = ((hello[at + 2] & 0xff) << 8) | (hello[at + 3] & 0xff);
            if (type == 0x002b) {
                for (int i = at + 5; i < at + 4 + length; i += 2) {
                    versions.add(((hello[i] & 0xff) << 8) | (hello[i + 1] & 0xff));
                }
            }
            at += 4 + length;
        }

        return versions;
    }

    @Test
    void testAnHttpsSourceIsAskedForTlsOneThreeAndNothingOlder() throws IOException {
        awaitUntil(() -> MasterKey.availableFetches() == MasterKey.MAX_FETCHES);
        try (LocalListener listener = LocalListener.capturing()) {
            final String url = "https://127.0.0.1:" + listener.port() + "/secret";
            refusedWhenAPlaceIsFree(() -> MasterKey.readMasterKeySecretFromUrl(url, true));
            awaitUntil(() -> listener.firstRecord() != null);

            final List<Integer> offered = offeredVersions(listener.firstRecord());
            // 0x0304 is TLS 1.3, 0x0303 is TLS 1.2: the source may hold the secret, and is not asked in an older protocol.
            assertEquals(List.of(0x0304), offered);
        }
    }

    private static void awaitUntil(final BooleanSupplier condition) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < until, "The condition didn't hold within 10 seconds.");
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    @Test
    void testASecretIsReadFromAFileWhetherOrNotPrivateAddressesAreAllowed() throws IOException {
        final byte[] secret = "a secret in a file, of some length".getBytes(StandardCharsets.UTF_8);
        final Path file = Files.write(directory.resolve("allowed"), secret);
        ownerOnly(file);
        final String url = file.toUri().toString();

        assertArrayEquals(secret, MasterKey.readMasterKeySecretFromUrl(url, true));
        assertArrayEquals(secret, MasterKey.readMasterKeySecretFromUrl(url, false));
    }

    /**
     * A file which the group or others may read is refused when a request names it, and only warned about when the
     * stone is started with it (the operator's source, the current one and the next one alike).
     */
    @Test
    void testAFileWhichOthersMayReadIsRefusedWhenARequestNamesIt() throws IOException {
        assumeTrue(directory.getFileSystem().supportedFileAttributeViews().contains("posix"), "The file system has no modes");
        final byte[] secret = "a secret in a file, of some length".getBytes(StandardCharsets.UTF_8);
        final Path file = Files.write(directory.resolve("exposed"), secret);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r-----"));
        final String url = file.toUri().toString();

        final EDSException refused = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url, false));
        assertEquals(ReturnCode.NETWORK_ERROR, refused.getReturnCode());
        assertEquals(MasterKeyFileMode.REFUSED, refused.getMessage());
        assertFalse(refused.getMessage().contains("exposed"), "The answer doesn't name the file");
        assertArrayEquals(secret, MasterKey.readMasterKeySecretFromUrl(url));
    }

    /** A file is exposed when the group or others may read it, and not when only its owner may. */
    @Test
    void testAModeIsExposedWhenTheGroupOrOthersMayReadIt() {
        assertTrue(MasterKeyFileMode.exposed(EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.GROUP_READ)));
        assertTrue(MasterKeyFileMode.exposed(EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OTHERS_READ)));
        assertTrue(MasterKeyFileMode.exposed(EnumSet.allOf(PosixFilePermission.class)));
        assertFalse(MasterKeyFileMode.exposed(EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)));
        assertFalse(MasterKeyFileMode.exposed(EnumSet.noneOf(PosixFilePermission.class)));
    }

    /** A source of exactly the most it may hold is read; one byte more is refused, and the buffer it was read into is the caller's only copy. */
    @Test
    void testASourceOfTheMostItMayHoldIsReadAndOneByteMoreIsNot() throws IOException {
        final byte[] most = new byte[MasterKey.MAX_SECRET_BYTES];
        Arrays.fill(most, (byte) 7);
        assertArrayEquals(most, MasterKey.readLimited(new ByteArrayInputStream(most)));

        final byte[] more = Arrays.copyOf(most, most.length + 1);
        final ByteArrayInputStream tooMuch = new ByteArrayInputStream(more);
        assertThrows(EDSException.class, () -> MasterKey.readLimited(tooMuch));
    }

    private static void ownerOnly(final Path file) throws IOException {
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    void testAReadWhichIsInterruptedEndsAsAFailureAndTheInterruptionStays() throws IOException {
        final String url = Files.write(directory.resolve("interrupted"), new byte[32]).toUri().toString();

        Thread.currentThread().interrupt();
        try {
            final EDSException e = assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url));

            assertEquals(ReturnCode.NETWORK_ERROR, e.getReturnCode());
            assertTrue(e.getMessage().contains("interrupted"), e.getMessage());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
