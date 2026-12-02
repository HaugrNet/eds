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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import net.haugr.eds.api.common.Constants;

/**
 * <p>A feature which the stone offers (FEATURES.md): its name, and the declaration
 * of the kinds of its entries and their rules, as the Stone Administrator
 * gave it. The stone doesn't know what a feature is for.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Entity
@Table(name = "eds_features")
public class FeatureEntity extends EDSEntity implements Sealed {

    /** The name of the table, which is part of the seal. */
    public static final String TABLE = "eds_features";

    @Column(name = "name", unique = true, nullable = false, updatable = false, length = Constants.MAX_FEATURE_NAME_LENGTH)
    private String name = null;

    @Column(name = "version", nullable = false)
    private Integer version = null;

    @Column(name = "declaration", nullable = false, length = Constants.MAX_DECLARATION_LENGTH)
    private String declaration = null;

    /** The seal of the name, the version and the declaration: the rules of who may add, change and remove. */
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

    public void setVersion(final Integer version) {
        this.version = version;
    }

    public Integer getVersion() {
        return version;
    }

    public void setDeclaration(final String declaration) {
        this.declaration = declaration;
    }

    public String getDeclaration() {
        return declaration;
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
        return RowSeal.row(TABLE, getId())
                .text(name)
                .number((version == null) ? null : version.longValue())
                .text(declaration);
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
