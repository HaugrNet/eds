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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.EventLoop;
import io.quarkus.runtime.StartupEvent;
import io.vertx.core.net.impl.ConnectionBase;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.source.RequestFacts;
import net.haugr.eds.core.source.RequestSource;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.LargeContent;
import net.haugr.eds.core.stream.StreamLimit;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;
import org.jboss.resteasy.reactive.server.SimpleResourceInfo;
import org.jboss.resteasy.reactive.server.core.CurrentRequestManager;
import org.jboss.resteasy.reactive.server.core.ResteasyReactiveRequestContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Gives a large answer to a read a place ({@link StreamLimit#ANSWERS}), so that clients which do not read their answers never
 * take all workers: a worker which writes one waits without a deadline while more of it is unread than the connection takes. What
 * is not large ({@link AnswerSize}) never makes a worker wait, and needs none.</p>
 *
 * <p>An answer with large content has a place before its content is loaded ({@link LargeContent}), as it takes much memory: the
 * core asks for it then ({@link ContentGate}), and here the answer only becomes one which can go to somebody else.</p>
 *
 * <p>Without a place the read is answered as busy, and the client asks again. The answer to a write is let through as it is,
 * however large: the write is done, and a client which is told busy would repeat it. The answers to the writes of entries are kept
 * small by {@link AnswerFilter}; what is left are changes of the settings and of the status keys.</p>
 *
 * <p>Either place is given back when RESTEasy is done with the request, however that ended, and the last of the answer has left the
 * stone or its connection is closed: a worker can be done with an answer nobody reads, if the connection is slower than it. Not when
 * the request has ended: that is told at the close of the connection too, while the worker still holds the answer. If an error
 * (no memory) ends the work without a word, the place is given back when the request is garbage, and with it the answer.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class AnswerPlaces {

    private static final Logger LOGGER = LoggerFactory.getLogger(AnswerPlaces.class);
    // After the filter which leaves out what is large of an entry, and before the one which counts the answers for the status.
    private static final int PRIORITY = 5500;
    private static final int PLACES_OF_THE_STONE = 32;
    private static final int PLACES_OF_A_MEMBER = 6;
    // Only for a place which was forgotten; a slow client may read for hours.
    private static final long LIFETIME_SECONDS = TimeUnit.DAYS.toSeconds(1);

    // The name the gate of a request is kept under, with the request.
    private static final String CONTENT = "eds.answer.content";

    private final ObjectMapper mapper;
    private final AtomicReference<Places> places = new AtomicReference<>(new Places(PLACES_OF_THE_STONE, PLACES_OF_A_MEMBER));

    /** How many places there are. */
    private record Places(int ofTheStone, int ofAMember) {
    }

    /**
     * Constructor.
     *
     * @param mapper The object mapper of the stone, which writes the answers
     */
    @Inject
    public AnswerPlaces(final ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** At the start: the core asks for the places of the answers with large content here. */
    void start(@Observes final StartupEvent event) {
        LargeContent.install(AnswerPlaces::contentGate);
    }

    /** The gate of the request at hand, null without one. */
    static ContentGate contentGate() {
        final RoutingContext context = SourceFilter.context();
        ContentPlace gate = null;
        if (context != null) {
            gate = context.get(CONTENT);
            if (gate == null) {
                gate = new ContentPlace(context);
                context.put(CONTENT, gate);
            }
        }

        return gate;
    }

    /** The place of an answer with large content, which the worker of its request takes and nobody else sees. */
    private static final class ContentPlace implements ContentGate {

        private final RoutingContext context;
        private StreamLimit.Place place = null;
        private long stored = 0;

        private ContentPlace(final RoutingContext context) {
            this.context = context;
        }

        @Override
        public void loading(final long memberId, final long storedBytes) {
            stored = storedBytes;
            if (place == null) {
                final StreamLimit.Place taken = LargeContent.take(memberId, context.get(RequestSource.PARAMETER), Settings.getInstance().getDataMaxInlineSize());
                releaseWith(CurrentRequestManager.get(), taken);
                place = taken;
            }
        }

        @Override
        public void giveBack() {
            if (place != null) {
                place.release();
                place = null;
            }
        }

        /** The answer is ready to be written, if it has a place: whether it has. */
        private boolean isWritten() {
            if (place != null) {
                place.loaded(stored, closer(context));
            }

            return place != null;
        }
    }

    /**
     * Sets how many places there are, for the tests.
     *
     * @param ofTheStone Places in all
     * @param ofAMember  Places of a Member
     */
    void places(final int ofTheStone, final int ofAMember) {
        places.set(new Places(ofTheStone, ofAMember));
    }

    /**
     * Takes the place for a large answer to a read, or answers it as busy.
     *
     * @param request   The request
     * @param response  The response
     * @param operation The method which answered; without a name if none did, and then the answer is small
     */
    @ServerResponseFilter(priority = PRIORITY)
    public void place(final ContainerRequestContext request, final ContainerResponseContext response, final SimpleResourceInfo operation) {
        final String method = operation.getMethodName();
        if ((method != null) && (response.getEntity() instanceof EDSResponse answer)) {
            // Not from the request, which is a wrapper within a filter of the responses.
            final RoutingContext context = CurrentRequestManager.get().serverRequest().unwrap(RoutingContext.class);
            final RequestFacts facts = context.get(RequestFacts.PARAMETER);
            final ContentPlace content = context.get(CONTENT);
            final boolean placed = (content != null) && content.isWritten();
            if (!placed && isRead(method, facts.isChanging()) && AnswerSize.isLarge(mapper, answer)) {
                final Places now = places.get();
                try {
                    final StreamLimit.Place place = StreamLimit.ANSWERS.take(facts.memberId(), context.get(RequestSource.PARAMETER), now.ofTheStone(), now.ofAMember(),
                            LIFETIME_SECONDS, closer(context));
                    releaseWith(CurrentRequestManager.get(), place);
                } catch (EDSException e) {
                    refuse(request, response, e);
                }
            }
        }
    }

    // The one way for both kinds of places. Nothing is written with the empty buffer, whose turn comes after all of the answer. The
    // listener holds the context, else the answer would be garbage, and its place given back, while its bytes wait in the connection.
    private static void releaseWith(final ResteasyReactiveRequestContext handled, final StreamLimit.Place place) {
        final RoutingContext context = handled.serverRequest().unwrap(RoutingContext.class);
        handled.registerCompletionCallback(_ -> channel(context).writeAndFlush(Unpooled.EMPTY_BUFFER).addListener(_ -> {
            place.release();
            Reference.reachabilityFence(context);
        }));
        BodyReceiver.CLEANER.register(context, place::release);
    }

    private static Channel channel(final RoutingContext context) {
        return ((ConnectionBase) context.request().connection()).channel();
    }

    /**
     * Whether an operation only reads, so that its answer may be refused.
     *
     * @param method   The name of the method of the service
     * @param changing Whether the request was told to change something, for a method which does both
     * @return True for a read
     */
    static boolean isRead(final String method, final boolean changing) {
        return method.startsWith("get") || method.startsWith("fetch") || method.equals("sanitized") || (method.equals("settings") && !changing);
    }

    // As every refusal: with the status for the operations which answer with one, and else only with the code.
    private static void refuse(final ContainerRequestContext request, final ContainerResponseContext response, final EDSException busy) {
        response.setEntity(new EDSResponse(busy.getReturnCode(), busy.getMessage()));
        // A GET or a HEAD; what only reads and is a POST is a JSON operation.
        if (!HttpMethod.POST.equals(request.getMethod())) {
            response.setStatus(busy.getReturnCode().getHttpCode());
        }
    }

    /**
     * What ends an answer whose place is taken away: it closes the connection, which wakes the worker. It only hands that to the
     * thread of the connection, as it is called with the lock of the limit held, and the end of an answer holds the lock of the
     * connection when its place is given back. There it looks whether this answer is out: the connection may have the next.
     * It holds the request weakly, as the limit holds the place, and with it this: else no request whose end nobody told is garbage.
     */
    static Runnable closer(final RoutingContext context) {
        return closer(new WeakReference<>(context), channel(context).eventLoop());
    }

    private static Runnable closer(final WeakReference<RoutingContext> request, final EventLoop connection) {
        return () -> {
            try {
                connection.execute(() -> {
                    final RoutingContext unread = request.get();
                    if ((unread != null) && (!unread.response().ended() || !channel(unread).isWritable())) {
                        closeFromTheFront(channel(unread));
                    }
                });
            } catch (RejectedExecutionException e) {
                LOGGER.debug("The stone has stopped, and its connections are closed.", e);
            }
        };
    }

    // From the end of the pipeline the close would wait behind the bytes which the client does not take.
    private static void closeFromTheFront(final Channel channel) {
        final ChannelHandlerContext first = channel.pipeline().firstContext();
        if (first != null) {
            first.close();
        }
    }
}
