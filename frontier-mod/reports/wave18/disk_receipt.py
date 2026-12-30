"""Read a normal disk probe receipt. Never issue, resume or interrupt a process."""
from pathlib import Path
import re
import sys
from uuid import UUID

from absence_1198 import COHORT, HERE, parent, read, require
from absence_receipts import SEED, check
from absence_1198 import plan as absence
from followups_1198 import plan

TARGET = '752d1e6b-1f0e-4ecc-894e-4e26fe889273'


def validate(lines):
    require('CRASH_READY' not in lines and 'ASSERTFAIL' not in lines, 'wrong mode or failed command')
    events = [line.split('FRONTIER VISIT18 ',1)[1] for line in lines.splitlines()
              if 'FRONTIER VISIT18 ' in line and 'FRONTIER VISIT18 id=' not in line]
    require(len(events)==5,'missing or duplicate events')
    check, original, checkpoint, updated, done = events
    require(re.fullmatch('check '+COHORT+r' tick=\d+',check),'wrong cohort')
    match = re.fullmatch(r'disk rows=6 retiring=0 process=([0-9a-f-]+) target=none',original)
    require(match,'missing zero-retirement snapshot')
    proc=str(UUID(match[1]))
    require(re.fullmatch('checkpoint flushed=6 process='+proc+' target='+TARGET+r' tick=\d+',checkpoint),
            'checkpoint target or process changed')
    require(updated=='disk rows=6 retiring=1 process='+proc+' target='+TARGET,'disk target or count')
    require(re.fullmatch('readback verified=6 retiring=1 target='+TARGET+' process='+proc+r' tick=\d+',done),
            'missing final readback')
    return proc


def audit(request, receipt, metadata, marker):
    seed=absence()
    require(check(seed['steps'][0],{},seed)[:2]==(SEED,'passed'),'seed receipt')
    spec=plan()
    step=next(s for s in spec['steps'] if s['name']=='disk')
    req=read(request)
    meta=metadata.read_text()
    raw=marker.read_text()
    match=re.match(r'Задание (\d{8}-\d{6}-[a-f0-9]{4}) ',receipt.read_text())
    require(match and match[1]!=SEED,'new job required')
    job=match[1]
    require(meta.startswith('Задание '+job+' ') and 'Задание '+job+',' in raw and
            'Приёмка: ПРОЙДЕНА.' in meta and spec['manifest'] in meta and
            req['snapshot']==spec['snapshot'] and req['requestKey'] in meta,'wrong job or snapshot')
    require(req['kind']=='server' and req['commands']==step['cmd'] and req['failOn']==['ASSERTFAIL'],
            'unexpected commands')
    parent(step,{'seed':(SEED,True)},req,meta)
    require((HERE/'seed-075d.txt').read_text().splitlines()[2].startswith('id='+TARGET+' '),'wrong seed trader')
    proc=validate('\n'.join(line for line in raw.splitlines() if line.startswith('[')))
    print('normal readback verified',job,proc,TARGET)


if __name__=='__main__':
    if len(sys.argv)!=5:
        raise SystemExit('disk_receipt.py request.json receipt.txt metadata.txt markers.txt')
    audit(*map(Path,sys.argv[1:]))
