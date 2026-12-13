Ticket:     R-DEVKEY-2: adding a device to an account without typing the recovery key (Firefox at home, Chrome at the office, Safari on the iPhone)
Why:        A regular person uses EDS on several devices and browsers. Rune keeps the E2E account key per browser, so every new
            browser, and every Safari after a quiet week (R-DEVKEY-1), asks for the 52-letter recovery key. A regular person did not
            keep it, and cannot get it again: Rune cannot show it (non-extractable key). The result is a chamber that is closed on
            the second device, and a person who thinks the account is broken. Owner decision (2026-12-13): such a person must be able
            to bring a second or third device into the account's chambers autonomously, without keeping a 52-character written key.
            Principle (autonomy before prompts): chambers work without prompts by default; a passphrase or recovery-key prompt is an
            opt-in for the security-minded.
Scope:      Rune only unless the owner chooses option B-stone (then also the stone: a contract change, decided BEFORE the 2.0
            freeze). Recommended solution (A, "device card") is Rune only: a new small module, an "Add a device" dialog, a reader of
            the address fragment at start, the unlock path, tests, vectors, documents. Not the model, not the schema, no migration.
Relevance:  feature for normal use (one person, several devices; no hostile Member). It also removes the cause of the largest
            support case of chambers. Not a blocker of the gate; it is a blocker of calling chambers usable by a regular person.
Budget:     recommended A: 30 hours (core) plus 6 hours for the optional code-protected link (S1); no load test (no limit, stream or
            HTTP change); the Node tests and the tsc/i18n build are the gate; one click step with two browser profiles; one manual
            check of the owner with an iPhone camera. B-stone: about 45 hours, one load test. See "Options".
Acceptance (owner, 2026-12-13, request): a person with Firefox at home, Chrome at the office and Safari on an iPhone brings the second
            and the third device into the chambers on their own, without a written 52-character key; chambers work without a prompt
            by default; prompts are an opt-in for the security-minded.

STATUS: design note, L0-L2, written 2026-12-13 from the code and the documents. Nothing of the build was run; one Web Crypto fact was
run in Node (see "What I verified"). Decisions that the owner must take are in the list at the end ("Needs an owner decision").

------------------------------------------------------------------------------------------------------------
What the code and the documents say today (read on this tree, 2026-12-13)
------------------------------------------------------------------------------------------------------------
1. Keys. E2E.md "The Member's keys": an account key of 256 random bits wraps the private key; the result is `Member.vault` on the stone
   (`{"e2e":1,"suite":1,"salt","key"}`, `k = HKDF-SHA-512(account key, salt, "eds-e2e/v1/vault|<memberId>")`, AES-256-GCM, the label is
   the associated data). Room keys are wrapped to the Member's public key (`Trustee.secret`, on the stone). The stone returns the vault
   to its own Member only (`fetchMembers`), and replacing or removing a vault that exists needs the account PASSPHRASE, not a Session
   ("The rules"); the first vault may come with a Session.
2. The device. `e2e/device.ts`: IndexedDB `rune-keys`, store `accounts`, the account key per member id, as `importAccountKey`
   made it: `crypto.subtle.importKey('raw', ..., 'HKDF', false, ['deriveKey'])` (`convention.ts:203`). Non-extractable: `exportKey`
   fails. The private key in memory is also non-extractable (`importPrivateKey`, `extractable false`).
3. What derives from it. `hkdf()` (`convention.ts:39`) calls `deriveKey(..., {AES-GCM 256}, false, ['encrypt','decrypt'])`; the only
   derivation from the account key in the code is the vault key `k`, with the vault's own salt and the label above. The `extractable`
   argument of `deriveKey` is a parameter of the derived key, not of the base key.
4. The promise and what Rune does. E2E.md says the device that has the key "shows it as a link and QR code (`<address>#device=...`)",
   and the Goals say "adding a device ... all work with one client at a time". Rune cannot do it: `deviceLink()` (`convention.ts:186`)
   is called by tests only (`scripts/test-e2e.ts`, `scripts/test-safety.ts`); a `#device=` in the address bar is not read on load
   (`test-safety.ts` pins that the invitation reader leaves it alone); a link works only pasted into the field "Recovery key"
   (`identity.ts:139`, `unlockKeys`). R-DEVKEY-1 states this and leaves "a page which shows or scans a link" as its Q4, to this note.
5. The pieces that exist. `src/qr.ts` (a QR encoder, byte mode, level M, versions 1-40, no library); the invitation link reader
   (`invitation.ts`: takes the fragment out of the address at start with `history.replaceState`, holds it in memory); the notices;
   `keepAccountKey`, `unlockKeys`, `changed('ready')` in `identity.ts`.
