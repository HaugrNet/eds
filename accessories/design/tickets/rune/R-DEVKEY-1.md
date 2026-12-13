Ticket:     R-DEVKEY-1: the account key on a device that loses its browser storage (Safari after a quiet week), and a prompt that says what happened
Why:        Rune keeps the E2E account key of a person in the browser (IndexedDB), and the list of known chambers in localStorage. Safari
            on iPhone and iPad deletes the script-writable storage of a site after seven days of Safari use without the person touching
            that site. The person then opens Rune, logs in, and the chambers are closed: "Recovery key needed". Nothing says why, nothing
            suggests how to avoid it, and a person who never wrote the key down cannot get in on that device. Owner principle
            (2026-12-13, autonomy before prompts): chambers must work on their own; a key prompt is for the security-minded, not what a
            regular person meets every other week.
Scope:      Rune only (eds-quarkus/src/main/webui): a new small module for the pure rules, one notice at startup, one call at the
            moment the key is kept, the text of the locked state, tests, documents. Not the stone, not Tolk, not the model, not the
            contract, no migration. Nothing here touches the freeze of the 2.0 schema.
Relevance:  fix/feature for normal use (a family on iPhones; no hostile Member; the key is not lost for good if it was written down, but
            a regular person did not). Small.
Budget:     4 hours; no load test (no limit, stream or HTTP change); the Node tests and the tsc/i18n build are the gate; one click step;
            one manual check of the owner on a real iPhone.
Acceptance (owner, 2026-12-13, request): a one-time hint on iOS Safari outside the home-screen app, dismissible and remembered, in German;
            a request for persistent storage that fails softly; a friendlier prompt when the key is missing on a device that had it
            before; the documents say it; Node tests for the pure logic, click steps where a browser can show it, and a list of what only
            a real iPhone can show.

## What the code does today (checked on this tree, 2026-12-13)

1. Where the key lives. `e2e/device.ts`: database `rune-keys`, store `accounts`, key by member id, a non-extractable CryptoKey
   (`keepAccountKey`, `accountKey`); the chambers this device has seen in `localStorage` `rune.chambers.<memberId>` and the keys
   of other members in `rune.keys.seen.<memberId>`. All of it is script-writable storage, which is what Safari's seven-day rule
   deletes. Nothing in the code asks for persistence: `navigator.storage` is not used anywhere (grep: no `persist`, no `standalone`,
   no `display-mode` in `src`, `public`, `index.html`, `styles.css`).
2. What Rune knows at a login. `e2e/identity.ts` `loadKeys()` reads the person's own member record from the stone. The stone holds
   `publicKey` and `vault` once the person has made keys. If both exist and `accountKey(memberId)` finds nothing on this device (or the
   vault does not open with it), the state is `locked`; if the stone has no key and vault, the state is `none`. So Rune ALREADY
   knows, from the stone and not from the cleared storage, that keys exist somewhere and this device lacks them. It cannot know
   whether this device ever had the key (a new device and a cleared device look the same), and it cannot know why. Nothing is to
   be inferred beyond that, and nothing new is needed from the stone.
3. What a regular person sees today in the state `locked` (this is the real state of the person after Safari cleared the storage):
   - the account menu (`account-menu.ts:107`) shows the item "Keys for chambers..." with the label "Recovery key needed";
   - a chamber opened shows its chat blocked, the status line of the chat pane (`chat-pane.ts:283-284`) ends with the link
     "Enter recovery key" (in German "Wiederherstellungsschluessel eingeben"), which opens the keys dialog;
   - the keys dialog (`keys-dialog.ts:99-108`) says: "You have keys for chambers, but this device does not have them yet. Enter your
     recovery key, which you wrote down when the keys were made.", one field "Recovery key", the button "Unlock". The field takes
     the 52-letter recovery key, or a `#device=...` link pasted whole (`identity.ts:139`);
   - "New room" with the chamber option says "This device does not have your keys yet. Enter your recovery key first, under your
     name in the menu." (`new-room-dialog.ts:27`).
   Nothing says that this can happen after a quiet week, that the key is not lost, or where a device link comes from.
   A first-time device and a cleared one read the same, and both read as if the person had done something wrong.
