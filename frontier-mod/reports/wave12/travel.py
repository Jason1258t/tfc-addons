"""Print one stand_submit request. Reuse the accepted bridge world, without repeating seed."""
import hashlib
import json
from pathlib import Path
import re
import sys
if not __debug__:
    raise RuntimeError("Run without -O")
base=Path(__file__).resolve().parents[2]
original=Path.home()/'.cache/tfc-plans/addon-stand/frontier-t2-20261228-190847-dd1b55ee'
v=json.loads((original/'verdict.json').read_text())
seed='20261228-190855-98f3'
assert v['steps'][0]['ok'] and v['steps'][0]['job']==seed
steps=json.loads((base/'stand.json').read_text())['chains']['frontier-t2']['steps']
mode=sys.argv[1]
assert mode in ('resume','cancel','meal','eat')
step,=(s for s in steps if s['name']==mode)
parent=seed if step['world']=='seed' else sys.argv[2]
assert re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',parent)
mods=sorted((base/'build/wave12/travel').glob('frontier*.jar'))
assert len(mods)==2
for mod in mods:
    assert hashlib.sha256(mod.read_bytes()).hexdigest() in (base/'reports/wave12/travel.txt').read_text()
print(json.dumps(dict(kind='server',worldJob=parent,after=parent,saveWorld=True,mods=list(map(str,mods)),
                      overlay=str(original/'overlay'),commands=step['cmd'],failOn=['ASSERTFAIL'],timeout=1800,
                      note='Frontier T7 '+mode+' · путь до приземления, продолжение '+parent)))
