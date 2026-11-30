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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>Circle names are unique in the stone, ignoring case, and the database
 * holds them so: the lower case form is stored with the name, wherever the
 * name is set, and is unique. The checks before a write compare the same form,
 * so they and the constraint agree.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class CircleNamesTest extends DatabaseSetup {

    private static final String TAKEN = "A Circle with the requested name already exists.";

    @Test
    void testTheLowerCaseFormIsStoredWithTheNameWhenACircleIsCreatedAndRenamed() {
        final String circleId = create("Family PHOTOS");
        assertEquals("family photos", nameLowerOf(circleId));

        final ProcessCircleResponse renamed = update(circleId, "  Holiday Pictures ");
        assertTrue(renamed.isOk(), renamed.getReturnMessage());
        entityManager.flush();
        entityManager.clear();

        assertEquals("Holiday Pictures", nameOf(circleId));
        assertEquals("holiday pictures", nameLowerOf(circleId));
    }

    @Test
    void testACircleCannotBeCreatedWithANameWhichDiffersByCaseOnly() {
        create("Shared Things");

        final ProcessCircleResponse refused = prepareManagementBean().processCircle(request(Action.CREATE, null, "SHARED things"));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals(TAKEN, refused.getReturnMessage());
        assertEquals(1, count(Sql.COUNT_SHARED_THINGS));
    }

    @Test
    void testACircleCannotBeRenamedToANameWhichDiffersByCaseOnly() {
        create("First Name");
        final String second = create("Second Name");

        final ProcessCircleResponse refused = update(second, "FIRST name");

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals(TAKEN, refused.getReturnMessage());
        assertEquals("second name", nameLowerOf(second));
    }

    @Test
    void testACircleMayBeRenamedByCaseOnly() {
        final String circleId = create("Case Change");

        final ProcessCircleResponse renamed = update(circleId, "CASE change");

        assertTrue(renamed.isOk(), renamed.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
        assertEquals("CASE change", nameOf(circleId));
        assertEquals("case change", nameLowerOf(circleId));
    }

    @Test
    void testTheDatabaseRefusesTwoCirclesWhichDifferByCaseOnly() {
        create("Database Held");

        final Query insert = entityManager.createNativeQuery(
                "INSERT INTO eds_circles (external_id, name, name_lower) VALUES ('raw-1', 'DATABASE HELD', 'database held')");

        assertThrows(PersistenceException.class, insert::executeUpdate);
    }

    private String create(final String name) {
        final ProcessCircleResponse response = prepareManagementBean().processCircle(request(Action.CREATE, null, name));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    private ProcessCircleResponse update(final String circleId, final String name) {
        return prepareManagementBean().processCircle(request(Action.UPDATE, circleId, name));
    }

    private static ProcessCircleRequest request(final Action action, final String circleId, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setCircleName(name);

        return request;
    }

    private String nameOf(final String circleId) {
        return entityManager.createQuery("select c from CircleEntity c where c.externalId = :id", CircleEntity.class)
                .setParameter("id", circleId).getSingleResult().getName();
    }

    private String nameLowerOf(final String circleId) {
        entityManager.flush();
        return (String) entityManager.createNativeQuery("SELECT name_lower FROM eds_circles WHERE external_id = ?")
                .setParameter(1, circleId).getSingleResult();
    }

    /** The statements of the checks, a closed set of constants: the values are parameters. */
    private enum Sql {
        COUNT_SHARED_THINGS
    }

    private static String sql(final Sql statement) {
        return switch (statement) {
            case COUNT_SHARED_THINGS -> "SELECT COUNT(*) FROM eds_circles WHERE name_lower = 'shared things'";
        };
    }

    private long count(final Sql statement, final Object... parameters) {
        entityManager.flush();
        final jakarta.persistence.Query query = entityManager.createNativeQuery(sql(statement));
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        return ((Number) query.getSingleResult()).longValue();
    }
}
