"""Read-only pre-launch comparison of a full GUIDE01 client to the operator's 6dff manifest.
Use --preview-base to audit a base cache without falsely reporting a completed client.
"""
import argparse
from hashlib import sha256
import json
import sys
from pathlib import Path

SNAPSHOT = '20261117-180033-6dff'
MANIFEST = '283e8d5ce472bfddc661acf3f578a41609c4e33fc132500b810df41dc1fe3029'
ROOT = Path(__file__).resolve().parents[2]


def digest(path):
    h = sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def checksums(rows):
    return ''.join(f'{rows[name]}  {name}\n' for name in sorted(rows)).encode('utf-8')


def table_hash(rows):
    return sha256(checksums(rows)).hexdigest()


def expected(manifest, base=False):
    if digest(manifest) != MANIFEST:
        raise ValueError('wrong 6dff manifest')
    m = json.loads(manifest.read_bytes())
    if (m['id'],m['mc'],m['loader']) != (SNAPSHOT,'1.21.1','neoforge-21.1.251'):
        raise ValueError('wrong profile')
    rows = {r['path']:r['sha256'] for r in m['files'] if r['kind'] in {'config','kubejs','mod'}}
    record = json.loads((ROOT/'reports/wave18/c43e17af.json').read_bytes())
    if record['main']!={'frontier-0.1.0-beta.1.jar':'966a4623849f29cce032150a860703e40c0690c19b1f53bcb1969011732b8794'}:
        raise ValueError('wrong hand-cart candidate')
    guide = record['guide']
    if not base:
        for name, value in {**record['dependencies'],**record['main']}.items():
            if 'mods/'+name in rows or 'devtest' in name.lower():
                raise ValueError('conflicting player mod '+name)
            rows['mods/'+name] = value
        rows.update(guide['overlay'])
    book = {k:v for k,v in rows.items() if k.startswith('config/ftbquests/quests/')}
    if (len(book),table_hash(book)) != ((46,guide['bookBeforeSha256']) if base else (47,guide['bookAfterSha256'])):
        raise ValueError('book mismatch')
    return rows


def compare(rows, root):
    errors = []
    # Reject an indirect path to the live profile before touching anything below it.
    def linked(path):
        return path.is_symlink() or getattr(path,'is_junction',lambda:False)()
    parents = {parent for name in rows for parent in Path(name).parents}
    for path in sorted(parents, key=lambda p:(len(p.parts),p)):
        if linked(root/path):
            return ['linked directory '+path.as_posix()]
    for name,value in sorted(rows.items()):
        file = root/name
        if not file.is_file() or file.is_symlink() or digest(file) != value:
            errors.append('missing or changed '+name)
    for folder in ('mods','config/ftbquests/quests','kubejs'):
        for file in sorted((root/folder).rglob('*')):
            name = file.relative_to(root).as_posix()
            if linked(file) or file.is_file() and name not in rows:
                errors.append('unexpected '+name)
    return errors


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('manifest',type=Path)
    parser.add_argument('--root',type=Path,help='inspect one unpacked full client before launch')
    parser.add_argument('--preview-base',action='store_true')
    parser.add_argument('--checksums',action='store_true',help='emit the portable UTF-8 SHA list with LF only')
    args=parser.parse_args()
    if args.checksums and args.root:
        parser.error('use --root separately to verify an installed client')
    rows=expected(args.manifest,args.preview_base)
    if not args.preview_base and (len(rows)!=2644 or table_hash(rows)!='46b0f2a8f4ebe70dc1d193c18399f44f1e17e083338f37aefd71854d8ce8e9aa'):
        raise ValueError('unexpected full profile')
    if args.checksums:
        sys.stdout.buffer.write(checksums(rows))
        raise SystemExit(0)
    print('base' if args.preview_base else 'player',len(rows),'expected SHA',table_hash(rows))
    if args.root:
        errors=compare(rows,args.root)
        if errors:
            print(*errors[:20],sep='\n')
            raise SystemExit(f'NOT READY: {len(errors)} mismatches')
        print('files matched; login and gameplay untested')
