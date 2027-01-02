"""One-way upgrade of the saved 57194e4d yard. Local verification only."""
from pathlib import Path
import json
import re
import sys
from uuid import UUID

from candidate import ROOT, require, sha
from guide_profile import files
from postal_1245 import differences
from receipts import FILES, HERE, read
from treasury_1205 import plan as treasury

WORLD='20261230-132006-e099'
KEY='FR18-UPGRADE-ae80caf6-01'
PROBE='d78a3e8b6d3ae207b09d0d210938ae55a58e8ca2fd313044fe37edac54c94640'
OVERLAY='build/wave18/guide01-6dff'
MARKERS=[
    ('bench','CRAFT resultSlot=5 consumed=true frame=4 roof=3 core=1 planner=1 mailbox=1 framesLeft=2'),
    ('book','BOOK nodes=25 tasks=26 edges=32 rewards=0 inherited=10 P7=kept'),
    ('book','PATH unlocked=15 roundtrip=25 detached=true other=empty'),
    ('tick','PASS yard=II turnover=2 wage=64 reserve=64 source=unchanged id='),
]


def plan():
    spec=treasury()
    proof=FILES/'guide-start.proof.json'
    require(sha(proof)=='40da0a5d6590ef378fda29344dcdbdbaccd43d09d3eaf9270f5ebf29ab8cb5cf','changed parent proof')
    saved=read(proof)
    require(saved['job']==WORLD and saved['verdict']=='passed' and saved['parent'] is None
            and saved['manifest']==spec['manifest'] and saved['snapshot']==spec['snapshot'],'parent')
    for path,digest in {**saved['checked'],**saved['mods']}.items():
        require(sha(FILES/path)==digest,'parent artifact '+path)
    require(sha(FILES/'guide01-e099.checked.metadata.txt')==saved['checked']['guide-start.metadata.txt']
            and 'мир сохранён:' in (FILES/'guide-start.metadata.txt').read_text(),'unconfirmed save')
    require(read(FILES/'guide-start.request.json')['overlay']==str(ROOT/OVERLAY),'old overlay')
    guide=read(HERE/'ae80caf6.json')['guide']
    require(guide==read(HERE/'57194e4d.json')['guide'] and files(ROOT/OVERLAY)==guide['overlay'],'book changed')
    mods=spec['mods']
    old,=(k for k in mods if k.endswith('-devtest.jar'))
    probe=Path('build/upgrade-probe/probe')/Path(old).name
    require(sha(ROOT/probe)==PROBE,'probe drift')
    differences(ROOT/old,ROOT/probe,{'frontier/devtest/Upgrade18.class'},set())
    del mods[old]
    mods[str(probe)]=PROBE
    return dict(previewOnly=True,commit=spec['commit'],snapshot=spec['snapshot'],manifest=spec['manifest'],
                mods=mods,overlay=OVERLAY,overlayFiles=guide['overlay'],requestKey=KEY,after=WORLD,worldJob=WORLD,
                kind='server',commands=['frontier-upgrade18','sleep 16'],saveWorld=False,
                failOn=['ASSERTFAIL'],resultMode='metadata')


def events(raw,markers=MARKERS):
    rows=[line for line in raw.splitlines() if line.startswith('[')]
    require(not any('ASSERTFAIL' in s or 'MixinApplyError' in s for s in rows),'probe error')
    seen=[(i,s) for i,s in enumerate(rows) if 'FRONTIER UPGRADE18 ' in s]
    require(len(seen)==len(markers),'missing or duplicate marker')
    for n,((_,s),(method,expected)) in enumerate(zip(seen,markers)):
        origin,body=s.split('FRONTIER UPGRADE18 ',1)
        require('[Server thread/INFO]' in origin and f'frontier.devtest.Upgrade18:{method}:' in origin,'source')
        if n<len(markers)-1:
            require(body==expected,'unexpected '+method)
        else:
            require(body.startswith(expected),'yard')
            yard=UUID(body[len(expected):])
            require(yard.int and body==expected+str(yard),'bad yard identity')
    stop=[i for i,s in enumerate(rows) if s.endswith('Stopping server')]
    end=[i for i,s in enumerate(rows) if s.endswith('All dimensions are saved')]
    require(len(stop)==len(end)==1 and seen[-1][0]<stop[0]<end[0],'shutdown')
    return str(yard)


def audit(spec,req,receipt,meta,log,*,markers=MARKERS):
    query=read(req)
    record=meta.read_text()
    raw=log.read_text()
    match=re.match(r'Задание (\d{8}-\d{6}-[a-f0-9]{4}) ',receipt.read_text())
    require(match,'receipt')
    job=match[1]
    require(job!=WORLD and record.startswith('Задание '+job+' ') and 'Задание '+job+', журнал latest:' in raw
            and spec["requestKey"] in record and 'после задания '+WORLD in record and 'Приёмка: ПРОЙДЕНА.' in record
            and re.findall(r'^мир: копия (\S+)',record,re.M)==[WORLD] and 'мир сохранён:' not in record
            and spec['snapshot'] in record and spec['manifest'] in record,'job or copy')
    for k in ('requestKey','worldJob','after','snapshot','commands','resultMode','failOn','kind','saveWorld'):
        require(query[k]==spec[k],'bad request '+k)
    require('levelType' not in query and query['overlay']==str(ROOT/spec['overlay'])
            and len(query['mods'])==5 and set(query['mods'])=={str(ROOT/p) for p in spec['mods']},'world or profile')
    for path,digest in spec['mods'].items():
        require(Path(path).name+' '+digest in record,'wrong JAR '+path)
    return dict(job=job,after=WORLD,yard=events(raw,markers),sha256={p.name:sha(p) for p in (req,receipt,meta,log)})


if __name__=='__main__':
    if len(sys.argv) not in (1,5):
        raise SystemExit('upgrade_1245.py [request.json receipt.txt metadata.txt markers.txt]')
    spec=plan()
    print(json.dumps(spec if len(sys.argv)==1 else audit(spec,*map(Path,sys.argv[1:])),indent=2))