6. The stone's relay. `SocketHub` SIGNAL (`MAX_SIGNAL_LENGTH` 32768 characters; budget per connection 256 KiB burst, 32 KiB/s;
   not stored). A signal needs a joined Circle, and a feature that is `ON` in THAT Circle and declares `signals` (FEATURES.md,
   "Presence, and signals to one Member"); `to` may name the sender's own ID, to reach the sender's other devices. A feature that is
   not ON refuses signals. In a chamber Rune seals every signal with the room key (`e2e/signals.ts` `openSignal` refuses a plain
   one), which a device that is still locked cannot do. Features are declared by the Stone Administrator (a JSON declaration,
   FEATURES.md "Declarations") and switched on per room by a room Administrator; nothing is ON by default for a person who has no room.
7. Member settings (`updateMember` `settings`) are written with a Session, sealed by the stone, returned to the Member only; Rune
   writes the whole object (`account-settings.ts`, `collect()` builds it from the known names).

## Requirement (L1)

- Must hold:
  (a) a person who has a device with the keys can add another device of their own without typing or keeping the 52-letter key,
      and without a second person;
  (b) the account key never reaches the stone, in any form the stone can use; the stone sees only what it sees today plus ciphertext
      it cannot open (E2E.md invariant: the operator sees only ciphertext);
  (c) the default has no prompt for a passphrase or a recovery key: chambers work after the person has logged in, on every device
      that was joined once;
  (d) the written recovery key stays what it is: the last way back, never required;
  (e) the three devices of the story work: Firefox and Chrome on a computer, Safari on an iPhone (and the same on Android).
