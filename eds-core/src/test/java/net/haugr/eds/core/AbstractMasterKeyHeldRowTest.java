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

import static org.junit.jupiter.api.Assertions.fail;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * <p>What the two tests of a row which is held while the MasterKey is replaced
 * share: a database for each test, as the replacement is committed to it, with
 * a Data Object and a replacement which is started, and the job.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractMasterKeyHeldRowTest extends AbstractCommittedRequestsTest {

    protected static final int NEXT = 2;
    protected static final String HOLD_OBJECT = "SELECT row_mac FROM eds_metadata WHERE id = ? FOR UPDATE";

    /** The Data Object whose row is held: its internal ID, and what the log names it. */
    protected long object;
    protected String objectName;

    abstract LockDatabase freshDatabase() throws SQLException;

    @BeforeEach
    void startTheReplacement() throws SQLException {
        use(freshDatabase());
        final String dataId = ok(send(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "the held object", 10))).getDataId();
        object = idOf(MetadataEntity.class, dataId);
        objectName = "eds_metadata " + dataId + " of the Circle " + CIRCLE_1_ID;

        MasterKey.setNewerDelayMillis(0);
        MasterKey.getInstance().setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKeyRotationRequest start = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
        ok(inTransaction(em -> prepareManagementBean(em, settings).masterKeyRotation(start)));
    }

    @AfterEach
    void putBackWhatTheTestSet() throws SQLException {
        System.clearProperty(LockTimeout.PROPERTY);
        settings.set(StandardSetting.STREAM_TRANSACTION_TIMEOUT, StandardSetting.STREAM_TRANSACTION_TIMEOUT.getValue());
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.setNewerDelayMillis(MasterKey.DEFAULT_NEWER_DELAY_MILLIS);
        removeTheDatabase();
    }

    /** The job, each step in a transaction and with an entity manager of its own. */
    protected MasterKeyRotationJob job(final Consumer<Integer> flipped) {
        return job(new MasterKeyRotationJob.Steps() {
            @Override
            public <T> T run(final Function<MasterKeyRotationManager, T> work) {
                return inTransaction(em -> work.apply(new MasterKeyRotationManager(settings, em)));
            }
        }, flipped);
    }

    protected static MasterKeyRotationJob job(final MasterKeyRotationJob.Steps steps, final Consumer<Integer> flipped) {
        return new MasterKeyRotationJob(steps, new MasterKeyRotationJob.Events() {
            @Override
            public void flipped(final int version) {
                MasterKey.getInstance().switchTo(version);
                flipped.accept(version);
            }

            @Override
            public void retired(final List<Integer> versions) {
                versions.forEach(MasterKey.getInstance()::retire);
            }
        }, batches -> { }, 0, millis -> { });
    }

    protected MasterKeyRotationManager.Left left() {
        return inTransaction(em -> new MasterKeyRotationManager(settings, em).left(NEXT));
    }

    protected String sealOfTheObject() {
        return inTransaction(em -> (String) em.createNativeQuery("SELECT row_mac FROM eds_metadata WHERE id = ?").setParameter(1, object).getSingleResult());
    }

    /** Writes a seal in the row of the object, as a writer which didn't know of the new version yet. */
    protected void writeTheSeal(final String seal) {
        inTransaction(em -> em.createNativeQuery("UPDATE eds_metadata SET row_mac = ? WHERE id = ?").setParameter(1, seal).setParameter(2, object).executeUpdate());
    }

    /** Holds the row of the object in a transaction of the connection, and answers its seal. */
    protected String hold(final Connection connection, final String statement) throws SQLException {
        connection.setAutoCommit(false);
        try (PreparedStatement select = connection.prepareStatement(statement)) {
            select.setLong(1, object);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    fail("The object is gone.");
                }
                return row.getString(1);
            }
        }
    }
}
