"""Сравнить независимые ожидания с наблюдаемыми баками, EE и результатом Create."""
from pathlib import Path
import json
import re
import sys


def require(condition, label):
    if not condition:
        raise SystemExit(f'FAIL {label}')


def verify(path):
    logs = [(path / f'{phase}-results.txt').read_text() for phase in ('init', 'loaded')]
    require(all('Stopping the server' in log and 'SEP FAIL' not in log for log in logs), 'shutdown')
    require((path/'init-manifest.txt').read_bytes() == (path/'loaded-manifest.txt').read_bytes(), 'jar drift')
    text = '\n'.join(logs)

    def report(stage, machine):
        rows = re.findall(rf'^SEP {stage} {machine} (.*)$', text, re.M)
        require(len(rows) == 1, (stage, machine, len(rows)))
        return rows[0]

    def count(row, key):
        match = re.search(rf'\b{key}=(\d+)', row)
        require(match, (key, row))
        return int(match[1])

    def cases(name):
        p = Path(__file__).parent / 'src/devtest/fixtures/separation' / f'1219-own-{name}.json'
        return json.loads(p.read_bytes())['cases']

    for phase in ('setup', 'start', 'pause', 'save', 'resume', 'check'):
        for machine in ('tower', 'heat', 'spin', 'cold', 'fractions'):
            report(phase, machine)
    require('controls=PASS ions=PASS seven=PASS' in report('setup','fractions'),'mixture controls')
    require('dense=500 light=500 bottomUp=250,500,250 balance=PASS' in report('check','fractions'),'fractions')
    require('aged=PASS vintage=PASS extract=PASS' in report('check','cold'),'cheese')
    require('heatedWater=500 temp=650' in report('second','fractions'),'named water')
    require('recirculation=PASS toluene=250 ethanol=250 blocked=2' in report('third','fractions'),'two machines')
    require('unblock=PASS' in report('fourth','fractions'),'recovery')
    require('recipes=10' in report('setup','tower'), 'recipe manager')
    fixtures = Path(__file__).parent / 'src/devtest/fixtures/separation'
    heat = json.loads((fixtures/'1242-temp.json').read_bytes())['cases']
    require([row[0] for row in heat] == [277,278,279,388,649,650,651], 'temperature inputs')
    for index,key in enumerate([650,278],1):
        expected = f'{key}:' + ''.join(str(row[index])+',' for row in heat)
        require(expected in report('setup','heat'),expected)
    cold = json.loads((fixtures/'1242-cold.json').read_bytes())['cases']
    require([(a,b) for a,b,_ in cold] == [(a,b) for a in [1000,1003] for b in [1,3,4,125,24000]],'calendar inputs')
    require(report('setup','tower').endswith('ages ' + ' '.join(str(row[2]) for row in cold)), 'calendar')
    for machine, keys in [('tower',['p']), ('fractions',['rotor','distill']), ('spin',['olive','canola','milk']), ('heat',['650K','278K'])]:
        for key in keys:
            value = count(report('save',machine),key)
            require(0 < value == count(report('resume',machine),key), (machine,key,value))
    for key in ['650K','278K']:
        require(count(report('check','heat'),key) == 450, key)
    for name, *expected in cases('spin'):
        require(f"{name}={','.join(map(str, expected))}" in report('check','spin'),name)
    total = 0
    reference = cases('column')
    require(len(reference) == len(cases('residue')) == 4, 'four rows')
    for n, stage in enumerate(('check','second','third','fourth'),1):
        row = report(stage,'tower')
        total += count(row,'t5')
        require(count(row,'stored') == total, 'gas transfer')
        result = [count(row,'n'),400-count(row,'feed'),*[count(row,f't{i}') for i in range(1,5)],total]
        require(result == reference[n-1], (stage,result))
        x,t = result[3:5]
        fuel = 100 if min(x,t)>=50 else 0
        require([n,x-fuel//2,t-fuel//2,fuel]==cases('residue')[n-1],stage)
    require(report('third','spin') == 'milk=0,1000,1000 batches=2','second milk')
    require(report('fourth','spin') == 'milk=1000,500,1000 batches=2','overflow')
    require(report('finish','spin') == 'milk=0,1000,1000 batches=3','unblock')
    require('mixReady=PASS' in report('fourth','tower'), 'basin intake')
    end = report('finish','tower')
    require('residue=46,6 mixDone=PASS' in end and 'gasoline=100' in end,end)
    print('SEPARATION PASS · 10 recipes, dynamic cuts + second pass, EE x4, fridge, 650/278 K, 4 oil batches, 100 mB CDG, restart')


if __name__ == '__main__':
    verify(Path(sys.argv[1]))
