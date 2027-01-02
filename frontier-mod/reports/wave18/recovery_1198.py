"""Offline-only specification and post-run log audit. No endpoint, lifecycle or signal operations."""
from contextlib import redirect_stdout
from hashlib import md5
from io import StringIO
import json
from pathlib import Path
import re
import sys
from uuid import UUID

from absence_1198 import COHORT, FILES, HERE
from candidate import ROOT, require, sha
from followup_receipts import EXPECTED, confirm
from followups_1198 import plan

KEY = 'FR18-VISIT-8f55dc90-1198-02'
CLOSED = '92a4a2713fcf179b35bbf2e80637b56a9997283e669bd4f2274634b97ff6c436'
UUID_RE = r'[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}'
ROW = re.compile(r'^\[[^]]+\] \[Server thread/INFO\] \[STDOUT/\]: '
                 r'\[frontier\.devtest\.VisitProbe18:[^]]+\]: FRONTIER VISIT18 (.+)$')


def preview():
    require(sha(FILES/'1198-verdict.json') == CLOSED, 'first attempt record')
    with redirect_stdout(StringIO()):
        confirm('disk')
    spec = plan()
    mods = spec['steps'][0]['mods']
    require(len(mods) == 5 and all(sha(ROOT/name) == value for name,value in mods.items()), 'wrong files')
    return dict(previewOnly=True, proposedKey=KEY, previousClosed=CLOSED,
                prerequisite=dict(zip(('disk','proofSha256'), EXPECTED['disk'])),
                commit=spec['commit'], snapshot=spec['snapshot'], manifest=spec['manifest'], mods=mods,
                isolated=True, queued=False, freshWorld=spec['levelType'], worldJob=None, privateNetwork=True,
                firstJvm=['load','wait-for-chunk','baseline','six','checkpoint','interrupt'],
                guard=['dedicated child PID and start time','same process UUID','six saved identities',
                       'disk 0 -> checkpoint -> disk 1','first trader UUID and marker','exact CRASH_READY'],
                maximumSignals=1, signalWindowMs=8000, retry=False,
                secondJvm=['same directory after release','no disposable property','wait for saved chunk',
                           'recovered','at least 200 game ticks','recovered','normal stop'],
                separateEvidence=['operator approval and lease','build, world and process identity',
                                  'signal time, target and actual exit','Easy NPC files','shutdown'])


def marker(npc):
    # Java VisitorIdentity.marker() uses UUID.nameUUIDFromBytes for this exact fixture.
    pos = (3202 << 38) | (3207 << 12) | 200
    owner = UUID(int=(1198 << 64) | 1)
    key = f'minecraft:overworld|{pos}|{owner}|{npc}'
    return 'frontier:visitor/' + str(UUID(bytes=md5(key.encode('utf-8')).digest(), version=3))


def events(raw):
    rows = []
    for line in raw.splitlines():
        if line.startswith('Задание '):
            continue
        require('ASSERTFAIL' not in line, 'command failure')
        if 'FRONTIER VISIT18' in line:
            match = ROW.fullmatch(line)
            require(match, 'unexpected log source')
            rows.append(match[1])
    return rows


def check_logs(first, second):
    before, after = events(first), events(second)
    require(len(before) == 25 and len(after) == 2, 'missing or duplicate events')
    group = before[2:8]
    require(group == before[9:15] == before[17:23], 'identities changed')
    ids, stalls = [], []
    for row in group:
        m = re.fullmatch(rf'id=({UUID_RE}) marker=(\S+) stall=(null|BlockPos\{{x=-?\d+, y=-?\d+, z=-?\d+\}}) leave=(\d+)', row)
        require(m and marker(m[1]) == m[2] and int(m[4]) > 0, 'identity or marker')
        ids.append(m[1])
        if m[3] != 'null':
            stalls.append(m[3])
    seed = (HERE/'seed-075d.txt').read_text()
    require(len(set(ids)) == 6 and all(n not in seed for n in ids)
            and len(stalls) == len(set(stalls)) == 3 and ' stall=null ' not in group[0], 'wrong cohort')
    target = ids[0]
    checkpoint = re.fullmatch(rf'checkpoint flushed=6 process=({UUID_RE}) target={target} tick=(\d+)', before[16])
    require(checkpoint, 'checkpoint')
    proc = checkpoint[1]
    require(proc not in ids and before[15] == f'disk rows=6 retiring=0 process={proc} target=none'
            and before[23] == f'disk rows=6 retiring=1 process={proc} target={target}'
            and before[24] == f'CRASH_READY process={proc} trader={target} marker={marker(target)}', 'disk or ready')
    ticks = []
    for idx, label in [(0,'load fixtureTickets=1'), (1,'baseline npc=0'), (8,'six '+COHORT)]:
        row = re.fullmatch(re.escape(label)+r' tick=(\d+)', before[idx])
        require(row, 'fixture order')
        ticks.append(int(row[1]))
    ticks.append(int(checkpoint[2]))
    require(ticks == sorted(ticks) and ticks[1] > ticks[0], 'fixture time')
    restored = [re.fullmatch(rf'recovered removed={target} kept=5 claims=2 private=kept process=({UUID_RE}) tick=(\d+)', row)
                for row in after]
    a,b = restored
    require(a and b and a[1] == b[1] and a[1] not in ids+[proc]
            and int(b[2])-int(a[2]) >= 200, 'recovery or elapsed game time')
    return dict(target=target, process=proc, restored=a[1], kept=ids[1:], ticks=int(b[2])-int(a[2]))


if __name__ == '__main__':
    spec = preview()
    if len(sys.argv) == 1:
        print(json.dumps(spec, indent=2))
    elif len(sys.argv) == 3:
        print(json.dumps(dict(markersOnly=check_logs(*(Path(p).read_text() for p in sys.argv[1:])),
                              separateEvidence=spec['separateEvidence']), indent=2))
    else:
        raise SystemExit('recovery_1198.py [first-latest.txt second-latest.txt]')
