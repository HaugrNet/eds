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

import net.haugr.eds.core.features.EntryContent;
import net.haugr.eds.core.features.EntryQuery;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.TransactionPhase;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.SocketFrameType;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.dtos.SocketFrame;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.exceptions.UnexpectedError;
import net.haugr.eds.core.managers.FeatureManager;
import net.haugr.eds.core.features.FeatureDeclaration;
import net.haugr.eds.core.features.FeatureEvent;
import net.haugr.eds.core.JsonFactories;
import net.haugr.eds.core.peers.Peers;
import net.haugr.eds.core.status.StatusCollector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The connections of the socket (RUNTIME.md, "The socket"). A connection
 * authenticates with a Session token (AUTH), joins Circles, and then works with
 * the entries of their features: it adds, changes, removes and closes entries,
 * lists and counts them, and sends signals. What changed in a Circle is
 * told to every connection which joined it: an entry added, changed or
 * removed, by whichever connection or request, a feature switched, and the
 * files of the Circle.</p>
 *
 * <p>The hub also tells who is present in a Circle (FEATURES.md, "Presence,
 * and signals to one Member"): a Member with at least one connection which
 * joined it and is shown. Who joins gets the list, and the others are told
 * when a Member's first such connection comes and when the last one goes.
 * Nothing of it is stored.</p>
 *
 * <p>The hub knows nothing about what a feature is for. Every request is
 * authenticated and checked by the {@link FeatureBean}, like a request of the
 * resource API; the hub only passes it on, and passes on what happened once
 * the transaction succeeded.</p>
 *
 * <p>Access ends promptly: when a change of Members, Circles, Trustees or
 * the MasterKey is committed ({@link AccessChange}), the connections it may
 * touch are checked again, and when a Session has expired its connections
 * are closed. Until a connection is checked, nothing of the Circle is sent
 * to it: each Circle has an access version, raised right after the commit,
 * and a connection checked before it is checked again first. A
 * change of one Member, such as a login, touches only the connections of
 * that Member.
 * What waits for a connection is limited, both ways; a connection over a
 * limit, whose client doesn't read or floods, is closed.</p>
 *
 * <p>Before AUTH a connection may do little: at most
 * {@link #MAX_WAITING_FOR_AUTH} wait for it at once, of one source (the
 * address they come from) at most {@link #MAX_WAITING_PER_SOURCE}, and when
 * all places are taken a connection of a source which holds fewer takes the
 * place of the oldest of the source which holds most ({@link PreAuthSlots}),
 * so anonymous connections cannot keep a real user out; its first frame must
 * be a valid AUTH within {@link #AUTH_TIMEOUT_SECONDS} seconds, or it is
 * closed (with 1008 if no whole frame has come by then, with 1013 if one has
 * come and is not answered), and less may wait to be handled. After AUTH, its
 * signals have a budget of characters, and its changes of entries a budget of
 * frames.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class SocketHub {

    private static final Logger LOGGER = LoggerFactory.getLogger(SocketHub.class);

    /** The most frames which may wait for a connection, each way. */
    static final int MAX_PENDING_FRAMES = 4096;
    /** The most characters which may wait to be handled. */
    static final long MAX_PENDING_RECEIVED = 4L * 1024 * 1024;
    /** The most characters which may wait to be sent: some pages of entries. */
    static final long MAX_PENDING_SENT = 32L * 1024 * 1024;
    /** A connection which is closed for a reason gets this long to read why. */
    static final long CLOSE_TIMEOUT_MILLIS = 10_000;
    /**
     * The same before AUTH, where anyone may hold a connection: after it the transport is forced shut, whether or not
     * the peer reads.
     */
    static final long PRE_AUTH_CLOSE_TIMEOUT_MILLIS = 2_000;
    /**
     * The name of the Executor which handles the frames, if the runtime
     * gives one: the worker pool of its REST requests, so that frames and
     * requests share the CPU alike. Without one, each frame gets a virtual
     * thread.
     */
    public static final String WORK = "eds-socket-work";
    /**
     * The first frame, AUTH, must come within this time. A first frame which has come and is not
     * answered by then closes with 1013.
     */
    static final long AUTH_TIMEOUT_SECONDS = 5;
    /** The most connections which may wait for their AUTH at once; one more is closed at once, unless it takes the place of one of a source which holds many. */
    static final int MAX_WAITING_FOR_AUTH = 256;
    /** The most connections of one Member which are authenticated at once on one stone. */
    static final int MAX_CONNECTIONS_PER_MEMBER = 16;
    /** The most connections of one source (the address they come from) which may wait for their AUTH at once. */
    static final int MAX_WAITING_PER_SOURCE = 8;
    /** The most characters which may wait to be handled before AUTH: the AUTH frame is small. */
    static final long MAX_PENDING_RECEIVED_BEFORE_AUTH = 64L * 1024;
    /**
     * The most characters of one message, in one frame or in several, once
     * the connection has its AUTH: the most bytes of one frame, which the
     * library refuses beyond. Before AUTH it is {@link #MAX_PENDING_RECEIVED_BEFORE_AUTH}.
     * Characters, not bytes: a message of several frames of text with
     * multibyte characters may be longer in bytes than one frame can be.
     */
    static final long MAX_MESSAGE_CHARACTERS = SocketEndpoint.MAX_FRAME_BYTES;
    /** The characters of signals a connection may send at once, and how many come back a second. */
    static final long SIGNAL_BURST = 256L * 1024;
    static final long SIGNAL_RATE = 32L * 1024;
    /** The signal frames a connection may send at once, and how many come back a second: asked before the database is. */
    static final long SIGNAL_FRAME_BURST = 100;
    static final long SIGNAL_FRAME_RATE = 50;
    /** What an entry of a page takes besides its content and name, when its frame is built (characters, rounded up). */
    static final long ENTRY_FRAME_OVERHEAD = 512;
    /** How often the access is checked for one announcement, if it changes during each check: then the announcement is dropped. */
    private static final int MOST_CHECKS = 5;
    /** The changes of entries a connection may make at once, and how many come back a second. */
    static final long ENTRY_BURST = 100;
    static final long ENTRY_RATE = 20;

    /** What the stones of one database say to each other (RUNTIME.md, "The channel"). */
    static final String ANNOUNCE = "announce";
    static final String SIGNALLED = "signal";
    static final String ACCESS = "access";
    static final String PRESENCE = "presence";
    static final String PRESENCE_ALL = "presence-all";

    private static final String NOT_AUTHENTICATED = "Not authenticated";
    private static final String TOO_MANY_WAITING = "Too many connections wait for AUTH";
    private static final String SESSION_EXPIRED = "The Session has expired.";
    private static final String TOO_MANY_CONNECTIONS = "Too many connections";
    /** The thread which shuts a transport by force, with the ID of its connection. */
    private static final String ABORT_THREAD = "eds-socket-abort-";

    private final FeatureBean features;
    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    /**
     * The connections which are closed and whose transport is not forced shut yet: what the library still holds for
     * them counts until it is sent, or the transport is shut.
     */
    private final Set<Client> closing = ConcurrentHashMap.newKeySet();
    /** Guards who is shown in which Circle, so that coming and going are told once and in order. */
    private final Object presenceLock = new Object();
    /**
     * The connections which are shown in a Circle, guarded by {@link #presenceLock}. One which is closed is in it until it is told
     * that it went, so of two which close at the same moment, only the last is the last of its Member.
     */
    private final Set<Client> visible = new HashSet<>();
    private final ScheduledExecutorService timer;
    private final ExecutorService checker;
    private final AtomicBoolean checkPending = new AtomicBoolean(false);
    /** The connections which wait for their AUTH. */
    private final PreAuthSlots waiting = new PreAuthSlots(MAX_WAITING_FOR_AUTH, MAX_WAITING_PER_SOURCE);
    /** The access version of everyone: raised by a change which may touch every connection, of the MasterKey. */
    private final AtomicLong everyoneVersion = new AtomicLong(0);
    /** The changes of single Members so far: a connection which authenticated while one came is checked. */
    private final AtomicLong memberChanges = new AtomicLong(0);
    /** The access version of each Circle: raised by a change of the access to it. */
    private final Map<String, AtomicLong> circleVersions = new ConcurrentHashMap<>();
    /** What the other stones say: who is present in which Circle by their connections, for each stone, guarded by {@link #presenceLock}. */
    private final Map<String, Map<String, String>> remote = new ConcurrentHashMap<>();
    /** Tells the other stones what happened here, and hears what happened there; null for the proxy. */
    private final Peers peers;
    private final long closeTimeoutMillis;
    private final Clock clock;
    private final long authTimeoutMillis;
    /** The time of the heartbeat and what it counts, see {@link Heartbeat}. */
    private final Heartbeat heartbeat;
    /** What all connections hold unsent, and what each Member's hold. */
    private final UnsentBudget unsent;
    /** The Members which have connections after AUTH, and how many: nothing is kept for a Member without one. */
    private final Map<String, Integer> places = new ConcurrentHashMap<>();
    /** When the closing of a connection for the budget was last logged above DEBUG. */
    private final AtomicLong budgetLogged = new AtomicLong(Long.MIN_VALUE);
    /** Where the frames are handled, each connection's in order. */
    private final Executor frameWork;
    /** The virtual threads of the frames, if no Executor was given. */
    private final ExecutorService ownWork;

    public SocketHub() {
        this.features = null;
        this.timer = null;
        this.checker = null;
        this.closeTimeoutMillis = CLOSE_TIMEOUT_MILLIS;
        this.clock = Clock.systemUTC();
        this.authTimeoutMillis = AUTH_TIMEOUT_SECONDS * 1000;
        this.frameWork = null;
        this.ownWork = null;
        this.peers = null;
        this.unsent = null;
        this.heartbeat = null;
    }

    @Inject
    public SocketHub(final FeatureBean features, @Named(WORK) final Instance<Executor> work, final Peers peers) {
        this(features, CLOSE_TIMEOUT_MILLIS, Clock.systemUTC(), AUTH_TIMEOUT_SECONDS * 1000, work.isResolvable() ? work.get() : null, peers);
    }

    SocketHub(final FeatureBean features, final long closeTimeoutMillis) {
        this(features, closeTimeoutMillis, Clock.systemUTC(), AUTH_TIMEOUT_SECONDS * 1000, null, new Peers());
    }

    /** For the tests of several stones: the hub says what happens to the others, and hears them. */
    SocketHub(final FeatureBean features, final long closeTimeoutMillis, final Peers peers) {
        this(features, closeTimeoutMillis, Clock.systemUTC(), AUTH_TIMEOUT_SECONDS * 1000, null, peers);
    }

    /**
     * For the tests: the clock tells when a Session has expired, and a
     * connection must authenticate within the given time.
     */
    SocketHub(final FeatureBean features, final long closeTimeoutMillis, final Clock clock, final long authTimeoutMillis) {
        this(features, closeTimeoutMillis, clock, authTimeoutMillis, null, new Peers());
    }

    private SocketHub(final FeatureBean features, final long closeTimeoutMillis, final Clock clock, final long authTimeoutMillis, final Executor work,
                      final Peers peers) {
        this(features, closeTimeoutMillis, clock, authTimeoutMillis, work, peers,
                UnsentBudget.forHeap(Runtime.getRuntime().maxMemory()));
    }

    /** For the tests of the limits: the budget of unsent characters of the stone and the share of one Member. */
    SocketHub(final FeatureBean features, final long closeTimeoutMillis, final Clock clock,
              final long authTimeoutMillis, final Executor work, final Peers peers, final UnsentBudget unsent) {
        this(features, closeTimeoutMillis, clock, authTimeoutMillis, work, peers, new Tuning(unsent, Heartbeat.standard()));
    }

    /** What a test of the limits or of the heartbeat sets: the unsent budget, and the times and the nanoseconds of the heartbeat. */
    record Tuning(UnsentBudget unsent, Heartbeat heartbeat) {
    }

    SocketHub(final FeatureBean features, final long closeTimeoutMillis, final Clock clock,
              final long authTimeoutMillis, final Executor work, final Peers peers, final Tuning tuning) {
        this.heartbeat = tuning.heartbeat();
        this.unsent = tuning.unsent();
        this.peers = peers;
        this.features = features;
        this.closeTimeoutMillis = closeTimeoutMillis;
        this.clock = clock;
        this.authTimeoutMillis = authTimeoutMillis;
        this.ownWork = (work == null) ? Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("eds-socket-", 0).factory()) : null;
        this.frameWork = (work == null) ? ownWork : work;
        this.timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("eds-socket-timer").daemon().factory());
        this.checker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("eds-socket-check").factory());
        timer.scheduleAtFixedRate(this::closeExpiredOnTime, 1, 1, TimeUnit.MINUTES);
        // A fixed delay, not a fixed rate: a step which stalls is not followed by steps which catch up at once.
        timer.scheduleWithFixedDelay(this::heartbeatOnTime, heartbeat.stepMillis(), heartbeat.stepMillis(), TimeUnit.MILLISECONDS);
        listen();
    }

    @PreDestroy
    void shutdown() {
        if (timer != null) {
            timer.shutdownNow();
            checker.shutdownNow();
        }
        if (ownWork != null) {
            ownWork.shutdown();
        }
        for (final Client client : clients.values()) {
            leave(client);
            client.stop();
        }
        clients.clear();
        closing.forEach(Client::stop);
        closing.clear();
    }

    /**
     * Stops the hub as {@link #shutdown()} does, and waits until the work
     * which its own threads had begun has ended. For the tests, whose hub
     * reads through the Entity Manager of the test's transaction, which the
     * end of the test rolls back; in the stone each read has its own.
     *
     * @param millis How long to wait at most
     * @return True if the work has ended
     * @throws InterruptedException if the wait is interrupted
     */
    boolean shutdownAndWait(final long millis) throws InterruptedException {
        shutdown();
        final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        return ended(timer, until) && ended(checker, until) && ended(ownWork, until);
    }

    private static boolean ended(final ExecutorService service, final long until) throws InterruptedException {
        return (service == null) || service.awaitTermination(until - System.nanoTime(), TimeUnit.NANOSECONDS);
    }

    /**
     * The number of open connections.
     *
     * @return Open connections
     */
    public int connections() {
        return clients.size();
    }

    /** What all connections hold unsent, for the tests. */
    long unsentHeld() {
        return unsent.held();
    }

    /** What the connections of a Member hold unsent, for the tests. */
    long unsentOf(final String memberId) {
        return unsent.heldBy(memberId);
    }

    /** Whether a count went below zero at any moment, for the tests. */
    boolean unsentUnderflowed() {
        return unsent.underflowed();
    }

    /** The connections which are closed, and not known to be shut yet, for the tests. */
    int endingConnections() {
        return closing.size();
    }

    /** The places of a Member after AUTH which are taken, for the tests. */
    int placesTaken(final String memberId) {
        return places.getOrDefault(memberId, 0);
    }

    /** The Members which hold a place or unsent characters, for the tests. */
    int membersKept() {
        return places.size() + unsent.members();
    }

    /**
     * The places before AUTH which are taken, for the tests.
     *
     * @return Connections which wait for their AUTH
     */
    int waitingForAuth() {
        return waiting.count();
    }

    /**
     * The Circles whose access version is kept, for the tests: only a change
     * of the access makes one.
     *
     * @return Circles with a version
     */
    int versionsKept() {
        return circleVersions.size();
    }

    // =========================================================================
    // Connections
    // =========================================================================

    public void open(final SocketConnection connection) {
        final String source = connection.source();
        final PreAuthSlots.Admission admission = waiting.admit(source, connection.id());
        if (!admission.admitted()) {
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("Socket connection {} refused: {}.", connection.id(), TOO_MANY_WAITING);
            }
            Thread.ofVirtual().name("eds-socket-refuse-" + connection.id()).start(() -> connection.close(SocketConnection.TRY_AGAIN_LATER, TOO_MANY_WAITING));
            abortAfterTimeout(connection, Math.min(PRE_AUTH_CLOSE_TIMEOUT_MILLIS, closeTimeoutMillis));
            return;
        }
        final Client client = new Client(this, connection, this::overloaded, frameWork, clock);
        clients.put(connection.id(), client);
        if (admission.evicted() != null) {
            // The place of the connection of a source which holds many: it is closed, and the one which came is let in.
            final Client evicted = clients.get(admission.evicted());
            if (evicted != null) {
                overloaded(evicted);
            }
        }
        // Another connection may have taken this one's place between the admission and the registration above, and found nobody to close.
        if (!waiting.holds(source, connection.id()) && client.waiting.get()) {
            overloaded(client);
        }
        later(() -> authDeadline(client), authTimeoutMillis);
    }

    /**
     * The deadline of the first frame: nothing whole came (1008, the failure of the client), or a frame came and the
     * stone has not answered it (1013, the failure of the stone, so that the client tries again and is not logged out).
     */
    private void authDeadline(final Client client) {
        if ((client.identity() == null) && clients.containsKey(client.connection.id())) {
            if (client.framed) {
                drop(client, null, ReturnCode.SERVICE_BUSY, "The stone did not answer the AUTH within " + (authTimeoutMillis / 1000)
                        + " seconds, try again shortly.", "The stone was too slow, try again later");
            } else {
                drop(client, ReturnCode.AUTHENTICATION_WARNING, "No AUTH frame within " + (authTimeoutMillis / 1000) + " seconds.");
            }
        }
    }

    public void receive(final String connectionId, final String text) {
        final Client client = clients.get(connectionId);
        if (client != null) {
            client.heard();
            client.framed = true;
            client.receive(text, () -> handle(client, text));
        }
    }

    /**
     * The most characters the connection may have in one message, whole, in
     * one frame or in several. Zero for a connection the hub doesn't know
     * (it has gone): anything it sends is refused.
     *
     * @param connectionId The ID of the connection
     * @return Characters
     */
    long messageLimit(final String connectionId) {
        final Client client = clients.get(connectionId);
        if (client == null) {
            return 0;
        }
        return (client.identity() == null) ? MAX_PENDING_RECEIVED_BEFORE_AUTH : MAX_MESSAGE_CHARACTERS;
    }

    /**
     * A message of the connection is over its limit, see {@link #messageLimit(String)}:
     * the connection is closed with 1009. It runs on the event loop of the
     * connection, as the closing of a connection which is flooded does.
     *
     * @param connectionId The ID of the connection
     */
    void tooBig(final String connectionId) {
        final Client client = clients.get(connectionId);
        if (client != null) {
            refuse(client, SocketConnection.MESSAGE_TOO_BIG, "Message too big", "A message is too big for");
        }
    }

    /**
     * The library says the connection failed, for instance as it refused a frame which is larger than it takes. It
     * tells the peer why by itself, but leaves the transport of a peer which doesn't read open, and says nothing
     * more. So the connection is closed here as for any limit: what waits for it is given back, and its transport is
     * forced shut after the grace.
     *
     * @param connectionId The ID of the connection
     */
    void failed(final String connectionId) {
        final Client client = clients.get(connectionId);
        if (client != null) {
            refuse(client, SocketConnection.TRY_AGAIN_LATER, "The connection failed", "An error ended", false);
        }
    }

    /**
     * The library says the connection is closed. Every close which the hub makes removes the connection first, and
     * schedules the forced close of its transport itself; what is found here was ended by the peer (a Close frame, or
     * a transport which broke), and the library answers a Close frame only behind what the peer does not read. So the
     * transport is forced shut after the same grace, which a peer which reads never reaches, and which does nothing
     * for a transport which is already closed.
     *
     * @param connectionId The ID of the connection
     */
    public void closed(final String connectionId) {
        final Client client = clients.remove(connectionId);
        if (client != null) {
            final long timeout = closeTimeout(client);
            stopWaiting(client);
            leave(client);
            gone(client);
            client.dispose();
            // Before the task is scheduled: a timer which has stopped runs it at once, and it takes the client out again.
            closing.add(client);
            later(client::abort, timeout);
        }
    }

    // =========================================================================
    // What happened, once it is committed
    // =========================================================================

    /**
     * Something happened in a feature of a Circle. Every connection which
     * joined the Circle is told, also the one which asked for it: it gets
     * its answer as well, and tells the two apart by the entry.
     *
     * @param event What happened
     */
    public void featureChanged(@Observes(during = TransactionPhase.AFTER_SUCCESS) final FeatureEvent event) {
        final SocketFrame frame = new SocketFrame(switch (event.change()) {
            case ADDED -> SocketFrameType.ADDED;
            case CHANGED -> SocketFrameType.CHANGED;
            case REMOVED -> SocketFrameType.REMOVED;
            case FEATURE -> SocketFrameType.FEATURE;
        });
        frame.setCircleId(event.circleId());
        frame.setFeature(event.feature());
        frame.setEntry(EntryContent.withoutLong(event.entry()));
        tell(event.circleId(), SocketCodec.write(frame));
    }

    /**
     * The files of a Circle changed.
     *
     * @param change Which Circle and Data Object
     */
    void dataChanged(@Observes(during = TransactionPhase.AFTER_SUCCESS) final DataChange change) {
        if (change.circleId() == null) {
            return;
        }
        final SocketFrame frame = new SocketFrame(SocketFrameType.FILES);
        frame.setCircleId(change.circleId());
        frame.setDataId(change.dataId());
        tell(change.circleId(), SocketCodec.write(frame));
    }

    /**
     * The rotation of a Circle's secret started or ended.
     *
     * @param change Which Circle, and whether it ended
     */
    void rotationChanged(@Observes(during = TransactionPhase.AFTER_SUCCESS) final RotationChange change) {
        final SocketFrame frame = new SocketFrame(change.ended() ? SocketFrameType.ROTATED : SocketFrameType.ROTATING);
        frame.setCircleId(change.circleId());
        tell(change.circleId(), SocketCodec.write(frame));
    }

    /**
     * Members, Circles, Trustees or the MasterKey changed. The access version
     * is raised at once, on the thread of the request, so nothing more of
     * the Circle is sent to a connection before it was checked again. The
     * checks themselves run off that thread: of the connections of the
     * Member, of those which joined the Circle, or of every connection; a
     * check of every connection which is waiting already covers the later
     * changes too.
     *
     * <p>A change of one Member (a login, a logout, a new passphrase, a
     * role, a deleted account) ends the access of nobody else, so only the
     * connections of that Member are held and checked. A stone in use has
     * logins all the time: were each a change of everyone, what is told to
     * every connection would wait behind a check, and behind the frames the
     * connection itself sent, nearly always.</p>
     *
     * @param change What changed, committed
     */
    void accessChanged(@Observes(during = TransactionPhase.AFTER_SUCCESS) final AccessChange change) {
        applyAccess(change);
        say(ACCESS, orEmpty(change.circleId()) + '\n' + orEmpty(change.memberId()));
    }

    /** What a change of the access does to the connections of this stone, whether it was made here or by another stone. */
    private void applyAccess(final AccessChange change) {
        if (change.memberId() != null) {
            memberChanged(change.memberId());
            return;
        }
        if (!change.touchesEveryone()) {
            circleChanged(change.circleId());
            return;
        }
        everyoneVersion.incrementAndGet();
        if ((checker != null) && checkPending.compareAndSet(false, true)) {
            try {
                checker.execute(() -> {
                    checkPending.set(false);
                    checkAll();
                });
            } catch (RejectedExecutionException e) {
                // The checker is gone, as the stone stops.
                LOGGER.debug("The access check is not run.", e);
                checkPending.set(false);
            }
        }
    }

    /** A change of one Member: its connections are held, and checked. */
    private void memberChanged(final String memberId) {
        // Counted first: a connection whose AUTH is under way isn't yet
        // known as the Member's, and checks itself when the count moved.
        memberChanges.incrementAndGet();
        for (final Client client : clients.values()) {
            if (isOf(client, memberId)) {
                client.access.incrementAndGet();
                client.run(() -> check(client));
            }
        }
    }

    /** A change of the access to one Circle: the connections which joined it are held, and checked. */
    private void circleChanged(final String circleId) {
        circleVersions.computeIfAbsent(circleId, id -> new AtomicLong(0)).incrementAndGet();
        for (final Client client : clients.values()) {
            if ((client.identity() != null) && client.circles.contains(circleId)) {
                client.run(() -> check(client));
            }
        }
    }

    void tellJoined(final String circleId, final String json, final Client except) {
        tellJoined(circleId, json, except, null);
    }

    /** Tells the connections of this stone which joined the Circle, and the other stones, which tell theirs. */
    private void tell(final String circleId, final String json) {
        tellJoined(circleId, json, null);
        say(ANNOUNCE, circleId + '\n' + json);
    }

    /**
     * Tells the connections which joined a Circle; only those of one Member,
     * if one is named. A connection whose access to the Circle may have
     * changed since it was last checked is checked first, in the order of
     * its frames: what it is told then waits behind the check, and so does
     * what comes after, until all of it is sent.
     */
    private void tellJoined(final String circleId, final String json, final Client except, final String memberId) {
        final long cost = cost(json);
        for (final Client client : clients.values()) {
            if (!client.equals(except) && client.circles.contains(circleId) && ((memberId == null) || isOf(client, memberId))) {
                if (expired(client)) {
                    drop(client, ReturnCode.AUTHENTICATION_WARNING, SESSION_EXPIRED);
                } else if ((client.held.get() > 0) || stale(client, circleId)) {
                    sendChecked(client, circleId, json, cost);
                } else {
                    client.sendText(json, cost, false);
                }
            }
        }
    }

    /**
     * Sends behind a check of the access, in the order of the connection's
     * frames. If the check fails (the database can't be read), what was to
     * be sent is dropped, and the next announcement checks again. It counts
     * as waiting to be sent from now on, whatever the check says.
     */
    private void sendChecked(final Client client, final String circleId, final String json, final long cost) {
        final Client.Counted frame = client.count(cost, false, () -> client.transmit(json));
        if (frame != null) {
            client.held.incrementAndGet();
            client.heldTexts.add(new Held(circleId, frame));
            if (!client.run(() -> sendHeld(client, 1))) {
                client.discardHeld();
            }
        }
    }

    /**
     * Sends the first of what is held for a connection, on the thread which handles its frames. The answer to a write sends all
     * of it early, so the task which was queued for a text may find nothing left. Once a check has failed, none is made for the
     * others: nothing is sent which wasn't checked.
     */
    private void sendHeld(final Client client, final int most) {
        boolean checked = true;
        for (int sent = 0; sent < most; sent++) {
            final Held next = client.heldTexts.poll();
            if (next != null) {
                boolean allowed = false;
                try {
                    // One look after each check, which holds for the sending too: a change behind it comes too late for this one,
                    // as for an announcement which is sent at once. If the access changed during the check, it is checked again.
                    boolean stale = stale(client, next.circleId());
                    for (int checks = 0; checked && stale && (checks < MOST_CHECKS) && client.circles.contains(next.circleId()); checks++) {
                        checked = check(client);
                        stale = stale(client, next.circleId());
                    }
                    allowed = !stale && client.circles.contains(next.circleId());
                } finally {
                    if (allowed) {
                        client.queue(next.frame());
                    } else {
                        next.frame().discard();
                    }
                    client.held.decrementAndGet();
                }
            }
        }
    }

    /** An announcement of a Circle which waits for a check of the access, and counts as waiting to be sent. */
    private record Held(String circleId, Client.Counted frame) {
    }

    // =========================================================================
    // The other stones
    // =========================================================================

    /** Listens for what the other stones say (RUNTIME.md, "The channel"). */
    private void listen() {
        if (peers == null) {
            return;
        }
        peers.on(ANNOUNCE, message -> PeerBodies.withFields(message, 2, parts -> tellJoined(parts[0], parts[1], null)));
        peers.on(SIGNALLED, message -> PeerBodies.withFields(message, 3, parts -> tellJoined(parts[0], parts[2], null, parts[1].isEmpty() ? null : parts[1])));
        peers.on(ACCESS, message -> PeerBodies.withFields(message, 2, parts -> applyAccess(new AccessChange(emptyToNull(parts[0]), emptyToNull(parts[1])))));
        peers.on(PRESENCE, message -> {
            final Seat seat = presenceOf(message.body());
            if (seat != null) {
                remotePresence(message.stone(), seat);
            } else {
                PeerBodies.ignored(message);
            }
        });
        peers.on(PRESENCE_ALL, message -> {
            final Map<String, String> seats;
            try {
                seats = seatsOf(message.body());
            } catch (IllegalArgumentException _) {
                PeerBodies.ignored(message);
                return;
            }
            remoteSeats(message.stone(), seats);
        });
        peers.on(Peers.HELLO, _ -> sayAll());
        peers.onGone(stone -> remoteSeats(stone, Map.of()));
        peers.onGap(this::lostTheOthers);
    }

    private void say(final String type, final String body) {
        if (peers != null) {
            peers.publish(type, body);
        }
    }

    /**
     * The channel to the other stones was cut off and made good: what they
     * said meanwhile wasn't heard, and the connections can't know what they
     * missed. They are closed, with "try again later", so that the clients
     * read what they show again, as after any failure of the stone. What the
     * other stones have shown as present is forgotten: they tell it anew when
     * they hear the hello which follows.
     *
     * <p>A stone which never heard another has nobody it lost, so its
     * connections stay. But a stone may have been started during the break,
     * and have ended an access, so every access is checked again before
     * anything more is sent. What else such a stone told is not told here:
     * the clients see it at their next read.</p>
     */
    private void lostTheOthers() {
        synchronized (presenceLock) {
            remote.clear();
        }
        if (peers.alone()) {
            applyAccess(AccessChange.EVERYONE);
        } else {
            for (final Client client : List.copyOf(clients.values())) {
                if (clients.remove(client.connection.id()) != null) {
                    stopWaiting(client);
                    leave(client);
                    gone(client);
                    client.discardUnsent();
                    closeNow(client, SocketConnection.TRY_AGAIN_LATER, "The stone lost contact with the other stones, try again");
                }
            }
        }
    }

    /** One seat: a Member shown, or no longer, in a Circle. */
    private static JsonObject seat(final String circleId, final String memberId, final String accountName, final boolean shown) {
        return JsonFactories.BUILDERS.createObjectBuilder()
                .add("c", circleId).add("m", memberId).add("a", (accountName != null) ? accountName : "").add("p", shown).build();
    }

    /** Says who is present here: under the lock, so nobody comes or goes between the look and its message, which would undo what is said of them. */
    private void sayAll() {
        synchronized (presenceLock) {
            say(PRESENCE_ALL, seats().toString());
        }
    }

    /** The seats which the connections of this stone have, one for each Member and Circle; called with the lock of the presence. */
    private JsonObject seats() {
        final Map<String, JsonObject> found = new TreeMap<>();
        for (final Client client : visible) {
            final FeatureManager.Identity identity = client.identity();
            if (identity != null) {
                for (final String circleId : client.shown) {
                    found.put(circleId + '\n' + identity.memberId(), seat(circleId, identity.memberId(), identity.accountName(), true));
                }
            }
        }
        final JsonArrayBuilder all = JsonFactories.BUILDERS.createArrayBuilder();
        found.values().forEach(all::add);

        return JsonFactories.BUILDERS.createObjectBuilder().add("all", all).build();
    }

    /** A seat as another stone tells it: the key of the Circle and the Member, the name of the account, and whether the Member is shown. */
    record Seat(String key, String accountName, boolean shown) {
    }

    /** The JSON object of a body; an empty one, which has nothing a reader looks for, if the body isn't one. */
    private static JsonObject read(final String body) {
        try {
            return JsonFactories.readObject(body);
        } catch (JsonException | IllegalStateException _) {
            return JsonValue.EMPTY_JSON_OBJECT;
        }
    }

    private static String text(final JsonObject object, final String name) {
        return (object.get(name) instanceof final JsonString value) ? value.getString() : null;
    }

    /** One seat of an object, or null if it lacks the Circle, the Member or the name of the account. */
    private static Seat seatOf(final JsonObject entry, final boolean shown) {
        final String circleId = text(entry, "c");
        final String memberId = text(entry, "m");
        final String accountName = text(entry, "a");

        return ((circleId == null) || (memberId == null) || (accountName == null)) ? null : new Seat(circleId + '\n' + memberId, accountName, shown);
    }

    /**
     * What the seats say.
     *
     * @param body The body of the message
     * @return The key of each seat and the name of the account
     * @throws IllegalArgumentException If the body isn't the seats of a stone
     */
    static Map<String, String> seatsOf(final String body) {
        if (!(read(body).get("all") instanceof final JsonArray all)) {
            throw new IllegalArgumentException("The body isn't the seats of a stone.");
        }
        final Map<String, String> seats = new HashMap<>();
        for (final JsonValue value : all) {
            final Seat seat = (value instanceof final JsonObject entry) ? seatOf(entry, true) : null;
            if (seat == null) {
                throw new IllegalArgumentException("A seat of the body is incomplete.");
            }
            seats.put(seat.key(), seat.accountName());
        }

        return seats;
    }

    /** The seat which a body says is shown or no longer, or null if the body isn't one. */
    static Seat presenceOf(final String body) {
        final JsonObject entry = read(body);
        final JsonValue shown = entry.get("p");
        final boolean known = (shown == JsonValue.TRUE) || (shown == JsonValue.FALSE);

        return known ? seatOf(entry, shown == JsonValue.TRUE) : null;
    }

    /** Another stone has a Member shown in a Circle by its connections, or no longer. */
    private void remotePresence(final String stone, final Seat seat) {
        synchronized (presenceLock) {
            final Map<String, String> seats = new HashMap<>(remote.getOrDefault(stone, Map.of()));
            if (seat.shown()) {
                seats.put(seat.key(), seat.accountName());
            } else {
                seats.remove(seat.key());
            }
            replaceSeats(stone, seats);
        }
    }

    /** What another stone has shown in whole, from its hello, or nothing, as it has gone. */
    private void remoteSeats(final String stone, final Map<String, String> seats) {
        synchronized (presenceLock) {
            replaceSeats(stone, seats);
        }
    }

    /**
     * Sets the seats of another stone, and tells the connections of this
     * stone of every Member who is present, or no longer, in a Circle as a
     * result: not of those who were, and are, present by another connection.
     */
    private void replaceSeats(final String stone, final Map<String, String> seats) {
        final Map<String, String> before = remote.getOrDefault(stone, Map.of());
        final Map<String, Boolean> was = new TreeMap<>();
        final Map<String, String> names = new HashMap<>(before);
        names.putAll(seats);
        for (final String key : names.keySet()) {
            if (!Objects.equals(before.get(key) != null, seats.get(key) != null)) {
                final String[] seat = key.split("\n", 2);
                was.put(key, shownLocally(seat[1], seat[0]) || shownRemotely(seat[1], seat[0]));
            }
        }
        if (seats.isEmpty()) {
            remote.remove(stone);
        } else {
            remote.put(stone, new ConcurrentHashMap<>(seats));
        }
        for (final Map.Entry<String, Boolean> entry : was.entrySet()) {
            final String[] seat = entry.getKey().split("\n", 2);
            final boolean is = shownLocally(seat[1], seat[0]) || shownRemotely(seat[1], seat[0]);
            if (is != entry.getValue().booleanValue()) {
                tellJoined(seat[0], SocketCodec.write(presence(is, seat[0], seat[1], names.get(entry.getKey()))), null);
            }
        }
    }

    private static SocketFrame presence(final boolean shown, final String circleId, final String memberId, final String accountName) {
        final SocketFrame frame = new SocketFrame(shown ? SocketFrameType.PRESENT : SocketFrameType.ABSENT);
        frame.setCircleId(circleId);
        frame.setMemberId(memberId);
        frame.setAccountName(accountName);

        return frame;
    }

    private boolean shownLocally(final String memberId, final String circleId) {
        return shownElsewhere(memberId, circleId, null);
    }

    /** Whether another stone has the Member shown in the Circle. */
    private boolean shownRemotely(final String memberId, final String circleId) {
        final String key = circleId + '\n' + memberId;
        for (final Map<String, String> seats : remote.values()) {
            if (seats.containsKey(key)) {
                return true;
            }
        }
        return false;
    }

    private static String orEmpty(final String value) {
        return (value != null) ? value : "";
    }

    private static String emptyToNull(final String value) {
        return value.isEmpty() ? null : value;
    }

    // =========================================================================
    // Access versions
    // =========================================================================

    /**
     * The access version of a Circle; 0 for a Circle whose access never
     * changed, which has no entry: only a change of the access makes one, so
     * a client can't grow the map with the IDs it joins.
     */
    private long circleVersion(final String circleId) {
        final AtomicLong version = circleVersions.get(circleId);
        return (version != null) ? version.get() : 0;
    }

    /** The access versions now, of everyone, of a Circle and of the connection's Member; read before a check of the access. */
    private Checked versions(final Client client, final String circleId) {
        return new Checked(everyoneVersion.get(), circleVersion(circleId), client.access.get());
    }

    /** Whether the access of a connection to a Circle may have changed since it was checked. */
    private boolean stale(final Client client, final String circleId) {
        final Checked checked = client.checked.get(circleId);
        return (checked == null) || (checked.everyone() < everyoneVersion.get()) || (checked.circle() < circleVersion(circleId))
                || (checked.member() < client.access.get());
    }

    /** The access versions a connection was checked against, for one Circle: of everyone, of the Circle, and of its Member. */
    private record Checked(long everyone, long circle, long member) {
    }

    // =========================================================================
    // Frames
    // =========================================================================

    private void handle(final Client client, final String text) {
        if (!client.equals(clients.get(client.connection.id()))) {
            // Dropped meanwhile: the frames which still wait are not handled.
            return;
        }
        if (client.identity() == null) {
            handleFirst(client, text);
            return;
        }
        String ref = null;
        try {
            final SocketFrame frame = SocketCodec.parse(text);
            ref = frame.getRef();
            if (frame.getType() == SocketFrameType.AUTH) {
                authenticate(client, frame);
            } else if (expired(client)) {
                drop(client, ReturnCode.AUTHENTICATION_WARNING, SESSION_EXPIRED);
            } else {
                dispatch(client, frame);
            }
        } catch (EDSException e) {
            if ((e.getReturnCode().getClassification() == ReturnCode.Classification.CLASS_ERROR) && (e.getReturnCode() != ReturnCode.SERVICE_BUSY)) {
                // An error of the stone, not of the frame (as the REST endpoints
                // log it; a busy stone isn't one).
                LOGGER.warn("Socket frame failed with {}: {}", e.getReturnCode(), e.getMessage());
            } else {
                LOGGER.debug("Socket frame failed: {}", e.getMessage());
            }
            if (e.getReturnCode() == ReturnCode.AUTHENTICATION_WARNING) {
                drop(client, e.getReturnCode(), e.getMessage());
            } else {
                client.send(error(ref, e.getReturnCode(), e.getMessage()));
            }
        } catch (RuntimeException e) {
            answerUnexpected(client, ref, e);
        }
    }

    /** A frame which failed with more than an answer of the stone: refused if the database can't store it, busy if it gave up on a row, else an error with a reference. */
    private static void answerUnexpected(final Client client, final String ref, final RuntimeException e) {
        if (ConflictFailures.isUnstorable(e)) {
            // The frame holds a character the database refuses; a retry never helps, so it is no conflict: refused as the REST path does.
            LOGGER.info("Socket frame was refused, the database can't store a character of it: {}", e.getClass().getSimpleName());
            client.send(error(ref, ReturnCode.VERIFICATION_WARNING, ConflictFailures.UNSTORABLE));
            return;
        }
        final String busy = ConflictFailures.busyMessage(e);
        if (busy != null) {
            // The database gave up on a row which a long write holds, the frame conflicted with another change, or the
            // pool had no free connection: the stone is busy and nothing was changed, as the REST path answers it.
            if (LOGGER.isInfoEnabled()) {
                LOGGER.info("Socket frame was answered as busy, {}: {}", ConflictFailures.busyCause(e), e.getClass().getSimpleName());
            }
            client.send(error(ref, ReturnCode.SERVICE_BUSY, busy));
            return;
        }
        final String reference = UnexpectedError.newReference();
        LOGGER.error("Socket frame failed (reference {}): {}", reference, e.getMessage(), e);
        client.send(error(ref, ReturnCode.ERROR, UnexpectedError.message(reference)));
    }

    /**
     * The first frame of a connection must be a valid AUTH: anything else,
     * or an AUTH which fails, closes the connection.
     * Nothing of it is logged above DEBUG: a locked stone fails every AUTH,
     * and an unknown client could fill the log.
     */
    private void handleFirst(final Client client, final String text) {
        // The answer names the frame it answers, so a client learns why
        // before the connection is closed.
        String ref = null;
        try {
            final SocketFrame frame = SocketCodec.parse(text);
            ref = frame.getRef();
            if (frame.getType() != SocketFrameType.AUTH) {
                drop(client, ref, ReturnCode.AUTHENTICATION_WARNING, "The first frame must be AUTH.");
                return;
            }
            authenticate(client, frame);
        } catch (EDSException e) {
            LOGGER.debug("The first socket frame failed: {}", e.getMessage());
            drop(client, ref, e.getReturnCode(), e.getMessage());
        } catch (RuntimeException e) {
            final String busy = ConflictFailures.busyMessage(e);
            if (busy != null) {
                // The pool had no free connection for the AUTH, or it conflicted: busy, and the client may try again later.
                LOGGER.debug("The first socket frame was answered as busy: {}", e.getClass().getSimpleName());
                drop(client, ref, ReturnCode.SERVICE_BUSY, busy);
                return;
            }
            final String reference = UnexpectedError.newReference();
            LOGGER.debug("The first socket frame failed (reference {}): {}", reference, e.getMessage(), e);
            drop(client, ref, ReturnCode.ERROR, UnexpectedError.message(reference));
        }
    }

    /**
     * How a connection is closed for a failure: as a broken rule (1008), which
     * clients take for an ended Session, unless the stone failed (a locked
     * stone, the database), which a client may try again later (1013).
     */
    private static int closeCode(final ReturnCode returnCode) {
        return (returnCode.getClassification() == ReturnCode.Classification.CLASS_ERROR)
                ? SocketConnection.TRY_AGAIN_LATER : SocketConnection.POLICY_VIOLATION;
    }

    /** Runs a frame of an authenticated connection; a failure is answered by {@link #handle(Client, String)}. */
    private void dispatch(final Client client, final SocketFrame frame) {
        switch (frame.getType()) {
            case JOIN -> join(client, frame);
            case LEAVE -> leave(client, frame);
            case ADD -> add(client, frame);
            case CHANGE -> change(client, frame);
            case REMOVE -> remove(client, frame);
            case CLOSE -> close(client, frame);
            case GET -> get(client, frame);
            case LIST -> list(client, frame);
            case COUNT -> count(client, frame);
            case SIGNAL -> signal(client, frame);
            default -> throw new EDSException(ReturnCode.VERIFICATION_WARNING, "The frame type " + frame.getType() + " is sent by EDS, not by clients.");
        }
    }

    private void authenticate(final Client client, final SocketFrame frame) {
        if (client.identity() != null) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "The connection is already authenticated.");
        }
        final byte[] token = decode(frame.getToken());
        // The changes are read before the Session is, as the arguments are evaluated in order.
        admit(client, frame, token, memberChanges.get(), features.identify(token));
    }

    private void admit(final Client client, final SocketFrame frame, final byte[] token, final long changes,
                       final FeatureManager.Identity identity) {
        final String memberId = identity.memberId();
        if (memberId == null) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "The Session has no Member.");
        }
        if (!takePlace(client, memberId)) {
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("Socket connection {} of Member {} refused: {}.", client.connection.id(), memberId,
                        TOO_MANY_CONNECTIONS);
            }
            drop(client, frame.getRef(), ReturnCode.SERVICE_BUSY, "At most " + MAX_CONNECTIONS_PER_MEMBER
                    + " connections of one Member are open at once on this stone; close one and try again",
                    TOO_MANY_CONNECTIONS);
            return;
        }
        // The connection may have been closed meanwhile, by its peer: the place is given back, as closed() does too.
        if (clients.get(client.connection.id()) != client) {
            leave(client);
            return;
        }
        client.token.set(token);
        client.identity.set(identity);
        stopWaiting(client);
        if (memberChanges.get() != changes) {
            // A Member changed while the Session was read, perhaps this one,
            // whose change didn't find the connection yet: checked now.
            client.run(() -> check(client));
        }

        final SocketFrame ready = reply(SocketFrameType.READY, frame);
        ready.setMemberId(identity.memberId());
        ready.setAccountName(identity.accountName());
        client.send(ready);
    }

    private void join(final Client client, final SocketFrame frame) {
        final String circleId = checkId(frame.getCircleId(), Constants.FIELD_CIRCLE_ID);
        // The versions before the check: a change committed meanwhile is
        // checked again.
        final Checked versions = versions(client, circleId);
        // Reading the features of the Circle needs READ in it, which is what
        // joining it needs.
        final CircleFeatureResponse found = checked(features.circleFeatures(client.token(), circleId));

        final SocketFrame joined = reply(SocketFrameType.JOINED, frame);
        joined.setCircleId(circleId);
        joined.setFeatures(found.getFeatures());
        // The list and what is told afterwards are in order: nobody comes or
        // goes between the two.
        synchronized (presenceLock) {
            // A connection which closed meanwhile joins nothing: it would stay present for good.
            if (!client.equals(clients.get(client.connection.id()))) {
                return;
            }
            client.checked.put(circleId, versions);
            client.circles.add(circleId);
            show(client, circleId, !Boolean.TRUE.equals(frame.getUnseen()));
            joined.setPresent(present(circleId));
            client.send(joined);
        }
    }

    private void leave(final Client client, final SocketFrame frame) {
        final String circleId = checkId(frame.getCircleId(), Constants.FIELD_CIRCLE_ID);
        synchronized (presenceLock) {
            show(client, circleId, false);
            client.circles.remove(circleId);
            client.checked.remove(circleId);
        }

        // An explicit LEAVE is handled locally, so it has no manager call to count the Member.
        StatusCollector.getInstance().active(client.identity().accountId());
        final SocketFrame left = reply(SocketFrameType.LEFT, frame);
        left.setCircleId(circleId);
        client.send(left);
    }

    private void add(final Client client, final SocketFrame frame) {
        final String circleId = joined(client, frame);
        spend(client);
        final EntryRequest body = new EntryRequest();
        body.setKind(frame.getKind());
        body.setAbout((frame.getAbout() != null) ? checkId(frame.getAbout(), Constants.FIELD_ABOUT) : null);
        body.setName(frame.getName());
        body.setContent(frame.getContent());
        done(client, frame, circleId, features.addEntry(client.token(), circleId, feature(frame), body));
    }

    private void change(final Client client, final SocketFrame frame) {
        final String circleId = joined(client, frame);
        spend(client);
        final EntryRequest body = new EntryRequest();
        body.setName(frame.getName());
        body.setContent(frame.getContent());
        done(client, frame, circleId, features.changeEntry(client.token(), circleId, feature(frame), checkId(frame.getEntryId(), Constants.FIELD_ENTRY_ID), body));
    }

    private void remove(final Client client, final SocketFrame frame) {
        final String circleId = joined(client, frame);
        spend(client);
        done(client, frame, circleId, features.removeEntry(client.token(), circleId, feature(frame), checkId(frame.getEntryId(), Constants.FIELD_ENTRY_ID)));
    }

    private void close(final Client client, final SocketFrame frame) {
        final String circleId = joined(client, frame);
        spend(client);
        done(client, frame, circleId, features.closeEntry(client.token(), circleId, feature(frame), checkId(frame.getEntryId(), Constants.FIELD_ENTRY_ID), frame.getClosed()));
    }

    private void get(final Client client, final SocketFrame frame) {
        final String circleId = joined(client, frame);
        try (FramePlace place = place(client)) {
            final EntryResponse found = features.entry(client.token(), circleId, feature(frame), checkId(frame.getEntryId(), Constants.FIELD_ENTRY_ID), place);
            final SocketFrame done = done(frame, circleId, found);
            checkFits(found, "The entry is too large for this connection; read it with GET /circles/{circleId}/features/{feature}/entries/{entryId}.");
            answer(client, done, place);
        }
    }

    private void list(final Client client, final SocketFrame frame) {
        final String circleId = joined(client, frame);
        final String about = (frame.getAbout() != null) ? checkId(frame.getAbout(), Constants.FIELD_ABOUT) : null;
        final EntryQuery query = EntryQuery.all().kind(frame.getKind()).about(about).namePrefix(frame.getName())
                .after(frame.getAfter()).before(frame.getBefore()).oldestFirst(frame.getOldestFirst())
                .limit(frame.getLimit()).content(!Boolean.TRUE.equals(frame.getBare()));
        try (FramePlace place = place(client)) {
            // The listing refuses a page whose content is more than a page may hold, before it reads any of it
            // (CONTENT_TOO_LARGE). The page it gives is counted here as the frame it becomes, with the names and a fixed
            // share for each entry, against what this connection may hold, which a small heap lowers: the same remedy,
            // the same code. It is counted within the transaction of the listing, so a refusal undoes what that deleted.
            final EntryResponse found = checked(features.entries(client.token(), circleId, feature(frame), query, place,
                    page -> checkFits(page, "The page is too large; ask for fewer entries, or without the content.")));
            answer(client, page(frame, circleId, found), place);
        }
    }

    private FramePlace place(final Client client) {
        return new FramePlace(client.connection.source(), features.inlineLimit());
    }

    /** Queues an answer with entries, whose place is given back behind this: from here on it counts as unsent. */
    private static void answer(final Client client, final SocketFrame answer, final FramePlace place) {
        if (place.isTaken()) {
            client.sendPage(answer);
        } else {
            client.send(answer);
        }
    }

    private static SocketFrame page(final SocketFrame frame, final String circleId, final EntryResponse found) {
        final SocketFrame page = reply(SocketFrameType.ENTRIES, frame);
        page.setCircleId(circleId);
        page.setFeature(frame.getFeature());
        page.setEntries(found.getEntries());
        return page;
    }

    /** Refuses an answer which alone is more than a connection may hold: queued, it would close the connection as one which reads too slowly. */
    private void checkFits(final EntryResponse found, final String message) {
        if (pageCharacters(found.getEntries()) > unsent.connectionLimit()) {
            throw new EDSException(ReturnCode.CONTENT_TOO_LARGE, message);
        }
    }

    /** What a text costs in memory: Java keeps one byte for each character, but two for each if one of them is outside Latin-1. */
    static long cost(final String text) {
        boolean narrow = true;
        for (int i = 0; narrow && (i < text.length()); i++) {
            narrow = text.charAt(i) <= 0xFF;
        }

        return narrow ? text.length() : (2L * text.length());
    }

    /** About how many characters the frame of a page takes: the content and the name of each entry, and a fixed share. */
    private static long pageCharacters(final List<Entry> entries) {
        long total = 0;
        if (entries == null) {
            return total;
        }
        for (final Entry entry : entries) {
            total += ENTRY_FRAME_OVERHEAD;
            total += (entry.getContent() != null) ? entry.getContent().length() : 0;
            total += (entry.getName() != null) ? entry.getName().length() : 0;
        }

        return total;
    }

    private void count(final Client client, final SocketFrame frame) {
        final String circleId = joined(client, frame);
        final EntryResponse found = checked(features.count(client.token(), circleId, feature(frame), frame.getKind(), frame.getAfter()));

        final SocketFrame counted = reply(SocketFrameType.COUNTED, frame);
        counted.setCircleId(circleId);
        counted.setFeature(frame.getFeature());
        counted.setCount(found.getCount());
        client.send(counted);
    }

    /**
     * A signal is passed on to the others which joined the Circle, or to
     * the connections of the one Member it names, and neither stored nor
     * answered. One which comes too soon after the connection's last one
     * for the feature and Circle is dropped silently, and so is one over the
     * connection's budget for signals. Frames come at a rate: those over it
     * are dropped before the access is looked up.
     */
    private void signal(final Client client, final SocketFrame frame) {
        // The checks run in this order: joined, feature, to, the signal, and
        // then the access to the feature.
        final String circleId = joined(client, frame);
        final String feature = feature(frame);
        final String to = (frame.getTo() != null) ? checkId(frame.getTo(), Constants.FIELD_TO) : null;
        final String signal = signalOf(frame);
        final boolean inRate = client.signalFrames.take(1);
        final long interval = inRate ? features.signal(client.token(), circleId, feature) : 0L;
        final String key = circleId + '|' + feature;
        if (inRate && due(client, key, interval) && client.signals.take(signal.length())) {
            client.signalled.put(key, clock.millis());
            final SocketFrame passed = new SocketFrame(SocketFrameType.SIGNAL);
            passed.setCircleId(circleId);
            passed.setFeature(feature);
            passed.setMemberId(client.identity().memberId());
            passed.setAccountName(client.identity().accountName());
            passed.setSignal(signal);
            passed.setTo(to);
            final String json = SocketCodec.write(passed);
            tellJoined(circleId, json, client, to);
            say(SIGNALLED, circleId + '\n' + orEmpty(to) + '\n' + json);
        }
    }

    /** The signal of a frame, empty without one; refused if it is too long. */
    private static String signalOf(final SocketFrame frame) {
        final String signal = (frame.getSignal() != null) ? frame.getSignal() : "";
        if (signal.length() > Constants.MAX_SIGNAL_LENGTH) {
            throw new EDSException(ReturnCode.VERIFICATION_WARNING, "A signal has at most " + Constants.MAX_SIGNAL_LENGTH + " characters.");
        }

        return signal;
    }

    /** A change of an entry takes one of the connection's budget; without one left, the stone is busy for it. */
    private static void spend(final Client client) {
        if (!client.entries.take(1)) {
            throw new EDSException(ReturnCode.SERVICE_BUSY, "Too many changes of entries at once; try again shortly.");
        }
    }

    /**
     * Whether a signal of the connection for the feature and Circle (the
     * key) may go now, as the interval has passed since its last one. The
     * time of the last one is noted when it goes, so a signal over the
     * budget doesn't use up the interval.
     */
    private boolean due(final Client client, final String key, final long interval) {
        final Long last = client.signalled.get(key);
        return (last == null) || ((clock.millis() - last) >= interval);
    }

    // =========================================================================
    // Who is present
    // =========================================================================

    /**
     * Sets whether a connection is shown in a Circle, and tells the others
     * who joined it when the Member came or went by that: with their first
     * shown connection, or their last.
     */
    private void show(final Client client, final String circleId, final boolean shown) {
        final FeatureManager.Identity identity = client.identity();
        if (identity == null) {
            return;
        }
        synchronized (presenceLock) {
            if (shown ? !client.shown.add(circleId) : !client.shown.remove(circleId)) {
                return;
            }
            if (client.shown.isEmpty()) {
                visible.remove(client);
            } else {
                visible.add(client);
            }
            if (!shownElsewhere(identity.memberId(), circleId, client)) {
                // The first shown connection of the Member here, or their last: the other stones are told;
                // the connections here are, if no other stone has the Member shown.
                say(PRESENCE, seat(circleId, identity.memberId(), identity.accountName(), shown).toString());
                if (!shownRemotely(identity.memberId(), circleId)) {
                    tellJoined(circleId, SocketCodec.write(presence(shown, circleId, identity.memberId(), identity.accountName())), client);
                }
            }
        }
    }

    /** A connection went: its Member is no longer present where this was their last shown connection. */
    private void gone(final Client client) {
        synchronized (presenceLock) {
            for (final String circleId : List.copyOf(client.shown)) {
                show(client, circleId, false);
            }
            client.circles.clear();
        }
    }

    private boolean shownElsewhere(final String memberId, final String circleId, final Client except) {
        for (final Client other : visible) {
            if (!other.equals(except) && other.shown.contains(circleId) && isOf(other, memberId)) {
                return true;
            }
        }
        return false;
    }

    /** The Members who are present in a Circle, by their IDs, in order. */
    private List<String> present(final String circleId) {
        final Set<String> members = new TreeSet<>();
        for (final Client client : visible) {
            final FeatureManager.Identity identity = client.identity();
            if ((identity != null) && client.shown.contains(circleId)) {
                members.add(identity.memberId());
            }
        }
        final String prefix = circleId + '\n';
        for (final Map<String, String> seats : remote.values()) {
            for (final String seat : seats.keySet()) {
                if (seat.startsWith(prefix)) {
                    members.add(seat.substring(prefix.length()));
                }
            }
        }
        return List.copyOf(members);
    }

    private static boolean isOf(final Client client, final String memberId) {
        final FeatureManager.Identity identity = client.identity();
        return (identity != null) && memberId.equals(identity.memberId());
    }

    /**
     * The answer to a write of entries; the others are told by the event of the change. The write is done, so it can't be refused
     * any more: an answer which is more than the connection may hold has no long content, and no entries if that is not enough.
     */
    private void done(final Client client, final SocketFrame frame, final String circleId, final EntryResponse response) {
        final SocketFrame done = done(frame, circleId, response);
        String text = SocketCodec.write(done);
        if (cost(text) > unsent.connectionLimit()) {
            done.setEntries(done.getEntries().stream().map(EntryContent::withoutLong).toList());
            text = SocketCodec.write(done);
        }
        if (cost(text) > unsent.connectionLimit()) {
            done.setEntries(null);
            text = SocketCodec.write(done);
        }
        // What the write announced comes first, also if it waits for a check of the access.
        sendHeld(client, client.held.get());
        client.sendText(text, cost(text), false);
    }

    private static SocketFrame done(final SocketFrame frame, final String circleId, final EntryResponse response) {
        checked(response);
        final SocketFrame done = reply(SocketFrameType.DONE, frame);
        done.setCircleId(circleId);
        done.setFeature(frame.getFeature());
        done.setEntries(response.getEntries());
        done.setReturnMessage(response.getReturnMessage());
        return done;
    }

    // =========================================================================
    // Access checks
    // =========================================================================

    private void checkAll() {
        for (final Client client : clients.values()) {
            if (client.identity() != null) {
                client.run(() -> check(client));
            }
        }
    }

    /**
     * Checks which Circles a connection may still read, and tells it of those it may not.
     *
     * @return False if that could not be found out, or the connection is closed
     */
    private boolean check(final Client client) {
        final byte[] token = client.token.get();

        return (token != null) && check(client, token);
    }

    private boolean check(final Client client, final byte[] token) {
        boolean succeeded = false;
        try {
            // The versions before the check: a change committed meanwhile is
            // checked again.
            final Map<String, Checked> versions = new HashMap<>();
            for (final String circleId : client.circles) {
                versions.put(circleId, versions(client, circleId));
            }
            final Set<String> readable = StatusCollector.duringAccessCheck(() -> features.readableCircles(token.clone()));
            for (final String circleId : client.circles) {
                if (readable.contains(circleId)) {
                    final Checked checked = versions.get(circleId);
                    if (checked != null) {
                        client.checked.put(circleId, checked);
                    }
                } else {
                    synchronized (presenceLock) {
                        show(client, circleId, false);
                        client.circles.remove(circleId);
                        client.checked.remove(circleId);
                    }
                    final SocketFrame left = new SocketFrame(SocketFrameType.LEFT);
                    left.setCircleId(circleId);
                    left.setReturnCode(ReturnCode.AUTHORIZATION_WARNING.getCode());
                    left.setReturnMessage("The access to the Circle has ended.");
                    client.send(left);
                }
            }
            succeeded = true;
        } catch (EDSException e) {
            if ((e.getReturnCode() == ReturnCode.AUTHENTICATION_WARNING) || (e.getReturnCode() == ReturnCode.AUTHORIZATION_WARNING)) {
                drop(client, ReturnCode.AUTHENTICATION_WARNING, e.getMessage());
            } else {
                LOGGER.warn("The socket connection {} could not be checked: {}", client.connection.id(), e.getMessage());
            }
        } catch (RuntimeException e) {
            LOGGER.warn("The socket connection {} could not be checked: {}", client.connection.id(), e.getMessage(), e);
        }

        return succeeded;
    }

    /** A run of the heartbeat: a failure is logged, as a task of a scheduled executor which throws is never run again. */
    private void heartbeatOnTime() {
        try {
            heartbeat();
        } catch (RuntimeException e) {
            LOGGER.warn("The heartbeat of the socket connections failed: {}", e.getMessage(), e);
        }
    }

    /**
     * One step of the heartbeat, every 15 seconds (the timer calls it with a fixed delay). Each authenticated
     * connection is looked at alone, and one which throws does not stop the step for the others. The time is the
     * monotonic one of {@link Heartbeat}, never the wall clock.
     */
    void heartbeat() {
        final long now = heartbeat.now();
        final boolean late = heartbeat.late(now);
        for (final Client client : clients.values()) {
            try {
                beat(client, now, late);
            } catch (RuntimeException e) {
                LOGGER.warn("The heartbeat of the socket connection {} failed: {}", client.connection.id(), e.getMessage());
            }
        }
        if (heartbeat.warnNow(now)) {
            LOGGER.warn("The stone has sent pings, and not one connection has ever answered one, since the first one {} minutes ago: "
                    + "a proxy in front of the stone may swallow the pings, which closes and reopens the sockets every 90 to 105 seconds.",
                    heartbeat.minutesSinceFirst(now));
        }
    }

    /**
     * The rule for one connection after its AUTH: one which has been quiet for the quiet time, and has no ping
     * outstanding, is sent one (when the transport takes it: a connection which does not read is not pinged); one whose ping was sent, and which has said nothing since, is closed
     * when the deadline has passed since the ping was sent, unless the stone holds frames for it which are not yet sent
     * (it is then busy reading them, and is judged at the next step after they are), or the step is late (the stone
     * was stopped, and the answers wait to be read: see {@link Heartbeat#late(long)}). Any connection which has sent no frame at all for ten minutes
     * is closed, one which does not read, or is not read from, included ({@link Heartbeat#STUCK_MILLIS}). A transport
     * which reports no time of its own, or cannot be pinged, is never closed for being quiet.
     */
    private void beat(final Client client, final long now, final boolean late) {
        if (client.identity() == null) {
            return;
        }
        final long transport = client.connection.lastHeard();
        if (transport == SocketConnection.HEARD_UNSUPPORTED) {
            return;
        }
        final long own = client.heard;
        final long heard = ((transport - own) > 0) ? transport : own;
        final long sent = client.pingSent;
        final boolean pending = (sent != 0) && ((sent - heard) > 0);
        if ((sent != 0) && !pending && !client.answered) {
            client.answered = true;
            heartbeat.answered();
        }
        if (pending) {
            judge(client, now, late, sent, heard);
        } else if (heartbeat.quiet(now, heard)) {
            pingOrClose(client, now, late, heard);
        }
    }

    /**
     * A ping is outstanding. A connection which is being sent frames (a large page to a slow reader) cannot answer before
     * it has read them, unless it has said nothing for the stuck time: frames which it does not take are then no excuse.
     */
    private void judge(final Client client, final long now, final boolean late, final long sent, final long heard) {
        final boolean overdue = heartbeat.overdue(now, sent) && (client.sentCharacters() == 0);
        if (!late && (overdue || Heartbeat.stuck(now, heard))) {
            silent(client);
        }
    }

    /**
     * The connection is quiet and has no ping outstanding: it is pinged, and if the ping could not be sent (it takes
     * nothing more, or the transport failed) and it has said nothing for the stuck time, it is closed: a peer which has
     * gone away, or does not read. A transport which cannot be pinged is never closed for being quiet.
     */
    private void pingOrClose(final Client client, final long now, final boolean late, final long heard) {
        final SocketTransportGuard.Ping ping = client.connection.ping();
        if (ping == SocketTransportGuard.Ping.SENT) {
            client.pinged(Heartbeat.stamp(now));
            heartbeat.pinged(now);
        } else if ((ping != SocketTransportGuard.Ping.UNSUPPORTED) && !late && Heartbeat.stuck(now, heard)) {
            silent(client);
        }
    }

    /** The connection did not answer the ping: closed as any other, with 1001, so that Rune reconnects (it ends the Session only on 1008). */
    private void silent(final Client client) {
        refuse(client, SocketConnection.GOING_AWAY, "No answer to the ping", "No answer from", false);
    }

    /** Pings sent so far, for the tests. */
    long pingsSent() {
        return heartbeat.sent();
    }

    /** Connections which said something after a ping, counted once each, for the tests. */
    long pingsAnswered() {
        return heartbeat.answers();
    }

    /** A run of the timer: a failure is logged, as a task of a scheduled executor which throws is never run again. */
    private void closeExpiredOnTime() {
        try {
            closeExpired();
        } catch (RuntimeException e) {
            LOGGER.warn("The connections whose Session has expired could not be closed: {}", e.getMessage(), e);
        }
    }

    /** Closes the connections whose Session has expired; the timer does so every minute. */
    void closeExpired() {
        for (final Client client : clients.values()) {
            if (expired(client)) {
                drop(client, ReturnCode.AUTHENTICATION_WARNING, SESSION_EXPIRED);
            }
        }
    }

    private boolean expired(final Client client) {
        final FeatureManager.Identity identity = client.identity();
        return (identity != null) && ((identity.sessionExpire() == null) || !LocalDateTime.now(clock).isBefore(identity.sessionExpire()));
    }

    private void drop(final Client client, final ReturnCode returnCode, final String message) {
        drop(client, null, returnCode, message);
    }

    private void drop(final Client client, final String ref, final ReturnCode returnCode, final String message) {
        drop(client, ref, returnCode, message, null);
    }

    /**
     * Closes a connection, after telling it why; the answer names a frame, if one is given, and so does the close
     * reason, if one is given.
     */
    private void drop(final Client client, final String ref, final ReturnCode returnCode, final String message,
                      final String why) {
        if (clients.remove(client.connection.id()) != null) {
            stopWaiting(client);
            leave(client);
            gone(client);
            // What waits is not sent: the ERROR frame is, and the close behind it.
            client.discardUnsent();
            client.sendForced(error(ref, returnCode, message));
            final int code = closeCode(returnCode);
            final String reason;
            if (why != null) {
                reason = why;
            } else if (code == SocketConnection.POLICY_VIOLATION) {
                reason = NOT_AUTHENTICATED;
            } else {
                reason = "The stone failed, try again later";
            }
            client.closeAfterSends(code, reason);
            forceAfterTimeout(client, code, reason);
        }
    }

    /** Closes the connection at once, gracefully, and forces its transport shut after the close timeout. */
    private void closeNow(final Client client, final int code, final String reason) {
        client.closeNow(code, reason);
        forceAfterTimeout(client, code, reason);
    }

    /**
     * After the close timeout, which is shorter before AUTH, the connection is closed (if the graceful close hasn't
     * been made) and its transport forced shut, whether or not the peer reads: a peer which doesn't read keeps the
     * graceful close waiting behind what it doesn't take.
     */
    private void forceAfterTimeout(final Client client, final int code, final String reason) {
        // Before the task is scheduled, as in closed().
        closing.add(client);
        later(() -> client.forceClose(code, reason), closeTimeout(client));
    }

    /** The grace of a connection to read why it is closed: shorter before AUTH. */
    private long closeTimeout(final Client client) {
        return (client.identity() == null) ? Math.min(PRE_AUTH_CLOSE_TIMEOUT_MILLIS, closeTimeoutMillis) : closeTimeoutMillis;
    }

    /** After the delay the transport is forced shut, on a virtual thread; a transport which is closed by then is left as it is. */
    private void abortAfterTimeout(final SocketConnection connection, final long delayMillis) {
        later(() -> Thread.ofVirtual().name(ABORT_THREAD + connection.id()).start(() -> abort(connection)), delayMillis);
    }

    /**
     * Runs the task after the delay on the timer. A timer which has been shut down rejects it; the task is then run
     * at once, as the delay can no longer be kept and a connection must not be left open for it.
     */
    private void later(final Runnable task, final long delayMillis) {
        try {
            timer.schedule(task, delayMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException _) {
            task.run();
        }
    }

    /** Forces the transport shut; it is called on a virtual thread, as the library's close waits, and never on the event loop. */
    private static void abort(final SocketConnection connection) {
        try {
            connection.abort();
        } catch (RuntimeException e) {
            LOGGER.atDebug().setCause(e).log("Aborting the socket connection {} failed.", connection.id());
        }
    }

    private void overloaded(final Client client) {
        refuse(client, SocketConnection.TRY_AGAIN_LATER, "Too much is waiting", "Too much waits for");
    }

    /**
     * Closes a connection which broke a limit, without telling it more than the
     * close reason; the line of the log names the connection and the limit
     * and never what it sent.
     */
    private void refuse(final Client client, final int code, final String reason, final String cause) {
        refuse(client, code, reason, cause, true);
    }

    private void refuse(final Client client, final int code, final String reason, final String cause,
                        final boolean warn) {
        if (clients.remove(client.connection.id()) != null) {
            stopWaiting(client);
            leave(client);
            gone(client);
            // What waits stops counting at once; the frame in the hands of the library stays until it is sent, or the transport is shut.
            client.discardUnsent();
            final String id = client.connection.id();
            if (client.identity() == null) {
                // Before AUTH anyone could fill the log with it.
                LOGGER.debug("{} the socket connection {} before its AUTH, it is closed.", cause, id);
            } else if (warn) {
                LOGGER.warn("{} the socket connection {}, it is closed.", cause, id);
            } else {
                LOGGER.debug("{} the socket connection {}, it is closed.", cause, id);
            }
            closeNow(client, code, reason);
        }
    }

    // =========================================================================
    // The connections of a Member, and what waits unsent
    // =========================================================================

    /** Takes a place of the Member for the connection, unless the Member has all it may have. */
    private boolean takePlace(final Client client, final String memberId) {
        final boolean[] taken = {false};
        places.compute(memberId, (id, now) -> {
            final int open = (now == null) ? 0 : now;
            if (open >= MAX_CONNECTIONS_PER_MEMBER) {
                return now;
            }
            taken[0] = true;
            return open + 1;
        });
        if (taken[0]) {
            client.placed.set(memberId);
        }
        return taken[0];
    }

    /** Gives back the place of the connection, if it has one: once, whichever way the connection ends. */
    private void leave(final Client client) {
        final String memberId = client.placed.getAndSet(null);
        if (memberId != null) {
            places.compute(memberId, (id, now) -> (((now == null) || (now <= 1)) ? null : (now - 1)));
        }
    }

    /**
     * Counts a frame of an authenticated connection against its Member and the stone. If the stone has no room, the
     * connections which are closed and still hold something are shut at once, and the frame is let in on what they
     * hold (up to a bound, see {@link UnsentBudget#take(String, long, long)}). If the open ones hold too much without
     * them, the open one which holds most unsent is closed to make room, unless that is the one which sends. If there is
     * still none, or the Member's share is full, the one which sends is the one which is closed (the caller).
     */
    private boolean charge(final Client client, final String memberId, final long length) {
        UnsentBudget.Take took = unsent.take(memberId, length);
        if ((took == UnsentBudget.Take.STONE_FULL) && (length <= unsent.budget())) {
            final long ending = endClosing();
            took = unsent.take(memberId, length, ending);
            final boolean openHoldTooMuch = (took == UnsentBudget.Take.STONE_FULL) && (unsent.held() - ending + length > unsent.budget());
            final Client largest = openHoldTooMuch ? largest() : null;
            if ((largest != null) && (largest != client) && (largest.sentCharacters() > client.sentCharacters())) {
                budgetFull(largest);
                took = unsent.take(memberId, length);
                if (took == UnsentBudget.Take.STONE_FULL) {
                    // What it holds is in its transport: that is shut too.
                    took = unsent.take(memberId, length, endClosing());
                }
            }
        }
        return took == UnsentBudget.Take.TAKEN;
    }

    /**
     * Ends the grace of the closed connections which hold part of the budget, as the room is needed now. It does not
     * wait, as it may run on an event loop. A connection without AUTH is left alone: its frames are not in the budget.
     *
     * @return What they held: this much comes free in a moment
     */
    private long endClosing() {
        long total = 0;
        for (final Client client : closing) {
            final long held = (client.identity() == null) ? 0 : client.sentCharacters();
            if (held > 0) {
                total += held;
                client.abort();
            }
        }
        return total;
    }

    /** The connection which holds most unsent; a snapshot, which may change as it is read. */
    private Client largest() {
        Client found = null;
        long most = 0;
        for (final Client client : clients.values()) {
            final long held = client.sentCharacters();
            if (held > most) {
                found = client;
                most = held;
            }
        }
        return found;
    }

    /** The stone's budget for what waits is full: the largest holder is closed, and said once a minute at most. */
    private void budgetFull(final Client holder) {
        refuse(holder, SocketConnection.TRY_AGAIN_LATER, "Too much is waiting",
                "The budget of what waits was full for", false);
        final long now = clock.millis();
        final long last = budgetLogged.get();
        if (((last == Long.MIN_VALUE) || (now - last >= 60_000)) && budgetLogged.compareAndSet(last, now)) {
            LOGGER.info("The unsent budget was full: a connection was closed.");
        }
    }

    /** The connection no longer waits for its AUTH: it has it, or it is gone. */
    private void stopWaiting(final Client client) {
        if (client.waiting.compareAndSet(true, false)) {
            waiting.release(client.connection.source(), client.connection.id());
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** The Circle of a frame, which the connection must have joined. */
    private static String joined(final Client client, final SocketFrame frame) {
        final String circleId = checkId(frame.getCircleId(), Constants.FIELD_CIRCLE_ID);
        if (!client.circles.contains(circleId)) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "Join the Circle first.");
        }
        return circleId;
    }

    private static String feature(final SocketFrame frame) {
        if (!FeatureDeclaration.isName(frame.getFeature())) {
            throw new EDSException(ReturnCode.VERIFICATION_WARNING, "The field 'feature' must name a feature.");
        }
        return frame.getFeature();
    }

    /** A response of the bean which failed becomes the failure of the frame. */
    private static <R extends EDSResponse> R checked(final R response) {
        if (!response.isOk()) {
            throw new EDSException(ReturnCode.findReturnCode(response.getReturnCode()), response.getReturnMessage());
        }
        return response;
    }

    private static SocketFrame reply(final SocketFrameType type, final SocketFrame request) {
        final SocketFrame frame = new SocketFrame(type);
        frame.setRef(request.getRef());
        return frame;
    }

    private static SocketFrame error(final String ref, final ReturnCode returnCode, final String message) {
        final SocketFrame frame = new SocketFrame(SocketFrameType.ERROR);
        frame.setRef(ref);
        frame.setReturnCode(returnCode.getCode());
        frame.setReturnMessage(message);
        return frame;
    }

    private static String checkId(final String id, final String field) {
        if ((id == null) || !Constants.ID_PATTERN.matcher(id).matches()) {
            throw new EDSException(ReturnCode.VERIFICATION_WARNING, "The field '" + field + "' must be a valid ID.");
        }
        return id;
    }

    private static byte[] decode(final String token) {
        if ((token == null) || token.isBlank()) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "The AUTH frame has no token.");
        }
        final String value = token.trim();
        // The two alphabets differ only in '+' and '/' against '-' and '_';
        // each decoder refuses the characters of the other.
        final boolean urlSafe = (value.indexOf('-') >= 0) || (value.indexOf('_') >= 0);
        try {
            return (urlSafe ? Base64.getUrlDecoder() : Base64.getDecoder()).decode(value);
        } catch (IllegalArgumentException e) {
            throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "The token is not Base64.", e);
        }
    }

    // =========================================================================
    // A connection, with what waits for it
    // =========================================================================

    /**
     * One connection. Frames are handled by one thread and sent by another,
     * so a peer which doesn't read holds up neither the handling of its
     * frames nor anyone else.
     */
    private static final class Client {

        private final SocketConnection connection;
        private final Consumer<Client> overloaded;
        private final SerialExecutor handler;
        private final ThreadPoolExecutor sender;
        private final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        private final Backlog received = new Backlog();
        private final Backlog sent = new Backlog();
        private final SocketHub hub;
        /** The Member whose place the connection holds, if it holds one. */
        private final AtomicReference<String> placed = new AtomicReference<>();
        private final AtomicBoolean reported = new AtomicBoolean(false);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        /** The transport was forced shut (or is being): once. */
        private final AtomicBoolean aborted = new AtomicBoolean(false);
        private final Set<String> circles = ConcurrentHashMap.newKeySet();
        /** The Circles in which the connection is shown: joined, and not unseen. */
        private final Set<String> shown = ConcurrentHashMap.newKeySet();
        private final Map<String, Long> signalled = new ConcurrentHashMap<>();
        /** The access versions each joined Circle was last checked against. */
        private final Map<String, Checked> checked = new ConcurrentHashMap<>();
        /**
         * The access version of the connection's Member, kept with the
         * connection, so nothing is kept for a Member without one: raised by
         * a change of that Member.
         */
        private final AtomicLong access = new AtomicLong(0);
        /** What is told to the connection behind a check of its access, not yet sent. */
        private final AtomicInteger held = new AtomicInteger(0);
        /** The announcements which wait for a check of the access, in their order: each is sent, or dropped, by the thread which handles the frames. */
        private final Queue<Held> heldTexts = new ConcurrentLinkedQueue<>();
        /** Whether the connection still waits for its AUTH. */
        private final AtomicBoolean waiting = new AtomicBoolean(true);
        /** A whole message of the connection has arrived: the stone owes it an answer. */
        private volatile boolean framed;
        /** An answer in parts was left without its end: nothing can be sent behind it. */
        private volatile boolean cut;
        private final Budget signals;
        private final Budget signalFrames;
        private final Budget entries;
        private final AtomicReference<byte[]> token = new AtomicReference<>();
        private final AtomicReference<FeatureManager.Identity> identity = new AtomicReference<>();
        /** When a frame last came on the connection, in the nanoseconds of the {@link Heartbeat}; set when it opens. */
        private volatile long heard;
        /** When the last ping was actually sent, in the same nanoseconds, or 0 if none was. */
        private volatile long pingSent;

        private void pinged(final long stamp) {
            this.pingSent = stamp;
        }
        /** Whether the connection has said something since a ping: counted once, see {@link Heartbeat#answered()}. */
        private boolean answered = false;

        private Client(final SocketHub hub, final SocketConnection connection, final Consumer<Client> overloaded,
                       final Executor work, final Clock clock) {
            this.hub = hub;
            this.heard = hub.heartbeat.now();
            this.connection = connection;
            this.overloaded = overloaded;
            this.signals = new Budget(SIGNAL_BURST, SIGNAL_RATE, clock);
            this.signalFrames = new Budget(SIGNAL_FRAME_BURST, SIGNAL_FRAME_RATE, clock);
            this.entries = new Budget(ENTRY_BURST, ENTRY_RATE, clock);
            this.handler = new SerialExecutor(work);
            this.sender = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, queue,
                    Thread.ofVirtual().name("eds-socket-send-" + connection.id()).factory());
        }

        private void heard() {
            heard = hub.heartbeat.now();
        }

        /** A copy of the Session token, as each request clears the one it is given. */
        private byte[] token() {
            final byte[] secret = token.get();
            if (secret == null) {
                throw new EDSException(ReturnCode.AUTHENTICATION_WARNING, "The connection is closed.");
            }
            return secret.clone();
        }

        /** Who the connection is authenticated as, or null before the AUTH frame. */
        private FeatureManager.Identity identity() {
            return identity.get();
        }

        private void receive(final String text, final Runnable task) {
            final int length = text.length();
            // Before AUTH only a little may wait: the AUTH frame is small.
            final long limit = (identity() == null) ? MAX_PENDING_RECEIVED_BEFORE_AUTH : MAX_PENDING_RECEIVED;
            if (!received.add(length, limit)) {
                overflow();
            } else if (!execute(handler, received.counted(length, task))) {
                received.remove(length);
            }
        }

        private boolean run(final Runnable task) {
            return execute(handler, task);
        }

        private void send(final SocketFrame frame) {
            final String text = SocketCodec.write(frame);
            sendText(text, cost(text), false);
        }

        /**
         * Queues an answer with large content as its entries, whose texts are there already: its JSON is only made as it is sent, in
         * parts. The contents cost one byte for each character, so they count once, whatever is in the names.
         */
        private void sendPage(final SocketFrame frame) {
            enqueue(pageCharacters(frame.getEntries()), false, () -> transmitPage(frame));
        }

        /** Sends a frame whatever the budget says: what tells a connection why it is closed. */
        private void sendForced(final SocketFrame frame) {
            final String text = SocketCodec.write(frame);
            sendText(text, cost(text), true);
        }

        private void sendText(final String text, final long cost, final boolean forced) {
            enqueue(cost, forced, () -> transmit(text));
        }

        private void enqueue(final long length, final boolean forced, final Runnable task) {
            final Counted frame = count(length, forced, task);
            if (frame != null) {
                queue(frame);
            }
        }

        /**
         * Counts a frame as waiting to be sent. The frame of an authenticated connection is counted against its Member and the
         * stone too. It is given back once, by the {@link Counted} which carries it: the caller queues it, or discards it.
         *
         * @return The frame, or null if a limit is passed, and the connection is closed for it
         */
        private Counted count(final long length, final boolean forced, final Runnable task) {
            final FeatureManager.Identity who = identity();
            final String memberId = (who == null) ? null : who.memberId();
            Counted frame = null;
            if (!sent.add(length, hub.unsent.connectionLimit())) {
                overflow();
            } else if (!charge(memberId, length, forced)) {
                sent.remove(length);
                overflow();
            } else {
                frame = new Counted(length, memberId, task);
            }

            return frame;
        }

        private void queue(final Counted frame) {
            if (!execute(sender, frame)) {
                frame.discard();
            }
        }

        /** Counts a frame against the Member and the stone; before AUTH there is no Member, and nothing to count. */
        private boolean charge(final String memberId, final long length, final boolean forced) {
            if (forced && (memberId != null)) {
                hub.unsent.force(memberId, length);
            }
            return forced || (memberId == null) || hub.charge(this, memberId, length);
        }

        /** What this connection holds unsent: queued, or in the hands of the library. */
        private long sentCharacters() {
            return sent.characters.get();
        }

        /** The frames which have not started, and those which wait for a check, are discarded, and given back. */
        private void discardUnsent() {
            final List<Runnable> pending = new ArrayList<>();
            queue.drainTo(pending);
            pending.forEach(Client::discard);
            discardHeld();
        }

        /** Whoever takes an announcement out of the queue discards it, or has it sent, so each is given back once. */
        private void discardHeld() {
            Held next = heldTexts.poll();
            while (next != null) {
                next.frame().discard();
                held.decrementAndGet();
                next = heldTexts.poll();
            }
        }

        private static void discard(final Runnable task) {
            if (task instanceof Counted frame) {
                frame.discard();
            }
        }

        /** A frame which waits to be sent, counted in the backlog of its connection, and, if it has one, its Member. */
        private final class Counted implements Runnable {

            private final long length;
            private final String memberId;
            private final Runnable task;

            private Counted(final long length, final String memberId, final Runnable task) {
                this.length = length;
                this.memberId = memberId;
                this.task = task;
            }

            @Override
            public void run() {
                try {
                    task.run();
                } finally {
                    discard();
                }
            }

            /**
             * Gives back what the frame counted: whoever takes it out of the queue, or runs it, does so once. The budget
             * first: what it counts for a connection which is being shut is always seen there too, see charge().
             */
            private void discard() {
                if (memberId != null) {
                    hub.unsent.give(memberId, length);
                }
                sent.remove(length);
            }
        }

        private void transmit(final String text) {
            try {
                // Nothing is sent behind the Close frame: a frame which the sender took as the connection was closed is dropped.
                if (!isEnding()) {
                    connection.send(text);
                }
            } catch (IOException | RuntimeException e) {
                // The client is gone, or going.
                LOGGER.atDebug().setCause(e).log("Sending to the socket connection {} failed.", connection.id());
            }
        }

        /**
         * Sends an answer in parts, as one task: a text of another task between two parts would be refused by the library. If the
         * connection is closed meanwhile the rest is left out, and the Close frame, which may still wait in the transport, reaches
         * the client. After any other failure the message can't be ended and nothing can be sent behind it, so the transport is shut.
         */
        private void transmitPage(final SocketFrame frame) {
            boolean whole = false;
            // The end of the message is written by finish() only, never by the close.
            try (PartWriter parts = new PartWriter(this::sendPart)) {
                SocketCodec.write(frame, parts);
                parts.finish();
                whole = true;
            } catch (IOException | RuntimeException e) {
                LOGGER.atDebug().setCause(e).log("Sending an answer in parts to the socket connection {} failed.", connection.id());
            } finally {
                if (!whole && !isEnding()) {
                    // First: the transport is shut on another thread, and the next frame may have its turn before.
                    cut = true;
                    abort();
                }
            }
        }

        private void sendPart(final String part, final boolean last) throws IOException {
            if (isEnding()) {
                throw new IOException("The connection is closed.");
            }
            connection.send(part, last);
        }

        private boolean isEnding() {
            return cut || closed.get() || sender.isShutdown();
        }

        private boolean execute(final Executor executor, final Runnable task) {
            try {
                executor.execute(task);
                return true;
            } catch (RejectedExecutionException _) {
                LOGGER.debug("The socket connection {} is closed.", connection.id());
                return false;
            }
        }

        private void overflow() {
            if (reported.compareAndSet(false, true)) {
                overloaded.accept(this);
            }
        }

        private void closeAfterSends(final int code, final String reason) {
            execute(sender, () -> close(code, reason));
        }

        private void closeNow(final int code, final String reason) {
            if (!closed.get()) {
                Thread.ofVirtual().name("eds-socket-close-" + connection.id()).start(() -> close(code, reason));
            }
        }

        /** The graceful close, if it hasn't been made, then the transport is forced shut: on a virtual thread of its own. */
        private void forceClose(final int code, final String reason) {
            Thread.ofVirtual().name(ABORT_THREAD + connection.id()).start(() -> {
                try {
                    close(code, reason);
                } catch (RuntimeException e) {
                    LOGGER.atDebug().setCause(e).log("Closing the socket connection {} failed.", connection.id());
                } finally {
                    // Whatever the graceful close did, the transport is forced shut and nothing of the connection is kept.
                    shut();
                }
            });
        }

        /** The transport is forced shut without a graceful close, if it isn't yet: on a virtual thread of its own. */
        private void abort() {
            if (!aborted.get() || sender.isTerminated()) {
                Thread.ofVirtual().name(ABORT_THREAD + connection.id()).start(this::shut);
            }
        }

        /** Once: the transport is forced shut, which ends the send under way; only then does nothing of the connection count any more. */
        private void shut() {
            if (aborted.compareAndSet(false, true)) {
                SocketHub.abort(connection);
                stop();
                // Until the send has ended its frame is counted, and the connection is one of those which are being shut.
                sender.close();
                hub.closing.remove(this);
            } else if (sender.isTerminated()) {
                // It was shut before the hub was told that it is closed, and was added since.
                hub.closing.remove(this);
            }
        }

        private void close(final int code, final String reason) {
            if (closed.compareAndSet(false, true)) {
                connection.close(code, reason);
                dispose();
            }
        }

        private void dispose() {
            final byte[] secret = token.getAndSet(null);
            if (secret != null) {
                Arrays.fill(secret, (byte) 0);
            }
            circles.clear();
            // Where it is shown stays, until it is told that it went: a page which fails shuts the transport first.
            checked.clear();
            handler.shutdown();
            // The send under way is not interrupted: that would end the wait for the frame, and leave the frame in the
            // transport. It ends, and gives back what it counted, when the frame is sent or the transport is shut.
            sender.shutdown();
            discardUnsent();
        }

        /** The end of a connection whose transport is shut, or of the stone: a send which has not ended by now is interrupted. */
        private void stop() {
            dispose();
            sender.shutdownNow().forEach(Client::discard);
        }
    }

    /** What waits for a connection in one direction, counted in frames and characters. */
    private static final class Backlog {

        private final AtomicInteger frames = new AtomicInteger(0);
        private final AtomicLong characters = new AtomicLong(0);

        /** Adds a frame, unless the frames or the characters would pass their limit. */
        private boolean add(final long length, final long maxCharacters) {
            if (frames.incrementAndGet() > MAX_PENDING_FRAMES) {
                frames.decrementAndGet();
                return false;
            }
            if (characters.addAndGet(length) > maxCharacters) {
                remove(length);
                return false;
            }
            return true;
        }

        private void remove(final long length) {
            frames.decrementAndGet();
            characters.addAndGet(-length);
        }

        private Runnable counted(final int length, final Runnable task) {
            return () -> {
                try {
                    task.run();
                } finally {
                    remove(length);
                }
            };
        }
    }

    /**
     * A budget which is spent and comes back over time: at most its burst
     * at once, refilled at its rate a second (a token bucket).
     */
    private static final class Budget {

        private final long burst;
        private final long rate;
        private final Clock clock;
        private double left;
        private long last;

        private Budget(final long burst, final long rate, final Clock clock) {
            this.burst = burst;
            this.rate = rate;
            this.clock = clock;
            this.left = (double) burst;
            this.last = clock.millis();
        }

        /** Takes the amount, if that much is left. */
        private synchronized boolean take(final long amount) {
            final long now = clock.millis();
            left = Math.min((double) burst, left + ((double) Math.max(0, now - last) * rate / 1000.0));
            last = now;
            if ((double) amount > left) {
                return false;
            }
            left -= (double) amount;
            return true;
        }
    }

    /**
     * Runs the tasks of one connection one after the other, in order, on a
     * shared Executor: a frame is handled after those before it. One task
     * runs at a time, and then the turn goes back to the Executor, so a busy
     * connection holds no thread of the pool for itself.
     */
    private static final class SerialExecutor implements Executor {

        private final Executor pool;
        private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean scheduled = new AtomicBoolean(false);
        private final AtomicBoolean shutdown = new AtomicBoolean(false);

        private SerialExecutor(final Executor pool) {
            this.pool = pool;
        }

        @Override
        public void execute(final Runnable task) {
            if (shutdown.get()) {
                throw new RejectedExecutionException("The connection is closed.");
            }
            tasks.add(task);
            schedule();
        }

        /** No new tasks; those waiting still run. */
        private void shutdown() {
            shutdown.set(true);
        }

        private void schedule() {
            if (!tasks.isEmpty() && scheduled.compareAndSet(false, true)) {
                try {
                    pool.execute(this::runNext);
                } catch (RejectedExecutionException e) {
                    // The pool is gone, as the stone stops.
                    LOGGER.debug("The tasks of a socket connection are not run.", e);
                    scheduled.set(false);
                    tasks.clear();
                }
            }
        }

        private void runNext() {
            try {
                final Runnable task = tasks.poll();
                if (task != null) {
                    task.run();
                }
            } finally {
                scheduled.set(false);
                schedule();
            }
        }
    }
}
