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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.util.Locale;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.UriInfo;
import org.junit.jupiter.api.Test;

/**
 * An id in the address of a request is put in lower case before the request
 * is matched (NEW-2); the ids in bodies are tested with the requests.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class IdCaseFilterTest {

    private static final String ID = "5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a";
    private static final String UPPER = ID.toUpperCase(Locale.ROOT);
    private static final String MIXED = "5D2a0C7e-8C4f-4D7b-9A2e-3F1b6C0d9E8a";

    @Test
    void testIdsOfThePathAndTheQueryAreLowerCased() {
        assertEquals("/data/" + ID + "/content", IdCaseFilter.lower("/data/" + UPPER + "/content"));
        assertEquals("/circles/" + ID + "/trustees/" + ID, IdCaseFilter.lower("/circles/" + UPPER + "/trustees/" + MIXED));
        assertEquals("about=" + ID + "&kind=Note&to=" + ID, IdCaseFilter.lower("about=" + UPPER + "&kind=Note&to=" + MIXED));
        assertEquals("/data/" + ID, IdCaseFilter.lower("/data/" + MIXED));
    }

    @Test
    void testNothingElseIsChanged() {
        assertNull(IdCaseFilter.lower(null));
        assertEquals("", IdCaseFilter.lower(""));
        assertEquals("/Data/Types/ABC", IdCaseFilter.lower("/Data/Types/ABC"));
        // Not a whole id: a longer segment, a part of a word, a wrong shape, and a name.
        final String longer = "/data/" + UPPER + "A";
        assertEquals(longer, IdCaseFilter.lower(longer));
        final String glued = "/data/X" + UPPER;
        assertEquals(glued, IdCaseFilter.lower(glued));
        final String shape = "/data/5D2A0C7E-8C4F-4D7B-9A2E-3F1B6C0D9E8";
        assertEquals(shape, IdCaseFilter.lower(shape));
        final String name = "name=Report-" + UPPER;
        assertEquals(name, IdCaseFilter.lower(name));
        final String encoded = "/data/%35D2A0C7E-8C4F-4D7B-9A2E-3F1B6C0D9E8A";
        assertEquals(encoded, IdCaseFilter.lower(encoded));
    }

    @Test
    void testTheRequestIsRewrittenOnlyWhenAnIdChanges() {
        final URI base = URI.create("https://stone.example.com/");
        final Context changed = new Context(base, URI.create("https://stone.example.com/data/" + UPPER + "?about=" + MIXED + "&limit=5"));
        new IdCaseFilter().filter(changed.proxy());

        assertEquals(URI.create("https://stone.example.com/data/" + ID + "?about=" + ID + "&limit=5"), changed.rewritten);
        assertSame(base, changed.rewrittenBase);

        final Context pathOnly = new Context(base, URI.create("https://stone.example.com/circles/" + UPPER));
        new IdCaseFilter().filter(pathOnly.proxy());
        assertEquals(URI.create("https://stone.example.com/circles/" + ID), pathOnly.rewritten);

        final Context queryOnly = new Context(base, URI.create("https://stone.example.com/circles/" + ID + "/features/chat/entries?about=" + UPPER));
        new IdCaseFilter().filter(queryOnly.proxy());
        assertEquals(URI.create("https://stone.example.com/circles/" + ID + "/features/chat/entries?about=" + ID), queryOnly.rewritten);

        final Context same = new Context(base, URI.create("https://stone.example.com/data/" + ID + "?about=" + ID));
        new IdCaseFilter().filter(same.proxy());
        assertNull(same.rewritten);

        final Context none = new Context(base, URI.create("/status"));
        new IdCaseFilter().filter(none.proxy());
        assertNull(none.rewritten);

        final Context relative = new Context(base, URI.create("/data/" + UPPER));
        new IdCaseFilter().filter(relative.proxy());
        assertEquals(URI.create("/data/" + ID), relative.rewritten);
    }

    /** A request context which remembers what the filter set, and nothing else. */
    private static final class Context {
        private final URI base;
        private final URI request;
        private URI rewritten;
        private URI rewrittenBase;

        private Context(final URI base, final URI request) {
            this.base = base;
            this.request = request;
        }

        private ContainerRequestContext proxy() {
            final UriInfo info = (UriInfo) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { UriInfo.class }, (p, method, args) ->
                    switch (method.getName()) {
                        case "getRequestUri" -> request;
                        case "getBaseUri" -> base;
                        default -> throw new UnsupportedOperationException(method.getName());
                    });

            return (ContainerRequestContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ContainerRequestContext.class }, (p, method, args) -> {
                switch (method.getName()) {
                    case "getUriInfo" -> {
                        return info;
                    }
                    case "setRequestUri" -> {
                        rewrittenBase = (URI) args[0];
                        rewritten = (URI) args[1];
                        return null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
            });
        }
    }
}
