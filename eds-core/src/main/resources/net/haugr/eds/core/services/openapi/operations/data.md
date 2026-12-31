## POST /data/addData
permission: PROCESS_DATA
- IDENTIFICATION_WARNING: The name is already used in the folder, ignoring case (also by a request which was just before this one), or `folderId` isn't a folder, or was deleted meanwhile (the answer says "The folder is gone, it was deleted meanwhile."), or the Data Type or the Circle was deleted meanwhile (the answer says "The Data Type was deleted meanwhile." or "The Circle was deleted meanwhile."; in another folder than the root folder, the answer to a deleted Circle is that the folder is gone, as it goes with the Circle; a Data Type which does not exist at the start is INTEGRITY_WARNING, below), or the requesting Member, who hasn't the role `ADMIN`, isn't a Trustee of the Circle.
- CONTENT_TOO_LARGE: `data` is larger than `eds.data.max.inline.size`; use the content upload.
- ILLEGAL_ACTION: The Circle is a chamber and `data` is sent, an empty one too (for a folder it is ignored, as before): content of a chamber is sealed by its client for the ID of its Data Object, which this request makes, so register the Data Object without `data`, then upload its content with `PUT /data/{dataId}/content`. This is answered after the answers for a taken name, a missing folder and a taken Name Key, which come first. Or `folderId` is a folder of another Circle, or the folder of a feature, or `typeName` is `entry` or `thumbnail`: those have endpoints of their own.
- INTEGRITY_WARNING: The Data Type doesn't exist.
- INSUFFICIENT_STORAGE: The content and the amount counted for the new object would exceed `eds.data.max.total.size`, the ceiling for all stored content and objects; an empty file or a folder counts that amount too.
- INTEGRITY_ERROR: The Circle has no root folder (damaged data structure).

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | yes | The Circle to add to. |
| `dataName` | yes | Up to 512 characters once trimmed, and not empty then; unique within the folder, ignoring case (`Report` and `report` are the same name). The trimmed name is stored, with every space inside written as one plain space (so `Screenshot 10.00<narrow no-break space>AM` and the same with a plain space are one name); a tab or a line break inside is refused. A name which starts with a dot (once trimmed) is refused with `VERIFICATION_WARNING`: such names are kept for the stone. |
| `folderId` | no | Folder to add to; default is the Circle's root folder. |
| `typeName` | no | Data Type; default `data`. Use `folder` to create a folder. |
| `nameKey` | no | Name Key, for a client of a chamber: a keyed hash of the name, unique within the folder; see `ProcessDataRequest`. |
| `mediaType` | no | Media type of the content (`type/subtype`), used when serving it from the content download. |
| `data` | no | The content, Base64-encoded, up to `eds.data.max.inline.size` (default 10 MiB). A Data Object may have no content; larger content is sent with `PUT /data/{dataId}/content`. Ignored for a folder. |

Requires the trust level `WRITE` in the Circle. The content is encrypted with the
Circle's key. Returns the new ID in `dataId`.

## POST /data/updateData
permission: PROCESS_DATA
- IDENTIFICATION_WARNING: The Data Object doesn't exist, or the new name is already used in the target folder, ignoring case, or `folderId` is not a folder (it is a Data Object, a thumbnail or an entry): nothing is changed.
- CONTENT_TOO_LARGE: `data` is larger than `eds.data.max.inline.size`; use the content upload.
- INTEGRITY_WARNING: The target folder doesn't exist (or is not in a Circle of the requester: both are answered alike).
- ILLEGAL_ACTION: The Data Object is a thumbnail, an entry of a feature or the folder of a feature, or the target folder is in another Circle, or is the folder of a feature (written by the feature only), or a folder is moved, or the root folder of a Circle is renamed, or `data` is sent for a folder (a folder, the root folder included, has no content). In a chamber, `data` is refused too (content of a chamber is uploaded with `PUT /data/{dataId}/content`, sealed for the ID of the Data Object); the answer for a folder wins. This is answered before the answers for the name, the folder and the Name Key, so a request which has both `data` and a taken name is told about `data`.
- INSUFFICIENT_STORAGE: The new content would exceed `eds.data.max.total.size`; the old content and its thumbnail are given back. New content which doesn't raise the stored total is always taken, also when the total is above the setting.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `dataId` | yes | The Data Object to update. |
| `dataName` | no | New name, up to 512 characters once trimmed, and not empty then; unique within the folder, ignoring case. Every space inside is written as one plain space, as for `addData`. The root folder of a Circle can't be renamed. A name which starts with a dot (once trimmed) is refused with `VERIFICATION_WARNING`: such names are kept for the stone. |
| `folderId` | no | Folder to move it to, within the same Circle; only a folder is a target, never a Data Object, a thumbnail or an entry. Folders can't be moved. |
| `nameKey` | no | Name Key, for a client of a chamber: a keyed hash of the name, unique within the folder (a new `dataName` without one drops the old one); see `ProcessDataRequest`. |
| `mediaType` | no | New media type of the content (`type/subtype`). |
| `data` | no | New content, Base64-encoded, up to `eds.data.max.inline.size`; replaces the old content. Not for a folder. |