4. The device link, which the documents mention. `E2E.md` ("The Member's keys") says the device that has the key "shows it as a link
   and QR code" (`<address>#device=...`). `RUNE.md` (phase E3, "Differs from the plan") says Rune "has no page which shows or scans a
   link", and the code agrees: `deviceLink()` (`e2e/convention.ts:186`) is called by nothing outside the tests, the account key is
   non-extractable so Rune could not show it again, and a `#device=` in the address bar is not read on load (`test-safety.ts:416`
   pins that the invitation reader leaves it alone). A link can only be PASTED into the keys dialog, and only Tolk or another
   program could have made one. **For a regular person on Rune the written-down recovery key is today the only way back.** E2E.md and
   the sentence of the owner's request ("or opens a device link") say more than Rune does; this note corrects the text (D1) and
   does not build a link page (Q4).
5. The manifest. `public/manifest.webmanifest` has `display: standalone`, icons incl. maskable, `start_url ./`; `index.html` links
   it and an apple-touch-icon; `main.ts:106` registers `sw.js`. So Rune can be added to the home screen, and Safari then shows it as
   a web app with its own counter, but nothing tells the person.
6. Notices. `components/notices.ts` `notice(text, actions, seconds, key)` is a card in a corner over the panes (`role=status`,
   `aria-live=polite`, class `notice-card`, buttons with text, no inline style); `seconds` 0 keeps it until closed. Used by calls.

## Requirement (L1)

- Must hold: (a) a person on iOS Safari in a normal tab who HAS chamber keys (state `ready` or `locked`) is told once that Rune
  works best as a home-screen app, and why; the hint can be closed and does not return on that device; (b) Rune asks the browser for
  persistent storage once the device holds an account key, and a refusal, a missing API or an exception changes nothing visible;
  (c) the locked state says what is known (the account has keys; this device does not hold them; that happens on a new device and
  when the browser removed the data of the site), names the two ways in that exist in Rune (the recovery key as written down; a
  device link pasted into the same field) and never claims why this device lacks the key.
- Must stay: nothing about keys is sent to or asked from the stone beyond what `loadKeys()` reads today; no passphrase or key prompt
  is added; the prompt for the recovery key stays an opt-in path (a person who never opens a chamber is not asked); Chromium, Firefox,
  desktop Safari, Android show no hint; a hint is never shown to a person without keys; no new flag in the model.
- Not in this ticket: a page which shows or scans a device link (Q4); Safari cookie behaviour; any backup of the key into the stone
  (rejected before, E2E.md "A list of the account's chambers in the vault" and the passphrase wrap: they make a prompt the default).
- Tolerated: Safari may delete the data of a person who ignores the hint; the person then uses the recovery key.

## Solution (L2)

Rune-only; no stone change, no model change, no contract change.

1. New module `src/device-storage.ts`, pure functions with injected values, no DOM access in the tested part:
   - `iosSafari(env)` where `env = { userAgent, platform, maxTouchPoints }`: true for iPhone, iPad, iPod user agents, and for an iPad
     that presents as Mac (`platform` "MacIntel" with `maxTouchPoints > 1`); false when the agent names another browser on iOS
     (`CriOS`, `FxiOS`, `EdgiOS`, `OPiOS`, `DuckDuckGo`, `GSA`, `Instagram`, `FBAN`, `FBAV`, `Line`) (Q1 says what the default does
     with those); false for Mac Safari, Android and everything else.
   - `standalone(env)` where `env = { navigatorStandalone, displayModeStandalone }`: true if `navigator.standalone === true` or
     `matchMedia('(display-mode: standalone)').matches`.
   - `shouldHint(state)` where `state = { env, keys: 'none'|'locked'|'ready', dismissed: boolean }`: `iosSafari && !standalone && keys !== 'none' && !dismissed`.
   - `hintDismissed(storage)` and `dismissHint(storage)`: key `rune.hint.home-screen` in localStorage, value `'1'`; a storage which throws
     counts as not dismissed on read and does nothing on write (so a broken storage means the hint may come again each load: acceptable,
     the hint is one card).
   - `requestPersistence(storageManager)`: `async`, returns `'granted' | 'denied' | 'unavailable'`; calls `persisted()` first, then `persist()`
     only if not yet persistent; every error and a missing method give `'unavailable'`.
   A thin part (`main.ts` or `app.ts`, a few lines) reads the real `navigator` and wires them.
