"""Generate an offline preview, or summarize observed time series. Never issue a job."""
from pathlib import Path
import json
import re
from statistics import median
import sys
from zipfile import ZipFile

from absence_1198 import PREFIX, COHORT
from absence_receipts import SEED
from candidate import ROOT, sha, require
from postal_1245 import plan as hitch

DIGEST='60aedfa9c6cc3b9efbe7316c432a125eaebf95345f3b461f90864214a4e5540e'
LOG='FRONTIER ALLOC18 '


def plan():
    before=hitch()
    mods=before['mods'].copy()
    old,=[path for path in mods if path.endswith('-devtest.jar')]
    del mods[old]
    probe='build/visit-allocation/probe/'+Path(old).name
    require(sha(ROOT/probe)==DIGEST,'measurement JAR')
    with ZipFile(ROOT/old) as frozen,ZipFile(ROOT/probe) as measured:
        names=measured.namelist()
        require(len(names)==len(set(names)) and measured.testzip() is None,'damaged JAR')
        require(set(names)==set(frozen.namelist())|{'frontier/devtest/VisitAllocation18.class'}
                and all(frozen.read(k)==measured.read(k) for k in frozen.namelist()),'unexpected changes')
    mods[probe]=DIGEST
    return dict(previewOnly=True,commit=before['commit'],mods=mods,snapshot=before['snapshot'],
                manifest=before['manifest'],worldJob=SEED,after=SEED,saveWorld=False,failOn=['ASSERTFAIL'],
                commands=['sleep 10',PREFIX+'check','frontier-alloc18 start','sleep 210',
                          'frontier-alloc18 report',PREFIX+'check',PREFIX+'release'])


def summarize(log):
    raw=[s for s in log.splitlines() if s.startswith('[')]
    require(not any('ASSERTFAIL' in s or 'CRASH_READY' in s for s in raw),'failure or wrong mode')
    rows=[s.split(LOG,1)[1] for s in raw if LOG in s and '[Server thread/INFO]' in s and 'VisitAllocation18:' in s]
    require(len(rows)==20 and rows[0]=='started warmup=200 windows=18'
            and rows[-1]=='observed samples=18 ticks=3600','incomplete time series')
    visits=[s.split('FRONTIER VISIT18 ',1)[1] for s in raw if 'FRONTIER VISIT18 ' in s
            and 'VISIT18 id=' not in s]
    require(len(visits)==3,'two checks and release')
    checks=[re.fullmatch('check '+COHORT+r' tick=(\d+)',r) for r in visits[:2]]
    release=re.fullmatch(r'release fixtureTickets=0 tick=(\d+)',visits[-1])
    require(all(checks) and release,'bad cohort')
    start,end=[int(m[1]) for m in checks]
    nanos=[]
    allocated=[]
    heap=[]
    last_tick=last_collection=last_gc=0
    for i,row in enumerate(rows[1:-1],1):
        m=re.fullmatch(r'window=(\d+) tick=(\d+) nanos=(\d+) allocated=(\d+) collections=(\d+) '
                       r'latestGcEndMs=(\d+) afterGcHeap=(-?\d+)',row)
        require(m,'bad sample')
        index,tick,duration,amount,count,gc,after=map(int,m.groups())
        require(index==i and duration>0 and amount>0 and
                (tick>=start+400 if i==1 else tick==last_tick+200),'sample interval')
        require(count>=last_collection and gc>=last_gc,'reset counter')
        if after>=0:
            require(gc>last_gc and count>0,'old GC sample')
            heap.append((index,after))
        else:
            require(after==-1 and (i==1 or gc==last_gc),'bad missing-GC marker')
        nanos.append(duration)
        allocated.append(amount/200)
        last_tick,last_collection,last_gc=tick,count,gc
    require(last_tick<=end<=int(release[1]),'bad final check')
    return dict(ticks=3600,tps=3600e9/sum(nanos),serverThreadBytesPerTick=allocated,
                mediansByMinute=[median(allocated[i:i+6]) for i in (0,6,12)],
                latestPostGcHeapByWindow=heap,unobservedWindows=18-len(heap))


if __name__=='__main__':
    if len(sys.argv)>2:
        raise SystemExit('allocation_1198.py [latest-markers.txt]')
    print(json.dumps(plan() if len(sys.argv)==1 else summarize(Path(sys.argv[1]).read_text()),indent=2))
