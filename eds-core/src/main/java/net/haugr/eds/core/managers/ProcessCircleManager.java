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

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Objects;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.AuthorizationException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.RotationDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.TrusteeDao;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>Business Logic implementation for the EDS ProcessCircle request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class ProcessCircleManager extends AbstractManager<TrusteeDao, ProcessCircleResponse, ProcessCircleRequest> {

    /** A request to rotate a Circle Secret does nothing while the secret is younger than this. */
    private static final Duration ROTATION_COOLDOWN = Duration.ofMinutes(10);
    private static final String CIRCLE_SECRET_OF = "The Circle Secret of the ";

    public ProcessCircleManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new TrusteeDao(entityManager));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ProcessCircleResponse perform(final ProcessCircleRequest request) {
        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.PROCESS_CIRCLE);
        Arrays.fill(request.getCredential(), (byte) 0);
        enterWrite();
        final Action action = request.getAction();
        final ProcessCircleResponse response;

        if (action == Action.CREATE) {
            // Anyone can create a Circle. Only the Stone Administrator or a
            // Circle Administrator of the Circle in question may perform other
            // actions on Circles: the role ADMIN alone is not enough.
            response = createCircle(request);
        } else if (hasAdminRights()) {
            if (action == Action.DELETE) {
                // Authorized first: a Circle goes for good, so it needs the passphrase, not a Session.
                requirePassphrase(request, "delete a Circle");
            }
            response = performNonCreateActions(request);
        } else {
            throw new AuthorizationException("Only a Circle Administrator may perform this action.");
        }

        return response;
    }

    /**
     * <p>Only the Stone Administrator, or a Trustee of the Circle with the
     * trust level ADMIN, may update, rotate or delete a Circle of Trust. The
     * role ADMIN alone is not enough, nor a Trustee row of another Circle.
     * The Stone Administrator needs no Trustee row.</p>
     *
     * @return True if requesting user has administrative permissions
     */
    private boolean hasAdminRights() {
        return member.isStoneAdministrator() || (!trustees.isEmpty() && (trustees.getFirst().getTrustLevel() == TrustLevel.ADMIN));
    }

    /**
     * <p>The Stone Administrator may give the Id of the initial Circle
     * Administrator, any Member of the stone, but not one with a pending
     * invitation (refusePendingInvitation) and not one who has not chosen
     * their own passphrase (refuseUnchosenPassphrase): the Circle Secret
     * is wrapped to the key pair of the owner, which such an account does not
     * have yet.</p>
     *
     * <p>Without an Id, and for every other Member (an administrator who is not
     * the Stone Administrator too), the Id is ignored and the requesting Member
     * is set as the initial Circle Administrator.</p>
     *
     * @param request Request Object with the Circle Name and Administrator
     * @return Response from the creation.
     */
    private ProcessCircleResponse createCircle(final ProcessCircleRequest request) {
        final String name = identityNameOf(request.getCircleName());
        if ((dao.findCircleByName(name) != null) || (dao.findCircleBySkeleton(name) != null)) {
            throw circleNameExists();
        }

        final String memberId = request.getMemberId();
        final boolean chamber = Boolean.TRUE.equals(request.getChamber());
        checkKind(request, chamber);
        final ProcessCircleResponse response;

        if ((memberId != null) && member.isStoneAdministrator()) {
            // The first administrator of a chamber holds the key of the room, so only they make it.
            throwConditionalException(chamber && !Objects.equals(memberId, member.getExternalId()),
                    ReturnCode.ILLEGAL_ACTION, "A chamber is made by its first administrator themselves.");
            final MemberEntity owner = dao.find(MemberEntity.class, memberId);
            // The Stone Administrator (the role ADMIN) allowed it: held, and read anew. Then the owner,
            // to whose public key the Circle Secret is wrapped: held, and read
            // anew, so a rotation of its keys came first, or waits for this
            // commit and then finds the new Trustee row with the others.
            confirmAdministratorRole();
            throwConditionalException((owner == null) || !dao.holdMemberIfThere(owner),
                    ReturnCode.IDENTIFICATION_WARNING, "Cannot create a new Circle with a non-existing Circle Administrator.");
            refusePendingInvitation(owner);
            refuseUnchosenPassphrase(owner);
            response = createCircle(owner, name, chamber, request.getCircleKey(), request.getAvatar(), request.getSecret());
        } else {
            // The Circle Secret is wrapped to the Member's own public key, as
            // it is now: a rotation of the Member's keys came first, or waits.
            holdOwnAccount();
            response = createCircle(member, name, chamber, request.getCircleKey(), request.getAvatar(), request.getSecret());
        }

        return response;
    }

    /**
     * The kind is chosen in the request which makes the Circle, and the checks come before anything is saved: a room
     * has no shared value (ILLEGAL_ACTION), a chamber has the first one of the convention (VERIFICATION_WARNING).
     */
    private static void checkKind(final ProcessCircleRequest request, final boolean chamber) {
        final String circleKey = request.getCircleKey();
        if (chamber) {
            throwConditionalException((circleKey == null) || (chamberVersion(circleKey) != 1),
                    ReturnCode.VERIFICATION_WARNING, "A chamber is made with the shared value of version 1 of the convention.");
        } else {
            throwConditionalException(circleKey != null, ReturnCode.ILLEGAL_ACTION, ROOM_HAS_NO_SHARED_VALUE);
        }
    }

    /**
     * <p>Creates the actual Circle with given Circle Name and Admin. The Circle
     * will also be given a new encryption key and a default root folder for
     * storing of all Data Objects.</p>
     *
     * @param circleAdmin       The initial Circle Administrator
     * @param name              The name of the new Circle
     * @param chamber           True for a chamber, false for a room: it never changes
     * @param externalCircleKey External Circle Key
     * @param avatar            Avatar of the Circle
     * @param secret            The secret of the first administrator in the Circle
     * @return Response Object with the new Circle ID
     */
    private ProcessCircleResponse createCircle(final MemberEntity circleAdmin, final String name, final boolean chamber, final String externalCircleKey, final String avatar, final String secret) {
        final KeyAlgorithm algorithm = settings.getSymmetricAlgorithm();
        // The Circle Secret: random 256 bits (DATA.md, "The keys").
        final SecretEDSKey key = Crypto.generateSymmetricKey(algorithm);

        // The Circle is saved first, as its ID is part of the AADs.
        final CircleEntity circle = new CircleEntity();
        circle.setName(name);
        // The kind is written with the insert, and never again.
        circle.setChamber(chamber);
        circle.setAvatar(isEmpty(avatar) ? null : avatar);
        // The first rotation of the Circle Secret is due a period from now
        // (RUNTIME.md, "Rotating a Circle Secret").
        circle.setRotateCircleKeyDue(settings.nextCircleSecretRotation());
        // Written at once: a name which another request took at the same
        // moment (the database holds Circle names unique, ignoring case) is
        // answered as the check of the name answers it.
        dao.saveChecked(circle, ProcessCircleManager::circleNameExists, null);
        circle.setCircleKey(encryptExternalKey(key, circle, externalCircleKey));

        createRootFolder(circle);
        // The key row is saved before the secret is wrapped, as its ID is
        // part of the AADs.
        final KeyEntity keyEntity = new KeyEntity();
        keyEntity.setCircle(circle);
        keyEntity.setAlgorithm(algorithm);
        keyEntity.setStatus(Status.ACTIVE);
        dao.save(keyEntity);
        final String circleKey = wrapCircleKey(circleAdmin, circle, keyEntity, key);

        final TrusteeEntity trustee = new TrusteeEntity();
        trustee.setMember(circleAdmin);
        trustee.setCircle(circle);
        trustee.setKey(keyEntity);
        trustee.setTrustLevel(TrustLevel.ADMIN);
        trustee.setCircleKey(circleKey);
        // The first administrator's secret in the Circle (E2E.md).
        trustee.setExternalKey(sealTrusteeSecret(key, circle, circleAdmin, secret));
        dao.save(trustee);
        // The Circle counts its weight in objects, which no content makes visible: the last check of the ceiling is here, as
        // the last thing the request writes.
        StorageCeiling.confirm(settings, dao);

        final ProcessCircleResponse response = new ProcessCircleResponse(theCircle(circle) + " was successfully created.");
        response.setCircleId(circle.getExternalId());

        return response;
    }

    private void createRootFolder(final CircleEntity circle) {
        final DataTypeEntity dataTypeEntity = dao.getReference(DataTypeEntity.class, 1L);
        final MetadataEntity entity = new MetadataEntity();
        entity.setCircle(circle);
        entity.setName("/");
        entity.setType(dataTypeEntity);
        // The root is its own parent, which is known once the row is inserted
        // (the ID is the database's), so it is set in this transaction, right
        // after: the one row which has no parent for a moment.
        dao.save(entity);
        entity.becomeRoot();
        dao.save(entity);
        dao.flushChecked(null, null);
    }

    private ProcessCircleResponse performNonCreateActions(final ProcessCircleRequest request) {
        return switch (request.getAction()) {
            case UPDATE -> updateCircle(request);
            case DELETE -> deleteCircle(request);
            case ROTATE -> rotateCircle(request);
            // Unreachable Code by design.
            default -> throw new IllegalActionException("Unsupported Action.");
        };
    }

    /**
     * <p>Updating a Circle means changing the name of it, as this is the only
     * valid information it has. Both the Stone Administrator and Circle
     * Administrator are allowed to perform this action. And as the initial
     * checks already have verified that it is either of the Administrators,
     * there are no other permission checks required.</p>
     *
     * <p>Only checks needed, is to verify that the name is not already taken
     * by any other circle.</p>
     *
     * @param request Request Object with ID and a new Name for the Circle
     * @return Response Object with the changed information
     */
    private ProcessCircleResponse updateCircle(final ProcessCircleRequest request) {
        final String externalId = request.getCircleId();

        final CircleEntity entity = dao.find(CircleEntity.class, externalId);
        throwConditionalException(entity == null,
                ReturnCode.IDENTIFICATION_WARNING, CommonDao.NO_SUCH_CIRCLE);

        // The whole row is written, so the Circle is locked and read anew
        // first: a rotation of the Circle Secret which started meanwhile has
        // stored a new external key, which must not be written back. The
        // requesting Member's own row is held before, as the Member comes
        // first in the order of the locks.
        holdOwnAccount();
        dao.lockCircle(entity);
        stillAdministratorOf(externalId);
        // The kind never changes, and the shared value of a chamber is changed with the secrets, never here.
        throwConditionalException((request.getChamber() != null) && (request.getChamber() != entity.isChamber()),
                ReturnCode.ILLEGAL_ACTION, "The kind of a Circle can not be changed.");
        if (request.getCircleKey() != null) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, entity.isChamber()
                    ? "The shared value of a chamber is changed together with the secrets: use the secrets request."
                    : ROOM_HAS_NO_SHARED_VALUE);
        }
        checkAndUpdateCircleName(entity, request.getCircleName());
        if (request.getAvatar() != null) {
            // An empty avatar removes it.
            entity.setAvatar(request.getAvatar().isEmpty() ? null : request.getAvatar());
        }
        dao.save(entity);

        return new ProcessCircleResponse(theCircle(entity) + " was successfully updated.");
    }

    private void checkAndUpdateCircleName(final CircleEntity entity, final String name) {
        final String trimmedNamed = identityNameOf(name);

        if (!isEmpty(trimmedNamed) && !Objects.equals(entity.getName(), trimmedNamed)) {
            final CircleEntity existing = dao.findCircleByName(trimmedNamed);
            final CircleEntity lookAlike = dao.findCircleBySkeleton(trimmedNamed);
            // The Circle itself is found too when only the case of its name changes.
            if (((existing != null) && !Objects.equals(existing.getId(), entity.getId()))
                    || ((lookAlike != null) && !Objects.equals(lookAlike.getId(), entity.getId()))) {
                throw circleNameExists();
            }

            entity.setName(trimmedNamed);
            // Written at once: a name which another request took at the same
            // moment is answered as the check above answers it.
            dao.flushChecked(ProcessCircleManager::circleNameExists, null);
        }
    }

    private static EDSException circleNameExists() {
        return new EDSException(ReturnCode.IDENTIFICATION_WARNING, "A Circle with the requested name exists already, or has a name which looks like it.");
    }

    /**
     * <p>Rotates the Circle Secret now (RUNTIME.md, "Rotating a Circle Secret"), unless that is
     * not needed (see below): the rotation is set due, and starts in the background with the secret of the
     * requesting Circle administrator; for the Stone Administrator, who
     * needn't be a Trustee, at the next request of a Trustee.</p>
     *
     * <p>Nothing is done, and the answer says so, in four cases, which are
     * read under the lock of the Circle: the rotation under way has not ended
     * (a RETIRING secret exists; the answer has the objects left and those
     * which failed their check, when the request came), a rotation has started while the
     * request waited (without counts), the Circle is due already, or its Circle
     * Secret was made less than 10 minutes ago ({@code ROTATION_COOLDOWN}). Then the due
     * date is not touched and no secret is handed over: a rotation which is
     * due, or stopped under way, goes on at the next request of a Trustee
     * which reads the Circle's secret. The Stone Administrator is no
     * exception.</p>
     *
     * @param request Request Object with the ID of the Circle
     * @return Response Object
     */
    private ProcessCircleResponse rotateCircle(final ProcessCircleRequest request) {
        final CircleEntity entity = dao.find(CircleEntity.class, request.getCircleId());
        throwConditionalException(entity == null,
                ReturnCode.IDENTIFICATION_WARNING, CommonDao.NO_SUCH_CIRCLE);

        // The counts are taken before any lock: the one of the failed objects reads the rows of the retiring secret,
        // which on a large Circle takes a while, and the writers of the Circle must not wait for it.
        final RotationDao rotations = new RotationDao(dao.entityManager());
        final KeyEntity retiringBefore = rotations.findKey(entity, Status.RETIRING);
        final long left = (retiringBefore != null) ? rotations.countDataOnKey(retiringBefore) : 0;
        final long failed = (retiringBefore != null) ? rotations.countFailedOnKey(retiringBefore) : 0;

        // Locked and read anew, as a rotation which started meanwhile has
        // stored a new external key, which the whole row written must keep.
        holdOwnAccount();
        dao.lockCircle(entity);
        stillAdministratorOf(entity.getExternalId());
        // The counts hold for the secret read before the lock only: a rotation which started meanwhile is told without them.
        final KeyEntity retiringNow = rotations.findKey(entity, Status.RETIRING);
        final boolean stillRetiring = (retiringBefore != null) && (retiringNow != null) && Objects.equals(retiringBefore.getId(), retiringNow.getId());
        final LocalDateTime now = Utilities.newDate();
        final KeyEntity active = rotations.findKey(entity, Status.ACTIVE);
        final String circle = theCircle(entity).substring(4);
        final String answer;
        if (stillRetiring) {
            answer = rotationNotEnded(entity, left, failed);
        } else if (retiringNow != null) {
            answer = CIRCLE_SECRET_OF + circle + " is not rotated again yet: a rotation has just started. Nothing was done.";
        } else if (entity.isRotationDue(now)) {
            answer = CIRCLE_SECRET_OF + circle + " is due already: nothing was done, it is rotated at the next request of a Trustee which reads it.";
        } else if ((active != null) && active.getAdded().isAfter(now.minus(ROTATION_COOLDOWN))) {
            answer = CIRCLE_SECRET_OF + circle + " was made less than " + ROTATION_COOLDOWN.toMinutes() + " minutes ago: nothing was done.";
        } else {
            answer = CIRCLE_SECRET_OF + circle + " is being rotated.";
            entity.setRotateCircleKeyDue(now);
            dao.save(entity);
            for (final TrusteeEntity trustee : trustees) {
                // Read anew too: a rotation re-wrapped the secret for it. A row removed while
                // this waited for the Circle has none to hand over; the rotation starts at the next request of a Trustee.
                // Unwrapping hands the secret to the rotation.
                if (Objects.equals(trustee.getCircle().getId(), entity.getId()) && dao.holdTrusteeIfThere(trustee)) {
                    unwrapCircleKey(trustee);
                }
            }
        }

        return new ProcessCircleResponse(answer);
    }

    /**
     * The answer to a rotation asked while another has not ended, with the counts taken for its retiring secret.
     */
    private static String rotationNotEnded(final CircleEntity entity, final long left, final long failed) {
        return CIRCLE_SECRET_OF + theCircle(entity).substring(4) + " is not rotated again yet: the rotation under way has not ended, "
                + "and a new one starts only after it has. Data Objects left on the previous secret: " + left
                + ", of which " + failed + " failed their check, counted when the request came. Objects which failed their check stay there until "
                + "they are deleted, replaced or read sound again. Nothing was done. "
                + "A rotation which is stuck is tried again at most once an hour.";
    }

    /**
     * <p>Deleting an existing Circle is an irreversible process, by which all
     * the data, keys, and trustees will also be deleted alongside the Circle.</p>
     *
     * <p>The operation can be performed by the Stone Administrator, who needs
     * no Trustee row, and by an administrator of the Circle, who is checked
     * again once the Circle is locked.</p>
     *
     * @param request Request Object with the ID of the Circle to delete
     * @return Response Object with error information
     */
    private ProcessCircleResponse deleteCircle(final ProcessCircleRequest request) {
        final String externalId = request.getCircleId();
        final CircleEntity entity = dao.find(CircleEntity.class, externalId);
        throwConditionalException(entity == null,
                ReturnCode.IDENTIFICATION_WARNING, CommonDao.NO_SUCH_CIRCLE);
        // The Circle is locked first, as the rotation of its Circle Secret
        // does before it changes the Trustees at its end. On PostgreSQL this
        // lock still lets a request add rows to the Circle, as a move or a
        // thumbnail does while it holds rows of its Data Object. A stronger
        // lock would make such a request wait for this delete, while the
        // delete waits for the rows the request holds.
        // A Circle deleted by another request while this one waited for it
        // is answered as one which isn't there. The requesting Member's own
        // row is held first, and the right to delete the Circle checked again
        // under its lock: an Administrator who was demoted or removed while
        // this waited may no longer delete it.
        holdOwnAccount();
        throwConditionalException(!dao.lockCircleIfThere(entity.getId()),
                ReturnCode.IDENTIFICATION_WARNING, CommonDao.NO_SUCH_CIRCLE);
        stillAdministratorOf(externalId);

        // The rows which the writes of the Circle hold (its content, its
        // Data Objects and folders) are locked before the Trustee rows are
        // deleted: a write holds them, then its Trustee row, and only then
        // the stored bytes (RUNTIME.md, "The one order"), so the two
        // don't wait for each other; an add can, see lockRowsOfCircle.
        dao.lockRowsOfCircle(entity);
        // Before deleting the Circle, all associated Trustees must be deleted.
        // This is to avoid having orphaned Trustees.
        for (final TrusteeEntity trustee : dao.findTrusteesByCircle(entity.getExternalId())) {
            dao.delete(trustee);
        }
        // The content goes before the Circle Secrets it is encrypted with,
        // which go with the Circle.
        dao.deleteContentOfCircle(entity);
        dao.deleteCircle(entity);
        // A rotation put off for the Circle is forgotten with it;
        // a job which runs finds the Circle gone, and ends.
        CircleRotations.stopWaiting(entity.getId());

        return new ProcessCircleResponse(theCircle(entity) + " has successfully been removed from EDS.");
    }

    /**
     * <p>Wrapper method to ensure that the circle is always presented the
     * same way. The method simply returns the Circle plus circle name.</p>
     *
     * @param circle Circle Entity to read the name from
     * @return String starting with 'the Circle' and then the circle name quoted
     */
    private static String theCircle(final CircleEntity circle) {
        return "The Circle '" + circle.getName() + '\'';
    }
}
