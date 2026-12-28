## POST /trustees/addTrustee
permission: PROCESS_TRUSTEE
- ILLEGAL_ACTION: The requesting Member has the role `ADMIN`, but isn't an administrator of the Circle (e.g. the Stone Administrator without membership). Or the Member has an invitation which is not accepted yet; such an account has no keys to wrap the Circle's secret to. Or the Member has not chosen their own passphrase yet (`mustChangePassphrase`): the keys of such an account are opened by a passphrase somebody else knows, so nothing of a Circle is wrapped to them.
- IDENTIFICATION_WARNING: The Member doesn't exist, or is already a Trustee of the Circle; or the requesting Member, who hasn't the role `ADMIN`, isn't a Trustee of the Circle.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields). Or the request is made with a Session, not the passphrase of the requester: this act needs the passphrase (`credentialType` `PASSPHRASE`). A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle. |
| `memberId` | yes | The Member to add. |
| `trustLevel` | yes | `READ`, `WRITE` or `ADMIN`. |
| `secret` | no | The new Trustee's secret in the Circle, see `alterTrustee`. |

Requires the trust level `ADMIN` in the Circle. Gives the Member access to the
Circle's key, so they can read (and, with `WRITE` or `ADMIN`, write) its data. That
lasts, so it needs the passphrase of the requester in the request: a Session is not
enough. A Member who may not add Trustees is told so first.

## POST /trustees/alterTrustee
permission: PROCESS_TRUSTEE
- IDENTIFICATION_WARNING: The Member isn't a Trustee of the Circle; or the requesting Member, who hasn't the role `ADMIN`, isn't a Trustee of the Circle.
- AUTHORIZATION_WARNING: A trust level is given, and the requesting Member is neither an administrator of the Circle nor the Stone Administrator (the role `ADMIN` alone is not enough). Or only a secret is given, and the requesting Member is neither the Trustee nor an administrator of the Circle, or has the role `ADMIN` and isn't a Trustee of it.
- ILLEGAL_ACTION: A secret is given with a trust level, and the requesting Member is the Stone Administrator, but isn't an administrator of the Circle; or the Trustee is the last Administrator of the Circle and is given a lower level.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields). Or the request is made with a Session, not the passphrase of the requester: a trust level needs the passphrase (a secret alone does not) (`credentialType` `PASSPHRASE`). A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle. |
| `memberId` | yes | The Trustee's Member ID. |
| `trustLevel` | without `secret` | The new trust level: `READ`, `WRITE` or `ADMIN`. |
| `secret` | without `trustLevel` | The Trustee's secret in the Circle, up to 65536 characters. An empty value removes it. |

The base permission below is that of a request with a `trustLevel`. One with only a `secret` asks for `READ` in the Circle (`FETCH_TRUSTEE`).

Changing the trust level requires the trust level `ADMIN` in the Circle, or being the Stone Administrator, and the passphrase of the requester in the request: a Session is not enough. A secret alone is set with a Session. Lowering an administrator of the Circle to `READ` or `WRITE` deletes the pending invitations into the Circle at once, also those of other administrators; a person who accepts one afterwards gets the account without the Circle, which an Administrator of the Circle then adds the account to.

The secret is text of a client which EDS stores without looking inside, for example
a key of the Circle which a client wrapped for this Member, so that EDS itself can't
read what the clients encrypt with it. With only a `secret`, every Trustee may set
their own, whatever their trust level, and an administrator of the Circle that of
any Trustee. EDS seals it with a key derived from the Circle's key, bound to the
Circle and the Member; it goes with the Trustee. See `fetchTrustees` for who reads it.

