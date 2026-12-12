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

/**
 * <p>What a stone holds unsent (R9-HTTP-5), for the tests of the stone in the
 * module of the runtime: the counts of the hub are package private, and this
 * class, in the package of the hub, is the one place which reads them.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class UnsentProbe {

    private UnsentProbe() {
    }

    /** What all connections of the hub hold unsent. */
    public static long held(final SocketHub hub) {
        return hub.unsentHeld();
    }

    /** What the connections of the Member hold unsent. */
    public static long heldBy(final SocketHub hub, final String memberId) {
        return hub.unsentOf(memberId);
    }

    /** The places of the Member which are taken. */
    public static int places(final SocketHub hub, final String memberId) {
        return hub.placesTaken(memberId);
    }

    /** The budget of a stone with the heap it has now, and the share of a Member. */
    public static long[] budgetAndShare() {
        final UnsentBudget budget = UnsentBudget.forHeap(Runtime.getRuntime().maxMemory());
        return new long[] {budget.budget(), budget.share()};
    }
}
