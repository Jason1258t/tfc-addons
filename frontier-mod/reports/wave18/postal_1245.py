"""Offline-only. Check the courier candidate against the pre-hitch release profile."""
import json
from zipfile import ZipFile

from candidate import ROOT, git, inventory, require, sha
from probes_1245 import HERE, CONFIG, BASE, read
from guide_profile import files

CONFIG_MARK = 'tow config=astikorcartsredux-common.toml sha256=' + BASE + ' pull_animals=[minecraft:player]'

REV = 'c43e17af'
GAME = '966a4623849f29cce032150a860703e40c0690c19b1f53bcb1969011732b8794'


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
    require(all(before[k]==frozen[k] for k in ('dependencies','guide','standSha256')), 'base drift')
    # The only later game change permitted is the pinned treasury delta.
    from treasury_1205 import verify
    verify(frozen,differences)
    deps = ROOT/'build/d1-overlay/mods'
    require(files(deps)==frozen['dependencies'], 'dependencies drift')
    guide = frozen['guide']
    from receipts import FILES
    require(sha(FILES/'6dff.manifest.json')==guide['manifestSha256'],'manifest drift')
    manifest = read(FILES/'6dff.manifest.json')
    require(manifest['id']==guide['snapshot'] and [r['sha256'] for r in manifest['files']
            if r['path']==str(CONFIG)]==[BASE], 'wrong shipped config')
    base = ROOT/'build/wave18'
    main = next(iter(frozen['main']))
    dev = next(iter(frozen['devtest']))
    game = base/REV/main
    tests = base/REV/dev
    require(sha(game)==GAME, 'wrong game jar')
    config = 'frontier.mixins.json'
    differences(base/'8def5e9a'/main,game,{'frontier/PostalHitch.class','frontier/mixin/PostalHitchMixin.class'},
                {config,'frontier/MailMenu$Offer.class','frontier/MailMenu.class','frontier/MailStaff.class',
                 'assets/frontier/lang/en_us.json','assets/frontier/lang/ru_ru.json'})
    differences(base/'8def5e9a'/dev,tests,set(),{'frontier/devtest/'+n+'.class' for n in ('PizzaCounterT18','MailTowT18')})
    with ZipFile(game) as jar, ZipFile(base/'8def5e9a'/main) as original:
        descriptor = json.loads(original.read(config))
        descriptor['mixins'].append('PostalHitchMixin')
        require(descriptor==json.loads(jar.read(config)), 'wrong mixins')
    def step(name, seconds, expect, save, **other):
        return dict(name=name,cmd=['frontier-counter18-test '+name,'sleep '+str(seconds),
                                   'frontier-counter18-test report'],expect=expect,
                    failOn=['ASSERTFAIL'],save=save,**other)
    return dict(previewOnly=True,commit=frozen['commit'],snapshot=frozen['guide']['snapshot'],
                manifest=frozen['guide']['manifestSha256'], mods={str(p.relative_to(ROOT)):sha(p) for p in (game,tests,*sorted(deps.glob('*.jar')))},
                levelType='minecraft:flat',config=str(CONFIG),configSha256=BASE,
                steps=[
                    step('handover',145,[CONFIG_MARK,'handover unsigned=blocked foreignAttached=1 foreignOffer=blocked',
                         'handover owner=attached offered=1 released=1','handover confirmed=1 foreign=blocked replay=blocked transfer=blocked',
                         'tow state=after pulling=true drawn=true mobLookup=true cartLookup=true',
                         'FRONTIER COUNTER18 SAVED tow=hand paired=2 paid=112 xp=2'],True),
                    step('handback',18,['tow state=linked pulling=true drawn=true mobLookup=true cartLookup=true',
                         CONFIG_MARK,'FRONTIER COUNTER18 PASS tow=reload issued=2 foreign=blocked replay=blocked paid=112 xp=2'],
                         False,world='handover')])


if __name__=='__main__':
    print(json.dumps(plan(),indent=2))
