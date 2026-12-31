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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.sql.Connection;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.stream.ContentDownload;
import net.haugr.eds.core.stream.ContentStreamer;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>Requests which only read, while another one commits between two of their
 * statements: a rotation of the Circle Secret moves what is read to the next
 * secret, or a Circle or an account is deleted. Each statement sees the database
 * as it is then, so what belongs together is read by one, or looked for again.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractOvertakenReadTest extends AbstractCommittedRequestsTest {

    private static final String SECRET = "the secret of the other";
    private static final String SHARED_VALUE = "{\"e2e\":1,\"version\":1}";

    /** What a rotation of the Circle Secret does meanwhile: it begins and moves the content, or moves it and ends. */
    private enum Turn { BEGINS, ENDS }

    /** The ways to the content of a Data Object. */
    private enum Reader { FETCH, DOWNLOAD, TOKEN }

    /** The read which authorizes a request asks for the levels which allow it, no other does. */
    private static boolean isAuthorization(final String sql) {
        return sql.contains("from eds_trustees") && sql.contains("trust_level in");
    }

    /**
     * The answer of a request which another one overtakes: what that one does is committed before the first statement
     * for which this says so, or after the last one if there is none.
     */
    private static <T> T overtaken(final Predicate<String> before, final Runnable other, final Function<EntityManager, T> request) {
        final AtomicBoolean done = new AtomicBoolean();
        final T answer;
        try (Session session = database().factory().unwrap(SessionFactory.class).withOptions().statementInspector((UnaryOperator<String>) sql -> {
            if (before.test(sql.toLowerCase(Locale.ROOT)) && done.compareAndSet(false, true)) {
                other.run();
            }
            return sql;
        }).openSession()) {
            session.getTransaction().begin();
            try {
                answer = request.apply(session);
            } finally {
                session.getTransaction().rollback();
            }
        }
        if (done.compareAndSet(false, true)) {
            other.run();
        }

        return answer;
    }

    /** The statement which comes after the first one of the kind; it is an error if none of the kind is sent. */
    private static <T> T overtakenAfter(final Predicate<String> kind, final Runnable other, final Function<EntityManager, T> request) {
        final AtomicBoolean seen = new AtomicBoolean();
        final T answer = overtaken(sql -> {
            final boolean after = seen.get();
            seen.compareAndSet(false, kind.test(sql));
            return after;
        }, other, request);
        assertTrue(seen.get(), "The request reads what the other one changes.");

        return answer;
    }

    /** Rotates the Circle Secret, as the job does, with all the content which there is. */
    private void rotate(final String circleId, final Turn turn) {
        final long circle = idOf(CircleEntity.class, circleId);
        CircleRotations.forget(circle);
        inTransaction(em -> {
            askable(em, circleId);
            return circleId;
        });
        ok(inTransaction(em -> send(em, circle(Action.ROTATE, circleId, null))));
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle);
        assertNotNull(handoff, "The request hands the secrets over.");
        try {
            final RotationManager.Rotation rotation = inTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
            for (final long content : inTransaction(em -> new RotationManager(settings, em, null).next(rotation, 10))) {
                assertEquals(Boolean.TRUE, inTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, content)));
            }
            if (turn == Turn.ENDS) {
                assertEquals(RotationManager.Outcome.DONE, inTransaction(em -> new RotationManager(settings, em, null).end(rotation)));
            }
        } finally {
            CircleRotations.finished(handoff);
            CircleRotations.forget(circle);
        }
    }

    /** A Circle with a shared value, whose other Trustee has a secret; its ID. */
    private String circleWithSecrets(final String name, final String memberId) {
        return inTransaction(em -> {
            final ProcessCircleRequest create = circle(Action.CREATE, null, name);
            create.setChamber(true);
            create.setCircleKey(SHARED_VALUE);
            final String circleId = ok(send(em, create)).getCircleId();
            final ProcessTrusteeRequest add = trustee(MEMBER_1, Action.ADD, circleId, memberId, TrustLevel.WRITE);
            add.setSecret(SECRET);
            ok(send(em, add));

            return circleId;
        });
    }

    @ParameterizedTest
    @CsvSource({"BEGINS,FETCH", "BEGINS,DOWNLOAD", "BEGINS,TOKEN", "ENDS,FETCH", "ENDS,DOWNLOAD", "ENDS,TOKEN"})
    void testContentWhichARotationMovedMeanwhileIsRead(final Turn turn, final Reader reader) {
        final String circleId = newCircle("moved " + turn + ' ' + reader, MEMBER_2_ID, TrustLevel.READ);
        final byte[] content = generateData(300);
        final String dataId = ok(send(data(Action.ADD, null, request -> {
            request.setCircleId(circleId);
            request.setDataName("moved");
            request.setData(content.clone());
        }))).getDataId();
        final byte[] session = session(MEMBER_2);

        overtakenAfter(AbstractOvertakenReadTest::isAuthorization, () -> rotate(circleId, turn), em -> {
            final ShareBean bean = prepareShareBean(em, settings);
            switch (reader) {
                case FETCH -> {
                    final FetchDataRequest request = prepareSessionRequest(FetchDataRequest.class, session.clone());
                    request.setDataId(dataId);
                    assertArrayEquals(content, ok(bean.fetchData(request)).getData());
                }
                case DOWNLOAD -> {
                    final ContentDownload download = bean.prepareContent(session.clone(), dataId, null, null);
                    assertTrue(download.isOk(), () -> download.error().getReturnMessage());
                }
                case TOKEN -> assertNotNull(ok(bean.downloadToken(session.clone(), dataId)).getToken());
            }
            return reader;
        });
    }

    /**
     * The content is encrypted anew with the next secret while it is streamed. PostgreSQL streams what it began with; H2 has no
     * snapshot, so the stream ends, but the content is whole and not called damaged: the length and the header stay the same.
     */
    @ParameterizedTest
    @EnumSource(Turn.class)
    void testContentWhichARotationMovesWhileItIsStreamedIsNotCalledDamaged(final Turn turn) throws Exception {
        final String circleId = newCircle("streamed " + turn, MEMBER_2_ID, TrustLevel.READ);
        final byte[] content = generateData(5 << 20);
        final String dataId = ok(send(data(Action.ADD, null, request -> {
            request.setCircleId(circleId);
            request.setDataName("streamed");
            request.setData(content.clone());
        }))).getDataId();
        final byte[] session = session(MEMBER_2);
        final ContentDownload download = inTransaction(em -> prepareShareBean(em, settings).prepareContent(session, dataId, null, null));
        assertTrue(download.isOk());

        final ByteArrayOutputStream received = new ByteArrayOutputStream();
        try (Connection connection = database().dataSource().getConnection();
             OutputStream output = new OutputStream() {
                 @Override
                 public void write(final int single) {
                     write(new byte[] { (byte) single }, 0, 1);
                 }

                 @Override
                 public void write(final byte[] bytes, final int offset, final int length) {
                     if (received.size() == 0) {
                         rotate(circleId, turn);
                     }
                     received.write(bytes, offset, length);
                 }
             }) {
            connection.setAutoCommit(false);
            if (database().dialect() == LockSql.Dialect.POSTGRESQL) {
                ContentStreamer.stream(connection, download, output, 1024);
                assertArrayEquals(content, received.toByteArray());
            } else {
                final ContentStreamer.ContentException ended = assertThrows(ContentStreamer.ContentException.class,
                        () -> ContentStreamer.stream(connection, download, output, 1024));
                assertFalse(ended.isDamaged(), ended.getMessage());
            }
            connection.rollback();
        }
    }

    /** The Data Object gets another case of its name and the Circle a new secret, once the name was looked up: the fetch begins again, and reads the content. */
    @ParameterizedTest
    @CsvSource({ "BEGINS, true", "BEGINS, false", "ENDS, true", "ENDS, false" })
    void testAFetchByNameWhichBeginsAgainReadsContentWithANewSecret(final Turn turn, final boolean withSession) {
        final String circleId = newCircle("begins again " + turn + ' ' + withSession, MEMBER_2_ID, TrustLevel.READ);
        final byte[] content = generateData(300);
        final String dataId = addNamed(circleId, content);
        final byte[] session = session(MEMBER_2);
        overtakenAfter(AbstractOvertakenReadTest::isLookupOfAName, () -> {
            ok(send(data(Action.UPDATE, dataId, request -> request.setDataName("MOVED"))));
            rotate(circleId, turn);
        }, em -> {
            assertArrayEquals(content, ok(prepareShareBean(em, settings).fetchData(byName(circleId, withSession ? session : null))).getData());
            return withSession;
        });
    }

    /** The content is damaged as well: the fetch which began again finds it, and marks it. */
    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void testAFetchByNameWhichBeginsAgainMarksDamagedContent(final boolean withSession) {
        final String circleId = newCircle("begins again damaged " + withSession, MEMBER_2_ID, TrustLevel.READ);
        final String dataId = addNamed(circleId, generateData(300));
        final byte[] session = session(MEMBER_2);
        overtakenAfter(AbstractOvertakenReadTest::isLookupOfAName, () -> {
            ok(send(data(Action.UPDATE, dataId, request -> request.setDataName("MOVED"))));
            inTransaction(em -> em.createNativeQuery("UPDATE eds_data SET checksum = 'damaged' WHERE metadata_id = (SELECT id FROM eds_metadata WHERE external_id = ?)")
                    .setParameter(1, dataId).executeUpdate());
        }, em -> {
            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), prepareShareBean(em, settings).fetchData(byName(circleId, withSession ? session : null)).getReturnCode());
            assertEquals("FAILED", em.createNativeQuery("SELECT sanity_status FROM eds_data WHERE metadata_id = (SELECT id FROM eds_metadata WHERE external_id = ?)")
                    .setParameter(1, dataId).getSingleResult().toString());
            return withSession;
        });
    }

    private static boolean isLookupOfAName(final String sql) {
        return sql.contains("name_lower=?") && sql.contains("from eds_metadata");
    }

    private String addNamed(final String circleId, final byte[] content) {
        return ok(send(data(Action.ADD, null, request -> {
            request.setCircleId(circleId);
            request.setDataName("moved");
            request.setData(content.clone());
        }))).getDataId();
    }

    private static FetchDataRequest byName(final String circleId, final byte[] session) {
        final FetchDataRequest request = (session != null) ? prepareSessionRequest(FetchDataRequest.class, session.clone()) : prepareRequest(FetchDataRequest.class, MEMBER_2);
        request.setCircleId(circleId);
        request.setDataName("moved");

        return request;
    }

    /** The rows of the others are read after the own one, and are sealed with the next secret by then. */
    @ParameterizedTest
    @CsvSource({"BEGINS", "ENDS"})
    void testTheSecretsOfTheTrusteesAreOpenedBesideARotation(final Turn turn) {
        final String memberId = newMember("with a secret " + turn);
        final String circleId = circleWithSecrets("secrets " + turn, memberId);
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, MEMBER_1);
        request.setCircleId(circleId);

        final FetchTrusteeResponse response = ok(overtakenAfter(AbstractOvertakenReadTest::isAuthorization, () -> rotate(circleId, turn),
                em -> prepareManagementBean(em, settings).fetchTrustees(request)));

        assertEquals(SECRET, response.getTrustees().stream().filter(trustee -> memberId.equals(trustee.getMemberId())).findFirst().orElseThrow().getSecret());
    }

    /** The shared value is in the row of the Circle, and the secret it is sealed with in the row of the Trustee. */
    @ParameterizedTest
    @CsvSource({"BEGINS", "ENDS"})
    void testTheSharedValueOfACircleIsOpenedBesideARotation(final Turn turn) {
        final String circleId = circleWithSecrets("shared value " + turn, newMember("beside a shared value " + turn));
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, MEMBER_1);
        request.setCircleId(circleId);

        final FetchCircleResponse response = ok(overtakenAfter(AbstractOvertakenReadTest::isAuthorization, () -> rotate(circleId, turn),
                em -> prepareManagementBean(em, settings).fetchCircles(request)));

        assertEquals(SHARED_VALUE, response.getCircles().getFirst().getCircleKey());
    }

    @Test
    void testALoginBesideTheDeletionOfACircleSucceeds() {
        final Scene scene = newScene("login beside a deletion");

        final EDSResponse answer = overtakenAfter(AbstractOvertakenReadTest::isAuthorization, () -> ok(inTransaction(em -> send(em, circle(Action.DELETE, scene.circleId(), null)))),
                em -> send(em, member(scene.name(), Action.LOGIN, request -> { })));

        ok(answer);
    }

    /** An administrator needs no Trustee row to ask, so nothing has loaded the Circle or the Member before. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testAListOfTrusteesBesideTheDeletionOfWhatItIsForIsAnswered(final boolean ofCircle) {
        final Scene scene = newScene("listed beside a deletion " + ofCircle);
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCircleId(ofCircle ? scene.circleId() : null);
        request.setMemberId(ofCircle ? null : scene.memberId());
        final Function<EntityManager, EDSResponse> deletion = ofCircle
                ? em -> send(em, circle(Action.DELETE, scene.circleId(), null))
                : em -> send(em, member(scene.name(), Action.DELETE, own -> { }));

        final FetchTrusteeResponse response = ok(overtakenAfter(sql -> sql.contains("from eds_trustees") && !isAuthorization(sql),
                () -> ok(inTransaction(deletion)),
                em -> prepareManagementBean(em, settings).fetchTrustees(request)));

        assertEquals(ofCircle ? 2 : 1, response.getTrustees().size());
    }

    /** The place in the Circle can't be made any more, so the invited person tries again, and then finds the invitation without the Circle. */
    @Test
    void testAnAcceptanceBesideTheDeletionOfTheCircleIsBusyAndSucceedsAfterwards() {
        final String circleId = newCircle("invited into a deletion", MEMBER_2_ID, TrustLevel.READ);
        final String name = "invited beside a deletion";
        final byte[] token = ok(send(invitation(MEMBER_1, name, circleId))).getInvitation();

        final RuntimeException failure = assertThrows(RuntimeException.class, () -> acceptBesideTheDeletion(name, token, circleId));

        assertTrue(ConflictFailures.isConflict(failure), "Not a conflict, which the stone answers as busy: " + failure);
        final EDSResponse again = ok(send(acceptance(name, token)));
        assertTrue(again.getReturnMessage().contains("in no Circle yet"), again.getReturnMessage());
    }

    private void acceptBesideTheDeletion(final String name, final byte[] token, final String circleId) {
        overtakenAfter(sql -> sql.contains("from eds_invitations"), () -> ok(inTransaction(em -> send(em, circle(Action.DELETE, circleId, null)))),
                em -> send(em, acceptance(name, token)));
    }

    private static ProcessMemberRequest acceptance(final String name, final byte[] token) {
        return member(name, Action.UPDATE, request -> {
            request.setCredentialType(CredentialType.INVITATION);
            request.setCredential(token.clone());
            request.setNewCredential(credentialOf(name));
        });
    }

    @Test
    void testASessionBesideTheDeletionOfItsAccountIsAnswered() {
        final Scene scene = newScene("session beside a deletion");
        final byte[] session = session(scene.name());
        final FetchMemberRequest request = prepareSessionRequest(FetchMemberRequest.class, session);
        request.setMemberId(scene.memberId());

        final FetchMemberResponse response = overtakenAfter(sql -> sql.contains("from eds_sessions"), () -> ok(send(member(scene.name(), Action.DELETE, own -> { }))),
                em -> prepareManagementBean(em, settings).fetchMembers(request));

        ok(response);
    }
}
