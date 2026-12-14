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
Budget:     decided A (owner, 2026-12-13, build goes ahead): about 67 hours (restated after R2 round 4; was 61 after round 3; core, S1, S2 and the review rounds); no load test (no limit, stream or
            HTTP change); the Node tests and the tsc/i18n build are the gate; click steps with fresh browser profiles; one manual
            check of the owner with an iPhone camera. B-stone: about 45 hours, one load test. See "Options".
Acceptance (owner, 2026-12-13, request): a person with Firefox at home, Chrome at the office and Safari on an iPhone brings the second
            and the third device into the chambers on their own, without a written 52-character key; chambers work without a prompt
            by default; prompts are an opt-in for the security-minded.

STATUS: design note, L0-L2, written 2026-12-13 from the code and the documents; revised after R2 rounds 1, 2 and 3 (see "R2 round 1", "R2 round 2", "R2 round 3"). Owner decisions
2026-12-13: D2, D3, D8 and D9 accepted, and the build of the device card (55 h then, 61 h after round 3) goes ahead. D1 and D4-D7 stay on their recommended defaults; none blocks the build.
Nothing of the build was run; the Web Crypto facts were run in Node (see "What I verified").
ORDER: R-DEVKEY-1 (hint, persistent storage, locked-state text) is implemented first. R-DEVKEY-2 builds on its `src/device-storage.ts` (iOS Safari and
home-screen detection, the hint state, `requestPersistence`; R-DEVKEY-1 solution item 1, which asks for persistence right after `keepAccountKey` has
stored a key). So `unlockWithVaultKey` and the S2 off-path use the same call and the same hint state; the locked-state text is R-DEVKEY-1's and this ticket
only appends one sentence (item 8). R-DEVKEY-1 EXISTS and is in progress: worktree `.claude/worktrees/agent-a29877878408f407a` (HEAD `08eeac49`, `src/device-storage.ts`, `src/device-wiring.ts`, edits of `app.ts`, `keys-dialog.ts`, `notices.ts`, and uncommitted edits of E2E.md, RUNE.md, SECURITY.md and `scripts/click/click.ts`; checked 2026-12-13); it is not merged. This ticket's code and document edits are applied on top of it (item 8).

DECIDED 2026-12-13: D2, D3, D8, D9. STILL TO RULE: D1, D4-D7, each on its recommended default, none blocking the build (details in "Needs an owner decision"):
  D1 stone change for pairing (B-stone): default NO.
  D4 S2 (do not keep the keys on this device): default YES.
  D5 order for 2.1 (offline pairing F, passphrase words D, device list C with PQC-1): default F, D, C.
  D6 "download recovery key" (E) in this ticket: default NO.
  D7 Tolk T9 reads `k1.`, the old form and the `p1.` form, pasted: default YES.

DECIDED (owner, 2026-12-13):
  D2 a card is a bearer secret for the vault key, with no revocation and no expiry; written in SECURITY.md. Rejected: expiry, one-time cards (nothing can enforce them).
  D3 S1 (the message sealed under a code) ships in 2.0; follows from D9. Rejected: S1 in 2.1, a plain copyable link.
  D8 a device that received a card can make a card, so it stores `k` extractable (cost stated in "Needs an owner decision", D8, and in Risks).
  D9 the dialog offers a QR code on the screen (no channel, no code) and a "send it as a message" path that is always sealed under a code (S1);
     no plain copyable link. Desktop Chrome, which has no scanner in Rune, uses the message path.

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
- Must stay: the vault format and the room key formats (no change of version 1, no migration; E2E.md "What a later wish needs from the
  stone"); no new field in the model; no change of the Member's public key; Tolk can follow the same text format (T9).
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
  `k` plus the vault gives the private key and every room key. The non-extractable flag therefore keeps script from copying the account
  key OBJECT, but not from getting what the key opens. (The first draft also claimed that a stolen profile file holds a key that another
  program cannot read; that is not verified and probably false, so SECURITY.md must not claim it.) And the code of Rune comes from the stone: a stone that lies
  serves a Rune which does all of this (SECURITY.md, chambers table: a written limit, owner 2026-12-13). Showing `k` in a dialog adds
  no capability for that attacker; it adds a thing the person may copy to a bad place (see Risks).

## Options (the five of the request)

Common cost items: C-doc = documents (E2E.md, RUNE.md, SECURITY.md, FEATURES.md only for B), C-vec = vectors in `vectors/e2e-v1.py`
and `vectors.json`. Tolk impact is for T9 (Tolk will hold chambers in its own encrypted container and has no camera, no QR reader).

### A. The device card: show the vault key `k` as a link and QR code on a device that has the key (no relay)

Show, on a device that can make a card (an account-key device, or a device that received a card: D8, decided), an "Add a device" dialog. Path 1 (D9, decided): the link
`<Rune's address>#device=k1.<b64u(k)>` as a QR code on the screen (`qr.ts`), to be scanned from this screen by the other device; no
channel carries it, no code. Path 2, "Send it as a message" (also the path of desktop Chrome, which has no scanner in Rune): always seals the link
under a short code (S1) and never offers the plain link to copy. Rune derives `k` as extractable in the dialog (F2) from the stored key and the vault; it does not
store it anywhere, does not change the key in IndexedDB (stays non-extractable), and drops it when the dialog closes. The new
device reads the fragment at start, removes it from the address, keeps `k` in memory, the person logs in, and Rune opens the vault with
`k` and stores `k` as that device's key. No relay, no stone, no second device online at the same time as the first (the card can be made
    at home and used at the office, with the code on a note).
  - Steps for the person. At home, in Firefox (has the keys): menu, "Add a device", a QR code. iPhone: the camera app scans it, the link
    opens in the browser the phone uses for links; Rune starts, the person logs in as always (passphrase), the chambers open (the key is
    taken before Rune decides on a reload, H1); a notice, shown once after Rune is up, says "This device has the keys now". Office, Chrome (Rune has no camera reader):
    at home the person chooses "Send it as a message", gets a link and a code of 12 characters, sends the link to themselves, keeps the
    code apart, and at the office opens the link, logs in, types the code once (Rune asks for it by itself after the login, also after a reload for the language). The iPhone's
    home-screen app (own empty storage, R-DEVKEY-1 M4) cannot take a card by scanning (the Camera opens Safari, which has other storage): its route is the sealed
    message, sent to the phone, pasted into the field of the locked state with the code. Any device that holds the keys, also one that itself received a card (D8), makes the card.
  - Security. The plain link is a bearer secret for the vault key: whoever has the link AND the vault gets the private key and with it every
    room key, now and earlier. The stone holds the vault and gives it to the Member with a Session, so a COPY OF THE DATABASE is enough (no
    login needed). So an operator who has a database copy and can read the place where the link was put (a plain room, a mail he
    administers, a note on a shared stone) has everything alone: that breaks the project's promise, which is why the plain link is not
    offered to copy (D9, decided). The QR on the screen has no channel. The link sealed under a code (S1) is safe against a reader of the channel.
    A card never expires and cannot be revoked (the key stays valid until new keys are made); the history and sync of a browser that opens
    a plain link hold it. A fragment is not sent in a request or a `Referer` (Rune sets `Referrer-Policy: no-referrer`).
  - Cost: see "Estimate": about 61 h with S1, S2, D8 and two review rounds (the first draft of this option counted 30 h without S1, S2 and the review).
  - E2E.md and vectors. A new row "Device link of a vault key" (`#device=k1.` and b64u of `k`); the existing `#device=` + b64u(account
    key) stays valid for Tolk and for people who have the account key. One new vector (see below). No change to the vault format.
  - Stone change: none. Model: none.
  - Tolk (T9, D7): parse `k1.`, the old form and the `p1.` form from a pasted text (the S1 vector requirement lets it); Go has `hkdf`, `aes-gcm`, PBKDF2; Tolk can also make a link (keys are in
    memory there, extractable is no issue). No QR is needed in Tolk: copy and paste.
  - Failure modes: the link is not opened in the right browser (iOS opens it in the default browser, which has its own storage: the
    person adds that browser, nothing is lost); the account has no keys yet ("This account has no keys for chambers yet."); the person
    logs in as another account or the vault was replaced by new keys (a k1 card: "This link does not open your keys: it is for another account, or out of date."; a
    sealed link of another account is told by its tag: "This link is for another account."; a wrong code: "The code is wrong.");
    the link was cut by a messenger (parse error: "This is not a device link", copy again);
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

The person chooses an extra "chamber passphrase" (or Rune makes seven random words of a 2048-word list, about 77 bits (six words are 66 bits)); `account key = KDF(passphrase)` or a
second wrap of the account key under `PBKDF2-SHA-512(passphrase, salt)` stored beside the vault wrap inside the vault JSON (readers
pass over unknown fields, so no change of version). A new device: login, type the passphrase once, done; no old device, no QR.
  - Steps for the story: Firefox, Chrome and iPhone each ask the passphrase once; nothing carried between devices.
  - Security: the weakest against the threat the project exists for: whoever has a copy of the database has the vault and tries
    passphrases offline (PBKDF2 only, no Argon2 in Web Crypto). Strong only with a generated passphrase of at least seven words, which a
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
    commit 6 of A if the owner wants it now (D6).

### F. Offline two-way pairing: no relay, no bearer secret (added after R2)

