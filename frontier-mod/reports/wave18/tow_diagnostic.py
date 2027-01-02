"""Read-only input for one new diagnostic. No replay of the failed world."""
import json
from zipfile import ZipFile

from candidate import ROOT, git, inventory, require
from probes_1245 import HERE, TOW, CONFIG, CONFIG_MARK, BASE, VARIANT, verify_overlay, read

REV = '5d696b8c'


def plan():
    before = read(HERE / '8a95ac2e.json')
    now = read(HERE / (REV + '.json'))
    require(now == inventory(REV), 'pair drift')
    require(all(now[k] == before[k] for k in ('main', 'dependencies', 'guide', 'standSha256')), 'other changes')
    require(not git('diff','--name-only',REV,'--','src','stand.json','build.gradle','gradle.properties'),
            'working inputs changed')
    deps = {'mods/'+name:sha for name,sha in now['dependencies'].items()}
    verify_overlay(TOW, deps)
    def jar(pair):
        return ROOT / 'build/wave18' / pair['commit'][:8] / next(iter(pair['devtest']))
    with ZipFile(jar(before)) as a, ZipFile(jar(now)) as b:
        require(set(a.namelist()) == set(b.namelist()) and
                [k for k in a.namelist() if a.read(k)!=b.read(k)] == ['frontier/devtest/MailTowT18.class'], 'other code')
    return dict(previewOnly=True, commit=now['commit'], snapshot=now['guide']['snapshot'],
                manifest=now['guide']['manifestSha256'], mods={str((jar(now).parent/n).relative_to(ROOT)):h
                for n,h in {**now['main'],**now['devtest']}.items()}, commonFiles=deps, tow=str(TOW.relative_to(ROOT)),
                config=str(CONFIG), before=BASE, after=VARIANT, configMarker=CONFIG_MARK,
                towSteps=[
                    dict(name='tow',cmd=['frontier-counter18-test tow','sleep 145','frontier-counter18-test report'],
                         expect=[CONFIG_MARK,'tow state=before pulling=false drawn=false',
                                 'tow predicates canPull=true canBePulledBy=true',
                                 'tow state=after pulling=true drawn=true mobLookup=true cartLookup=true',
                                 'FRONTIER COUNTER18 SAVED tow=hand paired=2 paid=112 xp=2'],save=True),
                    dict(name='towed',world='tow',cmd=['frontier-counter18-test towed','sleep 18','frontier-counter18-test report'],
                         expect=[CONFIG_MARK,'tow state=linked pulling=true drawn=true mobLookup=true cartLookup=true',
                                 'FRONTIER COUNTER18 PASS tow=reload issued=2 foreign=blocked replay=blocked paid=112 xp=2'],save=False)])


if __name__ == '__main__':
    print(json.dumps(plan(),indent=2))
