"""Verify the comparison points of both Minecraft processes without accepting status text alone."""
import hashlib
from pathlib import Path
import re
import sys

root=Path(sys.argv[1])
evidence=(root/'evidence.txt').read_text()
for suffix in ('','-devtest'):
    name='frontier-0.1.0-beta.1'+suffix+'.jar'
    installed=(root/'mods'/name).read_bytes()
    assert installed==(Path('build/libs')/name).read_bytes()
    assert hashlib.sha256(installed).hexdigest()+'  mods/'+name in evidence

def read(step):
    text=(root/(step+'.log')).read_text()
    assert 'All dimensions are saved' in text and 'Wave5 FAIL' not in text
    assert text.count('Wave5 PASS '+step+' ')==1
    lines=[line for line in text.splitlines() if 'Wave5 ' in line]
    assert all(line in evidence for line in lines)
    return '\n'.join(lines)

def one(pattern, text):
    found=re.findall(pattern,text)
    assert len(found)==1,(pattern,found)
    return found[0]

a,b=read('pickup'),read('delivery')
farmer=one(r'consent farmer=([0-9a-f-]{36}) city=0',a)
assert re.search(r'maturity fixture sameBE=true crop=cabbage seedConsumed=1 growth=1 yield=1',a)
walked,food=one(r'harvest farmer='+farmer+r' motion=(\d+) food=(\d+) offered=1',a)
assert int(walked)>10 and int(food)>=1
stack=one(r'sale farmer='+farmer+r' stock=0 income=3 replay=REPLAY item=(.*) tick=',a)
assert 'tfc:food/cabbage' in stack and 'creation_date' in stack
worker,order=one(r'reserved worker=([0-9a-f-]{36}) order=([0-9a-f-]{36}) city=0 private=1',a)
assert len({farmer,worker,order})==3
ids='worker='+worker+' order='+order
assert one('PASS pickup '+ids+r' source=0 destination=0 dismiss=blocked cargo=(.*) tick=',a)==stack
assert one('resumed '+ids+r' cargo=(.*) tick=',b)==stack
steps,delivered=one('delivered worker='+worker+r' motion=(\d+) item=(.*) tick=',b)
assert delivered==stack and int(steps)>5
assert b.index('pay private=0 worker=1 owed=0 city=0')<b.index('debt private=0 worker=1 owed=1 city=0')
assert 'PASS delivery '+ids+' farmer='+farmer+' source=0 destination=1 retired=true private=1 workerBalance=2 owed=0 city=0' in b
print('PASS two processes, one harvested cabbage including TFC date from sale through pickup and delivery')
print('PASS independent farmer',farmer,'motion',walked,'harvest',food,'income 3')
print('PASS private keeper',worker,'motion',steps,'receipt',order,'paid 2 incl. arrears, city 0')
