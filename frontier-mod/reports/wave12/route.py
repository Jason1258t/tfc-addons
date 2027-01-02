# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Audit two upgraded copies of the blocked bridge. A different game JAR is expected after seed."""
from pathlib import Path
import runpy
import sys
import uuid
if not __debug__:
    raise RuntimeError('Run without -O')
root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans/stand-queue'
before=runpy.run_path(str(root.parent/'wave8/worlds.py'))
identity,data,storage,count=[before[k] for k in ('identity','data','storage','count')]
shared=runpy.run_path(str(root.parent/'wave8/evidence.py'))
line,value,same=[shared[k] for k in ('line','value','same')]
seed='20261228-190855-98f3'
jobs={'seed':seed,'resume':'20261228-192420-1281','cancel':'20261228-192424-86a8'}
assert len(sys.argv)==1
lines,proof={},{}
for i,(key,job) in enumerate(jobs.items()):
    folder=cache/job
    summary=(folder/'summary.txt').read_text().rstrip()
    log=(folder/'rcon.txt').read_text().rstrip()
    assert job in summary and 'ПРОЙДЕНА' in summary and 'ASSERTFAIL' not in log
    hashes=(root/'travel.txt').read_text().splitlines()[1:3] if i else (root.parent/'wave11/local.txt').read_text().splitlines()[15:17]
    assert len(hashes)==2 and all(len(h.split()[0])==64 and h.split()[0] in summary for h in hashes)
    if i: assert 'копия '+seed in summary
    row=line(log,'T2 '+key.upper()+' PASS')
    lines[key]=row
    w=folder/'world'
    land=data(w,'territory')
    order,=(a for a in land['Expeditions'] if identity(a['Id'])==str(uuid.UUID(int=(9<<64)+2)))
    assert identity(order['Worker'])==value(row,'worker') and order['PayRule']=='ON_RETURN'
    assert (order['Phase'],order['Visited'],order['Paid'],order['Held'],bool(order['Kit']))==(
        ['BLOCKED','APPROVED','CANCELLED'][i],[0,4,1][i],[0,4,0][i],4 if i==0 else 0,i==0)
    assert len(land['Regions'])==[1,2,1][i]
    boxes=storage(w)
    assert count(boxes[12,11],'numismatics:spur')==[64,64,68][i]
    assert count(boxes[12,6],'minecraft:stick')==int(i!=0) and count(boxes[12,6],'minecraft:paper')==1
    proof[key]=summary+'\n'+log+'\n'
same('worker',*lines.values())
assert all(int(value(lines[k],'steps'))>10 for k in ['resume','cancel'])
assert 'paid=0 refund=4 treasury=68' in lines['cancel'] and 'legacy=7' in lines['resume']
out=root/'route'
out.mkdir(exist_ok=True)
for k,p in proof.items():
    (out/(k+'.txt')).write_text(p)
print('PASS T7 two upgrades of same blocked save, area 537 and 4 paid or area 512 and full refund')
