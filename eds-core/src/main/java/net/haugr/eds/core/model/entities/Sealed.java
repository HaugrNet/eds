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
package net.haugr.eds.core.model.entities;

import net.haugr.eds.core.jce.RowSeal;

/**
 * <p>A row whose fields grant authority: they are sealed with a key of the
 * MasterKey ({@link RowSeal}), written by {@link RowSealListener} each time
 * the row is written and checked each time it is loaded, so whoever changes
 * the row in the database without the MasterKey is found out.</p>
 *
 * <p>An entity which is sealed has the column {@code row_mac} (a field of
 * type String, which starts as the empty text), calls
 * {@link RowSealListener} from its callbacks (before it is written, after it
 * is inserted, and after it is loaded), and gives the table, the
 * key which names the row in the log, and the covered fields in the order of
 * the format, which start with the row's own internal ID
 * ({@link RowSeal#row}). The ID is given by the insert, so a new row is
 * sealed once more after it (JPA {@code @PostPersist}); the flush which ends
 * the transaction writes that seal. A covered column is only ever changed by
 * a flush of the entity: a native statement which changes one leaves the row
 * with a seal which fails.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public interface Sealed {

    /** The size of the column of the seal: the format number, a dot and 32 bytes as Base64. */
    int SEAL_LENGTH = 64;

    /**
     * The table of the row, which is part of the seal.
     *
     * @return The name of the table
     */
    String sealTable();

    /**
     * Names the row for the log; the key of the row, never a secret.
     *
     * @return The key of the row
     */
    String sealKey();

    /**
     * The covered fields of the row as it is now, in the order which the
     * format fixes, its own ID first.
     *
     * @return The fields to seal
     */
    RowSeal.Fields sealFields();

    /**
     * The stored seal.
     *
     * @return The seal, empty for a row which has none
     */
    String getRowMac();

    /**
     * Stores a seal.
     *
     * @param rowMac The seal
     */
    void setRowMac(String rowMac);

    /**
     * Brings the covered fields to the precision which the database keeps,
     * before they are sealed. Nothing by default.
     */
    default void normalise() {
        // Nothing to bring to precision unless an entity covers a time.
    }

    /**
     * Whether the seal is checked when the row is loaded. It always is, but
     * for the rows which are read before the MasterKey is known.
     *
     * @return True if the load checks the seal
     */
    default boolean checkedOnLoad() {
        return true;
    }

    /**
     * Seals the row as it is now, whatever it held before; also the way to
     * seal anew the rows which an operator changed.
     */
    default void reseal() {
        normalise();
        setRowMac(RowSeal.sign(sealFields()));
    }

    /**
     * Whether the stored seal is the seal of the row as it is.
     *
     * @return True if the seal holds
     */
    default boolean isSealed() {
        return RowSeal.verify(sealFields(), getRowMac());
    }

    /**
     * Whether the values of the row are within what they may be, whatever the seal says: a row which a holder of the
     * MasterKey sealed with a value which no operation writes is no more to be trusted than one which fails its seal.
     *
     * @return True if the values are in their bounds, which a row without bounds always is
     */
    default boolean isSane() {
        return true;
    }
}
