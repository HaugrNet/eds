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
package net.haugr.eds.core.setup;

import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.Sealed;
import net.haugr.eds.core.model.entities.TrusteeEntity;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import jakarta.persistence.EntityManager;

/**
 * <p>For the tests which write a covered column of a sealed row with SQL (a
 * native statement doesn't make the seal): they seal the rows anew, as an
 * operator's tool would, which is what the one-shot start mode does in a
 * running system. A test which is about the seal fails does the SQL and then
 * doesn't call this.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class Seals {

    private Seals() {
        // Utility class.
    }

    /**
     * Reads the stored seal of a row.
     *
     * @param entityManager The entity manager
     * @param table         The table, a constant of the tests
     * @param id            The ID of the row
     * @return The seal as it is stored
     */
    public static String seal(final EntityManager entityManager, final String table, final long id) {
        return (String) entityManager.createNativeQuery("SELECT row_mac FROM " + table + " WHERE id = ?")
                .setParameter(1, id).getSingleResult();
    }

    /**
     * Seals one row anew, whatever it holds.
     *
     * @param entityManager The entity manager
     * @param type          The sealed entity
     * @param id            The ID of the row
     * @param <T>           The type of the entity
     */
    public static <T extends Sealed> void reseal(final EntityManager entityManager, final Class<T> type, final long id) {
        entityManager.flush();
        entityManager.clear();
        RowSealListener.withoutCheck(() -> entityManager.find(type, id).reseal());
        entityManager.flush();
        entityManager.clear();
    }

    /**
     * Seals every member, trustee, invitation, circle, feature, circle feature, Data Object (metadata) and entry anew, whatever they hold.
     *
     * @param entityManager The entity manager
     */
    public static void resealAll(final EntityManager entityManager) {
        entityManager.flush();
        entityManager.clear();
        RowSealListener.withoutCheck(() -> {
            resealAll(entityManager.createQuery("select m from MemberEntity m", MemberEntity.class).getResultList());
            resealAll(entityManager.createQuery("select t from TrusteeEntity t", TrusteeEntity.class).getResultList());
            resealAll(entityManager.createQuery("select i from InvitationEntity i", InvitationEntity.class).getResultList());
            resealAll(entityManager.createQuery("select c from CircleEntity c", CircleEntity.class).getResultList());
            resealAll(entityManager.createQuery("select f from FeatureEntity f", FeatureEntity.class).getResultList());
            resealAll(entityManager.createQuery("select c from CircleFeatureEntity c", CircleFeatureEntity.class).getResultList());
            resealAll(entityManager.createQuery("select m from MetadataEntity m", MetadataEntity.class).getResultList());
            resealAll(entityManager.createQuery("select e from EntryEntity e", EntryEntity.class).getResultList());
        });
        entityManager.flush();
        entityManager.clear();
    }

    /**
     * Seals one Member anew on a connection of its own, in the transaction
     * of the connection: for the tests which write a covered column of a
     * Member with SQL while a request waits for the row.
     *
     * @param connection The connection, of the transaction which wrote the row
     * @param id         The ID of the Member
     * @throws SQLException if the row can't be read or written
     */
    public static void resealMember(final Connection connection, final long id) throws SQLException {
        final MemberEntity member = new MemberEntity();
        try (PreparedStatement select = connection.prepareStatement("SELECT external_id, name, member_role, key_algorithm, public_key, external_key, salt, "
                + "invitation_expire, must_change_passphrase, recovery_key, stone_administrator, display_name, avatar, pbe_algorithm, pbe_iterations FROM eds_members WHERE id = ?")) {
            select.setLong(1, id);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("No Member " + id);
                }
                member.setExternalId(row.getString(1));
                member.setName(row.getString(2));
                member.setMemberRole(MemberRole.valueOf(row.getString(3)));
                member.setKeyAlgorithm(KeyAlgorithm.valueOf(row.getString(4)));
                member.setPublicKey(row.getString(5));
                member.setMemberKey(row.getString(6));
                member.setSalt(row.getString(7));
                member.setInvitationExpire((row.getTimestamp(8) == null) ? null : row.getTimestamp(8).toLocalDateTime());
                member.setMustChangePassphrase(row.getBoolean(9));
                member.setRecoveryKey(row.getString(10));
                member.setDisplayName(row.getString(12));
                member.setAvatar(row.getString(13));
                member.setPbeAlgorithm(KeyAlgorithm.valueOf(row.getString(14)));
                member.setPbeIterations(row.getInt(15));
                if (row.getBoolean(11)) {
                    member.markStoneAdministrator();
                }
            }
        }
        member.setId(id);
        member.reseal();
        try (PreparedStatement update = connection.prepareStatement("UPDATE eds_members SET row_mac = ? WHERE id = ?")) {
            update.setString(1, member.getRowMac());
            update.setLong(2, id);
            update.executeUpdate();
        }
    }

    /**
     * Seals one Member anew, as {@link #resealMember(Connection, long)}, for a
     * Member which a test just inserted with SQL.
     *
     * @param connection The connection, of the transaction which wrote the row
     * @param externalId The external ID of the Member
     * @throws SQLException if the row can't be read or written
     */
    public static void resealMember(final Connection connection, final String externalId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT id FROM eds_members WHERE external_id = ?")) {
            select.setString(1, externalId);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("No Member " + externalId);
                }
                resealMember(connection, row.getLong(1));
            }
        }
    }

    /**
     * Seals one Circle anew on a connection of its own, in the transaction of the connection, for the tests which write
     * the date of the rotation, or a name, with SQL. The date is brought to whole seconds in the row too, as the entity does, so
     * the stored value is the sealed one on every database.
     *
     * @param connection The connection, of the transaction which wrote the row
     * @param id         The ID of the Circle
     * @throws SQLException if the row can't be read or written
     */
    public static void resealCircle(final Connection connection, final long id) throws SQLException {
        final CircleEntity circle = new CircleEntity();
        try (PreparedStatement select = connection.prepareStatement("SELECT external_id, rotate_circle_key_due, name, avatar, chamber, external_key FROM eds_circles WHERE id = ?")) {
            select.setLong(1, id);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("No Circle " + id);
                }
                circle.setExternalId(row.getString(1));
                circle.setRotateCircleKeyDue((row.getTimestamp(2) == null) ? null : row.getTimestamp(2).toLocalDateTime());
                circle.setName(row.getString(3));
                circle.setAvatar(row.getString(4));
                circle.setChamber(row.getInt(5) == 1);
                circle.setCircleKey(row.getBytes(6));
            }
        }
        circle.setId(id);
        circle.reseal();
        try (PreparedStatement update = connection.prepareStatement("UPDATE eds_circles SET rotate_circle_key_due = ?, row_mac = ? WHERE id = ?")) {
            update.setTimestamp(1, (circle.getRotateCircleKeyDue() == null) ? null : java.sql.Timestamp.valueOf(circle.getRotateCircleKeyDue()));
            update.setString(2, circle.getRowMac());
            update.setLong(3, id);
            update.executeUpdate();
        }
    }

    /**
     * Seals one Circle anew, as {@link #resealCircle(Connection, long)}, for a Circle which a test just inserted with SQL.
     *
     * @param connection The connection, of the transaction which wrote the row
     * @param externalId The external ID of the Circle
     * @throws SQLException if the row can't be read or written
     */
    public static void resealCircle(final Connection connection, final String externalId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT id FROM eds_circles WHERE external_id = ?")) {
            select.setString(1, externalId);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("No Circle " + externalId);
                }
                resealCircle(connection, row.getLong(1));
            }
        }
    }

    /**
     * Seals one row of the metadata anew on a connection of its own, in the transaction of the connection, for the tests which
     * write the Circle, the folder, the type or the external ID of a Data Object with SQL.
     *
     * @param connection The connection, of the transaction which wrote the row
     * @param externalId The external ID of the Data Object
     * @throws SQLException if the row can't be read or written
     */
    public static void resealMetadata(final Connection connection, final String externalId) throws SQLException {
        final MetadataEntity metadata = new MetadataEntity();
        final long id;
        try (PreparedStatement select = connection.prepareStatement("SELECT id, parent_id, circle_id, datatype_id FROM eds_metadata WHERE external_id = ?")) {
            select.setString(1, externalId);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("No Data Object " + externalId);
                }
                id = row.getLong(1);
                metadata.setParentId((row.getObject(2) == null) ? null : row.getLong(2));
                metadata.setCircle(withId(new CircleEntity(), row.getLong(3)));
                metadata.setType(withId(new DataTypeEntity(), row.getLong(4)));
            }
        }
        metadata.setId(id);
        metadata.setExternalId(externalId);
        metadata.reseal();
        try (PreparedStatement update = connection.prepareStatement("UPDATE eds_metadata SET row_mac = ? WHERE id = ?")) {
            update.setString(1, metadata.getRowMac());
            update.setLong(2, id);
            update.executeUpdate();
        }
    }

    private static <T extends EDSEntity> T withId(final T entity, final long id) {
        entity.setId(id);
        return entity;
    }

    private static void resealAll(final List<? extends Sealed> rows) {
        rows.forEach(Sealed::reseal);
    }
}
