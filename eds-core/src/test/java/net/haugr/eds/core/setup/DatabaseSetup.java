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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.sql.DriverManager;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationTargetException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.Persistence;
import jakarta.persistence.Query;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.SanitizerBean;
import net.haugr.eds.core.ShareBean;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.managers.ClaimCode;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * <p>Primarily, EDS is tested using an in-memory database, which offers
 * more flexibility and greater trust than using mocking. The initial setup
 * is more cumbersome, but the gain is also more trust in the tests - and no
 * need to fiddle with mocks or other things.</p>
 *
 * <p>This class controls the setup parts of the database and offers other
 * small helpful utilities for the tests.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public class DatabaseSetup {

    // Following an upgrade of the H2 Database from 1.4.200 to 2.0.202+, it
    // seems that the internal handling of larger LOB's has been changed,
    // so if the value exceeds 1MB - 16 bytes, then the following error
    // is shown: 'Value too long for column "BINARY VARYING".'
    //   To resolve it, the simplest way was to ensure that no data LOBs
    // were generated using hardcoded sizes, and secondly, by not exceeding
    // the maximum allowed value of 1_048_560 bytes.
    protected static final int LARGE_SIZE_BYTES = 1024 * 1024 - 16;
    protected static final int MEDIUM_SIZE_BYTES = 512 * 1024;

    protected static final String MEMBER_1 = "member1";
    protected static final String MEMBER_2 = "member2";
    protected static final String MEMBER_3 = "member3";
    protected static final String MEMBER_4 = "member4";
    protected static final String MEMBER_5 = "member5";
    protected static final String CIRCLE_1 = "circle1";
    protected static final String CIRCLE_2 = "circle2";
    protected static final String CIRCLE_3 = "circle3";
    protected static final String CIRCLE_1_ID = "d8838d7d-71e7-433d-8790-af7c080e9de9";
    protected static final String CIRCLE_2_ID = "8ba34e12-8830-4a1f-9681-b689cad52009";
    protected static final String CIRCLE_3_ID = "a2797176-a5b9-4dc9-867b-8c5c1bb3a9f9";
    protected static final String ADMIN_ID = "d95a14e6-e1d1-424b-8834-16a79498f4d1";
    protected static final String MEMBER_1_ID = "073dcc8f-ffa6-4cda-8d61-09ba9441e78e";
    protected static final String MEMBER_2_ID = "d842fa67-5387-44e6-96e3-4e8a7ead4c8d";
    protected static final String MEMBER_3_ID = "f32c9422-b3e4-4b52-8d39-82c45f6e80a9";
    protected static final String MEMBER_4_ID = "b629f009-4da2-46ed-91b8-aa9dec54814d";
    protected static final String MEMBER_5_ID = "63cb90cc-c1fb-4c6a-b881-bec278b4e232";

    // The PBE iterations should be at least 600.000, but as this is slow, for testing, we use
    // a lower number. If changed, please re-generate the test data!
    /** Sets the date a Circle Secret was made: a request to rotate a young one does nothing, so the tests make it older. */
    private static final String AGE_ACTIVE_KEY = "UPDATE eds_keys SET added = ? WHERE status = 'ACTIVE' AND circle_id = "
            + "(SELECT id FROM eds_circles WHERE external_id = ?)";
    private static final String TEST_PBE_ITERATIONS = "1024";
    // The iterations which the test data stores for the setting, as the settings of the database are not those of the test stone.
    private static final String STORED_PBE_ITERATIONS = "210000";
    // Secrets must pass the EntropyVerifier, so the test credentials are
    // derived from the account name and a random suffix, which on its own
    // is strong enough. If changed, please re-generate the test data!
    private static final String PASSPHRASE_SUFFIX = " pjvgr.yxupm-37i23.8kq4h_9s";
    // The MasterKey secret of the test data (data.sql), installed before each
    // test. If changed, please re-generate the test data!
    protected static final String TEST_MASTERKEY_SECRET = passphraseOf("Test MasterKey");
    // The salt and the iterations of the stretch of the test MasterKey (stored in data.sql). If changed, please
    // re-generate the test data!
    private static final byte[] TEST_KDF_SALT = "eds-test-masterkey-salt-0123456".getBytes(StandardCharsets.UTF_8);
    /**
     * A copy of the salt, so the array of the test data can't be changed by a test.
     *
     * @return The salt
     */
    public static byte[] testKdfSalt() {
        return TEST_KDF_SALT.clone();
    }

    public static final int TEST_KDF_ITERATIONS = MasterKey.MIN_ITERATIONS;
    // A new MasterKey secret, which differs from the default MasterKey.
    protected static final String NEW_MASTERKEY_SECRET = passphraseOf("MasterKey");
    // A new Passphrase for an existing or invited Account.
    protected static final String NEW_PASSPHRASE = passphraseOf("New Passphrase");
    /** A name of marks in the wrong order, which the normaliser of the JDK sorts in the square of their number: many seconds. */
    protected static final String MANY_MARKS = "a" + "\u0301".repeat(50_000) + "\u0316".repeat(50_000);
    /** The time within which a request with such a name is answered. */
    protected static final Duration MANY_MARKS_LIMIT = Duration.ofSeconds(2);
    private static final String DEFAULT_ACCOUNT_NAME = "New Account Name";
    private static final MemberRole DEFAULT_ROLE = MemberRole.STANDARD;
    private static final String DEFAULT_SECRET = passphraseOf("My Super Secret");
    private static final String TIMESTAMP = "yyyyMMddHHmmssSSS";
    private static final String PERSISTENCE_NAME = "net.haugr.jpa";
    private static final EntityManagerFactory FACTORY = Persistence.createEntityManagerFactory(PERSISTENCE_NAME);
    protected final EntityManager entityManager = FACTORY.createEntityManager();
    // The database of the tests, for the SchemaManager: connections of their own, made from the
    // settings of the persistence unit, so it's the same database whichever it is.
    protected final DataSource dataSource = (DataSource) Proxy.newProxyInstance(
            DatabaseSetup.class.getClassLoader(), new Class<?>[] { DataSource.class }, (proxy, method, args) -> {
                if ("getConnection".equals(method.getName())) {
                    final Map<String, Object> properties = FACTORY.getProperties();
                    // Hibernate masks the user and password in the factory's
                    // properties; the persistence unit (H2 in memory) has "sa"
                    // and an empty password.
                    return DriverManager.getConnection(
                            String.valueOf(properties.get("jakarta.persistence.jdbc.url")),
                            System.getProperty("jakarta.persistence.jdbc.user", "sa"),
                            System.getProperty("jakarta.persistence.jdbc.password", ""));
                }
                throw new UnsupportedOperationException(method.getName());
            });
    protected final CommonDao dao = new CommonDao(entityManager);
    protected final SchemaManager schemaManager = new SchemaManager(dataSource);
    protected final Settings settings = Settings.getInstance();
    protected final Crypto crypto = new Crypto(settings);

    @BeforeEach
    void setup() {
        final EntityTransaction transaction = entityManager.getTransaction();
        if (transaction != null) {
            transaction.begin();
        }
        settings.set(StandardSetting.IS_READY.getKey(), "true");
        // The tests are a test stone: its start, and nothing else, opens the claim (ClaimCode); no test relies on a gate which is open by itself.
        ClaimCode.getInstance().start(true, false, null);
        installTestMasterKey();
        // The test data (data.sql) was generated with this number of
        // iterations. In production, the StartupBean loads the persisted
        // value, but the tests are not using the StartupBean.
        settings.set(StandardSetting.PBE_ITERATIONS.getKey(), TEST_PBE_ITERATIONS);
    }

    @AfterEach
    void tearDown() {
        final EntityTransaction transaction = entityManager.getTransaction();
        if (transaction != null) {
            transaction.rollback();
        }
    }


    /**
     * Installs the MasterKey, which the test data was generated with, as
     * version 1. Tests may change or lock the MasterKey, so it is installed
     * again before each test.
     */
    protected static void deleteCircles(final EntityManager entityManager) {
        // A stone which has had accounts has Circles (a claim is refused then); the rows go with their keys and folders.
        entityManager.flush();
        entityManager.createNativeQuery("DELETE FROM eds_circles").executeUpdate();
        entityManager.clear();
    }

    /**
     * Makes the Circle Secret of the Circle look as old as given, by the date it was made: a request to rotate a
     * Circle which was made a moment ago does nothing (a Circle Secret is rotated by request once it is 10 minutes
     * old). The date of a row is not set by the entity, so a statement of a database writer sets it; the persistence
     * context is let go of, as it holds the old row.
     *
     * @param circleExternalId The ID of the Circle
     * @param by How old the Circle Secret is made
     */
    protected void age(final String circleExternalId, final Duration by) {
        entityManager.flush();
        age(entityManager, circleExternalId, by);
        entityManager.clear();
    }

    /**
     * As above, for a test which runs the request in an own transaction: the statement is run in the transaction of the
     * given EntityManager, which is neither flushed nor cleared.
     *
     * @param em The EntityManager whose transaction is used
     * @param circleExternalId The ID of the Circle
     * @param by How old the Circle Secret is made
     */
    protected static void age(final EntityManager em, final String circleExternalId, final Duration by) {
        assertEquals(1, em.createNativeQuery(AGE_ACTIVE_KEY).setParameter(1, Utilities.newDate().minus(by))
                .setParameter(2, circleExternalId).executeUpdate(), "the Circle has one active secret");
    }

    /**
     * Makes a request to rotate the Circle be acted on: the Circle Secret is made old enough, and the Circle is not
     * due (a request does nothing for a Circle which is due). For a test which runs the request in an own
     * transaction.
     *
     * @param em The EntityManager whose transaction is used
     * @param circleExternalId The ID of the Circle
     */
    protected static void askable(final EntityManager em, final String circleExternalId) {
        final CommonDao circles = new CommonDao(em);
        final CircleEntity circle = circles.find(CircleEntity.class, circleExternalId);
        circle.setRotateCircleKeyDue(null);
        circles.save(circle);
        em.flush();
        age(em, circleExternalId, Duration.ofMinutes(11));
    }

    /** Derives a MasterKey as the test data has it: the salt and the few iterations of the tests, so a test isn't slowed by the stretch. */
    protected static MasterKey.Material deriveTestKey(final byte[] secret) {
        return MasterKey.derive(secret, testKdfSalt(), TEST_KDF_ITERATIONS);
    }

    protected static void installTestMasterKey() {
        MasterKey.getInstance().install(deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1);
    }

    protected ManagementBean prepareManagementBean() {
        return prepareManagementBean(this.settings);
    }

    protected ManagementBean prepareManagementBean(final Settings settings) {
        return prepareManagementBean(entityManager, settings);
    }

    /**
     * <p>The ManagementBean of the tests. The stone of the tests holds settings in its memory which its rows do not:
     * the tests do not start it with the StartupBean, the fixture gives it fewer PBE iterations than the rows hold,
     * and a test sets what it tests in the memory alone. An unlock sets the memory of a stone from its rows, as does
     * the load of the MasterKey at the start, so this bean puts back what the memory held before, and a test goes on
     * with the settings it made. Whether the stone is ready and the removal of a stored source of the MasterKey are
     * left as the unlock made them.</p>
     *
     * <p>A test of what an unlock or a start does to the memory makes its own {@code new ManagementBean}.</p>
     */
    protected ManagementBean prepareManagementBean(final EntityManager entityManager, final Settings stone) {
        // The schema manager knows the database, which the version request
        // reports; H2 in memory here.
        return new ManagementBean(entityManager, schemaManager, stone, null, null) {

            @Override
            public MasterKeyResponse masterKey(final MasterKeyRequest request) {
                return keepingTheMemory(stone, () -> super.masterKey(request));
            }

            @Override
            public boolean loadMasterKey() {
                return keepingTheMemory(stone, super::loadMasterKey);
            }
        };
    }

    /** Runs an unlock, and puts back the settings which the memory of the stone held before it, see {@link #prepareManagementBean(EntityManager, Settings)}. */
    protected static <T> T keepingTheMemory(final Settings stone, final Supplier<T> unlock) {
        final Map<String, String> before = stone.get();
        final T answer;
        try {
            answer = unlock.get();
        } finally {
            // Also after an unlock which failed: one which fails late has set the memory already.
            for (final Map.Entry<String, String> held : before.entrySet()) {
                final String key = held.getKey();
                final boolean ownOfTheUnlock = StandardSetting.IS_READY.getKey().equals(key) || MasterKeyManager.STORED_SOURCE.equals(key);
                if (!ownOfTheUnlock && !held.getValue().equals(stone.get(key))) {
                    stone.set(key, held.getValue());
                }
            }
        }

        return answer;
    }

    protected ShareBean prepareShareBean() {
        return prepareShareBean(settings);
    }

    protected ShareBean prepareShareBean(final Settings settings) {
        return prepareShareBean(entityManager, settings);
    }

    protected ShareBean prepareShareBean(final EntityManager entityManager, final Settings settings) {
        return new ShareBean(entityManager, settings);
    }

    protected SanitizerBean prepareSanitizerBean() {
        return prepareSanitizerBean(settings);
    }

    protected SanitizerBean prepareSanitizerBean(final Settings settings) {
        return prepareSanitizerBean(entityManager, settings);
    }

    protected SanitizerBean prepareSanitizerBean(final EntityManager entityManager, final Settings settings) {
        return new SanitizerBean(entityManager, settings);
    }

    /**
     * An entity manager which runs the action once, when a query is created whose name (or, for a native query, whose
     * text) contains the prefix: right before it runs, or, with {@code after}, right after the first single result.
     */
    protected EntityManager acting(final String queryPrefix, final boolean after, final Runnable action) {
        final boolean[] done = {false};
        return (EntityManager) Proxy.newProxyInstance(DatabaseSetup.class.getClassLoader(), new Class<?>[]{EntityManager.class}, (proxy, method, args) -> {
            final boolean named = ("createNamedQuery".equals(method.getName()) || "createNativeQuery".equals(method.getName()))
                    && ((String) args[0]).contains(queryPrefix);
            if (named && !after && !done[0]) {
                done[0] = true;
                action.run();
            }
            try {
                final Object result = method.invoke(entityManager, args);
                if (named && after && !done[0]) {
                    return Proxy.newProxyInstance(DatabaseSetup.class.getClassLoader(), new Class<?>[]{Query.class}, (queryProxy, queryMethod, queryArgs) -> {
                        try {
                            final Object value = queryMethod.invoke(result, queryArgs);
                            if ("getSingleResult".equals(queryMethod.getName()) && !done[0]) {
                                done[0] = true;
                                action.run();
                            }
                            return (value == result) ? queryProxy : value;
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
                }
                return result;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    /**
     * Returns the Passphrase used in the tests for the given Account.
     *
     * @param account Account Name
     * @return Passphrase for the Account
     */
    protected static String passphraseOf(final String account) {
        return account + PASSPHRASE_SUFFIX;
    }

    /**
     * Returns the Passphrase used in the tests for the given Account, as
     * the bytes used as Credential in the Requests.
     *
     * @param account Account Name
     * @return Passphrase for the Account as bytes
     */
    protected static byte[] credentialOf(final String account) {
        return Crypto.stringToBytes(passphraseOf(account));
    }

    /**
     * Claims a stone without accounts with the login of the account (only a login or the MasterKey request claims a
     * stone, as their answers carry the account recovery code of the Stone Administrator).
     *
     * @param bean    The bean of the requests
     * @param account The name, whose passphrase is the one of {@link #credentialOf}
     * @return The answer of the login
     */
    protected static ProcessMemberResponse claimByLogin(final ManagementBean bean, final String account) {
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, account);
        login.setAction(Action.LOGIN);
        return bean.processMember(login);
    }

    protected static <T extends Authentication> T prepareRequest(final Class<T> clazz, final String account) {
        try {
            final T request = clazz.getConstructor().newInstance();

            request.setAccountName(account);
            request.setCredential(credentialOf(account));
            request.setCredentialType(CredentialType.PASSPHRASE);

            return request;
        } catch (InstantiationException | IllegalAccessException | NoSuchMethodException | InvocationTargetException e) {
            throw new EDSException(ReturnCode.ERROR, "Cannot instantiate Request Object", e);
        }
    }

    /**
     * Prepares a Request with the Session token from a login. The token is
     * copied, as EDS overwrites the credential of a request after use.
     *
     * @param clazz   Request class
     * @param session Session token, as returned by the login
     * @param <T>     Request type
     * @return New Request
     */
    protected static <T extends Authentication> T prepareSessionRequest(final Class<T> clazz, final byte[] session) {
        try {
            final T request = clazz.getConstructor().newInstance();

            request.setCredential(Arrays.copyOf(session, session.length));
            request.setCredentialType(CredentialType.SESSION);

            return request;
        } catch (InstantiationException | IllegalAccessException | NoSuchMethodException | InvocationTargetException e) {
            throw new EDSException(ReturnCode.ERROR, "Cannot instantiate Request Object", e);
        }
    }

    protected MemberEntity prepareMember(final String externalId, final String accountName, final KeyAlgorithm algorithm, final String publicKey, final String privateKey) {
        final MemberEntity entity = new MemberEntity();
        entity.setName(accountName);
        entity.setPbeAlgorithm(settings.getPasswordAlgorithm());
        entity.setPbeIterations(settings.getPasswordIterations());
        entity.setKeyAlgorithm(algorithm);
        entity.setSalt(crypto.sealWithMasterKey("eds/member/salt|" + externalId, Crypto.stringToBytes(externalId)));
        entity.setPublicKey(publicKey);
        entity.setPrivateKey(privateKey);
        entity.setMemberRole(DEFAULT_ROLE);
        save(entity);

        return entity;
    }

    protected MemberEntity prepareMember(final String externalId, final MemberKeyPair keyPair) {
        final KeyAlgorithm pbeAlgorithm = settings.getPasswordAlgorithm();
        final byte[] salt = generateData(16);
        final SecretEDSKey secretKey = crypto.generatePasswordKey(pbeAlgorithm, Crypto.stringToBytes(DEFAULT_SECRET), salt, settings.getPasswordIterations());

        return prepareMember(externalId,
                DEFAULT_ACCOUNT_NAME,
                settings.getAsymmetricAlgorithm(),
                keyPair.getPublic().armored(),
                crypto.protectPrivateKeys(secretKey, Crypto.stringToBytes("eds/member/key|" + externalId), "eds/member/key-outer|" + externalId, keyPair));
    }

    protected static ProcessDataRequest prepareAddDataRequest(final String account, final String circleId, final String dataName, final int bytes) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, account);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setDataName(dataName);
        request.setTypeName(Constants.DATA_TYPENAME);
        request.setData(generateData(bytes));

        return request;
    }

    protected static byte[] generateData(final int bytes) {
        byte[] data = null;

        if (bytes > 0) {
            data = new byte[bytes];
            final SecureRandom random = new SecureRandom();
            random.nextBytes(data);
        }

        return data;
    }

    /**
     * An EntityManager which is closed already, as one whose database is
     * gone: every use of it fails.
     *
     * @return The closed EntityManager
     */
    protected EntityManager closedEntityManager() {
        try (EntityManager closed = entityManager.getEntityManagerFactory().createEntityManager()) {
            return closed;
        }
    }

    /**
     * Some of our tests require that we change the Settings, but as changing
     * the settings may affect other tests, hence for those - a new Settings
     * instance is enforced.
     *
     * @return New Settings instance
     */
    protected Settings newSettings() {
        final Settings mySettings = Settings.independent();
        mySettings.set(StandardSetting.PBE_ITERATIONS.getKey(), TEST_PBE_ITERATIONS);

        return mySettings;
    }

    /**
     * The settings as a client echoes them to change one: the test stone applies fewer iterations than the rows of
     * the database hold, so a copy of what it shows carries the stored number, as a stone whose settings are those
     * of its database shows them.
     *
     * @param shown What the stone showed
     * @return A copy with the stored number of PBE iterations
     */
    protected static Map<String, String> asStored(final Map<String, String> shown) {
        final Map<String, String> copy = new HashMap<>(shown);
        copy.put(StandardSetting.PBE_ITERATIONS.getKey(), STORED_PBE_ITERATIONS);

        return copy;
    }

    /**
     * Makes another Member an Administrator of a Circle, as the Stone
     * Administrator does, so the Circle's only Administrator may leave it,
     * be invalidated or deleted (a Circle keeps an Administrator).
     *
     * @param circleId The external ID of the Circle
     * @param memberId The external ID of the Member, who is a Trustee of it
     */
    protected void makeAdministratorOf(final String circleId, final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.ALTER);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(TrustLevel.ADMIN);
        final ProcessTrusteeResponse response = prepareManagementBean().processTrustee(request);
        if (!response.isOk()) {
            throw new IllegalStateException(response.getReturnMessage());
        }
    }

    /**
     * Makes a second administrator, as the Stone Administrator does: an account
     * with the role ADMIN which has chosen its passphrase, and is not the
     * Stone Administrator (it has no mark).
     *
     * @param bean The bean to make it with
     * @return The name of the account, whose passphrase is that of the tests
     */
    protected String createAdministrator(final ManagementBean bean) {
        final String account = "second admin";
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(account);
        request.setNewCredential(credentialOf(account));
        request.setMemberRole(MemberRole.ADMIN);
        final ProcessMemberResponse response = bean.processMember(request);
        if (!response.isOk()) {
            throw new IllegalStateException(response.getReturnMessage());
        }
        hasChosenPassphrase(account);

        return account;
    }

    protected KeyEntity prepareKey() {
        final KeyEntity entity = new KeyEntity();
        // The Circle Secret of the first Circle of the test data.
        entity.setCircle(find(CircleEntity.class, 1L));
        entity.setAlgorithm(settings.getSymmetricAlgorithm());
        entity.setStatus(Status.ACTIVE);
        save(entity);

        return entity;
    }

    protected CircleEntity prepareCircle(final String externalId, final String name) {
        final CircleEntity entity = new CircleEntity();
        entity.setExternalId(externalId);
        entity.setName(name);
        save(entity);

        return entity;
    }

    /**
     * The account was made by an administrator and its Member has since
     * chosen their own passphrase. For the tests which use such an account
     * and aren't about the choosing: the account is as the choosing leaves
     * it, with the passphrase of the tests (the stone refuses a new passphrase
     * which is the old one, so the test can't do it through a request).
     *
     * @param account The account's name
     */
    protected void hasChosenPassphrase(final String account) {
        final MemberEntity entity = dao.findMemberByName(account);
        entity.setMustChangePassphrase(false);
        save(entity);
    }

    protected <E extends EDSEntity> void save(final E entity) {
        dao.save(entity);
    }

    protected <E extends EDSEntity> void persistAndDetach(final E entity) {
        save(entity);
        entityManager.flush();
        entityManager.clear();
    }

    protected <E extends EDSEntity> E find(final Class<E> edsEntity, final Long id) {
        return dao.find(edsEntity, id);
    }

    protected String toString(final LocalDateTime date) {
        String str = null;

        if (date != null) {
            final SimpleDateFormat sdf = new SimpleDateFormat(TIMESTAMP, Locale.ENGLISH);
            str = sdf.format(date);
        }

        return str;
    }

    /**
     * To properly test the cases where the SanityCheck is supposed to fail,
     * i.e., the Data Checksum is not matching the data anymore - a backdoor
     * is needed into the database whereby it is achieved. This method will
     * do just that.
     *
     * @param response    Process Data Response Object
     * @param sanityCheck The timestamp for the last sanity check
     * @param status      The Sanity Status to use
     */
    protected void falsifyChecksum(final ProcessDataResponse response, final LocalDateTime sanityCheck, final SanityStatus status) {
        // Now to the tricky part. We wish to test that the checksum is invalid,
        // and thus resulting in a correct error message. As the checksum is
        // controlled internally by EDS, it cannot be altered (rightfully) via
        // the API. Hence, we have to modify it directly in the database!
        final String jql = "select d from DataEntity d where d.metadata.externalId = :eid";
        final Query query = entityManager
                .createQuery(jql)
                .setParameter("eid", response.getDataId());
        final DataEntity entity = (DataEntity) query.getSingleResult();
        entity.setChecksum(UUID.randomUUID().toString());
        entity.setSanityStatus(status);
        entity.setSanityChecked(sanityCheck);
        entityManager.persist(entity);
    }
}
