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
package net.haugr.eds.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.NamedQuery;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import org.junit.jupiter.api.Test;

/**
 * <p>Every query of the stone which returns Trustees reads the keys they name in the same statement, so a reader then sees the keys of the state it read, whole, and not the state after the end of a
 * rotation which deleted one. The named queries read so too the Circle or the Member, which may be deleted meanwhile: both for a single Trustee, but in the list for one Member only the
 * Circles and in the list for one Circle only the Members, since the one which is named would be repeated in every row. A new query without the join fails here.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TrusteeLoadersTest {

    // The select list of a query which returns the entity: "select t from TrusteeEntity t", or the first of two.
    private static final Pattern RETURNS_TRUSTEE = Pattern.compile("^select (\\w+) from TrusteeEntity \\1\\b.*");

    private static final Set<String> OF_ONE_MEMBER = Set.of("trustee.findByMemberId", "trust.findByMember", "trust.findByMemberAndExternalCircleId", "trustee.findByExternalMemberId",
            "trustee.findCirclesByMember", "trustee.findSharedCircles");
    private static final Set<String> OF_ONE_CIRCLE = Set.of("trustee.findByExternalCircleId", "trustee.findByCircle");

    @Test
    void testEveryNamedQueryWhichReturnsTrusteesJoinsTheKeysInTheSameStatement() {
        int checked = 0;
        for (final NamedQuery named : TrusteeEntity.class.getAnnotationsByType(NamedQuery.class)) {
            final Matcher matcher = RETURNS_TRUSTEE.matcher(named.query().trim());
            if (matcher.matches()) {
                final String alias = matcher.group(1);
                assertJoined(named.name(), named.query(), alias);
                assertEquals(!OF_ONE_CIRCLE.contains(named.name()), named.query().contains("left join fetch " + alias + ".circle"), named.name() + " and the Circle: " + named.query());
                assertEquals(!OF_ONE_MEMBER.contains(named.name()), named.query().contains("left join fetch " + alias + ".member"), named.name() + " and the Member: " + named.query());
                checked++;
            }
        }

        assertTrue(checked >= 10, "Only " + checked + " queries were checked");
    }

    @Test
    void testTheResealingReadsTheKeysOfTheTrusteesInTheSameStatement() {
        assertJoined("RowResealer.TRUSTEES", RowResealer.TRUSTEES, "e");
    }

    private static void assertJoined(final String name, final String query, final String alias) {
        assertTrue(query.contains("left join fetch " + alias + ".previousKey"), name + " doesn't join the previous key: " + query);
        assertTrue(query.contains("left join fetch " + alias + ".key"), name + " doesn't join the key: " + query);
        assertFalse(query.contains(" inner join fetch ") || query.replace("left join fetch", "").contains("join fetch"), name + " has an inner join: " + query);
    }
}
