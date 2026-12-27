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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.vertx.core.Vertx;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * The worker threads of the stone are all made at the start. A thread which is made for a request keeps this request and its
 * answer until it ends (JBoss Threads, {@code EnhancedQueueExecutor.ThreadBody}), so a few large answers at once filled the
 * heap long after they were sent.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(EdsWorkerThreadsTest.Fresh.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
final class EdsWorkerThreadsTest {

    /** Changes nothing, but the tests get a stone which has just started. */
    public static final class Fresh implements QuarkusTestProfile {
    }

    private static final int WORKERS = 200;

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    /** First, as the requests of the other test make threads where the stone has not. */
    @Test
    @Order(1)
    void testAStoneWhichHasStartedHasAllItsWorkers() {
        // The threads of a stone which an earlier test had may still be about to end.
        assertDoesNotThrow(() -> BodyTestSupport.waitFor(() -> workers() == WORKERS));
    }

    private static long workers() {
        return Thread.getAllStackTraces().keySet().stream().filter(thread -> thread.getName().startsWith("executor-thread-")).count();
    }

    @Test
    @Order(2)
    void testAWorkerHoldsNothingOfARequestItHasAnswered() throws Exception {
        final String request = "POST " + Constants.REST_API + Constants.REST_VERSION + " HTTP/1.1\r\nHost: " + root.getHost()
                + "\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: 2\r\n" + MeetingResponseFilter.HEADER + ": yes\r\n\r\n{}";
        try (ExecutorService clients = Executors.newVirtualThreadPerTaskExecutor()) {
            final List<Future<String>> answers = new ArrayList<>();
            for (int i = 0; i < MeetingResponseFilter.TOGETHER; i++) {
                answers.add(clients.submit(() -> BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(), request)));
            }
            for (final Future<String> answer : answers) {
                assertEquals("HTTP/1.1 200 OK", answer.get(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS).lines().findFirst().orElse(""));
            }
        }
        assertEquals(2 * MeetingResponseFilter.TOGETHER, MeetingResponseFilter.seen());

        // A worker may still be at the end of its request when the client has the answer, so more than one collection may be needed.
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(BodyTestSupport.WAIT_SECONDS);
        do {
            System.gc();
        } while ((MeetingResponseFilter.held() > 0) && (System.nanoTime() < until));
        assertEquals(0, MeetingResponseFilter.held(), "Answers and bodies which are still held");
        MeetingResponseFilter.forget();
    }

    /** One number for both: an operator who changes the maximum alone changes how many are made at the start as well. */
    @Test
    @Order(3)
    void testAsManyAreMadeAtTheStartAsThereMayBe() throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(Path.of("src", "main", "resources", "application.properties"), StandardCharsets.UTF_8)) {
            properties.load(reader);
        }

        assertEquals(String.valueOf(WORKERS), properties.getProperty("quarkus.thread-pool.max-threads"));
        assertEquals("${quarkus.thread-pool.max-threads}", properties.getProperty("quarkus.thread-pool.core-threads"));
    }
}
