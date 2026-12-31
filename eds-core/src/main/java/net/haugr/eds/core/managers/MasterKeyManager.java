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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.MasterKeySeal;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.SettingEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Business Logic for the EDS MasterKey (BEHAVIOUR.md, "The MasterKey"):
 * loading it at startup, unlocking a locked EDS and the first setup.</p>
 *
 * <p>The database only holds the version and key check value (KCV) of the
 * MasterKey. A secret whose KCV doesn't match the stored one is rejected,
 * without decrypting anything. The MasterKey is not changed by this class: it
 * is the secret which unlocks the stone, and a stone without it is a stone
 * whose data can't be read (DATA.md, "The keys"); it is replaced only by the
 * replacement, see {@link MasterKeyRotationManager}. An unlocked stone refuses
 * a secret which differs from its own.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class MasterKeyManager extends AbstractManager<CommonDao, MasterKeyResponse, MasterKeyRequest> {

    /** Environment variable of the source of the MasterKey, which the stone reads at its start. */
    public static final String MASTERKEY_URL_ENV = "EDS_MASTERKEY_URL";
    /** System property of the same. */
    public static final String MASTERKEY_URL_PROPERTY = "eds.masterkey.url";
    /**
     * The name of the setting in which a stone before EDS 2.0 kept the URL of a MasterKey request. The database keeps
     * no source of the MasterKey: a row of this name is removed once the stone is unlocked, and no setting may take
     * the name.
     */
    public static final String STORED_SOURCE = "eds.masterkey.url";
    /** The variable which lets a request read a MasterKey source at an address which isn't a public one. */
    public static final String PRIVATE_SOURCES_ENV = "EDS_MASTERKEY_PRIVATE_SOURCES";
    /** The system property of the same. */
    public static final String PRIVATE_SOURCES_PROPERTY = "eds.masterkey.private.sources";

    /** Environment variable of the source of the MasterKey which is to replace the current one (RUNNING.md). */
    public static final String NEXT_URL_ENV = "EDS_MASTERKEY_NEXT_URL";

    /** System property of the same. */
    public static final String NEXT_URL_PROPERTY = "eds.masterkey.next.url";

    private static final Logger LOGGER = LoggerFactory.getLogger(MasterKeyManager.class);
    private static final String INVALID_CREDENTIALS = "Invalid credentials.";
    private static final AtomicInteger DERIVATIONS = new AtomicInteger();
    /** The answer to a next MasterKey which differs from the one the stone holds. */
    public static final String ANOTHER_NEXT =
            "This stone already holds another next MasterKey; it is forgotten at a restart.";
    /** The answer to a next MasterKey whose current one is not the current one of the stone any more. */
    public static final String KEY_CHANGED = "The next MasterKey was not kept, as this stone was locked or got another MasterKey meanwhile. "
            + "If a replacement took over, it is not needed any more; else send the request again.";
    /** The answer to a next MasterKey in the request which sets the MasterKey of a stone up. */
    public static final String NEXT_AFTER_SETUP = "Give the next MasterKey after the stone is set up.";
    /** The answer to a secret which isn't the MasterKey of an unlocked stone. */
    public static final String DIFFERENT_SECRET = "The secret is not the MasterKey of this EDS. To replace the MasterKey, start a replacement (RUNNING.md).";
    /** The answer to a source which an unlocked stone can't confirm, whatever the reason: the log of the stone tells it. */
    public static final String SOURCE_NOT_CONFIRMED = "The source could not be read, or it does not hold the MasterKey of this EDS.";

    private final MasterKey masterKey = MasterKey.getInstance();
    private Consumer<Runnable> unlessCommitted;
    /** The settings as the rows hold them, checked, while a request unlocks a locked stone ({@link #onStoredSettings}); null otherwise. */
    private Settings storedSettings;
    // The memory update waits until this trial wins the unlock.
    private Runnable publishSettings;
    // Identity matters. A request can install the same key again after a lock.
    private MasterKey.Startup startup;

    public MasterKeyManager(final Settings settings, final EntityManager entityManager) {
        this(settings, new CommonDao(entityManager));
    }

    /**
     * Gives the manager what takes out the key of a first setup again if the transaction which stored it does not
     * commit: the registrar is given the action and runs it when the transaction ends without a commit. Without
     * it, as in the tests of the manager, the key of a first setup stays installed.
     *
     * @param registrar Runs an action once the transaction has ended without a commit, see {@code SettingsSharing.afterRollback}
     */
    public void undoUnlessCommitted(final Consumer<Runnable> registrar) {
        this.unlessCommitted = registrar;
    }

    /** Takes the key of a first setup out again unless its transaction commits. */
    private void registerUndo(final MasterKey.Material material) {
        if (unlessCommitted != null) {
            unlessCommitted.accept(() -> masterKey.lockIfOwned(material));
        }
    }

    // For the tests, which give a DAO of their own.
    MasterKeyManager(final Settings settings, final CommonDao dao) {
        super(settings, dao);
    }

    // =========================================================================
    // Startup
    // =========================================================================

    /**
     * <p>Loads the MasterKey from the external source at startup. The source
     * is the URL in the environment variable {@value #MASTERKEY_URL_ENV}, or
     * the system property {@value #MASTERKEY_URL_PROPERTY}. The database holds
     * no source: whoever reads it must not learn where the MasterKey is.</p>
     *
     * <p>Without a source, or if the source can't be read or doesn't match
     * the stored key check value, this start installs nothing. A request
     * which already unlocked the stone keeps its key.</p>
     *
     * @return True if EDS was unlocked
     */
    public boolean loadAtStartup() {
        startup = null;
        final String url = findMasterKeyUrl();
        boolean unlocked = false;

        if (url.isEmpty()) {
            LOGGER.warn("No MasterKey source is configured ({} or {}). Use the MasterKey request if the stone is locked.",
                    MASTERKEY_URL_ENV, MASTERKEY_URL_PROPERTY);
        } else {
            byte[] secret = null;
            byte[] next = null;
            try {
                secret = MasterKey.readMasterKeySecretFromUrl(url);
                next = readNextSource();
                // Two stones which start on an empty database set the MasterKey up once.
                dao.lockSetup();
                final MasterKeyEntity stored = dao.findCurrentMasterKey();

                if ((stored == null) && !isEmptyDatabase()) {
                    LOGGER.error("The database holds accounts or Circles but no MasterKey (a restore without the table eds_masterkey, or the wrong "
                            + "database?): the start does not unlock EDS, it sets a first MasterKey up on an empty database only.");
                } else if (stored == null) {
                    final String kcv = setupMasterKey(secret);
                    LOGGER.info("The MasterKey was set up, version 1.");
                    // A stone which is given both sources on its first start has the next one too.
                    acceptNext(next, 1, kcv, dao.findAllMasterKeys());
                    unlocked = true;
                } else {
                    unlocked = loadStored(secret, next, stored);
                }
            } catch (EDSException e) {
                LOGGER.error("The configured MasterKey could not be loaded: {}", e.getMessage(), e);
            } finally {
                // A database exception can leave this method before its caller learns that a key was installed.
                if (!unlocked) {
                    undoStartup();
                }
                // Only the derived keys are kept (and a copy of the next source, until it is used).
                wipe(secret);
                wipe(next);
            }
        }

        return unlocked;
    }

    private void installAtStart(final MasterKey.Material material, final int version) {
        startup = masterKey.installAtStart(material, version);
        if (!startup.installedHere()) {
            material.wipe();
        }
    }

    /** Remove this start's installation on failure. A later unlock keeps its own key and settings. */
    public void undoStartup() {
        if (startup != null) {
            startup.undo();
        }
    }

    /** Return the memory update for this start, or null if the settings failed their check. */
    public Runnable settingsAtStart(final boolean resealed) {
        final MasterKey.Startup installation = startup;
        // Without a key of its own, a request already published its checked settings.
        Runnable checked = () -> { };
        if (startup.installedHere() || resealed) {
            checked = new SettingManager(settings, dao).adoptStored();
        }
        final Runnable memory = checked;
        Runnable publication = null;
        if (memory != null) {
            publication = () -> installation.publish(() -> {
                memory.run();
                // A request whose settings failed before this start may have said that the stone is not ready.
                settings.set(StandardSetting.IS_READY, "true");
            });
        }

        return publication;
    }

    /** A database without accounts and Circles, the only one a first MasterKey is set up on at the start. */
    private boolean isEmptyDatabase() {
        return (dao.countMembers() == 0) && (dao.countCircles() == 0);
    }

    private static void wipe(final byte[] secret) {
        if (secret != null) {
            Arrays.fill(secret, (byte) 0);
        }
    }

    /**
     * Loads the MasterKeys of the database from the sources the stone has: the current one with the source it was given
     * (one stretch, the cost of the start), or with the next source if that is the current one now (the replacement
     * took over and the operator started with both: the old source is then used only to open what is left of the older
     * version, see {@link #loadOlder}); and the one which replaces it, while a replacement is under way.
     */
    private boolean loadStored(final byte[] secret, final byte[] nextSource, final MasterKeyEntity stored) {
        final MasterKeyEntity newest = dao.findAllMasterKeys().getFirst();
        if (newest.getState() == MasterKeyState.RETIRED) {
            // Only a version older than the current one is ever retired: the newest is the current one, or the one which replaces it.
            LOGGER.error("The newest MasterKey of the database, version {}, is marked as retired, which no replacement does: the table eds_masterkey was "
                    + "changed. The start does not unlock EDS.", newest.getVersion());
            return false;
        }
        MasterKey.Material material = derive(secret, stored);
        boolean nextIsCurrent = false;
        if (!matches(material, stored) && (nextSource.length > 0)) {
            material.wipe();
            material = derive(nextSource, stored);
            nextIsCurrent = matches(material, stored);
            if (nextIsCurrent) {
                refuseUsedAsCurrent(nextSource, material, stored.getVersion());
                tellWhereItStands(material, stored.getVersion());
            }
        }
        if (!matches(material, stored)) {
            material.wipe();
            LOGGER.error("The MasterKey from the configured source doesn't match the stored key check value.");
            return false;
        }

        installAtStart(material, stored.getVersion());
        LOGGER.info("The MasterKey was loaded, version {}.", stored.getVersion());
        // The next source belongs beside the key of this start, not one which a request gives the stone meanwhile.
        if (nextIsCurrent) {
            loadNewer(stored.getVersion(), material.kcv(), null);
            loadOlder(stored.getVersion(), material.kcv(), secret);
        } else {
            loadNewer(stored.getVersion(), material.kcv(), nextSource);
            loadOlder(stored.getVersion(), material.kcv(), null);
            acceptNext(nextSource, stored.getVersion(), material.kcv(), dao.findAllMasterKeys());
        }

        return true;
    }

    /**
     * Refuses a next key which is the current one of the table, if it is the key of an older version too, whatever the state of
     * that row says: no replacement goes back to a key, so the table was changed, or the two sources were given the other way
     * round on such a table. A row of an older version which can't be used is passed over.
     */
    private void refuseUsedAsCurrent(final byte[] next, final MasterKey.Material material, final int current) {
        for (final MasterKeyEntity row : dao.findAllMasterKeys()) {
            final MasterKey.Material older = (row.getVersion() < current) ? stretched(next, row) : null;
            if (older != null) {
                final boolean used = matches(older, row);
                older.wipe();
                if (used) {
                    material.wipe();
                    throw new IllegalActionException("The next MasterKey is the current version " + current + " of the table eds_masterkey and the older version "
                            + row.getVersion() + " too: no replacement goes back to a MasterKey, the table was changed.");
                }
            }
        }
    }

    /**
     * Tells the operator what it means that the next source is the current MasterKey: a replacement took over, or none did and the
     * two sources were given the other way round, as before the start of a replacement (there is no older version) and while one is
     * under way (its start is sealed). A row {@code NEXT} without that seal is no reason to tell him to swap them.
     */
    private void tellWhereItStands(final MasterKey.Material keys, final int current) {
        final List<MasterKeyEntity> rows = dao.findAllMasterKeys();
        final boolean underWay = rows.stream().anyMatch(row -> (row.getVersion() > current) && MasterKeySeal.holds(row, current, current, keys));
        if (underWay || rows.stream().noneMatch(row -> row.getVersion() < current)) {
            LOGGER.warn("The next source is the current MasterKey, version {}, and no other one took over yet: the two sources were given the other way round. Start with the "
                    + "source of the current MasterKey as {} and with the new one as {}. If a replacement was finished before, the table eds_masterkey was changed: "
                    + "start with the next source alone.", current, MASTERKEY_URL_ENV, NEXT_URL_ENV);
        } else {
            tellTakenOver(current);
        }
    }

    /**
     * Tells the operator where a replacement stands which the next source took over: the old source is needed until
     * every older version is retired, as the stones which hold it still open what is sealed with it.
     */
    private void tellTakenOver(final int current) {
        final List<Integer> older = dao.findAllMasterKeys().stream()
                .filter(row -> (row.getVersion() < current) && (row.getState() != MasterKeyState.RETIRED))
                .map(MasterKeyEntity::getVersion).toList();
        if (older.isEmpty()) {
            LOGGER.warn("The source of the MasterKey which was given is not the current MasterKey any more, the next source is: the replacement is done. "
                    + "Start with the next source as the MasterKey source ({}) and without the old one.", MASTERKEY_URL_ENV);
        } else {
            LOGGER.warn("The next source is the current MasterKey now, version {}, which took over; the version(s) {} it replaces are not retired yet. "
                    + "Keep both sources until they are, then start with the next source as the MasterKey source ({}) alone.", current, older, MASTERKEY_URL_ENV);
        }
    }

    /**
     * <p>Loads the MasterKey which replaces the current one beside it, with the next key which was given with the current
     * one; without it the version is not loaded, and a value sealed with it will lock the stone (see {@link MasterKey}).
     * The current key is not tried on such a row: a MasterKey never replaces itself, only a copied row says so. Nor is an
     * old key ({@link #loadOlder}): the stone would replace its MasterKey by one which leaked. Only a version in state
     * {@code NEXT} whose start both keys sealed is loaded; one which took over since the caller read the current version is
     * left to the look of every minute, which switches to it.</p>
     *
     * @param current The current version
     * @param beside  The key check value of the current key, from the material which the caller has in its hand
     * @param next    The next key which was given with that key, null or empty if there is none
     */
    private void loadNewer(final int current, final String beside, final byte[] next) {
        final List<MasterKeyEntity> rows = dao.findAllMasterKeys();
        masterKey.setKnownVersions(unretired(rows));
        for (final MasterKeyEntity row : rows) {
            final boolean newer = (row.getVersion() > current) && (row.getState() == MasterKeyState.NEXT) && !masterKey.isLoaded(row.getVersion());
            final Loading loading = newer ? loadWith(row, current, beside, next) : Loading.LOADED;
            if (loading == Loading.NOT_SEALED) {
                throw refusalOfUnsealedStart(row, current);
            } else if ((loading == Loading.NO_KEY) && ((next == null) || (next.length == 0))) {
                // Another next key than the one of the version is told by loadWith.
                LOGGER.warn("This stone has no source for the MasterKey version {} ({}), which the database still uses: it is locked when it meets a value "
                        + "sealed with it. Start it with the sources of both ({} and {}).", row.getVersion(), row.getState(), MASTERKEY_URL_ENV, NEXT_URL_ENV);
            }
        }
        writeNewer(rows);
    }

    /** What came of loading a version beside the current one. */
    private enum Loading {
        /** It is loaded, or the stone has another current key by now, which the log tells. */
        LOADED,
        /** The key which was given is not its key, or none was given. */
        NO_KEY,
        /** The two versions of the pair did not seal the state which its row has. */
        NOT_SEALED
    }

    /**
     * <p>What a stone does at a start, at an unlock and with a next key which a request gives, if the table names a next MasterKey
     * and not both keys sealed that the replacement was started: it refuses, so a locked stone stays locked. This is the only place which
     * decides it. The look at the database, on a stone which is in use, only says so.</p>
     *
     * <p>To go on with the current key would be to go on with a key which leaked, if somebody made a finished replacement look
     * like one under way.</p>
     */
    private static IllegalActionException refusalOfUnsealedStart(final MasterKeyEntity row, final int current) {
        return new IllegalActionException(unsealedStart(row.getVersion(), current));
    }

    private static String unsealedStart(final int next, final int current) {
        return "The table eds_masterkey says that the MasterKey version " + next + " replaces version " + current + ", but the two did not seal that: the table was "
                + "changed. Version " + next + " is not loaded. See first which it is (RUNNING.md, \"A replacement which was not sealed\"): if the replacement was "
                + "finished before, version " + next + " is ACTIVE and version " + current + " RETIRED; if it was under way, put state_seal of version " + next
                + " back from a backup.";
    }

    /** The keys of the current version, if it is still the one the caller has in its hand; else null, and nothing is added beside it. */
    private MasterKey.Material keysOf(final int current, final String beside) {
        final MasterKey.Material material = masterKey.loadedMaterial(current);

        return ((material != null) && material.kcv().equals(beside)) ? material : null;
    }

    /** Whether one of the two versions sealed that the next one replaces the current; true if the current key is another by now, as nothing is added then. */
    private static boolean startHolds(final MasterKeyEntity row, final int current, final int version, final MasterKey.Material keys) {
        return (row.getState() != MasterKeyState.NEXT) || (keys == null) || MasterKeySeal.holds(row, current, version, keys);
    }

    /**
     * <p>Loads a version older than the current one which is not retired yet, to open what is still sealed with it: only
     * if both versions sealed that it is still in use ({@link MasterKeySeal}), and only with the old key which was
     * given beside the current one. The part of the current version is checked before the old key is stretched. What is written is not sealed with it, and it is let go of at the retirement.</p>
     *
     * <p>Without the seal it is not loaded, whatever the column {@code state} says: whoever has the database and an old
     * source which leaked could otherwise make that version count again, and with it the seals he makes with it, on a
     * stone which still has that source. Nothing about such a row ends a start or an unlock: the stone has its current
     * key.</p>
     *
     * @param current The current version, which is loaded
     * @param beside  The key check value of the current key, from the material which the caller has in its hand
     * @param older   The old key which was given with that key, null if none was
     */
    private void loadOlder(final int current, final String beside, final byte[] older) {
        final MasterKey.Material keys = keysOf(current, beside);
        for (final MasterKeyEntity row : dao.findAllMasterKeys()) {
            if ((keys != null) && (row.getVersion() < current) && (row.getState() != MasterKeyState.RETIRED)) {
                final Loading loading = MasterKeySeal.holds(row, current, current, keys) ? openedWith(row, current, beside, older) : Loading.NOT_SEALED;
                switch (loading) {
                    case NOT_SEALED -> {
                        RowSealAlarm.failed(MasterKeyEntity.TABLE, versionKey(row.getVersion()));
                        LOGGER.warn("The table eds_masterkey says that the MasterKey version {} is still in use, but it and the current version {} did not seal that: it is not "
                                + "loaded, and a value sealed with it can't be opened.", row.getVersion(), current);
                    }
                    case LOADED -> LOGGER.warn("The MasterKey version {} is loaded to open what is still sealed with it, until the replacement ends; nothing is sealed with it. If "
                                + "that replacement was finished before, the table eds_masterkey was changed: take the old source off this stone.", row.getVersion());
                    case NO_KEY -> LOGGER.warn("The MasterKey version {} is still in use, and this stone was not given its source: a value sealed with it can't be opened. Start "
                                + "the stone with both, the old source as {} and the new one as {}.", row.getVersion(), MASTERKEY_URL_ENV, NEXT_URL_ENV);
                }
            }
        }
    }

    /** Loads an older version with the old key, if that is its key, and if it sealed its state too. */
    private Loading openedWith(final MasterKeyEntity row, final int current, final String beside, final byte[] older) {
        Loading loading = Loading.NO_KEY;
        final MasterKey.Material material = (older == null) ? null : stretched(older, row);
        if (material != null) {
            if (matches(material, row)) {
                loading = MasterKeySeal.holds(row, current, row.getVersion(), material) ? Loading.LOADED : Loading.NOT_SEALED;
            }
            if (loading != Loading.LOADED) {
                material.wipe();
            } else if (!add(material, row, beside)) {
                loading = Loading.NO_KEY;
            }
        }

        return loading;
    }

    private static String versionKey(final int version) {
        return "version=" + version;
    }

    /**
     * The key of an older version, null if its salt or its iterations can't be used: the stone sealed them as it found them in
     * the row, so somebody may have changed them before the take-over, and that must not keep the stone from its start.
     */
    private static MasterKey.Material stretched(final byte[] older, final MasterKeyEntity row) {
        MasterKey.Material material = null;
        try {
            material = derive(older, row);
        } catch (CryptoException e) {
            LOGGER.warn("The row of the MasterKey version {} can't be used: {}", row.getVersion(), e.getMessage());
        }

        return material;
    }

    /** The version which replaces the current one, once it is in the database and loaded here, seals what is written (after a while, see {@link MasterKey#writeNewer}). */
    private void writeNewer(final List<MasterKeyEntity> rows) {
        rows.stream().filter(row -> (row.getState() == MasterKeyState.NEXT) && masterKey.isLoaded(row.getVersion()))
                .forEach(row -> masterKey.writeNewer(row.getVersion()));
    }

    /** The versions which the database still uses: a value of a retired one is a bad value, not a stone which lacks a key. */
    private static List<Integer> unretired(final List<MasterKeyEntity> rows) {
        return rows.stream().filter(row -> row.getState() != MasterKeyState.RETIRED).map(MasterKeyEntity::getVersion).toList();
    }

    /**
     * Loads a version with the next key, if that is its key, and if both keys sealed that it replaces the current one: the part of
     * the current key is checked before the next one is stretched. A version which took over already is not sealed any more.
     * A next key which is not its key is told in the log: the stone can't open what is sealed with that version, which the job
     * begins with soon after the start of the replacement, and is locked when it takes over at the latest.
     */
    private Loading loadWith(final MasterKeyEntity row, final int current, final String beside, final byte[] next) {
        Loading loading = Loading.NO_KEY;
        final MasterKey.Material keys = keysOf(current, beside);
        final boolean given = (next != null) && (next.length > 0);
        if (given && !startHolds(row, current, current, keys)) {
            loading = Loading.NOT_SEALED;
        } else if (given) {
            final MasterKey.Material material = derive(next, row);
            if (matches(material, row)) {
                loading = startHolds(row, current, row.getVersion(), material) ? Loading.LOADED : Loading.NOT_SEALED;
            }
            if (loading == Loading.LOADED) {
                add(material, row, beside);
            } else {
                material.wipe();
            }
            if (loading == Loading.NO_KEY) {
                LOGGER.warn("The next MasterKey of this stone is not the key of the MasterKey version {} ({}): the replacement was started with another one. "
                        + "This stone can't open what is sealed with that version, from about a minute and a half after the start of the replacement on, and "
                        + "is locked when it takes over at the latest. Restart it with the next MasterKey which the replacement was started with ({}, or the MasterKey request).",
                        row.getVersion(), row.getState(), NEXT_URL_ENV);
            }
        }
        if (loading == Loading.NOT_SEALED) {
            RowSealAlarm.failed(MasterKeyEntity.TABLE, versionKey(row.getVersion()));
        }

        return loading;
    }

    private boolean add(final MasterKey.Material material, final MasterKeyEntity row, final String beside) {
        final boolean added = masterKey.addVersion(material, row.getVersion(), beside);
        if (added) {
            LOGGER.info("The MasterKey version {} ({}) is loaded beside the current one.", row.getVersion(), row.getState());
        } else {
            LOGGER.warn("The MasterKey of this stone changed meanwhile: the version {} ({}) is not loaded, as its key was given beside another one.",
                    row.getVersion(), row.getState());
        }

        return added;
    }

    /**
     * The source of the MasterKey which is to replace this one, given beside it: {@value #NEXT_URL_ENV}, or the system property
     * {@code eds.masterkey.next.url}. One which can't be read is only logged: the stone is not locked for it.
     *
     * @return The secret, or an empty array if there is none
     */
    private static byte[] readNextSource() {
        String url = System.getenv(NEXT_URL_ENV);
        if ((url == null) || url.isBlank()) {
            url = System.getProperty(NEXT_URL_PROPERTY);
        }
        if ((url == null) || url.isBlank()) {
            return new byte[0];
        }
        try {
            return MasterKey.readMasterKeySecretFromUrl(url.trim());
        } catch (EDSException e) {
            LOGGER.warn("The source of the next MasterKey could not be read, the stone goes on without it: {}", e.getMessage());
            return new byte[0];
        }
    }

    /**
     * <p>Keeps the source of the next MasterKey for a replacement, if it has the strength of a MasterKey and is none of
     * the MasterKeys of the database which it would replace: neither the current one nor one which was replaced (the one
     * which a replacement under way makes, which is this source, is not one of them). A replacement is made because a
     * source leaked, so it must never go back to one: the rows of {@code eds_masterkey} are kept when a version is
     * retired, with the salt, the iterations and the key check value, and the source is stretched once for each of them
     * (the cost of the start).</p>
     *
     * @param nextSource The source of the next MasterKey, empty if there is none
     * @param current    The version of that current key
     * @param beside     The key check value of the current key, which the stone installed at this start
     * @param rows       Every MasterKey of the database
     */
    private void acceptNext(final byte[] nextSource, final int current, final String beside, final List<MasterKeyEntity> rows) {
        if (nextSource.length == 0) {
            return;
        }
        try {
            checkNext(nextSource, current, rows);
        } catch (EDSException e) {
            LOGGER.error("The source of the next MasterKey is refused: {}", e.getMessage());
            return;
        }
        final MasterKey.Kept kept = masterKey.keepNextSecret(nextSource, beside);
        final MasterKeyEntity running = rows.stream().filter(row -> row.getState() == MasterKeyState.NEXT).findFirst().orElse(null);
        if (kept != MasterKey.Kept.HELD) {
            LOGGER.warn("The source of the next MasterKey is not kept ({}): a request gave this stone another MasterKey, or another next one, during its start.",
                    kept);
        } else if (running == null) {
            LOGGER.info("The source of the next MasterKey is loaded: a replacement of the MasterKey can be started.");
        } else if (masterKey.isLoaded(running.getVersion())) {
            // If it is not, the source is another one than the replacement was started with, which loadWith told.
            LOGGER.info("The source of the next MasterKey is loaded: the replacement of the MasterKey by version {} is under way.", running.getVersion());
        }
    }

    /**
     * Checks a next MasterKey, from a source or from a request: it has the strength of a MasterKey, and is none of the
     * MasterKeys of the database which it would replace. The key of a row which is the next one is not one of
     * them: it is the key which a replacement under way makes; but an older version is one, also if its row says that it is the next.
     *
     * @param next    The secret of the next MasterKey
     * @param current The version of the current key which it was given with
     * @param rows    Every MasterKey of the database
     * @throws EDSException if it is too weak, or is the key of a version this EDS used
     */
    private static void checkNext(final byte[] next, final int current, final List<MasterKeyEntity> rows) {
        verifyEntropy("Next MasterKey secret", next);
        final MasterKeyEntity used = versionOf(next,
                rows.stream().filter(row -> (row.getState() != MasterKeyState.NEXT) || (row.getVersion() < current)).toList());
        if (used != null) {
            throw new IllegalActionException("The next MasterKey is the MasterKey version " + used.getVersion()
                    + " of this EDS (" + used.getState() + "): a replacement needs a secret which this EDS "
                    + "never used.");
        }
    }

    /**
     * The MasterKey of the database which the secret is, if any: the secret is stretched with the salt and the iterations
     * of each, the retired ones included.
     *
     * @param secret The secret
     * @param rows   The MasterKeys of the database
     * @return The row of the version the secret is, or null if it is none of them
     */
    static MasterKeyEntity versionOf(final byte[] secret, final List<MasterKeyEntity> rows) {
        for (final MasterKeyEntity row : rows) {
            final MasterKey.Material material = derive(secret, row);
            final boolean found = matches(material, row);
            material.wipe();
            if (found) {
                return row;
            }
        }

        return null;
    }

    /**
     * Whether a replacement of the MasterKey is under way, or its last steps are not done: a MasterKey is the next one, or
     * the retirement has not let go of one which is older than the current one.
     *
     * @return True if the job which replaces the MasterKey has work to do
     */
    public boolean replacementUnderWay() {
        return masterKey.isUnlocked() && ((dao.findNextMasterKey() != null)
                || isAnyLeftBehind());
    }

    private boolean isAnyLeftBehind() {
        final MasterKeyEntity current = dao.findCurrentMasterKey();

        return (current != null) && dao.findAllMasterKeys().stream().anyMatch(row -> MasterKeyRotationManager.isLeftBehind(row, current.getVersion()));
    }

    /**
     * Brings the MasterKeys of this stone to what the database says, when another stone changed it: the one which
     * replaces the current one is loaded (with the source of the next MasterKey, if this stone has it), a version which
     * became the current one is made so, and one which is retired is let go of. A stone which doesn't have the key of
     * the version which is current now is locked, with a message which tells what to do. A look may take long: it locks
     * only the key it began with, and loads nothing beside another one which the stone got meanwhile.
     *
     * @return True if the current version changed here
     */
    public boolean refreshVersions() {
        // The check value is taken before the rows are read: another key which the stone gets meanwhile is not this look's.
        return masterKey.isUnlocked() && refreshVersions(masterKey.getKcv());
    }

    private boolean refreshVersions(final String beside) {
        final int version = masterKey.getVersion();
        // Before the rows are read: a version which is loaded after them, as its replacement committed meanwhile, is not missing in them.
        final List<Integer> loaded = masterKey.loadedVersions();
        final List<MasterKeyEntity> rows = dao.findAllMasterKeys();
        masterKey.setKnownVersions(unretired(rows));
        // From the same rows, so that the state of the older versions and their seals are of the same moment.
        final MasterKeyEntity current = rows.stream().filter(row -> row.getState() == MasterKeyState.ACTIVE).findFirst().orElse(null);

        return (current != null) && follow(rows, current, version, loaded, beside);
    }

    /**
     * Brings the keys of this stone to what the rows say.
     *
     * @param rows    The MasterKeys of the database
     * @param current The row of the version which the database names as the current one
     * @param version The current version of this stone, taken before the rows were read
     * @param loaded  The versions which were loaded before the rows were read
     * @param beside  The key check value of the key which this look began with
     * @return True if the current version changed here
     */
    private boolean follow(final List<MasterKeyEntity> rows, final MasterKeyEntity current, final int version, final List<Integer> loaded, final String beside) {
        final byte[] next = masterKey.getNextSecret(beside);
        try {
            for (final MasterKeyEntity row : rows) {
                // Only a version which replaces the current one is loaded (see loadNewer), or which is the current one of the database by now.
                final boolean wanted = (row.getState() == MasterKeyState.NEXT) || (row.getVersion().intValue() == current.getVersion());
                if (wanted && (row.getVersion() > version) && !masterKey.isLoaded(row.getVersion())
                        && (loadWith(row, version, beside, next) == Loading.NOT_SEALED) && LOGGER.isErrorEnabled()) {
                    LOGGER.error(unsealedStart(row.getVersion(), version));
                }
            }
        } finally {
            wipe(next);
        }
        writeNewer(rows);
        boolean changed = false;
        if (current.getVersion() < masterKey.getVersion()) {
            // No replacement goes back: the table was changed. The stone keeps the version it has.
            LOGGER.error("The database names the MasterKey version {} as the current one, older than the version {} of this stone: the table eds_masterkey "
                    + "was changed. The stone keeps its version.", current.getVersion(), masterKey.getVersion());
        } else if (current.getVersion() > masterKey.getVersion()) {
            if (masterKey.isLoaded(current.getVersion())) {
                masterKey.switchTo(current.getVersion());
                LOGGER.info("The MasterKey version {} is the current one now.", current.getVersion());
                letGoOfUnsealed(rows, current.getVersion());
                changed = true;
            } else if (masterKey.lockIfInstalled(beside)) {
                LOGGER.error("The database uses the MasterKey version {} now, which this stone does not have: it is locked. Restart it with the source of "
                        + "that MasterKey (EDS_MASTERKEY_URL).", current.getVersion());
            }
        }
        keepWhatIsInUse(rows, loaded);
        // Only a version older than the current one is let go of (MasterKey#retire): the newer one is in use here.
        rows.stream().filter(row -> (row.getState() == MasterKeyState.RETIRED) && (row.getVersion() < masterKey.getVersion()))
                .forEach(row -> masterKey.retire(row.getVersion()));

        return changed;
    }

    /**
     * A stone which switches to a newer version keeps the older one, to open what is left of it, only if both sealed that it is still
     * in use, as a start does ({@link #loadOlder}): the stone may have been started with an old key on a table which was changed for that.
     */
    private void letGoOfUnsealed(final List<MasterKeyEntity> rows, final int current) {
        for (final int version : masterKey.loadedVersions()) {
            final MasterKeyEntity row = (version < current) ? rowOf(version, rows) : null;
            final boolean sealed = (row != null) && MasterKeySeal.holds(row, current, current, masterKey.loadedMaterial(current))
                    && MasterKeySeal.holds(row, current, version, masterKey.loadedMaterial(version));
            if (!sealed && masterKey.retire(version) && ((row == null) || (row.getState() != MasterKeyState.RETIRED))) {
                RowSealAlarm.failed(MasterKeyEntity.TABLE, versionKey(version));
                LOGGER.warn("The MasterKey version {} is let go of, as it and the version {}, which is the current one now, did not seal that it is still in use: the "
                        + "table eds_masterkey was changed, and a value sealed with it can't be opened.", version, current);
            }
        }
    }

    private static MasterKeyEntity rowOf(final int version, final List<MasterKeyEntity> rows) {
        for (final MasterKeyEntity row : rows) {
            if (row.getVersion() == version) {
                return row;
            }
        }

        return null;
    }

    /**
     * <p>A version newer than the current one which this stone has loaded is in use: the job seals the stored values with
     * it, and what is written is sealed with it. Only its take-over, which makes it the current one, ends that; a
     * replacement never retires it, nor removes its row. The state of a row is not sealed, so a row which says otherwise
     * was changed in the database: the stone keeps the key (what is sealed with it still opens), says so in the log as an
     * error and counts it as a row which failed its seal (the status shows it), and the job doesn't take over while it
     * lasts (MasterKeyRotationJob). Putting the row back as the next one lets the replacement go on.</p>
     *
     * @param rows   The MasterKeys of the database
     * @param loaded The versions which were loaded before the rows were read
     */
    private void keepWhatIsInUse(final List<MasterKeyEntity> rows, final List<Integer> loaded) {
        final int current = masterKey.getVersion();
        for (final int version : loaded) {
            if (version > current) {
                final MasterKeyEntity row = rowOf(version, rows);
                if ((row == null) || (row.getState() == MasterKeyState.RETIRED)) {
                    LOGGER.error("The MasterKey version {}, which replaces the current one and is in use on this stone, is {} in the table eds_masterkey: the "
                            + "table was changed. The stone keeps the key, and the replacement does not take over until the row is the next one again.",
                            version, (row == null) ? "missing" : "retired");
                    RowSealAlarm.failed(MasterKeyEntity.TABLE, versionKey(version));
                }
            }
        }
    }

    /**
     * Whether the settings of the database are what the stone sealed: every row, and the names (a row which is
     * missing is seen). The MasterKey must be loaded.
     *
     * @return True if they are
     */
    public boolean settingsHold() {
        return SettingsSeal.holds(dao.findAllAscending(SettingEntity.class, "id"));
    }

    /**
     * Checks the settings of the database as {@link #settingsHold} does, under the lock of the settings, and sets the
     * memory of the stone from the rows which were checked ({@code SettingManager.adoptStored}): what the stone read
     * at its start, before the MasterKey was there, is not used any longer. It takes the lock of the settings, so it
     * is called when the transaction locks or writes nothing but settings rows afterwards (RUNTIME.md, "The one
     * order"). The MasterKey must be loaded, or tried on this thread.
     *
     * @return True if the settings are what the stone sealed, and are set in its memory
     */
    public boolean adoptSettings() {
        final Runnable update = new SettingManager(settings, dao).adoptStored();
        if (update != null) {
            update.run();
        }
        return update != null;
    }

    /**
     * Runs what writes for an account on the settings as the rows hold them, where a locked stone is unlocked: its
     * memory holds what was read before the MasterKey was there, so the account after a recovery, the first account of
     * a stone and a recovery code are made with the stored iterations, algorithms, floors and recovery setting, which
     * were checked ({@link #checkedSettings}). The memory of the stone is not touched, and the manager reads it again
     * afterwards, however the part ended. On an unlocked stone the memory is what was checked, and the part runs on it.
     *
     * @param part What to run
     * @param <T>  What it answers
     * @return What the part answered
     */
    private <T> T onStoredSettings(final Supplier<T> part) {
        final T answer;
        if (storedSettings == null) {
            answer = part.get();
        } else {
            // The objects themselves are put back, not new ones: a Crypto Library which was given to the manager stays the one it uses.
            final Settings stone = settings;
            final Crypto library = crypto;
            readSettingsFrom(storedSettings);
            try {
                answer = part.get();
            } finally {
                settings = stone;
                crypto = library;
            }
        }

        return answer;
    }

    /** Check the final snapshot under the settings lock. Only the trial which installs its key may publish it. */
    private void adoptSettingsOrFail() {
        // The copy has done its work: whatever the request does after this step reads the memory of the stone.
        storedSettings = null;
        publishSettings = new SettingManager(settings, dao).adoptStored();
        if (publishSettings == null) {
            masterKey.whileLocked(() -> settings.set(StandardSetting.IS_READY, "false"));
            throw new RecordIntegrityException();
        }
    }

    private static String findMasterKeyUrl() {
        String url = System.getenv(MASTERKEY_URL_ENV);
        if ((url == null) || url.isBlank()) {
            url = System.getProperty(MASTERKEY_URL_PROPERTY);
        }

        return (url == null) ? "" : url.trim();
    }

    /**
     * Removes the source of the MasterKey which a stone before EDS 2.0 stored in the settings, as the database must
     * not tell where the MasterKey is; it is not read any more. Only once the settings are known to be what the stone
     * sealed, as they are sealed anew without the row. It takes the lock of the settings, as every writer of the
     * settings does, so a change of the settings which has read the rows does not meet a row which is gone, and the
     * names it seals are not the ones this one replaces.
     */
    public void forgetStoredSource() {
        if (dao.findSettingByName(STORED_SOURCE) != null) {
            dao.lockSettings();
            // Read again under the lock: a second stone may have removed it meanwhile.
            final SettingEntity entity = dao.findSettingByName(STORED_SOURCE);
            if (entity != null) {
                dao.delete(entity);
                SettingsSeal.renew(dao);
                // The checked snapshot excludes this setting. A losing trial must not edit the live settings.
                LOGGER.warn("The setting {} held a source of the MasterKey; it is removed, as the database keeps no source. Give the source to the stone "
                        + "as {} instead.", STORED_SOURCE, MASTERKEY_URL_ENV);
            }
        }
    }

    // =========================================================================
    // MasterKey Request
    // =========================================================================

    /**
     * {@inheritDoc}
     */
    @Override
    public MasterKeyResponse perform(final MasterKeyRequest request) {
        try {
            return performWith(request);
        } finally {
            // The request holds the secrets it was given: they are wiped, as is every copy the stone made of a
            // secret it read (see below).
            if (request != null) {
                request.wipe();
            }
            // The wait of a wrong passphrase, when no place to check a passphrase is held any longer: the request of a
            // locked stone runs within one until here.
            settleDelay();
        }
    }

    /**
     * The request, with the secret of the request or of the source wiped once it is used: a source which was read is
     * wiped where it was read ({@link #lockedWithSourceOf}, {@link #confirmSource}); what the request gave by {@link #perform}.
     * What is not wiped is outside the stone's reach: the text of the request as it came (its Base64 form, kept by the
     * parser), the buffers of an https: connection, and the key of the stretch in the JCE.
     */
    private MasterKeyResponse performWith(final MasterKeyRequest request) {
        verify(request);
        // Asked once: a stone which was locked here is unlocked by the request, or finds at its end that another one did it.
        final boolean unlocked = masterKey.isUnlocked();
        if (unlocked) {
            // A locked stone is unlocked whether it is ready or not. An unlocked one may write for the account (a recovery),
            // so its settings must be checked, as for every other request.
            throwIfSystemIsNotReady();
        }
        attemptingAs(nameOf(request.getAccountName()));

        checkPermitted(request);

        final MasterKeyResponse response;
        if (unlocked) {
            // The passphrase first: nothing is read from a URL for whoever
            // doesn't know it.
            final byte[] recoveryCode = authenticateAdministrator(request);
            response = processUnlocked(request);
            response.setRecoveryKey(recoveryCode);
        } else {
            // Whatever the request makes a locked stone do, the read of a source and the stretch of the secret too, it
            // does in a place to check a passphrase: so many at once at most, a share of them for each source of the
            // requests, and a request which finds none is answered as busy.
            try (var _ = crypto.passphrasePlace()) {
                response = lockedWithSourceOf(request);
            }
        }

        return response;
    }

    /** {@link #processLocked} with the secret which a locked stone reads for the request, which is wiped afterwards. */
    private MasterKeyResponse lockedWithSourceOf(final MasterKeyRequest request) {
        final byte[] secret = readSecretWhileLocked(request);
        try {
            return processLocked(request, secret);
        } finally {
            wipe(secret);
        }
    }

    /**
     * <p>While EDS is locked, the passphrase can't be checked before the secret
     * is read: the keys of the accounts are wrapped with the MasterKey, so
     * nobody is authenticated yet, and what the request may make the stone do
     * is limited to what harms no one:</p>
     * <ul>
     *   <li>a secret in the request is only compared with the key check value;</li>
     *   <li>on a stone which has accounts, a URL in the request is never read: the
     *   stone reads the source it is configured with ({@value #MASTERKEY_URL_ENV}), whatever the request names, so
     *   the request chooses no address; at most one such read starts in {@value MasterKey#DEADLINE_MILLIS} ms,
     *   so nobody keeps the places to read sources from the Stone Administrator, who has the secret to
     *   send instead (Tolk, {@code eds.sh masterkey load}). A failure depends on nothing the request
     *   gave, and is answered at once, as a wrong secret;</li>
     *   <li>on a stone without accounts, which the claim code has opened for the one who claims it,
     *   a URL of the request is read, with the limits of {@link MasterKey} and, for {@code https:},
     *   not at an address which isn't a public one, unless {@code eds.masterkey.private.sources}
     *   ({@code EDS_MASTERKEY_PRIVATE_SOURCES}) is {@code true}. Whatever fails, also a secret which is too weak,
     *   is answered as a wrong secret, and not before {@link MasterKey#unauthenticatedFailureMillis()} have
     *   passed, so neither the answer nor its time tells about files or hosts.</li>
     * </ul>
     * <p>The log tells the kind of a failure, without the URL. Only the refusal because other sources are being read
     * is passed on as it is: it depends on no URL.</p>
     */
    private byte[] readSecretWhileLocked(final MasterKeyRequest request) {
        final byte[] secret = request.getSecret();
        if (secret != null) {
            return secret;
        }

        return (dao.countMembers() == 0) ? readClaimersSource(request.getUrl()) : readConfiguredSource();
    }

    private static byte[] readClaimersSource(final String url) {
        final long started = System.nanoTime();
        byte[] secret = null;
        try {
            secret = MasterKey.readMasterKeySecretFromUrl(url, allowPrivateSources());
            verifyEntropy("MasterKey secret", secret);
            return secret;
        } catch (EDSException e) {
            // A source which is refused is not kept either.
            wipe(secret);
            throwIfBusy(e);
            LOGGER.warn("The source named in the MasterKey request of a stone without accounts is not used: {}", e.getMessage());
            waitOutTheFailure(started);
            throw new AuthenticationException(INVALID_CREDENTIALS, e);
        }
    }

    private static byte[] readConfiguredSource() {
        EDSException failure;
        try {
            final String configured = findMasterKeyUrl();
            final String refusal = refusalToReadConfiguredSource(configured);
            if (refusal == null) {
                return MasterKey.readMasterKeySecretFromUrl(configured);
            }
            failure = new EDSException(ReturnCode.NETWORK_ERROR, refusal);
        } catch (EDSException e) {
            failure = e;
        }
        throwIfBusy(failure);
        LOGGER.warn("The MasterKey source the stone is configured with is not used for a request while EDS is locked: {}", failure.getMessage());
        throw new AuthenticationException(INVALID_CREDENTIALS, failure);
    }

    private static String refusalToReadConfiguredSource(final String configured) {
        if (configured.isEmpty()) {
            return "The MasterKey source is not read: none is configured, and a request names none while EDS is locked.";
        }
        if (!MasterKey.startUnauthenticatedRead()) {
            return "The MasterKey source is not read: it was read a moment ago for a request which was not authenticated.";
        }
        return null;
    }

    /**
     * The refusal because other sources are being read is passed on as it is: it depends on no URL, and the Stone
     * Administrator must see why. Every other failure of a source is answered as a wrong secret.
     */
    private static void throwIfBusy(final EDSException e) {
        if (MasterKey.SOURCES_BUSY.equals(e.getMessage())) {
            throw e;
        }
    }

    /** Whether the stone may read a source of a request at an address which isn't a public one. */
    private static boolean allowPrivateSources() {
        String allowed = System.getenv(PRIVATE_SOURCES_ENV);
        if ((allowed == null) || allowed.isBlank()) {
            allowed = System.getProperty(PRIVATE_SOURCES_PROPERTY);
        }

        return (allowed != null) && "true".equalsIgnoreCase(allowed.trim());
    }

    /** A failure is answered when the longest read would have ended, as who asks can't be told from the time which address or file it was. */
    private static void waitOutTheFailure(final long started) {
        final long left = TimeUnit.MILLISECONDS.toNanos(MasterKey.unauthenticatedFailureMillis()) - (System.nanoTime() - started);
        if (left > 0) {
            try {
                TimeUnit.NANOSECONDS.sleep(left);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * <p>Unlocks a locked stone, or sets up the MasterKey of a new one. The key which matches the key check value is
     * tried on this thread only ({@link MasterKey#unlockIf}), and installed for the stone once the Stone Administrator
     * is authenticated with it, or the first account of a new stone is made; nothing is installed before. So no other
     * request is served while the passphrase is checked, and a request which fails leaves the stone locked, also when
     * it failed late, and does not lock a stone which another request unlocked meanwhile. Only the winning
     * request publishes the settings it checked. A matching unlock can finish without publishing them again.</p>
     *
     * <p>The name is checked with the key too, after the stretch of the secret: before it, the stone can't do the work
     * of a passphrase for a name which isn't the Stone Administrator's, so the answer or its time would tell the
     * name.</p>
     */
    private MasterKeyResponse processLocked(final MasterKeyRequest request, final byte[] rawSecret) {
        final MasterKeyEntity stored = findOrLockFirstSetup();
        final byte[] recoveryCode;

        if (stored == null) {
            // First setup of this instance, under the lock.
            if (request.getNextSecret() != null) {
                throw new IllegalActionException(NEXT_AFTER_SETUP);
            }
            final MasterKey.Material material = newMasterKey(rawSecret);
            recoveryCode = masterKey.unlockIf(material, 1, () -> {
                // The first rows of the settings are sealed, and the names with them: from now on a row which is missing is seen.
                // No lock of the manifest: the setup lock is held and there is no account, so no change of the settings
                // exists (RUNTIME.md, "The one order").
                SettingsSeal.renew(dao);
                // The first account is made with the settings as the rows hold them, which are sealed now, and the memory
                // of the stone, which read them at its start, is set from them last, under their lock.
                storedSettings = checkedSettings();
                final byte[] code = authenticateAdministrator(request);
                adoptSettingsOrFail();

                return code;
            }, () -> publishSettings.run());
            // Installed by now, before the transaction has committed the key check value: if it does not, the key goes.
            registerUndo(material);
        } else {
            recoveryCode = unlockStored(request, rawSecret, stored);
        }

        final MasterKeyResponse response = new MasterKeyResponse(ReturnCode.SUCCESS, "MasterKey unlocked.");
        response.setRecoveryKey(recoveryCode);

        return response;
    }

    /**
     * <p>Unlocks a stone which has a MasterKey, with the secret of the request. If the secret is not the current
     * MasterKey, the next one the request gives may be: a replacement took over while the stone was down, and the
     * request gives the old key and the new one (the stone uses the new one as the current key, as at the start).
     * Nothing else of the next key is looked at before the Stone Administrator is authenticated, and the stretch which
     * finds the take-over is one, only for a secret which does not match.</p>
     *
     * <p>The next key is kept after the unlock has succeeded, never inside it, and only beside the key of this request:
     * if the stone has another one by then, it is refused.</p>
     */
    private byte[] unlockStored(final MasterKeyRequest request, final byte[] rawSecret, final MasterKeyEntity stored) {
        final byte[] given = request.getNextSecret();
        final MasterKey.Material material = derive(rawSecret, stored);
        if (matches(material, stored)) {
            final byte[] recoveryCode = masterKey.unlockIf(material, stored.getVersion(),
                    () -> unlockWith(request, stored.getVersion(), material.kcv(), null, given), () -> publishSettings.run());
            keepGivenNext(given, stored.getVersion(), material.kcv());

            return recoveryCode;
        }
        material.wipe();
        if ((given != null) && (given.length > 0)) {
            final MasterKey.Material taken = derive(given, stored);
            if (matches(taken, stored)) {
                refuseUsedAsCurrent(given, taken, stored.getVersion());
                tellWhereItStands(taken, stored.getVersion());

                // The new key is the current one now: it is not a next key. The secret is the old one, to open what is left.
                return masterKey.unlockIf(taken, stored.getVersion(),
                        () -> unlockWith(request, stored.getVersion(), taken.kcv(), rawSecret, null), () -> publishSettings.run());
            }
            taken.wipe();
        }

        throw new AuthenticationException(INVALID_CREDENTIALS);
    }

    /**
     * What must hold, with the key tried, before a locked stone is unlocked; see {@link #processLocked}. The next key
     * the request gives is checked once the administrator is authenticated, and is loaded before it if it is the key of
     * the version which replaces the current one: that version may have sealed the administrator's row. Every key comes
     * from the sender, who has shown the current one: none which the stone held before is loaded.
     */
    private byte[] unlockWith(final MasterKeyRequest request, final int version, final String beside, final byte[] older, final byte[] given) {
        loadNewer(version, beside, given);
        loadOlder(version, beside, older);
        // The settings were read before the key was there. They are checked here without their lock, before the work of a
        // passphrase, and what the authentication of the Stone Administrator writes for an account (a recovery, the first
        // account, a recovery code) is written with the rows which were checked, not with the memory (onStoredSettings).
        storedSettings = checkedSettings();
        if (dao.countMembers() != 0) {
            // A stone without accounts has been claimed with its claim code (checkPermitted) by whoever comes first.
            checkStoneAdministrator(request);
        }
        final byte[] recoveryCode = authenticateAdministrator(request);
        if (given != null) {
            checkGivenNext(given, version, beside);
        }
        // Take the settings lock last. The memory update waits for the outcome of the trial.
        adoptSettingsOrFail();
        forgetStoredSource();

        return recoveryCode;
    }

    /**
     * The settings as the rows hold them, checked without their lock, for what an unlock writes before the memory of
     * the stone is set.
     *
     * @return The settings as stored
     * @throws RecordIntegrityException if the rows are not what the stone sealed; the stone is then not ready
     */
    private Settings checkedSettings() {
        final Settings checked = new SettingManager(settings, dao).checkedCopy();
        if (checked == null) {
            masterKey.whileLocked(() -> settings.set(StandardSetting.IS_READY, "false"));
            throw new RecordIntegrityException();
        }

        return checked;
    }

    /**
     * Checks the next MasterKey a request gives, once the Stone Administrator is authenticated: the strength and the
     * versions this EDS used ({@link #checkNext}); with a replacement under way, that it is the key of its version, whose start
     * is sealed, and which is loaded if it is not; and that the stone holds no other next key.
     *
     * @param given   The secret the request gives
     * @param current The version of the current key
     * @param beside  The key check value of the current key, which the request gave with it
     * @throws EDSException if it is refused; nothing is kept, and no version is loaded
     */
    private void checkGivenNext(final byte[] given, final int current, final String beside) {
        final List<MasterKeyEntity> rows = dao.findAllMasterKeys();
        checkNext(given, current, rows);
        // A key which differs from the one held is refused before anything is loaded: a refused request changes
        // nothing.
        final byte[] held = masterKey.getNextSecret(beside);
        try {
            if ((held != null) && !MessageDigest.isEqual(held, given)) {
                throw new IllegalActionException(ANOTHER_NEXT);
            }
        } finally {
            wipe(held);
        }
        final MasterKeyEntity running = rows.stream().filter(row -> row.getState() == MasterKeyState.NEXT)
                .findFirst().orElse(null);
        if (running != null) {
            checkRunning(given, current, beside, running, rows);
        }
    }

    /** With a replacement under way the next key is the key of its version, loaded now if this stone has not. */
    private void checkRunning(final byte[] given, final int current, final String beside, final MasterKeyEntity running, final List<MasterKeyEntity> rows) {
        final MasterKey.Material material = derive(given, running);
        if (!matches(material, running)) {
            material.wipe();
            throw new IllegalActionException("A replacement of the MasterKey by version " + running.getVersion()
                    + " is under way: the next MasterKey must be the one it replaces with.");
        }
        if (masterKey.isLoaded(running.getVersion())) {
            material.wipe();
        } else if (!startHolds(running, current, current, keysOf(current, beside)) || !startHolds(running, current, running.getVersion(), material)) {
            material.wipe();
            RowSealAlarm.failed(MasterKeyEntity.TABLE, versionKey(running.getVersion()));
            throw refusalOfUnsealedStart(running, current);
        } else if (add(material, running, beside)) {
            writeNewer(rows);
        } else {
            throw new IllegalActionException(KEY_CHANGED);
        }
    }

    /** Keeps the next key a request gave beside the current one it gave, in memory only, once the request has done what it must. */
    private void keepGivenNext(final byte[] given, final int current, final String beside) {
        if (given == null) {
            return;
        }
        final MasterKey.Kept kept = masterKey.keepNextSecret(given, beside);
        if (kept != MasterKey.Kept.HELD) {
            throw new IllegalActionException((kept == MasterKey.Kept.ANOTHER) ? ANOTHER_NEXT : KEY_CHANGED);
        }
        final MasterKeyEntity running = dao.findNextMasterKey();
        if (running != null) {
            // Another request may have unlocked the stone first, without this key: the keys this request tried were
            // discarded then, and the version of the replacement must be loaded now, as the key is held.
            checkRunning(given, current, beside, running, dao.findAllMasterKeys());
            LOGGER.info("The next MasterKey was given with the request and is kept in memory: the replacement of the "
                    + "MasterKey by version {} is under way.", running.getVersion());
        } else {
            LOGGER.info("The next MasterKey was given with the request and is kept in memory: a replacement of the "
                    + "MasterKey can be started.");
        }
    }

    // The passphrase is checked before the secret is read, see perform.
    /**
     * The Stone Administrator proves who they are, with the passphrase or,
     * for a Stone Administrator who forgot it, with the account recovery
     * code and a new passphrase: the same recovery as the update request
     * does, so a stone which restarts locked is not lost with the passphrase.
     * The first account of a stone is made here, and gets its code.
     *
     * @param request The request
     * @return A new account recovery code, or null if none was made
     */
    private byte[] authenticateAdministrator(final MasterKeyRequest request) {
        final byte[] credential = request.getCredential();
        if (request.getCredentialType() == CredentialType.RECOVERY) {
            final byte[] newPassphrase = request.getNewCredential();
            try {
                final MemberEntity admin = findAdmin(request);
                final byte[] code = onStoredSettings(() -> recoverAccount(admin, openRecovery(admin, credential), newPassphrase));
                RecoveryAttempts.recovered(admin.getExternalId());

                return code;
            } finally {
                Arrays.fill(credential, (byte) 0);
                Arrays.fill(newPassphrase, (byte) 0);
            }
        }
        final MemberEntity admin = findAdmin(request);
        final MemberKeyPair pair = checkPassphrase(admin, credential, INVALID_CREDENTIALS);

        return claimedByThisRequest() ? onStoredSettings(() -> issueRecoveryKeyIfEnabled(admin, pair)) : null;
    }

    /**
     * <p>An unlocked stone only confirms that what the Stone Administrator gives is its MasterKey; nothing is changed
     * or stored. A secret which isn't is refused as such.</p>
     *
     * <p>A source is read as one which a request named: an {@code https:} source only at a public address, unless
     * {@code EDS_MASTERKEY_PRIVATE_SOURCES} allows the others, as the Stone Administrator is not the one who runs the
     * host, whose network the stone must not knock on. Whatever fails, the read or the secret, is answered alike, and
     * when the longest read would have ended, so neither the answer nor its time tells about files or hosts.</p>
     */
    private MasterKeyResponse processUnlocked(final MasterKeyRequest request) {
        final MasterKeyEntity stored = dao.findCurrentMasterKey();
        final byte[] secret = request.getSecret();
        // Read once: the key which the request must show, and beside which its next key is kept.
        final String beside = masterKey.getKcv();
        // After the check value: if the stone switches in between, nothing is added beside the one before.
        final int current = masterKey.getVersion();

        // The same stretch as of the start, in a place to check a passphrase: a request is paid for like it. The place
        // is taken before a source is read, so that a busy answer doesn't depend on the source.
        try (var _ = crypto.passphrasePlace()) {
            if (secret != null) {
                if (!isTheMasterKey(secret, stored, beside)) {
                    // The MasterKey stays what it is: a different secret doesn't replace it, and nothing is wrapped anew.
                    throw new IllegalActionException(DIFFERENT_SECRET);
                }
            } else {
                confirmSource(request.getUrl(), stored, beside);
            }
            final byte[] given = request.getNextSecret();
            if (given != null) {
                checkGivenNext(given, current, beside);
                keepGivenNext(given, current, beside);
            }
        }

        return new MasterKeyResponse(ReturnCode.SUCCESS, "MasterKey unlocked.");
    }

    private static void confirmSource(final String url, final MasterKeyEntity stored, final String kcv) {
        final long started = System.nanoTime();
        byte[] read = null;
        try {
            read = MasterKey.readMasterKeySecretFromUrl(url, allowPrivateSources());
        } catch (EDSException e) {
            throwIfBusy(e);
            LOGGER.warn("The source named in the MasterKey request could not be read: {}", e.getMessage());
        }
        final boolean confirmed = (read != null) && isTheMasterKey(read, stored, kcv);
        wipe(read);
        if (!confirmed) {
            if (read != null) {
                LOGGER.warn("The source named in the MasterKey request does not hold the MasterKey of this EDS.");
            }
            waitOutTheFailure(started);
            throw new IllegalActionException(SOURCE_NOT_CONFIRMED);
        }
    }

    private static boolean isTheMasterKey(final byte[] secret, final MasterKeyEntity stored, final String kcv) {
        boolean same = false;
        if (stored != null) {
            final MasterKey.Material material = derive(secret, stored);
            same = MessageDigest.isEqual(Crypto.stringToBytes(material.kcv()), Crypto.stringToBytes(kcv));
            material.wipe();
        }

        return same;
    }

    // =========================================================================
    // Internal Methods
    // =========================================================================

    /**
     * The stored MasterKey. If there is none, this is a first setup, which
     * only one stone of the database may do: it takes the lock of the setup,
     * and reads again, as the stone which held it may have set the MasterKey
     * up while this waited. A MasterKey found then is treated as any other
     * which was there from the start.
     */
    private MasterKeyEntity findOrLockFirstSetup() {
        MasterKeyEntity stored = dao.findCurrentMasterKey();

        if (stored == null) {
            dao.lockSetup();
            stored = dao.findCurrentMasterKey();
        }

        return stored;
    }

    /** Sets up the MasterKey of a new database at the start of the stone, and unlocks it; its key check value is answered. */
    private String setupMasterKey(final byte[] secret) {
        final MasterKey.Material material = newMasterKey(secret);
        installAtStart(material, 1);
        registerUndo(material);
        // The first rows of the settings are sealed, and the names with them: from now on a row which is missing is seen.
        // No lock of the manifest: the setup lock is held and there is no account, so no change of the settings
        // exists (RUNTIME.md, "The one order").
        SettingsSeal.renew(dao);

        return material.kcv();
    }

    /** Stores the version 1 of the MasterKey of a new database: its key check value, and the salt and the iterations of its stretch. */
    private MasterKey.Material newMasterKey(final byte[] secret) {
        verifyEntropy("MasterKey secret", secret);
        final byte[] salt = MasterKey.newSalt();
        final int iterations = MasterKey.DEFAULT_ITERATIONS;
        final MasterKey.Material material = MasterKey.derive(secret, salt, iterations);
        saveMasterKey(1, material.kcv(), salt, iterations);

        return material;
    }

    private void saveMasterKey(final int version, final String kcv, final byte[] salt, final int iterations) {
        final MasterKeyEntity entity = new MasterKeyEntity();
        entity.setVersion(version);
        entity.setKcv(kcv);
        entity.setKdfSalt(Base64.getEncoder().encodeToString(salt));
        entity.setKdfIterations(iterations);
        dao.save(entity);
    }

    /**
     * How many secrets this JVM has stretched for a MasterKey row: the hook of the tests which count what a request
     * does before the Stone Administrator is authenticated.
     *
     * @return The count
     */
    static int derivations() {
        return DERIVATIONS.get();
    }

    /** Stretches the secret with the salt and the iterations the database names. */
    private static MasterKey.Material derive(final byte[] secret, final MasterKeyEntity stored) {
        DERIVATIONS.incrementAndGet();
        final byte[] salt;
        try {
            salt = Base64.getDecoder().decode(stored.getKdfSalt());
        } catch (IllegalArgumentException e) {
            throw new CryptoException("The salt of the MasterKey in the database is not Base64.", e);
        }

        return MasterKey.derive(secret, salt, stored.getKdfIterations());
    }

    private static boolean matches(final MasterKey.Material material, final MasterKeyEntity stored) {
        return MessageDigest.isEqual(Crypto.stringToBytes(material.kcv()), Crypto.stringToBytes(stored.getKcv()));
    }

    /**
     * Only the Stone Administrator may give the MasterKey: the first
     * account of the stone, whatever its name. On a stone without accounts
     * nobody is it yet, and who gives the first MasterKey becomes it. This
     * needs the claim code of the stone (see {@link ClaimCode}), and is checked
     * before anything is done with the secret. On an unlocked stone, the name is
     * checked before anything is done with the secret too; on a locked one, with the
     * key which the secret gives ({@link #processLocked}), as before it there is
     * no account to do the work of a passphrase with.
     */
    private void checkPermitted(final Authentication authentication) {
        // Read as columns, not as an entity: the stone may be locked, and the seal of a row can't be checked without
        // the MasterKey. The account which is authenticated afterwards is loaded, so its seal is checked then.
        final boolean claimed = dao.countMembers() != 0;
        if (claimed) {
            ClaimCode.getInstance().consume();
            if (masterKey.isUnlocked()) {
                checkStoneAdministrator(authentication);
            }
        } else if (!ClaimCode.getInstance().permits(authentication.getClaimCode())) {
            // Also the claim code, before the secret is read from anywhere: who
            // doesn't have it has no say in the key protection of a fresh stone.
            throw refused(authentication);
        } else if (authentication.getCredentialType() == CredentialType.RECOVERY) {
            throw refusedRecovery(authentication.getCredential());
        }
    }

    /**
     * Any other account than the Stone Administrator's is answered as a wrong credential, the same as a wrong
     * passphrase of the Stone Administrator, so that the answer doesn't tell whose name it is; it also takes as long:
     * the work of checking a passphrase is done, and the wrong passphrase of the name is delayed as any other.
     * This stays an AUTHENTICATION_WARNING (401), not an AUTHORIZATION_WARNING: it is answered before anything is
     * authenticated, and a 403 would tell whose name the Stone Administrator's is.
     */
    private void checkStoneAdministrator(final Authentication authentication) {
        // Compared as a login finds the account: in the folded form of the column name_lower.
        final String adminName = dao.findStoneAdministratorFoldedName();
        final String name = nameOf(authentication.getAccountName());
        if ((adminName == null) || !MessageDigest.isEqual(adminName.getBytes(StandardCharsets.UTF_8), CaseFolding.of(name).getBytes(StandardCharsets.UTF_8))) {
            final AuthenticationException refusal = refused(authentication);
            failedAttempt(name);
            throw refusal;
        }
    }

    private AuthenticationException refused(final Authentication authentication) {
        if (authentication.getCredentialType() == CredentialType.RECOVERY) {
            return refusedRecovery(authentication.getCredential());
        }
        spendThePassphraseCost(authentication.getCredential());

        return new AuthenticationException(INVALID_CREDENTIALS);
    }

    /**
     * A recovery code for a name which isn't the Stone Administrator's:
     * refused as any other, after the work of opening a wrapper where the stone
     * can (it can't while locked, and so counts the refusal only).
     */
    private AuthenticationException refusedRecovery(final byte[] code) {
        if (masterKey.isUnlocked()) {
            openRecovery(null, code);
        }
        RecoveryAttempts.refused();

        return new AuthenticationException(INVALID_RECOVERY);
    }

    private MemberEntity findAdmin(final Authentication authentication) {
        final MemberEntity admin = stoneAdministrator();

        return (admin != null) ? admin
                : onStoredSettings(() -> claimStone(nameOf(authentication.getAccountName()), authentication.getCredential(), authentication.getClaimCode()));
    }
}
