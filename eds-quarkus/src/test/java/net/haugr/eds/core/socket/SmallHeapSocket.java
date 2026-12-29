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

import java.time.Clock;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.core.FeatureBean;
import net.haugr.eds.core.peers.Peers;

/**
 * <p>A connection to a hub of its own, which holds as little as that of a stone
 * with a heap of 128 MiB: the bean behind it is the one of the running stone,
 * with its transactions.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class SmallHeapSocket implements SocketConnection, AutoCloseable {

    private static final long HEAP = 128L * 1024 * 1024;

    private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
    private final SocketHub hub;

    public SmallHeapSocket(final FeatureBean features) {
        hub = new SocketHub(features, 5000, Clock.systemUTC(), 60_000, null, new Peers(), UnsentBudget.forHeap(HEAP));
        hub.open(this);
    }

    /** Sends a frame, and gives the next one which comes, or null if none does. */
    public String ask(final String frame) throws InterruptedException {
        hub.receive(id(), frame);

        return frames.poll(30, TimeUnit.SECONDS);
    }

    @Override
    public String id() {
        return "small-heap";
    }

    @Override
    public void send(final String text) {
        frames.add(text);
    }

    @Override
    public void send(final String part, final boolean last) {
        frames.add(part);
    }

    @Override
    public void close(final int code, final String reason) {
        frames.add("closed: " + code);
    }

    @Override
    public void abort() {
        frames.add("aborted");
    }

    @Override
    public void close() {
        hub.shutdown();
    }
}
