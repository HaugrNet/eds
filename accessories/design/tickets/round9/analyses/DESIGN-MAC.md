# DESIGN-MAC: authenticated rows for what grants authority (EDS 2.0)

Status: design, read-only study, 2026-11-30. Nothing in the repository was changed.
Line numbers are those read on 2026-11-30; `AbstractManager.java` and the managers are being edited by another agent, so find a place by method name, the line is a hint.

Finding names used (accessories/design/FINDINGS.md, merged ids): DATA-3 (roles, trust levels, settings not authenticated; the attack), CRYPTO-3 (KCV in the database), CRYPTO-4 (sealed author of an entry not bound), CRYPTO-5 (one wrap key, no MasterKey rotation).

Rule for every agent brief that implements this: no `Optional` in logic; null for absent, empty collections, JDK/framework Optionals converted at the boundary (memory: no-optional-in-logic).

---------------------------------------------------------------------------

## 0. Summary of the decisions (short)

1. Seal = HMAC-SHA-512 truncated to 256 bits, key = HKDF-Expand(PRK, "eds/mk/rows", 32) from the MasterKey (a fourth expansion in `MasterKey.derive`, next to wrap, hmac, kcv). Plain JCE, no new library.
2. The seal is stored in one new column `row_mac VARCHAR(64) DEFAULT '' NOT NULL` per sealed table, text `"1." + Base64(32 bytes)` (the `1.` is the format version, so a later format can be told apart).
3. Writing and checking is done by a JPA entity listener (`@PrePersist`/`@PreUpdate` sign, `@PostLoad` verify), not by calls in managers. Reason: every authority write in main code is an entity flush (verified, section 3.3), and every read that decides something loads an entity (also through associations, which a DAO choke point would miss: `SessionEntity.getMember()`).
4. The seal binds the table, the row's natural identity (not the identity-column id, which is unknown at INSERT), a format version and the covered fields, length-prefixed and typed.
5. Mismatch fails closed: the load throws a `RecordIntegrityException` (return code INTEGRITY_ERROR, fixed text), one rate-limited ERROR line (table + row key, never values), a counter in the status numbers. In the login path the answer is the ordinary wrong-credentials answer after the same work (no oracle).
6. Minimal set that closes DATA-3: `eds_members` (role, keys, name identity, invitation expiry, must-change flag, salt), `eds_trustees` (member, circle, key, trust level), `eds_invitations` (the granted trust level), `eds_settings` (all rows plus a manifest row for deletions). Second wave: `eds_circles` (rotation due), `eds_features`, `eds_circle_features`, `eds_entries`. Not sealed: sessions (already AEAD-bound), keys, data, metadata, status keys, datatypes, counters.
7. Rollback of a single valid old row, and deletion, are only partly covered. A per-row counter is useless without a trusted comparison value; a global anchor is not worth it for 2.0 (section 5).
8. Schema: bump to version 6 with `FIRST_VERSION = 6` (the precedent of versions 1-4 during development), regenerate the golden file as `eds-schema-v6.golden.sql`, no migration.
9. Honest size: about 9 to 12 working days over five phases, the first phase shippable alone and closing the DATA-3 attack for roles and trust levels.

---------------------------------------------------------------------------

## 1. Authority-bearing data, from the code

"Authority" here: a value which a manager reads to decide who may do what, to whom something is addressed, or which policy applies. A write by an attacker must change a decision for the attack to count.

### 1.1 eds_members (MemberEntity.java, schema `eds_members`)

