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
package net.haugr.eds.quarkus;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.haugr.eds.core.socket.SocketHub;

/**
 * <p>What a stone holds unsent, for the tests of the stone in the
 * module of the runtime: the counts of the hub are package private, and this
 * class reads them by a lookup of the hub's own class, so it is in a package of its
 * own module and the package of the hub is not split between two modules.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class UnsentProbe {

    private static final String SOCKET_PACKAGE = "net.haugr.eds.core.socket.";
    private static final MethodHandle HELD;
    private static final MethodHandle HELD_BY;
    private static final MethodHandle PLACES;
    private static final MethodHandle FOR_HEAP;
    private static final MethodHandle BUDGET;
    private static final MethodHandle SHARE;

    static {
        try {
            final MethodHandles.Lookup hub = MethodHandles.privateLookupIn(SocketHub.class, MethodHandles.lookup());
            HELD = hub.findVirtual(SocketHub.class, "unsentHeld", MethodType.methodType(long.class));
            HELD_BY = hub.findVirtual(SocketHub.class, "unsentOf", MethodType.methodType(long.class, String.class));
            PLACES = hub.findVirtual(SocketHub.class, "placesTaken", MethodType.methodType(int.class, String.class));
            final Class<?> budget = Class.forName(SOCKET_PACKAGE + "UnsentBudget", false, SocketHub.class.getClassLoader());
            final MethodHandles.Lookup own = MethodHandles.privateLookupIn(budget, MethodHandles.lookup());
            FOR_HEAP = own.findStatic(budget, "forHeap", MethodType.methodType(budget, long.class));
            BUDGET = own.findVirtual(budget, "budget", MethodType.methodType(long.class));
            SHARE = own.findVirtual(budget, "share", MethodType.methodType(long.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private UnsentProbe() {
    }

    /** What all connections of the hub hold unsent. */
    public static long held(final SocketHub hub) {
        try {
            return (long) HELD.invoke(hub);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the connections of the Member hold unsent. */
    public static long heldBy(final SocketHub hub, final String memberId) {
        try {
            return (long) HELD_BY.invoke(hub, memberId);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** The places of the Member which are taken. */
    public static int places(final SocketHub hub, final String memberId) {
        try {
            return (int) PLACES.invoke(hub, memberId);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** The budget of a stone with the heap it has now, and the share of a Member. */
    public static long[] budgetAndShare() {
        try {
            final Object budget = FOR_HEAP.invoke(Runtime.getRuntime().maxMemory());
            return new long[] {(long) BUDGET.invoke(budget), (long) SHARE.invoke(budget)};
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
