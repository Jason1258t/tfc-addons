"""Offline-only. Verify the treasury delta and describe two distinct service processes."""
import json
from candidate import ROOT, git, inventory, require, sha
from probes_1245 import HERE, read
from guide_profile import files
from receipts import FILES

COMMIT = 'ae80caf6f65c600ed1b6d788ab072abba1b29c20'
REV = COMMIT[:8]
PREVIOUS = 'c43e17af'
RECORD = 'db7989782e6c8c3ec2f0a5e9aae678c875b5fc13d14f2ac0cd8e226355ba89b5'
MAIN = {'HomeBook$1','HomeBook','HomeRequest$Action','HomeStaff$1','HomeStaff$Terms','HomeStaff',
        'SettlementService$1','SettlementService$Removal','SettlementService','client/HomeScreen$1','client/HomeScreen'}
LANG = {'assets/frontier/lang/'+lang+'.json' for lang in ('ru_ru','en_us')}
SOURCES = {'src/main/java/frontier/'+name.split('$')[0]+'.java' for name in MAIN} | {
    'src/main/resources/'+name for name in LANG} | {
    'src/devtest/java/frontier/devtest/'+name+'.java' for name in ('Home18','HomeTreasury18')}
SAVED = 'FRONTIER HOME18 SAVED rebind occupied=blocked reserve=blocked stale=blocked foreign=blocked replay=blocked old=64 new=64 paid=64 worker='
RELOADED = 'FRONTIER HOME18 PASS rebound old=64 new=64 paid=64 bed=kept replay=blocked worker='


def verify(previous, differences):
    record=HERE/(REV+'.json')
    require(sha(record)==RECORD,'treasury passport')
    frozen=read(record)
    require(frozen==inventory(COMMIT),'treasury pair drift')
    require(all(previous[k]==frozen[k] for k in ('dependencies','guide','standSha256')), 'base drift')
    paths=['src','stand.json','build.gradle','gradle.properties']
    require(set(git('diff','--relative','--name-only',PREVIOUS,COMMIT,'--',*paths).decode().splitlines())==SOURCES,
            'unexpected source changes')
    require(not git('diff','--name-only',COMMIT,'--',*paths)
            and not git('ls-files','--others','--exclude-standard','--',*paths),'source drift')
    base=ROOT/'build/wave18'
    main,=frozen['main']
    dev,=frozen['devtest']
    differences(base/PREVIOUS/main,base/REV/main,set(),{'frontier/'+n+'.class' for n in MAIN}|LANG)
    differences(base/PREVIOUS/dev,base/REV/dev,{'frontier/devtest/HomeTreasury18.class'},{'frontier/devtest/Home18.class'})
    return frozen


def plan():
    from postal_1245 import differences
    previous=read(HERE/(PREVIOUS+'.json'))
    require(previous==inventory(PREVIOUS),'previous pair drift')
    current=verify(previous,differences)
    guide=current['guide']
    require(sha(FILES/'6dff.manifest.json')==guide['manifestSha256'],'manifest drift')
    deps=ROOT/'build/d1-overlay/mods'
    require(files(deps)==current['dependencies'],'dependencies drift')
    mods={str(p.relative_to(ROOT)):sha(p) for base in (ROOT/'build/wave18'/REV,deps) for p in sorted(base.glob('*.jar'))}
    require(len(mods)==5,'five inputs')
    def step(name,marker,save,**world):
        return dict(name=name,key='FR18-TREASURY-'+REV+'-01-'+name,commands=['frontier-home18-test '+name,
                    'sleep 16','frontier-home18-test report'],expect=[marker],failOn=['ASSERTFAIL'],saveWorld=save,**world)
    return dict(previewOnly=True,commit=COMMIT,snapshot=guide['snapshot'],manifest=guide['manifestSha256'],
                mods=mods,levelType='minecraft:flat',steps=[step('rebind',SAVED,True),
                    step('rebound',RELOADED,False,worldJob='<accepted rebind ID>',after='<accepted rebind ID>')])


if __name__=='__main__':
    print(json.dumps(plan(),indent=2))
