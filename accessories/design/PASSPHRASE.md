# EDS plan: shorter passphrases

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

Status: planned 2026-12-01, nothing built. Written after a discussion with the user
about "peppering" passphrases. Decided with the user the same day: the minimum is
NIST's 15 characters, and the blocklist is extended from a good source. What is
still to decide is listed under "Open decisions". Phases are named PP1 to PP4; code
comments cite this plan as `PASSPHRASE.md`.

This plan crosses the backend, Rune and Tolk. It changes the rule for Member
passphrases in `PLAN.md`, Crypto §5, and nothing else of the crypto design.

## The idea

Today a Member's passphrase has to pass the same rule as the MasterKey input: at
least 15 symbols **and an estimated 128 bits**. The 128 bits are the real bar. A
passphrase a person can remember rarely reaches them below 20+ characters, so the
clients advise "at least 20 random characters". That is more than the threats to a
passphrase call for, and it pushes people to write passphrases down or to keep a
generated one they can't remember.

The plan keeps the length at 15 characters, which meets NIST SP 800-63B rev. 4 for
a password that is the only factor, and lowers the **estimated strength** asked of
Member passphrases from 128 to 64 bits. To keep weak 15-character passphrases out,
the estimator gets a real list of common passwords. The MasterKey input keeps the
full rule, as it is the root of every key.

## Why EDS doesn't need a pepper

The discussion started with a proposal to add a hidden, server-generated secret
for each account (a "pepper"), so that a shorter passphrase would still give a
long input to the key derivation. EDS already has the same effect, so no pepper
is added:

- The PBKDF2 salt of each Member is 16 random bytes (128 bits), new with every
  passphrase, and stored **only sealed with the MasterKey** (AAD
  `eds/member/salt|<memberId>`, `PLAN.md` Crypto C2). Without the MasterKey, the
  salt is unknown, which is what a pepper is.
- The Member's private keys carry a **MasterKey outer layer** too (`PLAN.md`
  Crypto §2). Even with the salt, a guess can't be tested without the MasterKey.
- Whoever holds the MasterKey (the operator, a compromised stone) can open the
  salt, just as they could open a pepper. Against them, only the passphrase
  itself and the PBKDF2 cost count, with or without a pepper.

## Threats, and what the rule is for

| Attacker | What stops them | Does the passphrase matter? |
|---|---|---|
| Online guessing through the API | The attempt limits of issue #68 | Little |
| Database dump or backup, without the MasterKey | The sealed salt and the MasterKey outer layer: no guess can be tested at all | No |
| Holder of the MasterKey and the database (operator, compromised stone) | PBKDF2-HMAC-SHA512, 210,000 iterations: roughly 15,000–20,000 guesses per second on one high-end GPU | **Yes** |

The last row is what the rule is for. A 15-character passphrase a person chooses,
which passes the rule below, has conservatively about 45 bits of real entropy:
some 60 years of guessing on one GPU for **one** account. A determined insider
with a GPU farm can still shorten that, which is why PBKDF2 stays.

## Measured (2026-12-01)

`EntropyVerifier` was run on sample passphrases of 15+ characters, with the
context term `kim`. "Today" is the bundled blocklist (about 150 entries); "With
the list" adds the NCSC top 100,000 (PP2):

| Passphrase | Length | Today | With the list |
|---|---|---|---|
| `password12345678` | 16 | 17.4 | 17.5 |
| `qwertyuiop12345` | 15 | 20.3 | 17.5 |
| `iloveyou1234567` | 15 | 17.2 | 26.6 |
| `monkeydragon2026` | 16 | 34.9 | 44.4 |
| `Summer2026!!!!!!` | 16 | 45.8 | 42.6 |
| `correcthorsebattery` | 19 | 89.3 | 49.6 |
| `sunshine-football-7` | 19 | 32.5 | 51.4 |
| `kim.jensen.1985` | 15 | 80.4 | 62.8 |
| `a8f3k2m9q1z7b5c` (random) | 15 | 77.5 | 74.4 |
| `lamp river quiet` | 16 | 94.1 | 81.2 |
| `MinHundHedderBalder` | 19 | 97.8 | 81.1 |
| `Tr0ub4dor&3xyz!` | 15 | 89.3 | 89.3 |
| `blue-cat-runs-fast` | 18 | 105.9 | 91.9 |
| `Hund-Kat-Mus-77!` | 16 | 105.1 | 96.4 |
| `x7Gq!m2Pz#9wR4t` (random) | 15 | 98.5 | 98.5 |
| `Jeg elsker Aarhus!` | 18 | 115.4 | 115.4 |
| `Kaffe med to sukker` | 19 | 121.8 | 121.8 |

What this shows:

- **The list helps.** At 64 bits, `correcthorsebattery` (89 → 50) and
  `kim.jensen.1985` (80 → 63) go from accepted to refused, while passphrases of
  several words and random characters still pass.
- **Every listed word costs the same today**, `log2(number of words)`
  (`EntropyVerifier` line 289). With 150 words that's about 7 bits; with 100,000
  it's about 17. So `password` costs more with the big list than without it, and
  some weak passphrases score *higher* (`sunshine-football-7`: 32 → 51). The
  NCSC list is ordered by frequency, so PP2 makes a word cost `log2(its rank)`,
  as zxcvbn does: `password` then costs about 1 bit and rare entries about 17.
