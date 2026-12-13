import json, re, sys, collections
sys.path.insert(0, '.')
import new_stone, new_clients, new_rest, new_review
OLD = open('./old_FINDINGS.md', encoding='utf-8').read()
L = json.load(open('./ledger.json'))
rows, details = L['rows'], L['details']
NEW = new_stone.ROWS + new_clients.ROWS + new_rest.ROWS + new_review.ROWS
HEAD = open('./head.md', encoding='utf-8').read()

def section(name, until):
    a = OLD.index('\n## ' + name + '\n'); b = OLD.index('\n## ' + until + '\n')
    return OLD[a + len(name) + 5:b].strip('\n')

# Rows which this review folds into a new row, and notes on rows which it found again.
FOLDED = {'R8-HTTP-2a': 'R9-HTTP-4', 'R6-BBOX-9 / R8-BBOX-7': 'R9-DOC-1'}
NOTES = {
 'AUTH-6 / R6-AUTHZ-2 / R8-AUTHZ-1': 'found again; SECURITY.md says "A removal or a demotion counts at once", which a pending invitation contradicts',
 'R5-HTTP-11 / R6-HTTP-6 / R7-HTTP-1 / R7-FEAT-3 / R8-HTTP-4': 'the connections per Member and the unsent budget are fixed (R9-HTTP-5); what remains is R10-HTTP-1; the reviewer found the missing Origin check sound (the token comes in the AUTH frame, no cookies)',
 'NAMES-CHAMBER-1': 'Tolk does not encrypt the names at all (R9-E2E-1), and is not meant to work with chambers (owner; R9-TOLK-9): the Tolk half of this row closes when Tolk refuses them',
 'F4-3': 'the Tolk side is outside its three tasks (R9-TOLK-9)',
 'F4-4': 'the Tolk side is outside its three tasks (R9-TOLK-9)',
 'TOPIC6-6 / R6-CRYPTO-6': ' **2026-12-11 (T8):** the stones view hints at the cause; no rule.',
 'OPS4-4': ' **2026-12-11 (T8):** the stones view has a hint which covers trusting everybody (0.0.0.0/0); no rule.',
 'CLI-2': ' **2026-12-11 (T6f):** the warning now names HTTP_PROXY or http_proxy and NO_PROXY or no_proxy (German too); `tolk status` alone does not warn; the transport stays as the owner decided.',
 'T2-1': ' **2026-12-11 (T6f):** the warning names both spellings of the variables; `tolk status` alone does not warn.',
 'ACCESS-1c': 'the administration of rooms in the TUI is outside the three tasks (R9-TOLK-9); the settings are the third',
 'RUNE4-1': 'found again, and one entry which throws takes the whole calendar: R9-RUNE-3',
 'OPS-2': 'found again (the runroot under /tmp without a check of the owner; `clean` runs `podman system reset`, R9-OPS-6)',
 'OPS-3 / R6-BBOX-13': 'found again (the log holds the claim code of a new stone)',
 'OPS-4 / R6-CRYPTO-16 / R6-BBOX-15 / R8-BBOX-5': 'found again',
 'OPS-5 / R2-OPS-8 / R5-BBOX-6 / R5-BBOX-7': 'found again; the CI part is R9-OPS-2; this host builds Tolk with go1.26.8, so the record of the Go standard library does not fail',
 'R6-BBOX-4 / R8-BBOX-2': 'found again',
 'R6-HTTP-7 / R8-FEAT-11': 'found again (a page of 200 entries with content)',
 'GATE-1': 'the date it names is today',
 'REV-N3': 'and a rotation which fails is offered again at every request: R9-CRYPTO-2 (the integrity failure of a key or Trustee row is closed by R9-CRYPTO-1)',
 'WEB-3': 'found again (R9-RUNE-10 i)',
 'WEB-4 / R2-HTTP-10': 'found again',
 'R2-DATA-8 / R6-CRYPTO-17': 'a NullPointerException stops the whole batch too: R9-CRYPTO-6 (a)',
 'NEW-7': 'the same family: R9-CRYPTO-5',
 'HTTP4-7 / BLACKBOX4-10': 'see R9-HTTP-3 (b)',
 'R6-HTTP-14': 'the certificate is not checked for its dates either: R9-HTTP-7 (a)',
 'R5-CRYPTO-1': 'what the row seals leave open was found two more times: R9-FEAT-2, R9-DOC-1 (b); R9-CRYPTO-1 (the key rows) is closed and sealed since 2026-12-11',
 'REV4-1': 'a consequence which was not weighed: R9-FEAT-2',
 'R6-BBOX-11': 'and what the ceiling does not count: R9-FEAT-1',
 'R8-FEAT-5': 'see R9-FEAT-4 (a)',
 'CLI-6': 'the reviewer found a kernel check of the peer on Linux and macOS and none on Windows',
 'T2-1': 'see R9-TOLK-7 (b)',
 'TEST-1': 'the class passed in the run of 2026-12-10; not repeated 200 times',
 'TEST-2': 'the flood test of `PeersTest` failed in four of six whole runs of eds-core on this machine (12.8 to 20.5 s against the bound of 10 s), and it stops `./eds.sh build --test` before FitNesse and the flow step. Fixed on `iteration/round-9` (dd8bc3fc: the bound is one for a stall, 120 s): the class ran green, 32 of 32, and so did the whole build with tests on 2026-12-10 (`./eds.sh build --test --no-sonar` at ef43fb44, exit 0). The second half of the row (EdsSlowReaderTest) is untouched, so the row stays for it',
 'R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3': 'and "ready" comes before the claim gate is set: R9-OPS-7',
 'ACCESS-2': 'it is what makes R9-TOLK-1 reachable',
}
STATUS_SET = {
 'NAMES-CHAMBER-1': 'Accepted (owner, 2026-12-07). Closed 2026-12-11 (T2): Tolk no longer works with chambers or their names, so its dot rule in a chamber is no longer an issue; what remains of the name rule is Rune and the stone',
 'CRYPTO-2 / R6-BBOX-16': 'Accepted (owner, 2026-12-11: what is left is BLACKBOX4-3; a refusal of the starting source can break Kubernetes secrets, so no code; written in SECURITY.md, "The MasterKey source")',
 'BLACKBOX3-7': 'Accepted (owner, 2026-12-11: with CRYPTO-2; the claim refuses a source which group or others may read, 69da6e0b; the rest is BLACKBOX4-3)',
}
CLOSED = {'TEST-1'}   # closed with T3 (2026-12-11): the test and the TUI are deleted
APPEND = {   # carried rows: a sentence added to the status
 'F4-3': ' **2026-12-11 (T3):** Tolk side removed with `features`; the row stays for Rune.',
 'R5-BBOX-13 / R8-BBOX-10': ' **2026-12-13:** REVIEW_MISTRAL.md (TOLKOPS1, Low, run by the reviewer) found it open at all four sites (eds.sh :1388, :1424; stone :1992, :2035: `printf` with `%s`, which we read again) and its guard wider than the row says: a TAB, a newline or any control character in the admin account (or the claim code) breaks the MasterKey request, answered "no answer from EDS (?)" at the claim and unlock moments; the guard (eds.sh :1337, :1381) refuses only quote and backslash. Reported and confirmed by us in the code; the run is the reviewer\'s. Close: build the body with `jq -n`, or refuse every character below 0x20 and DEL. Operations are on hold until Tolk is final (owner, 2026-12-13).',
 'TOPIC6-3': ' **2026-12-13:** REVIEW_MISTRAL.md TOLKOPS4 (Low): `stone check` tests the mode of the MasterKey files but not their owner (stone :1394, :1407, find -perm only; read by us), so a root-owned 0600 `masterkey.next` passes and locks the stone at the take-over; this is the remainder named here (NEW-10).',
 'NEW-10': ' **2026-12-13:** found again by REVIEW_MISTRAL.md TOLKOPS4 (confirmed by us in the code: stone :1394 and :1407 check the mode only); close: flag a MasterKey file whose owner is not `$(id -u)`.',
 'WEB-3': ' **2026-12-13:** REVIEW_MISTRAL.md RUNE4 (Info) found the status-key half again (`stones.ts` :19-33, plain localStorage under `KEY + memberId`, read by us); it survives logout and restart. Close it names: sessionStorage, or seal under the account key and clear at logout. Not a new row.',
 'HTTP4-7 / BLACKBOX4-10': ' **2026-12-13:** see R10-BBOX-2 (a bare 400 or 404 for malformed typed input).',
 'F4-4': ' **2026-12-11 (T3):** Tolk side removed with `features`; the row stays for Rune.',
 'ACCESS-1c': ' **2026-12-11 (T3):** the Tolk half (the room administration in the TUI) is deleted; the rest is Rune and the stone.',
}
REPLACE = {'T2-1': ('at register, `update --url`, `accept` and once per `tolk login`', 'at register, `update --url` and once per `tolk login` (`accept` was deleted with T4, 2026-12-11)')}
SCOPES = [('Backend', 'The stone'), ('Chambers', 'Chambers (the convention both clients share)'), ('Rune', 'Rune'), ('Tolk', 'Tolk'), ('Ops', 'Operations and build'), ('Docs', 'Documents'), ('Website', 'The website (repository `eds-website`)')]
SEV = {'Critical': 0, 'High': 1, 'Medium': 2, 'Low': 3, 'Info': 4}
VER = {'coord': 'read briefly by the coordinator, not reviewed', 'code': 'read in the code again by the coordinator', 'reviewer': 'traced by the reviewer', 'plausible': 'plausible: the logic was traced, the effect not shown', 'experiment': 'run by the reviewer'}
VSHORT = {'coord': 'coordinator', 'code': 'checked twice', 'reviewer': 'reviewer', 'plausible': 'plausible', 'experiment': 'run'}

