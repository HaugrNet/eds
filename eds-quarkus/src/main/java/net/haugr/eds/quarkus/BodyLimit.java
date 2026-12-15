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
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.http.HttpVersion;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.services.OriginFilter;
import net.haugr.eds.core.services.BodyCounter;

/**
 * <p>Limits the body of every request but the upload of content, before any
 * of it is read. The HTTP layer has one limit for all routes,
 * {@code quarkus.http.limits.max-body-size}, which the content upload needs
 * to be above {@code eds.stream.max.object.size} (1100M). So every other
 * request, JSON which is parsed before anybody is authenticated, could carry
 * as much: four anonymous requests of 300 MB at once took a stone with a heap
 * of 512 MB down.</p>
 *
 * <p>The limit is that of the {@link BodyClass} of the request, which a table
 * by method and normalized path gives, never the length it announces:</p>
 * <ul>
 *   <li>{@link BodyClass#PRE_AUTH}, 64 KiB: login, logout, authenticated, version, masterKey, which are answered
 *   before anybody is authenticated; and everything which the table does not name: a body on GET, HEAD, DELETE
 *   or OPTIONS, an unknown path, an operation nobody put in the table;</li>
 *   <li>{@link BodyClass#JSON}, 1 MiB: every other operation of the API with a body;</li>
 *   <li>{@link BodyClass#THUMBNAIL}, {@link Constants#MAX_THUMBNAIL_SIZE}: {@code PUT .../thumbnail};</li>
 *   <li>{@link BodyClass#LARGE}, {@link BodyCounter#limit(Settings)}, the largest content the JSON {@code data}
 *   field may hold, {@code eds.data.max.inline.size}, in Base64 and with room for the rest of the request, and at
 *   least 16 MiB: the operations which can carry inline content, secrets (up to 500 of 64 KiB, of which the limit of the class lets 16 MiB through) or the content of
 *   an entry: {@code addData}, {@code updateData} (both forms), {@code setSecrets} (both forms) and the entries
 *   of the features.</li>
 * </ul>
 * <p>The class says what the request may be, not who sends it: the credential of the RPC operations is a field
 * of the body, which has to be read to see who asks, so the large class can't be kept for the authenticated.
 * That is a 2.1 candidate (it needs the REST forms with a verified Session, and a narrower contract).</p>
 *
 * <p>A body over its limit is answered with 413. A body without a length can't be
 * measured before it is read: chunked, in HTTP/1.1, is answered with 411; a
 * body of HTTP/2 without {@code content-length} passes here, as the headers
 * can't tell it from no body at all, takes its class by the path like any
 * other, and is counted while it arrives ({@link BodyReceiver}), which resets
 * its stream once it passes the limit.
 * Rune, Tolk and the generated clients always send the length.</p>
 *
 * <p>How long a body may take, and how many may be under way, is
 * {@link BodyReceiver}'s, which receives the body of every request of the API
 * before it is handed on.</p>
 *
 * <p>The upload of content ({@code PUT .../content}) is streamed and limited
 * by its endpoint. It is told by the normalized path, the one requests are
 * routed by, so {@code /data/./content} is no upload; {@link PlainPath} refuses such a path before this runs, and for a
 * path which passes the normalized path is the path as sent (the matcher of RESTEasy reads the same one, also after
 * {@code IdCaseFilter}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class BodyLimit {

    // Runs before the routes, so before any of the body is read.
    private static final int PRIORITY = 1000;
    // A length of up to 18 digits always fits a long.
    private static final Pattern LENGTH = Pattern.compile("\\d{1,18}");
    private static final String ORIGIN = "Origin";
    private static final String LENGTH_REQUIRED = "A request body needs a Content-Length.";
    // The stream of a refused request is ended, as its body is never read.
    static final long CANCEL = 8;
    private static final String DATA = Pattern.quote(Constants.REST_API + Constants.REST_DATA_BASE) + "/[^/]+/";
    private static final Pattern UPLOAD = Pattern.compile(DATA + "content/?");
    private static final String API = Constants.REST_API;
    private static final String ONE_SEGMENT = "[^/]+";
    private static final List<Route> ROUTES = routes();

    private final Settings settings;

    /**
     * Default Constructor.
     */
    public BodyLimit() {
        this(Settings.getInstance());
    }

    BodyLimit(final Settings settings) {
        this.settings = settings;
    }

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(this::check, PRIORITY);
    }

    /**
     * Tells the counter of the bodies how to end a stream.
     *
     * @param event The start of the stone
     */
    void start(@Observes final StartupEvent event) {
        BodyCounter.onOverflow(BodyLimit::endStream);
    }

    /**
     * Ends the HTTP/2 stream of the request at hand, whose body passed the
     * limit while it was read: the client is told to stop sending, and gets
     * no answer on it. HTTP/1.1 has no body without a length here (411). The
     * bodies of the API are received whole before they are read
     * ({@link BodyReceiver}), so this is the second line.
     */
    static void endStream() {
        if (!Arc.container().requestContext().isActive()) {
            return;
        }
        final RoutingContext context = Arc.container().instance(CurrentVertxRequest.class).get().getCurrent();
        if ((context != null) && (context.request().version() == HttpVersion.HTTP_2) && !context.request().isEnded()) {
            context.response().reset(CANCEL);
        }
    }

    /**
     * The largest body of the class {@link BodyClass#LARGE}, the one the inline content may fill.
     *
     * @return Bytes
     */
    long limit() {
        return BodyCounter.limit(settings);
    }

    /**
     * The class of the body of the request: that of the table entry which names the method and the path, else
     * the smallest.
     *
     * @param method The method of the request
     * @param path   Its normalized path
     * @return The class, never null
     */
    static BodyClass classOf(final HttpMethod method, final String path) {
        final BodyClass listed = listed(method, path);
        return (listed != null) ? listed : BodyClass.PRE_AUTH;
    }

    /**
     * The class which the table names for the method and the path.
     *
     * @param method The method of the request
     * @param path   Its normalized path
     * @return The class, or null if no entry names them
     */
    static BodyClass listed(final HttpMethod method, final String path) {
        if (path == null) {
            return null;
        }
        for (final Route route : ROUTES) {
            if ((route.method == method) && route.path.matcher(path).matches()) {
                return route.bodyClass;
            }
        }
        return null;
    }

    private record Route(HttpMethod method, Pattern path, BodyClass bodyClass) {
    }

    /**
     * The table. One entry for every operation of the API which has a body; what is not here has the smallest
     * class, so an operation which is added and not listed fails its test (BodyClassTableTest) and, until it is
     * listed, accepts no more than 64 KiB.
     */
    private static List<Route> routes() {
        final List<Route> routes = new ArrayList<>();
        final String members = Constants.REST_MEMBERS_BASE;
        final String circles = Constants.REST_CIRCLES_BASE;
        final String circle = circles + "/{circleId}";
        final String data = Constants.REST_DATA_BASE;
        final String entry = circle + Constants.REST_FEATURES_BASE + "/{feature}/entries";

        add(routes, BodyClass.PRE_AUTH, HttpMethod.POST, members + Constants.REST_MEMBERS_LOGIN, members + Constants.REST_MEMBERS_LOGOUT,
                Constants.REST_AUTHENTICATED, Constants.REST_VERSION, Constants.REST_MASTERKEY);

        add(routes, BodyClass.THUMBNAIL, HttpMethod.PUT, data + Constants.REST_DATA_THUMBNAIL);

        add(routes, BodyClass.LARGE, HttpMethod.POST, data + Constants.REST_DATA_ADD, data + Constants.REST_DATA_UPDATE, data,
                Constants.REST_TRUSTEES_BASE + Constants.REST_TRUSTEES_SECRETS, entry);
        add(routes, BodyClass.LARGE, HttpMethod.PUT, data + "/{dataId}", circle + "/secrets", entry + "/{entryId}");

        add(routes, BodyClass.JSON, HttpMethod.POST, Constants.REST_MASTERKEY_ROTATION, Constants.REST_SETTINGS, Constants.REST_SANITIZED,
                Constants.REST_STATUS_BASE + Constants.REST_STATUS_KEYS, members,
                members + Constants.REST_MEMBERS_CREATE, members + Constants.REST_MEMBERS_INVITE, members + Constants.REST_MEMBERS_ALTER,
                members + Constants.REST_MEMBERS_UPDATE, members + Constants.REST_MEMBERS_INVALIDATE, members + Constants.REST_MEMBERS_RECOVERY,
                members + Constants.REST_MEMBERS_ROTATE_KEYS, members + Constants.REST_MEMBERS_DELETE, members + Constants.REST_MEMBERS_FETCH,
                circles, circles + Constants.REST_CIRCLES_CREATE, circles + Constants.REST_CIRCLES_UPDATE, circles + Constants.REST_CIRCLES_DELETE,
                circles + Constants.REST_CIRCLES_ROTATE, circles + Constants.REST_CIRCLES_FETCH, circle + "/trustees",
                Constants.REST_TRUSTEES_BASE + Constants.REST_TRUSTEES_ADD, Constants.REST_TRUSTEES_BASE + Constants.REST_TRUSTEES_ALTER,
                Constants.REST_TRUSTEES_BASE + Constants.REST_TRUSTEES_REMOVE, Constants.REST_TRUSTEES_BASE + Constants.REST_TRUSTEES_FETCH,
                Constants.REST_DATATYPES_BASE + Constants.REST_DATATYPES_PROCESS, Constants.REST_DATATYPES_BASE + Constants.REST_DATATYPES_DELETE,
                Constants.REST_DATATYPES_BASE + Constants.REST_DATATYPES_FETCH,
                data + Constants.REST_DATA_COPY, data + Constants.REST_DATA_MOVE, data + Constants.REST_DATA_DELETE, data + Constants.REST_DATA_FETCH,
                data + "/{dataId}/token", data + "/{dataId}/copy", data + "/{dataId}/move");
        add(routes, BodyClass.JSON, HttpMethod.PUT, members + "/{memberId}", circle, circle + "/rotation", circle + "/trustees/{memberId}",
                Constants.REST_DATATYPES_BASE + "/{typeName}", circle + Constants.REST_FEATURES_BASE + "/{feature}",
                Constants.REST_FEATURES_BASE + "/{feature}", entry + "/{entryId}/closed");
        return List.copyOf(routes);
    }

    private static void add(final List<Route> routes, final BodyClass bodyClass, final HttpMethod method, final String... templates) {
        for (final String template : templates) {
            routes.add(new Route(method, templatePattern(API + template), bodyClass));
        }
    }

    /**
     * The pattern of a path of a resource, as the tests read it: a parameter {@code {x}} is one segment, and a
     * trailing slash is the same path.
     *
     * @param template The path, with its parameters
     * @return The pattern
     */
    static Pattern templatePattern(final String template) {
        final StringBuilder regex = new StringBuilder();
        int from = 0;
        for (int open = template.indexOf('{'); open >= 0; open = template.indexOf('{', from)) {
            regex.append(Pattern.quote(template.substring(from, open))).append(ONE_SEGMENT);
            from = template.indexOf('}', open) + 1;
        }
        regex.append(Pattern.quote(template.substring(from))).append("/?");
        return Pattern.compile(regex.toString());
    }

    void check(final RoutingContext context) {
        final HttpServerRequest request = context.request();
        if (isUpload(request.method(), context.normalizedPath())) {
            context.next();
            return;
        }

        final String length = request.getHeader(HttpHeaders.CONTENT_LENGTH);
        if (length == null) {
            // In HTTP/2 a body needs no length, and a request without a body
            // has none either (the generated Java client sends POST and PUT
            // so); the headers can't tell the two apart, so HTTP/2 passes,
            // and its body is counted while it arrives (BodyReceiver).
            if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
                refuse(context, 411, ReturnCode.VERIFICATION_WARNING, LENGTH_REQUIRED);
            } else {
                context.next();
            }
            return;
        }

        final BodyClass bodyClass = classOf(request.method(), context.normalizedPath());
        final long limit = bodyClass.limit(settings);
        if (tooLarge(length, limit)) {
            refuse(context, ReturnCode.CONTENT_TOO_LARGE.getHttpCode(), ReturnCode.CONTENT_TOO_LARGE, tooLargeMessage(bodyClass, limit));
        } else {
            context.next();
        }
    }

    static boolean isUpload(final HttpMethod method, final String path) {
        return (method == HttpMethod.PUT) && (path != null) && UPLOAD.matcher(path).matches();
    }

    /**
     * True if the length is over the limit, or isn't a length at all; the
     * latter the HTTP layer refuses anyway.
     */
    static boolean tooLarge(final String length, final long limit) {
        final String digits = length.trim();
        return !LENGTH.matcher(digits).matches() || (Long.parseLong(digits) > limit);
    }

    /**
     * What the answer says of a body over the limit of its class: only the large class has content to be
     * uploaded with {@code PUT .../content} instead.
     *
     * @param bodyClass The class of the body
     * @param limit     Its limit
     * @return The message
     */
    static String tooLargeMessage(final BodyClass bodyClass, final long limit) {
        return switch (bodyClass) {
            case LARGE -> "The request body is larger than the " + limit + " bytes allowed; content is uploaded with PUT "
                    + Constants.REST_DATA_BASE + Constants.REST_DATA_CONTENT + '.';
            case THUMBNAIL -> "The thumbnail is larger than the " + limit + " bytes allowed.";
            case PRE_AUTH, JSON -> "The request body is larger than the " + limit + " bytes allowed for this request.";
        };
    }

    /**
     * Gives an answer written before the JAX-RS pipeline the CORS headers which {@link OriginFilter} gives the others,
     * so the page of an allowed origin can read it.
     */
    private static void addCors(final String origin, final HttpServerResponse response) {
        for (final Map.Entry<String, String> header : new OriginFilter().headers(origin).entrySet()) {
            response.putHeader(header.getKey(), header.getValue());
        }
    }

    static void refuse(final RoutingContext context, final int status, final ReturnCode returnCode, final String message) {
        // The body is never read. In HTTP/1.1 the connection can't be used
        // again, so it is closed once the answer is out, also while the
        // client still sends; in HTTP/2 only the stream is ended, as the
        // connection carries other requests too.
        final boolean http2 = context.request().version() == HttpVersion.HTTP_2;
        final HttpServerResponse response = context.response()
                .setStatusCode(status)
                .putHeader(HttpHeaders.CONTENT_TYPE, "application/json");
        if (!http2) {
            response.putHeader(HttpHeaders.CONNECTION, "close");
        }
        addCors(context.request().getHeader(ORIGIN), response);
        response.end("{\"returnCode\":" + returnCode.getCode() + ",\"returnMessage\":\"" + message + "\"}")
                .onComplete(_ -> {
                    if (http2) {
                        response.reset(CANCEL);
                    } else {
                        context.request().connection().close();
                    }
                });
    }
}
