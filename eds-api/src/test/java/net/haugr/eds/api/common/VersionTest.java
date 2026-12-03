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
package net.haugr.eds.api.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

/**
 * The version which the stone tells is the version of the build: a release
 * which changes the project version must change the constant too.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class VersionTest {

    @Test
    void testTheVersionOfTheConstantIsTheVersionOfTheProject() {
        final String project = System.getProperty("eds.project.version");

        assertNotNull(project, "The build gives the project version as the system property eds.project.version (see the surefire configuration of eds-api).");
        assertEquals(Constants.EDS_VERSION, project, "Constants.EDS_VERSION is not the version of the project.");
    }
}