Requires the trust level `WRITE` in the Circle.

## POST /data/copyData
permission: PROCESS_DATA
- IDENTIFICATION_WARNING: The Data Object doesn't exist, the requester isn't a Trustee of the target Circle, or the name is already used in the target folder, ignoring case (the answer of `addData`: "Another record with the same name already exists."), or the target Circle or folder, or the Data Type of the object, was deleted meanwhile (the answer says what: "The Circle was deleted meanwhile.", "The folder is gone, it was deleted meanwhile." or "The Data Type was deleted meanwhile."; in another folder than the root folder, a deleted Circle is answered as the folder).
- AUTHORIZATION_WARNING: The requester lacks `WRITE` in the target Circle.
- ILLEGAL_ACTION: The Data Object is a folder, an entry of a feature or a thumbnail, or the target folder is not in the target Circle or is the folder of a feature, or the source or the target Circle is a chamber, the same chamber included (answered after the answers for a missing right, a missing Trustee relationship, a folder, an entry or a thumbnail as the source, and before the name, the folder and the Name Key of the target): a chamber's content is encrypted by its clients for one Circle and one Data Object, so the stone neither copies nor moves it; a client reads it, opens it and stores it anew.
- INSUFFICIENT_STORAGE: The copy (its content and the amount counted for the new object) would exceed `eds.data.max.total.size`.
- INTEGRITY_ERROR: The stored content of the Data Object is damaged, and the Data Object is marked as failed; or it is of a version of the format which this stone does not know, or its reader stopped by a fault of the stone, which both mark nothing. Nothing was copied.
- DATABASE_ERROR: EDS is not ready (e.g. the database is invalid), or a database operation failed, also while the content was read; that marks nothing, and nothing was copied.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `dataId` | yes | The Data Object to copy. |
| `targetCircleId` | yes | The Circle to copy it to. |
| `targetFolderId` | no | Folder in the target Circle; default is its root folder. |
| `dataName` | no | The name of the copy, up to 512 characters once trimmed, and not empty then; default is the name of the Data Object. Every space inside is written as one plain space, as for `addData`. A name which starts with a dot (once trimmed) is refused with `VERIFICATION_WARNING`: such names are kept for the stone. |
| `nameKey` | no | Name Key, for a client of a chamber: a keyed hash of the name, made for the target Circle; see `ProcessDataRequest`. |

Requires `WRITE` in both Circles. A name which is taken in the target folder, ignoring case, refuses the copy, as it refuses an add; to copy into the same folder, give the copy another `dataName`, or copy it into another folder; or rename the original first. The copy is encrypted with the target Circle's
key, re-encrypted chunk by chunk while it is streamed from the source, so large
content is never held in memory. Returns the copy's ID in `dataId`.

