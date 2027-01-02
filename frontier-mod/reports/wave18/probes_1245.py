"""Offline-only. Build an isolated hand-cart overlay and print candidate-bound operator inputs."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import tomllib
from zipfile import ZipFile

from candidate import ROOT, git, inventory, require
from guide_profile import files
from window import read

HERE = Path(__file__).resolve().parent
REV = '8a95ac2e'
PAIR = ROOT / 'build/wave18' / REV
COMMON = ROOT / 'build/d1-overlay'
TOW = ROOT / 'build/wave18' / ('tow-' + REV)
CONFIG = Path('config/astikorcartsredux-common.toml')
BASE = '311625af2a2b7fd3a519951d5c2911ecadced5c169bc9b7f9361afa4274e4965'
VARIANT = 'a2014ad69701a7f6ee01ec804da8cfd1f0b72dcf92c01fff8512d0523ed96c91'
CONFIG_MARK = 'tow config=astikorcartsredux-common.toml sha256=' + VARIANT + ' pull_animals=[minecraft:player, easy_npc:humanoid]'


def variant(raw):
    require(hashlib.sha256(raw).hexdigest() == BASE, 'wrong Astikor file')
    before = b'pull_animals = ["minecraft:player"]'
    require(raw.count(before) == 1 and tomllib.loads(raw.decode())['carts']['hand_cart']['pull_animals'] == ['minecraft:player'],
            'expected a single hand cart list')
    changed = raw.replace(before, before[:-1] + b', "easy_npc:humanoid"]')
    require(hashlib.sha256(changed).hexdigest() == VARIANT, 'unexpected Astikor override')
    return changed


def verify_overlay(folder, dependencies):
    require(folder.is_dir() and not folder.is_symlink() and files(folder) ==
            {**dependencies, str(CONFIG): VARIANT}, 'wrong TOW overlay')


def plan(prepare):
    frozen = read(HERE / (REV + '.json'))
    require(frozen == inventory(REV), 'pair drift')
    previous = read(HERE / '9dbe2874.json')
    for key in ('main', 'dependencies', 'guide', 'standSha256'):
        require(frozen[key] == previous[key], 'changed '+key)
    require(not git('diff','--name-only',REV,'--','src','stand.json','build.gradle','gradle.properties'),
            'working inputs changed')
    deps = {'mods/'+name:sha for name,sha in frozen['dependencies'].items()}
    require(files(COMMON) == deps, 'unexpected base overlay')
    if prepare and not TOW.exists():
        changed = variant((Path.home()/'.cache/tfc-plans/pack'/CONFIG).read_bytes())
        with tempfile.TemporaryDirectory(dir=TOW.parent) as tmp:
            stage = Path(tmp)/'variant'
            (stage/CONFIG).parent.mkdir(parents=True)
            (stage/CONFIG).write_bytes(changed)
            shutil.copytree(COMMON/'mods',stage/'mods')
            verify_overlay(stage,deps)
            stage.rename(TOW)
    verify_overlay(TOW,deps)
    with ZipFile(PAIR/next(iter(frozen['devtest']))) as archive:
        for cls, markers in {
            'MailTowT18':['SAVED tow=hand paired=2 paid=112 xp=2','PASS tow=reload issued=2',VARIANT],
            'PizzaCounterT18':['tow','towed'],
            'VisitProbe18':['frontier-visits18','CRASH_READY','fixtureTickets=0','private=kept'],
            'DepositorProbe18':['frontier-deposit18','PASS mass=66'],
            'MarketGraph18':['frontier-graph18','SAMPLED']
        }.items():
            code = archive.read('frontier/devtest/'+cls+'.class')
            require(all(m.encode() in code for m in markers),'service mismatch '+cls)
    return dict(previewOnly=True, commit=frozen['commit'], snapshot=frozen['guide']['snapshot'],
                manifest=frozen['guide']['manifestSha256'], mods={str((PAIR/n).relative_to(ROOT)):h
                for n,h in {**frozen['main'],**frozen['devtest']}.items()},
                common=str(COMMON.relative_to(ROOT)), commonFiles=deps, tow=str(TOW.relative_to(ROOT)),
                config=str(CONFIG), before=BASE, after=VARIANT, configMarker=CONFIG_MARK,
                towSteps=[
                    dict(name='tow',cmd=['frontier-counter18-test tow','sleep 145','frontier-counter18-test report'],
                         expect=['FRONTIER COUNTER18 SAVED tow=hand paired=2 paid=112 xp=2'],save=True),
                    dict(name='towed',world='tow',cmd=['frontier-counter18-test towed','sleep 18','frontier-counter18-test report'],
                         expect=['FRONTIER COUNTER18 PASS tow=reload issued=2 foreign=blocked replay=blocked paid=112 xp=2'],save=False)],
                economy=dict(cmd=['frontier-graph18','frontier-deposit18'],
                             expect=['FRONTIER GRAPH18 SAMPLED','FRONTIER DEPOSIT18 PASS mass=66 wallet=2spur+2bevel+3sprocket bank=0+0 gross=18 net=16 foreign=blocked repeat=blocked']),
                visit=dict(cmd=['frontier-visits18 load','sleep 8','frontier-visits18 baseline',
                                'frontier-visits18 six','sleep 10','frontier-visits18 release','sleep 25',
                                'frontier-visits18 away','frontier-visits18 load','sleep 10','frontier-visits18 check',
                                'frontier-visits18 remove','sleep 25','frontier-visits18 retired'],
                           expect=['FRONTIER VISIT18 baseline npc=0','FRONTIER VISIT18 six npc=6 traders=3 guests=3 claims=3 players=0',
                                   'FRONTIER VISIT18 release fixtureTickets=0','FRONTIER VISIT18 away unloaded=1 intents=6 players=0',
                                   'FRONTIER VISIT18 check npc=6 traders=3 guests=3 claims=3 players=0',
                                   'FRONTIER VISIT18 remove retiring=6','FRONTIER VISIT18 retired released=6 private=kept']))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--prepare',action='store_true',help='create missing TOW overlay in build only')
    print(json.dumps(plan(parser.parse_args().prepare),indent=2))
