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

import jakarta.persistence.Column;
import net.haugr.eds.core.jce.RowSeal;

import jakarta.persistence.Entity;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Table;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

/**
 * <p>EDS Setting Entity, maps the Setting table from the Database.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Entity
@NamedQuery(name = "setting.readAll",
        query = "select s from SettingEntity s " +
                "order by s.name asc")
@NamedQuery(name = "setting.findByName",
        query = "select s from SettingEntity s " +
                "where s.name = :name")
@Table(name = "eds_settings")
public class SettingEntity extends EDSEntity implements Sealed {

    /** The table, as the seal names it. */
    public static final String TABLE = "eds_settings";

    @Column(name = "name", nullable = false)
    private String name = null;

    @Column(name = "setting")
    private String setting = null;

    /** The seal of the name and the setting. */
    @Column(name = "row_mac", nullable = false, length = SEAL_LENGTH)
    private String rowMac = "";

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

    public void setName(final String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setSetting(final String setting) {
        this.setting = setting;
    }

    public String getSetting() {
        return setting;
    }

    @Override
    public String sealTable() {
        return TABLE;
    }

    @Override
    public String sealKey() {
        return name;
    }

    @Override
    public RowSeal.Fields sealFields() {
        return RowSeal.row(TABLE, getId()).text(name).text(setting);
    }

    /**
     * The settings are read at the start, before the MasterKey is loaded: they
     * are checked together, once it is, with the row of the names
     * ({@code SettingsSeal}).
     */
    @Override
    public boolean checkedOnLoad() {
        return false;
    }

    @Override
    public String getRowMac() {
        return rowMac;
    }

    @Override
    public void setRowMac(final String rowMac) {
        this.rowMac = rowMac;
    }

    /** Seals the row as it is written, and again once the insert gave it its ID; see {@link RowSealListener}. */
    @PrePersist
    @PostPersist
    @PreUpdate
    void sealBeforeWrite() {
        RowSealListener.sign(this);
    }

    /** Checks the seal of the row as it is loaded; see {@link RowSealListener}. */
    @PostLoad
    void checkSealAfterLoad() {
        RowSealListener.check(this);
    }
}
