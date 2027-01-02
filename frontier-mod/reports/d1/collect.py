"""Collect the frozen stand results locally. Refuse mismatched or unverified PNGs."""
import hashlib
import json
from pathlib import Path
import shutil
import sys
import re
root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans'
pins=('config/create-server.toml','config/createfastschematiccannon-common.toml',
      'config/tfc-server.toml','mods/tfcorewashing-1.21.1-neoforge-1.1.4.jar',
      'kubejs/server_scripts/recipes/tfc/ore.js','kubejs/server_scripts/recipes/tfc/tfc.js')

def collect(job, prefix, verdict, data):
    assert re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',job)
    results=cache/'stand-queue'/job
    print(job,prefix,data['ok'])
    snapshot=json.loads((results/'run-inputs.json').read_text())['snapshot']
    files={i['path']:i['sha256'] for i in snapshot['manifest']['files']}
    for row in (root.parent/'d0/jars.txt').read_text().splitlines():
        sha,name=row.split()
        assert files['mods/'+name]==sha,name
    for path in pins:
        assert hashlib.sha256((cache/'pack'/path).read_bytes()).hexdigest()==files[path]
    manifest=json.loads((results/'candidate-manifest.json').read_text())
    mods={i['path']:i['sha256'] for i in manifest['files'] if i['path'].endswith('.jar')}
    for part in ('main','devtest'):
        assert mods['mods/'+data[part]['file']]==data[part]['sha256']
        assert hashlib.sha256((verdict.parent/data[part]['file']).read_bytes()).hexdigest()==data[part]['sha256']
    for entry in json.loads((root.parents[1]/'isolated-profile.json').read_text())['targetProfile']['mods']:
        assert mods['mods/'+entry['file']]==entry['sha256']
    assert len(mods)==5
    isolation=json.loads((results/'network-isolation.json').read_text())
    assert isolation['probe']['ok'] and isolation['processes'] and all(i['ok'] for i in isolation['processes'])
    receipt=dict(job=job,snapshot=snapshot['id'],sha256=snapshot['sha256'],overlay=mods,
                 loopback=True,config={p:v for p,v in files.items() if p in pins})
    (root/f'{prefix}-inputs.json').write_text(json.dumps(receipt,indent=2)+'\n')

    shutil.copyfile(results/'summary.txt',root/f'{prefix}-summary.txt')
    lines=(results/'latest.log').read_text(errors='replace').splitlines()
    if 'chain' in data:
        shutil.copyfile(results/'rcon.txt',root/f'{prefix}-rcon.txt')
        if prefix=='seed':
            posts=[line[line.index("D1 post "):] for line in lines if "D1 post " in line]
            assert len(posts)==12
            (root/'stages.txt').write_text('\n'.join(posts)+'\n')
        return
    scene=data['scene']
    with (root/f'{prefix}.log').open('w') as stream:
        for line in lines:
            if '[STDOUT]: SCENE ' in line:
                print(line.split(']: [STDOUT]: ')[-1].rstrip(),file=stream)
    shots=root/'frames'
    shots.mkdir(exist_ok=True)
    for shot in data['shots']:
        src=results/'screenshots'/('scene-'+scene+'-'+shot['shot']+'.png')
        assert hashlib.sha256(src.read_bytes()).hexdigest()==shot['sha256']
        shutil.copyfile(src,shots/(prefix+'-'+shot['shot']+'.png'))
    print('verified',len(data['shots']))

for job in sys.argv[1:]:
    def matches(path):
        d=json.loads(path.read_text())
        return job==d.get('job') or job in (j['job'] for j in d.get('jobs',[]))
    verdict,=filter(matches,(cache/'addon-stand').glob('frontier-d1-*/verdict.json'))
    data=json.loads(verdict.read_text())
    assert data['ok']
    if 'chain' in data:
        assert data['chain']=='frontier-d1-post'
        assert [j['step'] for j in data['jobs']]==['seed','restart']
        assert data['jobs'][1]['worldJob']==data['jobs'][0]['job']
        for j in data['jobs']:
            collect(j['job'],j['step'],verdict,data)
        prefix='post'
    else:
        prefix=data['scene'].removeprefix('frontier-d1-')
        assert prefix in ('print','routes')
        collect(job,prefix,verdict,data)
    shutil.copyfile(verdict,root/f'{prefix}-verdict.json')
