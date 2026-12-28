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
import java.time.temporal.ChronoUnit;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PostLoad;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.Utilities;
import java.time.LocalDateTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

/**
 * <p>EDS Circle Entity maps the Circle table from the Database.</p>
 *
 * <p>An update writes the changed columns only ({@code @DynamicUpdate}), so
 * a change of one column, e.g. the name, never writes back another which a
 * rotation of the Circle Secret stored (the external key) in the meantime;
 * the row lock and its reload are the rule (RUNTIME.md, "Rules for each
 * write"), this is the second line behind it.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Entity
@DynamicUpdate
@Table(name = "eds_circles")
@NamedQuery(name = "circle.countCircles",
        query = "select count(c.id) from CircleEntity c")
@NamedQuery(name = "circle.findBySkeleton",
        query = "select c from CircleEntity c " +
                "where c.nameSkeleton = :nameSkeleton")
@NamedQuery(name = "circle.findByName",
        query = "select c from CircleEntity c " +
                "where c.nameLower = :nameLower")
public class CircleEntity extends Externable implements Sealed {

    /** The name of the table, which is part of the seal. */
    public static final String TABLE = "eds_circles";

    @Column(name = "name", nullable = false, length = Constants.MAX_NAME_LENGTH)
    private String name = null;

    /**
     * The Circle name in lower case: two Circles can't differ by case only,
     * which the database enforces with a unique constraint on this column;
     * set with the name.
     */
    @Column(name = "name_lower", unique = true, nullable = false, length = Constants.MAX_NAME_LENGTH)
    private String nameLower = null;

    /**
     * What the Circle name looks like ({@link NameForms#skeleton(String)}): two Circles can't look
     * the same, which the database enforces with a unique constraint on this column; set with the name.
     */
    @Column(name = "name_skeleton", unique = true, nullable = false, length = NameForms.MAX_SKELETON_LENGTH)
    private String nameSkeleton = null;

    @Column(name = "avatar", length = Constants.MAX_AVATAR_LENGTH)
    private String avatar = null;

    @Column(name = "external_key")
    private byte[] circleKey = null;

    /**
     * 1 for a chamber, 0 for a room (not every database has a BOOLEAN, so the column is a number): chosen when the
     * Circle is made, and never written again.
     */
    @Column(name = "chamber", nullable = false, updatable = false)
    private Integer chamber = 0;

    /**
     * When the Circle Secret is to be rotated next (RUNTIME.md, "Rotating a
     * Circle Secret"); null when it isn't due at all.
     */
    @Column(name = "rotate_circle_key_due")
    private LocalDateTime rotateCircleKeyDue = null;

    /**
     * The seal of the identity, the names, the avatar, the date the Circle Secret is due to be rotated, whether the
     * Circle is a chamber and the (encrypted) shared value of a chamber: whoever removed a Trustee relies on the date,
     * a Member chooses the Circle to post into by its name and avatar, and the kind and the shared value must not be
     * changed in the database without it being noticed.
     */
    @Column(name = "row_mac", nullable = false, length = SEAL_LENGTH)
    private String rowMac = "";

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

    /**
     * Sets the name, and with it the lower case form and the form it looks like, which the database holds unique.
     *
     * @param name The Circle name
     */
    public void setName(final String name) {
        this.name = name;
        this.nameLower = CaseFolding.of(name);
        this.nameSkeleton = NameForms.skeleton(name);
    }

    public String getName() {
        return name;
    }

    public void setAvatar(final String avatar) {
        this.avatar = avatar;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setRotateCircleKeyDue(final LocalDateTime rotateCircleKeyDue) {
        this.rotateCircleKeyDue = rotateCircleKeyDue;
    }

    public LocalDateTime getRotateCircleKeyDue() {
        return rotateCircleKeyDue;
    }

    /**
     * Whether the rotation of the Circle Secret is due.
     *
     * @param now The time now
     * @return True if the time it is due has passed
     */
    public boolean isRotationDue(final LocalDateTime now) {
        return (rotateCircleKeyDue != null) && !rotateCircleKeyDue.isAfter(now);
    }

    /**
     * Sets the kind of the Circle. Used when the Circle is made only: the column is never updated.
     *
     * @param chamber True for a chamber, false for a room
     */
    public void setChamber(final boolean chamber) {
        this.chamber = chamber ? 1 : 0;
    }

    public boolean isChamber() {
        return (chamber != null) && (chamber == 1);
    }

    public void setCircleKey(final byte[] circleKey) {
        this.circleKey = Utilities.copy(circleKey);
    }

    public byte[] getCircleKey() {
        return Utilities.copy(circleKey);
    }

    @Override
    public String sealTable() {
        return TABLE;
    }

    @Override
    public String sealKey() {
        return getExternalId();
    }

    @Override
    public RowSeal.Fields sealFields() {
        return RowSeal.row(TABLE, getId())
                .text(getExternalId())
                .text(nameLower)
                .text(name)
                .text(avatar)
                .time(rotateCircleKeyDue)
                .text(nameSkeleton)
                .flag(isChamber())
                .bytes(circleKey);
    }

    /** The database keeps whole seconds of the date, so that is what is sealed. */
    @Override
    public void normalise() {
        if (rotateCircleKeyDue != null) {
            rotateCircleKeyDue = rotateCircleKeyDue.truncatedTo(ChronoUnit.SECONDS);
        }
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
