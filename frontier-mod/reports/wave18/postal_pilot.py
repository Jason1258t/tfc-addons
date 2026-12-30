"""Offline-only. Compare the opt-in hand-cart build to the released-for-testing player jar."""
import json
from zipfile import ZipFile

from candidate import ROOT, git, inventory, require, sha
from probes_1245 import HERE, TOW, CONFIG, CONFIG_MARK, BASE, VARIANT, verify_overlay, read

REV = '53d203e2'
PILOT = '099911e1f8832c628e62468f9a5f7e74881f534f69a97b456ea6a5006e2db4ff'


def differences(before, after, extra, changed):
    with ZipFile(before) as a, ZipFile(after) as b:
        names = set(b.namelist())
        require(len(names)==len(b.namelist()) and b.testzip() is None, 'duplicate or corrupt '+str(after))
        require(names == set(a.namelist()) | extra and not set(a.namelist()) & extra, 'wrong additions')
        require({k for k in a.namelist() if a.read(k)!=b.read(k)}==changed, 'wrong changes')


def plan():
    before = read(HERE/'8def5e9a.json')
    frozen = read(HERE/(REV+'.json'))
    require(frozen==inventory(REV) and before==inventory('8def5e9a'), 'pair drift')
    require(all(before[k]==frozen[k] for k in ('main','dependencies','guide','standSha256')), 'base drift')
    require(not git('diff','--name-only',REV,'--','src','reports/wave18/tow','build.gradle','gradle.properties'),
            'source drift')
    common = {'mods/'+name:value for name,value in frozen['dependencies'].items()}
    verify_overlay(TOW,common)
    base = ROOT/'build/wave18'
    main = next(iter(frozen['main']))
    dev = next(iter(frozen['devtest']))
    pilot = base/(REV+'-pilot')/main
    tests = base/REV/dev
    require(sha(pilot)==PILOT and list(pilot.parent.iterdir())==[pilot], 'wrong pilot')
    config = 'frontier.mixins.json'
    differences(base/REV/main,pilot,{'frontier/PostalHitch.class','frontier/PostalHitch$Offer.class',
                                    'frontier/mixin/PostalHitchMixin.class'},{config})
    differences(base/'8def5e9a'/dev,tests,set(),{'frontier/devtest/'+n+'.class' for n in ('PizzaCounterT18','MailTowT18')})
    with ZipFile(pilot) as jar, ZipFile(base/REV/main) as original:
        descriptor = json.loads(original.read(config))
        descriptor['mixins'].append('PostalHitchMixin')
        require(descriptor==json.loads(jar.read(config)), 'wrong mixins')
    def step(name, seconds, expect, save, **other):
        return dict(name=name,cmd=['frontier-counter18-test '+name,'sleep '+str(seconds),
                                   'frontier-counter18-test report'],expect=expect,
                    failOn=['ASSERTFAIL'],save=save,**other)
    return dict(previewOnly=True,commit=frozen['commit'],snapshot=frozen['guide']['snapshot'],
                manifest=frozen['guide']['manifestSha256'], mods={str(p.relative_to(ROOT)):sha(p) for p in (pilot,tests)},
                commonFiles=common,overlay=str(TOW.relative_to(ROOT)),config=str(CONFIG),before=BASE,after=VARIANT,
                steps=[
                    step('handover',145,[CONFIG_MARK,'handover unsigned=blocked foreignAttached=1 foreignOffer=blocked',
                         'handover owner=attached offered=1 released=1','handover confirmed=1 foreign=blocked replay=blocked',
                         'tow state=after pulling=true drawn=true mobLookup=true cartLookup=true',
                         'FRONTIER COUNTER18 SAVED tow=hand paired=2 paid=112 xp=2'],True),
                    step('handback',18,['tow state=linked pulling=true drawn=true mobLookup=true cartLookup=true',
                         CONFIG_MARK,'FRONTIER COUNTER18 PASS tow=reload issued=2 foreign=blocked replay=blocked paid=112 xp=2'],
                         False,world='handover')])


if __name__=='__main__':
    print(json.dumps(plan(),indent=2))
