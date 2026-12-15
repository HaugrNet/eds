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

import jakarta.persistence.Query;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The stored bytes of a Circle after a write which the storage ceiling
 * refused, as the stone runs it: through the {@link ShareBean}, with a
 * registry of the transaction whose rollback-only mark the test honours as
 * the container does.</p>
 *
 * <p>A write of content holds its change of the stored bytes of the Circle
 * until its Trustee rows are held (PLAN.md, The order of the locks), and a
 * refused write drops the held change with its DAO, while the parts it wrote
 * stay in the transaction until it is rolled back. So the rollback is now the
 * only thing which keeps the stored bytes equal to the sum of the parts after
 * a refusal: a manager which stops marking the transaction for rollback only
 * (or a Bean which catches a refusal and goes on) leaves the two apart, and
 * these tests are red then. Each test fails if its Bean does not mark.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StoredBytesAfterRefusalTest extends DatabaseSetup {

    private static final String STORED_BYTES = "SELECT s.stored_bytes FROM eds_circle_storage s JOIN eds_circles c ON c.id = s.circle_id WHERE c.external_id = ?";
    private static final String SUM_OF_PARTS = "SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id "
            + "JOIN eds_metadata m ON m.id = d.metadata_id JOIN eds_circles c ON c.id = m.circle_id WHERE c.external_id = ?";
    private static final String OBJECTS = "SELECT s.object_count FROM eds_circle_storage s JOIN eds_circles c ON c.id = s.circle_id WHERE c.external_id = ?";
    private static final String ALL_COLUMNS = "SELECT COALESCE(SUM(stored_bytes), 0), COALESCE(SUM(object_count), 0) FROM eds_circle_storage";
    private static final String ALL_ROWS = "SELECT (SELECT COUNT(*) FROM eds_metadata), (SELECT COUNT(*) FROM eds_circles), (SELECT COUNT(*) FROM eds_circle_features)";
    private static final String BOARD = "ceilingboard";
    private static final String DECLARATION = "{\"feature\": \"" + BOARD + "\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"size\": 100}}}";

    @Test
    void testAnUploadRefusedAfterItWroteLeavesTheStoredBytesAsTheParts() {
        final Marks registry = new Marks();
        final byte[] token = login();
        final ShareBean plain = new ShareBean(entityManager, settings, registry);
        final String objectId = added(plain, "refused upload", 0);
        commit();
        try {
            // Room for the content by the length it has before it is stored, not once it is, with the header and the tag.
            final ShareBean capped = new ShareBean(entityManager, capped(10_000), registry);
            final long before = stored();
            final long objectsBefore = objects();
            final ProcessDataResponse refused = capped.uploadContent(token, objectId, streamOf(generateData(9_990)), -1, null);

            assertRefusedAndRolledBack(registry, refused, before, objectsBefore);
        } finally {
            removeCommitted(plain, List.of(objectId));
        }
    }

    @Test
    void testAnAddRefusedByTheCeilingLeavesTheStoredBytesAsTheParts() {
        final Marks registry = new Marks();
        final ShareBean plain = new ShareBean(entityManager, settings, registry);
        final String objectId = added(plain, "ceiling for the add", 100);
        commit();
        try {
            final ShareBean capped = new ShareBean(entityManager, capped(100), registry);
            final long before = stored();
            final long objectsBefore = objects();
            final ProcessDataResponse refused = capped.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "refused add", 15_000));

            assertRefusedAndRolledBack(registry, refused, before, objectsBefore);
        } finally {
            removeCommitted(plain, List.of(objectId));
        }
    }

    @Test
    void testAThumbnailRefusedAfterItDeletedTheOldOneLeavesTheStoredBytesAsTheParts() {
        final Marks registry = new Marks();
        final byte[] token = login();
        final ShareBean plain = new ShareBean(entityManager, settings, registry);
        final String objectId = added(plain, "thumbnailed", 100);
        assertTrue(plain.storeThumbnail(token, objectId, "image/png", new byte[] { 1, 2, 3 }).isOk());
        commit();
        try {
            // The old thumbnail is deleted before the new one is checked: that change of the stored bytes is the one at risk.
            final ShareBean capped = new ShareBean(entityManager, capped(1_000), registry);
            final long before = stored();
            final long objectsBefore = objects();
            final ProcessDataResponse refused = capped.storeThumbnail(token, objectId, "image/png", generateData(4_000));

            assertRefusedAndRolledBack(registry, refused, before, objectsBefore);
        } finally {
            removeCommitted(plain, List.of(objectId));
        }
    }

    /** Criteria 7 and 9: an empty folder refused by the ceiling leaves both columns and the rows as they were. */
    @Test
    void testAFolderRefusedByTheCeilingLeavesBothColumnsAsTheyWere() {
        final Marks registry = new Marks();
        commit();
        final List<Long> before = everything();
        final ShareBean capped = new ShareBean(entityManager, capped(SchemaManager.OBJECT_BYTES - 1), registry);
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "refused folder", 0);
        request.setTypeName(Constants.FOLDER_TYPENAME);

        final ProcessDataResponse refused = capped.processData(request);

        assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(registry.rollbackOnly, "The refused request didn't mark its transaction for rollback only");
        rollBackAsTheContainerDoes(registry);
        assertEquals(before, everything());
    }

    /** Criteria 7 and 9: a Circle refused by the ceiling, which counts more than one object, leaves nothing of itself. */
    @Test
    void testACircleRefusedByTheCeilingLeavesBothColumnsAsTheyWere() {
        final Marks registry = new Marks();
        commit();
        final List<Long> before = everything();
        final ManagementBean capped = new ManagementBean(entityManager, capped((SchemaManager.CIRCLE_OBJECTS - 1) * SchemaManager.OBJECT_BYTES), registry);
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName("refused circle");

        final ProcessCircleResponse refused = capped.processCircle(request);

        assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(registry.rollbackOnly, "The refused request didn't mark its transaction for rollback only");
        rollBackAsTheContainerDoes(registry);
        assertEquals(before, everything());
    }

    /**
     * Criteria 7 and 9: an enable of a feature whose hidden folder does not fit leaves nothing; an enable which creates
     * nothing, as the feature is in the Circle, changes no count and is not refused, also above the ceiling.
     */
    @Test
    void testAnEnableRefusedByTheCeilingLeavesBothColumnsAsTheyWere() {
        final Marks registry = new Marks();
        final byte[] admin = login(Constants.ADMIN_ACCOUNT);
        final byte[] member = login();
        final FeatureBean plain = new FeatureBean(entityManager, settings, registry);
        assertTrue(plain.putFeature(admin, BOARD, DECLARATION).isOk());
        commit();
        try {
            final List<Long> before = everything();
            final FeatureBean capped = new FeatureBean(entityManager, capped(SchemaManager.OBJECT_BYTES - 1), registry);

            final CircleFeatureResponse refused = capped.setCircleFeature(member, CIRCLE_1_ID, BOARD, FeatureState.ON);

            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertTrue(registry.rollbackOnly, "The refused request didn't mark its transaction for rollback only");
            rollBackAsTheContainerDoes(registry);
            assertEquals(before, everything());

            // Enabled, and then enabled again above the ceiling: nothing is created, so nothing is refused or changed.
            assertTrue(plain.setCircleFeature(member, CIRCLE_1_ID, BOARD, FeatureState.ON).isOk());
            commit();
            final List<Long> enabled = everything();
            final FeatureBean over = new FeatureBean(entityManager, capped(-1), registry);
            final CircleFeatureResponse again = over.setCircleFeature(member, CIRCLE_1_ID, BOARD, FeatureState.ON);
            assertTrue(again.isOk(), again.getReturnMessage());
            assertEquals(enabled, everything());
        } finally {
            if (entityManager.getTransaction().isActive()) {
                entityManager.getTransaction().rollback();
            }
            entityManager.clear();
            entityManager.getTransaction().begin();
            plain.removeCircleFeature(member, CIRCLE_1_ID, BOARD);
            plain.deleteFeature(admin, BOARD);
            commit();
        }
    }

    /** A refusal for the ceiling, the transaction marked, and, once it is rolled back as the container does, the stored bytes as they were and as the parts. */
    private void assertRefusedAndRolledBack(final Marks registry, final ProcessDataResponse refused, final long before,
                                             final long objectsBefore) {
        assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(registry.rollbackOnly, "The refused request didn't mark its transaction for rollback only");
        rollBackAsTheContainerDoes(registry);
        assertEquals(before, stored());
        assertEquals(parts(), stored(), "The stored bytes are not the sum of the parts after the refusal");
        assertEquals(objectsBefore, objects(), "The object count is not as it was after the refusal");
    }

    /** The ceiling, above what is stored now by the room. */
    private Settings capped(final long room) {
        final Settings capped = newSettings();
        capped.set(StandardSetting.DATA_MAX_TOTAL_SIZE.getKey(), String.valueOf(new CommonDao(entityManager).storedBytes() + room));
        return capped;
    }

    private String added(final ShareBean bean, final String name, final int bytes) {
        final ProcessDataResponse added = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, bytes));
        assertTrue(added.isOk(), added.getReturnMessage());
        return added.getDataId();
    }

    private byte[] login() {
        return login(MEMBER_1);
    }

    private byte[] login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        return prepareManagementBean().processMember(request).getSession();
    }

    private void commit() {
        entityManager.getTransaction().commit();
        entityManager.getTransaction().begin();
    }

    private void rollBackAsTheContainerDoes(final Marks registry) {
        entityManager.getTransaction().rollback();
        entityManager.clear();
        entityManager.getTransaction().begin();
        registry.rollbackOnly = false;
    }

    /** The content as a stream, made here so that no test body holds a resource it never has to close. */
    private static InputStream streamOf(final byte[] data) {
        return new ByteArrayInputStream(data);
    }

    /** What the test committed is deleted again, in a transaction of its own, so the other tests find the database as it was. */
    private void removeCommitted(final ShareBean bean, final List<String> dataIds) {
        if (entityManager.getTransaction().isActive()) {
            entityManager.getTransaction().rollback();
        }
        entityManager.clear();
        entityManager.getTransaction().begin();
        for (final String dataId : dataIds) {
            final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            delete.setAction(Action.DELETE);
            delete.setDataId(dataId);
            bean.processData(delete);
        }
        commit();
    }

    private long stored() {
        return number(STORED_BYTES, CIRCLE_1_ID);
    }

    private long parts() {
        return number(SUM_OF_PARTS, CIRCLE_1_ID);
    }

    private long objects() {
        return number(OBJECTS, CIRCLE_1_ID);
    }

    /** Both columns of all Circles and the rows of the objects, Circles and enabled features, as they are now. */
    private List<Long> everything() {
        final Object[] columns = (Object[]) entityManager.createNativeQuery(ALL_COLUMNS).getSingleResult();
        final Object[] rows = (Object[]) entityManager.createNativeQuery(ALL_ROWS).getSingleResult();
        return List.of(((Number) columns[0]).longValue(), ((Number) columns[1]).longValue(), ((Number) rows[0]).longValue(),
                ((Number) rows[1]).longValue(), ((Number) rows[2]).longValue());
    }

    private long number(final String sql, final String circleId) {
        final Query query = entityManager.createNativeQuery(sql);
        if (circleId != null) {
            query.setParameter(1, circleId);
        }
        return ((Number) query.getSingleResult()).longValue();
    }

    /** The registry of the transaction: it only records the rollback-only mark of the Bean. */
    private static final class Marks implements TransactionSynchronizationRegistry {

        private final Map<Object, Object> resources = new HashMap<>();
        private boolean rollbackOnly = false;

        @Override
        public Object getTransactionKey() {
            return this;
        }

        @Override
        public void putResource(final Object key, final Object value) {
            resources.put(key, value);
        }

        @Override
        public Object getResource(final Object key) {
            return resources.get(key);
        }

        @Override
        public void registerInterposedSynchronization(final Synchronization sync) {
            // Not needed here.
        }

        @Override
        public int getTransactionStatus() {
            return rollbackOnly ? Status.STATUS_MARKED_ROLLBACK : Status.STATUS_ACTIVE;
        }

        @Override
        public void setRollbackOnly() {
            rollbackOnly = true;
        }

        @Override
        public boolean getRollbackOnly() {
            return rollbackOnly;
        }
    }
}
