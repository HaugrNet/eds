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

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * <p>The sweep of expired Sessions and Invitations compares with the time of
 * the stone (UTC, the time the rows are written with), not with the clock of the
 * database session, which is in the zone of the machine: east of UTC a Session
 * which is still valid was removed. The database session takes the zone of the
 * JVM, so the test runs in a JVM east of UTC: the surefire execution
 * "zone-east-of-utc" of the module, which the default execution leaves out.</p>
 *
 * <p>The execution runs only this class, with <code>-Duser.timezone=Pacific/Auckland</code>,
 * and the zone check in the test is a hard assertion on purpose: it guards that
 * the execution really runs in that zone. A direct run of the class (from an IDE, or
 * in the default execution) on a machine in UTC or west of UTC therefore fails by design.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ExpirySweepZoneTest extends DatabaseSetup {

    private static final String KEPT_GUEST = "kept guest";
    private static final String GONE_GUEST = "gone guest";

    @Test
    void testASessionWithTimeLeftIsKeptWhateverTheZoneOfTheDatabaseSession() {
        final Settings expiring = newSettings();
        expiring.set(StandardSetting.SESSION_TIMEOUT.getKey(), "-1");
        login(prepareManagementBean(expiring));
        login(prepareManagementBean());
        // The Session which has 30 minutes left.
        entityManager.createQuery("update SessionEntity s set s.expire = :soon where s.member.name = :name and s.expire > :now")
                .setParameter("soon", Utilities.newDate().plusMinutes(30)).setParameter("name", MEMBER_1).setParameter("now", Utilities.newDate()).executeUpdate();
        final long sessions = sessionsOfMember1();
        assertTrue(sessions >= 2);

        sweepInAZoneEastOfUtc();

        // The one which ended is gone, the one with 30 minutes left stays.
        assertEquals(sessions - 1, sessionsOfMember1());
    }

    @Test
    void testAnInvitationWithTimeLeftIsKeptWhateverTheZoneOfTheDatabaseSession() {
        invite(KEPT_GUEST);
        invite(GONE_GUEST);
        setInvitationExpire(KEPT_GUEST, Utilities.newDate().plusMinutes(30));
        setInvitationExpire(GONE_GUEST, Utilities.newDate().minusMinutes(1));
        Seals.resealAll(entityManager);

        sweepInAZoneEastOfUtc();

        assertEquals(1L, members(KEPT_GUEST));
        assertEquals(0L, members(GONE_GUEST));
    }

    private void sweepInAZoneEastOfUtc() {
        // The database session is in the zone of the JVM, as that of a stone on a machine is: east of UTC.
        assertTrue(ZoneId.systemDefault().getRules().getOffset(Instant.now()).getTotalSeconds() > 0, "This test needs a JVM east of UTC: the second surefire execution of eds-core sets one.");
        final SanityManager manager = new SanityManager(settings, entityManager);
        manager.clearExpiredSessions();
        manager.clearExpiredInvitations();
    }

    private void login(final ManagementBean bean) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = bean.processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private void invite(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(CIRCLE_1_ID);
        request.setTrustLevel(TrustLevel.READ);
        final ProcessMemberResponse response = prepareManagementBean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private void setInvitationExpire(final String name, final LocalDateTime expire) {
        entityManager.createQuery("update MemberEntity m set m.invitationExpire = :expire where m.name = :name")
                .setParameter("expire", expire).setParameter("name", name).executeUpdate();
    }

    private long sessionsOfMember1() {
        return entityManager.createQuery("select count(s.id) from SessionEntity s where s.member.name = :name", Long.class)
                .setParameter("name", MEMBER_1).getSingleResult();
    }

    private long members(final String name) {
        return entityManager.createQuery("select count(m.id) from MemberEntity m where m.name = :name", Long.class)
                .setParameter("name", name).getSingleResult();
    }
}