## POST /trustees/setSecrets
permission: PROCESS_TRUSTEE
- ILLEGAL_ACTION: The requesting Member has the role `ADMIN`, but isn't an administrator of the Circle (e.g. the Stone Administrator without membership), or the Circle is a room and a `circleKey` is given: a room has no shared value.
- IDENTIFICATION_WARNING: A Member named in `secrets` isn't a Trustee of the Circle; nothing was changed. Or the requesting Member, who hasn't the role `ADMIN`, isn't a Trustee of the Circle.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields), or `secrets` names a Member twice or has an entry without a `secret`. Or the Circle is a chamber and the given `circleKey` is not a shared value of the convention (JSON with `"e2e": 1` and a `"version"` of 1 or more), an empty one included; nothing was changed.
- PRECONDITION_FAILED: `keyVersion` names another version than the Circle's stored key, or a new `circleKey` of a chamber is of a version other than the stored one or the next, or of the stored version with another value; nothing was changed.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle. |
| `secrets` | without `circleKey` | A list of `memberId` and `secret`, see `alterTrustee`: at most 500, each Member once only. Every entry needs a `secret`; an empty one removes it. |
| `circleKey` | without `secrets` | The new shared value of a chamber, up to 32768 characters: JSON of the convention with `"e2e": 1` and a `"version"` of 1 or more. A room has none, so one is refused; omitting it keeps the stored one. |
| `keyVersion` | no | The version of a chamber's key which the request stands on: the `version` of the stored `circleKey`. A chamber is at version 1 from its creation, so a client which has just made one sends 1. If the stored key is at another version, nothing is set, so a client which acts on an old version can't change the key or hand out the old one over a newer one. Without it the request is not compared to a belief of the client. |

Whether or not `keyVersion` is given, a new `circleKey` of a chamber is of the stored version (the same value) or the next, never lower and never two or more higher.

Requires the trust level `ADMIN` in the Circle. Sets the secrets of several Trustees,
and the Circle's external key if given, in one step: either all of it is stored or
nothing. Clients which keep a key of their own in the secrets change it this way,
e.g. after a Trustee was removed, so the Circle is never left with some Trustees on
the old key and some on the new. Trustees not named keep their secret.

## POST /trustees/removeTrustee
permission: FETCH_TRUSTEE
- IDENTIFICATION_WARNING: The Member isn't a Trustee of the Circle; or the requesting Member, who hasn't the role `ADMIN`, isn't a Trustee of the Circle.
- AUTHORIZATION_WARNING: Another Member is removed, and the requesting Member is neither an administrator of the Circle nor the Stone Administrator (the role `ADMIN` alone is not enough).
- ILLEGAL_ACTION: The Member is the last Trustee of the Circle, or its last Administrator (trust level `ADMIN` or above): a Circle always keeps one. Make another Member an administrator first, or delete the Circle (the Stone Administrator can).

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle. |
| `memberId` | yes | The Trustee's Member ID. |

Removes another Member from the Circle, which requires the trust level `ADMIN` in
the Circle (or the Stone Administrator), or removes the requesting Member, i.e.
leaves the Circle, which every Trustee may. The Member loses access to the Circle's
data at once; their open connections of the socket get `LEFT`. The last administrator of
the Circle can not leave; another Trustee is made an administrator first.
Afterwards the Circle Secret is rotated, so what the Member may have kept of it is of
no use (see `rotateCircle`). The pending invitations into the Circle are deleted at once, whoever is removed or leaves, also those of other administrators (the stone does not keep who issued one); a person who accepts one afterwards gets the account without the Circle, which an Administrator of the Circle then adds the account to.

The last Trustee of a Circle can neither leave nor be removed, not even by the Stone
Administrator: nobody could unlock the Circle's data afterwards. The Circle is deleted
instead.

## POST /trustees/fetchTrustees
permission: FETCH_TRUSTEE
- IDENTIFICATION_WARNING: No Trustees match: the Circle doesn't exist, the Member isn't a Trustee of the Circle, or a Member without the role `ADMIN` asks for a Circle they are no Trustee of, or, without a `circleId`, about another Member.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | no | List the Trustees of this Circle (requires `READ` in it, or the role `ADMIN`). |
| `memberId` | no | List this Member's Trustee records. Other Members than the requester: an administrator only. With a `circleId` as well, any Trustee of that Circle. |

With both fields, returns the one Trustee record of that Member in that Circle.
With neither, returns the requester's own Trustee records.

A Trustee's `secret` (see `alterTrustee`) is returned only if `circleId` is given:
with the requester's own record, and with all records if the requester administers
the Circle. Nobody else gets it, also not the Stone Administrator. Without a
`circleId`, `secret` is null in every record, also where there is one: each would cost
the unwrap of a Circle's key, and others decide how many Circles a Member is in. A
client which needs a secret asks for the record of that Circle, and never takes the
null of a list for "there is no secret".
