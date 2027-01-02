# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Audit individual stand candidates and branches of the same saved world."""
import hashlib
import json
from pathlib import Path
import runpy
import sys
import uuid

root = Path(__file__).resolve().parent
cache = Path.home()/'.cache/tfc-plans/addon-stand'
if not __debug__:
    raise RuntimeError("Run without -O")
w8 = runpy.run_path(str(root.parent/'wave8/worlds.py'))
previous = runpy.run_path(str(root.parent/'wave8/evidence.py'))
data, identity, storage, count = [w8[k] for k in ('data','identity','storage','count')]
line, value, same = [previous[k] for k in ('line','value','same')]
chains = {'t3': ['seed','resume'], 't2': ['seed','resume','cancel'], 'l4':['loaded','deliver','return']}


def audit(name, rcon, worlds):
    if name == 't3':
        start = line(rcon['seed'],'T3 SEED PASS')
        end = line(rcon['resume'],'T3 RESUME PASS')
        assert 'inTransit=1 warehouse=7 map=absent' in start
        assert 'planted=1 lost=0 neighbour=protected warehouse=7 unknown=4 wages=64' in end
        for step, w in worlds.items():
            task, = data(w,'fields')['Jobs']
            assert value(start,'farmer') == identity(task['Farmer'])
            assert value(start,'order') == identity(task['Order'])
            assert task['Phase'] == ('PLANT' if step=='seed' else 'GROW')
            boxes = storage(w)
            assert count(boxes[25,7],'minecraft:stick') == 7
            assert count(boxes[28,9],'minecraft:flint') == 4
            assert count(boxes[12,11],'numismatics:spur') == 64
            land = data(w,'territory')
            if step=='seed':
                assert not land['Parcels'] and not land['Regions']
            else:
                parcels = {str(p['Use']):p for p in land['Parcels']}
                assert len(land['Parcels'])==3 and len(land['Regions'])==1
                for role,n in [('FIELD',3),('ROAD',9),('STORAGE',3)]:
                    p=parcels[role]
                    assert len(p['Cells'])==n and p['State']=='ACTIVE' and identity(p['Town'])==identity(task['Town'])
                    if role!='STORAGE':
                        assert identity(p['Id'])==value(end, role.lower())
                assert identity(parcels['FIELD']['Operator'])==value(start,'farmer')
        return 'PLANT -> GROW, same farmer and order, 0 -> 3 titles, 7 sticks, 4 flints, 64 spur'
    if name == 't2':
        expected={'seed':('BLOCKED',0,4,64,1), 'resume':('APPROVED',4,0,64,2), 'cancel':('CANCELLED',1,0,67,1)}
        results=[]
        for step,w in worlds.items():
            msg=line(rcon[step],'T2 '+step.upper()+' PASS')
            results.append(msg)
            phase,visited,held,cash,regions=expected[step]
            land=data(w,'territory')
            job,=(j for j in land['Expeditions'] if identity(j['Id'])==str(uuid.UUID(int=(9<<64)+2)))
            assert identity(job['Worker'])==value(msg,'worker') and len(land['Regions'])==regions
            assert (job['Phase'],job['Visited'],job['Held'])==(phase,visited,held)
            assert bool(job['Kit'])==(step=='seed')
            boxes=storage(w)
            assert count(boxes[12,11],'numismatics:spur')==cash and count(boxes[12,6],'minecraft:paper')==1
            assert count(boxes[12,6],'minecraft:stick')==int(step!='seed')
            assert int(value(msg,'paid'))==visited
            if step!='seed':
                assert int(value(msg,'steps'))>10
        same('worker', *results)
        return 'BLOCKED -> APPROVED / CANCELLED, treasury 64 / 64 / 67, stick 0 / 1 / 1'
    results=[line(rcon[s], 'L4 '+label) for s,label in zip(chains[name],('LOADED','DELIVERED','RETURNED'))]
    same('order worker farmer horse cart date buyer farmerBalance',*results)
    for result,stock in zip(results,('0 cartLoad=1 receiver=0','0 cartLoad=0 receiver=1','1 cartLoad=0 receiver=0')):
        assert 'buyer=3->0 farmerBalance=3' in result and 'K3=blocked' in result and 'source='+stock in result
    for result,phase in zip(results[1:],('DONE','CANCELLED')):
        assert 'phase='+phase in result and 'occupiedWait=20 released=true' in result
        assert all(int(value(result,k))>n for k,n in [('cartTicks',10),('horseTicks',10),('keeperTicks',5)])
    return 'RCON only, stable order, team, date, one paid load and two destinations'


def verify(folder):
    verdict=json.loads((folder/'verdict.json').read_text())
    candidate=json.loads((folder/'candidate.json').read_text())
    name=verdict['chain'].removeprefix('frontier-')
    assert verdict['ok'] and candidate['chain']==verdict['chain'] and verdict['git']==candidate['git']
    out={k:verdict[k] for k in ('ok','chain','git','judgedAt')}
    for k in ('main','devtest'):
        artifact=candidate[k]
        digest=hashlib.sha256((folder/artifact['file']).read_bytes()).hexdigest()
        assert digest==artifact['sha256']==verdict[k]['sha256']
        out[k]={field:artifact[field] for field in ('file','sha256','size')}
    if name=='t3':
        hashes=(root.parent/'wave9/local.txt').read_text()
        assert all(out[k]['sha256'] in hashes for k in ('main','devtest'))
        out['source']='051c2c8'
    else:
        assert not out['git']['dirty'] or (name=='t2' and out['git']['commit'].startswith('f6cdb66')
                and out['git']['dirty']==1 and out['main']['sha256']=='070bbdd83b82c5546f2e6e233502fb6937acd35e6f219a9af04cd1ba8d6f4015'
                and out['devtest']['sha256']=='082ae7c84a05c74c7a86e35930b8ec30c646934bef0dbe21decfa274d8816dc3')
        out['source']=out['git']['commit']
    out['steps']=[]
    files,worlds,rcon={},{},{}
    for key,job,vjob,step in zip(chains[name],candidate['jobs'],verdict['jobs'],verdict['steps'],strict=True):
        assert key==job['step']==vjob['step']==step['step'] and job['job']==vjob['job']==step['job']
        assert job['worldJob']==vjob['worldJob']==(out['steps'][0]['job'] if out['steps'] else None)
        assert step['ok'] and not step['fails']
        path=folder/'evidence'/key
        worlds[key]=path/'world'
        assert (worlds[key]/'level.dat').is_file()
        raw={f:(path/f).read_text().rstrip()+'\n' for f in ('rcon.txt','summary.txt')}
        rcon[key]=raw['rcon.txt']
        assert 'ASSERTFAIL' not in rcon[key] and 'ПРОЙДЕНА' in raw['summary.txt']
        assert all(out[k]['sha256'] in raw['summary.txt'] for k in ('main','devtest'))
        files[key]=raw
        out['steps'].append({k:job[k] for k in ('step','kind','job','worldJob')} | {'checks':step['checks']})
    out['verified']=audit(name,rcon,worlds)
    target=root/name
    for key,raw in files.items():
        (target/key).mkdir(parents=True,exist_ok=True)
        for f,content in raw.items():
            (target/key/f).write_text(content)
    (target/'receipt.json').write_text(json.dumps(out,ensure_ascii=False,indent=2)+'\n')
    print(name,out['source'],'PASS',out['verified'])


for candidate_name in sys.argv[1:]:
    verify(cache/candidate_name)
