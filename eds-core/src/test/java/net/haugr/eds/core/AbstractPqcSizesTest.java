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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.dtos.Member;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>PQC-1a: every field which carries E2E or stone key material holds the values of a post-quantum suite
 * (hybrid ML-KEM-1024 + P-384, {@link PqcValues}) end to end: the E2E public key of a Member and a list of
 * them, the secret of a Trustee, the shared value of a chamber with all the keys it had, the vault, 500
 * secrets in one request, and the stone's own public key of a Member. The values are the real sizes made
 * by the JDK; the requests go through the beans, which validate them as the REST layer does, and commit,
 * so what is read is what the database kept. The tests run on H2 in every build and on PostgreSQL with a
 * test database ({@link LockDatabase}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractPqcSizesTest extends DatabaseSetup {

    /** The most versions of a shared value which fit {@link Constants#MAX_CIRCLE_KEY_LENGTH}, each with its earlier keys. */
    private static final int LARGEST_VERSION = 369;
    /** One hybrid key as a Member's field holds it, with the convention and the suite. */
    private static final int HYBRID_ENTRY_CHARACTERS = 2232;
    private static final int KEYS_IN_A_FIELD = 14;
    private static final int ONE_MIB = 1024 * 1024;
    private static final String VALUE_TOO_LONG_NOT_REFUSED = "The value above the limit is refused";
    private static EntityManagerFactory own;

    /**
     * Opens the database the tests run on.
     *
     * @param database The database
     */
    protected static void use(final LockDatabase database) {
        own = database.factory();
    }

    // =========================================================================
    // The E2E public key of a Member
    // =========================================================================

    @Test
    void testAHybridPublicKeyOfTheRealSizeIsStoredAndFellowMembersReadIt() {
        final String key = PqcValues.newKeys().suite2Entry();
        assertEquals(HYBRID_ENTRY_CHARACTERS, key.length());

        assertTrue(setPublicKey(MEMBER_1, key).isOk());

        assertEquals(key, publicKeyOf(MEMBER_2, MEMBER_1_ID));
        assertEquals(key, publicKeyOf(MEMBER_1, MEMBER_1_ID));
    }

    @Test
    void testASuiteTwoKeyBesideASuiteOneKeyIsStoredWithTheSeparator() {
        final PqcValues.Keys keys = PqcValues.newKeys();
        final String field = keys.suite2Entry() + PqcValues.SEPARATOR + keys.suite1Entry();
        assertEquals(HYBRID_ENTRY_CHARACTERS + 1 + PqcValues.SUITE_1.length() + 130, field.length());

        assertTrue(setPublicKey(MEMBER_2, field).isOk());

        assertEquals(field, publicKeyOf(MEMBER_3, MEMBER_2_ID));
    }

    @Test
    void testFourteenHybridKeysFitAFieldAndFifteenDoNot() {
        final List<String> entries = new ArrayList<>();
        for (int i = 0; i < KEYS_IN_A_FIELD; i++) {
            entries.add(PqcValues.newKeys().suite2Entry());
        }
        final String fourteen = String.join(PqcValues.SEPARATOR, entries);
        assertTrue(fourteen.length() <= Constants.MAX_PUBLIC_KEY_LENGTH);
        entries.add(PqcValues.newKeys().suite2Entry());
        final String fifteen = String.join(PqcValues.SEPARATOR, entries);
        assertTrue(fifteen.length() > Constants.MAX_PUBLIC_KEY_LENGTH);

        assertTrue(setPublicKey(MEMBER_3, fourteen).isOk());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), setPublicKey(MEMBER_3, fifteen).getReturnCode(), VALUE_TOO_LONG_NOT_REFUSED);

        assertEquals(fourteen, publicKeyOf(MEMBER_1, MEMBER_3_ID));
    }

    // =========================================================================
    // The secret of a Trustee, and the shared value of a chamber
    // =========================================================================

    @Test
    void testASuiteTwoSecretIsStoredSealedAndOpensToTheRoomKeyForTheMemberAndTheAdministrator() {
        final PqcValues.Keys keys = PqcValues.newKeys();
        final byte[] roomKey = PqcValues.random(32);
        final String secret = PqcValues.wrap(keys, roomKey, 1);
        final String id = chamberOfMember1("a suite 2 secret");

        assertTrue(inOwnTransaction(em -> secretRequest(em, MEMBER_1, id, MEMBER_2_ID, secret)).isOk());

        assertEquals(secret, secretOf(MEMBER_2, id, MEMBER_2_ID));
        assertEquals(secret, secretOf(MEMBER_1, id, MEMBER_2_ID));
        assertArrayEquals(roomKey, PqcValues.unwrap(keys, secretOf(MEMBER_2, id, MEMBER_2_ID)));
    }

    @Test
    void testTheSecretOfBothSuitesInOneValueIsStoredToo() {
        final PqcValues.Keys keys = PqcValues.newKeys();
        final byte[] roomKey = PqcValues.random(32);
        final String both = "[" + PqcValues.wrap(keys, roomKey, 1) + "," + PqcValues.wrap(keys, roomKey, 1) + "]";
        final String id = chamberOfMember1("both suites");

        assertTrue(inOwnTransaction(em -> secretRequest(em, MEMBER_1, id, MEMBER_3_ID, both)).isOk());

        assertEquals(both, secretOf(MEMBER_3, id, MEMBER_3_ID));
    }

    /**
     * The shared value grows by an earlier key with every key change. Here a chamber goes through all the key
     * versions which fit, each change with its value, and the next one, which does not fit, is refused: the number
     * of the largest version which fits is {@link #LARGEST_VERSION}.
     */
    @Test
    void testAChamberHoldsAllTheKeyVersionsWhichFitAndRefusesTheNext() {
        // The number is of the value and of the limit alone.
        assertTrue(PqcValues.chamberValue(LARGEST_VERSION).length() <= Constants.MAX_CIRCLE_KEY_LENGTH);
        assertTrue(PqcValues.chamberValue(LARGEST_VERSION + 1).length() > Constants.MAX_CIRCLE_KEY_LENGTH);
        final String id = chamberOfMember1("all the versions");
        String value = PqcValues.chamberValue(1);

        for (int version = 2; version <= LARGEST_VERSION; version++) {
            final String next = PqcValues.chamberValue(version);
            final int stood = version - 1;
            final ProcessTrusteeResponse changed = inOwnTransaction(em -> changeKey(em, id, next, stood));
            assertTrue(changed.isOk(), version + ": " + changed.getReturnMessage());
            value = next;
        }

        assertEquals(value, circleKeyOf(MEMBER_2, id));
        assertTrue(value.length() > Constants.MAX_CIRCLE_KEY_LENGTH - 100);
        final String tooMany = PqcValues.chamberValue(LARGEST_VERSION + 1);
        final ProcessTrusteeResponse refused = inOwnTransaction(em -> changeKey(em, id, tooMany, LARGEST_VERSION));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(value, circleKeyOf(MEMBER_3, id));
    }

    // =========================================================================
    // The suite is never interpreted by the stone
    // =========================================================================

    /**
     * The stone reads {@code e2e} and {@code version} of a shared value and nothing else: a suite it has never heard
     * of ({@code 99}, a string, none at all) is stored and returned untouched, as it is in an entry of the field of a
     * Member's key. The suite is the clients' to refuse, never the stone's.
     */
    @Test
    void testASuiteTheStoneHasNeverHeardOfIsStoredAndReturnedUntouchedInAKeyAndInASharedValue() {
        final String key = "A".repeat(PqcValues.MLKEM_KEY_BYTES);
        for (final String entry : new String[] { "eds-e2e:1:99:" + key, "eds-e2e:1:x:" + key, "eds-e2e:1:" + key, PqcValues.SUITE_2 + key + PqcValues.SEPARATOR + "eds-e2e:1:99:" + key }) {
            assertTrue(setPublicKey(MEMBER_4, entry).isOk(), entry.substring(0, 20));
            assertEquals(entry, publicKeyOf(MEMBER_1, MEMBER_4_ID));
        }

        for (final String suite : new String[] { ",\"suite\":99", ",\"suite\":\"x\"", "" }) {
            final String first = "{\"e2e\":1" + suite + ",\"version\":1,\"earlier\":{}}";
            final String second = "{\"e2e\":1" + suite + ",\"version\":2,\"earlier\":{\"1\":\"AAAA\"}}";
            final ProcessCircleResponse created = inOwnTransaction(em -> {
                final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
                request.setAction(Action.CREATE);
                request.setCircleName("an unknown suite " + UUID.randomUUID());
                request.setChamber(true);
                request.setCircleKey(first);
                return prepareManagementBean(em, settings).processCircle(request);
            });
            assertTrue(created.isOk(), suite + ": " + created.getReturnMessage());
            assertEquals(first, circleKeyOf(MEMBER_1, created.getCircleId()));

            final ProcessTrusteeResponse changed = inOwnTransaction(em -> changeKey(em, created.getCircleId(), second, 1));
            assertTrue(changed.isOk(), suite + ": " + changed.getReturnMessage());
            assertEquals(second, circleKeyOf(MEMBER_1, created.getCircleId()));
        }
    }

    // =========================================================================
    // The vault
    // =========================================================================

    @Test
    void testAVaultOfSeedsAndAVaultOfExpandedKeysFit() {
        // Seeds: ML-KEM 64 bytes and the P-384 scalar, 48. Expanded: the ML-KEM key of 3168 bytes and one of 4896 (the size of an ML-DSA-87 key).
        final String seeds = PqcValues.vault(64 + 48);
        final String expanded = PqcValues.vault(3168 + 4896 + 48);
        assertTrue(seeds.length() < 400, "A vault of seeds is " + seeds.length());
        assertTrue(expanded.length() > 10_000 && expanded.length() < 12_000, "A vault of expanded keys is " + expanded.length());

        assertTrue(setVault(MEMBER_4, seeds).isOk());
        assertEquals(seeds, vaultOf(MEMBER_4));
        assertTrue(setVault(MEMBER_4, expanded).isOk());
        assertEquals(expanded, vaultOf(MEMBER_4));
    }

    // =========================================================================
    // 500 secrets in one request
    // =========================================================================

    @Test
    void testFiveHundredSecretsOfSuiteTwoAreSetByOneRequestAndFetchedWithTheirKeys() {
        final String id = chamberOfMember1Alone("five hundred");
        final byte[] roomKey = PqcValues.random(32);
        final String run = UUID.randomUUID().toString();
        final List<String> memberIds = new ArrayList<>();
        final List<PqcValues.Keys> keys = new ArrayList<>();
        final List<TrusteeSecret> secrets = new ArrayList<>();
        final List<String> accounts = new ArrayList<>();
        for (int i = 0; i < Constants.MAX_SECRETS_PER_REQUEST - 1; i++) {
            final String account = "pqc " + run + ' ' + i;
            final String memberId = madeMember(account);
            final PqcValues.Keys memberKeys = PqcValues.newKeys();
            assertTrue(inOwnTransaction(em -> setPublicKey(em, account, memberKeys.suite2Entry())).isOk());
            assertTrue(inOwnTransaction(em -> addTrustee(em, id, memberId)).isOk());
            accounts.add(account);
            memberIds.add(memberId);
            keys.add(memberKeys);
        }
        final PqcValues.Keys first = PqcValues.newKeys();
        secrets.add(new TrusteeSecret(MEMBER_1_ID, PqcValues.wrap(first, roomKey, 1)));
        for (int i = 0; i < memberIds.size(); i++) {
            secrets.add(new TrusteeSecret(memberIds.get(i), PqcValues.wrap(keys.get(i), roomKey, 1)));
        }
        assertEquals(Constants.MAX_SECRETS_PER_REQUEST, secrets.size());
        // About 1.2 MB: more than the 1 MiB of an ordinary JSON request, so the body class of the operation matters.
        assertTrue(secrets.stream().mapToInt(secret -> secret.getSecret().length()).sum() > ONE_MIB);

        final ProcessTrusteeResponse set = inOwnTransaction(em -> setSecrets(em, id, secrets));
        assertTrue(set.isOk(), set.getReturnMessage());

        final List<Trustee> fetched = inOwnTransaction(em -> fetchTrustees(em, MEMBER_1, id)).getTrustees();
        assertEquals(Constants.MAX_SECRETS_PER_REQUEST, fetched.size());
        for (final Trustee trustee : fetched) {
            assertNotNull(trustee.getSecret(), trustee.getMemberId());
            final int index = memberIds.indexOf(trustee.getMemberId());
            final PqcValues.Keys opens = (index < 0) ? first : keys.get(index);
            assertArrayEquals(roomKey, PqcValues.unwrap(opens, trustee.getSecret()));
            if (index >= 0) {
                assertEquals(keys.get(index).suite2Entry(), trustee.getPublicKey());
            }
        }
        // One of them reads its own.
        final List<Trustee> mine = inOwnTransaction(em -> fetchTrustees(em, accounts.get(7), id)).getTrustees();
        assertEquals(secrets.get(8).getSecret(), mine.stream().filter(trustee -> memberIds.get(7).equals(trustee.getMemberId())).findFirst().orElseThrow().getSecret());
    }

    // =========================================================================
    // The longest values
    // =========================================================================

    /** The columns keep what the limits of the request let through, on the database of the release too. */
    @Test
    void testTheColumnsKeepTheLongestValuesTheLimitsLetThrough() {
        final String publicKey = PqcValues.SUITE_2 + "A".repeat(Constants.MAX_PUBLIC_KEY_LENGTH - PqcValues.SUITE_2.length());
        final String vault = "x".repeat(Constants.MAX_VAULT_LENGTH);
        final String secret = "y".repeat(Constants.MAX_SECRET_LENGTH);
        final String prefix = "{\"e2e\":1,\"suite\":2,\"version\":1,\"pad\":\"";
        final String longest = prefix + "z".repeat(Constants.MAX_CIRCLE_KEY_LENGTH - prefix.length() - 2) + "\"}";
        assertEquals(Constants.MAX_CIRCLE_KEY_LENGTH, longest.length());

        assertTrue(setPublicKey(MEMBER_5, publicKey).isOk());
        assertTrue(setVault(MEMBER_5, vault).isOk());
        final ProcessCircleResponse created = inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_5);
            request.setAction(Action.CREATE);
            request.setCircleName("the longest values " + UUID.randomUUID());
            request.setChamber(true);
            request.setCircleKey(longest);
            request.setSecret(secret);
            return prepareManagementBean(em, settings).processCircle(request);
        });
        assertTrue(created.isOk(), created.getReturnMessage());

        final Member member = memberOf(MEMBER_5, MEMBER_5_ID);
        assertEquals(publicKey, member.getPublicKey());
        assertEquals(vault, member.getVault());
        assertEquals(longest, circleKeyOf(MEMBER_5, created.getCircleId()));
        assertEquals(secret, secretOf(MEMBER_5, created.getCircleId(), MEMBER_5_ID));
    }

    // =========================================================================
    // The stone's own public key of a Member
    // =========================================================================

    @Test
    void testTheStonesOwnPublicKeyOfTheRealSizeIsStoredAndTheColumnTakesItsLimit() {
        final String account = "pqc own key " + UUID.randomUUID();
        final MemberKeyPair.Public real = MemberKeyPair.generate(KeyAlgorithm.MLKEM1024_P384).getPublic();
        assertEquals(2292, real.armored().length());
        final String id = madeMember(account);

        // The real key of a new account is stored as it is made, and read by the stone again.
        final String stored = inOwnTransaction(em -> new CommonDao(em).findMemberByName(account).getPublicKey());
        assertEquals(2292, stored.length());
        assertEquals(real.algorithm(), MemberKeyPair.Public.fromArmored(KeyAlgorithm.MLKEM1024_P384, stored).algorithm());
        // The column takes a value of 5748 characters (the key and an ML-DSA-87 key) and its limit, 16384, and no more.
        final String wide = "x".repeat(5748);
        assertEquals(wide, inOwnTransaction(em -> replacePublicKey(em, account, wide)));
        final String widest = "x".repeat(16384);
        assertEquals(widest, inOwnTransaction(em -> replacePublicKey(em, account, widest)));
        assertThrows(PersistenceException.class, () -> inOwnTransaction(em -> replacePublicKey(em, account, "x".repeat(16385))), id);
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private String replacePublicKey(final EntityManager em, final String account, final String key) {
        final CommonDao dao = new CommonDao(em);
        final MemberEntity member = dao.findMemberByName(account);
        member.setPublicKey(key);
        dao.save(member);
        em.flush();
        em.clear();
        return dao.findMemberByName(account).getPublicKey();
    }

    private static <T> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                // A request which fails is rolled back, as the stone's own transaction is.
                if (!(result instanceof EDSResponse response) || response.isOk()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    /** A new account of the Stone Administrator's making, which has chosen its passphrase, committed. */
    private String madeMember(final String account) {
        final ProcessMemberResponse created = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            request.setAction(Action.CREATE);
            request.setNewAccountName(account);
            request.setNewCredential(credentialOf(account));
            final ProcessMemberResponse response = prepareManagementBean(em, settings).processMember(request);
            final CommonDao dao = new CommonDao(em);
            final MemberEntity member = dao.findMemberByName(account);
            member.setMustChangePassphrase(false);
            dao.save(member);
            return response;
        });
        assertTrue(created.isOk(), created.getReturnMessage());

        return created.getMemberId();
    }

    private ProcessMemberResponse setPublicKey(final String account, final String key) {
        return inOwnTransaction(em -> setPublicKey(em, account, key));
    }

    private ProcessMemberResponse setPublicKey(final EntityManager em, final String account, final String key) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setPublicKey(key);
        return prepareManagementBean(em, settings).processMember(request);
    }

    private ProcessMemberResponse setVault(final String account, final String vault) {
        return inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
            request.setAction(Action.UPDATE);
            request.setVault(vault);
            return prepareManagementBean(em, settings).processMember(request);
        });
    }

    private String publicKeyOf(final String account, final String memberId) {
        return memberOf(account, memberId).getPublicKey();
    }

    private String vaultOf(final String account) {
        return memberOf(account, MEMBER_4_ID).getVault();
    }

    private Member memberOf(final String account, final String memberId) {
        return inOwnTransaction(em -> {
            final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, account);
            request.setMemberId(memberId);
            return prepareManagementBean(em, settings).fetchMembers(request);
        }).getMembers().getFirst();
    }

    /** A chamber of member1 at version 1, in which member2 may write and member3 may read, committed. */
    private String chamberOfMember1(final String name) {
        final String id = chamberOfMember1Alone(name);
        assertTrue(inOwnTransaction(em -> addTrustee(em, id, MEMBER_2_ID, TrustLevel.WRITE)).isOk());
        assertTrue(inOwnTransaction(em -> addTrustee(em, id, MEMBER_3_ID, TrustLevel.READ)).isOk());

        return id;
    }

    /** A chamber of member1 at version 1, with no other Trustee, committed. */
    private String chamberOfMember1Alone(final String name) {
        final ProcessCircleResponse created = inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName(name + ' ' + UUID.randomUUID());
            request.setChamber(true);
            request.setCircleKey(PqcValues.chamberValue(1));
            return prepareManagementBean(em, settings).processCircle(request);
        });
        assertTrue(created.isOk(), created.getReturnMessage());

        return created.getCircleId();
    }

    private ProcessTrusteeResponse addTrustee(final EntityManager em, final String circleId, final String memberId) {
        return addTrustee(em, circleId, memberId, TrustLevel.READ);
    }

    private ProcessTrusteeResponse addTrustee(final EntityManager em, final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        return prepareManagementBean(em, settings).processTrustee(request);
    }

    private ProcessTrusteeResponse secretRequest(final EntityManager em, final String account, final String circleId, final String memberId, final String secret) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.ALTER);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setSecret(secret);
        return prepareManagementBean(em, settings).processTrustee(request);
    }

    private ProcessTrusteeResponse changeKey(final EntityManager em, final String circleId, final String value, final int standingOn) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.SECRETS);
        request.setCircleId(circleId);
        request.setCircleKey(value);
        request.setKeyVersion(standingOn);
        return prepareManagementBean(em, settings).processTrustee(request);
    }

    private ProcessTrusteeResponse setSecrets(final EntityManager em, final String circleId, final List<TrusteeSecret> secrets) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.SECRETS);
        request.setCircleId(circleId);
        request.setSecrets(secrets);
        request.setKeyVersion(1);
        return prepareManagementBean(em, settings).processTrustee(request);
    }

    private FetchTrusteeResponse fetchTrustees(final EntityManager em, final String account, final String circleId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setCircleId(circleId);
        final FetchTrusteeResponse response = prepareManagementBean(em, settings).fetchTrustees(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response;
    }

    private String secretOf(final String account, final String circleId, final String memberId) {
        for (final Trustee trustee : inOwnTransaction(em -> fetchTrustees(em, account, circleId)).getTrustees()) {
            if (memberId.equals(trustee.getMemberId())) {
                return trustee.getSecret();
            }
        }
        return null;
    }

    private String circleKeyOf(final String account, final String circleId) {
        final Circle circle = inOwnTransaction(em -> prepareManagementBean(em, settings).fetchCircles(prepareRequest(FetchCircleRequest.class, account)))
                .getCircles().stream().filter(c -> circleId.equals(c.getCircleId())).findFirst().orElseThrow();
        return circle.getCircleKey();
    }
}
