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
package net.haugr.eds.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.haugr.eds.core.model.DueObject;

/**
 * <p>The Data Objects whose sanity check could not be completed, the one
 * which was tried longest ago first, each with whether it raises the alarm of
 * the health check. A run leaves them out when it goes through what is due, so
 * they don't hold up the ones behind them, and tries them after that.</p>
 *
 * <p>There is room for a number of them. While there are more, a run begins
 * behind the Data Object which the one before it tried last, as those which
 * found no room would else stand at the front of every run.</p>
 *
 * <p>It is used by one run at a time, and is forgotten when the stone stops:
 * the next run finds again what is still due.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UncheckableObjects {

    private final Map<Long, Boolean> remembered = new LinkedHashMap<>();
    private final int room;
    private boolean more = false;
    private DueObject place = DueObject.FRONT;
    /** Whether the present run can say that there are no more: it began with room and at the front, and has kept every failure so far. */
    private boolean seesAll = false;

    /** @param room How many are remembered at most */
    UncheckableObjects(final int room) {
        this.room = room;
    }

    /** @return The ids which are remembered now, for the second part of the run */
    List<Long> runBegins() {
        if (!more) {
            place = DueObject.FRONT;
        }
        seesAll = (remembered.size() < room) && place.equals(DueObject.FRONT);

        return List.copyOf(remembered.keySet());
    }

    /** Behind which Data Object the run goes through what is due. */
    DueObject place() {
        return place;
    }

    boolean holds(final Long id) {
        return remembered.containsKey(id);
    }

    /** Noted before the check, so a run which it ends doesn't lead the next one to the same Data Object. */
    void tries(final DueObject due) {
        place = due;
    }

    /** @param toTheEnd Whether the run came to the end of what is due, and did not stop before it */
    void dueEnded(final boolean toTheEnd) {
        if (toTheEnd) {
            place = DueObject.FRONT;
        } else {
            seesAll = false;
        }
    }

    /** The run has ended, and not by an exception. */
    void runEnded() {
        if (seesAll) {
            more = false;
        }
    }

    /** @return Whether the Data Object was remembered; it is not any longer, as it is tried now */
    boolean forget(final Long id) {
        return remembered.remove(id) != null;
    }

    /** Remembers the Data Object behind the others, if there is room. It always raises the alarm while there are more than are remembered. */
    void remember(final Long id, final boolean alarm) {
        if (remembered.size() < room) {
            remembered.put(id, alarm || more);
        } else {
            more = true;
            seesAll = false;
        }
    }

    long alarms() {
        return remembered.values().stream().filter(Boolean::booleanValue).count();
    }

    boolean hasMore() {
        return more;
    }
}
