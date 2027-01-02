"""Audit the operator's four allocation files and three identities lists against 075d offline."""
from pathlib import Path
import json
import re
import sys

from absence_1198 import parent
from allocation_1198 import plan, SEED, summarize
from receipts import HERE, read, require, sha


def cohort(raw):
    expected=(HERE/'seed-075d.txt').read_text().splitlines()[2:]
    require(len(expected)==len(set(expected))==6,'seed list')
    group=[]
    actions=[]
    for line in raw.splitlines():
        if not line.startswith('['):
            continue
        require(not any(s in line for s in ('ASSERTFAIL','CRASH_READY','MixinApplyError')),'failed run')
        if 'FRONTIER VISIT18 ' in line:
            source,body=line.split('FRONTIER VISIT18 ',1)
            require('VisitProbe18:' in source and '[Server thread/INFO]' in source,'VISIT18 source')
            if body.startswith('id='):
                group.append(body)
            else:
                require(group==expected,'unexpected identities, order, claim, marker or leave time')
                actions.append(body.split()[0])
                group=[]
        elif line.endswith('Stopping server'):
            actions.append('stop')
        elif line.endswith('All dimensions are saved'):
            actions.append('save')
    require(not group and actions==['check','check','release','stop','save'],'sequence or shutdown')


def audit(key,req,receipt,meta,log):
    spec=plan()
    query=read(req)
    record=meta.read_text()
    raw=log.read_text()
    match=re.match(r'Задание (\d{8}-\d{6}-[a-f0-9]{4}) ',receipt.read_text())
    require(match,'job receipt')
    job=match[1]
    require(job!=SEED and record.startswith('Задание '+job+' ') and 'Задание '+job+', журнал latest:' in raw
            and query['requestKey']==key and key in record and 'после задания '+SEED in record
            and spec['manifest'] in record and query['snapshot']==spec['snapshot'] and spec['snapshot'] in record
            and query['kind']=='server' and query['commands']==spec['commands'] and query['failOn']==spec['failOn']
            and query['resultMode']=='metadata' and 'Приёмка: ПРОЙДЕНА.' in record and 'levelType' not in query,
            'allocation inputs')
    parent(dict(world='seed',save=False,mods=spec['mods']),{'seed':(SEED,True)},query,record)
    cohort(raw)
    return dict(job=job,after=SEED,inputs={p.name:sha(p) for p in (req,receipt,meta,log)},**summarize(raw))


if __name__=='__main__':
    if len(sys.argv)!=6:
        raise SystemExit('allocation_receipt.py approved-key request.json receipt.txt metadata.txt markers.txt')
    print(json.dumps(audit(sys.argv[1],*map(Path,sys.argv[2:])),indent=2))
