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

import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.model.entities.MasterKeyEntity;

/**
 * <p>The seal of the state of a MasterKey version, in its row: with it a stone which is started between the take-over
 * of a new MasterKey and the retirement of the old one knows that the old one is still in use, and loads it to open
 * what is left. The column {@code state} alone is the word of whoever writes the database.</p>
 *
 * <p>The seal is made with the <b>newer</b> version of a replacement. It covers the label {@code eds_masterkey/state},
 * then version, key check value, salt, iterations and state of the row, then the version of the <b>other</b> row of the
 * pair. For the older row ({@code ACTIVE}) the other is the one which replaced it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class MasterKeySeal {

    private static final String LABEL = "eds_masterkey/state";

    private MasterKeySeal() {
        // Utility class.
    }

    /**
     * Seals the state of a row. The caller seals with the newer version of the pair ({@code MasterKey.sealingWith}).
     *
     * @param row   The row
     * @param other The version of the other row of the pair
     * @return The seal
     */
    public static String seal(final MasterKeyEntity row, final int other) {
        return RowSeal.sign(fieldsOf(row, other));
    }

    /**
     * Whether the current version sealed that an older one is still in use. Never throws, and never locks the stone,
     * whatever the column holds.
     *
     * @param row     The row of the older version
     * @param current The current version, which is loaded
     * @return True if the older version may be loaded to open what is left of it
     */
    public static boolean vouches(final MasterKeyEntity row, final int current) {
        return (row.getState() == MasterKeyState.ACTIVE) && (row.getVersion() < current)
                // Before the check: a seal which names a newer version, which the stone lacks, would lock it there.
                && (RowSeal.versionOf(row.getStateSeal()) == current)
                && RowSeal.verify(fieldsOf(row, current), row.getStateSeal());
    }

    static RowSeal.Fields fieldsOf(final MasterKeyEntity row, final int other) {
        return RowSeal.of(LABEL).number(row.getVersion().longValue()).text(row.getKcv()).text(row.getKdfSalt())
                .number(row.getKdfIterations().longValue()).name(row.getState()).number((long) other);
    }
}
