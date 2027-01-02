"""Offline plan or four-file audit of the single disposable admission probe."""
import json
from pathlib import Path
import sys
from candidate import ROOT, require, sha
from postal_1245 import differences
from treasury_1205 import plan as treasury
from treasury_receipt import audit

PREFIX='FRONTIER ADMISSION18 '
BUILD=PREFIX+'PAVILION survival frame=13 roof=9 core=1 gaps=4 incomplete=blocked formed=true'
HIRE=PREFIX+'PASS foreignReview=blocked foreignHire=blocked owner=1 replay=blocked till=64 paid=0 worker='
PROBE='ae749fa522d81cb30987a2321190642b06aa3d24f01379607b2396ebd3d4bc4a'


def plan():
    spec=treasury()
    mods=spec['mods']
    previous,=(key for key in mods if key.endswith('-devtest.jar'))
    probe=Path('build/admission-probe/probe')/Path(previous).name
    require(sha(ROOT/probe)==PROBE,'probe digest')
    differences(ROOT/previous,ROOT/probe,{'frontier/devtest/Admission18.class'},set())
    del mods[previous]
    mods[str(probe)]=PROBE
    spec['steps']=[dict(name='admission',key='FR18-ADMISSION-ae80caf6-01',
                        commands=['frontier-admission18 start','sleep 16','frontier-admission18 report'],
                        saveWorld=False,expect=[HIRE],failOn=['ASSERTFAIL'])]
    spec['logMarker']=BUILD
    return spec


def building(raw):
    rows=[s for s in raw.splitlines() if s.startswith('[') and PREFIX in s]
    first=[i for i,s in enumerate(rows) if s.endswith(BUILD) and '[Server thread/INFO]' in s
           and 'frontier.devtest.Admission18:pavilion:' in s]
    second=[i for i,s in enumerate(rows) if HIRE in s and 'frontier.devtest.Admission18:tick:' in s]
    require(len(first)==len(second)==1 and first[0]<second[0],'pavilion or hire evidence')


if __name__=='__main__':
    spec=plan()
    if len(sys.argv)==1:
        print(json.dumps(spec,indent=2))
    elif len(sys.argv)==5:
        paths=list(map(Path,sys.argv[1:]))
        building(paths[-1].read_text())
        audit(paths,spec,PREFIX+'PASS ','Admission18')
    else:
        raise SystemExit('admission_1245.py [request.json receipt.txt metadata.txt markers.txt]')
