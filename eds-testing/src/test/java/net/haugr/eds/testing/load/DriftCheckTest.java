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
package net.haugr.eds.testing.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/**
 * <p>The verdict of the load test on the stored bytes of the stone:
 * it must fail on a drift, and on a run which never compared after the
 * load.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DriftCheckTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode samples(final String json) throws Exception {
        return JSON.readTree(json);
    }

    @Test
    void testNoDriftInASampleAfterTheLoadIsGood() throws Exception {
        final Administrator.StoredBytesCheck check = Administrator.judgeStoredBytes(samples(
                "[{\"sequence\":1,\"values\":{\"storedBytesDrift\":0}},{\"sequence\":2,\"values\":{\"storedBytesDrift\":0}}]"), 1);
        assertTrue(check.good(), check.detail());
    }

    @Test
    void testADriftInAnySampleFailsTheRun() throws Exception {
        final Administrator.StoredBytesCheck check = Administrator.judgeStoredBytes(samples(
                "[{\"sequence\":1,\"values\":{\"storedBytesDrift\":2}},{\"sequence\":2,\"values\":{\"storedBytesDrift\":0}}]"), 1);
        assertFalse(check.good());
        assertTrue(check.detail().contains("2 Circles"), check.detail());
    }

    @Test
    void testARunWithoutASampleAfterTheLoadFails() throws Exception {
        final Administrator.StoredBytesCheck check = Administrator.judgeStoredBytes(samples(
                "[{\"sequence\":3,\"values\":{\"storedBytesDrift\":0}}]"), 3);
        assertFalse(check.good());
        assertTrue(check.detail().contains("after the load"), check.detail());
    }

    @Test
    void testAStoneWhichDoesNotTellTheDriftOrCannotBeReadFails() throws Exception {
        assertFalse(Administrator.judgeStoredBytes(samples("[{\"sequence\":2,\"values\":{\"storageUsed\":1}}]"), 1).good());
        assertFalse(Administrator.judgeStoredBytes(null, 1).good());
        assertFalse(Administrator.judgeStoredBytes(samples("[]"), 1).good());
    }

    @Test
    void testAnInterruptedWaitIsAFailureOfTheCheckNotAVerdictOnTheOldSamples() throws Exception {
        // A stone which never takes a sample after the load: the check keeps waiting, and is interrupted.
        final byte[] answer = "{\"inventory\":{\"samples\":[{\"sequence\":1,\"values\":{\"storedBytesDrift\":0}}]}}"
                .getBytes(StandardCharsets.UTF_8);
        // The check asks twice before it waits; the interrupt comes after that, so no time is guessed.
        final CountDownLatch asked = new CountDownLatch(2);
        final HttpServer stone = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stone.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
            asked.countDown();
        });
        stone.start();
        final Metrics metrics = new Metrics();
        final LoadSettings settings = new LoadSettings("http://127.0.0.1:" + stone.getAddress().getPort(), "admin", "passphrase",
                1, 1, Duration.ofSeconds(1), Duration.ZERO, 0, 1, 1, Duration.ofMinutes(1), false, false, 1, 0, null, 0);
        final Thread waiting = Thread.currentThread();
        final Thread interrupter = new Thread(() -> {
            try {
                asked.await();
            } catch (InterruptedException _) {
                return;
            }
            waiting.interrupt();
        });
        try {
            final Administrator admin = new Administrator(new World(settings, metrics, settings.url()));
            interrupter.start();
            final long started = System.nanoTime();
            admin.checkStoredBytes(Duration.ofMinutes(2));
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 30, "the wait ended with the interrupt");
            assertTrue(Thread.interrupted(), "the interrupt is kept for the caller");
            assertEquals(1, metrics.failed());
            assertTrue(metrics.samples().stream().anyMatch(sample -> sample.contains("final.check.storedbytes") && sample.contains("interrupted")),
                    metrics.samples().toString());
        } finally {
            interrupter.interrupt();
            stone.stop(0);
        }
    }
}