def state(r):
    s = r['status']
    if s.startswith('Open'): return 'Open'
    if s.startswith('Partly'): return 'Partly'
    return 'Accepted'
def cell(t): return t.replace('|', '\\|').replace('\n', ' ')

carried = [r for r in rows if r['id'] not in FOLDED and r['id'] not in CLOSED]
for r in carried:
    if r['id'] in STATUS_SET: r['status'] = STATUS_SET[r['id']]
    if r['id'] in APPEND: r['status'] += APPEND[r['id']]
    if r['id'] in REPLACE: r['status'] = r['status'].replace(*REPLACE[r['id']])
out = [HEAD.rstrip('\n'), '']

# ---- counts
cnt = collections.Counter(); scnt = collections.Counter()
for n in NEW: cnt[(n['sev'], 'New')] += 1; scnt[(n['scope'], 'New')] += 1
for r in carried: cnt[(r['severity'], state(r))] += 1; scnt[(r['scope'], state(r))] += 1
out += ['## Counts', '', 'One row is one flaw. "New" are the rows of 2026-12-10 and of the reviews of 2026-12-13 (REVIEW_MISTRAL.md, REVIEW_CODEX.md), which are not fixed; the others are carried over from the file as it was at `374ac663`.', '',
        '| Severity | New (open) | Carried, open | Carried, partly fixed | Accepted | Total |', '|---|---|---|---|---|---|']
