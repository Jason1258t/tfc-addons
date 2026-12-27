import json
import struct
import subprocess
import sys
import tempfile
import unittest
import zlib
from importlib.util import find_spec
from pathlib import Path

from art_common import assets, kit, png
from art_common.cli import REPO, compare
from art_common.sheet import contact_sheet
from art_common.validate import validate


class Workspace(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.out = assets.Output(self.root / 'demo', 'demo')


class Materials(Workspace):
    def test_fractional_uv_and_region_reuse(self):
        m = kit.Model(32, seed=64)
        mat = kit.steel()
        self.assertEqual(m.region(mat, 3.5, 5), [0, 0, 1.75, 2.5])
        state = m.rng.getstate()
        self.assertEqual(m.region(mat, 4, 5), [0, 0, 2, 2.5])
        self.assertEqual(state, m.rng.getstate())
        self.assertEqual(m.region(mat, 1, 5), [2, 0, 2.5, 2.5])
        with self.assertRaises(SystemExit):
            m.region(mat, 33, 1)

    def test_roll_preserves_source_and_rotates_faces(self):
        m = kit.Model()
        src = m.box([1, 2, 3], [4, 5, 6], kit.steel(), cull=('north',), west=None)
        src['rotation'] = {'axis': 'z', 'angle': 22.5, 'origin': [1, 2, 3]}
        original = json.dumps(src)
        (rolled,) = kit.rolled(m.els)
        self.assertEqual(original, json.dumps(src))
        self.assertEqual(rolled['from'], [10, 2, 1])
        self.assertEqual(rolled['rotation'], {'axis': 'x', 'angle': -22.5, 'origin': [13, 2, 1]})
        faces = rolled['faces']
        self.assertNotIn('north', faces)
        self.assertEqual(faces['east']['cullface'], 'east')
        self.assertEqual((faces['up']['rotation'], faces['down']['rotation']), (90, 270))

    def test_png_rgba(self):
        path = self.root / 'pixels.png'
        rows = [[kit.CLEAR, kit.hexc('ff0033', 127)], [kit.EDGE, kit.HI]]
        png.write(path, rows)
        self.assertEqual(png.read(path), rows)


class References(Workspace):
    def errors(self):
        return '\n'.join(validate(self.root, 'demo', ('minecraft', 'create'))[2])

    def test_parent_alias_and_multipart(self):
        png.write(self.out.texture('panel'), [[kit.EDGE]])
        self.out.dump(
            {
                'parent': 'block/block',
                'textures': {'base': 'demo:block/panel', 'particle': '#base'},
                'elements': [{'faces': {'north': {'texture': '#particle', 'uv': [16, 0, 0, 16]}}}],
            },
            'models/block/a.json',
        )
        self.out.dump(
            {'parent': 'demo:block/a', 'textures': {'base': 'create:block/brass_block'}}, 'models/block/b.json'
        )
        self.out.dump(
            {'multipart': [{'apply': [{'model': 'demo:block/a'}, {'model': 'demo:block/b'}]}]},
            'blockstates/panel.json',
        )
        self.assertEqual(self.errors(), '')
        self.out.texture('panel').unlink()
        self.assertIn('missing texture demo:block/panel', self.errors())

    def test_broken_graph(self):
        self.out.dump(
            {
                'parent': 'demo:block/a',
                'textures': {'a': '#b', 'b': '#a'},
                'elements': [{'faces': {'up': {'texture': '#missing', 'uv': [0, 0, 17, 7]}}}],
                'overrides': [{'model': 'demo:item/lost'}],
            },
            'models/block/a.json',
        )
        self.out.dump({'parent': 'demo:block/parent', 'textures': {'bad': 'demoo:block/a'}}, 'models/block/b.json')
        self.out.dump(
            {'variants': {'': [{'model': 'demo:block/a'}, {'model': 'demo:block/lost'}]}}, 'blockstates/a.json'
        )
        self.out.dump({'multipart': [{'apply': {'model': 'demo:block/part'}}]}, 'blockstates/b.json')
        errors = self.errors()
        for fragment in (
            'parent cycle',
            'texture cycle',
            'missing texture slot #missing',
            'invalid UV',
            'demo:item/lost',
            'demo:block/parent',
            'demoo:block/a',
            'demo:block/lost',
            'demo:block/part',
        ):
            with self.subTest(fragment=fragment):
                self.assertIn(fragment, errors)

    def test_bad_json_and_empty_directory(self):
        self.assertIn('no models', self.errors())
        self.out.dump({}, 'models/block/a.json')
        (self.out.root / 'models/block/a.json').write_text('{')
        self.assertIn('a.json', self.errors())


class Trials(Workspace):
    def test_mismatch_and_unexpected_files(self):
        original = self.root / 'original'
        self.out.rolled_block('x', kit.Model())
        self.out.root.rename(original)
        self.out.rolled_block('x', kit.Model())
        self.assertEqual(compare(original, self.out.root, 'x'), [])
        # Insert a valid tEXt chunk immediately before IEND, preserving all pixels.
        path = self.out.texture('x')
        data = path.read_bytes()
        chunk = b'tEXtAuthor\x00test'
        text = struct.pack('>I', len(chunk) - 4) + chunk + struct.pack('>I', zlib.crc32(chunk))
        path.write_bytes(data[:-12] + text + data[-12:])
        self.assertEqual(png.read(self.out.texture('x')), png.read(original / 'textures/block/x.png'))
        (self.out.root / 'models/item/x.json').unlink()
        self.out.dump({}, 'extra.json')
        self.assertCountEqual(
            compare(original, self.out.root, 'x'),
            [
                'byte mismatch: textures/block/x.png',
                'missing output: models/item/x.json',
                'unexpected output: extra.json',
            ],
        )

    def test_refuse_existing_sample_dir(self):
        script = REPO / 'small-diesel-mod/art/gen_assets.py'
        proc = subprocess.run(
            [sys.executable, '-B', script, '--sample-out', self.root], capture_output=True, cwd=self.root
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertFalse(list(self.root.iterdir()))

    @unittest.skipUnless(find_spec('PIL'), 'Optional Pillow dependency')
    def test_diff_includes_alpha_and_preserves_input(self):
        from PIL import Image

        left, right, sheet = [self.root / name for name in ('a.png', 'b.png', 'diff.png')]
        png.write(left, [[kit.CLEAR]])
        png.write(right, [[(0, 0, 0, 1)]])
        pairs = [('alpha', left, right)]
        contact_sheet(pairs, sheet)
        with Image.open(sheet) as image:
            self.assertEqual(image.getpixel((700, 200)), (255, 118, 91))
        with self.assertRaises(FileExistsError):
            contact_sheet(pairs, left)
        self.assertEqual(png.read(left), [[kit.CLEAR]])
