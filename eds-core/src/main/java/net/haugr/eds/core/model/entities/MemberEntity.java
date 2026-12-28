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
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.model.Settings;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import org.hibernate.annotations.DynamicUpdate;

/**
 * <p>EDS Member Entity, maps the Member table from the Database.</p>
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
@NamedQuery(name = "member.countMembers",
        query = "select count(m.id) " +
                "from MemberEntity m")
@NamedQuery(name = "member.findOfHighestPasswordCost",
        query = "select m " +
                "from MemberEntity m " +
                "where m.pbeIterations between 1 and :max " +
                "order by m.pbeIterations desc, m.id asc")
@NamedQuery(name = "member.findByName",
        query = "select m " +
                "from MemberEntity m " +
                "where m.nameLower = :nameLower")
@NamedQuery(name = "member.findBySkeleton",
        query = "select m " +
                "from MemberEntity m " +
                "where m.nameSkeleton = :nameSkeleton")
@NamedQuery(name = "member.findStoneAdministrator",
        query = "select m " +
                "from MemberEntity m " +
                "where m.stoneAdministrator = true")
@NamedQuery(name = "member.stoneAdministratorAccount",
        query = "select m.nameLower, m.memberRole " +
                "from MemberEntity m " +
                "where m.stoneAdministrator = true")
@NamedQuery(name = "member.removeExpiredInvitations",
        query = "delete from MemberEntity " +
                "where invitationExpire <= :now")
@Table(name = "eds_members")
public class MemberEntity extends Externable implements Sealed {

    /** The table, as the seal names it. */
    public static final String TABLE = "eds_members";

    @Column(name = "name", nullable = false, length = Constants.MAX_NAME_LENGTH)
    private String name = null;

    /**
     * The account name in lower case: two accounts can't differ by case only,
     * which the database enforces with a unique constraint on this column;
     * set with the name.
     */
    @Column(name = "name_lower", unique = true, nullable = false, length = Constants.MAX_NAME_LENGTH)
    private String nameLower = null;

    /**
     * What the account name looks like ({@link NameForms#skeleton(String)}): two accounts can't look
     * the same, which the database enforces with a unique constraint on this column; set with the name.
     */
    @Column(name = "name_skeleton", unique = true, nullable = false, length = NameForms.MAX_SKELETON_LENGTH)
    private String nameSkeleton = null;

    @Column(name = "salt", nullable = false, length = 256)
    private String salt = null;

    @Enumerated(EnumType.STRING)
    @Column(name = "pbe_algorithm", nullable = false, length = 25)
    private KeyAlgorithm pbeAlgorithm = null;

    // The PBKDF2 iterations the keys of this account were protected with:
    // the setting at the time the passphrase was set. Used at each login, so
    // the setting can change without locking anyone out.
    @Column(name = "pbe_iterations", nullable = false)
    private Integer pbeIterations = null;

    @Enumerated(EnumType.STRING)
    @Column(name = "key_algorithm", nullable = false, length = 25)
    private KeyAlgorithm keyAlgorithm = null;

    @Column(name = "external_key")
    private String memberKey = null;

    @Column(name = "public_key", nullable = false, length = 16384)
    private String publicKey = null;

    @Column(name = "private_key", nullable = false, length = 16384)
    private String privateKey = null;

    @Enumerated(EnumType.STRING)
    @Column(name = "member_role", nullable = false, length = 10)
    private MemberRole memberRole = null;

    // Set when an administrator made the account, who knows its passphrase;
    // cleared when the Member chooses their own. Until then the stone allows
    // only a login, the change of the passphrase, the reading of the own
    // account and a logout.
    @Column(name = "must_change_passphrase", nullable = false)
    private boolean mustChangePassphrase = false;

    /**
     * True for the Stone Administrator, the account which claimed the stone,
     * null for every other: the database keeps it unique, and the seal
     * covers it, so neither the order of the rows nor a change in the
     * database makes another account the Stone Administrator.
     */
    @Column(name = "stone_administrator", updatable = false)
    private Boolean stoneAdministrator = null;

    @Column(name = "display_name", nullable = false, length = Constants.MAX_DISPLAY_NAME_LENGTH)
    private String displayName = null;

    @Column(name = "avatar", length = Constants.MAX_AVATAR_LENGTH)
    private String avatar = null;

    // The Member's own settings for clients (language, theme, ...), a JSON
    // object which EDS only stores.
    @Column(name = "settings", length = Constants.MAX_MEMBER_SETTINGS_LENGTH)
    private String settings = null;

    /**
     * The Member's vault (E2E.md): text of a client, stored as given and
     * returned to the Member only.
     */
    @Column(name = "external_vault", length = Constants.MAX_VAULT_LENGTH)
    private String vault = null;

    /**
     * The expiry of the Session this request came with, or which a login
     * just made (BEHAVIOUR.md, "Sessions and download tokens"). Not stored with
     * the Member: the Sessions are rows of their own, see
     * {@link SessionEntity}.
     */
    @Transient
    private LocalDateTime sessionExpire = null;

    @Column(name = "invitation_expire")
    private LocalDateTime invitationExpire = null;

    // The Member at the root of the chain of invitations this account was made
    // by, null for an account which was not made by the invitation of a Member
    // who is not an administrator. Not sealed: it counts invitations,
    // it grants nothing.
    @Column(name = "invited_by")
    private Long invitedBy = null;

    // When the invitation of this account was issued; kept when it is accepted.
    @Column(name = "invited_at")
    private LocalDateTime invitedAt = null;

    // The private keys sealed with the account recovery code, then the
    // MasterKey (RecoveryKeys); null for an account without a code. Every
    // change of the public key clears it, as it holds the keys of the one.
    @Column(name = "recovery_key", length = 16384)
    private String recoveryKey = null;

    // When the current account recovery code was made.
    @Column(name = "recovery_issued")
    private LocalDateTime recoveryIssued = null;

    /**
     * The seal of what grants authority and of what others know the Member by: the ID, the identity, the account name
     * (as shown and as compared), the display name and the avatar, the role, whether it is the Stone Administrator, the
     * keys, the key wrapper of the account recovery code, the salt, the expiry of an invitation and the flag of a forced
     * change. So a change in the database can't show one Member under the name of another.
     */
    @Column(name = "row_mac", nullable = false, length = SEAL_LENGTH)
    private String rowMac = "";

    // =========================================================================
    // Entity Setters & Getters
    // =========================================================================

    /**
     * Sets the account name, and its lower case form and the form it looks
     * like, which the database keeps unique.
     *
     * @param identifier The account name, as the Member knows it
     */
    public void setName(final String identifier) {
        this.name = identifier;
        this.nameLower = CaseFolding.of(identifier);
        this.nameSkeleton = NameForms.skeleton(identifier);
    }

    public String getName() {
        return name;
    }

    public void setSalt(final String salt) {
        this.salt = salt;
    }

    public String getSalt() {
        return salt;
    }

    /**
     * Sets the algorithm of the passphrase.
     *
     * @param pbeAlgorithm A passphrase algorithm
     * @throws IllegalArgumentException if it is null or not an algorithm of passphrases
     */
    public void setPbeAlgorithm(final KeyAlgorithm pbeAlgorithm) {
        if (!isPassphraseAlgorithm(pbeAlgorithm)) {
            throw new IllegalArgumentException("The algorithm of a passphrase must be one of the passphrase algorithms.");
        }
        this.pbeAlgorithm = pbeAlgorithm;
    }

    public KeyAlgorithm getPbeAlgorithm() {
        return pbeAlgorithm;
    }

    /**
     * Sets the iterations of the passphrase.
     *
     * @param pbeIterations From 1 to {@link Settings#MAX_PBE_ITERATIONS}
     * @throws IllegalArgumentException if it is null or outside the bounds
     */
    public void setPbeIterations(final Integer pbeIterations) {
        if (!isIterationsInBounds(pbeIterations)) {
            throw new IllegalArgumentException("The iterations of a passphrase must be from 1 to " + Settings.MAX_PBE_ITERATIONS + '.');
        }
        this.pbeIterations = pbeIterations;
    }

    /**
     * The passphrase of a Member is derived with these values at each login, so they are bounded when they are written and
     * when they are loaded: a row with a value outside is as untrusted as one which fails its seal.
     */
    @Override
    public boolean isSane() {
        return isPassphraseAlgorithm(pbeAlgorithm) && isIterationsInBounds(pbeIterations);
    }

    private static boolean isPassphraseAlgorithm(final KeyAlgorithm algorithm) {
        return (algorithm != null) && (algorithm.getType() == KeyAlgorithm.Type.PASSWORD);
    }

    private static boolean isIterationsInBounds(final Integer iterations) {
        return (iterations != null) && (iterations >= 1) && (iterations <= Settings.MAX_PBE_ITERATIONS);
    }

    public Integer getPbeIterations() {
        return pbeIterations;
    }

    public void setKeyAlgorithm(final KeyAlgorithm algorithm) {
        this.keyAlgorithm = algorithm;
    }

    public KeyAlgorithm getKeyAlgorithm() {
        return keyAlgorithm;
    }

    public void setMemberKey(final String memberKey) {
        this.memberKey = memberKey;
    }

    public String getMemberKey() {
        return memberKey;
    }

    public void setPublicKey(final String armoredPublicKey) {
        this.publicKey = armoredPublicKey;
    }

    public String getPublicKey() {
        return publicKey;
    }

    public void setPrivateKey(final String armoredEncryptedPrivateKey) {
        this.privateKey = armoredEncryptedPrivateKey;
    }

    public String getPrivateKey() {
        return privateKey;
    }

    public void setMemberRole(final MemberRole memberRole) {
        this.memberRole = memberRole;
    }

    public MemberRole getMemberRole() {
        return memberRole;
    }

    public void setMustChangePassphrase(final boolean mustChangePassphrase) {
        this.mustChangePassphrase = mustChangePassphrase;
    }

    public boolean isMustChangePassphrase() {
        return mustChangePassphrase;
    }

    /**
     * Makes the account the Stone Administrator: only the claim of a stone
     * does, for the account it makes, before it is written.
     */
    public void markStoneAdministrator() {
        this.stoneAdministrator = Boolean.TRUE;
    }

    public boolean isStoneAdministrator() {
        return Boolean.TRUE.equals(stoneAdministrator);
    }

    public void setDisplayName(final String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    /** An account which was given no display name gets its account name. */
    private void defaultDisplayName() {
        if (displayName == null) {
            displayName = name;
        }
    }

    public void setAvatar(final String avatar) {
        this.avatar = avatar;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setSettings(final String settings) {
        this.settings = settings;
    }

    public String getSettings() {
        return settings;
    }

    public void setSessionExpire(final LocalDateTime sessionExpire) {
        this.sessionExpire = sessionExpire;
    }

    public LocalDateTime getSessionExpire() {
        return sessionExpire;
    }

    public void setRecoveryKey(final String recoveryKey) {
        this.recoveryKey = recoveryKey;
    }

    public String getRecoveryKey() {
        return recoveryKey;
    }

    public void setRecoveryIssued(final LocalDateTime recoveryIssued) {
        this.recoveryIssued = recoveryIssued;
    }

    public LocalDateTime getRecoveryIssued() {
        return recoveryIssued;
    }

    public void setInvitationExpire(final LocalDateTime invitationExpire) {
        this.invitationExpire = invitationExpire;
    }

    public LocalDateTime getInvitationExpire() {
        return invitationExpire;
    }

    public void setInvitedBy(final Long invitedBy) {
        this.invitedBy = invitedBy;
    }

    public Long getInvitedBy() {
        return invitedBy;
    }

    public void setInvitedAt(final LocalDateTime invitedAt) {
        this.invitedAt = invitedAt;
    }

    public LocalDateTime getInvitedAt() {
        return invitedAt;
    }

    public void setVault(final String vault) {
        this.vault = vault;
    }

    public String getVault() {
        return vault;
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
                .text(displayName)
                .text(avatar)
                .name(memberRole)
                .flag(isStoneAdministrator())
                .name(keyAlgorithm)
                .text(publicKey)
                .text(recoveryKey)
                .text(memberKey)
                .text(salt)
                .name(pbeAlgorithm)
                .number((pbeIterations == null) ? null : pbeIterations.longValue())
                .time(invitationExpire)
                .flag(mustChangePassphrase)
                .text(nameSkeleton);
    }

    /** The database keeps whole seconds of the expiry, so that is what is sealed. */
    @Override
    public void normalise() {
        if (invitationExpire != null) {
            invitationExpire = invitationExpire.truncatedTo(ChronoUnit.SECONDS);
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
    @PostPersist
    @PreUpdate
    void sealBeforeUpdate() {
        RowSealListener.sign(this);
    }

    /** An account given no display name gets its name as one first, as the seal covers the display name. */
    @PrePersist
    void sealBeforePersist() {
        defaultDisplayName();
        RowSealListener.sign(this);
    }

    /** Checks the seal of the row as it is loaded; see {@link RowSealListener}. */
    @PostLoad
    void checkSealAfterLoad() {
        RowSealListener.check(this);
    }
}
