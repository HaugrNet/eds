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
package net.haugr.eds.core.peers;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.haugr.eds.core.JsonFactories;
import net.haugr.eds.core.jce.MasterKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>What the stones which share a database say to each other (RUNTIME.md, "The
 * channel"): a stone says what changed in its own memory, and the others, which
 * have their own, act on it. This class is the stone's side of it: it makes a
 * message, seals it, cuts it to pieces which a notification of PostgreSQL holds,
 * and gives them to the transport; and it puts together, opens and checks what
 * the transport brings, and hands it to those who listen for its type.</p>
 *
 * <p>Without a transport (a stone on H2, and a unit test which doesn't need
 * one) nothing is sent, and nothing comes: the stone is alone, as it was.</p>
 *
 * <p>What the channel is held to (RUNTIME.md, "The channel"): a message is sealed
 * with a key of the MasterKey, so it is neither readable nor possible to make
 * without it; it holds the sender's stone ID, a number which rises with each
 * message of the sender, and the time, so a message which was said once can't be
 * said again; a message which fails any of it is dropped, and nothing is said of
 * why but in the log at debug level, as anyone with the database may fill the
 * channel.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class Peers {

    /** The most characters of a piece: a notification is shorter than 8,000 bytes, and the piece has its head. */
    public static final int PIECE = 7000;
    /** The type of the message of life. */
    static final String ALIVE = "alive";
    /** The type of the message of a stone which has come, or is back: the others tell it what it must know. */
    public static final String HELLO = "hello";

    private static final Logger LOGGER = LoggerFactory.getLogger(Peers.class);
    // 2: the pieces of a message of several pieces are each sealed.
    private static final String VERSION = "2";
    // The parts of a piece: the version, the sender, the number, the count, the index, the seal of the piece, and what it holds.
    private static final int PARTS = 7;
    private static final String AAD = "eds/peers/v" + VERSION + "/";
    private static final long ALIVE_MILLIS = 5_000;
    private static final long GONE_MILLIS = 15_000;
    private static final long MAX_AGE_MILLIS = 120_000;
    /** The least time between two lines in the log which tell that a message is dropped for its time: a stone whose clock differs says it with every message. */
    private static final long CLOCK_WARNING_MILLIS = 60_000;
    private static final long INCOMPLETE_MILLIS = 30_000;
    /** The bounds of what is kept of messages which are not complete: anybody who can write to the database can send pieces. */
    static final PartialStore.Limits INCOMPLETE = new PartialStore.Limits(512, 64, 32L * 1024 * 1024, 8L * 1024 * 1024, INCOMPLETE_MILLIS);
    /** The least time between two gaps which a hole in the numbers of a sender tells: a sender which loses many doesn't make a storm. */
    private static final long GAP_MIN_MILLIS = 5_000;
    /** The least time between two hellos which a stone met (first, or back after it was forgotten) makes: a stone which flaps doesn't make a storm. */
    private static final long HELLO_MIN_MILLIS = GAP_MIN_MILLIS;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final String FIELD_SEQUENCE = "s";
    private static final String FIELD_TIME = "t";
    private static final String FIELD_TYPE = "y";
    private static final String FIELD_BODY = "b";

    /**
     * A message of another stone.
     *
     * @param stone The sender's stone ID
     * @param type  What it is about
     * @param body  What it says
     */
    public record Message(String stone, String type, String body) {
    }

    /** Seals and opens, with the MasterKey. */
    interface Sealer {
        byte[] seal(byte[] aad, byte[] plain);

        byte[] open(byte[] aad, byte[] sealed);
    }

    /**
     * The last number heard from a stone, kept until no message which was
     * heard can pass the check of the age again, also after the stone was
     * forgotten.
     *
     * @param number     The last number
     * @param until      When it is of no use: the later of the time it was heard and the time it names, plus the greatest age
     * @param contiguous Whether the next number is to follow it, or any higher number is fine (the stone was forgotten, or this stone has had a gap)
     */
    private record Seen(long number, long until, boolean contiguous) {
    }

    /** What the check of a number says: it was heard, it is next or the first, or it leaves a hole. */
    private enum Verdict { HEARD, FRESH, LOST }

    private final String stone;
    private final Clock clock;
    private final Sealer sealer;
    private final long aliveMillis;
    private final long goneMillis;
    private final AtomicLong sequence = new AtomicLong(0);
    private final AtomicReference<Consumer<List<String>>> transport = new AtomicReference<>();
    private final Map<String, List<Consumer<Message>>> handlers = new ConcurrentHashMap<>();
    private final List<Runnable> gaps = new CopyOnWriteArrayList<>();
    private final List<Consumer<String>> gones = new CopyOnWriteArrayList<>();
    /** The last number seen from each stone, kept for the greatest age of a message, and when the stone was last heard. */
    private final Map<String, Seen> lastSequence = new ConcurrentHashMap<>();
    private final Map<String, Long> lastHeard = new ConcurrentHashMap<>();
    private final PartialStore partials;
    private final Object ordering = new Object();
    /** Whether the hello was said: a locked stone has no key to say it with, and says it when it is unlocked. */
    private final AtomicBoolean greeted = new AtomicBoolean(false);
    private final AtomicLong lastGap = new AtomicLong(0);
    /** When the log last told that a message was dropped for its time; -1 when it never did. */
    private final AtomicLong lastClockWarning = new AtomicLong(-1);
    private final AtomicBoolean gapPending = new AtomicBoolean(false);
    /** When this stone last said hello, and whether a stone was met since which is still to be asked for what it holds. */
    private final AtomicLong lastHello = new AtomicLong(0);
    private final AtomicBoolean helloPending = new AtomicBoolean(false);
    /** When this stone connected: what was sent before it isn't heard, as a stone which has started has no memory of what it heard. */
    private volatile long connectedAt = Long.MIN_VALUE;
    /** Whether no message of another stone was ever opened; written by the thread which listens. */
    private volatile boolean alone = true;
    private final AtomicReference<ExecutorService> delivery = new AtomicReference<>();
    private ScheduledExecutorService timer = null;

    public Peers() {
        this(Clock.systemUTC(), new MasterKeySealer(), ALIVE_MILLIS, GONE_MILLIS);
    }

    /**
     * For the tests of what depends on the others being heard from: how often
     * the stone says it lives, and how long a stone may say nothing.
     *
     * @param aliveMillis How often this stone says that it lives
     * @param goneMillis  How long another stone may say nothing before it is gone
     */
    public Peers(final long aliveMillis, final long goneMillis) {
        this(Clock.systemUTC(), new MasterKeySealer(), aliveMillis, goneMillis);
    }

    Peers(final Clock clock, final Sealer sealer, final long aliveMillis, final long goneMillis) {
        final byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        this.stone = HexFormat.of().formatHex(random);
        this.clock = clock;
        this.partials = new PartialStore(INCOMPLETE, clock::millis);
        this.sealer = sealer;
        this.aliveMillis = aliveMillis;
        this.goneMillis = goneMillis;
    }

    /**
     * The ID of this stone, random for each start.
     *
     * @return The ID
     */
    public String stone() {
        return stone;
    }

    /**
     * Whether there are others to tell: a transport is connected.
     *
     * @return True if the stone shares a database
     */
    public boolean shared() {
        return transport.get() != null;
    }

    /**
     * Whether this stone has never heard another one: true until a message
     * which another stone sealed is opened, also one which is dropped then,
     * for instance for its time, and false from then on. Unlike {@link
     * #stones()} it doesn't forget a stone which was silent for a while, as
     * every stone is during a break.
     *
     * @return True if no other stone was ever heard
     */
    public boolean alone() {
        return alone;
    }

    // =========================================================================
    // Those who listen
    // =========================================================================

    /**
     * Listens for the messages of a type, which come in order, one at a time,
     * on a thread of their own.
     *
     * @param type    What the messages are about
     * @param handler What to do with one
     */
    public void on(final String type, final Consumer<Message> handler) {
        handlers.computeIfAbsent(type, key -> new CopyOnWriteArrayList<>()).add(handler);
    }

    /**
     * Listens for the transport being made good after a break: what was said
     * meanwhile wasn't heard.
     *
     * @param handler What to do
     */
    public void onGap(final Runnable handler) {
        gaps.add(handler);
    }

    /**
     * Listens for a stone which has gone: it said nothing for a while.
     *
     * @param handler Gets the stone's ID
     */
    public void onGone(final Consumer<String> handler) {
        gones.add(handler);
    }

    // =========================================================================
    // Connecting
    // =========================================================================

    /**
     * Connects the stone to the others, and says hello.
     *
     * <p>The transport carries the texts to the other stones of the database:
     * a channel of PostgreSQL ({@link PostgresPeers}), or, in the tests, a
     * loopback. It sends the texts, in order, to every stone which listens,
     * also to the sender, which drops what it sent itself. It doesn't wait for
     * the sending and doesn't fail: what can't be sent is lost, as the channel
     * is for telling, not for keeping. The transport hands what it receives to
     * {@link #received}, and tells {@link #gap()} when it was cut off and made
     * good again.</p>
     *
     * @param newTransport What carries the texts, each at most {@value #PIECE} characters
     */
    // disconnect() shuts the executor of an earlier connection down first, and sets the field to null.
    public synchronized void connect(final Consumer<List<String>> newTransport) {
        disconnect();
        connectedAt = clock.millis();
        lastGap.set(0);
        gapPending.set(false);
        helloPending.set(false);
        delivery.set(Executors.newSingleThreadExecutor(Thread.ofPlatform().name("eds-peers-delivery").daemon().factory()));
        timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("eds-peers-timer").daemon().factory());
        transport.set(newTransport);
        timer.scheduleAtFixedRate(this::tick, aliveMillis, aliveMillis, TimeUnit.MILLISECONDS);
        greet();
    }

    /** Disconnects the stone: it is alone again. */
    public synchronized void disconnect() {
        transport.set(null);
        greeted.set(false);
        if (timer != null) {
            timer.shutdownNow();
            timer = null;
        }
        // The field is read by deliver() without the lock, so it is an AtomicReference.
        stop(delivery.getAndSet(null));
        lastSequence.clear();
        lastHeard.clear();
        partials.clear();
    }

    private static void stop(final ExecutorService executor) {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    /**
     * The transport was cut off, and is made good again: the handlers of the
     * gap are told, and the stone says hello again, so the others tell it
     * what it must know.
     */
    public void gap() {
        // What was said meanwhile makes a hole in the numbers of every stone: the next number of each isn't a hole again.
        rebase();
        resync();
    }

    private void resync() {
        if (!shared()) {
            return;
        }
        partials.clear();
        lastGap.set(clock.millis());
        gapPending.set(false);
        runGaps();
        greet();
    }

    /** Says hello to all: each of the others answers with what it holds. */
    private void greet() {
        lastHello.set(clock.millis());
        helloPending.set(false);
        greeted.set(publish(HELLO, ""));
    }

    /**
     * A message came from a stone which wasn't known: it is new, or it is back after it was forgotten, and what it
     * holds was dropped with it (the others tell what they hold when they hear its messages; it tells what it holds
     * only when it hears a hello). So this stone says hello, but not sooner than {@value #HELLO_MIN_MILLIS} ms after
     * its last, then at the next tick. The answer to a hello is not a hello, so it doesn't go round.
     */
    private void met(final long now) {
        if (now - lastHello.get() >= HELLO_MIN_MILLIS) {
            helloLater();
        } else {
            helloPending.set(true);
        }
    }

    /** Says the hello on the thread of the delivery, as the transport is the one which hears. */
    private void helloLater() {
        lastHello.set(clock.millis());
        helloPending.set(false);
        submit(() -> publish(HELLO, ""), "the hello to a stone which was met");
    }

    private void rebase() {
        lastSequence.replaceAll((_, seen) -> new Seen(seen.number(), seen.until(), false));
    }

    /** A hole in the numbers of a sender: a gap, but not sooner than {@value #GAP_MIN_MILLIS} ms after the last, then at the next tick. */
    private void lose(final long now) {
        if (now - lastGap.get() >= GAP_MIN_MILLIS) {
            gapLater();
        } else {
            gapPending.set(true);
        }
    }

    /** Tells the gap on the thread of the delivery, as the handlers of a gap read the database and the transport is the one which hears. */
    private void gapLater() {
        lastGap.set(clock.millis());
        gapPending.set(false);
        submit(this::resync, "the gap in the numbers of a stone");
    }

    private void runGaps() {
        for (final Runnable handler : gaps) {
            try {
                handler.run();
            } catch (RuntimeException e) {
                LOGGER.warn("A handler of a gap in the channel of the stones failed: {}", e.getMessage(), e);
            }
        }
    }

    // =========================================================================
    // Saying
    // =========================================================================

    /**
     * Says something to the other stones. Nothing happens without a transport,
     * and with a locked stone (it has no key to seal with).
     *
     * @param type What it is about
     * @param body What it says
     * @return True if it was given to the transport
     */
    public boolean publish(final String type, final String body) {
        final Consumer<List<String>> carrier = transport.get();
        if (carrier == null) {
            return false;
        }
        // Numbered and given to the transport under one lock, so the numbers leave in order.
        synchronized (ordering) {
            final List<String> pieces;
            try {
                pieces = pieces(type, body);
            } catch (RuntimeException e) {
                LOGGER.debug("The message of the type {} to the other stones isn't sent: {}", type, e.getMessage());
                return false;
            }
            carrier.accept(pieces);
        }

        return true;
    }

    private List<String> pieces(final String type, final String body) {
        final long number = sequence.get() + 1;
        final String plain = JsonFactories.BUILDERS.createObjectBuilder()
                .add(FIELD_SEQUENCE, number)
                .add(FIELD_TIME, clock.millis())
                .add(FIELD_TYPE, type)
                .add(FIELD_BODY, body)
                .build().toString();
        final byte[] sealed = sealer.seal(aad(stone), plain.getBytes(StandardCharsets.UTF_8));
        // The number is used once the message is sealed: a locked stone, which can't seal, leaves no hole for the others to find.
        sequence.set(number);
        final String text = Base64.getUrlEncoder().withoutPadding().encodeToString(sealed);
        final int count = Math.max(1, (text.length() + PIECE - 1) / PIECE);
        final List<String> pieces = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            final String part = text.substring(index * PIECE, Math.min(text.length(), (index + 1) * PIECE));
            // A message of one piece is checked as a whole when it comes; the pieces of a longer one are kept until it is complete, so each has a seal of its own.
            final String tag = (count == 1) ? "" : Base64.getUrlEncoder().withoutPadding().encodeToString(sealer.seal(pieceAad(stone, number, count, index, part), new byte[0]));
            pieces.add(VERSION + '.' + stone + '.' + number + '.' + count + '.' + index + '.' + tag + '.' + part);
        }

        return pieces;
    }

    /**
     * What the seal of a piece of a message of several pieces holds to: the sender, the number of the message, how many
     * pieces it has, which this is, and what it holds. Only a stone which has the MasterKey can make it, so the pieces of
     * a message are checked before they are kept.
     *
     * @param sender The sender's stone ID
     * @param number The number of the message
     * @param count  How many pieces it has
     * @param index  Which piece this is
     * @param data   What the piece holds
     * @return The associated data of the seal of the piece
     */
    static byte[] pieceAad(final String sender, final long number, final int count, final int index, final String data) {
        return (AAD + "piece/" + sender + '.' + number + '.' + count + '.' + index + '.' + data).getBytes(StandardCharsets.UTF_8);
    }

    // =========================================================================
    // Hearing
    // =========================================================================

    /**
     * What the transport brings: one piece. A message which is complete, was
     * sealed with this MasterKey, is not our own, is not old and has not been
     * heard before, is handed to those who listen for its type. Anything else
     * is dropped.
     *
     * @param piece The text of the notification
     */
    public void received(final String piece) {
        try {
            final String[] parts = (piece != null) ? piece.split("\\.", PARTS) : new String[0];
            if ((parts.length != PARTS) || !VERSION.equals(parts[0]) || parts[1].equals(stone)) {
                return;
            }
            final String sender = parts[1];
            final int count = Integer.parseInt(parts[3]);
            final int index = Integer.parseInt(parts[4]);
            final String data = parts[PARTS - 1];
            if ((sender.length() != 32) || (count < 1) || (index < 0) || (index >= count) || ((long) count * PIECE > MAX_BYTES)
                    || !fits(data, index, count)) {
                return;
            }
            final long number = Long.parseLong(parts[2]);
            final String text = (count == 1) ? data : keep(sender, number, count, index, parts[PARTS - 2], data);
            if (text != null) {
                open(sender, text);
            }
        } catch (RuntimeException e) {
            LOGGER.debug("A message of the stones is dropped: {}", e.getMessage());
        }
    }

    /**
     * Keeps a piece of a message of several pieces, if its seal is the sender's and its message has not been heard: the
     * sender which a piece names is only believed once a stone with the MasterKey sealed it, so nobody can fill the
     * room of a stone which has been heard with pieces in its name, nor replace one of its pieces.
     *
     * @return The message, when this piece completed it
     */
    private String keep(final String sender, final long number, final int count, final int index, final String tag, final String data) {
        final Seen seen = lastSequence.get(sender);
        if ((seen != null) && (number <= seen.number())) {
            return null;
        }
        // The seal of a piece seals nothing: it only holds to the piece. A piece which fails it was not made by a stone of this database.
        sealer.open(pieceAad(sender, number, count, index, data), Base64.getUrlDecoder().decode(tag));

        return partials.add(sender + '.' + number, sender, lastHeard.containsKey(sender), count, index, data);
    }

    /** A piece is as long as a piece of this stone is: all but the last of a message are whole, the last has something. */
    private static boolean fits(final String data, final int index, final int count) {
        return (index < count - 1) ? (data.length() == PIECE) : (!data.isEmpty() && (data.length() <= PIECE));
    }

    /**
     * How many messages are incomplete now, for the tests.
     *
     * @return Messages of which not all pieces are here
     */
    int incompleteMessages() {
        return partials.size();
    }

    /** Tells once a minute, in the log, why messages are dropped for their time: the clocks of the stones of a database differ, or a message is sent again. */
    private void warnAboutTheClock(final String sender, final long ahead, final long now) {
        final long last = lastClockWarning.get();
        if (((last < 0) || (now - last >= CLOCK_WARNING_MILLIS)) && lastClockWarning.compareAndSet(last, now)) {
            LOGGER.warn("A message of the stone {} is dropped: its time is {} s {} this stone's clock, more than {} s. The clocks of the stones of one database must agree (NTP), "
                    + "or the stones do not hear each other; a message which is sent again is dropped the same way.",
                    sender, Math.abs(ahead) / 1000, (ahead > 0) ? "ahead of" : "behind", MAX_AGE_MILLIS / 1000);
        }
    }

    private void open(final String sender, final String text) {
        final JsonObject json;
        try {
            final byte[] plain = sealer.open(aad(sender), Base64.getUrlDecoder().decode(text));
            // Before the time is checked: a stone whose clock is wrong is there as well.
            alone = false;
            json = JsonFactories.readObject(new String(plain, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            // Not sealed with our MasterKey, or locked: nothing more is known, nor said.
            LOGGER.debug("A message which can't be opened is dropped: {}", e.getMessage());
            return;
        }
        final long now = clock.millis();
        final long sent = json.getJsonNumber(FIELD_TIME).longValue();
        final boolean skewed = Math.abs(now - sent) > MAX_AGE_MILLIS;
        if (skewed || (sent < connectedAt)) {
            LOGGER.debug("A message of the stone {} is dropped: it is too old.", sender);
            if (skewed) {
                warnAboutTheClock(sender, sent - now, now);
            }
            return;
        }
        final long number = json.getJsonNumber(FIELD_SEQUENCE).longValue();
        final Verdict checked = check(sender, number, sent, now);
        if (checked == Verdict.HEARD) {
            LOGGER.debug("A message of the stone {} is dropped: its number {} was heard.", sender, number);
            return;
        }
        if (lastHeard.put(sender, now) == null) {
            met(now);
        }
        final String type = json.getString(FIELD_TYPE);
        if (!ALIVE.equals(type)) {
            deliver(new Message(sender, type, json.getString(FIELD_BODY)));
        }
        if (checked == Verdict.LOST) {
            LOGGER.debug("The number {} of the stone {} leaves a hole: messages of it were lost.", number, sender);
            lose(now);
        }
    }

    /** Takes the number as the last of the sender if it is above the last, and says whether it was heard, or leaves a hole. */
    private Verdict check(final String sender, final long number, final long sent, final long now) {
        final Verdict[] checked = new Verdict[1];
        lastSequence.compute(sender, (_, seen) -> {
            if ((seen != null) && (number <= seen.number())) {
                checked[0] = Verdict.HEARD;
                return seen;
            }
            final boolean hole = (seen != null) && seen.contiguous() && (number > seen.number() + 1);
            checked[0] = hole ? Verdict.LOST : Verdict.FRESH;
            return new Seen(number, Math.max(now, sent) + MAX_AGE_MILLIS, true);
        });

        return checked[0];
    }

    private void deliver(final Message message) {
        final List<Consumer<Message>> listening = handlers.get(message.type());
        if (listening == null) {
            return;
        }
        submit(() -> {
            for (final Consumer<Message> handler : listening) {
                try {
                    handler.accept(message);
                } catch (RuntimeException e) {
                    LOGGER.warn("A message of the type {} of another stone wasn't handled: {}", message.type(), e.getMessage(), e);
                }
            }
        }, "the message of the type " + message.type());
    }

    /** Runs the task on the thread of the delivery, in order with the messages; nothing is run when the stone is disconnected. */
    private void submit(final Runnable task, final String what) {
        // Only a copy of the field, which disconnect() shuts down.
        final Executor executor = delivery.get();
        if (executor == null) {
            return;
        }
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            LOGGER.debug("{} isn't handled, as the stone stops.", what, e);
        }
    }

    // =========================================================================
    // Life
    // =========================================================================

    /** Says that this stone lives, and forgets the stones which said nothing for a while. */
    private void tick() {
        try {
            if (!greeted.get() && publish(HELLO, "")) {
                // Unlocked since: what was said while it was locked wasn't heard.
                greeted.set(true);
                runGaps();
            }
            publish(ALIVE, "");
            final long now = clock.millis();
            if (gapPending.get() && (now - lastGap.get() >= GAP_MIN_MILLIS)) {
                gapLater();
            }
            if (helloPending.get() && (now - lastHello.get() >= HELLO_MIN_MILLIS)) {
                helloLater();
            }
            lastSequence.values().removeIf(seen -> now > seen.until());
            for (final Map.Entry<String, Long> heard : lastHeard.entrySet()) {
                if (now - heard.getValue() > goneMillis) {
                    forget(heard.getKey());
                }
            }
            partials.expire();
        } catch (RuntimeException e) {
            LOGGER.warn("The message of life of the stone failed: {}", e.getMessage(), e);
        }
    }

    private void forget(final String gone) {
        lastHeard.remove(gone);
        // The number stays, so what the stone said can't be said again; but it has said things which weren't heard.
        lastSequence.computeIfPresent(gone, (_, seen) -> new Seen(seen.number(), seen.until(), false));
        for (final Consumer<String> handler : gones) {
            try {
                handler.accept(gone);
            } catch (RuntimeException e) {
                LOGGER.warn("The loss of the stone {} wasn't handled: {}", gone, e.getMessage(), e);
            }
        }
    }

    /**
     * The stones heard from lately.
     *
     * @return Their IDs
     */
    public List<String> stones() {
        return List.copyOf(lastHeard.keySet());
    }

    private static byte[] aad(final String sender) {
        return (AAD + sender).getBytes(StandardCharsets.UTF_8);
    }

    /** The sealer of the MasterKey. */
    private static final class MasterKeySealer implements Sealer {
        @Override
        public byte[] seal(final byte[] aad, final byte[] plain) {
            return MasterKey.getInstance().sealForPeers(aad, plain);
        }

        @Override
        public byte[] open(final byte[] aad, final byte[] sealed) {
            return MasterKey.getInstance().openFromPeers(aad, sealed);
        }
    }
}
