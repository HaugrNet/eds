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
package net.haugr.eds.quarkus;

import jakarta.persistence.EntityManager;
import java.util.List;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;

/**
 * What the tests of a persistence unit check (R9-DATA-1): the two sealed times
 * of the stone, the due date of a rotation and the expiry of an invitation, are
 * mapped to a direct java.time binding, so the driver gets the time as it is and
 * no zone of the JVM is in between (a mapping to the zone of the JVM is a
 * {@code TimestampJdbcType}).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DirectTimeBinding {

    private DirectTimeBinding() {
        // Utility class.
    }

    /**
     * @param entityManager The entity manager of the unit
     * @return The types of the two mappings, the due date and then the expiry
     */
    static List<Class<?>> sealedTimeTypes(final EntityManager entityManager) {
        final MappingMetamodelImplementor model = entityManager.getEntityManagerFactory()
                .unwrap(SessionFactoryImplementor.class).getMappingMetamodel();

        return List.of(
                model.getEntityDescriptor(CircleEntity.class).findAttributeMapping("rotateCircleKeyDue")
                        .getSingleJdbcMapping().getJdbcType().getClass(),
                model.getEntityDescriptor(MemberEntity.class).findAttributeMapping("invitationExpire")
                        .getSingleJdbcMapping().getJdbcType().getClass());
    }
}
