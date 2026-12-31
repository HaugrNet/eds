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
package net.haugr.eds.core.model;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.SanityFrequency;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.stream.PoolSize;

/**
 * <p>This Class holds the general settings for the EDS. All settings used by
 * the EDS are set with default values, which may or may not be overwritten,
 * depending on the underlying database. It is possible to extend the settings
 * with more values if Client Systems need certain information shared.</p>
 *
 * <p>By starting the EDS, the Settings are loaded from the Database, and
 * invoking the Settings Request will allow the Stone Administrator to change
 * the Settings. It is not possible for Circle Administrators to make any
 * Updates, since this may have impacts on the System.</p>
 *
 * <p>Once an EDS system is being actively used, i.e., there exist Member Accounts
 * other than the Stone Administrator, then the rules regarding the
 * non-updatable values will be enforced. Updatable fields may be changed, but
 * the EDS will only use them after a restart.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class Settings {

    /** The most failed passphrase attempts which may be allowed before a lock. */
    public static final int MAX_AUTH_FAILED_ATTEMPTS = 1000;
    /** The NIST minimum length of a passphrase, which the setting may only raise. */
    public static final int MIN_PASSPHRASE_LENGTH = 15;
    /** The longest minimum length of a passphrase a stone may ask for. */
    public static final int MAX_PASSPHRASE_LENGTH = 128;
    /** The lowest estimated entropy, in bits, of a passphrase, which the setting may only raise. */
    public static final int MIN_PASSPHRASE_ENTROPY_BITS = 64;
    /** The highest estimated entropy, in bits, a stone may ask of a passphrase. */
    public static final int MAX_PASSPHRASE_ENTROPY_BITS = 128;

    /** The longest window and lock of the authentication attempt limits, a day. */
    public static final int MAX_AUTH_MINUTES = 1440;
    /** The most passphrases checked at once which may be set. */
    public static final int MAX_CONCURRENT_PASSPHRASES = 1024;
    /** The most percent of the places to check passphrases which one source may hold. */
    public static final int MAX_SOURCE_SHARE_PERCENT = 100;
    /** The longest wait for a place to check a passphrase which may be set. */
    public static final int MAX_PASSPHRASE_WAIT_MILLIS = 60_000;

    /**
     * The fewest iterations for a passphrase which may be set. The settings request checks it; what is stored with a
     * passphrase or as the setting is checked as {@link #MAX_PBE_ITERATIONS} only (older accounts keep their iterations).
     */
    public static final int MIN_PBE_ITERATIONS = 100_000;
    /** The most iterations for a passphrase which may be set; each login of an account and each of an unknown name derives with them. */
    public static final int MAX_PBE_ITERATIONS = 5_000_000;
    /** The longest Session which may be set, a week, in minutes. */
    public static final int MAX_SESSION_TIMEOUT_MINUTES = 10_080;
    /** The longest validity of an invitation which may be set, 30 days, in hours. */
    public static final int MAX_INVITATION_TIMEOUT_HOURS = 720;
    /** The largest object (content upload) which may be set, 1000 MiB. */
    public static final long MAX_OBJECT_SIZE = 1_048_576_000L;
    /** The largest inline content (the JSON data field) which may be set, 64 MiB. */
    public static final long MAX_INLINE_SIZE = 67_108_864L;
    /** The largest ceiling of all stored content which may be set, 1 PiB. */
    public static final long MAX_TOTAL_SIZE = 1_125_899_906_842_624L;

    /** The most attempts at an account which are tried without delay which may be set. */
    public static final int MAX_AUTH_DELAY_FREE_ATTEMPTS = 1000;
    /** The longest base and longest delay of the attempts at an account which may be set, a minute. */
    public static final int MAX_AUTH_DELAY_MILLIS = 60_000;
    /** The most requests which may wait for their delay at once which may be set. */
    public static final int MAX_AUTH_DELAY_WAITING = 1024;

    /** The most downloads at once which may be set, for the stone and for a Member. */
    public static final int MAX_STREAMS = 1000;
    /** The longest wait for a client to take what is written to it which may be set, an hour. */
    public static final int MAX_STREAM_WRITE_TIMEOUT_SECONDS = 3600;
    /** The highest slowest pace of an upload or a download which may be set, 100 MiB a second. */
    public static final int MAX_STREAM_MIN_RATE = 104_857_600;

    private static Settings instance = null;
    private static final Object LOCK = new Object();

    private final Properties properties = new Properties();
    // Only the startup transaction changes this flag. Ending it must never undo a failed readiness check.
    private volatile boolean loadingMasterKey;
    /** Taken by {@link #orderedUpdate} and by the copy of all settings, so a copy holds one update as a whole. */
    private final Object publication = new Object();
    /** The number of the last update which took its place, and of the last which was set. */
    private long issued;
    private long published;

    /** Taken by {@link #raise}: private, as Settings is reached by everybody through {@link #getInstance()}. */
    private final Object raising = new Object();

    /**
     * Private Constructor, EDS uses one shared instance ({@link #getInstance()});
     * {@link #independent()} makes another for the tests.
     */
    private Settings() {
        for (final StandardSetting setting : StandardSetting.values()) {
            set(setting, setting.getValue());
        }
    }

    /**
     * A Settings of its own, with the default values, which is not the one of
     * {@link #getInstance()}: changing it changes nothing for the rest of EDS.
     * It is for the tests, which must change settings without affecting the
     * others, for the code which compares settings, and for the unlock of a
     * locked stone, which writes an account with the settings as they are
     * stored before the shared instance is set from them. Everything else in
     * EDS uses {@link #getInstance()}.
     *
     * @return A new Settings with the defaults
     */
    public static Settings independent() {
        return new Settings();
    }

    public static Settings getInstance() {
        synchronized (LOCK) {
            if (instance == null) {
                instance = new Settings();
            }

            return instance;
        }
    }

    // =========================================================================
    // Generic Settings Methods
    // =========================================================================

    /**
     * Orders local updates while the caller holds the database lock of the settings.
     * Only the returned action advances the published revision, so a rollback cannot
     * suppress an earlier commit. The action must only update memory.
     *
     * @param update Publishes the complete settings seen under the lock
     * @return The action to run after commit, or immediately for a reload
     */
    public Runnable orderedUpdate(final Runnable update) {
        final long revision;
        synchronized (publication) {
            issued++;
            revision = issued;
        }

        return () -> {
            synchronized (publication) {
                if (revision > published) {
                    update.run();
                    published = revision;
                }
            }
        };
    }

    public void set(final StandardSetting key, final String value) {
        set(key.getKey(), value);
    }

    public void set(final String key, final String value) {
        properties.setProperty(key, value);
    }

    /**
     * Sets a value which is a floor: not when it applies as less than the one held. The comparison and the setting
     * are one step, also for a caller which does not come through {@link #orderedUpdate}.
     *
     * @param key   The floor
     * @param value The new value
     * @param min   The lowest value which the stone applies
     * @param max   The highest value which the stone applies
     */
    public void raise(final StandardSetting key, final String value, final int min, final int max) {
        synchronized (raising) {
            if (bounded(key, get(key.getKey()), min, max) > bounded(key, value, min, max)) {
                return;
            }
            set(key, value);
        }
    }

    public String get(final String key) {
        return properties.getProperty(key);
    }

    public Map<String, String> get() {
        final Map<String, String> copy = new ConcurrentHashMap<>(16);

        synchronized (publication) {
            properties.forEach((key, value) -> copy.put((String) key, (String) value));
        }

        return copy;
    }

    public Set<String> keys() {
        return properties.stringPropertyNames();
    }

    public void remove(final String key) {
        properties.remove(key);
    }

    // =========================================================================
    // Specific Setting Getter Methods
    // =========================================================================

    public KeyAlgorithm getSymmetricAlgorithm() {
        return KeyAlgorithm.valueOf(get(StandardSetting.SYMMETRIC_ALGORITHM.getKey()));
    }

    public KeyAlgorithm getAsymmetricAlgorithm() {
        return KeyAlgorithm.valueOf(get(StandardSetting.ASYMMETRIC_ALGORITHM.getKey()));
    }

    public KeyAlgorithm getPasswordAlgorithm() {
        return KeyAlgorithm.valueOf(get(StandardSetting.PBE_ALGORITHM.getKey()));
    }

    /**
     * The iterations for the passphrases which are made now, and for the
     * derivation made for an unknown name when no account is whole (else the
     * highest count in use, which a refusal of any name takes); a stored value above
     * {@link #MAX_PBE_ITERATIONS} (a new one is refused) gives the ceiling,
     * so no stored value makes a request take minutes. The floor
     * {@link #MIN_PBE_ITERATIONS} is the one of the request which changes the
     * setting, not checked here.
     *
     * @return Iterations
     */
    public Integer getPasswordIterations() {
        return Math.min(Integer.parseInt(get(StandardSetting.PBE_ITERATIONS.getKey()).trim()), MAX_PBE_ITERATIONS);
    }

    public HashAlgorithm getHashAlgorithm() {
        return HashAlgorithm.valueOf(get(StandardSetting.HASH_ALGORITHM.getKey()));
    }

    public Locale getLocale() {
        return Locale.forLanguageTag(get(StandardSetting.EDS_LOCALE.getKey()));
    }

    /**
     * Text becomes bytes as UTF-8, always: passphrases, and the associated
     * data of every key and object. It was a setting, but another character
     * set made every stored key unreadable, so nobody could log in to set it
     * back.
     *
     * @return UTF-8
     */
    public static Charset getCharset() {
        return StandardCharsets.UTF_8;
    }

    public boolean hasShowAllCircles() {
        return Boolean.parseBoolean(get(StandardSetting.SHOW_CIRCLES.getKey()).trim());
    }

    public boolean hasShareTrustees() {
        return Boolean.parseBoolean(get(StandardSetting.SHOW_TRUSTEES.getKey()).trim());
    }

    /**
     * Whether replacing the declaration of a feature needs the passphrase in the request: false by default.
     *
     * @return True if a Session is not enough
     */
    public boolean hasPassphraseForActs() {
        return Boolean.parseBoolean(get(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE.getKey()).trim());
    }

    /**
     * Whether Members have an account recovery code: true by default.
     *
     * @return True if codes are made and accepted
     */
    public boolean hasRecovery() {
        return Boolean.parseBoolean(get(StandardSetting.RECOVERY_ENABLED.getKey()).trim());
    }

    public boolean hasSanityStartup() {
        return Boolean.parseBoolean(get(StandardSetting.SANITY_STARTUP.getKey()).trim());
    }

    /**
     * When the regular sanity check runs. A value which is none, as someone may
     * have written into the row of a locked stone, counts as nightly.
     *
     * @return The frequency
     */
    public SanityFrequency getSanityFrequency() {
        final SanityFrequency frequency = SanityFrequency.find(get(StandardSetting.SANITY_FREQUENCY.getKey()));

        return (frequency == null) ? SanityFrequency.NIGHTLY : frequency;
    }

    public Integer getSanityInterval() {
        return Integer.valueOf(get(StandardSetting.SANITY_INTERVAL.getKey()).trim());
    }

    /**
     * Days until the next rotation of a Circle Secret (RUNTIME.md, "Rotating a
     * Circle Secret"); 0 for none but those asked for.
     *
     * @return Days
     */
    public int getCircleSecretRotationDays() {
        return Integer.parseInt(get(StandardSetting.CIRCLE_SECRET_ROTATION_DAYS.getKey()).trim());
    }

    /**
     * When the next rotation of a Circle Secret is due, counted from now.
     *
     * @return The time, or null if the period is 0
     */
    public LocalDateTime nextCircleSecretRotation() {
        final int days = getCircleSecretRotationDays();
        return (days > 0) ? Utilities.newDate().plusDays(days) : null;
    }

    public int getCircleSecretRotationThreads() {
        return Math.max(1, Integer.parseInt(get(StandardSetting.CIRCLE_SECRET_ROTATION_THREADS.getKey()).trim()));
    }

    public Integer getInvitationTimeout() {
        return Integer.valueOf(get(StandardSetting.INVITATION_TIMEOUT.getKey()).trim());
    }

    /** Pending invitations of new names per chain of invited Members; 0 for no limit. */
    public int getInvitationMaxPending() {
        return Integer.parseInt(get(StandardSetting.INVITATION_MAX_PENDING.getKey()).trim());
    }

    /** Invitations of new names per chain of invited Members in an hour; 0 for no limit. */
    public int getInvitationMaxPerHour() {
        return Integer.parseInt(get(StandardSetting.INVITATION_MAX_PER_HOUR.getKey()).trim());
    }

    public long getStreamMaxObjectSize() {
        return Long.parseLong(get(StandardSetting.STREAM_MAX_OBJECT_SIZE.getKey()).trim());
    }

    public int getStreamTransactionTimeout() {
        return Integer.parseInt(get(StandardSetting.STREAM_TRANSACTION_TIMEOUT.getKey()).trim());
    }

    public long getDataMaxInlineSize() {
        return Long.parseLong(get(StandardSetting.DATA_MAX_INLINE_SIZE.getKey()).trim());
    }

    public long getDataMaxTotalSize() {
        return Long.parseLong(get(StandardSetting.DATA_MAX_TOTAL_SIZE.getKey()).trim());
    }

    public int getSanityMaxPercent() {
        return Integer.parseInt(get(StandardSetting.SANITY_MAX_PERCENT.getKey()).trim());
    }

    public int getStreamReadBatchSize() {
        return Integer.parseInt(get(StandardSetting.STREAM_READ_BATCH_SIZE.getKey()).trim());
    }

    public Integer getSessionTimeout() {
        return Integer.valueOf(get(StandardSetting.SESSION_TIMEOUT.getKey()).trim());
    }

    /**
     * The fewest characters of a new passphrase of an account, 15 (the NIST
     * minimum) to {@link #MAX_PASSPHRASE_LENGTH}.
     *
     * @return Minimum length
     */
    public int getPassphraseMinLength() {
        return boundedSetting(StandardSetting.PASSPHRASE_MIN_LENGTH, MIN_PASSPHRASE_LENGTH, MAX_PASSPHRASE_LENGTH);
    }

    /**
     * The lowest estimated entropy, in bits, of a new passphrase of an
     * account, 64 to {@link #MAX_PASSPHRASE_ENTROPY_BITS}.
     *
     * @return Minimum bits
     */
    public int getPassphraseMinEntropyBits() {
        return boundedSetting(StandardSetting.PASSPHRASE_MIN_ENTROPY_BITS, MIN_PASSPHRASE_ENTROPY_BITS, MAX_PASSPHRASE_ENTROPY_BITS);
    }

    public int getSessionMaxPerMember() {
        return Math.max(1, Integer.parseInt(get(StandardSetting.SESSION_MAX_PER_MEMBER.getKey()).trim()));
    }

    /**
     * The number of failed passphrase attempts allowed within the window
     * before an account is locked, 0 to {@link #MAX_AUTH_FAILED_ATTEMPTS};
     * 0 turns the lock off.
     *
     * @return Maximum failed attempts, or 0 when the lock is off
     */
    public int getAuthMaxFailedAttempts() {
        return boundedSetting(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, 0, MAX_AUTH_FAILED_ATTEMPTS);
    }

    /**
     * The window, in minutes, in which the failed attempts are counted,
     * 1 to {@link #MAX_AUTH_MINUTES}.
     *
     * @return Failed-attempt window in minutes
     */
    public int getAuthFailedWindowMinutes() {
        return boundedSetting(StandardSetting.AUTH_FAILED_WINDOW_MINUTES, 1, MAX_AUTH_MINUTES);
    }

    /**
     * How long, in minutes, an account stays locked after too many failed
     * attempts, 1 to {@link #MAX_AUTH_MINUTES}; the lock heals itself
     * when the time passes.
     *
     * @return Lockout time in minutes
     */
    public int getAuthLockoutMinutes() {
        return boundedSetting(StandardSetting.AUTH_LOCKOUT_MINUTES, 1, MAX_AUTH_MINUTES);
    }

    /**
     * Reads a setting of a limit, which every check of a passphrase or
     * download reads: a stored value which isn't a number gives the default,
     * and one out of range the nearest limit, so no stored value can stop the
     * logins with a passphrase, lock an account for good, or stop all
     * downloads. A new value is checked when it is set (SettingManager).
     */
    private int boundedSetting(final StandardSetting setting, final int min, final int max) {
        return bounded(setting, get(setting.getKey()), min, max);
    }

    /**
     * What the stone applies for a value of a limit: none (null) or one which isn't a number gives the default, and
     * a number out of range the nearest limit. The one place which does it, so what a request compares with is exactly
     * what a check of a passphrase applies.
     *
     * @param setting The setting, which has the default
     * @param value   The value as stored or held, or null for none
     * @param min     The lowest value
     * @param max     The highest value
     * @return The value the stone applies
     */
    public static int bounded(final StandardSetting setting, final String value, final int min, final int max) {
        int number;
        try {
            number = Integer.parseInt((value != null) ? value.trim() : setting.getValue());
        } catch (NumberFormatException _) {
            number = Integer.parseInt(setting.getValue());
        }

        return Math.clamp(number, min, max);
    }

    /**
     * The attempts at the same account name which are tried one after the
     * other without delay, 0 to {@link #MAX_AUTH_DELAY_FREE_ATTEMPTS}.
     *
     * @return Attempts without delay
     */
    public int getAuthDelayFreeAttempts() {
        return boundedSetting(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, 0, MAX_AUTH_DELAY_FREE_ATTEMPTS);
    }

    /**
     * The time, in milliseconds, which the answer to the first delayed wrong
     * passphrase of an account waits for the one before it, and which doubles with each
     * further, 0 to {@link #MAX_AUTH_DELAY_MILLIS}; 0 switches the delay off.
     *
     * @return Milliseconds, or 0 when the delay is off
     */
    public int getAuthDelayBaseMillis() {
        return boundedSetting(StandardSetting.AUTH_DELAY_BASE_MILLIS, 0, MAX_AUTH_DELAY_MILLIS);
    }

    /**
     * The longest time, in milliseconds, which an attempt at an account is
     * delayed, 1 to {@link #MAX_AUTH_DELAY_MILLIS}.
     *
     * @return Milliseconds
     */
    public int getAuthDelayMaxMillis() {
        return boundedSetting(StandardSetting.AUTH_DELAY_MAX_MILLIS, 1, MAX_AUTH_DELAY_MILLIS);
    }

    /**
     * The most requests which wait for their delay at once, 1 to
     * {@link #MAX_AUTH_DELAY_WAITING}; a further attempt which would wait is
     * answered at once as a wrong passphrase.
     *
     * @return Requests
     */
    public int getAuthDelayMaxWaiting() {
        return boundedSetting(StandardSetting.AUTH_DELAY_MAX_WAITING, 1, MAX_AUTH_DELAY_WAITING);
    }

    /**
     * How many passphrases are checked at once, 1 to
     * {@link #MAX_CONCURRENT_PASSPHRASES}; 0, the default, gives half the
     * processors, at least one.
     *
     * @return Passphrases checked at once
     */
    public int getAuthConcurrentPassphrases() {
        final int configured = boundedSetting(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, 0, MAX_CONCURRENT_PASSPHRASES);
        return (configured > 0) ? configured : Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
    }

    /**
     * How many of the places to check passphrases one source holds at most:
     * {@code eds.auth.source.share.percent} of them, 1 to 100 percent,
     * rounded up, so at least one.
     *
     * @return Places a source holds at most
     */
    public int getAuthSourceShare() {
        final int percent = boundedSetting(StandardSetting.AUTH_SOURCE_SHARE_PERCENT, 1, MAX_SOURCE_SHARE_PERCENT);
        final int places = getAuthConcurrentPassphrases();

        return Math.clamp((long) Math.ceil(places * percent / 100.0), 1, places);
    }

    /**
     * How many requests of one source wait for their turn in the delay of the
     * attempts at once: {@code eds.auth.source.share.percent} of
     * {@code eds.auth.delay.max.waiting}, rounded up, so at least one.
     *
     * @return Requests of a source which wait at once, at most
     */
    public int getAuthDelaySourceWaiting() {
        final int percent = boundedSetting(StandardSetting.AUTH_SOURCE_SHARE_PERCENT, 1, MAX_SOURCE_SHARE_PERCENT);
        final int waiting = getAuthDelayMaxWaiting();

        return Math.clamp((long) Math.ceil(waiting * percent / 100.0), 1, waiting);
    }

    /**
     * How long, in milliseconds, a request waits for a place to check its
     * passphrase, before it is answered as busy, 0 to
     * {@link #MAX_PASSPHRASE_WAIT_MILLIS}.
     *
     * @return Milliseconds
     */
    public int getAuthPassphraseWaitMillis() {
        return boundedSetting(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, 0, MAX_PASSPHRASE_WAIT_MILLIS);
    }

    /**
     * How many content downloads the stone streams at once, 0 to
     * {@link #MAX_STREAMS}; 0 for no limit. A download holds a connection of
     * the database and a thread while it is written, so a limit is held at the
     * pool of connections less its reserve ({@link PoolSize#budget(int)}).
     *
     * @return Downloads at once
     */
    public int getStreamMaxDownloads() {
        return boundedSetting(StandardSetting.STREAM_MAX_DOWNLOADS, 0, Math.min(MAX_STREAMS, PoolSize.budget(PoolSize.size())));
    }

    /**
     * How many content downloads a Member has at once, 0 to
     * {@link #MAX_STREAMS}; 0 for no limit.
     *
     * @return Downloads at once of one Member
     */
    public int getStreamMaxDownloadsPerMember() {
        return boundedSetting(StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER, 0, MAX_STREAMS);
    }

    /**
     * How long, in seconds, a download waits for the client to take what is
     * written to it, before it is ended, 1 to
     * {@link #MAX_STREAM_WRITE_TIMEOUT_SECONDS}.
     *
     * @return Seconds
     */
    public int getStreamWriteTimeoutSeconds() {
        return boundedSetting(StandardSetting.STREAM_WRITE_TIMEOUT, 1, MAX_STREAM_WRITE_TIMEOUT_SECONDS);
    }

    /**
     * The slowest pace, in bytes a second, at which an upload or a download
     * moves its content on average after the write timeout, 0 (none) to
     * {@link #MAX_STREAM_MIN_RATE}.
     *
     * @return Bytes a second, 0 for no floor
     */
    public int getStreamMinRate() {
        return boundedSetting(StandardSetting.STREAM_MIN_RATE, 0, MAX_STREAM_MIN_RATE);
    }

    public String getStoneName() {
        final String name = get(StandardSetting.STONE_NAME.getKey());
        return ((name == null) || name.isBlank()) ? null : name.trim();
    }

    public long getStatusLoadInterval() {
        return Long.parseLong(get(StandardSetting.STATUS_LOAD_INTERVAL.getKey()).trim());
    }

    public long getStatusInventoryInterval() {
        return Math.max(1, Long.parseLong(get(StandardSetting.STATUS_INVENTORY_INTERVAL.getKey()).trim()));
    }

    public long getDownloadTokenLifetime() {
        return Long.parseLong(get(StandardSetting.DOWNLOAD_TOKEN_LIFETIME.getKey()).trim());
    }

    /**
     * The origins which may call the stone from a browser.
     *
     * @return The origins as set, empty if none is allowed
     */
    public String getCORS() {
        final String origins = get(StandardSetting.CORS.getKey());
        return (origins != null) ? origins.trim() : "";
    }

    /** Pause ordinary requests while startup loads a key and checks the settings. */
    public void loadingMasterKey(final boolean loading) {
        loadingMasterKey = loading;
    }

    public boolean isReady() {
        return !loadingMasterKey && Boolean.parseBoolean(get(StandardSetting.IS_READY.getKey()).trim());
    }
}
