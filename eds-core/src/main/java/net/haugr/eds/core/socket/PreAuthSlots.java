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

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * <p>The places for the connections which wait for their AUTH, the only
 * thing which anybody may hold without a Session. There are {@code total} of
 * them, and a source (the address the connection comes from) holds at most
 * {@code perSource}: so one source cannot fill them. If they are all taken,
 * a new connection takes the place of the oldest waiting connection of the
 * source which holds most, if that source holds more than the newcomer's
 * would; otherwise, when no source holds more (many sources with a place
 * each, as from a range of addresses), it takes the place of the oldest
 * waiting connection of all, of another source. The connection which lost
 * its place is closed. So neither one source which fills the places nor
 * many sources which hold one each can keep a real user out: a real client
 * sends its AUTH a moment after it connects, while the places would have to
 * be taken anew faster than that to push it out; a connection is refused
 * only when its own source holds its share already. Connections without a
 * source (the stone without the HTTP layer's filter) count in the total
 * only, and are never taken from.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PreAuthSlots {

    /** The answer of {@link #admit}: whether the connection may wait, and the connection which lost its place for it, or null. */
    record Admission(boolean admitted, String evicted) {
    }

    private static final Admission REFUSED = new Admission(false, null);
    private static final String NO_SOURCE = "";

    private final int total;
    private final int perSource;
    private final Object lock = new Object();
    // The connections of each source, the oldest first.
    private final Map<String, Set<String>> bySource = new HashMap<>();
    // Every connection with a source, by its ID, the oldest first.
    private final Map<String, String> oldestFirst = new LinkedHashMap<>();
    private int count = 0;

    PreAuthSlots(final int total, final int perSource) {
        this.total = total;
        this.perSource = perSource;
    }

    /**
     * Asks for a place for a connection.
     *
     * @param source The source of the connection, or null
     * @param id     The ID of the connection
     * @return Whether it may wait for its AUTH, and which connection to close for it, if any
     */
    Admission admit(final String source, final String id) {
        final String key = (source != null) ? source : NO_SOURCE;
        synchronized (lock) {
            final int mine = bySource.getOrDefault(key, Set.of()).size();
            if (!key.isEmpty() && (mine >= perSource)) {
                return REFUSED;
            }
            String evicted = null;
            if (count >= total) {
                evicted = evict(key, mine);
                if (evicted == null) {
                    return REFUSED;
                }
            }
            bySource.computeIfAbsent(key, _ -> new LinkedHashSet<>()).add(id);
            if (!key.isEmpty()) {
                oldestFirst.put(id, key);
            }
            count++;

            return new Admission(true, evicted);
        }
    }

    /**
     * Frees a place for a connection of the source, which holds the given
     * number: the oldest of the source which holds most, if it holds more
     * than this one would; else the oldest of all of another source.
     * Called with the lock held.
     *
     * @return The ID of the connection which lost its place, or null if none may
     */
    private String evict(final String key, final int mine) {
        final String fullest = fullest();
        if (fullest == null) {
            return null;
        }
        if (bySource.get(fullest).size() > mine + 1) {
            return removeOldest(fullest);
        }
        final Iterator<Map.Entry<String, String>> oldest = oldestFirst.entrySet().iterator();
        while (oldest.hasNext()) {
            final Map.Entry<String, String> entry = oldest.next();
            if (!entry.getValue().equals(key)) {
                final String id = entry.getKey();
                release(entry.getValue(), id);
                return id;
            }
        }

        return null;
    }

    /** The source which holds most places, null if none holds any which may be taken. */
    private String fullest() {
        String fullest = null;
        int most = 0;
        for (final Map.Entry<String, Set<String>> entry : bySource.entrySet()) {
            if (!entry.getKey().isEmpty() && (entry.getValue().size() > most)) {
                fullest = entry.getKey();
                most = entry.getValue().size();
            }
        }

        return fullest;
    }

    private String removeOldest(final String key) {
        final Set<String> ids = bySource.get(key);
        final String oldest = ids.iterator().next();
        release(key, oldest);

        return oldest;
    }

    /**
     * Gives the place of a connection back; nothing happens if it has none
     * (it was taken from, or it was given back before).
     *
     * @param source The source of the connection, or null
     * @param id     The ID of the connection
     */
    void release(final String source, final String id) {
        final String key = (source != null) ? source : NO_SOURCE;
        synchronized (lock) {
            final Set<String> ids = bySource.get(key);
            if ((ids != null) && ids.remove(id)) {
                oldestFirst.remove(id);
                count--;
                if (ids.isEmpty()) {
                    bySource.remove(key);
                }
            }
        }
    }

    /**
     * Whether a connection holds a place: not if it was never given one, gave it back, or lost it to another.
     *
     * @param source The source of the connection, or null
     * @param id     The ID of the connection
     * @return Whether the place is still held
     */
    boolean holds(final String source, final String id) {
        final String key = (source != null) ? source : NO_SOURCE;
        synchronized (lock) {
            final Set<String> ids = bySource.get(key);
            return (ids != null) && ids.contains(id);
        }
    }

    /**
     * How many places are taken.
     *
     * @return Connections which wait for their AUTH
     */
    int count() {
        synchronized (lock) {
            return count;
        }
    }
}
