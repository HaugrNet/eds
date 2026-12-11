Status:     R2 passed with changes (2026-12-11), changes made in section 7; G2 awaits the owner's answer to Q7 and the confirmation of the changed criteria.
Ticket:     PQC-1: the stone as post-quantum ready as it can be before the freeze, and one E2E suite 2 for Rune and Tolk
Why:        Owner direction 2026-12-11: "make the Stone as PQC ready as possible. The main focus for the E2E is an added layer of
            security, meaning that both Rune and Tolk must share the same base algorithms, preferably PQC, but if not, fall back
            to ECC for asymmetric cryptography." The 2.0 schema and contract are frozen at go-live (a change afterwards needs a
            migration), so what must be settled now is what the stone has to hold so that a post-quantum suite fits without one.
Scope:      Inventory of every asymmetric use (stone, transport, E2E suite 1, Rune, Tolk); the sizes the stone must carry; the design
            of suite 2 and the rule of the suite of a Circle; a plan with hours. Documents only: no code was changed or run for this.
Relevance:  High before the freeze for the stone steps (small); the client steps are later.
Result in one paragraph: the stone is already post-quantum in the places it owns (hybrid ML-KEM-1024 + P-384 for the Members' keys,
            hybrid TLS group, symmetric core at 256 bit, no signatures at all). Nothing in the schema or in a limit is too small
            for a hybrid or ML-KEM-1024 suite 2 (measured below; the margin is 14 times for one key). What is missing in the stone
            is proof (no test holds a realistic PQC-sized value), one decision about TLS for browsers, a start-up note, and a few
            lines in E2E.md that are wrong today ("no library needed", "the sizes leave room" without numbers). The work is in
            the clients, and in a rule for the suite of a Circle that the clients, not the stone, keep.

# 1. Inventory

How sources are marked: [code] read in this tree (file:line); [web] a web search or fetch on 2026-12-11, source named;
[local] checked on this machine (Go 1.26.8 GOROOT, JDK 25.0.5.1); [unconfirmed] could not be confirmed, treat as open.

## 1.1 The stone (eds-core, eds-quarkus)

| Use | Where | Algorithm | Quantum view |
|---|---|---|---|
| Member keys of the stone (wrap of Circle Secrets to a Member) | `KeyAlgorithm.MLKEM1024_P384` (KeyAlgorithm.java:50), `MemberKeyPair` (MemberKeyPair.java:49-52, 105-115), `HybridKem` (HybridKem.java:89-100, 132; combiner :154-185: SHA-512 transcript of ct, epk, both public keys; HKDF-SHA512 over ssKem then ssEcdh) | ML-KEM-1024 + ECDH P-384 hybrid, AES-256-GCM | Already post-quantum, hybrid. A test vector exists (`eds-core/src/test/resources/test-vectors/hybrid-kem-v1.properties`, ECDH and combiner checked with Python `cryptography`; the ML-KEM part is from the JDK, so it has no independent check) [code] |
| Account recovery wrapper | `RecoveryKeys.java:150,160-162` | same hybrid | same [code] |
| Algorithm choice per Member | column `eds_members.key_algorithm VARCHAR(25) DEFAULT 'MLKEM1024_P384'` (golden schema:37), setting `eds.crypto.asymmetric.algorithm` (StandardSetting.java:30) | one allowed value | A second asymmetric algorithm for the stone's own keys needs no new column; the per-Member column exists [code]. PLAN.md:894: "Pure ML-KEM-1024 may become an opt-in later; hybrid is the only mode." |
| Signatures | none. Grep of eds-core, eds-api, eds-quarkus main for `Signature.getInstance`, JWT, JJWT, BouncyCastle: nothing; `ECDSA` appears in tests only (TestCertificates, TlsCertificateCheckTest) | - | Sessions are random tokens looked up by HMAC (PLAN.md:936); row seals, peers messages and invitations use HMAC. No ML-DSA is needed in the stone [code] |
| TLS certificate check | `TlsCertificateCheck.java:94-116` | warns unless the certificate key is EC secp384r1 | classical; authentication only [code] |
| TLS listener | application.properties:76-79: `TLSv1.3`, `TLS_AES_256_GCM_SHA384`, groups `SecP384r1MLKEM1024,secp384r1`, `pqc-enforcement-policy=client-negotiated`; `TlsKeySelection.java:30-75`; the test `TlsListenerTest.java:55-60,162-173` | hybrid group offered, P-384 fallback, X25519, P-256 and `X25519MLKEM768` refused (SECURITY.md:466) | see 1.2 [code] |
| MasterKey source over https | `TlsThirteenSockets.java:25-45` (TLS 1.3 only, groups untouched) | the operator's server decides | [code] |
| Symmetric core | PLAN.md:866-881: AES-256-GCM; HKDF-SHA512; PBKDF2-HMAC-SHA512 (210,000 default for Members, 600,000 for the MasterKey source); SHA-384/512 | - | see 1.7 |
| Server-side keys of every Member (not the E2E `publicKey`, which is `external_key`) | `eds_members.public_key VARCHAR(4096)`, `private_key VARCHAR(16384)`, `recovery_key VARCHAR(16384)`, `external_key TEXT`, `external_vault TEXT` (golden schema:38-47) | - | sizes in section 2 [code] |

## 1.2 The transport

- Baseline in the documents: REQUIREMENTS.md and PLAN.md say TLS 1.3, P-384, SHA-384, AES-256-GCM, ML-KEM-1024 with P-384 where a client offers it.
- The JDK: ML-KEM and ML-DSA came to the JDK with JEP 496 and JEP 497 in JDK 24 [web: openjdk.org/jeps/497, "Closed / Delivered", release 24, 2026-12-11]. TLS hybrid groups are a separate piece: JEP 527
  "Post-Quantum Hybrid Key Exchange for TLS 1.3" targets JDK 27 and adds `X25519MLKEM768`, `SecP256r1MLKEM768` and
  `SecP384r1MLKEM1024`; `X25519MLKEM768` becomes the first default group, and pure (non-hybrid) ML-KEM in TLS is not part of it [web: openjdk.org/jeps/527; inside.java/2026/02/17]. Oracle writes that JDK 25 is
  expected to reach parity with JDK 27's post-quantum capabilities with the October 2026 CPU [web: blogs.oracle.com/java, as quoted by the search; the wording "expected" is theirs]. This
  matches the tree: RUNNING.md:1739 says the 25.0.5 here has the group when it is named, and this machine's JDK is 25.0.5.1 (build of 2026-11-17) [local]. I did not run a handshake (no code was run for this note);
  `TlsListenerTest` is the proof and fails on purpose on a JDK without the group. Consequence: a JDK 25 older than that update has no hybrid group; the Containerfile uses a floating tag (RUNNING.md:1739). What the stone then does at start-up depends on the Quarkus engine selection: see section 7.3 (the earlier sentence here, that nothing tells, was wrong for `client-negotiated`).
- The Quarkus property `pqc-enforcement-policy`: a web search found no documentation of it in the Quarkus TLS registry reference (2026-12-11) [unconfirmed externally]; the tree uses it and `TlsListenerTest` exercises the
  listener. Treat it as something to re-check when Quarkus is updated.
- Browsers: the tree says browsers offer `X25519MLKEM768` and get P-384 classical from the stone because the stone refuses that group (SECURITY.md:466; RUNNING.md:1730-1733) [code; the browser behaviour is not re-checked on the web
  here]. Consequence for the owner's aim: **everything a browser sends in a room (not a chamber) is protected by P-384 ECDHE only on the wire**, including the session token and the content of rooms. A recording today is open to a future quantum computer.
  Adding `X25519MLKEM768` is "one property value" (SECURITY.md:466) and a test change (TlsListenerTest.java:173 asserts it is refused). Owner question 3.
