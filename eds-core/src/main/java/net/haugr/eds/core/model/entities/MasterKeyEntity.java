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
import net.haugr.eds.core.enums.MasterKeyState;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Table;

/**
 * <p>EDS MasterKey Entity, maps the MasterKey table. Only the version, the
 * key check value (KCV) and the salt and iterations of the stretch of a
 * MasterKey are stored, never the key or its source (DATA.md, "Derivation"). The
 * row with the highest version is the current MasterKey.</p>
 *
 * <p>The state of a version which was replaced and is not retired yet is sealed
 * with the version which replaced it, see {@code MasterKeySeal}. The seal is
 * empty for every other row: the current version (a value is ignored), one in
 * state {@code NEXT} (kept free for a seal of the start of a replacement), and a
 * {@code RETIRED} one. An older {@code ACTIVE} version without it is not loaded.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Entity
@NamedQuery(name = "masterkey.findAllByVersion",
        query = "select m from MasterKeyEntity m " +
                "order by m.version desc")
@NamedQuery(name = "masterkey.findCurrent",
        query = "select m from MasterKeyEntity m " +
                "where m.state = net.haugr.eds.core.enums.MasterKeyState.ACTIVE " +
                "order by m.version desc")
@NamedQuery(name = "masterkey.findNext",
        query = "select m from MasterKeyEntity m " +
                "where m.state = net.haugr.eds.core.enums.MasterKeyState.NEXT " +
                "order by m.version desc")
@Table(name = MasterKeyEntity.TABLE)
public class MasterKeyEntity extends EDSEntity {

    /** The table, as the log names it. */
    public static final String TABLE = "eds_masterkey";

    @Column(name = "version", nullable = false, unique = true)
    private Integer version = null;

    @Column(name = "kcv", nullable = false, length = 256)
    private String kcv = null;

    @Column(name = "kdf_salt", nullable = false, length = 64)
    private String kdfSalt = null;

    @Column(name = "kdf_iterations", nullable = false)
    private Integer kdfIterations = null;

    @Column(name = "state", nullable = false, length = 10)
    @Enumerated(EnumType.STRING)
    private MasterKeyState state = MasterKeyState.ACTIVE;

    @Column(name = "state_seal", nullable = false, length = Sealed.SEAL_LENGTH)
    private String stateSeal = "";

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

    public void setVersion(final Integer version) {
        this.version = version;
    }

    public Integer getVersion() {
        return version;
    }

    public void setKcv(final String kcv) {
        this.kcv = kcv;
    }

    public String getKcv() {
        return kcv;
    }

    public void setKdfSalt(final String kdfSalt) {
        this.kdfSalt = kdfSalt;
    }

    /**
     * The random salt of the stretch of the MasterKey source.
     *
     * @return The salt, Base64 encoded
     */
    public String getKdfSalt() {
        return kdfSalt;
    }

    public void setKdfIterations(final Integer kdfIterations) {
        this.kdfIterations = kdfIterations;
    }

    /**
     * The iterations of the stretch of the MasterKey source.
     *
     * @return The iterations
     */
    public Integer getKdfIterations() {
        return kdfIterations;
    }

    public void setState(final MasterKeyState state) {
        this.state = state;
    }

    /**
     * Where this MasterKey is in its life.
     *
     * @return The state
     */
    public MasterKeyState getState() {
        return state;
    }

    public void setStateSeal(final String stateSeal) {
        this.stateSeal = stateSeal;
    }

    /**
     * The seal of the state of a version which was replaced and is not retired yet.
     *
     * @return The seal, or an empty text
     */
    public String getStateSeal() {
        return stateSeal;
    }
}
