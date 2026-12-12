// Checks of the presence line (ticket R-DOCS-1, criterion 10b, the validator and the table): src/document-presence.ts.
// Called by scripts/test-documents.ts; runs alone too:  node scripts/documents-presence-checks.ts
import {
  BEAT_MS, beatText, EXPIRY_MS, Editors, leavingDue, MAX_PAYLOAD, MAX_TRACKED, mayBeat, parseBeat, SIGNAL_INTERVAL_MS,
} from '../src/document-presence.ts';

type Same = (what: string, actual: unknown, expected: unknown) => void;

const DOC = '5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a';
const OTHER = '11111111-2222-4333-8444-555555555555';

export function presenceChecks(same: Same): void {
  same('10b: the numbers are a beat of 15 s, an expiry of 45 s, and the stone\'s 2 s', [BEAT_MS, EXPIRY_MS, SIGNAL_INTERVAL_MS],
    [15000, 45000, 2000]);
  same('10b: a beat is a small JSON object with two fields', beatText(DOC, 'edit'), `{"doc":"${DOC}","state":"edit"}`);
  same('10b: and is far inside the limit of a signal and of a payload', beatText(DOC, 'stop').length < MAX_PAYLOAD / 2, true);
  same('10b: a beat which was sent is read', parseBeat(beatText(DOC, 'edit')), { doc: DOC, state: 'edit' });
  same('10b: a stop is read too', parseBeat(beatText(DOC, 'stop')), { doc: DOC, state: 'stop' });
  same('10b: the ID is kept in lower case', parseBeat(beatText(DOC.toUpperCase(), 'edit')), { doc: DOC, state: 'edit' });

  const hostile: [string, unknown][] = [
    ['too long', `{"doc":"${DOC}","state":"edit","x":"${'a'.repeat(MAX_PAYLOAD)}"}`],
    ['exactly over the limit', ' '.repeat(MAX_PAYLOAD + 1) + beatText(DOC, 'edit')],
    ['not JSON', 'edit'],
    ['empty', ''],
    ['a number', '5'],
    ['null', 'null'],
    ['an array', `["${DOC}","edit"]`],
    ['a string', `"${DOC}"`],
    ['an unknown field', `{"doc":"${DOC}","state":"edit","name":"x"}`],
    ['a missing field', `{"doc":"${DOC}"}`],
    ['a wrong name of a field', `{"doc":"${DOC}","mode":"edit"}`],
    ['a number as the ID', '{"doc":5,"state":"edit"}'],
    ['an ID which is no UUID', '{"doc":"../../etc/passwd","state":"edit"}'],
    ['an ID with a script', '{"doc":"<script>alert(1)</script>","state":"edit"}'],
    ['an ID of the right length with other characters', '{"doc":"zzzzzzzz-zzzz-zzzz-zzzz-zzzzzzzzzzzz","state":"edit"}'],
    ['an unknown state', `{"doc":"${DOC}","state":"admin"}`],
    ['a state which is no text', `{"doc":"${DOC}","state":true}`],
    ['a prototype key', `{"__proto__":{"doc":"${DOC}","state":"edit"},"doc":"${DOC}"}`],
    ['a number which is no payload', 12345],
    ['undefined', undefined],
    ['an object, not text', { doc: DOC, state: 'edit' }],
  ];
  for (const [what, raw] of hostile) {
    same(`10b: a hostile payload (${what}) is ignored`, parseBeat(raw), null);
  }
  // The bound is exact: 200 characters are read, 201 and far more are not (spaces make a valid beat long).
  const beat = beatText(DOC, 'edit');
  same('10b: a beat of exactly 200 characters is read', parseBeat(beat + ' '.repeat(MAX_PAYLOAD - beat.length)),
    { doc: DOC, state: 'edit' });
  same('10b: one of 201 is not', parseBeat(beat + ' '.repeat(MAX_PAYLOAD + 1 - beat.length)), null);
  same('10b: one of 5,000 is not', parseBeat(beat + ' '.repeat(5000)), null);

  // Who is heard
  {
    const editors = new Editors();
    editors.hear('m1', 'anna', { doc: DOC, state: 'edit' }, 0);
    same('10b: a member who beat is editing', editors.who(DOC, 1000), ['anna']);
    same('10b: not in another document', editors.who(OTHER, 1000), []);
    same('10b: not counted when it is oneself', editors.who(DOC, 1000, 'm1'), []);
    same('10b: shown 44 s after the last beat', editors.who(DOC, 44_999), ['anna']);
    same('10b: not 45 s after the last beat', editors.who(DOC, 45_000), []);
    editors.hear('m1', 'anna', { doc: DOC, state: 'edit' }, 40_000);
    same('10b: a new beat renews it', editors.who(DOC, 80_000), ['anna']);
    editors.hear('m1', 'anna', { doc: DOC, state: 'stop' }, 81_000);
    same('10b: a stop ends it at once', editors.who(DOC, 81_001), []);
    editors.hear('m2', 'bo', { doc: DOC, state: 'edit' }, 90_000);
    editors.hear('m3', 'anna', { doc: DOC, state: 'edit' }, 90_000);
    editors.hear('m4', 'anna', { doc: DOC, state: 'edit' }, 90_000);
    same('10b: several are listed in order, a name once', editors.who(DOC, 90_001), ['anna', 'bo']);
    editors.hear('m2', 'bo', { doc: OTHER, state: 'edit' }, 91_000);
    same('10b: a member who moved to another document is no longer in the first', editors.who(DOC, 91_001), ['anna']);
    editors.hear('', 'x', { doc: DOC, state: 'edit' }, 91_000);
    editors.hear('m9', '', { doc: DOC, state: 'edit' }, 91_000);
    same('10b: no member or no name: ignored', editors.size, 3);
  }
  {
    const editors = new Editors();
    for (let i = 0; i < 100; i++) {
      editors.hear(`m${i}`, `n${i}`, { doc: DOC, state: 'edit' }, 0);
    }
    same('10b: 100 senders: at most 50 are tracked', editors.size, MAX_TRACKED);
    same('10b: the first 50 are the ones shown', editors.who(DOC, 1).length, MAX_TRACKED);
    editors.hear('late', 'late', { doc: DOC, state: 'edit' }, 46_000);
    same('10b: when the others have expired, a new one is tracked', editors.who(DOC, 46_001), ['late']);
    const long = new Editors();
    long.hear('m', 'x'.repeat(500), { doc: DOC, state: 'edit' }, 0);
    same('10b: a name is cut at 75 characters', long.who(DOC, 1)[0].length, 75);
  }

  // When a beat may be sent
  same('10b: a beat only when editing, allowed to write and the feature ON',
    [mayBeat(true, true, true), mayBeat(false, true, true), mayBeat(true, false, true), mayBeat(true, true, false)],
    [true, false, false, false]);
  same('10b: a leaving beat only if the stone would not drop it',
    [leavingDue(null, 5), leavingDue(1000, 2999), leavingDue(1000, 3000)], [true, false, true]);
}

if (process.argv[1] !== undefined && import.meta.url.endsWith(process.argv[1].split('/').pop() as string)) {
  let checks = 0;
  const failures: string[] = [];
  presenceChecks((what, actual, expected) => {
    checks++;
    if (JSON.stringify(actual) !== JSON.stringify(expected)) {
      failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
    }
  });
  if (failures.length > 0) {
    console.error(`${failures.length} of ${checks} presence checks failed:\n${failures.join('\n')}`);
    process.exit(1);
  }
  console.log(`presence: ${checks} checks passed.`);
}