tot = collections.Counter()
for s in ['Critical', 'High', 'Medium', 'Low', 'Info']:
    v = [cnt[(s, k)] for k in ('New', 'Open', 'Partly', 'Accepted')]
    for k, x in zip(('New', 'Open', 'Partly', 'Accepted'), v): tot[k] += x
    out.append(f'| {s} | ' + ' | '.join(map(str, v)) + f' | {sum(v)} |')
v = [tot[k] for k in ('New', 'Open', 'Partly', 'Accepted')]
out.append('| **Total** | ' + ' | '.join(map(str, v)) + f' | {sum(v)} |')
out += ['', '| Scope | New (open) | Carried, open | Carried, partly fixed | Accepted | Total |', '|---|---|---|---|---|---|']
for key, name in SCOPES:
    v = [scnt[(key, k)] for k in ('New', 'Open', 'Partly', 'Accepted')]
    out.append(f'| {name.split(" (")[0]} | ' + ' | '.join(map(str, v)) + f' | {sum(v)} |')
out.append('')

# ---- overview by scope
out += ['## Overview', '', 'By scope; in each the rows of 2026-12-10 first, then what is carried over and still open or partly fixed, then what is accepted. "Checked" says how far a new row was verified: *checked twice* (found by a reviewer and read in the code again by the coordinator), *run* (the reviewer ran it), *reviewer* (traced in the code by the reviewer only), *plausible* (the logic was traced, the effect was not shown), *coordinator* (read briefly by the coordinator only). The relevance of a new row is a proposal; the owner decides.', '']
for key, name in SCOPES:
    out += [f'### {name}', '']
    new = sorted([n for n in NEW if n['scope'] == key], key=lambda n: SEV[n['sev']])
    if new:
        out += ['Found on 2026-12-10 and 2026-12-13:', '', '| ID | Severity | Relevance | Checked | Title |', '|---|---|---|---|---|']
        for n in new:
            i = n['id'] + ''.join(' / ' + k for k, t in FOLDED.items() if t == n['id'])
            out.append(f"| {i} | {n['sev']} | {n['rel']} | {VSHORT[n['v']]} | {cell(n['title'])} |")
        out.append('')
    mine = [r for r in carried if r['scope'] == key]
    op = sorted([r for r in mine if state(r) != 'Accepted'], key=lambda r: (SEV[r['severity']], state(r)))
    if op:
        out += ['Carried over, open or partly fixed:', '', '| ID | Severity | Status | Relevance | Title |', '|---|---|---|---|---|']
        for r in op:
            st = r['status'] + (f" **2026-12-10:** {NOTES[r['id']]}." if r['id'] in NOTES else '')
            out.append(f"| {r['id']} | {r['severity']} | {cell(st)} | {r['relevance']} | {cell(r['title'])} |")
        out.append('')
    ac = sorted([r for r in mine if state(r) == 'Accepted'], key=lambda r: SEV[r['severity']])
    if ac:
        out += ['Accepted (a limit which is written down, by design, or accepted by the owner or by the small-group lens):', '', '| ID | Severity | Why | Title | Where |', '|---|---|---|---|---|']
        for r in ac:
            st = r['status'] + (f" **2026-12-10:** {NOTES[r['id']]}." if r['id'] in NOTES else '')
            out.append(f"| {r['id']} | {r['severity']} | {cell(st)} | {cell(r['title'])} | {cell(r['where'])} |")
        out.append('')
