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
package net.haugr.eds.core.socket;

import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.LargeContent;
import net.haugr.eds.core.stream.StreamLimit;

/**
 * <p>The place of one frame which asks for entries, among the answers with large content of the stone ({@link StreamLimit#CONTENT},
 * the same places as over REST). It is taken when it turns out that the content is large, before the content is loaded, and given
 * back when the frame has been handled: then the answer is counted as unsent, or nothing holds it any more. So a client which does
 * not read holds no place.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FramePlace implements ContentGate, AutoCloseable {

    private final String source;
    private final long inlineLimit;
    private StreamLimit.Place place = null;

    /**
     * @param source      The source of the connection, null if it isn't known
     * @param inlineLimit The most bytes of a content which is given inline now
     */
    FramePlace(final String source, final long inlineLimit) {
        this.source = source;
        this.inlineLimit = inlineLimit;
    }

    /** Asked again if the content has grown since: the answer keeps its place. */
    @Override
    public void loading(final long memberId, final long storedBytes) {
        if (place == null) {
            place = LargeContent.take(memberId, source, inlineLimit);
        }
    }

    /** Whether the content is large. */
    boolean isTaken() {
        return place != null;
    }

    @Override
    public void close() {
        if (place != null) {
            place.release();
        }
    }
}
