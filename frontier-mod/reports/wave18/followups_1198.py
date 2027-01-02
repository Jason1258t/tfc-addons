"""Two independent read-only plans for copies of the new seed. Never issues a job or arms a fault."""
import json
from zipfile import ZipFile

from absence_1198 import HERE, PREFIX, COHORT, plan as absence
from candidate import ROOT, inventory, require
from window import read

REV = '8f55dc90'


def plan():
    first = absence()
    frozen = read(HERE / (REV + '.json'))
    prior = read(HERE / '5d696b8c.json')
    require(frozen == inventory(REV), 'changed JAR')
    require(all(frozen[k] == prior[k] for k in ('main', 'dependencies', 'guide', 'standSha256')), 'other changes')
    def jar(pair):
        return ROOT / 'build/wave18' / pair['commit'][:8] / next(iter(pair['devtest']))
    with ZipFile(jar(prior)) as a, ZipFile(jar(frozen)) as b:
        require(set(a.namelist()) == set(b.namelist()) and
                [k for k in a.namelist() if a.read(k)!=b.read(k)] == ['frontier/devtest/VisitProbe18.class'], 'other code')
        code = b.read('frontier/devtest/VisitProbe18.class')
        require(all(k in code for k in (b'waitUntilIOWorkerComplete',b'readback',b'carry control=chest',
                b'foreign=blocked private=kept roster=6',b'verified=6 retiring=1')), 'missing checks')
    mods = {'build/wave18/'+REV+'/'+k:v for k,v in (frozen['main'] | frozen['devtest']).items()}
    mods.update({'build/d1-overlay/mods/'+k:v for k,v in frozen['dependencies'].items()})
    seed = first['steps'][0]
    require(seed['name']=='seed' and seed['save'] and len(set(mods.values()) & set(seed['mods'].values()))==4,
            'parent or other inputs changed')
    return dict(previewOnly=True, commit=frozen['commit'], snapshot=first['snapshot'], manifest=first['manifest'],
                levelType=first['levelType'], seedCommit=first['commit'], steps=[
        dict(name='disk',world='seed',mods=mods,save=False,
             cmd=['sleep 10',PREFIX+'check',PREFIX+'checkpoint',PREFIX+'readback'],
             expect=['check '+COHORT,'disk rows=6 retiring=0','checkpoint flushed=6',
                     'disk rows=6 retiring=1','readback verified=6 retiring=1']),
        dict(name='carry',world='seed',mods=mods,save=False,
             cmd=['sleep 10',PREFIX+'check',PREFIX+'carry','sleep 15',PREFIX+'check',PREFIX+'release'],
             expect=['check '+COHORT,'carry control=chest pickup=1 place=1','carry actor=foreign carrying=false',
                     'carry foreign=blocked private=kept roster=6','check '+COHORT,'release fixtureTickets=0'])])


if __name__ == '__main__':
    print(json.dumps(plan(),indent=2))