## POST /data/moveData
permission: PROCESS_DATA
- IDENTIFICATION_WARNING: The Data Object doesn't exist, the requester isn't a Trustee of the target Circle, or the name is already used in the target folder, ignoring case (the answer of `addData`: "Another record with the same name already exists."), or the target Circle or folder, or the Data Type of the object, was deleted meanwhile (the answer says what: "The Circle was deleted meanwhile.", "The folder is gone, it was deleted meanwhile." or "The Data Type was deleted meanwhile."; in another folder than the root folder, a deleted Circle is answered as the folder).
- AUTHORIZATION_WARNING: The requester lacks `WRITE` in the target Circle.
- ILLEGAL_ACTION: The Data Object is a folder, an entry of a feature or a thumbnail, or the target folder is not in the target Circle or is the folder of a feature, or the source or the target Circle is a chamber, the same chamber included (answered after the answers for a missing right, a missing Trustee relationship, a folder, an entry or a thumbnail as the source, and before the name, the folder and the Name Key of the target): a chamber's content is encrypted by its clients for one Circle and one Data Object, so the stone neither copies nor moves it; a client reads it, opens it and stores it anew.
- INTEGRITY_ERROR: The stored content of the Data Object is damaged, and the Data Object is marked as failed; or it is of a version of the format which this stone does not know, or its reader stopped by a fault of the stone, which both mark nothing. Nothing was moved.
- DATABASE_ERROR: EDS is not ready (e.g. the database is invalid), or a database operation failed, also while the content was read; that marks nothing, and nothing was moved.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `dataId` | yes | The Data Object to move. |
| `targetCircleId` | yes | The Circle to move it to. |
| `targetFolderId` | no | Folder in the target Circle; default is its root folder. |
| `dataName` | no | The new name of the moved Data Object, up to 512 characters once trimmed, and not empty then; default is the name it has. Every space inside is written as one plain space, as for `addData`. A name which starts with a dot (once trimmed) is refused with `VERIFICATION_WARNING`: such names are kept for the stone. |
| `nameKey` | no | Name Key, for a client of a chamber: a keyed hash of the name, made for the target Circle; see `ProcessDataRequest`. |

Requires `WRITE` in both Circles. Works like a copy followed by a delete, so the
moved Data Object gets a **new ID**, returned in `dataId`. To move within a Circle,
use `updateData` with `folderId`, which keeps the ID; `moveData` into the same Circle
gives a new ID as well, and finds the name of the Data Object taken in its own folder. A move doesn't count against
`eds.data.max.total.size`, as it adds nothing.

## POST /data/deleteData
permission: PROCESS_DATA
- IDENTIFICATION_WARNING: The Data Object doesn't exist.
- ILLEGAL_ACTION: It is the root folder of a Circle, the folder of a feature or an entry of a feature.
- INTEGRITY_WARNING: The folder isn't empty.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `dataId` | yes | The Data Object or folder to delete. |

Requires the trust level `WRITE` in the Circle. Folders must be empty first. The root folder of a
Circle, the folder of a feature and an entry of a feature can't be deleted with this operation, and the
answer is `ILLEGAL_ACTION` (405). A thumbnail can.

## POST /data/fetchData
permission: FETCH_DATA
- IDENTIFICATION_WARNING: Nothing was found for the given ID or name, or the requesting Member, who hasn't the role `ADMIN`, isn't a Trustee of the given Circle.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields). Or a `dataName` without a `dataId` matches more than one Data Object or folder which the requester may read (in other Circles, or in other folders); nothing is chosen and nothing is returned. Give the `dataId` of the one wanted, or the `circleId` if the matches are in different Circles.
- INTEGRITY_ERROR: The stored content failed its integrity check; the Data Object is marked as failed.
- CRYPTO_ERROR: The stored content could not be decrypted, as it is damaged; the Data Object is marked as failed. Or it is of a version of the format which this stone does not know, or a key could not be unlocked, or another cryptographic operation failed, which marks nothing.
- CONTENT_TOO_LARGE: The content is larger than `eds.data.max.inline.size`; the response has the metadata, but no `data`. Download it with `GET /data/{dataId}/content`.
- SERVICE_BUSY: The Data Object was changed (renamed, moved to another folder, or given another media type or Name Key) while it was read, at each look (up to six). Or, for content of more than 256 KiB, the stone or the Member has as many answers with such content under way as are allowed (it follows from the heap of the stone), and nothing was loaded. Or, as for every request with a passphrase, the stone is checking as many passphrases as it allows (`eds.auth.concurrent.passphrases`, with a share for each source); or, as for every operation, the source has used its whole share of the memory for request bodies, or the pool of that memory is full, or the request changed the same data as another request at the same moment or waited for a row which another request held for longer than `eds.db.lock.timeout`, or (for a write) the Member has four writes going at once or the writes and the downloads under way have taken the share of the database connections which the stone allows them (`eds.db.pool.size`, less a reserve), or the pool of the database had no free connection for it within the acquisition time of 5 seconds (`eds.db.pool.size`), and nothing was changed. Repeat the request after a second.