2. When. (i) Persistence: right after `keepAccountKey` has stored a key (`createKeys`, `unlockKeys` in `identity.ts`) and once after
   `loadKeys()` reaches `ready`, never at page load for a person without keys, never from a button. Browsers decide on engagement or
   on install; asking at the moment the key lands is the moment the answer matters, and it needs no prompt of Rune. No text on denial.
   (ii) Hint: when the key state becomes `ready` or `locked` (the existing `KEYS_CHANGED` event and the first `loadKeys()` in `app.ts`
   already tell it), and `shouldHint` holds. It is a `notice(...)` with `key 'home-screen'`, `seconds 0`, one action "Verstanden / Got it"
   style button which calls `dismissHint` and closes, and the notice's own Close which also dismisses (the Close of a notice is
   generic; the card is given an action "Nicht mehr zeigen" and a plain Close which only closes it for this page: Q2 default is that
   BOTH remember, because a hint which returns after Close would be nagging).
   Do not show the hint on the login page, in a dialog, on the phone layout differently: the notice region already fits a phone
   (it is the card used for calls); it must not cover the composer of the chat (check at 390 px).
3. Texts (all `t('literal')` with a key in `i18n/de.json`; `check-i18n.mjs` enforces it; no inline styles, the CSP of Rune allows none):
   - hint, German: "Tipp fuer iPhone und iPad: Safari loescht die gespeicherten Daten einer Seite, wenn du sie eine Woche lang nicht
     oeffnest. Dann fragt Rune dich noch einmal nach dem Wiederherstellungsschluessel. Fuege Rune zum Home-Bildschirm hinzu (Teilen,
     dann \"Zum Home-Bildschirm\"), dann passiert das nicht so schnell." The English key: "Tip for iPhone and iPad: Safari removes
     the stored data of a site that you did not open for a week. Rune then asks for your recovery key again. Add Rune to your home screen
     (Share, then \"Add to Home Screen\") and this happens much less." (The German in the final text uses real umlauts, as `de.json` does.)
     Wording is careful: "may", not "will" ("kann ... noch einmal fragen"), because what Safari does is not tested here (Risks).
   - buttons: "Nicht mehr zeigen" / "Don't show again"; Close is the existing one.
   - the locked state, in `keys-dialog.ts` and the chat status: the first sentence of the dialog becomes "Your account has keys for
     chambers, but this device does not hold them. That is so on a new device, and it can happen when the browser removed the stored
     data of this site. Enter the recovery key you wrote down when the keys were made, or paste a device link of another device." German:
     "Dein Konto hat Schluessel fuer Kammern, aber dieses Geraet hat sie nicht. Das ist bei einem neuen Geraet so, und es kann
     vorkommen, wenn der Browser die gespeicherten Daten dieser Seite geloescht hat. Gib den Wiederherstellungsschluessel ein, den du dir
     beim Erstellen der Schluessel notiert hast, oder fuege den Geraete-Link eines anderen Geraets ein." (umlauts in the real file.)
     The sentence states what the stone shows (vault present) and offers a cause only as "can", never as "was". The chat line keeps
     "Enter recovery key" and its button; no new prompt anywhere; the label "Recovery key needed" in the menu stays.
   - Not claimed: "Safari deleted your key"; "your key is lost" (it is not if written down).
4. Phone and other browsers: the hint is decided by `shouldHint`; on a desktop browser, on Android, in the standalone app it is false
   by construction. On the phone layout (<= 560 px, `styles.css:113`) the notice card is the same element used for call notices.
5. Documents (D1-D4, in the same commit as the code):
   - D1 `E2E.md` "The Member's keys": correct the device-link bullet to what Rune does (accepts a pasted link or the key; shows no link);
     add a bullet "A device may lose its storage": Safari's seven-day rule, home-screen app, persistent storage requested, what the prompt
     says; state that the stone never learns this and that no backup of the account key goes to the stone.
   - D2 `RUNE.md`: a paragraph in "Rooms and chambers / What Rune does" on the hint, `persist()` and the locked text; in the E3 "Differs
     from the plan" one line that the hint exists; list the manual check in "The click test" section as not covered.
   - D3 `FEATURES.md` and `README.md` only if they describe devices or keys: grep found no device text in `README.md` beyond "the
     Members' own devices hold the keys"; add one line to `FEATURES.md` where chambers and keys are told, only if such a place exists
     when this is built (the implementer checks; do not invent a section).
   - D4 `SECURITY.md`: one line that Rune asks for persistent storage and the effect on the threat model is none (it does not move any
     secret out of the device).

## Acceptance criteria (numbered, testable)

1. `iosSafari` is true for the user agents of iPhone Safari, iPad Safari (mobile agent), iPad in "desktop site" mode (Macintosh agent with
   `maxTouchPoints` 5), and false for Mac Safari (`maxTouchPoints` 0), Chrome/Firefox/Edge/Opera on iOS (`CriOS`, `FxiOS`, `EdgiOS`, `OPiOS`),
   Android Chrome, desktop Chrome and Firefox, and an empty agent. (Node test, table of agents.)
2. `standalone` is true for `navigator.standalone === true`, true for display-mode standalone, false for neither, false for `undefined`s.
3. `shouldHint` is true exactly for: iOS Safari, not standalone, keys `ready` or `locked`, not dismissed; false when any one of the four fails,
   in particular false for keys `none` and for a standalone iOS app. (Node test, the full truth table of the four inputs: 16 rows.)
4. `dismissHint` then `hintDismissed` is true; a storage which throws on read gives false and on write does not throw; a stored value other
   than `'1'` counts as not dismissed.
5. `requestPersistence` returns `'granted'` when `persisted()` is already true (without calling `persist()`), `'granted'` or `'denied'` as
   `persist()` answers, and `'unavailable'` for a missing manager, a missing method, a thrown error and a rejected promise; it never throws.
6. `persist()` is called after the account key was stored (`createKeys`, `unlockKeys`) and once after `loadKeys()` reaches `ready`, and
   never for a state `none` and never twice in one page load (Node test with a fake manager at the wiring function; or click: the call is
   counted by a script added with `Page.addScriptToEvaluateOnNewDocument`).
7. Click (Chromium, user agent of an iPhone set with `Emulation.setUserAgentOverride` and `Emulation.setEmulatedMedia` with
   `display-mode: browser`, and `maxTouchPoints` via `Emulation.setTouchEmulationEnabled`; `navigator.standalone` is undefined in Chromium
   and is faked by a script added before load): a person with chamber keys sees the hint card; "Nicht mehr zeigen" closes it, a reload does
   not show it, and `localStorage` holds `rune.hint.home-screen`; the card's text is in German with the Rune language set to German and in
   English otherwise; the card does not overlap the chat composer at 390 px wide; the card has `role=status` ancestor and buttons reachable
   by keyboard (Tab, Enter) and the focus is NOT moved to it on appearing.
8. Click: the same person with `display-mode: standalone` emulated sees no hint; a person with no keys on the iPhone agent sees no hint;
   a desktop agent sees no hint.
9. Click: a member with keys on the stone and none on this device (a fresh profile; the existing click step of the "second device" gives
   it) opens "Keys for chambers" and sees the new first sentence; the field accepts the recovery key and the pasted link as before
   (the existing steps stay green); the sentence does not contain the words "Safari", "deleted" or "lost" in either language.
10. `de.json` has every new text, `check-i18n.mjs` passes, `tsc --noEmit` passes, no inline style or `innerHTML` is added.
11. The documents D1 to D4 are changed, and `E2E.md` no longer says that Rune shows a link; a grep of the documents for "shows it as a
    link" finds only the statement of what other programs may do.
12. Manual check of the owner (list, not an acceptance of the build): see "Not testable without a real iPhone".

## Test vectors (for criteria 1 to 3)

| user agent (shortened) | platform | touch | standalone | keys | dismissed | hint |
|---|---|---|---|---|---|---|
| `Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) ... Version/17.5 Mobile/15E148 Safari/604.1` | iPhone | 5 | no | ready | no | yes |
| same | iPhone | 5 | no | locked | no | yes |
| same | iPhone | 5 | no | none | no | no |
| same | iPhone | 5 | no | ready | yes | no |
| same, `navigator.standalone` true | iPhone | 5 | yes | ready | no | no |
| same, `display-mode: standalone` | iPhone | 5 | yes | ready | no | no |
| `Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) ... Version/17.5 Safari/605.1.15` | MacIntel | 5 (iPad as Mac) | no | ready | no | yes |
| same | MacIntel | 0 (a Mac) | no | ready | no | no |
| `... (iPhone; ...) CriOS/126 Mobile/15E148 Safari/604.1` | iPhone | 5 | no | ready | no | no (Q1) |
| `... (Linux; Android 14; Pixel 8) ... Chrome/126 Mobile Safari/537.36` | Linux armv8l | 5 | no | ready | no | no |

## Not testable without a real iPhone (manual check for the owner, after the build)

M1. That Safari really removes `rune-keys` and `localStorage` after seven days: cannot be waited for or emulated; WebKit's blog says it
    (webkit.org/?p=10218), and I did not test it. The owner can check the other half: add to home screen, log in, make a chamber key, and
    after eight days of use of Safari only, open the app: the key should still be there (the home-screen app has its own counter).
M2. That the hint card looks right in Safari at 390 px, does not sit under the home-indicator bar (`viewport-fit=cover` is set; the notice
    region may need a safe-area inset; Q3), and that the German reads well.
M3. Whether `navigator.storage.persist()` answers true in iOS Safari and in the home-screen app (support and policy differ by iOS version;
    the code reads the answer, it does not rely on it).
M4. Whether a web app added to the home screen keeps IndexedDB separate from Safari's: it does on iOS (the app starts with its own
    storage), so a person who adds Rune AFTER making the key must use the recovery key once in the app. The hint should say that? Q5.
M5. Whether the `display-mode: standalone` query and `navigator.standalone` agree in iOS versions in use.
M6. Whether the JS-written cookies of the WebKit bugzilla 237350 matter: Rune stores no cookie; not relevant, listed only so nobody
    looks for it.

## Risks and what could be wrong with this note

- The seven-day rule is from WebKit's blog; I did not test it on a device and the rules change by iOS version (the exceptions for
  home-screen apps and for first-party domains are described, bugzilla shows conflicting reports). The texts say "kann", not "wird".