The new device (logged in, locked) makes an ephemeral P-384 pair and shows the public key as text and QR (the "request"). The person carries
it to the old device by paste (Rune has no QR decoder: `qr.ts` only encodes), which seals `k` to it as a room key is wrapped to a public key
(E2E.md, `by: key`, a new label) and shows the answer as text and QR; the person carries it back by paste. Nothing goes through the stone; the
answer is useless without the new device's ephemeral private key, which never leaves that page, so mail, history and sync leak nothing; no code
to type; no short authentication string (no relay can substitute a key: the person carries both).
  - Steps in the story: new and old device in hand at the same time; two copy-and-paste hops. A home Firefox that is closed at the office cannot
    help: the same limit as B.
  - Cost: about 20 to 26 h (wrap and vectors 6, two screens with text and QR 8, tests and click 6, documents 3). No stone change.
  - Tolk: the same wrap, paste only.
  - Verdict: the right 2.1 path for a person who wants no bearer secret at all, and it fits beside A. Not 2.0: it needs both devices at once and
    two pastes, which a regular person finds worse than a QR. Deferred (D5).

### Comparison

| | steps (story) | stone change | needs old device online | hours | security | Tolk |
|---|---|---|---|---|---|---|
| A device card (chosen, D8/D9 decided) | scan the QR, or a code-sealed link; log in | none | no | 61 with S1, S2 and review | bearer secret for the vault key (D2); no plain link; QR on screen | paste |
| B pairing, B-stone | code on new, approve on old, compare words | YES (contract) | yes, both at once | 45 | best | needs relay |
| B pairing, B-settings | same | none | yes | 28 to 34 | best, but a hack | needs relay |
| C key list | wait for approval | none (request channel as B) | no, later | 60 to 80 | allows revocation | big |
| D passphrase (opt-in) | type passphrase on each device | none | no | 14 to 18 | weakest against a database copy | easy |
| E better recovery flow | type 52 letters on each device | none | no | 6 to 8 | strongest | none |
| F offline pairing | request, paste, answer, paste | none | yes, both at once | 20 to 26 | no bearer secret | paste |

## Recommendation for 2.0

ONE: **A, the device card**, with S1 (sealed link) as part of the core and S2 as an opt-in; neither is a droppable piece (D9 depends on S1).

Why A: it is what E2E.md already promises (a link and a QR code shown by a device that has the key, "one client at a time"), it needs no
stone change and so does not touch the 2.0 freeze, it works without both devices at once, the written recovery key stays as the last
resort and is never required, and its security cost is stated and bounded: no plain link to copy, a QR on the screen as the default,
a code for everything that travels through a channel.

Deferred, with reasons: B (pairing through a relay: a stone change, both devices at once); F (offline pairing: both devices at once, two
pastes; the best no-bearer path, 2.1); C (device list with revocation, with PQC-1); D (passphrase words, opt-in, 2.1); E (small, 2.1).

### The default and the stricter modes

