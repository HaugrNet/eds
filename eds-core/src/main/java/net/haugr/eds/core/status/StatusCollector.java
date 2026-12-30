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
package net.haugr.eds.core.status;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.StatusSample;
import net.haugr.eds.api.dtos.StatusSeries;
import net.haugr.eds.core.source.RequestFacts;

/**
 * <p>Gathers what a stone tells about itself (STATUS.md): its load, how
 * busy it is, and its inventory, what it holds. Everything is kept in
 * memory, in three series: the recent load at the stone's load interval,
 * the load of the last 24 hours in steps of five minutes, and the
 * inventory. A restart starts them anew.</p>
 *
 * <p>Gathering the load is cheap: requests are counted where they are
 * handled, and a sample only reads the counters, the JDK's management
 * interface and the processor time of the own process. A request for the
 * status never gathers anything; it is answered from what is kept here, so
 * many watchers cost what one costs.</p>
 *
 * <p>Only general numbers are kept: no names, and nothing about a single
 * Member, Circle or file. Which accounts were active in a step is counted
 * and forgotten with the step.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class StatusCollector {

    /** The samples of the recent load which are kept. */
    public static final int RECENT_SAMPLES = 720;
    /** The seconds of one step of the day. */
    public static final long DAY_STEP_SECONDS = 300;
    /** The steps of the day which are kept: 24 hours, the step which is being filled among them. */
    public static final int DAY_STEPS = 288;
    /** The seconds until an inventory which failed is tried again, whatever the interval is. */
    private static final long INVENTORY_RETRY_SECONDS = 60;
    /** The samples of the inventory which are kept. */
    public static final int INVENTORY_SAMPLES = 720;

    private static final ScopedValue<Boolean> ACCESS_CHECK = ScopedValue.newInstance();
    private static final StatusCollector INSTANCE = new StatusCollector(Utilities::newDate);
    private static final double NANOS_PER_MILLI = 1_000_000.0;
    // The names of the values of a sample, as the status gives them.
    private static final String KEY_REQUESTS = "requests";
    private static final String KEY_FAILED = "failed";
    private static final String KEY_BYTES_IN = "bytesIn";
    private static final String KEY_BYTES_OUT = "bytesOut";
    private static final String KEY_RECOVERY_REFUSED = "recoveryRefused";
    private static final String KEY_REQUEST_MILLIS = "requestMillis";
    private static final String KEY_REQUEST_MILLIS_MAX = "requestMillisMax";
    private static final String KEY_DATABASE_MILLIS = "databaseMillis";
    private static final String KEY_ACCOUNTS = "accounts";
    private static final String KEY_CONNECTIONS = "connections";
    private static final String KEY_CLAIMS_OVERDUE = "claimsOverdue";
    private static final String KEY_PROCESS_SHARE = "processShare";
    private static final String KEY_SYSTEM_LOAD = "systemLoad";
    private static final String KEY_MEMORY_USED = "memoryUsed";
    private static final String KEY_THREADS = "threads";

    // The account recovery codes which were refused since the start, a number as the rest of the status.
    private final LongAdder recoveryRefused = new LongAdder();
    // The lock of what is counted, which every request takes: only additions and the exchange of the counts are done within it.
    private final Object countLock = new Object();
    private Counts counts = new Counts();
    // The lock of the series. Private, as the one above, so no other code can hold a lock of the collector.
    private final Object lock = new Object();

    private final Deque<StatusSample> recent = new ArrayDeque<>();
    private final Deque<StatusSample> day = new ArrayDeque<>();
    private final Deque<StatusSample> inventory = new ArrayDeque<>();
    private final Supplier<LocalDateTime> clock;
    private final LocalDateTime started;

    private long loadSequence = 0;
    private long inventorySequence = 0;
    private long loadInterval = 0;
    // Whether the gathering of the load is switched off: what is counted meanwhile is of no sample.
    private boolean loadPaused = false;
    private long inventoryInterval = 0;
    private long lastLoadNanos = 0;
    private long lastInventoryNanos = 0;
    // Whether the last try of the inventory failed: the next one is then not a matter of the interval.
    private boolean inventoryRetry = false;
    private long lastProcessorNanos = -1;
    private long lastProcessorAt = 0;
    private volatile double databaseMillis = Double.NaN;
    private final AtomicReference<IntSupplier> connections = new AtomicReference<>(() -> 0);
    private final AtomicReference<IntSupplier> claimsOverdue = new AtomicReference<>(() -> 0);
    private Step step = null;

    private StatusCollector(final Supplier<LocalDateTime> clock) {
        this.clock = clock;
        this.started = clock.get();
    }

    /**
     * A collector of its own for a test, with a clock; the stone has one only, like the Settings.
     *
     * @param clock Gives the time, in UTC
     * @return A new collector
     */
    static StatusCollector withClock(final Supplier<LocalDateTime> clock) {
        return new StatusCollector(clock);
    }

    /**
     * The collector of this stone.
     *
     * @return The collector
     */
    public static StatusCollector getInstance() {
        return INSTANCE;
    }

    // =========================================================================
    // What is counted as it happens
    // =========================================================================

    /**
     * A request of no account was handled.
     *
     * @param nanos   How long it took
     * @param failure True if it was refused or failed
     * @param in      Bytes received with it, as far as known
     * @param out     Bytes sent with its answer, as far as known
     */
    public void request(final long nanos, final boolean failure, final long in, final long out) {
        request(RequestFacts.NO_MEMBER, nanos, failure, in, out);
    }

    /**
     * A request was handled. Its account is counted with it, so both are in
     * the same sample.
     *
     * @param account The internal ID of the account whose request it is, or {@link RequestFacts#NO_MEMBER}
     * @param nanos   How long it took
     * @param failure True if it was refused or failed
     * @param in      Bytes received with it, as far as known
     * @param out     Bytes sent with its answer, as far as known
     */
    public void request(final long account, final long nanos, final boolean failure, final long in, final long out) {
        synchronized (countLock) {
            counts.request(nanos, failure, in, out);
            if (account != RequestFacts.NO_MEMBER) {
                counts.accounts.add(account);
            }
        }
    }

    /**
     * An account recovery code was refused, for whatever reason.
     */
    public void recoveryRefused() {
        recoveryRefused.increment();
        synchronized (countLock) {
            counts.refused();
        }
    }

    /**
     * How many account recovery codes were refused since the start.
     *
     * @return The count
     */
    public long recoveryRefusedTotal() {
        return recoveryRefused.sum();
    }

    /**
     * A socket checks its access when the stone tells it of a change. The check authenticates the
     * session but is no action by the Member. The scope ends even when the check fails.
     *
     * @param check A synchronous access check
     * @param <T> The result type
     * @return The result of the check
     */
    public static <T> T duringAccessCheck(final Supplier<T> check) {
        return ScopedValue.where(ACCESS_CHECK, true).call(check::get);
    }

    /**
     * An account did something which is no request that is counted, as over
     * the socket. Only how many did in a step is told; which ones is forgotten
     * with the step.
     *
     * @param account The internal ID of the account
     */
    public void active(final Long account) {
        if ((account != null) && !ACCESS_CHECK.isBound()) {
            synchronized (countLock) {
                counts.accounts.add(account);
            }
        }
    }

    /**
     * How long a trivial query to the database took. The stone can't read
     * the load of the database, but this rises with it.
     *
     * @param millis Milliseconds
     */
    public void database(final double millis) {
        databaseMillis = millis;
    }

    /**
     * Where the number of open socket connections is read.
     *
     * @param supplier Gives the number of open connections
     */
    public void connections(final IntSupplier supplier) {
        connections.set((supplier != null) ? supplier : () -> 0);
    }

    /**
     * Where the number of claims which are overdue is read: the work (the rotation of a Circle's
     * secret, the sanity check) which a session of the database keeps every stone from.
     *
     * @param supplier Gives the number of overdue claims
     */
    public void claimsOverdue(final IntSupplier supplier) {
        claimsOverdue.set((supplier != null) ? supplier : () -> 0);
    }

    // =========================================================================
    // Gathering
    // =========================================================================

    /**
     * True if a sample of the load is due. While the interval is 0, what was
     * counted is dropped at each call, and at the first one after it, and so is
     * an unfinished step when the interval changes: neither is of a step of the
     * interval which comes next. What was counted before the first call of all
     * belongs to the first sample.
     *
     * @param nanos    The time, as of {@link System#nanoTime()}
     * @param interval The load interval in seconds; 0 for no gathering
     * @return True if a sample is to be taken
     */
    public boolean loadDue(final long nanos, final long interval) {
        synchronized (lock) {
            if ((interval == 0) || loadPaused || ((loadInterval > 0) && (interval != loadInterval))) {
                takeCounts();
            }
            loadPaused = interval == 0;
            if (interval == 0) {
                // The share of the processors is that since the last sample, and never of a pause.
                lastProcessorNanos = -1;
            }
            if (interval != loadInterval) {
                // The interval changed: the samples so far were of another one.
                loadInterval = interval;
                recent.clear();
                lastLoadNanos = 0;
            }
            return (interval > 0) && ((lastLoadNanos == 0) || ((nanos - lastLoadNanos) >= (interval * 1_000_000_000L) - 50_000_000L));
        }
    }

    /** What was counted since the last call, all at once: a request is in what one call gives, and in no other. */
    private Counts takeCounts() {
        final Counts taken;
        synchronized (countLock) {
            taken = counts;
            counts = new Counts();
        }
        return taken;
    }

    /**
     * True if a sample of the inventory is due: after the interval as it is
     * now, but a minute after a try which failed.
     *
     * @param nanos    The time, as of {@link System#nanoTime()}
     * @param interval The inventory interval in seconds
     * @return True if a sample is to be taken
     */
    public boolean inventoryDue(final long nanos, final long interval) {
        synchronized (lock) {
            inventoryInterval = interval;
            final long wait = inventoryRetry ? INVENTORY_RETRY_SECONDS : interval;
            return (lastInventoryNanos == 0) || ((nanos - lastInventoryNanos) >= (wait * 1_000_000_000L));
        }
    }

    /**
     * Takes a sample of the load: what the requests since the last one add
     * up to, and how the process and its host are doing now. What asks the
     * JVM or others is done before the lock is taken, so nobody who reads the
     * series waits for it either.
     *
     * @param nanos The time, as of {@link System#nanoTime()}
     * @return The sample
     */
    public StatusSample sampleLoad(final long nanos) {
        final Map<String, Double> values = new LinkedHashMap<>();
        values.put(KEY_CONNECTIONS, (double) connections.get().getAsInt());
        values.put(KEY_CLAIMS_OVERDUE, (double) claimsOverdue.get().getAsInt());
        final int processors = Runtime.getRuntime().availableProcessors();
        values.put("processors", (double) processors);
        // The JDK answers with an Optional; it is not kept.
        final Duration used = ProcessHandle.current().info().totalCpuDuration().orElse(null);
        final double systemLoad = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
        if (systemLoad >= 0) {
            values.put(KEY_SYSTEM_LOAD, systemLoad);
        }
        final Runtime runtime = Runtime.getRuntime();
        values.put(KEY_MEMORY_USED, (double) (runtime.totalMemory() - runtime.freeMemory()));
        values.put("memoryMax", (double) runtime.maxMemory());
        values.put(KEY_THREADS, (double) ManagementFactory.getThreadMXBean().getThreadCount());

        synchronized (lock) {
            final Counts taken = takeCounts();
            values.put(KEY_REQUESTS, (double) taken.requests);
            values.put(KEY_FAILED, (double) taken.failed);
            values.put(KEY_BYTES_IN, (double) taken.bytesIn);
            values.put(KEY_BYTES_OUT, (double) taken.bytesOut);
            values.put(KEY_RECOVERY_REFUSED, (double) taken.recoveryRefused);
            values.put(KEY_REQUEST_MILLIS, (taken.requests > 0) ? (taken.nanos / NANOS_PER_MILLI / taken.requests) : 0.0);
            values.put(KEY_REQUEST_MILLIS_MAX, taken.longestNanos / NANOS_PER_MILLI);
            values.put(KEY_ACCOUNTS, (double) taken.accounts.size());
            final double database = databaseMillis;
            if (!Double.isNaN(database)) {
                values.put(KEY_DATABASE_MILLIS, database);
            }
            if (used != null) {
                // The share of all processors which the stone's own process
                // used since the last sample: 1 would be all of them.
                final long now = used.toNanos();
                if ((lastProcessorNanos >= 0) && (nanos > lastProcessorAt)) {
                    values.put(KEY_PROCESS_SHARE, Math.clamp((now - lastProcessorNanos) / ((double) (nanos - lastProcessorAt) * processors), 0.0, 1.0));
                }
                lastProcessorNanos = now;
                lastProcessorAt = nanos;
            }

            final StatusSample sample = new StatusSample();
            sample.setSequence(++loadSequence);
            sample.setTime(clock.get());
            sample.setValues(values);
            recent.addLast(sample);
            while (recent.size() > RECENT_SAMPLES) {
                recent.removeFirst();
            }
            lastLoadNanos = nanos;
            fold(sample);

            return sample;
        }
    }

    /**
     * Keeps a sample of the inventory, which was gathered with queries.
     *
     * @param nanos  The time, as of {@link System#nanoTime()}
     * @param values The numbers by their names
     */
    public void sampleInventory(final long nanos, final Map<String, Double> values) {
        synchronized (lock) {
            final StatusSample sample = new StatusSample();
            sample.setSequence(++inventorySequence);
            sample.setTime(clock.get());
            sample.setValues(values);
            inventory.addLast(sample);
            while (inventory.size() > INVENTORY_SAMPLES) {
                inventory.removeFirst();
            }
            lastInventoryNanos = nanos;
            inventoryRetry = false;
        }
    }

    /**
     * The inventory couldn't be gathered; it is tried again after a minute.
     *
     * @param nanos The time, as of {@link System#nanoTime()}
     */
    public void inventoryFailed(final long nanos) {
        synchronized (lock) {
            lastInventoryNanos = nanos;
            inventoryRetry = true;
        }
    }

    // =========================================================================
    // What is told
    // =========================================================================

    /**
     * The recent load.
     *
     * @param since Only samples after this sequence; null for all kept
     * @return The series
     */
    public StatusSeries load(final Long since) {
        synchronized (lock) {
            final StatusSeries series = new StatusSeries();
            series.setInterval(loadInterval);
            final List<StatusSample> samples = new ArrayList<>();
            for (final StatusSample sample : recent) {
                if ((since == null) || (sample.getSequence() > since)) {
                    samples.add(sample);
                }
            }
            series.setSamples(samples);

            return series;
        }
    }

    /**
     * The load of the last 24 hours in steps, with the step which is still
     * being filled as the last. A step of before is not told, however few
     * samples came since.
     *
     * @return The series
     */
    public StatusSeries day() {
        synchronized (lock) {
            final StatusSeries series = new StatusSeries();
            series.setInterval(DAY_STEP_SECONDS);
            dropOldSteps(stepOf(clock.get()));
            final List<StatusSample> samples = new ArrayList<>(day);
            if (step != null) {
                samples.add(step.sample());
            }
            series.setSamples(samples);

            return series;
        }
    }

    /**
     * The inventory.
     *
     * @param history True for all samples kept, false for the latest only
     * @return The series
     */
    public StatusSeries inventory(final boolean history) {
        synchronized (lock) {
            final StatusSeries series = new StatusSeries();
            series.setInterval(inventoryInterval);
            final List<StatusSample> samples = new ArrayList<>();
            if (history) {
                samples.addAll(inventory);
            } else if (!inventory.isEmpty()) {
                samples.add(inventory.getLast());
            }
            series.setSamples(samples);

            return series;
        }
    }

    /**
     * When the stone started.
     *
     * @return The time, in UTC
     */
    public LocalDateTime started() {
        return started;
    }

    /**
     * Forgets everything gathered, for the tests.
     */
    public void reset() {
        synchronized (lock) {
            recoveryRefused.reset();
            takeCounts();
            recent.clear();
            day.clear();
            inventory.clear();
            loadSequence = 0;
            inventorySequence = 0;
            loadInterval = 0;
            loadPaused = false;
            inventoryInterval = 0;
            lastLoadNanos = 0;
            lastInventoryNanos = 0;
            inventoryRetry = false;
            lastProcessorNanos = -1;
            databaseMillis = Double.NaN;
            connections.set(() -> 0);
            step = null;
        }
    }

    // =========================================================================
    // The day, in steps
    // =========================================================================

    /** Adds a sample of the load to the step of the day it falls into. */
    private void fold(final StatusSample sample) {
        final long key = stepOf(sample.getTime());
        if ((step != null) && (step.key != key)) {
            day.addLast(step.sample());
            while (day.size() > DAY_STEPS) {
                day.removeFirst();
            }
            step = null;
        }
        if (step == null) {
            step = new Step(key);
        }
        step.add(sample.getValues());
        dropOldSteps(key);
    }

    private static long stepOf(final LocalDateTime time) {
        return time.toEpochSecond(ZoneOffset.UTC) / DAY_STEP_SECONDS;
    }

    /** Drops the steps which began a day or more before the present one, the unfinished one too: after a pause none of the samples may be of the last 24 hours. */
    private void dropOldSteps(final long present) {
        final long oldest = present - DAY_STEPS + 1;
        day.removeIf(sample -> sample.getSequence() < oldest);
        if ((step != null) && (step.key < oldest)) {
            step = null;
        }
    }

    /** What is counted between two samples. Guarded by the lock of the counts until it is taken; then only the taker has it. */
    private static final class Counts {

        private final Set<Long> accounts = new HashSet<>();
        private long requests = 0;
        private long failed = 0;
        private long bytesIn = 0;
        private long bytesOut = 0;
        private long recoveryRefused = 0;
        private long nanos = 0;
        private long longestNanos = 0;

        private void request(final long time, final boolean failure, final long in, final long out) {
            requests++;
            failed += failure ? 1 : 0;
            bytesIn += Math.max(0, in);
            bytesOut += Math.max(0, out);
            nanos += Math.max(0, time);
            longestNanos = Math.max(longestNanos, time);
        }

        private void refused() {
            recoveryRefused++;
        }
    }

    /**
     * One step of the day: what its samples add up to. Counts are summed;
     * of what is measured, the average and, as {@code <name>Max}, the peak
     * are kept; of what stands, the highest.
     */
    private static final class Step {

        private static final Set<String> SUMMED = Set.of(KEY_REQUESTS, KEY_FAILED, KEY_BYTES_IN, KEY_BYTES_OUT, KEY_RECOVERY_REFUSED);
        private static final Set<String> AVERAGED = Set.of(KEY_DATABASE_MILLIS, KEY_PROCESS_SHARE, KEY_SYSTEM_LOAD);
        private static final Set<String> HIGHEST = Set.of(KEY_ACCOUNTS, KEY_CONNECTIONS, KEY_CLAIMS_OVERDUE, KEY_MEMORY_USED, KEY_THREADS, KEY_REQUEST_MILLIS_MAX);

        private final long key;
        private final Map<String, Double> sums = new LinkedHashMap<>();
        private final Map<String, Double> peaks = new LinkedHashMap<>();
        private final Map<String, Integer> counts = new LinkedHashMap<>();
        private double requestMillisTotal = 0;
        private int samples = 0;

        private Step(final long key) {
            this.key = key;
        }

        private void add(final Map<String, Double> values) {
            samples++;
            requestMillisTotal += values.getOrDefault(KEY_REQUEST_MILLIS, 0.0) * values.getOrDefault(KEY_REQUESTS, 0.0);
            for (final Map.Entry<String, Double> value : values.entrySet()) {
                final String name = value.getKey();
                if (SUMMED.contains(name) || AVERAGED.contains(name)) {
                    sums.merge(name, value.getValue(), Double::sum);
                    counts.merge(name, 1, Integer::sum);
                }
                if (AVERAGED.contains(name) || HIGHEST.contains(name)) {
                    peaks.merge(name, value.getValue(), Math::max);
                }
            }
        }

        private StatusSample sample() {
            final Map<String, Double> values = new LinkedHashMap<>();
            for (final String name : List.of(KEY_REQUESTS, KEY_FAILED, KEY_BYTES_IN, KEY_BYTES_OUT, KEY_RECOVERY_REFUSED)) {
                values.put(name, sums.getOrDefault(name, 0.0));
            }
            final double count = sums.getOrDefault(KEY_REQUESTS, 0.0);
            values.put(KEY_REQUEST_MILLIS, (count > 0) ? (requestMillisTotal / count) : 0.0);
            putPeak(values, KEY_REQUEST_MILLIS_MAX, KEY_REQUEST_MILLIS_MAX);
            for (final String name : List.of(KEY_DATABASE_MILLIS, KEY_PROCESS_SHARE, KEY_SYSTEM_LOAD)) {
                final Double sum = sums.get(name);
                if (sum != null) {
                    values.put(name, sum / counts.get(name));
                    putPeak(values, name + "Max", name);
                }
            }
            putPeak(values, KEY_ACCOUNTS, KEY_ACCOUNTS);
            putPeak(values, KEY_CONNECTIONS, KEY_CONNECTIONS);
            putPeak(values, KEY_CLAIMS_OVERDUE, KEY_CLAIMS_OVERDUE);
            putPeak(values, KEY_MEMORY_USED, KEY_MEMORY_USED);
            putPeak(values, KEY_THREADS, KEY_THREADS);
            values.put("samples", (double) samples);

            final StatusSample sample = new StatusSample();
            sample.setSequence(key);
            sample.setTime(LocalDateTime.ofEpochSecond(key * DAY_STEP_SECONDS, 0, ZoneOffset.UTC));
            sample.setValues(values);

            return sample;
        }

        private void putPeak(final Map<String, Double> values, final String name, final String source) {
            final Double peak = peaks.get(source);
            if (peak != null) {
                values.put(name, peak);
            }
        }
    }
}
