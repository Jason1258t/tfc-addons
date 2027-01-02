"""Offline cross-checks for the unfinished subset of GUIDE01. No command submission."""
import json
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile

from candidate import ROOT, require, sha
from postal_1245 import differences
from upgrade_1245 import audit, plan as original, MARKERS, FILES, HERE

REV='1c5a171868621b7fde42b2b2de21a75d067e4222'
KEY='FR18-UPGRADE-ae80caf6-02'
PROBE='15448c9146e5af3f5b318f4a34d6a14b97ff0964763e3d0a24550923962aa028'
RECIPES=('factoria_frame','factoria_roof','factoria_core','market_planner','mailbox')
REMAINING=[
    MARKERS[1], MARKERS[2],
    ('take','TAKE factoria_roof count=3 slots=empty'),
    ('take','TAKE factoria_core count=1 slots=empty'),
    ('take','TAKE market_planner count=1 slots=empty'),
    ('take','TAKE mailbox count=1 slots=empty'),
    ('bench','CRAFT resultSlot=4 consumed=true roof=3 core=1 planner=1 mailbox=1 suppliedFrames=2 framesLeft=0'),
    MARKERS[-1],
]


def previous_source():
    return subprocess.check_output(['git','show',REV+':frontier-mod/reports/wave18/upgrade/Upgrade18.java'],
                                   cwd=ROOT,text=True)


def layouts(source):
    names=dict(re.findall(r'([prscb])="([^"]+)"',source))
    names.update({'""':'','frames.split(1)':'frontier:factoria_frame'})
    calls=re.findall(r'take\("(\w+)",(\d+),([^;]+)\);',source)
    require(len(calls)==len(set(k for k,_,_ in calls)),'repeated output')
    return {k:(int(n),[names[slot] for slot in row.split(',')]) for k,n,row in calls}


def verify_rows(game,rows):
    require(tuple(rows)==RECIPES,'recipe list')
    with ZipFile(game) as jar:
        for name,(count,row) in rows.items():
            shape=json.loads(jar.read(f'data/frontier/recipe/{name}.json'))
            require(shape['type']=='minecraft:crafting_shaped'
                    and shape['result']=={'id':'frontier:'+name,'count':count},'result '+name)
            ingredients={' ':''}
            for key,entry in shape['key'].items():
                ingredients[key]='tfc:wood/planks/oak' if entry=={'tag':'minecraft:planks'} else entry['item']
            pattern=''.join(line.ljust(3) for line in shape['pattern']).ljust(9)
            require(len(row)==9 and row==[ingredients[c] for c in pattern],'layout '+name)


def plan():
    first=original()
    require(sha(FILES/'upgrade.request.json')=='7f69538741f3876a4f2072c241a0d7a754c23ab9ed142fd421ed87a32f3e01ce'
            and sha(FILES/'upgrade.exception.txt')=='b451813cf66361d443edc1920a2f2404294580e2664d5fbef29b74ad79d9b6a4'
            and sha(FILES/'upgrade.markers.txt')=='2054d8adfb3c27cda61c7936f56492858a47a799bc6b011fd26801dab07133e7',
            'changed afc9 evidence')
    old=layouts(previous_source())
    remaining=layouts((HERE/'upgrade/Upgrade18.java').read_text())
    require(tuple(remaining)==RECIPES[1:] and len(old['factoria_roof'][1])==8,'unexpected scope')
    mods=first['mods']
    game,=(k for k in mods if k.endswith('beta.1.jar'))
    verify_rows(ROOT/game,{'factoria_frame':old['factoria_frame'],**remaining})
    previous,=(k for k in mods if k.endswith('-devtest.jar'))
    probe=Path('build/upgrade-remainder/probe')/Path(previous).name
    require(sha(ROOT/probe)==PROBE,'remainder JAR')
    differences(ROOT/previous,ROOT/probe,set(),{'frontier/devtest/Upgrade18.class'})
    del mods[previous]
    mods[str(probe)]=PROBE
    return dict(first,requestKey=KEY)


if __name__=='__main__':
    if len(sys.argv) not in (1,5):
        raise SystemExit('upgrade_remainder.py [request.json receipt.txt metadata.txt markers.txt]')
    spec=plan()
    print(json.dumps(spec if len(sys.argv)==1 else audit(spec,*map(Path,sys.argv[1:]),markers=REMAINING),indent=2))
