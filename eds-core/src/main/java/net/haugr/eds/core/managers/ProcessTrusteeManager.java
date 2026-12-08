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

import jakarta.json.JsonException;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.JsonFactories;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.AuthorizationException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IdentificationException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.TrusteeDao;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.model.entities.CircleEntity;

/**
 * <p>Business Logic implementation for the EDS ProcessTrustee request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class ProcessTrusteeManager extends AbstractManager<TrusteeDao, ProcessTrusteeResponse, ProcessTrusteeRequest> {

    private static final String NO_SUCH_TRUSTEE = "The requested Trustee could not be found.";

    public ProcessTrusteeManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new TrusteeDao(entityManager));
    }

    /**
     * {@inheritDoc}
     */
    // verifyRequest() refuses a null request before it is used.
    @Override
    @SuppressWarnings("findbugs:NP_NULL_ON_SOME_PATH")
    public ProcessTrusteeResponse perform(final ProcessTrusteeRequest request) {
        if ((request != null) && (request.getAction() == Action.REMOVE)) {
            return removeOrLeave(request);
        }
        if ((request != null) && (request.getAction() == Action.ALTER) && (request.getTrustLevel() == null) && (request.getSecret() != null)) {
            return alterSecret(request);
        }

        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.PROCESS_TRUSTEE);
        Arrays.fill(request.getCredential(), (byte) 0);
        enterWrite();

        return switch (request.getAction()) {
            case ADD -> addTrustee(request);
            case ALTER -> alterTrustee(request);
            case SECRETS -> alterSecrets(request);
            // Unreachable Code by design.
            default -> throw new IllegalActionException("Unsupported Action.");
        };
    }

    /**
     * As the Circle ID is mandatory for this request, it also means that the
     * Validation logic has extracted the Circle Administrator as the only
     * Trustee record, so we can use this to create a new Trustee record from.
     * A new Trustee reads the Circle for good, so the Circle Administrator
     * gives the passphrase in the request, not a Session (AUTH-4).
     *
     * @param request Request Object with new Trustee information
     * @return Response with error information.
     */
    private ProcessTrusteeResponse addTrustee(final ProcessTrusteeRequest request) {
        if (trustees.isEmpty()) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "It is not possible to add a member to a circle, without membership.");
        }
        // A new Trustee reads the Circle for good: the passphrase, not a Session (AUTH-4), once authorized.
        requirePassphrase(request, "add a Trustee");

        final String memberId = request.getMemberId();
        final MemberEntity newTrusteeMember = dao.find(MemberEntity.class, memberId);

        // The Circle Secret is wrapped to the new Trustee's public key, so its
        // row is held, shared, and read anew before the Circle is locked
        // (Members first in the order of the locks): a rotation of its keys
        // came first, and the new key is used, or it waits for this commit,
        // and then finds the new Trustee row with the others of the Member.
        if ((newTrusteeMember == null) || !dao.holdMemberIfThere(newTrusteeMember)) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "No Member could be found with the given Id.");
        }
        refusePendingInvitation(newTrusteeMember);
        refuseUnchosenPassphrase(newTrusteeMember);

        // While the Circle Secret is rotated, the new Trustee gets both the
        // current and the retiring secret (PLAN.md, Crypto C6). The Circle is
        // locked first, so a rotation which starts meanwhile is seen, and
        // the requesting Member is checked again: still an Administrator.
        final TrusteeEntity admin = lockedOwnTrustee(trustees.getFirst(), TrustLevel.ADMIN);

        refuseExistingTrustee(admin, newTrusteeMember);
        final TrustLevel trustLevel = request.getTrustLevel();
        final TrusteeEntity trustee = new TrusteeEntity();
        trustee.setMember(newTrusteeMember);
        trustee.setCircle(admin.getCircle());
        trustee.setTrustLevel(trustLevel);

        final SecretEDSKey circleKey = unwrapCircleKey(admin);
        grantCircleSecrets(trustee, admin, circleKey);
        trustee.setExternalKey(sealTrusteeSecret(circleKey, admin.getCircle(), newTrusteeMember, request.getSecret()));

        dao.save(trustee);
        return new ProcessTrusteeResponse("The Member '" + trustee.getMember().getName() + "' was successfully added as trustee to '" + trustee.getCircle().getName() + "'.");
    }

    private void refuseExistingTrustee(final TrusteeEntity admin, final MemberEntity newTrusteeMember) {
        final List<TrusteeEntity> existing = dao.findTrusteesByMemberAndCircle(newTrusteeMember, admin.getCircle().getExternalId(), TrustLevel.getLevels(TrustLevel.ALL));
        if (!existing.isEmpty()) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Member is already a trustee of the requested Circle.");
        }
    }

    /**
     * Changes the trust level of a Trustee, and with it also the secret. As for adding one, a Session
     * is not enough: the passphrase is given in the request (AUTH-4). A secret alone is {@link #alterSecret}.
     */
    private ProcessTrusteeResponse alterTrustee(final ProcessTrusteeRequest request) {
        // The trustees are the rows of this Circle with the trust level ADMIN: the
        // role ADMIN alone is not enough, only the Stone Administrator needs no row.
        // Refused before anything is looked up.
        if (!member.isStoneAdministrator() && trustees.isEmpty()) {
            throw notPermittedToProcessATrustee();
        }
        // Only a level reaches here (a secret alone is alterSecret): giving or taking an administrator's
        // rights needs the passphrase, not a Session (AUTH-4).
        requirePassphrase(request, "change the access of a Trustee");
        final TrusteeEntity trustee = findTrusteeForCircleAndMember(request);
        // The whole row is written, so it is read anew under the lock of its
        // Circle: a rotation of the Circle Secret (PLAN.md, Crypto C6) which
        // started meanwhile must not be undone. The requesting Member is
        // checked again under the lock too, as one who was demoted or removed
        // meanwhile may no longer do this; the Member's own row is held
        // before, as the Member comes first in the order of the locks.
        holdOwnAccount();
        dao.lockCircle(trustee.getCircle());
        stillAdministratorOf(request.getCircleId());
        holdTarget(trustee);
        if (request.getSecret() != null) {
            // Sealing needs the Circle Secret, which the Stone Administrator
            // doesn't have without being a Trustee.
            if (trustees.isEmpty()) {
                throw new IllegalActionException("It is not possible to set a secret in a Circle, without membership.");
            }
            final TrusteeEntity admin = lockedOwnTrustee(trustees.getFirst(), TrustLevel.ADMIN);
            trustee.setExternalKey(sealTrusteeSecret(unwrapCircleKey(admin), admin.getCircle(), trustee.getMember(), request.getSecret()));
        }
        refuseLastAdministrator(trustee, request.getTrustLevel(), "be demoted");
        trustee.setTrustLevel(request.getTrustLevel());
        dao.save(trustee);

        return new ProcessTrusteeResponse("The Trustee '" + trustee.getMember().getName() + "' has successfully been given the trust level '"
                + trustee.getTrustLevel() + "' in the Circle '" + trustee.getCircle().getName() + "'.");
    }

    /**
     * Sets the secret of a Trustee and nothing else (E2E.md). Every Trustee
     * may set their own, whatever their trust level; the secret of another
     * Trustee needs the trust level ADMIN in the Circle. The requesting
     * Member must be a Trustee of the Circle, as the secret is sealed with
     * the Circle Secret.
     */
    private ProcessTrusteeResponse alterSecret(final ProcessTrusteeRequest request) {
        verifyRequest(request, Permission.FETCH_TRUSTEE);
        Arrays.fill(request.getCredential(), (byte) 0);
        enterWrite();

        final TrusteeEntity found = dao.findTrusteeByCircleAndMember(request.getCircleId(), member.getExternalId());
        if (found == null) {
            throw new AuthorizationException("The requesting Account is not a Trustee of the Circle.");
        }
        final TrusteeEntity own = lockedOwnTrustee(found, TrustLevel.ALL);
        final boolean self = Objects.equals(request.getMemberId(), member.getExternalId());
        if (!self && !TrustLevel.getLevels(TrustLevel.ADMIN).contains(own.getTrustLevel())) {
            throw new AuthorizationException("Only an administrator of the Circle may set the secret of another Trustee.");
        }

        final TrusteeEntity trustee = self ? own : findTrusteeForCircleAndMember(request);
        if (!self) {
            holdTarget(trustee);
        }
        trustee.setExternalKey(sealTrusteeSecret(unwrapCircleKey(own), own.getCircle(), trustee.getMember(), request.getSecret()));
        dao.save(trustee);

        return new ProcessTrusteeResponse("The secret of the Trustee '" + trustee.getMember().getName() + "' in the Circle '" + trustee.getCircle().getName() + "' was successfully set.");
    }

    /**
     * Sets the secrets of several Trustees of a Circle, and optionally the
     * Circle's external key, in one step (E2E.md): either all are set or
     * none, so a change of a key which clients keep in them can't end half
     * done. Every Member named must be a Trustee of the Circle.
     */
    private ProcessTrusteeResponse alterSecrets(final ProcessTrusteeRequest request) {
        if (trustees.isEmpty()) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "It is not possible to set secrets in a Circle, without membership.");
        }
        // Nobody joins or leaves while the secrets are set, and a rotation
        // of the Circle Secret which started meanwhile is seen.
        lockedOwnTrustee(trustees.getFirst(), TrustLevel.ADMIN);

        // Everything is checked before anything is changed.
        final List<TrusteeSecret> secrets = (request.getSecrets() != null) ? request.getSecrets() : List.of();
        final List<TrusteeEntity> found = new ArrayList<>(secrets.size());
        for (final TrusteeSecret entry : secrets) {
            final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(request.getCircleId(), entry.getMemberId());
            if (trustee == null) {
                throw new IdentificationException("The Member '" + entry.getMemberId() + "' is not a Trustee of the Circle; no secret was set.");
            }
            found.add(trustee);
        }

        final TrusteeEntity admin = trustees.getFirst();
        final SecretEDSKey circleKey = unwrapCircleKey(admin);
        final CircleEntity circle = admin.getCircle();
        checkKeyVersion(request, admin);
        if (request.getCircleKey() != null) {
            circle.setCircleKey(encryptExternalKey(circleKey, circle, request.getCircleKey()));
            dao.save(circle);
        }
        for (int i = 0; i < found.size(); i++) {
            final TrusteeEntity trustee = found.get(i);
            trustee.setExternalKey(sealTrusteeSecret(circleKey, circle, trustee.getMember(), secrets.get(i).getSecret()));
            dao.save(trustee);
        }

        return new ProcessTrusteeResponse("The secrets of " + found.size() + " Trustee(s) of the Circle '" + circle.getName() + "' were successfully set.");
    }

    /**
     * The compare-and-set of the key of a chamber: a request which says
     * which version it stands on is only carried out if the Circle is at it,
     * and a new key is of that version or the next, never lower. Two
     * administrators who act on one version can't both win: the Circle is
     * locked, so the second sees the first one's.
     */
    private void checkKeyVersion(final ProcessTrusteeRequest request, final TrusteeEntity admin) {
        final Integer expected = request.getKeyVersion();
        if (expected == null) {
            return;
        }
        // The Circle read again, once locked: a rotation of its secret re-encrypts the stored key.
        dao.refresh(admin.getCircle());
        final String storedValue = decryptExternalKey(admin);
        final int stored = chamberVersion(storedValue);
        if (stored != expected) {
            throw new EDSException(ReturnCode.PRECONDITION_FAILED, "The key of the Circle is of version " + stored
                    + ", not " + expected + ": it was changed meanwhile. Read it again; no secret was set.");
        }
        final String given = request.getCircleKey();
        final int next = chamberVersion(given);
        if (next == 0) {
            // Not a key of a chamber: nothing more to compare.
            return;
        }
        if ((next < stored) || (next > (stored + 1))) {
            throw new EDSException(ReturnCode.PRECONDITION_FAILED, "A new key of a chamber is of version " + stored + " or " + (stored + 1)
                    + ", not " + next + "; no secret was set.");
        }
        if ((next == stored) && !given.equals(storedValue)) {
            // The same version with another shared value would give two keys one version.
            throw new EDSException(ReturnCode.PRECONDITION_FAILED, "A new key of a chamber has the next version, not " + stored + "; no secret was set.");
        }
    }

    /** The version a shared value of a chamber names (E2E.md), 0 if it is none, or there is no value. */
    private static int chamberVersion(final String sharedValue) {
        if (sharedValue == null) {
            return 0;
        }
        try {
            final JsonObject value = JsonFactories.readObject(sharedValue);
            if ((value.getInt("e2e", 0) != 1) || !value.containsKey("version") || !(value.get("version") instanceof JsonNumber number)) {
                return 0;
            }
            return number.intValue();
        } catch (JsonException | IllegalStateException | ClassCastException _) {
            return 0;
        }
    }

    /**
     * Every Trustee may leave a Circle, i.e. remove themselves, which only
     * needs the membership; removing someone else needs the trust level ADMIN
     * (or the Stone Administrator), as before. Even the last administrator
     * may leave; the Stone Administrator can then make another Trustee an
     * administrator. The last Trustee can't: see {@link #removeTrustee}.
     */
    private ProcessTrusteeResponse removeOrLeave(final ProcessTrusteeRequest request) {
        verifyRequest(request, Permission.FETCH_TRUSTEE);
        Arrays.fill(request.getCredential(), (byte) 0);
        enterWrite();

        final boolean leaving = Objects.equals(request.getMemberId(), member.getExternalId());
        if (!leaving && !member.isStoneAdministrator()) {
            final boolean administrator = trustees.stream()
                    .anyMatch(t -> Objects.equals(t.getCircle().getExternalId(), request.getCircleId())
                            && TrustLevel.getLevels(TrustLevel.ADMIN).contains(t.getTrustLevel()));
            if (!administrator) {
                throw notPermittedToProcessATrustee();
            }
        }

        return removeTrustee(request, leaving);
    }

    /**
     * The last Trustee of a Circle holds the only copy of the Circle Secret
     * which can be unwrapped. Without it nobody, not even the Stone
     * Administrator, could read the Circle's data again, while it still
     * counts against the storage ceiling. So the last Trustee stays, also
     * when the Stone Administrator asks; the Circle is deleted instead.
     */
    private ProcessTrusteeResponse removeTrustee(final ProcessTrusteeRequest request, final boolean leaving) {
        final TrusteeEntity trustee = findTrusteeForCircleAndMember(request);
        // Two Trustees leaving at the same time mustn't both be the one
        // before the last. Under the lock, the one who removes another is
        // checked again, and the Trustee read anew: both may have changed
        // while this waited.
        if (!leaving) {
            holdOwnAccount();
        }
        dao.lockCircle(trustee.getCircle());
        if (!leaving) {
            stillAdministratorOf(request.getCircleId());
        }
        holdTarget(trustee);
        if (dao.findTrusteesByCircle(trustee.getCircle().getExternalId()).size() <= 1) {
            throw new IllegalActionException("The last Member of the Circle '" + trustee.getCircle().getName() + "' can't leave it, as nobody could read its data again. Delete the Circle instead.");
        }
        refuseLastAdministrator(trustee, null, "leave");
        dao.delete(trustee);
        // The Circle Secret is rotated now, so the one who left can't use
        // what they may have kept of it (PLAN.md, Crypto C6).
        final CircleEntity circle = trustee.getCircle();
        circle.setRotateCircleKeyDue(Utilities.newDate());
        dao.save(circle);

        return new ProcessTrusteeResponse("The Trustee '" + trustee.getMember().getName() + "' was successfully removed from the Circle '" + trustee.getCircle().getName() + "'.");
    }

    /**
     * A Circle keeps an Administrator (trust level ADMIN or above): the one
     * who is the last may neither leave nor be given a lower level, as
     * nobody could add or remove Members, change levels or delete the
     * Circle then (but the Stone Administrator, who may delete it). The
     * Circle is locked by the caller, so two Administrators who leave at the
     * same moment don't both find the other.
     *
     * @param trustee  The Trustee who leaves, or is given a level
     * @param newLevel The new level, null if the Trustee leaves
     * @param what     What the Trustee is about to do, for the message
     */
    private void refuseLastAdministrator(final TrusteeEntity trustee, final TrustLevel newLevel, final String what) {
        final Set<TrustLevel> administrators = TrustLevel.getLevels(TrustLevel.ADMIN);
        if (!administrators.contains(trustee.getTrustLevel()) || ((newLevel != null) && administrators.contains(newLevel))) {
            return;
        }
        // Each read anew: one which is in the persistence context already (the
        // requesting Member's own row, read before the lock) would otherwise
        // be given as it was read, not as it was committed meanwhile.
        long others = 0;
        for (final TrusteeEntity other : dao.findTrusteesByCircle(trustee.getCircle().getExternalId())) {
            if (!Objects.equals(other.getId(), trustee.getId())) {
                dao.refresh(other);
                if (administrators.contains(other.getTrustLevel())) {
                    others++;
                }
            }
        }
        if (others == 0) {
            throw new IllegalActionException("The last Administrator of the Circle '" + trustee.getCircle().getName() + "' can't " + what
                    + ": nobody could manage it then. Make another Member an Administrator first, or delete the Circle.");
        }
    }

    /**
     * Locks the Circle of the requesting Member's Trustee row, and reads the
     * row anew: a rotation of the Circle Secret which started meanwhile has
     * changed it (PLAN.md, Crypto C6), and what is sealed now must use the
     * current secret. The level of the row is checked again then: a Member
     * removed or demoted while this waited may no longer do it.
     *
     * @param own   The requesting Member's Trustee row
     * @param level The trust level the action needs
     * @return The row, as it is now
     */
    private TrusteeEntity lockedOwnTrustee(final TrusteeEntity own, final TrustLevel level) {
        dao.lockCircle(own.getCircle());
        confirmTrustee(own, level);
        return own;
    }

    /** Under the lock of the Circle: the Trustee which is changed or removed, read anew, if it is still there. */
    private void holdTarget(final TrusteeEntity trustee) {
        if (!dao.holdTrusteeIfThere(trustee)) {
            throw new IdentificationException(NO_SUCH_TRUSTEE);
        }
    }

    private TrusteeEntity findTrusteeForCircleAndMember(final ProcessTrusteeRequest request) {
        final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(request.getCircleId(), request.getMemberId());

        if (trustee == null) {
            throw new IdentificationException(NO_SUCH_TRUSTEE);
        }

        return trustee;
    }

    /** The refusal of a Member who may not process the Trustees of the Circle, as {@code checkAuthorization} words it. */
    private static AuthorizationException notPermittedToProcessATrustee() {
        return new AuthorizationException("The requesting Account is not permitted to " + Permission.PROCESS_TRUSTEE.getDescription());
    }
}