- D9 (decided): the QR on the screen of a device that can make a card. No code, no typing, no prompt beyond the login on the new device.
- "Send it as a message" (S1, in the core): Rune makes a code of 12 Base32 symbols (60 bits; `0` and `1` are read as `O` and `I` when typed) and seals `k` under
  `PBKDF2-SHA-512(code, salt, 600000)` with AES-256-GCM; the link is `#device=p1.<salt>.<tag>.<sealed>` with the wire format of "Solution" item 1 (16-byte salt, 12-byte nonce,
  a 4-byte tag of SHA-256 of the label; a new iteration count is a new tag `p2`); the label is `eds-e2e/v1/device-link|<memberId>` and is also the associated data. A link of another account is told by the tag
  before the KDF, a wrong code by the GCM tag. The person sends the link by any channel and keeps the code apart (the dialog shows the code only after the link was copied or shared, and has no copy button for it); the new device asks the code once after the login
  (a prompt at joining, on the RECEIVING side, tolerated by L1, and only on this path). A fresh code, salt and nonce for every link.
  - S1 strength, with numbers. The sealed link is an offline oracle for the code (the GCM tag tells a right guess); a right guess gives `k` and still needs the vault, which
    the operator with a database copy has. MEASURED: PBKDF2-SHA-512 with 600000 rounds costs 348 ms a guess on one core of this box in Node 22 (the R2 reviewer measured
    304 ms). RECALLED, NOT MEASURED: a current GPU does about 1e9 PBKDF2-SHA-512 iterations a second (hashcat class), that is about 1.7e3 guesses a second. With 10
    symbols (50 bits, expected 2^49 guesses) that is about 3e11 GPU-seconds, about 10,000 GPU-years; with 12 symbols (60 bits, 2^59) about 3e14 GPU-seconds, about 10^7
    GPU-years. Out of reach of a stone operator in both cases; a state with 10,000 GPUs would need about a year for 10 symbols and about a thousand years for 12. "Store now,
    break later" is possible for 10 symbols because a card never expires.
  - Code length DECIDED: 12 symbols (three groups of four). Why: the card never expires and is stored by whoever has the channel, so the margin should survive faster hardware;
    a person types the code once from a note, and two more symbols cost seconds (the recovery key is 52). 10 would also hold against the stated threat (operator with a database
    copy); the reviewer would keep 10. The limit stays written in SECURITY.md: the residual weakness is human (the code sent in the same chat as the link; the "separate
    buttons" do not prevent it), not the number.
- Rejected by the owner's D9 (2026-12-13): a plain copyable link behind a warning, and S1 for everything (a code also for the QR).
- S2, "Do not keep the keys on this device" (opt-in): the per-device flag and own memory variable of "Solution" item 7. Not a checkbox on the receiving path.
- Not offered: "no device links at all" (a link shows what the account's own device already holds); the honest stricter steps are S2, the
  recovery key on paper, and later F, D, C.

## Solution (L2) for A

Rune only; no stone, no model, no contract change.

1. `src/e2e/device-link.ts` (pure, Node-testable, no DOM):
   - `vaultKeyBytes(key: CryptoKey, vault: string, memberId: string): Promise<Uint8Array>`: for an HKDF account key, derives `k` as AES-GCM 256
     with `extractable true` and returns `exportKey('raw')`; for a stored extractable vault key (D8) exports it directly; for a
     non-extractable vault key it throws `E2EError('This device cannot make a card.')`. That case cannot arise: the unlock path always imports `k` extractable, and
     nothing else in Rune writes an AES-GCM key into `rune-keys`; the failure is defensive. The caller zero-fills the bytes.
   - `vaultKeyLink(address, k)` gives `<address>#device=k1.<b64u(k)>`; `parseVaultKeyLink(hash)` accepts exactly `#device=k1.` plus 43 canonical
     Base64url characters. CANONICAL (one helper `canonicalB64u(text, bytes)` for every field of k1, the old form and p1): the text matches `^[A-Za-z0-9_-]+$` AND `toB64u(fromB64u(text)) === text` AND decodes to the
     expected length. Both halves are needed: `fromB64u` (`bytes.ts:15-23`) trims, accepts `+`, `/` and padding and ignores the unused bits of the last character, so the regex alone would let a non-canonical last
     character through and the round trip alone would let a space through. Go: `base64.RawURLEncoding.Strict()`. `k1` is the version of the link and the suite of the vault (a new suite uses a new tag, PQC-1); the old form
     `#device=<43>` stays with `parseDeviceLink`; `fromB64u` throws on '.', so the forms do not collide (checked in the code).
   - `importVaultKey(k, extractable)`: `importKey('raw', k, 'AES-GCM', extractable, ['encrypt','decrypt'])`.
   - `sealDeviceLink(address, k, code, memberId)` and `openDeviceLink(text, code, memberId, kdf = pbkdf2Sha512)`: the p1 wire format (S1), specified so that Tolk can implement it. The last parameter is
     an injected KDF seam (default: the real PBKDF2); a test passes a counting fake to show that a link of another account never runs the KDF (criterion 4):
     `#device=p1.<salt>.<tag>.<sealed>`, three fields of Base64url without padding (`toB64u`, canonical as above, as everywhere in E2E.md).
     - `label` = `eds-e2e/v1/device-link|<memberId>` (UTF-8; the member id as the stone gives it, lower case); it is also the associated data.
     - `code` = 12 symbols of the RFC 4648 Base32 alphabet (`A-Z2-7`, 60 bits), each drawn uniformly (a random byte AND 31: 256 is a multiple of 32, so no bias),
       shown as three groups of four with hyphens, in a monospace face. Canonical form, the only KDF input: upper case, blanks and hyphens removed (the `fromBase32` rule of
       `bytes.ts`), then `0` read as `O` and `1` read as `I`, exactly 12 symbols of the alphabet, else rejected BEFORE the KDF with "This is not a code: it has 12 letters and digits."
       DECIDED: accept `0`→`O` and `1`→`I`. Why: the alphabet has no `0` and no `1`, so a code never contains them and the substitution cannot turn one valid code into another; a person who copies a code from a note
       reads `O` as `0` and `I` as `1` all the time, and the monospace face does not help every handwriting; it costs no entropy (the canonical code space is still 2^60) and one vector case. `8` and `9` stay rejected.
     - `salt` = 16 random bytes (22 characters), fresh per link. `tag` = the first 4 bytes of SHA-256(`label`) (6 characters; clear, not secret: the member id is
       not secret); it exists to tell another account from a wrong code before the KDF runs, and it shows a 32-bit hash of the member id to anyone who sees the link (one line in SECURITY.md, item 8).
     - key = PBKDF2-SHA-512(password = UTF-8 of the canonical code, salt, 600000 iterations) to 256 bits, used as an AES-256-GCM key (`deriveKey`,
       non-extractable). Go: `crypto/pbkdf2` of the standard library (go 1.26). `p1` fixes the KDF, the 600000 iterations, the label and the tag size: a new iteration count (or KDF, or label) is a new tag `p2`, never a `p1` with another number;
       a reader that meets `p2` and does not know it says "This is not a device link". `sealed` = nonce (12 random bytes, fresh per link) | AES-256-GCM(`k`, 32 bytes) | GCM tag (16): 60 bytes (80 characters), the layout of
       `seal()` in `convention.ts`. A code is never reused: every link gets its own code, salt and nonce.
     - Parse: exactly four dot-separated parts `p1`, salt (16 bytes), tag (4), sealed (60), each canonical Base64url; otherwise "This is not a device link". Tag differs from
       the tag of the logged-in member's label: "This link is for another account." (no KDF). Tag equal and GCM fails: "The code is wrong." (this is also what an
       altered link gives; the text does not claim more).
     - The test vector requirement is under "Test vectors".
   - `keyKind(key)`: 'account' for HKDF, 'vault' for AES-GCM.
   - `cardSource(kind, extractable, state, hasVault)`: the pure decision `canMakeCard`; true only for `ready` and (HKDF, or AES-GCM extractable). `identity.ts` exports
     `cardKey(): Promise<{ key: CryptoKey; vault: string; memberId: string } | null>`, which looks at `keyState()` (it must be `'ready'`: the stored key opened the
     CURRENT vault), at the stored (or memory-only, S2) key and at its private `vault`, so the dialog gets key and vault in one place and `canMakeCard` is
     `(await cardKey()) !== null`. A stale stored `k` (the vault was replaced) is not `ready` and offers no card.
2. `convention.ts` `openVault(vault, key, memberId)`: with `key.algorithm.name === 'AES-GCM'` it opens with that key as it is; otherwise as today.
3. `device.ts` stores what it is given. D8 (decided): a key brought in by a card is imported EXTRACTABLE and stored, so the device can make a
   card; the account key of a first device stays non-extractable. (Checked: `accountKey()` has one caller, `identity.ts` `loadKeys`;
   `openVault` is the only consumer of the key.) A card never overwrites a key (the guard): it is stored only if `keyState()` is not `ready` after `loadKeys()`,
   that is, only if no key is stored or the stored key does not open the CURRENT vault. A device that is `ready` and opens a card (any form, the old form `#device=<account key>` included: the reader
   treats all forms alike) discards it and says
   "This device already has your keys." (otherwise an account-key device would be downgraded to `k` and lose the `#device=` account form). This guard is for cards;
   the recovery key typed by hand keeps its old behaviour. The sealing changes of the Copy and (d) merges (`protectBlob`, `contextOf(kind)` in
   `e2e/files.ts`, kind plus object id in the sealed context of chamber content) work with room keys and do not touch the vault, `hkdf`, `seal`/`open`
   or `openVault`; this design depends on none of them.
4. `identity.ts`: `unlockKeys(typed, code?)` takes the FIRST match of `#device=[A-Za-z0-9_.-]+` from the pasted text (so a link pasted inside a sentence, or with a trailing full stop or space, still works; the reader of item 5 uses the same
   match) and accepts, in order, a pasted p1 link (the screen then shows a second field for the code; the other forms do not
   show it), `#device=k1.…`, `#device=…`, the recovery key. Messages (separate): no vault yet ("This account has no keys for chambers yet."), "This link is for
   another account." (p1 tag), "The code is wrong." (p1 GCM), and for k1 and the old form, where the member id is only associated data and one GCM failure cannot
   tell the cases apart: "This link does not open your keys: it is for another account, or out of date." New `unlockWithVaultKey(k)` (extractable import, the guard of
   item 3, `keepAccountKey` and, if it returns false, the memory fallback of item 7; it returns `'ready' | 'refused' | 'unreachable'`, item 5) and `cardKey()` (item 1). The header comments of `identity.ts` and `e2e/device.ts` change
   (D8, item 8).
   **The iOS home-screen app (R-DEVKEY-1 M4: its storage is not Safari's).** A home-screen app cannot take a card by scanning: the Camera app opens the URL in Safari, which has
   other storage, so the card would land in Safari. Its route is the message path: on a device that has the keys, "Send it as a message", send the sealed link to
   yourself, copy it in the iPhone's Messages or Mail, open the home-screen app, paste it into the field of the locked state (`keys-dialog.ts`) and type the code. This is
   stated in the dialog and in RUNE.md and is criterion 17.
5. The reader (`device-fragment.ts`, next to `invitation.ts`, called in `render()` before any `await`, so the address holds the link as short as possible):
   takes the FIRST match of `#device=[A-Za-z0-9_.-]+` out of `location.hash` (not a strip regex over the whole fragment; whatever else the fragment holds, such as an invitation, is written back with
   `history.replaceState`) and keeps the value in the PENDING store (a tiny module `pending-device.ts` without dependencies, so that `session.ts` can import `clearPending`). Two kinds.
   **When the pending store is cleared (both kinds): on success, on expiry and on the person's own `logout()` in `session.ts` (`:116-123`; it calls `clearPending()`) — NOT on the `eds-logout` event and not in `sessionEnded()`.**
   Verified: `sessionEnded()` (`session.ts:146-149`, reached by any 401 through `errorMessage`, `:177`) dispatches the same `eds-logout` as `logout()`, so a tab with a stale session that opens a link gets a 401, an
   `eds-logout`, and then the login; clearing on the event would erase the link before the person can log in. Criterion 22.
   **k1 and the old form (plain key).** A module variable, never in storage (a plaintext secret). `takePending()` takes AND clears it SYNCHRONOUSLY, before any
   `await`, so that only one chain holds `k`. BUT take-and-clear alone is per caller (R2 round 4, finding 1): `render()` runs on login, `eds-logout`, `UNREACHABLE`, `REACHABLE` and `hashchange` (`main.ts:25-46`, verified: all five call `render()`), so a second render while the first unlock is
   still awaiting (vault fetch, IndexedDB write) would get null, return at once, go on to `loadAccountSettings()` and `location.reload()` (the usual card case: language or clock differs) with the first write in flight, and the card is lost for good. So `unlockPending()` keeps ONE in-flight promise in the pending module (`inflight`): while it is set, every concurrent caller returns THAT SAME promise (it resolves only when the unlock has settled, the key written or definitely refused); it is cleared in a `finally` when it settles. A caller that arrives with nothing held and nothing in flight returns a resolved promise at once. Criteria 6 (Node) and 30 (click). H1 (verified in `main.ts`: the login path of `render()` runs `mustChoosePassphrase()`, then `loadAccountSettings()`, and does `location.reload()` when the account's language or clock differs, as on a new device): in the
   login path of `render()` the second `.then` becomes `chosen ? undefined : unlockPending().then(loadAccountSettings)`: `unlockPending()` runs AFTER the `mustChoosePassphrase` branch (an account an administrator made
   may do nothing at the stone until the person has chosen a passphrase, so `loadKeys()` would fail and the card would be spent; the held key waits for the render after the choice, criterion 24) and BEFORE `loadAccountSettings()`
   (the reload decision). It calls `loadKeys()` and then `unlockWithVaultKey(k)`; the key is then in IndexedDB (S2: in its memory variable, which a reload loses; the person is asked again and the S2 text says so), so the reload changes nothing.
   Outcome rule: the held `k` is burnt (zero-filled, not restored) only on a DEFINITE result: success, the vault does not open with `k`, no vault, the guard discarded it. After an indefinite result (a network error, `UNREACHABLE`, a 5xx,
   a 401 while the session ends) `unlockWithVaultKey` returns 'unreachable' and the caller puts the key back with `restorePending(k)` unless `clearPending()` ran meanwhile; the next render tries again (criterion 13).
   `k` is also zero-filled 10 minutes after the login and at the person's own logout.
   (a) k1 is module-only (R2 round 4, finding 4a): the reader has already stripped the fragment, so a plain reload (F5) before the login loses the card, and `k` is NOT stored anywhere to prevent that (a plaintext secret). The person opens the link again; the dialog text and RUNE.md say "open the link again".
   (b) The 10-minute timer: it is armed at the login. `restorePending(k)` never resurrects a zero-filled key (if the timer fired, nothing is put back), cancels the running timer and re-arms it with the REMAINING time (deadline kept as an absolute time), not a fresh 10 minutes.
   (c) A k1 card is not bound to the first account that logs in: a wrong account burns it (a definite failure, "does not open your keys") and the card is gone. ACCEPTED: the card has no member id to check before the vault opens (unlike p1's tag); the person opens the link again.
   **p1 (sealed).** The code is typed by a person, so a typo must not burn the only copy, and the code is not known when the reload decision falls (the keys dialog
   exists only after `eds-app` mounted, after `loadAccountSettings()`). So the reader keeps the SEALED link, which is ciphertext, in `sessionStorage`
   (`rune.device.pending` = `{ link, at, dismissed }`; tab-scoped, gone when the tab closes, it survives `location.reload()`). If `setItem` throws (storage disabled, private mode, quota) the blob lives in a module
   variable of the pending store instead: it still serves a page that does not reload; after a reload it is gone and the dialog says to open the link again (criterion 23). The blob is an offline oracle for the code, and the same one the
   link in the browser's history already is (written in SECURITY.md). The clock starts at the LOGIN, not at opening the link: `at` is empty until `unlockPending()` first sees a session, and is then set; the blob expires 30 minutes after `at`
   (decided: the person has just logged in and may have to find the note or another app with the code; the blob is ciphertext and the same oracle as the history, so 30 minutes costs nothing that 10 does not, and 10 minutes
   would fail the person who is slow with a password manager and a phone; before a login the blob has no clock and lives until the tab closes, like the history entry). `at` is checked on every read; an expired blob is
   removed and the dialog says to open the link again; a wrong code consumes nothing. After mount, when `loadKeys()` finds the state `locked` and a pending blob exists and `dismissed` is false,
   the app opens the keys dialog by itself (the trigger is in item 9a: in the card case `unlockPending()` has already run `loadKeys()`, the state is already `locked`, and no `KEYS_CHANGED` follows, so the trigger cannot be the event alone) in "code" mode: one field, "Enter the code that came with the link"; it has `autocomplete="off"`, `autocapitalize="characters"`, `autocorrect="off"`, `spellcheck="false"` and a monospace face.
   When the person closes that dialog without success (the Close button and Escape set it; a close caused by success does not; verified: `keys-dialog.ts` closes through `dialog.close()` and the `close` event, which both the button and Escape reach, so one `close` handler distinguishes by a success flag) `dismissed` is set (in the blob), so a stone blip or a `hashchange` re-render does not open it again; the menu entry "Keys for chambers" still opens it and takes the code
   (criterion 28). After success the dialog closes and focus returns to the page (the element that held it before, else the composer), so the phone keyboard goes away. The person types the code once, right after the login; the
   key is then stored and a later reload is harmless. I chose this over a blocking code screen in the login path before `loadAccountSettings()` (the reviewer's option a):
   it needs no new screen in the login path, and it survives a skipped dialog, a typo, a reload, a blip. `unlockPending()` for p1 therefore only runs `loadKeys()`, sets `at` and flags the dialog. This is a prompt on the RECEIVING side, for the sealed message only: autonomy before prompts holds (the owner's wording allowed the code for a
   message; L1 tolerates it; the QR path and every default path ask nothing).
   Notice. "This device has the keys now" is set as a flag by `unlockPending()` (before `eds-app` exists, and `clearNotices()` runs at app disconnect,
   `components/app.ts:374`) and shown once by the app after the first `loadKeys()` of the mounted app, then the flag is cleared.
6. The dialog "Add a device" (`device-dialog.ts`, in the account menu beside "Keys for chambers", shown when `cardKey()` is not null): the QR code and the
   text below; a button "Send it as a message" which shows the sealed link with a "Copy link" button that uses `SecretClipboard`
   (`src/secret-clipboard.ts`, used by `keys-dialog.ts` and `recovery-code-dialog.ts`: cleared after a minute and on close), and a "Share" action where `navigator.share` exists. The CODE is
   shown only after the link was copied or shared (a button "Show the code" that stays disabled until then) and has NO copy button: it is shown in a monospace face to be written down or typed
   (decided: a copy button for the code makes it one paste away from the same chat as the link, which is the human weakness of S1; hiding it until the link has left does not prevent that, it only removes the easy
   way; the text says "Keep the code apart from the link"). `k` is derived when the dialog opens and zero-filled when it closes or after
   120 seconds. `qrSvg(text, label)` puts `label` into `aria-label` (`qr.ts:410`): the label is the fixed text "QR code for adding a device", never the link; the svg element is
   REMOVED when the dialog closes and at the 120 seconds (it holds the link as a path). The text (English; the German goes into `de.json`): "This code is a key to your chambers. Scan it only with your own device, from
   this screen. Anyone who gets it, together with the stored keys of your account, can read your chambers; whoever runs the stone holds those
   stored keys. It cannot be called back and it does not expire; if a device is lost, make new keys. To send it, use "Send it as a message": the
   link is then locked with a code that you keep apart. A home-screen app on an iPhone cannot scan: send the message to yourself and paste it there." The dialog never says "safe".
7. S2, "Do not keep the keys on this device" (opt-in). A per-device flag in `localStorage`, `rune.keys.keep` = '0', set by a checkbox "Keep the keys on this device" (default on)
   in the keys dialog and on the account menu entry; there is NO checkbox on the receiving path (autonomy: the default path shows nothing). `unlockKeys` and
   `unlockWithVaultKey` read the flag: off means nothing is written to IndexedDB and the key goes into its OWN memory variable in `device.ts`
   (`memoryKey`), which `accountKey()` consults first. It is cleared on the `eds-logout` event and on `pagehide` ONLY when `event.persisted === false` (a page entering the back/forward cache
   comes back with its memory, as iOS Safari does after a tab switch, and must not ask again; a page that the browser then drops loses the variable with it), NOT by `forgetKeys()`: that is called from
   `EdsApp.disconnectedCallback` (`components/app.ts:378`) on every `render()` that replaces the app (a stone blip, a login event, a `hashchange`), and the key must survive
   those. It does not survive `location.reload()` (a language or clock change from the account; `settings-dialog.ts` and `passphrase-dialog.ts` also reload): the person
   is asked again, and the checkbox says so. The same memory variable is the fallback when `keepAccountKey` returns false (no IndexedDB, private mode): the keys stay
   for this page only, with a notice "This browser cannot keep keys for you. You will be asked again when you close this page.", and the state is `ready` for that page.
8. Texts all `t('literal')` with `de.json` and `check-i18n.mjs`; documents in the same commits. R-DEVKEY-1 EXISTS (worktree `.claude/worktrees/agent-a29877878408f407a`, HEAD `08eeac49`, not merged) and it
   already edits the same documents and files, so everything below is applied ON TOP of its versions; refer to sentences by their wording, not by line, and re-grep after R-DEVKEY-1 merges.
   - ONE locked-state sentence, owned here. R-DEVKEY-1 rewrote the first sentences of the locked state in `keys-dialog.ts` (worktree `keys-dialog.ts:103`: "Your account has keys for
     chambers, but this device does not hold them ... or paste a device link of another device"). That text stays as R-DEVKEY-1 wrote it (a sealed link and its code are also "a device link").
     This ticket adds ONE sentence after it, a constant `LOCKED_HELP` exported from `keys-dialog.ts` (one `t()` key, never typed twice): "If another device of yours has the keys, open Account, then
     Add a device, there." WHERE (decided; verified in the tree): the code has five copies of "This device does not have your keys yet ...": `e2e/rooms.ts` at the `locked` case of the room hint (:211) and at :290, :307, :459, and
     `components/new-room-dialog.ts:28`. :211, :290 and the dialog:28 are shown only for the state `locked`; :307 (`makeChamber`) and :459 (`changeKey`) are also reached with state `none` (no keys at all), where
     "Add a device" has nothing to offer. So the five go through one helper `keysMissingText(base)` which appends `LOCKED_HELP` only when `keyState() === 'locked'`; the keys dialog and the chat status use the constant
     directly; criterion 26. The implementer re-reads the real files after R-DEVKEY-1 lands and appends to what is there.
   - E2E.md "The Member's keys": the device-link bullet ("A further device needs the account key once ...", which R-DEVKEY-1 rewrote to say "Rune shows no link ... a device card is a separate ticket,
     R-DEVKEY-2, planned and not built") now says what Rune does; new format rows (`#device=k1.`, `#device=p1.` with the wire format of item 1, the label, the tag and "a new iteration count, KDF or label
     is a new tag `p2`"); the key-kind matrix for the clients (T9):

     | a device holds | opens the vault | makes the `#device=` account form | makes `k1.`/`p1.` cards |
     |---|---|---|---|
     | the account key (first device; unlocked with the recovery key; Tolk) | yes | yes | yes |
     | a vault key, extractable (a card received; D8, decided) | yes | no | yes |

     and that a vault replaced with the same account key (a later wrap) makes every `k` stale. D8 knock-on text fixes (they say "cannot be exported" or "can't be read
     again" and are false for a card-receiving device), found by their wording (the line numbers of the first read, `E2E.md:208-209`, `RUNE.md:1076` and `:1096`, move with R-DEVKEY-1's edits): the E2E.md sentence
     "Rune keeps it in the browser's key store as a key that cannot be exported" (the account key of a first device stays so; a device that received a card keeps `k` extractable); RUNE.md "as a key which can't be exported" (IndexedDB) and
     the RUNE.md locked-state paragraph that says Rune "has no page which shows or scans a link" and the bullet "Rune shows no device link (a device card is the planned ticket R-DEVKEY-2)" (R-DEVKEY-1's wording); the header comment
     of `e2e/device.ts` ("as a key which can derive and can't be read again") and the header comment of `e2e/identity.ts` ("A further device gets the account key once, as the recovery key"). The comment of `importAccountKey` (`convention.ts:202`) stays true.
   - SECURITY.md: a row in the operator table ("an operator with a database copy and the card"), the no-revocation limit, the history and sync
     limit (compare "An invitation link in the browser": an invitation token expires after 168 h, a card never does), the QR-path exposures (Risks), the S1 strength paragraph
     (see "The default and the stricter modes": 12 characters, the numbers, GPU recalled), that logout keeps `k` in IndexedDB on a device that received a card (S2 is the
     answer for a shared computer), that a p1 sealed blob is kept in `sessionStorage` until 30 minutes after the login, one line: "the tag of a p1 link is the first four bytes of SHA-256 of
     the label, so the link shows a 32-bit hash of the member id to whoever sees the link; member ids are not secret", and no claim about a stolen profile. (R-DEVKEY-1 added a paragraph about persistent storage
     near the chambers table; this one goes beside it.)
   - RUNE.md: the dialog, the reader and its order before the reload, S1, S2, the iOS home-screen route. R-DEVKEY-1's Q4 is closed by reference to this ticket.
9. The hint after mount (`components/app.ts`). R-DEVKEY-1 offers the home-screen hint from the `KEYS_CHANGED` listener only (worktree `components/app.ts:233`), and `changed()` in `identity.ts` fires
   only when the state differs. `forgetKeys()` sets the state back to `none` whenever the app is removed, so a mount normally fires it; but with this ticket `unlockPending()` has already run
   `loadKeys()` before `eds-app` exists, so the mount-time `loadKeys()` (`components/app.ts:245`) finds the state unchanged, no event follows, and the hint would never be offered on the first load of a card
   device. Fix, this ticket's work (R-DEVKEY-1 does not wire it): `void loadKeys().then(offerHomeScreenHint).catch(() => undefined)` at that line (R2 round 4 widens it in 9a). A second call is harmless: the notice carries the key `'home-screen'` and
   replaces an earlier one (`notices.ts`, verified), and `shouldHint` reads the dismissed flag. Criterion 27.

9a. The after-mount trigger (R2 round 4, findings 2 and 3; verified: `components/app.ts:245` `void loadKeys().catch(() => undefined)`, `identity.ts:37` `changed()` fires only when the state differs). In the card case `unlockPending()` already ran `loadKeys()`, so the state is already `locked` at mount, the mount-time `loadKeys()` changes nothing and no `KEYS_CHANGED` fires: the auto-open of item 5 and the hint of item 9 would have no trigger. One function in `components/app.ts`, `afterKeys(state)`, does everything that depends on the state after a load: `offerHomeScreenHint(state)`, `maybeOpenCodeDialog(state)` and the one-time notice "This device has the keys now" (the flag set by `unlockPending()`). It is called from BOTH places: `void loadKeys().then(afterKeys).catch(() => undefined)` at the mount, and from the `KEYS_CHANGED` listener (with `detail`). `maybeOpenCodeDialog` opens the keys dialog in code mode when the state is `locked`, a p1 blob exists and is not expired, `dismissed` is false, and NO keys dialog is open already. The last condition matters because the dialog is appended to `document.body` (`keys-dialog.ts:125`, verified), so `render()`, which only replaces the root's children, does not remove it, and the next mount's auto-open would stack a second modal; the check is `document.querySelector('dialog.keys-dialog')` (the implementer gives the dialog that class or a data attribute). `dismissed` (item 5) stops a re-open after a blip. `loadKeys()` can reject (stone unreachable): the dialog trigger must not depend on its success, so on rejection the same function runs with the current `keyState()` (`.catch(() => afterKeys(keyState()))`, which is `locked` in the card case) and never throws. Criteria 9, 27 and 28 must pass with this.

## Acceptance criteria (numbered, testable, by tier)

Tiers. NODE: `scripts/test-e2e.ts` and a new `scripts/test-device-link.ts` (pure code, fakes for storage; `identity.ts` is not loaded by any Node script today,
so the decisions it takes are pure functions in `device-link.ts` and the pending module, which Node tests). CLICK: `scripts/click/`, two or three FRESH Chromium profiles over CDP,
base `click.ts:2721` "A chamber on a second device" (its second profile `phone` is the receiving device; re-find the line after R-DEVKEY-1 merges, its worktree edits `click.ts`). MANUAL: the owner, once, with devices.
Harness work the click cases need (R2 round 4, finding 5; checked in `scripts/click/driver.ts`: `send()` at :57 and :229 is raw, so `Network.emulateNetworkConditions`, `Page.getNavigationHistory`, `Page.addScriptToEvaluateOnNewDocument` and `Runtime.evaluate` work as they are; `hold()` at :237 holds a request; but there is NO user-agent override, NO `matchMedia` override and NO standalone mode in `driver.ts`, so these are added): (a) an iPhone profile helper: `Emulation.setUserAgentOverride` with an iPhone Safari string plus a `Page.addScriptToEvaluateOnNewDocument` that makes `matchMedia('(display-mode: standalone)')` match, used by 17 and 27; (b) ending a session on the stone from another context: a plain `fetch` to `members.logout` with the token, used by 22; (c) offline emulation helper (`Network.emulateNetworkConditions` offline true/false, then waiting for the app's own probe to re-render, since `UNREACHABLE` comes from the probe), used by 13, 15 and 28; also 25 dispatches `new PageTransitionEvent('pagehide', { persisted })` through `Runtime.evaluate`, and 23 overrides `Storage.prototype.setItem` through `addScriptToEvaluateOnNewDocument`; these two need no new helper.
Test hooks: none are added to the product. What a test needs it gets from CDP (`Runtime.evaluate` on `sessionStorage`, `Network.emulateNetworkConditions`, `Page.addScriptToEvaluateOnNewDocument`), from the
account key the test itself made (it can derive `k` in Node), and from the pure modules run in Node.

NODE
1. `vaultKeyBytes` for the account key and vault of the shared vector gives the `k` of the vector below; the stored account key stays
   non-extractable (`extractable === false`, `exportKey` fails) after the call.
2. `vaultKeyLink`/`parseVaultKeyLink` round-trip on canonical values; the two parsers reject each other's forms, wrong lengths (42, 44), `+`, `/`, `=` padding, whitespace, an empty
   value, `#invite=...`, a `k2.` tag and a non-canonical last character (`canonicalB64u`: the regex AND `toB64u(fromB64u(x)) === x`; `fromB64u` alone accepts all of these).
3. `openVault` with `importVaultKey(k)` returns the same scalar as with the account key; it throws `E2EError` for a `k` made for another member
   id (label and associated data differ), a `k` made with another salt, and a damaged vault.
4. `sealDeviceLink`/`openDeviceLink` reproduce the S1 vector byte for byte (the requirement under "Test vectors"), with the vector's fixed salt and nonce; a code typed in lower case
   with blanks or hyphens, or with `0` for `O` and `1` for `I`, gives the same key; every negative vector of the requirement fails with its own message: wrong code
   ("The code is wrong."), the tag of another member id ("This link is for another account."; the KDF is NOT run: asserted with a counting fake passed through the injected KDF seam of item 1,
   `openDeviceLink(text, code, memberId, kdf)`), wrong lengths, a symbol outside the alphabet (`8`, `9`). Two links made for the same `k` differ in salt, nonce and code (fresh per link).
5. `cardSource` decision (pure function over key kind, extractable, `keyState`, vault present): false when the state is `locked` or `none`, true only for an
   HKDF key or an extractable AES-GCM key while `ready` (a stale stored `k` after new keys: false). The card guard: given state `ready` the received card (k1, old form or p1) is
   discarded and nothing is stored; given `locked` with a stored key that does not open the vault it is stored; given no stored key it is stored.
6. The pending store (pure, injected storage and clock): `takePending()` returns the memory `k` once and null the second time with no await between (two
   callers: exactly one gets it); `unlockPending()` (R2 round 4, finding 1): two concurrent callers with a slow fake unlock get the same promise object and the second does not resolve before the first; a third caller after it settled with nothing held returns at once; `restorePending(k)` puts it back after an indefinite result unless `clearPending()` ran meanwhile, never after the 10-minute timer zero-filled the key, and re-arms the timer with the remaining time (fake clock: 4 minutes spent, restore, the key dies 6 minutes later, not 10); a p1 blob stays after a failed attempt, is removed on success,
   on the person's own `logout()` and 30 minutes after `at`, which is set at the first login after the link was opened (a blob with no `at` never expires by the clock); the `eds-logout` event
   and `sessionEnded()` (a 401) clear nothing, `logout()` does; a `setItem` that throws makes the store hold the blob in its module variable; the `dismissed` flag is kept with the blob and cleared with it;
   `keepAccountKey` returning false makes `unlockWithVaultKey` hold the key in the memory variable and report the fallback (the notice text is asserted).
7. Clipboard: with fakes, `SecretClipboard` empties the clipboard after "copy" and on close (existing tests); the p1 link and the code are separate strings; the dialog offers no copy action for the code.

CLICK (fresh profiles)
8. Language mismatch, k1 (H1): the account's language is German; profile 2 is English. Profile 1 shows the QR dialog; the test derives the expected link in Node from the account key it made
   and compares the QR path (the `d` attribute of the svg in the page) with the pure `qr.ts` output for that link, byte for byte; profile 2 opens the link, logs in; Rune reloads for the language; the chamber's messages are readable after the reload with
   no key prompt. The same with equal languages (no reload) and with a different clock setting.
9. Language mismatch, p1 (the finding 1 case): the same with the message path: profile 2 opens the sealed link, logs in, Rune reloads for the language, and
   after the reload the keys dialog opens by itself asking only for the code (through `afterKeys` of item 9a, the state being `locked` already at mount with no `KEYS_CHANGED`); the right code opens the chamber, focus is back on the page (not in a removed dialog); `sessionStorage` then has no
   `rune.device.pending`.
10. p1 retry: a wrong code gives "The code is wrong.", the dialog stays, the blob is still in `sessionStorage`; the right code on the second try succeeds. A
    link for another account's profile gives "This link is for another account." and keeps nothing after the person's logout. Expiry: the test edits `at` in the `rune.device.pending` JSON to 31 minutes
    ago with `Runtime.evaluate` and makes Rune read it (reload the keys dialog); the blob is gone and the dialog says to open the link again. The code field has `autocomplete=off`, `autocapitalize=characters`, `autocorrect=off`, `spellcheck=false`.
11. The address has no fragment after the reader ran (`location.hash === ''`); the session history of the tab (CDP `Page.getNavigationHistory`) has no entry with
    `#device=`. The browser's global history and sync cannot be tested (written limit, SECURITY.md). The IndexedDB of profile 2 holds an AES-GCM key
    and no HKDF key; it is extractable (D8) and profile 2 shows a card which a third profile accepts.
12. A card never overwrites a key: profile 1 (account key, `ready`) opens a k1 card link of its own account: no change, `rune-keys` still holds the HKDF key,
    notice "This device already has your keys."; the same for an old-form `#device=<account key>` link (the reader treats every form alike: a `ready` device discards it; typing it into the keys-dialog field keeps the old behaviour).
13. Failure messages: another account's k1 card gives "This link does not open your keys: it is for another account, or out of date." and the chambers stay locked; a
    card from before new keys gives the same out-of-date wording; an account with no vault gives the no-keys message; after any DEFINITE k1 failure the held `k` is gone (a
    second login does not retry it); after a network error (CDP offline during the login, then online) the `k` is kept and the keys arrive when the stone is reachable again; the recovery key still works.
14. Already logged in, opening the k1 link in the same tab gives the keys without a second login; closing the page before the login leaves nothing in
    `localStorage` or IndexedDB (and `sessionStorage` only for a p1 blob).
15. S2: with "Keep the keys on this device" off (flag `rune.keys.keep` = '0') nothing is written to IndexedDB; the keys survive a stone blip (CDP network offline then
    online: `UNREACHABLE` then `REACHABLE` re-render the root) and a `hashchange` with NO prompt; they are gone after logout and after a page reload (the person is
    asked again); with it on, nothing is asked. A browser without IndexedDB (the test deletes `indexedDB`, or `keepAccountKey` is faked to false) gives
    memory-only keys and the notice.
16. A device with `ready` false offers no "Add a device": the dialog's menu entry is absent with state `locked`, and with a stale stored `k` after new keys.
17. iOS home-screen route (emulated: standalone display, a fresh profile standing for the PWA): the locked-state field takes a pasted p1 link, asks the code, and
    opens the chambers; the same field takes a pasted k1 link. The card is not taken by scanning in the PWA: that is stated in the dialog and in RUNE.md, and
    the test only proves the paste route (the Camera-to-Safari step is manual, 21).
18. The network traffic and the stone's request log of the click test never contain `k`, the link or the code (the vector `k` is grepped), and no request URL
    contains `device=`; no inline style, no `innerHTML`. After the dialog closes the page has no text node with the link or the code, `qrSvg`'s `aria-label` never
    contained the link (checked while open), and the svg element is gone.
19. Build: `check-i18n.mjs`, `tsc --noEmit`, the Node scripts and the vector generator (`vectors/e2e-v1.py`, byte for byte) pass. The notice "This device has the keys
    now." appears once after `eds-app` mounted (not before; a reload between does not show it twice).
20. Documents (item 8): after R-DEVKEY-1 has merged, a grep over `E2E.md`, `RUNE.md`, `SECURITY.md` and `src/e2e/*.ts` for "cannot be exported", "can't be exported", "can't be read again", "shows no link",
    "shows it as a link" and "planned and not built" finds only statements that are true after D8 and this ticket; the dialog text is the corrected one (no "and your account's login"); the SECURITY.md row says
    that logout keeps `k` in IndexedDB on a device that received a card, names the QR-path exposures and the tag's 32-bit hash of the member id.
22. Stale session (R2 round 3, finding 1): a tab holds a session the stone no longer knows (the test ends it on the stone with another context); it opens a p1 link; the first call is a 401,
    `sessionEnded()` dispatches `eds-logout`; the person logs in; the blob is still in `sessionStorage` (and a k1 link's held key is still there); the keys dialog opens asking for the code and the keys arrive.
    An explicit logout by the person (account menu) afterwards clears the blob.
23. `sessionStorage` unavailable (`Page.addScriptToEvaluateOnNewDocument` makes `setItem` throw): a p1 link opened and logged in without a language reload still works (module variable); with a reload the
    dialog says to open the link again; no exception reaches the console.
24. Must choose a passphrase: an account an administrator made opens a k1 link; the card is NOT used before the person has chosen a passphrase (`loadKeys()` is not called, the key is kept), and is used on the render after it.
25. S2 and the back/forward cache: `pagehide` with `persisted: true` leaves the S2 key in memory; `pagehide` with `persisted: false` clears it.
26. Other locked texts: with state `locked`, the four texts of `e2e/rooms.ts` and the text of `new-room-dialog.ts` carry the sentence `LOCKED_HELP` and the keys dialog and the chat status carry it once; with state `none` none of them does.
27. The hint after mount: an iPhone-emulated profile (as R-DEVKEY-1's click case) that received a card (so `unlockPending()` ran `loadKeys()` before `eds-app` existed) shows the home-screen hint once on that first load; a second load after "Don't show again" shows none.
28. `dismissed`: the auto-opened code dialog is closed by the person; a stone blip (offline emulation, then wait for the app's own probe to raise `UNREACHABLE`, then the re-render) and a `hashchange` do not reopen it; Escape and the Close button set `dismissed`, a close by success does not; with a keys dialog still open (it lives in `document.body`) a re-render and the next mount open no second one (exactly one `dialog.keys-dialog` in the page); a `loadKeys()` that rejects (held request failed) still opens the dialog; the menu entry "Keys for chambers" opens it and still takes the code.
29. The 4-byte tag, no KDF for another account: a link for another account is told before any PBKDF2 runs. The assertion is the counting fake of 4 (no KDF call). The click may only check that the message appears with the right text; the wall-clock "under 50 ms" is dropped as flaky.
30. Second render during the first unlock (R2 round 4, finding 1): profile 2 opens a k1 link, the test holds the vault request with the driver's `hold(url)` (`driver.ts:237`) on the `getMemberById` call, logs in, and while it is held dispatches `hashchange` (`Runtime.evaluate`) so that `render()` runs again; the account's language differs from the profile's; the second render does not reload before the first write is done; the test releases the held request, Rune reloads for the language, and after the reload the keys are there (IndexedDB holds the AES-GCM key, the chamber reads). Also: a k1 plain reload before the login loses the card and the dialog or notice says to open the link again (finding 4a).

MANUAL (owner)
21. The iPhone camera scans the QR code and the link opens in the phone's link browser with the fragment intact; the same on Android; Safari's "Open in app"
    prompt does not eat the fragment; the iPhone's home-screen app takes a card ONLY through the pasted sealed link and the code (and the Camera opening Safari,
    which has other storage, is observed and written down). QR decode: no independent QR decoder is in the toolchain (checked: none in `node_modules`, no zbar or
    cv2), and Chromium's `BarcodeDetector` is not available in headless Linux, so "the QR decodes to exactly the link" is this manual scan, plus the encoder's
    own tests (`test-e2e.ts` encodes the link and checks the matrix size and version; not a decode) and criterion 8 (the page's QR path equals the pure `qr.ts` output).

## Test vectors

Computed with Python `cryptography` (HKDF-SHA-512) from `eds-quarkus/src/main/webui/src/e2e/vectors.json` (member
`073dcc8f-ffa6-4cda-8d61-09ba9441e78e`); the R2 reviewer recomputed `k` independently and got the same:

| value | form |
|---|---|
| account key | `ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8` |
| vault salt | `wMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t8` |
| label | `eds-e2e/v1/vault|073dcc8f-ffa6-4cda-8d61-09ba9441e78e` |
| `k` = HKDF-SHA-512(account key, vault salt, label) to 32 bytes | `Kg-t92-pDC8tWdskxkxW-uzSfhWjsyIesEEgWfPFLAg` |
| link of the vault key (address `https://eds.example/`) | `https://eds.example/#device=k1.Kg-t92-pDC8tWdskxkxW-uzSfhWjsyIesEEgWfPFLAg` |
| old-form link, for contrast | `#device=ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8` |

`k` and the link are not yet in `vectors.json`; the implementer adds `vaultKey` and `vaultKeyLink` to `vectors/e2e-v1.py`, regenerates, and
makes the S1 vector the same way. REQUIREMENT for the S1 vector (so Tolk, T9, can implement p1 from the file alone, with no reading of the TypeScript): `vectors/e2e-v1.py` fixes
the member id above, `k` above, a code (the 12 symbols as shown, with hyphens, and the canonical string), a salt (16 bytes), a nonce (12 bytes), and writes, each byte string as hex
AND as Base64url without padding: the LABEL string `eds-e2e/v1/device-link|073dcc8f-ffa6-4cda-8d61-09ba9441e78e` (and its SHA-256), the PBKDF2 key (32 bytes), the 4-byte tag, the salt,
the nonce, the 44 bytes of AES-GCM output split into ciphertext (32) and GCM tag (16), `sealed` (60 bytes = nonce, ciphertext, GCM tag, the layout of the wire format), and the full
`#device=p1.<salt>.<tag>.<sealed>` link with `https://eds.example/`; a second positive case: the same code typed in lower case with blanks, with `0` for `O` and `1` for `I` where
the code has them (the vector code is chosen to contain an `O` and an `I`), gives the same key and the same plaintext. The generator uses Python `cryptography`
(`PBKDF2HMAC(SHA512, 32, salt, 600000)` and `AESGCM`), a different implementation from Rune's Web Crypto, and `scripts/test-e2e.ts` reproduces the file byte for byte. Negative vectors:
criterion 2 (k1 and old form: `+`, `/`, padding, a non-canonical last character, lengths 42 and 44, a `k2.` tag) and criterion 4 (p1: wrong code, tag of another member id, 11 and 13
symbols, a symbol outside the alphabet such as `8` or `9` (`0` and `1` are accepted, see item 1), lengths of salt, tag and sealed, a non-canonical last Base64url character of each
field, padding, a damaged sealed). Go: the Tolk implementer uses `crypto/pbkdf2` of the standard library (go 1.26, already used in `eds-cli/internal/config/config.go:292`, `pbkdf2.Key(sha512.New, code, salt, 600000, 32)`),
`cipher.NewGCM` and `base64.RawURLEncoding.Strict()` (which rejects padding, `+`, `/` and non-zero trailing bits, like the check of item 1), and shows his output against the same file
before T9 claims it (not verified here).

## Risks and what could be wrong with this note

- A QR on a screen can be photographed by someone beside the person; the text says "from this screen".
- No revocation and no expiry: a lost phone that had the key keeps it; the answer is new keys (a new account key and pair, Administrators repair
  the room keys), after which every card is out of date. Only C can remove one device. Written in SECURITY.md (D2).
- History and sync: a scanned QR opens the link in a browser which records it before Rune removes it; S1 avoids this on the message path, the
  QR path accepts it, as an invitation does, but a card never expires. The other exposures of the QR path (SECURITY.md row): the phone's Camera or Lens
  banner shows the full URL; Android scanners and Chrome may send the URL to Safe Browsing or visual search (not verified whether the fragment is
  included); iCloud Tabs, Chrome sync and the browser's history hold `#device=k1.` before Rune's `replaceState`, and session-restore or "recently
  closed" copies written earlier stay (criterion 11 limits itself to the tab's session history); a photographed or screenshotted screen. The dialog
  text "from this screen" covers only the last.
- The sealed blob of a p1 link in `sessionStorage` (item 5) is ciphertext; it is an offline oracle for the code, the same one the link in the
  browser's history already is. It is cleared on success, on the person's own logout, 30 minutes after the login and when the tab closes. A p1 link shows a 32-bit hash of the member id
  (the tag); said in SECURITY.md.
- A device with `k` instead of the account key cannot make the account form; a later feature that re-wraps the vault with the same account key
  (a passphrase wrap D) makes every `k` stale, and cards must be made again. Said in E2E.md.
- Safari's seven-day rule (R-DEVKEY-1) removes `k` too: any other device that holds the keys makes a new card (D8). That is the reason for D8.
- iOS opens a scanned link in the default browser; each browser and the home-screen app have their own storage.
- A lying stone that serves a changed Rune gets the card when the dialog shows it: the written limit (SECURITY.md).
- D8 (decided) keeps `k` as an EXTRACTABLE key in IndexedDB on every device that received a card. What it costs, honestly: (1) script running in
  Rune can read `k` straight from IndexedDB, without a Session and without fetching the vault, while the HKDF account key of a first device
  cannot be read out; (2) but any script running in Rune already could derive `k` today: it has the Session, reads the vault with its salt, and
  the label is fixed (F4), so for that attacker the capability is the same and only the effort drops (no Session, no request to the stone);
  (3) it does not protect against a stone that serves a changed Rune, as before; (4) a copy of the browser profile files may yield `k` more
  easily than a non-extractable key (not verified, F4), and with the vault from a database copy that gives the private key; (5) the benefit:
  any device that holds the keys can make a card, so a Safari wipe or the home-screen app is repaired from any device, without the written key.
  SECURITY.md says so in the same row as the card.
- The hour figures of B, C, D, F are estimates, not prototypes. `deriveKey` with `extractable true` was run in Node only.

## Estimate

About 67 hours (restated 2026-12-13 after R2 round 4; 61 h after round 3). Round 4 adds: the single in-flight promise of `unlockPending()`, its Node test and click case 30, 1.5 h; `afterKeys` for the hint, the code dialog and the notice, the already-open check and the `dismissed` rules by close kind, 1.5 h; the timer rules of the held `k` (remaining time) and the open-the-link-again text, 0.5 h; harness work (iPhone user agent plus standalone override, ending a session on the stone, offline emulation helper with waiting for the probe), 2.5 h; click cases 28 widened and 29 reduced, 0 h net; total 6 h. The paragraph below is the round 3 text, whose total is now 67 h.

About 61 hours (restated 2026-12-13 after R2 round 3; 55 h after round 2; the 45 h the owner approved with D8 and D9 did not yet count the p1 wire format and its vector, the
pending sealed blob and its lifecycle, the card guard, the per-device S2 flag, the PWA paste route, and the click cases). The 55 h were planned as 49 plus 6 for review. Round 3
adds, counted one by one: the pending store's rules (explicit logout only, expiry from login, a held key kept after an indefinite result, the `dismissed` flag, the module-variable
fallback) and the order in the login path 2; strict canonical Base64url, the `0`/`1` substitution, the injected KDF seam and the larger vector file with its negative cases 1.5; the
locked-text routing through one helper (four texts in `rooms.ts` and `new-room-dialog.ts`) and the hint after mount 1; the dialog's code-after-copy flow and field attributes 0.5; the
S2 `pagehide` rule 0.5; seven more click cases (criteria 22 to 29, about 30 minutes each on the existing base) 3.5; documents 0.5; minus the dropped half of criterion 12 and the
test hooks that never existed 1.0; that is 8.5 less 1.0, about 7, of which one hour falls inside the review allowance that was already there: 61 h. The reviewer said 58 to 62; the
upper-middle holds because six of the seven added click cases need their own fresh-profile set-up. The plan: module and S1 with the p1 format and its vector 10.5; store, unlock,
card guard (`cardSource`, no overwrite), the login-order fix against the reload (H1), the pending store 12; the reader 3; dialog, QR, `SecretClipboard`, the notice after mount, the
hint after mount 7; S2 with its own variable, flag and fallback 4.5; texts and i18n 2; documents (E2E.md, RUNE.md, SECURITY.md, the D8 knock-ons, on top of R-DEVKEY-1's versions) 5.5;
click harness with two fresh profiles, the language case and the cases of criteria 8 to 15 and 22 to 29 (about 35 minutes each once the base is there) 10.5; R2 and code-review
rounds until no finding is caused by this change (two rounds at least) 6. No load test. One manual check on an iPhone and on Android (30 minutes). Dependency: R-DEVKEY-1 is in
progress in its worktree (`src/device-storage.ts` and the locked-state text exist there, not yet merged); the click steps cannot run before it has landed; the Node part can be
built first. Others: B-stone 45 h plus a load gate, B-settings 28 to 34, C 60 to 80, D 14 to 18, E 6 to 8, F 20 to 26.

## Needs an owner decision

- D1. A stone change for pairing (B-stone), to be decided before the 2.0 freeze? Default NO: build A; a later additive frame is a contract
  change that would then need a migration of the contract.
- D2. DECIDED 2026-12-13 (owner, accepted as the default): a card is a bearer secret for the vault key (the QR on the screen, or the code-sealed link), with no revocation and no
  expiry; an operator with the database and the card has everything. Why: the alternatives that remove the bearer secret (B pairing, F offline pairing) need both devices at the same
  time, which the story (home Firefox closed at the office) does not allow, and C (revocation) is 60 to 80 h and a new vault format. The SECURITY.md row says so, with the QR-path
  exposures and the S1 numbers. Rejected: a card that expires (nothing in the stone or the vault can enforce it) and a card that is only valid once (no state to hold it).
- D3. DECIDED 2026-12-13 (owner, accepted as the default; it also follows from D9): S1, the message sealed under a code, ships in 2.0. Why: without it desktop Chrome and the iOS
  home-screen app have no route, and the plain link would let an operator with a database copy and a channel read everything. Rejected: a plain copyable link behind a warning
  (D9), a code also for the QR (D9), S1 in 2.1.
- D4. S2 in 2.0? Default YES (opt-in, per-device flag, item 7).
- D5. Order for 2.1: F (offline pairing), D (passphrase words), C with PQC-1. Default F, D, C.
- D6. "Download recovery key" (E) in this ticket? Default NO, 2.1.
- D7. Tolk T9 reads `k1.`, the old form and the `p1.` form, pasted (the vector requirement of item 1 is what lets it)? Default YES.
- D8. DECIDED 2026-12-13 (owner, accepted as the default): a device that received a card can make a card, so it stores `k` extractable.
  Why: Firefox (account key), Chrome and the iPhone's Safari all get cards; a Safari wipe or the home-screen app (empty storage) is fixed from ANY
  device that holds the keys, and no recovery key is needed while one device is left. What it costs: see Risks (script in Rune reads `k` from
  IndexedDB with no Session; any script in Rune could already derive `k`; a profile copy may yield it more easily). The key-kind matrix in E2E.md
  and the SECURITY.md row say so plainly. The alternative (non-extractable `k`, only account-key devices make cards) was not chosen.
- D9. DECIDED 2026-12-13 (owner, accepted as the default): the link is shared as a QR code on the screen, with no code, and a "send it as a
  message" path which is always sealed under a short code (S1), with no plain copyable link. Desktop Chrome, with no scanner in Rune, uses the
  message path. Rejected: a plain copyable link behind a warning, and a code for the QR too.

## R2 round 1 (applied, 2026-12-13)

Verified in the code and applied: H1 (`main.ts:88-96` and `account-settings.ts:86-94`: reload on a language or clock difference; fixed by
unlocking before the reload decision, criterion 4), H2 (a card's key is non-extractable and can neither export nor derive; D8), H3 (dialog text,
operator row, three limits; D9; S1 no longer droppable), M1 (`SecretClipboard`), M2 (`k1.`), M3 (the profile sentence dropped), M4 (`forgetKeys()` and
the reload), M5 (option F added; the entropy of D corrected to 11 bits a word), M6 (member id as associated data; the oracle stated), M7 (three
messages; erasing rule), M8 (45 h), L1-L7 (criteria 3-6, 11, the key-kind matrix). Rejected: none in substance. Softened: the reviewer's GPU
figures are quoted as estimates, not verified; criterion 6 may fall back to the manual check if the toolchain has no independent QR decoder.

## R2 round 2 (applied, 2026-12-13; every claim checked in the tree before it was applied)

Verified (file:line) and applied: 1 (the S1 path loses its code across the reload: `main.ts:89` `loadAccountSettings()`, `:93-95` `location.reload()`,
the keys dialog exists only after `eds-app` mounted; fix: the sealed blob is kept in `sessionStorage` across the reload, item 5), 2 (a typo must not
burn the only copy: blob kept to success, logout or 10 minutes; take-and-clear synchronous, because `render()` runs on login, `eds-logout`,
`UNREACHABLE`, `REACHABLE`, `hashchange`, `main.ts:38-46`), 3 (the member id is only associated data, `convention.ts:208-221`, so one GCM failure
cannot tell the two cases; a clear 4-byte tag is added; the wire format is now specified), 4 (an iOS home-screen app has its own storage, the
camera opens Safari; route: paste the sealed link into the locked-state field; a card never overwrites a key that opens the vault), 5 (`forgetKeys()` is
called from `EdsApp.disconnectedCallback`, `components/app.ts:378`, which runs on every `render()` that replaces the app, not only at logout;
`session.ts:122,148` fire `eds-logout`), 6 (a card-receiving device keeps `k` in IndexedDB after logout: SECURITY.md row), 7 (`identity.ts` keeps `vault`
private, so `canMakeCard` needs an export and `keyState() === 'ready'`), 8 (stale D8 texts: `E2E.md:208-209`, `RUNE.md:1076` and `:1096`, the header
of `e2e/device.ts`, the header of `e2e/identity.ts`; the reviewer named four, I found `RUNE.md:1076` as a fifth), 9 (numbers: I re-ran PBKDF2-SHA-512 with
600000 rounds in Node on this box: 348 ms a guess on one core, the reviewer measured 304 ms; the GPU rate is RECALLED, not measured), 10 (QR-path
exposures listed), 11 (`qrSvg` puts its label into `aria-label`, `qr.ts:410`; the link must not be the label; the svg is removed on close), 12 (the
locked-state text of R-DEVKEY-1 is `R-DEVKEY-1.md:109-115`; one shared sentence, item 8), 13 (notices need the app, `clearNotices()` at
`components/app.ts:374`), 14 (stale text), 15 (criteria), 16 (estimate), 17 (autonomy).
Corrected: finding 4 says R-DEVKEY-1 M4 names "no route into the PWA"; the route in this note is the pasted sealed link, and the k1 QR link can
also be pasted if a person has it as text, but D9 offers no copyable k1 text, so the message path is the only one. Finding 1 recommends a blocking
code screen before `loadAccountSettings()` (a); I took the other option the reviewer allows (b, the sealed blob across the reload) and say why in item 5.
Finding 9 says 10 characters are acceptable; I decided 12 (item 5 of "The default and the stricter modes").
Finding 16: the reviewer says 50-55 h; after counting the six added click cases and the second R2 round the estimate is 55 h (see "Estimate").
Rejected: none. Not checkable here (reviewer's list stands): browser, iOS, Android behaviour, GPU rates.

## R2 round 3 (applied, 2026-12-13; every claim checked in the tree and in the R-DEVKEY-1 worktree before it was applied)

The review file held only the headline (majors: 1 clearPending on `eds-logout`/`sessionEnded`, 2 the R-DEVKEY-1 collision and the stale "no R-DEVKEY-1 exists"); the rest was taken from the coordinator's list. Each was checked.
Verified and applied: 1 (`session.ts:116-123` `logout()` and `:146-149` `sessionEnded()` both dispatch `eds-logout`, and a 401 reaches `sessionEnded()` through `errorMessage`, `:177`; so the pending store
is cleared only on success, expiry and the person's own `logout()`; criterion 22); 2 (R-DEVKEY-1 exists: worktree HEAD `08eeac49`, and its uncommitted E2E.md, RUNE.md, SECURITY.md and click.ts edits collide with item 8;
the three stale statements are replaced and item 8 refers to wording, "re-grep after R-DEVKEY-1 merges"); 3 (five copies of the locked text in the code, not four: `e2e/rooms.ts` :211, :290, :307, :459 and
`components/new-room-dialog.ts:28`; :307 and :459 also run with state `none`, so one helper appends `LOCKED_HELP` only in state `locked`; the hint after mount is needed because `unlockPending()` runs `loadKeys()` before
`eds-app` mounts, the mount-time `loadKeys()` then changes no state and `changed()` (`identity.ts:37`) fires no event; item 9); 4 (`bytes.ts:15-23` `fromB64u` trims and accepts `+`, `/` and padding: canonical check
needs regex and round trip; the tag leaks a 32-bit hash of the member id: one SECURITY.md line; `p2` for a new iteration count; `0`→`O` and `1`→`I` accepted, `8` and `9` rejected, with a vector case;
no copy button for the code and the code shown after the link was copied or shared; the vector file lists label and per-field Base64url; Go `crypto/pbkdf2` of the standard library, already used at
`eds-cli/internal/config/config.go:292`, `eds-cli/go.mod:3` is go 1.26.0); 5 (`session.ts:23-36` already guards `sessionStorage`; fallback to a module variable; clock from the login, 30 minutes; `dismissed`; field attributes;
focus; `unlockPending()` after the `mustChoosePassphrase` branch, which refuses the stone's calls until a passphrase is chosen: verified in `main.ts`; indefinite results do not burn the held key); 6 (`pagehide` with `persisted === false` only);
7 (criteria: the paste-on-ready half of 12 dropped because a ready device has no locked field; hooks that do not exist replaced; 14 "same tab"; injected KDF seam; criteria 22 to 29 added); 8 (estimate 61 h);
9 (estimate paragraph numbering, the old-form link on a ready device is discarded like any card, extraction by the first `#device=[A-Za-z0-9_.-]+` match).
Corrected: the coordinator says four locked texts; there are five (above), and the help sentence is conditional on the state. The reviewer's 58-62 h: 61 h after counting (see "Estimate"). The 10-minute clock became 30
minutes from the login for the sealed blob (reason in item 5); the plain `k` in memory keeps 10 minutes. "No copy button for the code" is decided as stated in item 6, with its honest limit (it does not prevent a person
from typing both into one message).
Rejected: none. Not checkable here: browser, iOS, Android behaviour, GPU rates, the German texts.

## R2 round 4 (applied, 2026-12-13; every claim checked in `main.ts`, `identity.ts`, `components/app.ts`, `keys-dialog.ts`, `driver.ts`; `session.ts`, `device.ts`, `bytes.ts` not re-read for this round)

Verified and applied: 1 MAJOR (`main.ts:25-46`: login, `eds-logout`, `UNREACHABLE`, `REACHABLE` and `hashchange` all call `render()`; `unlockPending()` and `restorePending` do not exist yet, so this is design: one in-flight promise returned to every concurrent caller, cleared when it settles; Node test and click case 30); 2 MAJOR (`app.ts:245` and `identity.ts:37` as the reviewer says; new item 9a, `afterKeys` called from the mount `loadKeys()` and from the `KEYS_CHANGED` listener, notice flag shown from there, `.catch` kept and the trigger independent of success); 3 (`keys-dialog.ts:125` `document.body.append(dialog)`; opener returns early if a keys dialog is open; Close and Escape set `dismissed`, a success close does not; the main tree has no separate Escape handler, the native `close` event covers it); 4a, 4b, 4c (item 5); 5 (`driver.ts` has raw `send()` and `hold()` but no UA, `matchMedia` or standalone override: harness work listed before the criteria; 29 loses the wall-clock claim; criteria 9, 28 widened; 30 added).
Corrected: nothing. Rejected: none. Not checkable here: browser behaviour of Escape and `PageTransitionEvent` in Chromium, iOS.
`offerHomeScreenHint` is R-DEVKEY-1's (worktree only, not in the main tree; not re-read this round); item 9a uses that name and the implementer re-reads after the merge.

## What I verified and what I could not verify

Verified (read in the tree): `device.ts`, `convention.ts` (`importAccountKey`, `hkdf` with `false`, `seal`/`open`, `sealVault`, `openVault`, `deviceLink`,
`parseDeviceLink`), `bytes.ts` (`toBase32`, `fromBase32`: case, blanks and hyphens ignored; `fromB64u` trims and accepts `+`, `/` and padding, `bytes.ts:15-23`), `identity.ts`
(`unlockKeys`, `createKeys`, `loadKeys`, `forgetKeys`, private `vault`), `main.ts:38-46` and the login path of `render()` (the renders, `mustChoosePassphrase`, `loadAccountSettings`, the
reload), `account-settings.ts:86-94`, `session.ts:116-123` (`logout()`) and `:146-149`, `:177` (`sessionEnded()`, a 401 from `errorMessage`), `keys-dialog.ts:19-28`
(`SecretClipboard`), `components/app.ts:367-380` (`forgetKeys` in `disconnectedCallback`), `qr.ts:402-410`, the invitation reader, E2E.md, FEATURES.md, SocketHub, R-DEVKEY-1 (it
exists: worktree `.claude/worktrees/agent-a29877878408f407a`, HEAD `08eeac49` on top of `67189749`, with uncommitted edits of E2E.md, RUNE.md, SECURITY.md and `scripts/click/click.ts`;
read there, read-only, 2026-12-13: `src/device-storage.ts`, `src/device-wiring.ts`, `components/app.ts:233`, `keys-dialog.ts:103`, `notices.ts`), `scripts/click/click.ts:2721`,
`eds-cli/go.mod:3` (go 1.26.0) and `eds-cli/internal/config/config.go:14,292` (`crypto/pbkdf2` of the standard library is already used), and that `scripts/` has no Node test that
loads `identity.ts` (only `flow/` and `click/` do). Run in Node 22: `exportKey` on a non-extractable HKDF key fails; a derived AES-GCM key with `extractable true` exports 32 bytes and
the imported copy decrypts; (the R2 reviewer) a non-extractable imported `k` can be neither exported nor used for `deriveKey`; the vector `k` was computed in Python and recomputed by
the reviewer; PBKDF2-SHA-512 600000 rounds: 348 ms (me) and 304 ms (reviewer) a guess; (R2 round 3 reviewer) 296-354 ms in Node 24, 340-380 ms in headless Chromium.

Could not verify: any behaviour in Safari, Firefox, Chrome, iOS or Android (no device); the iOS camera and the fragment; whether Android scanners send the
fragment to a server; GPU speed against S1 (figures are recalled orders of magnitude); the hours of B, C, D, F; the German texts by a native eye; any
build or test of the tree; messenger policy for links with fragments; whether the browser profile holds the bytes of a non-extractable key (believed,
not verified); Go (`crypto/pbkdf2`, `cipher.NewGCM`, `base64.RawURLEncoding.Strict()`) producing the p1 vector (believed, to be shown by the Tolk implementer against `vectors.json`).
