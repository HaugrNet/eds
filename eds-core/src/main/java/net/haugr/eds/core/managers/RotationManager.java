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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.VerificationException;
import net.haugr.eds.core.features.FeatureDeclaration;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.FeatureDao;
import net.haugr.eds.core.model.RotationDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.stream.ContentCopier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The steps of the rotation of a Circle Secret (RUNTIME.md, "Rotating a Circle Secret"), each
 * run in a transaction of its own by the RotationBean:</p>
 *
 * <ol>
 *   <li>{@link #begin}: a new Circle Secret; pending invitations into the
 *   Circle deleted, and only then the secret wrapped for every Trustee to
 *   their public keys, beside the retiring one; the external Circle key and
 *   the Trustees' secrets sealed anew. It is short, as it holds the lock of the Circle. Or, for a
 *   rotation under way, the check that the offered secrets are still the
 *   Circle's.</li>
 *   <li>{@link #removeLeft}: the entries of kinds which declare {@code leave: remove}, whose author is no longer a
 *   Trustee, removed in batches, each under a short lock of the Circle. It is the first step after
 *   {@link #begin}, as the rotation is what every way of leaving a Circle ends in, and has the secrets; the
 *   {@link RotationBean} repeats it in the next round only while it has not gone through.</li>
 *   <li>{@link #reencrypt}: one Data Object re-encrypted from the retiring
 *   secret to the new one, chunk by chunk, in its own content row.</li>
 *   <li>{@link #resealEntries}: the authors and owner tags of a batch of
 *   entries of features sealed anew, under a short lock of the Circle.</li>
 *   <li>{@link #end}: when no object is left on the retiring secret, it goes
 *   with its wrapped copies, and the next rotation is set due.</li>
 * </ol>
 *
 * <p>Nothing of a rotation is kept in memory but the unwrapped secrets; the
 * rest is in the database, so a rotation which was interrupted continues
 * when a Trustee's request hands the secrets over again.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RotationManager extends AbstractManager<RotationDao, EDSResponse, Authentication> {

    private static final Logger LOGGER = LoggerFactory.getLogger(RotationManager.class);

    private final ConnectionSource readers;
    private String checksum = null;

    /**
     * The rotation under way.
     *
     * @param circleId       Internal ID of the Circle
     * @param externalId     External ID of the Circle
     * @param keyId          Key row of the new secret
     * @param current        The new Circle Secret
     * @param previousKeyId  Key row of the retiring secret
     * @param previous       The retiring Circle Secret
     */
    public record Rotation(long circleId, String externalId, long keyId, SecretEDSKey current, long previousKeyId, SecretEDSKey previous) {
    }

    /** What the end step found. */
    public enum Outcome {
        /** Objects are left on the retiring secret. */
        MORE,
        /** The rotation is complete. */
        DONE,
        /** It is complete, and another rotation is due already, as a Trustee left or an account was deleted meanwhile. */
        AGAIN
    }

    public RotationManager(final Settings settings, final EntityManager entityManager, final ConnectionSource readers) {
        super(settings, new RotationDao(entityManager));
        this.readers = readers;
    }

    /**
     * Not used; the rotation has its own steps.
     */
    @Override
    public EDSResponse perform(final Authentication request) {
        throw new EDSException(ReturnCode.ILLEGAL_SERVICE, "The rotation has its own steps.");
    }

    /**
     * Starts the rotation, or takes up one under way.
     *
     * @param handoff The secrets a Trustee's request unwrapped
     * @return The rotation, or null if there is nothing to do with them
     */
    public Rotation begin(final CircleRotations.Handoff handoff) {
        final CircleEntity circle = dao.findAndLockCircle(handoff.circleId());
        if (circle == null) {
            return null;
        }
        // The rows are read anew after the lock of the Circle, which every writer of a key row holds: the seal which
        // a change makes is of what the row holds, and a row which is in the context is not checked again by a query.
        final KeyEntity active = dao.findKey(circle, Status.ACTIVE);
        if (active == null) {
            // Never legal: a Circle has an ACTIVE secret from its creation on, and the rotation changes the old one
            // in the transaction which adds the new one. A row which was changed or moved with SQL looks like this.
            RowSealListener.missing(KeyEntity.TABLE, circle.getExternalId());
            return null;
        }
        dao.refresh(active);
        if (!Objects.equals(active.getId(), handoff.keyId())) {
            // The secret was rotated since the request read it.
            return null;
        }
        // No rotation starts while a RETIRING key exists; rotateCircle says so.
        final KeyEntity retiring = dao.findKey(circle, Status.RETIRING);
        if (retiring != null) {
            dao.refresh(retiring);
        }

        final Rotation rotation;
        if (retiring != null) {
            rotation = Objects.equals(retiring.getId(), handoff.previousKeyId())
                    ? new Rotation(circle.getId(), circle.getExternalId(), active.getId(), handoff.current(), retiring.getId(), handoff.previous())
                    : null;
        } else if (circle.isRotationDue(Utilities.newDate())) {
            rotation = start(circle, active, handoff.current());
        } else {
            rotation = null;
        }

        return rotation;
    }

    private Rotation start(final CircleEntity circle, final KeyEntity active, final SecretEDSKey previous) {
        final SecretEDSKey secret = Crypto.generateSymmetricKey(settings.getSymmetricAlgorithm());
        final KeyEntity next = new KeyEntity();
        next.setCircle(circle);
        next.setAlgorithm(settings.getSymmetricAlgorithm());
        next.setStatus(Status.ACTIVE);
        dao.save(next);
        active.setStatus(Status.RETIRING);
        dao.save(active);

        // The invitations go before the Trustees are read: an acceptance deletes its grant too. If it came first, this
        // waits for its commit and the new Trustee is found below; if not, it finds the grant gone and fails as busy.
        final int invitations = dao.deleteInvitations(circle);
        for (final TrusteeEntity trustee : dao.findTrustees(circle)) {
            final String own = (trustee.getExternalKey() != null) ? openTrusteeSecret(previous, trustee) : null;
            trustee.setPreviousKey(active);
            trustee.setPreviousCircleKey(trustee.getCircleKey());
            trustee.setKey(next);
            trustee.setCircleKey(wrapCircleKey(trustee.getMember(), circle, next, secret));
            trustee.setExternalKey(sealTrusteeSecret(secret, circle, trustee.getMember(), own));
            dao.save(trustee);
        }
        circle.setCircleKey(encryptExternalKey(secret, circle, openExternalKey(previous, circle)));
        // The request which asked for this rotation is consumed: the next one is due a period from now,
        // and a removal which comes while the rotation runs sets it to now.
        circle.setRotateCircleKeyDue(settings.nextCircleSecretRotation());
        dao.save(circle);
        LOGGER.info("The Circle Secret of the Circle {} is rotated; {} pending invitations into it were deleted.", circle.getExternalId(), invitations);

        return new Rotation(circle.getId(), circle.getExternalId(), next.getId(), secret, active.getId(), previous);
    }

    /**
     * The next Data Objects still on the retiring secret.
     *
     * @param rotation The rotation
     * @param limit    How many at most
     * @return Internal IDs of their content rows
     */
    public List<Long> next(final Rotation rotation, final int limit) {
        return dao.findDataOnKey(dao.getReference(KeyEntity.class, rotation.previousKeyId()), limit);
    }

    /**
     * Whether only Data Objects which failed their check, now or before, are left on the retiring secret: no
     * round can re-encrypt them, so the rotation can't end until they are deleted, replaced or read sound again.
     *
     * @param rotation The rotation
     * @return True if some are left, and all of them failed their check
     */
    public boolean isOnlyFailedLeft(final Rotation rotation) {
        final KeyEntity retiring = dao.getReference(KeyEntity.class, rotation.previousKeyId());
        return dao.findDataOnKey(retiring, 1).isEmpty() && (dao.countFailedOnKey(retiring) > 0);
    }

    /**
     * Re-encrypts one Data Object with the new secret, in its own content row:
     * the parts are replaced, and the row is switched to the new secret, in
     * the same transaction. Only the content row is locked, as everything
     * else which changes or deletes the object takes the row before its parts
     * (see {@code DataDao.deleteContent}), and the job holds no other row
     * meanwhile; so the job and the requests never wait for each other in a
     * circle. The stored bytes of the Circle only change if the stored length
     * does, which the rotation keeps (the header keeps its chunk size); so
     * the Circle's row of them isn't taken either. A large
     * object's old parts are read on a connection of their own, which sees
     * them as committed.
     *
     * @param rotation The rotation
     * @param dataId   Internal ID of the content row
     * @return True if it was re-encrypted, false if it was gone, done, or marked FAILED meanwhile
     */
    public boolean reencrypt(final Rotation rotation, final long dataId) {
        final Long keyId = dao.lockData(dataId);
        // Asked again once the row is held: a sanity check or a fetch may have marked it since the batch was chosen, and
        // writing the content anew would take the mark away.
        if ((keyId == null) || (keyId != rotation.previousKeyId()) || dao.isFailed(dataId)) {
            return false;
        }

        // Read while the row is held, so it belongs to the content which is read now, whatever comes into the row after a failure.
        checksum = dao.findChecksum(dataId);
        final String objectId = dao.findObjectId(dataId);
        final long length = dao.withConnection(connection -> EncryptedDataStore.length(connection, dataId));
        final ContentCopier.Source from = new ContentCopier.Source(dataId, length, rotation.previous(),
                new DataFormat.Context(rotation.externalId(), objectId, rotation.previousKeyId()));
        final ContentCopier.Target to = new ContentCopier.Target(dataId, rotation.current(),
                new DataFormat.Context(rotation.externalId(), objectId, rotation.keyId()), true);
        final HashAlgorithm algorithm = settings.getHashAlgorithm();
        dao.writeContent(rotation.circleId(), dataId, connection ->
                ContentCopier.copy(connection, readers, from, to, settings.getStreamReadBatchSize(), algorithm, settings.getDataMaxInlineSize()));
        dao.updateContentKey(dataId, dao.getReference(KeyEntity.class, rotation.keyId()));

        return true;
    }

    /**
     * The stored checksum of the content which {@link #reencrypt} read last: after a failure, it tells the content which failed
     * from one which came into its row since.
     *
     * @return The checksum, or null if nothing was read
     */
    public String checksum() {
        return checksum;
    }

    /**
     * What a batch of {@link #removeLeft} did.
     *
     * @param last     The last entry it looked at, or -1 if there were none left to look at
     * @param removed  How many entries it removed
     * @param features Names of the features they were of
     */
    public record Swept(long last, int removed, Set<String> features) {
    }

    /**
     * Removes a batch of the entries of Members who are no longer Trustees of the Circle, of the kinds which declare
     * {@code leave: remove}, in every feature of the Circle whatever its state. The Trustees are read anew in every
     * batch, under the lock of the Circle. The author is decided on the opened author, never on the owner tag alone:
     * an author which opens with neither secret stays (it is counted as a failed row, as when it is read), as it
     * would look as if its author had left. The entries go with their content and the stored bytes of the Circle are
     * taken down, in the order of the locks (content rows, Data Objects, stored bytes).
     *
     * @param rotation The rotation
     * @param afterId  The last entry of the batch before, 0 for the first
     * @param limit    How many entries at most it looks at
     * @return What it did; its last entry is -1 if there was nothing to look at
     */
    public Swept removeLeft(final Rotation rotation, final long afterId, final int limit) {
        final CircleEntity circle = dao.findAndLockCircle(rotation.circleId());
        final FeatureDao features = new FeatureDao(dao.entityManager());
        final List<RotationDao.LeavingKinds> leaving = (circle != null) ? leavingKinds(features.findCircleFeatures(circle), afterId == 0) : List.of();
        final TrusteeIds trustees = (leaving.isEmpty() ? new TrusteeIds(Set.of(), Set.of()) : trusteeIds(circle, rotation));
        // A Circle always has a Trustee; without one nothing says who left, so nothing is removed.
        final List<EntryEntity> found = trustees.ids().isEmpty() ? List.of() : dao.findLeaveCandidates(leaving, trustees.tags(), afterId, limit);
        if (found.isEmpty()) {
            return new Swept(-1, 0, Set.of());
        }

        final List<EntryEntity> gone = new ArrayList<>();
        final Set<String> touched = new TreeSet<>();
        for (final EntryEntity entry : found) {
            // As in resealEntries: the row is read anew after the lock, which protects a long-lived EntityManager (at most 100 selects by key per batch).
            dao.refresh(entry);
            final String author = EntrySeals.openAuthor(rotation.current(), rotation::previous, rotation.externalId(), entry);
            if ((author != null) && !trustees.ids().contains(author)) {
                gone.add(entry);
                touched.add(entry.getCircleFeature().getFeature().getName());
            }
        }
        final long last = found.getLast().getId();
        if (!gone.isEmpty()) {
            features.deleteEntries(gone);
        }

        return new Swept(last, gone.size(), touched);
    }

    /** The Trustees of a Circle by their ids, and the owner tags their entries have under the secrets of the rotation. */
    private record TrusteeIds(Set<String> ids, Set<String> tags) {
    }

    private TrusteeIds trusteeIds(final CircleEntity circle, final Rotation rotation) {
        final Set<String> ids = new HashSet<>();
        final Set<String> tags = new HashSet<>();
        for (final TrusteeEntity trustee : dao.findTrustees(circle)) {
            final String memberId = trustee.getMember().getExternalId();
            ids.add(memberId);
            tags.add(EntrySeals.ownerTag(rotation.current(), rotation.externalId(), memberId));
            if (rotation.previous() != null) {
                tags.add(EntrySeals.ownerTag(rotation.previous(), rotation.externalId(), memberId));
            }
        }

        return new TrusteeIds(ids, tags);
    }

    /**
     * The kinds of each feature which declare {@code leave: remove}; a feature without one is left out.
     *
     * @param warn Whether a declaration which doesn't parse is logged, which is only in the first batch of a sweep
     */
    private static List<RotationDao.LeavingKinds> leavingKinds(final List<CircleFeatureEntity> circleFeatures, final boolean warn) {
        final List<RotationDao.LeavingKinds> leaving = new ArrayList<>();
        for (final CircleFeatureEntity circleFeature : circleFeatures) {
            try {
                final Set<String> kinds = FeatureDeclaration.parse(circleFeature.getFeature().getDeclaration(), Integer.MAX_VALUE).kinds().values().stream()
                        .filter(kind -> kind.leave() == FeatureDeclaration.Leave.REMOVE)
                        .map(FeatureDeclaration.Kind::name)
                        .collect(Collectors.toSet());
                if (!kinds.isEmpty()) {
                    leaving.add(new RotationDao.LeavingKinds(circleFeature, kinds));
                }
            } catch (VerificationException e) {
                // A declaration which doesn't parse can't be used for entries either; it must not stop the rotation.
                if (warn) {
                    LOGGER.warn("The declaration of the feature {} doesn't parse, so its entries aren't removed when their author leaves: {}",
                            circleFeature.getFeature().getName(), e.getMessage());
                }
            }
        }

        return leaving;
    }

    /**
     * Seals the authors and owner tags of a batch of entries of features
     * anew with the new secret, under the lock of the Circle, as a change of
     * an entry by its author writes the same rows. Entries sealed with the
     * new secret already are left as they are.
     *
     * @param rotation The rotation
     * @param afterId  The last entry of the batch before, 0 for the first
     * @param limit    How many at most
     * @return The last entry of this batch, or -1 if there were none
     */
    public long resealEntries(final Rotation rotation, final long afterId, final int limit) {
        final CircleEntity circle = dao.findAndLockCircle(rotation.circleId());
        if (circle == null) {
            return -1;
        }
        long last = -1;
        for (final EntryEntity entry : dao.findEntries(circle, afterId, limit)) {
            dao.refresh(entry);
            if (EntrySeals.reseal(rotation.previous(), rotation.current(), rotation.externalId(), entry)) {
                dao.save(entry);
            }
            last = entry.getId();
        }
        return last;
    }

    /**
     * Marks a Data Object which couldn't be re-encrypted, as its content
     * failed its check; the sanity check reports it. Content which came into
     * the row since is another one, and is not marked.
     *
     * @param rotation The rotation
     * @param dataId   Internal ID of the content row
     * @param failed   The checksum of the content which failed, see {@link #checksum}
     * @return True if the row was marked now, false if its content was replaced or deleted, or was marked FAILED already
     */
    public boolean markFailed(final Rotation rotation, final long dataId, final String failed) {
        return dao.markFailedOnKey(dataId, dao.getReference(KeyEntity.class, rotation.previousKeyId()), failed);
    }

    /**
     * Ends the rotation, if no object is left on the retiring secret: the
     * retiring secret goes, with its wrapped copies, and the next rotation is
     * due a period from now. A Trustee who has the retiring secret only gets the
     * new one, as a second line: the start leaves none such. The key row of the
     * retiring secret is locked first and not waited for: if a write which
     * put a row on the secret holds it, nothing is changed and more is to be done.
     *
     * @param rotation The rotation
     * @return What was found
     */
    public Outcome end(final Rotation rotation) {
        final CircleEntity circle = dao.findAndLockCircle(rotation.circleId());
        final KeyEntity retiring = (circle != null) ? dao.find(KeyEntity.class, rotation.previousKeyId()) : null;
        if (retiring == null) {
            return Outcome.DONE;
        }
        // The key row first, before anything is counted or changed, and never waited for: a write which holds a
        // row on the retiring secret keeps it until it commits, and the end, which holds the Trustee rows
        // the write takes at its end, would wait for it. The next round tries again.
        if (!dao.lockKeyUnlessHeld(retiring.getId())) {
            LOGGER.info("The Circle Secret of the Circle {} is held by a write which still runs on the retiring secret; the end is tried again.", rotation.externalId());
            return Outcome.MORE;
        }
        if (dao.countDataOnKey(retiring) > 0) {
            return Outcome.MORE;
        }

        final KeyEntity next = dao.find(KeyEntity.class, rotation.keyId());
        for (final TrusteeEntity trustee : dao.findTrustees(circle)) {
            if (Objects.equals(trustee.getKey().getId(), retiring.getId())) {
                final String own = (trustee.getExternalKey() != null) ? openTrusteeSecret(rotation.previous(), trustee) : null;
                trustee.setKey(next);
                trustee.setCircleKey(wrapCircleKey(trustee.getMember(), circle, next, rotation.current()));
                trustee.setExternalKey(sealTrusteeSecret(rotation.current(), circle, trustee.getMember(), own));
            }
            trustee.setPreviousKey(null);
            trustee.setPreviousCircleKey(null);
            dao.save(trustee);
        }
        // The content rows were switched to the new secret by statements, so
        // entities still in this context may name the retiring one; they are
        // let go before it is deleted.
        dao.entityManager().flush();
        dao.entityManager().clear();
        dao.deleteKey(rotation.previousKeyId());

        // A removal or a deleted account since the start set the date to the time of that.
        final CircleEntity rotated = dao.find(CircleEntity.class, rotation.circleId());
        final boolean again = rotated.isRotationDue(Utilities.newDate());
        if (!again) {
            rotated.setRotateCircleKeyDue(settings.nextCircleSecretRotation());
        }
        dao.save(rotated);
        LOGGER.info("The Circle Secret of the Circle {} is rotated, every Data Object is on the new secret.", rotation.externalId());

        return again ? Outcome.AGAIN : Outcome.DONE;
    }
}
