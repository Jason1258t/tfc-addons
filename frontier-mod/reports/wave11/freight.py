# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Verify both L4 recoveries from the exact same paid cart, with original game and a fixture-only correction."""
from pathlib import Path
import runpy
import hashlib
import re
import sys
import json

root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans/stand-queue'
before=runpy.run_path(str(root.parent/'wave8/worlds.py'))
storage,count=before['storage'],before['count']
if not __debug__:
    raise RuntimeError('Run without -O')
if len(sys.argv)!=3:
    raise RuntimeError('supply the deliver and return stand IDs')
jobs=dict(zip(('loaded','deliver','return'),['20261228-184525-8411',*sys.argv[1:]],strict=True))
sys.argv=sys.argv[:1]
audit=runpy.run_path(str(root.parent/'wave10/evidence.py'))['audit']
rcon,summary,worlds={},{},{}
game='a508d89334c635d2514acad38203a5313acbe171555efb62960bdbd8dd8ddb6c'
fixture='07a2a71c70c2112b8eccda9bd6e7144e6b8e84ca0994014791e0cdd81ebdf4a2'
assert hashlib.sha256((root.parents[1]/'build/wave11/l4/frontier-0.1.0-beta.1-devtest.jar').read_bytes()).hexdigest()==fixture
for key,job in jobs.items():
    assert re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',job)
    location=cache/job
    rcon[key]=(location/'rcon.txt').read_text().rstrip()
    summary[key]=(location/'summary.txt').read_text().rstrip()
    assert job in summary[key] and game in summary[key] and 'ПРОЙДЕНА' in summary[key] and 'ASSERTFAIL' not in rcon[key]
    if key=='loaded':
        assert '835246370193cb874948170a05abd8548bafa8e426fe981efbc5e5d0b0f608d4' in summary[key]
    else:
        assert fixture in summary[key] and 'копия '+jobs['loaded'] in summary[key]
    worlds[key]=location/'world'
    boxes=storage(worlds[key])
    for which,point in [('deliver',(25,7)),('return',(14,7))]:
        assert count(boxes[point],'tfc:food/cabbage')==int(which==key)
        if key==which:
            item,=boxes[point]['Items']
            date=item['components']['tfc:food']['creation_date']
            assert 'date='+str(int(date))+' ' in rcon[key] and 'minecraft:custom_data' not in item['components']
print(audit('l4',rcon,worlds))
target=root/'l4'
target.mkdir(exist_ok=True)
for key in jobs:
    (target/(key+'.txt')).write_text(jobs[key]+'\n'+summary[key]+'\n'+rcon[key]+'\n')
print('PASS saved receivers, original creation dates and cleared marks',json.dumps(jobs))
