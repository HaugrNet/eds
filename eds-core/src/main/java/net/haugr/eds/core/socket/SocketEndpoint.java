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

import jakarta.enterprise.inject.spi.CDI;
import jakarta.websocket.CloseReason;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.socket.SocketTransportGuard.Ping;
import net.haugr.eds.core.source.RequestSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The WebSocket of the stone (RUNTIME.md, "The socket"), {@code /api/v1/socket}, e.g.
 * {@code ws://localhost:8080/api/v1/socket}. It sits beside the REST API,
 * not below its application path, so its path names the API root itself.
 * Frames are JSON text frames, see
 * {@link net.haugr.eds.api.dtos.SocketFrame}. The connection is
 * authenticated by its first frame, AUTH with the Session token, as
 * browsers can't add an Authorization header to a WebSocket; a cross-site
 * page therefore can't use a browser's connection without the token, so the
 * Origin isn't checked.</p>
 *
 * <p>A message is a whole of one frame or of several, and its size is
 * bounded here: the library bounds one frame
 * ({@code quarkus.websocket.max-frame-size}) and nothing else (its
 * {@code maxMessageSize} and {@code setMaxTextMessageBufferSize} are only
 * stored, never read), so the message method takes the message as the
 * fragments arrive and counts their characters. It runs on the event loop of
 * its connection, one fragment after the other, and one endpoint object
 * serves one connection.</p>
 *
 * <p>That the methods run on the event loop is a fact of the setting
 * {@code quarkus.websocket.dispatch-to-worker}, which is false by default and which the stone does not change: with
 * it true they would run on a worker. The heartbeat does not depend on it, as the time of the last frame of a
 * connection is stamped by the transport guard in front of the endpoint, and no pong is handled here.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ServerEndpoint(Constants.WS_SOCKET)
public class SocketEndpoint {

    private static final Logger LOGGER = LoggerFactory.getLogger(SocketEndpoint.class);

    /**
     * Largest frame, in bytes: the value of {@code quarkus.websocket.max-frame-size}
     * (the library's decoder refuses a longer frame with 1009). It is also the
     * most characters of one message, see {@link SocketHub#MAX_MESSAGE_CHARACTERS}.
     * An entry whose content doesn't fit, Base64 and all, is written with the
     * resource API.
     */
    static final int MAX_FRAME_BYTES = 256 * 1024;

    /** What the runtime does about the transport (see {@link SocketTransportGuard}); loaded once, as the providers do not change. */
    private static final List<SocketTransportGuard> GUARDS = guards();

    private SocketHub hub = null;
    /** The fragments of the message which is under way, or null when none is. */
    private StringBuilder partial = null;
    /**
     * The connection was closed because a message was too big. The hub closes
     * on another thread, so fragments may still arrive before the library sees
     * the connection as closed: they are dropped here, so the refusal is made once
     * and nothing more is kept.
     */
    private boolean refused = false;

    /** The providers, each of which is loaded alone: one which can't be is warned of and left out, the endpoint stays usable. */
    private static List<SocketTransportGuard> guards() {
        final List<SocketTransportGuard> found = new ArrayList<>();
        final Iterator<SocketTransportGuard> providers = ServiceLoader.load(SocketTransportGuard.class, SocketTransportGuard.class.getClassLoader()).iterator();
        while (true) {
            try {
                if (!providers.hasNext()) {
                    return List.copyOf(found);
                }
                found.add(providers.next());
            } catch (ServiceConfigurationError | LinkageError e) {
                LOGGER.warn("A transport guard could not be loaded and is left out: {}", e.getMessage());
            }
        }
    }

    @OnOpen
    public void open(final Session session) {
        GUARDS.forEach(guard -> guard.protect(session));
        hub().open(new SessionConnection(session));
    }

    /**
     * One fragment of a text message; {@code last} is true for the final one.
     * The characters of the fragments are counted against the limit of the
     * connection (the hub gives it: little before AUTH, more after), and a
     * message over it closes the connection with 1009. The count is of the
     * message, so it starts again at the next one. The limit in force at each
     * fragment is applied to the running sum of the message: one which is begun
     * before the stone has handled the AUTH and ends after it is judged by the
     * larger limit at its end (but a fragment which takes the sum over the small
     * limit while no identity exists is refused).
     *
     * @param session The session
     * @param text The fragment
     * @param last True if the message ends with this fragment
     */
    @OnMessage
    public void message(final Session session, final String text, final boolean last) {
        if (refused) {
            return;
        }
        final String id = session.getId();
        final long length = ((partial == null) ? 0 : partial.length()) + (long) text.length();
        final long limit = hub().messageLimit(id);
        if (length > limit) {
            refused = true;
            partial = null;
            hub().tooBig(id);
        } else if (last && (partial == null)) {
            // The usual case, a message of one frame: no copy.
            hub().receive(id, text);
        } else {
            if (partial == null) {
                // Room to grow, but never for more than the message may have.
                partial = new StringBuilder((int) Math.min(text.length() * 2L, limit));
            }
            partial.append(text);
            if (last) {
                final String whole = partial.toString();
                partial = null;
                hub().receive(id, whole);
            }
        }
    }

    @OnClose
    public void close(final Session session) {
        // The library may run this on another thread than message(): the race is benign, as the field is only
        // cleared here and a stale value is garbage with the endpoint, which belongs to this connection.
        partial = null;
        hub().closed(session.getId());
    }

    @OnError
    public void error(final Session session, final Throwable cause) {
        LOGGER.debug("Socket connection {} failed: {}", session.getId(), cause.getMessage());
        partial = null;
        hub().failed(session.getId());
    }

    private SocketHub hub() {
        if (hub == null) {
            hub = CDI.current().select(SocketHub.class).get();
        }
        return hub;
    }

    /** Whether the warning that the library has no forced close was given: once for the process, not for each connection. */
    static final AtomicBoolean NO_FORCE_CLOSE_WARNED = new AtomicBoolean(false);

    record SessionConnection(Session session) implements SocketConnection {

        private static final String UNDERTOW_SESSION = "io.undertow.websockets.UndertowSession";

        @Override
        public String id() {
            return session.getId();
        }

        @Override
        public String source() {
            final List<String> source = session.getRequestParameterMap().get(RequestSource.PARAMETER);

            return ((source != null) && !source.isEmpty()) ? source.getFirst() : null;
        }

        @Override
        public void send(final String text) throws IOException {
            if (session.isOpen()) {
                session.getBasicRemote().sendText(text);
            }
        }

        @Override
        public void send(final String part, final boolean last) throws IOException {
            if (session.isOpen()) {
                session.getBasicRemote().sendText(part, last);
            }
        }

        @Override
        public void close(final int code, final String reason) {
            try {
                if (session.isOpen()) {
                    session.close(new CloseReason(CloseReason.CloseCodes.getCloseCode(code), reason));
                }
            } catch (IOException e) {
                LOGGER.debug("Closing socket connection {} failed: {}", session.getId(), e.getMessage());
            }
        }

        /** The first guard which can say (a guard which cannot says UNSUPPORTED); none can, e.g. for a session of the tests. */
        @Override
        public Ping ping() {
            for (final SocketTransportGuard guard : GUARDS) {
                final Ping result = guard.ping(session);
                if (result != Ping.UNSUPPORTED) {
                    return result;
                }
            }
            return Ping.UNSUPPORTED;
        }

        @Override
        public long lastHeard() {
            for (final SocketTransportGuard guard : GUARDS) {
                final long heard = guard.lastHeard(session);
                if (heard != HEARD_UNSUPPORTED) {
                    return heard;
                }
            }
            return HEARD_UNSUPPORTED;
        }

        /**
         * The library's own forced close of the channel, {@code UndertowSession.forceClose()}: it is not in the
         * Jakarta API, and eds-core has no dependency on the library, so it is found by name. Any other session
         * (a test's) is closed as usual.
         */
        @Override
        public void abort() {
            abort(UNDERTOW_SESSION);
        }

        /** The class of the library's session is a parameter for the tests. */
        void abort(final String libraryClass) {
            try {
                if (libraryClass.equals(session.getClass().getName())) {
                    GUARDS.forEach(guard -> guard.hasten(session));
                    forceClose();
                } else {
                    session.close();
                }
            } catch (IOException | ReflectiveOperationException | RuntimeException e) {
                LOGGER.debug("Aborting socket connection {} failed: {}", session.getId(), e.getMessage());
            }
        }

        private void forceClose() throws ReflectiveOperationException, IOException {
            try {
                session.getClass().getMethod("forceClose").invoke(session);
            } catch (NoSuchMethodException _) {
                // A version of the library without it: the stone is back to the graceful close, which a client which doesn't read can hold.
                if (NO_FORCE_CLOSE_WARNED.compareAndSet(false, true)) {
                    LOGGER.warn("The WebSocket library has no forceClose(): a client which does not read is closed gracefully only, and can keep its connection.");
                }
                session.close();
            }
        }
    }
}
