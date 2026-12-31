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
import jakarta.persistence.EntityNotFoundException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.requests.AbstractRequest;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.CircleIdRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.JsonFactories;
import net.haugr.eds.core.StartupBean;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.AuthenticationException;
import net.haugr.eds.core.exceptions.AuthorizationException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IdentificationException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.VerificationException;
import net.haugr.eds.core.jce.EntropyVerifier;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.RecoveryKeys;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.WriteLimit;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.SessionEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.source.RequestFacts;
import net.haugr.eds.core.status.StatusCollector;

/**
 * <p>Common Business Logic, used by the Business Logic classes.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public abstract class AbstractManager<D extends CommonDao, R extends EDSResponse, A extends Authentication> {

    /** Verifies the strength of new secrets, it is immutable and thread-safe. */
    private static final EntropyVerifier ENTROPY_VERIFIER = new EntropyVerifier();
    /** Random source for salts. */
    protected static final SecureRandom RANDOM = new SecureRandom();
    /** Length of the random PBKDF2 salt per Member. */
    private static final int PASSWORD_SALT_BYTES = 16;
    /** The salt of the derivation for an unknown name, which only costs the time. */
    private static final byte[] UNKNOWN_ACCOUNT_SALT = new byte[PASSWORD_SALT_BYTES];

    // Labels and AAD values, which bind each protected value to its purpose
    // (DATA.md). Changing any of them makes existing data unreadable.
    /** HMAC label for the Session lookup checksum. */
    protected static final String SESSION_LOOKUP_LABEL = "eds/session/lookup";
    /** HKDF salt for the Session key. */
    protected static final String SESSION_KEY_SALT = "eds/session";
    /** AAD prefix for the Circle Secret of a Trustee. */
    protected static final String TRUSTEE_AAD = "eds/trustee|";
    /** AAD prefix for the MasterKey outer layer of a Trustee's Circle Secret. */
    protected static final String TRUSTEE_OUTER_AAD = "eds/trustee-outer|";
    /** HMAC label for invitation tokens. */
    protected static final String INVITATION_LABEL = "eds/invitation";
    /** Label (HKDF info and AAD) for the external Circle key. */
    protected static final String EXTERNAL_KEY_LABEL = "eds/circle/external-key|";
    /** HKDF label of the subkey which seals a Trustee's secret (E2E.md). */
    protected static final String TRUSTEE_SECRET_LABEL = "eds/trustee/external-key|";
    /** HKDF salt for subkeys of the Circle Secret. */
    private static final String CIRCLE_SUBKEY_SALT = "eds/circle";
    /** How the log names the Stone Administrator when no row of the stone is it. */
    private static final String STONE_ADMINISTRATOR = "stone_administrator";

    /** The Settings which the request reads: those of the stone, unless {@link #readSettingsFrom} gave others for a while. */
    protected Settings settings;
    /** The Crypto Library, which reads the same Settings. */
    protected Crypto crypto;
    /** The DAO Library. */
    protected final D dao;
    /** List of Trustees. */
    protected List<TrusteeEntity> trustees = new ArrayList<>(0);
    /** The Trustees of {@link #trustees} which the request used, see {@link #findTrustee}. */
    private final List<TrusteeEntity> usedTrustees = new ArrayList<>(1);
    /** The trust level the request was authorized for in its Circles. */
    private TrustLevel authorizedLevel = TrustLevel.ALL;
    /** The Member. */
    protected MemberEntity member = null;
    /** The Member's keys, unlocked by the authentication. */
    protected MemberKeyPair keyPair = null;
    /** The Session of this request, if it came with one. */
    protected SessionEntity session = null;
    /** The count of the attempts at a passphrase, given by the Bean. */
    private AuthAttempts attempts = null;
    /** The limit of the writes in the write path, given by the Bean; a manager which writes needs it, see {@link #enterWrite()}. */
    private WriteLimit writes = null;
    // Asked before large content is loaded.
    private ContentGate contentGate = ContentGate.OPEN;
    /** The slot of this request in the writes, or null if it has none (no transaction, left out, or rolled back already). */
    private WriteLimit.Token writeToken = null;
    /** The account was made by this request (claimStone), and isn't committed yet. */
    private boolean claimed = false;
    /** The account name the request came with, for the delay of its wrong passphrases, or null. */
    private String attemptedAs = null;
    /** How long the answer to this request's wrong passphrase is to wait, in nanoseconds, see {@link #settleDelay}. */
    private long delayNanos = 0;

    /** The answer when another account has a name which looks the same: it can't be told from the answer when it is the same. */
    protected static final String ACCOUNT_LOOKS_LIKE_ONE = "An Account with the requested AccountName exists already, or has a name which looks like it.";
    /** The answer to a new account with a name which another has, before and after the database's own check. */
    protected static final String ACCOUNT_EXISTS = "An Account with the requested AccountName already exist.";

    /** The answer to an account recovery code which can't be used, whatever the reason: no account, none for it, a wrong code. */
    public static final String INVALID_RECOVERY = "The account recovery code is not valid for the account.";

    /** The answer to wrong credentials, and to a locked account, so a lock tells nothing more. */
    public static final String WRONG_CREDENTIALS = "Cannot authenticate the Account from the given Credentials.";

    /** The answer to a Member whose Trustee row was removed or given a lower level while the request ran. */
    public static final String NO_LONGER_PERMITTED = "The requesting Account is no longer permitted to do this in the Circle: "
            + "it was removed from it, or given a lower trust level, meanwhile.";
    /** The answer to an Administrator whose role was taken back, or whose account was deleted, while the request ran. */
    public static final String NO_LONGER_ADMINISTRATOR = "The requesting Account is no longer permitted to do this: it is no longer an Administrator.";
    /** The answer to a request for a Circle the Member is no Trustee of; the clients match the text (BEHAVIOUR.md, "Texts which clients read"). */
    public static final String NOT_ALLOWED = "The current Account is not allowed to perform the given action.";
    /** The answer to a request which only an Administrator (the role ADMIN) may make. */
    public static final String ONLY_AN_ADMINISTRATOR = "Cannot complete this request, as it is only allowed for an administrator.";
    /** The answer to a request which only the Stone Administrator (the first administrator, the one with the mark) may make. */
    public static final String STONE_ADMINISTRATOR_ONLY = "Cannot complete this request, as it is only allowed for the Stone Administrator.";
    /** The refusal of a shared value for a room: only a chamber has one. */
    protected static final String ROOM_HAS_NO_SHARED_VALUE = "A room has no shared value: the kind of a Circle is chosen when it is made.";
    /** The refusal of a shared value which is not the convention's, in a chamber. */
    protected static final String NOT_OF_THE_CONVENTION = "The shared value of a chamber must be of the convention (e2e 1 and a version of 1 or more).";
    /** The answer to a write whose Circle Secret was rotated, from start to end, while it ran. */
    public static final String ROTATED_MEANWHILE = "The Circle Secret was renewed while the request ran; try again.";
    /** The answer to a request whose Member had new keys made while it ran, which can no longer open the Circle Secrets it read. */
    public static final String KEYS_REPLACED_MEANWHILE = "The keys of the account were replaced while the request ran; try again.";

    /**
     * General Constructor.
     *
     * @param settings Settings Instance
     * @param dao      Manager Dao instance
     */
    protected AbstractManager(final Settings settings, final D dao) {
        this.crypto = new Crypto(settings);
        this.settings = settings;
        this.dao = dao;
    }

    /**
     * Makes the manager read its settings from another Settings from now on, the Crypto Library too. For the unlock of
     * a locked stone, whose memory holds settings which were read before the MasterKey was there: what it writes for
     * an account is written with the settings as the rows hold them, which were checked, while the memory of the stone
     * is left as it is until the request has unlocked it. The caller keeps the Settings and the Crypto Library it had,
     * and puts those objects back itself.
     *
     * @param source The Settings to read from
     */
    protected final void readSettingsFrom(final Settings source) {
        this.settings = source;
        this.crypto = new Crypto(source);
    }

    /**
     * <p>The main processing method for the given Service. Takes care of the
     * Business Logic for the request and returns the response.</p>
     *
     * <p>The first step in the method will be to verity the Request Object,
     * to ensure that it has the required information to perform the request
     * and successfully complete it without any strange errors.</p>
     *
     * @param request Request Object to perform
     * @return Response Object with the result of the processing
     * @throws RuntimeException if an unknown error occurred
     */
    public abstract R perform(A request);

    /**
     * <p>All incoming requests must be verified, so it is clear if the given
     * information (data) is sufficient to complete the request, and also to
     * ensure that the requesting party is authenticated and authorized for the
     * given action.</p>
     *
     * <p>If the data is insufficient or if the requesting party cannot be
     * properly authenticated or authorized for the request, an Exception is
     * thrown.</p>
     *
     * @param authentication Request Object to use for the checks
     * @param action         The Action for the permission check
     */
    protected final void verifyRequest(final A authentication, final Permission action) {
        verifyRequest(authentication, action, null);
    }

    /**
     * <p>As {@link #verifyRequest(Authentication, Permission)}, for a request
     * which concerns one Circle only and doesn't carry its ID as a
     * {@link CircleIdRequest}: only the membership of that Circle is loaded,
     * and not every one of the Member.</p>
     *
     * <p>It is only for a request which uses no other membership. The check is
     * a premature one also here: whether the Member is a Trustee of the Circle
     * is decided by {@link #findTrustee(String)}, and the refusal here has the
     * text of the one there, which the clients know.</p>
     *
     * @param authentication Request Object to use for the checks
     * @param action         The Action for the permission check
     * @param onlyCircleId   ID of the only Circle the request concerns, or null
     */
    protected final void verifyRequest(final A authentication, final Permission action, final String onlyCircleId) {
        // As this is the first common logic element for all service requests,
        // it is also the logical place to have a check to see if the system is
        // ready to be used. If not, then an Exception is thrown.
        throwIfSystemIsNotReady();

        // Step 1; Verify if the given data is sufficient to complete the
        //         request. If not sufficient, no need to continue and involve
        //         the DB, so an Exception will be thrown.
        verify(authentication);
        if (authentication.getCredentialType() == CredentialType.RECOVERY) {
            // Only the request which chooses a new passphrase, and the MasterKey request, take the code.
            throw new VerificationException("The account recovery code is only accepted to choose a new passphrase.");
        }

        // Step 2; Authentication. This part is a bit more tricky, since EDS
        //         supports that members can come in either with a username
        //         and password or with a session.
        // If available, let's extract the CircleId, so it can be used to
        // improve accuracy of the checks and reduce the amount of data fetched
        // from the database in preparation to perform these checks.
        final String circleId = authentication instanceof CircleIdRequest request
                ? request.getCircleId()
                : null;
        if (authentication.getCredentialType() == CredentialType.SESSION) {
            // 2.a Session Authentication. The same value (Session Key) is
            //     used to both find the account and authenticate the
            //     account. Hence, a special set of information is checked
            //     as part of this process.
            //       The verification of the Session will result in an
            //     Exception, if the session has expired, cannot be found
            //     or is not valid.
            //       For valid sessions, the MasterKey has been used to
            //     encrypt the SessionKey, before it is being used to unlock
            //     the Member KeyPair. This is to prevent that a copy of the
            //     database may result in unwanted unlocking of the
            //     Account details with just the SessionKey alone.
            verifySession(authentication, circleId);
        } else {
            // 2.b Find the Member by the given credentials, if nothing is
            //     found, then no need to continue. Unless, the account not
            //     found is the Administrator Account, in which case we will
            //     add a new Account with the given Credentials.
            //       Note; if the CircleId is already given, it will be used
            //     as part of the lookup, thus limiting what is being
            //     searched and also allow the checks to end earlier.
            //     However, equally important, this check is a premature
            //     check and will *not* count in the final Business Logic!
            //       The place to check a passphrase is taken first, so a
            //     request which waits for one holds no connection of the database
            //     yet.
            //       The given Credentials must decrypt the Private Key of
            //     the Account, else an Exception is thrown. The account is
            //     read in a transaction of its own, so this request holds no
            //     connection while the passphrase is checked.
            //       The passphrase is checked first, always: nothing keeps
            //     a request from being checked, so the right passphrase is
            //     never refused by the delay of the wrong ones. Only the
            //     answer to a wrong passphrase waits, and after the place is
            //     given back, so a request which waits holds none.
            try (var _ = crypto.passphrasePlace()) {
                verifyAccount(authentication, circleId);
            } finally {
                settleDelay();
            }
        }

        // Step 2c; An account which an administrator made carries the
        //          passphrase the administrator knows, so its Member must
        //          choose their own before anything else is allowed. The
        //          request which does that, and the few which lead to it,
        //          are named by each manager.
        if ((member != null) && member.isMustChangePassphrase() && !allowedBeforeNewPassphrase(authentication)) {
            throw new EDSException(ReturnCode.PASSPHRASE_CHANGE_REQUIRED,
                    "The account has the passphrase which an administrator made it with; choose a new passphrase first.");
        }

        // Step 3; Final check, ensure that the Member is having the correct
        //         level of Access to any Circle - which doesn't necessarily
        //         mean to the requesting Circle, as it requires deeper
        //         checking.
        //           Note; if the CircleId is already given, then it will be
        //         used to also check of the Member is Authorized. Again, this
        //         check is only a premature check and will not count against
        //         the final checks in the Business Logic.
        //           A text which is no ID is not sent to the database, which
        //         can refuse to read it: all are loaded, and none is found.
        final boolean one = (circleId == null) && (onlyCircleId != null) && Constants.ID_PATTERN.matcher(onlyCircleId).matches();
        checkAuthorization(action, one ? onlyCircleId : circleId, (onlyCircleId != null) ? NOT_ALLOWED : notPermitted(action));
    }

    /**
     * <p>Authorizes a request which comes with a download token instead of a
     * Session token or a passphrase (BEHAVIOUR.md, "Sessions and download tokens").
     * The token names the Session it was made with, which must still be there, and
     * the Member of it. No key of the Member is opened: the token carries what opens
     * its one object.</p>
     *
     * @param sessionId The row of the Session which the token was made with
     * @param memberId  External ID of the Member, from the token
     * @param action    The Action for the permission check
     * @throws AuthenticationException if the Session has ended or isn't the Member's
     */
    protected final void verifyGrant(final long sessionId, final String memberId, final Permission action) {
        throwIfSystemIsNotReady();

        final SessionEntity found = dao.find(SessionEntity.class, sessionId);
        if ((found == null) || !Objects.equals(found.getMember().getExternalId(), memberId) || !Utilities.newDate().isBefore(found.getExpire())) {
            throw new AuthenticationException("The Session of the download token has ended.");
        }
        found.getMember().setSessionExpire(found.getExpire());
        session = found;
        checkMemberAccount(found.getMember(), null);
        if (member.isMustChangePassphrase()) {
            throw new EDSException(ReturnCode.PASSPHRASE_CHANGE_REQUIRED,
                    "The account has the passphrase which an administrator made it with; choose a new passphrase first.");
        }
        checkAuthorization(action, null, notPermitted(action));
    }

    /**
     * <p>Whether the request may be performed for a Member who must choose a
     * new passphrase first. Only a login, the change of the passphrase, the
     * reading of the own account and a logout may; a manager which has such a
     * request answers true for it.</p>
     *
     * @param request The request, authenticated
     * @return True if the Member may do it before choosing a new passphrase
     */
    protected boolean allowedBeforeNewPassphrase(final A request) {
        return false;
    }

    /**
     * <p>Checks if the ready flag is set to true in the settings, if not then
     * a {@link EDSException} is thrown. The flag is updated to true via the
     * {@link StartupBean}.</p>
     */
    protected final void throwIfSystemIsNotReady() {
        // A start pauses readiness before installing a key. Sample the key first so a request cannot pair
        // the earlier readiness of a locked stone with the start's as yet unchecked installation.
        if (!MasterKey.getInstance().isUnlocked()) {
            throw settings.isReady() ? new EDSException(ReturnCode.CRYPTO_ERROR, MasterKey.LOCKED) : notReady();
        }
        if (!settings.isReady()) {
            throw notReady();
        }
    }

    private static EDSException notReady() {
        return new EDSException(ReturnCode.DATABASE_ERROR, "The Database is invalid, EDS neither can nor will work correctly until resolved.");
    }

    /**
     * <p>General Verification Method, takes the given Request Object and
     * invokes the validate method on it, to ensure that it is correct.</p>
     *
     * <p>If the given Object is null, or if it contains one or more problems,
     * then an Exception is thrown, as it is not possible for the EDS to
     * complete the request with this Request Object, the thrown Exception will
     * contain all the information needed to correct the problem.</p>
     *
     * @param request Given Request Object to verify
     * @throws VerificationException if the given Object is null or invalid
     */
    protected static void verify(final AbstractRequest request) {
        throwConditionalNullException(request,
                ReturnCode.VERIFICATION_WARNING, "Cannot Process a NULL Object.");

        final Map<String, String> errors = request.validate();
        if (!errors.isEmpty()) {
            final int capacity = errors.size() * 75;
            final StringBuilder builder = new StringBuilder(capacity);

            for (final Map.Entry<String, String> error : errors.entrySet()) {
                builder.append("\nKey: ");
                builder.append(error.getKey());
                builder.append(", Error: ");
                builder.append(error.getValue());
            }

            throw new VerificationException("Request Object contained errors:" + builder);
        }
    }

    /**
     * Verifies that the given Session is valid, and if so, tries to find the
     * Member Account based on the Session information.
     *
     * @param authentication Authentication information with Session
     * @param circleId       Optional Circle ID
     */
    private void verifySession(final A authentication, final String circleId) {
        final byte[] token = authentication.getCredential();
        final String checksum = crypto.hmacWithMasterKey(SESSION_LOOKUP_LABEL, token);
        // A Member may have several Sessions (BEHAVIOUR.md, "Sessions and
        // download tokens"); the token finds the one of this request.
        final SessionEntity sessionEntity = dao.findSessionByChecksum(checksum);
        final MemberEntity memberEntity;

        if (sessionEntity != null) {
            memberEntity = sessionEntity.getMember();
            if (Utilities.newDate().isBefore(sessionEntity.getExpire())) {
                // The expiry of this Session is part of its key and AADs.
                memberEntity.setSessionExpire(sessionEntity.getExpire());
                // No PBKDF2 here: the Session key is derived from the
                // high-entropy token with HKDF (DATA.md, "The keys").
                try {
                    final SecretEDSKey sessionKey = sessionKey(memberEntity, token);
                    keyPair = crypto.openPrivateKeys(sessionKey, sessionKeyAad(memberEntity), sessionOuterAad(memberEntity), memberPublicKeys(memberEntity), sessionEntity.getCrypto());
                } catch (CryptoException e) {
                    throw new AuthenticationException("Cannot authenticate the Account from the given Session.", e);
                }
                session = sessionEntity;
            } else {
                // The row is not removed here: the exception rolls this request back, so a
                // delete would never commit. The sanity run removes expired Sessions.
                throw new AuthenticationException("The Session has expired.");
            }
        } else {
            throw new AuthenticationException("No Session could be found.");
        }

        checkMemberAccount(memberEntity, circleId);
    }

    /**
     * Verifies that the given account is value, and if so, tries to find the
     * Member Account based on the Credential information.
     *
     * @param authentication Authentication Account Name &amp; Credential
     * @param circleId       Optional Circle ID
     */
    private void verifyAccount(final A authentication, final String circleId) {
        final String account = nameOf(authentication.getAccountName());
        final byte[] credential = authentication.getCredential();
        attemptedAs = account;
        if (attempts == null) {
            // Without the Bean's transactions of their own, as before;
            // checkPassphrase refuses it.
            verifyAccountHere(account, credential, circleId, authentication);
            return;
        }

        // The account is read in a transaction of its own, and the
        // passphrase checked (PBKDF2) before this request's transaction reads
        // anything: so it holds no connection of the database meanwhile.
        // The answers stay as they were.
        final AuthAttempts.Account found;
        try {
            found = attempts.findAccount(account, circleId);
        } catch (RecordIntegrityException _) {
            // The account was changed in the database: answered as a wrong passphrase, after the same work, so
            // neither the answer nor the time tells who is not authenticated.
            throw sealFailed(credential);
        }
        if (found.stoneHasAccounts()) {
            // A claim is committed: its code ends (a claim rolled back isn't seen here).
            ClaimCode.getInstance().consume();
        }
        if (found.byName() == null) {
            if (found.stoneHasAccounts()) {
                throw unknownAccount(credential, found.costly());
            }
            // A stone's first account, claimed in this transaction.
            verifyAccountHere(account, credential, circleId, authentication);
            return;
        }
        // An account which is no Trustee of the Circle is told so only once its passphrase is proven: the answer and
        // the work are those of a wrong passphrase, as for a name which is unknown.
        final MemberEntity checked = (found.member() != null) ? found.member() : found.byName();
        // The highest count came with the account, so the pad of a refusal reads nothing in this transaction.
        final MemberKeyPair opened = checkPassphrase(checked, credential, WRONG_CREDENTIALS, found::costly);
        activeNow(found.byName());
        try {
            if (found.member() == null) {
                checkMemberAccount(found.byName(), circleId);
            }
            keyPair = keysNow(checked, opened, credential);
        } catch (RecordIntegrityException _) {
            throw sealFailed(credential);
        }
    }

    /**
     * An account which fails its seal while the caller is not yet
     * authenticated is answered as a wrong passphrase, so the answer says
     * nothing of the account. The context is cleared: it holds the account of
     * the load which failed, and a second look at it wouldn't check it.
     */
    private AuthenticationException sealFailed(final byte[] credential) {
        dao.clear();
        return unknownAccount(credential);
    }

    /**
     * Reads the account again, now in this request's transaction, as its
     * member. A new passphrase meanwhile gives the account new keys: then the
     * passphrase is checked again.
     */
    private MemberKeyPair keysNow(final MemberEntity checked, final MemberKeyPair opened, final byte[] credential) {
        final MemberEntity current = dao.find(MemberEntity.class, checked.getId());
        if (current == null) {
            throw new AuthenticationException(WRONG_CREDENTIALS);
        }
        member = current;
        return sameKeys(checked, current) ? opened : checkPassphrase(current, credential, WRONG_CREDENTIALS);
    }

    /**
     * <p>Whether the request may claim a stone without accounts, which makes its account the Stone Administrator. Only the
     * login may (and the MasterKey request, which claims by itself): the claim chooses the first passphrase, so it is when
     * the account recovery code of the Stone Administrator is made, and only these answers carry it. Every other request
     * with an unknown name is answered as a wrong passphrase.</p>
     *
     * @param request The request, with a passphrase
     * @return True if it may claim
     */
    protected boolean mayClaimTheStone(final A request) {
        return false;
    }

    /** The account read and its passphrase checked in this request's transaction; a stone without accounts claimed, if the request may. */
    private void verifyAccountHere(final String account, final byte[] credential, final String circleId, final A authentication) {
        try {
            MemberEntity memberEntity = dao.findMemberByName(account);
            if (memberEntity == null) {
                if (!mayClaimTheStone(authentication)) {
                    throw unclaimedStone(credential);
                }
                memberEntity = claimStone(account, credential, authentication.getClaimCode());
            }
            checkMemberAccount(memberEntity, circleId);
            checkCredentials(member, credential);
        } catch (RecordIntegrityException _) {
            throw sealFailed(credential);
        }
    }

    /**
     * Locks the account and reads it again, before anything of it is written.
     * A save writes the changed columns only, but the seal is made from the
     * whole account, so a change which was made from the account as it was
     * read, and which waited behind another change of it, would leave a seal
     * which fails: it would be made with the old salt and keys of a passphrase
     * which was changed meanwhile, or with the old role. The account is locked
     * first, as the Member comes before the Circles in the order of the locks.
     *
     * @param account The account which is about to be changed
     * @return Whether it still has the keys its passphrase opens, as they were when it was read
     * @throws IdentificationException If it was deleted meanwhile
     */
    protected final boolean lockAndRereadMember(final MemberEntity account) {
        return lockWithAndReread(account, dao::lockMemberIfThere);
    }

    /**
     * As {@link #lockAndRereadMember}, but alone in the queue of the account (see {@link CommonDao#lockMemberAloneIfThere}):
     * for the end of the own account, which can't be undone.
     *
     * @param account The own account, whose queue the request hasn't passed
     * @return Whether it still has the keys its passphrase opens, as they were when it was read
     * @throws IdentificationException If it was deleted meanwhile
     */
    protected final boolean lockAloneAndRereadMember(final MemberEntity account) {
        return lockWithAndReread(account, id -> dao.lockMemberAloneIfThere(id, LockTimeout.millis()));
    }

    private boolean lockWithAndReread(final MemberEntity account, final LongPredicate locked) {
        final MemberEntity read = new MemberEntity();
        read.setSalt(account.getSalt());
        read.setPbeAlgorithm(account.getPbeAlgorithm());
        read.setPbeIterations(account.getPbeIterations());
        read.setKeyAlgorithm(account.getKeyAlgorithm());
        read.setMemberKey(account.getMemberKey());
        read.setPublicKey(account.getPublicKey());
        if (!locked.test(account.getId())) {
            throw new IdentificationException("No such Account exist.");
        }
        dao.refresh(account);
        return sameKeysOfThePassphrase(read, account);
    }

    /**
     * Whether the keys which a passphrase opens are those it was checked
     * against: the salt, the algorithms and the stone's own keys. A new
     * passphrase has a new salt, and new keys have a new public key. The salt
     * is compared as it is, not as it is sealed, and the sealed private keys
     * aren't compared: the replacement of the MasterKey seals both anew, which
     * doesn't make the passphrase wrong. The public
     * key of a client isn't one of them, as the passphrase doesn't open it, so
     * a client registering it meanwhile doesn't make the passphrase wrong. The
     * credential is overwritten once the request is verified, so it can't be
     * checked again here, as {@link #keysNow} does: a change of the keys is
     * refused.
     */
    private boolean sameKeysOfThePassphrase(final MemberEntity read, final MemberEntity current) {
        return (read.getPbeAlgorithm() == current.getPbeAlgorithm())
                && Objects.equals(read.getPbeIterations(), current.getPbeIterations())
                && (read.getKeyAlgorithm() == current.getKeyAlgorithm())
                && Objects.equals(read.getPublicKey(), current.getPublicKey())
                && sameValue(memberSaltAad(current), read.getSalt(), current.getSalt());
    }

    /** Whether two values are the same under the seal of the MasterKey, which each replacement of the MasterKey makes anew. */
    private boolean sameValue(final String aad, final String read, final String current) {
        boolean same = Objects.equals(read, current);
        if (!same && (read != null) && (current != null)) {
            try {
                same = Objects.equals(stampOf(aad, read), stampOf(aad, current));
            } catch (CryptoException _) {
                // One of them doesn't open, so they are not the same: the salt of an invitation, say, is a keyed hash and no sealed value.
                same = false;
            }
        }

        return same;
    }

    /** Whether the account read before still has the keys its passphrase was checked against. */
    private boolean sameKeys(final MemberEntity read, final MemberEntity current) {
        return sameKeysOfThePassphrase(read, current) && Objects.equals(read.getMemberKey(), current.getMemberKey());
    }

    /**
     * <p>A stone has no account to begin with, and so no name and no
     * passphrase which someone could have left as they were: the first who
     * comes to a stone without accounts becomes its Stone Administrator,
     * under the name and with the passphrase given. Once there is an
     * account, an unknown name is an unknown name, whatever it is.</p>
     *
     * <p>Two who come first at the same moment must not both become it, so
     * they are let in one at a time: the row of the version is locked until
     * the transaction of the first has ended.</p>
     *
     * <p>Not by everyone: the stone's claim code (see {@link ClaimCode}) is
     * needed, so someone who reaches a new stone before its owner can't take
     * it. A request without the right code is answered as a login of an
     * unknown account, so nothing tells that the stone has no accounts. The
     * code is checked before the lock is taken, so a wrong one takes no
     * place in the queue of the claims.</p>
     *
     * @param accountName The name given, which is not the name of an account
     * @param credential  The passphrase given
     * @param claimCode   The claim code given, or null
     * @return The new Stone Administrator
     * @throws AuthenticationException if the stone has an account already, or the claim code isn't right
     */
    protected final MemberEntity claimStone(final String accountName, final byte[] credential, final String claimCode) {
        if (!ClaimCode.getInstance().permits(claimCode)) {
            throw unclaimedStone(credential);
        }
        // Once the stone has an account, it keeps one (its Stone
        // Administrator can't be deleted): an unknown name then takes no
        // lock, so many of them aren't checked one at a time.
        if (dao.countMembers() != 0) {
            ClaimCode.getInstance().consume();
            throw unclaimedStone(credential);
        }
        // The first account's name follows the rule of every account name; only who has the code learns of it.
        if (!AbstractRequest.isValidAccountName(accountName)) {
            throw new VerificationException("The account name is not valid. " + AbstractRequest.ACCOUNT_NAME_NOT_PLAIN);
        }
        dao.lockForTheFirstAccount();
        if (dao.countMembers() != 0) {
            ClaimCode.getInstance().consume();
            throw unclaimedStone(credential);
        }
        // A stone which has Circles has had accounts: someone took them out of the database, and a claim would give
        // the stone to whoever has the code (the Circles stay unreadable, their keys were wrapped for the accounts).
        if (dao.countCircles() != 0) {
            throw unclaimedStone(credential);
        }

        // The code stays until the stone is seen to have an account (the other places which call ClaimCode.consume): a
        // claim whose transaction is rolled back leaves it for the next. The lock lets no
        // other claim in meanwhile, and one after the commit finds the account.
        final MemberEntity created = newAccount(accountName, MemberRole.ADMIN, credential, true);
        claimed = true;
        return created;
    }

    /**
     * An unknown name is answered as a wrong passphrase, and after the same
     * work: the passphrase's key is derived as for a new account, with a
     * fixed salt, and thrown away. So the answer doesn't tell whether an
     * account of the name exists, nor does the time of the derivation. What
     * differs is the work of the database, by milliseconds, and by one more
     * transaction where the lock of failed logins is on ({@code SECURITY.md},
     * "Guessing through the API"). The derivation takes a place of the
     * {@code PassphraseLimit} as any other.
     *
     * @param credential The passphrase given
     * @return The refusal
     */
    private AuthenticationException unknownAccount(final byte[] credential) {
        return unknownAccount(credential, dao.findMemberOfHighestPasswordCost());
    }

    /**
     * The refusal of a request which reached a stone without accounts, and
     * wasn't let claim it: answered as an unknown account, after the same
     * work, but not counted in the delay of the wrong passphrases. A stone
     * without accounts has no name which is one, so the delay has nothing to
     * hide, and the claim code is a random 128-bit secret, so a wait slows
     * no guess. The wait would be done in this request's transaction, which
     * has read the accounts and, once it has taken the first account's lock,
     * holds it: those who claim would wait for each other.
     *
     * @param credential The passphrase given
     * @return The refusal
     */
    private AuthenticationException unclaimedStone(final byte[] credential) {
        spendThePassphraseCost(credential, dao.findMemberOfHighestPasswordCost());
        return new AuthenticationException(WRONG_CREDENTIALS);
    }

    private AuthenticationException unknownAccount(final byte[] credential, final MemberEntity costly) {
        spendThePassphraseCost(credential, costly);
        // The same delay as a wrong passphrase of a name which is an account, after the same work.
        failedAttempt(attemptedAs);
        return new AuthenticationException(WRONG_CREDENTIALS);
    }

    /**
     * Does the work of checking a passphrase against an account which has
     * none to check it against, so the derivation of a refusal takes as long
     * as that of a wrong passphrase of an account which exists. The work of
     * the database is not made equal ({@code SECURITY.md}, "Guessing through
     * the API").
     *
     * @param credential The passphrase given, or null
     */
    protected final void spendThePassphraseCost(final byte[] credential) {
        spendThePassphraseCost(credential, dao.findMemberOfHighestPasswordCost());
    }

    /**
     * As {@link #spendThePassphraseCost(byte[])}, with the account which
     * has been read for its cost already. An account keeps the algorithm and
     * iterations it was made with (a new passphrase gets the current
     * ones), so the work of an unknown name is that of the account which
     * costs most, and not the setting of now; a refusal of a known account is
     * padded to the same ({@code padToTheCostliest}): a change of the setting
     * then leaves no difference between a name which is an account (or an
     * invitation) and one which is not.
     * The account is the one of the highest verified cost: a row which fails
     * its seal or holds a value out of its bounds is not looked at. On a stone
     * without accounts, or without a whole one, the setting is used.
     *
     * @param credential The passphrase given, or null
     * @param costly     The account with the highest verified cost, or null if there is none
     */
    protected final void spendThePassphraseCost(final byte[] credential, final MemberEntity costly) {
        final KeyAlgorithm algorithm = (costly != null) ? costly.getPbeAlgorithm() : settings.getPasswordAlgorithm();
        final int iterations = (costly != null) ? costly.getPbeIterations() : settings.getPasswordIterations();
        crypto.generatePasswordKey(algorithm, (credential != null) ? credential : new byte[0], UNKNOWN_ACCOUNT_SALT, iterations);
    }

    /**
     * Makes the work of a refusal of a known account the work of one of an unknown name: after the derivation at the
     * account's own count, one more with a fixed salt and the passphrase given, for what is missing to the highest
     * verified count, thrown away. The sum of the iterations is that count for every name, whatever count the account
     * was made with, and a right passphrase is not padded.
     *
     * @param entity     The account which was checked
     * @param credential The passphrase given
     * @param costly     The account with the highest verified cost, or null if there is none
     */
    private void padToTheCostliest(final MemberEntity entity, final byte[] credential, final MemberEntity costly) {
        final int missing = (costly != null) ? (costly.getPbeIterations() - entity.getPbeIterations()) : 0;
        if (missing > 0) {
            crypto.generatePasswordKey(entity.getPbeAlgorithm(), credential, UNKNOWN_ACCOUNT_SALT, missing);
        }
    }

    /**
     * The Stone Administrator of the stone: the account which claimed it,
     * marked so in its sealed row. Others may be given the role; this one
     * can't lose it, can't be deleted, and is the one who may give the
     * MasterKey. It is known by its mark, not by a name nor by the order of
     * the rows.
     *
     * @return The Stone Administrator, or null on a stone without accounts
     * @throws RecordIntegrityException if the stone has accounts and none of them is the Stone Administrator, who
     *                                  can't be deleted through the stone, or if it isn't an Administrator
     */
    protected final MemberEntity stoneAdministrator() {
        final MemberEntity first = dao.findStoneAdministrator();
        if ((first == null) && (dao.countMembers() != 0)) {
            // It can't be deleted through the stone: someone took it out of the database, and the stone stops.
            RowSealAlarm.failed(MemberEntity.TABLE, STONE_ADMINISTRATOR);
            throw new RecordIntegrityException();
        }
        if ((first != null) && (first.getMemberRole() != MemberRole.ADMIN)) {
            // Its role can't change through the stone: this is a change in the database, and the stone stops.
            RowSealAlarm.failed(MemberEntity.TABLE, first.getExternalId());
            throw new RecordIntegrityException();
        }
        return first;
    }

    /**
     * Checks if the given Member Account is an Administrator, or if the
     * optional Circle ID is present, it checks the relation between the given
     * Member Entity and the Circle ID. If no relation exist, then the dao used
     * will throw a {@code EDSException} with an Identification warning.
     *
     * @param memberEntity MemberEntity to check
     * @param circleId     Optional Circle ID to verify relation with
     */
    private void checkMemberAccount(final MemberEntity memberEntity, final String circleId) {
        activeNow(memberEntity);
        if ((circleId == null) || (memberEntity.getMemberRole() == MemberRole.ADMIN)) {
            member = memberEntity;
        } else {
            member = dao.findMemberByNameAndCircleId(memberEntity.getName(), circleId);
        }
    }

    /**
     * For the status of the stone: how many accounts are active, not which. The account of a request which is counted when it is
     * answered is counted then, with it.
     */
    private static void activeNow(final MemberEntity account) {
        final RequestFacts facts = RequestFacts.current();
        facts.member(account.getId());
        if (!facts.isCountedWithItsAnswer()) {
            StatusCollector.getInstance().active(account.getId());
        }
    }

    /**
     * Whether this request made the stone's first account, which is not
     * committed yet.
     *
     * @return True if the account of the request was claimed by it
     */
    protected final boolean claimedByThisRequest() {
        return claimed;
    }

    protected final MemberEntity createNewAccount(final String accountName, final MemberRole role, final byte[] credential) {
        return newAccount(accountName, role, credential, false);
    }

    /**
     * Makes and writes a new account; the Stone Administrator only by the claim of the stone, as it is
     * marked before it is written and the mark never changes.
     */
    private MemberEntity newAccount(final String accountName, final MemberRole role, final byte[] credential, final boolean stoneAdministrator) {
        // A name whose folded forms don't fit the columns is refused before anything is written (a claim has not been through the request).
        identityNameOf(accountName);
        verifyPassphrase("Credential", credential, accountName);

        final MemberEntity account = new MemberEntity();
        if (stoneAdministrator) {
            // The Stone Administrator may hold the name admin as it is, never a name which only looks like it.
            ProcessMemberManager.checkNotReserved(accountName, true);
            account.markStoneAdministrator();
        }
        account.setName(accountName);
        // Every account has a display name: its own name, until the person chooses one.
        account.setDisplayName(accountName);
        account.setMemberRole(role);
        rekeyAndSetPassphrase(account, credential);

        return account;
    }

    /**
     * Verifies that a new passphrase of an account, chosen by the caller, is
     * strong enough, see {@link EntropyVerifier}, by the bars of the stone:
     * the settings {@code eds.passphrase.min.length} and
     * {@code eds.passphrase.min.entropy.bits}. It must only be invoked for
     * new passphrases, not for existing ones used to unlock something, as
     * these may have been set under a lower bar. A code point which is not
     * assigned is refused, see {@link Crypto#hasUnassignedCharacter}.
     *
     * @param name       Name of the secret, used in the error message
     * @param passphrase The new passphrase to verify
     * @param context    Terms an attacker can guess, such as the account name
     * @throws VerificationException if the passphrase is too weak, or may not open the account for ever
     */
    protected final void verifyPassphrase(final String name, final byte[] passphrase, final String... context) {
        final int minLength = settings.getPassphraseMinLength();
        final int minBits = settings.getPassphraseMinEntropyBits();
        final EntropyVerifier.Result result = ENTROPY_VERIFIER.verify(passphrase, minLength, minBits, context);

        if (!result.isAcceptable()) {
            throw new VerificationException("The " + name + " is too weak. Use at least " + minLength + " characters, " + EntropyVerifier.MINIMUM_DISTINCT + " of them different,"
                    + " and an estimated entropy of " + minBits + " bits; longer is better, and several random words work well.");
        }
        if (Crypto.hasUnassignedCharacter(passphrase)) {
            throw new VerificationException("The " + name + " has a character which this stone's version of Unicode doesn't know. A later version could read it otherwise,"
                    + " and the passphrase would no longer open the account; choose another character.");
        }
    }

    /**
     * Verifies a secret which a machine makes, the MasterKey source, which
     * keeps the 128 bit bar of {@link EntropyVerifier}.
     *
     * @param name   Name of the secret, used in the error message
     * @param secret The new secret to verify
     * @throws VerificationException if the secret is too weak
     */
    protected static void verifyEntropy(final String name, final byte[] secret) {
        if (!ENTROPY_VERIFIER.verifyMasterKeySource(secret).isAcceptable()) {
            // The bar is 15 characters and the estimated entropy (128 bits);
            // 20 random characters of all classes give about 131 bits.
            throw new VerificationException("The " + name + " is too weak. Use at least " + EntropyVerifier.MINIMUM_LENGTH
                    + " characters and an estimated entropy of " + (int) EntropyVerifier.MINIMUM_ENTROPY_BITS
                    + " bits; random characters of all kinds or at least 16 random bytes from a CSPRNG work well.");
        }
    }

    /**
     * <p>Sets a passphrase for the Member, and gives the Member a new key
     * pair with it: a new account, an invitation accepted, the keys of an
     * account which is invalidated, a rotation of the keys, and the first
     * passphrase the Member chooses for an account an administrator made. If the Asymmetric
     * key is used for anything, then it must also be updated in all places it
     * is being used. Otherwise, the action of invoking this request will
     * result in an invalidated account. A later passphrase which only replaces
     * another keeps the keys, see {@link #changePassphrase}.</p>
     *
     * <p>The private keys are double wrapped (DATA.md, "Stored values of a Member"): inside
     * with the PBKDF2 password key, outside with the MasterKey. Any Session ends,
     * as its copy of the keys belongs to the old keys. So does the account
     * recovery code, which holds the old keys: the Member gets a new one by the
     * caller, if there is to be one.</p>
     *
     * @param member   The Member to update the Keys &amp; Password for
     * @param password The new Password
     * @return The new Member Keys
     */
    protected final MemberKeyPair rekeyAndSetPassphrase(final MemberEntity member, final byte[] password) {
        if (member.getExternalId() == null) {
            // The external Id is part of the AAD, so it must be known before
            // the keys are encrypted.
            member.setExternalId(UUID.randomUUID().toString());
        }
        final KeyAlgorithm keyAlgorithm = settings.getAsymmetricAlgorithm();
        member.setKeyAlgorithm(keyAlgorithm);
        final PreparedPassphrase prepared = preparePassphrase(password);
        final MemberKeyPair pair = MemberKeyPair.generate(keyAlgorithm);

        member.setPublicKey(pair.getPublic().armored());
        // The wrapper of the account recovery code holds the old keys.
        member.setRecoveryKey(null);
        member.setRecoveryIssued(null);
        sealWithPassphrase(member, prepared, pair);
        final boolean existing = member.getId() != null;
        if (existing) {
            dao.save(member);
            // A new passphrase ends a lock: the attempts were at the
            // old one, e.g. at the name of an invitation before it was
            // accepted.
            dao.clearFailedLogins(member.getId());
        } else {
            // A new account is written at once: a name which another request took
            // at the same moment (the database holds account names unique, ignoring
            // case) is answered as the check of the name answers it.
            dao.saveChecked(member, () -> new EDSException(ReturnCode.IDENTIFICATION_WARNING, ACCOUNT_EXISTS), null);
        }

        return pair;
    }

    /**
     * <p>Replaces the passphrase of the Member and keeps the key pair (but
     * not at the first choice of an account an administrator made, which
     * gives new keys, see {@link #rekeyAndSetPassphrase}): a new
     * salt and the same private keys wrapped under the new passphrase. The
     * public key stays, so the Circle Secrets which are wrapped to it still
     * open (SECURITY.md, "A passphrase is the Member's alone"). Any Session
     * ends, as its copy of the keys was sealed against the old salt. The
     * account recovery code is the caller's: a change by the Member replaces
     * it (see {@link #replaceRecoveryKey}), a recovery burns it.</p>
     *
     * @param member   The Member, whose keys are opened
     * @param pair     The Member's keys, as the old passphrase opened them
     * @param password The new Password
     */
    protected final void changePassphrase(final MemberEntity member, final MemberKeyPair pair, final byte[] password) {
        applyPassphrase(member, preparePassphrase(password), pair);
    }

    /** What a new passphrase is turned into before the account is locked, as it takes long: the salt and the key. */
    protected record PreparedPassphrase(byte[] salt, SecretEDSKey key, KeyAlgorithm algorithm, int iterations) {
        // A holder of what PBKDF2 made.

        @Override
        public boolean equals(final Object other) {
            return (other instanceof PreparedPassphrase(final byte[] otherSalt, final SecretEDSKey otherKey, final KeyAlgorithm otherAlgorithm, final int otherIterations))
                    && Arrays.equals(salt, otherSalt)
                    && Objects.equals(key, otherKey)
                    && (algorithm == otherAlgorithm)
                    && (iterations == otherIterations);
        }

        @Override
        public int hashCode() {
            return Objects.hash(Arrays.hashCode(salt), key, algorithm, iterations);
        }

        /** The key is left out, so it never reaches a log. */
        @Override
        public String toString() {
            return "PreparedPassphrase[salt=" + Arrays.toString(salt) + ", algorithm=" + algorithm + ", iterations=" + iterations + ']';
        }
    }

    /**
     * Turns a new passphrase into its key, with a new salt and the current
     * settings. A derivation takes a place of the {@code PassphraseLimit} as
     * any other.
     *
     * @param password The new passphrase
     * @return The salt and the key
     */
    protected final PreparedPassphrase preparePassphrase(final byte[] password) {
        final KeyAlgorithm pbeAlgorithm = settings.getPasswordAlgorithm();
        // A new passphrase gets the current iterations; they stay with the
        // account, and are used at each login.
        final int iterations = settings.getPasswordIterations();
        final byte[] salt = new byte[PASSWORD_SALT_BYTES];
        RANDOM.nextBytes(salt);

        return new PreparedPassphrase(salt, crypto.generatePasswordKey(pbeAlgorithm, password, salt, iterations), pbeAlgorithm, iterations);
    }

    /**
     * Writes the prepared passphrase to the Member, with the same keys under
     * it, and ends the Sessions and a lock of the account. The account is
     * locked and read again by the caller.
     *
     * @param member   The Member
     * @param prepared The new passphrase's salt and key
     * @param pair     The Member's keys
     */
    protected final void applyPassphrase(final MemberEntity member, final PreparedPassphrase prepared, final MemberKeyPair pair) {
        sealWithPassphrase(member, prepared, pair);
        dao.save(member);
        dao.clearFailedLogins(member.getId());
    }

    private void sealWithPassphrase(final MemberEntity member, final PreparedPassphrase prepared, final MemberKeyPair pair) {
        member.setPbeAlgorithm(prepared.algorithm());
        member.setPbeIterations(prepared.iterations());
        member.setSalt(crypto.sealWithMasterKey(memberSaltAad(member), prepared.salt()));
        member.setPrivateKey(crypto.protectPrivateKeys(prepared.key(), memberKeyAad(member), memberOuterAad(member), pair));
        // A new passphrase ends every Session of the Member: the copy of the
        // keys in a Session is bound to the salt it was made against.
        dao.removeSessions(member);
        session = null;
    }

    /**
     * Makes a new account recovery code for the Member, if the stone has the
     * codes on: the private keys are sealed with it, and the wrapper replaces
     * the one the Member has, so the code before it ends at once. The caller
     * gives the code to the Member, once, and clears it.
     *
     * @param account The Member
     * @param pair    The Member's keys, which belong to the public key of the account
     * @return The account recovery code, or null if the stone has the codes off
     */
    protected final byte[] issueRecoveryKeyIfEnabled(final MemberEntity account, final MemberKeyPair pair) {
        return settings.hasRecovery() ? issueRecoveryKey(account, pair) : null;
    }

    /**
     * Ends the account recovery code of the Member, and makes a new one if
     * the stone has the codes on; with them off, the account has none
     * afterwards (the one before isn't kept dormant). For a change of the
     * passphrase: a code never outlives the passphrase it was given with.
     *
     * @param account The Member, who has a code
     * @param pair    The Member's keys
     * @return The new account recovery code, or null if the stone has the codes off
     */
    protected final byte[] replaceRecoveryKey(final MemberEntity account, final MemberKeyPair pair) {
        final boolean enabled = settings.hasRecovery();
        if (!enabled) {
            account.setRecoveryKey(null);
            account.setRecoveryIssued(null);
            dao.save(account);
        }

        return enabled ? issueRecoveryKey(account, pair) : null;
    }

    /**
     * Makes a new account recovery code for the Member, see
     * {@link #issueRecoveryKeyIfEnabled}.
     *
     * @param account The Member
     * @param pair    The Member's keys
     * @return The account recovery code
     */
    protected final byte[] issueRecoveryKey(final MemberEntity account, final MemberKeyPair pair) {
        final byte[] code = RecoveryKeys.newCode();
        account.setRecoveryKey(new RecoveryKeys(crypto).seal(code, account.getExternalId(), account.getKeyAlgorithm(), account.getPublicKey(), pair));
        account.setRecoveryIssued(Utilities.newDate());
        dao.save(account);

        return code;
    }

    /**
     * <p>Opens the account recovery wrapper of an account with the code. The
     * request is not authenticated, so it must not tell who has an account:
     * an unknown name, an account without a code, an invitation which is
     * pending, a stone with the codes off and a wrong code all give the same
     * refusal after the same work, which is two layers of AEAD of the size of
     * a real wrapper.</p>
     *
     * <p>Nothing is counted against the account: the code has 256 bits, so
     * guessing it is out of reach, and a count would let anyone who knows the
     * name keep the owner from their only way back.</p>
     *
     * @param account The account of the name given, null if there is none
     * @param code    The code given
     * @return The keys of the account
     * @throws AuthenticationException with {@link #INVALID_RECOVERY}, for any reason
     */
    protected final MemberKeyPair openRecovery(final MemberEntity account, final byte[] code) {
        final boolean usable = settings.hasRecovery()
                && (account != null)
                && (account.getRecoveryKey() != null)
                && !Objects.equals(account.getPrivateKey(), ProcessMemberManager.INVITATION_MARKER);
        final RecoveryKeys keys = new RecoveryKeys(crypto);
        try {
            return usable
                    ? keys.open(code, account.getExternalId(), account.getKeyAlgorithm(), account.getPublicKey(), account.getRecoveryKey())
                    : keys.openNothing(code);
        } catch (CryptoException _) {
            RecoveryAttempts.refused();
            throw new AuthenticationException(INVALID_RECOVERY);
        }
    }

    /**
     * <p>Gives the account a new passphrase for the account recovery code, and
     * burns the code: it makes a new one. The keys stay, so no Circle, Trustee
     * or rotation is touched. All Sessions of the Member end, and a lock of the
     * account with them.</p>
     *
     * <p>The new passphrase is checked, and its key derived, after the code
     * was verified and before the account is locked, so nobody who has not the
     * code costs the stone a PBKDF2, and a weak passphrase burns nothing. The
     * code is checked once more under the lock, against the wrapper as it was
     * opened, so a recovery or a new code which came first ends this one.</p>
     *
     * @param account       The account, as it was read when the code was opened
     * @param pair          The keys the code opened
     * @param newPassphrase The new passphrase
     * @return The new account recovery code, to give the Member once
     * @throws AuthenticationException with {@link #INVALID_RECOVERY}, if the code was ended meanwhile
     */
    protected final byte[] recoverAccount(final MemberEntity account, final MemberKeyPair pair, final byte[] newPassphrase) {
        verifyPassphrase("Credential", newPassphrase, account.getName());

        return finishRecovery(account, pair, preparePassphrase(newPassphrase));
    }

    /** The recovery under the lock of the account; the passphrase was prepared before the lock, as it takes long. */
    private byte[] finishRecovery(final MemberEntity account, final MemberKeyPair pair, final PreparedPassphrase prepared) {
        lockAndConfirmUnchanged(account, account.getRecoveryKey(), account.getPublicKey());
        applyPassphrase(account, prepared, pair);
        // The Member has chosen their own passphrase.
        account.setMustChangePassphrase(false);

        return issueRecoveryKey(account, pair);
    }

    /** Locks the account and reads it again, and refuses if its recovery wrapper or keys are no longer those which were opened. */
    private void lockAndConfirmUnchanged(final MemberEntity account, final String openedWrapper, final String openedKeys) {
        if (!dao.lockMemberIfThere(account.getId())) {
            RecoveryAttempts.refused();
            throw new AuthenticationException(INVALID_RECOVERY);
        }
        dao.refresh(account);
        if (!sameValue(RecoveryKeys.outerAad(account.getExternalId(), account.getKeyAlgorithm()), openedWrapper, account.getRecoveryKey())
                || !Objects.equals(openedKeys, account.getPublicKey())) {
            RecoveryAttempts.refused();
            throw new AuthenticationException(INVALID_RECOVERY);
        }
    }

    /**
     * Opens the Member's private keys with the given passphrase.
     *
     * @param entity     The Member
     * @param credential The passphrase
     * @return The Member's keys
     * @throws CryptoException if the passphrase is wrong
     */
    protected final MemberKeyPair openMemberKeys(final MemberEntity entity, final byte[] credential) {
        final SecretEDSKey key = generateMemberKey(entity, credential);
        return crypto.openPrivateKeys(key, memberKeyAad(entity), memberOuterAad(entity), memberPublicKeys(entity), entity.getPrivateKey());
    }

    protected static MemberKeyPair.Public memberPublicKeys(final MemberEntity entity) {
        return MemberKeyPair.Public.fromArmored(entity.getKeyAlgorithm(), entity.getPublicKey());
    }

    /**
     * Derives the Session key from the Session token (DATA.md, "Sessions"), bound
     * to the Member and the expiry of the Session.
     *
     * @param entity The Member, with the Session expiry set
     * @param token  The Session token
     * @return Session key
     */
    protected static SecretEDSKey sessionKey(final MemberEntity entity, final byte[] token) {
        final String info = "eds/session|" + entity.getExternalId() + '|' + sessionExpiry(entity);
        return Crypto.deriveKey(token, Crypto.stringToBytes(SESSION_KEY_SALT), Crypto.stringToBytes(info));
    }

    private static long sessionExpiry(final MemberEntity entity) {
        return entity.getSessionExpire().toEpochSecond(ZoneOffset.UTC);
    }

    /**
     * <p>Wraps the Circle Secret for a Trustee (DATA.md, "Wrapping to a
     * Member"), double wrapped: inside with the hybrid KEM to the Member's
     * public keys, outside with the MasterKey. Neither the MasterKey alone nor
     * the Member's keys alone can recover it. Both layers are bound to the
     * Circle, the Member and the version of the secret (its key row), so a
     * wrapped secret can't be moved to another row (DATA.md, "Stored values of
     * a Circle").</p>
     *
     * @param recipient The Member to wrap the Circle Secret for
     * @param circle    The Circle
     * @param key       The key row of the Circle Secret, saved already
     * @param circleKey The Circle Secret
     * @return The stored, double wrapped Circle Secret
     */
    protected final String wrapCircleKey(final MemberEntity recipient, final CircleEntity circle, final KeyEntity key, final SecretEDSKey circleKey) {
        return wrapCircleKey(memberPublicKeys(recipient), recipient, circle, key, circleKey);
    }

    protected final String wrapCircleKey(final MemberKeyPair.Public recipientKeys, final MemberEntity recipient, final CircleEntity circle,
                                         final KeyEntity key, final SecretEDSKey circleKey) {
        final String binding = trusteeBinding(circle, recipient, key);
        final String inner = Crypto.wrapCircleKey(recipientKeys, Crypto.stringToBytes(TRUSTEE_AAD + binding), circleKey);
        return crypto.sealWithMasterKey(TRUSTEE_OUTER_AAD + binding, Crypto.stringToBytes(inner));
    }

    /**
     * Unwraps the Circle Secret of the Trustee, with the MasterKey and the
     * requesting Member's keys. If the Circle's secret is due to be rotated,
     * or is being rotated, the unwrapped secret is handed to the rotation
     * (RUNTIME.md, "Rotating a Circle Secret"), which can't start without it.
     *
     * @param trustee The Trustee relation of the requesting Member
     * @return The Circle Secret
     */
    protected final SecretEDSKey unwrapCircleKey(final TrusteeEntity trustee) {
        final SecretEDSKey secret = unwrap(trustee, trustee.getKey(), trustee.getCircleKey());
        CircleRotations.offer(trustee, secret, () -> (trustee.getPreviousKey() != null)
                ? unwrap(trustee, trustee.getPreviousKey(), trustee.getPreviousCircleKey())
                : null);
        return secret;
    }

    /**
     * The Circle Secret a Data Object is encrypted with: the current one,
     * or, while the Circle's secret is rotated, the retiring one for an
     * object which isn't re-encrypted yet (RUNTIME.md, "Rotating a Circle
     * Secret"). If the row has neither, it is read again, once.
     *
     * @param trustee The Trustee relation of the requesting Member
     * @param keyId   The key row of the object, {@code eds_data.key_id}
     * @return The Circle Secret of the object
     * @throws CryptoException if the Trustee has no such secret
     * @throws EDSException    if the row was removed meanwhile
     */
    protected final SecretEDSKey unwrapCircleKey(final TrusteeEntity trustee, final long keyId) {
        SecretEDSKey secret = secretOf(trustee, keyId);
        if (secret == null) {
            // A rotation which began since the row was read has moved the object to a secret which the row has now.
            refreshTrustee(trustee);
            secret = secretOf(trustee, keyId);
        }
        if (secret == null) {
            throw new CryptoException("The Circle Secret of the object is not available.");
        }

        return secret;
    }

    /** The secret of the key row, or null if the Trustee, as it was read, doesn't have it. */
    private SecretEDSKey secretOf(final TrusteeEntity trustee, final long keyId) {
        final KeyEntity previous = trustee.getPreviousKey();
        final SecretEDSKey secret;
        if (Objects.equals(trustee.getKey().getId(), keyId)) {
            secret = unwrapCircleKey(trustee);
        } else if ((previous != null) && Objects.equals(previous.getId(), keyId)) {
            // The current secret is unwrapped as well, so a rotation which
            // waits for a Trustee gets both.
            unwrapCircleKey(trustee);
            secret = unwrap(trustee, previous, trustee.getPreviousCircleKey());
        } else {
            secret = null;
        }

        return secret;
    }

    /**
     * Gives a new Trustee the Circle Secret, wrapped to their keys, from the
     * Trustee row of the requesting Member: the current secret, and while the
     * Circle's secret is rotated also the retiring one, so the new Trustee
     * reads the objects which aren't re-encrypted yet (RUNTIME.md, "Rotating a
     * Circle Secret").
     *
     * @param target  The new Trustee row, with Member and Circle set
     * @param source  The requesting Member's Trustee row in the Circle
     * @param current The current Circle Secret, unwrapped from the source
     */
    protected final void grantCircleSecrets(final TrusteeEntity target, final TrusteeEntity source, final SecretEDSKey current) {
        final CircleEntity circle = source.getCircle();
        target.setKey(source.getKey());
        target.setCircleKey(wrapCircleKey(target.getMember(), circle, source.getKey(), current));
        final KeyEntity previous = source.getPreviousKey();
        if (previous != null) {
            target.setPreviousKey(previous);
            target.setPreviousCircleKey(wrapCircleKey(target.getMember(), circle, previous, unwrap(source, previous, source.getPreviousCircleKey())));
        }
    }

    /**
     * Wraps the Circle Secrets of the requesting Member's Trustee row anew,
     * to new keys of the Member: the current, and the retiring one while
     * the Circle's secret is rotated.
     *
     * @param trustee The Trustee row of the requesting Member
     * @param keys    The Member's new public keys
     */
    protected final void rewrapCircleSecrets(final TrusteeEntity trustee, final MemberKeyPair.Public keys) {
        // The account is locked and still has the keys which were opened, but its Member has the new ones by now: a failure is damage.
        final SecretEDSKey current = open(trustee, trustee.getKey(), trustee.getCircleKey());
        final KeyEntity previous = trustee.getPreviousKey();
        final SecretEDSKey retiring = (previous != null) ? open(trustee, previous, trustee.getPreviousCircleKey()) : null;
        trustee.setCircleKey(wrapCircleKey(keys, trustee.getMember(), trustee.getCircle(), trustee.getKey(), current));
        if (retiring != null) {
            trustee.setPreviousCircleKey(wrapCircleKey(keys, trustee.getMember(), trustee.getCircle(), previous, retiring));
        }
    }

    private SecretEDSKey unwrap(final TrusteeEntity trustee, final KeyEntity key, final String wrapped) {
        try {
            return open(trustee, key, wrapped);
        } catch (CryptoException e) {
            throw keysReplacedMeanwhile(trustee.getMember(), e);
        }
    }

    private SecretEDSKey open(final TrusteeEntity trustee, final KeyEntity key, final String wrapped) {
        final String binding = trusteeBinding(trustee.getCircle(), trustee.getMember(), key);
        final String inner = Crypto.bytesToString(crypto.openWithMasterKey(TRUSTEE_OUTER_AAD + binding, wrapped));

        return Crypto.unwrapCircleKey(key.getAlgorithm(), keyPair, Crypto.stringToBytes(TRUSTEE_AAD + binding), inner);
    }

    /**
     * The answer to a Circle Secret which the keys of the request can't open: if the Member's keys were replaced and committed
     * while the request ran (a rekey or a recovery came between the opening of the keys and the read of the row, which is
     * wrapped to the new ones), it is busy, try again, as the next request has the new keys; any other failure stays. The
     * keys which the request opened are compared: its Member may have been read anew since.
     */
    private RuntimeException keysReplacedMeanwhile(final MemberEntity owner, final CryptoException failure) {
        final String committed = dao.committedPublicKey(owner.getId());
        if (!Objects.equals(committed, keyPair.getPublic().armored())) {
            return new EDSException(ReturnCode.SERVICE_BUSY, KEYS_REPLACED_MEANWHILE, failure);
        }

        return failure;
    }

    /**
     * What a wrapped Circle Secret is bound to: the Circle, the Member and the
     * version of the secret.
     *
     * @param circle The Circle
     * @param member The Member
     * @param key    The key row of the Circle Secret
     * @return The binding, part of both AADs
     */
    protected static String trusteeBinding(final CircleEntity circle, final MemberEntity member, final KeyEntity key) {
        return circle.getExternalId() + '|' + member.getExternalId() + '|' + key.getId();
    }

    /**
     * Generates the PBKDF2 key for the Member, from the Member's salt, which
     * is protected by the MasterKey.
     *
     * @param entity     Member
     * @param credential Passphrase, or Session secret
     * @return Password Key
     */
    protected final SecretEDSKey generateMemberKey(final MemberEntity entity, final byte[] credential) {
        final byte[] salt;
        try {
            salt = crypto.openWithMasterKey(memberSaltAad(entity), entity.getSalt());
        } catch (CryptoException e) {
            // The salt of an account with a pending invitation is a keyed
            // hash, not a sealed salt, so it can't be opened. The passphrase
            // is derived as for any account all the same, so a wrong one
            // takes as long as for an account which has none pending, and the
            // time doesn't tell the invitation (as for an unknown name).
            crypto.generatePasswordKey(entity.getPbeAlgorithm(), credential, UNKNOWN_ACCOUNT_SALT, entity.getPbeIterations());
            throw e;
        }
        return crypto.generatePasswordKey(entity.getPbeAlgorithm(), credential, salt, entity.getPbeIterations());
    }

    protected static String memberSaltAad(final MemberEntity entity) {
        return "eds/member/salt|" + entity.getExternalId();
    }

    protected static byte[] memberKeyAad(final MemberEntity entity) {
        return Crypto.stringToBytes("eds/member/key|" + entity.getExternalId() + '|' + entity.getKeyAlgorithm());
    }

    protected static String memberOuterAad(final MemberEntity entity) {
        return "eds/member/key-outer|" + entity.getExternalId() + '|' + entity.getKeyAlgorithm();
    }

    /**
     * The inner AAD of a Session, bound to the salt the Member has when it is
     * made: a Session made against an older salt, by a login which was
     * overtaken by a new passphrase or a recovery, can't be opened, whatever
     * the order in which the rows were written. It is the salt itself which it
     * is bound to, not its sealed form: the stored salt is sealed anew when the
     * MasterKey is replaced, and the Sessions go on until then.
     */
    protected final byte[] sessionKeyAad(final MemberEntity entity) {
        return Crypto.stringToBytes("eds/member/session|" + entity.getExternalId() + '|' + sessionExpiry(entity) + '|' + entity.getKeyAlgorithm()
                + '|' + saltStamp(entity));
    }

    protected final String sessionOuterAad(final MemberEntity entity) {
        return "eds/member/session-outer|" + entity.getExternalId() + '|' + sessionExpiry(entity) + '|' + entity.getKeyAlgorithm()
                + '|' + saltStamp(entity);
    }

    /** A fingerprint of the Member's salt, as it is whatever the MasterKey version which seals it. */
    private String saltStamp(final MemberEntity entity) {
        return stampOf(memberSaltAad(entity), entity.getSalt());
    }

    /** A fingerprint of a value which the MasterKey seals, as it is whatever the version which seals it; the value itself is let go of. */
    private String stampOf(final String aad, final String sealed) {
        final byte[] value = crypto.openWithMasterKey(aad, sealed);
        final String stamp;
        try {
            stamp = Crypto.fingerprint(Base64.getEncoder().encodeToString(value));
        } finally {
            Arrays.fill(value, (byte) 0);
        }

        return stamp;
    }

    private void checkCredentials(final MemberEntity entity, final byte[] credential) {
        keyPair = checkPassphrase(entity, credential, WRONG_CREDENTIALS);
    }

    /**
     * Names the account name the request came with, for the delay of its wrong
     * passphrases ({@link #failedAttempt}), where a refusal doesn't carry it.
     *
     * @param account The account name given
     */
    protected final void attemptingAs(final String account) {
        attemptedAs = account;
    }

    /**
     * Counts a wrong passphrase for the account name in the progressive delay
     * of the wrong passphrases, and notes how long its answer is to wait. It
     * neither refuses nor waits: the wait is {@link #settleDelay}, done where
     * every place to check a passphrase is given back, as this is called within
     * them. Called where a passphrase has been found wrong, and nowhere else: a
     * right passphrase which is refused afterwards is no failure. A manager
     * without the Bean has no delay.
     *
     * @param account The account name given
     */
    protected final void failedAttempt(final String account) {
        if (attempts != null) {
            delayNanos = Math.max(delayNanos, attempts.failed(account));
        }
    }

    /**
     * Waits for the delay of the wrong passphrase which {@link #failedAttempt}
     * noted, if there was one. It must be called where the request holds no
     * place to check a passphrase: the outermost one, after they are all given
     * back. A request which is answered at once because it would wait longer
     * than the ceiling notes none (it isn't counted); one which finds the
     * waiting full is counted, and the wait is skipped there.
     */
    protected final void settleDelay() {
        final long nanos = delayNanos;
        delayNanos = 0;
        if ((attempts != null) && (nanos > 0)) {
            attempts.pause(nanos);
        }
    }

    /**
     * Gives the manager the count of the attempts at a passphrase,
     * which the Bean keeps in transactions of their own.
     *
     * @param attempts The count, see {@link AuthAttempts}
     */
    public final void limitAttempts(final AuthAttempts attempts) {
        this.attempts = attempts;
    }

    /**
     * Gives the manager the limit of the writes in the write path, which
     * the Bean keeps for the stone. A manager which writes counts its
     * request with it ({@link #enterWrite()}), and the lock helpers of its DAO
     * check that it did. The managers which are left out of the count on
     * purpose (an upload, which holds rows for long, the background work and
     * the work of the Stone Administrator on the stone itself) do not
     * count; the upload marks its transaction ({@link #exemptFromTheCount()}).
     *
     * @param writes The limit, see {@link WriteLimit}
     */
    public final void limitWrites(final WriteLimit writes) {
        this.writes = writes;
        dao.guardLocks(lock -> writes.requireCounted(dao.entityManager(), lock));
    }

    /**
     * Gives the manager whom it asks before it loads large content.
     *
     * @param gate Refuses the content, or counts it
     */
    public final void askBeforeLoading(final ContentGate gate) {
        contentGate = gate;
    }

    final ContentGate contentGate() {
        return contentGate;
    }

    /**
     * Counts the write of the request, as the Member who asks: to be called
     * where the caller is known, at the entry of an action which changes
     * something, before the first lock is taken. It also limits how long the
     * request waits for a lock.
     *
     * @throws EDSException with SERVICE_BUSY if the Member or the stone has as many writes in as are allowed
     * @throws IllegalStateException if the Bean didn't give the limit, see {@link #limitWrites}
     */
    protected final void enterWrite() {
        enterWrite((member != null) ? member.getId() : null);
    }

    /**
     * Counts the write of a request which is no session's: the recovery of
     * an account and the acceptance of an invitation, which come with a code,
     * not a Session. They are counted as the account they name, once the code
     * was checked, so only who holds a valid code takes a slot.
     *
     * @param memberId The internal Id of the account, or null if it has none yet
     * @throws EDSException with SERVICE_BUSY if the account or the stone has as many writes in as are allowed
     * @throws IllegalStateException if the Bean didn't give the limit, see {@link #limitWrites}
     */
    protected final void enterWrite(final Long memberId) {
        if (writes == null) {
            // As a manager which checks a passphrase without the count of its attempts: a Bean which forgot it fails every test.
            throw new IllegalStateException("A write is counted without the limit of the writes, see limitWrites.");
        }
        writeToken = writes.enter((memberId != null) ? memberId : 0L, dao);
    }

    /**
     * Leaves the transaction out of the count on purpose, for the request
     * which is the holder of rows for long (an upload): the writes which
     * wait for it are counted, it holds a place of the streams, and it is
     * told how long it waits for a lock.
     *
     * @throws IllegalStateException if the Bean didn't give the limit, see {@link #limitWrites}
     */
    protected final void exemptFromTheCount() {
        if (writes == null) {
            throw new IllegalStateException("A write is left out of the count without the limit of the writes, see limitWrites.");
        }
        writes.exempt(dao);
    }

    /**
     * The slot this request has in the writes.
     *
     * @return The slot, or null if it has none
     */
    protected final WriteLimit.Token writeToken() {
        return writeToken;
    }

    /**
     * <p>Opens the keys of an account with its passphrase: the one place
     * where a passphrase is checked, for every request and the MasterKey
     * request, and so where the lock of an account applies.</p>
     *
     * <p>Each attempt is counted before the passphrase is checked, so no
     * more are tried than the limit allows, however many come at the same
     * moment. A locked account is refused with the same answer as a wrong
     * passphrase, after the same work, so neither the answer nor its time
     * tells the lock. An accepted passphrase clears the count. An account
     * this request made itself (a stone's first) has nothing to count.</p>
     *
     * <p>A refusal is padded to the highest verified count, read here in place, in the request's transaction, which
     * holds a connection already; the login reads it before, see the overload with the account of the highest cost.</p>
     *
     * @param entity     The account
     * @param credential The passphrase given
     * @param message    The answer to a locked account or a wrong passphrase
     * @return The opened keys of the account
     * @throws AuthenticationException if the account is locked, or the
     *                                 passphrase is wrong
     * @throws IllegalStateException   if the Bean didn't give the count, see
     *                                 {@link #limitAttempts(AuthAttempts)}
     */
    protected final MemberKeyPair checkPassphrase(final MemberEntity entity, final byte[] credential, final String message) {
        return checkPassphrase(entity, credential, message, dao::findMemberOfHighestPasswordCost);
    }

    /**
     * As {@link #checkPassphrase(MemberEntity, byte[], String)}, with where the account of the highest verified cost comes
     * from when the passphrase is refused: a caller which holds no connection while it derives hands it over, read
     * before, so the pad reads nothing in the request's transaction. The callers without that (the MasterKey request,
     * the second check after a new passphrase, the check of credentials) read it in place, in the request's
     * transaction, which holds a connection there already.
     *
     * @param entity     The account
     * @param credential The passphrase given
     * @param message    The answer to a locked account or a wrong passphrase
     * @param costly     The account with the highest verified cost, or null if there is none
     * @return The opened keys of the account
     */
    private MemberKeyPair checkPassphrase(final MemberEntity entity, final byte[] credential, final String message,
                                          final Supplier<MemberEntity> costly) {
        if (attempts == null) {
            // A Bean which forgot it would count in the request's transaction,
            // which the rollback of a failed request undoes: nothing would lock.
            throw new IllegalStateException("A passphrase is checked without the count of its attempts, see limitAttempts.");
        }
        final boolean limited = !claimed && (settings.getAuthMaxFailedAttempts() > 0);
        // The attempt is counted first, so no more are tried than the limit
        // allows; after the place to check it is taken, so a busy answer is
        // no attempt.
        try (var _ = crypto.passphrasePlace()) {
            return tryPassphrase(entity, credential, message, limited, !limited || attempts.begin(entity.getId()), costly);
        }
    }

    private MemberKeyPair tryPassphrase(final MemberEntity entity, final byte[] credential, final String message, final boolean limited, final boolean permitted,
                                         final Supplier<MemberEntity> costly) {
        final MemberKeyPair opened;
        try {
            opened = openMemberKeys(entity, credential);
        } catch (CryptoException e) {
            // If an incorrect Passphrase was used to generate the PBE key, then
            // a Bad Padding Exception should've been thrown, which is converted
            // into an EDS Crypto Exception. If that is the case, the Member has
            // provided invalid credentials - with which it is not possible to
            // extract the KeyPair for the Account.
            padToTheCostliest(entity, credential, costly.get());
            failedAttempt(entity.getName());
            throw new AuthenticationException(message, e);
        }
        if (!permitted) {
            // Locked: the passphrase was checked only so the answer takes
            // as long as to a wrong one; even a right one is refused, and
            // delayed as a wrong one.
            padToTheCostliest(entity, credential, costly.get());
            failedAttempt(entity.getName());
            throw new AuthenticationException(message);
        }
        if (limited) {
            attempts.succeeded(entity.getId());
        }
        attempts.accepted(entity.getName());

        return opened;
    }

    /**
     * The checks here will verify if a Member is allowed to perform a given
     * action. The optional CircleId has already been part of the Authentication
     * of the Member, and if it is present, it means that the Member has been
     * linked together with a specific Circle, so we will use it as part of the
     * database lookup.
     *
     * @param action   Action that is to be performed
     * @param circleId Optional External CircleId
     * @param refusal  What a Member is told who has no Trustee row for it
     */
    private void checkAuthorization(final Permission action, final String circleId, final String refusal) {
        // There is a couple of requests, which is only allowed to be made by
        // an administrator (the role ADMIN). Those which only the Stone
        // Administrator may make check the mark of the account themselves
        // (requireStoneAdministrator), as reading stays open to every administrator.
        if ((action.getTrustLevel() == TrustLevel.SYSOP) && (member.getMemberRole() != MemberRole.ADMIN)) {
            throw new AuthorizationException(ONLY_AN_ADMINISTRATOR);
        }

        trustees = findTrustees(member, circleId, TrustLevel.getLevels(action.getTrustLevel()));
        authorizedLevel = action.getTrustLevel();

        // The Stone Admin is automatically permitted to perform a number of
        // Actions, without being part of a Circle. So these checks must be
        // made separately based on the actual Request.
        if ((member.getMemberRole() != MemberRole.ADMIN) && (action.getTrustLevel() != TrustLevel.ALL) && trustees.isEmpty()) {
            throw new AuthorizationException(refusal);
        }
    }

    private static String notPermitted(final Permission action) {
        return "The requesting Account is not permitted to " + action.getDescription();
    }

    protected final SecretEDSKey extractCircleKey(final DataEntity entity) {
        return unwrapCircleKey(findTrustee(entity.getMetadata().getCircle().getExternalId()), entity.getKey().getId());
    }

    /**
     * The Data Object, which the stored format is bound to (DATA.md, "Format,
     * version 1").
     *
     * @param entity Data Entity, with Metadata and Key set
     * @return Data Format Context
     */
    protected static DataFormat.Context dataContext(final DataEntity entity) {
        final MetadataEntity metadata = entity.getMetadata();
        return new DataFormat.Context(metadata.getCircle().getExternalId(), metadata.getExternalId(), entity.getKey().getId());
    }

    protected static byte[] encryptExternalKey(final SecretEDSKey circleKey, final CircleEntity circle, final String externalKey) {
        byte[] encryptedKey = null;

        if (externalKey != null) {
            final byte[] label = Crypto.stringToBytes(EXTERNAL_KEY_LABEL + circle.getExternalId());
            encryptedKey = Crypto.seal(externalKeySubkey(circleKey, label), label, Crypto.stringToBytes(externalKey));
        }

        return encryptedKey;
    }

    private static SecretEDSKey externalKeySubkey(final SecretEDSKey circleKey, final byte[] label) {
        final byte[] secret = circleKey.getEncoded();
        final SecretEDSKey key = Crypto.deriveKey(secret, Crypto.stringToBytes(CIRCLE_SUBKEY_SALT), label);
        Arrays.fill(secret, (byte) 0);

        return key;
    }

    /**
     * Seals the secret of a Member in a Circle (E2E.md): text of a client,
     * which EDS doesn't look into. It is sealed with a subkey of the Circle
     * Secret, bound to the Circle and the Member, so a copy of the database
     * doesn't show it, and neither a new passphrase nor a new MasterKey
     * touches it.
     *
     * @param circleKey The Circle Secret
     * @param circle    The Circle
     * @param owner     The Member whose secret it is
     * @param secret    The secret; null or empty for none
     * @return The sealed secret, or null for none
     */
    protected static byte[] sealTrusteeSecret(final SecretEDSKey circleKey, final CircleEntity circle, final MemberEntity owner, final String secret) {
        byte[] sealed = null;

        if ((secret != null) && !secret.isEmpty()) {
            final byte[] label = trusteeSecretLabel(circle, owner);
            sealed = Crypto.seal(externalKeySubkey(circleKey, label), label, Crypto.stringToBytes(secret));
        }

        return sealed;
    }

    /**
     * Opens the secret of a Trustee, see {@link #sealTrusteeSecret}.
     *
     * @param circleKey The Circle Secret
     * @param trustee   The Trustee whose secret it is
     * @return The secret, or null without one
     */
    protected static String openTrusteeSecret(final SecretEDSKey circleKey, final TrusteeEntity trustee) {
        final byte[] sealed = trustee.getExternalKey();
        String secret = null;

        if (sealed != null) {
            final byte[] label = trusteeSecretLabel(trustee.getCircle(), trustee.getMember());
            secret = Crypto.bytesToString(Crypto.open(externalKeySubkey(circleKey, label), label, sealed));
        }

        return secret;
    }

    private static byte[] trusteeSecretLabel(final CircleEntity circle, final MemberEntity owner) {
        return Crypto.stringToBytes(TRUSTEE_SECRET_LABEL + circle.getExternalId() + '|' + owner.getExternalId());
    }

    /**
     * Opens the external key of a Circle with its Circle Secret.
     *
     * @param circleKey The Circle Secret
     * @param circle    The Circle
     * @return The external key, or null without one
     */
    protected static String openExternalKey(final SecretEDSKey circleKey, final CircleEntity circle) {
        final byte[] encryptedKey = circle.getCircleKey();
        String externalKey = null;

        if (encryptedKey != null) {
            final byte[] label = Crypto.stringToBytes(EXTERNAL_KEY_LABEL + circle.getExternalId());
            externalKey = Crypto.bytesToString(Crypto.open(externalKeySubkey(circleKey, label), label, encryptedKey));
        }

        return externalKey;
    }

    /**
     * Opens the shared value of the Circle of the Trustee, which costs one
     * unwrap of the Circle Secret for a chamber, so no list of Circles asks for
     * it.
     *
     * @param trustee The Trustee record of the requester
     * @return The shared value, null if the Circle has none
     */
    protected final String decryptExternalKey(final TrusteeEntity trustee) {
        final byte[] encryptedKey = trustee.getCircle().getCircleKey();
        String externalKey = null;

        if (encryptedKey != null) {
            final SecretEDSKey circleKey = unwrapCircleKey(trustee);
            final byte[] label = Crypto.stringToBytes(EXTERNAL_KEY_LABEL + trustee.getCircle().getExternalId());
            externalKey = Crypto.bytesToString(Crypto.open(externalKeySubkey(circleKey, label), label, encryptedKey));
        }

        return externalKey;
    }

    /**
     * The version a shared value of a chamber names (E2E.md): 0 if it is none (not of the convention, or not parsable), or
     * there is no value. Read exactly: {@code e2e} is the number 1 and {@code version} an integer of 1 or more which fits
     * an int, nothing wraps around; a key given twice counts as its last (as JavaScript reads it).
     */
    protected static int chamberVersion(final String sharedValue) {
        if (sharedValue == null) {
            return 0;
        }
        try {
            final JsonObject value = JsonFactories.readObject(sharedValue);
            if (!(value.get("e2e") instanceof JsonNumber tag) || !tag.isIntegral() || (tag.intValueExact() != 1)
                    || !(value.get("version") instanceof JsonNumber number) || !number.isIntegral()) {
                return 0;
            }
            return Math.max(number.intValueExact(), 0);
        } catch (JsonException | IllegalStateException | ClassCastException | ArithmeticException _) {
            return 0;
        }
    }

    /**
     * Converts a Circle Entity to a Circle DTO.
     *
     * @param entity    Circle Entity
     * @param circleKey Optional Circle Key, null in a list
     * @return Circle DTO
     */
    protected static Circle convert(final CircleEntity entity, final String circleKey) {
        final Circle circle = new Circle();

        circle.setCircleId(entity.getExternalId());
        circle.setCircleName(entity.getName());
        circle.setAvatar(entity.getAvatar());
        circle.setChamber(entity.isChamber());
        circle.setCircleKey(circleKey);
        circle.setAdded(entity.getAdded());

        return circle;
    }

    /**
     * Finds a Trustee Entity for the current Member, based on the external
     * CircleId.
     *
     * @param externalCircleId External CircleId to find Trustee Entity for
     * @return Trustee Entity
     * @throws EDSException if no Trustee Entity was found
     */
    protected final TrusteeEntity findTrustee(final String externalCircleId) {
        for (final TrusteeEntity trustee : trustees) {
            if (Objects.equals(trustee.getCircle().getExternalId(), externalCircleId)) {
                return useTrustee(trustee);
            }
        }

        throw new EDSException(ReturnCode.AUTHORIZATION_WARNING, NOT_ALLOWED);
    }

    /**
     * <p>Checks again what the request was authorized by: the requesting
     * Member's Trustee row of a Circle, read anew from the database, must
     * still be there and have one of the levels of the given one. A Member
     * who was removed from the Circle, or given a lower level, while the
     * request waited for a lock or wrote, is refused, as a request a moment
     * later would be.</p>
     *
     * <p>The row is held, shared, until the commit (see
     * {@link CommonDao#holdTrusteeIfThere}): a removal or a change of the
     * level which comes now waits for this request, and one which came first
     * is seen. So it is called under the lock of the Circle, or, by a request
     * which doesn't lock the Circle, after its content is written and before
     * the stored bytes are (see {@link #confirmTrusteesAndWriteStoredBytes}).</p>
     *
     * @param own   The requesting Member's Trustee row, as read before
     * @param level The trust level the action needs
     * @throws AuthorizationException if the Member is no longer a Trustee of the Circle with that level
     */
    protected final void confirmTrustee(final TrusteeEntity own, final TrustLevel level) {
        if (!dao.holdTrusteeIfThere(own) || !TrustLevel.getLevels(level).contains(own.getTrustLevel())) {
            throw new AuthorizationException(NO_LONGER_PERMITTED);
        }
    }

    /**
     * Reads the Trustee row anew, without a lock. A row which was removed meanwhile ends the request with the answer of
     * {@link #confirmTrustee}. Only for a request which ends with that answer: the transaction can't go on after the
     * failed read.
     *
     * @param trustee The row, as read before
     * @throws EDSException if the row was removed meanwhile
     */
    protected final void refreshTrustee(final TrusteeEntity trustee) {
        try {
            dao.refresh(trustee);
        } catch (EntityNotFoundException e) {
            throw new EDSException(ReturnCode.AUTHORIZATION_WARNING, NO_LONGER_PERMITTED, e);
        }
    }

    /**
     * <p>Holds the requesting Member's own row, shared, until the commit, and
     * reads it anew (see {@link CommonDao#holdMemberIfThere}): a change of the
     * role which comes now waits for this request, and one which came first
     * is seen in {@code member}. The Member comes before the Circles in the
     * order of the locks, so this is called before the first Circle is
     * locked, by every request which the role ADMIN may authorize.</p>
     *
     * @throws AuthorizationException if the account was deleted meanwhile
     */
    protected final void holdOwnAccount() {
        if (!dao.holdMemberIfThere(member)) {
            throw new AuthorizationException(NO_LONGER_ADMINISTRATOR);
        }
    }

    /**
     * As {@link #holdOwnAccount}, and the role read anew must still be ADMIN:
     * the check of a write which only the role ADMIN authorizes, before its
     * first lock, or before the commit for one which takes none.
     *
     * @throws AuthorizationException if the Member is no longer an Administrator
     */
    protected final void confirmAdministratorRole() {
        holdOwnAccount();
        if (member.getMemberRole() != MemberRole.ADMIN) {
            throw new AuthorizationException(NO_LONGER_ADMINISTRATOR);
        }
    }

    /**
     * The request is only allowed for the Stone Administrator, the account
     * with the sealed mark: the role ADMIN is not enough. The mark is a field
     * of the verified row of the requesting Member and never moves, so this is
     * a plain read, taking no lock; the request is refused before anything is
     * written.
     *
     * @throws AuthorizationException if the requesting Member is not the Stone Administrator
     */
    protected final void requireStoneAdministrator() {
        if (!member.isStoneAdministrator()) {
            throw new AuthorizationException(STONE_ADMINISTRATOR_ONLY);
        }
    }

    /**
     * <p>A Session lets a client act for the Member without the passphrase,
     * and can be stolen. So the acts which give lasting access to somebody
     * else, or take an account or a Circle away, need the passphrase of the
     * Member in the same request: the Credential Type must be
     * PASSPHRASE. The passphrase is proven by the one check of every login
     * ({@link #verifyRequest}), with its counting and delay, so this adds no
     * place to guess it. A request which gave the passphrase is only refused
     * here for its type; a wrong passphrase was refused before, with the
     * answer to a wrong login.</p>
     *
     * @param request The request, whose Credential Type is checked
     * @param what    What the act is, in the answer: "It is only permitted to {what} when authenticating with Passphrase."
     * @throws EDSException VERIFICATION_WARNING, if the request has no passphrase
     */
    protected static void requirePassphrase(final Authentication request, final String what) {
        if (request.getCredentialType() != CredentialType.PASSPHRASE) {
            throw new EDSException(ReturnCode.VERIFICATION_WARNING, "It is only permitted to " + what + " when authenticating with Passphrase.");
        }
    }

    /**
     * Under the lock of the Circle, after {@link #holdOwnAccount}: the
     * requesting Member may still administer the Circle, as the Stone
     * Administrator (the mark never moves, and needs no Trustee row, so none
     * is held), or as a Trustee of the Circle with the trust level ADMIN,
     * whose row is read anew (see {@link #confirmTrustee}). The role ADMIN
     * alone is not enough.
     *
     * @param circleId External ID of the Circle
     * @throws AuthorizationException if the Member may no longer administer it
     */
    protected final void stillAdministratorOf(final String circleId) {
        if (!member.isStoneAdministrator()) {
            for (final TrusteeEntity own : trustees) {
                if (Objects.equals(own.getCircle().getExternalId(), circleId)) {
                    confirmTrustee(own, TrustLevel.ADMIN);
                    return;
                }
            }
            throw new AuthorizationException(NO_LONGER_PERMITTED);
        }
    }

    /**
     * <p>As {@link #confirmTrustee}, for every Trustee row of the requesting
     * Member which the request used (see {@link #findTrustee}), with the
     * level it was authorized for: the check of a write which doesn't lock
     * its Circles, made once its content is written and before the stored
     * bytes are written (see {@link #confirmTrusteesAndWriteStoredBytes}).
     * The rows are held in the order of their IDs.</p>
     *
     * <p>The Circle Secret the request took from a row, and wrote content
     * with, must still be one of the row's as it is read anew: the current
     * one, or the retiring one of a rotation under way, which the rotation
     * re-encrypts. A rotation which started and ended meanwhile has deleted
     * the secret, and content written with it could never be read: the
     * request is refused as busy, try again. A rotation whose end comes now
     * waits for the held row, and then finds the content. On PostgreSQL the
     * content row of the write holds a key share of the retiring key, and the
     * end, which takes the key row first and doesn't wait for it, leaves the
     * rotation to the next round, so it holds no Trustee row this check needs.</p>
     *
     * @throws EDSException with SERVICE_BUSY, if the Circle Secret was rotated meanwhile
     */
    protected final void confirmUsedTrustees() {
        final List<TrusteeEntity> used = new ArrayList<>(usedTrustees);
        used.sort(Comparator.comparing(TrusteeEntity::getId));
        for (final TrusteeEntity trustee : used) {
            final Long secret = trustee.getKey().getId();
            confirmTrustee(trustee, authorizedLevel);
            final KeyEntity retiring = trustee.getPreviousKey();
            if (!Objects.equals(trustee.getKey().getId(), secret) && ((retiring == null) || !Objects.equals(retiring.getId(), secret))) {
                throw new EDSException(ReturnCode.SERVICE_BUSY, ROTATED_MEANWHILE);
            }
        }
    }

    /**
     * The end of a write of content, in the order the locks are taken in (RUNTIME.md, "The one order"): the Trustee
     * rows the request used are confirmed and held (see {@link #confirmUsedTrustees}), then the stored bytes of the Circles
     * are written, which the request held from its first change (see {@link CommonDao#holdStoredBytes()}), and the
     * storage ceiling is confirmed last, under the lock of the schema version. A write of an entry takes the Trustee
     * row before the stored bytes too, under the lock of its Circle; a write which held the stored bytes while it waited
     * for the Trustee row would wait for the entry write of the same Member, which waits for the stored bytes: a
     * deadlock on H2, where the Trustee hold is exclusive. The three writers of content end with this one call, so the
     * order lives in one place.
     *
     * @param data The DAO which wrote the content, for the ceiling
     * @throws EDSException if a Trustee row is gone, the Circle Secret was rotated meanwhile, or the ceiling is passed
     */
    protected final void confirmTrusteesAndWriteStoredBytes(final DataDao data) {
        confirmUsedTrustees();
        data.writeStoredBytes();
        StorageCeiling.confirm(settings, data);
    }

    /**
     * Counts a Trustee row which the request found by itself, not with
     * {@link #findTrustee} (the target of a copy or move), as used, so it is
     * confirmed before the commit (see {@link #confirmUsedTrustees}).
     *
     * @param trustee The requesting Member's Trustee row
     * @return The same row
     */
    protected final TrusteeEntity useTrustee(final TrusteeEntity trustee) {
        if (!usedTrustees.contains(trustee)) {
            usedTrustees.add(trustee);
        }
        return trustee;
    }

    private List<TrusteeEntity> findTrustees(final MemberEntity member, final String circleId, final Set<TrustLevel> permissions) {
        final List<TrusteeEntity> found;

        if (circleId != null) {
            found = dao.findTrusteesByMemberAndCircle(member, circleId, permissions);
        } else {
            found = dao.findTrusteesByMember(member, permissions);
        }

        return found;
    }

    /**
     * A name from a request as it is compared and stored: trimmed and in
     * Unicode normal form C, empty for null. A text which is too long for
     * every name is trimmed only ({@link NameForms#MAX_RAW_LENGTH}).
     *
     * @param value The name, or null
     * @return The normalised name
     */
    protected static String nameOf(final String value) {
        return (value != null) ? AbstractRequest.normalisedName(value) : "";
    }

    /**
     * The name of an account or a Circle as it is compared and stored: as
     * {@link #nameOf(String)}, and it must be one whose folded forms fit their
     * columns ({@link NameForms#fitsAccountColumns(String)}): the lower case
     * form can be longer than the name ({@code ß} is {@code ss}), and a form is
     * never cut, since a cut would make two different names one.
     *
     * @param value The name, or null
     * @return The normalised name
     * @throws VerificationException if the folded forms are too long
     */
    protected static String identityNameOf(final String value) {
        final String name = nameOf(value);
        if (!NameForms.fitsAccountColumns(name)) {
            throw new VerificationException("The name " + NameForms.TOO_LONG_FOLDED + ".");
        }

        return name;
    }

    /**
     * A label (the name of a Data Object, of an entry or of a status key, a
     * display name) as it is compared and stored: every space inside it which
     * is not the plain space (a no-break space, a narrow no-break space such as
     * the one a screenshot has before AM, an ideographic space) becomes a plain
     * space, and a run of spaces becomes one; then it is as {@link #nameOf(String)}.
     * The spaces come first, so a long run of them does not make a label too
     * long to be normalised. So two spellings which look the same are one label. Only
     * the spaces of the Unicode category Zs are written; a tab, a line break
     * or a line or paragraph separator stays as it is, for the rule of
     * {@link net.haugr.eds.api.common.NameRule} to refuse. It is used wherever a label is stored
     * and wherever one is looked for, so the same spelling finds it.
     *
     * @param value The label, or null
     * @return The label with plain, single spaces, empty for null
     * @throws VerificationException if the folded form is too long
     */
    protected static String labelOf(final String value) {
        final String label = (value != null) ? nameOf(plainSpaces(value)) : "";
        if (!NameForms.fitsLabelColumn(label)) {
            throw new VerificationException("The name " + NameForms.TOO_LONG_FOLDED + ".");
        }

        return label;
    }

    /**
     * The start of an entry name, as it is looked for: with the spaces made
     * plain and single like {@link #labelOf(String)} and then in Unicode normal
     * form C (a text too long for every name is not normalised, and finds nothing),
     * but <b>not trimmed</b>: a start which ends in a space ("Screenshot ")
     * asks for the names which have a space there, so it is not the same as
     * the start without it.
     *
     * @param value The start of a name, or null
     * @return The start with plain, single spaces, null for null
     */
    protected static String prefixOf(final String value) {
        return (value != null) ? NameForms.normalForm(plainSpaces(value), Normalizer.Form.NFC) : null;
    }

    private static String plainSpaces(final String name) {
        final StringBuilder label = new StringBuilder(name.length());
        boolean space = false;
        for (final int codePoint : name.codePoints().toArray()) {
            final boolean separator = Character.getType(codePoint) == Character.SPACE_SEPARATOR;
            if (!separator || !space) {
                label.appendCodePoint(separator ? ' ' : codePoint);
            }
            space = separator;
        }

        return label.toString();
    }

    /**
     * Whether the account is the marker row of an invitation which has not
     * been accepted: it has no keys of its own yet, so nothing can be
     * wrapped to it.
     *
     * @param account The account
     * @return True if the invitation is pending
     */
    protected static boolean hasPendingInvitation(final MemberEntity account) {
        return Objects.equals(account.getPrivateKey(), ProcessMemberManager.INVITATION_MARKER);
    }

    /**
     * Refuses an account which can't be a Trustee yet, as its invitation is pending.
     *
     * @param account The account which is to be a Trustee
     * @throws EDSException With ILLEGAL_ACTION if the invitation is pending
     */
    protected static void refusePendingInvitation(final MemberEntity account) {
        if (hasPendingInvitation(account)) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "The Member has not accepted the invitation yet, so can't be a Trustee.");
        }
    }

    /**
     * Refuses an account which can't be a Trustee yet, as its Member has not
     * chosen their own passphrase: the first one is one the administrator
     * who made the account knows, so no Circle Secret is wrapped to the keys
     * it opens. The account is held and read anew by the caller, so a first
     * choice which came first is seen.
     *
     * @param account The account which is to be a Trustee
     * @throws EDSException With ILLEGAL_ACTION if the Member has not chosen
     */
    protected static void refuseUnchosenPassphrase(final MemberEntity account) {
        if (account.isMustChangePassphrase()) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, "The Member has not chosen their own passphrase yet, so can't be a Trustee.");
        }
    }

    protected static String trim(final String value) {
        return (value != null) ? value.trim() : "";
    }

    protected static boolean isEmpty(final String value) {
        return (value == null) || value.isEmpty();
    }

    /**
     * <p>For null checks, which may otherwise cause Static Analysis problems,
     * this method was added, which simply checks the given Object if it is
     * null, and in that case, it invokes the method
     * {@link #throwConditionalException(boolean, ReturnCode, String)}.</p>
     *
     * @param obj        Object to check if it is null or not
     * @param returnCode The ReturnCode for the Exception
     * @param message    The message for the Exception
     * @throws EDSException if the given Object is null
     * @see #throwConditionalException(boolean, ReturnCode, String)
     */
    public static void throwConditionalNullException(final Object obj, final ReturnCode returnCode, final String message) {
        throwConditionalException(obj == null, returnCode, message);
    }

    /**
     * <p>General method to throw an Exception if the condition has been met,
     * i.e. if the given boolean value is true. The Exception thrown will be
     * the general {@link EDSException} with the given {@link ReturnCode} and
     * message.</p>
     *
     * @param condition  Boolean condition. If true, then throw an exception
     * @param returnCode The ReturnCode for the Exception
     * @param message    The message for the Exception
     * @throws EDSException if the condition is true
     */
    public static void throwConditionalException(final boolean condition, final ReturnCode returnCode, final String message) {
        if (condition) {
            throw new EDSException(returnCode, message);
        }
    }

    /**
     * Encrypts small content (DATA.md, "Format, version 1") and stores it for new
     * Metadata, within the storage ceiling. The plain bytes are overwritten
     * afterwards.
     *
     * @param dataDao  The Data DAO of the manager
     * @param trustee  Trustee of the writing Member in the Circle
     * @param metadata The Metadata, already saved
     * @param bytes    The content
     */
    protected final void encryptAndSave(final DataDao dataDao, final TrusteeEntity trustee, final MetadataEntity metadata, final byte[] bytes) {
        encryptAndSave(dataDao, trustee, unwrapCircleKey(trustee), metadata, bytes);
    }

    /**
     * As {@link #encryptAndSave(DataDao, TrusteeEntity, MetadataEntity, byte[])},
     * for a caller which has unwrapped the Circle Secret already.
     *
     * @param dataDao      The Data DAO of the manager
     * @param trustee      Trustee of the writing Member in the Circle
     * @param circleSecret The Circle Secret, unwrapped from the Trustee
     * @param metadata     The Metadata, already saved
     * @param bytes        The content
     */
    protected final void encryptAndSave(final DataDao dataDao, final TrusteeEntity trustee, final SecretEDSKey circleSecret, final MetadataEntity metadata, final byte[] bytes) {
        try {
            final DataEntity entity = new DataEntity();
            entity.setMetadata(metadata);
            entity.setKey(trustee.getKey());
            entity.setData(DataFormat.encrypt(circleSecret, dataContext(entity), bytes));
            // What this replaces is removed already.
            StorageCeiling.check(settings, dataDao, 0, entity.getData().length);
            entity.setChecksum(crypto.generateChecksum(entity.getData()));
            entity.setSanityStatus(SanityStatus.OK);
            entity.setSanityChecked(Utilities.newDate());
            dataDao.saveContent(entity);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

}
