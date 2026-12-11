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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.time.ZoneId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A time which the stone stores is stored with the digits it holds, whatever
 * the zone of the JVM: also a time which reads as an hour the clock of that zone
 * skips in spring. The stone writes its times as the UTC wall clock; bound to
 * the database through the zone of the JVM, such a time does not exist there
 * and was stored an hour later, so a sealed row failed its own seal at the next
 * load (R9-DATA-1). Nothing in the stone converts a time to a local zone.</p>
 *
 * <p>The tests need a JVM in a zone with summer time: the surefire execution
 * "zone-east-of-utc" of the module (Pacific/Auckland), which the default
 * execution leaves out. The zone check is a hard assertion on purpose.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractSealedTimeZoneTest extends DatabaseSetup {

    // Pacific/Auckland goes from 02:00 to 03:00 on the last Sunday of September: this local time does not exist there.
    private static final LocalDateTime SKIPPED = LocalDateTime.of(2027, 9, 26, 2, 30, 0);
    private static final LocalDateTime EXISTING = LocalDateTime.of(2027, 6, 15, 10, 15, 30);
    private static EntityManagerFactory own;

    private EntityManager em;
    private CommonDao ownDao;

    /**
     * Opens the database the tests run on.
     *
     * @param database The database
     */
    protected static void use(final LockDatabase database) {
        own = database.factory();
    }

    @AfterAll
    static void closeOwnDatabase() {
        if (own != null) {
            own.close();
        }
    }

    // Every test works in a transaction of its own which is rolled back, so the database stays as it was made.
    @BeforeEach
    void beginOwnTransaction() {
        em = own.createEntityManager();
        em.getTransaction().begin();
        ownDao = new CommonDao(em);
    }

    @AfterEach
    void rollBackOwnTransaction() {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }

    @Test
    void testTheDueDateOfARotationInTheSkippedHourIsStoredAsSealed() {
        theZoneSkipsTheHour();
        final CircleEntity circle = firstCircle();
        circle.setRotateCircleKeyDue(SKIPPED);
        em.persist(circle);
        em.flush();
        em.clear();

        // The load checks the seal: a time stored otherwise than sealed fails here.
        final CircleEntity loaded = em.find(CircleEntity.class, circle.getId());

        assertEquals(SKIPPED, loaded.getRotateCircleKeyDue());
    }

    @Test
    void testTheExpiryOfAnInvitationInTheSkippedHourIsStoredAsSealed() {
        theZoneSkipsTheHour();
        final MemberEntity member = member(MEMBER_5);
        member.setInvitationExpire(SKIPPED);
        em.persist(member);
        em.flush();
        em.clear();

        final MemberEntity loaded = em.find(MemberEntity.class, member.getId());

        assertEquals(SKIPPED, loaded.getInvitationExpire());
    }

    @Test
    void testTheDueDateWrittenThroughTheEntityIsInTheColumnWithTheSameDigits() {
        theZoneSkipsTheHour();
        final CircleEntity circle = firstCircle();
        circle.setRotateCircleKeyDue(EXISTING);
        em.persist(circle);
        em.flush();

        final String text = (String) em
                .createNativeQuery("select cast(rotate_circle_key_due as varchar) from eds_circles where id = :id")
                .setParameter("id", circle.getId()).getSingleResult();

        assertTrue(text.startsWith("2027-06-15 10:15:30"), text);
    }

    @Test
    void testATimeWrittenByANativeUpdateIsReadBackWithTheSameDigits() {
        theZoneSkipsTheHour();
        final long id = member(MEMBER_4).getId();
        em.createNativeQuery("update eds_members set first_failed_at = timestamp '2027-06-15 10:15:30' where id = :id")
                .setParameter("id", id).executeUpdate();

        final String text = firstFailedAt(id);

        assertTrue(text.startsWith("2027-06-15 10:15:30"), text);
    }

    @Test
    void testTheLockOfAnAttemptIsStoredWithTheDigitsOfTheTimesGiven() {
        theZoneSkipsTheHour();
        final long id = member(MEMBER_3).getId();

        assertTrue(ownDao.beginAttempt(id, SKIPPED, SKIPPED.minusMinutes(15), 1, SKIPPED.plusMinutes(15)));
        final String first = firstFailedAt(id);
        final String until = lockedUntil(id);
        assertTrue(first.startsWith("2027-09-26 02:30:00"), first);
        assertTrue(until.startsWith("2027-09-26 02:45:00"), until);

        // Still locked a minute before the lock ends, and open a minute after: the lock is read in the same digits.
        final LocalDateTime windowStart = SKIPPED.minusMinutes(1);
        assertFalse(ownDao.beginAttempt(id, SKIPPED.plusMinutes(14), windowStart, 1, SKIPPED.plusMinutes(29)));
        assertTrue(ownDao.beginAttempt(id, SKIPPED.plusMinutes(16), windowStart, 1, SKIPPED.plusMinutes(31)));
    }

    private CircleEntity firstCircle() {
        return em.createQuery("select c from CircleEntity c order by c.id", CircleEntity.class)
                .setMaxResults(1).getSingleResult();
    }

    private MemberEntity member(final String name) {
        return em.createQuery("select m from MemberEntity m where m.name = :name", MemberEntity.class)
                .setParameter("name", name).getSingleResult();
    }

    private String firstFailedAt(final long id) {
        return (String) em.createNativeQuery("select cast(first_failed_at as varchar) from eds_members where id = :id")
                .setParameter("id", id).getSingleResult();
    }

    private String lockedUntil(final long id) {
        return (String) em.createNativeQuery("select cast(locked_until as varchar) from eds_members where id = :id")
                .setParameter("id", id).getSingleResult();
    }

    private static void theZoneSkipsTheHour() {
        final ZoneId zone = ZoneId.systemDefault();
        assertTrue(zone.getRules().getValidOffsets(SKIPPED).isEmpty(),
                "This test needs a JVM in a zone which skips " + SKIPPED
                + ": the surefire execution zone-east-of-utc of eds-core sets Pacific/Auckland, this one runs in "
                + zone + ".");
    }
}
