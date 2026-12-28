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
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.model.entities.MasterKeyEntity;

/**
 * <p>The seals of the state of a MasterKey version ({@code eds_masterkey.state_seal}): "this version is still in use, that one
 * replaced it", so a stone which is started between the take-over of a new MasterKey and the retirement of the old one knows that
 * the old one is still in use, and loads it to open what is left; and "this version replaces that one", so a stone loads the
 * next MasterKey only for a replacement which was started. The column {@code state} alone is the word of whoever writes the
 * database.</p>
 *
 * <p>Each is made with <b>both</b> versions ({@link RowSeal#signWithBoth}), as a replacement is made because one of the keys may
 * be known to somebody else. It covers the label {@code eds_masterkey/state}, then version, key check value, salt, iterations
 * and state of the row, then the version of the <b>other</b> row of the pair. For the older row ({@code ACTIVE}) the other is
 * the one which replaced it, for the newer one ({@code NEXT}) the one which it replaces.</p>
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
     * Seals the state of a row with the keys of both versions of the pair.
     *
     * @param row       The row
     * @param own       The keys of its version
     * @param other     The version of the other row of the pair
     * @param otherKeys The keys of that version
     * @return The seal
     * @throws CryptoException if one of the keys is not there, as the stone was locked meanwhile
     */
    public static String seal(final MasterKeyEntity row, final MasterKey.Material own, final int other, final MasterKey.Material otherKeys) {
        if ((own == null) || (otherKeys == null)) {
            throw new CryptoException("The state of the MasterKey version " + row.getVersion() + " can't be sealed, as not both keys are loaded.");
        }
        final boolean older = row.getVersion() < other;

        return RowSeal.signWithBoth(fieldsOf(row, other), older ? own : otherKeys, older ? otherKeys : own, Math.max(row.getVersion(), other));
    }

    /**
     * Whether one of the two versions sealed the state which the row has. Both must have. Never throws, and never locks the stone,
     * whatever the column holds.
     *
     * @param row     The row: an older version which is in use, or a newer one which is the next
     * @param other   The version of the other row of the pair
     * @param version The version whose part of the seal is checked: that of the row, or the other
     * @param keys    The keys of that version, null if they are not there
     * @return True if it sealed the state
     */
    public static boolean holds(final MasterKeyEntity row, final int other, final int version, final MasterKey.Material keys) {
        final int newer = Math.max(row.getVersion(), other);
        final MasterKeyState expected = (row.getVersion() < other) ? MasterKeyState.ACTIVE : MasterKeyState.NEXT;

        return (keys != null) && (row.getState() == expected) && (row.getVersion() != other)
                && (RowSeal.versionOf(row.getStateSeal()) == newer)
                && RowSeal.holdsPart(fieldsOf(row, other), row.getStateSeal(), version == newer, keys);
    }

    static RowSeal.Fields fieldsOf(final MasterKeyEntity row, final int other) {
        return RowSeal.of(LABEL).number(row.getVersion().longValue()).text(row.getKcv()).text(row.getKdfSalt())
                .number(row.getKdfIterations().longValue()).name(row.getState()).number((long) other);
    }
}