missing = [k for k in NOTES if k not in {r['id'] for r in rows}]
assert not missing, missing

# ---- sections kept from the old file
out += ['## Owner decisions waiting', '',
 'Nothing here is decided; until the owner decides, the safest minimal behaviour stays (`ITERATIONS.md`, section 9).', '',
 open('./decisions.md', encoding='utf-8').read().strip('\n'), '',
 '**Carried over** (as written before 2026-12-10; "now" is the behaviour of the tree, "parked" is what `iteration/round-2` would bring)', '']
dec = section('Owner decisions waiting', 'Parked work').split('\n')
dec = [l for l in dec if not l.startswith('Nothing here is decided') and not l.startswith('- MasterKey file sources.')]
out += ['\n'.join(dec).strip('\n'), '']
out += ['## Parked work', '', 'Kept as it was written. The branch `iteration/round-2` is not in the checkout this file was written on (2026-12-10: `feature/refactor` and `master` only), so nothing below was read again.', '', section('Parked work', 'Known limits'), '']
out += ['## Known limits', '', section('Known limits', 'Details'), '']

# ---- details
out += ['## Details', '', 'The rows of 2026-12-10 and 2026-12-13 in full, then the rows carried over which are open or partly fixed. An accepted row has its line in the Overview only; how it is reproduced and what would close it is in the file as it was (`git show 374ac663:accessories/design/FINDINGS.md`).', '', '### The rows of 2026-12-10 and 2026-12-13', '']
for key, name in SCOPES:
    for n in sorted([n for n in NEW if n['scope'] == key], key=lambda n: SEV[n['sev']]):
        i = n['id'] + ''.join(' / ' + k for k, t in FOLDED.items() if t == n['id'])
        out += [f"#### {i}: {n['title']}", '',
                f"- Severity: {n['sev']}; {VER[n['v']]}",
                f"- Scope: {name.split(' (')[0]}; relevance: {n['rel']}",
                f"- Where: {n['where']}", f"- What: {n['what']}", f"- Reproduction: {n['repro']}"] + ([f"- {n['owner'] if n['owner'].startswith('Owner (2026-12-13') else 'Owner (2026-12-10): ' + n['owner']}"] if n.get('owner') else []) + ([f"- {n['step']}"] if n.get('step') else []) + [f"- To close it: {n['close']}", '']
out += ['### Carried over, open or partly fixed', '']
KEEP = ('Where', 'Reproduction', 'Reproduction (before 00b80d9b)', 'What', 'What is not covered', 'To close it', 'To close it (option, not decided as needed)', 'Owner decision', 'Note', 'Not run', 'Cause (not proven)')
for key, name in SCOPES:
    for r in sorted([r for r in carried if r['scope'] == key and state(r) != 'Accepted'], key=lambda r: SEV[r['severity']]):
        d = details.get(r['id'])
        out += [f"#### {r['id']}: {r['title']}", '', f"- Severity: {r['severity']}", f"- Status: {r['status']}", f"- Relevance: {r['relevance']}"]
        if d:
            for k, v in d['bullets']:
                if k in KEEP: out.append(f'- {k}: {v}')
        else:
            out.append(f"- Where: {r['where']}")
        if r['id'] in NOTES: out.append(f"- 2026-12-10: {NOTES[r['id']]}")
        out.append('')
text = '\n'.join(out).rstrip('\n') + '\n'
text = text.replace('@@NEW@@', str(len(NEW))).replace('@@NOTED@@', str(len(NOTES)))
open('./FINDINGS.new.md', 'w', encoding='utf-8').write(text)
print(len(text), 'bytes;', len(NEW), 'new;', len(carried), 'carried;', dict(tot))
ids = [n['id'] for n in NEW]; assert len(ids) == len(set(ids))
