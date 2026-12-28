## POST /circles/createCircle
permission: PROCESS_CIRCLE
- IDENTIFICATION_WARNING: A Circle with the name already exists, ignoring case, or has a name which looks like it (also one made by a request which was just before this one), or the given `memberId` doesn't exist.
- ILLEGAL_ACTION: The given `memberId` is an account whose invitation is not accepted yet, or whose Member has not chosen their own passphrase yet. Or the Circle is a room (`chamber` false or absent) and a `circleKey` is given: a room has no shared value. Or the Stone Administrator gives a `memberId` of another Member for a chamber: a chamber is made by its first administrator themselves.
- INSUFFICIENT_STORAGE: The Circle, which counts as several objects, would bring the stored content and objects above `eds.data.max.total.size`, the ceiling for all stored content and objects.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields). Or the Circle is a chamber (`chamber` true) and `circleKey` is missing, or is not the shared value of version 1 of the convention (JSON with `"e2e": 1` and `"version": 1`).

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleName` | yes | Up to 75 characters after trimming and Unicode normalisation to NFC, unique, ignoring case in the full lower-case form (`Family` and `family`, `STRASSE` and `straße` are the same name), and unique by what it looks like (a Cyrillic `а` for the Latin `a`, a `1` for an `l`: see `newAccountName` of `createMember`); by the rule of every name (see Conventions in the overview) and, as the name tells one Circle from another, with no space but the plain space, never two in a row, never first or last (a no-break space is refused). |
| `memberId` | no | Stone Administrator only: the Member who becomes the Circle's first administrator; the Stone Administrator is then no Trustee of it. Ignored, without a word, if anybody else gives it: the Circle is then the requester's own. |
| `chamber` | no | `true` makes the Circle a chamber (end-to-end encrypted), `false` or absent a room. The kind is chosen here and never changes. A client which does not send it makes rooms. |
| `circleKey` | for a chamber | The shared value of version 1 of the convention (JSON, up to 32768 characters). A room takes none. |
| `secret` | no | The secret of the Circle's first administrator in it, see `alterTrustee`. For a chamber it follows in `setSecrets` (`keyVersion` 1) when the key cannot be wrapped before the Circle exists. |

Any Member may create a Circle. The creator becomes its first administrator
(trust level `ADMIN`), unless the Stone Administrator names another Member in
`memberId` (not for a chamber). Returns the new Circle's ID in `circleId`. Whether the
Circle is a room or a chamber is the stone's own answer afterwards (`chamber` of the
Circle), kept for the life of the Circle; the stone does not check that what a
chamber holds is encrypted.

## POST /circles/updateCircle
permission: PROCESS_CIRCLE
- AUTHORIZATION_WARNING: The requesting Member is neither an administrator of the Circle nor the Stone Administrator (the role `ADMIN` alone is not enough).
- IDENTIFICATION_WARNING: The Circle doesn't exist, or the requesting Member isn't a Trustee of it (answered alike; an account with the role `ADMIN` is told AUTHORIZATION_WARNING instead); or the new name is already used by another Circle, ignoring case, or looks like the name of another Circle (a change of the case of the Circle's own name is allowed).
- ILLEGAL_ACTION: A `circleKey` is given (a room has no shared value, and that of a chamber is changed with the secrets, see `setSecrets`), or `chamber` is given and is not the kind the Circle has: the kind never changes.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle to update. |
| `circleName` | no | New name, up to 75 characters, unique, ignoring case. |
| `chamber` | no | Omitted, or the kind the Circle has (an unchanged copy of the Circle is accepted); any other value is refused. |
| `circleKey` | no | Not accepted: any value is refused. The shared value of a chamber is changed with `setSecrets`. |
| `avatar` | no | The Circle's avatar, the ID of a picture the clients know. An empty value removes it, omitting it keeps it. |

## POST /circles/deleteCircle
permission: PROCESS_CIRCLE
- AUTHORIZATION_WARNING: The requesting Member is neither an administrator of the Circle nor the Stone Administrator (the role `ADMIN` alone is not enough).
- IDENTIFICATION_WARNING: The Circle doesn't exist, or the requesting Member isn't a Trustee of it (answered alike; an account with the role `ADMIN` is told AUTHORIZATION_WARNING instead).
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields). Or the request is made with a Session, not the passphrase of the requester: this act needs the passphrase (`credentialType` `PASSPHRASE`). A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle to delete. |

Deletes the Circle with its keys, Trustees and all its Data Objects. This can't be
undone, so it needs the passphrase of the requester in the request: a Session is not
enough. A Member who may not delete the Circle is told so first.

## POST /circles/rotateCircle
permission: PROCESS_CIRCLE
- AUTHORIZATION_WARNING: The requesting Member is neither an administrator of the Circle nor the Stone Administrator (the role `ADMIN` alone is not enough).
- IDENTIFICATION_WARNING: The Circle doesn't exist, or the requesting Member isn't a Trustee of it (answered alike; an account with the role `ADMIN` is told AUTHORIZATION_WARNING instead).

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle whose Circle Secret is rotated. |

Has the Circle Secret rotated now, unless that is not needed: the rotation is set due
(`rotationDue` of the Circle) and starts in the background. The Circle gets a new
secret, wrapped for every Trustee, and its Data Objects are re-encrypted with it, one
by one; meanwhile everything can be read and written as usual, and the Circle's
`rotation` tells the progress. The stone can't read a Circle Secret by itself: with the
request of a Circle administrator the rotation starts at once, with that of the Stone
Administrator, who needn't be a Trustee, at the next request of a Trustee which reads
the Circle's secret. Pending invitations into the Circle are deleted, as they are
sealed with the old secret. The rotation is also due by itself: when a Trustee leaves
or is removed, and `eds.circle.secret.rotation.days` after the last one.
The request does nothing, and the answer (return code `SUCCESS`) says so, in four cases:
the rotation of the Circle is under way and has not ended (the answer tells the number of
Data Objects left on the previous secret and of those which failed their check, both counted when the
request came; an object which failed its check stays there until it is deleted, replaced or read sound again,
and keeps the rotation from ending), a rotation has started while the request waited, the Circle is due already, or its Circle Secret was made less than 10 minutes
ago (`secretRotated`). The Stone Administrator is no exception. Nothing is kept for later and
no secret is handed over: a rotation which is due, or one stopped under way, goes on at the
next request of a Trustee which reads the Circle's secret, and a rotation which a Trustee's
leaving or the period makes due is not held back by this. A rotation which is stuck is
tried again at most once an hour.

## POST /circles/fetchCircles
permission: FETCH_CIRCLE
- IDENTIFICATION_WARNING: With `circleId`: the Circle doesn't exist, or the requesting Member may not see it.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | no | One Circle: the answer is that Circle only, with its shared value for a Trustee. |

Returns all Circles to every administrator. Members get only the Circles they
are a Trustee of, unless `eds.show.all.circles` is true (default false), which shows
every Circle's name to every Member. Every Circle tells whether it is a chamber (`chamber`, always present),
to everybody who sees it. A list carries no shared value (`circleKey` is null), so it costs no unwrap per chamber;
the shared value of a chamber is returned with `circleId` in the request, to a Trustee of that Circle only.
With `circleId` the answer is that one Circle, or IDENTIFICATION_WARNING if it does not exist
or the requester may not see it. Each Circle tells when its Circle Secret was made
(`secretRotated`), when it is to be rotated next (`rotationDue`), and the rotation under
way (`rotation`), see `rotateCircle`.

## GET /circles
same-as: POST /circles/fetchCircles

Lists the Circles. A list carries no shared value (`circleKey` is null).

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /circles/{circleId}
same-as: POST /circles/fetchCircles
- IDENTIFICATION_WARNING: The Circle doesn't exist, or the requesting Member may not see it.

Returns the Circle `circleId`, with its shared value (`circleKey`) if the requester is a Trustee of a chamber; `GET /circles` carries none.
`circleId` is checked like every id: a malformed one is VERIFICATION_WARNING;
an upper-case one is read as lower-case.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## POST /circles
same-as: POST /circles/createCircle

Creates a Circle. The body has the fields of `createCircle`.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /circles/{circleId}
same-as: POST /circles/updateCircle

Updates the Circle `circleId`; the body has `circleName` and/or `avatar` (`chamber` only as the kind the Circle has; `circleKey` is refused).

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /circles/{circleId}/rotation
same-as: POST /circles/rotateCircle

Asks to have the Circle Secret of the Circle `circleId` rotated now (see `rotateCircle` for when nothing is done). No body.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /circles/{circleId}/trustees
same-as: POST /trustees/fetchTrustees

Lists the Trustees of the Circle `circleId`.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /circles/{circleId}/trustees/{memberId}
permission: FETCH_TRUSTEE
- IDENTIFICATION_WARNING: The Member isn't a Trustee of the Circle; or the requesting Member, who hasn't the role `ADMIN`, isn't a Trustee of the Circle.
- AUTHORIZATION_WARNING: The requesting Member sets the secret of another Trustee and isn't an administrator of the Circle, or has the role `ADMIN` and isn't a Trustee of the Circle.
- VERIFICATION_WARNING: The request is invalid (the `secret` is missing or too long, or an ID is invalid; `returnMessage` lists the fields). Or it has a `trustLevel`, which needs the passphrase of the requester: use `alterTrustee`.

Sets the secret of the Trustee `memberId`; the body has the `secret`, and an empty one removes it. Every Trustee sets their own, whatever their trust level, and an administrator of the Circle that of any Trustee. The rules of the secret are those of `POST /trustees/alterTrustee`. A `trustLevel` needs the passphrase of the requester, which the resource API can't carry: it is refused with 406.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /circles/{circleId}/secrets
same-as: POST /trustees/setSecrets

Sets the secrets of several Trustees of the Circle `circleId`, all or none; the body has `secrets` and, for a chamber, `circleKey`.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## DELETE /circles/{circleId}/trustees/{memberId}
same-as: POST /trustees/removeTrustee

Removes the Trustee `memberId` from the Circle `circleId`. No body.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.
