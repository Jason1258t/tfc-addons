"""Resume the two independent L4 outcomes, keeping the original game and saved actors."""
from pathlib import Path
import hashlib
import json
import sys
import zipfile

if not __debug__:
    raise RuntimeError('Run without -O')
base=Path(__file__).resolve().parents[2]
original=Path.home()/'.cache/tfc-plans/addon-stand/frontier-l4-20261228-184519-34223f1c'
candidate=json.loads((original/'candidate.json').read_text())
verdict=json.loads((original/'verdict.json').read_text())
assert verdict['steps'][0]['ok'] and candidate['jobs'][0]['job']=='20261228-184525-8411'
saved=candidate['jobs'][0]['job']
game,old=[original/candidate[k]['file'] for k in ('main','devtest')]
new=base/'build/wave11/l4/frontier-0.1.0-beta.1-devtest.jar'
def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()
for k,f in [('main',game),('devtest',old)]:
    assert digest(f)==candidate[k]['sha256']==verdict[k]['sha256']
with zipfile.ZipFile(old) as a, zipfile.ZipFile(new) as b:
    names=lambda z: {e.filename for e in z.infolist() if not e.is_dir()}
    assert names(a)==names(b)
    diff={n for n in names(a) if a.read(n)!=b.read(n)}
    assert diff=={'frontier/devtest/FreightL4Test.class'},diff
mode=sys.argv[1]
assert mode in ('deliver','return')
print(json.dumps(dict(kind='server',worldJob=saved,after=saved,saveWorld=True,mods=[str(game),str(new)],
                      overlay=str(original/'overlay'),commands=['frontier-l4-test '+mode,'sleep 45','frontier-l4-test report'],
                      failOn=['ASSERTFAIL'],timeout=1800,note='Frontier L4 '+mode+' · заполнение по фактическому пределу TFC')))
