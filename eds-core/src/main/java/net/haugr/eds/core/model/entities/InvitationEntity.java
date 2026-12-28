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
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.jce.RowSeal;

/**
 * <p>The room access of a pending invitation: the Circle, the trust level,
 * and the Circle Secret, sealed with a key derived from the invitation token
 * and with the MasterKey. Turned into a Trustee when the invitation is
 * accepted. A row also ends with the invited Member or the Circle (foreign
 * keys), at the start of a rotation of the Circle Secret, and when a Trustee
 * is removed or leaves, an Administrator is lowered, or a Member of the
 * Circle is deleted or invalidated (all the Circle's rows, as a row does not
 * name its issuer).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Entity
@NamedQuery(name = "invitation.findByMember",
        query = "select i " +
                "from InvitationEntity i " +
                "left join fetch i.circle " +
                "left join fetch i.key " +
                "where i.member = :member " +
                "order by i.id asc")
@Table(name = "eds_invitations")
public class InvitationEntity extends EDSEntity implements Sealed {

    /** The table, as the seal names it. */
    public static final String TABLE = "eds_invitations";

    @ManyToOne(targetEntity = MemberEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "member_id", referencedColumnName = "id", nullable = false, updatable = false)
    private MemberEntity member = null;

    @ManyToOne(targetEntity = CircleEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "circle_id", referencedColumnName = "id", nullable = false, updatable = false)
    private CircleEntity circle = null;

    @ManyToOne(targetEntity = KeyEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "key_id", referencedColumnName = "id", nullable = false, updatable = false)
    private KeyEntity key = null;

    @Column(name = "trust_level", nullable = false)
    @Enumerated(EnumType.STRING)
    private TrustLevel trustLevel = null;

    @Column(name = "circle_key", nullable = false)
    private String circleKey = null;

    /**
     * The secret of the Member in the Circle (E2E.md): text of a client,
     * which EDS doesn't look into, sealed with a subkey of the Circle Secret.
     */
    @Column(name = "external_key")
    private byte[] externalKey = null;

    /** The seal of the Member, the Circle, the key and the trust level the invitation grants. */
    @Column(name = "row_mac", nullable = false, length = SEAL_LENGTH)
    private String rowMac = "";

    public void setMember(final MemberEntity member) {
        this.member = member;
    }

    public MemberEntity getMember() {
        return member;
    }

    public void setCircle(final CircleEntity circle) {
        this.circle = circle;
    }

    public CircleEntity getCircle() {
        return circle;
    }

    public void setKey(final KeyEntity key) {
        this.key = key;
    }

    public KeyEntity getKey() {
        return key;
    }

    public void setTrustLevel(final TrustLevel trustLevel) {
        this.trustLevel = trustLevel;
    }

    public TrustLevel getTrustLevel() {
        return trustLevel;
    }

    public void setCircleKey(final String circleKey) {
        this.circleKey = circleKey;
    }

    public String getCircleKey() {
        return circleKey;
    }

    public void setExternalKey(final byte[] externalKey) {
        this.externalKey = Utilities.copy(externalKey);
    }

    public byte[] getExternalKey() {
        return Utilities.copy(externalKey);
    }

    @Override
    public String sealTable() {
        return TABLE;
    }

    @Override
    public String sealKey() {
        return idOf(member) + "/" + idOf(circle);
    }

    @Override
    public RowSeal.Fields sealFields() {
        return RowSeal.row(TABLE, getId())
                .number(idOf(member))
                .number(idOf(circle))
                .number(idOf(key))
                .name(trustLevel);
    }

    private static Long idOf(final EDSEntity entity) {
        return (entity == null) ? null : entity.getId();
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
