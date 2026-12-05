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

import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.services.BodyCounter;

/**
 * <p>The size class of a request body, which decides its limit and the
 * {@link BodyPool} it takes its bytes from; {@link BodyLimit} tells it by the
 * method and the normalized path of the request, never by the length it
 * announces.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
enum BodyClass {

    /**
     * The operations which are answered before anybody is authenticated (login, logout, authenticated, version,
     * masterKey), and everything which no entry of the table names: 64 KiB.
     */
    PRE_AUTH(BodyPool.PRE_AUTH, 64L * 1024),
    /** Every other JSON request: 1 MiB. */
    JSON(BodyPool.JSON, 1024L * 1024),
    /** A thumbnail: {@link Constants#MAX_THUMBNAIL_SIZE}. */
    THUMBNAIL(BodyPool.JSON, Constants.MAX_THUMBNAIL_SIZE),
    /** What can carry inline content, secrets or the content of an entry: {@link BodyCounter#limit(Settings)}. */
    LARGE(BodyPool.LARGE, 0);

    private final BodyPool pool;
    private final long fixed;

    BodyClass(final BodyPool pool, final long fixed) {
        this.pool = pool;
        this.fixed = fixed;
    }

    BodyPool pool() {
        return pool;
    }

    /**
     * The largest body of the class.
     *
     * @param settings The settings
     * @return Bytes
     */
    long limit(final Settings settings) {
        return (fixed > 0) ? fixed : BodyCounter.limit(settings);
    }
}
