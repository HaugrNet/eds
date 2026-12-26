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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.function.Consumer;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.Externable;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.Sealed;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterAll;

/**
 * <p>What the tests share which send real requests, each in a transaction of
 * its own, to a database of their own, as they commit: the requests they send,
 * the step of the job which replaces the MasterKey for one row, and the look at
 * a row as another request reads it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractCommittedRequestsTest extends DatabaseSetup {

    /** How long a request may take, in seconds. */
    protected static final int WAIT_SECONDS = 60;
    /** The version of the MasterKey which {@link #addTheNextMasterKey} loads beside the current one. */
    protected static final int NEXT = 2;

    private static LockDatabase database;

    /**
     * Sets the database the tests run on.
     *
     * @param lockDatabase The database, which is removed after the tests of the class
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
    }

    protected static LockDatabase database() {
        return database;
    }

    @AfterAll
    static void removeTheDatabase() throws SQLException {
        if (database != null) {
            database.factory().close();
            database.drop();
            database = null;
        }
    }

    /** Runs the work in a transaction of its own, which is committed, but for a request which was refused: that is rolled back, as the stone does. */
    protected static <T> T inTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = database.factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                if (!(result instanceof final EDSResponse response) || response.isOk()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                rollbackIfActive(em);
            }
        }
    }

    protected static void rollbackIfActive(final EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
    }

    protected static <T extends EDSResponse> T ok(final T response) {
        assertTrue(response.isOk(), response.getReturnMessage());

        return response;
    }

    /** The request in the given transaction, which is left open. */
    protected ProcessMemberResponse send(final EntityManager em, final ProcessMemberRequest request) {
        return prepareManagementBean(em, settings).processMember(request);
    }

    protected ProcessDataResponse send(final EntityManager em, final ProcessDataRequest request) {
        return prepareShareBean(em, settings).processData(request);
    }

    protected ProcessMemberResponse send(final ProcessMemberRequest request) {
        return inTransaction(em -> send(em, request));
    }

    protected ProcessDataResponse send(final ProcessDataRequest request) {
        return inTransaction(em -> send(em, request));
    }

    protected static ProcessMemberRequest member(final String account, final Action action, final Consumer<ProcessMemberRequest> more) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(action);
        more.accept(request);

        return request;
    }

    protected static ProcessDataRequest data(final Action action, final String dataId, final Consumer<ProcessDataRequest> more) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(dataId);
        more.accept(request);

        return request;
    }

    protected static ProcessTrusteeRequest trustee(final String account, final Action action, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(action);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(memberId);
        request.setTrustLevel(level);

        return request;
    }

    /** A new account with the passphrase of the tests, as it is once its Member has chosen it; its ID. */
    protected String newMember(final String name) {
        return inTransaction(em -> {
            final String id = ok(send(em, member(Constants.ADMIN_ACCOUNT, Action.CREATE, request -> {
                request.setNewAccountName(name);
                request.setNewCredential(credentialOf(name));
            }))).getMemberId();
            new CommonDao(em).find(MemberEntity.class, id).setMustChangePassphrase(false);

            return id;
        });
    }

    /** A new folder in the root of the first Circle; its ID. */
    protected String newFolder(final String name) {
        return ok(send(data(Action.ADD, null, request -> {
            request.setCircleId(CIRCLE_1_ID);
            request.setDataName(name);
            request.setTypeName(Constants.FOLDER_TYPENAME);
        }))).getDataId();
    }

    protected byte[] session(final String account) {
        return ok(send(member(account, Action.LOGIN, request -> { }))).getSession();
    }

    /** Loads the next MasterKey beside the current one, as the start of a replacement does. */
    protected static void addTheNextMasterKey() {
        final MasterKey masterKey = MasterKey.getInstance();
        assertTrue(masterKey.addVersion(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), NEXT, masterKey.getKcv()));
    }

    /** The step of the job which seals one row anew with the version, and passes over a row which is held; how many it sealed. */
    protected int sweep(final EntityManager em, final MasterKeyRotationManager.Table table, final long id, final int version) {
        return new MasterKeyRotationManager(settings, em).rewrap(table, version, id - 1, 1).changed();
    }

    /** The internal ID of the row of the external one. */
    protected static long idOf(final Class<? extends Externable> entity, final String externalId) {
        return inTransaction(em -> new CommonDao(em).find(entity, externalId).getId());
    }

    /** The row is loaded as another request does, which fails if its seal doesn't hold; its seal, which begins with the version of the MasterKey. */
    protected static <E extends EDSEntity & Sealed> String assertLoads(final String after, final Class<E> entity, final long id) {
        return inTransaction(em -> {
            final E row = em.find(entity, id);
            assertEquals(Boolean.TRUE, row.isSealed(), "The seal of the row after: " + after);

            return row.getRowMac();
        });
    }
}
