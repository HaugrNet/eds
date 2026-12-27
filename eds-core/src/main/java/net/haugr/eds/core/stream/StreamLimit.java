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

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.source.RequestSource;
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
 * <p><b>Fair shares.</b> The places of the stone are shared out by source
 * (the address a request comes from, {@link RequestSource}), and within a
 * source by Member. When every place is taken, a request whose source holds
 * two or more fewer than the source which holds most takes a place of that
 * source: of its Member who holds most there, one whose request has ended
 * already, else the place which moved the fewest bytes a second so far. If
 * no other source holds so many more, the same holds between the Members of
 * the request's own source. The place taken is revoked
 * ({@link Place#revoked()}): the download or upload which holds it fails at
 * its next write or read, or at once if it waits in one.
 * So a few accounts which keep every place with downloads they never read,
 * renewed whenever one ends, can't keep anybody else out: whoever asks gets
 * places until the shares are even. A request is answered busy only when its
 * own Member holds its {@code eds.stream.max.downloads.per.member}, or when
 * the shares are even already.</p>
 *
 * <p>A place is taken as the download is prepared and given back when it
 * ends, however it ends. A download whose request ends while it is written,
 * as its client has left, is ended, and its place is counted until it is over
 * ({@link Place#requestEnded()}): it holds its thread and its connection until
 * then. Not so a place which went to another request or whose time is over: it
 * is not counted from then on, while its stream runs on to its next write or
 * read. A place which wasn't given back, because the response
 * was never written, ends by itself after the longest time a download can take
 * (its transaction timeout), so a lost place can't stay. It is not counted
 * from then on, so a stream which still holds it is ended as one whose place
 * was revoked, but told that it took too long.</p>
 *
 * <p>The busy answers and the places which went to another request aren't
 * logged one by one, as the senders decide how many there are: the first is
 * logged as WARN, and then at most one WARN a minute, with how many there
 * were since the one before.</p>
 *
 * <p><b>Large answers.</b> The class has two more instances, for the JSON answers which are not streamed and whose client may not
 * read them: {@link #ANSWERS} for the workers which wait in one, {@link #CONTENT} for the memory which stored content takes.
 * Nothing is told of the bytes they moved, so the oldest place of the Member who holds most goes to somebody else. The holder of
 * such a place does not ask whether it must end, as a worker which waits for its client can't: the place has an action, which ends
 * the answer from outside. A place of {@code CONTENT} is taken before the content is loaded, and never goes to somebody else
 * before that is over ({@link Place#loaded(long, Runnable)}), as nobody could give the memory back from outside. And there, whoever
 * holds none takes the oldest place which has been written for longer than {@value #SECONDS_TO_READ} seconds and one more for each
 * {@value #BYTES_A_SECOND} bytes: else as many accounts as there are places keep them all, with one answer each.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class StreamLimit {

    private static final Logger LOGGER = LoggerFactory.getLogger(StreamLimit.class);
    static final String STONE_BUSY = "The stone is streaming as many downloads and uploads as it allows, try again shortly.";
    static final String MEMBER_BUSY = "You have as many downloads and uploads as are allowed at once, try again shortly.";
    public static final String REVOKED = "The stream was ended: the stone streamed all it allows, and its place went to somebody who held fewer.";
    static final String EXPIRED = "The stream was ended: it took longer than a stream may.";
    static final String REQUEST_ENDED = "The stream was ended: its request had ended.";
    static final long SUMMARY_MILLIS = 60_000;
    // The source of a request which has none (the stone's own work, the tests).
    private static final String NO_SOURCE = "";
    // A request takes a place of another only if that one holds this many more.
    private static final int UNEVEN = 2;

    /** How long an answer of {@link #CONTENT} may be read at least, whoever asks. */
    static final long SECONDS_TO_READ = 60;
    /** The pace at which whoever reads such an answer always comes to its end, in stored bytes. */
    static final long BYTES_A_SECOND = 64L * 1024;

    /** The limit of the stone, which every download takes a place of. */
    public static final StreamLimit SHARED = new StreamLimit();

    /** The limit of the answers which make a worker wait while their client does not read, and which hold little memory. */
    public static final StreamLimit ANSWERS = new StreamLimit(new Texts(
            "The stone has as many large answers under way as it allows, try again shortly.",
            "You have as many large answers under way as are allowed at once, try again shortly.",
            "{} large answer(s) were refused as busy, and the place of {} went to somebody who held fewer, since the last such message; "
                    + "the stone gives {} at once and a Member {}."), false, System::nanoTime);

    /** The limit of the answers with stored content, which hold several times its bytes in memory. */
    public static final StreamLimit CONTENT = new StreamLimit(new Texts(
            "The stone is answering as many large requests as it can, try again shortly.",
            "You have as many answers with large content under way as are allowed at once, try again shortly.",
            "{} request(s) for large content were refused as busy, and the place of {} went to somebody else, since the last such message; "
                    + "the stone answers {} at once and a Member {}."), true, System::nanoTime);

    /** What a limit tells: the stone is busy, the Member is, and the line of the log with the numbers. */
    record Texts(String stoneBusy, String memberBusy, String summary) {
    }

    /** Why the stream of a place must end: its place went to another request, its time is over, or its request has ended. */
    private enum End { GIVEN, LATE, REQUEST_ENDED }

    /**
     * <p>A place of a download or an upload; releasing it gives it back, once.
     * It is not a resource to close where it is taken: the download which
     * holds it releases it when it ends, in another place of the code.</p>
     *
     * <p>A place which went to another request, or whose time is over, is
     * revoked. The stream which holds it brackets every write to the client,
     * or read of the body, with {@link #enter()} and {@link #leave()}, so a
     * revocation interrupts it while it waits in one, and only then. The end
     * of its request does the same to a download. The first reason stays.</p>
     */
    public final class Place {

        private final long memberId;
        private final String source;
        private final long started;
        private final long expires;
        private final AtomicLong moved = new AtomicLong();
        private final Object guard = new Object();
        private Thread inside = null;
        private boolean interrupted = false;
        private boolean begun = false;
        // Why the stream must end, null as long as it may go on.
        private End end = null;
        // Ends an answer whose place is taken away; null for a stream, which sees it itself, and while content is loaded.
        private Runnable ending;
        // With the lock held: from when on whoever holds none may take the place, null while the content is loaded.
        private Long free;

        private Place(final long memberId, final String source, final long started, final long expires, final Runnable ending, final Long free) {
            this.memberId = memberId;
            this.source = source;
            this.started = started;
            this.expires = expires;
            this.ending = ending;
            this.free = free;
        }

        /**
         * The content for which the place was taken is loaded and its answer is about to be written: from now on the place can go to
         * somebody else.
         *
         * @param storedBytes The bytes which are stored of the content
         * @param action      Ends the answer; it runs once, with the lock of the limit held, so it must be short, take no lock and throw nothing
         */
        public void loaded(final long storedBytes, final Runnable action) {
            synchronized (lock) {
                free = clock.getAsLong() + TimeUnit.SECONDS.toNanos(SECONDS_TO_READ + (storedBytes / BYTES_A_SECOND));
                final boolean over;
                synchronized (guard) {
                    ending = action;
                    over = end == End.LATE;
                }
                if (over) {
                    action.run();
                }
            }
        }

        /**
         * Gives the place back; a place which is already given back, or has expired, stays so.
         */
        public void release() {
            synchronized (lock) {
                places.remove(this);
            }
        }

        /**
         * Before a download is written: from now on its writer gives the place back, also when the request ends.
         *
         * @throws ContentStreamer.ClientAbortException if the stream must not begin, as its request has ended or its place is revoked
         */
        public void begin() throws ContentStreamer.ClientAbortException {
            synchronized (guard) {
                if (end != null) {
                    throw new ContentStreamer.ClientAbortException(ended(null));
                }
                begun = true;
            }
        }

        /**
         * The request of the download has ended, answered or not. A stream
         * which has begun is ended, at once if it waits in a write, and gives
         * the place back itself when it is over; if none has begun, the place
         * is given back here, and none begins any more. After a download
         * which was written to its end it changes nothing.
         */
        public void requestEnded() {
            final boolean streaming;
            synchronized (guard) {
                stop(End.REQUEST_ENDED);
                streaming = begun;
            }
            if (!streaming) {
                release();
            }
        }

        /**
         * Counts the bytes the stream moved, which tells which place moves
         * least, when one must go to another request.
         *
         * @param bytes Bytes written to the client, or read of the body
         */
        public void moved(final long bytes) {
            moved.addAndGet(bytes);
        }

        /**
         * Whether the place went to another request, its time is over or its request has ended: its stream must end.
         *
         * @return True if the stream must end
         */
        public boolean revoked() {
            synchronized (guard) {
                return end != null;
            }
        }

        /**
         * Before a write to the client or a read of the body, which may wait:
         * a revocation or the end of the request interrupts it until {@link #leave()}.
         *
         * @throws IOException if the stream must end already
         */
        public void enter() throws IOException {
            synchronized (guard) {
                if (end != null) {
                    throw ended(null);
                }
                inside = Thread.currentThread();
            }
        }

        /**
         * After the write or read, however it ended. The interrupt which
         * ended it is cleared, so it doesn't reach what follows.
         *
         * @return Whether the stream must end
         */
        public boolean leave() {
            synchronized (guard) {
                inside = null;
                if (interrupted) {
                    interrupted = false;
                    // Ours, and not for the database which follows.
                    Thread.interrupted();
                }
                return end != null;
            }
        }

        /**
         * What the write or read of a stream which must end fails with.
         *
         * @param cause What it failed with, null if it did not
         * @return A {@link Revoked}, or for a place whose time is over a failure as of any stream which is too slow, or that the request had ended
         */
        IOException ended(final IOException cause) {
            final End reason;
            synchronized (guard) {
                reason = end;
            }
            return switch (reason) {
                case LATE -> new IOException(EXPIRED, cause);
                case REQUEST_ENDED -> new IOException(REQUEST_ENDED, cause);
                case GIVEN -> new Revoked(cause);
            };
        }

        // The stream must end; the first reason stays, as it is the one which ended it.
        private void stop(final End reason) {
            synchronized (guard) {
                if ((end == null) && (reason != End.REQUEST_ENDED) && (ending != null)) {
                    ending.run();
                }
                if (end == null) {
                    end = reason;
                }
                if (inside != null) {
                    interrupted = true;
                    inside.interrupt();
                }
            }
        }

        private boolean requestIsOver() {
            final boolean over;
            synchronized (guard) {
                over = end == End.REQUEST_ENDED;
            }
            return over;
        }

        // Which of two places goes to another request: one whose request is over, as it is about to come free and no live stream is cut for it;
        // else the slower one.
        private boolean goesBefore(final Place other, final long now) {
            final boolean left = requestIsOver();
            return (left == other.requestIsOver()) ? (pace(now) < other.pace(now)) : left;
        }

        // The bytes moved for each second of the place, to compare.
        private long pace(final long now) {
            return (moved.get() * 1000) / Math.max(1, TimeUnit.NANOSECONDS.toMillis(now - started));
        }
    }

    private final Object lock = new Object();
    private final Texts texts;
    // Whether a place goes to whoever holds none when its time to be read is over.
    private final boolean timed;
    private final LongSupplier clock;
    private final List<Place> places = new ArrayList<>();
    private long refused = 0;
    private long given = 0;
    private long lastSummary = 0;

    StreamLimit() {
        // The stone has one (SHARED); the tests make their own.
        this(new Texts(STONE_BUSY, MEMBER_BUSY, "{} download(s) were answered as busy, and {} place(s) went to somebody who held fewer, since the last such message; "
                + "the stone streams {} at once and a Member {} (eds.stream.max.downloads, eds.stream.max.downloads.per.member)."), false, System::nanoTime);
    }

    StreamLimit(final Texts texts, final boolean timed, final LongSupplier clock) {
        this.texts = texts;
        this.timed = timed;
        this.clock = clock;
    }

    /**
     * Takes a place for a download or an upload of the request at hand, of
     * its source ({@link RequestSource#current()}).
     *
     * @param memberId         The Member who downloads
     * @param perStone         Downloads at once in the stone, 0 for any number
     * @param perMember        Downloads at once of one Member, 0 for any number
     * @param lifetimeSeconds  The longest time a download can take, after which a place which is still taken is given back
     * @return The place, to release when the download ends
     * @throws EDSException with SERVICE_BUSY, if the Member has as many as allowed, or the stone has and the shares are even
     */
    public Place take(final long memberId, final int perStone, final int perMember, final long lifetimeSeconds) {
        return take(memberId, RequestSource.current(), perStone, perMember, lifetimeSeconds);
    }

    /**
     * Takes a place for a download or an upload.
     *
     * @param memberId         The Member who downloads
     * @param source           The source of the request, null for none
     * @param perStone         Downloads at once in the stone, 0 for any number
     * @param perMember        Downloads at once of one Member, 0 for any number
     * @param lifetimeSeconds  The longest time a download can take, after which a place which is still taken is given back
     * @return The place, to release when the download ends
     * @throws EDSException with SERVICE_BUSY, if the Member has as many as allowed, or the stone has and the shares are even
     */
    public Place take(final long memberId, final String source, final int perStone, final int perMember, final long lifetimeSeconds) {
        return take(memberId, source, perStone, perMember, lifetimeSeconds, null);
    }

    /**
     * Takes a place for an answer.
     *
     * @param memberId         The Member who asks
     * @param source           The source of the request, null for none
     * @param perStone         Answers at once in the stone, 0 for any number
     * @param perMember        Answers at once of one Member, 0 for any number
     * @param lifetimeSeconds  After this time a place which is still taken is given back
     * @param action           Ends the answer if its place is taken away, see {@link Place#loaded(long, Runnable)}; null if its content is loaded first
     * @return The place, to release when nothing holds the answer any more
     * @throws EDSException with SERVICE_BUSY, if the Member has as many as allowed, or the stone has and no place can be taken away
     */
    public Place take(final long memberId, final String source, final int perStone, final int perMember, final long lifetimeSeconds, final Runnable action) {
        final String from = (source != null) ? source : NO_SOURCE;
        synchronized (lock) {
            final long now = clock.getAsLong();
            sweep(now);

            if ((perMember > 0) && reached(memberId, perMember)) {
                throw busy(texts.memberBusy(), perStone, perMember);
            }
            if ((perStone > 0) && (places.size() >= perStone)) {
                final Place fair = fairShare(memberId, from, now);
                final Place other = (fair != null) ? fair : overtime(memberId, now);
                if (other == null) {
                    throw busy(texts.stoneBusy(), perStone, perMember);
                }
                places.remove(other);
                other.stop(End.GIVEN);
                given++;
                summary(perStone, perMember);
            }

            final Place place = new Place(memberId, from, now, now + TimeUnit.SECONDS.toNanos(lifetimeSeconds), action, waitsForLoading(action) ? null : Long.valueOf(now));
            places.add(place);
            return place;
        }
    }

    /**
     * How many downloads hold a place now; the places which have expired are
     * given back first.
     *
     * @return Places taken
     */
    public int running() {
        synchronized (lock) {
            // A place which expired is not running: a leaked one must not go on costing a write its slot.
            sweep(clock.getAsLong());
            return places.size();
        }
    }

    // Called with the lock held. A place whose time is over is given back, and its stream, which is not counted any more, is ended.
    private void sweep(final long now) {
        final List<Place> over = places.stream().filter(place -> (now - place.expires) >= 0).toList();
        places.removeAll(over);
        over.forEach(place -> place.stop(End.LATE));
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

    /**
     * The place which goes to a request of the Member from the source, when
     * all are taken: of the source which holds most, if that is two or more
     * than the request's source holds; else of the Member who holds most of
     * the request's source, if that is two or more than the requester holds
     * there. Null if the shares are even.
     */
    private Place fairShare(final long memberId, final String source, final long now) {
        final Map<String, Integer> bySource = count(_ -> true, place -> place.source);
        final String most = most(bySource);
        if ((most != null) && !most.equals(source) && (bySource.get(most) >= (bySource.getOrDefault(source, 0) + UNEVEN))) {
            final Long top = most(count(place -> place.source.equals(most), place -> place.memberId));
            return (top != null) ? slowest(most, top, now) : null;
        }

        final Map<Long, Integer> byMember = count(place -> place.source.equals(source), place -> place.memberId);
        final Long member = most(byMember);
        if ((member != null) && (member != memberId) && (byMember.get(member) >= (byMember.getOrDefault(memberId, 0) + UNEVEN))) {
            return slowest(source, member, now);
        }
        return null;
    }

    // For a Member who holds none: the oldest place which has had its time to be read. Null if there is none.
    private Place overtime(final long memberId, final long now) {
        final boolean asks = timed && places.stream().noneMatch(place -> place.memberId == memberId);

        return asks ? places.stream().filter(place -> (place.free != null) && ((now - place.free) >= 0)).findFirst().orElse(null) : null;
    }

    // Only content is loaded behind its place; without an action nobody could end its answer yet.
    private boolean waitsForLoading(final Runnable action) {
        return timed && (action == null);
    }

    private <K> Map<K, Integer> count(final Predicate<Place> which, final Function<Place, K> by) {
        final Map<K, Integer> counts = new HashMap<>();
        for (final Place place : places) {
            if (which.test(place)) {
                counts.merge(by.apply(place), 1, Integer::sum);
            }
        }
        return counts;
    }

    // The key with the highest count, null for none.
    private static <K> K most(final Map<K, Integer> counts) {
        K most = null;
        int highest = 0;
        for (final Map.Entry<K, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > highest) {
                most = entry.getKey();
                highest = entry.getValue();
            }
        }
        return most;
    }

    // Of the Member's places of the source which can go to somebody else, one whose request has ended, else the one which moved the fewest bytes a second.
    private Place slowest(final String source, final long memberId, final long now) {
        Place slowest = null;
        for (final Place place : places) {
            if ((place.free != null) && place.source.equals(source) && (place.memberId == memberId) && ((slowest == null) || place.goesBefore(slowest, now))) {
                slowest = place;
            }
        }
        return slowest;
    }

    // Called with the lock held.
    private EDSException busy(final String message, final int perStone, final int perMember) {
        refused++;
        summary(perStone, perMember);
        return new EDSException(ReturnCode.SERVICE_BUSY, message);
    }

    // Called with the lock held.
    private void summary(final int perStone, final int perMember) {
        final long now = System.currentTimeMillis();
        if ((now - lastSummary) >= SUMMARY_MILLIS) {
            LOGGER.warn(texts.summary(), refused, given, perStone, perMember);
            refused = 0;
            given = 0;
            lastSummary = now;
        }
    }

    /**
     * A body or a write which ended because its place went to another
     * request; an upload tells it from a failure of the client.
     */
    public static final class Revoked extends IOException {

        private static final long serialVersionUID = 1L;

        /** A place which was revoked before the read or write began. */
        public Revoked() {
            super(REVOKED);
        }

        /**
         * A place which was revoked while the read or write waited.
         *
         * @param cause The interruption of the revocation
         */
        public Revoked(final IOException cause) {
            super(REVOKED, cause);
        }
    }
}