**Fields** (one of `circleId`, `dataId` or `dataName` is required):

| Field | Notes |
|---|---|
| `circleId` | List the Circle's root folder. With a `dataName`, the name is looked for in this Circle only. |
| `dataId` | Fetch this Data Object (or list this folder). |
| `dataName` | Fetch the Data Object or folder with this name, if no `dataId` is given. A name is unique only within a folder, so it can repeat in other folders and in other Circles. With a `circleId` as well, only that Circle is searched, its subfolders included; without one, the Circles the requester is a Trustee of. If the name matches more than one object, nothing is chosen: the answer is VERIFICATION_WARNING, and the request is repeated with the `dataId` of the one wanted, or with the `circleId`. The match ignores case, as the uniqueness of names does (`Plan.pdf` finds `plan.pdf`); spaces inside the name are made plain and single first. What belongs to a feature which is switched off, and an entry past its age, is not found and does not count. A name finds what is there now: if the object meant is gone or not visible (deleted, moved, which gives a new ID, not added yet, expired or switched off) and only one other readable object has the name, that one is returned. Only the `dataId` names one object, so use it whenever the name must not depend on what others add. Every Circle has a root folder named `/`, so give the `circleId` with it. In a chamber the stored names are ciphertext, so a name finds nothing meaningful there: use the `dataId`. |
| `pageNumber` | Page of a folder listing; default 1. |
| `pageSize` | 1 to 100, default 100. |
| `includeHidden` | `true` also lists the hidden entries of a folder, whose names start with a dot; default false. |

Requires the trust level `READ` in the Circle. For a folder, returns a page of the
metadata of its content, newest first, with `records` set to the total count. For
any other Data Object, returns its metadata and the decrypted content in `data`.

## PUT /data/{dataId}/content
permission: PROCESS_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- IDENTIFICATION_WARNING: The Data Object doesn't exist or isn't visible to the Member.
- ILLEGAL_ACTION: The Data Object is a folder, an entry of a feature or a thumbnail.
- PRECONDITION_FAILED: `If-Match` doesn't match the ETag of the stored content; it is checked before the body is read, so for a chamber it comes before the answer for a body which does not begin with `EDSE`, and after the one for a known length under 70 bytes. Or `If-None-Match: *` was sent and the Data Object has content already (nothing is stored, the thumbnail stays). Checked under the lock of the upload, after `If-Match` (both headers can never hold at once), before the body is read, with the same order for a chamber as for `If-Match`.
- CONTENT_TOO_LARGE: The content is larger than `eds.stream.max.object.size`. With `Content-Length`, refused before the body is read; without, when the body passes the limit.
- INSUFFICIENT_STORAGE: The content would exceed `eds.data.max.total.size`; the content it replaces and its thumbnail are given back. A replacement which doesn't raise the stored total is always taken, also when the total is above the setting. With `Content-Length`, checked before the body is read; without, while and after it is read.
- SERVICE_BUSY: The Member has as many downloads and uploads at once as `eds.stream.max.downloads.per.member` allows, or the stone as `eds.stream.max.downloads` allows; answered before the body is read, try again shortly. Also while the body arrives, if the place goes to another request: the upload is rolled back (the content it would have replaced stays), try again shortly. Also if another write of the same object or Circle held the upload up: it is rolled back as well, try again shortly.
- VERIFICATION_WARNING: The upload failed and was rolled back, with a fixed text, which does not tell the cause: the body ended early, or it arrived slower than `eds.stream.min.bytes.per.second` on average (after `eds.stream.write.timeout.seconds` at the start). Or `If-None-Match` is not `*` (a list, an ETag, a weak ETag or an empty value); nothing is read or stored. Refused after the answers for the Data Object and for the Member's rights in its Circle (404, 405, 403), so a Member who may not write there is told nothing of the header, and before the one for a chamber's content which is too short. Or, in a chamber, the content is shorter than the shortest content of the convention (70 bytes; a known length is refused before the body is read, an unknown one when the body has ended), or does not begin with its header (the four bytes `EDSE`, refused when they are read); nothing is stored and the previous content stays. A room's content is not looked at.

