"""Offline-only. Seven isolated steps, a single seed and three independent parent/child pairs."""
import json
from pathlib import Path
from zipfile import ZipFile

from candidate import ROOT, inventory, require
from window import read, sha
from receipts import FILES

REV = '8a95ac2e'
HERE = Path(__file__).parent
PREFIX = 'frontier-visits18 '
COHORT = 'npc=6 traders=3 guests=3 claims=3 players=0'


def plan():
    before = read(HERE / (REV + '.json'))
    require(before == inventory(REV), 'candidate drift')
    manifest = FILES/'6dff.manifest.json'
    require(sha(manifest) == before['guide']['manifestSha256'], 'snapshot drift')
    base = [r['path'].lower() for r in read(manifest)['files'] if r['kind']=='mod']
    require(len(base)==254 and not any(k in path for k in ('numismat','easy_npc','frontier-') for path in base),
            'overlay conflicts with base')
    pair = {'build/wave18/'+REV+'/'+k:v for k,v in (before['main'] | before['devtest']).items()}
    common = {'build/d1-overlay/mods/'+k:v for k,v in before['dependencies'].items()}
    coins = {k:v for k,v in common.items() if Path(k).name.startswith('CreateNumismatics-')}
    npcs = {k:v for k,v in common.items() if Path(k).name.startswith('easy_npc')}
    require(len(coins)==1 and len(npcs)==2 and common == coins | npcs, 'unexpected D1 mods')
    with ZipFile(ROOT / 'build/wave18' / REV / next(iter(before['devtest']))) as f:
        code = f.read('frontier/devtest/VisitProbe18.class')
        require(all(k in code for k in (b'held=6 reason=',b'roster diverged from original',
                b'profile or turnover changed',b'absent',b'check',b'fixtureTickets=0')), 'visit probe drift')
    # Save the seed with its one fixture ticket. A second load command on the same
    # forced chunk is an error. On return release it only after verification.
    steps = [dict(name='seed',mods=pair | common,save=True,
                  cmd=[PREFIX+'load','sleep 10',PREFIX+'baseline',PREFIX+'six','sleep 10',PREFIX+'check'],
                  expect=['baseline npc=0','six '+COHORT,'check '+COHORT])]
    for name, retained, reason in [('nonum',npcs,'missing_numismatics'),('noeasy',coins,'missing_easy_npc'),
                                   ('neither',{},'missing_easy_npc_and_numismatics')]:
        steps.append(dict(name=name,world='seed',mods=pair | retained,save=True,
                          cmd=['sleep 10',PREFIX+'absent','sleep 15',PREFIX+'absent'],
                          expect=['absent held=6 reason='+reason+' tick=']*2))
        steps.append(dict(name=name+'back',world=name,mods=pair | common,save=False,
                          cmd=['sleep 10',PREFIX+'check','sleep 15',PREFIX+'check',PREFIX+'release'],
                          expect=['check '+COHORT]*2+['release fixtureTickets=0']))
    return dict(previewOnly=True,commit=before['commit'],snapshot=before['guide']['snapshot'],
                manifest=before['guide']['manifestSha256'],levelType='minecraft:flat',steps=steps)


def parent(step, accepted, request, metadata):
    """Accepted maps a logical step to the verified (job, saved) receipt."""
    import re
    source = step.get('world')
    if source:
        job, saved = accepted[source]
        require(saved and bool(re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}', job)), 'unverified parent')
    else:
        job = None
    require(request.get('worldJob') == request.get('after') == job, 'parent ID')
    require(re.findall(r'^мир: копия (\S+)', metadata, re.M) == ([job] if job else []), 'world mismatch')
    require(request.get('saveWorld') is step['save'] and
            (not step['save'] or 'мир сохранён:' in metadata), 'no save evidence')
    require(not request.get('overlay') and {str(ROOT/k) for k in step['mods']} == set(request['mods'])
            and len(request['mods']) == len(step['mods']), 'mod list mismatch')
    for path, digest in step['mods'].items():
        require(sha(ROOT/path)==digest and Path(path).name+' '+digest in metadata, 'wrong JAR '+path)


def verify(lines, step):
    """Match real command output in order with strictly advancing game time."""
    import re
    rows = [s.split('FRONTIER VISIT18 ',1)[1] for s in lines.splitlines() if 'FRONTIER VISIT18 ' in s]
    require('ASSERTFAIL' not in lines, 'scenario failure')
    ticks = []
    it = iter(rows)
    for expected in step['expect']:
        line = next((s for s in it if s.startswith(expected)), None)
        require(line is not None, 'missing '+expected)
        match = re.search(r' tick=(\d+)$', line)
        require(match, 'missing game clock')
        ticks.append(int(match[1]))
    require(all(b>a for a,b in zip(ticks,ticks[1:])), 'duplicate line or stopped clock')
    if 'world' in step:
        require(ticks[1]-ticks[0]>=200, 'less than ten seconds of world ticks')


if __name__ == '__main__':
    print(json.dumps(plan(),indent=2))
