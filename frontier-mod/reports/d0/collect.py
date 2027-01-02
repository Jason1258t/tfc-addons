"""Collect the frozen stand results locally. Refuse mismatched or unverified PNGs."""
import hashlib
import json
from pathlib import Path
import shutil
import sys
import re
root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans'
for job in sys.argv[1:]:
    assert re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',job)
    results=cache/'stand-queue'/job
    verdict,=filter(lambda p:json.loads(p.read_text())['job']==job,
                    (cache/'addon-stand').glob('frontier-d0-*/verdict.json'))
    data=json.loads(verdict.read_text())
    scene=data['scene']
    prefix=scene.removeprefix('frontier-d0-')
    assert prefix in ('print','gallery','routes')
    print(job,prefix,data['ok'])
    snapshot=json.loads((results/'run-inputs.json').read_text())['snapshot']
    files={i['path']:i['sha256'] for i in snapshot['manifest']['files']}
    for row in (root/'jars.txt').read_text().splitlines():
        sha,name=row.split()
        assert files['mods/'+name]==sha,name
    for name in ('create-server.toml','createfastschematiccannon-common.toml'):
        path='config/'+name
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
                 loopback=True,config={p:v for p,v in files.items() if p in
                 ('config/create-server.toml','config/createfastschematiccannon-common.toml')})
    (root/f'{prefix}-inputs.json').write_text(json.dumps(receipt,indent=2)+'\n')
    shutil.copyfile(verdict,root/f'{prefix}-verdict.json')
    shutil.copyfile(results/'summary.txt',root/f'{prefix}-summary.txt')
    lines=(results/'latest.log').read_text(errors='replace').splitlines()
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