- Reverse proxies [web: blog.nginx.org/blog/pqc-nginx; gixy.getpagespeed.com; Cloudflare PQC support page; 2026-12-11]: nginx with OpenSSL 3.5 or later offers `X25519MLKEM768` first by default; an explicit
  `ssl_ecdh_curve` replaces the default list and removes the hybrid; a name the OpenSSL does not know stops nginx from starting (as RUNNING.md:1680 already says). Caddy: hybrid key agreement is default in 2.10.0 and later (Cloudflare table; third party); a `curves secp384r1` line removes it
  (RUNNING.md:1673, "not verified" there either). HAProxy: no source found; it takes its groups from the OpenSSL it is linked with [unconfirmed]. Whether a proxy offers `SecP384r1MLKEM1024` (the stone's baseline group) was not confirmed for any of them; only `X25519MLKEM768` is the common one.
- Certificates: Chrome's own plan (Chrome Security blog, 2026-02-27) is Merkle Tree Certificates, not post-quantum X.509 in the root store ("no immediate plan"), phase 2 in Q1 2027, phase 3 (a separate quantum-resistant root store) in Q3 2027;
  post-quantum X.509 for private PKIs outside the root store "later this year" [web: security.googleblog.com/2026/02/cultivating-robust-and-efficient.html]. Realistic: a public certificate for a stone stays ECDSA (P-384 or RSA)
  for at least the life of EDS 2.0. That matters less than the key exchange: a forged certificate needs a quantum computer at the time of the handshake, a recorded key exchange can be opened later. Whether the JDK 25 TLS stack supports ML-DSA certificates [unconfirmed]; not needed for 2.0.

## 1.3 The E2E convention, suite 1 (E2E.md)

| Use | Algorithm | Reference |
|---|---|---|
| Member key pair | ECDH P-384 (`eds-e2e:1:1:` + b64u of the 97-byte point) | E2E.md "The formats, version 1" |
| Wrap for a Member | ephemeral P-384, ECDH, HKDF-SHA-512, AES-256-GCM | same |
| Vault | AES-256-GCM under an HKDF of the 256-bit account key | same |
| Invite secret, content, names | AES-256-GCM, HKDF-SHA-512 | same |
| Signatures | none | R9-E2E-3 names an administrator signature and it was rejected for cost |

Quantum view: only the key pair and the wrap for a Member are broken by a quantum computer (Shor). A recorded `eds_trustees.external_key` (sealed by the stone, but a copy of the database plus the MasterKey, or a lying stone, gives the sealed text) lets a future attacker derive the room key from the ephemeral public key and
the Member's public key. The vault, invite secret and content are symmetric and stay safe. So **suite 1 chambers are harvest-now-decrypt-later exposed through the wrap only**; this is the whole reason for suite 2.

## 1.4 Rune (browser)

- WebCrypto today (stable): ECDH P-384, HKDF, AES-GCM, PBKDF2. No ML-KEM and no ML-DSA in stable browsers [web: no source found for a stable release in any browser, 2026-12-11].
- Status of the drafts [web]: WICG "Modern Algorithms in the Web Cryptography API" (wicg.github.io/webcrypto-modern-algos) defines ML-KEM, ML-DSA, SLH-DSA, ChaCha20-Poly1305, SHA-3, Argon2 and more. Chrome: "Intent to Experiment/Ready for Developer Testing"
  (blink-dev, 2026-06-03): ML-KEM-768/1024, ML-DSA-44/65/87, ChaCha20-Poly1305, X-Wing, DevTrial from Chrome 150 behind the flag `webcrypto-pqc` (Finch `WebCryptoPQC`), not stable, no ship date seen. Edge: an origin trial that expires 2026-10-20 (Microsoft Edge origin-trial page; the trial is over on today's date). Safari: WebKit's position is "neutral" in the Chromium thread, key agreement
  "default in Safari 26+" is Cloudflare's summary for TLS, not WebCrypto [web, third party]. Firefox: "no signal" in the Chrome intent thread, no Mozilla source found [unconfirmed]. Cloudflare Workers has it behind a compatibility flag (a server runtime, not a browser).
- So **Rune cannot do suite 2 with WebCrypto alone**, and will not be able to in all browsers within the lifetime of the 2.0 release. This changes the claim of E2E.md "All of it is in the browser's WebCrypto and in Go's standard library, so neither client needs a library" (:, "Suite 1"): true for suite 1, false for suite 2.
- The library route: `@noble/post-quantum` (ML-KEM, ML-DSA, SLH-DSA, pure TypeScript) states about 14 KB gzipped for ML-KEM-only or 20 KB for everything, other pages say 7 KB for ML-KEM; the README claims auditability but **a search found no independent audit** [web: github.com/paulmillr/noble-post-quantum, npm and jsr pages, 2026-12-11; the maintainer's statements, not a review]. A WASM build of a Rust or Go
  implementation is the other route (size and audit status not researched; [unconfirmed]). RUNE.md:45 says "no framework, no QR library": vendoring one pinned, reviewed file is a change of that policy and of the "no third-party crypto" aim (PLAN.md Goals 4 is about the stone's runtime; Rune ships a library to browsers).
  The browser's ECDH P-384 stays WebCrypto; only ML-KEM-1024 would come from the library, and `SubtleCrypto.supports('encapsulateKey', 'ML-KEM-1024')` (the feature test Chrome's guidance recommends [web: developer.chrome.com guides]) can prefer the native one later.
- Rune is served by the stone (E2E.md "What the stone still sees"): a library in Rune is code a lying stone can replace like all the rest, so it adds no new trust in the stone.

## 1.5 Tolk (Go)

- `eds-cli/go.mod`: `go 1.26.0`. This machine's GOROOT is go1.26.8 and has `crypto/mlkem`, `crypto/ecdh`, `crypto/hkdf`, `crypto/pbkdf2`, `crypto/sha3`, `crypto/hpke` and **no** `crypto/mldsa` [local, `ls $GOROOT/src/crypto`].
  `crypto/mlkem` came in Go 1.24 and has ML-KEM-768 and -1024 [web: go.dev/doc/go1.24]. `crypto/mldsa` exists in the Go tree (ML-DSA-44/65/87, FIPS 204) but not in 1.26: a Geomys note says it is in Go 1.27 [web: buttondown.com/geomys-fips140, pkg.go.dev/crypto/mldsa; a third-party reading, consistent with the local check].
- `crypto/tls` in Go 1.26 has `SecP384r1MLKEM1024` (common.go:155, CurveID 4589) [local], which is why Tolk gets the post-quantum TLS group today (RUNNING.md:1733).
- So Tolk can do a hybrid suite 2 with the standard library alone (no new dependency, the aim of TOLK.md). ML-DSA in Tolk would need Go 1.27 (or a library) [web, see above]; not needed unless a signature enters the convention.
- Tolk has no E2E at present (deleted with T2; T9 is the open design; TOLK-NEXT.md). The design below gives T9 its algorithm layer.

## 1.6 Sizes (own facts: ML-KEM from the web, ML-DSA from pkg.go.dev, the rest computed)

- ML-KEM-1024: public key 1568, secret key 3168, ciphertext 1568, shared secret 32 [web: en.wikipedia.org/wiki/Kyber, 2026-12-11; FIPS 203 itself not fetched]. ML-KEM-768: 1184 / 2400 / 1088.
- ML-DSA-87: public key 2592, signature 4627, private key as a seed 32 (`MLDSA87PublicKeySize`, `MLDSA87SignatureSize`, `PrivateKeySize` on pkg.go.dev/crypto/mldsa [web, 2026-12-11]). The seed form of the ML-KEM-1024 private key is 64 bytes (the stone's own vector is stored in seed form: `mlkemPrivate` is a PKCS#8 of 86 bytes in the vector file, [code]).
- P-384: uncompressed public point 97, scalar 48.
- Base64url: 4 characters per 3 bytes, no padding.

## 1.7 What Grover means for the symmetric core

(My reasoning plus the NSA FAQ; not a proof.) [web: NSA CNSA 2.0 FAQ, media.defense.gov, via search 2026-12-11] lists AES-256, SHA-384 or SHA-512, ML-KEM-1024 and ML-DSA-87 as the algorithms, and says that smaller parameter sets (ML-KEM-512/768, ML-DSA-44/65) are not permitted for national security systems. A secondary guide
says AES-256 keeps 128 bits against Grover [web: postquantum.com, secondary]. Effects: AES-256-GCM stays (128 bit). HKDF-SHA512, HMAC-SHA512 and SHA-384/512 stay (Grover halves the preimage strength; collisions are not helped much). PBKDF2 over a passphrase: Grover gives a square-root speed-up on a guess loop but each guess is
210,000 serial iterations and the guesses need quantum-sized serial depth; the entropy of the passphrase (PASSPHRASE.md) dominates; no change is advised. The AES-GCM nonce/tag design is unaffected. Conclusion: **the symmetric core needs no change for a post-quantum world**; the 256-bit and 384/512-bit choices already made are the ones CNSA 2.0 names. ML-KEM-768 would be outside that list, which is the reason
suite 2 below is ML-KEM-1024 and not -768 (the choice of the baseline, REQUIREMENTS.md:62).

# 2. What the stone must hold (L1: checked against the code)

Values of suite 2 (hybrid P-384 + ML-KEM-1024, raw encodings, b64u; formats in section 3):

| Value | Contents | Bytes | b64u characters | Incl. JSON / prefix | Limit in the stone | Margin |
|---|---|---|---|---|---|---|
| `Member.publicKey`, one hybrid key | `eds-e2e:1:2:` + ML-KEM ek 1568 + P-384 point 97 | 1665 | 2220 | about 2235 | `MAX_PUBLIC_KEY_LENGTH` 32768 (Constants.java:426); column `external_key TEXT` (schema:38); pattern `^[A-Za-z0-9._:+/=-]*$` (Constants.java:171, enforced ProcessMemberRequest.java:466) | 14.6 times |
| the same plus ML-DSA-87 public key (if a signature is ever added) | + 2592 | 4257 | 5676 | about 5700 | same | 5.7 times |
| a suite 1 key beside a suite 2 key (transition) | 97 + 1665 | 1762 | 2350 | about 2400 | same | 13.6 times |
| one hybrid key per device | each 2235 | - | - | about 14 devices fit in 32768 | same | 14 devices; with ML-DSA keys about 5 |
| `Trustee.secret` (suite 2, by key) | JSON with `ct` 1568, `epk` 97, sealed room key 12+32+16=60 | 1725 | 2300 | about 2400 | `MAX_SECRET_LENGTH` 65536 (:415); sealed by the stone, `eds_trustees.external_key BYTEA` (schema:83,112,135), no length limit | 27 times |
| `Trustee.secret` with both suites wrapped | 2 wraps | - | - | about 2700 | same | 24 times |
| `Member.vault` (suite 2) | seed 64 + scalar 48, sealed: 112+28 bytes in JSON, with an account-key wrapped ML-DSA seed 32 more | 140 to 172 | under 300 | under 400 (the vault holds seeds, not expanded keys); with expanded ML-KEM 3168 + ML-DSA 4896 keys: about 11 KB | `MAX_VAULT_LENGTH` 65536 (:418) | 160 times (seeds) / 6 times (expanded) |
| `Circle.circleKey`: `{"e2e":1,"suite":2,"version":v,"earlier":{...}}` | each earlier key: 60 bytes sealed, 80 characters, with its `"n":"..."` about 90 | grows with every key change | about 90 per version | `MAX_CIRCLE_KEY_LENGTH` 32768 (:429) | about 360 key versions; about 290 if a 4.6 KB ML-DSA signature (6170 characters) is kept in it. Suite-independent |
| Server-side `public_key` of every Member (hybrid, Base64 of length-prefixed X.509 ML-KEM 1590 + P-384 120 = 1718 bytes, MemberKeyPair.java:42,68-69) | 4+1590+4+120 | 1718 | 2292 (Base64, with padding) | - | `VARCHAR(4096)` (schema:39) | 1.8 times |
| Server-side `private_key` / `recovery_key` of every Member | sealed seeds (a JDK or provider that wrote expanded keys: 3168 + 48 + overhead, about 5.8 KB) | - | - | - | `VARCHAR(16384)` (schema:40,47) | 2.8 times in the worst case |

Request limits [code, BodyLimit.java:44-59, BodyClass.java:38-41]: ordinary JSON 1 MiB, the `LARGE` class (16 MiB at least) for both forms of `setSecrets`. 500 suite 2 secrets are about 1.2 MB: they pass only because `setSecrets` is in `LARGE`;
`createCircle`, `inviteMember`, `updateMember`, `alterTrustee` carry one value each (a few KB). Responses: a Member list is 100 at most (`MAX_PAGE_SIZE`, Constants.java:186) at about 2.3 KB of key: 230 KB; `fetchTrustees` for a Circle one administers returns all secrets: 500 x 2.4 KB = 1.2 MB. No response limit was found; to prove, not to change.

**Verdict on E2E.md:69 and :120** ("room for a hybrid post-quantum key and its wrap, and several device keys in one field"; "the sizes leave room"): true, with numbers: 14 hybrid device keys in `publicKey`, 27 wraps in `secret`, 160 times in the vault, 360 key versions in `circleKey`. **Nothing is too small today.**
What is not true or not proven: the sentence is not backed by any test with a realistic value (SecretsTest.java:518-541 fills a field to the limit with `x`, which proves the limit, not that a real hybrid value, its alphabet, JSON and body class pass the whole path).

What the stone must not do (and does not): name or validate a suite. The only interpretation is the version of the shared value (`ProcessTrusteeManager.java:301-316`: `e2e` equals 1 and an integer `version`), and R9-E2E-6 (design, :404) adds that a chamber's shared value is `e2e` 1 with `version` 1 or more and keeps `suite` out. **Keep it so**: if the stone ever read `suite`, a later suite 3 would need a stone change after go-live.
The alphabet of `publicKey` is the one fixed thing a new key format must live in: `A-Za-z0-9 . _ : + / = -`, no space, comma, brace or quote (so no JSON in `publicKey`). The multiple-key form of section 3.3 uses `.` as the separator (b64u has none) and fits.

One device key in one field versus several keys: the stone stores a text; `publicKey` is per Member (one field), the vault per Member. Several suites are several keys in that one field (3.3); several devices with a key each would be one list in the same field (14 hybrid keys fit), but nothing in the convention needs it (all devices share the Member's private key through the vault).

# 3. The suite design (L2)

## 3.1 Suite 2: "hybrid-1"

Convention stays version 1; the third field of `eds-e2e:1:<suite>:` already names the suite (E2E.md "The Member's keys"), so suite 2 is an addition, not a new format.

| Use | Suite 2 |
|---|---|
| Member key | ML-KEM-1024 (64-byte seed, FIPS 203) and ECDH P-384 |
| `Member.publicKey` entry | `eds-e2e:1:2:` + b64u(`ek` 1568 bytes then P-384 uncompressed point 97) = 2232 characters |
| Wrap | ML-KEM-1024 encapsulation to `ek` (ct 1568, ss 32); ephemeral P-384 ECDH (ss 48); combiner as the stone's (HybridKem.java:154-185): `transcript = SHA-512(ct | epk | ek | member point)`, `k = HKDF-SHA-512(ikm = ssKem | ssEcdh, salt = "eds-e2e/v1/hybrid", info = label | transcript)` to 32 bytes, then AES-256-GCM of the room key with the label of suite 1 as associated data |
| `Trustee.secret` | `{"e2e":1,"suite":2,"by":"key","version":v,"ct":b64u,"epk":b64u,"key":b64u}` (suite 1 has `epk` and `key`) |
| Vault | same JSON as suite 1, `"suite":2`, and the private key text is `seed(64) | scalar(48)`, sealed under the account key as before (the account key and the recovery key do not change: symmetric) |
| Invite secret, room key, content, names | unchanged (symmetric); the content header names the suite of the Circle |
| Fingerprint | SHA-256 of the whole `publicKey` field (all entries, in order), first 16 bytes, as now |

Why hybrid and not pure ML-KEM-1024: the stone does the same (PLAN.md:894), ML-KEM is much younger than P-384, a break of either alone leaves the wrap safe, and P-384 is in WebCrypto/Go anyway (the library is only for ML-KEM). Cost of hybrid: 97+48 bytes more, nothing else. Pure remains an option as suite 3 if a rule demands it.
Why not a signature: suite 2 needs none. The administrator signature of R9-E2E-3 was rejected for cost; ML-DSA-87 would make that cheaper in code (stdlib in Go 1.27, native or library in browsers) but it is a protocol question, not a suite question. The stone needs no change for it (4.6 KB signature, 6.2 KB in `circleKey`, section 2).

## 3.2 The rule of the suite of a Circle (the owner's rule: same base algorithms in Rune and Tolk, PQC preferred, ECC as fallback)

1. **The convention defines the suites and both clients implement the same set.** A suite is added to the convention when Rune and Tolk both have it, with one file of vectors (E2E.md "Test vectors"). Suite 1 (ECC) stays defined for ever; suite 2 (hybrid PQC) is the preferred one.
2. **A chamber has one suite, fixed at creation.** It is named in the shared value (`circleKey`: `"suite":2`), in every Member's secret and in the content header. The creating client picks the highest suite it implements: that is 2 for every client that has suite 2 (the library is in the client, so every Rune and Tolk of that release has it).
   The stone is not asked and does not know (it stores text; R9-E2E-6 makes the chamber flag immutable, the suite is held by the clients, not the stone).
3. **The ECC fallback is for the client, not for the stone.** A client without suite 2 (an old Rune, a script) can make and open suite 1 chambers only; for a suite 2 chamber it shows "this chamber needs a newer client" and does nothing (no write, no read). It never falls back inside a chamber. A client that could make suite 2 and makes suite 1 on its own initiative is a bug (conformance test).
4. **Members and keys.** A Member's `publicKey` field lists keys, one per suite the Member's client has: `eds-e2e:1:2:<b64u>.eds-e2e:1:1:<b64u>` (best first, `.` separates; the alphabet permits it). A Member whose field has no suite 2 key cannot be wrapped for in a suite 2 chamber: an administrator's client shows them as "waiting for a newer client", gives no key, and never wraps with the suite 1 key
   (a stone that removes the suite 2 entry from the list cannot make the administrator use the weaker key). Adding a key to the field is a replacement of the field and needs the passphrase when the account has a vault (E2E.md, "The rules"): no change in the stone.
5. **A chamber may be upgraded from 1 to 2, only by a key change.** An administrator's client makes a new room key with the next version, wraps it with suite 2 for every Member that has a suite 2 key, seals the earlier keys under it, sets `"suite":2` and the next version in the shared value, one `setSecrets` with `keyVersion` (existing mechanism, no stone change). Members without a suite 2 key are removed from the wrap list and wait (an explicit act of the
   administrator, with the names shown). Content under old versions stays readable through the earlier keys; new content uses the new key. **What an upgrade does not do:** the old room key was wrapped by ECDH and may have been recorded; an attacker with a recording and a future quantum computer reads the content written until the upgrade, and the earlier keys list it holds (they are sealed under the new key, but the old key opens the old one). An upgrade protects what follows. This must be said in the product text.
6. **No downgrade.** A client remembers, per chamber, the highest suite and the highest version it has seen (E2E.md already lists the version as an open decision), and refuses a shared value with a lower suite or a secret of a lower suite for that chamber: an answer from a lying stone which presents the old suite 1 wrap is refused, not accepted. For a device that has not seen the chamber (first sight), that is the open problem of R9-E2E-3 (what a new device is told and by whom): **the suite and
   the version must travel with the fact that the room is a chamber** (invite link, device link, vault) when R9-E2E-3 is designed; PQC-1 records the demand, it does not decide it. Until then a lying stone can show a first-time device a suite 1 history: the same limit as today, not a new one.
7. **What the stone checks, and nothing about suite:** the flag (R9-E2E-6), the version of the shared value (compare-and-set), the limits. The stone cannot force the fallback because it never chooses a suite; at worst it replays an old one, which rule 6 refuses.

## 3.3 Where it lives

Stays in the clients: the suites, the encodings, the combiner, the multi-key syntax, the rule of the suite, the upgrade, the remembered highest suite, the library, the vectors, the product texts.
Stays in the stone: text fields of known sizes, the alphabet of `publicKey`, the version of the shared value, the flag. Nothing else.

# 4. Plan, hours, acceptance

## 4.1 Stone steps (before the freeze)

| Step | What | Hours |
|---|---|---|
| S1 | A test class `PqcSizesTest` (eds-core, through ManagementBean like SecretsTest): suite 2 values made with the JDK (ML-KEM-1024 and P-384 key pairs, the real wrap by a test-only copy of the combiner, so no production code): a hybrid `publicKey` (2232 characters, with a suite 1 entry beside it), a suite 2 `secret` and a `circleKey` with 300 earlier keys, a vault of seeds and a vault of expanded keys; set, fetch, restart-free round trip, the wrap opens and the room key matches; 500 secrets in one `setSecrets` (about 1.2 MB, the LARGE class) and the `fetchTrustees` of it; the characters allowed (the `.` separator) | 8 |
| S2 | Both forms (POST and PUT/ID) and the FitNesse fixture for one suite 2 key set (so the contract sees it, EDS.API) | 3 |
| S3 | A test that the stone does not interpret a suite: `circleKey` with `"suite":99` and `"suite":"x"` is stored and returned as given while `e2e` 1 and `version` are the only fields it reads (after R9-E2E-6 lands: its tests stay green) | 2 |
| S4 | Transport: the decision of owner question 3 (X25519MLKEM768 or not) with its test (TlsListenerTest.java:162-173), and **a start-up line** that says whether the JDK offers `SecP384r1MLKEM1024` (a loopback handshake in `TlsCertificateCheck`'s place or a read of the JDK's supported groups, whichever the check of the build allows; the stone starts either way, it warns) | 5 |
| S5 | Documents: E2E.md (the numbers of section 2 in place of "the sizes leave room", the multi-key syntax, the suite rule 3.2, "no library needed" corrected to suite 1, the Open decisions entry on a post-quantum suite), SECURITY.md (the harvest-now exposure of suite 1, what an upgrade does not do), RUNNING.md (the groups of proxies, the JDK floor), PLAN.md Crypto (no stone change needed for suite 2) | 4 |
| S6 | Coordination with R9-E2E-6: its step "reads `e2e` 1 and `version`" stays the only interpretation; a short note in that ticket by its designer (I did not touch it) | 1 |
| | Load test: a 15-minute gate for S4 if the TLS groups change (memory: limits/streams/HTTP changes are gated); S1-S3 need none (tests only) | 1 elapsed, 0 work |
| | **Stone total** | **about 23 hours** |

No schema change, no new column, no new limit in PQC-1 as planned. One candidate to settle now, owner question 5: whether `MAX_CIRCLE_KEY_LENGTH` should stay 32768 (about 360 versions; recommended) or grow.

## 4.2 Java-side "PQC ready" (beyond the stone's own, already done)

| Item | What | Hours |
|---|---|---|
| J1 | A JDK round trip (ML-KEM-1024 and P-384 through `KEM` and `KeyAgreement`) as the independent generator of suite 2 test vectors in `eds-core/src/test/resources/test-vectors/` (a file for the clients, like `hybrid-kem-v1.properties`; the vectors of suite 2 for Rune and Tolk are generated by the JDK and checked by the Go stdlib in Tolk's test and by the library in Rune's, so three implementations meet) | 6 |
| J2 | The Containerfile: a check (CI step or `docker run ... java` test) that the base image's JDK has the hybrid group, since the tag floats (RUNNING.md:1739) | 2 |
| J3 | Nothing for ML-DSA: the stone has no signature use; JEP 497 is available if the owner later wants one (4.6 KB signature, see section 2) | 0 |
| | **Total** | **about 8 hours** |

## 4.3 Client steps (later, outside this ticket's go)

| Step | What | Hours |
|---|---|---|
| R1 | Rune: the library decision (owner question 2), vendoring one pinned file with its hash, a licence note, a size budget (under 30 KB gzipped) and `SubtleCrypto.supports` for a native ML-KEM when it ships | 8 |
| R2 | Rune: `convention.ts`: suite 2 wrap/unwrap, keys list and the fingerprint over all entries, vault with seeds, suite dispatch, vectors | 14 |
| R3 | Rune: the suite rule (3.2 rules 3 to 6): creation at the highest suite, "needs a newer client", waiting members, upgrade by key change, remembered highest suite, texts in both languages | 14 |
| R4 | Rune: tests and `vectors.json` and the vector generator (the `cryptography` package for Python does not do ML-KEM as far as I know [unconfirmed]; the JDK file J1 is the source) | 6 |
| T1 | Tolk: with T9, suite 1 and 2 on the stdlib (`crypto/mlkem`, `crypto/ecdh`, `crypto/hkdf`); the same conformance tests | 10 beyond T9 |
| | **Clients total** | **about 52 hours** (not counting T9 itself) |

## 4.4 Acceptance criteria (L1 for the stone and design)

1. A suite 2 `publicKey` of 2232 characters (and one with a suite 1 key beside it) is stored, returned to a fellow Member and refused only above 32768 characters; the pattern accepts `.`. Proof: `PqcSizesTest`, red before: none (this is new proof); red if `MAX_PUBLIC_KEY_LENGTH` is lowered to 2000.
2. A real suite 2 `secret` made by the JDK (ML-KEM-1024 + P-384) is stored sealed, read back identical by the Member and an administrator, and opens to the room key. Proof: `PqcSizesTest`.
3. A `circleKey` with 300 earlier keys fits and one with 400 is refused with `VERIFICATION_WARNING`. Proof: the same class; a failing 400 pins the number written in E2E.md.
4. 500 suite 2 secrets in one `setSecrets` (both forms) and `fetchTrustees` of them go through (about 1.2 MB). Proof: the same class; a body-class test that says LARGE for both.
5. The stone stores and returns `circleKey` with an unknown `suite` untouched and reads only `e2e` and `version`. Proof: S3, with R9-E2E-6's flag in place.
6. A vault of seeds (about 170 bytes) and one of expanded keys (about 11 KB) fit. Proof: the same class.
7. The stone says at start-up whether the JDK offers `SecP384r1MLKEM1024`. Proof: a unit test of the check with a JDK that has it (this build) and a fake without; the 15-minute load gate after the TLS change.
8. If question 3 is yes: a client offering `X25519MLKEM768` first completes a handshake without a retry and, when a client offers both hybrids, the client's order decides which is used (the JDK follows the client, not the stone's list; section 8); the refused list of TlsListenerTest changes accordingly. Proof: TlsListenerTest.
9. E2E.md states the numbers of section 2 and the suite rule 3.2, and does not say "no library needed" for suite 2. Proof: a read and the checks of the documents of the build (links).
10. Suite 2 vectors (J1) exist, and Tolk's Go test and Rune's test (later) reproduce them; the combiner of the vectors equals HybridKem's. Proof: the vectors file and the stone's `HybridKemVectorsTest`-style test (the name of the existing test class was not read: [unconfirmed]).
11. The whole core suite, SecretsTest, FitNesse and TwoStonesIT stay green; no change in any API response or schema (`eds-schema` golden file unchanged). Proof: the full run with counts before the commit.

## 4.5 Risks

- **JDK without the hybrid group** (floating tag): TLS is P-384 only and nothing says so. S4 and J2.
- **Browser TLS is not post-quantum** while the stone refuses `X25519MLKEM768`: rooms' content and the session token from browsers are classical on the wire. Question 3.
- **Rune's ML-KEM library is not independently audited** (the maintainer claims auditability only, [web]): a flaw in the library is a flaw in the key agreement of suite 2; the hybrid keeps P-384 as a second line, which is the main reason not to go pure. Pin by hash, vectors from the JDK, update through a release.
- **Rune is served by the stone**, so a lying stone can swap the library (the existing limit, E2E.md). Not new.
- **First sight of a chamber and the downgrade** (R9-E2E-3): suite and version are not carried until that ticket decides; flagged in 3.2 rule 6.
- **An upgrade does not protect the past**: stated in the product text; some chambers will stay suite 1 for their life if members lack suite 2.
- **Go has no ML-DSA before 1.27, no browser has ML-KEM stable**: both are reasons suite 2 has no signature.
- **A post-quantum certificate is not realistic before 2027** (Chrome's plan): authentication of the stone to the browser stays classical; stated in SECURITY.md in S5.
- **Pattern limit of `publicKey`:** a later format with `,` or JSON would need a stone change after go-live; the `.` separator keeps within the alphabet, and the plan says so now.
- A key-agreement flaw in a combiner copy: the test of J1 pins the stone's combiner to the clients' (acceptance 10).

## 4.6 Owner questions (decisions only; each with a recommended answer)

1. **Hybrid or pure ML-KEM-1024 for suite 2?** Recommend hybrid (P-384 + ML-KEM-1024), as the stone's own keys; pure only if a rule requires it, as a later suite 3.
2. **Rune's ML-KEM: a vendored, pinned library now, or wait for WebCrypto?** Recommend vendored and pinned (noble-post-quantum or a WASM build), tested against JDK vectors, with a native path when `SubtleCrypto.supports` says yes. Waiting means no post-quantum chamber in Rune: Chrome has it only in a developer trial and Firefox gives no signal.
3. **Offer `X25519MLKEM768` in the stone's TLS beside `SecP384r1MLKEM1024` and `secp384r1`?** Recommend yes: it is the group browsers send today; without it browsers get P-384 only, the one place where the stone is not post-quantum in practice. It is a 256-bit-class group outside the 384 baseline, an exception to write down (SECURITY.md:466 calls it "one property value"). Behind a proxy the choice is the proxy's.
4. **Confirm the rule of 3.2:** one suite per chamber, fixed at creation as the highest the creating client implements, clients (not the stone) refuse a lower one, upgrade only as a key change, a client without suite 2 refuses a suite 2 chamber and never falls back inside one. Recommend yes. (The "lowest common" alternative was considered and rejected: it would hold every chamber at suite 1 as long as one old client exists, and it needs the stone to know all clients, which it does not.)
5. **Keep all E2E limits as they are** (`publicKey` 32768, `secret` and `vault` 65536, `circleKey` 32768, no schema change)? Recommend yes: the margins are 14 times and more; the one tight value is the history of key versions in `circleKey` (about 360), a limit of 360 key changes per chamber that most never reach. Raising `MAX_CIRCLE_KEY_LENGTH` makes every Circle list bigger (it comes with each).
6. **ML-DSA out of 2.0 entirely** (no signature in the stone, none in suite 2; the administrator signature of R9-E2E-3 stays rejected for now and can use ML-DSA-87 later with no stone change)? Recommend yes.

# 5. Decisions of the owner, 2026-12-11

All six questions of 4.6 were answered as recommended, with one change to question 4.

1. Suite 2 is the hybrid ML-KEM-1024 + P-384 (not pure).
2. Rune vendors one pinned ML-KEM library (hash, licence note, size budget; native path via `SubtleCrypto.supports` later).
3. The stone's TLS groups get `X25519MLKEM768` besides `SecP384r1MLKEM1024` and `secp384r1`.
4. The suite rule of 3.2, **changed in one point**: one suite per Circle, fixed at creation; a change only as a key change; no fallback inside a Circle (a client refuses, never falls back); **the fallback exists only when the suite of a NEW Circle is chosen: the lowest suite common to the creating client and the members it invites** (read from their `publicKey` lists, which the stone serves), so a chamber with one member who has only a suite 1 key is made as suite 1, and the creating client says so. This replaces rule 2 of 3.2 ("the highest suite the creating client implements") and reverses the rejection of "lowest common" in question 4 of 4.6. Consequences to write into E2E.md: (a) a Circle made with one old-client member stays at suite 1 until an administrator upgrades it by a key change (3.2 rule 5), so the upgrade path becomes the main path and must be good; (b) a Circle without invitees at creation (the solo chamber) gets the highest suite the client has; (c) the stone still knows nothing of it; (d) the downgrade attack is unchanged: the "common" suite is computed by the creating client from the lists the stone serves, and a lying stone that strips suite 2 entries can make a NEW chamber suite 1. Mitigation: the client shows the chosen suite at creation and asks for confirmation when any invitee's list had no suite 2 entry while the creating client has it (the person decides, the stone cannot).
5. All limits stay (`publicKey` 32768, `secret` and `vault` 65536, `circleKey` 32768).
6. ML-DSA is out of 2.0.

# 6. The sub-tickets

Order (anything that could change the schema goes first): **PQC-1a step 0 (the decision on `public_key`), then PQC-1a tests, then PQC-1b and PQC-1c in parallel (disjoint files), then PQC-1d and PQC-1e later.** Only PQC-1a step 0 can touch the schema; if the owner leaves the column as it is, nothing in PQC-1 changes the schema or the contract.

## PQC-1a: the stone holds the real sizes (tests; one possible schema change)

Step 0, decide now and settle before the freeze: `eds_members.public_key VARCHAR(4096)` (golden schema:39; MemberEntity.java:117) holds the server-side hybrid public key of every Member (not the E2E key) in 2292 characters, margin 1.8 times. It is enough for the one algorithm that exists. It is too small the moment the server-side key gains a second part: an ML-DSA-87 public key adds 3456 characters (5748 in all) and a second post-quantum KEM would too. **Decision proposed: widen to `VARCHAR(16384)`, the size of `private_key` beside it** (a PostgreSQL VARCHAR widening is cheap now; after go-live it is a migration, and the project's clean break is only before it). Cost: eds-schema.sql, the golden file `eds-schema-v4.golden.sql`, `MemberEntity` length, `PostgresSchemaTest`, no change in the seal if the column is not in it (to verify in the code: the row seal fields were not read), 4 hours. Alternative: leave it and accept that a second part for the stone's own key needs a migration; I recommend widening because it is the only schema item and the owner's aim is "as PQC ready as possible". The owner confirms or leaves it (one line); the rest of PQC-1 does not depend on it.

Work: `PqcSizesTest` (S1 to S3 of 4.1): a real suite 2 `publicKey` (2232 characters) alone and beside a suite 1 key (with the `.` separator), a real suite 2 `secret`, a `circleKey` with 300 earlier keys (400 refused), a vault of seeds and of expanded keys, 500 secrets in one `setSecrets` (both forms) and `fetchTrustees` of it, the stone stores an unknown `suite` untouched; the server-side hybrid key round trip against the (possibly widened) column; the FitNesse fixture for a suite 2 key set. Values made with the JDK in the test only; no production code.
Hours: 4 (step 0) + 13 = **17**.
Criteria: 4.4 numbers 1 to 6 and 11, plus 12: the server-side `public_key` of every Member, of the real hybrid size (and, if widened, one of 5748 characters) is stored and read by the stone, proven by the core suite on PostgreSQL and H2, `PostgresSchemaTest` green on the golden file.

## PQC-1b: the Java side and the transport (code, configuration, documents)

- Add `X25519MLKEM768` to `quarkus.tls.stone.key-exchange-groups` after `SecP384r1MLKEM1024` and before `secp384r1`; change `TlsListenerTest.java:173` (it asserts the group is refused) and add the cases: a client offering only `X25519MLKEM768` completes; one offering both gets `SecP384r1MLKEM1024`; X25519 alone and P-256 are still refused.
- **Verify `pqc-enforcement-policy`.** The Quarkus TLS registry reference (quarkus.io/guides/tls-registry-reference, "main" guide, read 2026-12-11, the last 70,000 characters of the page not read; no "added in" version on the page) says: values `relaxed` (default), `client-negotiated`, `strict`; `client-negotiated` prefers post-quantum groups and falls back to classical, and needs at least one post-quantum group in `key-exchange-groups`; **with `client-negotiated` or `strict` the JDK engine is used only if it supports post-quantum key exchange ("JDK 27+"), otherwise Quarkus falls back to the native OpenSSL 3.5+ engine**; with `relaxed` the JDK engine ignores post-quantum groups before JDK 27 and a startup warning is logged; not available in native mode. This differs from the tree's reading that JDK 25.0.5 serves the hybrid group (RUNNING.md:1739). Both can be true (the JDK 25 CPU has the group and Quarkus' check may or may not use its version number), but **it is unconfirmed which engine serves the stone on JDK 25.0.5.1 with Quarkus 3.40.1.1 (pom.xml:111)**; the guide may describe a newer Quarkus. The step must establish it from the Quarkus 3.40.1.1 source (the `quarkus-tls-registry` sources jar is in the build's Maven repository, or the Quarkus repository) and from `TlsListenerTest` and note the result in RUNNING.md and SECURITY.md: which engine, whether a JDK engine needs the JDK 25 update, what happens when no engine can honour the policy (start fails? falls back?), and whether `strict` is ever safe. Honest where unconfirmed.
- The start-up line (S4): the stone logs once whether the hybrid groups are really offered (a loopback handshake of the listener, or the engine name and the groups the bucket settled on), a warning (never a failure) when not; the check is a class of its own with a unit test for "offered" (this build) and "not offered" (a fake).
- J2: a CI check that the container's JDK has the group (the floating tag, RUNNING.md:1739).
- Documents: SECURITY.md:466 (the group list, the exception for `X25519MLKEM768` written down as a 256-bit-class group outside the 384 baseline; the harvest-now exposure of browsers closed), RUNNING.md (the proxy table of 1.2, the engine finding), TLS texts of `application.properties`.
- Load gate: the 15-minute run with a matched pool after the TLS change (memory: load test is a gate for transport changes), including a TLS-1.3 handshake mix.

Hours: verify Quarkus 3 + groups and tests 3 + start-up check 3 + J2 2 + documents 3 = **14**, 1 elapsed hour for the load gate.
Criteria: 4.4 numbers 7 and 8; 13: the engine and policy semantics are written down with the source (file and line of the Quarkus source, or "unconfirmed" with the reason); 14: the 15-minute load run shows no degradation against the last run.

## PQC-1c: the E2E suite 2 convention text and vectors (documents, one test resource)

E2E.md: the formats of suite 2 (3.1), the multi-key `publicKey` syntax with `.` (3.2 rule 4, within the alphabet of Constants.java:171), the rule of the suite of a Circle with the owner's change (section 5, point 4), the numbers of section 2 in place of "the sizes leave room" (:69, :120), the correction of "neither client needs a library" (:171 region) to suite 1 only, the Open decisions entry, what an upgrade does not do, the demand on R9-E2E-3 (suite and version travel with the chamber fact); a note to the designer of R9-E2E-6 that the stone reads only `e2e` and `version`. The vectors (J1): a JDK-generated file in `eds-core/src/test/resources/test-vectors/` with the keys, the wrap, the vault and the combiner of suite 2, which Rune's and Tolk's tests must reproduce (the combiner equals HybridKem's, HybridKem.java:154-185). Hours: documents 6 + vectors 6 = **12**. Criteria: 4.4 numbers 9 and 10, and 15: a reader of E2E.md alone can implement suite 2 and reproduce the vectors in Go (stdlib) and with the chosen Rune library, checked by the clients' later tests (until then: a Go test in a scratch directory by the implementer of PQC-1c, not committed).

## PQC-1d: Rune (later, not in this run)

R1 to R4 of 4.3: the vendored library (under 30 KB gzipped, pinned by hash, a licence note), suite 2 in `convention.ts`, the suite rule including "needs a newer client", the lowest common suite at creation with the confirmation of section 5 point 4, the upgrade by key change, the remembered highest suite, texts in both languages, `vectors.json` reproducing the JDK vectors. **42 hours** (8 + 14 + 14 + 6). Order after PQC-1c; needs the owner's go.

## PQC-1e: Tolk (later, not in this run)

Suite 1 and 2 on the standard library (`crypto/mlkem`, `crypto/ecdh`, `crypto/hkdf`, in Go 1.26.8 [local]) as part of T9, the same suite rule and vectors; no ML-DSA. **10 hours beyond T9**. Order after PQC-1c and T9's design.

## Summary of order and hours

| Order | Ticket | Hours | Can change the schema |
|---|---|---|---|
| 1 | PQC-1a step 0: `public_key` decision | 4 | yes (the only one) |
| 2 | PQC-1a tests | 13 | no |
| 3 (parallel with 4) | PQC-1b | 14 (+1 elapsed) | no |
| 4 (parallel with 3) | PQC-1c | 12 | no |
| 5, later | PQC-1d Rune | 42 | no |
| 6, later | PQC-1e Tolk | 10 beyond T9 | no |

Stone and Java sides before the freeze: about 43 hours. Each sub-ticket is its own loop (one loop per correction); this file is the design for all of them and goes through R2 once.

# 7. R2 record and revisions (2026-12-11)

Reviewer: independent, read-only; verdict PASS WITH CHANGES. Each point below was checked by the designer before it was written; where the check was not possible it says so. This section overrides the text above where they differ (the wrong sentences in 1.1, 1.2 and the tables were corrected in place).

## 7.1 Point 1: what `public_key` is (corrected)

`eds_members.public_key VARCHAR(4096)` (eds-core/src/main/resources/META-INF/eds-schema.sql:210; the golden copy has it at :39; `MemberEntity.java:117`) is the **server-side hybrid key of every Member** (the stone's key, armored, the one `HybridKem` wraps the Circle Secrets to), Base64 of two length-prefixed encodings, X.509 ML-KEM-1024 1590 + P-384 120, plus two 4-byte lengths = 1718 bytes = 2292 characters (`MemberKeyPair.java:42` and `:68-69`). It is not "the stone's own key" and not the E2E key: the E2E `Member.publicKey` is `eds_members.external_key TEXT` (schema:209; golden :38). `public_key` **is in the row seal** (`MemberEntity.java:449`, `.text(publicKey)`); widening the column changes no sealed value (the seal is over the text, not the column) and no golden-seal vector. I read line 449 and the seal list; I did not run a seal test.

## 7.2 Point 2: the widening is an owner question, Q7 (conditional)

R2 finds the widening not needed: the 5748-character case is the ML-DSA key (out of 2.0, decision 6), and a second KEM for the server-side key is speculative. Widening later is a cheap, non-breaking `ALTER` but still a migration after the freeze.

**Q7 (owner): widen `eds_members.public_key` from 4096 to 16384 now?** **Decided 2026-12-11: widen** (clean break, schema version stays 4; done in R9-E2E-6's round). Cost: 4 hours (schema file, golden file, `MemberEntity` length, `PostgresSchemaTest`). Recommendation: **do not widen now** unless the owner wants the margin (1.8 times today); the real value fits, nothing in the 2.0 plan needs more, and a later widening is one `ALTER` in a migration. So: PQC-1a **step 0 and criterion 12 are conditional on a yes to Q7**; without it **PQC-1a is 13 hours**, and the whole order of section 6 starts with the PQC-1a tests. The summary table's first row (4 hours, "can change the schema: yes") exists only if Q7 is yes; the total before the freeze is then about 39 hours.

## 7.3 Point 3: facts re-searched, and the start-up criterion rewritten

Re-searched on 2026-12-11:
- JEP 527 targets JDK 27; JDK 27 was due in September 2026 [web: openjdk.org/jeps/527, inside.java 2026/02/12; the GA itself is the reviewer's statement, I did not fetch a GA page].
- Oracle's release notes for Java SE 25.0.5, dated 2026-10-20, list JDK-8314323 (Post-Quantum Hybrid Key Exchange for TLS 1.3) with the groups `X25519MLKEM768`, `SecP256r1MLKEM768` and `SecP384r1MLKEM1024`, `X25519MLKEM768` the most preferred and the default [web: oracle.com/java/technologies/javase/25-0-5-relnotes.html, regional mirrors read by search only; the main English page not read]. So the local JDK 25.0.5.1 has the groups (consistent with `TlsListenerTest`). Not separately confirmed: a backport of `SecP384r1MLKEM1024` specifically (the listing names it; a JBS entry says "Affects 27"). The same pages say 25.0.5 is not to be used after the 2026-11-17 update (this machine's 25.0.5.1 is dated that day).
- Quarkus TLS registry reference, the `pqc-enforcement-policy` property, read twice through a page-reading tool with **different results**: one read gave `relaxed` default (warns at start-up if a PQ group is set), `client-negotiated` (needs at least one PQ group in `key-exchange-groups`, prefers PQ, accepts classical clients), `strict` (only PQ), the JDK engine used only if it supports PQ ("JDK 27+"), else OpenSSL 3.5+, and an exception if no compatible engine exists; the second read of the same page (after the first 100,000 characters) found no default, no backport sentence and no start-up behaviour. The reviewer reports "JDK 27+ or 25+ after backport". **I cannot settle the start-up behaviour from the page**; it is unconfirmed until read from the Quarkus 3.40.1.1 sources (outside this task's reach) in PQC-1b.

So the sentence "nothing says so at start-up" is **withdrawn**: with `client-negotiated` the stone may fail to start, fall back to OpenSSL, or warn, depending on the engine, and which one holds on JDK 25.0.5.1 with Quarkus 3.40.1.1 is the first thing PQC-1b settles. **Acceptance 7 and the PQC-1b start-up item are rewritten:**

- 7a. PQC-1b states, from the Quarkus 3.40.1.1 source (file and line) and from a start on this build, what happens for each case: JDK engine with the group; JDK engine without it (an older JDK 25); no engine honours the policy; a group name unknown to the JDK in `key-exchange-groups` (fail / fall back / warn). Proof: a Quarkus start test in `eds-quarkus` with an unsupported group, which asserts the real behaviour found, and the written result in RUNNING.md.
- 7b. The stone's own line at start-up reports the engine in use and the groups settled on, warning when the hybrid group is not among them; it never replaces Quarkus' own failure but says it in the words of EDS. Proof: a unit test of the check class with a fake that has the group and a fake without it, plus the start test of 7a.
- 7c. If Quarkus fails the start on a JDK without the group, `RUNNING.md` says that and says how to relax it (`QUARKUS_TLS_STONE_PQC_ENFORCEMENT_POLICY=relaxed`); if it falls back to OpenSSL, the container must then carry OpenSSL 3.5, which PQC-1b must check (the Alpine image, RUNNING.md:1739).
- J2 (the CI check of the container's JDK) is kept and tests the same thing from outside.

## 7.4 Point 4: where the downgrade check lives

- The check lives **in the clients, per chamber**: each device remembers the highest suite (and highest key version) it has seen for the chamber and refuses a shared value or a secret with a lower suite.
- The value it compares is the one the stored values name: `"suite":n` in the JSON of `Circle.circleKey` (the shared value), repeated in each `Trustee.secret` and in the content header. **The stone ignores it**: it reads only `e2e` and `version`, and acceptance 5 (a test with `"suite":99` and `"suite":"x"`) pins that. The stone must never name or check the suite, so no suite parameter, header or column is added to any request or response (also in the answer of the flag of R9-E2E-6).
- The creation-time choice (section 5, point 4) is the client's and is shown to the person; nothing the stone sends is trusted as "the suite".

## 7.5 Point 5: Rune's parser

`convention.ts:12` fixes `PUBLIC_KEY_PREFIX = 'eds-e2e:1:1:'` and `parsePublicKey` (`convention.ts:155-161`) requires that prefix, decodes the rest as one Base64url and demands a 97-byte point starting with 4. A `.`-separated multi-key field, or a suite 2 key, **does not decode today** (it returns null). Rune's parser, the fingerprint and every caller are rewritten in PQC-1d (R2 of 4.3 gets this explicitly); until then a client reading a multi-key field must treat it as "no key" and wait, which the suite rule already says. A matching parser in Tolk is part of PQC-1e. Old Rune releases therefore read a Member with a suite 2 key as having none: the transition needs Members to keep the suite 1 key in the field beside the suite 2 key (3.2 rule 4), and the `.`-separated field puts the **suite 1 entry first** during the transition so that an old parser that stops at the first separator, if any, still decodes. I have not checked whether the old parser stops at a `.`: it does not (it decodes the whole remainder and fails on `.`); so the order does not help it, and **an old Rune would see a null key for a Member who adds a suite 2 key**. Options for PQC-1c to settle with the owner (not decided here): (a) a Member keeps one field of suite 1 only until the clients of the group are updated, (b) the suite 2 key goes in a separate place (the vault is private, the Circle's shared value is not per Member), (c) accept that old Rune sees no key. Recommendation: (c), with the release notes saying Rune must be updated before anyone adds a suite 2 key, since 2.0 has no released Rune clients in the field before go-live.

## 7.6 Point 6: added to the plan

PQC-1b (Java side and documents) adds, PQC-1c and PQC-1d where named:
- **Supply chain of the vendored library** (PQC-1d R1, 4 hours more): licence check and notice, the hash pinned and checked by a build step, an SBOM entry (the release plan has an SBOM step, MEMORY: "remaining order: SBOM"), a size budget enforced by a bundle-size check in the build (fail above the budget), the audit status to be **verified, not assumed** (today: none found; the maintainer's claims only), a CI scan and a Sonar scan of the vendored file (excluded from style rules, included for vulnerabilities), a note in "About Rune". PQC-1d becomes 46 hours.
- **REQUIREMENTS.md** (the transport sentence of section 5, "ML-KEM-1024 with P-384 where a client offers it", gets `X25519MLKEM768` and the browsers; goal 2's baseline gets the E2E suite 2) and **SECURITY.md** (:466 the TLS paragraph, the harvest-now exposure of suite 1, what an upgrade does not do, the library in Rune): PQC-1b/c documents, 2 hours more in PQC-1c (14 hours) and none in PQC-1b (its SECURITY.md/RUNNING.md work is there).
- **The load gate:** `X25519MLKEM768` adds an ML-KEM-768 encapsulation per full handshake (and with `SecP384r1MLKEM1024` first, a client that offers `X25519MLKEM768` and X25519 key shares only gets a HelloRetryRequest, RUNNING.md:1730; adding the group to the list can remove that round trip for browsers). It changes the cost per new TLS connection, not per request; the gate stays the 15-minute run with a matched pool (PQC-1b), **with a new-connection-heavy mix** (no keep-alive for part of the clients) so a handshake cost shows; compare against the last run. Whether it moves the result is not known until run.

## 7.7 Revised hours and order

| Order | Ticket | Hours | Schema |
|---|---|---|---|
| 0 | Q7 answered; if yes PQC-1a step 0 | 4 (conditional) | yes, only if Q7 is yes |
| 1 | PQC-1a tests | 13 | no |
| 2 (parallel with 3) | PQC-1b (adds 7a to 7c to its 14: **18**, +1 elapsed for the load gate) | 18 | no |
| 3 (parallel with 2) | PQC-1c | 14 | no |
| 4, later | PQC-1d Rune | 46 | no |
| 5, later | PQC-1e Tolk | 10 beyond T9 | no |

Stone and Java sides before the freeze: about 45 hours without Q7, 49 with it.

## 7.8 What I could not verify

- Quarkus start-up behaviour for `pqc-enforcement-policy` with an unsupported engine or group (two reads of the guide disagree; source not read).
- The JDK 27 GA page and the main-language Oracle 25.0.5 page (mirrors via search only); a separate backport of `SecP384r1MLKEM1024`.
- That a row-seal test is unaffected by widening (read the seal list, ran nothing).
- Whether any current Rune release already writes a `.`-separated field (the parser reading says it cannot read one; no writer was searched).

Done 2026-12-11: PQC-1a built, merged and gated (tests only: PqcValues, PqcSizes H2 and PostgreSQL, rotation reseal tests, EdsPqcSizesTest; whole build with tests, flow 248, together 30, Sonar passes). No limit was too small. Real figures: hybrid key entry 2232 chars (14 fit in 32768), secret about 2.4 KB, 369 chamber key versions, stone public_key 2292 of 16384. Left over for PQC-1b: the `"suite":99` / `"suite":"x"` test (the stone ignores the suite) and a FitNesse fixture.

# 8. PQC-1b: Evidence (2026-12-11, implementer; JDK 25.0.5.1 build 2026-11-17, Quarkus 3.40.1.1, Vert.x 4.5.35, OpenSSL 3.5.5)

**Source (read from the `-sources.jar` files in `~/.m2`, unpacked outside the repo).** `quarkus-tls-registry` only maps the property to Vert.x: `VertxCertificateHolder.java:118-122` (enum map), `:132-135` (groups and policy set on the options), `:137-141` (the `relaxed` warning). The default is `relaxed` (`TlsBucketConfig.java:88`). The behaviour is Vert.x 4.5.35 (`io.vertx.core.net.impl`): `SSLHelper.resolveEngineOptions` `:88-111` (for `strict` and `client-negotiated`: JDK engine if `JdkSSLEngineOptions.isPqcAvailable()`, else the OpenSSL engine if `OpenSSLEngineOptions.isPqcAvailable()`, else `VertxException "PQC enforcement policy X requires X25519MLKEM768 but neither JDK nor OpenSSL support it"`, `:111`); `JdkSSLEngineOptions.isPqcAvailable` `:67-80` (the **default** `SSLParameters.getNamedGroups()` holds one of `X25519MLKEM768`, `SecP256r1MLKEM768`, `SecP384r1MLKEM1024`, no JDK version number is read: the guide's "JDK 27+" is only a comment, `TlsBucketConfig.java:103`); `SslEngineUtils.resolveKeyExchangeGroups` `:55-87` (`strict`: not all groups post-quantum then the list is replaced by the three; `client-negotiated`: no post-quantum name in the list then the three are **prepended**, `:75-80`; `relaxed`: the list as given) and `applyNamedGroups` `:107-115` (a failure is only logged at debug). The jar has `netty-tcnative-classes` but no native library (`unzip -l eds-rune.jar` shows only `libbrotli.so`), so the OpenSSL engine does not exist in this build.

**What the JDK offers.** A 12-line program (`SSLContext.getDefault().getDefaultSSLParameters().getNamedGroups()`): `X25519MLKEM768,x25519,secp256r1,secp384r1,secp521r1,x448,ffdhe2048,...`: **`SecP384r1MLKEM1024` is not in the default list**, it works only when named (the listener test and the handshakes below). `setNamedGroups` does not validate: `NoSuchGroup` is read back as set. A client engine told to offer one group makes a ClientHello with that group in `supported_groups` (`SecP384r1MLKEM1024` 0x11ED, `X25519MLKEM768` 0x11EC, `SecP256r1MLKEM768` 0x11EB, 1859/1410/1443 bytes) and an unknown name makes a hello of 176 bytes with no group: that is how `JdkGroups` asks.

**Starts and handshakes** (the jar of this tree: `EDS_TEST_STONE=true EDS_TLS_CERT=.. EDS_TLS_KEY=.. QUARKUS_HTTP_PORT=18080 QUARKUS_HTTP_SSL_PORT=18443 [QUARKUS_TLS_STONE_*=..] java -jar eds-rune.jar`, stopped by PID; client `openssl s_client -connect localhost:18443 -tls1_3 -groups G -CAfile tls.crt`, read: `Negotiated TLS1.3 group`). "refused" = alert 10 `unexpected_message`, no cipher.

| Case | Start | `X25519MLKEM768` only | `SecP384r1MLKEM1024` only | `secp384r1` only | `X25519`, `secp256r1` only |
|---|---|---|---|---|---|
| old properties (`SecP384r1MLKEM1024,secp384r1`), client-negotiated | ok | refused | hybrid | ok (P-384) | refused |
| `SecP384r1MLKEM1024,X25519MLKEM768,secp384r1`, client-negotiated (the new default) | ok, no Quarkus message | hybrid | hybrid | ok | refused |
| the same, `relaxed` | ok, WARN "groups will be ignored" (**wrong: the groups are applied**) | hybrid | hybrid | ok | refused |
| the same, `strict` | ok | hybrid | hybrid | **refused** | refused |
| `...,Bogus,secp384r1` (unknown name), client-negotiated | ok, **silent** | hybrid | hybrid | ok | refused |
| `Bogus` alone, client-negotiated | ok, silent | hybrid (the three were prepended) | hybrid | **refused** | refused |
| default list, JVM with `-Djdk.tls.namedGroups=secp384r1,secp256r1` (**a simulation** of a JDK with no hybrid in its defaults; no older JDK 25 was on the machine), client-negotiated | **fails**: `Failed to start application ... Unable to start HTTP server ... VertxException: PQC enforcement policy CLIENT_NEGOTIATED requires X25519MLKEM768 but neither JDK nor OpenSSL support it` | | | | |
| the same JVM, `strict` | fails, same message with STRICT | | | | |
| the same JVM, `relaxed` | ok, the WARN of above; the JDK still serves the named hybrids | hybrid | hybrid | ok | refused |

Both offered: `X25519MLKEM768:SecP384r1MLKEM1024:secp384r1` negotiates `X25519MLKEM768`, `SecP384r1MLKEM1024:X25519MLKEM768` negotiates `SecP384r1MLKEM1024`, whatever the order of the stone's list (`SecP384r1MLKEM1024,X25519MLKEM768,secp384r1` and `X25519MLKEM768,SecP384r1MLKEM1024,secp384r1` both tried): **the JDK follows the client's order.** `-groups X25519:secp384r1` (X25519 key share, then P-384) is served (a retry; not captured). The start line on the shipped jar: `TlsGroupCheck: TLS key exchange groups offered: SecP384r1MLKEM1024, X25519MLKEM768, secp384r1; post-quantum: SecP384r1MLKEM1024, X25519MLKEM768 (pqc-enforcement-policy client-negotiated)`.

**Not determined:** a real JDK 25 older than the October 2026 update (none to run; the failure above is by the property, and by the source for a JDK whose default list has no hybrid); a real browser; whether such an older JDK serves a named hybrid group at all (a JDK without the ML-KEM TLS code would drop the name silently, `TlsGroupCheck` would then warn); the OpenSSL-engine path (no native library in the jar).

**Decisions from the evidence.** (1) The property is `SecP384r1MLKEM1024,X25519MLKEM768,secp384r1`, `client-negotiated` kept: P-384 clients still connect (verified), a hybrid is served to every client that offers one; `strict` refuses P-384 clients and fails to start without the JDK's hybrid, so never. (2) The start-up check is the line of `TlsGroupCheck`, a warning not a failure; Quarkus' own failure is not replaced (our code is not reached then) and RUNNING.md says how to relax it. (3) The container needs no OpenSSL 3.5 (there is no engine to fall back to; 7c). (4) **Acceptance 8 is wrong as written:** the stone does not select `SecP384r1MLKEM1024` when both hybrids are offered; the client's order decides (verified); `TlsListenerTest` asserts that. (5) A start test that fails the start on a JDK without the group is not in the suite: the JDK's default groups are read once per JVM (`isPqcAvailable` caches) so a test would poison the shared test JVM; the failure is evidence by hand above. The test that is there (`TlsUnknownGroupTest`) asserts the unknown-name behaviour.

**Done 2026-12-11 (PQC-1b implementer):** criteria 7a (this section, RUNNING.md, SECURITY.md; start test with an unsupported name: `TlsUnknownGroupTest`), 7b (`TlsGroupCheck`, `JdkGroups`; `TlsGroupCheckTest` has fakes with and without the group), 7c (RUNNING.md: the failure and `relaxed`; no OpenSSL needed), 8 (as corrected above: `TlsListenerTest`), the leftover of PQC-1a (`suite` 99 / "x" / none stored untouched: `AbstractPqcSizesTest`, H2). Not done: J2 (CI check of the container's JDK; not in this task's list), the FitNesse fixture for a PQC-sized key (skipped: FitNesse pages assert `publicKey='null'` in shared state across pages, so a key set in one page changes the expected text of others, and FitNesse may not be run here), the load gate.

**Open follow-ups (PQC-1b):** J2, a CI or start check of the container's JDK (the Containerfile tag floats), is not done. The claim that the jar has no native tcnative library (so no OpenSSL engine) was read from `unzip -l` once and has no regression test.

Done 2026-12-11: PQC-1b built, merged and gated (TLS groups `SecP384r1MLKEM1024,X25519MLKEM768,secp384r1` with client-negotiated kept; the start-up line of the groups the JDK offers, which never fails the start; the evidence in section 8; the suite 99 / x / none test; documents). Whole build with tests, flow 248, together 30 and the Sonar gate pass (new violations 0, new coverage 96.1). Not run: a load test (the load harness is started against a plain http stone unless eds.load.url says otherwise: check before the next load run), an older JDK 25 for real (simulated), FitNesse fixture for PQC-sized keys (skipped, pages assert shared state). Open: PQC-1c (suite 2 text and test vectors in E2E.md), PQC-1d (Rune, a vendored library), PQC-1e (Tolk), J2 (a check of the container's JDK) and the tcnative regression test.
