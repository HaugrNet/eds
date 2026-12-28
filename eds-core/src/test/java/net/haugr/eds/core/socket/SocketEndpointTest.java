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
package net.haugr.eds.core.socket;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.CDI;
import jakarta.enterprise.util.TypeLiteral;
import jakarta.websocket.CloseReason;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.source.RequestSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The WebSocket of the stone (RUNTIME.md, "The socket"), which passes its
 * sessions to the hub. The sessions of these tests are in memory, and the hub
 * is the one CDI gives, here a hub without features: a connection which doesn't
 * start with AUTH is answered and closed without them.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SocketEndpointTest {

    private static final long WAIT_SECONDS = 20;
    private static final String NOT_AUTH = "{\"type\":\"JOIN\"}";
    /** What CDI gives, while these tests run. */
    private static final AtomicReference<CDI<Object>> CURRENT = new AtomicReference<>();

    private static SocketHub hub = null;
    private final AtomicInteger ids = new AtomicInteger();

    @BeforeAll
    static void startCdi() {
        hub = new SocketHub(null, 200);
        CURRENT.set(new HubCdi(hub));
        CDI.setCDIProvider(CURRENT::get);
    }

    @AfterAll
    static void stopCdi() {
        // A provider which gives nothing is passed over.
        CURRENT.set(null);
        hub.shutdown();
    }

    @Test
    void testASessionIsAConnectionOfTheHub() throws InterruptedException, IOException {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            endpoint.open(session);
            endpoint.message(session, NOT_AUTH, true);

            final String refused = fake.sent.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(refused);
            assertTrue(refused.contains("\"returnCode\":" + ReturnCode.AUTHENTICATION_WARNING.getCode()), refused);
            assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.POLICY_VIOLATION, fake.closeReason.get().getCloseCode().getCode());

            // The hub had closed the connection already.
            assertDoesNotThrow(() -> endpoint.close(session));
        }
    }

    @Test
    void testASessionWithOrWithoutASourceIsAConnectionOfTheHub() throws InterruptedException, IOException {
        for (final java.util.Map<String, java.util.List<String>> parameters : java.util.List.of(
                java.util.Map.<String, java.util.List<String>>of(),
                java.util.Map.of(RequestSource.PARAMETER, java.util.List.<String>of()),
                java.util.Map.of(RequestSource.PARAMETER, java.util.List.of("203.0.113.9")))) {
            final SocketEndpoint endpoint = new SocketEndpoint();
            final FakeSession fake = new FakeSession(true, false);
            fake.parameters.set(parameters);
            try (Session session = fake.session()) {
                endpoint.open(session);
                endpoint.message(session, NOT_AUTH, true);
                assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void testAClosedSessionIsSentNothing() throws InterruptedException, IOException {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(false, false);
        try (Session session = fake.session()) {
            endpoint.open(session);
            endpoint.message(session, NOT_AUTH, true);

            // The answer and the close each ask whether the session is open, in turn.
            assertTrue(fake.asked.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(fake.sent.isEmpty());
            assertNull(fake.closeReason.get());
        }
    }

    @Test
    void testASessionWhichFailsToCloseIsLeft() throws InterruptedException, IOException {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, true);
        try (Session session = fake.session()) {
            endpoint.open(session);
            endpoint.message(session, NOT_AUTH, true);

            assertNotNull(fake.sent.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.POLICY_VIOLATION, fake.closeReason.get().getCloseCode().getCode());
            assertDoesNotThrow(() -> endpoint.close(session));
        }
    }

    @Test
    void testAMessageOfSeveralFragmentsIsDeliveredOnceWhole() throws InterruptedException, IOException {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            endpoint.open(session);
            // The same message as the one of the first test, in three parts: it gets the same answer.
            endpoint.message(session, "{\"type\"", false);
            endpoint.message(session, ":\"JO", false);
            assertTrue(fake.sent.isEmpty());
            endpoint.message(session, "IN\"}", true);

            final String refused = fake.sent.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(refused);
            assertTrue(refused.contains("\"returnCode\":" + ReturnCode.AUTHENTICATION_WARNING.getCode()), refused);
            assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.POLICY_VIOLATION, fake.closeReason.get().getCloseCode().getCode());
        }
    }

    @Test
    void testAMessageOverTheLimitBeforeAuthIsClosedAsTooBig() throws InterruptedException, IOException {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            endpoint.open(session);
            // 80 KiB in two fragments, each of which is under the limit of 64 KiB before AUTH: the sum is not.
            endpoint.message(session, "x".repeat(40 * 1024), false);
            assertNull(fake.closeReason.get());
            endpoint.message(session, "x".repeat(40 * 1024), true);

            assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.MESSAGE_TOO_BIG, fake.closeReason.get().getCloseCode().getCode());
            assertEquals("Message too big", fake.closeReason.get().getReasonPhrase());
            // Nothing was answered: the message was not handled.
            assertTrue(fake.sent.isEmpty());
        }
    }

    @Test
    void testASessionWhichTheHubAbortsIsClosedAgainOffTheCallingThread() throws InterruptedException, IOException {
        // A session which is not the library's is closed as usual, on a virtual thread, and
        // never on the event loop, which the too big path is called from.
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            endpoint.open(session);
            endpoint.message(session, "x".repeat(80 * 1024), true);

            assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.MESSAGE_TOO_BIG, fake.closeReason.get().getCloseCode().getCode());
            assertTrue(fake.forced.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(Boolean.TRUE, fake.forcedOnVirtualThread.get());
        }
    }

    @Test
    void testASessionWhichFailsToAbortIsLeft() throws InterruptedException, IOException {
        // An exception of the forced close is not passed on.
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);
        fake.failsToForce = true;
        try (Session session = fake.session()) {
            endpoint.open(session);
            endpoint.message(session, NOT_AUTH, true);

            assertTrue(fake.forced.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertDoesNotThrow(() -> endpoint.close(session));
            // The tests' own close of the session must not fail.
            fake.failsToForce = false;
        }
    }

    @Test
    void testASecondAbortAndAnAbortAfterTheCloseAreHarmless() throws IOException {
        // The fallback path (the real forceClose() is covered by the raw-socket test of eds-quarkus).
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            final SocketEndpoint.SessionConnection connection = new SocketEndpoint.SessionConnection(session);
            assertDoesNotThrow(() -> {
                connection.close(SocketConnection.POLICY_VIOLATION, "reason");
                connection.abort();
                connection.abort();
            });
            assertEquals(SocketConnection.POLICY_VIOLATION, fake.closeReason.get().getCloseCode().getCode());
        }
    }

    @Test
    void testALibraryWithoutAForceCloseIsWarnedOfOnceAndTheSessionIsClosed() throws IOException {
        // The session of a library version which has no forceClose() is closed as usual, and
        // the process is warned once, not for each connection.
        SocketEndpoint.NO_FORCE_CLOSE_WARNED.set(false);
        try (LogCapture log = LogCapture.of(SocketEndpoint.class)) {
            for (int i = 0; i < 2; i++) {
                final FakeSession fake = new FakeSession(true, false);
                try (Session session = fake.session()) {
                    // The proxy is taken for the library's class, and has no forceClose().
                    new SocketEndpoint.SessionConnection(session).abort(session.getClass().getName());
                    assertEquals(0, fake.forced.getCount());
                }
            }
            assertEquals(1, log.warnings().size(), log.warnings().toString());
        }
    }

    @Test
    void testAMessageOfExactlyTheLimitBeforeAuthIsHandled() throws InterruptedException, IOException {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            endpoint.open(session);
            // Exactly 64 KiB in two fragments is the hub's to judge: it is not AUTH, so it is closed for that.
            endpoint.message(session, "x".repeat(32 * 1024), false);
            endpoint.message(session, "x".repeat(32 * 1024), true);

            assertNotNull(fake.sent.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.POLICY_VIOLATION, fake.closeReason.get().getCloseCode().getCode());
        }
    }

    @Test
    void testAFragmentOfAConnectionTheHubDoesNotKnowIsRefusedQuietly() throws IOException {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            // The connection was never opened (or has gone): its limit is nothing.
            assertDoesNotThrow(() -> endpoint.message(session, "x", false));
            assertDoesNotThrow(() -> endpoint.message(session, "y", true));
            assertTrue(fake.sent.isEmpty());
            assertNull(fake.closeReason.get());
        }
    }

    @Test
    void testTheCountOfAMessageStartsAgainAtTheNextOne() throws IOException {
        final ProbeHub probe = new ProbeHub(100);
        try (Session session = new FakeSession(true, false).session()) {
            withHub(probe, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                // Two messages of 90 characters each: 60 + 30, again; a message of one frame, and one of exactly the limit.
                endpoint.message(session, "a".repeat(60), false);
                endpoint.message(session, "b".repeat(30), true);
                endpoint.message(session, "c".repeat(60), false);
                endpoint.message(session, "d".repeat(30), true);
                endpoint.message(session, "e".repeat(100), true);
                endpoint.message(session, "f".repeat(50), false);
                endpoint.message(session, "g".repeat(50), true);
            });
        } finally {
            probe.shutdown();
        }

        assertEquals(List.of("a".repeat(60) + "b".repeat(30), "c".repeat(60) + "d".repeat(30), "e".repeat(100), "f".repeat(50) + "g".repeat(50)),
                probe.received);
        assertEquals(0, probe.refusals.get());
    }

    @Test
    void testAMessageOneCharacterOverTheLimitIsRefusedOnceAndTheRestOfItIsDropped() throws IOException {
        final ProbeHub probe = new ProbeHub(100);
        try (Session session = new FakeSession(true, false).session()) {
            withHub(probe, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                endpoint.message(session, "a".repeat(50), false);
                endpoint.message(session, "b".repeat(51), false);
                // The hub closes on another thread: fragments may come before the library sees it, and they are not counted or kept.
                endpoint.message(session, "c".repeat(10), false);
                endpoint.message(session, "d".repeat(10), true);
                endpoint.message(session, "e", true);
            });
        } finally {
            probe.shutdown();
        }

        assertEquals(List.of(), probe.received);
        assertEquals(1, probe.refusals.get());
    }

    @Test
    void testTheLimitIsOfCharactersAndNotOfBytes() throws IOException {
        final ProbeHub probe = new ProbeHub(100);
        try (Session session = new FakeSession(true, false).session()) {
            withHub(probe, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                // 100 characters of two bytes each in UTF-8 are 100 characters.
                endpoint.message(session, "\u00e9".repeat(50), false);
                endpoint.message(session, "\u00e9".repeat(50), true);
                // A character outside the BMP is two chars of Java and is counted as two: 98 + 2 is the limit.
                endpoint.message(session, "a".repeat(98), false);
                endpoint.message(session, "\ud83d\ude00", true);
                // One more is over it.
                endpoint.message(session, "a".repeat(99), false);
                endpoint.message(session, "\ud83d\ude00", true);
            });
        } finally {
            probe.shutdown();
        }

        assertEquals(List.of("\u00e9".repeat(100), "a".repeat(98) + "\ud83d\ude00"), probe.received);
        assertEquals(1, probe.refusals.get());
    }

    @Test
    void testEmptyFragmentsCountNothingAndAnEmptyMessageIsPassedOn() throws IOException {
        final ProbeHub probe = new ProbeHub(100);
        try (Session session = new FakeSession(true, false).session()) {
            withHub(probe, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                endpoint.message(session, "", false);
                endpoint.message(session, "a".repeat(100), false);
                endpoint.message(session, "", false);
                endpoint.message(session, "", true);
                endpoint.message(session, "", true);
            });
        } finally {
            probe.shutdown();
        }

        assertEquals(List.of("a".repeat(100), ""), probe.received);
        assertEquals(0, probe.refusals.get());
    }

    @Test
    void testTheLimitInForceAtAFragmentIsAppliedToTheWholeOfTheMessage() throws IOException {
        final ProbeHub probe = new ProbeHub(100);
        try (Session session = new FakeSession(true, false).session()) {
            withHub(probe, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                // Begun under the small limit (before AUTH) and ended under the larger one (after it): the larger one holds at the end.
                endpoint.message(session, "a".repeat(60), false);
                probe.limit(1000);
                endpoint.message(session, "b".repeat(200), true);
                // A message under way when the limit is smaller than what it has: the next fragment is refused.
                endpoint.message(session, "c".repeat(60), false);
                probe.limit(50);
                endpoint.message(session, "", false);
                endpoint.message(session, "d", true);
            });
        } finally {
            probe.shutdown();
        }

        assertEquals(List.of("a".repeat(60) + "b".repeat(200)), probe.received);
        assertEquals(1, probe.refusals.get());
    }

    @Test
    void testTheFragmentsOfAClosedConnectionAreNotKept() throws IOException {
        final ProbeHub probe = new ProbeHub(100);
        try (Session session = new FakeSession(true, false).session()) {
            withHub(probe, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                endpoint.message(session, "a".repeat(60), false);
                endpoint.close(session);
                endpoint.message(session, "b".repeat(30), true);
            });
        } finally {
            probe.shutdown();
        }

        assertEquals(List.of("b".repeat(30)), probe.received);
    }

    @Test
    void testTheMessageLimitIsTheFrameLimit() {
        // One number for both, but a count of characters for the one and of bytes for the other.
        assertEquals(SocketEndpoint.MAX_FRAME_BYTES, SocketHub.MAX_MESSAGE_CHARACTERS);
        assertEquals(262_144, SocketEndpoint.MAX_FRAME_BYTES);
    }

    @Test
    void testAnErrorOfASessionWhichTheHubDoesNotKnowDoesNothing() {
        final SocketEndpoint endpoint = new SocketEndpoint();
        final FakeSession fake = new FakeSession(true, false);

        assertDoesNotThrow(() -> endpoint.error(fake.session(), new IOException("The network is gone.")));
        assertTrue(fake.sent.isEmpty());
        assertNull(fake.closeReason.get());
    }

    @Test
    void testAFailedConnectionIsNoLongerOneOfTheHub() throws InterruptedException, IOException {
        final SocketHub own = new SocketHub(null, 200);
        final FakeSession fake = new FakeSession(true, false);
        try (Session session = fake.session()) {
            withHub(own, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                endpoint.open(session);
                assertEquals(1, own.connections());

                endpoint.error(session, new IOException("The frame is too large."));

                assertEquals(0, own.connections());
                // The library says it is closed as well: there is nothing left to do.
                assertDoesNotThrow(() -> endpoint.close(session));
            });
            assertTrue(fake.closing.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(SocketConnection.TRY_AGAIN_LATER, fake.closeReason.get().getCloseCode().getCode());
        } finally {
            own.shutdown();
        }
    }

    @Test
    void testTheFragmentsOfAFailedConnectionAreNotKept() throws IOException {
        final ProbeHub probe = new ProbeHub(100);
        try (Session session = new FakeSession(true, false).session()) {
            withHub(probe, () -> {
                final SocketEndpoint endpoint = new SocketEndpoint();
                endpoint.message(session, "a".repeat(60), false);
                endpoint.error(session, new IOException("The network is gone."));
                endpoint.message(session, "b".repeat(30), true);
            });
        } finally {
            probe.shutdown();
        }

        assertEquals(List.of("b".repeat(30)), probe.received);
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /** Gives the endpoint the hub to test, and the hub of the class back at the end. */
    private static void withHub(final SocketHub other, final Runnable test) {
        CURRENT.set(new HubCdi(other));
        try {
            test.run();
        } finally {
            CURRENT.set(new HubCdi(hub));
        }
    }

    /** A hub with a limit of a message which the test sets, which keeps what it is given and handles nothing. */
    private static final class ProbeHub extends SocketHub {

        private volatile long limit;
        private final List<String> received = new CopyOnWriteArrayList<>();
        private final AtomicInteger refusals = new AtomicInteger();

        private ProbeHub(final long limit) {
            super(null, 200);
            this.limit = limit;
        }

        private void limit(final long newLimit) {
            limit = newLimit;
        }

        @Override
        long messageLimit(final String connectionId) {
            return limit;
        }

        @Override
        void tooBig(final String connectionId) {
            refusals.incrementAndGet();
        }

        @Override
        public void receive(final String connectionId, final String text) {
            received.add(text);
        }
    }

    /** A WebSocket session in memory, which keeps what it is sent. */
    private final class FakeSession {

        private final String id = "session-" + ids.incrementAndGet();
        private final boolean open;
        private final boolean failsToClose;
        private final BlockingQueue<String> sent = new LinkedBlockingQueue<>();
        private final AtomicReference<CloseReason> closeReason = new AtomicReference<>();
        private final AtomicReference<java.util.Map<String, java.util.List<String>>> parameters = new AtomicReference<>(java.util.Map.of());
        private final CountDownLatch closing = new CountDownLatch(1);
        private final CountDownLatch asked = new CountDownLatch(2);
        /** The calls of close() without a reason, which is what the fallback of abort() does. */
        private final CountDownLatch forced = new CountDownLatch(1);
        private volatile boolean failsToForce = false;
        private final AtomicReference<Boolean> forcedOnVirtualThread = new AtomicReference<>();

        private FakeSession(final boolean open, final boolean failsToClose) {
            this.open = open;
            this.failsToClose = failsToClose;
        }

        private Session session() {
            final RemoteEndpoint.Basic remote = proxy(RemoteEndpoint.Basic.class, (method, arguments) -> {
                if ("sendText".equals(method.getName()) && (arguments.length == 1)) {
                    sent.add((String) arguments[0]);
                    return null;
                }
                throw new UnsupportedOperationException(method.getName());
            });

            return proxy(Session.class, (method, arguments) -> switch (method.getName()) {
                case "getId" -> id;
                case "isOpen" -> {
                    asked.countDown();
                    yield open;
                }
                case "getRequestParameterMap" -> parameters.get();
                case "getBasicRemote" -> remote;
                // close() without a reason is called by the fallback of abort(), and by the tests' try-with-resources.
                case "close" -> ((arguments == null) || (arguments.length == 0)) ? forceClose() : close((CloseReason) arguments[0]);
                default -> throw new UnsupportedOperationException(method.getName());
            });
        }

        private Object forceClose() throws IOException {
            forcedOnVirtualThread.compareAndSet(null, Thread.currentThread().isVirtual());
            forced.countDown();
            if (failsToForce) {
                throw new IOException("The session can't be closed.");
            }
            return null;
        }

        private Object close(final CloseReason reason) throws IOException {
            closeReason.set(reason);
            closing.countDown();
            if (failsToClose) {
                throw new IOException("The session can't be closed.");
            }
            return null;
        }
    }

    /** What a method of a proxy does. */
    @FunctionalInterface
    private interface Behaviour {

        Object invoke(Method method, Object[] arguments) throws IOException;
    }

    private static <T> T proxy(final Class<T> type, final Behaviour behaviour) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, arguments) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == arguments[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> type.getSimpleName();
                };
            }
            return behaviour.invoke(method, (arguments != null) ? arguments : new Object[0]);
        }));
    }

    /** CDI, which gives the hub of the tests and nothing else. */
    private static final class HubCdi extends CDI<Object> {

        private final SocketHub socketHub;

        private HubCdi(final SocketHub socketHub) {
            this.socketHub = socketHub;
        }

        @Override
        public <U> Instance<U> select(final Class<U> subtype, final Annotation... qualifiers) {
            return new Given<>(subtype.cast(socketHub));
        }

        @Override
        public BeanManager getBeanManager() {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }

        @Override
        public Instance<Object> select(final Annotation... qualifiers) {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }

        @Override
        public <U> Instance<U> select(final TypeLiteral<U> subtype, final Annotation... qualifiers) {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }

        @Override
        public boolean isUnsatisfied() {
            return false;
        }

        @Override
        public boolean isAmbiguous() {
            return false;
        }

        @Override
        public void destroy(final Object instance) {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }

        @Override
        public Handle<Object> getHandle() {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }

        @Override
        public Iterable<? extends Handle<Object>> handles() {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }

        @Override
        public Object get() {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }

        @Override
        public Iterator<Object> iterator() {
            throw new UnsupportedOperationException("Not needed by the endpoint.");
        }
    }
}
