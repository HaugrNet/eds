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

import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class GenerateTestData {

    private final Settings settings = Settings.getInstance();
    private final Crypto crypto = new Crypto(settings);
    private int trustees = 0;

    public String prepareTestData() {
        final StringBuilder builder = new StringBuilder(20000);
        append(builder, "-- =============================================================================");
        append(builder, "-- Following is TEST data, and should not be added in a PRODUCTION environment");
        append(builder, "-- -----------------------------------------------------------------------------");
        append(builder, "-- Unfortunately, JPA only allow setting 3 scripts when creating the database,");
        append(builder, "-- the first is the actual model, which contain what is needed to setup the");
        append(builder, "-- database, including all tables, views, procedures, constraints, etc. The");
        append(builder, "-- second script is for the data (this one), but as we both need to have data");
        append(builder, "-- for production and for testing, we're adding it all here. The final script");
        append(builder, "-- is for destroying the database, which is needed of you have a real database");
        append(builder, "-- and not just an in-memory database.");
        append(builder, "-- =============================================================================");
        append(builder, "");
        append(builder, "-- For the testing, we're persisting the Settings also, it is not really needed,");
        append(builder, "-- but it helps with ensuring that all corners of EDS is being checked.");
        append(builder, "INSERT INTO eds_settings (name, setting, row_mac) VALUES");
        appendSettings(builder);

        append(builder, "");
        append(builder, "-- Default Administrator User, it is set at the first request to the System, and");
        append(builder, "-- is thus needed for loads of tests. Remaining Accounts is for \"member1\" to");
        append(builder, "-- \"member5\", which is all used as part of the tests.");
        append(builder, "INSERT INTO eds_masterkey (version, kcv, kdf_salt, kdf_iterations) VALUES");
        append(builder, "    (1, '" + MasterKey.getInstance().getKcv() + "', '"
                + java.util.Base64.getEncoder().encodeToString(DatabaseSetup.testKdfSalt()) + "', " + DatabaseSetup.TEST_KDF_ITERATIONS + ");");
        append(builder, "");
        append(builder, "INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_algorithm, pbe_iterations, key_algorithm, public_key, private_key, member_role, "
                + "stone_administrator, display_name, row_mac) VALUES");

        final MemberKeyPair keyPair = MemberKeyPair.generate(settings.getAsymmetricAlgorithm());
        createAndAppendMember(builder, DatabaseSetup.ADMIN_ID, Constants.ADMIN_ACCOUNT, keyPair, MemberRole.ADMIN, ',');
        final MemberKeyPair keyPair1 = MemberKeyPair.generate(settings.getAsymmetricAlgorithm());
        createAndAppendMember(builder, DatabaseSetup.MEMBER_1_ID, DatabaseSetup.MEMBER_1, keyPair1, MemberRole.STANDARD, ',');
        final MemberKeyPair keyPair2 = MemberKeyPair.generate(settings.getAsymmetricAlgorithm());
        createAndAppendMember(builder, DatabaseSetup.MEMBER_2_ID, DatabaseSetup.MEMBER_2, keyPair2, MemberRole.STANDARD, ',');
        final MemberKeyPair keyPair3 = MemberKeyPair.generate(settings.getAsymmetricAlgorithm());
        createAndAppendMember(builder, DatabaseSetup.MEMBER_3_ID, DatabaseSetup.MEMBER_3, keyPair3, MemberRole.STANDARD, ',');
        final MemberKeyPair keyPair4 = MemberKeyPair.generate(settings.getAsymmetricAlgorithm());
        createAndAppendMember(builder, DatabaseSetup.MEMBER_4_ID, DatabaseSetup.MEMBER_4, keyPair4, MemberRole.STANDARD, ',');
        final MemberKeyPair keyPair5 = MemberKeyPair.generate(settings.getAsymmetricAlgorithm());
        createAndAppendMember(builder, DatabaseSetup.MEMBER_5_ID, DatabaseSetup.MEMBER_5, keyPair5, MemberRole.STANDARD, ';');

        append(builder, "");
        append(builder, "-- Default, we have 3 Circles as part of the test setup, using the very");
        append(builder, "-- imaginative names, 'circle1' to 'circle3'.");
        append(builder, "");
        append(builder, "INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton, row_mac) VALUES");
        append(builder, "    " + circleRow(1, DatabaseSetup.CIRCLE_1_ID, DatabaseSetup.CIRCLE_1) + ",");
        append(builder, "    " + circleRow(2, DatabaseSetup.CIRCLE_2_ID, DatabaseSetup.CIRCLE_2) + ",");
        append(builder, "    " + circleRow(3, DatabaseSetup.CIRCLE_3_ID, DatabaseSetup.CIRCLE_3) + ";");
        append(builder, "");
        append(builder, "-- Each Circle has its row of stored bytes, and counts its weight in objects, its one root folder included.");
        append(builder, "INSERT INTO eds_circle_storage (circle_id, object_count) VALUES (1, " + SchemaManager.CIRCLE_OBJECTS + "), (2, "
                + SchemaManager.CIRCLE_OBJECTS + "), (3, " + SchemaManager.CIRCLE_OBJECTS + ");");
        append(builder, "");
        append(builder, "-- For each Circle, we need to have a unique Key, but with the same settings.");
        // The rows get the IDs 1 to 3 in the order of the statement, and the seal covers the ID.
        append(builder, "INSERT INTO eds_keys (circle_id, algorithm, status, row_mac) VALUES");
        append(builder, "    " + keyRow(1) + ",");
        append(builder, "    " + keyRow(2) + ",");
        append(builder, "    " + keyRow(3) + ";");
        append(builder, "");
        append(builder, "-- For each Circle, we need to have root folder for all data. A root is its own parent.");
        append(builder, "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower, row_mac) VALUES");
        append(builder, "    " + rootRow(1) + ",");
        append(builder, "    " + rootRow(2) + ",");
        append(builder, "    " + rootRow(3) + ";");
        append(builder, "");
        append(builder, "-- With the Members created, and the Circles and Keys added, it is possible to");
        append(builder, "-- also create a number of Trustees, in this case we add Member 1-3 to Circle 1,");
        append(builder, "-- Member 1-4 to Circle 2 and Member 2-5 to Circle 3.");
        append(builder, "-- The Trust Level is different for each Member.");
        append(builder, "INSERT INTO eds_trustees (member_id, circle_id, key_id, trust_level, circle_key, row_mac) VALUES");

        final SecretEDSKey edsKey1 = Crypto.generateSymmetricKey(settings.getSymmetricAlgorithm());
        final SecretEDSKey edsKey2 = Crypto.generateSymmetricKey(settings.getSymmetricAlgorithm());
        final SecretEDSKey edsKey3 = Crypto.generateSymmetricKey(settings.getSymmetricAlgorithm());
        createAndAppendTrustee(builder, 2, keyPair1, 1, 1, edsKey1, TrustLevel.ADMIN, ',');
        createAndAppendTrustee(builder, 3, keyPair2, 1, 1, edsKey1, TrustLevel.WRITE, ',');
        createAndAppendTrustee(builder, 4, keyPair3, 1, 1, edsKey1, TrustLevel.READ, ',');
        createAndAppendTrustee(builder, 2, keyPair1, 2, 2, edsKey2, TrustLevel.ADMIN, ',');
        createAndAppendTrustee(builder, 3, keyPair2, 2, 2, edsKey2, TrustLevel.WRITE, ',');
        createAndAppendTrustee(builder, 4, keyPair3, 2, 2, edsKey2, TrustLevel.READ, ',');
        createAndAppendTrustee(builder, 5, keyPair4, 2, 2, edsKey2, TrustLevel.ADMIN, ',');
        createAndAppendTrustee(builder, 3, keyPair2, 3, 3, edsKey3, TrustLevel.WRITE, ',');
        createAndAppendTrustee(builder, 4, keyPair3, 3, 3, edsKey3, TrustLevel.WRITE, ',');
        createAndAppendTrustee(builder, 5, keyPair4, 3, 3, edsKey3, TrustLevel.ADMIN, ',');
        createAndAppendTrustee(builder, 6, keyPair5, 3, 3, edsKey3, TrustLevel.READ, ';');

        return builder.toString();
    }

    private static void appendSettings(final StringBuilder builder) {
        // Every setting is sealed, and one row more holds the seal of their names (SettingsSeal). The rows get their
        // IDs from the database in the order of the statement, starting at 1, and the seal covers the ID.
        final List<String> names = new ArrayList<>();
        long id = 0;
        for (final StandardSetting setting : StandardSetting.values()) {
            names.add(setting.getKey());
            append(builder, "    (" + settingRow(++id, setting.getKey(), setting.getValue()) + "),");
        }
        append(builder, "    (" + settingRow(id + 1, SettingsSeal.MANIFEST, SettingsSeal.manifestOf(names)) + ");");
    }

    private void createAndAppendMember(final StringBuilder builder, final String externalId, final String name, final MemberKeyPair keyPair, final MemberRole role, final char delimiter) {
        // Must match AbstractManager: random salt protected by the MasterKey,
        // and the private keys double wrapped, with AADs binding them to the
        // Member.
        final byte[] salt = DatabaseSetup.generateData(16);
        final SecretEDSKey secretKey = crypto.generatePasswordKey(settings.getPasswordAlgorithm(), DatabaseSetup.credentialOf(name), salt, settings.getPasswordIterations());
        final String publicKey = keyPair.getPublic().armored();
        final byte[] innerAad = Crypto.stringToBytes("eds/member/key|" + externalId + '|' + settings.getAsymmetricAlgorithm());
        final String outerAad = "eds/member/key-outer|" + externalId + '|' + settings.getAsymmetricAlgorithm();
        final String privateKey = crypto.protectPrivateKeys(secretKey, innerAad, outerAad, keyPair);
        final String encryptedSalt = crypto.sealWithMasterKey("eds/member/salt|" + externalId, salt);

        // The seal of what grants authority, made with the fields of the entity
        // so the data can't drift from the code (SealedEntitiesTest loads every row of data.sql and checks it).
        // The rows get their IDs from the database in the order of the statement, starting at 1; the first is the
        // Stone Administrator, as the claim of the stone marks it.
        final int id = java.util.Arrays.asList(MEMBER_IDS).indexOf(externalId) + 1;
        final MemberEntity member = withId(new MemberEntity(), id);
        if (id == 1) {
            member.markStoneAdministrator();
        }
        member.setExternalId(externalId);
        member.setName(name);
        member.setDisplayName(name);
        member.setMemberRole(role);
        member.setKeyAlgorithm(settings.getAsymmetricAlgorithm());
        member.setPublicKey(publicKey);
        member.setSalt(encryptedSalt);
        member.setPbeAlgorithm(settings.getPasswordAlgorithm());
        member.setPbeIterations(settings.getPasswordIterations());
        member.reseal();

        append(builder, "    ('" + externalId + "', '" + name + "', '" + CaseFolding.of(name) + "', '" + NameForms.skeleton(name) + "', '" + encryptedSalt + "', '" + settings.getPasswordAlgorithm() + "', "
                + settings.getPasswordIterations() + ", '" + settings.getAsymmetricAlgorithm() + "', '" + publicKey + "', '" + privateKey + "', '"
                + role + "', " + (member.isStoneAdministrator() ? "TRUE" : "NULL") + ", '" + name + "', '" + member.getRowMac() + "')" + delimiter);
    }

    private static final String[] MEMBER_IDS = {
            DatabaseSetup.ADMIN_ID, DatabaseSetup.MEMBER_1_ID, DatabaseSetup.MEMBER_2_ID,
            DatabaseSetup.MEMBER_3_ID, DatabaseSetup.MEMBER_4_ID, DatabaseSetup.MEMBER_5_ID };
    private static final String[] CIRCLE_IDS = { DatabaseSetup.CIRCLE_1_ID, DatabaseSetup.CIRCLE_2_ID, DatabaseSetup.CIRCLE_3_ID };

    private void createAndAppendTrustee(final StringBuilder builder, final int memberId, final MemberKeyPair keyPair, final int circleId,
                                        final int keyId, final SecretEDSKey circleKey, final TrustLevel trustLevel, final char delimiter) {
        // Must match AbstractManager.wrapCircleKey: hybrid KEM inside,
        // MasterKey outside, both bound to the Circle, the Member and the
        // version of the secret (its key row).
        final String binding = CIRCLE_IDS[circleId - 1] + '|' + MEMBER_IDS[memberId - 1] + '|' + keyId;
        final String inner = Crypto.wrapCircleKey(keyPair.getPublic(), Crypto.stringToBytes("eds/trustee|" + binding), circleKey);
        final String armoredKey = crypto.sealWithMasterKey("eds/trustee-outer|" + binding, Crypto.stringToBytes(inner));

        // The Trustees get the IDs 1 to 11 in the order in which they are written.
        final TrusteeEntity trustee = withId(new TrusteeEntity(), ++trustees);
        trustee.setMember(withId(new MemberEntity(), memberId));
        trustee.setCircle(withId(new CircleEntity(), circleId));
        trustee.setKey(withId(new KeyEntity(), keyId));
        trustee.setTrustLevel(trustLevel);
        trustee.reseal();

        append(builder, "    (" + memberId + ", " + circleId + ", " + keyId + ", '" + trustLevel + "', '" + armoredKey + "', '" + trustee.getRowMac() + "')" + delimiter);
    }

    private static String circleRow(final int id, final String externalId, final String name) {
        final CircleEntity entity = withId(new CircleEntity(), id);
        entity.setExternalId(externalId);
        entity.setName(name);
        entity.reseal();

        return "('" + externalId + "', '" + name + "', '" + CaseFolding.of(name) + "', '" + NameForms.skeleton(name) + "', '" + entity.getRowMac() + "')";
    }

    private String keyRow(final int id) {
        final KeyEntity entity = withId(new KeyEntity(), id);
        entity.setCircle(withId(new CircleEntity(), id));
        entity.setAlgorithm(settings.getSymmetricAlgorithm());
        entity.setStatus(Status.ACTIVE);
        entity.reseal();

        return "(" + id + ", '" + entity.getAlgorithm() + "', '" + entity.getStatus() + "', '"
                + entity.getRowMac() + "')";
    }

    private static String rootRow(final int id) {
        // The root of Circle n gets the ID n in the order of the statement, and is its own parent; the type is the folder, ID 1.
        final String externalId = UUID.randomUUID().toString();
        final MetadataEntity entity = withId(new MetadataEntity(), id);
        entity.setExternalId(externalId);
        entity.setCircle(withId(new CircleEntity(), id));
        entity.setType(withId(new DataTypeEntity(), 1));
        entity.setParentId((long) id);
        entity.reseal();

        return "('" + externalId + "', " + id + ", " + id + ", 1, '/', '/', '" + entity.getRowMac() + "')";
    }

    private static String settingRow(final long id, final String name, final String value) {
        final SettingEntity entity = withId(new SettingEntity(), id);
        entity.setName(name);
        entity.setSetting(value);
        entity.reseal();

        return "'" + name + "', '" + value + "', '" + entity.getRowMac() + "'";
    }

    private static <T extends net.haugr.eds.core.model.entities.EDSEntity> T withId(final T entity, final long id) {
        entity.setId(id);
        return entity;
    }

    private static void append(final StringBuilder builder, final String str) {
        builder.append(str).append('\n');
    }
}
