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
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.RecoveryAction;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.JsonFactories;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.exceptions.AuthorizationException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IdentificationException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.exceptions.VerificationException;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.MemberDao;
import net.haugr.eds.core.model.RotationDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.SessionEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>Business Logic implementation for the EDS ProcessMember request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class ProcessMemberManager extends AbstractManager<MemberDao, ProcessMemberResponse, ProcessMemberRequest> {

    private static final String RESERVED_ACCOUNT_NAME = "admin";
    private static final String CREDENTIAL = "Credential";
    private static final int INVALIDATED_PASSWORD_LENGTH = 64;
    // 256 bits, DATA.md, "The keys".
    private static final int INVITATION_TOKEN_LENGTH = 32;
    // 256 bits, DATA.md, "The keys".
    private static final int SESSION_TOKEN_LENGTH = 32;
    /** The answer to every invitation which can't be accepted, whatever the reason. */
    private static final String INVALID_INVITATION = "The given invitation is invalid.";
    /** What a name without a pending invitation is compared with: a token nobody was given. */
    private static final byte[] NO_INVITATION_TOKEN = new byte[INVITATION_TOKEN_LENGTH];
    // Marker for the key columns of an Account with a pending invitation.
    static final String INVITATION_MARKER = CredentialType.INVITATION.name();
    // Labels of the Circle Secret sealed for an invitation into a Circle.
    private static final String GRANT_SALT = "eds/invitation/grant";
    private static final String GRANT_AAD = "eds/invitation/grant|";
    static final String GRANT_OUTER_AAD = "eds/invitation/grant-outer|";
    // A stone may have several administrators; only the Stone Administrator, which
    // claimed it, makes, unmakes or deletes them, as it alone gives the MasterKey.
    private static final String ONLY_STONE_ADMINISTRATOR = "Only the Stone Administrator may make, unmake or delete administrators.";
    private static final String STONE_ADMINISTRATOR_NOT_DELETABLE = "The Stone Administrator Account may not be deleted.";
    /** How many Circles of a kind a refusal or an answer names. */
    private static final int MAX_NAMED_CIRCLES = 100;
    /** How long these names may be together: the message is cut at {@link Constants#MAX_RETURN_MESSAGE_LENGTH}, and must hold both kinds and what can be done. */
    private static final int MAX_NAMES_LENGTH = 600;

    /** The Member whose Sessions or access the request may have ended, by ID. */
    private String touchedMemberId = null;
    /** The id of the invitation row of the name which holdAccountNamed locked, or null. */
    private Long lockedInvitation;

    /** An update brings the very passphrase which the request is made with, for an account which must change it. */
    private boolean sameAsTheOneToReplace = false;

    /** The passphrase the request is made with, kept for the rotation of the keys, which wraps the keys under it again. */
    private byte[] passphraseOfTheRequest = null;

    public ProcessMemberManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new MemberDao(entityManager));
    }

    /**
     * The Member whose Sessions or access the request may have ended: the
     * one who asked (a login, a logout, a change of the own account), or the
     * one an administrator altered or deleted. Nobody else's end with it, so
     * the socket checks only the connections of this Member.
     *
     * @return The ID of the Member, or null if the request didn't get that far
     */
    public String touchedMemberId() {
        return touchedMemberId;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ProcessMemberResponse perform(final ProcessMemberRequest request) {
        throwConditionalNullException(request, ReturnCode.VERIFICATION_WARNING, "Cannot Process a NULL Object.");
        final ProcessMemberResponse response;

        if (request.getCredentialType() == CredentialType.INVITATION) {
            verify(request);
            final byte[] newCredential = request.getNewCredential();
            throwConditionalException((newCredential == null) || (newCredential.length == 0),
                    ReturnCode.VERIFICATION_WARNING, "The " + Constants.FIELD_NEW_CREDENTIAL + " is missing in Request.");

            response = processInvitation(request);
        } else if (request.getCredentialType() == CredentialType.RECOVERY) {
            // Not authenticated by a passphrase: the account recovery code is the proof.
            verify(request);
            response = processRecovery(request);
        } else {
            // Pre-checks, & destruction of credentials
            verifyRequest(request, Permission.PROCESS_MEMBER);
            // Read before the credential is cleared: a new passphrase which
            // is the one the administrator knows would change nothing.
            sameAsTheOneToReplace = member.isMustChangePassphrase()
                    && (request.getAction() == Action.UPDATE)
                    && (request.getNewCredential() != null)
                    && Crypto.sameSecret(request.getCredential(), request.getNewCredential());
            if (request.getAction() == Action.REKEY) {
                passphraseOfTheRequest = request.getCredential().clone();
            }
            Arrays.fill(request.getCredential(), (byte) 0);
            response = processActions(request);
        }

        return response;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The login, the logout, and an update which brings a new passphrase,
     * given with the old one (a Session can't change a passphrase).</p>
     */
    @Override
    protected boolean allowedBeforeNewPassphrase(final ProcessMemberRequest request) {
        return switch (request.getAction()) {
            case LOGIN, LOGOUT -> true;
            case UPDATE -> (request.getCredentialType() == CredentialType.PASSPHRASE) && (request.getNewCredential() != null);
            default -> false;
        };
    }

    /**
     * {@inheritDoc}
     *
     * <p>The login, whose answer carries the account recovery code of the claim.</p>
     */
    @Override
    protected boolean mayClaimTheStone(final ProcessMemberRequest request) {
        return request.getAction() == Action.LOGIN;
    }

    private ProcessMemberResponse processActions(final ProcessMemberRequest request) {
        requirePassphraseFor(request);
        // The Member who asks, unless the action finds another: read before
        // the action, which may delete the account.
        touchedMemberId = member.getExternalId();
        // A login and a logout never wait for a count: they write the session of their own Member only. But the
        // session row waits for a Member row which a write holds, so they give up on it after the lock timeout.
        // Everything else changes accounts, Circles or Trustees, and may wait for the rows of others.
        if ((request.getAction() != Action.LOGIN) && (request.getAction() != Action.LOGOUT)) {
            enterWrite();
        } else {
            exemptFromTheCount();
        }
        return switch (request.getAction()) {
            case CREATE -> {
                try {
                    yield createMember(request);
                } finally {
                    Arrays.fill(request.getNewCredential(), (byte) 0);
                }
            }
            case INVITE -> inviteMember(request);
            case LOGIN -> loginMember();
            case LOGOUT -> logoutMember();
            case ALTER -> alterMember(request);
            case UPDATE -> updateMember(request);
            case INVALIDATE -> invalidate();
            case RECOVER -> recoveryOfTheAccount(request);
            case REKEY -> rekeyMember(request);
            case DELETE -> deleteMember(request);
            // Unreachable Code by design.
            default -> throw new IllegalActionException("Unsupported Action.");
        };
    }

    /** Creates an account: an administrator, with its passphrase, not a Session; the role ADMIN only the Stone Administrator. */
    private ProcessMemberResponse createMember(final ProcessMemberRequest request) {
        // Creating new Members can only be performed by a Member with the
        // role ADMIN, not by anyone else.
        if (member.getMemberRole() != MemberRole.ADMIN) {
            throw new AuthorizationException("Members are not permitted to create new Accounts.");
        }
        // The role asked for is part of the right to create, so it is tested before the passphrase is asked for:
        // nobody is asked for a passphrase for an act they may not do. It says nothing about any name.
        final MemberRole role = whichRole(request);
        if ((role == MemberRole.ADMIN) && !isStoneAdministrator(member)) {
            throw new AuthorizationException(ONLY_STONE_ADMINISTRATOR);
        }
        requirePassphrase(request, "create an account");

        final String accountName = identityNameOf(request.getNewAccountName());
        // First: the name of the Stone Administrator, and what looks like it, is kept, whether or not the account exists.
        checkNotReserved(accountName, false);
        final MemberEntity found = dao.findMemberByName(accountName);
        if (found != null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, ACCOUNT_EXISTS);
        }
        if (dao.findMemberBySkeleton(accountName) != null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, ACCOUNT_LOOKS_LIKE_ONE);
        }

        // The role which allowed it is held and read anew, before the account
        // is made: an Administrator whose role was taken back meanwhile may not.
        confirmAdministratorRole();
        final MemberEntity created = createNewAccount(accountName, role, request.getNewCredential());
        applyDisplayName(created, request);
        // The administrator knows the passphrase: the Member chooses their
        // own before anything else is allowed (SECURITY.md).
        created.setMustChangePassphrase(true);
        dao.save(created);
        final ProcessMemberResponse response = new ProcessMemberResponse(theMember(created) + " was successfully added to EDS.");
        response.setMemberId(created.getExternalId());

        return response;
    }

    /**
     * <p>Invites a new Member. An administrator may invite without a Circle;
     * other Members only into a Circle they administer (BEHAVIOUR.md,
     * "Invitations"). With a Circle, the invited Member gets access to it when
     * accepting: the Circle Secret is sealed with a key derived from the token,
     * so only the person with the token can unlock it, and nobody has to grant
     * the access after the acceptance. A name which already has an account is
     * added to the Circle at once, without an invitation, if its Member has
     * chosen their own passphrase; otherwise it is refused.</p>
     *
     * <p>A name with a pending invitation can't be invited again, but an
     * expired invitation doesn't hold its name: it is replaced by the new
     * one, with a new token, and whatever room access it had goes. (The
     * cleaning removes expired invitations too, but only once an hour.)</p>
     *
     * <p>An invitation into a Circle ends with the place of whoever may have
     * issued it: all the pending invitations into a Circle are deleted when a
     * Trustee is removed or leaves, an Administrator of the Circle is lowered,
     * or a Member of the Circle is deleted or invalidated, as a row does not
     * name its issuer.</p>
     *
     * <p>Every invitation needs the passphrase of the inviter, not a Session
     * ({@link #requirePassphraseFor}), also one for an existing name.</p>
     */
    private ProcessMemberResponse inviteMember(final ProcessMemberRequest request) {
        if (request.getMemberRole() == MemberRole.ADMIN) {
            throw new IllegalActionException("An invitation makes a user; an administrator is made by creating the account, or by changing the role afterwards.");
        }
        final boolean administrator = member.getMemberRole() == MemberRole.ADMIN;
        final TrusteeEntity inviter = findInvitingTrustee(request.getCircleId(), administrator);
        final String memberName = identityNameOf(request.getNewAccountName());
        // Members come before the Circle in the order of the locks.
        if (inviter == null) {
            // Without a Circle, the role ADMIN allowed it: held, and read anew, before the row of the name.
            confirmAdministratorRole();
        }
        final MemberEntity held = holdAccountNamed(memberName, inviter != null, administrator);
        lockTheChain(administrator);
        if (inviter != null) {
            // The lock of the Circle is the one a rotation takes to start, so whether a rotation is under
            // way is read once, under it (inviteLocked); see RUNTIME.md, "Rotating a Circle Secret".
            dao.lockCircle(inviter.getCircle());
            // Read anew, and checked again: an Administrator of the Circle
            // who was demoted or removed while this waited may not invite.
            confirmTrustee(inviter, TrustLevel.ADMIN);
        }
        return inviteLocked(request, inviter, memberName, held);
    }

    /** The invitation, with the chain, the Circle and the account named locked. */
    private ProcessMemberResponse inviteLocked(final ProcessMemberRequest request, final TrusteeEntity inviter, final String memberName, final MemberEntity held) {
        final TrustLevel trustLevel = invitedTrustLevel(request);

        final MemberEntity found = dao.findMemberByName(memberName);
        final MemberEntity lookAlike = (found == null) ? refuseLookAlike(memberName) : null;
        final MemberEntity replaced = (found != null) ? found : lookAlike;
        final boolean expired = (replaced != null) && hasExpiredInvitation(replaced);
        // Expired while this waited for the chain or the Circle: its row was not locked, so it is asked again.
        throwConditionalException(expired && !Objects.equals(replaced.getId(), lockedInvitation),
                ReturnCode.SERVICE_BUSY, "The invitation expired while the request waited; try again.");
        if ((found != null) && !expired) {
            if (Objects.equals(found.getPrivateKey(), INVITATION_MARKER)) {
                throw new EDSException(ReturnCode.CONSTRAINT_ERROR, "Cannot create an invitation, as one is pending for the name until " + found.getInvitationExpire() + " (UTC).");
            }
            if (inviter == null) {
                throw new EDSException(ReturnCode.CONSTRAINT_ERROR, "Cannot create an invitation, as the account already exists.");
            }
            // An account which wasn't one before the Circle was locked (made,
            // or its invitation accepted, meanwhile) isn't held: asked again.
            throwConditionalException((held == null) || !Objects.equals(held.getId(), found.getId()),
                    ReturnCode.SERVICE_BUSY, "The name became an account while it was invited; try again.");
            return addToCircle(found, inviter, trustLevel, request.getSecret());
        }
        refuseWhileRotating(inviter);
        refuseTooManyInvitations(member.getMemberRole() == MemberRole.ADMIN);

        // The token is only returned to the inviter. EDS keeps a keyed hash
        // (HMAC with a MasterKey-derived key), so a copy of the database
        // can't be used to accept the invitation.
        final byte[] token = new byte[INVITATION_TOKEN_LENGTH];
        RANDOM.nextBytes(token);

        // An invitation makes a user, never an administrator: a link which
        // falls into the wrong hands must not give more than that.
        final MemberEntity entity = invitedAccount(expired ? replaced : null, memberName, token, MemberRole.STANDARD);

        String into = "";
        if (inviter != null) {
            final InvitationEntity grant = new InvitationEntity();
            grant.setMember(entity);
            grant.setCircle(inviter.getCircle());
            grant.setKey(inviter.getKey());
            grant.setTrustLevel(trustLevel);
            final SecretEDSKey circleKey = unwrapCircleKey(inviter);
            grant.setCircleKey(sealGrant(token, entity, inviter.getCircle(), circleKey));
            // The invited Member's secret in the Circle (E2E.md) waits with
            // the invitation, sealed as it will be with the Trustee.
            grant.setExternalKey(sealTrusteeSecret(circleKey, inviter.getCircle(), entity, request.getSecret()));
            dao.save(grant);
            into = " to the Circle '" + inviter.getCircle().getName() + "'";
        }

        final ProcessMemberResponse response = new ProcessMemberResponse("An invitation" + into + " was successfully issued for '" + memberName + "'.");
        response.setMemberId(entity.getExternalId());
        response.setInvitation(token);

        return response;
    }

    /**
     * An invitation holds one Circle Secret, and a Circle whose secret is rotated has two until the rotation ends: the
     * invited Member would get the new one only and could not read what is still sealed with the retiring one. So no
     * invitation into the Circle is issued while a RETIRING secret exists (the start of a rotation deleted the pending
     * ones). Read under the lock of the Circle, which the start of a rotation takes too, so none starts in between.
     * An account which exists is added at once, with both secrets, and is not concerned.
     *
     * @param inviter The inviting Trustee, or null for an invitation without a Circle
     * @throws IllegalActionException if the Circle has a RETIRING secret
     */
    private void refuseWhileRotating(final TrusteeEntity inviter) {
        if ((inviter != null) && (new RotationDao(dao.entityManager()).findKey(inviter.getCircle(), Status.RETIRING) != null)) {
            throw new IllegalActionException("Cannot invite into the Circle '" + inviter.getCircle().getName()
                    + "' while its Circle Secret is being renewed; try again when the renewal has ended.");
        }
    }

    /**
     * For a name which is no account: it is not the name of the Stone Administrator or a look-alike of it, and no other
     * account or invitation looks like it, unless that is an invitation which has expired. (An account which exists may be
     * invited into a Circle by its name.)
     *
     * @return The expired invitation which looks like the name, to be replaced, or null for none
     */
    private MemberEntity refuseLookAlike(final String memberName) {
        checkNotReserved(memberName, false);
        final MemberEntity lookAlike = dao.findMemberBySkeleton(memberName);
        if ((lookAlike != null) && !hasExpiredInvitation(lookAlike)) {
            throw new EDSException(ReturnCode.CONSTRAINT_ERROR, ACCOUNT_LOOKS_LIKE_ONE);
        }

        return lookAlike;
    }

    /** Whether the number of invitations applies to the requester: not to an administrator, and not if both limits are off. */
    private boolean limited(final boolean administrator) {
        return !administrator && ((settings.getInvitationMaxPending() > 0) || (settings.getInvitationMaxPerHour() > 0));
    }

    /**
     * The Member at the root of the chain of invitations the requester belongs to: the one who made
     * the first account of it, or the requester, if their account wasn't made by an invitation.
     */
    private long chainRoot() {
        return (member.getInvitedBy() != null) ? member.getInvitedBy() : member.getId();
    }

    /**
     * Takes the row of the root of the chain, so two invitations of one chain at the same moment are
     * counted one after the other. The Members come before the Circle in the order of the locks. A
     * root which is gone (the account was deleted) leaves the requester's own row to take.
     */
    private void lockTheChain(final boolean administrator) {
        if (limited(administrator) && !dao.lockChainRootIfThere(chainRoot()) && !dao.lockChainRootIfThere(member.getId())) {
            throw new AuthorizationException(NO_LONGER_PERMITTED);
        }
    }

    /**
     * A Member who is not an administrator, with everybody invited by them and by those (the chain),
     * may have eds.invitation.max.pending invitations of new names pending, and make
     * eds.invitation.max.per.hour in an hour (0 is no limit). Counted under the row of the root.
     */
    private void refuseTooManyInvitations(final boolean administrator) {
        if (!limited(administrator)) {
            return;
        }
        final LocalDateTime now = Utilities.newDate();
        final long root = chainRoot();
        final int pending = settings.getInvitationMaxPending();
        if ((pending > 0) && (dao.countPendingInvitationsOfChain(root, now) >= pending)) {
            throw new IllegalActionException("The stone allows " + pending + " pending invitations of new names to you and those you invited; "
                    + "one must be accepted or expire first.");
        }
        final int perHour = settings.getInvitationMaxPerHour();
        if ((perHour > 0) && (dao.countInvitationsOfChainSince(root, now.minusHours(1)) >= perHour)) {
            throw new IllegalActionException("The stone allows " + perHour + " invitations of new names an hour to you and those you invited; try again later.");
        }
    }

    /**
     * The account of an invitation, which only the token can turn into a
     * real one. An expired invitation is taken over: its token and its room
     * access are replaced, so nothing of it can be used any more.
     */
    private MemberEntity invitedAccount(final MemberEntity expired, final String name, final byte[] token, final MemberRole role) {
        final MemberEntity entity = (expired != null) ? expired : new MemberEntity();
        if (expired != null) {
            for (final InvitationEntity old : dao.findInvitations(expired)) {
                dao.delete(old);
            }
        }
        entity.setName(name);
        // The person chooses their own when accepting the invitation.
        entity.setDisplayName(name);
        entity.setSalt(crypto.hmacWithMasterKey(INVITATION_LABEL, token));
        entity.setPbeAlgorithm(settings.getPasswordAlgorithm());
        entity.setPbeIterations(settings.getPasswordIterations());
        entity.setKeyAlgorithm(settings.getAsymmetricAlgorithm());
        entity.setPrivateKey(INVITATION_MARKER);
        entity.setPublicKey(INVITATION_MARKER);
        entity.setMemberRole(role);
        entity.setInvitationExpire(Utilities.newDate().plusHours(settings.getInvitationTimeout()));
        // The account stays in the chain of the Member who made it, also when it is accepted: whoever accepts
        // their own invitations gets no new quota by it.
        entity.setInvitedAt(Utilities.newDate());
        entity.setInvitedBy((member.getMemberRole() == MemberRole.ADMIN) ? null : chainRoot());
        // Written at once: a name which another request took at the same moment
        // is answered as the check before the invitation answers it (the same
        // code; whether it is an account or an invitation can't be told).
        dao.saveChecked(entity, () -> new EDSException(ReturnCode.CONSTRAINT_ERROR, "Cannot create an invitation, as an account or an invitation exists for the name."), null);

        return entity;
    }

    /**
     * An account of the name is added to the Circle at once, with the Circle
     * Secret wrapped to its public key: its row is held, shared, and read
     * anew, before the Circle is locked, so a rotation of its keys came
     * first, or waits for this commit and then finds the new Trustee row
     * with the others of the Member. A pending invitation of the name isn't
     * held, as it is refused; it is let go of again, so the name is read as
     * committed once the Circle is locked (an invitation accepted meanwhile
     * is then an account which isn't held). An invitation which has expired
     * is replaced, so its row (found by the name, else by its skeleton) is
     * locked, exclusive, and read anew, for both paths and before the chain
     * and the Circle; one which expires later is not locked, and is asked
     * again in {@link #inviteLocked}.
     *
     * @param memberName    The name invited
     * @param intoCircle    Whether the invitation is into a Circle
     * @param administrator Whether the inviter is an administrator
     * @return The account of the name, held, or null if the name had none
     */
    private MemberEntity holdAccountNamed(final String memberName, final boolean intoCircle, final boolean administrator) {
        final MemberEntity exact = dao.findMemberByName(memberName);
        final MemberEntity named = (exact != null) ? exact : dao.findMemberBySkeleton(memberName);
        if (named == null) {
            return null;
        }
        if (Objects.equals(named.getPrivateKey(), INVITATION_MARKER)) {
            // An invitation row which has expired is locked, and read anew, before the chain and the Circle.
            if (hasExpiredInvitation(named) && dao.lockMemberIfThere(named.getId())) {
                lockedInvitation = named.getId();
                dao.refresh(named);
            } else {
                dao.detach(named);
            }
            return null;
        }
        if (intoCircle && (exact != null) && holdBesideTheChain(named, administrator)) {
            return named;
        }
        dao.detach(named);

        return null;
    }

    /**
     * Holds the account named. The row of the chain is taken before it if its ID is the lower one, so two invitations
     * which name the root of each other's chain wait in one direction; and also if it is the same row, as two
     * requests which both hold a row and then want it alone wait for each other.
     */
    private boolean holdBesideTheChain(final MemberEntity named, final boolean administrator) {
        if (limited(administrator)) {
            final long root = chainRoot();
            final long chain = (dao.find(MemberEntity.class, root) != null) ? root : member.getId();
            if (chain <= named.getId()) {
                lockTheChain(false);
            }
        }

        return dao.holdMemberIfThere(named);
    }

    private static boolean hasExpiredInvitation(final MemberEntity account) {
        return Objects.equals(account.getPrivateKey(), INVITATION_MARKER)
                && (account.getInvitationExpire() != null)
                && account.getInvitationExpire().isBefore(Utilities.newDate());
    }

    private TrusteeEntity findInvitingTrustee(final String circleId, final boolean administrator) {
        if (circleId == null) {
            if (!administrator) {
                throw new AuthorizationException("Members may only invite into a Circle which they administer.");
            }
            return null;
        }

        final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(circleId, member.getExternalId());
        if ((trustee == null) || !TrustLevel.getLevels(TrustLevel.ADMIN).contains(trustee.getTrustLevel())) {
            throw new AuthorizationException("Only an administrator of the Circle may invite into it.");
        }

        return trustee;
    }

    private static TrustLevel invitedTrustLevel(final ProcessMemberRequest request) {
        final TrustLevel level = (request.getTrustLevel() != null) ? request.getTrustLevel() : TrustLevel.WRITE;
        if (!EnumSet.of(TrustLevel.READ, TrustLevel.WRITE, TrustLevel.ADMIN).contains(level)) {
            throw new VerificationException("The trust level of an invited Member must be READ, WRITE or ADMIN.");
        }

        return level;
    }

    private ProcessMemberResponse addToCircle(final MemberEntity existing, final TrusteeEntity inviter, final TrustLevel trustLevel, final String secret) {
        refuseUnchosenPassphrase(existing);
        if (dao.findTrusteeByCircleAndMember(inviter.getCircle().getExternalId(), existing.getExternalId()) != null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The Member is already a trustee of the requested Circle.");
        }

        final TrusteeEntity trustee = new TrusteeEntity();
        trustee.setMember(existing);
        trustee.setCircle(inviter.getCircle());
        trustee.setTrustLevel(trustLevel);
        final SecretEDSKey circleKey = unwrapCircleKey(inviter);
        grantCircleSecrets(trustee, inviter, circleKey);
        trustee.setExternalKey(sealTrusteeSecret(circleKey, inviter.getCircle(), existing, secret));
        dao.save(trustee);

        final ProcessMemberResponse response = new ProcessMemberResponse(theMember(existing) + " was added to the Circle '" + inviter.getCircle().getName() + "'.");
        response.setMemberId(existing.getExternalId());

        return response;
    }

    /**
     * Seals the Circle Secret for an invitation: inside with a key derived
     * from the invitation token with HKDF-SHA512, outside with the MasterKey,
     * both bound to the invited Member and the Circle.
     */
    private String sealGrant(final byte[] token, final MemberEntity invited, final CircleEntity circle, final SecretEDSKey circleKey) {
        final String binding = grantBinding(invited, circle);
        final byte[] aad = Crypto.stringToBytes(GRANT_AAD + binding);
        final byte[] encoded = circleKey.getEncoded();
        try {
            final byte[] inner = Crypto.seal(grantKey(token, binding), aad, encoded);
            return crypto.sealWithMasterKey(GRANT_OUTER_AAD + binding, inner);
        } finally {
            Arrays.fill(encoded, (byte) 0);
        }
    }

    private SecretEDSKey openGrant(final byte[] token, final InvitationEntity grant) {
        final String binding = grantBinding(grant.getMember(), grant.getCircle());
        final byte[] inner = crypto.openWithMasterKey(GRANT_OUTER_AAD + binding, grant.getCircleKey());
        final byte[] raw = Crypto.open(grantKey(token, binding), Crypto.stringToBytes(GRANT_AAD + binding), inner);
        try {
            final KeyAlgorithm algorithm = grant.getKey().getAlgorithm();
            return new SecretEDSKey(algorithm, new javax.crypto.spec.SecretKeySpec(raw, algorithm.getName()));
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private static SecretEDSKey grantKey(final byte[] token, final String binding) {
        return Crypto.deriveKey(token, Crypto.stringToBytes(GRANT_SALT), Crypto.stringToBytes(GRANT_AAD + binding));
    }

    static String grantBinding(final MemberEntity invited, final CircleEntity circle) {
        return invited.getExternalId() + '|' + circle.getExternalId();
    }

    /**
     * <p>A Session lets a client act for the Member without the passphrase,
     * and can be stolen. So what would keep the account from its owner, or
     * outlast the Session, needs the passphrase: a login, so a
     * Session can't make another with a new expiry, and a change of the
     * Account Name, invalidating or deleting the own account, and replacing
     * or removing the public key or the vault (E2E.md).</p>
     *
     * <p>The first public key and vault may come with a Session: Rune
     * makes them after a login, when the account has no vault, which is
     * what it takes for having no keys, and Rune no longer has the
     * passphrase then. Once there is a vault, the passphrase is needed. A new passphrase needs the old one, as
     * before ({@link #updateOwnCredential(ProcessMemberRequest)}). An update asks a second time
     * once the row is locked, as the vault may have been set meanwhile.</p>
     *
     * <p>The acts which give somebody else lasting access, or take an account away,
     * need it too: creating an account, changing a role and deleting another
     * account ask for it where the act is authorized, in their methods, so an account
     * which may not do the act is told so first. An invitation asks first, here, as its
     * authorization needs the Trustee rows.</p>
     *
     * @param request The request, whose Credential Type is checked
     */
    private void requirePassphraseFor(final ProcessMemberRequest request) {
        if (request.getCredentialType() != CredentialType.PASSPHRASE) {
            final String what = switch (request.getAction()) {
                case LOGIN -> "log in";
                case INVALIDATE -> "invalidate the Account";
                case RECOVER -> "issue or remove the account recovery code";
                case REKEY -> "rotate the keys";
                case DELETE -> (request.getMemberId() == null) ? "delete the own Account" : null;
                case UPDATE -> whatUpdateNeedsThePassphrase(request);
                // An invitation is the only act which is asked first: its authorization needs the Trustee rows.
                case INVITE -> "invite";
                default -> null;
            };
            if (what != null) {
                requirePassphrase(request, what);
            }
        }
    }

    private String whatUpdateNeedsThePassphrase(final ProcessMemberRequest request) {
        final String what;
        if (!isEmpty(nameOf(request.getNewAccountName()))) {
            what = "change the Account Name";
        } else if (((request.getPublicKey() != null) || (request.getVault() != null)) && (member.getVault() != null)) {
            what = "replace or remove the public key or the vault";
        } else {
            what = null;
        }
        return what;
    }

    private static MemberRole whichRole(final ProcessMemberRequest request) {
        return (request.getMemberRole() != null) ? request.getMemberRole() : MemberRole.STANDARD;
    }

    private ProcessMemberResponse loginMember() {
        // Step 1; A random Session token (DATA.md, "Sessions"), returned once. The
        // database only gets an HMAC of it for the lookup, which can't be
        // computed without the MasterKey.
        final byte[] token = new byte[SESSION_TOKEN_LENGTH];
        RANDOM.nextBytes(token);
        final String checksum = crypto.hmacWithMasterKey(SESSION_LOOKUP_LABEL, token);

        // Step 2; The Session copy of the private keys, double wrapped like
        // the permanent copy: inside with the Session key (HKDF of the token,
        // the Member and the expiry), outside with the MasterKey. Requests
        // with the Session thus don't need PBKDF2.
        member.setSessionExpire(Utilities.newDate().plusMinutes(settings.getSessionTimeout()).truncatedTo(ChronoUnit.SECONDS));
        final SecretEDSKey key = sessionKey(member, token);
        final String privateKey = crypto.protectPrivateKeys(key, sessionKeyAad(member), sessionOuterAad(member), keyPair);

        // Step 3; A Session of its own (BEHAVIOUR.md, "Sessions and download tokens"): the
        // Member's other Sessions stay, up to the limit, beyond which the
        // one that expires first ends.
        // Two logins at the same moment may both stay below the limit and leave one Session
        // more than it, until the next login, which ends the surplus.
        final List<SessionEntity> sessions = dao.findSessions(member);
        final SessionEntity created = new SessionEntity();
        created.setMember(member);
        created.setChecksum(checksum);
        created.setCrypto(privateKey);
        created.setExpire(member.getSessionExpire());
        dao.save(created);
        final int surplus = (sessions.size() - settings.getSessionMaxPerMember()) + 1;
        if (surplus > 0) {
            dao.removeOldSessions(sessions.subList(0, surplus));
        }

        final ProcessMemberResponse response = new ProcessMemberResponse(theMember(member) + " has successfully logged in.");
        response.setSession(token);
        // Clients need it to recognise the Member, e.g. their own entries of a feature.
        response.setMemberId(member.getExternalId());
        if (claimedByThisRequest()) {
            // The first account of the stone: its first passphrase was just chosen, so this is when its code is made.
            response.setRecoveryKey(issueRecoveryKeyIfEnabled(member, keyPair));
        }

        return response;
    }

    private ProcessMemberResponse logoutMember() {
        // A logout ends the Session it comes with, and leaves the Member's
        // other Sessions alone. Without a Session, there is nothing to end.
        if (session != null) {
            dao.removeSession(session);
            session = null;
        }
        return new ProcessMemberResponse();
    }

    /** Changes the role of an account: the Stone Administrator only, and with its passphrase, not a Session. */
    private ProcessMemberResponse alterMember(final ProcessMemberRequest request) {
        if (member.getMemberRole() != MemberRole.ADMIN) {
            throw new AuthorizationException("Only Administrators may update the Role of a member.");
        }
        if (!isStoneAdministrator(member)) {
            throw new AuthorizationException(ONLY_STONE_ADMINISTRATOR);
        }
        requirePassphrase(request, "change the role of an account");

        if (member.getExternalId().equals(request.getMemberId())) {
            throw new IllegalActionException("It is not permitted to alter own account.");
        }

        final String memberId = request.getMemberId();
        final MemberEntity entity = dao.find(MemberEntity.class, memberId);
        if (entity == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, "The requested Member cannot be found.");
        }
        if (isStoneAdministrator(entity)) {
            throw new IllegalActionException("The role of the Stone Administrator Account may not be altered.");
        }
        // Read again once locked, so a passphrase changed meanwhile isn't undone.
        lockAloneAndReread(entity);
        // An invitation is made a STANDARD account on purpose: a link which
        // falls into the wrong hands must not give more than that.
        if (hasPendingInvitation(entity)) {
            throw new IllegalActionException("The Member has not accepted the invitation yet; the role can't be changed.");
        }
        entity.setMemberRole(request.getMemberRole());
        dao.save(entity);
        touchedMemberId = entity.getExternalId();

        final ProcessMemberResponse response = new ProcessMemberResponse(theMember(entity) + " has successfully been given the new role '" + request.getMemberRole() + "'.");
        response.setMemberId(memberId);

        return response;
    }

    /** The Member's settings for clients must be a JSON object; EDS doesn't look into it. */
    private static String checkedSettings(final String settings) {
        try {
            JsonFactories.readObject(settings);
            return settings;
        } catch (JsonException | IllegalStateException e) {
            final VerificationException exception = new VerificationException("The settings must be a JSON object.");
            exception.initCause(e);
            throw exception;
        }
    }

    private ProcessMemberResponse updateMember(final ProcessMemberRequest request) {
        final String newAccountName = identityNameOf(request.getNewAccountName());

        // The new Credential is verified before anything is changed, so a
        // weak Credential doesn't leave the Account partially updated.
        if ((request.getNewCredential() != null) && (request.getCredentialType() == CredentialType.PASSPHRASE)) {
            verifyPassphrase(CREDENTIAL, request.getNewCredential(), member.getName(), newAccountName);
        }

        if (sameAsTheOneToReplace) {
            throw new VerificationException("The new passphrase is the one the account was made with; choose another.");
        }

        // Locked and read again before it is changed: a change of the
        // passphrase which came first has given the account new keys, which
        // the passphrase of this request doesn't open, and a small change
        // (an avatar) mustn't be sealed with the old keys.
        if (!lockAndRereadMember(member) && (request.getCredentialType() == CredentialType.PASSPHRASE)) {
            throw new AuthenticationException(WRONG_CREDENTIALS);
        }
        // Asked again of the row as it is now: the first vault may have been set while this waited.
        requirePassphraseFor(request);
        updateOwnAccountName(newAccountName);
        // The first passphrase the Member chooses for an account an administrator made: only now is a recovery code made
        // for it, as the administrator knew the passphrase before, and must never see the code.
        final boolean firstChoice = (request.getNewCredential() != null) && member.isMustChangePassphrase();
        final MemberKeyPair pair = updateOwnCredential(request, firstChoice);
        // Any later change ends the code the account has, and gives a new one: a code never outlives the passphrase
        // it was given with, so one which somebody else took at a choice they could make (who made the account, or
        // accepted its invitation) is of no use once the Member has chosen a passphrase of their own.
        final boolean replacesCode = (request.getNewCredential() != null) && !firstChoice && (member.getRecoveryKey() != null);
        if (request.getNewCredential() != null) {
            // The Member has chosen their own passphrase.
            member.setMustChangePassphrase(false);
        }
        updateOwnPublicKey(request);
        applyDisplayName(member, request);
        updateOwnClientData(request);
        final byte[] recoveryCode;
        if (firstChoice) {
            recoveryCode = issueRecoveryKeyIfEnabled(member, pair);
        } else if (replacesCode) {
            recoveryCode = replaceRecoveryKey(member, keyPair);
        } else {
            recoveryCode = null;
        }
        dao.save(member);

        final ProcessMemberResponse response = new ProcessMemberResponse(theMember(member) + " was successfully updated.");
        response.setMemberId(member.getExternalId());
        response.setRecoveryKey(recoveryCode);
        return response;
    }

    /** The avatar, the settings and the vault of the request, those it has. */
    private void updateOwnClientData(final ProcessMemberRequest request) {
        if (request.getAvatar() != null) {
            // An empty avatar removes it.
            member.setAvatar(request.getAvatar().isEmpty() ? null : request.getAvatar());
        }
        if (request.getSettings() != null) {
            // Empty settings remove them.
            member.setSettings(request.getSettings().isBlank() ? null : checkedSettings(request.getSettings()));
        }
        if (request.getVault() != null) {
            // The vault (E2E.md) is stored as given; an empty one removes it.
            member.setVault(request.getVault().isEmpty() ? null : request.getVault());
        }
    }

    /**
     * Sets the display name of the request, if it has one, as it was checked
     * by the request: with the white space around it removed. Without one,
     * the account keeps the one it has.
     */
    private static void applyDisplayName(final MemberEntity account, final ProcessMemberRequest request) {
        if (request.getDisplayName() != null) {
            account.setDisplayName(labelOf(request.getDisplayName()));
        }
    }

    private static EDSException accountNameExists() {
        return new EDSException(ReturnCode.CONSTRAINT_ERROR, "The new Account Name already exists.");
    }

    /**
     * The name {@value #RESERVED_ACCOUNT_NAME}, which scripts and examples
     * use for the Stone Administrator, is only ever the Stone Administrator's:
     * the claim of a stone may give it, and the Stone Administrator may take it
     * by a rename; no other account is made with it or renamed to it, so it
     * never stands for another account once the Stone Administrator has
     * another name. Compared as names are, by their folded form.
     */
    static void checkNotReserved(final String accountName, final boolean exactNameAllowed) {
        final boolean looksLikeIt = NameForms.skeleton(RESERVED_ACCOUNT_NAME).equals(NameForms.skeleton(accountName));
        if (looksLikeIt && !(exactNameAllowed && RESERVED_ACCOUNT_NAME.equals(CaseFolding.of(accountName)))) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "The account name " + RESERVED_ACCOUNT_NAME
                    + ", and any name which looks like it, is kept for the Stone Administrator.");
        }
    }

    private void updateOwnAccountName(final String newAccountName) {
        if (!isEmpty(newAccountName)) {
            checkNotReserved(newAccountName, member.isStoneAdministrator());
            final MemberEntity existing = dao.findMemberByName(newAccountName);
            if ((existing != null) && !Objects.equals(existing.getId(), member.getId())) {
                throw accountNameExists();
            }
            // An account which looks the same is another account too; the account itself does (its own name in another case).
            final MemberEntity lookAlike = dao.findMemberBySkeleton(newAccountName);
            if ((lookAlike != null) && !Objects.equals(lookAlike.getId(), member.getId())) {
                throw new EDSException(ReturnCode.CONSTRAINT_ERROR, ACCOUNT_LOOKS_LIKE_ONE);
            }

            member.setName(newAccountName);
            // Written at once: a name which another request took at the same
            // moment is answered as the check above answers it.
            dao.flushChecked(ProcessMemberManager::accountNameExists, null);
        }
    }

    /**
     * Sets the passphrase the request gives. A later change keeps the keys, and
     * the first choice of an account an administrator made gives it new ones:
     * the passphrase it was made with is one the administrator knew.
     *
     * @param request     The request
     * @param firstChoice Whether it is the first passphrase the Member chooses
     * @return The keys of the account after the change
     */
    private MemberKeyPair updateOwnCredential(final ProcessMemberRequest request, final boolean firstChoice) {
        final byte[] credential = request.getNewCredential();
        MemberKeyPair pair = keyPair;
        if (credential != null) {
            requirePassphrase(request, "update the credentials");

            if (firstChoice) {
                // New keys, wrapped for the Circles the account has.
                pair = rekeyAndRewrap(credential);
            } else {
                // The keys stay, only the passphrase around them is another: the
                // Circle Secrets are wrapped to the public key, so no Circle is
                // touched. The account recovery code is replaced by the caller.
                changePassphrase(member, keyPair, credential);
            }
            Arrays.fill(credential, (byte) 0);
        }

        return pair;
    }

    /**
     * <p>Gives the Member a new key pair, which is for a Member who fears that
     * the keys have been copied: someone who took a copy of the private keys and
     * had the passphrase then can't use them for what the Member joins after
     * this. The passphrase stays, or the new credential is the new one. The
     * Circle Secrets of the Member are wrapped anew to the new keys, and a new
     * account recovery code is made, as the one before held the old keys.</p>
     *
     * @param request The request
     * @return The answer, with the new code
     */
    private ProcessMemberResponse rekeyMember(final ProcessMemberRequest request) {
        final byte[] fresh = (request.getNewCredential() != null) ? request.getNewCredential() : passphraseOfTheRequest;
        try {
            if (request.getNewCredential() != null) {
                verifyPassphrase(CREDENTIAL, fresh, member.getName());
            }
            // Locked and read again before it is changed, as for any change of the keys.
            if (!lockAndRereadMember(member)) {
                throw new AuthenticationException(WRONG_CREDENTIALS);
            }
            final MemberKeyPair pair = rekeyAndRewrap(fresh);
            final ProcessMemberResponse response = new ProcessMemberResponse(theMember(member) + " has new keys.");
            response.setMemberId(member.getExternalId());
            response.setRecoveryKey(issueRecoveryKeyIfEnabled(member, pair));

            return response;
        } finally {
            Arrays.fill(fresh, (byte) 0);
        }
    }

    /**
     * Gives the account new keys under the passphrase, and wraps the Circle
     * Secrets of its Circles anew to them. The account is locked and read
     * again by the caller.
     *
     * @param passphrase The passphrase the new keys are sealed with
     * @return The new keys
     */
    private MemberKeyPair rekeyAndRewrap(final byte[] passphrase) {
        // The new keys first, which takes long, for PBKDF2 and a new key
        // pair. Then the Circles are locked, and the Trustee rows read
        // anew. A rotation of a Circle Secret, see RUNTIME.md, "Rotating a
        // Circle Secret", either came before and wrapped to the old keys, which
        // are still those of this request, so it is wrapped anew here, or it
        // comes after and wraps to the new keys. Neither undoes the other.
        final MemberKeyPair pair = rekeyAndSetPassphrase(member, passphrase);
        final List<TrusteeEntity> list = dao.findTrusteesByMember(member, EnumSet.allOf(TrustLevel.class));
        dao.lockCircles(list.stream().map(TrusteeEntity::getCircle).toList());

        // A row removed while the request waited for the lock of its Circle
        // needs nothing wrapped, and is left out.
        for (final TrusteeEntity trustee : dao.lockManyTrustees(list)) {
            rewrapCircleSecrets(trustee, pair.getPublic());
            dao.save(trustee);
        }

        return pair;
    }

    /**
     * Issues a new account recovery code for the Member, which ends the one
     * before, or removes it. It needs the passphrase, as a Session which was
     * stolen must not be able to read the new code, or end the old one.
     *
     * @param request The request, with what to do
     * @return The answer, with the new code
     */
    private ProcessMemberResponse recoveryOfTheAccount(final ProcessMemberRequest request) {
        // Locked and read again first, so the code is made for the keys the account has.
        if (!lockAndRereadMember(member)) {
            throw new AuthenticationException(WRONG_CREDENTIALS);
        }
        final ProcessMemberResponse response;
        if (request.getRecovery() == RecoveryAction.REMOVE) {
            member.setRecoveryKey(null);
            member.setRecoveryIssued(null);
            dao.save(member);
            response = new ProcessMemberResponse(theMember(member) + " has no account recovery code any more.");
        } else {
            if (!settings.hasRecovery()) {
                throw new IllegalActionException("This stone has the account recovery code switched off.");
            }
            response = new ProcessMemberResponse("A new account recovery code was made for " + theMember(member) + ".");
            response.setRecoveryKey(issueRecoveryKey(member, keyPair));
        }
        response.setMemberId(member.getExternalId());

        return response;
    }

    private void updateOwnPublicKey(final ProcessMemberRequest request) {
        if (request.getPublicKey() != null) {
            member.setMemberKey(request.getPublicKey());
        }
    }

    /**
     * <p>Invalidating the account means making a change, so it is still
     * usable, i.e., the Member can still access the Account, but it is not
     * possible to access any encrypted data, as the key used for the
     * encryption has been altered.</p>
     *
     * <p>This way, the account will appear fine, but will be useless.</p>
     *
     * @param request Request Object
     * @return New Response Object
     */
    private ProcessMemberResponse invalidate() {
        // The role is that of the row as it is now, and so is what its seal is made of below.
        lockOwnAccountToEndIt();
        // The Stone Administrator's account is the way back into the stone.
        if (member.getMemberRole() == MemberRole.ADMIN) {
            throw new IllegalActionException("The Stone Administrator Account may not be invalidated.");
        }
        // The account leaves its Circles first, as it does when it is deleted:
        // the Circle Secret is rotated and the pending invitations into the
        // Circle are deleted, so what an intruder may have kept of the
        // account's keys, or of the tokens it issued, is of no use, and the
        // last Trustee of a Circle can't leave (nobody could read it again).
        // Only then does it get a password nobody knows. An invalidated
        // account that stayed a Trustee would count as "another Trustee" for
        // the others, and all of them could invalidate themselves out of a
        // Circle.
        final List<TrusteeEntity> trustees = lockAndMarkCircles(member, false);
        dao.lockManyTrustees(trustees).forEach(dao::delete);

        // The credential of the request has already been overwritten with
        // zeros, so it cannot be used. Instead, the Account is given a random
        // password, which is never revealed.
        final byte[] randomPassword = new byte[INVALIDATED_PASSWORD_LENGTH];
        RANDOM.nextBytes(randomPassword);

        dao.removeSessions(member);
        rekeyAndSetPassphrase(member, randomPassword);
        Arrays.fill(randomPassword, (byte) 0);

        final ProcessMemberResponse response = new ProcessMemberResponse();
        response.setReturnMessage(theMember(member) + " has been Invalidated.");

        return response;
    }

    /** Deletes the own account (with the passphrase), or another account: the Stone Administrator only, and with its passphrase too. The pending invitations into each of its Circles are deleted. */
    private ProcessMemberResponse deleteMember(final ProcessMemberRequest request) {
        final ProcessMemberResponse response;

        if (request.getMemberId() != null) {
            // Deleting another account is for the Stone Administrator alone, as
            // its mark never moves it is checked here, before anything is looked up.
            requireStoneAdministrator();
            requirePassphrase(request, "delete another account");

            response = processDeleteAsAdmin(request);
        } else {
            // Deleting self
            if (isStoneAdministrator(member)) {
                throw new IllegalActionException(STONE_ADMINISTRATOR_NOT_DELETABLE);
            }
            // Read again under the lock: a Trustee row which is removed while this waits would be left here, and refer to
            // an account which is gone.
            dao.detach(trustees);
            lockOwnAccountToEndIt();
            rotateAfterLeaving(member, false);
            response = new ProcessMemberResponse(ReturnCode.SUCCESS, theMember(member) + " has been successfully deleted.");
        }

        return response;
    }

    /** Before anything of the end of the own account, which can't be undone: the passphrase of the request may have been changed while this waited. */
    private void lockOwnAccountToEndIt() {
        if (!lockAloneAndRereadMember(member)) {
            throw new AuthenticationException(WRONG_CREDENTIALS);
        }
    }

    /**
     * Deletes a Member, whose Circles rotate their Circle Secret now, as for
     * a Trustee who leaves (RUNTIME.md, "Rotating a Circle Secret"), and lose their pending
     * invitations.
     *
     * @param leaving      The Member who is deleted
     * @param leaveCircles Whether Circles may be left without an Administrator or a Trustee
     * @return The Circles which are left so
     */
    private LeftCircles rotateAfterLeaving(final MemberEntity leaving, final boolean leaveCircles) {
        final List<TrusteeEntity> trustees = lockAndMarkCircles(leaving, leaveCircles);
        // Under the locks of the Circles, and while the Trustee rows are there.
        final LeftCircles left = leaveCircles ? leftCircles(leaving) : new LeftCircles(List.of(), List.of());
        // The Trustee rows go with the account, by the database, in an order of its own: a copy or a move of the same Member
        // holds two of them in the order of their IDs, so they are locked in that order first.
        dao.lockManyTrustees(trustees);
        trustees.forEach(dao::detach);
        dao.delete(leaving);

        return left;
    }

    /**
     * Locks the Circles of a Member who is locked already, checks that the Member is
     * not the last Trustee of any of them, and marks each Circle for a
     * rotation of its Circle Secret now, as for a Trustee who leaves (RUNTIME.md, "Rotating
     * a Circle Secret"), and deletes the pending invitations into it, as the leaving Member
     * may have issued them and knows their tokens. The caller then removes the Trustee
     * rows, or the Member.
     *
     * @param leaving      The Member who leaves all of its Circles
     * @param leaveCircles Whether Circles may be left without an Administrator or a Trustee
     * @return The Trustee rows of the Member
     */
    private List<TrusteeEntity> lockAndMarkCircles(final MemberEntity leaving, final boolean leaveCircles) {
        // The Member is locked, now its Circles in the order of their IDs, before
        // anything changes: the order every change of a Member and its Circles
        // takes. A Circle deleted while this waited for it is passed over.
        final List<TrusteeEntity> trustees = dao.findTrusteesByMember(leaving, EnumSet.allOf(TrustLevel.class));
        // Each is read again once locked, so a change committed meanwhile isn't
        // written back.
        final List<CircleEntity> circles = dao.lockCirclesWhichAreThere(trustees.stream().map(TrusteeEntity::getCircle).toList());
        // Under the locks, the Member is checked again: another Trustee may
        // have left one of its Circles while this waited.
        if (!leaveCircles) {
            checkNotLastTrustee(leaving);
        }
        for (final CircleEntity circle : circles) {
            circle.setRotateCircleKeyDue(Utilities.newDate());
            dao.save(circle);
        }
        // A Member who leaves may have issued invitations into the Circles and knows their tokens: they end with the Member.
        dao.deleteInvitations(circles);
        return trustees;
    }

    /**
     * Locks another account, whose writes can't keep this off, and reads it again, before anything of it is written. It may wait
     * long for the writes under way, with a connection; only the Stone Administrator comes here, with a slot of the count.
     */
    private void lockAloneAndReread(final MemberEntity account) {
        if (!dao.lockMemberAloneIfThere(account.getId(), LockTimeout.turnMillis())) {
            throw new IdentificationException("No such Account exist.");
        }
        dao.refresh(account);
    }

    private ProcessMemberResponse processDeleteAsAdmin(final ProcessMemberRequest request) {
        final MemberEntity found = dao.find(MemberEntity.class, request.getMemberId());

        if (found == null) {
            throw new IdentificationException("No such Account exist.");
        }
        if (Objects.equals(member.getId(), found.getId())) {
            throw new IllegalActionException("It is not permitted to delete yourself.");
        }
        // The Stone Administrator is the requester and is refused as its own
        // target above, so no other Account carries the mark. The own row isn't
        // held: the mark never moves, and that account can't be deleted,
        // invalidated or given another role. So this waits with nothing in hand.
        lockAloneAndReread(found);
        final boolean leaveCircles = Boolean.TRUE.equals(request.getLeaveCircles());
        if (!leaveCircles) {
            checkNotLastTrustee(found);
        }
        final LeftCircles left = rotateAfterLeaving(found, leaveCircles);
        touchedMemberId = found.getExternalId();

        return new ProcessMemberResponse(ReturnCode.SUCCESS, theMember(found) + " has successfully been deleted." + told(left));
    }

    /**
     * With an account its Trustee records go. If it is the last Trustee of a
     * Circle, the last copy of the Circle Secret which can be unwrapped
     * would go with it, and the Circle's data could never be read again. So
     * such Circles are deleted, or get another Trustee, first; the same rule
     * as for leaving a Circle (see {@link ProcessTrusteeManager}).
     */
    private void checkNotLastTrustee(final MemberEntity account) {
        final LeftCircles left = leftCircles(account);
        final List<String> reasons = new ArrayList<>();
        if (!left.unreadable().isEmpty()) {
            reasons.add(theMember(account) + " is the last Member of " + namesOf(left.unreadable())
                    + ", whose data nobody could read again. Delete these Circles or add another Member to them first.");
        }
        if (!left.unmanaged().isEmpty()) {
            reasons.add(theMember(account) + " is the last Administrator of " + namesOf(left.unmanaged())
                    + ", which nobody could manage then. Make another Member an Administrator of these Circles, or delete them, first.");
        }
        if (!reasons.isEmpty()) {
            if (!Objects.equals(account.getId(), member.getId())) {
                reasons.add("With '" + Constants.FIELD_LEAVE_CIRCLES + "' the account is deleted all the same.");
            }
            throw new IllegalActionException(String.join(" ", reasons));
        }
    }

    /**
     * The Circles which the end of an account leaves behind, by name.
     *
     * @param unreadable Those without a Trustee: nobody can unwrap the Circle Secret again
     * @param unmanaged  Those which have Trustees, but no Administrator
     */
    private record LeftCircles(List<String> unreadable, List<String> unmanaged) {
    }

    private LeftCircles leftCircles(final MemberEntity account) {
        final List<String> unreadable = dao.findCircleNamesOfLastTrustee(account);
        // The last Trustee is mostly the last Administrator too: such a Circle is told once, as what is worse.
        final Set<String> told = Set.copyOf(unreadable);

        return new LeftCircles(unreadable, dao.findCircleNamesOfLastAdministrator(account).stream().filter(name -> !told.contains(name)).toList());
    }

    /** What is told of the Circles which were left behind, each kind by itself; nothing if there are none. */
    private static String told(final LeftCircles left) {
        final StringBuilder told = new StringBuilder();
        if (!left.unreadable().isEmpty()) {
            told.append(" Left without a Member, so nobody can read the data again: ").append(namesOf(left.unreadable()))
                    .append(". The Stone Administrator can only delete them.");
        }
        if (!left.unmanaged().isEmpty()) {
            told.append(" Left without an Administrator: ").append(namesOf(left.unmanaged()))
                    .append(". The Stone Administrator can make another Member of each one its Administrator, or delete it.");
        }

        return told.toString();
    }

    /** The first of the Circles by name, and how many more there are. */
    private static String namesOf(final List<String> circles) {
        final int most = Math.min(circles.size(), MAX_NAMED_CIRCLES);
        final StringBuilder names = new StringBuilder("'").append(circles.getFirst()).append('\'');
        int named = 1;
        while ((named < most) && ((names.length() + circles.get(named).length() + 4) <= MAX_NAMES_LENGTH)) {
            names.append(", '").append(circles.get(named)).append('\'');
            named++;
        }

        return (named < circles.size()) ? (names + " and " + (circles.size() - named) + " more") : names.toString();
    }

    /**
     * Whether the account has an invitation pending, which the token belongs
     * to. Two keyed hashes are made and compared in constant time whether the
     * account exists or not, so neither the answer nor the time tells an
     * unknown name from an account without an invitation or a wrong token.
     *
     * @param account The account of the name given, null if there is none
     * @param token   The token given
     * @return True if the invitation is pending, and the token is its token
     */
    private boolean invitationMatches(final MemberEntity account, final byte[] token) {
        final boolean pending = (account != null)
                && Objects.equals(account.getPrivateKey(), INVITATION_MARKER)
                && (account.getInvitationExpire() != null);
        final byte[] given = Crypto.stringToBytes(crypto.hmacWithMasterKey(INVITATION_LABEL, token));
        final byte[] unknown = Crypto.stringToBytes(crypto.hmacWithMasterKey(INVITATION_LABEL, NO_INVITATION_TOKEN));
        final byte[] stored = pending ? Crypto.stringToBytes(account.getSalt()) : unknown;

        return MessageDigest.isEqual(stored, given) && pending;
    }

    /**
     * The account of the name, for a request which isn't authenticated: an
     * account which fails its seal is answered as an account which doesn't
     * exist, so neither the answer nor the time tells that it was changed.
     */
    private MemberEntity findAccountUnauthenticated(final String name) {
        try {
            return dao.findMemberByName(name);
        } catch (RecordIntegrityException _) {
            dao.clear();
            return null;
        }
    }

    /**
     * <p>Chooses a new passphrase for an account with its account recovery
     * code, which replaces the forgotten one; the code is burned, and the
     * answer holds a new one. The request is not authenticated, so it must not
     * tell who has an account, see {@link #openRecovery}.</p>
     *
     * <p>The keys of the account stay, so nothing of its Circles is touched;
     * all its Sessions end, and a lock with them. Nobody who didn't have the
     * code has cost the stone more than the read of one row and two AEAD
     * openings: the passphrase is only derived once the code has opened the
     * wrapper.</p>
     */
    private ProcessMemberResponse processRecovery(final ProcessMemberRequest request) {
        throwIfSystemIsNotReady();
        final byte[] code = request.getCredential();
        final byte[] newPassphrase = request.getNewCredential();
        try {
            final MemberEntity account = findAccountUnauthenticated(nameOf(request.getAccountName()));
            final MemberKeyPair pair = openRecovery(account, code);
            // Only who holds a valid code is counted, before the passphrase is derived and the account is locked, so a
            // flood of wrong codes costs nobody a slot; the slot is held through the derivation, which the code earned.
            enterWrite(account.getId());
            final byte[] recoveryCode = recoverAccount(account, pair, newPassphrase);
            touchedMemberId = account.getExternalId();
            RecoveryAttempts.recovered(account.getExternalId());
            final ProcessMemberResponse response = new ProcessMemberResponse("The account was recovered; log in with the new passphrase.");
            response.setMemberId(account.getExternalId());
            response.setRecoveryKey(recoveryCode);

            return response;
        } finally {
            Arrays.fill(code, (byte) 0);
            Arrays.fill(newPassphrase, (byte) 0);
        }
    }

    /**
     * <p>Accepts an invitation. The request is not authenticated, so it must
     * not tell who has an account: an unknown name, an account without a
     * pending invitation and a wrong token all give the same refusal, after
     * the same work (see {@link #invitationMatches}). Only with the right
     * token is an expired invitation told.</p>
     */
    private ProcessMemberResponse processInvitation(final ProcessMemberRequest request) {
        throwIfSystemIsNotReady();
        final MemberEntity account = findAccountUnauthenticated(nameOf(request.getAccountName()));

        final byte[] token = request.getCredential();
        final byte[] recoveryCode;
        boolean joined = false;
        try {
            if (!invitationMatches(account, token)) {
                throw new AuthenticationException(INVALID_INVITATION);
            }
            // One token is one use: the account is locked and read again, so
            // of many requests with the same token only the first finds the
            // invitation pending; the others, which waited for the lock, are
            // answered as for a used or unknown invitation.
            // Counted once the token matched, as the account whose row is locked next.
            enterWrite(account.getId());
            if (!dao.lockMemberIfThere(account.getId())) {
                throw new AuthenticationException(INVALID_INVITATION);
            }
            dao.refresh(account);
            if (!invitationMatches(account, token)) {
                throw new AuthenticationException(INVALID_INVITATION);
            }
            if (account.getInvitationExpire().isBefore(Utilities.newDate())) {
                throw new AuthenticationException("The invitation has expired.");
            }

            final byte[] newSecret = request.getNewCredential();
            verifyPassphrase(CREDENTIAL, newSecret, account.getName());

            account.setMemberKey(request.getPublicKey());
            applyDisplayName(account, request);
            if ((request.getVault() != null) && !request.getVault().isEmpty()) {
                account.setVault(request.getVault());
            }
            account.setInvitationExpire(null);
            final MemberKeyPair pair = rekeyAndSetPassphrase(account, newSecret);
            // The Member has just chosen the passphrase, so this is when the account recovery code is made.
            recoveryCode = issueRecoveryKeyIfEnabled(account, pair);

            // The room access of the invitation: the Circle Secret is opened
            // with the token, and wrapped to the new Member's keys.
            for (final InvitationEntity grant : dao.findInvitations(account)) {
                if (grant.getKey().getStatus() != Status.ACTIVE) {
                    // The Circle Secret was rotated since the invitation was
                    // issued (RUNTIME.md, "Rotating a Circle Secret"); the
                    // access went with it.
                    dao.delete(grant);
                    continue;
                }
                final TrusteeEntity trustee = new TrusteeEntity();
                trustee.setMember(account);
                trustee.setCircle(grant.getCircle());
                trustee.setKey(grant.getKey());
                trustee.setTrustLevel(grant.getTrustLevel());
                trustee.setCircleKey(wrapCircleKey(account, grant.getCircle(), grant.getKey(), openGrant(token, grant)));
                // The secret which waited with the invitation (E2E.md).
                trustee.setExternalKey(grant.getExternalKey());
                dao.save(trustee);
                dao.delete(grant);
                joined = true;
            }
        } finally {
            Arrays.fill(token, (byte) 0);
            Arrays.fill(request.getNewCredential(), (byte) 0);
        }

        touchedMemberId = account.getExternalId();
        final ProcessMemberResponse response = new ProcessMemberResponse("The invitation was successfully processed for '" + account.getName() + "'."
                + (joined ? "" : " The account is in no Circle yet; ask an Administrator of a Circle to add it."));
        response.setMemberId(account.getExternalId());
        response.setRecoveryKey(recoveryCode);

        return response;
    }

    /**
     * The Stone Administrator is the account which claimed the stone, see
     * {@link #stoneAdministrator()}. A stone is only claimed while it has no
     * account, so there must always be this one: it may neither be deleted
     * nor have its role altered. It is not known by its name, which it chose
     * and may change like any other account, but by the sealed mark of its
     * row.
     */
    private boolean isStoneAdministrator(final MemberEntity entity) {
        final MemberEntity first = stoneAdministrator();
        return (entity != null) && (first != null) && Objects.equals(first.getId(), entity.getId());
    }

    /**
     * <p>Wrapper method to ensure that the member is always presented the
     * same way. The method simply returns the Member and member name.</p>
     *
     * @param member Member Entity to read the name from
     * @return String starting with 'the Member' and then the member name quoted
     */
    private static String theMember(final MemberEntity member) {
        return "The Member '" + member.getName() + "'";
    }
}
