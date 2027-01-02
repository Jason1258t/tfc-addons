"""Verify the successful prefix and its stand_submit continuation without changing the original verdict."""
from evidence import cache, root, json, hashlib, verify_case
from pathlib import Path
import sys

if not __debug__:
    raise RuntimeError('Run without -O')
folder, pay, eat = sys.argv[1:]
original=cache/folder
first=json.loads((original/'verdict.json').read_text())
assert first['chain']=='frontier-wave8' and not first['ok'] and not first['git']['dirty']
assert [s['ok'] for s in first['steps']]==[True,True,False,False]
jobs=[s['job'] for s in first['steps'][:2]]+[pay,eat]
steps=json.loads((root.parent.parent/'stand.json').read_text())['chains']['frontier-wave8']['steps']
prefix=first['main']['sha256']
for key in ('main','devtest'):
    jar=first[key]
    assert hashlib.sha256((original/jar['file']).read_bytes()).hexdigest()==jar['sha256']
extra=root.parent.parent/'build/libs'
test,=extra.glob('*-devtest.jar')
test_digest=hashlib.sha256(test.read_bytes()).hexdigest()
main,=(f for f in extra.glob('*.jar') if f!=test)
assert hashlib.sha256(main.read_bytes()).hexdigest()==prefix
rows=[]
files={}
previous=None
for i,(job,spec) in enumerate(zip(jobs,steps,strict=True)):
    name=spec['name']
    d=cache.parent/'stand-queue'/job
    raw={f:(d/f).read_text().rstrip()+'\n' for f in ('rcon.txt','summary.txt')}
    result=json.loads((d/'result.json').read_text())
    server,=result['steps']
    assert server['step']=='server' and server['result']['verdict']==result['verdict']=='passed'
    assert server['result']['checks'] and all(t['status']=='passed' for t in server['result']['checks'])
    saved,=(t for t in server['result']['artifacts'] if t['name']=='world')
    assert (d/'world/level.dat').is_file()
    args=json.loads((d/'run-inputs.json').read_text())['args']
    assert [args[j+1] for j,x in enumerate(args) if x=='--cmd']==spec['cmd']
    assert [args[j+1] for j,x in enumerate(args) if x=='--world-job']==([previous] if previous else [])
    if previous:
        assert 'мир: копия '+previous in raw['summary.txt']
    manifest=json.loads((d/'candidate-manifest.json').read_text())['files']
    actual=sorted(t['sha256'] for t in manifest if t['path'].startswith('mods/frontier-'))
    dev=first['devtest']['sha256'] if i<2 else test_digest
    assert actual==sorted([prefix,dev]) and all(x in raw['summary.txt'] for x in actual)
    deps=sorted(t['sha256'] for t in manifest if not t['path'].startswith('mods/frontier-'))
    if i==0: initial=deps
    assert deps==initial and '20261117-180033-6dff' in raw['summary.txt']
    assert all(v in raw['rcon.txt'] for v in spec['expect']) and 'ASSERTFAIL' not in raw['rcon.txt']
    rows.append(dict(step=name,job=job,worldJob=previous,devtest=dev,world=saved['sha256'],
                     runId=result['runId'],checks=server['result']['checks']))
    previous=job
    files[name]=raw
verify_case('wave8',{k:v['rcon.txt'] for k,v in files.items()})
target=root/'combined'
for key,raw in files.items():
    (target/key).mkdir(parents=True,exist_ok=True)
    for name,text in raw.items(): (target/key/name).write_text(text)
receipt=dict(source='stand-queue',initialChainAccepted=first['ok'],originalPay=first['steps'][2]['job'],
             main=prefix,overlay=initial,steps=rows)
(target/'receipt.json').write_text(json.dumps(receipt,ensure_ascii=False,indent=2)+'\n')
print('PASS',jobs,'same gameplay JAR, saved world links, RCON, cargo, land, lunch')
