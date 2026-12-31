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
package net.haugr.eds.core;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.TransactionSynchronizationRegistry;
import jakarta.transaction.Transactional;
import net.haugr.eds.core.socket.AccessChange;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.requests.SanityRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.api.responses.SanityResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.api.responses.VersionResponse;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.managers.AuthenticatedManager;
import net.haugr.eds.core.managers.FetchCircleManager;
import net.haugr.eds.core.managers.FetchMemberManager;
import net.haugr.eds.core.managers.FetchTrusteeManager;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.ProcessCircleManager;
import net.haugr.eds.core.managers.ProcessMemberManager;
import net.haugr.eds.core.managers.ProcessTrusteeManager;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.managers.SettingManager;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.RowResealer;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.stream.WriteLimit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>CDI Bean for the Management functionality and final Error handling
 * layer. This is also the layer where transactions are controlled: every
 * business method runs in a transaction (REQUIRED). Even reading requests
 * may write, as the first who comes to a stone without accounts becomes its
 * Stone Administrator.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@ApplicationScoped
@Transactional
public class ManagementBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(ManagementBean.class);

    private final EntityManager entityManager;
    private final Settings settings;
    private final SchemaManager schemaManager;
    private final TransactionSynchronizationRegistry transactions;
    private final Event<AccessChange> accessChanges;
    private final AuthLimitBean authLimit;
    private final WriteLimit writes;

    public ManagementBean() {
        this(null, null, Settings.getInstance(), null, null);
    }

    @Inject
    public ManagementBean(final EntityManager entityManager, final SchemaManager schemaManager, final TransactionSynchronizationRegistry transactions,
                          final Event<AccessChange> accessChanges, final AuthLimitBean authLimit, final WriteLimit writes) {
        this(entityManager, schemaManager, Settings.getInstance(), transactions, accessChanges, authLimit, writes);
    }

    public ManagementBean(final EntityManager entityManager, final Settings settings) {
        this(entityManager, null, settings, null, null);
    }

    public ManagementBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions) {
        this(entityManager, null, settings, transactions, null);
    }

    public ManagementBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions, final Event<AccessChange> accessChanges) {
        this(entityManager, null, settings, transactions, accessChanges);
    }

    public ManagementBean(final EntityManager entityManager, final SchemaManager schemaManager, final Settings settings,
                          final TransactionSynchronizationRegistry transactions, final Event<AccessChange> accessChanges) {
        this(entityManager, schemaManager, settings, transactions, accessChanges, new AuthLimitBean(entityManager, settings));
    }

    public ManagementBean(final EntityManager entityManager, final SchemaManager schemaManager, final Settings settings,
                          final TransactionSynchronizationRegistry transactions, final Event<AccessChange> accessChanges, final AuthLimitBean authLimit) {
        this(entityManager, schemaManager, settings, transactions, accessChanges, authLimit, WriteLimit.permissive(transactions));
    }

    /**
     * The constructor of all: with the limit of the writes, which the stone has once for all its Beans. The
     * constructors without it, for the tests, count with a limit which refuses nothing, so the tests also
     * check that every write is counted.
     *
     * @param entityManager  Entity Manager
     * @param schemaManager  Schema Manager
     * @param settings       EDS Settings
     * @param transactions   The registry of the transactions of the container, or null
     * @param accessChanges  Tells the socket of changes of access, or null
     * @param authLimit      The count of the attempts at a passphrase
     * @param writes         The limit of the writes in the write path
     */
    public ManagementBean(final EntityManager entityManager, final SchemaManager schemaManager, final Settings settings,
                          final TransactionSynchronizationRegistry transactions, final Event<AccessChange> accessChanges, final AuthLimitBean authLimit,
                          final WriteLimit writes) {
        this.writes = writes;
        this.entityManager = entityManager;
        this.schemaManager = schemaManager;
        this.settings = settings;
        this.transactions = transactions;
        this.accessChanges = accessChanges;
        this.authLimit = authLimit;
    }

    /**
     * Lets the socket check its connections again, once the change is
     * committed (RUNTIME.md, "Access which ends"): a change of Members,
     * Circles, Trustees or the MasterKey may end a Session or the access to a
     * Circle. A change of one Circle names it, so only the connections which
     * joined it are checked, and a change of one Member names the Member, so
     * only its connections are.
     *
     * @param response The response of the change
     * @param change   What changed, or null when nothing can end an access
     */
    private void accessChange(final EDSResponse response, final AccessChange change) {
        if ((accessChanges != null) && (change != null) && response.isOk()) {
            accessChanges.fire(change);
        }
    }

    /**
     * <p>Runs a Management request: invokes the business logic, and converts an
     * EDS Exception into the typed error response. As the Exception never
     * reaches the transaction interceptor, the transaction is marked
     * rollback-only here, so partial writes are not committed.</p>
     *
     * <p>The manager counts the attempts at a passphrase with the
     * {@link AuthLimitBean}, in transactions of their own, so the rollback of
     * the request doesn't undo them.</p>
     *
     * @param request The request
     * @param manager Makes the manager with the business logic to run
     * @param onError Builds the typed error response from code and message
     * @param <Q>     Request type
     * @param <R>     Response type
     * @return The response, successful or converted from an Exception
     */
    private <Q extends Authentication, R extends EDSResponse> R execute(final Q request, final Supplier<? extends AbstractManager<?, R, Q>> manager,
                                                                        final BiFunction<ReturnCode, String, R> onError) {
        R response;

        try {
            final AbstractManager<?, R, Q> logic = manager.get();
            logic.limitAttempts(authLimit);
            response = logic.perform(request);
        } catch (EDSException e) {
            // The Exception doesn't reach the transaction interceptor, so
            // anything written before the failure must be rolled back here.
            Transactions.markRollbackOnly(transactions);
            // Any Warning or Error thrown by the EDS contain enough
            // information, so it can be dealt with by the requesting System.
            LOGGER.debug("The request failed.", e);
            response = onError.apply(e.getReturnCode(), e.getMessage());
        }

        return response;
    }

    /**
     * The version of the stone and whether it keeps the data, for anybody (also a liveness
     * check): the login page of a client tells a test system from a production system with
     * it. Which database the stone runs on and its storage ceiling are not for anybody:
     * {@link #version(byte[])}.
     *
     * @return The version, and whether the data survives a restart (null until the database was reached)
     */
    public VersionResponse version() {
        final VersionResponse response = new VersionResponse();
        response.setVersion(Constants.EDS_VERSION);
        if (schemaManager != null) {
            response.setPersistent(schemaManager.isPersistent());
        }

        return response;
    }

    /**
     * The version and whether it is persistent, and for a valid Session the database and the
     * storage ceiling. A missing or invalid Session is no failure: the answer is the one of
     * {@link #version()}, so the call stays a liveness check.
     *
     * @param session The Session token of the Authorization header, or null
     * @return The version, and the database information for a valid Session
     */
    public VersionResponse version(final byte[] session) {
        final VersionResponse response = version();
        if ((schemaManager != null) && (session != null) && (session.length > 0) && isValidSession(session)) {
            response.setDatabase(schemaManager.getDatabaseProduct());
            response.setStorageCeiling(storageCeiling());
        }

        return response;
    }

    private boolean isValidSession(final byte[] session) {
        final Authentication request = new Authentication();
        request.setCredentialType(CredentialType.SESSION);
        request.setCredential(session.clone());

        try {
            return authenticated(request).isOk();
        } catch (RuntimeException e) {
            // A database which fails is no reason to fail a liveness check: the answer is the anonymous one.
            LOGGER.debug("The Session of the version request could not be checked: {}", e.getMessage());
            return false;
        }
    }

    /** The effective storage ceiling, or null if the database has not been reached since EDS started. */
    private Long storageCeiling() {
        if (schemaManager.isPersistent() == null) {
            return null;
        }
        try {
            return entityManager.unwrap(org.hibernate.Session.class)
                    .doReturningWork(connection -> SchemaManager.ceiling(settings, connection));
        } catch (RuntimeException e) {
            LOGGER.debug("Cannot determine the storage ceiling: {}", e.getMessage());
            return null;
        }
    }

    public SettingResponse settings(final SettingRequest request) {
        final SettingManager manager = new SettingManager(settings, entityManager);
        final SettingResponse answer = execute(request, () -> manager, (code, message) -> {
            final SettingResponse response = new SettingResponse(code, message);
            // For the case that we have a settings warning, the current
            // settings should be returned, so it can be shown what they
            // currently are.
            if (code == ReturnCode.SETTING_WARNING) {
                response.setSettings(SettingManager.convert(settings));
            }
            return response;
        });
        if (answer.isOk()) {
            // A request can refresh this stone's memory without changing a row for the others.
            SettingsSharing.afterCommit(transactions, manager::applyChanges);
            if (manager.hasStoredChanges()) {
                SettingsSharing.changed(transactions);
            }
        }

        return answer;
    }

    /**
     * Reads the settings from the database again, as another stone of it
     * changed them (RUNTIME.md, "The channel").
     */
    public void reloadSettings() {
        new SettingManager(settings, entityManager).reload();
    }

    /**
     * Loads the MasterKey from its configured source, at startup. It runs in
     * a transaction, as the first setup stores the MasterKey version and key
     * check value. Without a valid source, EDS stays locked.
     *
     * @return True if EDS was unlocked
     */
    public boolean loadMasterKey() {
        final MasterKeyManager manager = masterKeyManager();
        final boolean reseal = RowResealer.requested();
        boolean loaded = false;
        Runnable publish = null;
        boolean adopted = false;
        settings.loadingMasterKey(true);
        try {
            loaded = manager.loadAtStartup();
            if (loaded) {
                publish = checkSettings(manager, reseal);
            }
            if (publish != null) {
                manager.forgetStoredSource();
                if (reseal) {
                    finishReseal(manager, publish);
                } else {
                    publish.run();
                }
                adopted = true;
            }
        } catch (EDSException e) {
            Transactions.markRollbackOnly(transactions);
            LOGGER.error("Loading the MasterKey failed: {}", e.getMessage(), e);
        } finally {
            if (loaded && !adopted) {
                manager.undoStartup();
                MasterKey.getInstance().whileLocked(() -> settings.set(StandardSetting.IS_READY, "false"));
            }
            // A reseal is over with its transaction, see finishReseal.
            if (!adopted || !reseal) {
                settings.loadingMasterKey(false);
            }
        }

        return adopted;
    }

    /** Seals the rows anew, if the operator asked for it, and checks the settings: null if they failed, else what sets the memory. */
    private Runnable checkSettings(final MasterKeyManager manager, final boolean reseal) {
        if (reseal) {
            // The operator asked for it (RUNNING.md): once, at this start, with the MasterKey just loaded.
            RowResealer.reseal(entityManager);
        }
        final Runnable publish = manager.settingsAtStart(reseal);
        if (publish == null) {
            // If they fail, not the defaults: the stone is not ready.
            Transactions.markRollbackOnly(transactions);
            LOGGER.error("The settings in the database failed their seal, EDS is locked and not ready unless a request unlocked it. Look into the rows named in the log, "
                    + "and seal them anew with the start mode in RUNNING.md if the change is yours.");
        }

        return publish;
    }

    /** A reseal changes the rows whose settings were checked: the memory stays as it was until the commit succeeds. */
    private void finishReseal(final MasterKeyManager manager, final Runnable publish) {
        SettingsSharing.afterRollback(transactions, () -> {
            manager.undoStartup();
            settings.loadingMasterKey(false);
            LOGGER.warn("What the start wrote was not committed, so the rows are not sealed anew: start the stone again.");
        });
        SettingsSharing.afterCommit(transactions, () -> {
            try {
                publish.run();
            } finally {
                settings.loadingMasterKey(false);
            }
        });
    }

    /** A manager of the MasterKey which takes the key of a first setup out again if the transaction does not commit. */
    private MasterKeyManager masterKeyManager() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        manager.undoUnlessCommitted(undo -> SettingsSharing.afterRollback(transactions, undo));

        return manager;
    }

    public MasterKeyResponse masterKey(final MasterKeyRequest request) {
        final MasterKeyResponse response = execute(request, this::masterKeyManager, MasterKeyResponse::new);
        accessChange(response, AccessChange.EVERYONE);
        return response;
    }

    /**
     * Starts the replacement of the MasterKey (RUNTIME.md, "Replacing the MasterKey"). The new version is loaded, the
     * job which seals the stored values anew is started, and the other stones are told, when the request is committed.
     *
     * @param request The request of the Stone Administrator
     * @return The versions
     */
    public MasterKeyRotationResponse masterKeyRotation(final MasterKeyRotationRequest request) {
        final MasterKeyRotationManager manager = new MasterKeyRotationManager(settings, entityManager);
        // Before the request runs, so that it also holds for one which ends with an Exception.
        SettingsSharing.afterRollback(transactions, manager::forgetStarted);
        final MasterKeyRotationResponse response = execute(request, () -> manager, MasterKeyRotationResponse::new);
        if (response.isOk()) {
            SettingsSharing.afterCommit(transactions, () -> {
                manager.loadStarted();
                MasterKeyRotations.tell();
                MasterKeyRotations.start();
            });
        }

        return response;
    }

    /**
     * Brings the MasterKeys of this stone to what the database says, as another stone replaced the MasterKey or went
     * on with its replacement; a new current version ends the Sessions of the connections, as they are gone.
     *
     * @return True if a replacement of the MasterKey is under way or not complete, so its job is to be taken up
     */
    public boolean reloadMasterKey() {
        final MasterKeyManager manager = new MasterKeyManager(settings, entityManager);
        final boolean changed = manager.refreshVersions();
        if ((accessChanges != null) && changed) {
            accessChanges.fire(AccessChange.EVERYONE);
        }

        return manager.replacementUnderWay();
    }

    public SanityResponse sanity(final SanityRequest request) {
        return execute(request, () -> new SanityManager(settings, entityManager), SanityResponse::new);
    }

    public AuthenticateResponse authenticated(final Authentication request) {
        return execute(request, () -> new AuthenticatedManager(settings, entityManager), AuthenticateResponse::new);
    }

    public FetchMemberResponse fetchMembers(final FetchMemberRequest request) {
        return execute(request, () -> new FetchMemberManager(settings, entityManager), FetchMemberResponse::new);
    }

    public ProcessMemberResponse processMember(final ProcessMemberRequest request) {
        final ProcessMemberManager manager = new ProcessMemberManager(settings, entityManager);
        manager.limitWrites(writes);
        final ProcessMemberResponse response = execute(request, () -> manager, ProcessMemberResponse::new);
        // Creating and inviting an account end no access; a login may end
        // the oldest Session of the account (eds.session.max.per.member).
        // The others, too, end the Sessions or the access of one Member
        // only, whom the manager names; without a name, everyone is checked.
        final Action action = (request != null) ? request.getAction() : null;
        accessChange(response, ((action == Action.CREATE) || (action == Action.INVITE)) ? null : AccessChange.ofMember(manager.touchedMemberId()));
        return response;
    }

    public FetchCircleResponse fetchCircles(final FetchCircleRequest request) {
        return execute(request, () -> new FetchCircleManager(settings, entityManager), FetchCircleResponse::new);
    }

    public ProcessCircleResponse processCircle(final ProcessCircleRequest request) {
        final ProcessCircleResponse response = execute(request, () -> {
            final ProcessCircleManager manager = new ProcessCircleManager(settings, entityManager);
            manager.limitWrites(writes);
            return manager;
        }, ProcessCircleResponse::new);
        // A new Circle ends no access; the others name their Circle.
        accessChange(response, ((request == null) || (request.getAction() == Action.CREATE)) ? null : AccessChange.of(request.getCircleId()));
        return response;
    }

    public FetchTrusteeResponse fetchTrustees(final FetchTrusteeRequest request) {
        return execute(request, () -> new FetchTrusteeManager(settings, entityManager), FetchTrusteeResponse::new);
    }

    public ProcessTrusteeResponse processTrustee(final ProcessTrusteeRequest request) {
        final ProcessTrusteeResponse response = execute(request, () -> {
            final ProcessTrusteeManager manager = new ProcessTrusteeManager(settings, entityManager);
            manager.limitWrites(writes);
            return manager;
        }, ProcessTrusteeResponse::new);
        accessChange(response, (request != null) ? AccessChange.of(request.getCircleId()) : null);
        return response;
    }
}