- A person who adds Rune to the home screen after making the key gets a fresh storage in the app (M4): the hint could make the first
  experience WORSE (a key prompt right away). Hence Q5: the hint says so; or the hint is shown before the first key is made (but then it
  is shown to people who may never use a chamber). Default below keeps the hint after keys exist and says it.
- `persist()` on Safari may ask nothing, grant nothing, or be unsupported; the code is soft, nothing depends on it; it may give a false
  sense of safety in the documents: the text says "asks", not "gets".
- The iPad "desktop site" detection by `maxTouchPoints` is the common heuristic and can misfire on a touch-screen Mac (none exists today).
- In-app browsers (Instagram, Facebook) are excluded by name; an unknown one would get a hint it cannot act on (the share sheet differs).
- The Rune the owner described (open a device link) is not what Rune does (point 4 above): a regular person has only the written key;
  the hint cannot hide that. A page which shows the account key as link or QR would need an extractable key or a new wrapping, which is
  a security decision (Q4), not a cheap addition.
- Wiring `persist()` into `createKeys`/`unlockKeys` touches the key path; the call is after the key is stored and cannot throw out of it.

## Estimate

3 to 4 hours: module and tests 1 h, wiring and texts 45 min, click steps (emulation, two profiles) 1 h, documents 30 min, review round
30 min. Rune only; no stone; no load test. The manual check is 15 minutes of the owner on an iPhone.

