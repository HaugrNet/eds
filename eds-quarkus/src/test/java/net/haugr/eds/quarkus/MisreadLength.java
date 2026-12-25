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
import io.vertx.core.http.HttpHeaders;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * A filter of the test application which makes {@link BodyLimit} see a length of 1 for a request that asks for it with the
 * header {@value #HEADER}, so a test reaches the count of the body behind it. For every other request it does nothing.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class MisreadLength {

    /** The header which asks for it. */
    static final String HEADER = "X-Eds-Test-Misread-Length";

    // After PlainPath and ApiHeaders, before BodyLimit (1000).
    private static final int PRIORITY = 1100;

    void register(@Observes final Filters filters) {
        filters.register(context -> {
            if (context.request().getHeader(HEADER) != null) {
                context.request().headers().set(HttpHeaders.CONTENT_LENGTH, "1");
            }
            context.next();
        }, PRIORITY);
    }
}
