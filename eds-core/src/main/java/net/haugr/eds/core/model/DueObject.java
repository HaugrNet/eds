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

import java.time.LocalDateTime;
import net.haugr.eds.api.common.Utilities;

/**
 * A Data Object which is due for a sanity check, with what it is ordered by:
 * the one whose check is the longest ago first, and by the id if two were
 * checked at the same time.
 *
 * @param id      Internal Id of the content
 * @param checked When it was checked last, as it was read
 * @author Kim Jensen
 * @since EDS 2.0
 */
public record DueObject(Long id, LocalDateTime checked) {

    /** What stands before every Data Object. */
    public static final DueObject FRONT = new DueObject(0L, Utilities.newDate(0L));
}
