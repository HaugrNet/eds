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
package net.haugr.eds.core.model.entities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.setup.DatabaseSetup;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * <p>What is sealed, and that nothing changes it unseen: the covered fields of
 * each sealed entity are fixed here (a field added to the list without a new
 * format fails), the test data is sealed as the code seals it, and no
 * statement of the main code writes a covered column of a sealed table other
 * than through the entity.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SealedEntitiesTest extends DatabaseSetup {

    private static final Pattern STATEMENT = Pattern.compile("(?is)\\b(update|insert\\s+into|delete\\s+from)\\s+"
            + "(eds_members|eds_trustees|eds_invitations|eds_circles|eds_keys|eds_features|eds_circle_features"
            + "|eds_entries|eds_metadata|MemberEntity|TrusteeEntity|InvitationEntity|CircleEntity|KeyEntity"
            + "|FeatureEntity|CircleFeatureEntity|EntryEntity|MetadataEntity)\\b(.*?)(\"|;)");
    private static final List<String> COVERED_COLUMNS = List.of("external_id", "name_lower", "name_skeleton", "nameSkeleton", "member_role", "key_algorithm", "public_key", "recovery_key", "external_key", "salt",
            "invitation_expire", "must_change_passphrase", "member_id", "circle_id", "key_id", "trust_level", "row_mac",
            "memberRole", "publicKey", "recoveryKey", "memberKey", "invitationExpire", "mustChangePassphrase", "trustLevel", "nameLower", "keyAlgorithm",
            "rotate_circle_key_due", "chamber", "declaration", "feature_id", "folder_id", "state", "metadata_id", "circle_feature_id", "kind", "position", "about_id", "owner_tag",
            "author", "closed", "rotateCircleKeyDue", "folderId", "ownerTag", "aboutId", "version", "parent_id", "datatype_id", "parentId", "datatype",
            "avatar", "display_name", "displayName", " name ", ".name ", "pbe_algorithm", "pbe_iterations",
            "pbeAlgorithm", "pbeIterations",
            "algorithm", "status", "previous_key_id", "previous_circle_key", "previousKey", "previousCircleKey");

    private static byte[] field(final int tag, final byte[] payload) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        out.writeBytes(new byte[] { 0, 0, (byte) (payload.length >> 8), (byte) payload.length });
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] text(final String value) {
        return field(1, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] number(final long value) {
        final byte[] bytes = new byte[8];
        for (int i = 0; i < 8; i++) {
            bytes[7 - i] = (byte) (value >>> (8 * i));
        }
        return field(2, bytes);
    }

    private static byte[] absent() {
        return field(0, new byte[0]);
    }

    private static byte[] flag(final boolean value) {
        return field(5, new byte[] { (byte) (value ? 1 : 0) });
    }

    private static String input(final String table, final byte[]... fields) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("EDSROW".getBytes(StandardCharsets.US_ASCII));
        out.write(1);
        out.writeBytes(text(table));
        for (final byte[] field : fields) {
            out.writeBytes(field);
        }
        return HexFormat.of().formatHex(out.toByteArray());
    }

    private static <T extends EDSEntity> T withId(final T entity, final long id) {
        entity.setId(id);
        return entity;
    }

    @Test
    void testAMemberWithoutARecoveryWrapperSealsItAsAbsentNotAsEmpty() {
        final MemberEntity member = new MemberEntity();
        member.setExternalId("ext");
        member.setName("name");
        member.setPublicKey("public");

        final String absent = HexFormat.of().formatHex(member.sealFields().input());
        // A row which isn't written has no ID yet: absent, and sealed again once the insert gives it one.
        assertEquals(input("eds_members", absent(), text("ext"), text("name"), text("name"), absent(), absent(), absent(), flag(false), absent(), text("public"), absent(),
                absent(), absent(), absent(), absent(), absent(), flag(false), text("name")), absent);
        member.setRecoveryKey("");
        final String empty = HexFormat.of().formatHex(member.sealFields().input());
        assertNotEquals(absent, empty);
        member.setRecoveryKey("wrapper");
        assertNotEquals(empty, HexFormat.of().formatHex(member.sealFields().input()));
    }

    @Test
    void testTheCoveredFieldsOfAMemberAreTheOnesOfTheFormat() {
        final MemberEntity member = withId(new MemberEntity(), 21);
        member.markStoneAdministrator();
        member.setExternalId("ext");
        member.setName("Mixed Case");
        member.setMemberRole(MemberRole.ADMIN);
        member.setKeyAlgorithm(KeyAlgorithm.MLKEM1024_P384);
        member.setPublicKey("public");
        member.setRecoveryKey("wrapper");
        member.setMemberKey("client key");
        member.setSalt("salt");
        // The cost of the passphrase is covered.
        member.setPbeAlgorithm(KeyAlgorithm.PBE_GCM_256);
        member.setPbeIterations(210000);
        member.setInvitationExpire(LocalDateTime.of(1970, 1, 1, 0, 0, 10));
        member.setMustChangePassphrase(true);
        // What others know the Member by is covered.
        member.setDisplayName("shown");
        member.setAvatar("raven");
        // Not covered, and so no part of the input.
        member.setSettings("{}");
        member.setVault("vault");
        member.setPrivateKey("private");
        member.setRecoveryIssued(LocalDateTime.of(2026, 12, 1, 10, 0, 0));

        final String expected = input("eds_members", number(21), text("ext"), text("mixed case"), text("Mixed Case"), text("shown"), text("raven"), text("ADMIN"), flag(true), text(KeyAlgorithm.MLKEM1024_P384.name()), text("public"),
                text("wrapper"), text("client key"), text("salt"), text("PBE_GCM_256"), number(210000), field(4, new byte[] { 0, 0, 0, 0, 0, 0, 0, 10, 0, 0, 0, 0 }), field(5, new byte[] { 1 }), text("mlxed case"));
        assertEquals(expected, HexFormat.of().formatHex(member.sealFields().input()));
        assertEquals("eds_members", member.sealTable());
        assertEquals("ext", member.sealKey());
    }

    @Test
    void testTheCostOfThePassphraseOfAMemberIsPartOfItsSeal() {
        final MemberEntity member = withId(new MemberEntity(), 21);
        member.setExternalId("ext");
        member.setName("name");
        member.setPbeAlgorithm(KeyAlgorithm.PBE_GCM_256);
        member.setPbeIterations(100000);
        final String before = HexFormat.of().formatHex(member.sealFields().input());

        member.setPbeIterations(100001);
        final String moreIterations = HexFormat.of().formatHex(member.sealFields().input());
        assertNotEquals(before, moreIterations);

        // The algorithm of the passphrase, taken from the one value of its type, is covered by what it names.
        final MemberEntity other = withId(new MemberEntity(), 21);
        other.setExternalId("ext");
        other.setName("name");
        other.setPbeIterations(100000);
        assertNotEquals(before, HexFormat.of().formatHex(other.sealFields().input()));
    }

    @Test
    void testTheCoveredFieldsOfATrusteeAndAnInvitationAreTheOnesOfTheFormat() {
        final TrusteeEntity trustee = withId(new TrusteeEntity(), 22);
        trustee.setMember(withId(new MemberEntity(), 7));
        trustee.setCircle(withId(new CircleEntity(), 8));
        trustee.setKey(withId(new KeyEntity(), 9));
        trustee.setTrustLevel(TrustLevel.WRITE);
        // Not covered: the wrapped secret of the current key (bound to its key row by its own AAD) and the secret
        // of the Member.
        trustee.setCircleKey("wrapped");
        trustee.setExternalKey(new byte[] { 1 });
        // Covered (R9-CRYPTO-1, the extension): the rotation which is under way.
        trustee.setPreviousKey(withId(new KeyEntity(), 3));
        trustee.setPreviousCircleKey("previous wrapped");

        assertEquals(input("eds_trustees", number(22), number(7), number(8), number(9), text("WRITE"), number(3),
                text("previous wrapped")),
                HexFormat.of().formatHex(trustee.sealFields().input()));
        assertEquals("eds_trustees", trustee.sealTable());
        assertEquals("7/8", trustee.sealKey());

        // The end of the rotation: the previous key and its wrap are absent, and the bytes say so (R10-DATA-2: the ids of
        // the row are the same numbers as the ids of the keys).
        trustee.setPreviousKey(null);
        trustee.setPreviousCircleKey(null);
        assertEquals(input("eds_trustees", number(22), number(7), number(8), number(9), text("WRITE"), absent(), absent()),
                HexFormat.of().formatHex(trustee.sealFields().input()));

        final InvitationEntity invitation = withId(new InvitationEntity(), 23);
        invitation.setMember(withId(new MemberEntity(), 7));
        invitation.setCircle(withId(new CircleEntity(), 8));
        invitation.setKey(withId(new KeyEntity(), 9));
        invitation.setTrustLevel(TrustLevel.READ);
        invitation.setCircleKey("wrapped");

        assertEquals(input("eds_invitations", number(23), number(7), number(8), number(9), text("READ")), HexFormat.of().formatHex(invitation.sealFields().input()));
        assertEquals("eds_invitations", invitation.sealTable());
        assertEquals("7/8", invitation.sealKey());
    }

    @Test
    void testTheCoveredFieldsOfACircleAreItsIdentityItsNamesTheDateOfItsRotationItsKindAndItsSharedValue() {
        final CircleEntity circle = withId(new CircleEntity(), 24);
        circle.setExternalId("circle-ext");
        circle.setRotateCircleKeyDue(LocalDateTime.of(1970, 1, 1, 0, 0, 10, 999_999_999));
        // The names and the avatar are what a Member chooses the Circle by: covered.
        circle.setName("Mixed Case");
        circle.setAvatar("raven");
        // The kind and the (encrypted) shared value of a chamber are covered: neither can be changed in the database unnoticed.
        circle.setChamber(true);
        circle.setCircleKey(new byte[] { 1 });

        // The date is sealed in whole seconds, which every database keeps exactly.
        circle.normalise();
        assertEquals(input("eds_circles", number(24), text("circle-ext"), text("mixed case"), text("Mixed Case"), text("raven"),
                field(4, new byte[] { 0, 0, 0, 0, 0, 0, 0, 10, 0, 0, 0, 0 }), text("mlxed case"), flag(true), field(3, new byte[] { 1 })), HexFormat.of().formatHex(circle.sealFields().input()));
        assertEquals("eds_circles", circle.sealTable());
        assertEquals("circle-ext", circle.sealKey());
        circle.setRotateCircleKeyDue(null);
        circle.setAvatar(null);
        circle.setCircleKey(null);
        circle.setChamber(false);
        assertEquals(input("eds_circles", number(24), text("circle-ext"), text("mixed case"), text("Mixed Case"), absent(), absent(), text("mlxed case"),
                        flag(false), absent()),
                HexFormat.of().formatHex(circle.sealFields().input()));
    }

    @Test
    void testTheCoveredFieldsOfAFeatureAreTheNameTheVersionAndTheDeclaration() {
        final FeatureEntity feature = withId(new FeatureEntity(), 25);
        feature.setName("chat");
        feature.setVersion(3);
        feature.setDeclaration("{\"feature\": \"chat\"}");

        assertEquals(input("eds_features", number(25), text("chat"), number(3), text("{\"feature\": \"chat\"}")), HexFormat.of().formatHex(feature.sealFields().input()));
        assertEquals("eds_features", feature.sealTable());
        assertEquals("chat", feature.sealKey());
    }

    @Test
    void testTheCoveredFieldsOfAFeatureOfACircleLeaveOutTheNextPosition() {
        final CircleFeatureEntity circleFeature = withId(new CircleFeatureEntity(), 26);
        circleFeature.setCircle(withId(new CircleEntity(), 4));
        circleFeature.setFeature(withId(new FeatureEntity(), 5));
        circleFeature.setState(FeatureState.READONLY);
        circleFeature.setFolderId(6L);
        circleFeature.setNextPosition(77L);

        final String sealed = HexFormat.of().formatHex(circleFeature.sealFields().input());
        assertEquals(input("eds_circle_features", number(26), number(4), number(5), text("READONLY"), number(6)), sealed);
        circleFeature.setNextPosition(78L);
        assertEquals(sealed, HexFormat.of().formatHex(circleFeature.sealFields().input()));
        assertEquals("eds_circle_features", circleFeature.sealTable());
        assertEquals("4/5", circleFeature.sealKey());
    }

    @Test
    void testTheCoveredFieldsOfAnEntryAreWhatItIs() {
        final MetadataEntity metadata = withId(new MetadataEntity(), 10);
        metadata.setExternalId("entry-ext");
        metadata.setCircle(withId(new CircleEntity(), 14));
        final EntryEntity entry = withId(new EntryEntity(), 27);
        entry.setMetadata(metadata);
        entry.setCircleFeature(withId(new CircleFeatureEntity(), 11));
        entry.setKind("note");
        entry.setPosition(12L);
        entry.setAboutId(13L);
        entry.setOwnerTag("tag");
        entry.setAuthor(new byte[] { 1, 2, 3 });
        entry.setClosed(true);
        // Not covered: when it was changed.
        entry.setChanged(LocalDateTime.of(2026, 12, 1, 10, 0, 0));

        assertEquals(input("eds_entries", number(27), number(10), text("entry-ext"), number(14), number(11), text("note"), number(12), number(13), text("tag"), field(3, new byte[] { 1, 2, 3 }),
                field(5, new byte[] { 1 })), HexFormat.of().formatHex(entry.sealFields().input()));
        assertEquals("eds_entries", entry.sealTable());
        assertEquals("entry-ext", entry.sealKey());
        // An entry which is about nothing has an absent value, which differs from 0.
        entry.setAboutId(null);
        assertNotEquals(input("eds_entries", number(27), number(10), text("entry-ext"), number(14), number(11), text("note"), number(12), number(0), text("tag"), field(3, new byte[] { 1, 2, 3 }),
                field(5, new byte[] { 1 })), HexFormat.of().formatHex(entry.sealFields().input()));
    }

    @Test
    void testTheCoveredFieldsOfAMetadataRowAreWhereItIsAndWhatItIs() {
        final MetadataEntity metadata = withId(new MetadataEntity(), 40);
        metadata.setExternalId("object-ext");
        metadata.setCircle(withId(new CircleEntity(), 14));
        metadata.setParentId(15L);
        metadata.setType(withId(new DataTypeEntity(), 2));
        // Not covered: the names, the media type and the key of the name.
        metadata.setName("Mixed Case");
        metadata.setNameKey("key");
        metadata.setMediaType("image/png");

        final String sealed = HexFormat.of().formatHex(metadata.sealFields().input());
        assertEquals(input("eds_metadata", number(40), text("object-ext"), number(14), number(15), number(2)), sealed);
        assertEquals("eds_metadata", metadata.sealTable());
        assertEquals("object-ext", metadata.sealKey());
        metadata.setName("Another");
        metadata.setNameKey(null);
        metadata.setMediaType(null);
        assertEquals(sealed, HexFormat.of().formatHex(metadata.sealFields().input()));

        // A row in the middle of its insert has none of the three: absent, which differs from 0.
        final MetadataEntity bare = new MetadataEntity();
        bare.setExternalId("object-ext");
        assertEquals(input("eds_metadata", absent(), text("object-ext"), absent(), absent(), absent()), HexFormat.of().formatHex(bare.sealFields().input()));
    }

    @Test
    void testTwoMetadataRowsWhichDifferInOneCoveredFieldAreSealedDifferently() {
        final MetadataEntity base = withId(new MetadataEntity(), 40);
        base.setExternalId("object-ext");
        base.setCircle(withId(new CircleEntity(), 14));
        base.setParentId(15L);
        base.setType(withId(new DataTypeEntity(), 2));
        base.reseal();
        assertTrue(base.isSealed());

        base.setCircle(withId(new CircleEntity(), 16));
        assertFalse(base.isSealed());
        base.setCircle(withId(new CircleEntity(), 14));
        assertTrue(base.isSealed());
        base.setParentId(17L);
        assertFalse(base.isSealed());
        base.setParentId(null);
        assertFalse(base.isSealed());
        base.setParentId(15L);
        base.setType(withId(new DataTypeEntity(), 1));
        assertFalse(base.isSealed());
        base.setType(withId(new DataTypeEntity(), 2));
        base.setExternalId("other-ext");
        assertFalse(base.isSealed());
        base.setExternalId("object-ext");
        assertTrue(base.isSealed());
    }

    @Test
    void testTheSealOfEveryRowIsOfItsOwnId() {
        // The other rows name a row by its ID: the seal made for one ID is no seal of the same contents under another.
        final MetadataEntity metadata = withId(new MetadataEntity(), 10);
        metadata.setExternalId("entry-ext");
        final EntryEntity entry = new EntryEntity();
        entry.setMetadata(metadata);
        final SettingEntity setting = new SettingEntity();
        setting.setName("eds.some.setting");
        final List<EDSEntity> rows = List.of(new MemberEntity(), new TrusteeEntity(), new InvitationEntity(), setting, new CircleEntity(),
                new FeatureEntity(), new CircleFeatureEntity(), entry, new MetadataEntity());
        for (final EDSEntity row : rows) {
            final Sealed sealed = (Sealed) row;
            row.setId(31L);
            sealed.reseal();
            assertTrue(sealed.isSealed(), sealed.sealTable());
            row.setId(32L);
            assertFalse(sealed.isSealed(), sealed.sealTable());
            row.setId(null);
            assertFalse(sealed.isSealed(), sealed.sealTable());
        }
    }

    @Test
    void testTheMarkOfTheStoneAdministratorAndTheContentRowOfAnEntryAreSealed() {
        final MemberEntity member = withId(new MemberEntity(), 33);
        member.setExternalId("ext");
        member.reseal();
        member.markStoneAdministrator();
        assertFalse(member.isSealed());

        final MetadataEntity metadata = withId(new MetadataEntity(), 10);
        metadata.setExternalId("entry-ext");
        metadata.setCircle(withId(new CircleEntity(), 1));
        final EntryEntity entry = withId(new EntryEntity(), 34);
        entry.setMetadata(metadata);
        entry.reseal();
        assertTrue(entry.isSealed());
        metadata.setExternalId("other-entry-ext");
        assertFalse(entry.isSealed());
        metadata.setExternalId("entry-ext");
        metadata.setCircle(withId(new CircleEntity(), 2));
        assertFalse(entry.isSealed());
    }

    @Test
    void testAnEntityWhichIsNotSavedYetHasNoIdsToSeal() {
        // The internal Ids are what the Trustee row is bound to; before they exist the input has an absent value.
        final TrusteeEntity trustee = new TrusteeEntity();
        trustee.setTrustLevel(TrustLevel.READ);
        assertEquals("null/null", trustee.sealKey());
        assertNotEquals(input("eds_trustees", number(0), number(0), number(0), text("READ"), absent(), absent()),
                HexFormat.of().formatHex(trustee.sealFields().input()));
    }

    @Test
    void testAnEntityWhichIsReadyIsSealedWhenItIsSaved() {
        final MemberEntity member = new MemberEntity();
        member.setExternalId("a-new-one");
        member.setName("Sealed Anew");
        member.setMemberRole(MemberRole.STANDARD);
        member.setKeyAlgorithm(KeyAlgorithm.MLKEM1024_P384);
        member.setPublicKey("p");
        member.setPrivateKey("q");
        member.setSalt("sealed-anew-salt");
        member.setPbeAlgorithm(KeyAlgorithm.PBE_GCM_256);
        member.setPbeIterations(1);
        assertEquals("", member.getRowMac());
        assertFalse(member.isSealed());

        save(member);
        entityManager.flush();
        assertTrue(member.getRowMac().startsWith("1."));
        assertTrue(member.isSealed());
        entityManager.clear();
        assertEquals(MemberRole.STANDARD, entityManager.find(MemberEntity.class, member.getId()).getMemberRole());
    }

    @Test
    void testTheTestDataIsSealedAsTheCodeSealsIt() {
        // data.sql is made by GenerateTestData with the same entities: this loads every row of it and checks it, so the
        // data can't drift from the code.
        entityManager.clear();
        final List<MemberEntity> members = entityManager.createQuery("select m from MemberEntity m", MemberEntity.class).getResultList();
        final List<TrusteeEntity> trustees = entityManager.createQuery("select t from TrusteeEntity t", TrusteeEntity.class).getResultList();

        assertEquals(6, members.size());
        assertEquals(11, trustees.size());
        assertTrue(members.stream().allMatch(MemberEntity::isSealed));
        assertTrue(trustees.stream().allMatch(TrusteeEntity::isSealed));
        assertTrue(members.stream().allMatch(member -> member.getRowMac().startsWith("1.")));
        final List<CircleEntity> circles = entityManager.createQuery("select c from CircleEntity c", CircleEntity.class).getResultList();
        assertEquals(3, circles.size());
        assertTrue(circles.stream().allMatch(CircleEntity::isSealed));
        // The first account is the Stone Administrator by its mark, and only it.
        assertEquals(List.of(ADMIN_ID), members.stream().filter(MemberEntity::isStoneAdministrator).map(MemberEntity::getExternalId).toList());
        final List<SettingEntity> settings = entityManager.createQuery("select s from SettingEntity s", SettingEntity.class).getResultList();
        assertFalse(settings.isEmpty());
        assertTrue(settings.stream().allMatch(SettingEntity::isSealed));
        // The root folder of each Circle, which is its own parent.
        final List<MetadataEntity> metadata = entityManager.createQuery("select m from MetadataEntity m", MetadataEntity.class).getResultList();
        assertEquals(3, metadata.size());
        assertTrue(metadata.stream().allMatch(MetadataEntity::isSealed));
        assertTrue(metadata.stream().allMatch(MetadataEntity::isRoot));
    }

    /**
     * R9-CRYPTO-1, criterion 14: the three key rows of the test data are sealed, with the IDs 1 to 3 which the
     * statement gives them.
     */
    @Test
    void testTheKeyRowsOfTheTestDataAreSealed() {
        entityManager.clear();
        final List<KeyEntity> keys = entityManager
                .createQuery("select k from KeyEntity k order by k.id", KeyEntity.class).getResultList();

        assertEquals(List.of(1L, 2L, 3L), keys.stream().map(KeyEntity::getId).toList());
        assertTrue(keys.stream().allMatch(KeyEntity::isSealed));
        assertTrue(keys.stream().allMatch(key -> key.getRowMac().startsWith("1.")));
    }

    @Test
    void testNoStatementOfTheMainCodeWritesACoveredColumnOutsideTheEntity() throws IOException {
        // A covered column which changes by a statement leaves the row with a seal which fails: they change by a
        // flush of the entity only. The statements which touch the sealed tables are only for the columns which aren't covered.
        final Path main = Path.of("src", "main", "java");
        int statements = 0;
        try (Stream<Path> files = Files.walk(main)) {
            for (final Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                final String source = Files.readString(file).replaceAll("\"\\s*\\+\\s*\"", "");
                final Matcher matcher = STATEMENT.matcher(source);
                while (matcher.find()) {
                    statements++;
                    final String verb = matcher.group(1).toLowerCase(java.util.Locale.ROOT);
                    final String statement = matcher.group(0);
                    final String set = statement.toLowerCase(java.util.Locale.ROOT).contains(" where ") ? statement.substring(0, statement.toLowerCase(java.util.Locale.ROOT).indexOf(" where ")) : statement;
                    if (verb.startsWith("delete")) {
                        continue;
                    }
                    for (final String column : COVERED_COLUMNS) {
                        assertFalse(set.contains(column), file + " writes the covered column " + column + ": " + statement);
                    }
                }
            }
        }
        // The statements of the counts of failed logins are found: the scan itself works.
        assertTrue(statements >= 3, "found " + statements);
    }
}
