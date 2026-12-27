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
import io.vertx.ext.web.RoutingContext;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.subscription.UniEmitter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.ref.Cleaner;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.source.RequestSource;
import net.haugr.eds.core.stream.RateFloor;
import org.jboss.resteasy.reactive.common.core.ResteasyReactiveCallbackContext;
import org.jboss.resteasy.reactive.server.ServerRequestFilter;
import org.jboss.resteasy.reactive.server.core.CurrentRequestManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Receives the body of every request of the API but the upload of content
 * (and a GET of the contract, whose body {@link SpecificationRoute} throws away)
 * whole, on the event loop, before the request is matched and handed to a
 * thread of the worker pool, which then reads it from memory. Before, RESTEasy
 * read a body on the worker thread of its endpoint, which waited for every
 * byte as long as the read timeout (60 s): 200 anonymous connections, each
 * sending a byte a minute of a login, held every thread of the pool, and the
 * whole API stopped answering, for everybody. The event loop
 * holds no thread while it waits, so no thread of the worker pool ever waits
 * for the body of a client.</p>
 *
 * <p>A body</p>
 * <ul>
 *   <li>has a class by its method and path ({@link BodyClass}), which decides its limit, the part of the memory
 *   it takes its bytes from ({@link BodyPool}) and the longest time it may take in all: {@value #PRE_AUTH_SECONDS}
 *   seconds for the requests before the authentication (login and the like, and what the table of
 *   {@link BodyLimit} does not name), {@value #JSON_SECONDS} for the other JSON requests and the
 *   thumbnails, {@value #LARGE_SECONDS} for the bodies which may carry inline content, secrets or the content of
 *   an entry. These are constants, not settings, and do not depend on the pace below;</li>
 *   <li>must keep up with a pace ({@link RateFloor}) as well: {@value #GRACE_SECONDS}
 *   seconds of grace, then {@code eds.stream.min.bytes.per.second} on average,
 *   or {@value #FALLBACK_PACE} bytes a second where that is switched off. One
 *   which falls behind, or is not complete by the end of its time, is ended: answered with 408,
 *   and the connection closed. The pace is an average, so a body which
 *   sent nearly everything at once could be silent for the rest of its length over the pace (522 seconds for
 *   16 MiB, where the idle timeout of the connection ends a silent one after 5 minutes); the time in all is
 *   what ends it;</li>
 *   <li>is counted as it arrives, a second line behind its length ({@link BodyLimit}): past the limit of its
 *   class it is answered with 413 and the connection closed, so the rest is never received;</li>
 *   <li>takes its bytes of the pool of its class, as they arrive, so holding memory costs the client as much
 *   bandwidth ({@link BodyGate}); beyond what the pool has left, or what its source may hold of the pool (the
 *   share of the source, see {@link BodyGate#share(BodyPool)}; the source of {@link SourceFilter}), it is answered
 *   as busy (503, {@code SERVICE_BUSY}). The pools share an eighth of the heap, and what one holds is never taken
 *   from another. The stone does not count the bodies of a source, only their bytes: a body of one byte holds one
 *   byte. Behind a proxy which the stone does not trust the whole group is one source, so one who really sends the
 *   share of a pool keeps every body of that pool of the group answered as busy for as long as he sends.</li>
 * </ul>
 *
 * <p>The bytes stay held until nothing of the stone holds the body any more, not only until it has arrived: a request
 * which then waits (for a lock, the database, or for longer after a wrong passphrase) keeps them. They go back when the
 * response ends, or, if the client leaves before, when the thread which works on the request is done with it: it does not
 * notice that the client has gone, and holds the body as before.</p>
 *
 * <p>This is a pre-matching filter of RESTEasy, not of the HTTP layer: here
 * the request is RESTEasy's already, and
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
    /** The longest time of the body of a request before the authentication, in seconds. */
    static final long PRE_AUTH_SECONDS = 10;
    /** The longest time of the body of another JSON request or a thumbnail, in seconds. */
    static final long JSON_SECONDS = 60;
    /** The longest time of a large body, in seconds. */
    static final long LARGE_SECONDS = 130;
    /** The pace of a body where the stone's slowest pace is switched off. */
    static final long FALLBACK_PACE = 1024;
    static final String BUSY = "The stone cannot take this request body now: its memory for request bodies is in use, "
            + "or this source has used its share of it. Try again shortly.";
    static final int REQUEST_TIMEOUT = 408;

    // One line a minute for the whole stone: any anonymous client can make a source hold its share, so it is neither
    // a line for each nor a warning.
    private static final long SOURCE_FULL_LOG_NANOS = TimeUnit.MINUTES.toNanos(1);

    /** For what a request holds and whose end nobody told: an error (no memory) can end the work on a request without a word. */
    static final Cleaner CLEANER = Cleaner.create();

    private final Settings settings;
    private final AtomicLong lastSourceFullLog = new AtomicLong(System.nanoTime() - SOURCE_FULL_LOG_NANOS);
    // Swapped for a small one by the tests only, while no body is under way.
    private final AtomicReference<BodyGate> gate = new AtomicReference<>();
    // The time in all of each pool, in seconds; the tests make them short.
    private final AtomicReference<Caps> caps = new AtomicReference<>();

    /**
     * Default Constructor.
     */
    public BodyReceiver() {
        this(Settings.getInstance());
    }

    BodyReceiver(final Settings settings) {
        this(settings, BodyGate.forHeap(Runtime.getRuntime().maxMemory(), BodyClass.LARGE.limit(settings)),
                PRE_AUTH_SECONDS, JSON_SECONDS, LARGE_SECONDS);
    }

    BodyReceiver(final Settings settings, final BodyGate bodyGate, final long preAuthSeconds, final long jsonSeconds, final long largeSeconds) {
        this.settings = settings;
        this.gate.set(bodyGate);
        this.caps.set(new Caps(preAuthSeconds, jsonSeconds, largeSeconds));
    }

    /**
     * Sets the longest time of a body of each pool, for the tests.
     *
     * @param preAuthSeconds The pool of the requests before the authentication
     * @param jsonSeconds    The pool of the JSON requests
     * @param largeSeconds   The pool of the large bodies
     */
    void caps(final long preAuthSeconds, final long jsonSeconds, final long largeSeconds) {
        this.caps.set(new Caps(preAuthSeconds, jsonSeconds, largeSeconds));
    }

    /**
     * The answer to a body which arrived slower than the pace, with the setting which holds it.
     *
     * @param bytesPerSecond The pace the body had to keep
     * @return The text
     */
    static String slowText(final long bytesPerSecond) {
        return "The request body arrived slower than " + bytesPerSecond + " bytes a second (eds.stream.min.bytes.per.second).";
    }

    /** What the bodies may hold; for the tests. */
    BodyGate gate() {
        return gate.get();
    }

    /**
     * Sets what the bodies may hold, for the tests, which make it small; only while no body is under way.
     *
     * @param bodyGate The gate
     */
    void gate(final BodyGate bodyGate) {
        this.gate.set(bodyGate);
    }

    /**
     * The pace and the time in all a body of the pool must keep, from now.
     *
     * @param pool The pool of the body
     * @return The deadline
     */
    BodyDeadline deadline(final BodyPool pool) {
        final int pace = settings.getStreamMinRate();
        return new BodyDeadline(RateFloor.start(GRACE_SECONDS, (pace > 0) ? pace : FALLBACK_PACE), caps.get().seconds(pool), System::nanoTime);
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
        final BodyClass bodyClass = BodyLimit.classOf(request.method(), path);
        return Uni.createFrom().emitter(outcome -> new Pending(requestContext, context, bodyClass, outcome).start());
    }

    /**
     * Whether a body follows: only with a length above 0 (a chunked body is
     * refused by {@link BodyLimit}).
     */
    static boolean hasBody(final HttpServerRequest request) {
        if (request.isEnded()) {
            return false;
        }
        final String length = request.getHeader(HttpHeaders.CONTENT_LENGTH);
        return (length != null) && !"0".equals(length.trim());
    }

    private record Caps(long preAuth, long json, long large) {

        long seconds(final BodyPool pool) {
            return switch (pool) {
                case PRE_AUTH -> preAuth;
                case JSON -> json;
                case LARGE -> large;
            };
        }
    }

    /**
     * What a body has taken of its pool. It knows nothing of the request, as the cleaner holds it for as long as the body lives.
     */
    private record Held(BodyGate gate, String source, BodyPool pool, AtomicLong bytes) {

        // Several may call it, on any thread: the bytes go back once, to the pool they came from.
        void release() {
            gate.give(source, pool, bytes.getAndSet(0));
        }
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
        private final BodyClass bodyClass;
        private final BodyPool pool;
        private final long limit;
        // The gate this body started at, so what it took goes back to the same one.
        private final BodyGate taking = BodyReceiver.this.gate.get();
        private final BodyDeadline deadline;
        // Let go of once the body is handed on as bytes, so it is held once.
        private Buffer body = Buffer.buffer();
        private long received = 0;
        private final Held held;
        // The request as RESTEasy has it, which tells when it is done with it.
        private final ResteasyReactiveCallbackContext work = CurrentRequestManager.get();
        // Whether RESTEasy has the body, and with it the thread which works on the request.
        private volatile boolean handedOn = false;
        private volatile boolean over = false;
        private volatile long timer = -1;

        private Pending(final ContainerRequestContext requestContext, final RoutingContext context, final BodyClass bodyClass,
                        final UniEmitter<? super Response> outcome) {
            this.requestContext = requestContext;
            this.context = context;
            this.outcome = outcome;
            this.source = context.get(RequestSource.PARAMETER);
            this.bodyClass = bodyClass;
            this.pool = bodyClass.pool();
            this.limit = bodyClass.limit(settings);
            this.held = new Held(taking, source, pool, new AtomicLong(0));
            if (pool == BodyPool.LARGE) {
                // The limit may have been raised since the gate was made.
                taking.raiseLargeLimit(limit);
            }
            this.deadline = deadline(pool);
        }

        void start() {
            context.addEndHandler(_ -> ended());
            final HttpServerRequest request = context.request();
            request.exceptionHandler(_ -> ended());
            request.handler(this);
            request.endHandler(_ -> arrived());
            if ("100-continue".equalsIgnoreCase(request.getHeader(HttpHeaders.EXPECT))) {
                // The client waits for this before it sends the body.
                context.response().writeContinue();
            }
            arm(deadline.nanosLeft(0));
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
                refuse(ReturnCode.CONTENT_TOO_LARGE.getHttpCode(), ReturnCode.CONTENT_TOO_LARGE, BodyLimit.tooLargeMessage(bodyClass, limit));
            } else {
                final BodyGate.Fit fit = taking.take(source, pool, part.length());
                if (fit == BodyGate.Fit.TAKEN) {
                    held.bytes().addAndGet(part.length());
                    body.appendBuffer(part);
                } else {
                    busy(fit);
                }
            }
        }

        // Tells once a minute that a source holds its share of the bodies.
        private void sourceFull() {
            final long now = System.nanoTime();
            final long last = lastSourceFullLog.get();
            if (((now - last) >= SOURCE_FULL_LOG_NANOS) && lastSourceFullLog.compareAndSet(last, now)) {
                LOGGER.info("A source holds its share of the request bodies and its next body was answered as busy: if the source is a proxy, "
                        + "see eds.proxy.trusted.");
            }
        }

        private void busy(final BodyGate.Fit fit) {
            if (fit == BodyGate.Fit.SOURCE_FULL) {
                LOGGER.debug("A request body of {} was answered as busy: the source holds its share of the pool {}.", source, pool);
                sourceFull();
            } else {
                LOGGER.debug("A request body was answered as busy: the bodies of the pool {} hold {} bytes.", pool, taking.budget(pool));
            }
            refuse(ReturnCode.SERVICE_BUSY.getHttpCode(), ReturnCode.SERVICE_BUSY, BUSY);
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
            final long left = deadline.nanosLeft(received);
            if (left > 0) {
                arm(left);
            } else if (deadline.totalLeft() <= 0) {
                LOGGER.info("A request body of the pool {} was ended: it was not complete after {} seconds.", pool, deadline.totalSeconds());
                refuse(REQUEST_TIMEOUT, ReturnCode.VERIFICATION_WARNING,
                        "The request body did not arrive within " + deadline.totalSeconds() + " seconds.");
            } else {
                LOGGER.info("A request body of the pool {} was ended: it arrived slower than {} bytes a second after {} seconds of grace.",
                        pool, deadline.bytesPerSecond(), GRACE_SECONDS);
                refuse(REQUEST_TIMEOUT, ReturnCode.VERIFICATION_WARNING,
                        slowText(deadline.bytesPerSecond()));
            }
        }

        private void arrived() {
            if (over) {
                return;
            }
            stop();
            final byte[] bytes = body.getBytes();
            body = null;
            final InputStream stream = new ByteArrayInputStream(bytes);
            CLEANER.register(stream, held::release);
            work.registerCompletionCallback(_ -> held.release());
            requestContext.setEntityStream(stream);
            // Last: if one of these fails for want of memory, the close of the connection still gives the bytes back.
            handedOn = true;
            outcome.complete(null);
        }

        /**
         * Answers the request without its body, which is not received any
         * further: the request is paused, and once the answer is out the
         * connection is closed, as the rest can't be skipped.
         */
        private void refuse(final int status, final ReturnCode returnCode, final String message) {
            stop();
            final HttpServerRequest request = context.request();
            if (!request.isEnded()) {
                request.pause();
            }
            final Response.ResponseBuilder answer = Response.status(status).type(MediaType.APPLICATION_JSON_TYPE)
                    .entity(new EDSResponse(returnCode, message)).header(HttpHeaders.CONNECTION.toString(), "close");
            context.addEndHandler(_ -> request.connection().close());
            outcome.complete(answer.build());
        }

        private void stop() {
            over = true;
            if (timer != -1) {
                context.vertx().cancelTimer(timer);
                timer = -1;
            }
        }

        // The answer is out, or the connection is gone. If it is gone while a thread works on the request, that one still
        // holds the body: the bytes go back when RESTEasy is done with the request, answered or not.
        private void ended() {
            stop();
            body = null;
            if (!handedOn || context.response().ended()) {
                held.release();
            }
        }
    }
}
