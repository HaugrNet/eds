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
package net.haugr.eds.core.enums;

import java.util.Objects;

/**
 * <p>The EDS Standard Settings.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public enum StandardSetting {

    SYMMETRIC_ALGORITHM("eds.crypto.symmetric.algorithm", "AES_GCM_256"),
    ASYMMETRIC_ALGORITHM("eds.crypto.asymmetric.algorithm", "MLKEM1024_P384"),
    PBE_ALGORITHM("eds.crypto.pbe.algorithm", "PBE_GCM_256"),
    // OWASP Password Storage Cheat Sheet recommendation for PBKDF2-HMAC-SHA512
    PBE_ITERATIONS("eds.crypto.pbe.iterations", "210000"),
    HASH_ALGORITHM("eds.crypto.hash.algorithm", "SHA_512"),
    EDS_LOCALE("eds.system.locale", "EN"),
    // Members only see the Circles they are in, unless set to true.
    SHOW_CIRCLES("eds.show.all.circles", Switch.OFF),
    // Members only see the Circles they share with another Member, unless
    // set to true, which shows every Circle of every Member.
    SHOW_TRUSTEES("eds.show.trustees", Switch.OFF),
    SANITY_STARTUP("eds.sanity.check.startup", "true"),
    SANITY_INTERVAL("eds.sanity.check.interval.days", "180"),
    SESSION_TIMEOUT("eds.session.timeout.minutes", "480"),
    // Sessions a Member may have at a time (BEHAVIOUR.md, "Sessions and
    // download tokens"); a further login ends the one that expires first.
    SESSION_MAX_PER_MEMBER("eds.session.max.per.member", "10"),
    // Authentication attempt limits. After this many failed passphrase
    // attempts within the window, an account is locked for the lockout time.
    // 0 (the default) disables the feature, so nothing is ever locked.
    AUTH_MAX_FAILED_ATTEMPTS("eds.auth.max.failed.attempts", "0"),
    // The window in which failed attempts are counted, and how long a lock
    // then lasts; the lock heals itself, so no account is ever locked for good.
    AUTH_FAILED_WINDOW_MINUTES("eds.auth.failed.window.minutes", "15"),
    AUTH_LOCKOUT_MINUTES("eds.auth.lockout.minutes", "15"),
    // The delay which guards every account against guessing without locking
    // anybody out: after this many attempts in a row, each further attempt at
    // the same account name is tried a time after the one before it, which
    // starts at the base time and doubles, up to the longest time. A base
    // time of 0 switches the delay off. At most so many requests wait at
    // once (LoginDelay).
    AUTH_DELAY_FREE_ATTEMPTS("eds.auth.delay.free.attempts", "3"),
    AUTH_DELAY_BASE_MILLIS("eds.auth.delay.base.millis", "100"),
    AUTH_DELAY_MAX_MILLIS("eds.auth.delay.max.millis", "5000"),
    AUTH_DELAY_MAX_WAITING("eds.auth.delay.max.waiting", "64"),
    // How many passphrases are checked at once (PBKDF2, which costs about a
    // fifth of a CPU-second each), 0 for half the processors; and how long a
    // request waits for a place before it is answered as busy.
    AUTH_CONCURRENT_PASSPHRASES("eds.auth.concurrent.passphrases", "0"),
    AUTH_PASSPHRASE_WAIT_MILLIS("eds.auth.passphrase.wait.millis", "2000"),
    // The share of those places one source (the address a request comes from)
    // holds at most, in percent, at least one place: so one source can't take
    // them all (PassphraseLimit).
    AUTH_SOURCE_SHARE_PERCENT("eds.auth.source.share.percent", "25"),
    // Whether replacing the declaration of a feature needs the passphrase of
    // the Stone Administrator in the request, as it reaches the entries of
    // every Circle which has the feature (SECURITY.md). Off: a Session is enough.
    AUTH_ACTS_NEED_PASSPHRASE("eds.auth.acts.need.passphrase", Switch.OFF),
    // Lifetime of a download token for one Data Object (BEHAVIOUR.md, "Sessions
    // and download tokens"), at most the rest of the Session.
    DOWNLOAD_TOKEN_LIFETIME("eds.download.token.lifetime.minutes", "60"),
    INVITATION_TIMEOUT("eds.invitation.timeout.hours", "168"),
    // How many invitations of new names a chain of invited Members may have
    // pending, and make in an hour; 0: no limit. The Stone
    // Administrator and the accounts with the role ADMIN are not limited.
    INVITATION_MAX_PENDING("eds.invitation.max.pending", "20"),
    INVITATION_MAX_PER_HOUR("eds.invitation.max.per.hour", "10"),
    // Whether Members have an account recovery code, the paper with which a
    // forgotten passphrase is replaced (SECURITY.md). On: it is made for each
    // new account and any Member may ask for a new one. Off: the passphrase is
    // the only way into an account, and a code which exists is not accepted.
    RECOVERY_ENABLED("eds.recovery.enabled", "true"),
    // The floor for the passphrases of accounts (SECURITY.md): the NIST minimum
    // length and an estimated entropy of 64 bits. A Stone Administrator may
    // only raise them; the MasterKey source keeps its own, higher bar.
    PASSPHRASE_MIN_LENGTH("eds.passphrase.min.length", "15"),
    PASSPHRASE_MIN_ENTROPY_BITS("eds.passphrase.min.entropy.bits", "64"),
    // Rotating a Circle Secret (RUNTIME.md, "Rotating a Circle Secret"): the
    // days until the next rotation of a Circle, 0 for none but those a removal
    // asks for, and the objects re-encrypted at a time by the job of a Circle.
    CIRCLE_SECRET_ROTATION_DAYS("eds.circle.secret.rotation.days", "365"),
    CIRCLE_SECRET_ROTATION_THREADS("eds.circle.secret.rotation.threads", "2"),
    // Streaming of Data Object content, see RUNTIME.md, "Content as streams".
    // The maximum is 1000 MiB (the content is stored in parts, so no limit of
    // the database sets it); quarkus.http.limits.max-body-size must allow it.
    STREAM_MAX_OBJECT_SIZE("eds.stream.max.object.size", "1048576000"),
    STREAM_TRANSACTION_TIMEOUT("eds.stream.transaction.timeout.seconds", "3600"),
    STREAM_READ_BATCH_SIZE("eds.stream.read.batch.size", "4194304"),
    // A download holds a connection of the database and a thread while it is
    // written, so a client which doesn't read could hold them for good. The
    // downloads at once of the stone and of one Member (0: no limit), kept
    // well below the pool of connections (EDS_DB_POOL_SIZE, 30), and how long
    // a client may take to accept what is written to it (RUNTIME.md, "Places of
    // the streams").
    STREAM_MAX_DOWNLOADS("eds.stream.max.downloads", "16"),
    STREAM_MAX_DOWNLOADS_PER_MEMBER("eds.stream.max.downloads.per.member", "6"),
    STREAM_WRITE_TIMEOUT("eds.stream.write.timeout.seconds", "60"),
    // The slowest pace of an upload or a download, after the write timeout as
    // a grace at the start: a client which moves less on average is ended, so
    // it can't hold its place and connection for the whole transaction by
    // moving a little now and then (RateFloor). 0 switches it off.
    STREAM_MIN_RATE("eds.stream.min.bytes.per.second", "32768"),
    // Largest content for the JSON "data" field; larger content must use the
    // content endpoints (RUNTIME.md, "Content in JSON").
    DATA_MAX_INLINE_SIZE("eds.data.max.inline.size", "10485760"),
    // Ceiling for all stored (encrypted) content together, in bytes. 0 means
    // the default for the kind of system (2 GiB test, 250 GiB production).
    // Concurrent writes may exceed it by what they add together.
    DATA_MAX_TOTAL_SIZE("eds.data.max.total.size", "0"),
    // The most one sanity run reads, in percent of the ceiling above; 100 for
    // no limit. The next run goes on with the oldest which is left.
    SANITY_MAX_PERCENT("eds.sanity.check.max.percent", "100"),
    // When the regular sanity check runs, see SanityFrequency.
    SANITY_FREQUENCY("eds.sanity.check.frequency", "nightly"),
    // The name of the stone, which may be a technical one, for those who
    // look after several stones (STATUS.md). Told with the status only.
    STONE_NAME("eds.stone.name", ""),
    // Seconds between two samples of the load (STATUS.md); 0 switches the
    // gathering off.
    STATUS_LOAD_INTERVAL("eds.status.load.interval.seconds", "5"),
    // Minutes between two samples of the inventory, which are queries.
    STATUS_INVENTORY_INTERVAL("eds.status.inventory.interval.minutes", "60"),
    // The origins of pages which may call the stone from a browser; empty,
    // the default, allows none.
    CORS("eds.cors.value", ""),
    // The isReady setting is set by the StartUp bean, and thus not persisted.
    IS_READY("eds.is.ready", "true");

    // =========================================================================
    // Internal Functionality
    // =========================================================================

    private final String key;
    private final String value;

    StandardSetting(final String key, final String value) {
        this.key = key;
        this.value = value;
    }

    public String getKey() {
        return key;
    }

    public String getValue() {
        return value;
    }

    public static StandardSetting find(final String key) {
        StandardSetting found = null;

        for (final StandardSetting setting : StandardSetting.values()) {
            if (Objects.equals(setting.key, key)) {
                found = setting;
            }
        }

        return found;
    }

    /** What the settings which are off by default have in common; the constants above can't use one of the enum itself. */
    private static final class Switch {
        private static final String OFF = "false";
    }
}
