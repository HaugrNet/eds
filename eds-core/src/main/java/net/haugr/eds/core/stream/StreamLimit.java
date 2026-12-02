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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>How many downloads and uploads are streamed at once. A download holds a
 * thread and, as its snapshot of the content needs a transaction for as long
 * as it is written, a connection of the database; an upload holds both while
 * its body arrives. A client which doesn't read, or sends slowly, holds both,
 * so a Member who opens enough of them would leave nothing for the logins and
 * requests of everybody else. The stone allows only so many of them at once,
 * together, and a Member only some of them
 * ({@code eds.stream.max.downloads} and {@code eds.stream.max.downloads.per.member}),
 * both kept below the pool of connections, and answers the next as busy
 * ({@link ReturnCode#SERVICE_BUSY}, 503) before it starts: the rest of the
 * pool is for the requests which aren't downloads.</p>
 *
 * <p>A place is taken as the download is prepared and given back when it
 * ends, however it ends. A place which wasn't given back, because the response
 * was never written, ends by itself after the longest time a download can take
 * (its transaction timeout), so a lost place can't stay.</p>
 *
 * <p>The busy answers aren't logged one by one, as the sender decides how
 * many there are: the first is logged as WARN, and then at most one WARN a
 * minute, with how many were refused since the one before.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class StreamLimit {

    private static final Logger LOGGER = LoggerFactory.getLogger(StreamLimit.class);
    static final String STONE_BUSY = "The stone is streaming as many downloads and uploads as it allows, try again shortly.";
    static final String MEMBER_BUSY = "You have as many downloads and uploads as are allowed at once, try again shortly.";
    static final long SUMMARY_MILLIS = 60_000;

    /** The limit of the stone, which every download takes a place of. */
    public static final StreamLimit SHARED = new StreamLimit();

    /**
     * A place of a download; releasing it gives it back, once. It is not a
     * resource to close where it is taken: the download which holds it releases
     * it when it ends, in another place of the code.
     */
    public final class Place {

        private final long memberId;
        private final long expires;

        private Place(final long memberId, final long expires) {
            this.memberId = memberId;
            this.expires = expires;
        }

        /**
         * Gives the place back; a place which is already given back, or has expired, stays so.
         */
        public void release() {
            synchronized (lock) {
                places.remove(this);
            }
        }
    }

    private final Object lock = new Object();
    private final List<Place> places = new ArrayList<>();
    private long refused = 0;
    private long lastSummary = 0;

    StreamLimit() {
        // The stone has one (SHARED); the tests make their own.
    }

    /**
     * Takes a place for a download.
     *
     * @param memberId         The Member who downloads
     * @param perStone         Downloads at once in the stone, 0 for any number
     * @param perMember        Downloads at once of one Member, 0 for any number
     * @param lifetimeSeconds  The longest time a download can take, after which a place which is still taken is given back
     * @return The place, to release when the download ends
     * @throws EDSException with SERVICE_BUSY, if the Member or the stone has as many as allowed
     */
    public Place take(final long memberId, final int perStone, final int perMember, final long lifetimeSeconds) {
        synchronized (lock) {
            final long now = System.nanoTime();
            places.removeIf(place -> (now - place.expires) >= 0);

            if ((perMember > 0) && reached(memberId, perMember)) {
                throw busy(MEMBER_BUSY, perStone, perMember);
            }
            if ((perStone > 0) && (places.size() >= perStone)) {
                throw busy(STONE_BUSY, perStone, perMember);
            }

            final Place place = new Place(memberId, now + TimeUnit.SECONDS.toNanos(lifetimeSeconds));
            places.add(place);
            return place;
        }
    }

    /**
     * How many downloads hold a place now.
     *
     * @return Places taken
     */
    public int running() {
        synchronized (lock) {
            return places.size();
        }
    }

    // Whether the Member holds as many places as allowed.
    private boolean reached(final long memberId, final int perMember) {
        int held = 0;
        for (final Place place : places) {
            if ((place.memberId == memberId) && (++held >= perMember)) {
                return true;
            }
        }
        return false;
    }

    // Called with the lock held.
    private EDSException busy(final String message, final int perStone, final int perMember) {
        refused++;
        final long now = System.currentTimeMillis();
        if ((now - lastSummary) >= SUMMARY_MILLIS) {
            LOGGER.warn("{} download(s) were answered as busy since the last such message; the stone streams {} at once and a Member {} "
                    + "(eds.stream.max.downloads, eds.stream.max.downloads.per.member).", refused, perStone, perMember);
            refused = 0;
            lastSummary = now;
        }

        return new EDSException(ReturnCode.SERVICE_BUSY, message);
    }
}
