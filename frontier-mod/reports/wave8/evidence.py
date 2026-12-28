"""Verify frozen JARs, stand receipts, cross-process identities and game outcomes."""
import hashlib
import json
from pathlib import Path
import re
import sys

cache = Path.home()/'.cache/tfc-plans/addon-stand'
root = Path(__file__).parent
if not __debug__:
    raise RuntimeError("Run without -O")


def line(text, prefix):
    match, = (s for s in text.splitlines() if s.startswith('FRONTIER '+prefix))
    return match


def value(text, key):
    token, = re.findall(r'(?:^| )'+key+r'=([^ ]+)', text)
    return token


def same(keys, *texts):
    for key in keys.split():
        assert len({value(t, key) for t in texts}) == 1, key


def verify_case(name, evidence):
    if name == 't1':
        seed = line(evidence['seed'], 'T1 SEED PASS')
        resume = line(evidence['resume'], 'T1 RESUME PASS')
        same('field secondOrder survey corrected width revision goods title split protected review', seed, resume)
        assert 'corrected=MILL width=3 revision=2 goods=7 title=unchanged' in resume
        assert 'protected=3 review=2' in resume
        assert 'placement=blocked spentOnDenial=0 moved=1 released=1 replay=blocked water=intact' in resume
    elif name == 'wave8':
        start = line(evidence['sow'], 'F6 CARRY')
        end = line(evidence['harvest'], 'F6 PASS')
        saved = line(evidence['pay'], 'F6 PASS')
        same('order farmer', start, end, saved)
        assert 'growing=11 ground=0 home=0' in start and int(value(start, 'food')) > 0
        same('harvested seeds food home ground carrying market price', end, saved)
        assert value(end, 'harvested') == '12' and 'ground=0 carrying=0' in end
        assert int(value(end, 'home'))+1 == int(value(end, 'food')) and 'market=1 price=3' in end
        assert int(value(end, 'motion')) > 10
        stop = line(evidence['harvest'], 'W8 LAND stop PASS')
        restart = line(evidence['pay'], 'W8 LAND restart PASS')
        same('parcel farmer beds stopped blocked lost', stop, restart)
        same('farmer', end, stop)
        assert 'beds=12 stopped=true blocked=true lost=0 hand=blocked' in restart
        assert value(stop,'hand')=='blocked'
        move=line(evidence['pay'], 'W8 MOVE PASS')
        assert value(move,'relocated')=='true' and value(move,'spent')=='1'
        pay = line(evidence['pay'], 'K3 PAID source=harvest')
        eat = line(evidence['eat'], 'K3 PASS')
        same('worker receipt city farmer paid balance till soup', pay, eat)
        assert 'refusedAt=5 paid=6 balance=0 till=6 soup=1 bowls=0' in pay
        assert float(value(pay, 'walk')) > 0.2 and value(pay, 'farmer') == '3'
        assert 'owed=0 till=6 soup=1 bowls=1 replay=stable' in eat and int(value(eat, 'eatingTicks')) > 0
        dates = [re.search(r'creation_date:(\d+)L', s).group(1) for s in (end, saved)]
        assert dates[0] == dates[1] == value(pay, 'sourceDate') == value(pay, 'ingredientDate') == value(eat, 'cabbageDate')
    elif name == 'f6-tools':
        tools = line(evidence['tools'], 'F6 TOOLS MEASURED')
        for tag in ('fakePlayerPlow', 'fakePlayerReaper', 'npcHorsePlow', 'npcHorseReaper'):
            assert tag+' dz=' in tools
        assert int(value(tools, 'lanes')) == 4 and float(value(tools, 'npcMotion')) > 0
    else:
        raise ValueError(name)


def record(folder):
    result = json.loads((folder/'verdict.json').read_text())
    assert result['ok'] and result['git']['dirty'] == 0
    name = result['chain'].removeprefix('frontier-')
    out = {k:result[k] for k in ('ok','chain','main','devtest','git','judgedAt')}
    digests = []
    for jar in ('main','devtest'):
        artifact = result[jar]
        digest = hashlib.sha256((folder/artifact['file']).read_bytes()).hexdigest()
        assert digest == artifact['sha256']
        digests.append(digest)
    prev = None
    out['steps'] = []
    evidence = {}
    files = {}
    assert len(result['jobs']) == len(result['steps'])
    for job, step in zip(result['jobs'], result['steps']):
        key = step['step']
        assert job['step'] == key and job['job'] == step['job'] and job['worldJob'] == prev
        assert step['ok'] and not step['fails'] and key not in evidence
        prev = step['job']
        path = folder/'evidence'/key
        raw = {f:(path/f).read_text().rstrip()+'\n' for f in ('rcon.txt','summary.txt')}
        assert all(d in raw['summary.txt'] for d in digests)
        assert 'ASSERTFAIL' not in raw['rcon.txt']
        evidence[key] = raw['rcon.txt']
        files[key] = raw
        row = {k:step[k] for k in ('step','kind','job','checks','ok','fails')}
        row['worldJob'] = job['worldJob']
        out['steps'].append(row)
    verify_case(name, evidence)
    for key, raw in files.items():
        target = root/name/key
        target.mkdir(parents=True, exist_ok=True)
        for f, text in raw.items():
            (target/f).write_text(text)
    (root/name/'receipt.json').write_text(json.dumps(out, ensure_ascii=False, indent=2)+'\n')
    print(name, prev, result['git']['commit'], 'PASS')


if __name__=='__main__':
    for folder_name in sys.argv[1:]:
        record(cache/folder_name)