**Headers:**

| Header | Required | Notes |
|---|---|---|
| `Authorization` | yes | `Bearer <session token>`, the token from `login`, Base64-encoded. Credentials can't be used, the body is the raw content. |
| `Content-Length` | no | Length of the content. Give it whenever it is known: the limits are then checked before the body is read, and the content goes to the database as it arrives. Without it (chunked transfer, e.g. from a pipe) the body is read to its end. |
| `Content-Type` | yes | `application/octet-stream`. The media type for serving is part of the Data Object, not taken from here. |
| `If-Match` | no | Only replace the content if its current ETag matches: one ETag, or several separated by commas in one header line (send one line: with several lines only the first is read); `*` alone for any existing content. A weak ETag (`W/`) never matches. |
| `If-None-Match` | no | Only `*` is read: store the content only if the Data Object has none yet, so that a first save does not replace the first save of another (`412` if there is content). Any other value is `406`: not the list or the weak comparison of RFC 9110, and not "unless this is the current version". Send one header line: with several lines only the first is read, so the others are not honoured. Without it the upload replaces as before; the guarantee holds only against writers which send it. |

Uploads the content of a Data Object as a raw stream, replacing any existing
content. Register the Data Object first with `addData` (without `data`). The content
is encrypted chunk by chunk while it arrives (DATA.md, "Stored content"), so the server doesn't
hold it in memory. Content without `Content-Length` is encrypted the same way; the
content is stored in parts, and EDS writes no temporary file. The upload runs in one transaction with its own timeout
(`eds.stream.transaction.timeout.seconds`): a failed or interrupted upload is rolled
back, and the previous content stays. Requires the trust level `WRITE` in the
Circle. New content removes the thumbnail of the Data Object, as it no longer
matches.

Unlike the JSON operations, this endpoint answers with the HTTP status of the
`returnCode` (e.g. 404, 412, 413), and the JSON body as usual. On success, the
`ETag` header and the `etag` field hold the ETag of the new content.

## GET /data/{dataId}/content
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header and the download token are missing, the session is unknown or has expired, or the download token is invalid, for another Data Object, or has expired.
- IDENTIFICATION_WARNING: The Data Object doesn't exist, isn't visible to the Member, or has no content.
- ILLEGAL_ACTION: The Data Object is a folder.
- RANGE_NOT_SATISFIABLE: The `Range` is outside the content; `Content-Range: bytes */<size>` gives the size.
- INTEGRITY_ERROR: The stored content is damaged, as it is shorter than its header; the Data Object is marked as failed.
- CRYPTO_ERROR: The stored content is damaged, as its header or its length is impossible; the Data Object is marked as failed. Or it is of a version of the format which this stone does not know, or a key could not be unlocked, which marks nothing.
- SERVICE_BUSY: The Member has as many downloads and uploads at once as `eds.stream.max.downloads.per.member` allows, or the stone as `eds.stream.max.downloads` allows; answered before the response starts, try again shortly. Also if the place of the download goes to another request before the first byte of the content is sent. A client which takes the content slower than `eds.stream.min.bytes.per.second` on average (after `eds.stream.write.timeout.seconds` at the start) has its connection ended.

**Headers:**