| Column | Read for a decision (file:line) | Written (file:line) | Seal? |
|---|---|---|---|
| member_role | AbstractManager.checkAuthorization :974, :983 (SYSOP gate, "System Admin needs no trustee"); checkMemberAccount :582; systemAdministrator :565-566 via `CommonDao.findMemberByRole` :651 (JPQL `where m.memberRole = :role`); FetchCircleManager :62; FetchMemberManager :117, :139; FetchTrusteeManager :118; ProcessCircleManager :94, :120; ProcessMemberManager :176, :221, :492, :656, :692, :772, :888; ProcessTrusteeManager :284; FeatureManager :658; StatusManager :120; SanityManager :236; AuthAttempts :103; MasterKeyManager :339, :352 | AbstractManager.createNewAccount :596 (claim, create); ProcessMemberManager.invitedAccount :298; ProcessMemberManager.updateRole :513 | YES (the DATA-3 attack) |
| external_id, name_lower | identity of the row (every lookup by name or external id) | set on create; name_lower by `setName`; rename in ProcessMemberManager (own account) | YES (identity; binds the seal to the row, so a seal can't be copied to another member) |
| public_key, key_algorithm | `memberPublicKeys` AbstractManager :697 (wrap of Circle Secrets for a Member goes to this key: `wrapCircleKey` :733-741; also the session AAD uses key_algorithm) | updateMemberPassword; invitation accept (ProcessMemberManager :838-846) | YES (key substitution: an admin who adds a Member would wrap to the attacker's key; the outer MasterKey layer stops a DB-only attacker but not a server admin with the MasterKey) |
| external_key (the Member's E2E key, text of a client) | served to other clients for E2E sealing; `setMemberKey` ProcessMemberManager :639, :840 | same | YES (same reason, E2E.md key substitution) |
| salt | invitation token check: `invitationMatches` ProcessMemberManager :805-813 compares `salt` with HMAC(token); PBKDF2 salt otherwise | invitedAccount :291, updateMemberPassword | YES (blocks moving a salt = HMAC(token A) onto invitation B, which would let holder A accept invitation B) |
| invitation_expire | `hasExpiredInvitation` :309-311, `invitationMatches` :810, processInvitation :833; MemberEntity named query `member.removeExpiredInvitations` | invitedAccount :299; processInvitation :845 | YES (extending the life of a leaked token) |
| must_change_passphrase | AbstractManager (the gate "only login, change passphrase, read own account, logout") | createMember by an administrator; cleared when the Member chooses | YES (clearing it bypasses forced change; cheap) |
| private_key | `openPrivateKeys` (AEAD: inner PBKDF2 key, outer MasterKey, AAD with external id) | updateMemberPassword | NO. Already authenticated by AEAD; the marker `INVITATION_MARKER` state is only meaningful together with salt and invitation_expire, which are sealed |
| pbe_algorithm, pbe_iterations | used to derive the passphrase key | updateMemberPassword | NO. A change only makes the login fail (DoS), no authority |
| failed_logins, first_failed_at, locked_until | AuthAttempts / `CommonDao.beginAttempt` :823-844, `clearFailedLogins` :858 (native bulk UPDATE, atomic by design) | same | NO, deliberately. They change on every login attempt in a native statement; sealing them would break the atomic count (section 3.3). Residual: a DB writer can reset the online brute-force counter; each guess still costs a PBKDF2 and the passphrase is behind the MasterKey outer layer. State it in SECURITY.md |
| display_name, avatar, settings, vault, name | shown to others, client data | various | NO (not authority; display name is decided "not unique, plain text") |

### 1.2 eds_trustees (TrusteeEntity.java)

| Column | Read (file:line) | Written (file:line) | Seal? |
|---|---|---|---|
| trust_level | checkAuthorization :978 (JPQL filter `t.trustLevel in :permissions`, TrusteeEntity.java:38-50, then entity); FetchTrusteeManager :141, :161; FeatureManager.has :673; ProcessMemberManager :323; ProcessCircleManager :94; ProcessDataManager :270; ProcessTrusteeManager :167, :287; JPQL joins in DataEntity.java:90-103 and MetadataEntity.java:45-81 (see 4.4) | ProcessCircleManager :176 (creator is ADMIN); ProcessTrusteeManager :117 (add), :143 (alter); ProcessMemberManager :347 (addToCircle), :862 (accept invitation) | YES (the attack in DATA-3) |
| member_id, circle_id | every trustee lookup | set on create, `updatable=false` | YES (identity: a seal can't be moved to another Member or Circle, and an INSERTed row without a valid seal is refused) |
| key_id | `unwrapCircleKey`, rotation | rotation: RotationManager :162, :285 (entity setters, `dao.save`) | YES (ties the row to the active key; after a rotation an old row has an old key_id; see 5) |
| circle_key, previous_circle_key, external_key | AEAD (AAD: Circle, Member, key id, MasterKey outer layer) | create, rotation | NO (already authenticated) |
| previous_key_id | rotation state | RotationManager :160, :289 | NO (state of an operation; changes in a bulk test statement LockSql.CLEAR_PREVIOUS_KEY) |

Existence of the row is the authority too: an INSERTed row without a valid seal is refused when it is loaded, so "forge a Trustee" is closed by the same seal.

### 1.3 eds_invitations (InvitationEntity.java)

trust_level, member_id, circle_id, key_id. Read: ProcessMemberManager.processInvitation :850-865 (`trustee.setTrustLevel(grant.getTrustLevel())`, `grant.getKey().getStatus()`); written :256-262. Seal: YES (an invitation is a Trustee in waiting: raising READ to ADMIN gives ADMIN at accept time). circle_key and external_key are AEAD (`sealGrant`, token-derived key): NO.

### 1.4 eds_settings (SettingEntity.java)

Columns name, setting. All rows are read at startup (`StartupBean.initializeSettings` :182-190, runs **before** the MasterKey is loaded, see 4.6) and on a peers signal (`SettingManager.reload` :99-117, `PeerStartup.java:83-85`); written by `SettingManager.processSettingRecord` :150-170 (`persistAndUpdateSetting`, `deleteSetting`) and `MasterKeyManager.updateMasterKeySetting` :310-325. The in-memory `Settings` is the thing decisions read, so verification happens when rows are loaded, not per decision (no cost per request).

Authority-relevant settings (the whole table is sealed rather than a list, because a list drifts): `eds.show.all.circles` (:`FetchCircleManager:62`, makes every Circle visible), `eds.show.trustees`, `eds.auth.max.failed.attempts`, `eds.auth.failed.window.minutes`, `eds.auth.lockout.minutes`, `eds.auth.concurrent.passphrases` (turning the brute-force limit off), `eds.session.timeout.minutes`, `eds.session.max.per.member`, `eds.invitation.timeout.hours`, `eds.download.token.lifetime.minutes`, `eds.crypto.pbe.iterations`, algorithms, `eds.circle.secret.rotation.days`, the size ceilings, `eds.cors.value`, `eds.masterkey.url`. Seal: YES, every row, plus a manifest row for deletions (3.5).

Unauthenticated by construction: the row `eds.masterkey.url` is needed to find the MasterKey and is read before the key exists. See 4.6 for why that is acceptable (DoS only).

### 1.5 Second wave

| Table | Fields | Why | Read / written |
|---|---|---|---|
| eds_circles | external_id, rotate_circle_key_due | An insider who was removed from a Circle (the removal sets due = now, TrusteeManager/ProcessTrusteeManager :311-316) and who can write the database nulls the due date, so the Circle Secret he still remembers stays valid for new data. Name, avatar, external_key (AEAD) not sealed. | read: `CircleSecretRotation` due check; FetchCircleManager.addRotations :95-110; written RotationManager :306-308, ProcessCircleManager :155, ProcessTrusteeManager :209, :316 |
| eds_features | name, version, declaration | The declaration holds the rules `who` may add/change/remove each kind (FeatureDeclaration.java:328-332, FeatureManager.allowed :755-770). A DB writer rewrites "ADMINISTRATORS" to "ADDERS". | read FeatureManager.declaration :~700 (`FeatureDeclaration.parse`); written FeatureManager :236-240 |
| eds_circle_features | circle_id, feature_id, state, folder_id (next_position NOT covered: it changes on every entry, :814) | state OFF/READ_ONLY/ON is a policy (FeatureManager.readable/writable :688-709) | written FeatureManager :316-322, :814 |
| eds_entries | metadata_id, circle_feature_id, kind, position, about_id, owner_tag, author (as bytes), closed (not `changed`, `added`) | author/owner_tag give "author may change/remove" (FeatureManager.allowed :757-759) and CRYPTO-4. Note: an AAD fix for CRYPTO-4 does not stop a DB writer who is a Member: every Member holds the Circle Secret and derives the same subkey, so he can seal any author blob. Only a MasterKey-keyed seal does. | written FeatureManager :423-431, :559, :833; RotationManager :244 (re-seals author on rotation) |

### 1.6 Examined and left out

| Table.column | Why left out |
|---|---|
| eds_sessions (member_id, expire, checksum, crypto) | Already tamper-evident: the Session key is HKDF(token, "eds/session\|" + member external id + expiry) and the AAD of `crypto` holds the same (AbstractManager.sessionKey :709-716, sessionKeyAad :879, sessionOuterAad :883). Changing expire or member_id makes the AEAD open fail (`verifySession` :340-370 then answers "Cannot authenticate"). Expiry is compared with `sessionEntity.getExpire()`, the same value that is in the key. |
| eds_keys.status/algorithm | Flipping ACTIVE/RETIRING can confuse a rotation (DoS, possible loss of a not yet re-encrypted object), not raise rights. Cheap to add in wave two if the owner wants it (open question 5). |
| eds_data, eds_data_parts, eds_metadata | Content is AEAD-bound to (Circle external id, object external id, key id) (`dataContext` AbstractManager :1003-1006). Metadata names are not authority. |
| eds_status_keys | A forged hash gives read access to counts of the stone (STATUS.md). Low value, one table; optional (open question 5). |
| eds_masterkey (kcv), eds_versions | See 4.6 and 4.7: replacing the KCV and the URL gives DoS, not escalation, because every private key is wrapped under the real MasterKey. |
| eds_datatypes, eds_circle_storage | Labels and counters; the sanity check recounts. |

### 1.7 Minimal set that closes DATA-3

Phase 1: `eds_members`, `eds_trustees`, `eds_invitations`. Phase 2: `eds_settings`. Without Phase 2 the DATA-3 text "and change settings" is still open. The second wave is hardening beyond DATA-3.

---------------------------------------------------------------------------

## 2. MAC construction

### 2.1 Algorithm and key

What exists: `Crypto.hmacBytesWithMasterKey` (Crypto.java :244-257) uses HmacSHA512 with `MasterKey.getHmacKey()` and a label plus a separator byte, for lookup tokens (sessions, invitations). `MasterKey.derive` (MasterKey.java :144-170) does HKDF-Extract once (IKM = secret, salt = "eds/masterkey") and HKDF-Expand with three labels: `eds/mk/wrap` (32), `eds/mk/hmac` (64), `eds/mk/kcv` (32). The peers key is made differently: `peersKey()` :259-272 = HMAC(hmacKey, "eds/mk/peers") truncated, a derivation from the hmac key.

Decision: add a fourth expansion in `derive`: `ROWS_LABEL = "eds/mk/rows"`, 32 bytes, into a new component `rowKey` of the record `MasterKey.Material` (only `MasterKey.java` constructs it, grep verified; `equals` stays on kcv and hmac key). This is a proper HKDF domain separation from the wrap key (AES-GCM wrap), the token HMAC key, the KCV and (separately derived) the peers key. It is the "own purpose label (HKDF info)" the owner proposed; the string follows the existing naming (`eds/mk/...`) instead of `eds-row-auth`. The key never leaves the `jce` package: add to `MasterKey` a package-private `rowKey()` and a public method on a new class:

```
package net.haugr.eds.core.jce;
public final class RowSeal {
    public static String sign(String table, RowSeal.Fields fields)      // "1." + Base64(mac)
    public static boolean verify(String table, RowSeal.Fields fields, String stored)
}
```
(`Fields` is a small builder, section 2.2.) A locked stone throws the existing `EDSException(CRYPTO_ERROR, "EDS is locked, the MasterKey is not loaded.")` from `MasterKey.current()`.

MAC: HmacSHA512 (already the primitive of the code, already in the audited path), output truncated to the first 32 bytes (RFC 2104 section 5 and NIST SP 800-107 allow it; 128-bit forgery and collision security is plenty for a per-row tag). HmacSHA256 is equally valid and a bit cheaper; the owner may prefer it (open question 6). Mac instance: `Mac.getInstance` per call is a few microseconds; use a `ThreadLocal<Mac>` only if the benchmark in phase 1 shows a need (virtual threads: a ThreadLocal per virtual thread is acceptable but measure first).

Verification: decode the Base64 (a decoding error or a missing `1.` prefix is a mismatch, not an exception to the caller), recompute, `MessageDigest.isEqual` (constant time, as in MasterKey.Material.equals and MasterKeyManager.matches).

### 2.2 Canonical encoding (format 1)

```
input   = "EDSROW" (6 bytes ASCII) || 0x01 (format) || field(table name) || field(f1) || field(f2) ...
field   = tag (1 byte) || length (4 bytes, big endian) || payload
tag     = 0x00 null (length 0)        0x01 UTF-8 string       0x02 signed 64-bit integer (length 8)
          0x03 raw bytes (author)     0x04 timestamp: epoch second (8) + 0 (4), UTC
          0x05 boolean/flag as one byte 0/1
```
The list and the order of the fields per table is fixed by the format version (field names are not part of the input; the code has one `fields(entity)` method per entity). Strings are the exact stored string (no trimming, no case folding). A change of the list is a new format number, which needs the migration/reseal tool after 2.0. Length-prefixed typed fields make the encoding unambiguous: `("ab","c")` and `("a","bc")` differ, null and empty differ.

Timestamps: only second precision is ever sealed (invitation_expire, rotate_circle_key_due). PostgreSQL stores microseconds and rounds, H2 keeps the precision; to make the stored value equal the sealed value the listener first truncates the covered timestamp field in the entity to whole seconds, then signs. The attacker test covers a value with sub-second parts.

Identity in the input (the identity-column id is NOT usable: `CommonDao.save` :132-145 persists with `GenerationType.IDENTITY`, the INSERT runs inside `persist`, so `@PrePersist` has no id; a second UPDATE after the insert would work but doubles the writes and leaves a window of a row without a seal; the natural identity is known before the insert and is what authority is about):

| Table | Covered fields in order |
|---|---|
| eds_members | external_id, name_lower, member_role, key_algorithm, public_key, external_key, salt, invitation_expire, must_change_passphrase |
| eds_trustees | member_id, circle_id, key_id, trust_level |
| eds_invitations | member_id, circle_id, key_id, trust_level |
| eds_settings | name, setting (null for a null setting) |
| eds_circles | external_id, rotate_circle_key_due |
| eds_features | name, version, declaration |
| eds_circle_features | circle_id, feature_id, state, folder_id |
| eds_entries | metadata_id, circle_feature_id, kind, position, about_id, owner_tag, author(bytes), closed |

Copying the seal of row A to row B fails because the identity fields differ. A rollback of one row to an older valid state with its older seal still verifies (section 5).

Binding to internal ids (member_id, circle_id, key_id) is what is possible at INSERT for rows without an external id; ids survive `pg_dump`/restore and normal backups. A tool that renumbers identities would need the reseal tool (open question 10).

### 2.3 Why a per-row counter is not part of the format

See section 5: with no trusted lower bound it adds a column and no protection. It can be added in a later format.

---------------------------------------------------------------------------

## 3. Storage and writing

### 3.1 Schema (eds-schema.sql, H2 and PostgreSQL)

Add to each sealed table, before `altered`:
```
  row_mac          VARCHAR(64) DEFAULT '' NOT NULL,  -- Seal of the fields which grant authority (DESIGN-MAC)
```
`VARCHAR` with `DEFAULT '' NOT NULL` is understood by both databases; no CHECK, no BOOLEAN (the file's own rules, header lines 20-40). The default makes a raw INSERT (tests, repairs) legal for the database, and never verifiable: an empty seal fails like a wrong one. Tables in wave one: eds_members, eds_trustees, eds_invitations, eds_settings. A manifest row needs no table (3.5). Comment each column and the table header comments ("authority is sealed with a key of the MasterKey").

Entities: a new `@MappedSuperclass SealedEntity extends EDSEntity` (or `Externable` variants) with `@Column(name = "row_mac", nullable = false, length = 64) private String rowMac = ""`, plus the abstract `sealTable()` and `sealFields(RowSeal.Fields)`; `MemberEntity`, `TrusteeEntity`, `InvitationEntity`, `SettingEntity` (and wave two) extend it. `@EntityListeners(RowSealListener.class)` on the superclass (JPA inherits entity listeners from a mapped superclass).

### 3.2 The listener (and why not calls in managers)

```
@PrePersist @PreUpdate  void sign(SealedEntity e)   // normalise covered timestamps, e.setRowMac(RowSeal.sign(...))
@PostLoad               void verify(SealedEntity e) // throws RecordIntegrityException on mismatch
```
Robustness argument:
* Every authority write in main code is an entity change flushed by Hibernate (3.3), including rotation (`RotationManager` :154-168, :244, :285-308), invitation accept, role change, trustee alter. The listener sees them all with the final state of the entity, also when several setters ran in one request, and also the in-place changes of a managed entity which is never passed to `dao.save`.
* Explicit calls (`seal(entity)` before `dao.save`) are forgotten on the next new path, and miss changes made on a managed entity (e.g. `updateMemberPassword` changing a Member which is later flushed implicitly).
* Verification in the DAO (`CommonDao.findList`/`findSingleRecord`) misses entities which come through associations. The Member of a Session is loaded by `sessionEntity.getMember()` (AbstractManager.verifySession :348-352), the Member and Circle of a Trustee by EAGER associations. `@PostLoad` covers them.
* Not called by Hibernate: native queries returning scalars and JPQL projections (`select t.circle.name`, `select m.externalId, m.name` CommonDao :285). None of those makes an authority decision today (4.4), and a test enforces it (section 8).

`@PreUpdate` writes a field of the entity during the flush; Hibernate honours changes of the state made by a `@PreUpdate` callback (used for audit fields), and the entities have no `@Version` and no `@DynamicUpdate` (grep verified: Hibernate writes every column, so the seal and the covered columns are always written together from the same snapshot, also in the existing lost-update situations that `lockAndRereadMember` :437-455 addresses). **Spike P0 must prove** (a) a changed field in `@PreUpdate` is written, (b) an `EDSException` thrown in `@PostLoad` reaches the caller unwrapped from JPQL `getResultList`, `find` and `refresh` (Hibernate wraps only HibernateException in `AbstractSelectionQuery.list`; expected raw, unverified), else `CommonDao.findList`/`find` unwrap `PersistenceException` causes into the integrity exception, (c) `@PostLoad` fires for associations loaded EAGER in the same query and on `refresh`, (d) the Quarkus Hibernate ORM extension and the test persistence unit both honour a listener on a mapped superclass. A persistence-context hit (an entity already loaded in this request) does not fire `@PostLoad` again: that is fine, it was verified when it was loaded (but see the locked case, 4.5).

### 3.3 Every INSERT/UPDATE path (main code), by table

Entity paths (listener covers): `CommonDao.save` :132-165 (persist or merge), `saveChecked` :166-185, implicit flush of managed entities.
* eds_members: AbstractManager.createNewAccount :590-600 and updateMemberPassword (:~601-690) then save (claimStone :508-530; ProcessMemberManager create); ProcessMemberManager.invitedAccount :283-304 (`saveChecked`); updateRole :513; own-account changes (name, key, vault: :585-640, :838-846); processInvitation :826-870; `lockAndRereadMember` :437-455 (`refresh`, fires `@PostLoad`).
* eds_trustees: ProcessCircleManager :172-180; ProcessTrusteeManager :114-123, :143-144, :173, :214; ProcessMemberManager :344-350, :858-865; RotationManager :160-165, :285-291.
* eds_invitations: ProcessMemberManager :256-265 (`dao.save(grant)`); deletes only afterwards.
* eds_settings: SettingManager.processSettingRecord/persistAndUpdateSetting :150-185, MasterKeyManager.updateMasterKeySetting :310-325.

Native or bulk statements on sealed tables (not seen by the listener), complete list from grep of main code:
* `CommonDao.beginAttempt` :823-844 and `clearFailedLogins` :858-863: `update eds_members set failed_logins/first_failed_at/locked_until`. Columns not covered: the seal stays valid. This is the reason for leaving them out.
* Bulk deletes: `member.removeExpiredInvitations` (MemberEntity.java:57, run by SanityManager :226), `session.removeExpired/removeByMember`, `delete from CircleEntity` (CommonDao :474), `delete from InvitationEntity` (RotationDao :109), `delete from KeyEntity` (RotationDao :144): deletion, nothing to seal.
* `INSERT INTO eds_circle_storage` (CommonDao :138) and `UPDATE eds_circle_storage` (:562): not sealed.
* `SchemaManager` :332 inserts `eds_versions`.
* No `update eds_trustees`/`update MemberEntity` in main code. A build-time test (section 8) greps main sources for `update`/`insert` against sealed tables and fails when it finds a covered column, so the invariant "covered columns change by entity flush only" cannot silently break.
* Test-only SQL that touches covered columns: section 8.4.

### 3.4 Concurrent writers, same row

No cross-row dependency exists in the seal (no global counter). Two stones writing one row both write all columns and the seal computed from their snapshot: whichever wins, the row verifies. The existing lost-update class (the second write overwrites the first's covered change with a stale value) is unchanged and already handled by locking in the sensitive paths.

### 3.5 Deletions of settings: the manifest row

Settings are read as a set, so a deleted row silently reverts to the default (e.g. `eds.auth.max.failed.attempts` default 0 = no limit). One extra row in `eds_settings`: name `eds.seal.manifest`, setting = Base64(HMAC-SHA-512 truncated of the sorted list of the other names, same encoding), itself sealed like any row. `SettingManager` rewrites it in the same transaction whenever it adds or deletes a row (only `processSettingRecord`, `MasterKeyManager.updateMasterKeySetting` create or remove names), and `verifyAll` recomputes it from the rows present. A deleted or inserted row changes the list and fails. The manifest must be skipped by `Settings` (it is not a setting; `SettingManager.reload` already removes unknown non-standard keys, so filter by the reserved name).

### 3.6 Schema version, golden file, SchemaMigrations

* The comment above the version row (eds-schema.sql :111-116) and `SchemaMigrations` Javadoc say: a version below `FIRST_VERSION` is a development version, refused with a message and created anew; the golden file is made anew while 2.0 is made.
* Recommendation (open question 5): set the version row to `6` and `SchemaMigrations.FIRST_VERSION = 6` (CURRENT_VERSION follows: `MIGRATIONS` is empty). Reason: a development PostgreSQL volume at version 5 has no `row_mac` column; without the bump the stone starts and fails at the first query with "column does not exist"; with the bump `StartupBean.checkDatabase` :181-187 says that the database must be created anew, which is the existing message. `StartupBean.DB_VERSION` follows `CURRENT_VERSION` (:62). Tests reference `FIRST_VERSION` symbolically (`SchemaUpgradeTest` :46, :91; `PostgresSchemaTest` :54), so they follow.
* Rename the golden file to `eds-schema-v6.golden.sql` (`SchemaFingerprintTest.goldenFile()` builds the name from `CURRENT_VERSION`) and regenerate with `-Deds.schema.golden.update=true`; remove the v5 file. PLAN.md :3230 names `eds-schema-v5.golden.sql`: update. The build copies the schema to `accessories/release/postgresql/` (do not edit that copy). If the owner prefers to stay at 5: only the golden file changes, dev databases must be dropped without a clean message.
* After go-live every format change (new seal field) is a schema/format change with a migration which re-seals the rows (the reseal tool, 6.3, is its engine).

---------------------------------------------------------------------------

## 4. Verification points and behaviour on mismatch

### 4.1 What is verified, when

`@PostLoad` of Member, Trustee, Invitation, Setting (and wave two). Every read below loads such an entity, so it verifies:

| Decision | Where | Entity loaded |
|---|---|---|
| Session login: Member through the Session | AbstractManager.verifySession :340-370 (`sessionEntity.getMember()` :348), then checkMemberAccount :579-590 | Member (association) |
| Passphrase login | AuthAttempts.findAccount (own transaction, AuthAttempts.java:~95-110, role at :103); verifyAccount :380-421; verifyAccountHere :423-430; keysNow :433-435 | Member |
| Claim / first account | claimStone :508-530 creates the Member (signs, 4.5) | none loaded |
| SYSOP gate, ADMIN bypass | checkAuthorization :971-986 | Member (already verified at login) |
| Trustee for a Circle/permission | checkAuthorization :978 via findTrustees :1143-1153, CommonDao :690-705 | Trustees (JPQL; level filter is in SQL, the entity is verified after) |
| Trustee for a Circle | AbstractManager.findTrustee :1133, CommonDao.findTrusteeByCircleAndMember :747 | Trustee |
| Listings: FetchCircle, FetchTrustee, FetchMember (`findTrusteeBy*`, `findCirclesBothBelongTo`) | FetchCircleManager :62-95, FetchTrusteeManager :118-161, FetchMemberManager :117-158 | Trustees, Members |
| System Administrator identity | systemAdministrator :565-566 (`member.findByRole`) | Members with role ADMIN |
| Invitation: pending check and accept | ProcessMemberManager.processInvitation :826-870, invitationMatches :805-813 | Member, Invitations |
| Rotation, sanity | RotationManager :150-308 (`RotationDao.findTrustees` :78 loads entities), SanityManager :221-236 | Trustees, Members |
| Settings | StartupBean.initializeSettings :182-190; SettingManager.reload :99-117; SettingManager.processCheckedSettings :146 | Settings (4.6) |
| Features (wave two) | FeatureManager.administrator :662-668 (via findTrustee), readable/writable :688-709 (CircleFeature), declaration :~700 (Feature), allowed :755-770 (Entry) | the entities |

### 4.2 What does not load an entity (the gaps), and what to do

JPQL that joins `TrusteeEntity` as a filter without returning it: `DataEntity.java:90` (`data.findAllWithStateForMember`), `:99` (`data.findByMemberAndExternalId`, called by DataDao.findDataByMemberAndExternalId :262-270), and five metadata queries `MetadataEntity.java:45, 53, 61, 70, 81` (`findMetadataByMemberAndExternalId`, `...AndName`, `findRootByMemberCircle` DataDao :272-300). In these the Trustee row only says "this Member belongs to the Circle". A forged trustee row could return metadata rows or ciphertext of a Circle if no verified Trustee is loaded in the same request. Today the managers pass `checkAuthorization` first (loads and so verifies the Member's Trustees when the request has no Circle id: `findTrusteesByMember` loads all rows with the permitted levels) and `ProcessDataManager` :269-270 / `findTrustee` load the Trustee of the object's Circle. So the exposure is small, but it depends on every caller. Phase 1 task (about 0.5 day): trace the callers of these 7 queries, and where a caller doesn't load a verified Trustee of that Circle first, change it to `findTrustee(circleExternalId)` then a query by Circle. Add a test (8.3) which inserts a forged trustee row with raw SQL and calls each of them.

Scalar projections (`trustee.findCircleNamesOfLastTrustee`, counts, `StatusManager`): statistics and a refusal rule (delete a Member who is the last Trustee). A forged row can only make that refusal appear (a DoS the attacker already has by deleting).

### 4.3 Behaviour on a mismatch

* `@PostLoad` throws `RecordIntegrityException extends EDSException` with `ReturnCode.INTEGRITY_ERROR` and the fixed text "The request can't be completed: a stored record failed its integrity check." (no table, no id, no field). The caller's transaction is rolled back by `ManagementBean.execute` :173-179 (`markRollbackOnly`). The 500/answer shape is the existing EDSException path.
* Whole call fails, also for a listing, because `@PostLoad` can't veto one entity of a list. This is the simple and unforgettable behaviour (a DAO filter that hides rows is easy to forget in the next query). A DB writer can already stop a Circle by deleting a row, so the DoS is no new power; the cost is that one corrupt row (a bug, a bad manual repair) stops the calls which load it until repaired (6.3, 6.4). Variant for the owner: hide bad rows in the three listing queries (FetchCircle/FetchTrustee/FetchMember) while everything which decides stays throwing (open question 1).
* Log: one ERROR line `row seal mismatch table=eds_trustees key=<member_id>/<circle_id>`, never values, never the seal; at most one line per (table, key) per minute and a total counter, so an attacker can't flood the log by repeating requests.
* Counter and hook: a `RowSealAlarm` in the style of `SettingsSharing.install(Runnable)`: a static listener the runtime sets (eds-quarkus wires it to the status numbers: `StatusCollector` counts `integrityFailures`, shown by StatusManager as a number, as STATUS.md says only numbers). No webhook, no mail.
* Login path: a Member row which fails verification in `AuthAttempts.findAccount`/`verifyAccount`/invitation accept answers exactly like a wrong passphrase (`WRONG_CREDENTIALS`, :104-112 pattern) after `spendThePassphraseCost` (AbstractManager :552-556), so neither answer nor time tells an unauthenticated caller which account was edited (the code works hard for the same property: unknown names, locked accounts). Everywhere after authentication the answer is INTEGRITY_ERROR (the caller is already known to the stone; a tampered *Trustee* row of an authenticated Member is the stone telling "your access record is broken").
* MasterKeyManager.checkPermitted :337-346 (before unlock): see 4.5.

### 4.4 Settings and the peers channel

Settings are shared by the database, not by the channel. `PeerStartup.java:83-86` publishes an empty SETTINGS message and `ManagementBean.reloadSettings` :235 makes each stone read the rows again. The channel is sealed with its own key (`MasterKey.PEERS_LABEL`) and carries no value, so there is nothing to forge or to MAC there. Each stone verifies every row it loads (`@PostLoad`) and the manifest (`SettingManager.verifyAll`) at: startup after unlock, `reload`, and on each `processCheckedSettings`. Policy for a failure (open question 2):
* at startup or after unlock: the stone does NOT use the DB values, logs the ERROR, and reports not ready (`IS_READY=false`, `/q/health` down; every request is refused by the existing ready check). It is the same stance as a schema version mismatch (`StartupBean.checkDatabase` :171-188). Falling back to defaults would let an attacker choose "no brute-force limit" (default 0) by tampering; not ready is safe.
* on `reload` of a running stone: keep the settings in memory unchanged (they were verified), log the ERROR, count it. A running stone is never made weaker by a reload.

### 4.5 Locked stone, first claim, bootstrap

* Locked: `RowSeal.sign/verify` call `MasterKey.current()` and throw "EDS is locked" (CRYPTO_ERROR), the answer a locked stone gives for everything which needs the key today (`openPrivateKeys` needs the wrap key). So a normal request on a locked stone: the Member load fails with CRYPTO_ERROR instead of the later crypto failure: same code, no new behaviour.
* The one place which reads rows while locked: `MasterKeyManager.checkPermitted` :337-346 reads the System Administrator's name (`systemAdministrator()` loads Members before the key is installed; the load would throw). Change it to a scalar query for (name of the lowest-id ADMIN) while locked; the decision it takes is only "whom to spend the passphrase cost for". After `masterKey.install` (processLocked :~283, which installs before `findAdmin`) the real authentication loads the Member with `@PostLoad` active. **Hazard:** an entity loaded unverified before unlock sits in the persistence context and `@PostLoad` does not fire again; the scalar query avoids loading it. A test asserts that `processLocked` refuses a tampered System Administrator row.
* First claim: `claimStone` :508-530 builds the Member and `createNewAccount`; the listener signs at persist. This happens either in `processLocked` after `setupMasterKey` installed the key (so signing works) or on an unlocked stone (the startup path `loadAtStartup` :119-150 sets the key up first). `claimed` accounts that fail are rolled back and the key is locked again (existing code :290-303).
* Tamper at claim time: `countMembers() == 0` after an attacker deleted all Members is "unclaimed". `ClaimCode` is already armed at startup only when there are no accounts and is spent after the first claim (ClaimCode.java:30-45), so a wipe of a running stone does not reopen the claim and a restart needs the code printed in the log. No seal can prove absence; hardening H1 (cheap, independent): refuse a claim while `eds_circles` is not empty. Whoever wipes `eds_members` has destroyed every wrap of every Circle Secret anyway.
* MasterKey source changes: the key is the stone's MasterKey (never changed: MasterKeyManager Javadoc). A different secret fails the KCV check (`matches`) and the stone stays locked: rows sealed with the old key are not loadable with a different key, as designed. A future MasterKey rotation (CRYPTO-5 asks for one before go-live) must re-seal all sealed rows in the same operation; the format prefix `1.` lets a rotation distinguish old and new seals during that.

### 4.6 The settings-before-key circle and the KCV row

`eds.masterkey.url` is a setting and is read before the key exists (`StartupBean.initializeSettings` :182, `MasterKeyManager.findMasterKeyUrl` :152-162; the env variable and system property take precedence). The row can't be verified at that point, and neither can `eds_masterkey.kcv` (CRYPTO-3: it is a verifier, not authenticated). Consequence of an attacker replacing both and serving his own secret: the stone unlocks with the attacker's key, every Member's private key (outer layer under the real MasterKey) and every wrap fails to open, sealed rows fail to verify: denial of service, not escalation, and no data readable. State this limit plainly in SECURITY.md ("whoever replaces the MasterKey source takes the stone down; whoever has the real MasterKey wins"). Order at startup: schema check, load settings *without* verification, load MasterKey, `verifyAll` settings; if that fails: not ready (4.4).

---------------------------------------------------------------------------

## 5. Rollback and deletion

What the seal gives: a database-only writer can't create, change or move authority (role, trust level, key, setting, invitation) without the MasterKey, and can't copy a valid seal to another row (identity fields differ).

What it does not give:
1. **Replay of an old valid row (with its old seal).** Examples: a demoted ADMIN trustee restored from a backup row; an extended invitation restored; a setting restored to the old value. The row verifies. Binding `key_id` (trustee) cuts the case "restore a row from before the Circle Secret rotation": the row names a retired key and the access it gave is gone anyway; a removal of a Trustee sets the Circle due to now, so a rotation follows. A demotion has no such tie.
2. **Deletion.** Deleting a Trustee, Member or setting row. Trustee/Member deletion removes access (DoS, available to the attacker anyway); settings deletion is covered by the manifest; deleting the System Administrator row makes the next lowest ADMIN the administrator (`systemAdministrator()` = lowest id with role ADMIN). Hardening H2: define the System Administrator as the lowest-id Member row overall and fail closed (integrity error) if it is not role ADMIN. No new data; stops "delete the first admin, the second one rules", the attacker needing a second admin account first.
3. **Whole-database rollback** (restore of an old consistent dump). Undetectable by anything inside the database; it needs a counter outside it (the MasterKey source, a log, a TPM). Out of scope.

Per-row counter: a `seal_version` column which every re-seal increments is a field in the seal; it proves nothing alone, because the attacker restores the old counter with its old seal. It needs a trusted comparison value. Candidate: an in-memory watermark per stone of the highest counter seen per (table, key) since start; it would catch a replay of a row this stone loaded before, while it runs (about 60 bytes per row, 100k authority rows = 6 MB), and nothing after a restart, nothing for a second stone. Not worth a column in 2.0 (open question 8). Not in the format.

Global anchor (a sealed singleton row with a state counter, rewritten with each authority write): every authority write would serialize on one row (a lock held to commit on every stone: Circle create, invitation, trustee change, role change), the check can't be done per decision (it needs all rows), and a consistent old snapshot including the anchor row passes. Detection at best (a sanity-time scan), cost high. Not recommended for 2.0. If wanted later, a multiset digest (sum of H(row_mac) mod 2^256 updated by add/subtract) checked by the sanity scan, plus an external counter, is the design to evaluate.

Explicitly out of scope: whoever has the MasterKey (server administrator with access to the key source and the database: he can sign anything); a stone's memory; replay across stones; the content of rows which are AEAD'd already.

---------------------------------------------------------------------------

## 6. Multi-stone, repair, operations

### 6.1 Shared MasterKey

Verified: the MasterKey is one JVM singleton (`MasterKey.getInstance()`) derived from a secret read from the same source (the URL is the shared setting `eds.masterkey.url`, updated for all stones, MasterKeyManager.updateMasterKeySetting :296-325; startup `loadAtStartup` :119-150 compares the derived KCV with the shared `eds_masterkey` row, and a stone with another secret stays locked). So all stones derive the same row key; a seal written by one verifies on the others. No new shared state, no cross-stone coordination, no new lock. Settings: the SETTINGS message is a bare "read again" (PeerStartup :83-86); each stone verifies what it reads.

### 6.2 Concurrent writers

See 3.4: independent rows, no counter, no new lock, no new deadlock order.

### 6.3 Repair and reseal (needed from phase 1)

A row legitimately edited with SQL (an operator repair, a restore into another database with renumbered ids) must be resealed. Without a path the operator would have to disable the feature. Proposal (open question 3): a one-shot startup mode `eds.reseal.on.start=true` (system property or environment variable only, never a setting or API): after the MasterKey is loaded, the stone re-signs every sealed row it can load *without verification* (a listener switch for this mode only), logs the count per table and every row key whose seal was wrong (the operator sees what he changed), then continues normally. Whoever controls the stone's start configuration controls the MasterKey source too, so this adds no power. Do not offer it through the API in phase 1. The same engine serves a future MasterKey rotation or a format-2 migration.

### 6.4 Detection beyond the request path (phase 4)

`SanityManager` gets a pass over all sealed tables (id order, batches) reporting count and keys of bad rows into the sanity result, the ERROR log and the counter. Without it a tampered row is found only when someone loads it.

---------------------------------------------------------------------------

## 7. Performance

* Per verification: one HMAC-SHA-512 over a few hundred bytes (Member: public key about 4 KB, external key, a few more: about 5 to 10 microseconds; Trustee, Invitation, Setting: under 2 microseconds). `Mac.getInstance` + init a few microseconds more, removable by a per-thread instance if measured.
* Per request: one Member (login or session) plus the Trustees it loads (usually one) = tens of microseconds, against PBKDF2 (hundreds of milliseconds) for logins and a database round trip for sessions. Listings of N Trustees: N times 2 microseconds.
* Writes: one HMAC per flush of a sealed entity. `circle_feature` is flushed per entry (`nextPosition`, FeatureManager :814) and re-signed: a few microseconds. Entries (wave two): one HMAC per entry insert, one per entry listed (`findEntries` limit rows); a chat page of 100 entries is about 150 microseconds extra.
* No cache. The persistence context already returns an entity loaded earlier in the request without a second `@PostLoad`. A cross-request cache of "verified" would be keyed by the content which has to be hashed anyway, so it saves nothing, and its invalidation is a new attack surface.
* Measure in phase 1 with the load test (accessories load profile used on 2026-11-20): login and listing latencies before and after.

---------------------------------------------------------------------------

## 8. Test plan

### 8.1 Unit tests (eds-core `jce`)

* `RowSealTest`: encoding vectors fixed in the test (hex of the input for a given row, so the format can't drift), ambiguity cases (`("ab","c")` vs `("a","bc")`, null vs empty string, 0 vs null integer, a string with a NUL byte), timestamp truncation and sub-second input, table name difference gives a different seal, a seal for row A fails for row B with the same values but another identity, wrong prefix, bad Base64, empty seal, truncated seal; constant-time compare through `MessageDigest.isEqual` (like ClaimCode's injectable comparison, `ClaimCode(BiPredicate)`, do the same); key separation: `rowKey` differs from wrap, hmac, kcv and peers key; locked MasterKey throws "EDS is locked".
* `MasterKeyTest` extension: derive is deterministic for the new component, `Material.equals` unchanged.

### 8.2 Attacker tests (the owner's request), each with raw SQL against the test database through a JDBC connection then a request through the beans; each must be refused with the fixed integrity answer, and each must show before/after that the same request works with an honest row

1. `update eds_trustees set trust_level='ADMIN' where member_id=? and circle_id=?` (member1 is READ in circle2): `rotateCircle`, `addTrustee`, `fetchTrustees` as that Member fail; the DATA-3 PoC (.claude/scratch/review/data/tamper.py) reproduced as a test.
2. `update eds_members set member_role='ADMIN' where name_lower='member1'`: any request as member1 (session and passphrase) fails; `SettingRequest` as member1 refused; the answer to the passphrase login equals the wrong-passphrase answer (response compared, and time within a bound that includes the PBKDF2 cost).
3. `update eds_settings set setting='0' ...` for `eds.auth.max.failed.attempts` and `eds.show.all.circles` then `reload()` and a restart path (`StartupBean.startup()` with the unlocked key): the stone keeps the old values (reload) or reports not ready (startup).
4. `delete from eds_settings where name=...`: manifest mismatch.
5. INSERT of a forged Trustee (`insert into eds_trustees (member_id, circle_id, key_id, trust_level, circle_key) ...` with `row_mac` empty, and with a MAC copied from another row): refused on load; and via each of the 7 join queries (4.2), no metadata returned.
6. Replace a row with another row's seal (copy `row_mac` of member2 into member1's row, of trustee A into trustee B): refused.
7. Replay: save the row, alter through the API (demote ADMIN to READ), restore the old row values and old `row_mac` with SQL: the test documents that it VERIFIES (the known limit), so a later change of that status (an anchor) must change the test knowingly. Likewise: a restore across a rotation (old `key_id`) is refused/inert.
8. Tampered `invitation_expire`, `trust_level` of an invitation, `salt` swap between two pending invitations.
9. Public key and external key substitution on a Member.
10. Session tests: change `eds_sessions.expire` / `member_id`: already fail (documents the existing protection).
11. Entries (wave two): copy `author` and `owner_tag` of one entry to another (the CRYPTO-4 PoC); flip a feature declaration `who`; set a circle feature to ON.
12. Locked stone: tampered System Administrator row refuses the MasterKey request after unlock (4.5); the answer while locked is unchanged.
13. Delete the first admin row: fails closed with H2.
14. Log and counter: one ERROR line, no values (LogCapture exists in tests), counter incremented, rate limit holds under 1000 repeated requests.

### 8.3 Flow tests

All existing flows keep working (the whole suite): create account, claim, login, sessions, invitations (invite, accept, expire), trustee add/alter/remove/leave, rotation (RotationManager rewrites trustees, circle, entries), settings update from the API and the peers reload (SettingsSharingTest), MasterKey request while locked and unlocked, features and entries, sanity. New: a static test over the main sources (a text scan of `*.java`, strings with `update `, `insert into `) which fails when a statement touches a sealed table with a covered column, and a test that every sealed entity's `fields(...)` list equals the table in this design (a reflection/golden test so adding a covered column without a format change fails).

### 8.4 Existing tests and test data which write rows directly

Static data: `eds-core/src/test/resources/META-INF/data.sql` inserts 33 settings, the MasterKey row and six Members (admin, member1..5) with fixed external ids; `eds-core/src/test/resources/META-INF/persistence.xml` loads it (`sql-load-script-source`) at factory creation. The test MasterKey is fixed (`DatabaseSetup.TEST_MASTERKEY_SECRET` :118, installed by `installTestMasterKey` :179-181), so the seals are computable offline. Do it in `GenerateTestData` (it already writes data.sql from the same code: `MasterKey.getInstance().getKcv()`): add `row_mac` to each INSERT, computed with `RowSeal` and the manifest row; and a `TestDataSealTest` which loads every row of the test database and verifies it, so data.sql can't drift from the code (the golden of the format). The settings rows and their manifest must be in data.sql consistently (and `eds.is.ready` is in data.sql today but not in production: keep it consistent in the manifest).

Helper for tests which write sealed columns with SQL: `eds-core/src/test/java/.../setup/Seals.java` with `reseal(Connection, table, whereClause/ id)`: loads the row through a plain JDBC select, rebuilds the entity fields, calls `RowSeal.sign`, runs the UPDATE of `row_mac`. Tests to change:
* `AbstractRotationLockOrderTest.java` :607 (`UPDATE eds_members SET external_key`) and :659 (`SET salt`): covered columns, call `Seals.reseal` after (or use the entity path). :643 (`avatar`) not covered.
* `AbstractNameRaceTest.java` :639 raw `INSERT INTO eds_members`: add the seal via helper if the row is loaded afterwards; if it exists only to provoke a unique violation, nothing.
* `PostgresSchemaTest.java` :319-336 raw INSERTs (schema checks, no stone): nothing, unless a stone loads them.
* `FeaturesTest.java` :913, :926 raw `INSERT INTO eds_circle_features` (wave two only), :701-702 (`added`, not covered).
* `LockSql.java`: `UPDATE eds_trustees SET previous_key_id = NULL` (not covered), deletes (fine), `ROLE_OF_MEMBER` selects.
* `AuthenticationLimitTest.java` :104-121 (failed_logins, locked_until: not covered).
* Tests which use `FakeEntityManager`/`FakeQuery` (setup/fakes) don't run listeners; they stay green but don't exercise seals: list them and keep the real-EntityManager tests as the proof.
* eds-quarkus `EdsH2ApplicationTest`/`EdsAuthLimitTest` and the FitNesse suite (eds-testing) go through the API; they need no change but are part of the full run (they exercise the Quarkus Hibernate extension with the listener: this is where spike P0(d) is proven).
* Do not add a "verification off" test hook. It would be the production switch. The reseal helper above keeps tests honest; the only mode switch is the one-shot reseal mode (6.3), with its own test.

---------------------------------------------------------------------------

## 9. Phases, sizes, risks, open questions

Sizes are working days of one developer familiar with the code, including tests; the unknowns are Hibernate behaviour (P0) and the join queries (4.2).

**P0, spike (0.5 to 1 day).** Prove 3.2 (a) to (d) with a throwaway test on the real persistence unit and in eds-quarkus. Outcome: confirm the listener design, or pick the fallback (explicit `dao.save` seal call plus a DAO verify choke point plus the association-load check done in `AbstractManager`; about +3 days).

**P1, members, trustees, invitations (3 to 4 days).** `MasterKey.derive` rowKey, `RowSeal`, `RowSealListener`, `SealedEntity`, `RecordIntegrityException`, schema v6 + golden + `FIRST_VERSION`, PLAN.md text, entities, login-path mapping to wrong-credentials with spent cost, `checkPermitted` scalar query, `GenerateTestData` + data.sql + `TestDataSealTest`, `Seals` helper, the 7 join queries traced, attacker tests 1, 2, 5 to 10, 12, 14, unit tests. Independently shippable; closes DATA-3 for roles and trust levels. Risk: tests which edit covered columns by SQL (8.4); an entity load before unlock (4.5).

**P2, settings (1.5 to 2 days).** `SettingEntity` seal, manifest row, `SettingManager.verifyAll` at startup after unlock and in `reload`, not-ready policy, MasterKey URL row handling, test 3 and 4. Independently shippable. Risk: startup ordering (settings loaded before the key; `StartupBean` and the quarkus startup order must call `verifyAll` right after `loadMasterKey` also on the later MasterKey request path `processLocked`).

**P3, second wave (2 to 3 days).** Circles (rotation due), features, circle features, entries; hardening H1 (claim only on a stone without Circles) and H2 (System Administrator is the lowest-id Member and must be ADMIN); CRYPTO-4 test. Each table independently shippable.

**P4, operations (1.5 to 2 days).** Sanity pass over sealed tables, status counter, rate-limited log, the one-shot reseal mode and its test, SECURITY.md text (what is and isn't protected: the limits of section 5, the KCV/URL boundary, "whoever has the MasterKey wins"), RUNNING.md note on reseal.

**P5 (not planned).** Watermark or anchor (section 5). Only if the owner wants rollback detection.

Total about 9 to 13 days. Biggest risks: (1) Hibernate callback behaviour (P0); (2) the unverified-entity-before-unlock hazard (4.5); (3) hidden writers of covered columns introduced later (guard: the static test); (4) operational: a legitimate SQL repair needs the reseal mode; (5) the whole-call failure for one bad row (question 1); (6) the format is frozen at go-live: a mistake in the field list costs a migration afterwards, so review the table in 2.2 before P1 lands.

### Open questions for the owner

1. Bad row in a listing (Circles, Trustees, Members): fail the whole call (recommended, simplest) or hide the row and log (only for those three listings; deciding code always throws)?
2. Tampered or missing settings: not ready at startup and keep memory on reload (recommended) or fall back to defaults?
3. Reseal path: one-shot start mode only (recommended), also a System Administrator API call, or a CLI command? Who may run it?
4. Is the whole `eds_settings` table sealed (recommended) or only a list of security settings?
5. Which second-wave tables: circles (rotation due), features, circle features, entries (all recommended); also `eds_keys.status` and `eds_status_keys` (not recommended)? And bump the schema version to 6 (recommended) or stay at 5 with a regenerated golden file?
6. HMAC-SHA-512 truncated to 256 bits (recommended, the primitive in use) or HMAC-SHA-256?
7. Hardening H1 (claim refused while Circles exist) and H2 (System Administrator = lowest-id Member, must be ADMIN): accepted?
8. Rollback: accept the stated limits (recommended), or build the in-memory watermark/anchor later? The per-row counter is left out of format 1; adding it later is a format change.
9. Status and log: is a counter in the status numbers enough, or should the integrity failures also reach the audit trail of the stone (there is none today beyond the log)?
10. Seals of Trustees bind internal ids. Is a backup/export path planned which renumbers ids? If yes, bind to external ids with a join instead (costs an association load per verification).
11. MasterKey rotation (CRYPTO-5): will it be built before go-live? If so it must re-seal all rows; plan it with P4's reseal engine.
12. SECURITY.md wording of the position: a database-only attacker can't raise rights or settings; replay of an old row, deletion and the MasterKey holder are outside it. Agree?
