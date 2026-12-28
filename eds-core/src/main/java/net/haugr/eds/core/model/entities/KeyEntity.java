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

import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.jce.RowSeal;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Table;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

/**
 * <p>EDS Key Entity, maps the Key table from the Database: a Circle Secret
 * of a Circle. The secret itself is only kept wrapped, with the Trustees; a
 * Circle has one ACTIVE secret, and while it is rotated also the RETIRING
 * one (RUNTIME.md, "Rotating a Circle Secret").</p>
 *
 * <p>The row is sealed with its id, its Circle, its algorithm and its status, as the rows which
 * grant authority are: whether a rotation which is due starts is decided by which row is ACTIVE and which is
 * RETIRING, so a row which a writer without the MasterKey put in or changed fails when it is loaded. The seal
 * names the Circle by its id, which the lazy association gives without loading the row of the Circle. A
 * writer of a key row takes the lock of the Circle first and reads the row anew
 * ({@code RotationManager.begin}). A column which is {@code updatable = false} (the Circle, the algorithm) is
 * not changed on a managed entity: the seal which is written then disagrees with the column, and the row fails
 * its seal at the next load (fail closed; nothing does it).</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Entity
@NamedQuery(name = "key.findByCircleAndStatus",
        query = "select k " +
                "from KeyEntity k " +
                "where k.circle = :circle" +
                "  and k.status = :status " +
                "order by k.id desc")
@NamedQuery(name = "key.findForCircles",
        query = "select k " +
                "from KeyEntity k " +
                "where k.circle in :circles" +
                "  and k.status = :status")
@Table(name = "eds_keys")
public class KeyEntity extends EDSEntity implements Sealed {

    /** The table, as the seal names it. */
    public static final String TABLE = "eds_keys";

    @ManyToOne(targetEntity = CircleEntity.class, fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "circle_id", referencedColumnName = "id", nullable = false, updatable = false)
    private CircleEntity circle = null;

    @Enumerated(EnumType.STRING)
    @Column(name = "algorithm", nullable = false, updatable = false, length = 10)
    private KeyAlgorithm algorithm = null;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = null;

    /** The seal of the id, the Circle, the algorithm and the status: what the rotation decides on. */
    @Column(name = "row_mac", nullable = false, length = SEAL_LENGTH)
    private String rowMac = "";

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

    public void setCircle(final CircleEntity circle) {
        this.circle = circle;
    }

    public CircleEntity getCircle() {
        return circle;
    }

    public void setAlgorithm(final KeyAlgorithm algorithm) {
        this.algorithm = algorithm;
    }

    public KeyAlgorithm getAlgorithm() {
        return algorithm;
    }

    public void setStatus(final Status status) {
        this.status = status;
    }

    public Status getStatus() {
        return status;
    }

    @Override
    public String sealTable() {
        return TABLE;
    }

    /** The ID of the row, never the Circle: the association is lazy, and the check runs inside the load. */
    @Override
    public String sealKey() {
        return String.valueOf(getId());
    }

    @Override
    public RowSeal.Fields sealFields() {
        return RowSeal.row(TABLE, getId())
                .number((circle == null) ? null : circle.getId())
                .name(algorithm)
                .name(status);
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
