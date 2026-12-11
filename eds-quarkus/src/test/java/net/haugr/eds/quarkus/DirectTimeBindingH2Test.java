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

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.hibernate.orm.PersistenceUnit;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.hibernate.type.descriptor.jdbc.LocalDateTimeJdbcType;
import org.junit.jupiter.api.Test;

/**
 * The persistence unit {@code h2} of the stone maps the sealed times to a
 * direct java.time binding ({@link DirectTimeBinding}).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class DirectTimeBindingH2Test {

    @Inject
    @PersistenceUnit("h2")
    EntityManager entityManager;

    @Test
    void testTheSealedTimesOfTheH2UnitAreBoundDirectly() {
        assertEquals(List.of(LocalDateTimeJdbcType.class, LocalDateTimeJdbcType.class),
                DirectTimeBinding.sealedTimeTypes(entityManager));
    }
}