## Open questions for the owner, with defaults

- Q1. Other browsers on iOS (Chrome, Firefox, Edge) are WebKit too and are subject to the same rule; they can add to the home screen
  since iOS 16.4. Default: hint only for Safari itself (the request said Safari), in-app browsers and the others silent; one line change
  to widen.
- Q2. Does closing the card (not just "Don't show again") remember? Default: yes, both remember; one card, once per device.
- Q3. Safe-area inset for the notice region on iPhones with a home indicator. Default: yes, add `padding-bottom: env(safe-area-inset-bottom)`
  in `styles.css` for `.notices` (a stylesheet rule, no inline style); verified only by the owner (M2).
- Q4. A page "Add a device" which shows the account key as a link and QR: not in this ticket (needs an extractable key or a re-derivation;
  a security decision, and today E2E.md claims it). Default: not now; D1 states the truth; owner may open a ticket. Until then the
  recovery key written down is the only way back on Rune, so the hint matters.
- Q5. Should the hint say that an app added AFTER the key was made starts empty and asks for the key once? Default: yes, one sentence:
  "Die App auf dem Home-Bildschirm hat einen eigenen Speicher: du gibst den Wiederherstellungsschluessel dort einmal ein." Without it the
  advice can look like it caused the very prompt it should prevent.
- Q6. Should the hint wait until the person actually has a chamber (not only keys)? Default: keys are enough (`knownChambers` is as
  volatile as the key and says nothing the stone does not).

## What I could not verify

- Any behaviour of a real iPhone or of WebKit (no device, no Safari here); the seven-day rule, home-screen exceptions and `persist()`
  support are from the WebKit posts the owner named and are not tested.
- That Chromium's emulation of the iPhone agent and `display-mode` fully reproduces the checks (it reproduces the agent string and the
  media query; `navigator.standalone` is faked by a script).
- The German wording by a native reader (the owner's eye); umlauts are written ASCII in this note only to keep the note plain, the file
  `de.json` has them.
- I ran no build or test for this note; the statements about code are read from the tree (`device.ts`, `identity.ts`, `keys-dialog.ts`,
  `chat-pane.ts`, `new-room-dialog.ts`, `account-menu.ts`, `notices.ts`, `convention.ts`, `manifest.webmanifest`, `main.ts`, `index.html`,
  `test-safety.ts`, `E2E.md`, `RUNE.md`).
