"""Copy a minimal, verified stand receipt from the local addon_stand cache."""
from pathlib import Path
import hashlib
import json
import sys

cache = Path.home()/'.cache/tfc-plans/addon-stand'
for key in sys.argv[1:]:
    assert key in ('f5','l3','k2','water')
    folder = sorted(cache.glob('frontier-'+key+'-*'))[-1]
    result = json.loads((folder/'verdict.json').read_text())
    assert result['ok'] and result['chain']=='frontier-'+key
    step, = result['steps']
    assert step['ok'] and step['step']==key and not step['fails']
    path = folder/'evidence'/key
    rcon = (path/'rcon.txt').read_text()
    summary = (path/'summary.txt').read_text()
    assert f'FRONTIER {key.upper()} PASS' in rcon and 'ASSERTFAIL' not in rcon
    for jar in ('main','devtest'):
        artifact=result[jar]
        digest=hashlib.sha256((folder/artifact['file']).read_bytes()).hexdigest()
        assert digest==artifact['sha256'] and digest in summary
    target = Path(__file__).parent/key
    target.mkdir(exist_ok=True)
    for name in ('summary.txt','rcon.txt'):
        (target/name).write_text((path/name).read_text().rstrip()+"\n")
    # Strip machine-local paths and keep the original acceptance checks and hashes.
    out = {k:result[k] for k in ('ok','chain','main','devtest','git','judgedAt')}
    out['step'] = {k:step[k] for k in ('step','kind','job','checks','ok','fails')}
    (target/'receipt.json').write_text(json.dumps(out,ensure_ascii=False,indent=2)+'\n')
    print(key,step['job'],out['git'],rcon.strip().splitlines()[-1])
