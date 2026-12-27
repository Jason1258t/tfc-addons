"""Model-only regressions for the six GasPipeBlock booleans and station terminals."""
import itertools
import json
import math
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from art_common import png
from art_common.validate import validate

MOD = Path(__file__).resolve().parents[2] / 'destroy-extras-mod'
ASSETS = MOD / 'src/main/resources/assets/destroy_extras'
ROTATIONS = {'north': (0, 0), 'south': (0, 180), 'east': (0, 90), 'west': (0, 270),
             'up': (270, 0), 'down': (90, 0)}


def read(name):
    return json.loads((ASSETS / (name + '.json')).read_text())


def matches(when, state):
    if 'OR' in when:
        return any(matches(part, state) for part in when['OR'])
    return all(state[key] == value for key, value in when.items())


def parts(block, state):
    return [(piece['apply']['model'].split('/')[-1], piece['apply'].get('x', 0), piece['apply'].get('y', 0))
            for piece in read('blockstates/' + block)['multipart'] if matches(piece.get('when', {}), state)]


class GasModels(unittest.TestCase):
    def test_connections(self):
        straights = {frozenset(pair): ROTATIONS[pair[0]] for pair in (
            ('north', 'south'), ('east', 'west'), ('up', 'down'))}
        for block, prefix in [('gas_pipe', 'universal'), ('hydrogen_pipe', 'hydrogen'), ('chlorine_pipe', 'chlorine')]:
            for bits in itertools.product(('false', 'true'), repeat=6):
                state = dict(zip(ROTATIONS, bits))
                sides = frozenset(side for side in state if state[side] == 'true')
                with self.subTest(block=block, sides=sides):
                    expected = [(prefix + '_arm', *ROTATIONS[side]) for side in sides]
                    expected.append((prefix + '_straight', *straights[sides]) if sides in straights
                                    else (prefix + '_center', 0, 0))
                    self.assertCountEqual(parts(block, state), expected)

            model = 'models/block/gas_pipe/' + prefix
            arm = read(model + '_arm')['elements'][0]
            self.assertEqual(arm['from'], [6.5, 6.5, 0])
            self.assertEqual(arm['to'], [9.5, 9.5, 5.5])
            for suffix, start, end in [('_straight', 5.5, 10.5), ('_item', 0, 16)]:
                cursor = start
                for box in read(model + suffix)['elements']:
                    self.assertEqual(box['from'], [6.5, 6.5, cursor])
                    self.assertEqual(box['to'][:2], [9.5, 9.5])
                    self.assertGreater(box['to'][2], cursor)
                    cursor = box['to'][2]
                self.assertEqual(cursor, end)

    def test_station(self):
        name = 'gas_filling_station'
        for side in ('north', 'east', 'south', 'west'):
            self.assertCountEqual(parts(name, {'facing': side}), [
                (name + '_lid', 0, 0), (name + '_body', *ROTATIONS[side])])
        path = 'models/block/' + name
        lid = read(path + '_lid')['elements']
        pads = [e for e in lid if e['from'][1] == 15.5 and e['to'][0] - e['from'][0] == 4]
        self.assertEqual([[(e['from'][i] + e['to'][i]) / 2 for i in (0, 2)] for e in pads], [[4, 8], [12, 8]])
        self.assertEqual(read(path)['elements'], read(path + '_body')['elements'] + lid)

    def test_station_atlas(self):
        atlas = png.read(ASSETS / 'textures/block/gas_filling_station.png')
        self.assertEqual((len(atlas), len(atlas[0])), (64, 64))
        for box in read('models/block/gas_filling_station')['elements']:
            for face in box['faces'].values():
                u, v, right, bottom = (value * 4 for value in face['uv'])
                self.assertTrue(0 <= u < right <= 64 and 0 <= v < bottom <= 64)
                self.assertTrue(all(atlas[y][x][3] == 255 for y in range(math.floor(v), math.ceil(bottom))
                                    for x in range(math.floor(u), math.ceil(right))))

    def test_graph_and_regeneration(self):
        _, _, errors = validate(ASSETS.parent, ASSETS.name, ('minecraft', 'create', 'tfc', 'firmalife', 'immersiveengineering'))
        self.assertEqual(errors, [])
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run([sys.executable, '-B', MOD / 'art/gas_models.py', '--out', tmp], check=True)
            generated = [p for p in Path(tmp).rglob('*') if p.is_file()]
            self.assertEqual(len(generated), 14)
            for path in generated:
                actual = ASSETS / path.relative_to(tmp)
                if path.suffix == '.png':
                    self.assertEqual(png.read(path), png.read(actual))
                else:
                    self.assertEqual(path.read_bytes(), actual.read_bytes(), path.name)
