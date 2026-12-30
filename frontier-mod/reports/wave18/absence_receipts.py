"""Reconcile local absence reports with the frozen plan without submitting or querying the stand."""
import hashlib
import re
from pathlib import Path
from absence_1198 import FILES, parent, plan, read, require, sha
from absence_review import verify

SEED = '20261230-163334-075d'
PLAN = 'a47b6ebb2c99df57cded6d3707f79c970da70bbee1c4390c65fbc4577e338c49'


def check(step, accepted, spec):
    name = step['name']
    def artifact(suffix):
        return FILES / ('abs-'+name+'.'+suffix)
    proof = read(artifact('proof.json'))
    job = proof['job']
    require(re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',job) and
            job not in {v[0] for v in accepted.values()}, 'unexpected or repeated ID')
    require(name!='seed' or job==SEED, 'wrong seed')
    checked = {artifact(s).name:sha(artifact(s)) for s in ('metadata.txt','receipt.txt','request.json','markers.txt')}
    if name=='nonumback' and job=='20261230-173554-e976':
        old=sha(artifact('proof.json'))
        require(old=='a070f3117087609dd61106a0d43e80f431f46c8b1aaccb5f7b55553c3c9a888d'
                and proof['decision']=='hold for Frontier review' and not proof['resubmit'], 'wrong hold')
        update=read(artifact('verified.json'))
        require(update.pop('supersedes')==old and update['job']==job and update['ticks']==proof['ticks'],
                'wrong back correction')
        proof=update
        checked[artifact('verified.json').name]=sha(artifact('verified.json'))
    current = 'saveWorld' in proof and name!='seed'
    if current:
        if name.endswith('back') or 'verifier' in proof:
            require(proof.pop('verifier')==sha(Path(__file__).with_name('absence_review.py'))==
                    '96813ccf2b4c278308023284b53a064937ebad533e935d5d1132343f9c895da5', 'unverified parser')
        require(set(proof)=={'job','requestKey','parent','mods','manifest','ticks','markers','saveWorld',
                             'verdict','verifiedAt'},'unexpected collector format')
    else:
        require(proof['checked']==checked and proof['head']==spec['commit'], 'collector drift')
    require(proof['mods']==step['mods'] and proof['manifest']==spec['manifest'], 'wrong evidence')
    request = read(artifact('request.json'))
    require(request['requestKey']==proof['requestKey']=='FR18-ABSENCE-8a95ac2e-01-'+name and request['kind']=='server' and
            request['snapshot']==spec['snapshot'] and request['commands']==step['cmd'] and
            request['failOn']==['ASSERTFAIL'] and request['resultMode']=='metadata', 'request')
    if name=='seed':
        require(request.get('levelType')==spec['levelType'],'wrong world type')
    meta=artifact('metadata.txt').read_text()
    raw=artifact('markers.txt').read_text()
    require(artifact('receipt.txt').read_text().startswith('Задание '+job+' ') and
            meta.startswith('Задание '+job+' ') and 'Задание '+job+',' in raw and
            request['requestKey'] in meta and spec['snapshot'] in meta and spec['manifest'] in meta,
            'cross-job receipt')
    if name!='seed':
        require('levelType' not in request and 'после задания '+request['after'] in meta, 'wrong parent metadata')
        hashes=re.findall(r'^свои sha256: (.+)$',meta,re.M)
        require(len(hashes)==1 and sorted(hashes[0].split('; '))==
                sorted(Path(k).name+' '+v for k,v in step['mods'].items()),'actual mod set')
    require('Приёмка: ПРОЙДЕНА.' in meta and proof['saveWorld' if current else 'saved'] is step['save']
            and proof['parent']==request.get('worldJob'), 'outcome')
    parent(step,accepted,request,meta)
    lines = [line for line in raw.splitlines() if line.startswith('[')]
    require(lines==(proof['markers'].splitlines() if current else proof['markers']), 'marker drift')
    if current:
        ticks=[int(t) for t in re.findall(r' tick=(\d+)$','\n'.join(lines),re.M)]
        require(len(ticks)==len(step['expect']) and proof['ticks']==ticks,'unexpected counts or ticks')
    verify('\n'.join(lines),step)
    digest = sha(artifact('proof.json'))
    if name=='seed':
        update = read(artifact('verified.json'))
        require(digest == update['supersedes'] and proof['verdict']=='incomplete'
                and update['checked']=={**checked,artifact('proof.json').name:digest}
                and all(update[k]==proof[k] for k in ('job','head','requestKey','markers','mods','saved','ticks',
                                                       'parent','manifest')), 'changed observation')
        digest = sha(artifact('verified.json'))
        require(digest=='f8025d5bf3713a0e8659c62be0923029657871313e9f8fa3c3f94befa420a3c7', 'correction drift')
        proof = update
    require((current or proof['scenario'] is True) and proof['verdict']=='passed', 'unconfirmed step '+name)
    if current:
        # Commit a digest covering all primary files and any correction.
        checked[artifact('proof.json').name]=digest
        digest=hashlib.sha256(''.join(f'{checked[k]}  {k}\n' for k in sorted(checked)).encode()).hexdigest()
    return job, proof['verdict'], digest


def audit():
    path=FILES/'1198-4-plan.json'
    spec=plan()
    require(sha(path)==PLAN and read(path)==spec, 'plan drift')
    accepted={}
    for step in spec['steps']:
        name=step['name']
        if not (FILES/('abs-'+name+'.proof.json')).exists():
            print(name,'no proof')
            continue
        job,verdict,digest=check(step,accepted,spec)
        print(name,job,'raw=passed','collector='+verdict,digest)
        if verdict=='passed':
            accepted[name]=(job,step['save'])


if __name__ == '__main__':
    audit()
