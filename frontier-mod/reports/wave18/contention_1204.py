"""Generate a read-only service plan or audit saved receipts for the remaining buyback."""
import json
from pathlib import Path
import sys

from candidate import ROOT, require, sha
from postal_1245 import differences
from treasury_1205 import plan as treasury
from treasury_receipt import audit

PROBE='111c4ae341880aed93a18d33a9f56af03c0b2e5cefa166468364201ab6733181'


def plan():
    spec=treasury()
    mods=spec['mods']
    base,=[path for path in mods if path.endswith('-devtest.jar')]
    del mods[base]
    path='build/market-contention/probe/'+Path(base).name
    require(sha(ROOT/path)==PROBE,'lot probe')
    names={'frontier/devtest/MarketContention18'+suffix+'.class' for suffix in ('','$Buyer')}
    differences(ROOT/base,ROOT/path,names,set())
    mods[path]=PROBE
    key='FR18-LOT-ae80caf6-01-'
    tail=' sold=2 bought=2 deals=4 denied=1 neighborRope=4 neighborBevel=0 npc='
    def step(name,marker,save,**world):
        return dict(name=name,key=key+name,commands=['frontier-lot18 '+name,'sleep 16','frontier-lot18 report'],
                    expect=['FRONTIER LOT18 '+marker+tail],failOn=['ASSERTFAIL'],saveWorld=save,**world)
    spec['steps']=[step('last','SAVED last sameTick=1 busy=blocked cost=40 gross=16 net=-24',True),
                   step('restore','PASS restore',False,worldJob='<accepted last ID>',after='<accepted last ID>')]
    return spec


if __name__=='__main__':
    if len(sys.argv)==1:
        print(json.dumps(plan(),indent=2))
    elif len(sys.argv) in (5,9):
        audit(list(map(Path,sys.argv[1:])),plan(),'FRONTIER LOT18 ','MarketContention18')
    else:
        raise SystemExit('contention_1204.py [request.json receipt.txt metadata.txt markers.txt [second group of four]]')
