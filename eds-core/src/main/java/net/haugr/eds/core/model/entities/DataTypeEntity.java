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

import net.haugr.eds.api.common.Constants;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Table;

import java.util.List;

/**
 * <p>EDS DataType Entity, maps the DataType table from the Database.</p>
 *
 * <p>The types are not sealed, but the first four are fixed: the code takes the
 * type with ID 1 to be the folder, and everything which decides what a row
 * is reads the name of its type. So a type with one of the IDs 1 to 4 which
 * doesn't carry the name it was made with fails when it is loaded, as a row
 * which fails its seal does. A writer of the database can still add a type of
 * his own, and change the names of the types he added; the standard types
 * can't be swapped, which is what moving every object of one kind to another
 * would take.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Entity
@NamedQuery(name = "type.findAll",
        query = "select d " +
                "from DataTypeEntity d " +
                "order by d.id asc")
@NamedQuery(name = "type.findByName",
        query = "select d from DataTypeEntity d " +
                "where lower(d.name) = lower(:name)")
@NamedQuery(name = "type.countUsage",
        query = "select count(m.id) " +
                "from MetadataEntity m " +
                "where m.type = :type")
@Table(name = "eds_datatypes")
public class DataTypeEntity extends EDSEntity {

    /** The name of the table. */
    public static final String TABLE = "eds_datatypes";

    /** The names of the types with the IDs 1 to 4, in the order of their IDs, as the schema makes them. */
    private static final List<String> STANDARD = List.of(Constants.FOLDER_TYPENAME, Constants.DATA_TYPENAME, Constants.THUMBNAIL_TYPENAME, Constants.ENTRY_TYPENAME);

    @Column(name = "datatype_name", unique = true, nullable = false, length = Constants.MAX_NAME_LENGTH)
    private String name = null;

    @Column(name = "datatype_value", nullable = false)
    private String type = null;

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

    public void setName(final String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setType(final String type) {
        this.type = type;
    }

    public String getType() {
        return type;
    }

    /** Checks that a standard type still carries its name, as it is loaded; see {@link RowSealListener}. */
    @PostLoad
    void checkNameAfterLoad() {
        final Long id = getId();
        final boolean standard = (id != null) && (id >= 1) && (id <= STANDARD.size());
        RowSealListener.checkFixed(TABLE, String.valueOf(id), !standard || STANDARD.get((int) (id - 1)).equals(name));
    }
}
