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
package net.haugr.eds.core.jce;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.crypto.KDF;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The MasterKey is the kill-switch of EDS (DATA.md, "The MasterKey"). Its
 * input is read from an external high-entropy source, and the derived keys are
 * only kept in memory. Removing the source makes every stored secret
 * unreadable.</p>
 *
 * <p>The raw input is never used directly. It is stretched once, when it is
 * given (at the start of a stone and at the MasterKey request), with
 * PBKDF2-HMAC-SHA512, the salt and the iteration count of which are stored in
 * the database, so every stone of a database derives the same root; then
 * HKDF-SHA512 derives a key per purpose from that root:</p>
 * <ul>
 *   <li><b>{@value #WRAP_LABEL}</b> - the key from which every value sealed
 *   under the MasterKey gets a subkey of its own (see {@link ValueSeal}): the
 *   wrap of private keys, Circle Secrets, salts and grants.</li>
 *   <li><b>{@value #HMAC_LABEL}</b> - HMAC-SHA512 key for lookup tokens, such
 *   as sessions and invitations.</li>
 *   <li><b>{@value #ROWS_LABEL}</b> - HMAC key which seals the rows of the
 *   database which grant authority, see {@link RowSeal}.</li>
 *   <li><b>{@value #PEERS_LABEL}</b> - the key from which the messages of the
 *   stones of one database to each other get their subkeys.</li>
 *   <li><b>{@value #KCV_LABEL}</b> - the key check value, stored in the
 *   database together with the version, so a wrong MasterKey is detected
 *   without decrypting anything; each guess of a source costs one
 *   stretch.</li>
 * </ul>
 *
 * <p>More than one version can be loaded at the same time, while the
 * MasterKey is being replaced (RUNTIME.md, "Replacing the MasterKey"): a value
 * names the version which sealed it, and opens with it; what is sealed
 * is sealed with the current version, or, a while after the stone learned of
 * it, with the one which replaces it ({@link #writeNewer}).</p>
 *
 * <p>Until a valid MasterKey is installed, EDS is locked: every operation
 * which needs the MasterKey fails.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class MasterKey {

    public static final String WRAP_LABEL = "eds/mk/wrap";
    public static final String HMAC_LABEL = "eds/mk/hmac";
    public static final String KCV_LABEL = "eds/mk/kcv";
    /** The label of the key which seals the rows of the database which grant authority ({@link RowSeal}). */
    public static final String ROWS_LABEL = "eds/mk/rows";
    /** The label of the key which seals what the stones of one database say to each other. */
    public static final String PEERS_LABEL = "eds/mk/peers";

    /** The iterations of the stretch of a new MasterKey: the cost is paid at the start, never per value. */
    public static final int DEFAULT_ITERATIONS = 600_000;
    /** The fewest iterations a stored MasterKey may name; a database which names fewer is refused. */
    public static final int MIN_ITERATIONS = 1_000;
    /**
     * The most iterations a stored MasterKey may name; a database which names more is refused before the stretch starts,
     * so what is stored can't make a start take longer than seconds. About 17 times {@link #DEFAULT_ITERATIONS}.
     */
    public static final int MAX_ITERATIONS = 10_000_000;
    /** The bytes of the random salt of the stretch, stored in the database. */
    public static final int SALT_BYTES = 32;
    /**
     * How long a stone waits, after it learned that a version replaces the current one, before what it writes is sealed with it, and
     * so how long the job waits before its first batch: longer than the minute after which every stone has looked at the database
     * (a stone which missed the message loads the new version at its next look), with the stretch of the source and the skew of the
     * scheduler in the 30 seconds which remain. A stone which skips a look because the one before is still running (a database which
     * is not answering) is outside this margin.
     */
    public static final long DEFAULT_NEWER_DELAY_MILLIS = 90_000;
    private static final AtomicLong NEWER_DELAY_MILLIS = new AtomicLong(DEFAULT_NEWER_DELAY_MILLIS);

    private static final String HKDF_ALGORITHM = "HKDF-SHA512";
    private static final String HMAC_ALGORITHM = "HmacSHA512";
    private static final byte[] HKDF_SALT = "eds/masterkey".getBytes(StandardCharsets.UTF_8);
    private static final int VALUE_KEY_BYTES = 32;
    private static final int HMAC_KEY_BYTES = 64;
    private static final int KCV_BYTES = 32;
    private static final int ROW_KEY_BYTES = 32;
    private static final int PEERS_KEY_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Logger LOGGER = LoggerFactory.getLogger(MasterKey.class);
    // What is written on this thread is sealed with this version instead of the current one: the job which seals the stored values anew.
    private static final ThreadLocal<Integer> WRITING = new ThreadLocal<>();
    // The first three bytes of a sealed value (format and version) are four Base64 characters.
    private static final int HEADER_CHARS = 4;
    private static final byte[] FIRST_BLOCK = {0, 0, 0, 1};

    /** The most a MasterKey source may hold: a secret, not a file. */
    public static final int MAX_SECRET_BYTES = 16 * 1024;
    /** Connect and read timeout of an https: source, in milliseconds. */
    public static final int TIMEOUT_MILLIS = 5_000;
    /** The longest the reading of a source may take altogether, in milliseconds. */
    public static final long DEADLINE_MILLIS = 10_000;
    /** The most sources read at the same time. */
    public static final int MAX_FETCHES = 2;
    private static final Semaphore FETCHES = new Semaphore(MAX_FETCHES);
    /** The answer to whatever needs the MasterKey while the stone has none. */
    public static final String LOCKED = "EDS is locked, the MasterKey is not loaded.";
    /** A concurrent unlock installed a different key before the request finished checking its own. */
    public static final String UNLOCK_CHANGED = "This stone got another MasterKey meanwhile. Try again in a minute. "
            + "If it is refused again, check the log and restart the stone.";
    private static final String UNREADABLE = "The MasterKey source could not be read";
    /** The answer when {@value #MAX_FETCHES} sources are being read already; it depends on no URL. */
    public static final String SOURCES_BUSY = UNREADABLE + " (other sources are being read).";
    private static final AtomicLong FAILURE_MILLIS = new AtomicLong(DEADLINE_MILLIS);
    /** The value of {@link #LAST_UNAUTHENTICATED} before any read: the clock of System.nanoTime may read 0 or less. */
    private static final long NEVER = Long.MIN_VALUE;
    private static final AtomicLong LAST_UNAUTHENTICATED = new AtomicLong(NEVER);
    private static final int IPV4_BYTES = 4;
    private static final int BYTE_MASK = 0xFF;
    // The IPv4 ranges which are not reachable on the internet (IANA special-purpose registry).
    private static final List<Range> NOT_PUBLIC_IPV4 = List.of(
            Range.of(8, 0),                 // this network
            Range.of(8, 10),                // private
            Range.of(10, 100, 64),          // carrier grade NAT
            Range.of(8, 127),               // loopback
            Range.of(16, 169, 254),         // link-local
            Range.of(12, 172, 16),          // private
            Range.of(24, 192, 0, 0),        // IETF protocol assignments
            Range.of(24, 192, 0, 2),        // documentation
            Range.of(24, 192, 88, 99),      // the old 6to4 relays
            Range.of(16, 192, 168),         // private
            Range.of(15, 198, 18),          // benchmarking
            Range.of(24, 198, 51, 100),     // documentation
            Range.of(24, 203, 0, 113),      // documentation
            Range.of(3, 224));              // multicast, reserved and broadcast
    private static final Range GLOBAL_UNICAST = Range.of(3, 0x20);
    private static final Range NAT64 = Range.of(96, 0, 0x64, 0xFF, 0x9B, 0, 0, 0, 0, 0, 0, 0, 0);
    private static final Range SIX_TO_FOUR = Range.of(16, 0x20, 0x02);
    // Within the global unicast range: the IETF protocol assignments (Teredo among them) and the documentation ranges.
    private static final List<Range> NOT_PUBLIC_IPV6 = List.of(Range.of(23, 0x20, 0x01, 0), Range.of(32, 0x20, 0x01, 0x0D, 0xB8), Range.of(20, 0x3F, 0xFF, 0));
    private static final MasterKey INSTANCE = new MasterKey();

    /**
     * What a value is sealed for: it names the purpose key of the MasterKey which its subkeys come from.
     */
    enum Purpose {
        /** The wrap of stored secrets. */
        VALUES(WRAP_LABEL),
        /** What the stones of one database say to each other. */
        PEERS(PEERS_LABEL);

        private final String label;

        Purpose(final String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    /**
     * The keys derived from a MasterKey secret.
     *
     * @param valueKey HKDF key of the subkeys of the sealed values
     * @param hmacKey  HMAC-SHA512 key for lookup tokens
     * @param rowKey   HMAC-SHA512 key for the seals of rows
     * @param peersKey HKDF key of the subkeys of the messages between stones
     * @param kcv      Key check value, Base64 encoded
     */
    public record Material(byte[] valueKey, byte[] hmacKey, byte[] rowKey, byte[] peersKey, String kcv) {

        // The key check value and the HMAC key, both derived from the same
        // secret as the other keys, identify the material; the HMAC key is
        // compared in constant time, and no key is ever shown.
        @Override
        public boolean equals(final Object other) {
            return (other instanceof Material material)
                    && Objects.equals(kcv, material.kcv)
                    && MessageDigest.isEqual(hmacKey, material.hmacKey);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(kcv);
        }

        @Override
        public String toString() {
            return "Material[kcv=" + kcv + ']';
        }

        byte[] purposeKey(final Purpose purpose) {
            return (purpose == Purpose.PEERS) ? peersKey : valueKey;
        }

        /** Zeroes the keys of material which is not installed. */
        public void wipe() {
            for (final byte[] key : new byte[][] { valueKey, hmacKey, rowKey, peersKey }) {
                Arrays.fill(key, (byte) 0);
            }
        }
    }

    /**
     * The installed MasterKeys: the material of every version which is loaded,
     * and which of them seals what is written now. Both are read and replaced
     * as one, so an encryption never pairs the key of one version with the
     * number of another, also not while it is unlocked or locked. The secret of
     * the MasterKey which is to replace the current one is a part of it: it
     * belongs to the current key it was given beside, so whatever replaces or
     * removes that key takes it along, and only what keeps the key carries it
     * over.
     *
     * @param versions  The material of each loaded version
     * @param current   The version which is current: its HMAC key makes the lookup tokens, and it seals what is written
     *                  until the version which replaces it does
     * @param newer     The version which replaces the current one and seals what is written from {@code newerFrom} on;
     *                  the current one when there is none
     * @param newerFrom From when ({@link System#nanoTime()}) the newer version seals what is written
     * @param next      The secret of the MasterKey which is to replace the current one (RUNTIME.md, "Replacing the
     * MasterKey"), or null if the stone holds none
     */
    record Installed(Map<Integer, Material> versions, int current, int newer, long newerFrom, NextSecret next) {

        Installed(final Map<Integer, Material> versions, final int current) {
            this(versions, current, current, 0, null);
        }

        Installed withVersions(final Map<Integer, Material> others) {
            return new Installed(others, current, newer, newerFrom, next);
        }

        Installed withNext(final NextSecret other) {
            return new Installed(versions, current, newer, newerFrom, other);
        }

        /** A newer version which becomes the current one was made from the next secret, which isn't needed any more. */
        Installed switchedTo(final int version) {
            return new Installed(versions, version, Math.max(newer, version), newerFrom, (version > current) ? null : next);
        }

        /** The version which seals what is written at the given moment. */
        int writing(final long now) {
            return ((newer != current) && versions.containsKey(newer) && (now - newerFrom >= 0)) ? newer : current;
        }

        Material material() {
            return versions.get(current);
        }

        Material material(final int version) {
            return versions.get(version);
        }
    }

    /**
     * The secret of the MasterKey which is to replace the current one, as a stone holds it. Once it is wiped it is none
     * any more, also for a reader who still has it: a copy is the whole secret or nothing, never one zeroed in part.
     */
    static final class NextSecret {
        private final byte[] secret;
        private boolean wiped = false;

        NextSecret(final byte[] secret) {
            this.secret = secret.clone();
        }

        synchronized byte[] copy() {
            return wiped ? null : secret.clone();
        }

        synchronized boolean is(final byte[] other) {
            return !wiped && MessageDigest.isEqual(secret, other);
        }

        synchronized void wipe() {
            Arrays.fill(secret, (byte) 0);
            wiped = true;
        }
    }

    /** What came of keeping the secret of the MasterKey which is to replace the current one. */
    public enum Kept {
        /** The stone holds this secret, beside the current key it was given with. */
        HELD,
        /** The stone holds another one beside that key, which stays. */
        ANOTHER,
        /** The stone is locked, or has another current key by now: nothing was kept. */
        KEY_CHANGED
    }

    // Serializes installation with the publication of settings. No database or source access under this monitor.
    private final Object installation = new Object();
    private final AtomicReference<Installed> installed = new AtomicReference<>();
    /** The start which installed its key and has not set the settings yet, else null. Guarded by installation. */
    private Startup starting;
    // The keys a thread tries before they are installed (unlockIf).
    private static final ThreadLocal<AtomicReference<Installed>> TRIAL = new ThreadLocal<>();
    // The versions the database has (eds_masterkey), whether loaded here or not: a value of one which isn't loaded
    // shows that this stone lacks a key which the database needs; a version which the database doesn't have is only a bad value.
    private final AtomicReference<Set<Integer>> known = new AtomicReference<>(Set.of());

    private MasterKey() {
        // Singleton, the MasterKey is shared by the whole instance.
    }

    public static MasterKey getInstance() {
        return INSTANCE;
    }

    /**
     * A new random salt for the stretch of a MasterKey.
     *
     * @return {@value #SALT_BYTES} random bytes
     */
    public static byte[] newSalt() {
        final byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);

        return salt;
    }

    /**
     * Derives the MasterKey material from the given secret: PBKDF2-HMAC-SHA512
     * over the raw bytes of the secret, then HKDF-SHA512 for each purpose.
     * The secret itself is not kept. This costs the iterations of the
     * stretch, so it is done when a source is given, not per value.
     *
     * @param secret     Raw MasterKey secret, from the external source
     * @param salt       The random salt of the database, at least 16 bytes
     * @param iterations The iterations of the stretch, from {@value #MIN_ITERATIONS} to {@value #MAX_ITERATIONS}
     * @return Derived key material
     */
    public static Material derive(final byte[] secret, final byte[] salt, final int iterations) {
        if ((secret == null) || (secret.length == 0)) {
            throw new CryptoException("The MasterKey secret is empty.");
        }
        if ((salt == null) || (salt.length < SALT_BYTES / 2)) {
            throw new CryptoException("The salt of the MasterKey is too short.");
        }
        if (iterations < MIN_ITERATIONS) {
            throw new CryptoException("The MasterKey is stretched with too few iterations.");
        }
        if (iterations > MAX_ITERATIONS) {
            throw new CryptoException("The MasterKey is stretched with too many iterations.");
        }

        final byte[] root = stretch(secret, salt, iterations);
        try {
            final KDF hkdf = KDF.getInstance(HKDF_ALGORITHM);
            final SecretKey prk = hkdf.deriveKey("Generic", HKDFParameterSpec.ofExtract()
                    .addIKM(root)
                    .addSalt(HKDF_SALT)
                    .extractOnly());
            final byte[] values = expand(hkdf, prk, WRAP_LABEL, VALUE_KEY_BYTES);
            final byte[] hmac = expand(hkdf, prk, HMAC_LABEL, HMAC_KEY_BYTES);
            final byte[] rows = expand(hkdf, prk, ROWS_LABEL, ROW_KEY_BYTES);
            final byte[] peers = expand(hkdf, prk, PEERS_LABEL, PEERS_KEY_BYTES);
            final byte[] kcv = expand(hkdf, prk, KCV_LABEL, KCV_BYTES);
            final String armoredKcv = Base64.getEncoder().encodeToString(kcv);
            Arrays.fill(kcv, (byte) 0);

            return new Material(values, hmac, rows, peers, armoredKcv);
        } catch (NoSuchAlgorithmException | InvalidAlgorithmParameterException e) {
            throw new CryptoException(e);
        } finally {
            Arrays.fill(root, (byte) 0);
        }
    }

    /**
     * PBKDF2-HMAC-SHA512 over the raw bytes, for one block of 64 bytes (RFC
     * 8018, section 5.2): what the JCE gives for a char array, without the
     * conversion of bytes to characters.
     */
    static byte[] stretch(final byte[] secret, final byte[] salt, final int iterations) {
        try {
            final Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            mac.update(salt);
            mac.update(FIRST_BLOCK);
            byte[] last = mac.doFinal();
            final byte[] result = last.clone();
            for (int i = 1; i < iterations; i++) {
                last = mac.doFinal(last);
                for (int j = 0; j < result.length; j++) {
                    result[j] ^= last[j];
                }
            }
            Arrays.fill(last, (byte) 0);

            return result;
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new CryptoException(e);
        }
    }

    private static byte[] expand(final KDF hkdf, final SecretKey prk, final String label, final int length) throws InvalidAlgorithmParameterException {
        return hkdf.deriveData(HKDFParameterSpec.expandOnly(prk, label.getBytes(StandardCharsets.UTF_8), length));
    }

    /**
     * Installs the given material as the only MasterKey, which unlocks
     * EDS. The caller must have checked the material against the key check
     * value stored in the database. What was installed before goes, with the
     * secret of the next MasterKey which was held beside it.
     *
     * @param material Derived MasterKey material
     * @param version  The MasterKey version, as stored in the database
     */
    public void install(final Material material, final int version) {
        synchronized (installation) {
            forgetNext(keys().getAndSet(new Installed(Map.of(version, material), version)));
            // Only this one is known until the stone says what the database has (setKnownVersions).
            known.set(Set.of(version));
        }
    }

    /** The installation seen by this start. An earlier unlock with the same key keeps its next secret and settings. */
    public final class Startup {
        private final Material key;
        private final boolean owner;
        // Guarded by installation: a request which checked its settings with this key relies on it, see unlockIf.
        private boolean taken;

        private Startup(final Material key, final boolean owner) {
            this.key = key;
            this.owner = owner;
        }

        public boolean installedHere() {
            return owner;
        }

        /** A failed start must leave any later installation intact, even one made from the same source. */
        public void undo() {
            synchronized (installation) {
                starting = null;
                if (owner && !taken) {
                    lockIfOwned(key);
                }
            }
        }

        /** An update prepared under the settings lock can only be published for the installation it belongs to. */
        public void publish(final Runnable update) {
            synchronized (installation) {
                starting = null;
                if (has(installed.get(), key)) {
                    update.run();
                }
            }
        }
    }

    /** The configured source takes precedence over a different key installed while startup waited for the database. */
    public Startup installAtStart(final Material material, final int version) {
        final Startup startup;
        synchronized (installation) {
            final Installed previous = installed.get();
            if ((previous != null) && (previous.current() == version) && material.equals(previous.material())) {
                startup = new Startup(previous.material(), false);
            } else {
                if (previous != null) {
                    LOGGER.warn("The MasterKey version {}, which a request gave the stone during its start, is replaced by the version {} of its source.",
                            previous.current(), version);
                }
                install(material, version);
                startup = new Startup(material, true);
            }
            starting = startup.owner ? startup : null;
        }

        return startup;
    }

    /** Run a memory update only while the stone itself is locked, even from inside a thread's private trial. */
    public void whileLocked(final Runnable update) {
        synchronized (installation) {
            if (installed.get() == null) {
                update.run();
            }
        }
    }

    /** A later installation of the same key belongs to a different request. Compare the object itself. */
    public void lockIfOwned(final Material material) {
        synchronized (installation) {
            final Installed before = installed.getAndUpdate(keys -> has(keys, material) ? null : keys);
            if (has(before, material)) {
                forgetNext(before);
            }
        }
    }

    /**
     * Whether the installed keys, null for a locked stone, are the ones which this very object was installed with. It is one of
     * them, and not the current one, once the version which replaces it took over.
     */
    private static boolean has(final Installed keys, final Material material) {
        return (keys != null) && keys.versions().values().stream().anyMatch(held -> held == material);
    }

    /** A trial without settings to publish. */
    public <T> T unlockIf(final Material material, final int version, final Supplier<T> check) {
        return unlockIf(material, version, check, () -> { });
    }

    /**
     * <p>Tries a MasterKey on this thread only. Within the check, this thread works with the material as if it were
     * installed: it loads the other versions, opens and seals values and checks the seals of rows, while the stone
     * stays as it is for every other thread. Only when the check returns is what this thread has then installed for
     * every thread, in one step. When it throws, nothing changes, and a lock within it ends the trial only.</p>
     *
     * <p>A locked stone is unlocked so: the key which matches the key check value is tried until the Stone
     * Administrator is authenticated with it, so no other request is served before, and a request which fails does
     * not lock a stone which another request unlocked meanwhile. A concurrent unlock keeps its settings and
     * keys. The trial succeeds in that case only if its version and key are already loaded. If they are the ones of a start
     * which has not set its settings yet, those which were checked here are set, and the start does not take the key out
     * any more. Unused trial material is wiped.</p>
     *
     * @param material The material, which matches the key check value of the version
     * @param version  The version
     * @param check    What must succeed with the key before it is installed
     * @param publish  Publishes the checked settings in memory only, just before installing the key
     * @param <T>      What the check returns
     * @return What the check returned
     * @throws EDSException as the check throws it, or if the check locked the trial
     * @throws IllegalStateException if this thread tries a MasterKey already
     */
    public <T> T unlockIf(final Material material, final int version, final Supplier<T> check, final Runnable publish) {
        if (TRIAL.get() != null) {
            throw new IllegalStateException("A MasterKey is tried on this thread already.");
        }
        final AtomicReference<Installed> trial = new AtomicReference<>(new Installed(Map.of(version, material), version));
        final T result;
        boolean kept = false;
        TRIAL.set(trial);
        try {
            result = check.get();
            final Installed tried = trial.get();
            if (tried == null) {
                throw new EDSException(ReturnCode.CRYPTO_ERROR, LOCKED);
            }
            synchronized (installation) {
                final Installed current = installed.get();
                if (current == null) {
                    publish.run();
                    installed.set(tried);
                    kept = true;
                } else if (!material.equals(current.material(version))) {
                    LOGGER.warn("The unlock of MasterKey version {} lost to a different key, current version {}.", version, current.current());
                    throw new IllegalActionException(UNLOCK_CHANGED);
                } else if ((starting != null) && material.equals(starting.key) && has(current, starting.key)) {
                    // The start may still fail: the stone then keeps the key, with the settings which were checked here.
                    publish.run();
                    starting.taken = true;
                }
            }
        } finally {
            TRIAL.remove();
            if (!kept) {
                discard(material, trial.get());
            }
        }

        return result;
    }

    /** Wipes the keys of a trial which is not installed: the one tried, and those loaded beside it unless the trial locked itself. */
    private static void discard(final Material material, final Installed tried) {
        material.wipe();
        if (tried != null) {
            tried.versions().values().forEach(Material::wipe);
        }
    }

    /** Whether the installed keys, null for a locked stone, have the current key with this key check value. */
    private static boolean isCurrent(final Installed keys, final String kcv) {
        return (keys != null) && keys.material().kcv().equals(kcv);
    }

    private static boolean isLoaded(final Installed keys, final int version) {
        return (keys != null) && keys.versions().containsKey(version);
    }

    /**
     * Wipes the secret of the next MasterKey of installed keys which were taken out. Called after the update which took
     * them out, with what it gave back, never within it, as an update may run twice.
     */
    private static void forgetNext(final Installed gone) {
        if ((gone != null) && (gone.next() != null)) {
            gone.next().wipe();
        }
    }

    /** The keys this thread works with: those it tries (see {@link #unlockIf}), else those of the stone. */
    private AtomicReference<Installed> keys() {
        final AtomicReference<Installed> trial = TRIAL.get();

        return (trial != null) ? trial : installed;
    }

    private static Set<Integer> withVersion(final Set<Integer> versions, final int version) {
        final Set<Integer> more = new HashSet<>(versions);
        more.add(version);

        return Set.copyOf(more);
    }

    /**
     * Tells which versions of the MasterKey the database has, loaded here or not.
     *
     * @param versions The versions of the rows of {@code eds_masterkey}
     */
    public void setKnownVersions(final Collection<Integer> versions) {
        known.set(Set.copyOf(versions));
    }

    /**
     * Loads one more version beside the current one: the one which replaces it, or the one which it replaced
     * until nothing is sealed with it any more. What is written is still sealed with the current version.
     *
     * <p>It is loaded only beside the current key it was given with, which the caller names by the key check value of the
     * material in its hand, or the one it read before anything else. What is not added is wiped.</p>
     *
     * @param material The material of the version
     * @param version  The version
     * @param beside   The key check value of the current key it was given with
     * @return True if it was added, false if that key is not the current one any more
     * @throws EDSException if EDS is locked
     */
    public boolean addVersion(final Material material, final int version, final String beside) {
        boolean added = false;
        try {
            current();
            added = isCurrent(keys().getAndUpdate(keys -> isCurrent(keys, beside)
                    ? keys.withVersions(plus(keys.versions(), version, material)) : keys), beside);
        } finally {
            if (!added) {
                material.wipe();
            }
        }
        if (added) {
            known.updateAndGet(versions -> withVersion(versions, version));
        }

        return added;
    }

    /**
     * Seals what is written with the version which replaces the current one, from {@link #newerDelayMillis()} after
     * now on: the database has it as the next one (it is committed), and the other stones load it meanwhile. So what
     * the writers write during a replacement is of the new version: the job which seals the stored values anew comes
     * to an end however much is written, and a stone which misses the take-over writes nothing with the old version.
     * A version which isn't loaded, isn't newer than the current one, or is the newer one already, changes nothing.
     *
     * @param version The version which replaces the current one
     */
    public void writeNewer(final int version) {
        final long from = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(NEWER_DELAY_MILLIS.get());
        keys().updateAndGet(keys -> ((keys == null) || (version <= keys.current()) || (version == keys.newer()) || !keys.versions().containsKey(version))
                ? keys : new Installed(keys.versions(), keys.current(), version, from, keys.next()));
    }

    /**
     * The version which seals what is written now on threads which don't seal with another (the job does).
     *
     * @return The version, 0 while EDS is locked
     */
    public int getWriteVersion() {
        final Installed keys = keys().get();

        return (keys == null) ? 0 : keys.writing(System.nanoTime());
    }

    /**
     * How long a stone waits before it seals with the version which replaces the current one.
     *
     * @return Milliseconds
     */
    public static long newerDelayMillis() {
        return NEWER_DELAY_MILLIS.get();
    }

    /**
     * Sets how long a stone waits before it seals with the version which replaces the current one; for the tests.
     *
     * @param millis Milliseconds
     */
    public static void setNewerDelayMillis(final long millis) {
        NEWER_DELAY_MILLIS.set(millis);
    }

    private static Map<Integer, Material> plus(final Map<Integer, Material> versions, final int version, final Material material) {
        final Map<Integer, Material> more = new HashMap<>(versions);
        more.put(version, material);

        return Map.copyOf(more);
    }

    /**
     * Makes a loaded version the current one, which seals what is written from now on.
     *
     * @param version The version, which must be loaded
     * @throws EDSException if EDS is locked
     * @throws CryptoException if the version isn't loaded
     */
    public void switchTo(final int version) {
        current();
        // Whether the version is loaded is asked within the update: the keys may be others than a moment ago.
        final Installed before = keys().getAndUpdate(keys -> isLoaded(keys, version) ? keys.switchedTo(version) : keys);
        if (!isLoaded(before, version)) {
            throw new CryptoException("The MasterKey version " + version + " is not loaded.");
        }
        if (version > before.current()) {
            forgetNext(before);
        }
    }

    /**
     * Lets go of a version which nothing is sealed with any more: only one older than the current one. Neither the
     * current one nor one which replaces it is let go: what is written may be sealed with it, and only the take-over
     * of the replacement makes it the current one.
     *
     * @param version The version
     * @return True if it was loaded, and is gone
     */
    public boolean retire(final int version) {
        final Installed before = keys().get();
        if ((before == null) || (version >= before.current()) || !before.versions().containsKey(version)) {
            return false;
        }
        // The update may run again when another thread changed the versions meanwhile: the last run counts.
        final AtomicBoolean removed = new AtomicBoolean(false);
        keys().updateAndGet(keys -> {
            removed.set(false);
            if ((keys == null) || (version >= keys.current()) || !keys.versions().containsKey(version)) {
                return keys;
            }
            final Map<Integer, Material> fewer = new HashMap<>(keys.versions());
            fewer.remove(version);
            removed.set(true);
            return keys.withVersions(Map.copyOf(fewer));
        });

        return removed.get();
    }

    /**
     * Whether a version of the MasterKey is loaded.
     *
     * @param version The version
     * @return True if it is
     */
    public boolean isLoaded(final int version) {
        return isLoaded(keys().get(), version);
    }

    /**
     * The keys of a loaded version, for a seal of two versions ({@link RowSeal#signWithBoth}). They stay the stone's: the caller
     * neither keeps nor wipes them.
     *
     * @param version The version
     * @return The keys, or null if the version isn't loaded
     */
    public Material loadedMaterial(final int version) {
        final Installed keys = keys().get();

        return (keys == null) ? null : keys.material(version);
    }

    /**
     * The versions which are loaded, which are one while the MasterKey is as it is, two while it is being replaced.
     *
     * @return The versions, lowest first
     */
    public List<Integer> loadedVersions() {
        final Installed keys = keys().get();

        return (keys == null) ? List.of() : keys.versions().keySet().stream().sorted().toList();
    }

    /**
     * Runs something in which what is sealed is sealed with another loaded version than the current one: the job which
     * seals the stored values anew. Other threads go on with the current version.
     *
     * @param version The version to seal with, which must be loaded
     * @param action  What to run on this thread
     */
    public void sealingWith(final int version, final Runnable action) {
        if (!isLoaded(version)) {
            throw new CryptoException("The MasterKey version " + version + " is not loaded.");
        }
        WRITING.set(version);
        try {
            action.run();
        } finally {
            WRITING.remove();
        }
    }

    /**
     * The version which seals what is written on this thread now: the override of the job, else the version which
     * seals what is written of the installed keys which the caller holds (the current one, or the one which replaces
     * it, see {@link #writeNewer}), so the key and the version of one seal are always of the same snapshot.
     *
     * @param keys The installed MasterKeys the caller works with
     * @return The version
     */
    static int writeVersion(final Installed keys) {
        final Integer override = WRITING.get();

        return (override != null) ? override : keys.writing(System.nanoTime());
    }

    /**
     * The version of the MasterKey which sealed a stored value.
     *
     * @param sealed The stored value, Base64 encoded
     * @return The version, or -1 if the text isn't a sealed value
     */
    public static int versionOf(final String sealed) {
        if ((sealed == null) || (sealed.length() < HEADER_CHARS)) {
            return -1;
        }
        try {
            final byte[] header = Base64.getDecoder().decode(sealed.substring(0, HEADER_CHARS));
            return ((header[0] & 0xFF) == ValueSeal.FORMAT) ? (((header[1] & 0xFF) << 8) | (header[2] & 0xFF)) : -1;
        } catch (IllegalArgumentException _) {
            return -1;
        }
    }

    /**
     * The text with which every stored value which the version sealed begins: its format and its version, which are the
     * first four characters of the Base64 text.
     *
     * @param version The version
     * @return The first characters of each value it sealed
     */
    public static String headerOf(final int version) {
        return Base64.getEncoder().encodeToString(ValueSeal.header(version));
    }

    /**
     * Sets the secret of the MasterKey which is to replace this one, whatever the stone holds; for the tests. A locked
     * stone holds none, and stays without.
     *
     * @param secret The secret, which is copied; null forgets it
     */
    public void setNextSecret(final byte[] secret) {
        final NextSecret other = (secret == null) ? null : new NextSecret(secret);
        forgetNext(installed.getAndUpdate(keys -> (keys == null) ? null : keys.withNext(other)));
    }

    /**
     * Keeps the secret of the MasterKey which is to replace this one, in memory, until the replacement is done: only
     * beside the current key it was given with, and only if the stone holds none. Both are looked at in the update
     * which keeps it, so of two different secrets at once one is refused. The same secret again is a success.
     *
     * @param secret The secret, which is copied
     * @param beside The key check value of the current key which the secret was given beside
     * @return Whether the stone holds the secret now, or why it doesn't
     */
    public Kept keepNextSecret(final byte[] secret, final String beside) {
        final NextSecret mine = new NextSecret(secret);
        final Installed before = installed.getAndUpdate(keys -> (isCurrent(keys, beside) && (keys.next() == null)) ? keys.withNext(mine) : keys);
        final Kept kept;
        if (!isCurrent(before, beside)) {
            kept = Kept.KEY_CHANGED;
        } else if ((before.next() == null) || before.next().is(secret)) {
            kept = Kept.HELD;
        } else {
            kept = Kept.ANOTHER;
        }
        if ((kept != Kept.HELD) || (before.next() != null)) {
            mine.wipe();
        }

        return kept;
    }

    /**
     * The secret of the MasterKey which is to replace this one.
     *
     * @param beside The key check value of the current key which the caller works with
     * @return A copy of the secret, or null if this stone holds none, or has another current key
     */
    public byte[] getNextSecret(final String beside) {
        final Installed keys = keys().get();

        return (isCurrent(keys, beside) && (keys.next() != null)) ? keys.next().copy() : null;
    }

    /**
     * Whether this stone holds the secret of the MasterKey which is to replace this one; for the tests.
     *
     * @return True if it does
     */
    public boolean hasNextSecret() {
        final Installed keys = keys().get();

        return (keys != null) && (keys.next() != null);
    }

    /**
     * Removes the MasterKey from memory, which locks EDS; the secret of the next one, which was held beside it, goes too.
     */
    public void lock() {
        forgetNext(keys().getAndSet(null));
    }

    /**
     * Removes the MasterKey from memory, as {@link #lock()}, if it is the one with this key check value, and leaves any other. A first
     * setup whose transaction did not commit takes out its own key so, and not one which another request installed
     * meanwhile: the key check value is derived from a random salt, so it names one setup; and a look at the database
     * locks only the key it began with. Works on the installed
     * keys of the stone, not those a thread tries, as it may run on a thread of the transaction manager.
     *
     * @param kcv The key check value of the key to remove
     * @return True if it was the current key, and EDS is locked now
     */
    public boolean lockIfInstalled(final String kcv) {
        final Installed before = installed.getAndUpdate(keys -> isCurrent(keys, kcv) ? null : keys);
        final boolean locked = isCurrent(before, kcv);
        if (locked) {
            forgetNext(before);
        }

        return locked;
    }

    public boolean isUnlocked() {
        return keys().get() != null;
    }

    public int getVersion() {
        final Installed current = keys().get();
        return (current == null) ? 0 : current.current();
    }

    public String getKcv() {
        return current().material().kcv();
    }

    byte[] getHmacKey() {
        return current().material().hmacKey();
    }

    /**
     * Seals what the stones which share a database say to each other
     * (RUNTIME.md, "The channel"), with a subkey of its own
     * for each message, derived from the MasterKey: only a stone with the
     * MasterKey can read it, or make it.
     *
     * @param aad   What the seal also holds to, which the reader must give again
     * @param plain What is said
     * @return The sealed message
     * @throws EDSException if EDS is locked
     */
    public byte[] sealForPeers(final byte[] aad, final byte[] plain) {
        return seal(Purpose.PEERS, aad, plain);
    }

    /**
     * Reads what {@link #sealForPeers} sealed.
     *
     * @param aad    As given when it was sealed
     * @param sealed What was sealed
     * @return What was said
     * @throws EDSException if EDS is locked
     * @throws CryptoException if it wasn't sealed with this MasterKey, or with this aad
     */
    public byte[] openFromPeers(final byte[] aad, final byte[] sealed) {
        // Anybody who can write to the database can send a message: what it names can't lock the stone.
        return open(Purpose.PEERS, aad, sealed, false);
    }

    /**
     * Seals a value with a subkey of its own, of the current version of the MasterKey.
     *
     * @param purpose What the value is for
     * @param aad     Where the value belongs: the subkey and the seal both hold to it
     * @param plain   The value
     * @return The sealed value, with its format, its version and its salt
     * @throws EDSException if EDS is locked
     */
    byte[] seal(final Purpose purpose, final byte[] aad, final byte[] plain) {
        final Installed keys = current();
        final int version = writeVersion(keys);
        final Material material = keys.material(version);
        if (material == null) {
            throw new CryptoException("The MasterKey version " + version + " is not loaded.");
        }

        return ValueSeal.seal(material.purposeKey(purpose), purpose.label(), version, aad, plain);
    }

    /**
     * Opens a sealed value which was read from the database, with the version which sealed it.
     *
     * @param purpose What the value is for
     * @param aad     Where the value belongs, as given when it was sealed
     * @param sealed  The sealed value
     * @return The value
     * @throws EDSException if EDS is locked
     * @throws CryptoException if the value is of an unknown format or version, or is not what was sealed here
     */
    byte[] open(final Purpose purpose, final byte[] aad, final byte[] sealed) {
        return open(purpose, aad, sealed, true);
    }

    /**
     * Opens a sealed value with the version which sealed it.
     *
     * @param purpose What the value is for
     * @param aad     Where the value belongs, as given when it was sealed
     * @param sealed  The sealed value
     * @param stored  True if the value was read from the database, false if it came from anywhere else (a request, a
     *                message on the channel of the stones): only a stored value of a version the stone lacks locks it
     * @return The value
     * @throws EDSException if EDS is locked
     * @throws CryptoException if the value is of an unknown format or version, or is not what was sealed here
     */
    byte[] open(final Purpose purpose, final byte[] aad, final byte[] sealed, final boolean stored) {
        final Installed keys = current();
        final int version = ValueSeal.versionOf(sealed);
        final Material material = keys.material(version);
        if (material == null) {
            throw unavailable(keys, version, stored);
        }

        return ValueSeal.open(material.purposeKey(purpose), purpose.label(), aad, sealed);
    }

    /**
     * Whether the database has a version of the MasterKey, loaded here or not.
     *
     * @param version The version
     * @return True if it has
     */
    boolean isKnownVersion(final int version) {
        return known.get().contains(version);
    }

    /**
     * Whether a version which isn't loaded here is one which the database has and which is newer than the current
     * one: a value of it shows that this stone lacks a key which the database uses now. An older version which isn't
     * loaded was let go of (or never loaded, see {@code MasterKeyManager}), and a value of it is only a bad value.
     *
     * @param keys    The installed keys the value was read with
     * @param version The version
     * @return True if they lack it
     */
    boolean lacksNewer(final Installed keys, final int version) {
        return (version > keys.current()) && !isLoaded(keys, version) && isKnownVersion(version);
    }

    /**
     * What a stone does which finds a value which a version of the MasterKey sealed, which it doesn't have. If the
     * database has that version, newer than the current one, and the value was read from the database, this stone
     * was started without a key which the database needs (the source of the new MasterKey, after it took over): it
     * is locked, and says so, so nothing is done with half of the database; a restart with the sources it needs puts it
     * right. Only the keys which the value was read with are locked, the stone's or those this thread tries: a stone which
     * has another current key by now keeps it. A value which came from anywhere else (a request, a message on the channel of the stones) was checked
     * by nobody, and doesn't lock it; nor does a version which the database doesn't have, or an older one: those are
     * only bad values.
     *
     * @param read    The installed keys the value was read with
     * @param version The version of the value
     * @param stored  True if the value was read from the database
     * @return The exception for the caller to throw
     */
    CryptoException unavailable(final Installed read, final int version, final boolean stored) {
        String message = "The value is sealed with the MasterKey version " + version + ", which is not loaded.";
        if (stored && lacksNewer(read, version)) {
            final String kcv = read.material().kcv();
            final Installed before = keys().getAndUpdate(keys -> mustLock(keys, kcv, version) ? null : keys);
            if (mustLock(before, kcv, version)) {
                LOGGER.error("This stone does not have the MasterKey version {}, which the database uses now: it is locked. Restart it with the sources of "
                        + "both, while the replacement runs (EDS_MASTERKEY_URL and EDS_MASTERKEY_NEXT_URL), or with the new one alone after it, or give "
                        + "both with the MasterKey request.", version);
                message += " The stone is locked until it is started with that MasterKey.";
            } else {
                // It has a next MasterKey, and loads the version when it is told if that is the key which replaces the current one; or it
                // has loaded the version, was given another MasterKey, or is locked already, since the value was read. No reason to lock it.
                message += " The stone has a next MasterKey and loads it if it is the one of this version (else its log says so), "
                        + "or its MasterKey changed or it was locked meanwhile: try again.";
            }
        }

        return new CryptoException(message);
    }

    /** Whether the keys are still those with this check value, lack the version, and hold no secret to load it with. */
    private static boolean mustLock(final Installed keys, final String kcv, final int version) {
        return isCurrent(keys, kcv) && (keys.next() == null) && !isLoaded(keys, version);
    }

    /**
     * The installed MasterKey, for an encryption or decryption which needs
     * both its key and its version.
     *
     * @return The installed MasterKey
     * @throws EDSException if EDS is locked
     */
    Installed current() {
        final Installed current = keys().get();
        if (current == null) {
            throw new EDSException(ReturnCode.CRYPTO_ERROR, LOCKED);
        }

        return current;
    }

    /**
     * <p>Reads the secret of the MasterKey from its source. The
     * source may be given before anyone is authenticated (a locked stone
     * can't check a passphrase without the MasterKey), so it is held
     * tight:</p>
     * <ul>
     *   <li>only {@code file:} without a host (a regular file, not a device,
     *   a pipe or a directory) and {@code https:} (no redirects);</li>
     *   <li>at most {@value #MAX_SECRET_BYTES} bytes;</li>
     *   <li>{@value #DEADLINE_MILLIS} ms for it all, the TLS handshake and
     *   the headers included: it is read in a thread of its own, which is
     *   interrupted at the deadline (a virtual thread's socket closes);</li>
     *   <li>at most {@value #MAX_FETCHES} at the same time; another is
     *   refused at once, so slow sources can't hold the stone's database
     *   connections.</li>
     * </ul>
     *
     * <p>A failure gives a fixed message, with the kind of the failure
     * only: the message of the cause may hold the URL with its secret,
     * so neither it nor the cause is passed on.</p>
     *
     * @param masterKeyUrl URL of the source
     * @return The secret
     * @throws EDSException with NETWORK_ERROR, if it can't be read
     */
    public static byte[] readMasterKeySecretFromUrl(final String masterKeyUrl) {
        return awaitFetch(startFetch(sourceOf(masterKeyUrl), true, false));
    }

    /**
     * Reads the secret as {@link #readMasterKeySecretFromUrl(String)} does, for a source
     * which a request named, not the operator: unless private
     * addresses are allowed, an {@code https:} source must be at a public address ({@link #isPublic}), not a
     * loopback, private, link-local or reserved one, nor one which carries such an IPv4 address (NAT64, 6to4), so
     * the stone can't be made to knock on the doors of its own network. Every address the name
     * resolves to is checked. A {@code file:} source which the group or other users of the computer may read, or
     * which another user owns, is refused ({@link MasterKeyFileMode#refuseIfExposed}): it is no secret, and a stone
     * set up with it could be read by anybody who has the database.
     *
     * @param masterKeyUrl     URL of the source
     * @param allowPrivate     True to read from the addresses which are not public too
     * @return The secret
     * @throws EDSException with NETWORK_ERROR, if it can't be read
     */
    public static byte[] readMasterKeySecretFromUrl(final String masterKeyUrl, final boolean allowPrivate) {
        return awaitFetch(startFetch(sourceOf(masterKeyUrl), allowPrivate, true));
    }

    /**
     * How long a failed read of a source which somebody not yet authenticated named lasts at least, in
     * milliseconds: the time of the read which takes longest, so that the time of the answer tells nothing of
     * the address, the port or the file (a closed port answers at once, a silent address after the
     * deadline). For the tests, which shorten it.
     *
     * @param millis The time
     */
    public static void setUnauthenticatedFailureMillis(final long millis) {
        FAILURE_MILLIS.set(millis);
    }

    /**
     * The time a failed read of a source which somebody not yet authenticated named lasts at least.
     *
     * @return Milliseconds
     */
    public static long unauthenticatedFailureMillis() {
        return FAILURE_MILLIS.get();
    }

    /**
     * Whether a read of a source for somebody not yet authenticated may start now: one at most in each
     * {@link #DEADLINE_MILLIS}, so nobody can keep the places to read sources from the Stone
     * Administrator who has the same source to read, which they do with the secret itself.
     *
     * @return True if it may
     */
    public static boolean startUnauthenticatedRead() {
        final long now = System.nanoTime();
        final long last = LAST_UNAUTHENTICATED.get();

        return ((last == NEVER) || (now - last >= TimeUnit.MILLISECONDS.toNanos(DEADLINE_MILLIS))) && LAST_UNAUTHENTICATED.compareAndSet(last, now);
    }

    /** Forgets the last read for somebody not yet authenticated, for the tests. */
    public static void forgetUnauthenticatedRead() {
        LAST_UNAUTHENTICATED.set(NEVER);
    }

    /**
     * <p>Whether an address is one of the public internet. An IPv4 address is not, if it is in one of the ranges of
     * the IANA special-purpose registry which aren't reachable on the internet: this network (0.0.0.0/8), private
     * (RFC 1918), carrier grade NAT (100.64.0.0/10), loopback, link-local, the IETF protocol assignments
     * (192.0.0.0/24), the documentation and benchmarking ranges, the old 6to4 relay (192.88.99.0/24), multicast,
     * the reserved 240.0.0.0/4 and the broadcast address.</p>
     *
     * <p>An IPv6 address is public only in the global unicast range (2000::/3), so the any-local, loopback, mapped and
     * IPv4-compatible (::/96), discard, unique local, link-local, site-local and multicast addresses are not; within
     * it not the IETF protocol assignments (2001::/23, Teredo among them), the documentation ranges (2001:db8::/32,
     * 3fff::/20), and a 6to4 address (2002::/16) only if the IPv4 address within it is public. A NAT64 address
     * (64:ff9b::/96) is public if the IPv4 address within it is; the local NAT64 range (64:ff9b:1::/48) is not.</p>
     *
     * @param address The address
     * @return True if it is public
     */
    static boolean isPublic(final InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        final byte[] bytes = address.getAddress();

        return (bytes.length == IPV4_BYTES) ? isPublicIpv4(bytes, 0) : isPublicIpv6(bytes);
    }

    private static boolean isPublicIpv6(final byte[] bytes) {
        if (NAT64.contains(bytes, 0)) {
            return isPublicIpv4(bytes, bytes.length - IPV4_BYTES);
        }
        if (SIX_TO_FOUR.contains(bytes, 0)) {
            return isPublicIpv4(bytes, 2);
        }

        return GLOBAL_UNICAST.contains(bytes, 0) && NOT_PUBLIC_IPV6.stream().noneMatch(range -> range.contains(bytes, 0));
    }

    private static boolean isPublicIpv4(final byte[] bytes, final int offset) {
        return NOT_PUBLIC_IPV4.stream().noneMatch(range -> range.contains(bytes, offset));
    }

    /**
     * A range of addresses: the first bytes of its prefix, and how many of its bits count.
     *
     * @param prefix The prefix, as many bytes as it covers
     * @param bits   The length of the prefix in bits
     */
    record Range(byte[] prefix, int bits) {

        static Range of(final int bits, final int... prefix) {
            final byte[] bytes = new byte[prefix.length];
            for (int i = 0; i < prefix.length; i++) {
                bytes[i] = (byte) prefix[i];
            }

            return new Range(bytes, bits);
        }

        boolean contains(final byte[] address, final int offset) {
            final int whole = bits / Byte.SIZE;
            for (int i = 0; i < whole; i++) {
                if (address[offset + i] != prefix[i]) {
                    return false;
                }
            }
            final int rest = bits % Byte.SIZE;
            final int mask = (BYTE_MASK << (Byte.SIZE - rest)) & BYTE_MASK;

            return (rest == 0) || ((address[offset + whole] & mask) == (prefix[whole] & mask));
        }

        @Override
        public boolean equals(final Object other) {
            return (other instanceof Range(final byte[] otherPrefix, final int otherBits)) && (bits == otherBits) && Arrays.equals(prefix, otherPrefix);
        }

        @Override
        public int hashCode() {
            return (31 * Arrays.hashCode(prefix)) + bits;
        }

        @Override
        public String toString() {
            return "Range[" + Arrays.toString(prefix) + '/' + bits + ']';
        }
    }

    private static void checkPublic(final String host) throws IOException {
        for (final InetAddress address : InetAddress.getAllByName(host)) {
            if (!isPublic(address)) {
                throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (the address is not a public one).");
            }
        }
    }

    /**
     * Starts the reading in a virtual thread of its own, if fewer than
     * {@value #MAX_FETCHES} are read; the thread gives its permit back when
     * it ends, also if it is cancelled before it ran.
     */
    private static Future<byte[]> startFetch(final URI uri, final boolean allowPrivate, final boolean requestNamed) {
        if (!FETCHES.tryAcquire()) {
            throw new EDSException(ReturnCode.NETWORK_ERROR, SOURCES_BUSY);
        }
        final FutureTask<byte[]> task = new FutureTask<>(() ->
                "file".equals(uri.getScheme().toLowerCase(Locale.ROOT)) ? readFile(Path.of(uri), requestNamed) : readHttps(uri.toURL(), allowPrivate));
        try {
            Thread.ofVirtual().name("masterkey-source").start(() -> {
                try {
                    task.run();
                } finally {
                    FETCHES.release();
                }
            });
        } catch (RuntimeException e) {
            FETCHES.release();
            throw e;
        }

        return task;
    }

    // java:S1166 - the cause is left out on purpose: its message may hold
    // the URL, and with it the secret.
    @SuppressWarnings("java:S1166")
    private static byte[] awaitFetch(final Future<byte[]> fetch) {
        if (Thread.currentThread().isInterrupted()) {
            // A read which is already done is not noticed as interrupted by get().
            fetch.cancel(true);
            throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (interrupted).");
        }
        try {
            return fetch.get(DEADLINE_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException _) {
            fetch.cancel(true);
            throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (it took longer than " + DEADLINE_MILLIS + " ms).");
        } catch (InterruptedException _) {
            fetch.cancel(true);
            Thread.currentThread().interrupt();
            throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (interrupted).");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof EDSException failure) {
                throw failure;
            }
            throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (" + e.getCause().getClass().getSimpleName() + ").");
        }
    }

    // The cause is left out, as above: it may hold the URL.
    private static URI sourceOf(final String masterKeyUrl) {
        final URI uri;
        try {
            uri = new URI(masterKeyUrl);
        } catch (URISyntaxException _) {
            throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (URISyntaxException).");
        }
        final String scheme = (uri.getScheme() == null) ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        final boolean file = "file".equals(scheme) && (uri.getRawAuthority() == null);
        if (!file && !"https".equals(scheme)) {
            // A file: URL with a host would be a share on that host (UNC).
            throw new EDSException(ReturnCode.NETWORK_ERROR, "The MasterKey source must be a file: URL without a host, or an https: URL.");
        }

        return uri;
    }

    // The path is the MasterKey source; only a regular file is read, and
    // what it holds only derives the MasterKey, it is never returned.
    private static byte[] readFile(final Path path, final boolean requestNamed) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (not a regular file).");
        }
        if (requestNamed) {
            MasterKeyFileMode.refuseIfExposed(path);
        } else {
            MasterKeyFileMode.warnIfExposed(path);
        }
        try (InputStream inputStream = Files.newInputStream(path)) {
            return readLimited(inputStream);
        }
    }

    // What the URL gives only derives the MasterKey, it is never returned.
    // Its scheme, size, time and number are limited, and it is read over TLS 1.3.
    @SuppressWarnings("findsecbugs:URLCONNECTION_SSRF_FD")
    private static byte[] readHttps(final URL url, final boolean allowPrivate) throws IOException {
        if (!allowPrivate) {
            checkPublic(url.getHost());
        }
        // The scheme is https (sourceOf), so this is an HTTPS connection.
        final HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
        try {
            connection.setSSLSocketFactory(new TlsThirteenSockets());
            connection.setConnectTimeout(TIMEOUT_MILLIS);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            final int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (HTTP " + status + ").");
            }
            if (connection.getContentLengthLong() > MAX_SECRET_BYTES) {
                throw tooLarge();
            }
            try (InputStream inputStream = connection.getInputStream()) {
                return readLimited(inputStream);
            }
        } finally {
            connection.disconnect();
        }
    }

    /**
     * Reads at most {@value #MAX_SECRET_BYTES} bytes, into one buffer which is wiped afterwards: the secret is left
     * only in the array which is returned, which the caller wipes.
     *
     * @param inputStream The source
     * @return The bytes
     * @throws IOException if reading fails
     * @throws EDSException if the source holds more
     */
    static byte[] readLimited(final InputStream inputStream) throws IOException {
        final byte[] buffer = new byte[MAX_SECRET_BYTES];
        try {
            int length = 0;
            int read = 0;
            while ((read != -1) && (length < buffer.length)) {
                read = inputStream.read(buffer, length, buffer.length - length);
                if (read > 0) {
                    length += read;
                }
            }
            if ((length == buffer.length) && (inputStream.read() != -1)) {
                throw tooLarge();
            }

            return Arrays.copyOf(buffer, length);
        } finally {
            Arrays.fill(buffer, (byte) 0);
        }
    }

    /**
     * @return How many more sources may be read now
     */
    static int availableFetches() {
        return FETCHES.availablePermits();
    }

    private static EDSException tooLarge() {
        return new EDSException(ReturnCode.NETWORK_ERROR, UNREADABLE + " (it holds more than " + MAX_SECRET_BYTES + " bytes).");
    }
}
