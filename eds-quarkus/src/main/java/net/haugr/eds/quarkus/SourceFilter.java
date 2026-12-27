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
import io.quarkus.runtime.StartupEvent;
import io.quarkus.vertx.http.runtime.CurrentVertxRequest;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.http.HttpHeaders;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.net.SocketAddress;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.core.source.RequestEnd;
import net.haugr.eds.core.source.RequestFacts;
import net.haugr.eds.core.source.RequestSource;
import net.haugr.eds.core.source.TrustedProxies;
import org.eclipse.microprofile.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Tells the core where each request comes from (see
 * {@link RequestSource}): the address of the connection, or, if the connection
 * comes from one of the {@code eds.proxy.trusted} proxies
 * ({@code EDS_TRUSTED_PROXIES}, empty by default: nobody), the client address
 * which the proxy wrote at the end of {@code X-Forwarded-For}
 * ({@link TrustedProxies}). The source is kept with the request, so the
 * threads which handle it can read it, and for a WebSocket it is set as the
 * request parameter {@value RequestSource#PARAMETER}, replacing whatever the
 * client sent under that name, where the endpoint reads it.</p>
 *
 * <p>A list which holds an entry that is no address or range stops the start,
 * as a proxy which silently isn't trusted would put every client in one
 * source.</p>
 *
 * <p>The first request which carries {@code X-Forwarded-For} from a connection
 * that is no trusted proxy is told in the log, once, with the address of the
 * connection: a proxy which isn't trusted puts every client in one source,
 * and the address it really comes from is not always the one expected (in a
 * rootless container it is the host's own; {@value TrustedProxies#LOCAL}
 * names it).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class SourceFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(SourceFilter.class);
    // Before every other route filter of this module except HostGuard, so nothing of a request is handled without its source.
    private static final int PRIORITY = 2500;
    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final TrustedProxies proxies;
    private final AtomicBoolean untrustedTold = new AtomicBoolean(false);

    /**
     * CDI Constructor.
     *
     * @param config The configuration: {@code eds.proxy.trusted} ({@code EDS_TRUSTED_PROXIES})
     */
    @Inject
    public SourceFilter(final Config config) {
        this(TrustedProxies.parse(config.getOptionalValue("eds.proxy.trusted", String.class).orElse(null)));
    }

    SourceFilter(final TrustedProxies proxies) {
        this.proxies = proxies;
    }

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(this::check, PRIORITY);
    }

    /** At the start: the core reads the source of the request at hand from the HTTP layer. */
    void start(@Observes final StartupEvent event) {
        RequestSource.install(SourceFilter::current);
        RequestEnd.install(SourceFilter::endOfRequest);
        RequestFacts.install(SourceFilter::facts);
        LOGGER.info("The source of a request is the address of its connection{}.",
                proxies.isEmpty() ? " (no proxy is trusted: eds.proxy.trusted)" : ", or the client which a trusted proxy names (eds.proxy.trusted)");
        if (proxies.trustsThisHost()) {
            LOGGER.warn("eds.proxy.trusted ({} or loopback) trusts every process of this host to name the client of a request, as a proxy on this "
                    + "host can't be told from them: keep it only where every user and service of this host is trusted.", TrustedProxies.LOCAL);
        }
    }

    private static String current() {
        final RoutingContext context = context();

        return (context != null) ? context.get(RequestSource.PARAMETER) : null;
    }

    private static RequestFacts facts() {
        final RoutingContext context = context();

        return (context != null) ? context.get(RequestFacts.PARAMETER) : null;
    }

    /** The context of the request at hand, null for none. */
    static RoutingContext context() {
        if (!Arc.container().requestContext().isActive()) {
            return null;
        }
        return Arc.container().instance(CurrentVertxRequest.class).get().getCurrent();
    }

    private static void endOfRequest(final Runnable action) {
        final RoutingContext context = context();
        if (context != null) {
            onEnd(context, action);
        }
    }

    /**
     * Has the action run when the response of the request has ended or its connection was closed (see {@link RequestEnd}).
     * The handler is registered first and the state is looked at after: a handler which is added to a response which was
     * closed already is never called, and RESTEasy then skips the writer of a closed connection, so the action would
     * never run. A close between the registration and the look is called by the handler; the action may run twice.
     * What Vert.x does, as read in 4.5: the handlers of a request are one slot each of the response, which later code may
     * overwrite (the output stream of the response sets the exception and close handlers, so the end handler slot is the
     * one which stays); on a normal end it runs on the thread which ends the response, on a close on the thread of the
     * connection. The hook is registered in {@code DataService.content}, before the output stream of the response is created, so
     * the handlers which the output stream sets later stay (its exception and close handlers wake the writer of an abandoned download
     * only if it waits; one which does not wait is ended by its place, see {@code StreamLimit}); only the end handler slot is the hook's.
     */
    static void onEnd(final RoutingContext context, final Runnable action) {
        try {
            context.addEndHandler(_ -> action.run());
        } catch (IllegalStateException _) {
            action.run();
            return;
        }
        if (context.response().closed() || context.response().ended()) {
            action.run();
        }
    }

    void check(final RoutingContext context) {
        final HttpServerRequest request = context.request();
        final SocketAddress remote = request.remoteAddress();
        final String address = (remote != null) ? remote.hostAddress() : null;
        final List<String> forwarded = request.headers().getAll(FORWARDED_FOR);
        final String source = proxies.sourceOf(address, forwarded);
        if (!forwarded.isEmpty() && (address != null) && !proxies.trusts(address) && untrustedTold.compareAndSet(false, true)) {
            LOGGER.warn("A request came with {} from {}, which is no trusted proxy, so the header was not read (eds.proxy.trusted, EDS_TRUSTED_PROXIES). "
                    + "If it is your reverse proxy, trust it; '{}' trusts a proxy on this host, and with it every other process of this host "
                    + "(RUNNING.md); told once.", FORWARDED_FOR, address, TrustedProxies.LOCAL);
        }
        context.put(RequestSource.PARAMETER, source);
        context.put(RequestFacts.PARAMETER, new RequestFacts());
        if (request.getHeader(HttpHeaders.UPGRADE) != null) {
            // The client can't choose it: a parameter of the same name is replaced.
            request.params().set(RequestSource.PARAMETER, source);
        }
        context.next();
    }
}
