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

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RecoveryKeys;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.MasterKeySeal;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.Turnstile;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.Sealed;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The replacement of the MasterKey (RUNTIME.md, "Replacing the MasterKey"):
 * the request which starts it, and the steps which the job takes, each in a
 * transaction of its own.</p>
 *
 * <p>Every value which is sealed under the MasterKey, and every seal of a row,
 * is sealed anew with the version which replaces the current one; the version
 * is in each sealed value and in each seal, so both open while the job runs, and
 * the state of the job is the database itself: what is not yet of the new
 * version is what is left. When nothing is left, {@link #flip} makes the new
 * version the current one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class MasterKeyRotationManager extends AbstractManager<CommonDao, MasterKeyRotationResponse, MasterKeyRotationRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(MasterKeyRotationManager.class);
    private static final String AFTER = "after";
    private static final String SKIP_LOCKED_HINT = "jakarta.persistence.lock.timeout";
    // org.hibernate.LockOptions.SKIP_LOCKED
    private static final int SKIP_LOCKED = -2;
    private static final String ID = "id";
    private static final String EXTERNAL_ID = "e.externalId";
    private static final String NAME = "e.name";
    private static final String CIRCLE_KEY = "e.circleKey";
    private static final String MEMBER_AND_CIRCLE = "str(e.member.id) || '/' || str(e.circle.id)";
    /** How much of a value the count reads: its version is in the first characters, and the marker of an invitation is told from a longer text. */
    private static final int VALUE_HEAD = ProcessMemberManager.INVITATION_MARKER.length() + 1;
    /** How many of the rows which are left are named, for the job to wait for them one by one. */
    private static final int NAMED_ROWS = 100;
    /** How long the job waits for a row, in milliseconds, unless {@link #heldWait()} has a reason for another time. */
    private static final long HELD_WAIT_MILLIS = 300_000;

    /**
     * The tables which hold values or seals under the MasterKey, in the order the job takes them. The seal of the state of a replaced
     * version ({@link MasterKeySeal}) is not one of them: it is of the new version, is cleared at the retirement and never made anew.
     */
    public enum Table {
        MEMBERS("MemberEntity", MemberEntity.TABLE, EXTERNAL_ID, "", "e.privateKey", "e.salt", "e.recoveryKey"),
        TRUSTEES("TrusteeEntity", TrusteeEntity.TABLE, MEMBER_AND_CIRCLE, "", CIRCLE_KEY, "e.previousCircleKey"),
        INVITATIONS("InvitationEntity", InvitationEntity.TABLE, MEMBER_AND_CIRCLE, "", CIRCLE_KEY),
        CIRCLES("CircleEntity", CircleEntity.TABLE, EXTERNAL_ID, ""),
        KEYS("KeyEntity", KeyEntity.TABLE, "str(e.id)", ""),
        FEATURES("FeatureEntity", FeatureEntity.TABLE, NAME, ""),
        CIRCLE_FEATURES("CircleFeatureEntity", CircleFeatureEntity.TABLE, "str(e.circle.id) || '/' || str(e.feature.id)", ""),
        METADATA("MetadataEntity", MetadataEntity.TABLE, "e.externalId || ' of the Circle ' || c.externalId", " left join e.circle c"),
        ENTRIES("EntryEntity", EntryEntity.TABLE, "m.externalId", " left join e.metadata m"),
        SETTINGS("SettingEntity", SettingEntity.TABLE, NAME, "", "e.setting");

        private final String entity;
        private final String sealTable;
        private final String columns;
        private final String joins;

        // The values are those of valuesOf(), in its order.
        Table(final String entity, final String sealTable, final String name, final String joins, final String... values) {
            this.entity = entity;
            this.sealTable = sealTable;
            this.columns = "e.id, e.rowMac, " + name + Stream.of(values).map(value -> ", substring(" + value + ", 1, " + VALUE_HEAD + ")").collect(Collectors.joining());
            this.joins = joins;
        }

        // No join fetch of the keys of a Trustee here: the step locks the rows (PESSIMISTIC_WRITE), and
        // PostgreSQL refuses FOR UPDATE on the nullable side of the outer join. The rows are read under withoutCheck.
        private String query() {
            return batch("e", "");
        }

        // For the count, without a lock: what has a version and what names the row, in one statement. A rotation of a Circle or a deletion
        // which commits between two would take away what the rows of the first refer to. An outer join leaves out no row.
        private String queryVersions() {
            return batch(columns, joins);
        }

        private String queryId() {
            return batch("e.id", "");
        }

        private String batch(final String what, final String joins) {
            return "select " + what + " from " + entity + " e" + joins + " where e.id > :" + AFTER + " order by e.id asc";
        }

        // One row, on the entity alone, for the same reason as the first; find() would read first and lock with a second statement.
        private String queryOne() {
            return "select e from " + entity + " e where e.id = :" + ID;
        }
    }

    /**
     * A row which is left of another version.
     *
     * @param table The table
     * @param id    The internal ID of the row
     * @param name  What names it in the log, which holds no value: the table, the key and, for a Data Object, the Circle
     */
    public record StaleRow(Table table, long id, String name) {
    }

    /**
     * What is left of other versions.
     *
     * @param count How many rows
     * @param rows  The first of them, in the order of the job
     */
    public record Left(long count, List<StaleRow> rows) {
    }

    /**
     * What a step found.
     *
     * @param last    The ID of the last row it looked at, or -1 if there were none after the one it started from
     * @param changed How many rows it sealed anew
     * @param failed  How many rows it left as they are, as they fail their seal or a value of theirs doesn't open
     */
    public record Pass(long last, int changed, int failed) {
    }

    /** What the job does next. */
    public enum Outcome {
        /** Values are left of an older version, the next pass takes them. */
        MORE,
        /** The new MasterKey is the current one, committed with this step. */
        FLIPPED,
        /** There was nothing to do: the version is the current one already. */
        NOTHING,
        /**
         * The version is neither the next one nor the current one any more: its row was retired or removed in the
         * database while the job sealed with it, which no replacement does. Nothing takes over.
         */
        LOST
    }

    private final EntityManager entityManager;
    private final MasterKey masterKey = MasterKey.getInstance();
    // What the request started, until it is committed and loaded: null for none.
    private MasterKey.Material started = null;
    private int startedVersion = 0;
    // The key check value of the current key which the source of the new one was held beside.
    private String startedBeside = null;

    public MasterKeyRotationManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new CommonDao(entityManager));
        this.entityManager = entityManager;
    }

    // =========================================================================
    // The request which starts it
    // =========================================================================

    /**
     * Starts the replacement: the Stone Administrator, with the passphrase, and only if this stone has the source of the new
     * MasterKey, which differs from the current one and has the strength of one (that was checked when it was read at
     * the start), and no other replacement runs, and the one before was completed. The new MasterKey gets its own random
     * salt and the iterations of a new one, and is stored as the next one. It is loaded beside the current one by
     * {@link #loadStarted()}, which the caller calls when the request is committed, so a start which is lost loads nothing;
     * the job, which the caller starts after that, seals the stored values anew.
     *
     * @param request The request
     * @return The versions
     */
    @Override
    public MasterKeyRotationResponse perform(final MasterKeyRotationRequest request) {
        verifyRequest(request, Permission.MASTER_KEY);
        Arrays.fill(request.getCredential(), (byte) 0);
        // The role is told first (403), whatever is sent; only then the kind of credential (401): a Session is not accepted.
        requireStoneAdministrator();
        if (request.getCredentialType() != CredentialType.PASSPHRASE) {
            throw new AuthenticationException(PASSPHRASE_ONLY);
        }

        final String beside = masterKey.getKcv();
        final byte[] next = masterKey.getNextSecret(beside);
        if (next == null) {
            throw new IllegalActionException("This stone was started without the source of the next MasterKey (EDS_MASTERKEY_NEXT_URL), or it was refused "
                    + "(it is a MasterKey this EDS used before, the current one or a replaced one, or it is too weak), "
                    + "or the stone locked itself since, which forgets it. Every stone must be started with it beside the current one.");
        }

        try {
            // Two stones which are asked at once: one at a time.
            dao.lockSetup();
            if (dao.findNextMasterKey() != null) {
                throw new IllegalActionException("A replacement of the MasterKey is already under way.");
            }
            final List<MasterKeyEntity> rows = dao.findAllMasterKeys();
            if (rows.stream().filter(row -> row.getState() == MasterKeyState.ACTIVE).count() > 1) {
                throw new IllegalActionException("The last replacement of the MasterKey is not complete: the MasterKey before it is still used by values which have not been sealed anew.");
            }
            final int current = masterKey.getVersion();
            final int version = rows.stream().mapToInt(MasterKeyEntity::getVersion).max().orElse(current) + 1;
            if (version > MAX_VERSION) {
                throw new IllegalActionException("The database has had as many MasterKeys as it can.");
            }

            final byte[] salt = MasterKey.newSalt();
            final int iterations = MasterKey.DEFAULT_ITERATIONS;
            final MasterKey.Material material = MasterKey.derive(next, salt, iterations);
            started = material;
            final MasterKeyEntity entity = new MasterKeyEntity();
            entity.setVersion(version);
            entity.setKcv(material.kcv());
            entity.setKdfSalt(Base64.getEncoder().encodeToString(salt));
            entity.setKdfIterations(iterations);
            entity.setState(MasterKeyState.NEXT);
            // With both keys, in the transaction which starts it: the new one is not loaded yet.
            entity.setStateSeal(MasterKeySeal.seal(entity, material, current, masterKey.loadedMaterial(current)));
            dao.save(entity);
            startedVersion = version;
            startedBeside = beside;

            final MasterKeyRotationResponse response = new MasterKeyRotationResponse(ReturnCode.SUCCESS,
                    "The replacement of the MasterKey is started. Every stored value is sealed anew in the background.");
            response.setVersion(current);
            response.setNextVersion(version);

            return response;
        } finally {
            Arrays.fill(next, (byte) 0);
        }
    }

    /**
     * Loads the version which the request started, beside the current one. Called once, when the request is committed,
     * and not for a request which was rolled back. A stone which is locked, or locks meanwhile, loads nothing and the
     * caller goes on: the job answers that it has no key, and the check of every minute takes the version up from its row.
     * Nor does a stone which was locked and has another current key by then: the new version was made from the key which
     * was held beside the one before.
     */
    public void loadStarted() {
        if (started != null) {
            final MasterKey.Material material = started;
            final int version = startedVersion;
            final String beside = startedBeside;
            started = null;
            startedVersion = 0;
            startedBeside = null;
            try {
                if (masterKey.addVersion(material, version, beside)) {
                    LOGGER.info("The replacement of the MasterKey is started: version {} replaces version {}.", version, masterKey.getVersion());
                } else {
                    LOGGER.warn("The new version {} of the MasterKey was not loaded, as the current MasterKey of this stone changed meanwhile.", version);
                }
            } catch (EDSException e) {
                LOGGER.warn("The new version {} of the MasterKey was not loaded, as this stone is locked.", version, e);
            }
        }
    }

    /** Wipes the version which the request made, if it is not loaded: for a request which failed or was rolled back. */
    public void forgetStarted() {
        if (started != null) {
            started.wipe();
            started = null;
        }
    }

    /** For the tests: what the request made, until it is loaded or forgotten. */
    MasterKey.Material startedMaterial() {
        return started;
    }

    private static final int MAX_VERSION = 0xFFFF;
    private static final String PASSPHRASE_ONLY = "The replacement of the MasterKey is only started with the passphrase of the Stone Administrator, not with a Session.";

    // =========================================================================
    // The steps of the job
    // =========================================================================

    /**
     * Where the replacement is.
     *
     * @return The version which replaces the current one, or null if none is under way
     */
    public Integer nextVersion() {
        final MasterKeyEntity next = dao.findNextMasterKey();

        return (next == null) ? null : next.getVersion();
    }

    /**
     * The version which is current in the database.
     *
     * @return The version, or 0 if there is none
     */
    public int currentVersion() {
        final MasterKeyEntity current = dao.findCurrentMasterKey();

        return (current == null) ? 0 : current.getVersion();
    }

    /**
     * Whether a version which the table names as the one to seal with is older than one in use, here or in the database, which
     * only a change of the table brings about: with an old MasterKey loaded, to open what is left, the job would seal everything
     * with it again. A newer version which is loaded is in use before its take-over too, as the job and the writers seal with it.
     * The log names the version.
     *
     * @param version The version which the table names as the next one or as the current one
     * @return True if the job must not seal with it
     */
    public boolean refusesOlder(final int version) {
        final int loaded = masterKey.loadedVersions().stream().mapToInt(Integer::intValue).max().orElse(0);
        final int used = Math.max(loaded, currentVersion());
        final boolean older = version < used;
        if (older) {
            LOGGER.error("The table eds_masterkey names the MasterKey version {} as the one to seal with, which is older than the version {} in use: no "
                    + "replacement goes back, the table was changed. Nothing is sealed with it, and it does not take over. Put the rows back: the version "
                    + "in use is ACTIVE, or NEXT if it has not taken over yet, and an older one RETIRED, or ACTIVE until the log says that it is retired.",
                    version, used);
        }

        return older;
    }

    /**
     * Whether the retirement is still to let go of a version: it is older than the current one, and is in use or has a seal of
     * its state. A row which was marked as retired by hand still has the seal, with which it could be put in use again.
     */
    static boolean isLeftBehind(final MasterKeyEntity row, final int current) {
        return (row.getVersion() < current) && ((row.getState() == MasterKeyState.ACTIVE) || !row.getStateSeal().isEmpty());
    }

    /**
     * The MasterKeys which are older than the current one and which the retirement has not let go of: what the last steps
     * of the replacement let go of.
     *
     * @return Their versions
     */
    public List<Integer> olderVersions() {
        final int current = currentVersion();

        return dao.findAllMasterKeys().stream()
                .filter(row -> isLeftBehind(row, current))
                .map(MasterKeyEntity::getVersion).toList();
    }

    /**
     * <p>Seals the rows of a table after the given one anew with the version, a batch in this transaction. The rows are
     * locked while they are sealed, those which a request holds are left to the next pass instead of waited for, as
     * a batch holds many rows and must not wait with them in hand; the job waits for a row which stays held in a step of
     * its own ({@link #rewrapHeld}).</p>
     *
     * <p>A row is only sealed anew if its seal holds, with the version which made it, and every value of it opens
     * where it is: a row which someone changed, put in or moved is never blessed with a seal of the new version. Such a
     * row is left as it is, counted, and named in the log by the alarm of the seals; the others are sealed anew, so
     * one bad row doesn't keep the job from the rest. The rows are loaded without the check of the load, which would
     * fail the whole batch for one of them, and checked here one by one.</p>
     *
     * @param table  The table
     * @param target The version to seal with, which must be loaded
     * @param after  The ID of the last row of the batch before, 0 for the first
     * @param limit  How many rows at most
     * @return The last row it looked at, how many it sealed anew and how many it left as they fail
     */
    public Pass rewrap(final Table table, final int target, final long after, final int limit) {
        final Pass[] pass = new Pass[1];
        RowSealListener.withoutCheck(() -> pass[0] = rewrapUnchecked(table, target, after, limit));

        return pass[0];
    }

    private Pass rewrapUnchecked(final Table table, final int target, final long after, final int limit) {
        final List<? extends EDSEntity> rows = entityManager.createQuery(table.query(), EDSEntity.class)
                .setParameter(AFTER, after)
                .setMaxResults(limit)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .setHint(SKIP_LOCKED_HINT, SKIP_LOCKED)
                .getResultList();
        // Skipped rows leave holes in the batch: the next batch goes on from the last row, not from a count.
        if (rows.isEmpty()) {
            // Either nothing is left, or every row of the batch is held by a request: tell them apart.
            return new Pass(lastIdAfter(table, after), 0, 0);
        }
        final long last = rows.stream().mapToLong(EDSEntity::getId).max().orElse(-1);
        final int[] done = sealAll(rows, target);
        entityManager.clear();

        return new Pass(last, done[0], done[1]);
    }

    /** Seals the rows, which are locked, anew and writes them: how many it sealed, and how many it left as they fail. */
    private int[] sealAll(final List<? extends EDSEntity> rows, final int target) {
        final int[] done = new int[2];
        masterKey.sealingWith(target, () -> {
            for (final EDSEntity row : rows) {
                final Sealing sealing = seal((Sealed) row, target);
                if (sealing == Sealing.SEALED) {
                    done[0]++;
                } else if (sealing == Sealing.FAILED) {
                    done[1]++;
                }
            }
            entityManager.flush();
        });

        return done;
    }

    /**
     * <p>Waits for one row which was left, as a request held it whenever the job came by, and seals it anew, in this
     * transaction, which holds no other row. For the row of a Member or a Trustee it takes the queue before the row first
     * ({@link Turnstile}), as requests may hold such a row one over the other without a gap.</p>
     *
     * <p>A row which is gone, is sealed already, or fails its seal (which the alarm names) is passed over. A row which
     * doesn't come free within {@link #heldWait()} ends the step with the failure of the database.</p>
     *
     * @param row    The row
     * @param target The version to seal with, which must be loaded
     */
    public void rewrapHeld(final StaleRow row, final int target) {
        withinHeldWait(() -> {
            if (row.table() == Table.MEMBERS) {
                Turnstile.MEMBERS.take(entityManager, row.id());
            } else if (row.table() == Table.TRUSTEES) {
                Turnstile.TRUSTEES.take(entityManager, row.id());
            }
            RowSealListener.withoutCheck(() -> sealAll(entityManager.createQuery(row.table().queryOne(), EDSEntity.class)
                    .setParameter(ID, row.id())
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getResultList(), target));
        });
    }

    /** Does the work with the limit of {@link #heldWait()}, which H2 keeps for the connection: a failure to put it back must neither hide what failed nor undo a seal. */
    private void withinHeldWait(final Runnable work) {
        final long before = dao.limitLockWait(heldWait());
        try {
            work.run();
        } finally {
            try {
                dao.restoreLockWait(before);
            } catch (PersistenceException e) {
                LOGGER.debug("The limit on the wait for a lock could not be put back.", e);
            }
        }
    }

    /**
     * How long the job waits for a lock, in milliseconds: five minutes, or twice the ordinary time if that is longer, so
     * that the requests before it give up first; but at most a quarter of the time a step may last, as the limit is for
     * each lock, and a row may cost three (its queue, the queue of the database for the row, and the row).
     */
    public long heldWait() {
        final long wait = Math.max(HELD_WAIT_MILLIS, 2 * LockTimeout.millis());

        return Math.min(wait, settings.getStreamTransactionTimeout() * 1000L / 4);
    }

    /** The first row after the given one, without a lock, if there is one: the last of a batch which was all skipped. */
    private long lastIdAfter(final Table table, final long after) {
        final List<Long> ids = entityManager.createQuery(table.queryId(), Long.class)
                .setParameter(AFTER, after)
                .setMaxResults(1)
                .getResultList();

        return ids.isEmpty() ? -1 : ids.getFirst();
    }

    /**
     * How many rows are left which are not sealed with the version: the values of other versions and the seals of
     * other versions. Read without a lock.
     *
     * @param target The version
     * @return The number of rows
     */
    public long stale(final int target) {
        return left(target).count();
    }

    /**
     * As {@link #stale(int)}, and which rows they are, the first {@value #NAMED_ROWS} of them.
     *
     * @param target The version
     * @return The number of rows, and the first ones
     */
    public Left left(final int target) {
        // Only the versions are read, no entity: a row which fails its seal is one which is left, and is counted, not a failure of the count.
        long stale = 0;
        final List<StaleRow> named = new ArrayList<>();
        for (final Table table : Table.values()) {
            List<Object[]> rows = versions(table, 0);
            while (!rows.isEmpty()) {
                for (final Object[] row : rows) {
                    final String name = (String) row[2];
                    if (stale(table.sealTable, (String) row[1], name, Arrays.asList(Arrays.copyOfRange(row, FIRST_VALUE, row.length, String[].class)), target)) {
                        stale++;
                        if (named.size() < NAMED_ROWS) {
                            named.add(new StaleRow(table, (Long) row[0], table.sealTable + ' ' + name));
                        }
                    }
                }
                rows = versions(table, (Long) rows.getLast()[0]);
            }
        }

        return new Left(stale, named);
    }

    private static final int STALE_BATCH = 500;
    private static final int FIRST_VALUE = 3;

    private List<Object[]> versions(final Table table, final long after) {
        return entityManager.createQuery(table.queryVersions(), Object[].class).setParameter(AFTER, after).setMaxResults(STALE_BATCH).getResultList();
    }

    /**
     * Makes the new MasterKey the current one, if nothing is left of another version: under the lock of the setup, so
     * no other stone starts or finishes a replacement at the same time. The Sessions end (they are sealed with the
     * MasterKey, and a token is only a token), and so do the invitations which were not accepted, as the token
     * of an invitation is only kept as a keyed hash under the current version, which can't be made anew without the
     * token.
     *
     * @param target The version which replaces the current one
     * @return FLIPPED if it is the current one now, MORE if values were left, NOTHING if it is the current one already,
     *         LOST if it is neither the next one nor the current one any more, or is older than the one in use
     */
    public Outcome flip(final int target) {
        dao.lockSetup();
        final MasterKeyEntity next = dao.findNextMasterKey();
        if ((next == null) || (next.getVersion() != target) || refusesOlder(target)) {
            return (currentVersion() == target) ? Outcome.NOTHING : Outcome.LOST;
        }
        if (stale(target) > 0) {
            return Outcome.MORE;
        }

        final int[] ended = new int[1];
        withinHeldWait(() -> masterKey.sealingWith(target, () -> ended[0] = endInvitations()));
        dao.removeAllSessions();
        next.setState(MasterKeyState.ACTIVE);
        // The seal of the start has done its work: left there, the two states would be enough to make the replacement look as if it were under way.
        next.setStateSeal("");
        vouchForTheReplaced(target);
        entityManager.flush();
        LOGGER.info("The MasterKey version {} is the current one: all Sessions ended, {} invitations which were not accepted ended.", target, ended[0]);

        return Outcome.FLIPPED;
    }

    /**
     * Seals, with both versions, that the one it replaces is still in use, so a stone which is started before
     * the retirement loads it to open what is left. The stone vouches only for its own current key, by version and check value:
     * a table in which somebody marked the versions of a finished replacement as under way gets no seal. A take-over which
     * seals nothing says so.
     */
    private void vouchForTheReplaced(final int target) {
        final int own = masterKey.getVersion();
        final MasterKeyEntity replaced = dao.findAllMasterKeys().stream()
                .filter(row -> (row.getState() == MasterKeyState.ACTIVE) && (row.getVersion() == own) && (own < target)
                        && Objects.equals(row.getKcv(), masterKey.getKcv()))
                .findFirst().orElse(null);
        if (replaced == null) {
            LOGGER.warn("The state of the MasterKey which version {} replaces was not sealed, as no older row in use is the key of this stone: the table "
                    + "eds_masterkey was changed.", target);
        } else {
            replaced.setStateSeal(MasterKeySeal.seal(replaced, masterKey.loadedMaterial(own), target, masterKey.loadedMaterial(target)));
        }
    }

    /** Ends the invitations which were not accepted, and answers how many. */
    private int endInvitations() {
        int ended = 0;
        final LocalDateTime now = Utilities.newDate();
        for (final MemberEntity pending : dao.findPendingInvitations()) {
            // The list was read without a lock: an acceptance which holds the row (after the setup lock, as Member rows come second) is waited for,
            // and a row which it made an account of is left as it is.
            if (dao.lockOneOfManyMembers(pending.getId())) {
                dao.refresh(pending);
                if (stillPending(pending, now)) {
                    pending.setInvitationExpire(now);
                    pending.reseal();
                    ended++;
                }
            }
        }
        entityManager.flush();

        return ended;
    }

    private static boolean stillPending(final MemberEntity member, final LocalDateTime now) {
        return Objects.equals(member.getPrivateKey(), CredentialType.INVITATION.name()) && (member.getInvitationExpire() != null)
                && member.getInvitationExpire().isAfter(now);
    }

    /**
     * Lets go of the MasterKeys before the current one, once nothing is sealed with them: their rows are kept, as a record.
     * The Sessions which are not sealed with the current version end with it: a login which a stone made behind the flip,
     * as it didn't know of the take-over yet or its transaction was under way while the flip ended the others, wrote its
     * Session with the older version, which nobody could open any more once it is let go of.
     *
     * @param current The current version
     * @return The versions which were let go of
     */
    public List<Integer> retire(final int current) {
        dao.lockSetup();
        if (stale(current) > 0) {
            return List.of();
        }
        final List<MasterKeyEntity> rows = dao.findAllMasterKeys();
        // The current version has no seal: one which is left of its start, as an older build took over, goes here.
        rows.stream().filter(row -> row.getVersion() == current).forEach(row -> row.setStateSeal(""));
        final List<MasterKeyEntity> older = rows.stream().filter(row -> isLeftBehind(row, current)).toList();
        older.forEach(row -> {
            row.setState(MasterKeyState.RETIRED);
            row.setStateSeal("");
        });
        final List<Integer> retired = older.stream().map(MasterKeyEntity::getVersion).toList();
        entityManager.flush();
        if (!retired.isEmpty()) {
            final int ended = dao.removeSessionsNotSealedWith(MasterKey.headerOf(current));
            LOGGER.info("The MasterKey versions {} are retired: nothing is sealed with them any more; {} Sessions which a login wrote with them after the "
                    + "take-over ended.", retired, ended);
        }

        return retired;
    }

    // =========================================================================
    // What is sealed in each row
    // =========================================================================

    /** What became of a row. */
    private enum Sealing {
        /** It was of the version already. */
        CURRENT,
        /** It is sealed anew. */
        SEALED,
        /** It fails its seal, or a value of it doesn't open: it is left as it is. */
        FAILED
    }

    /**
     * Seals what a row holds anew, if any of it is of another version, and if the row is what a stone sealed: its seal
     * holds and every value opens. The new values are all made before any is set, so a row of which one value
     * doesn't open is not changed at all (a change would be sealed anew when it is written).
     */
    private Sealing seal(final Sealed row, final int target) {
        if (!stale(row, target)) {
            return Sealing.CURRENT;
        }
        final Runnable change;
        try {
            if (!row.isSealed()) {
                RowSealAlarm.failed(row.sealTable(), row.sealKey());
                return Sealing.FAILED;
            }
            change = anew(row, target);
        } catch (CryptoException e) {
            // A value which doesn't open where it is, or a seal of a version which isn't loaded here: never blessed.
            LOGGER.debug("A row of {} is left as it is by the replacement of the MasterKey: {}", row.sealTable(), e.getMessage());
            RowSealAlarm.failed(row.sealTable(), row.sealKey());
            return Sealing.FAILED;
        }
        change.run();
        // The seal of the row changes with every row; the other rows hold nothing more.
        row.reseal();

        return Sealing.SEALED;
    }

    /** The values of a row sealed anew, made before any is set: what sets them. */
    private Runnable anew(final Sealed row, final int target) {
        if (row instanceof MemberEntity member) {
            return anewMember(member, target);
        }
        if (row instanceof TrusteeEntity trustee) {
            return anewTrustee(trustee, target);
        }
        if (row instanceof InvitationEntity grant) {
            final String key = rewrap(ProcessMemberManager.GRANT_OUTER_AAD + ProcessMemberManager.grantBinding(grant.getMember(), grant.getCircle()),
                    grant.getCircleKey(), target);
            return () -> grant.setCircleKey(key);
        }

        return () -> { };
    }

    private Runnable anewMember(final MemberEntity member, final int target) {
        // An invitation which was not accepted has a keyed hash of its token as its salt and no keys: nothing to seal anew.
        if (isPending(member)) {
            return () -> { };
        }
        final String salt = rewrap(memberSaltAad(member), member.getSalt(), target);
        final String privateKey = rewrap(memberOuterAad(member), member.getPrivateKey(), target);
        final String recoveryKey = (member.getRecoveryKey() == null) ? null
                : rewrap(RecoveryKeys.outerAad(member.getExternalId(), member.getKeyAlgorithm()), member.getRecoveryKey(), target);

        return () -> {
            member.setSalt(salt);
            member.setPrivateKey(privateKey);
            member.setRecoveryKey(recoveryKey);
        };
    }

    private Runnable anewTrustee(final TrusteeEntity trustee, final int target) {
        final String circleKey = rewrap(TRUSTEE_OUTER_AAD + trusteeBinding(trustee.getCircle(), trustee.getMember(), trustee.getKey()), trustee.getCircleKey(), target);
        final String previous = (trustee.getPreviousCircleKey() == null) ? null
                : rewrap(TRUSTEE_OUTER_AAD + trusteeBinding(trustee.getCircle(), trustee.getMember(), trustee.getPreviousKey()), trustee.getPreviousCircleKey(), target);

        return () -> {
            trustee.setCircleKey(circleKey);
            trustee.setPreviousCircleKey(previous);
        };
    }

    private String rewrap(final String aad, final String sealed, final int target) {
        return (MasterKey.versionOf(sealed) == target) ? sealed : crypto.rewrapWithMasterKey(aad, sealed);
    }

    private static boolean isPending(final MemberEntity member) {
        return Objects.equals(member.getPrivateKey(), ProcessMemberManager.INVITATION_MARKER);
    }

    /** Whether the row holds a seal or a value of another version than the target. */
    private static boolean stale(final Sealed row, final int target) {
        return stale(row.sealTable(), row.getRowMac(), row.sealKey(), valuesOf(row), target);
    }

    /** The same of what the count reads: a value which is null is one the row doesn't have. */
    private static boolean stale(final String table, final String rowMac, final String name, final List<String> values, final int target) {
        final boolean valueLeft;
        if (SettingEntity.TABLE.equals(table)) {
            // The manifest holds a seal of the names as its value: it is made anew with the version too.
            valueLeft = SettingsSeal.isManifest(name) && (RowSeal.versionOf(values.getFirst()) != target);
        } else {
            final boolean pending = MemberEntity.TABLE.equals(table) && ProcessMemberManager.INVITATION_MARKER.equals(values.getFirst());
            valueLeft = !pending && values.stream().filter(Objects::nonNull).anyMatch(value -> MasterKey.versionOf(value) != target);
        }

        return valueLeft || (RowSeal.versionOf(rowMac) != target);
    }

    /** The values of a row which have a version, in the order of its {@link Table}. */
    private static List<String> valuesOf(final Sealed row) {
        return switch (row) {
            case MemberEntity member -> Arrays.asList(member.getPrivateKey(), member.getSalt(), member.getRecoveryKey());
            case TrusteeEntity trustee -> Arrays.asList(trustee.getCircleKey(), trustee.getPreviousCircleKey());
            case InvitationEntity grant -> Collections.singletonList(grant.getCircleKey());
            case SettingEntity setting -> Collections.singletonList(setting.getSetting());
            default -> List.of();
        };
    }

    /**
     * Writes the manifest of the settings anew, with the version, after the rows of the table are sealed with it; only
     * if the settings are what the stones sealed: every row with the version of its seal, and the names with the
     * manifest as it is. A row which was deleted or put in would otherwise be blessed with the new manifest.
     *
     * <p>Under the lock of the settings, taken before the rows are read, so a change of the settings which commits
     * meanwhile is not overwritten; a missing manifest takes no lock and gives false.</p>
     *
     * @param target The version
     * @return True if it was written; false if the settings fail, which the alarm of the seals names
     */
    public boolean renewManifest(final int target) {
        // The lock of the manifest row, as every writer of the manifest takes it, comes before the rows are read: the
        // check and the names which are sealed are then what the last change of the settings committed. A missing
        // manifest cannot be locked; the check below fails for it, as it does without the lock.
        if (dao.findSettingByName(SettingsSeal.MANIFEST) != null) {
            dao.lockSettings();
        }
        final boolean holds = SettingsSeal.holds(dao.findAllAscending(SettingEntity.class, "id"));
        if (holds) {
            masterKey.sealingWith(target, () -> {
                SettingsSeal.renew(dao);
                entityManager.flush();
            });
        }
        entityManager.clear();

        return holds;
    }
}
