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
import net.haugr.eds.core.jce.RowSeal;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

/**
 * <p>EDS Metadata Entity, maps the Metadata table from the Database.</p>
 *
 * <p>The parent of a row is the folder it is in, the Data Object a thumbnail
 * shows, and, for the root folder of a Circle, the root itself: so every row
 * has a parent which is a row, and listings of the children of a folder leave
 * the root out of its own (<code>m.id &lt;&gt; m.parentId</code>). Names are
 * unique within the parent ignoring case, which the database enforces with
 * {@code nameLower}, kept by {@link #setName(String)}.</p>
 *
 * <p>Where a row is and what it is, is sealed: its own ID, its external ID,
 * its Circle, its folder and its type (see {@link Sealed}). The Circle
 * decides which secret the content is sealed with, so a row which a writer of
 * the database moved to another Circle, to another folder or into another
 * type, or whose external ID he exchanged, fails when it is loaded. The
 * names, the media type and the dates are not covered: names are open by
 * design, and what a download is served as is bounded by the content policy
 * of the stone. What the type means is not in the row but in the type, see
 * {@link DataTypeEntity}.</p>
 *
 * <p>An update writes the changed columns only ({@code @DynamicUpdate}). PostgreSQL takes a key column which is
 * written with its own value for changed when the stored value is compressed, and the write would then wait for
 * everybody who holds the row {@code FOR KEY SHARE}. The seal is made from the whole entity, so a sealed column is
 * only changed on a row which was locked and read anew: a stale copy would leave a seal which fails.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Entity
@DynamicUpdate
@NamedQuery(name = "metadata.findByMemberAndExternalId",
        query = "select m " +
                "from MetadataEntity m," +
                "     TrusteeEntity t " +
                "where m.circle.id = t.circle.id" +
                "  and t.member.id = :mid" +
                "  and m.externalId = :eid " +
                "order by m.id desc")
@NamedQuery(name = "metadata.findByMemberAndNameLower",
        query = "select m " +
                "from MetadataEntity m " +
                "where exists (select t.id from TrusteeEntity t where t.circle.id = m.circle.id and t.member.id = :mid)" +
                "  and m.nameLower = :nameLower" +
                "  and m.id > :after " +
                "order by m.id")
@NamedQuery(name = "metadata.findByMemberCircleAndNameLower",
        query = "select m " +
                "from MetadataEntity m " +
                "where exists (select t.id from TrusteeEntity t where t.circle.id = m.circle.id and t.member.id = :mid)" +
                "  and m.circle.externalId = :cid" +
                "  and m.nameLower = :nameLower" +
                "  and m.id > :after " +
                "order by m.id")
@NamedQuery(name = "metadata.findByMemberAndFolder",
        query = "select m " +
                "from MetadataEntity m," +
                "     TrusteeEntity t " +
                "where m.circle.id = t.circle.id" +
                "  and t.member = :member" +
                "  and m.parentId = :parentId" +
                "  and m.id <> m.parentId" +
                "  and not exists (select f.id from CircleFeatureEntity f where f.folderId = m.id and f.state = 'OFF') " +
                "order by m.id desc")
@NamedQuery(name = "metadata.countListedFolderContent",
        query = "select count(m.id) " +
                "from MetadataEntity m " +
                "where m.parentId = :parentId" +
                "  and m.id <> m.parentId" +
                "  and not exists (select f.id from CircleFeatureEntity f where f.folderId = m.id and f.state = 'OFF')")
@NamedQuery(name = "metadata.findRootByMemberAndCircle",
        query = "select m " +
                "from MetadataEntity m " +
                "where exists (select t.id from TrusteeEntity t where t.circle.id = m.circle.id and t.member.id = :mid)" +
                "  and m.circle.externalId = :cid" +
                "  and m.type.name = 'folder'" +
                "  and m.name = '/'" +
                "  and m.parentId = m.id " +
                "order by m.id desc")
@NamedQuery(name = "metadata.findVisibleByMemberAndFolder",
        query = "select m " +
                "from MetadataEntity m," +
                "     TrusteeEntity t " +
                "where m.circle.id = t.circle.id" +
                "  and t.member = :member" +
                "  and m.parentId = :parentId" +
                "  and m.id <> m.parentId" +
                "  and m.name not like '.%' " +
                "order by m.id desc")
@NamedQuery(name = "metadata.countVisibleFolderContent",
        query = "select count(m.id) " +
                "from MetadataEntity m " +
                "where m.parentId = :parentId" +
                "  and m.id <> m.parentId" +
                "  and m.name not like '.%'")
@NamedQuery(name = "metadata.findThumbnails",
        query = "select m " +
                "from MetadataEntity m " +
                "where m.parentId in :parentIds" +
                "  and m.type.name = 'thumbnail'")
@NamedQuery(name = "metadata.findByNameKeyInFolder",
        query = "select m " +
                "from MetadataEntity m " +
                "where m.id <> :id" +
                "  and m.nameKey = :nameKey" +
                "  and m.parentId = :parentId")
@NamedQuery(name = "metadata.findByNameAndFolder",
        query = "select m " +
                "from MetadataEntity m " +
                "where m.id <> :id" +
                "  and m.nameLower = :nameLower" +
                "  and m.parentId = :parentId")
@NamedQuery(name = "metadata.countFolderContent",
        query = "select count(m.id) " +
                "from MetadataEntity m " +
                "where m.parentId = :parentId" +
                "  and m.id <> m.parentId")
@Table(name = "eds_metadata")
public class MetadataEntity extends Externable implements Sealed {

    /** The name of the table, which is part of the seal. */
    public static final String TABLE = "eds_metadata";

    @Column(name = "parent_id")
    private Long parentId = null;

    @ManyToOne(targetEntity = CircleEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "circle_id", referencedColumnName = "id", nullable = false, updatable = false)
    private CircleEntity circle = null;

    @ManyToOne(targetEntity = DataTypeEntity.class, fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "datatype_id", referencedColumnName = "id", nullable = false, updatable = false)
    private DataTypeEntity type = null;

    @Column(name = "name", nullable = false, length = Constants.MAX_DATA_NAME_LENGTH)
    private String name = null;

    /**
     * The name in lower case, so two names which differ by case only are the
     * same one for the unique constraint; set with the name.
     */
    @Column(name = "name_lower", nullable = false, length = Constants.MAX_DATA_NAME_LENGTH)
    private String nameLower = null;

    /**
     * The keyed hash of the name a client of a chamber sends (E2E.md), as the
     * name itself is ciphertext which differs each time. Unique within the
     * folder, like the name; null where none was sent.
     */
    @Column(name = "name_key", length = Constants.MAX_NAME_KEY_LENGTH)
    private String nameKey = null;

    @Column(name = "media_type")
    private String mediaType = null;

    /** The seal of what the row is: its own ID, its external ID, its Circle, its folder and its type. */
    @Column(name = "row_mac", nullable = false, length = SEAL_LENGTH)
    private String rowMac = "";

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

    public void setParentId(final Long parentId) {
        this.parentId = parentId;
    }

    public Long getParentId() {
        return parentId;
    }

    public void setCircle(final CircleEntity circle) {
        this.circle = circle;
    }

    public CircleEntity getCircle() {
        return circle;
    }

    public void setType(final DataTypeEntity type) {
        this.type = type;
    }

    public DataTypeEntity getType() {
        return type;
    }

    /**
     * Sets the name, and its lower case form, which is what the database keeps
     * unique within the folder.
     *
     * @param name The name, as it is shown
     */
    public void setName(final String name) {
        this.name = name;
        this.nameLower = CaseFolding.of(name);
    }

    public String getName() {
        return name;
    }

    /**
     * The name in lower case, as stored for the unique constraint.
     *
     * @return The lower case form of the name
     */
    public String getNameLower() {
        return nameLower;
    }

    /**
     * Makes this row its own parent, as the root folder of a Circle is. The
     * ID is known once the row is inserted, so it is set in the transaction
     * which creates the root.
     */
    public void becomeRoot() {
        this.parentId = getId();
    }

    /**
     * Whether this row is the root folder of a Circle: its own parent.
     *
     * @return True for a root
     */
    public boolean isRoot() {
        return (getId() != null) && getId().equals(parentId);
    }

    public void setNameKey(final String nameKey) {
        this.nameKey = nameKey;
    }

    public String getNameKey() {
        return nameKey;
    }

    public void setMediaType(final String mediaType) {
        this.mediaType = mediaType;
    }

    public String getMediaType() {
        return mediaType;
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
        // The identity first (the ID and the external ID by which clients name it), then where the row is: its Circle,
        // which decides the secret of its content, its folder, and its type. A row in the middle of its insert has no
        // ID, and an absent value is sealed as such.
        return RowSeal.row(TABLE, getId())
                .text(getExternalId())
                .number(idOf(circle))
                .number(parentId)
                .number(idOf(type));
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
