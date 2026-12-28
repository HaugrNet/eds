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
package net.haugr.eds.core.enums;

/**
 * <p>Where a MasterKey of the database is in its life (RUNTIME.md, "Replacing
 * the MasterKey"): the current one is {@link #ACTIVE}; the one which replaces
 * it is {@link #NEXT} while the stored values are sealed anew; once it has
 * taken over, the one it replaced is {@link #RETIRED} when nothing of the
 * database is sealed with it any more.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public enum MasterKeyState {

    /** Seals what is written; the highest of these is the current MasterKey. */
    ACTIVE,

    /** The MasterKey which replaces the current one: loaded beside it, while the stored values are sealed anew. */
    NEXT,

    /** Replaced, and nothing is sealed with it any more; its row is only kept as a record. */
    RETIRED
}
