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
package net.haugr.eds.core.services;

import java.net.URI;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.ext.Provider;
import net.haugr.eds.api.common.Constants;

/**
 * <p>Ids are lower case everywhere in the stone. A client may send one in
 * upper or mixed case, which the hexadecimal digits of a UUID allow, and the
 * stone accepts it: an id which is part of the address of a request (a path
 * segment, or the value of a query parameter) is put in lower case here,
 * before the request is matched, and an id in the body of a request is put in
 * lower case by the setters of the requests ({@link Constants#lowerId(String)}),
 * so every lookup sees the one spelling.</p>
 *
 * <p>Only a path segment which is a whole id, and a query value which is a
 * whole id, are changed; the rest of the address is left as it was. A name
 * which is spelled exactly like an id (a data type named so, in a path) is
 * therefore read as the id, in lower case: the names are never ids, and the
 * ids are what a client got from the stone, in lower case.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Provider
@PreMatching
public final class IdCaseFilter implements ContainerRequestFilter {

    private static final Pattern TOKEN = Pattern.compile("(?<=^|[/=&])[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?=$|[/&])");

    /**
     * Default Constructor.
     */
    public IdCaseFilter() {
        // Needed by the container.
    }

    @Override
    public void filter(final ContainerRequestContext request) {
        final URI uri = request.getUriInfo().getRequestUri();
        final String path = lower(uri.getRawPath());
        final String query = lower(uri.getRawQuery());
        if (!path.equals(uri.getRawPath()) || !Objects.equals(query, uri.getRawQuery())) {
            request.setRequestUri(request.getUriInfo().getBaseUri(), rebuild(uri, path, query));
        }
    }

    /**
     * Puts every whole id of the text, which is a raw path or a raw query, in
     * lower case. An id is whole if it is bounded by a slash, an equal sign, an
     * ampersand or an end.
     *
     * @param raw The raw (still encoded) path or query, may be null
     * @return The text, with its ids in lower case; null if it was null
     */
    static String lower(final String raw) {
        if ((raw == null) || (raw.length() < 36)) {
            return raw;
        }
        final Matcher matcher = TOKEN.matcher(raw);
        final StringBuilder result = new StringBuilder(raw.length());
        while (matcher.find()) {
            matcher.appendReplacement(result, Constants.lowerId(matcher.group()));
        }
        matcher.appendTail(result);

        return result.toString();
    }

    private static URI rebuild(final URI uri, final String path, final String query) {
        final StringBuilder text = new StringBuilder();
        if (uri.getScheme() != null) {
            text.append(uri.getScheme()).append(':');
        }
        if (uri.getRawAuthority() != null) {
            text.append("//").append(uri.getRawAuthority());
        }
        text.append(path);
        if (query != null) {
            text.append('?').append(query);
        }

        return URI.create(text.toString());
    }
}
