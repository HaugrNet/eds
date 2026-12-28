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

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.HttpContent;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpStatusClass;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.util.ReferenceCountUtil;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * <p>Hands the HTTP layer one request of a connection at a time: the next one goes on when the answer before it is out. The HTTP
 * layer itself (Vert.x 4.5.38, with the limit of 128 which Netty's handler for the WebSocket extensions brings) takes many while an
 * answer is under way and links each to the one before, so that whoever still holds the first, as an idle worker does, holds them
 * all, also after the close. A client which reads nothing filled the memory of the stone that way, without an account.</p>
 *
 * <p>One request may wait, and nothing more is read meanwhile: an answer is whole for its client, by its length, a moment before the
 * stone has ended it, so a client which waits for each answer is early now and then. A second one closes the connection.</p>
 *
 * <p>What comes behind the last request of a connection ({@code Connection: close}) is released here; the HTTP layer throws it away
 * and keeps its memory. A request which waits here when the connection closes never begins, as it would not be told of the close, and
 * its answer would hold a worker for good.</p>
 *
 * <p>One which was handed on a moment before the close may still begin after it. A worker can be inside {@code end()} of the answer
 * before, whose bytes are out: the HTTP layer then keeps the request until that answer is marked as ended. {@code end()} holds the
 * lock of the connection until the mark is in the queue of the event loop, and the request needs that lock, so the mark comes before
 * the news of a close which follows. The request is told of the close like one which began in time: it runs to its end, a write is
 * done, nobody gets the answer, and no worker is held.</p>
 *
 * <p>The small parts of a body which come with one read are joined. The HTTP layer keeps each part as an object of its own, about a
 * hundred bytes for the one of a chunk of one byte, and takes all parts of a read before it stops the reading: a read of 64 KB of such
 * chunks held a megabyte for as long as an upload waited for a worker. Nothing waits for the next read.</p>
 *
 * <p>{@link HeadGuard} puts it before the handler of the HTTP layer with the first bytes in clear text, as the HTTP layer answers
 * some requests itself, before any filter. All of it runs on the event loop of the connection.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class OneAtATime extends ChannelDuplexHandler {

    // The largest part which the decoder makes, and so the largest which is made here.
    private static final int LARGEST_PART = 8192;

    // The small parts of the read under way, joined; null if there are none.
    private ByteBuf joined = null;
    // The request which waits, with the parts of its body. They come with the read which brought the request, 64 KB at most: about
    // sixteen parts however small the client cuts them, as they are joined. If the HTTP layer had stopped the reading for the body
    // before, it may switch it on again meanwhile: then one more read comes.
    private final Deque<Object> waiting = new ArrayDeque<>();
    private boolean answering = false;
    // Whether the connection ends with the answer under way, or with the one before if there is none.
    private boolean last = false;
    // Whether what comes stands behind the last request, and is thrown away.
    private boolean dropping = false;
    // Whether the reading was stopped here, and not by the HTTP layer for a body.
    private boolean stopped = false;

    @Override
    public void channelRead(final ChannelHandlerContext context, final Object message) {
        if (!dropping && (message instanceof final HttpContent content) && !(message instanceof LastHttpContent) && (content.content().readableBytes() < LARGEST_PART)) {
            join(context, content);
        } else {
            handOn(context);
            take(context, message);
        }
    }

    @Override
    public void channelReadComplete(final ChannelHandlerContext context) {
        handOn(context);
        context.fireChannelReadComplete();
    }

    private void join(final ChannelHandlerContext context, final HttpContent content) {
        final ByteBuf part = content.content();
        try {
            if ((joined != null) && (part.readableBytes() > joined.writableBytes())) {
                handOn(context);
            }
            if (joined == null) {
                joined = context.alloc().buffer(LARGEST_PART, LARGEST_PART);
            }
            joined.writeBytes(part);
        } finally {
            content.release();
        }
    }

    /** What is joined goes on, before anything which came behind it. */
    private void handOn(final ChannelHandlerContext context) {
        if (joined != null) {
            final HttpContent parts = new DefaultHttpContent(joined);
            joined = null;
            take(context, parts);
        }
    }

    private void take(final ChannelHandlerContext context, final Object message) {
        final boolean begins = message instanceof HttpRequest;
        dropping |= begins && last;
        if (dropping) {
            ReferenceCountUtil.release(message);
            if (!answering) {
                close(context);
            }
        } else if (waiting.isEmpty() && !(begins && answering)) {
            pass(context, message);
        } else if (begins && !waiting.isEmpty()) {
            ReferenceCountUtil.release(message);
            close(context);
        } else {
            waiting.add(message);
            stopped |= context.channel().config().isAutoRead();
            context.channel().config().setAutoRead(false);
        }
    }

    @Override
    public void write(final ChannelHandlerContext context, final Object message, final ChannelPromise promise) {
        final HttpResponseStatus status = (message instanceof final HttpResponse response) ? response.status() : HttpResponseStatus.OK;
        final boolean interim = status.codeClass() == HttpStatusClass.INFORMATIONAL;
        last |= (message instanceof final HttpResponse response) && !interim && !HttpUtil.isKeepAlive(response);
        if (HttpResponseStatus.SWITCHING_PROTOCOLS.equals(status)) {
            // From here on this is a socket, which has limits of its own.
            context.write(message, promise);
            resume(context.channel());
            context.pipeline().remove(this);
        } else if ((message instanceof LastHttpContent) && !interim) {
            // In a task of its own, as the HTTP layer marks the answer as ended after it has written it.
            context.write(message, promise.unvoid()).addListener(out -> context.executor().execute(() -> answered(context, out.isSuccess())));
        } else {
            context.write(message, promise);
        }
    }

    /** The connection is closed, or is a socket now. */
    @Override
    public void handlerRemoved(final ChannelHandlerContext context) {
        if (joined != null) {
            joined.release();
            joined = null;
        }
        waiting.forEach(ReferenceCountUtil::release);
        waiting.clear();
    }

    private void answered(final ChannelHandlerContext context, final boolean sent) {
        answering = false;
        final boolean open = context.channel().isActive();
        if (open && (!sent || dropping || (last && !waiting.isEmpty()))) {
            close(context);
        } else if (open && !waiting.isEmpty()) {
            // First, as the HTTP layer may stop the reading for a body while it takes the parts.
            resume(context.channel());
            while (!waiting.isEmpty()) {
                pass(context, waiting.poll());
            }
            // The HTTP layer sends what it answers at once when a read is complete.
            context.fireChannelReadComplete();
        }
    }

    private void pass(final ChannelHandlerContext context, final Object message) {
        if (message instanceof final HttpRequest request) {
            answering = true;
            last = !HttpUtil.isKeepAlive(request);
        }
        context.fireChannelRead(message);
    }

    /** Reads on. If the HTTP layer stopped the reading, it does that: it believes so, and would not stop it for the next body. */
    private void resume(final Channel channel) {
        if (stopped) {
            stopped = false;
            channel.config().setAutoRead(true);
        }
    }

    /** At once, without a word to a client which does not read. */
    private static void close(final ChannelHandlerContext context) {
        context.pipeline().firstContext().close();
    }
}
