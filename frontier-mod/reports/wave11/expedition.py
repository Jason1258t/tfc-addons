# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Audit new allowance, cancellation from seed and lunch from resume. Never infer success from queue status."""
import hashlib
import json
from pathlib import Path
import runpy
import sys
import uuid

if not __debug__:
    raise RuntimeError('Run without -O')
root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans/addon-stand'/sys.argv[1]
v=json.loads((cache/'verdict.json').read_text())
c=json.loads((cache/'candidate.json').read_text())
assert v['ok'] and v['chain']==c['chain']=='frontier-t2' and v['git']==c['git'] and not v['git']['dirty']
world=runpy.run_path(str(root.parent/'wave8/worlds.py'))
identity,data,storage,count=[world[k] for k in ('identity','data','storage','count')]
shared=runpy.run_path(str(root.parent/'wave8/evidence.py'))
line,value,same=[shared[k] for k in ('line','value','same')]
record={'git':c['git'],'steps':[]}
for k in ('main','devtest'):
    digest=hashlib.sha256((cache/c[k]['file']).read_bytes()).hexdigest()
    assert digest==v[k]['sha256']==c[k]['sha256'] and digest in (root/'local.txt').read_text()
    record[k]=digest
parents={'seed':None,'resume':'seed','cancel':'seed','meal':'resume','eat':'meal'}
phase=['BLOCKED','APPROVED','CANCELLED','APPROVED','APPROVED']
labels=['T2 SEED PASS','T2 RESUME PASS','T2 CANCEL PASS','K5 PAID','K5 RESUMED']
rows,ids,files={},{},{}
for i,(key,job,step) in enumerate(zip(parents,c['jobs'],v['steps'],strict=True)):
    assert step['ok'] and not step['fails'] and step['step']==key==job['step'] and step['job']==job['job']
    assert job['worldJob']==ids.get(parents[key])
    ids[key]=job['job']
    directory=cache/'evidence'/key
    rcon=(directory/'rcon.txt').read_text().rstrip()
    summary=(directory/'summary.txt').read_text().rstrip()
    assert 'ASSERTFAIL' not in rcon and 'ПРОЙДЕНА' in summary
    assert all(record[k] in summary for k in ('main','devtest'))
    rows[key]=line(rcon,labels[i])
    disk=directory/'world'
    territory=data(disk,'territory')
    assert territory['ExpeditionFormat']==2
    order,=(x for x in territory['Expeditions'] if identity(x['Id'])==str(uuid.UUID(int=(9<<64)+2)))
    assert identity(order['Worker'])==value(rows[key],'worker') and order['PayRule']=='ON_RETURN'
    assert (order['Phase'],order['Visited'],order['Paid'],order['Held'],bool(order['Kit']))==(
        phase[i],[0,4,1,4,4][i],[0,4,0,4,4][i],4 if i==0 else 0,i==0)
    assert len(territory['Regions'])==[1,2,1,2,2][i]
    boxes=storage(disk)
    assert count(boxes[12,11],'numismatics:spur')==[64,64,68,128,128][i]
    assert count(boxes[12,6],'minecraft:stick')==int(i!=0) and count(boxes[12,6],'minecraft:paper')==1
    if i>=3:
        store=boxes[23,9]
        assert count(store,'tfc:ceramic/bowl')==i-3 and count(store,'numismatics:spur')==6
        assert count(store,'tfc:food/vegetables_soup')==1
        assert 'wages=64 survey=4 surveySpent=4 wageSpent=2 balance=62 treasury=128 till=6 sold=1 soup=1' in rows[key]
        assert 'replay=stable' in rows[key]
    files[key]=summary+'\n'+rcon+'\n'
    record['steps'].append({k:job[k] for k in ('step','job','worldJob')})
same('worker',*rows.values())
same('receipt',rows['meal'],rows['eat'])
assert all(int(value(rows[k],'steps'))>10 for k in ['resume','cancel'])
assert 'paid=0 refund=4 treasury=68' in rows['cancel'] and 'legacy=7' in rows['resume']
assert float(value(rows['meal'],'walk'))>.2 and int(value(rows['eat'],'eatingTicks'))>0
target=root/'t7'
target.mkdir(exist_ok=True)
for key,output in files.items():
    (target/(key+'.txt')).write_text(output)
(target/'receipt.json').write_text(json.dumps(record,indent=2)+'\n')
print('PASS T7 4 held, full 4 or 0 + refund 4, K5 64 + 4 - 6 = 62, same worker and receipt, one bowl')
