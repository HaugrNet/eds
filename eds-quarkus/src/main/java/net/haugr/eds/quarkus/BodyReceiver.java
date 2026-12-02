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

import io.quarkus.arc.Arc;
import io.quarkus.vertx.http.runtime.CurrentVertxRequest;
import io.vertx.core.Handler;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpHeaders;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpVersion;
import io.vertx.ext.web.RoutingContext;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.subscription.UniEmitter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.ByteArrayInputStream;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.services.BodyCounter;
import net.haugr.eds.core.source.RequestSource;
import net.haugr.eds.core.stream.RateFloor;
import org.jboss.resteasy.reactive.server.ServerRequestFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Receives the body of every request of the API but the upload of content
 * whole, on the event loop, before the request is matched and handed to a
 * thread of the worker pool, which then reads it from memory. Before, RESTEasy
 * read a body on the worker thread of its endpoint, which waited for every
 * byte as long as the read timeout (60 s): 200 anonymous connections, each
 * sending a byte a minute of a login, held every thread of the pool, and the
 * whole API stopped answering, for everybody (2026-12-02). The event loop
 * holds no thread while it waits, so no thread of the worker pool ever waits
 * for the body of a client.</p>
 *
 * <p>A body
 * <ul>
 *   <li>must keep up with a pace ({@link RateFloor}): {@value #GRACE_SECONDS}
 *   seconds of grace, then {@code eds.stream.min.bytes.per.second} on average,
 *   or {@value #FALLBACK_PACE} bytes a second where that is switched off. One
 *   which falls behind is ended: answered with 408, and the connection closed
 *   (HTTP/1.1) or the stream reset (HTTP/2);</li>
 *   <li>is counted as it arrives, also in HTTP/2, where a body needs no
 *   length: past the limit of {@link BodyLimit} it is answered with 413 and
 *   its stream reset, so the rest is never received, also for an endpoint
 *   which reads no body at all;</li>
 *   <li>takes a place among the bodies under way of its source
 *   ({@link BodyGate}, {@value #PER_SOURCE}; the source of
 *   {@link SourceFilter}), and its bytes of a budget of the memory, a quarter
 *   of the heap, as they arrive, so holding memory costs the client as much
 *   bandwidth; beyond either it is answered as busy (503, {@code SERVICE_BUSY}).</li>
 * </ul>
 *
 * <p>This is a pre-matching filter of RESTEasy, not of the HTTP layer, as RESTEasy pauses
 * the request when it takes it on, which an HTTP/2 request whose body has
 * ended refuses (it answered 500): here the request is RESTEasy's already, and
 * the body is handed on as its entity stream. The upload of content
 * ({@code PUT .../content}) is streamed to the database and keeps its own
 * limits: its endpoint checks the Session before it reads, takes a place of
 * the streams, and reads at the pace of the same floor.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class BodyReceiver {

    private static final Logger LOGGER = LoggerFactory.getLogger(BodyReceiver.class);

    /** The time at the start of a body which needs no bytes. */
    static final long GRACE_SECONDS = 10;
    /** The pace of a body where the stone's slowest pace is switched off. */
    static final long FALLBACK_PACE = 1024;
    /** Bodies under way of one source at once. */
    static final int PER_SOURCE = 32;
    static final String BUSY = "The stone is receiving as many request bodies as it allows, try again shortly.";
    static final int REQUEST_TIMEOUT = 408;

    private final Settings settings;
    private final BodyGate gate;

    /**
     * Default Constructor.
     */
    public BodyReceiver() {
        this(Settings.getInstance(), new BodyGate(PER_SOURCE, budget(Runtime.getRuntime().maxMemory())));
    }

    BodyReceiver(final Settings settings, final BodyGate gate) {
        this.settings = settings;
        this.gate = gate;
    }

    /**
     * The bytes all bodies may hold at once: a quarter of the heap, and at
     * least two bodies of the smallest limit.
     *
     * @param maxMemory The heap, in bytes
     * @return Bytes
     */
    static long budget(final long maxMemory) {
        return Math.max(maxMemory / 4, 2 * BodyCounter.MIN_LIMIT);
    }

    /** What the bodies may hold; for the tests. */
    BodyGate gate() {
        return gate;
    }

    /**
     * The pace a body must keep, from now.
     *
     * @return The floor
     */
    RateFloor floor() {
        final int pace = settings.getStreamMinRate();
        return RateFloor.start(GRACE_SECONDS, (pace > 0) ? pace : FALLBACK_PACE);
    }

    /**
     * Receives the body of the request, before anything else of RESTEasy
     * looks at it; its outcome is null to go on with the body as the entity
     * stream, or the answer which refuses it.
     *
     * @param requestContext The request
     * @return The outcome, once the body arrived or was refused
     */
    @ServerRequestFilter(preMatching = true, priority = Priorities.AUTHENTICATION - 500)
    public Uni<Response> receive(final ContainerRequestContext requestContext) {
        final RoutingContext context = Arc.container().instance(CurrentVertxRequest.class).get().getCurrent();
        if (context == null) {
            return Uni.createFrom().nullItem();
        }
        final HttpServerRequest request = context.request();
        final String path = context.normalizedPath();
        if (BodyLimit.isUpload(request.method(), path) || !hasBody(request)) {
            return Uni.createFrom().nullItem();
        }
        final long limit = BodyLimit.limitOf(settings, request.method(), path);
        return Uni.createFrom().emitter(outcome -> new Pending(requestContext, context, limit, outcome).start());
    }

    /**
     * Whether a body may follow: in HTTP/1.1 only with a length above 0 (a
     * chunked body is refused by {@link BodyLimit}); in HTTP/2 a body needs
     * no length, and a request without a body has none either, so until the
     * stream ends.
     */
    static boolean hasBody(final HttpServerRequest request) {
        if (request.isEnded()) {
            return false;
        }
        final String length = request.getHeader(HttpHeaders.CONTENT_LENGTH);
        if (length != null) {
            return !"0".equals(length.trim());
        }
        return request.version() == HttpVersion.HTTP_2;
    }

    /**
     * A body which is being received. Everything of it runs on the event loop
     * of its request, one thing at a time.
     */
    private final class Pending implements Handler<Buffer> {

        private final ContainerRequestContext requestContext;
        private final RoutingContext context;
        private final UniEmitter<? super Response> outcome;
        private final String source;
        private final long limit;
        private final boolean http2;
        private final RateFloor floor;
        // Let go of once the body is handed on as bytes, so it is held once.
        private Buffer body = Buffer.buffer();
        private long received = 0;
        private long taken = 0;
        private boolean underWay = false;
        private boolean over = false;
        private long timer = -1;

        private Pending(final ContainerRequestContext requestContext, final RoutingContext context, final long limit,
                        final UniEmitter<? super Response> outcome) {
            this.requestContext = requestContext;
            this.context = context;
            this.outcome = outcome;
            this.source = context.get(RequestSource.PARAMETER);
            this.limit = limit;
            this.http2 = context.request().version() == HttpVersion.HTTP_2;
            this.floor = floor();
        }

        void start() {
            // Whatever ends the request gives back what its body holds.
            context.addEndHandler(_ -> release());
            if (!gate.start(source)) {
                LOGGER.debug("A request body of {} was answered as busy: the source has {} under way.", source, gate.perSource());
                refuse(ReturnCode.SERVICE_BUSY.getHttpCode(), ReturnCode.SERVICE_BUSY, BUSY);
                return;
            }
            underWay = true;
            final HttpServerRequest request = context.request();
            request.exceptionHandler(_ -> release());
            request.handler(this);
            request.endHandler(_ -> arrived());
            if (!http2 && "100-continue".equalsIgnoreCase(request.getHeader(HttpHeaders.EXPECT))) {
                // The client waits for this before it sends the body.
                context.response().writeContinue();
            }
            arm(floor.nanosLeft(1));
            request.resume();
        }

        @Override
        public void handle(final Buffer part) {
            if (over) {
                return;
            }
            received += part.length();
            if (received > limit) {
                LOGGER.debug("A request body was ended at {} bytes, over the {} allowed.", received, limit);
                refuse(ReturnCode.CONTENT_TOO_LARGE.getHttpCode(), ReturnCode.CONTENT_TOO_LARGE, BodyLimit.tooLargeMessage(limit));
            } else if (gate.take(part.length())) {
                taken += part.length();
                body.appendBuffer(part);
            } else {
                LOGGER.debug("A request body was answered as busy: the bodies under way hold {} bytes.", gate.budget());
                refuse(ReturnCode.SERVICE_BUSY.getHttpCode(), ReturnCode.SERVICE_BUSY, BUSY);
            }
        }

        private void arm(final long nanos) {
            timer = context.vertx().setTimer(Math.max(1, TimeUnit.NANOSECONDS.toMillis(nanos) + 1), _ -> tick());
        }

        // Whether the next byte is late; if not, the timer is set for when it will be.
        private void tick() {
            timer = -1;
            if (over) {
                return;
            }
            final long left = floor.nanosLeft(received + 1);
            if (left > 0) {
                arm(left);
            } else {
                LOGGER.info("A request body was ended: it arrived slower than {} bytes a second after {} seconds of grace.",
                        floor.bytesPerSecond(), GRACE_SECONDS);
                refuse(REQUEST_TIMEOUT, ReturnCode.VERIFICATION_WARNING,
                        "The request body arrived slower than " + floor.bytesPerSecond() + " bytes a second.");
            }
        }

        private void arrived() {
            if (over) {
                return;
            }
            stop();
            final byte[] bytes = body.getBytes();
            body = null;
            requestContext.setEntityStream(new ByteArrayInputStream(bytes));
            outcome.complete(null);
        }

        /**
         * Answers the request without its body, which is not received any
         * further: the request is paused, and once the answer is out the
         * connection is closed (HTTP/1.1, which can't skip the rest) or the
         * stream reset (HTTP/2).
         */
        private void refuse(final int status, final ReturnCode returnCode, final String message) {
            stop();
            final HttpServerRequest request = context.request();
            if (!request.isEnded()) {
                request.pause();
            }
            final Response.ResponseBuilder answer = Response.status(status).type(MediaType.APPLICATION_JSON_TYPE)
                    .entity(new EDSResponse(returnCode, message));
            if (!http2) {
                answer.header(HttpHeaders.CONNECTION.toString(), "close");
            }
            context.addEndHandler(_ -> {
                if (http2) {
                    context.response().reset(BodyLimit.CANCEL);
                } else {
                    request.connection().close();
                }
            });
            outcome.complete(answer.build());
        }

        private void stop() {
            over = true;
            if (timer != -1) {
                context.vertx().cancelTimer(timer);
                timer = -1;
            }
            if (underWay) {
                underWay = false;
                gate.arrived(source);
            }
        }

        // The answer is out, or the connection gone: nothing of the body is held any more.
        private void release() {
            stop();
            gate.give(taken);
            taken = 0;
        }
    }
}
