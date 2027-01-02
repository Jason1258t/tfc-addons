"""Offline cross-check of operator files for the isolated technical worlds. No stand calls."""
from pathlib import Path

from candidate import ROOT, require
from guide_profile import files
from receipts import FILES, HERE
from window import read, sha

PLAN = 'ae7d8ab1180d3f0789ed9ca04cf4d059201901874bf9c1f51d74e5387a9c73ac'
DIAG = 'edcfd1a5824a40d86be73e3348096064ba7e1d3fbc559df07a7cf538ebca0c82'
JOBS = dict(tow='20261230-154931-4927', economy='20261230-155510-83c0', visit='20261230-155803-d5bb')


def verify(name, job, entry, spec, reject=None, prefix="probe-"):
    def artifact(suffix):
        return FILES / (prefix + name + '.' + suffix)
    proof = read(artifact('proof.json'))
    checked = {artifact(s).name: sha(artifact(s)) for s in ('request.json', 'receipt.txt', 'metadata.txt', 'markers.txt')}
    require(proof['checked'] == checked and proof['job'] == job, name + ' digests')
    request = read(artifact('request.json'))
    require(request == entry['input'] and request['requestKey'] == proof['requestKey'], name + ' request')
    meta = artifact('metadata.txt').read_text()
    raw = artifact('markers.txt').read_text()
    for data in (artifact('receipt.txt').read_text(), meta):
        require(data.startswith('Задание ' + job + ' '), name + ' receipt')
    require('Задание ' + job + ',' in raw and proof['requestKey'] in meta, name + ' server')
    require(proof['parent'] == request.get('worldJob') == request.get('after') is None
            and 'мир: копия' not in meta, name + ' world')
    require(proof['snapshot'] == request['snapshot'] == spec['snapshot'] and proof['snapshot'] in meta
            and proof['manifest'] == spec['manifest'] and spec['manifest'] in meta, name + ' profile')
    pair = read(HERE / (spec['commit'][:8]+'.json'))
    require(proof['head'] == spec['commit'] == pair['commit'], name + ' revision')
    mods = {str(Path(p).relative_to(ROOT)): sha(Path(p)) for p in request['mods']}
    require(proof['mods'] == spec['mods'] == mods
            and {Path(k).name:v for k,v in mods.items()} == pair['main'] | pair['devtest']
            and all(Path(p).name+' '+v in meta for p,v in mods.items()), name + ' JAR')
    expected = dict(spec['commonFiles'])
    if name == 'tow':
        expected[spec['config']] = spec['after']
    require(request['overlay'] == proof['overlay'] and files(Path(proof['overlay'])) == expected, name + ' files')
    markers = '\n'.join(line for line in raw.splitlines() if line.startswith('['))
    ok = reject is None
    require(proof['scenario'] is ok and proof['verdict'] == ('passed' if ok else 'failed'), name + ' verdict')
    if ok:
        require('Приёмка: ПРОЙДЕНА.' in meta and 'ASSERTFAIL' not in markers
                and all(s in markers for s in entry['expect']), name + ' result')
    else:
        require('Приёмка: ПРОВАЛЕНА.' in meta and 'ASSERTFAIL' in markers and reject in markers
                and spec['configMarker'] in markers and 'FRONTIER COUNTER18 SAVED tow' not in markers, name + ' rejection')
        if prefix == 'diag-':
            require('tow predicates canPull=false canBePulledBy=false saddleable=false tame=n/a' in markers,
                    'unverified saddle gate')
            for stage in ('before', 'after'):
                require('tow state='+stage+' pulling=false drawn=false mobLookup=true cartLookup=true '
                        'mobAlive=true cartAlive=true passenger=false d2=4.0 inventory=10/empty=true '
                        'kit=Capacity[kind=HANDS, units=0]' in markers, 'wrong state '+stage)
    print(name if prefix == 'probe-' else prefix+name, job, proof['verdict'], sha(artifact('proof.json')))


if __name__ == '__main__':
    path = FILES / 'FR18-probes1245.json'
    require(sha(path) == PLAN, 'plan drift')
    data = read(path)
    for name, job in JOBS.items():
        verify(name, job, data['plan'][name], data['spec'], 'lost or occupied hand cart' if name == 'tow' else None)
    require(not list(FILES.glob('probe-towed.*')), 'unexpected restart')

    path = FILES / 'diag-5d696b8c.json'
    require(sha(path) == DIAG, 'diagnostic plan drift')
    data = read(path)
    verify('tow','20261230-162042-4d54',data['plan']['tow'],data['spec'],
           'missing forward hitch tick=155',prefix='diag-')
    require(not list(FILES.glob('diag-towed.*')), 'unexpected diagnostic restart')
