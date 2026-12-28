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

import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.exceptions.EDSException;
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
 * <p>EDS Trustee Entity maps the Trustee table from the Database.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Entity
@NamedQuery(name = "trustee.findByMemberIdAndCircleId",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.member.id = :mid" +
                "  and t.circle.id = :cid")
@NamedQuery(name = "trustee.findByNameAndCircle",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.member.nameLower = :nameLower" +
                "  and t.circle.externalId = :externalCircleId")
@NamedQuery(name = "trustee.findByMemberId",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.member.id = :mid")
@NamedQuery(name = "trust.findByMember",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.member = :member" +
                "  and t.trustLevel in :permissions " +
                "order by t.id asc")
@NamedQuery(name = "trust.findByMemberAndExternalCircleId",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.member = :member" +
                "  and t.circle.externalId = :externalCircleId " +
                "  and t.trustLevel in :permissions " +
                "order by lower(t.member.name) asc")
@NamedQuery(name = "trustee.findByCircleAndMember",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.circle.externalId = :ecid" +
                "  and t.member.externalId = :emid")
@NamedQuery(name = "trustee.findByExternalMemberId",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.member.externalId = :externalMemberId " +
                "order by lower(t.circle.name) asc")
@NamedQuery(name = "trustee.findByExternalCircleId",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.circle.externalId = :externalCircleId " +
                "order by lower(t.member.name) asc")
@NamedQuery(name = "trustee.findCirclesByMember",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.member = :member " +
                "order by lower(t.circle.name) asc")
@NamedQuery(name = "trustee.findSharedCircles",
        query = "select t1 " +
                "from TrusteeEntity t1 " +
                "left join fetch t1.previousKey " +
                "left join fetch t1.key " +
                "left join fetch t1.circle " +
                "left join fetch t1.member," +
                "     TrusteeEntity t2 " +
                "where t1.circle.id = t2.circle.id" +
                "  and t1.member = :member" +
                "  and t2.member = :requested " +
                "order by lower(t1.circle.name) asc")
@NamedQuery(name = "trustee.findCircleNamesOfLastTrustee",
        query = "select t.circle.name " +
                "from TrusteeEntity t " +
                "where t.member = :member" +
                "  and not exists (select o.id" +
                "                  from TrusteeEntity o" +
                "                  where o.circle = t.circle" +
                "                    and o.member <> t.member) " +
                "order by lower(t.circle.name) asc")
@NamedQuery(name = "trustee.findCircleNamesOfLastAdministrator",
        query = "select t.circle.name " +
                "from TrusteeEntity t " +
                "where t.member = :member" +
                "  and t.trustLevel in :levels" +
                "  and not exists (select o.id" +
                "                  from TrusteeEntity o" +
                "                  where o.circle = t.circle" +
                "                    and o.member <> t.member" +
                "                    and o.trustLevel in :levels) " +
                "order by lower(t.circle.name) asc")
@NamedQuery(name = "trustee.findByCircle",
        query = "select t " +
                "from TrusteeEntity t " +
                "left join fetch t.previousKey " +
                "left join fetch t.key " +
                "left join fetch t.circle " +
                "left join fetch t.member " +
                "where t.circle = :circle " +
                "order by lower(t.member.name) asc")
@Table(name = "eds_trustees")
public class TrusteeEntity extends EDSEntity implements Sealed {

    /** The table, as the seal names it. */
    public static final String TABLE = "eds_trustees";

    @ManyToOne(targetEntity = MemberEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "member_id", referencedColumnName = "id", nullable = false, updatable = false)
    private MemberEntity member = null;

    @ManyToOne(targetEntity = CircleEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "circle_id", referencedColumnName = "id", nullable = false, updatable = false)
    private CircleEntity circle = null;

    @ManyToOne(targetEntity = KeyEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "key_id", referencedColumnName = "id", nullable = false)
    private KeyEntity key = null;

    /**
     * The ID of the key, as the row holds it, read with the row: what the seal covers, so the seal is
     * checked against the one statement which read the row, and not against a key which a second statement found or
     * did not find.
     */
    @Column(name = "key_id", insertable = false, updatable = false)
    private Long keyId = null;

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

    /**
     * The retiring Circle Secret, while it is rotated (PLAN.md, Crypto C6):
     * the objects which aren't re-encrypted yet are still on it.
     */
    @ManyToOne(targetEntity = KeyEntity.class, fetch = FetchType.EAGER)
    @JoinColumn(name = "previous_key_id", referencedColumnName = "id")
    private KeyEntity previousKey = null;

    /** The ID of the retiring Circle Secret, as the row holds it, like {@link #keyId}. */
    @Column(name = "previous_key_id", insertable = false, updatable = false)
    private Long previousKeyId = null;

    /** The retiring Circle Secret, wrapped as {@link #circleKey}. */
    @Column(name = "previous_circle_key")
    private String previousCircleKey = null;

    /**
     * The seal of the Member, the Circle, the key, the trust level, and the previous key with its wrapped secret:
     * what grants access, and the state of a rotation under way, which a writer must not cut short.
     * The wrapped secret of the current key is not covered, as its AAD binds it to the key row.
     */
    @Column(name = "row_mac", nullable = false, length = SEAL_LENGTH)
    private String rowMac = "";

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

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

    public void setTrustLevel(final TrustLevel trustLevel) {
        this.trustLevel = trustLevel;
    }

    public TrustLevel getTrustLevel() {
        return trustLevel;
    }

    public void setKey(final KeyEntity key) {
        this.key = key;
        this.keyId = idOf(key);
    }

    public KeyEntity getKey() {
        return key;
    }

    public void setCircleKey(final String armoredKey) {
        this.circleKey = armoredKey;
    }

    public String getCircleKey() {
        return circleKey;
    }

    public void setPreviousKey(final KeyEntity previousKey) {
        this.previousKey = previousKey;
        this.previousKeyId = idOf(previousKey);
    }

    public KeyEntity getPreviousKey() {
        return previousKey;
    }

    public void setPreviousCircleKey(final String previousCircleKey) {
        this.previousCircleKey = previousCircleKey;
    }

    public String getPreviousCircleKey() {
        return previousCircleKey;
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
                .number(keyId)
                .name(trustLevel)
                .number(previousKeyId)
                .text(previousCircleKey);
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
        // A key which had no ID when it was set has one now.
        keyId = idOf(key);
        previousKeyId = idOf(previousKey);
        RowSealListener.sign(this);
    }

    /**
     * Checks the seal of the row as it is loaded; see {@link RowSealListener}. Then, if the row names a previous key
     * which the load didn't find, the rotation of the Circle ended between the statement which read the row and the
     * one which read the key: the seal holds, but the entity doesn't match its row and mustn't reach the request,
     * which could write it back. The request is answered busy, and nothing is counted as a failed seal.
     */
    @PostLoad
    void checkSealAfterLoad() {
        RowSealListener.check(this);
        if ((previousKeyId != null) && (previousKey == null) && !RowSealListener.sealing()) {
            RowSealAlarm.overtaken(TABLE, String.valueOf(getId()));
            throw new EDSException(ReturnCode.SERVICE_BUSY, "The Circle Secret was rotated at the same moment; try again.");
        }
    }
}
