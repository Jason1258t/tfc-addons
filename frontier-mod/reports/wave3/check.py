"""Cross-check the merged disposable server's three saves and receipts. No server starts."""
from pathlib import Path
import hashlib
import re
import sys

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def one(pattern, text):
    hits = re.findall(pattern, text)
    if len(hits)!=1:
        raise ValueError(f"{pattern}: {len(hits)}")
    return hits[0]

server=Path(sys.argv[1])
receipt=(server/'evidence.txt').read_text()
disk=Path(sys.argv[2]).read_text()
jars=list((server/'mods').glob('frontier-*.jar'))
assert len(jars)==2
for jar in sorted(jars):
    value=digest(jar)
    assert f'{value}  mods/{jar.name}' in receipt
    print(jar.name,value)
assert 'F1 DISK PASS chest=1 empty F1-17 barrel=1000 minecraft:milk receipt=POURED' in disk
processes=set()
workers=set()
orders=set()
hashes=iter(re.findall('([a-f0-9]{64})  world/data/frontier_dairy.dat',receipt))
for step,phase,amount in [('milk','POUR',0),('pour','RETURN',1000),('return','DONE',1000)]:
    log=(server/(step+'.log')).read_text()
    assert 'All dimensions are saved' in log and 'F1 FAIL' not in log
    assert 'Wave3 PASS post=maple+andesite cells=170 deals=0 towns=1 residents=1 vacancies=1' in log
    pid,worker,cow=one(r'F1 process=(\d+) worker=([a-f0-9-]+) type=entity.easy_npc.villager cow=([a-f0-9-]+)',log)
    processes.add(pid)
    workers.add((worker,cow))
    orders.add(one('F1 DISK '+phase+r' order=([a-f0-9-]+)',disk))
    line=one('F1 PASS '+step+' .*',log)
    assert line in receipt and f'phase={phase} ' in line and 'uses=1 ' in line
    assert line.endswith('tank='+str(amount)) and int(one(r'movingTicks=(\d+)',line))>=5
    assert next(hashes)==digest(server/(step+'.dat'))
    print(line)
    expected={
        'milk':['Wave3 reject legacy at zero','Wave3 reject no market','Wave3 reject blocked customer cell',
                'F1 reject 63 spur','F1 wall rejected'],
        'pour':['F1 foreign liquid held','F1 owner absent','F1 settlement held'],
        'return':['F1 occupied slot held','F1 reject cooldown after return']
    }
    for reason in expected[step]:
        assert reason in log
        print('  OK',reason)
assert next(hashes,None) is None
assert len(processes)==3 and len(workers)==len(orders)==1
print('PASS three JVMs, same worker and cow',worker,cow,'order',orders.pop())
