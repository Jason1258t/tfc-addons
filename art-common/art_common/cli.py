"""Read-only asset checks and isolated sample generation for tfc-addons."""

import argparse
import subprocess
import sys
import tempfile
from contextlib import nullcontext
from pathlib import Path

from art_common.sheet import contact_sheet
from art_common.validate import validate

REPO = Path(__file__).resolve().parents[2]
# The generator (including its seed, palette and source policy) belongs to the addon.
SAMPLES = {
    'ee-extras': (
        'compact_kinetic_generator',
        ('minecraft', 'create', 'electroenergetics', 'immersiveengineering'),
    ),
    'small-diesel': ('small_diesel_generator', ('minecraft',)),
    'create-aeronautics-extra': ('onboard_computer', ('minecraft', 'create')),
}


def compare(original, trial, name):
    expected = {
        f'textures/block/{name}.png',
        f'models/block/{name}/block.json',
        f'models/block/{name}/block_roll.json',
        f'models/item/{name}.json',
        f'blockstates/{name}.json',
    }
    actual = {p.relative_to(trial).as_posix() for p in trial.rglob('*') if p.is_file()}
    errors = []
    for path in sorted(expected | actual):
        if path not in expected:
            errors.append(f'unexpected output: {path}')
        elif path not in actual:
            errors.append(f'missing output: {path}')
        elif not (original / path).is_file():
            errors.append(f'missing original: {path}')
        elif (original / path).read_bytes() != (trial / path).read_bytes():
            errors.append(f'byte mismatch: {path}')
    return errors


def run(args):
    if args.command == 'sheet':
        contact_sheet([(f'{a.stem} / {b.stem}', a, b) for a, b in args.pair], args.out)
        return 0
    failed = False
    pairs = []
    scratch = tempfile.TemporaryDirectory(prefix='art-common-') if args.command == 'trial' else nullcontext()
    with scratch as tmp:
        for mod in dict.fromkeys(args.addon or SAMPLES):
            name, external = SAMPLES[mod]
            addon = REPO / (mod + '-mod')
            ns = mod.replace('-', '_')
            root = addon / 'src/main/resources/assets'
            if args.command == 'check':
                models, states, errors = validate(root, ns, external)
                print(f'{mod}: {models} models, {states} blockstates, {len(errors)} errors')
            else:
                trial = Path(tmp) / mod / ns
                trial.parent.mkdir()
                subprocess.run(
                    [sys.executable, '-B', addon / 'art/gen_assets.py', '--sample-out', trial], cwd=tmp, check=True
                )
                _, _, errors = validate(trial.parent, ns, external)
                errors.extend(compare(root / ns, trial, name))
                print(f'{mod}/{name}: ' + ('FAILED' if errors else '5/5 byte-identical'))
                png = f'textures/block/{name}.png'
                pairs.append((f'{mod}  /  {name}', root / ns / png, trial / png))
            for error in errors:
                print(f'  {error}')
            failed |= bool(errors)
        if args.command == 'trial' and args.sheet:
            contact_sheet(pairs, args.sheet)
    return int(failed)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    check = commands.add_parser('check', help='check model, texture, UV and blockstate references')
    trial = commands.add_parser(
        'trial', help='generate one sample per addon in a temporary directory and compare bytes'
    )
    for command in (check, trial):
        command.add_argument('--addon', action='append', choices=SAMPLES, help='limit to one addon (repeatable)')
    trial.add_argument('--sheet', type=Path, help='save a PNG comparison of the sampled atlases')
    sheet = commands.add_parser('sheet', help='compare PNG pairs, including existing renders')
    sheet.add_argument('--pair', type=Path, nargs=2, metavar=('BEFORE', 'AFTER'), action='append', required=True)
    sheet.add_argument('--out', type=Path, required=True, help='new PNG file')
    try:
        return run(parser.parse_args())
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        parser.exit(1, f'{exc}\n')
