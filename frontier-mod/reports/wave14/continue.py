"""Print a single stand_submit payload from an accepted source and a frozen local build."""
import hashlib
import json
from pathlib import Path
import re
import sys
if not __debug__:
    raise RuntimeError("Run without -O")
base=Path(__file__).resolve().parents[2]
mode=sys.argv[1]
assert mode in ("grow","yard","keeper","return","paid","eating")
series="d4" if mode in ("grow","yard") else "k13" if mode in ("paid","eating") else "k11"
initial=mode in ("grow","keeper","paid","eating")
build=base/"build/wave14"/series
mods=sorted(build.glob('frontier*.jar'))
assert len(mods)==2
record=(base/'reports/wave14'/(series+'.txt')).read_text()
for mod in mods:
    assert hashlib.sha256(mod.read_bytes()).hexdigest() in record
if series=="d4":
    name="frontier-k6-20261228-200951-8d61d41e"
    seed="20261228-201005-dbea"
    steps=json.loads((base/'stand.json').read_text())['chains']['frontier-k6']['steps']
    step,=(s for s in steps if s['name']==mode)
    commands=step['cmd']
else:
    name="frontier-k8-20261228-200523-51812edb"
    seed="20261228-200528-243f"
    commands=["frontier-k11-test "+("start" if initial else "resume"),
              "sleep "+("195" if initial else "35"),"frontier-k11-test report"]
    if series=="k13":
        commands=["frontier-k13-test "+mode,"sleep 55","frontier-k13-test report"]
original=Path.home()/'.cache/tfc-plans/addon-stand'/name
v=json.loads((original/'verdict.json').read_text())
assert any(s['ok'] and s['job']==seed for s in v['steps'])
parent=seed if initial else sys.argv[2]
assert re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',parent)
if not initial:
    assert parent in record and parent!=seed
print(json.dumps(dict(kind='server',worldJob=parent,after=parent,saveWorld=True,mods=list(map(str,mods)),
                      overlay=str(original/'overlay'),commands=commands,failOn=['ASSERTFAIL'],timeout=1800,
                      note='Frontier '+series+' '+mode+' · продолжение '+parent)))
