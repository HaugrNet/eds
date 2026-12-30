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
package net.haugr.eds.core.managers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.NameRule;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.SanityFrequency;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.Origins;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.entities.SettingEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The Setting Service allows for checking and updating existing Settings
 * and add new Settings, needed for Clients. Certain of the existing Settings
 * have a flag that will not allow them to be updated. Most settings may or can
 * be updated, but if the Flag is present, it is for a good reason - as it
 * prevents a change that can affect the system.</p>
 *
 * <p>The only entry which may not be altered here is whether EDS is ready,
 * which EDS sets itself. The name of the setting in which an older stone kept
 * the source of the MasterKey is reserved: the database keeps no source of it.
 * The PBE iterations count for new passphrases; each account keeps those of
 * its own.</p>
 *
 * <p>For the same reason, a request which <b>changes</b> settings can only be
 * made by the Stone Administrator. Since changing things must be strictly
 * limited. Reading them is open to every administrator.</p>
 *
 * <p>The Setting service is trying to be as error-tolerant as possible, meaning
 * that null Keys and null Values will be converted into empty Strings. If an
 * attempt at making updates to a Key, which is not permitted to be updated, an
 * error will occur.</p>
 *
 * <p>The settings in the memory of the stone are not changed by
 * {@link #perform}: it only prepares the settings as they are stored with
 * what it wrote, and takes their place in the order of the commits, as the
 * transaction may not commit. The caller sets them with
 * {@link #applyChanges()} once it has.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class SettingManager extends AbstractManager<CommonDao, SettingResponse, SettingRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(SettingManager.class);
    private static final Pattern PATTERN_NUMBER = Pattern.compile("\\d+");
    /** The length of a setting key and of its value: the columns of the table. */
    private static final int MAX_SETTING_LENGTH = 256;
    private static final int MAX_DIGITS_OF_LONG = 18;
    private static final String THE_VALUE_FOR = "The value for '";
    /** The settings which are floors of a passphrase: a request may only raise them, never lower them below the stored value. */
    private static final Set<StandardSetting> FLOORS = EnumSet.of(StandardSetting.PASSPHRASE_MIN_LENGTH, StandardSetting.PASSPHRASE_MIN_ENTROPY_BITS);

    /** The bounds of each floor, from the lowest to the highest value which the stone applies. */
    private record Bounds(int lowest, int highest) {
    }

    private static final Map<StandardSetting, Bounds> BOUNDS = Map.of(
            StandardSetting.PASSPHRASE_MIN_LENGTH, new Bounds(Settings.MIN_PASSPHRASE_LENGTH, Settings.MAX_PASSPHRASE_LENGTH),
            StandardSetting.PASSPHRASE_MIN_ENTROPY_BITS, new Bounds(Settings.MIN_PASSPHRASE_ENTROPY_BITS, Settings.MAX_PASSPHRASE_ENTROPY_BITS));

    /** Sets the settings of this request in the memory of the stone, in the order of the commits; null when it wrote nothing. */
    private Runnable publication;

    /** What the request wrote: shown in its answer, and part of what is set in the memory of the stone when its transaction commits. */
    private final Map<String, String> toSet = new HashMap<>();
    /** What the request deleted: not shown in its answer, and removed from the memory of the stone when its transaction commits. */
    private final Set<String> toRemove = new HashSet<>();

    private boolean storedChanges;

    public SettingManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new CommonDao(entityManager));
    }

    /** For the manager of the MasterKey, which sets the settings in its own transaction, with its own DAO. */
    SettingManager(final Settings settings, final CommonDao dao) {
        super(settings, dao);
    }

    /** Whether the request wrote or deleted a row. Refreshing this stone's memory alone changes no row. */
    public boolean hasStoredChanges() {
        return storedChanges;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SettingResponse perform(final SettingRequest request) {
        // Pre-checks, postponing destruction of credentials
        verifyRequest(request, Permission.SETTING);

        // Every administrator reads the settings, only the Stone Administrator changes them: a request which
        // carries settings is a change, also when the values equal the stored ones. Refused before anything
        // is looked at, so the answer tells an administrator nothing about the values. A change needs the passphrase
        // too, not a Session, after that.
        if (!request.getSettings().isEmpty()) {
            Arrays.fill(request.getCredential(), (byte) 0);
            requireStoneAdministrator();
            requirePassphrase(request, "change the settings");
        }

        // What is stored must be what the stone sealed, before anything is written on top of it: a change
        // would seal the rows of somebody else's change.
        if (!SettingsSeal.holds(dao.findAllAscending(SettingEntity.class, "id"))) {
            throw new RecordIntegrityException();
        }

        // Updating the Settings should be all or nothing. If only partially
        // updated, it may be impossible for the Stone Administrator to know if
        // the system behaves as expected. This means that the pre-checks must
        // cover all problems, so the actual update will not result in any other
        // issues.
        //   Before making the updates, the keys and values from the request
        // must therefore be inspected. The following method will do this and
        // return a new Map of keys & values for those that need updating.
        final Map<String, String> requested = checkRequest(request);

        // All issues should've been covered, meaning that we can now safely
        // update the settings in the DB & the Settings Object. The Stone
        // Administrator allowed it: its own row is held, and read anew first.
        //   A request which writes takes the lock of the settings, which a second change waits for, and decides what
        // changed under it, against the rows as the database holds them: another stone may have changed a value which
        // this one has not heard of yet, and writing the value which this one remembers is then a change. A floor is
        // only raised: the floors are read anew and compared, and nothing is written before a refusal.
        Map<String, String> stored = null;
        if (!requested.isEmpty()) {
            confirmAdministratorRole();
            dao.lockSettings();
            stored = storedSettings();
            final Map<String, String> changedEntries = changesAgainst(requested, stored);
            // What is written is valid, also a value which the memory of the stone holds and the rows do not.
            changedEntries.forEach(SettingManager::checkStandardSetting);
            checkFloorsNotLowered(changedEntries);
            processCheckedSettings(changedEntries);
            storedChanges = !changedEntries.isEmpty();
            if (storedChanges) {
                // A row added or taken away changes the names which are sealed.
                SettingsSeal.renew(dao);
            }
        }

        // All corrections have been made, now we can destroy the credentials
        Arrays.fill(request.getCredential(), (byte) 0);

        final SettingResponse response = new SettingResponse();
        final Map<String, String> snapshot = shown(stored);
        response.setSettings(snapshot);
        if (stored != null) {
            // A later commit may publish first. Its snapshot includes the earlier commit's other keys too.
            publication = settings.orderedUpdate(() -> publish(snapshot, true));
        }
        response.setAllowedValues(allowedValues());

        return response;
    }

    /**
     * Sets in the memory of the stone the settings as the request left them stored, unless a later commit or a
     * reload has set its own already. To be called when the transaction of the request has committed; it must
     * not throw there.
     */
    public void applyChanges() {
        if (publication != null) {
            publication.run();
            publication = null;
        }
    }

    /**
     * Sets the memory of the stone to the snapshot: what the snapshot does not hold goes.
     *
     * @param snapshot         The settings as they are stored
     * @param floorsOnlyRaised True for a stone which runs on checked settings (a change, a reload): a floor of a passphrase is
     *                         only raised; false where the memory was never checked (the start, an unlock): it is set as stored
     */
    private void publish(final Map<String, String> snapshot, final boolean floorsOnlyRaised) {
        for (final String key : settings.keys()) {
            if (!snapshot.containsKey(key)) {
                settings.remove(key);
            }
        }
        snapshot.forEach((key, value) -> setInMemory(key, value, floorsOnlyRaised));
    }

    private void setInMemory(final String key, final String value, final boolean floorsOnlyRaised) {
        final StandardSetting setting = StandardSetting.find(key);
        if (floorsOnlyRaised && (setting != null) && FLOORS.contains(setting)) {
            final Bounds bounds = BOUNDS.get(setting);
            settings.raise(setting, value, bounds.lowest(), bounds.highest());
        } else if (setting != StandardSetting.IS_READY) {
            settings.set(key, value);
        }
    }

    /** Refuses a floor below the one stored, which is read anew under the lock of the settings. */
    private void checkFloorsNotLowered(final Map<String, String> changedEntries) {
        for (final StandardSetting floor : FLOORS) {
            final String requested = changedEntries.get(floor.getKey());
            if (requested != null) {
                final int stored = storedFloor(floor);
                if (floorOf(floor, requested) < stored) {
                    throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + floor.getKey() + "' must be at least " + stored
                            + ": a floor of the stone is only raised, never lowered; use " + stored + " to " + BOUNDS.get(floor).highest() + '.');
                }
            }
        }
    }

    /** What the stone applies for the floor as stored: a row which is absent is the default, and the value is bounded as a passphrase is checked. */
    private int storedFloor(final StandardSetting floor) {
        final SettingEntity row = dao.findSettingByName(floor.getKey());
        String value = null;
        if (row != null) {
            // A query does not overwrite what the persistence context holds from the seal check.
            dao.refresh(row);
            value = row.getSetting();
        }

        return floorOf(floor, value);
    }

    private static int floorOf(final StandardSetting floor, final String value) {
        final Bounds bounds = BOUNDS.get(floor);

        return Settings.bounded(floor, value, bounds.lowest(), bounds.highest());
    }

    /**
     * The settings as they are once the request has committed: a request which wrote shows them as they are stored,
     * with what it wrote and deleted; one which only reads shows the memory of the stone.
     */
    private Map<String, String> shown(final Map<String, String> stored) {
        final Map<String, String> map = (stored == null) ? convert(settings) : new HashMap<>(stored);
        toRemove.forEach(map::remove);
        map.putAll(toSet);

        return map;
    }

    /**
     * Reads the settings from the database again, as another stone of the
     * database changed them (RUNTIME.md, "The channel"): what is
     * stored is set, a standard setting which is no longer stored goes back to
     * its default, and one which isn't standard goes. A floor of a passphrase
     * is only raised: a lower one which is stored counts from the next start,
     * or from the unlock of a stone which is locked.
     * Whether EDS is ready is the stone's own, and stays. The rows are read
     * under the lock of the settings, so this has its place in the order of
     * the commits.
     */
    public void reload() {
        final List<SettingEntity> rows = reloadRows();
        if (SettingsSeal.holds(rows)) {
            final Map<String, String> snapshot = snapshotOf(rows);
            settings.orderedUpdate(() -> publish(snapshot, true)).run();
        } else {
            LOGGER.error("The settings in the database failed their seal, the stone keeps the settings it has.");
        }
    }

    /**
     * Sets the memory of the stone from the settings of the database, where the memory holds what was read before
     * the MasterKey was there and was never checked: at the start, once the key is loaded, and at an unlock by
     * request. The rows are read under the lock of the settings, so this has its place in the order of the commits,
     * they are checked, and the rows which were checked are the ones which are set: every value as it is stored, a
     * floor of a passphrase too (lower or higher than the memory has it), as a start sets it; a standard setting
     * which is not stored has its default, and one which isn't standard and isn't stored goes. The source of the
     * MasterKey which an older stone stored is no setting of the memory. Whether EDS is ready is the stone's own, and
     * stays. Nothing is set if the rows fail their seal. The MasterKey must be loaded, or tried on this thread.
     *
     * @return The ordered memory update, or null if the rows failed their check. Only the winning unlock runs it.
     */
    Runnable adoptStored() {
        final List<SettingEntity> rows = lockedRows();
        Runnable update = null;
        if (SettingsSeal.holds(rows)) {
            final Map<String, String> snapshot = snapshotOf(rows);
            snapshot.remove(MasterKeyManager.STORED_SOURCE);
            update = settings.orderedUpdate(() -> publish(snapshot, false));
        }

        return update;
    }

    /**
     * The settings as the database holds them, in a Settings of their own, if the rows are what the stone sealed: every
     * value as it is stored, a standard setting which is not stored with its default, and whether EDS is ready as the
     * memory of the stone has it. No lock is taken and the memory of the stone is not touched: this is for the
     * request which unlocks a locked stone, which writes what it writes for an account with these, and sets the
     * memory at its end ({@link #adoptStored}). The MasterKey must be loaded, or tried on this thread.
     *
     * @return The settings as stored, or null if the rows fail their seal
     */
    Settings checkedCopy() {
        final List<SettingEntity> rows = dao.findAllAscending(SettingEntity.class, "id");
        Settings copy = null;
        if (SettingsSeal.holds(rows)) {
            final Map<String, String> snapshot = snapshotOf(rows);
            snapshot.remove(MasterKeyManager.STORED_SOURCE);
            copy = Settings.independent();
            snapshot.forEach(copy::set);
        }

        return copy;
    }

    /**
     * The rows of the settings, read under their lock and anew, also what the persistence context holds of them. The
     * wait for the lock is the one of every writer of the settings: this is the start or a request, not the thread
     * which delivers what the other stones say.
     */
    private List<SettingEntity> lockedRows() {
        List<SettingEntity> rows;
        try {
            dao.lockSettings();
            rows = dao.findAllAscending(SettingEntity.class, "id");
            // A query does not overwrite what the persistence context holds of the rows.
            rows.forEach(dao::refresh);
        } catch (RecordIntegrityException | EntityNotFoundException e) {
            // A missing manifest, or a row which went between the read and its refresh, must still reach the seal check
            // and its alarm: no rows, so the names do not hold.
            LOGGER.error("The settings manifest is missing, or a row of the settings went while they were read.", e);
            rows = List.of();
        }

        return rows;
    }

    private List<SettingEntity> reloadRows() {
        List<SettingEntity> rows;
        // The wait for the lock is limited, as that of a counted write is: this runs on the thread which delivers what the
        // other stones say, and one which holds the lock for long (the start mode) must not hold that thread. A wait
        // which ends at the limit fails the transaction; the caller logs it, and the stone keeps the settings it has.
        final long previous = dao.limitLockWait(LockTimeout.millis());
        try {
            dao.lockSettings();
            rows = dao.findAllAscending(SettingEntity.class, "id");
        } catch (RecordIntegrityException e) {
            // A missing manifest must still reach the seal check and its alarm.
            LOGGER.error("The settings manifest is missing.", e);
            rows = List.of();
        } finally {
            putBack(previous);
        }

        return rows;
    }

    /** Puts the limit back where the database keeps it for the connection; the failure of it must not hide what failed. */
    private void putBack(final long previous) {
        try {
            dao.restoreLockWait(previous);
        } catch (RuntimeException e) {
            LOGGER.debug("The limit on the wait for a lock could not be put back.", e);
        }
    }

    /**
     * Checks the keys and values of the request, before anything is locked. A value which differs from the memory of
     * the stone is checked as a standard setting.
     *
     * @return The keys and values as they are stored, trimmed
     */
    private Map<String, String> checkRequest(final SettingRequest request) {
        final Map<String, String> map = new ConcurrentHashMap<>();

        for (final Map.Entry<String, String> entry : request.getSettings().entrySet()) {
            final String key = trim(entry.getKey());
            if (isEmpty(key)) {
                throw new EDSException(ReturnCode.SETTING_WARNING, "Setting Keys may neither be null nor empty.");
            }
            if (SettingsSeal.isManifest(key) || MasterKeyManager.STORED_SOURCE.equals(key)) {
                throw new EDSException(ReturnCode.SETTING_WARNING, "The key '" + key + "' is reserved.");
            }

            final String value = trim(entry.getValue());
            if ((key.length() > MAX_SETTING_LENGTH) || ((value != null) && (value.length() > MAX_SETTING_LENGTH))) {
                // The columns hold 256 characters; more would only fail in the database, with its message.
                throw new EDSException(ReturnCode.SETTING_WARNING, "A Setting Key and its value have at most " + MAX_SETTING_LENGTH + " characters.");
            }
            if (!Objects.equals(settings.get(key), value)) {
                // The key and value as they are stored; before, a blank around
                // the key passed every check of a standard setting.
                checkStandardSetting(key, value);
            }
            map.put(key, value);
        }

        return map;
    }

    private static Map<String, String> changesAgainst(final Map<String, String> requested, final Map<String, String> stored) {
        final Map<String, String> map = new ConcurrentHashMap<>();
        for (final Map.Entry<String, String> entry : requested.entrySet()) {
            if (changes(entry.getKey(), entry.getValue(), stored)) {
                map.put(entry.getKey(), entry.getValue());
            }
        }

        return map;
    }

    /** Whether writing the value changes what is stored: an empty value deletes a custom setting, which is no change if there is none. */
    private static boolean changes(final String key, final String value, final Map<String, String> stored) {
        if ((StandardSetting.find(key) == null) && isEmpty(value)) {
            return stored.containsKey(key);
        }

        return !Objects.equals(stored.get(key), value);
    }

    /**
     * The settings as the database holds them, read anew from it, also what the persistence context holds of the rows:
     * a standard setting which is not stored has its default, and whether EDS is ready is the stone's own.
     */
    private Map<String, String> storedSettings() {
        final List<SettingEntity> rows = dao.findAllAscending(SettingEntity.class, "id");
        rows.forEach(dao::refresh);
        if (!SettingsSeal.holds(rows)) {
            throw new RecordIntegrityException();
        }
        final Map<String, String> stored = snapshotOf(rows);
        stored.remove(MasterKeyManager.STORED_SOURCE);

        return stored;
    }

    private Map<String, String> snapshotOf(final List<SettingEntity> rows) {
        final Map<String, String> map = new HashMap<>();
        for (final StandardSetting setting : StandardSetting.values()) {
            map.put(setting.getKey(), (setting == StandardSetting.IS_READY) ? settings.get(setting.getKey()) : setting.getValue());
        }
        for (final SettingEntity row : rows) {
            final String name = row.getName();
            if (!SettingsSeal.isManifest(name) && !StandardSetting.IS_READY.getKey().equals(name)) {
                map.put(name, row.getSetting());
            }
        }

        return map;
    }

    private void processCheckedSettings(final Map<String, String> changedEntries) {
        final Map<String, SettingEntity> existing = convertSettings(dao.findAllAscending(SettingEntity.class, "id"));
        for (final Map.Entry<String, String> entry : changedEntries.entrySet()) {
            processSettingRecord(existing, entry);
        }
    }

    private void processSettingRecord(final Map<String, SettingEntity> existing, final Map.Entry<String, String> entry) {
        final String key = trim(entry.getKey());
        final SettingEntity existingSetting = existing.get(key);
        final String value = trim(entry.getValue());

        if (existingSetting != null) {
            if (isEmpty(value)) {
                deleteSetting(existingSetting);
            } else {
                persistAndUpdateSetting(existingSetting, key, value);
            }
        } else if (!isEmpty(value)) {
            // A custom setting which is not there is not created by deleting it.
            final SettingEntity entity = new SettingEntity();
            persistAndUpdateSetting(entity, key, value);
        }
    }

    private static void checkStandardSetting(final String key, final String value) {
        final StandardSetting standardSetting = StandardSetting.find(key);
        if (standardSetting != null) {
            if (isEmpty(value)) {
                // A stone needn't have a name, and needn't allow any origin.
                if ((standardSetting == StandardSetting.STONE_NAME) || (standardSetting == StandardSetting.CORS)) {
                    return;
                }
                throw new EDSException(ReturnCode.SETTING_WARNING, "The value for the key '" + key + "' is undefined.");
            } else {
                checkAllowedValues(standardSetting, value);
            }
        }
    }

    private static void checkAllowedValues(final StandardSetting setting, final String value) {
        switch (setting) {
            case SYMMETRIC_ALGORITHM:
                checkAlgorithm(KeyAlgorithm.Type.SYMMETRIC, setting, value);
                break;
            case ASYMMETRIC_ALGORITHM:
                checkAlgorithm(KeyAlgorithm.Type.ASYMMETRIC, setting, value);
                break;
            case HASH_ALGORITHM:
                checkHashAlgorithm(setting, value);
                break;
            case PBE_ALGORITHM:
                checkAlgorithm(KeyAlgorithm.Type.PASSWORD, setting, value);
                break;
            case PBE_ITERATIONS:
                // Each account keeps the iterations of its passphrase, so
                // the setting only counts for new passphrases.
                checkIterations(setting, value);
                break;
            case SESSION_TIMEOUT:
                // At least a few minutes, or a Session ends before it is used; at most
                // a week, or it is as good as endless.
                checkRange(setting, value, 5, Settings.MAX_SESSION_TIMEOUT_MINUTES);
                break;
            case SESSION_MAX_PER_MEMBER:
                checkRange(setting, value, 1, 1000);
                break;
            case INVITATION_TIMEOUT:
                checkRange(setting, value, 1, Settings.MAX_INVITATION_TIMEOUT_HOURS);
                break;
            case INVITATION_MAX_PENDING, INVITATION_MAX_PER_HOUR:
                checkRange(setting, value, 0, 10_000);
                break;
            case DOWNLOAD_TOKEN_LIFETIME:
                checkRange(setting, value, 1, 1440);
                break;
            case SANITY_FREQUENCY:
                if (SanityFrequency.find(value) == null) {
                    throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' must be hourly, nightly or a day of the week, monday to sunday.");
                }
                break;
            case SANITY_INTERVAL:
                checkRange(setting, value, 0, 3650);
                break;
            case SANITY_MAX_PERCENT:
                checkRange(setting, value, 1, 100);
                break;
            case STREAM_TRANSACTION_TIMEOUT:
                checkRange(setting, value, 1, 86_400);
                break;
            case STREAM_READ_BATCH_SIZE:
                checkRange(setting, value, 1, 16_777_216);
                break;
            case STREAM_MAX_OBJECT_SIZE:
                checkLongRange(setting, value, 1, Settings.MAX_OBJECT_SIZE);
                break;
            case DATA_MAX_INLINE_SIZE:
                checkLongRange(setting, value, 1, Settings.MAX_INLINE_SIZE);
                break;
            case DATA_MAX_TOTAL_SIZE:
                checkLongRange(setting, value, 0, Settings.MAX_TOTAL_SIZE);
                break;
            case RECOVERY_ENABLED, AUTH_ACTS_NEED_PASSPHRASE, SANITY_STARTUP:
                if (!"true".equals(value) && !"false".equals(value)) {
                    throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' must be true or false.");
                }
                break;
            case PASSPHRASE_MIN_LENGTH:
                checkRange(setting, value, Settings.MIN_PASSPHRASE_LENGTH, Settings.MAX_PASSPHRASE_LENGTH);
                break;
            case PASSPHRASE_MIN_ENTROPY_BITS:
                checkRange(setting, value, Settings.MIN_PASSPHRASE_ENTROPY_BITS, Settings.MAX_PASSPHRASE_ENTROPY_BITS);
                break;
            case CORS:
                checkOrigins(setting, value);
                break;
            case STONE_NAME:
                if (value.trim().length() > Constants.MAX_STONE_NAME_LENGTH) {
                    throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' has at most " + Constants.MAX_STONE_NAME_LENGTH + " characters.");
                }
                checkStoneName(setting, value);
                break;
            case STATUS_LOAD_INTERVAL:
                checkRange(setting, value, 0, 3600);
                break;
            case STATUS_INVENTORY_INTERVAL:
                checkRange(setting, value, 1, 10080);
                break;
            case CIRCLE_SECRET_ROTATION_DAYS:
                checkRange(setting, value, 0, 36500);
                break;
            case CIRCLE_SECRET_ROTATION_THREADS:
                checkRange(setting, value, 1, 64);
                break;
            case AUTH_MAX_FAILED_ATTEMPTS:
                checkRange(setting, value, 0, Settings.MAX_AUTH_FAILED_ATTEMPTS);
                break;
            case AUTH_FAILED_WINDOW_MINUTES, AUTH_LOCKOUT_MINUTES:
                checkRange(setting, value, 1, Settings.MAX_AUTH_MINUTES);
                break;
            case AUTH_CONCURRENT_PASSPHRASES:
                checkRange(setting, value, 0, Settings.MAX_CONCURRENT_PASSPHRASES);
                break;
            case STREAM_MAX_DOWNLOADS, STREAM_MAX_DOWNLOADS_PER_MEMBER:
                checkRange(setting, value, 0, Settings.MAX_STREAMS);
                break;
            case STREAM_WRITE_TIMEOUT:
                checkRange(setting, value, 1, Settings.MAX_STREAM_WRITE_TIMEOUT_SECONDS);
                break;
            case STREAM_MIN_RATE:
                checkRange(setting, value, 0, Settings.MAX_STREAM_MIN_RATE);
                break;
            case AUTH_DELAY_FREE_ATTEMPTS:
                checkRange(setting, value, 0, Settings.MAX_AUTH_DELAY_FREE_ATTEMPTS);
                break;
            case AUTH_DELAY_BASE_MILLIS:
                checkRange(setting, value, 0, Settings.MAX_AUTH_DELAY_MILLIS);
                break;
            case AUTH_DELAY_MAX_MILLIS:
                checkRange(setting, value, 1, Settings.MAX_AUTH_DELAY_MILLIS);
                break;
            case AUTH_DELAY_MAX_WAITING:
                checkRange(setting, value, 1, Settings.MAX_AUTH_DELAY_WAITING);
                break;
            case AUTH_SOURCE_SHARE_PERCENT:
                checkRange(setting, value, 1, Settings.MAX_SOURCE_SHARE_PERCENT);
                break;
            case AUTH_PASSPHRASE_WAIT_MILLIS:
                checkRange(setting, value, 0, Settings.MAX_PASSPHRASE_WAIT_MILLIS);
                break;
            default:
                checkOtherSettings(setting);
                break;
        }
    }

    /** The name of the stone is shown as any name, so it follows their rule. */
    private static void checkStoneName(final StandardSetting setting, final String value) {
        final String flaw = NameRule.flaw(value.trim(), NameRule.Kind.LABEL);
        if (flaw != null) {
            throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' " + flaw + '.');
        }
    }

    private static void checkOrigins(final StandardSetting setting, final String value) {
        // The entry isn't told back, as it may hold anything.
        if (Origins.notAnOrigin(value) != null) {
            throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' holds an entry which is no origin: "
                    + "each must be https://host or https://host:port, or http:// on localhost, 127.0.0.1 or [::1], without a path; neither * nor null.");
        }
    }

    private static void checkRange(final StandardSetting setting, final String value, final int min, final int max) {
        checkNumber(setting, value);
        if ((value.length() > 9) || (Integer.parseInt(value) < min) || (Integer.parseInt(value) > max)) {
            throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' must be from " + min + " to " + max + '.');
        }
    }

    private static void checkLongRange(final StandardSetting setting, final String value, final long min, final long max) {
        checkNumber(setting, value);
        if ((value.length() > MAX_DIGITS_OF_LONG) || (Long.parseLong(value) < min) || (Long.parseLong(value) > max)) {
            throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' must be from " + min + " to " + max + '.');
        }
    }

    private static void checkHashAlgorithm(final StandardSetting setting, final String value) {
        final boolean match = Arrays.stream(HashAlgorithm.values())
                .anyMatch(algorithm -> Objects.equals(algorithm.name(), value));

        if (!match) {
            throw new EDSException(ReturnCode.SETTING_WARNING, "Unsupported Crypto Algorithm for '" + setting.getKey() + "'.");
        }
    }

    private static void checkAlgorithm(final KeyAlgorithm.Type type, final StandardSetting setting, final String value) {
        final Set<KeyAlgorithm> algorithms = findEntriesForType(type);

        boolean match = false;
        for (final KeyAlgorithm algorithm : algorithms) {
            if (Objects.equals(algorithm.name(), value)) {
                match = true;
                break;
            }
        }

        if (!match) {
            throw new EDSException(ReturnCode.SETTING_WARNING, "Unsupported Crypto Algorithm for '" + setting.getKey() + "'.");
        }
    }

    private static Set<KeyAlgorithm> findEntriesForType(final KeyAlgorithm.Type type) {
        final Set<KeyAlgorithm> set = EnumSet.noneOf(KeyAlgorithm.class);

        for (final KeyAlgorithm algorithm : KeyAlgorithm.values()) {
            if (algorithm.getType() == type) {
                set.add(algorithm);
            }
        }

        return set;
    }

    private static void checkNumber(final StandardSetting setting, final String value) {
        if (!PATTERN_NUMBER.matcher(value).matches()) {
            throw new EDSException(ReturnCode.SETTING_WARNING, "Invalid Integer value for '" + setting.getKey() + "'.");
        }
    }

    private static void checkIterations(final StandardSetting setting, final String value) {
        checkNumber(setting, value);
        // Fewer make the passphrases easy to guess; more than the ceiling take seconds of CPU for each login and each unknown name.
        if ((value.length() > 9) || (Integer.parseInt(value) < Settings.MIN_PBE_ITERATIONS) || (Integer.parseInt(value) > Settings.MAX_PBE_ITERATIONS)) {
            throw new EDSException(ReturnCode.SETTING_WARNING, THE_VALUE_FOR + setting.getKey() + "' must be from " + Settings.MIN_PBE_ITERATIONS + " to " + Settings.MAX_PBE_ITERATIONS + '.');
        }
    }

    private static void checkOtherSettings(final StandardSetting setting) {
        // Whether EDS is ready may not be changed with this request: EDS sets
        // it itself; set to false, every request was refused until a restart.
        if (setting == StandardSetting.IS_READY) {
            throw new EDSException(ReturnCode.SETTING_WARNING, "The setting " + setting.getKey() + " may not be changed with this request.");
        }
    }

    private void deleteSetting(final SettingEntity entity) {
        toRemove.add(entity.getName());
        dao.delete(entity);
    }

    private void persistAndUpdateSetting(final SettingEntity entity, final String key, final String value) {
        // First, just update the setting.
        entity.setName(key);
        entity.setSetting(value);
        dao.save(entity);
        toSet.put(key, value);
    }

    private static Map<String, SettingEntity> convertSettings(final Collection<SettingEntity> list) {
        final Map<String, SettingEntity> map = new ConcurrentHashMap<>(16);

        for (final SettingEntity setting : list) {
            if (!SettingsSeal.isManifest(setting.getName())) {
                map.put(setting.getName(), setting);
            }
        }

        return map;
    }

    /**
     * The values EDS accepts for the settings with a fixed choice: the
     * algorithms it supports, and when the sanity check runs.
     *
     * @return Setting keys with their allowed values
     */
    public static Map<String, List<String>> allowedValues() {
        final Map<String, List<String>> map = new HashMap<>();
        map.put(StandardSetting.SYMMETRIC_ALGORITHM.getKey(), names(findEntriesForType(KeyAlgorithm.Type.SYMMETRIC)));
        map.put(StandardSetting.ASYMMETRIC_ALGORITHM.getKey(), names(findEntriesForType(KeyAlgorithm.Type.ASYMMETRIC)));
        map.put(StandardSetting.PBE_ALGORITHM.getKey(), names(findEntriesForType(KeyAlgorithm.Type.PASSWORD)));
        map.put(StandardSetting.HASH_ALGORITHM.getKey(), names(EnumSet.allOf(HashAlgorithm.class)));
        map.put(StandardSetting.SANITY_FREQUENCY.getKey(), Arrays.stream(SanityFrequency.values()).map(SanityFrequency::value).toList());

        return map;
    }

    private static List<String> names(final Collection<? extends Enum<?>> values) {
        final List<String> names = new ArrayList<>(values.size());
        for (final Enum<?> value : values) {
            names.add(value.name());
        }

        return names;
    }

    /**
     * The settings as the answer shows them; a source of the MasterKey which an older stone kept in the settings is
     * never shown, until the stone has removed it.
     *
     * @param settings The settings
     * @return Their keys and values
     */
    public static Map<String, String> convert(final Settings settings) {
        final Map<String, String> map = settings.get();
        map.remove(MasterKeyManager.STORED_SOURCE);

        return map;
    }
}
