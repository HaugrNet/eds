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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.AbstractByteBufAllocator;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.HttpContent;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpObject;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.util.ReferenceCountUtil;
import io.vertx.core.http.HttpServerOptions;
import io.vertx.core.http.impl.VertxHttpRequestDecoder;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * One request at a time on a connection, on a channel without a network: the test plays the HTTP layer behind the handler and the
 * network before it, so it decides when an answer is out. The connection is made as Netty makes it, by the extension which is
 * listed for it, so the handler is there from the first bytes or the tests fail.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class OneAtATimeTest {

    private static final String GET = "GET / HTTP/1.1\r\nHost: a\r\n\r\n";
    private static final String LAST = "GET / HTTP/1.1\r\nHost: a\r\nConnection: close\r\n\r\n";
    private static final String PARTS = "PUT / HTTP/1.1\r\nHost: a\r\nTransfer-Encoding: chunked\r\n\r\n";
    private static final String PART = "1\r\nx\r\n";
    private static final String END = "0\r\n\r\n";
    /** The largest part which the decoder makes. */
    private static final int LARGEST = 8192;
    private static final String FULL = "2000\r\n" + "y".repeat(LARGEST) + "\r\n";

    /** Knows each buffer which was made, and can be without memory. */
    private static final class Memory extends AbstractByteBufAllocator {

        private final List<ByteBuf> made = new ArrayList<>();
        private boolean full = false;

        @Override
        protected ByteBuf newHeapBuffer(final int initial, final int maximum) {
            if (full) {
                throw new OutOfMemoryError("The error of a test: no memory for a buffer");
            }
            made.add(Unpooled.buffer(initial, maximum));
            return made.getLast();
        }

        @Override
        protected ByteBuf newDirectBuffer(final int initial, final int maximum) {
            return newHeapBuffer(initial, maximum);
        }

        @Override
        public boolean isDirectBufferPooled() {
            return false;
        }
    }

    /** A connection whose answers are written by the test and are out when the test lets them. */
    private static final class Connection implements AutoCloseable {

        private final EmbeddedChannel channel = new EmbeddedChannel();
        private final Deque<ChannelPromise> writes = new ArrayDeque<>();
        private final List<ByteBuf> received = new ArrayList<>();
        private final Memory memory = new Memory();
        // The parts of the bodies as the HTTP layer gets them.
        private final List<String> bodies = new ArrayList<>();
        private int begun = 0;
        private int parts = 0;
        private int completed = 0;
        private int stopAt = 0;

        Connection() {
            channel.config().setAllocator(memory);
            HeadGuardTest.loaded().forEach(extension -> extension.postInitializeServerChildChannel(channel));
            channel.pipeline().addLast("network", new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(final ChannelHandlerContext context, final Object message, final ChannelPromise promise) {
                    ReferenceCountUtil.release(message);
                    writes.add(promise);
                }
            });
            channel.pipeline().addLast("httpDecoder", new VertxHttpRequestDecoder(new HttpServerOptions()));
            channel.pipeline().addLast("handler", new ChannelInboundHandlerAdapter() {
                @Override
                public void channelRead(final ChannelHandlerContext context, final Object message) {
                    begun += (message instanceof HttpRequest) ? 1 : 0;
                    if ((message instanceof final HttpContent part) && !(message instanceof LastHttpContent)) {
                        parts++;
                        bodies.add(part.content().toString(StandardCharsets.US_ASCII));
                        if (parts == stopAt) {
                            context.channel().config().setAutoRead(false);
                        }
                    }
                    ReferenceCountUtil.release(message);
                }

                @Override
                public void channelReadComplete(final ChannelHandlerContext context) {
                    completed++;
                }
            });
        }

        /** The HTTP layer stops the reading at this part of a body, as it does when a body is taken slowly. */
        void stopAt(final int part) {
            stopAt = part;
        }

        /** All of it with one read. */
        void receive(final String text) {
            received.add(Unpooled.copiedBuffer(text, StandardCharsets.US_ASCII));
            channel.writeInbound(received.getLast());
        }

        /** A part of what comes with one read, whose end is not there yet. */
        void receiveBeginning(final String text) {
            received.add(Unpooled.copiedBuffer(text, StandardCharsets.US_ASCII));
            channel.pipeline().fireChannelRead(received.getLast());
        }

        /** The HTTP layer writes these, and none of it is out. */
        void write(final HttpObject... messages) {
            for (final HttpObject message : messages) {
                channel.pipeline().context("handler").write(message);
            }
        }

        /** All that was written is out. */
        void out() {
            while (!writes.isEmpty()) {
                writes.poll().setSuccess();
            }
            channel.runPendingTasks();
        }

        void failed() {
            writes.poll().setFailure(new ClosedChannelException());
            channel.runPendingTasks();
        }

        boolean reading() {
            return channel.config().isAutoRead();
        }

        /** Whether nothing holds the memory of what was received, or of what was made for it. */
        boolean released() {
            return Stream.concat(received.stream(), memory.made.stream()).allMatch(buffer -> buffer.refCnt() == 0);
        }

        @Override
        public void close() {
            channel.finishAndReleaseAll();
        }
    }

    private static HttpResponse whole(final HttpResponseStatus status) {
        return new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status);
    }

    private static HttpResponse ok() {
        return whole(HttpResponseStatus.OK);
    }

    private static void assertClosed(final Connection connection, final int begun) {
        // What a task of the connection has thrown is kept until it is asked for.
        assertDoesNotThrow(connection.channel::checkException);
        assertFalse(connection.channel.isActive());
        assertEquals(begun, connection.begun);
        assertTrue(connection.released());
    }

    @Test
    void testAWaitingRequestBeginsWhenTheLastBytesBeforeItAreOut() {
        try (Connection connection = new Connection()) {
            connection.receive(GET + GET);
            assertEquals(1, connection.begun);
            assertFalse(connection.reading());

            connection.write(new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK), new DefaultHttpContent(Unpooled.EMPTY_BUFFER));
            connection.out();
            connection.write(LastHttpContent.EMPTY_LAST_CONTENT);
            connection.channel.runPendingTasks();
            assertEquals(1, connection.begun, "The end of the answer is written and not out.");
            // The HTTP layer marks the answer as ended after it has written it, so the next one is a task of its own.
            connection.writes.poll().setSuccess();
            assertEquals(1, connection.begun, "The next request begins within the end of the answer before it.");
            final int completed = connection.completed;
            connection.channel.runPendingTasks();
            assertEquals(2, connection.begun);
            // What the HTTP layer answers itself would not be sent otherwise.
            assertEquals(completed + 1, connection.completed);
            assertTrue(connection.reading());

            // The second one is under way like the first, and one which comes after a whole answer waits for nothing.
            connection.receive(GET);
            assertEquals(2, connection.begun);
            connection.write(ok());
            connection.out();
            assertEquals(3, connection.begun);
            connection.write(ok());
            connection.out();
            connection.receive(GET);
            assertEquals(4, connection.begun);
            assertTrue(connection.reading());
        }
    }

    @Test
    void testAnAnswerWhichIsNotSentEndsTheConnection() {
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + PART);
            connection.write(ok());
            connection.failed();
            assertClosed(connection, 1);
        }
    }

    /** A worker may end its answer just as the connection closes. */
    @Test
    void testAnAnswerWhichEndsAfterTheCloseBeginsNothing() {
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + PART);
            connection.write(ok());
            connection.channel.close();
            connection.channel.runPendingTasks();
            connection.failed();
            assertClosed(connection, 1);
        }
        try (Connection connection = new Connection()) {
            // This channel would do the rest of the close at once if the reading was switched on.
            connection.channel.config().setAutoRead(false);
            connection.receive(GET + PARTS + PART);
            connection.write(ok());
            // Out, and the connection closes before the next task.
            connection.writes.poll().setSuccess();
            connection.channel.pipeline().close();
            connection.channel.runPendingTasks();
            assertClosed(connection, 1);
        }
    }

    @Test
    void testASecondWaitingRequestEndsTheConnection() {
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + PART + END + GET);
            assertClosed(connection, 1);
        }
    }

    /** The HTTP layer stops the reading while it takes the parts which have waited: it must stay so. */
    @Test
    void testTheBrakeOfABodyHoldsWhenItsRequestHasWaited() {
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + FULL.repeat(20));
            connection.stopAt(9);
            connection.write(ok());
            connection.out();
            assertEquals(20, connection.parts);
            assertFalse(connection.reading());
        }
    }

    /** If the HTTP layer stopped the reading for a body nobody takes, it believes so, and would not stop it for the next one. */
    @Test
    void testReadingWhichTheHttpLayerStoppedIsNotSwitchedOn() {
        try (Connection connection = new Connection()) {
            connection.stopAt(9);
            connection.receive(PARTS + FULL.repeat(9) + END + PARTS + PART);
            assertEquals(1, connection.begun);
            connection.write(ok());
            connection.out();
            assertEquals(2, connection.begun);
            assertFalse(connection.reading());
        }
    }

    /** The HTTP layer goes on reading when somebody takes the body before, whatever waits behind it: one read comes, and no more. */
    @Test
    void testReadingWhichTheHttpLayerSwitchesOnMeanwhileIsStoppedAgain() {
        try (Connection connection = new Connection()) {
            connection.stopAt(1);
            connection.receive(PARTS + PART + END + PARTS + PART);
            assertFalse(connection.reading());
            connection.channel.config().setAutoRead(true);
            connection.receive(PART);
            assertFalse(connection.reading());
            assertEquals(1, connection.begun);

            connection.write(ok());
            connection.out();
            assertEquals(2, connection.begun);
            assertEquals(3, connection.parts);
            assertTrue(connection.reading());
        }
    }

    /** Each part is an object of its own in the HTTP layer, about a hundred bytes for the one of its content. */
    @Test
    void testTheTinyPartsOfOneReadAreJoined() {
        final String digits = "0123456789".repeat(1000);
        final StringBuilder chunks = new StringBuilder(PARTS);
        digits.chars().forEach(digit -> chunks.append("1\r\n").append((char) digit).append("\r\n"));
        try (Connection connection = new Connection()) {
            connection.receive(chunks + END);
            assertEquals(List.of(LARGEST, digits.length() - LARGEST), connection.bodies.stream().map(String::length).toList());
            assertEquals(digits, String.join("", connection.bodies));
            assertTrue(connection.released());
        }
    }

    /** Nothing waits for the next read, however slowly a body comes. */
    @Test
    void testATinyPartIsHandedOnWithItsRead() {
        try (Connection connection = new Connection()) {
            connection.receive(PARTS);
            for (int i = 1; i <= 5; i++) {
                connection.receive(PART);
                assertEquals(Collections.nCopies(i, "x"), connection.bodies);
            }
            assertTrue(connection.released());
        }
    }

    /** Over TLS one read of the network can bring many records, each with a part. */
    @Test
    void testTheTinyPartsOfTheRecordsOfOneReadAreJoined() {
        try (Connection connection = new Connection()) {
            connection.receiveBeginning(PARTS);
            for (int i = 0; i < 100; i++) {
                connection.receiveBeginning(PART);
            }
            assertEquals(0, connection.parts);
            connection.channel.pipeline().fireChannelReadComplete();
            assertEquals(List.of("x".repeat(100)), connection.bodies);
            assertTrue(connection.released());
        }
    }

    @Test
    void testALargePartIsNotCopiedAndKeepsItsPlace() {
        try (Connection connection = new Connection()) {
            connection.receive(PARTS + PART + PART + FULL + PART + END);
            assertEquals(List.of("xx", "y".repeat(LARGEST), "x"), connection.bodies);
            assertEquals(2, connection.memory.made.size(), "one buffer before the large part and one behind it");
            assertTrue(connection.released());
        }
    }

    @Test
    void testTheJoinedPartsAreReleasedWhenTheConnectionClosesWithinARead() {
        try (Connection connection = new Connection()) {
            connection.receiveBeginning(PARTS + PART + PART);
            assertEquals(1, connection.memory.made.size());
            assertFalse(connection.released());
            connection.channel.close();
            assertClosed(connection, 1);
            assertEquals(0, connection.parts);
        }
    }

    @Test
    void testATinyPartIsReleasedWhenThereIsNoMemoryToJoinIt() {
        try (Connection connection = new Connection()) {
            connection.receive(PARTS);
            connection.memory.full = true;
            assertThrows(OutOfMemoryError.class, () -> connection.receive(PART));
            assertTrue(connection.released());
        }
    }

    /** The reading stops with the first part which waits, so all of them come from one read, which has 64 KB at most. */
    @Test
    void testFewPartsWaitHoweverABodyIsCut() {
        final String parts = (PART + FULL).repeat(7);
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + parts);
            assertFalse(connection.reading());
            assertTrue(connection.channel.isActive());
            connection.write(ok());
            connection.out();
            assertEquals(2, connection.begun);
            assertEquals(14, connection.parts);
            assertTrue(connection.released());
        }
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + PART.repeat(10_000));
            assertTrue(connection.channel.isActive());
            connection.write(ok());
            connection.out();
            assertEquals("x".repeat(10_000), String.join("", connection.bodies));
            assertEquals(2, connection.parts);
            assertTrue(connection.released());
        }
    }

    @Test
    void testWhatComesBehindTheEndOfTheConnectionIsReleased() {
        final String old = "GET / HTTP/1.0\r\n\r\n";
        for (final String last : List.of(LAST, old)) {
            try (Connection connection = new Connection()) {
                connection.receive(last);
                connection.receive(GET + PARTS + PART.repeat(200));
                connection.receive(PART.repeat(200));
                assertTrue(connection.released(), last);
                assertTrue(connection.reading(), last);
                assertTrue(connection.channel.isActive(), last);
                assertEquals(1, connection.begun, last);
                connection.write(ok());
                connection.out();
                assertClosed(connection, 1);
            }
        }
    }

    /** The HTTP layer does not close the connection for a header which the application sets. */
    @Test
    void testAnAnswerWhichNamesTheEndOfTheConnectionIsTheLast() {
        final HttpResponse first = ok();
        first.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + PART);
            connection.write(first);
            connection.out();
            assertClosed(connection, 1);
        }

        final HttpResponse second = ok();
        second.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
        try (Connection connection = new Connection()) {
            connection.receive(PARTS + PART);
            connection.write(second);
            connection.out();
            // The body of the request under way still belongs to it.
            connection.receive(PART + END);
            assertEquals(2, connection.parts);
            assertTrue(connection.channel.isActive());
            connection.receive(GET);
            assertClosed(connection, 1);
        }
    }

    @Test
    void testAnInterimAnswerEndsNothingAndEveryOtherOneDoes() {
        try (Connection connection = new Connection()) {
            connection.receive(GET + GET);
            connection.write(whole(HttpResponseStatus.CONTINUE), whole(HttpResponseStatus.EARLY_HINTS));
            connection.out();
            assertEquals(1, connection.begun);

            // An answer without a body, and to HEAD, is one message; a file has its end behind it.
            connection.write(whole(HttpResponseStatus.NO_CONTENT));
            connection.out();
            assertEquals(2, connection.begun);
            connection.receive(GET);
            connection.write(whole(HttpResponseStatus.NOT_MODIFIED));
            connection.out();
            assertEquals(3, connection.begun);
            connection.receive(GET);
            connection.write(new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.PARTIAL_CONTENT));
            connection.out();
            assertEquals(3, connection.begun);
            connection.write(LastHttpContent.EMPTY_LAST_CONTENT);
            connection.out();
            assertEquals(4, connection.begun);
        }
    }

    /** What comes then are the messages of a socket, which has limits of its own. */
    @Test
    void testAnUpgradedConnectionIsLeftAlone() {
        try (Connection connection = new Connection()) {
            connection.receive(GET + PARTS + PART);
            assertFalse(connection.reading());
            connection.write(whole(HttpResponseStatus.SWITCHING_PROTOCOLS));
            assertEquals(1, connection.writes.size());
            connection.out();
            assertTrue(connection.reading());
            assertTrue(connection.released());
            assertEquals(1, connection.begun);
            connection.receive(END + GET + GET);
            assertEquals(3, connection.begun);
            assertTrue(connection.reading());
        }
    }
}
