import re, json, sys
src = open('./old_FINDINGS.md', encoding='utf-8').read().split('\n')
rows = []
i = src.index('## Overview')
for line in src[i+4:]:
    if not line.startswith('| '): break
    cells = [c.strip() for c in line.strip().strip('|').split(' | ')]
    if len(cells) != 7:
        print('BAD', len(cells), line[:80], file=sys.stderr); continue
    rows.append(dict(zip(['id','severity','status','scope','relevance','title','where'], cells)))
d = src.index('## Details')
details = {}; cur = None
for line in src[d+1:]:
    m = re.match(r'^### (.+?): (.*)$', line)
    if m:
        cur = {'head': m.group(1), 'title': m.group(2), 'bullets': []}
        details[m.group(1)] = cur
    elif cur is not None and line.startswith('- '):
        k = re.match(r'^- ([^:]{1,80}?):\s*(.*)$', line)
        cur['bullets'].append([k.group(1), k.group(2)] if k else ['', line[2:]])
    elif cur is not None and line.startswith('  - '):
        cur['bullets'][-1][1] += '\n' + line
    elif cur is not None and line.strip():
        cur['bullets'].append(['', line])
miss = [r['id'] for r in rows if r['id'] not in details]
extra = [k for k in details if k not in {r['id'] for r in rows}]
print(len(rows), len(details), 'no-detail:', miss, 'no-row:', extra)
json.dump({'rows': rows, 'details': details}, open('./ledger.json', 'w'), indent=1)
import collections
print(collections.Counter((r['scope'], r['status'].split(' ')[0].strip(';')) for r in rows))