- **The trie is too big for this list.** Loading it took 680 ms on the dev VM and
  about 76 MB of heap, because each node keeps its children in a
  `HashMap<Integer, Node>`. PP2 replaces the structure.
- **Words not on any list are still rated by their letters**, so `Tr0ub4dor&3xyz!`
  and Danish or German words score high. A list of common passwords narrows this
  gap but doesn't close it. A dictionary of common words would close more of it,
  but it would tie EDS to a language, which `PLAN.md` Crypto rejected.

## The rule

| Rule | Member passphrase (new) | MasterKey input (unchanged) | Today, for both |
|---|---|---|---|
| Minimum length | **15** characters (Unicode code points) | 15 | 15 |
| Estimated entropy | at least **64 bits** | at least 128 bits | at least 128 bits |
| Blocklist | bundled list + **NCSC top 100,000** | the same | bundled list |
| Context terms | the account name, plus other names (see "Open decisions") | — | the account name |
| Composition rules | none | none | none |
| Expiry | none | none | none |

Existing passphrases aren't checked again: the verifier only runs on new secrets
(as today, `AbstractManager.verifyEntropy`).

## Phases

### PP1: Two rules in the backend

- `EntropyVerifier` gets a policy: the minimum length and the minimum estimated
  bits. Two fixed policies, `MASTER_KEY` (15, 128) and `PASSPHRASE` (15, 64);
  the `Violation` texts no longer name fixed numbers.
- `AbstractManager.verifyEntropy` takes the policy. Member passphrases (account
  creation, invitation accept, passphrase change; `ProcessMemberManager`,
  `AbstractManager`) use `PASSPHRASE`; `MasterKeyManager` uses `MASTER_KEY`.
- The message for a weak passphrase changes from "at least 20 random characters"
  to something like "Use at least 15 characters; several random words work well,
  common passwords and your own name don't." The MasterKey message keeps its
  advice.
- Tests: `EntropyVerifierTest` for both policies; `ManagementBeanProcessMemberTest`
  and `ManagementBeanMasterKeyTest` for the messages; FitNesse `EDS/API` where the
  message is checked.

Done when a 15-character passphrase of 64+ estimated bits is accepted for a
Member, the same value is refused as a MasterKey secret, and the full build and
FitNesse are green.

### PP2: The NCSC list

- **Source:** the UK National Cyber Security Centre's list of the 100,000 most
  common passwords in the Have I Been Pwned breach data (2019), as published in
  SecLists (`Passwords/Common-Credentials/100k-most-used-passwords-NCSC.txt`, MIT
  licence, 99,840 lines, 835 KB). It's a data file, not a library, so the "no
  third-party libraries" rule allows it. Its origin and licence go in a comment
  at the top of the bundled file, plus the attribution the licence asks for.
- Bundled as a separate resource (for example `entropy-common-passwords.txt`)
  next to today's `entropy-blocklist.txt`, kept in its frequency order. Entries
  under 4 symbols are skipped, as today (98,578 remain).
- **Rank-based cost:** a word from the NCSC list costs `log2(rank)`. Words from
  today's blocklist and context terms keep a fixed low cost.
- **A compact structure** instead of the `HashMap` trie, for example a
  double-array trie, or sorted primitive arrays searched by prefix. Budget on the
  dev VM: at most 10 MB of heap and 200 ms to load, checked by a test.
- The list is loaded once, as today (a static `EntropyVerifier` in
  `AbstractManager`).
- Tests: common passwords from the list are refused even inside a longer
  passphrase; the table above as cases, updated to the rank-based cost; the
  memory and time budget.

### PP3: The clients

- The clients' message table follows the backend's new text (`messages.json`, its
  German entries, `messages_test.go`).
- Rune (`passphrase-dialog.ts`) and Tolk (`account.go`) replace the "at least 20
  random characters" advice with the new one, in all languages.
- Both count the characters while a new passphrase is typed and say "at least 15
  characters" below that. The backend stays the judge of strength; the clients
  don't copy the estimator.
- Tests: the Rune click test (`scripts/click`) for the dialog; Tolk's tests for the
  message and the note.

### PP4: Documents

- `PLAN.md` Crypto §5: two rules, referring to this plan; the note near the end of
  `PLAN.md` about the "at least 20 random characters" message.
- `SECURITY.md`: the "Deferred" note on Argon2 names the new rule.
- `RUNNING.md`: the MasterKey text stays; the System Administrator's passphrase
  example ("e.g. 20 random characters") changes.
- OpenAPI texts in `eds-core/.../openapi/operations/members.md` if they name
  numbers (today they don't), and the regenerated `openapi.json`.
- The load test's passphrase generator (`eds-fitnesse/.../load/World.java`) can
  stay at 128 bits; check that its comment still holds.

## Order

PP1 → PP2 → PP3 → PP4, one commit per phase. PP2 comes before the clients, so the
measured table and the advice text are final when Rune and Tolk change.

## Open decisions

- **The threshold.** 64 estimated bits is the proposal. Re-measure after PP2,
  as the rank-based cost moves the numbers.
- **Context terms.** Today only the account name is passed. Other names EDS knows
  of the Member (such as a display name, if there is one) could be added, so a
  passphrase built from the user's own name scores lower.
- **The NCSC list's own terms.** SecLists is MIT; check before committing that
  the NCSC's publication of the list allows the same (UK government publications
  are usually under the Open Government Licence v3.0, which allows reuse with
  attribution).
