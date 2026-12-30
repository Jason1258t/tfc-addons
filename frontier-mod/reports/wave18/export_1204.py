"""Offline-only checks for the one RecipeManager export. No SSH, grant, stand or client calls."""
from pathlib import Path
import json
import re
import sys
import time

from candidate import ROOT, inventory, require, sha
from guide_profile import files
from postal_1245 import differences
from recipe_evidence import ingest, OBSERVED, summarize
from receipts import FILES, HERE, read
from routes_1204 import catalog, report

REV='8def5e9a'
KEY='FR18-ECON-8def5e9a-01-recipes'
NOTE=KEY+' frontier-recipes18'
RUNNER=dict(version='0.13.1',sha256='04051d5b408e4fad9c8c396af001bbc5d81172706f77b10e810c5f856ae2d0ca')
LIMIT=2097152
FILE='logs/frontier-recipes18.jsonl.gz'


def plan():
    record=HERE/(REV+'.json')
    require(sha(record)=='a67d058eda66fd05c61b226bafee0c9ffceb86a23eff71c43693d8ffd03b3a0f','passport')
    pair=read(record)
    before=read(HERE/'8f55dc90.json')
    require(pair==inventory(REV) and before==inventory('8f55dc90'),'pair drift')
    require(all(pair[k]==before[k] for k in ('guide','main','dependencies','standSha256')),'base drift')
    dev,=pair['devtest']
    base=ROOT/'build/wave18'
    differences(base/'8f55dc90'/dev,base/REV/dev,{'frontier/devtest/MarketRecipes18.class'},set())
    deps=ROOT/'build/d1-overlay/mods'
    require(files(deps)==pair['dependencies'],'dependencies')
    guide=pair['guide']
    require(sha(FILES/'6dff.manifest.json')==guide['manifestSha256'],'manifest')
    mods={str(p.relative_to(ROOT)):sha(p) for d in (base/REV,deps) for p in sorted(d.glob('*.jar'))}
    require(len(mods)==len(set(mods.values()))==5,'five inputs')
    return dict(previewOnly=True,commit=pair['commit'],mods=mods,snapshot=guide['snapshot'],
                manifest=guide['manifestSha256'],runner=RUNNER,levelType='minecraft:flat',kind='server',
                commands=['sleep 10','frontier-recipes18'],saveWorld=False,failOn=['ASSERTFAIL'],
                resultMode='metadata',requestKey=KEY,note=NOTE,maxBytes=LIMIT,file=FILE)


def unbound(status,mods,now):
    require(status['version']==1 and status['artifact']=='recipes18' and status['maxBytes']==LIMIT
            and status['runner']==RUNNER and status['note']==NOTE and status['boundId'] is None
            and sorted(status['jars'])==sorted(mods.values()) and now<status['expires']<=now+3600000,
            'missing, different, expired or already bound permission')


def exported(job,receipt,log):
    require(re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',job) and job==receipt['id'] and receipt['version']==1
            and receipt['file']==FILE and receipt['workerId'] and receipt['runId']
            and re.fullmatch('[a-f0-9]{64}',receipt['ref']),'receipt')
    file=Path(receipt['local'])
    match=OBSERVED.fullmatch(receipt['observed'])
    require(file.name==job+'-'+Path(FILE).name and file.is_absolute() and match and
            int(match[7])==receipt['size'] and match[8]==receipt['sha256'],'file or marker')
    require('Задание '+job+', журнал latest:' in log,'log ID')
    markers=[s for s in log.splitlines() if s.startswith('[') and 'FRONTIER RECIPES18 OBSERVED' in s]
    require(len(markers)==1 and '[Server thread/INFO]' in markers[0] and 'frontier.devtest.MarketRecipes18:' in markers[0]
            and markers[0].endswith(receipt['observed']),'log or source')
    return ingest(file,log)


if __name__=='__main__':
    spec=plan()
    if len(sys.argv)==1:
        print(json.dumps(spec,indent=2))
    elif len(sys.argv)==2:
        unbound(read(Path(sys.argv[1])),spec['mods'],time.time_ns()//1000000)
        print('matches expected empty binding at check time; operator decision still required')
    elif len(sys.argv)==4:
        data=exported(sys.argv[1],read(Path(sys.argv[2])),Path(sys.argv[3]).read_text())
        goods={lot['item']['id'] for lot in json.loads(catalog(REV))['lots']}
        summary=summarize(*data,goods)
        print(json.dumps(dict(job=sys.argv[1],references=summary,market=report(data)),indent=2))
    else:
        raise SystemExit('export_1204.py [status.json | ID receipt.json markers.txt]')
