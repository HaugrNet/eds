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

/**
 * <p>One of the three parts of the memory which the bodies of the requests
 * may hold at once ({@link BodyGate}): a body takes its bytes from the part of
 * its class only ({@link BodyClass}), so a flood of one kind of body can't use
 * up what another kind needs. Each has the longest time a body of it may take
 * in all, whatever its pace: the pace of {@code eds.stream.min.bytes.per.second}
 * is an average, which a body which sent nearly everything at once may
 * spend as silence at its end, up to the length of the body over the pace.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
enum BodyPool {

    /** The bodies of the requests which are answered before anybody is authenticated: 10 seconds. */
    PRE_AUTH(BodyReceiver.PRE_AUTH_SECONDS),
    /** The bodies of the other JSON requests, and the thumbnails: 60 seconds. */
    JSON(BodyReceiver.JSON_SECONDS),
    /** The bodies which can carry inline content, secrets or the content of an entry: 130 seconds. */
    LARGE(BodyReceiver.LARGE_SECONDS);

    private final long capSeconds;

    BodyPool(final long capSeconds) {
        this.capSeconds = capSeconds;
    }

    /** The longest time a body of the pool takes, in seconds. */
    long capSeconds() {
        return capSeconds;
    }
}
