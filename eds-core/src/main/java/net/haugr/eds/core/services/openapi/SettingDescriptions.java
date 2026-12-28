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
package net.haugr.eds.core.services.openapi;

import java.util.EnumMap;
import java.util.Map;
import net.haugr.eds.core.enums.StandardSetting;

/**
 * <p>What each standard setting means, for the settings table in the OpenAPI
 * specification. The keys and defaults come from {@link StandardSetting};
 * every value must have an entry here, which {@code SettingDescriptionsTest}
 * enforces.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SettingDescriptions {

    private static final Map<StandardSetting, String> DESCRIPTIONS = new EnumMap<>(StandardSetting.class);

    static {
        DESCRIPTIONS.put(StandardSetting.SYMMETRIC_ALGORITHM, "Algorithm for the Circle keys and data encryption. Must be a symmetric algorithm known to EDS.");
        DESCRIPTIONS.put(StandardSetting.ASYMMETRIC_ALGORITHM, "Algorithm for the Members' key pairs. Must be an asymmetric algorithm known to EDS.");
        DESCRIPTIONS.put(StandardSetting.PBE_ALGORITHM, "Algorithm for deriving keys from passphrases.");
        DESCRIPTIONS.put(StandardSetting.PBE_ITERATIONS, "Iterations for deriving keys from new passphrases, 100000 to 5000000. Each account keeps the iterations of its passphrase.");
        DESCRIPTIONS.put(StandardSetting.HASH_ALGORITHM, "Algorithm for the checksums of new content; stored content keeps the algorithm it was written with.");
        DESCRIPTIONS.put(StandardSetting.EDS_LOCALE, "Locale for formatting.");
        DESCRIPTIONS.put(StandardSetting.SHOW_CIRCLES, "If true, every Member can list all Circles, not only their own.");
        DESCRIPTIONS.put(StandardSetting.SHOW_TRUSTEES, "If true, Members can see all Circles of another Member, not only the shared ones. "
                + "As any Member can list all Members, every account then sees every Circle of the stone and who is in it, "
                + "though not its data; for small groups where everybody knows everybody.");
        DESCRIPTIONS.put(StandardSetting.SANITY_STARTUP, "If true, the sanity check also runs after each start of EDS, in the background.");
        DESCRIPTIONS.put(StandardSetting.SANITY_FREQUENCY, "When the regular sanity check runs: hourly, nightly (02:00 UTC), or a day of the week, "
                + "monday to sunday, for once a week at 02:00 UTC on that day.");
        DESCRIPTIONS.put(StandardSetting.SANITY_INTERVAL, "Age in days, 0 to 3650, from which a Data Object is checked again, counted from its last check or write; "
                + "0 switches all sanity checks off.");
        DESCRIPTIONS.put(StandardSetting.SESSION_TIMEOUT, "Lifetime of a session, in minutes, 5 to 10080 (a week).");
        DESCRIPTIONS.put(StandardSetting.SESSION_MAX_PER_MEMBER, "Sessions a Member may have at a time, 1 to 1000, one per login; a further login ends the one that expires first.");
        DESCRIPTIONS.put(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "Failed passphrase attempts allowed within the window before an account is locked, 0 to 1000; 0 disables the limit.");
        DESCRIPTIONS.put(StandardSetting.AUTH_FAILED_WINDOW_MINUTES, "The window, in minutes, in which the failed passphrase attempts are counted, 1 to 1440.");
        DESCRIPTIONS.put(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "How many passphrases are checked at once, 1 to 1024; 0 (the default) for half the processors. "
                + "A passphrase check (PBKDF2) costs about a fifth of a CPU-second, so this keeps CPU for everything else when many arrive at once.");
        DESCRIPTIONS.put(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "Wrong passphrases for the same account name which are answered without delay, 0 to 1000; "
                + "the answer to each further wrong one waits for the one before it (see eds.auth.delay.base.millis). A right passphrase is never delayed.");
        DESCRIPTIONS.put(StandardSetting.AUTH_DELAY_BASE_MILLIS, "The time, in milliseconds, which the answer to the first wrong passphrase after the free ones waits for the one before it; "
                + "it doubles with each further, "
                + "up to eds.auth.delay.max.millis, and an accepted passphrase ends it. 0 to 60000; 0 switches the delay off. It never locks an account.");
        DESCRIPTIONS.put(StandardSetting.AUTH_DELAY_MAX_MILLIS, "The longest time, in milliseconds, the answer to a wrong passphrase waits, 1 to 60000; a right passphrase never waits.");
        DESCRIPTIONS.put(StandardSetting.AUTH_DELAY_MAX_WAITING, "Most requests which wait for their delay at once, 1 to 1024; of one source at most its share (eds.auth.source.share.percent); "
                + "a further attempt which would wait is answered at once as a wrong passphrase.");
        DESCRIPTIONS.put(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "How long, in milliseconds, a request waits for a place to check its passphrase "
                + "before it is answered as busy (503), 0 to 60000.");
        DESCRIPTIONS.put(StandardSetting.AUTH_SOURCE_SHARE_PERCENT, "The share, in percent, of the places to check passphrases which one source (the address a request comes from) "
                + "holds at most, 1 to 100, at least one place; a source over it waits in a short queue or is answered as busy (503), so one source cannot take all places.");
        DESCRIPTIONS.put(StandardSetting.AUTH_ACTS_NEED_PASSPHRASE, "If true, replacing the declaration of a feature needs the passphrase of the Stone Administrator in the request "
                + "(`POST /features/declareFeature`), and a Session alone is refused, as the new declaration reaches the entries of every Circle which has the feature. "
                + "If false (the default), a Session is enough. It decides this act only: the others which need the passphrase always do.");
        DESCRIPTIONS.put(StandardSetting.AUTH_LOCKOUT_MINUTES, "How long, in minutes, an account stays locked after too many failed attempts, 1 to 1440; the lock then heals itself.");
        DESCRIPTIONS.put(StandardSetting.DOWNLOAD_TOKEN_LIFETIME, "Lifetime of a download token for the content of one Data Object, in minutes, 1 to 1440; at most the rest of the Session.");
        DESCRIPTIONS.put(StandardSetting.RECOVERY_ENABLED, "If true (the default), every account gets an account recovery code, shown once to its Member, "
                + "with which a forgotten passphrase is replaced, and a Member may ask for a new one. If false, no code is made and none is accepted, "
                + "so the passphrase is the only way into an account; codes made before stay dormant, and work again if the setting is switched on.");
        DESCRIPTIONS.put(StandardSetting.PASSPHRASE_MIN_LENGTH, "Fewest characters of a new passphrase of an account, 15 to 128; 15 (the default) is the NIST minimum. "
                + "The Stone Administrator may raise it, never set it below its current value; it never applies to an account which exists, only to a passphrase chosen afterwards.");
        DESCRIPTIONS.put(StandardSetting.PASSPHRASE_MIN_ENTROPY_BITS, "Lowest estimated entropy, in bits, of a new passphrase of an account, 64 to 128; 64 is the default. "
                + "The Stone Administrator may raise it, never set it below its current value; it never applies to an account which exists, "
                + "only to a passphrase chosen afterwards. The MasterKey source always needs 128 bits.");
        DESCRIPTIONS.put(StandardSetting.INVITATION_TIMEOUT, "Lifetime of an invitation, in hours, 1 to 720.");
        DESCRIPTIONS.put(StandardSetting.INVITATION_MAX_PENDING, "Invitations of new names which a Member who is not an administrator, with everybody invited by them "
                + "and by those, may have pending at once, 0 to 10000; 20 is the default, 0 means no limit. The Stone Administrator and the accounts with the role ADMIN are not limited.");
        DESCRIPTIONS.put(StandardSetting.INVITATION_MAX_PER_HOUR, "Invitations of new names which a Member who is not an administrator, with everybody invited by them "
                + "and by those, may make in an hour, 0 to 10000; 10 is the default, 0 means no limit.");
        DESCRIPTIONS.put(StandardSetting.CIRCLE_SECRET_ROTATION_DAYS, "Days from a new Circle, or the end of a rotation, until the Circle Secret is rotated again, 0 to 36500; "
                + "0 rotates only after a Trustee left or was removed, or when a Circle administrator asks. A changed value applies from a Circle's next rotation on.");
        DESCRIPTIONS.put(StandardSetting.CIRCLE_SECRET_ROTATION_THREADS, "Data Objects re-encrypted at a time by the rotation of a Circle Secret, 1 to 64.");
        DESCRIPTIONS.put(StandardSetting.STREAM_MAX_OBJECT_SIZE, "Largest content upload, in bytes, 1 to 1048576000 (default 1000 MiB); the HTTP layer's body limit must allow it.");
        DESCRIPTIONS.put(StandardSetting.STREAM_TRANSACTION_TIMEOUT, "Transaction timeout for content uploads and downloads, in seconds, 1 to 86400.");
        DESCRIPTIONS.put(StandardSetting.DATA_MAX_INLINE_SIZE, "Largest content in the JSON data field, in bytes, 1 to 67108864 (64 MiB; default 10 MiB); larger content uses the content endpoints.");
        DESCRIPTIONS.put(StandardSetting.DATA_MAX_TOTAL_SIZE, "Ceiling for all stored content together, in bytes of encrypted content plus 1024 bytes counted for each object "
                + "(file, folder, thumbnail, entry; a Circle counts as several), so the data which fits is somewhat less. "
                + "0 (default) means 2 GiB on a test system (in-memory H2) and 250 GiB on a production system; "
                + "a positive value sets it explicitly, at most 1 PiB. Writes beyond it fail with 507. "
                + "It must not be smaller than eds.data.max.inline.size, which is not checked: content which would take the total beyond it is refused, "
                + "except a replacement which doesn't raise the total, and setting the ceiling back lifts that.");
        DESCRIPTIONS.put(StandardSetting.SANITY_MAX_PERCENT, "The most one sanity run reads, in percent of the storage capacity (eds.data.max.total.size), 1 to 100; "
                + "100 for no limit. A run always checks at least one Data Object; the next run goes on with the oldest which is left.");
        DESCRIPTIONS.put(StandardSetting.STREAM_READ_BATCH_SIZE, "Bytes of a part which content is stored in, and so written or read per query "
                + "when streaming content; 1 to 16 MiB, kept within 64 KiB and 16 MiB, and used for content written after a change.");
        DESCRIPTIONS.put(StandardSetting.STREAM_MAX_DOWNLOADS, "Content downloads and uploads the stone streams at once, together, 0 to 1000; 0 for no limit. "
                + "Each holds a connection of the database and a thread while it runs, so a value above the pool of connections "
                + "(EDS_DB_POOL_SIZE, default 30) less its reserve is held at that, which keeps the rest for everything else. One beyond it is answered 503.");
        DESCRIPTIONS.put(StandardSetting.STREAM_MAX_DOWNLOADS_PER_MEMBER, "Content downloads and uploads one Member has at once, together, 0 to 1000; 0 for no limit. "
                + "A browser reads six at once. One beyond it is answered 503.");
        DESCRIPTIONS.put(StandardSetting.STREAM_WRITE_TIMEOUT, "Seconds a download waits for the client to take what is written to it, 1 to 3600, before it is ended "
                + "and its connection of the database is given back; also the grace at the start of the slowest pace (eds.stream.min.bytes.per.second).");
        DESCRIPTIONS.put(StandardSetting.STREAM_MIN_RATE, "The slowest pace, in bytes a second, at which an upload or a download moves its content on average, "
                + "after eds.stream.write.timeout.seconds at the start, 0 to 104857600; 0 switches it off. A client which is slower is ended, so it can't hold "
                + "its place and connection of the database for the whole transaction by moving a little now and then.");
        DESCRIPTIONS.put(StandardSetting.STONE_NAME, "The name of the stone, at most 64 characters, for those who look after several stones; it is told with the status only. Empty for none.");
        DESCRIPTIONS.put(StandardSetting.STATUS_LOAD_INTERVAL, "Seconds between two samples of the load for the status, 0 to 3600; 0 switches the gathering off.");
        DESCRIPTIONS.put(StandardSetting.STATUS_INVENTORY_INTERVAL, "Minutes between two samples of the inventory for the status, 1 to 10080.");
        DESCRIPTIONS.put(StandardSetting.CORS, "The origins of pages which may call the stone from a browser (CORS), separated by commas or blanks: each https://host "
                + "with an optional port, or http:// on localhost, 127.0.0.1 or [::1]; no path, neither * nor null. Empty, the default, allows none.");
        DESCRIPTIONS.put(StandardSetting.IS_READY, "Internal: false while EDS isn't ready, e.g. while the database is unavailable. Set by EDS only; can't be changed with this request.");
    }

    private SettingDescriptions() {
        // Utility class, no instances.
    }

    /**
     * Returns the description of the given setting.
     *
     * @param setting The standard setting
     * @return The description, or an empty string if none is defined
     */
    static String of(final StandardSetting setting) {
        return DESCRIPTIONS.getOrDefault(setting, "");
    }
}
