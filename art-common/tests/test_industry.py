"""Resource regressions that the model graph alone cannot catch."""
import json
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from art_common import png
from art_common.validate import validate

REPO = Path(__file__).resolve().parents[2]
EE = REPO / 'ee-extras-mod'
PCB = EE / 'src/main/java/ee/extras/pcb'
ASSETS = EE / 'src/main/resources/assets/ee_extras'


def geometry(name):
    model = json.loads((ASSETS / 'models' / (name + '.json')).read_text())
    if 'elements' in model:
        return model['elements']
    return geometry(model['parent'].split('ee_extras:')[1])


class Industry(unittest.TestCase):
    def test_graph(self):
        for addon, deps in {
            'ee_extras': ('create', 'electroenergetics', 'immersiveengineering'),
            'ie_extras': ('immersiveengineering',),
            'destroy_extras': ('tfc', 'firmalife', 'create', 'destroy', 'immersiveengineering'),
            'create_aeronautics_extra': ('create',),
            'small_diesel': (), 'better_fluids': ('create',), 'incinerator': (),
            'builder_tools': (), 'miner_tools': (), 'pyrofuel': (),
        }.items():
            with self.subTest(addon=addon):
                root = REPO / (addon.replace('_', '-') + '-mod') / 'src/main/resources/assets'
                _, _, errors = validate(root, addon, ('minecraft', *deps))
                self.assertEqual(errors, [])

    def test_vat_uv_lamp(self):
        # The offline graph cannot resolve Destroy's JAR. Pin the external texture and check both states.
        root = REPO / 'destroy-extras-mod/src/main/resources/assets/destroy_extras'
        block = 'destroy_extras:block/vat_uv_lamp'
        on = json.loads((root / 'models/block/vat_uv_lamp.json').read_text())
        off = json.loads((root / 'models/block/vat_uv_lamp_off.json').read_text())
        self.assertEqual(on['textures']['tube'], 'destroy:block/blacklight')
        self.assertEqual(off['parent'], block)
        for key in ('tube', 'lamp'):
            self.assertNotEqual(off['textures'][key], on['textures'][key])
        variants = json.loads((root / 'blockstates/vat_uv_lamp.json').read_text())['variants']
        self.assertEqual(len(variants), 12)
        for facing, rotation in {'north': (0, 0), 'east': (0, 90), 'south': (0, 180),
                                 'west': (0, 270), 'up': (270, 0), 'down': (90, 0)}.items():
            for lit, suffix in (('true', ''), ('false', '_off')):
                model = variants[f'facing={facing},lit={lit}']
                self.assertEqual(model['model'], block + suffix)
                self.assertEqual((model.get('x', 0), model.get('y', 0)), rotation)

    def test_registered_pcb_paths(self):
        # Java constructs these paths at runtime. No blockstate or parent points to them.
        modules = (PCB / 'PcbModules.java').read_text()
        names = re.findall(r'new Module\(Kind\.\w+,\s*"[^"]+",\s*"(\w+)"', modules)
        self.assertIn('cc_port', names)
        self.assertEqual(len(names), modules.count('new Module('))
        renderer = (PCB / 'PcbPartModels.java').read_text()
        extras = re.findall(r'event\.register\(id\("(\w+)"\)\)', renderer)
        for name in set(names + extras):
            self.assertTrue(geometry('block/pcb_part/' + name), name)
        items = re.findall(r'= item\("(\w+)"', (PCB / 'PcbItems.java').read_text())
        self.assertIn('pcb_l3_knob', items)
        for name in items:
            self.assertTrue((ASSETS / f'models/item/{name}.json').is_file(), name)

    def test_footprints(self):
        block = geometry('item/pcb_cc_port')
        self.assertEqual([min(e['from'][i] for e in block) for i in range(3)], [0, 0, 0])
        self.assertEqual([max(e['to'][i] for e in block) for i in range(3)], [16, 2, 16])
        # PcbPartModels scales X/Z about 8 by the footprint dimensions after rotation/mirror.
        for name in ('cc_port', 'l3_knob', 'slider_handle', 'l3_strip', 'l3_strip_segment_on'):
            for box in geometry('block/pcb_part/' + name):
                for i in (0, 2):
                    self.assertLessEqual(7.5, box['from'][i], name)
                    self.assertLessEqual(box['to'][i], 8.5, name)
        handle = geometry('block/pcb_part/slider_handle')[0]
        self.assertGreaterEqual(handle['from'][2] - .35, 7.5)
        self.assertLessEqual(handle['to'][2] + .35, 8.5)
        self.assertEqual(handle['from'][1], max(e['to'][1] for e in geometry('block/pcb_part/l3_knob')))
        segment = geometry('block/pcb_part/l3_strip_segment_on')[0]
        lenses = geometry('block/pcb_part/l3_strip')[1:]
        self.assertEqual(len(lenses), 5)
        for i, lens in enumerate(lenses):
            for corner in ('from', 'to'):
                self.assertAlmostEqual(lens[corner][2], segment[corner][2] + (i - 2) * .94 / 5)

    def test_repairs(self):
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run([sys.executable, '-B', EE / 'art/pcb_repairs.py', '--out', tmp], check=True)
            generated = [p for p in Path(tmp).rglob('*') if p.is_file()]
            self.assertEqual(len(generated), 15)
            for path in generated:
                actual = ASSETS / path.relative_to(tmp)
                if path.suffix == '.png':
                    self.assertEqual(png.read(path), png.read(actual))
                else:
                    self.assertEqual(path.read_bytes(), actual.read_bytes(), path.name)
        for name in ('buzzer', 'logic_gates', 'rotary_knob', 'seven_segment', 'l3_button'):
            boxes = geometry('item/pcb_' + name)
            self.assertGreater(max(e['to'][2] for e in boxes) - min(e['from'][2] for e in boxes), 10)

    def test_cc_atlas_and_icons(self):
        pixels = png.read(ASSETS / 'textures/block/pcb_cc_port.png')
        self.assertEqual((len(pixels), len(pixels[0])), (64, 64))
        for name in ('pcb_cc_port/block', 'pcb_part/cc_port'):
            for box in geometry('block/' + name):
                for face in box['faces'].values():
                    u, v, r, b = face['uv']
                    self.assertLess(u, r)
                    self.assertLess(v, b)
                    self.assertEqual(pixels[int(2 * (v + b))][int(2 * (u + r))][3], 255)
        names = ('pcb_cc_port', 'pcb_l3_button', 'pcb_l3_strip', 'pcb_l3_timer', 'pcb_l3_knob',
                 'l3_display', 'pcb_l3_temperature_sensor', 'pcb_l3_rotation_sensor', 'pcb_l3_light_sensor')
        icons = set()
        for name in names:
            image = png.read(EE / 'icons' / (name + '.png'))
            self.assertEqual((len(image), len(image[0])), (256, 256))
            self.assertTrue(any(pixel[3] for row in image for pixel in row), name)
            icons.add(bytes(c for row in image for pixel in row for c in pixel))
        self.assertEqual(len(icons), len(names))
