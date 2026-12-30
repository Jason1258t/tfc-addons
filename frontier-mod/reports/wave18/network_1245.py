"""Read-only pre-launch comparison of a full GUIDE01 client to the operator's 6dff manifest.
Use --preview-base to audit a base cache without falsely reporting a completed client.
"""
import argparse
from hashlib import sha256
import json
import stat
import sys
from pathlib import Path

SNAPSHOT = '20261117-180033-6dff'
MANIFEST = '283e8d5ce472bfddc661acf3f578a41609c4e33fc132500b810df41dc1fe3029'
HERE = Path(__file__).resolve().parent
PROFILE = 'e954313a02986cd1b19bf713e092e9943ccabba4cb1e9a51eb5cb411066f24d1'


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
    record = json.loads((HERE/'ae80caf6.json').read_bytes())
    if record['main']!={'frontier-0.1.0-beta.1.jar':'5d5f57016028046a8920e465c9b88a0ad7fd6c8f2b92f185b503ada8138268e4'}:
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


def portable(data):
    # Only allow the frozen list. Never interpret paths supplied by another list.
    if sha256(data).hexdigest()!=PROFILE:
        raise ValueError('wrong client list, expected unmodified 2644-line UTF-8 file with LF')
    rows = {line[66:]:line[:64] for line in data.decode('utf-8').splitlines()}
    if len({name.casefold() for name in rows})!=2644 or checksums(rows)!=data:
        raise ValueError('ambiguous paths')
    return rows


def delta(rows, base):
    changes = {name:value for name,value in rows.items() if base.get(name)!=value}
    folders = HERE.parents[1]/'build'
    if len(changes)!=6 or base.keys()-rows.keys():
        raise ValueError('unexpected changes')
    for name,value in changes.items():
        path = Path(name)
        if path.name=='frontier-0.1.0-beta.1.jar':
            file = folders/'wave18/ae80caf6'/path.name
        elif name.startswith('mods/'):
            file = folders/'d1-overlay'/path
        else:
            file = folders/'wave18/guide01-6dff'/path
        if linked(file) or digest(file)!=value:
            raise ValueError('incorrect delta '+name)
    return changes


def linked(path):
    try:
        info = path.lstat()
    except FileNotFoundError:
        return False
    # Include Windows junctions on Python versions without Path.is_junction.
    return stat.S_ISLNK(info.st_mode) or bool(getattr(info,'st_file_attributes',0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)


def compare(rows, root):
    errors = []
    # Check ancestors before reading any expected content. Do not follow extra junctions either.
    root = root.absolute()
    parents = {parent for name in rows for parent in (root/name).parents}
    for path in sorted(parents, key=lambda p:(len(p.parts),p)):
        if linked(path):
            return ['linked directory '+str(path)]
    for name,value in sorted(rows.items()):
        file = root/name
        if linked(file) or not file.is_file() or digest(file)!=value:
            errors.append('missing or changed '+name)
    pending = [root/folder for folder in ('mods','config/ftbquests/quests','kubejs')]
    while pending:
        folder = pending.pop()
        if not folder.is_dir() or linked(folder):
            errors.append('wrong directory '+str(folder))
            continue
        for file in sorted(folder.iterdir()):
            name = file.relative_to(root).as_posix()
            if linked(file):
                errors.append('linked '+name)
            elif file.is_dir():
                pending.append(file)
            elif name not in rows:
                errors.append('unexpected '+name)
    return errors


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('manifest',type=Path)
    parser.add_argument('--root',type=Path,help='inspect one unpacked full client before launch')
    parser.add_argument('--preview-base',action='store_true')
    parser.add_argument('--checksums',action='store_true',help='emit the portable UTF-8 SHA list with LF only')
    parser.add_argument('--from-checksums',action='store_true',help='use the pinned full list instead of the manifest')
    parser.add_argument('--delta',action='store_true',help='verify and print the six release files at the source')
    args=parser.parse_args()
    if args.from_checksums and (not args.root or args.preview_base or args.checksums or args.delta):
        parser.error('use the full list with --from-checksums --root <client> only')
    if args.delta and (args.root or args.preview_base or args.checksums):
        parser.error('use --delta only with the 6dff manifest')
    if args.checksums and args.root:
        parser.error('use --root separately to verify an installed client')
    rows=portable(args.manifest.read_bytes()) if args.from_checksums else expected(args.manifest,args.preview_base)
    if not args.preview_base and (len(rows)!=2644 or table_hash(rows)!=PROFILE):
        raise ValueError('unexpected full profile')
    if args.delta:
        sys.stdout.buffer.write(checksums(delta(rows,expected(args.manifest,True))))
        raise SystemExit(0)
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