- Must stay: the vault format and the room key formats (no change of version 1, no migration; E2E.md "Why the backend needs no later
  change"); no new field in the model; no change of the Member's public key; Tolk can follow the same text format (T9).
- Not in this ticket: removing one device from the account (no option below can do it except C; the honest answer today is "make new
  keys", see Risks); Safari's seven-day rule (R-DEVKEY-1); a post-quantum suite (PQC-1).
- Tolerated: a person must be logged in on the new device (the passphrase of the account is asked there as always; it is the login,
  not a chamber prompt); a person may have to do one step on the old device.

## Web Crypto facts the options stand on

- F1. A non-extractable key cannot be exported (`exportKey` fails) and cannot be wrapped (`wrapKey` needs `extractable`): the account
  key as stored cannot be handed to another device. (Run in Node 22: `exportKey` on the HKDF key throws `NotSupportedError`.)
- F2. A key DERIVED from it with `extractable true` can be exported. `deriveKey(HKDF, accountKey, AES-GCM 256, true, ...)` gives a key
  whose raw 32 bytes `exportKey('raw')` returns, although the base key stays unreadable. Run in Node 22: exported 32 bytes; imported
  into another key object it opened data sealed by the first one. Browsers implement the same specification; I did not run Firefox,
  Chrome or Safari (see "What I could not verify").
- F3. So a device which has the account key can hand over exactly the vault key `k` of the CURRENT vault (the salt is in the vault, the
  label is fixed), and `k` opens the vault and nothing else: it is not the account key, it cannot derive another label. The new
  device opens the vault with `k`, gets the private key, and stores `k` (as a non-extractable AES-GCM key) instead of the account key.
- F4. What an attacker with script execution in Rune gets, with or without this ticket. Script in the page has the Session (it is in
  memory), can read the vault from the stone, knows its salt and label, and so can derive `k` as extractable today and send it out;
  `k` plus the vault gives the private key and every room key. The non-extractable flag therefore protects the account key and the
  private key as OBJECTS (no copy of the key leaves by accident, a stolen browser profile file holds a key that cannot be read out of
  IndexedDB by another program), not against code of Rune that runs. And the code of Rune comes from the stone: a stone that lies
  serves a Rune which does all of this (SECURITY.md, chambers table: a written limit, owner 2026-12-13). Showing `k` in a dialog adds
  no capability for that attacker; it adds a thing the person may copy to a bad place (see Risks).

## Options (the five of the request)

Common cost items: C-doc = documents (E2E.md, RUNE.md, SECURITY.md, FEATURES.md only for B), C-vec = vectors in `vectors/e2e-v1.py`
and `vectors.json`. Tolk impact is for T9 (Tolk will hold chambers in its own encrypted container and has no camera, no QR reader).

### A. The device card: show the vault key `k` as a link and QR code on a device that has the key (no relay)

Show, on a device in state `ready`, an "Add a device" dialog: the link `<Rune's address>#device=k.<b64u(k)>` as text with "Copy link", and
as a QR code (`qr.ts`). Rune derives `k` as extractable in the dialog (F2) from the stored account key and the vault; it does not
store it anywhere, does not change the key in IndexedDB (stays non-extractable), and drops it when the dialog closes. The new
device reads the fragment at start, removes it from the address, keeps `k` in memory, the person logs in, and Rune opens the vault with
`k` and stores `k` as that device's key. No relay, no stone, no second device online at the same time as the first (the card can be made
at home and used at the office).
  - Steps for the person. At home, in Firefox (has the keys): menu, "Add a device", a card with a QR code and "Copy link".
    iPhone: the camera app scans the QR code, the link opens in the browser the phone uses for links; Rune starts, the person
    logs in as always (passphrase), the chambers open; a notice says "This device has the keys now". Office, Chrome: the person
    copies the link at home and sends it to themselves (a note, a messenger to self, a mail), opens it at the office, logs in, done.
    Nothing typed beyond the login. The card can be made again at any time on any device that has the keys.
  - Security. The link is a bearer secret for the vault key: whoever has the link AND the vault (a login of the account, or a copy of
    the stone's database, which holds the vault as given) gets the private key. The stone sees the link only if the person sends it
    through the stone (they do not: a fragment is never sent to a server). A messenger or mail provider that sees the link plus an
    operator who gives them the vault is a collusion that needs two parties; a person who fears it uses S1 (below). The default link
    has no expiry (nothing can enforce one; the key stays valid until new keys are made).
  - Cost: module `e2e/device-link.ts` 4 h (derive/export, link builder/parser, the `AES-GCM` device key), store and `unlockKeys` for
    a stored vault key 3 h, the reader of the fragment at start and its place in the login flow 4 h, the dialog with the QR code 4 h,
    texts and i18n 2 h, C-vec 2 h, C-doc 3 h, click steps with two profiles 4 h, review round 4 h: about 30 h.
  - E2E.md and vectors. A new row "Device link of a vault key" (`#device=k.` and b64u of `k`); the existing `#device=` + b64u(account
    key) stays valid for Tolk and for people who have the account key. One new vector (see below). No change to the vault format.
  - Stone change: none. Model: none.
  - Tolk (T9): parse both forms of the link from a pasted text; Go has `hkdf`, `aes-gcm`; Tolk can also make a link (keys are in
    memory there, extractable is no issue). No QR is needed in Tolk: copy and paste.
  - Failure modes: the link is not opened in the right browser (iOS opens it in the default browser, which has its own storage: the
    person adds that browser, nothing is lost); the person logs in as another account (the vault does not open with `k`: "This link is
    for another account"); the vault was replaced by new keys since (the vault does not open: "This link is out of date, make a new
    one on a device that has the keys"); the link was cut by a messenger (parse error: "This is not a device link", copy again);
    a Safari clean-up (R-DEVKEY-1) removes `k` on the device: the person makes a card again or uses the written key.

### B. Pairing: the new device shows a short code, the old one approves and sends the key wrapped to the new device

New device (locked, logged in): makes an ephemeral P-384 pair, shows a code (QR or 6 words) that holds its ephemeral public key id.
Old device (ready): the person opens "Add a device", enters or scans the code, sees a short authentication string (SAS), compares it
with the new device, approves; the old device sends `k` (or the account key) wrapped to the ephemeral key through a relay; the new
device unwraps. The stone sees only a public key and ciphertext. The SAS (for example four words from a hash over both ephemeral public
keys and both Session-bound IDs) makes the stone's own key substitution visible when the person compares the two screens.
  - Relay, three ways, each with a cost:
    - B-room: a signal in a joined room with a feature `ON` (for example `calls`). Needs a room with that feature ON, which a person
      with no such room, or only chambers (where Rune seals every signal with a room key the locked device does not have), does not
      have; and an Administrator's action. Not usable by default: rejected.
    - B-settings (no stone change): the new device writes a request into the Member's `settings`, the old device reads it by polling
      `fetchMembers`, the old device writes the answer into `settings`, the new device polls. Possible with the existing API (item 7),
      but both devices replace the whole settings object (a normal settings write by Rune would erase the request: `collect()` knows
      only its names), the answer arrives by polling (seconds, the stone's rate limits and load), and it puts a protocol into a field
      meant for preferences. Estimate 28 to 34 h; I did not try it; I would not choose it.
    - B-stone (a stone change): an own-Member relay that needs no Circle and no feature: a SIGNAL frame with `to` = own ID and a
      reserved feature name `pairing`, or a small pair of endpoints. This is a change of the contract (the API, `SocketFrame`, the
      OpenAPI, the FEATURES.md rules for signals) and of the stone's behaviour, so it must be decided BEFORE the 2.0 freeze of schema
      and contract (memory: model freeze at go-live; a change after go-live needs a migration of the contract for all clients). Cost
      about 14 to 18 h on the stone (frame, budget, tests, FitNesse, documents, the 15-minute load gate for a stream change) plus
      about 24 h in Rune (code screen, SAS, wrap, polling-free listening, tests), about 45 h in all.
  - Steps for the person. Computer at home (Firefox, ready) and the iPhone in hand, both open: iPhone shows a code, the person
    types it or the Firefox screen shows a QR and the iPhone's camera does not matter (the code is on the new device, so Firefox must
    read it: type six words); they compare "tiger, lamp, river, ..." on both screens, tap "Yes, the same". Office: the person has to
    bring the old device. The home computer is at home and closed: pairing is not possible (failure mode below).
  - Security: the best of the options on paper: no bearer secret exists outside the two screens; nothing can be copied and reused;
    an online guess has one try. Its weak point is Rune's own: the code of the page that does the pairing comes from the stone, so a
    lying stone can show the person matching words on both devices (the same limit as everything in Rune, F4). The SAS protects
    against a stone that only relays, not against a stone that serves the page.
  - E2E.md and vectors: a new chapter "Pairing", a new suite-tagged format for the wrapped key and the SAS (new vectors, a SAS
    vector); the Goals sentence "adding a device works with one client at a time" would have to be changed, because pairing needs both
    devices at once.
  - Tolk (T9): needs the relay (a WebSocket client is there, Tolk has one) and the same crypto; a person can pair Tolk with a Rune
    that is ready. A SAS compare works by words on both sides. No camera needed.
  - Failure modes: the old device is offline or closed (no pairing: the home Firefox when the person is at the office); the code
    expired (give it 10 minutes, then make a new one); the wrong old device (a device of another account cannot wrap `k`: "This device is
    not logged in as the same account"); the SAS differs (the person cancels); the relay budget drops a signal silently (retry).

### C. A key list in the vault: each device its own key pair, the vault sealed for each device key

Each device makes its own P-384 pair and publishes the public key; an approved device is added by the old one without any code, the new
device waits until an old device approves; the vault holds the account material sealed for each device key (or the room keys are
wrapped per device).
  - Steps: new device: login, "Waiting for approval"; later on any old device: a notice "A new device wants to join: Chrome, Office?",
    the person compares fingerprints, approves; the new device then opens. The old device is not needed at the same time.
  - Security: the only option that can REMOVE one device (the vault is sealed anew without it, which also needs the keys rotated); needs a
    first trust step of the new device (a fingerprint compare), and a stone that serves a different device key would be accepted by
    an approving person who does not compare. Writing the vault needs the passphrase (E2E.md "The rules": replacing a vault needs the
    passphrase, not a Session), so every approval asks the passphrase on the old device. That is a prompt, but one that only the person
    who adds a device meets, not every chamber (this differs from the rejected list of chambers in the vault).
  - Cost: a new vault format (version 2 of the fields; the stone accepts it, it is text), room keys wrapped per device key or an
    account-level key pair kept in the vault, a change of repair and of `Trustee.secret` handling in Rune and Tolk, a protocol for the
    request ("a device wants to join" must be stored somewhere the old device can read: the same relay problem as B, or the Member's
    `publicKey` field "can hold several"), new vectors, a review round: 60 to 80 h, high risk of findings (E2E.md formats are the thing
    every Member's client reads).
  - Stone change: none by E2E.md's table ("A key per device instead of per Member: nothing"), but the request channel is again B's
    relay problem unless the request travels in a field the stone already stores (a second `publicKey` value).
  - Tolk: T9 must implement the same list; no QR; fingerprint compare by words.
  - Failure modes: old device never opened again (the new one waits for ever); a person approves the wrong device; the passphrase is
    forgotten (no approval).
  - Verdict: the right place to go for revocation, and a natural thing to do together with the post-quantum suite (PQC-1), which needs
    new formats anyway. Not for 2.0.

### D. A passphrase-derived account key as an opt-in

The person chooses an extra "chamber passphrase" (or Rune makes six random words, about 77 bits); `account key = KDF(passphrase)` or a
second wrap of the account key under `PBKDF2-SHA-512(passphrase, salt)` stored beside the vault wrap inside the vault JSON (readers
pass over unknown fields, so no change of version). A new device: login, type the passphrase once, done; no old device, no QR.
  - Steps for the story: Firefox, Chrome and iPhone each ask the passphrase once; nothing carried between devices.
  - Security: the weakest against the threat the project exists for: whoever has a copy of the database has the vault and tries
    passphrases offline (PBKDF2 only, no Argon2 in Web Crypto). Strong only with a generated passphrase of at least six words, which a
    person then has to remember or keep, the very thing this ticket tries to spare them. E2E.md lists it as "not offered in version 1".
    As an opt-in with a generated passphrase and a warning it is acceptable; as the default it is not.
  - Cost: 14 to 18 h (Rune only; one vault replace which needs the account passphrase, once, at the moment of opting in; vectors,
    texts, the dialog; the choice must be made when the keys are made or later). No stone change.
  - Tolk: the same KDF, simple, no camera: the easiest of all for Tolk, which is why it is a good 2.1 candidate for T9.
  - Failure modes: the passphrase is forgotten (the recovery key and cards still work); a weak self-chosen passphrase (Rune only offers
    generated words).

### E. Nothing but a better recovery-key flow

At the moment of making keys: "Download as a file", "Print", "Copy" and a hint for a password manager; the 52 letters grouped in
fours as today; a confirm step. Showing the key again is impossible (F1), and a device that has only the HKDF account key cannot
make it again.
  - Steps: Firefox, Chrome and iPhone each type the 52 letters (from a password manager: paste), once.
  - Security: unchanged: the strongest and the simplest; the key is the person's alone.
  - Cost: 6 to 8 h (a file download, a print style, a confirm step, texts). No stone, no E2E.md change except one line.
  - Tolk: nothing.
  - Failure modes: the person does not keep it (the problem of the ticket), the file is on one device only.
  - Verdict: not enough alone (the owner decided against a requirement to keep a key), but a small and good complement: 2.1, or
    commit 6 of A if the owner wants it now (Q6).

### Comparison

| | steps (story) | stone change | needs old device online | hours | security | Tolk |
|---|---|---|---|---|---|---|
| A device card (recommended) | scan or paste a link, log in | none | no | 30 (+6 for S1) | bearer link to the vault key, collusion needed | paste |
| B pairing, B-stone | code on new, approve on old, compare words | YES (contract) | yes, both at once | 45 | best | needs relay |
| B pairing, B-settings | same | none | yes | 28 to 34 | best, but a hack | needs relay |
| C key list | wait for approval | none (request channel as B) | no, later | 60 to 80 | allows revocation | big |
| D passphrase (opt-in) | type passphrase on each device | none | no | 14 to 18 | weakest against a database copy | easy |
| E better recovery flow | type 52 letters on each device | none | no | 6 to 8 | strongest | none |

## Recommendation for 2.0

ONE: **A, the device card**, as defined above, with the stricter modes S1 and S2 as opt-ins.

Why A: it is the thing E2E.md already promises (a link and a QR code shown by a device that has the key, "one client at a time"), it
needs no stone change and so does not touch the 2.0 freeze, it fits the story without both devices at once (home Firefox, office Chrome,
iPhone camera), it keeps the written recovery key as the last resort without ever requiring it, and its security cost is stated: a
bearer link for the vault key, no worse than what script in Rune can do today (F4).

Deferred, with reasons:
- B (pairing): better security, but it needs the stone change (a decision before the freeze) and both devices at once, which breaks the
  goal "one client at a time" in E2E.md. Revisit with 2.1 if the owner wants a pairing without any bearer secret; if the owner wants the
  option to exist after go-live, the relay change must be decided now (Q1).
- C (key list): revocation, new formats; do it with PQC-1.
- D (passphrase): 2.1, opt-in with generated words; the vault format is already open for the extra wrap.
- E (recovery-key flow): small, 2.1 or as the last commit (Q6).

### The stricter, opt-in modes (for the security-minded)

- S1, "Protect the link with a code" (optional, 6 h): in the "Add a device" dialog a switch; Rune makes a random code of 10 Base32
  characters (50 bits) shown beside the card, and the link carries `k` wrapped under `PBKDF2-SHA-512(code, salt, 600000)` and
  AES-256-GCM (`#device=p.<b64u(salt)>.<b64u(sealed k)>`, label `eds-e2e/v1/device-link`). The person sends the link by any channel
  and tells the code by another (the new device asks the code after the login). A copy of the link alone does not open the vault; with
  the vault and 2^50 PBKDF2 tries (an hour per 2^20 on a good GPU, so years) the guess is not cheap, and the code is single-use in the
  person's mind only (nothing can enforce it). Default off.
- S2, "Do not keep the keys on this device" (3 h, part of the core): in the unlock dialog and on the device card a switch, default
  ON ("keep"), which when OFF holds `k` in the page's memory only, never in IndexedDB: the person is asked at every start of Rune on that
  device (a public computer, a shared tablet). This is the opt-in prompt of the principle.
- Not offered: "no device links at all" is not a switch that can mean anything, because a link is a view of a key that the owner of
  the account can see anyway; the honest stricter step is S2 and the recovery key on paper.
- Later: D (passphrase words) and C (revocation).

## Solution (L2) for A

Rune only; no stone, no model, no contract change.

1. `src/e2e/device-link.ts` (pure, Node-testable, no DOM): 
   - `vaultKeyBytes(accountKey: CryptoKey | VaultKey, vault: string, memberId: string): Promise<Uint8Array>`: reads the vault's salt,
     derives `k` as AES-GCM 256 with `extractable true`, `exportKey('raw')`, returns 32 bytes; the CALLER zeroes it after use.
   - `vaultKeyLink(address: string, k: Uint8Array): string` giving `<address>#device=k.<b64u(k)>`; `parseVaultKeyLink(hash): Uint8Array | null`
     for `#device=k.<43 characters>`; the old form `#device=<43 characters>` stays with `parseDeviceLink`, so the two never
     collide ('.' is no Base64url character; a 32-byte check for both).
   - `importVaultKey(k): Promise<CryptoKey>`: `importKey('raw', k, 'AES-GCM', false, ['encrypt','decrypt'])`.
   - S1: `sealDeviceLink(k, code)`, `openDeviceLink(text, code)`.
2. `convention.ts` `openVault(vault, key, memberId)`: when `key.algorithm.name === 'AES-GCM'` it opens the vault with that key as it is (it
   IS `k`), otherwise as today (`hkdf`). No change of any output; the same label is the associated data.
3. `device.ts`: `keepAccountKey` stores what it is given (a CryptoKey of either kind; it already does); `accountKey(memberId)` returns it. A
   new exported helper `keyKind(key)` ('account' | 'vault') for the UI. No new database version.
4. `identity.ts`: `unlockKeys(typed)` accepts, in order: the form `#device=k.…` (opens the vault with `k`, keeps the AES key), the form
   `#device=…`, the recovery key; the error "This link is for another account or out of date." when the vault does not open with `k`.
   A new `unlockWithVaultKey(k)` for the fragment reader. State `ready` follows as today (`changed('ready')`).
   `requestPersistence` of R-DEVKEY-1 is called after the key is kept (same hook).
5. The reader of the fragment at start (`device-fragment.ts`, next to `invitation.ts`): if the address has `#device=`, read it, replace the
   address with the plain one (`history.replaceState`), keep `k` in memory (a variable, not storage, not logged), and after the login
   (state `locked`) call `unlockWithVaultKey`. No prompt on the way: the person logs in as always and the chambers are open. If the
   person is already logged in on that page, unlock at once. A bad link gives one notice with the plain reason. The invitation reader keeps
   leaving `#device=` alone and the new reader leaves `#invite=` alone (a test pins both).
6. The dialog "Add a device" (`device-dialog.ts`, an item in the account menu next to "Keys for chambers", shown in state `ready` only):
   the link as read-only text, "Copy link", the QR code (`qr.ts`; the link is about 110 characters, versions 6 to 7), a text which
   says what this is ("Anyone who has this link and your account's login can open your chambers. Send it only to yourself; the stone never
   sees it."), and a button "Hide" (the dialog also clears the shown values after 120 seconds). S1's switch and the code field live here
   when S1 is built. `k` is derived when the dialog opens and dropped (zero-filled) when it closes; not stored, not logged.
7. S2: a checkbox "Keep the keys on this device" (default on) in the keys dialog and the fragment flow; off: `keepAccountKey` is not
   called, the key lives in a module variable until the page closes.
8. Texts (all `t('literal')`, `de.json` has them, `check-i18n.mjs` enforces it): the menu item, the dialog, the notices ("This device has the
   keys now."), errors. German is written in the real file with umlauts. No claim of "safe" or "secure".
9. Documents in the same commits: E2E.md ("The Member's keys": the device-link bullet says what Rune does, the new row in the formats
   table, the new vector; Goals unchanged); RUNE.md (the dialog, the reader, S2); SECURITY.md (the chambers table: one line, "a device link
   is a bearer secret for the vault key; script in Rune could derive it before"); R-DEVKEY-1's Q4 closed by reference to this ticket;
   FEATURES.md not touched (no feature).

## Acceptance criteria (numbered, testable)

1. `vaultKeyBytes` for the account key and vault of the shared vector file gives the `k` of the vector below (Node test); the key
   stored on the device stays non-extractable (`stored.extractable === false`) after the call, and `exportKey` on it still fails.
2. `vaultKeyLink` and `parseVaultKeyLink` round-trip; `parseVaultKeyLink` and `parseDeviceLink` each reject the other's form, a form with a
   wrong length, an empty value and `#invite=...`; the vector link is reproduced.
3. `openVault` with `importVaultKey(k)` returns the same scalar as with the account key, and refuses (`E2EError`) a `k` of another vault, a
   changed salt and a damaged vault; it does not accept an HKDF key whose label differs.
4. Click, two profiles, one account with keys on the first: profile 1 "Add a device" shows the link and a QR code of exactly that link
   (the QR is decoded in the test with an independent reader or compared with the matrix of `qr.ts`); profile 2 opens the link, logs in,
   and the chamber's messages are readable without any key prompt; the address no longer holds the fragment (`location.hash === ''`)
   and `history` has no entry with it after the replace; the IndexedDB of profile 2 holds a non-extractable AES-GCM key and no
   account key.
5. Click: a link of another account (profile 3 with other keys) gives "This link is for another account or out of date" and the
   chambers stay locked; a link made before new keys were made gives the same notice; the person can still type the recovery key.
6. Click: a person who is already logged in and opens a link in the same browser gets the keys without a second login; a person who
   closes the page before logging in loses nothing and nothing remains in storage (the fragment value is not in `localStorage`,
   `sessionStorage`, IndexedDB, or the history).
7. The recovery key, the pasted old-form link and the existing steps of the "second device" test stay green.
8. S2: with "Keep" off, after a reload the device asks for the keys again; with it on, it does not. (Click.)
9. S1 (if built): `sealDeviceLink`/`openDeviceLink` reproduce the vector; a wrong code fails; the link alone opens nothing;
   the code field appears only when the switch is on; the dialog never shows code and link in one line of text that a copy takes together.
10. No inline style and no `innerHTML` added; `check-i18n.mjs` and `tsc --noEmit` pass; the Node scripts of the suite (E2E, safety) pass;
    the vectors file is reproduced by `vectors/e2e-v1.py` byte for byte.
11. The stone's database, logs and the network traffic of the click test never contain `k`, the link, or the code (the test greps the
    HAR or the stone's request log for the vector's `k` and finds nothing); the fragment is never sent (no request URL contains `device=`).
12. The documents of item 9 are changed; a grep of the documents for "shows it as a link" finds a statement that Rune does it, and for
    "Rune shows no link" finds nothing.
13. Manual check of the owner (list, not an acceptance of the build): the iPhone camera scans the QR code on screen and the link opens
    in the browser the phone uses for links; the same with Android Chrome; Safari's "Open in app" prompt does not eat the fragment.

## Test vectors

Computed with Python `cryptography` (HKDF-SHA-512) from the existing vector file `eds-quarkus/src/main/webui/src/e2e/vectors.json`
(member `073dcc8f-ffa6-4cda-8d61-09ba9441e78e`, account key and vault salt of the file):

| value | form |
|---|---|
| account key | `ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8` |
| vault salt | `wMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t8` |
| label | `eds-e2e/v1/vault|073dcc8f-ffa6-4cda-8d61-09ba9441e78e` |
| `k` = HKDF-SHA-512(account key, vault salt, label) to 32 bytes | `Kg-t92-pDC8tWdskxkxW-uzSfhWjsyIesEEgWfPFLAg` |
| link of the vault key (address `https://eds.example/`) | `https://eds.example/#device=k.Kg-t92-pDC8tWdskxkxW-uzSfhWjsyIesEEgWfPFLAg` |
| old-form link, for contrast | `#device=ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8` |

`k` above is computed here and not yet in `vectors.json`; the implementer adds it to `vectors/e2e-v1.py` (key `vaultKey`, `vaultKeyLink`)
and regenerates; the S1 vector (code, salt, nonce, sealed link) is made the same way by the implementer. Negative vectors: the link with
`k.` and 42 characters, with 44 characters, with `+` or `/`, and `#device=k.` empty must all parse to null.

## Risks and what could be wrong with this note

- The link is a bearer secret. A person who posts it in a group chat gives the vault key to everyone there; with the vault (a login or a
  database copy) they then hold the private key and can read every chamber of the person. The dialog says so, hides after 120 seconds,
  and S1 exists; nothing can revoke a link (see next point).
- No revocation: a lost phone that had the key keeps it. Today's answer is the same with the written key: make new keys (a new
  account key, a new pair, Administrators repair the room keys) and every card is out of date. Only C can remove one device. The owner
  may call that acceptable for 2.0 (family, no hostile Member) and say so in SECURITY.md.
- A device that holds `k` instead of the account key cannot make a new vault with the same account key. Nothing in the code does that
  today (a vault is made only with new keys); if a later feature re-wraps the vault (passphrase wrap D, key rotation), cards must be
  re-made. Said in E2E.md.
- Safari's seven-day rule (R-DEVKEY-1) deletes `k` too: a card makes the way back easy again (scan again) but still needs the old
  device or the written key. R-DEVKEY-1's hint stays valid; its text "the recovery key as written down or a device link" now names a
  thing Rune can make.
- iOS opens a scanned link in the default browser; a person who uses Chrome on the iPhone adds that browser separately (each browser
  has its own storage). The fragment survives a redirect only when the page keeps it; the reader runs before any redirect (checked by
  the click test only for Chromium).
- The link in the address bar of the new device is recorded by browser history, sync and address suggestions before the page can
  remove it, like the invitation link (SECURITY.md "An invitation link in the browser"). A link is more valuable than an invitation
  token (it is not single-use). S1 avoids this: with a code the link in the history opens nothing. Without S1 the history of the new device holds the
  working link, which the dialog says; one more reason for S1 for the security-minded.
- A lying stone that serves a changed Rune gets the link when the dialog shows it. This is the written limit for Rune (SECURITY.md).
- B and C are not costed with a prototype; the hour figures are estimates of the work shown, not measured.
- Web Crypto F2 was run in Node 22 only; Safari and Firefox implement the same API and I assume the same result.

## Estimate

A core: 30 hours (`device-link.ts` and vectors 6 h, store/unlock/fragment reader 7 h, dialog and QR 4 h, S2 3 h, texts 2 h, documents 3 h,
click steps 4 h, review 1 round 1 h); S1: 6 hours more. No load test (no limit, stream or HTTP change). One manual check on an iPhone and
on Android (30 minutes). B-stone 45 h plus a load gate; B-settings 28 to 34 h; C 60 to 80 h; D 14 to 18 h; E 6 to 8 h.

## Needs an owner decision

- D1 (Q1). Is a stone change for pairing (B-stone) wanted at all, to be decided BEFORE the 2.0 freeze? Default: NO; build A; B in 2.1 would
  then need a migration of the contract, which is the price of waiting (an additive frame is small, but it is a contract change).
- D2 (Q2). Accepts the owner that Rune shows `k` (the vault key) as an extractable derivation for a moment, and that a device link is a
  bearer secret without revocation? Default: yes, written in SECURITY.md. (No extractable account key is stored: IndexedDB keeps the
  non-extractable key; only a derived key is extractable, in a dialog, for as long as it is open.)
- D3 (Q3). Is S1 (code-protected link) in 2.0? Default: yes as the last commit; droppable with no effect on the rest.
- D4 (Q4). Is S2 ("do not keep the keys on this device") in 2.0? Default: yes (the opt-in prompt of the principle).
- D5 (Q5). Which of D (passphrase words), C (device list with revocation) and B (pairing) does the owner want first for 2.1? Default order:
  D, then C with PQC-1, B only if a stone change is chosen.
- D6 (Q6). Is a "Download recovery key" button (E) part of this ticket? Default: no, 2.1.
- D7 (Q7). The link text goes to Tolk T9 as a pasted text (no QR). Default: yes, T9 reads both forms.

## What I verified and what I could not verify

Verified (read in the tree): `device.ts` (non-extractable HKDF key), `convention.ts` (`importAccountKey`, `hkdf` derives with `false`,
`sealVault`, `openVault`, `deviceLink`, `parseDeviceLink`), `identity.ts` (`unlockKeys` and `createKeys`), the existence of `qr.ts`,
`account-settings.ts`, `calls.ts` and `signals.ts`; E2E.md ("The Member's keys", "Repair", "The rules", "Open decisions", the formats);
FEATURES.md (declarations, signals to one Member); SocketHub (`MAX_SIGNAL_LENGTH` 32768, `SIGNAL_BURST`/`SIGNAL_RATE`, the feature check);
R-DEVKEY-1 (its Q4). Run in Node 22: `exportKey` on a non-extractable HKDF key fails; a derived AES-GCM key with `extractable true` exports
32 bytes and the imported copy decrypts. The test vector `k` was computed in Python (`cryptography`).

Could not verify: any behaviour in Safari, Firefox, Chrome or on an iPhone (no device; `deriveKey` with `extractable true` is the standard
behaviour, not tested there); the iOS camera's handling of the QR code and of the fragment; Android; whether the stone's `settings` can carry
a protocol (B-settings is reasoned, not tried); the hours of B, C, D (estimates); that no other part of Rune assumes that the key in
IndexedDB is an HKDF key (`accountKey()` callers were not all read; the implementer greps for them); the German texts by a native eye; any
build or test of the tree (none run for this note); the policy of messengers for links with fragments.
