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

import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.source.RequestSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Refuses a request whose path under {@code /api/v1} is not written in its plain form, with 400, before
 * anything of its body is read. A proxy, the router and the size classes of the stone ({@link BodyLimit}) read a
 * path differently when it holds an empty segment, a dot segment, a {@code ;}, a trailing dot, or an escape:
 * {@code PUT /data/<id>%2Fcontent} is no upload to the stone and one to a proxy which decodes it, which then streams
 * the body into pools which are made for small bodies. In the plain form there is one reading, which is all the
 * stone accepts: for every path which passes, what the router makes of it is the path itself.</p>
 *
 * <p>The plain form: the segments, in {@code [A-Za-z0-9_.-]}, none empty (but the last, a trailing slash), none
 * {@code .} or {@code ..}, none ending in a dot, and no escape; but the one segment which is the name of a Data Type
 * ({@code /dataTypes/<name>}) and the one which is the label of a status key ({@code /status/keys/<label>}), which
 * hold what a person wrote, as the clients write it (RFC 3986: the unreserved characters, the sub-delimiters and
 * {@code :@}, raw; every other byte {@code %HH}, in upper case, never an escape of an unreserved character, and
 * no component {@code .} or {@code ..} between escaped slashes, which a proxy would resolve). A name which is
 * {@code .} or {@code ..}, or has such a component, can't be addressed by path: a status key is refused such a label when it is
 * made ({@code StatusManager.pathFlaw}, which a test keeps in step with this rule), a Data Type is withdrawn through the body
 * route. The query is no part of the rule.
 * Only the API is checked. A malformed escape the router can't read is refused on any path: today before this filter
 * is reached, by the router itself with a bare 400 (the header filters of the configuration, {@code quarkus.http.filter.*.matches},
 * match the path); the refusal here is the second line, should they go.</p>
 *
 * <p>It runs before {@link ApiHeaders}, which can't read a malformed escape either, so it sets the headers of
 * the API on its own answer.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class PlainPath {

    /** Why a path is not plain: for the log only, never what the client is told. */
    enum Reason {
        /** The target is not a path ({@code http://host/...}). */
        ORIGIN_FORM,
        /** The router takes it to the API, but it does not start with {@code /api/v1}. */
        NOT_ROOTED,
        /** An empty segment, {@code //}. */
        EMPTY,
        /** A segment {@code .} or {@code ..}, or such a component of a name. */
        DOT,
        /** A character which no segment of the API has. */
        CHARACTER,
        /** An escape which is malformed, in lower case, or of a control. */
        ESCAPE,
        /** An escape of a character which needs none (the router would decode it). */
        UNRESERVED_ESCAPE
    }

    /** Where in the path a segment is: only the segment after the two prefixes is a name. */
    private enum Place { ROOT, STATUS, NAME, DONE }

    private static final Logger LOGGER = LoggerFactory.getLogger(PlainPath.class);
    // After the source and the transport, before ApiHeaders and AssetCache, which can't read a malformed escape.
    private static final int PRIORITY = 1600;
    private static final int BAD_REQUEST = 400;
    private static final String API = Constants.REST_API;
    private static final String TYPES = Constants.REST_DATATYPES_BASE.substring(1);
    private static final String STATUS = Constants.REST_STATUS_BASE.substring(1);
    private static final String KEYS = Constants.REST_STATUS_KEYS.substring(1);
    // Neither quote nor backslash: the text is put in JSON as it is.
    private static final String MESSAGE = "The path of the request is not written in its plain form: no empty, dot or dotdot segment, no escapes but in the "
            + "names of Data Types and status keys, escapes in upper case.";
    private static final String NAME_MARKS = "._~-!$&'()*+,:=@";

    private final AtomicBoolean told = new AtomicBoolean(false);

    /**
     * Puts the filter in front of all routes.
     *
     * @param filters The filters of the HTTP layer
     */
    void register(@Observes final Filters filters) {
        filters.register(this::check, PRIORITY);
    }

    void check(final RoutingContext context) {
        final HttpServerRequest request = context.request();
        final String uri = request.uri();
        final String normalised = normalised(context);
        final Reason reason = refusal(uri, normalised);
        if (reason == null) {
            context.next();
            return;
        }
        if (isApi(uri, normalised)) {
            ApiHeaders.add(context.response().headers());
        }
        if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("A request was refused, its path is not plain ({}): {} from {}.", reason, request.method(), context.<String>get(RequestSource.PARAMETER));
        }
        if (told.compareAndSet(false, true)) {
            LOGGER.info("A request was refused as its path is not written in its plain form (RUNNING.md, Behind a Reverse Proxy): fix the client or "
                    + "the proxy; told once, each refusal and its reason are logged at debug level.");
        }
        BodyLimit.refuse(context, BAD_REQUEST, ReturnCode.VERIFICATION_WARNING, MESSAGE);
    }

    // The path as the router reads it, null where it can't be read.
    private static String normalised(final RoutingContext context) {
        try {
            return context.normalizedPath();
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    /**
     * Why the request is refused.
     *
     * @param uri        The target of the request as it was sent, with its query
     * @param normalised The path as the router reads it, or null if it can't be read (a malformed escape)
     * @return The reason, or null if the request is not refused
     */
    static Reason refusal(final String uri, final String normalised) {
        if (normalised == null) {
            return Reason.ESCAPE;
        }
        if (!isApi(uri, normalised)) {
            return null;
        }
        if (uri.charAt(0) != '/') {
            return Reason.ORIGIN_FORM;
        }
        return isRooted(uri) ? segments(uri, pathEnd(uri)) : Reason.NOT_ROOTED;
    }

    private static int pathEnd(final String uri) {
        final int query = uri.indexOf('?');
        return (query < 0) ? uri.length() : query;
    }

    // Of the API: it starts with /api/v1 as sent, or the router takes it there (which it can't, for an escape it can't read).
    static boolean isApi(final String uri, final String normalised) {
        return isRooted(uri) || ((normalised != null) && (normalised.startsWith(API + '/') || normalised.equals(API)));
    }

    // /api/v1 as sent, followed by the end, a slash or the query.
    private static boolean isRooted(final String uri) {
        if (!uri.startsWith(API)) {
            return false;
        }
        if (uri.length() == API.length()) {
            return true;
        }
        final char following = uri.charAt(API.length());
        return (following == '/') || (following == '?');
    }

    private static Reason segments(final String uri, final int end) {
        Place place = Place.ROOT;
        int from = API.length();
        while (from < end) {
            final int begin = from + 1;
            final int found = uri.indexOf('/', begin);
            final int stop = ((found < 0) || (found > end)) ? end : found;
            final Reason reason = segment(uri, begin, stop, stop == end, place == Place.NAME);
            if (reason != null) {
                return reason;
            }
            place = next(place, uri, begin, stop);
            from = stop;
        }
        return null;
    }

    private static Reason segment(final String uri, final int begin, final int stop, final boolean last, final boolean name) {
        if (begin == stop) {
            // A trailing slash is the same path; any other empty segment is not.
            return last ? null : Reason.EMPTY;
        }
        if (isDots(uri, begin, stop)) {
            return Reason.DOT;
        }
        return name ? nameSegment(uri, begin, stop) : plainSegment(uri, begin, stop);
    }

    private static Place next(final Place place, final String uri, final int begin, final int stop) {
        return switch (place) {
            case ROOT -> afterRoot(uri, begin, stop);
            case STATUS -> is(uri, begin, stop, KEYS) ? Place.NAME : Place.DONE;
            case NAME, DONE -> Place.DONE;
        };
    }

    private static Place afterRoot(final String uri, final int begin, final int stop) {
        if (is(uri, begin, stop, TYPES)) {
            return Place.NAME;
        }
        return is(uri, begin, stop, STATUS) ? Place.STATUS : Place.DONE;
    }

    private static boolean is(final String uri, final int begin, final int stop, final String word) {
        return (stop - begin == word.length()) && uri.startsWith(word, begin);
    }

    private static Reason plainSegment(final String uri, final int begin, final int stop) {
        for (int i = begin; i < stop; i++) {
            final char c = uri.charAt(i);
            if (!isAlphanumeric(c) && (c != '_') && (c != '-') && (c != '.')) {
                return Reason.CHARACTER;
            }
        }
        // A trailing dot is read away by some systems, not by others.
        return (uri.charAt(stop - 1) == '.') ? Reason.CHARACTER : null;
    }

    private static Reason nameSegment(final String uri, final int begin, final int stop) {
        int i = begin;
        while (i < stop) {
            final char c = uri.charAt(i);
            if (c == '%') {
                final Reason reason = escape(uri, i, stop);
                if (reason != null) {
                    return reason;
                }
                i += 3;
            } else if (!isAlphanumeric(c) && (NAME_MARKS.indexOf(c) < 0)) {
                return Reason.CHARACTER;
            } else {
                i++;
            }
        }
        return hasDotComponent(uri, begin, stop) ? Reason.DOT : null;
    }

    // The escape at i (a '%') in a name: two digits, upper case, no escape of what needs none, no control.
    private static Reason escape(final String uri, final int i, final int stop) {
        if (i + 2 >= stop) {
            return Reason.ESCAPE;
        }
        final int high = hex(uri.charAt(i + 1));
        final int low = hex(uri.charAt(i + 2));
        if ((high < 0) || (low < 0)) {
            return Reason.ESCAPE;
        }
        final int value = high * 16 + low;
        if ((value < 0x80) && (isAlphanumeric((char) value) || ("-._~".indexOf(value) >= 0))) {
            return Reason.UNRESERVED_ESCAPE;
        }
        final boolean lower = (uri.charAt(i + 1) >= 'a') || (uri.charAt(i + 2) >= 'a');
        return (lower || (value < 0x20) || (value == 0x7F)) ? Reason.ESCAPE : null;
    }

    // A component of a name between escaped slashes (%2F, %5C) which is . or .., as a proxy which decodes them reads it.
    private static boolean hasDotComponent(final String uri, final int begin, final int stop) {
        int from = begin;
        int i = begin;
        while (i < stop) {
            if (uri.charAt(i) == '%') {
                final boolean separator = uri.startsWith("%2F", i) || uri.startsWith("%5C", i);
                if (separator && isDots(uri, from, i)) {
                    return true;
                }
                from = separator ? (i + 3) : from;
                i += 3;
            } else {
                i++;
            }
        }
        return isDots(uri, from, stop);
    }

    private static boolean isDots(final String uri, final int from, final int to) {
        return switch (to - from) {
            case 1 -> uri.charAt(from) == '.';
            case 2 -> uri.startsWith("..", from);
            default -> false;
        };
    }

    private static int hex(final char c) {
        if ((c >= '0') && (c <= '9')) {
            return c - '0';
        }
        if ((c >= 'A') && (c <= 'F')) {
            return c - 'A' + 10;
        }
        return ((c >= 'a') && (c <= 'f')) ? (c - 'a' + 10) : -1;
    }

    private static boolean isAlphanumeric(final char c) {
        return ((c >= 'a') && (c <= 'z')) || ((c >= 'A') && (c <= 'Z')) || ((c >= '0') && (c <= '9'));
    }
}
