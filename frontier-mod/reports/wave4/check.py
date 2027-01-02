"""Cross-check a disposable farm run against both real server logs and the two candidate jars."""
from pathlib import Path
import hashlib
import re
import sys

root=Path(sys.argv[1])
logs=[]
for step in ('sale','reload'):
    log=(root/(step+'.log')).read_text()
    assert 'All dimensions are saved' in log and 'Wave4 FAIL' not in log
    assert log.count('Wave4 PASS '+step+' ')==1
    logs.append(log)
evidence=(root/'evidence.txt').read_text()
for suffix in ('','-devtest'):
    name='frontier-0.1.0-beta.1'+suffix+'.jar'
    installed=(root/'mods'/name).read_bytes()
    assert installed==(Path('build/libs')/name).read_bytes()
    assert hashlib.sha256(installed).hexdigest()+'  mods/'+name in evidence

def one(pattern,log):
    matches=re.findall(pattern,log)
    assert len(matches)==1,(pattern,matches)
    return matches[0]

farm=one(r'Wave4 start farmer=([0-9a-f-]{36}) tax=1000bps treasury=0 owner!=buyer',logs[0])
one(r'Wave4 arrived .*? vacancy=0 payroll=0 treasury=0 tick=\d+',logs[0])
lot,receipt=one(r'Wave4 purchase lot=([0-9a-f-]{36}) receipt=([0-9a-f-]{36}) buyer=18 seeds=4 seller=12 replay=REPLAY oversell=REFUSED',logs[0])
assert len({farm,lot,receipt})==3
one(f'Wave4 PASS sale farmer={farm} lot={lot} treasury=1 balance=11 carry=2000 wage=0 stock=2',logs[0])
one(f'Wave4 PASS reload farmer={farm} lot={lot} stock=2 balance=11 treasury=1 carry=2000 replaced=DENIED',logs[1])
for log in logs:
    for line in log.splitlines():
        if 'Wave4 ' in line: assert line in evidence
print('PASS two processes, same farmer and lot, 30 = 18 + 11 + 1 spur, 6 = 4 + 2 seeds, no wages, replacement denied')
