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
package net.haugr.eds.core.stream;

import net.haugr.eds.core.exceptions.EDSException;

/**
 * <p>What a request asks before it loads large content (more than {@link LargeContent#WITHOUT_A_PLACE} stored bytes) into its
 * answer: whoever gives the answer, and knows when nothing holds it any more, takes a place for it ({@link LargeContent#take}), or
 * refuses it. It is asked while the request holds its connection of the database, so it never waits.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@FunctionalInterface
public interface ContentGate {

    /** For who loads the content for the stone itself, or for a test: nothing is counted. */
    ContentGate OPEN = (_, _) -> {
    };

    /**
     * The content is about to be loaded. It may be asked again for the same answer, when the content has grown between two looks
     * at it: the answer keeps the place it has.
     *
     * @param memberId    The Member who asks
     * @param storedBytes The bytes which are stored of the content
     * @throws EDSException with SERVICE_BUSY, if there is no place: nothing of the content is loaded then
     */
    void loading(long memberId, long storedBytes);

    /**
     * The content which was announced is not loaded, as the answer is of something else: the answer gives back the place it has,
     * if any, and asks again if it needs one.
     */
    default void giveBack() {
        // Nothing is kept by a gate which counts nothing.
    }
}
