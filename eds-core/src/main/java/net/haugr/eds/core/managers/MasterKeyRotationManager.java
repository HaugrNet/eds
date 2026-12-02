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
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RecoveryKeys;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.Sealed;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The replacement of the MasterKey (PLAN.md, "Replacing the MasterKey"):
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

    /** The tables which hold values or seals under the MasterKey, in the order the job takes them. */
    public enum Table {
        MEMBERS("MemberEntity"),
        TRUSTEES("TrusteeEntity"),
        INVITATIONS("InvitationEntity"),
        CIRCLES("CircleEntity"),
        FEATURES("FeatureEntity"),
        CIRCLE_FEATURES("CircleFeatureEntity"),
        ENTRIES("EntryEntity"),
        SETTINGS("SettingEntity");

        private final String entity;

        Table(final String entity) {
            this.entity = entity;
        }

        private String query() {
            return "select e from " + entity + " e where e.id > :" + AFTER + " order by e.id asc";
        }
    }

    /**
     * What a step found.
     *
     * @param last    The ID of the last row it looked at, or -1 if there were none after the one it started from
     * @param changed How many rows it sealed anew
     */
    public record Pass(long last, int changed) {
    }

    /** What the job does next. */
    public enum Outcome {
        /** Values are left of an older version, the next pass takes them. */
        MORE,
        /** The new MasterKey is the current one, committed with this step. */
        FLIPPED,
        /** There was nothing to do: no replacement under way. */
        NOTHING
    }

    private final EntityManager entityManager;
    private final MasterKey masterKey = MasterKey.getInstance();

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
     * salt and the iterations of a new one, is stored as the next one, and is loaded beside the current one here;
     * the job, which the caller starts when the request is committed, seals the stored values anew.
     *
     * @param request The request
     * @return The versions
     */
    @Override
    public MasterKeyRotationResponse perform(final MasterKeyRotationRequest request) {
        verifyRequest(request, Permission.MASTER_KEY);
        Arrays.fill(request.getCredential(), (byte) 0);
        // The role of an administrator isn't enough, nor is a Session: only the first account, which proved its passphrase
        // with this request, as for the MasterKey request.
        final MemberEntity administrator = stoneAdministrator();
        if ((request.getCredentialType() != CredentialType.PASSPHRASE) || (administrator == null) || !Objects.equals(administrator.getId(), member.getId())) {
            throw new AuthenticationException(ONLY_THE_STONE_ADMINISTRATOR);
        }

        final byte[] next = masterKey.getNextSecret();
        if (next == null) {
            throw new IllegalActionException("This stone was started without the source of the next MasterKey (EDS_MASTERKEY_NEXT_URL), or it was refused "
                    + "(it is the current MasterKey, or too weak). Every stone must be started with it beside the current one.");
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
            final MasterKeyEntity entity = new MasterKeyEntity();
            entity.setVersion(version);
            entity.setKcv(material.kcv());
            entity.setKdfSalt(Base64.getEncoder().encodeToString(salt));
            entity.setKdfIterations(iterations);
            entity.setState(MasterKeyState.NEXT);
            dao.save(entity);
            masterKey.addVersion(material, version);
            LOGGER.info("The replacement of the MasterKey is started: version {} replaces version {}.", version, current);

            final MasterKeyRotationResponse response = new MasterKeyRotationResponse(ReturnCode.SUCCESS,
                    "The replacement of the MasterKey is started. Every stored value is sealed anew in the background.");
            response.setVersion(current);
            response.setNextVersion(version);

            return response;
        } finally {
            Arrays.fill(next, (byte) 0);
        }
    }

    private static final int MAX_VERSION = 0xFFFF;
    private static final String ONLY_THE_STONE_ADMINISTRATOR = "Only the Stone Administrator, with the passphrase, may start the replacement of the MasterKey.";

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
     * The MasterKeys which are older than the current one and are not retired: what the last steps of the replacement
     * let go of.
     *
     * @return Their versions
     */
    public List<Integer> olderVersions() {
        final int current = currentVersion();

        return dao.findAllMasterKeys().stream()
                .filter(row -> (row.getState() == MasterKeyState.ACTIVE) && (row.getVersion() < current))
                .map(MasterKeyEntity::getVersion).toList();
    }

    /**
     * Seals the rows of a table after the given one anew with the version, a batch in this transaction. The rows are
     * locked while they are sealed, those which a request holds are left to the next pass instead of waited for, so
     * the job never makes a request wait for it or deadlocks with one.
     *
     * @param table  The table
     * @param target The version to seal with, which must be loaded
     * @param after  The ID of the last row of the batch before, 0 for the first
     * @param limit  How many rows at most
     * @return The last row it looked at and how many it sealed anew
     */
    public Pass rewrap(final Table table, final int target, final long after, final int limit) {
        final List<? extends EDSEntity> rows = entityManager.createQuery(table.query(), EDSEntity.class)
                .setParameter(AFTER, after)
                .setMaxResults(limit)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .setHint(SKIP_LOCKED_HINT, SKIP_LOCKED)
                .getResultList();
        // Skipped rows leave holes in the batch: the next batch goes on from the last row, not from a count.
        if (rows.isEmpty()) {
            // Either nothing is left, or every row of the batch is held by a request: tell them apart.
            return new Pass(lastIdAfter(table, after), 0);
        }
        final long last = rows.stream().mapToLong(EDSEntity::getId).max().orElse(-1);
        final int[] done = new int[1];
        masterKey.sealingWith(target, () -> {
            for (final EDSEntity row : rows) {
                if (seal(row, target)) {
                    done[0]++;
                }
            }
            entityManager.flush();
        });
        entityManager.clear();

        return new Pass(last, done[0]);
    }

    /** The first row after the given one, without a lock, if there is one: the last of a batch which was all skipped. */
    private long lastIdAfter(final Table table, final long after) {
        final List<? extends EDSEntity> rows = entityManager.createQuery(table.query(), EDSEntity.class)
                .setParameter(AFTER, after)
                .setMaxResults(1)
                .getResultList();
        final long last = rows.isEmpty() ? -1 : rows.getFirst().getId();
        entityManager.clear();

        return last;
    }

    /**
     * How many rows are left which are not sealed with the version: the values of other versions and the seals of
     * other versions. Read without a lock.
     *
     * @param target The version
     * @return The number of rows
     */
    public long stale(final int target) {
        long stale = 0;
        for (final Table table : Table.values()) {
            long after = 0;
            List<? extends EDSEntity> rows = batch(table, after, STALE_BATCH);
            while (!rows.isEmpty()) {
                for (final EDSEntity row : rows) {
                    if (stale(row, target)) {
                        stale++;
                    }
                    after = row.getId();
                }
                entityManager.clear();
                rows = batch(table, after, STALE_BATCH);
            }
        }

        return stale;
    }

    private static final int STALE_BATCH = 500;

    private List<? extends EDSEntity> batch(final Table table, final long after, final int limit) {
        return entityManager.createQuery(table.query(), EDSEntity.class).setParameter(AFTER, after).setMaxResults(limit).getResultList();
    }

    /**
     * Makes the new MasterKey the current one, if nothing is left of another version: under the lock of the setup, so
     * no other stone starts or finishes a replacement at the same time. The Sessions end (they are sealed with the
     * MasterKey, and a token is only a token), and so do the invitations which were not accepted, as the token
     * of an invitation is only kept as a keyed hash under the current version, which can't be made anew without the
     * token.
     *
     * @param target The version which replaces the current one
     * @return FLIPPED if it is the current one now, MORE if values were left, NOTHING if no replacement was under way
     */
    public Outcome flip(final int target) {
        dao.lockSetup();
        final MasterKeyEntity next = dao.findNextMasterKey();
        if ((next == null) || (next.getVersion() != target)) {
            return Outcome.NOTHING;
        }
        if (stale(target) > 0) {
            return Outcome.MORE;
        }
        // The check let go of the entities it read: the MasterKey row is read anew to be changed.
        final MasterKeyEntity taking = dao.findNextMasterKey();

        final int[] ended = new int[1];
        masterKey.sealingWith(target, () -> {
            final LocalDateTime now = Utilities.newDate();
            for (final MemberEntity pending : dao.findPendingInvitations()) {
                pending.setInvitationExpire(now);
                pending.reseal();
                ended[0]++;
            }
            entityManager.flush();
        });
        dao.removeAllSessions();
        taking.setState(MasterKeyState.ACTIVE);
        entityManager.flush();
        LOGGER.info("The MasterKey version {} is the current one: all Sessions ended, {} invitations which were not accepted ended.", target, ended[0]);

        return Outcome.FLIPPED;
    }

    /**
     * Lets go of the MasterKeys before the current one, once nothing is sealed with them: their rows are kept, as a record.
     *
     * @param current The current version
     * @return The versions which were let go of
     */
    public List<Integer> retire(final int current) {
        dao.lockSetup();
        if (stale(current) > 0) {
            return List.of();
        }
        final List<MasterKeyEntity> older = dao.findAllMasterKeys().stream()
                .filter(row -> (row.getState() == MasterKeyState.ACTIVE) && (row.getVersion() < current)).toList();
        older.forEach(row -> row.setState(MasterKeyState.RETIRED));
        final List<Integer> retired = older.stream().map(MasterKeyEntity::getVersion).toList();
        entityManager.flush();
        if (!retired.isEmpty()) {
            LOGGER.info("The MasterKey versions {} are retired: nothing is sealed with them any more.", retired);
        }

        return retired;
    }

    // =========================================================================
    // What is sealed in each row
    // =========================================================================

    /** Seals what a row holds anew, if any of it is of another version; true if it did. */
    private boolean seal(final EDSEntity row, final int target) {
        if (!stale(row, target)) {
            return false;
        }
        if (row instanceof MemberEntity member) {
            sealMember(member, target);
        } else if (row instanceof TrusteeEntity trustee) {
            sealTrustee(trustee, target);
        } else if (row instanceof InvitationEntity grant) {
            grant.setCircleKey(rewrap(ProcessMemberManager.GRANT_OUTER_AAD + ProcessMemberManager.grantBinding(grant.getMember(), grant.getCircle()),
                    grant.getCircleKey(), target));
        }
        // The seal of the row changes with every row; the other rows hold nothing more.
        ((Sealed) row).reseal();

        return true;
    }

    private void sealMember(final MemberEntity member, final int target) {
        // An invitation which was not accepted has a keyed hash of its token as its salt and no keys: nothing to seal anew.
        if (isPending(member)) {
            return;
        }
        member.setSalt(rewrap(memberSaltAad(member), member.getSalt(), target));
        member.setPrivateKey(rewrap(memberOuterAad(member), member.getPrivateKey(), target));
        if (member.getRecoveryKey() != null) {
            member.setRecoveryKey(rewrap(RecoveryKeys.outerAad(member.getExternalId(), member.getKeyAlgorithm()), member.getRecoveryKey(), target));
        }
    }

    private void sealTrustee(final TrusteeEntity trustee, final int target) {
        trustee.setCircleKey(rewrap(TRUSTEE_OUTER_AAD + trusteeBinding(trustee.getCircle(), trustee.getMember(), trustee.getKey()), trustee.getCircleKey(), target));
        if (trustee.getPreviousCircleKey() != null) {
            trustee.setPreviousCircleKey(rewrap(TRUSTEE_OUTER_AAD + trusteeBinding(trustee.getCircle(), trustee.getMember(), trustee.getPreviousKey()),
                    trustee.getPreviousCircleKey(), target));
        }
    }

    private String rewrap(final String aad, final String sealed, final int target) {
        return (MasterKey.versionOf(sealed) == target) ? sealed : crypto.rewrapWithMasterKey(aad, sealed);
    }

    private static boolean isPending(final MemberEntity member) {
        return Objects.equals(member.getPrivateKey(), ProcessMemberManager.INVITATION_MARKER);
    }

    /** Whether the row holds a seal or a value of another version than the target. */
    private static boolean stale(final EDSEntity row, final int target) {
        if (RowSeal.versionOf(((Sealed) row).getRowMac()) != target) {
            return true;
        }
        if ((row instanceof SettingEntity setting) && SettingsSeal.isManifest(setting.getName())) {
            // The manifest holds a seal of the names as its value: it is made anew with the version too.
            return RowSeal.versionOf(setting.getSetting()) != target;
        }
        if (row instanceof MemberEntity member) {
            return !isPending(member) && (other(member.getSalt(), target) || other(member.getPrivateKey(), target)
                    || ((member.getRecoveryKey() != null) && other(member.getRecoveryKey(), target)));
        }
        if (row instanceof TrusteeEntity trustee) {
            return other(trustee.getCircleKey(), target) || ((trustee.getPreviousCircleKey() != null) && other(trustee.getPreviousCircleKey(), target));
        }

        return (row instanceof InvitationEntity grant) && other(grant.getCircleKey(), target);
    }

    private static boolean other(final String sealed, final int target) {
        return MasterKey.versionOf(sealed) != target;
    }

    /**
     * Writes the manifest of the settings anew, with the version, after all rows of the table are sealed with it.
     *
     * @param target The version
     */
    public void renewManifest(final int target) {
        masterKey.sealingWith(target, () -> {
            SettingsSeal.renew(dao);
            entityManager.flush();
        });
        entityManager.clear();
    }
}
