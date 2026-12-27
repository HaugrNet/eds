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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * What is said to be gone, by the foreign key which the database names.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ProcessDataManagerGoneTest {

    private static final String TYPE = "violates foreign key constraint \"metadata_datatype_fk\" on table";
    private static final String CIRCLE = "violates foreign key constraint \"metadata_circle_fk\" on table";
    private static final String PARENT = "violates foreign key constraint \"metadata_parent_fk\" on table";

    @Test
    void testTheKeyOfTheDataTypeSaysTheDataTypeIsGone() {
        assertEquals("The Data Type was deleted meanwhile.", ProcessDataManager.gone(TYPE, true));
        assertEquals("The Data Type was deleted meanwhile.", ProcessDataManager.gone(TYPE, false));
    }

    /** The root folder goes only with its Circle, whichever of the two keys the database names. */
    @Test
    void testWhatWasToBeInTheRootFolderSaysTheCircleIsGone() {
        assertEquals("The Circle was deleted meanwhile.", ProcessDataManager.gone(CIRCLE, true));
        assertEquals("The Circle was deleted meanwhile.", ProcessDataManager.gone(PARENT, true));
    }

    /** Another folder is gone with its Circle too, whichever of the two keys the database names. */
    @Test
    void testWhatWasToBeInAnotherFolderSaysTheFolderIsGone() {
        assertEquals("The folder is gone, it was deleted meanwhile.", ProcessDataManager.gone(CIRCLE, false));
        assertEquals("The folder is gone, it was deleted meanwhile.", ProcessDataManager.gone(PARENT, false));
        assertEquals("The folder is gone, it was deleted meanwhile.", ProcessDataManager.gone("", false));
    }
}
