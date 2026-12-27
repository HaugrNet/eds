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

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import net.haugr.eds.core.exceptions.EDSException;

/**
 * <p>How many answers with large content the stone gives at once ({@link StreamLimit#CONTENT}). Such an answer holds several times
 * the bytes which are stored of it while it is loaded, up to {@value #TENTHS_OF_THE_CONTENT} tenths of them for one entry, or
 * {@value #BYTES_OF_A_PAGE} for a full page of entries. All of them together may take a third of the heap, so the number follows
 * from the heap and from the limit of the content which is given inline.</p>
 *
 * <p>There are always two places, also where the inline limit is so high for the heap that two answers take more than a third.
 * And never more than {@value #MOST}, as each of them can keep a worker waiting for its client.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class LargeContent {

    /** The most stored bytes which are loaded without a place: they cost little, and most entries have less. */
    public static final long WITHOUT_A_PLACE = 256L * 1024;

    static final long BYTES_OF_A_PAGE = 48L * 1024 * 1024;
    static final long TENTHS_OF_THE_CONTENT = 47;
    static final int MOST = 32;
    private static final int LEAST = 2;
    private static final int PART_OF_THE_HEAP = 3;
    // Only for a place which was forgotten; a slow client may read for hours.
    private static final long LIFETIME_SECONDS = TimeUnit.DAYS.toSeconds(1);

    private static final AtomicReference<Supplier<ContentGate>> GATES = new AtomicReference<>();

    private LargeContent() {
        // Utility class, no instances.
    }

    /**
     * Installs who gives the gate of the request at hand, which knows when its answer is over; null removes it.
     *
     * @param gates Gives the gate of the request at hand, or null for none
     */
    public static void install(final Supplier<ContentGate> gates) {
        GATES.set(gates);
    }

    /**
     * The gate of the request at hand.
     *
     * @return The gate, which is open where nobody has installed one
     */
    public static ContentGate gate() {
        final Supplier<ContentGate> gates = GATES.get();
        final ContentGate gate = (gates != null) ? gates.get() : null;

        return (gate != null) ? gate : ContentGate.OPEN;
    }

    /**
     * Takes a place for an answer with large content, before the content is loaded.
     *
     * @param memberId    The Member who asks
     * @param source      The source of the request, null for none
     * @param inlineLimit The most bytes of a content which is given inline now
     * @return The place, to release when nothing holds the content any more
     * @throws EDSException with SERVICE_BUSY, if there is none
     */
    public static StreamLimit.Place take(final long memberId, final String source, final long inlineLimit) {
        final int places = places(Runtime.getRuntime().maxMemory(), inlineLimit);

        return StreamLimit.CONTENT.take(memberId, source, places, placesOfAMember(places), LIFETIME_SECONDS);
    }

    /**
     * The places of the stone.
     *
     * @param heap        The most bytes the heap may have
     * @param inlineLimit The most bytes of a content which is given inline
     * @return Answers at once
     */
    static int places(final long heap, final long inlineLimit) {
        final long cost = Math.max(BYTES_OF_A_PAGE, (inlineLimit * TENTHS_OF_THE_CONTENT) / 10);

        return Math.clamp((heap / PART_OF_THE_HEAP) / cost, LEAST, MOST);
    }

    /**
     * The places of one Member: half of those of the stone.
     *
     * @param places The places of the stone
     * @return Answers at once, at least one
     */
    static int placesOfAMember(final int places) {
        return Math.max(1, places / 2);
    }
}
