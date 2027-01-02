"""Offline checks for the committed receipts and item flows. No access to the stand cache."""
from pathlib import Path
import hashlib
import json
import re
import sys

root=Path(__file__).resolve().parent
def read(name):
    return json.loads((root/name).read_text())
def check(scene):
    verdict=read(scene+'-verdict.json')
    receipt=read(scene+'-inputs.json')
    assert verdict['ok'] and not verdict['worldJob'] and receipt['loopback']
    assert receipt['job']==verdict['job']
    for key in ('main','devtest'):
        artifact=verdict[key]
        assert receipt['overlay']['mods/'+artifact['file']]==artifact['sha256']
    if scene=='routes' and verdict['job']=='20261227-215747-0118':
        assert verdict['main']['sha256']=='beaddcdef51b8075c177be1dc94660edf86c331c64237badca1e00ff9e3a64c2'
    else:
        gallery=read('gallery-verdict.json')
        assert verdict['main']==gallery['main'] and verdict['devtest']==gallery['devtest']
    assert receipt['sha256']==read('gallery-inputs.json')['sha256']
    expected=read('../../stand.json')['scenes'][verdict['scene']]['shots']
    assert sorted(expected)==sorted(s['shot'] for s in verdict['shots'])
    for shot in verdict['shots']:
        frame=root/'frames'/(scene+'-'+shot['shot']+'.png')
        assert hashlib.sha256(frame.read_bytes()).hexdigest()==shot['sha256'],frame
    log=(root/(scene+'.log')).read_text()
    assert 'SCENE END PASS frontier-d0-'+scene in log
    print('PASS',scene,receipt['job'],len(expected),'PNG')
    return log

def inventory(line):
    return {k:int(v) for k,v in re.findall(r'([a-z0-9_]+:[a-z0-9_/]+)=(\d+)',line)}

def printer(log):
    matrix=read('../../src/main/resources/data/frontier/materials/matrix.json')
    for group in matrix:
        assert f"D0 registry {group['shape']} count={len(group['ids'])} excluded=[]" in log,group['shape']
    print('PASS registry',len(matrix),'groups',sum(len(g['ids']) for g in matrix),'IDs')
    assert log.count(' present=true')==18 and 'SCENE OK D0 axis negative' in log
    assert 'SCENE NOTE D0 I registered state transfers=' in log
    for name in ('oak','maple','copycat'):
        def row(phase):
            found,=[s for s in log.splitlines() if s.startswith('SCENE NOTE D0 '+name+' '+phase)]
            return found
        copy=name=='copycat'
        bill=({'copycats:copycat_block':1,'tfc:wood/planks/maple':1} if copy else
              read('reference.json' if name=='oak' else 'local.json')['stock'])
        supplied=inventory(row('loaded'))
        if not copy:
            assert log.count(f'SCENE OK D0 contact {name} ')==4 and log.count(f'SCENE OK D0 door {name} ')==2
            supplied['minecraft:cyan_wool']+=1
            paused,refill=row('paused'),row('refill')
            assert 'status=missingBlock' in paused and f'SCENE OK D0 pause {name}' in log
            assert int(re.search(r't=(\d+)',refill)[1])-int(re.search(r't=(\d+)',paused)[1])>=39
            before=inventory(paused)
            before['minecraft:cyan_wool']=before.get('minecraft:cyan_wool',0)+1
            assert before==inventory(refill)
        else:
            assert 'SCENE OK D0 skin' in log
        assert supplied==inventory(row('used='))==bill
        assert 'creative=false stock={}' in row('settled')
        assert 'status=finished' in row('complete') and 'flying=0' in row('complete')
        assert f'SCENE OK D0 {name} cells={1 if copy else 170} diff=0' in log
        powder=int(re.search(r'powderUsed=(\d+)',row('used='))[1])
        assert powder>0 and powder==4-int(re.search(r'powder=(\d+)',row('settled'))[1])
        print('PASS',name,sum(bill.values()),'items',powder,'gunpowder')
for scene in sys.argv[1:] or ['gallery','print','routes']:
    log=check(scene)
    if scene=='print':
        printer(log)
    if scene=='routes':
        assert log.count(' III arrival ')==8
