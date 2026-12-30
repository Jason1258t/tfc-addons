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


def observations(lines, groups):
    require('CRASH_READY' not in lines and 'ASSERTFAIL' not in lines, 'wrong mode or failed command')
    seed = (HERE/'seed-075d.txt').read_text().splitlines()[2:]
    require(len(seed)==6 and len(set(seed))==6 and seed[0].startswith('id='+TARGET+' '), 'seed identities')
    events = []
    pending = []
    for line in lines.splitlines():
        if 'FRONTIER VISIT18 ' not in line:
            continue
        row = line.split('FRONTIER VISIT18 ',1)[1]
        if row.startswith('id='):
            pending.append(row)
        else:
            require(pending == (seed if len(events) in groups else []), 'unexpected identity group before '+row)
            pending.clear()
            events.append(row)
    require(not pending, 'extra identities')
    ticks = [int(value) for row in events for value in re.findall(r' tick=(\d+)$',row)]
    require(ticks == sorted(ticks), 'reversed game time')
    return events


def validate_carry(lines):
    events = observations(lines,{0,1,3,4,5})
    require(len(events)==6,'missing or duplicate events')
    before, control, attempt, stopped, after, release = events
    times = [re.fullmatch('check '+COHORT+r' tick=(\d+)',event) for event in (before,after)]
    require(all(times) and int(times[1][1])-int(times[0][1])>=200, 'missing follow-up')
    require(control=='carry control=chest pickup=1 place=1', 'no positive control')
    require(re.fullmatch(r'carry actor=foreign carrying=false source=.+ claims=3',attempt), 'foreign pickup')
    require(re.fullmatch(r'carry foreign=blocked private=kept roster=6 tick=\d+',stopped), 'state loss')
    require(re.fullmatch(r'release fixtureTickets=0 tick=\d+',release), 'ticket not released')


def validate(lines):
    events = observations(lines,{0,1,3})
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


def audit(request, receipt, metadata, marker, name='disk'):
    seed=absence()
    require(check(seed['steps'][0],{},seed)[:2]==(SEED,'passed'),'seed receipt')
    spec=plan()
    step=next(s for s in spec['steps'] if s['name']==name)
    req=read(request)
    meta=metadata.read_text()
    raw=marker.read_text()
    match=re.match(r'Задание (\d{8}-\d{6}-[a-f0-9]{4}) ',receipt.read_text())
    require(match and match[1]!=SEED,'new job required')
    job=match[1]
    require(meta.startswith('Задание '+job+' ') and 'Задание '+job+',' in raw and
            'Приёмка: ПРОЙДЕНА.' in meta and spec['manifest'] in meta and
            req['snapshot']==spec['snapshot'] and req['requestKey']=='FR18-VISIT-8f55dc90-01-'+name
            and req['requestKey'] in meta,'wrong job or snapshot')
    require('после задания '+SEED in meta and 'мир сохранён:' not in meta and 'levelType' not in req
            and req.get('resultMode')=='metadata' and 'frontier.visit18.disposable' not in request.read_text(),
            'wrong mode or chain')
    require(req['kind']=='server' and req['commands']==step['cmd'] and req['failOn']==['ASSERTFAIL'],
            'unexpected commands')
    parent(step,{'seed':(SEED,True)},req,meta)
    hashes=re.findall(r'^свои sha256: (.+)$',meta,re.M)
    require(len(hashes)==1 and sorted(hashes[0].split('; '))==
            sorted(Path(k).name+' '+v for k,v in step['mods'].items()),'actual mod set')
    lines='\n'.join(line for line in raw.splitlines() if line.startswith('['))
    if name=='carry':
        validate_carry(lines)
        print('carry markers verified',job)
    else:
        print('disk markers verified',job,validate(lines),TARGET,'check clean shutdown separately')


if __name__=='__main__':
    carry = sys.argv[1:2]==['--carry']
    paths = sys.argv[2:] if carry else sys.argv[1:]
    if len(paths)!=4:
        raise SystemExit('disk_receipt.py [--carry] request.json receipt.txt metadata.txt markers.txt')
    audit(*map(Path,paths),name='carry' if carry else 'disk')