| Header | Required | Notes |
|---|---|---|
| `Authorization` | yes, or `token` | `Bearer <session token>`, as for the upload. Without it, the query parameter `token` must hold a download token for this Data Object (`POST /data/{dataId}/token`); the header wins if both are given. |
| `Range` | no | One byte range: `bytes=first-last`, `bytes=first-` or `bytes=-suffix`. Multiple ranges, or an invalid one, give the full content. |
| `If-Range` | no | An ETag: serve the `Range` only if the content still has it, otherwise the full content. Stops a player from mixing two uploads. |
| `If-None-Match` | no | Not read by the download (the upload reads it, see above): the content is sent with `Cache-Control: private, no-store`, and the answer is always `200` or `206`, never `304`. |

Downloads the content of a Data Object as a raw stream: `200` with the full
content, or `206 Partial Content` with `Content-Range` for a range. Only the chunks
covering the range are read and decrypted (DATA.md, "Stored content"), and a chunk is never sent
before its authentication tag is verified, so seeking in large media is cheap.
Requires the trust level `READ` in the Circle. Every response has `Accept-Ranges:
bytes`, `Content-Length`, `ETag`, `Cache-Control: private, no-store`,
`X-Content-Type-Options: nosniff`, `Content-Security-Policy: default-src 'none'; ...;
sandbox` (opened directly, the content runs no scripts and has no origin),
`Cross-Origin-Resource-Policy: same-origin` and `Referrer-Policy: no-referrer`.

The content is untrusted. Only the media types `image/jpeg`, `image/png`,
`image/webp`, `video/mp4` and `video/webm` (from the Data Object's `mediaType`, set
with `addData`/`updateData`) are served with their type and `Content-Disposition:
inline`; everything else, SVG and HTML included, is served as
`application/octet-stream` with `Content-Disposition: attachment`. The type is never
taken from the content.

The content is read in one transaction (`REPEATABLE READ` on PostgreSQL), so an
upload which commits during a download doesn't mix two contents. Errors found before
the response starts are answered with their HTTP status and a JSON body. If a chunk
fails its check during the transfer, the connection is aborted and the Data Object is
marked as failed (`sanityStatus`).

## HEAD /data/{dataId}/content
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header and the download token are missing, the session is unknown or has expired, or the download token is invalid or has expired.
- IDENTIFICATION_WARNING: The Data Object doesn't exist, isn't visible to the Member, or has no content.
- ILLEGAL_ACTION: The Data Object is a folder.
- RANGE_NOT_SATISFIABLE: The `Range` is outside the content.
- INTEGRITY_ERROR: The stored content is damaged, as it is shorter than its header; the Data Object is marked as failed.
- CRYPTO_ERROR: The stored content is damaged, as its header or its length is impossible; the Data Object is marked as failed. Or it is of a version of the format which this stone does not know, or a key could not be unlocked, which marks nothing.

**Headers:** as for `GET /data/{dataId}/content`.

The same headers as the download, without the body, e.g. for a player to learn the
size and the ETag.

## POST /data/{dataId}/token
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- IDENTIFICATION_WARNING: The Data Object doesn't exist or isn't visible to the Member, or it has no content.
- ILLEGAL_ACTION: The Data Object is a folder.
- INTEGRITY_ERROR: The stored content is damaged, as it is shorter than its header; the Data Object is marked as failed.
- CRYPTO_ERROR: The stored content is damaged, as its header or its length is impossible; the Data Object is marked as failed. Or it is of a version of the format which this stone does not know, or a key could not be unlocked, which marks nothing.

**Headers:**

| Header | Required | Notes |
|---|---|---|
| `Authorization` | yes | `Bearer <session token>`. |

Creates a download token for the content of one Data Object, for clients which can't
send the `Authorization` header: the `<img>` and `<video>` elements of a browser.
Append it to the content URL, `GET /data/{dataId}/content?token=<token>`; `Range`
requests work as usual, so a player can seek.

The token holds the key of this one content, not the session token and no key of the
Member. It also holds the Member, the session it was made with, the version of the Circle
Secret, the ETag of the content and an expiry, sealed with the MasterKey wrap key
(AES-256-GCM; DATA.md, "The download token") with the ID of the Data Object and the lookup hash of
its session in the AAD. The stone refuses an expired session at once, by the clock. A copy of the
database opens the token until the stone has deleted the session row (an expired row stays until the
hourly cleaning); a copy made after the deletion doesn't hold what opens it. Nothing else is stored, and only the server can open it. It reads only this content, and ends at
`expires` (`eds.download.token.lifetime.minutes`, default 60, at most the end of the
session), when the session ends (logout, a new passphrase), when the Member no longer
reads the Circle, when the content is replaced or re-encrypted (ask for a new token),
or when the MasterKey changes. It is part of a URL, so it can
end up in a browser history or a proxy log; the content responses send
`Referrer-Policy: no-referrer`. Requires the trust level `READ` in the Circle.

## PUT /data/{dataId}/thumbnail
permission: PROCESS_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- IDENTIFICATION_WARNING: The Data Object doesn't exist or isn't visible to the Member.
- ILLEGAL_ACTION: The Data Object is a folder, an entry of a feature or a thumbnail.
- VERIFICATION_WARNING: The image is empty, or its type isn't JPEG, PNG or WebP, or, in a chamber, it is shorter than 70 bytes or does not begin with the header of the convention (`EDSE`): the image of a chamber is sealed by its client. The previous thumbnail stays.
- PRECONDITION_FAILED: Another request stored a thumbnail of the Data Object at the same moment; try again.
- CONTENT_TOO_LARGE: The image is larger than 262144 bytes.
- INSUFFICIENT_STORAGE: The thumbnail (its content and the amount counted for the object) would exceed `eds.data.max.total.size`; the one it replaces is given back, so one which isn't longer is always taken.

**Headers:**

| Header | Required | Notes |
|---|---|---|
| `Authorization` | yes | `Bearer <session token>`. |
| `Content-Type` | yes | `image/jpeg`, `image/png` or `image/webp`; served with this type. |

Stores a thumbnail of the content. The client makes it (the PWA draws an image, or a
frame of a video, on a canvas); the server stores it encrypted with the Circle's key
like any content and never reads it. An existing thumbnail is replaced. Returns the
thumbnail's ID in `dataId`; the Metadata of the Data Object has it as `thumbnailId`,
and the thumbnail is downloaded like any content (`GET /data/{thumbnailId}/content`,
with a download token in a browser). If another request stores a thumbnail of the Data Object
at the same moment, the answer can be `PRECONDITION_FAILED` (412): nothing was stored, send it
again.

A thumbnail is a Data Object of the type `thumbnail`, whose parent is the Data Object
it shows, so listings never show it. Only this endpoint writes it: the data
operations refuse to add, update, move, copy or upload into one, but may delete it.
It goes away with its Data Object, when new content is stored, and when the Data
Object is moved to another Circle; copies don't keep it. Requires the trust level
`WRITE` in the Circle.

## GET /data
same-as: POST /data/fetchData
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields).

Lists the root folder of the Circle given by the query parameter `circleId`, a page at a time (`pageNumber`, `pageSize`). Each entry has the `size` of its content.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /data/{dataId}
permission: FETCH_DATA
- IDENTIFICATION_WARNING: The Data Object doesn't exist, or isn't visible to the Member.

Returns the metadata of the Data Object `dataId`, with the `size` of its content, but never the content itself: download it with `GET /data/{dataId}/content`. The content isn't read, so this is cheap for any size. For a folder, returns a page of its content, as `fetchData`. Requires being a Trustee of the Circle.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## POST /data
same-as: POST /data/addData

Adds a Data Object or a folder. The body has the fields of `addData`; large content is uploaded afterwards with `PUT /data/{dataId}/content`.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /data/{dataId}
same-as: POST /data/updateData

Updates the Data Object `dataId`: name, folder, media type, or (small) content.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## DELETE /data/{dataId}
same-as: POST /data/deleteData

Deletes the Data Object `dataId`. No body.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## POST /data/{dataId}/copy
same-as: POST /data/copyData

Copies the Data Object `dataId`; the body has `targetCircleId` and optionally `targetFolderId`, `dataName` and `nameKey`.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## POST /data/{dataId}/move
same-as: POST /data/moveData

Moves the Data Object `dataId`; the body has `targetCircleId` and optionally `targetFolderId`, `dataName` and `nameKey`.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.
