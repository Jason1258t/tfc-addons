"""Generate only the CC port, L3 parts and broken inventory models. No recipes or JARs."""
import argparse
import json
import re
from pathlib import Path

import kit as k
from art_common.assets import DISPLAY, Output

ROOT = Path(__file__).resolve().parents[1] / 'src/main/resources/assets/ee_extras'
PORT = 'ee_extras:block/pcb_cc_port'


def pattern(key, rows, colors):
    pixels = [[k.hexc(colors[c]) for c in row] for row in rows]

    def paint(w, h, rng):
        assert len(pixels) == h and all(len(row) == w for row in pixels)
        return pixels

    return k.Mat(key, paint)


def port(out):
    # North faces the player. The gold fingers at +Z are visible even at inventory scale.
    board = pattern('board', [
        '################', '#o..========..o#', '#.++........++.#', '#.+.++++++++.+.#',
        '#...+......+...#', '#=+++......+++=#', '#...+......+...#', '#.+.+......+.+.#',
        '#.+.+......+.+.#', '#.+.++++++++.+.#', '#.+..+....+..+.#', '#.++++.++.++++.#',
        '#....+....+....#', '#o..=.=..=.=..o#', '####G#G##G#G####', '####G#G##G#G####',
    ], {'#': '19383a', 'o': 'd0d5bb', '.': '246056', '+': '50a184', '=': 'b87941', 'G': 'f8cf71'})
    shell = k.painted('gunmetal', list(map(k.hexc, ['21252b', '414b53', '59636a'])))
    brass = k.solid('gold', k.BRASS[3])
    socket = pattern('socket', ['#G#G#G#G'], {'#': '15191f', 'G': 'efb85c'})
    console = pattern('console', ['########', '#.xx.x.#', '#...x..#', '#..x...#',
                                  '#...x..#', '#....x.#', '########'],
                      {'#': '11171e', '.': '222d33', 'x': '88efad'})
    m = k.Model(64, seed=31)
    m.box((0, 0, 0), (16, 1, 16), shell, up=board, down=k.steel(), cull=('down',))
    bezel = pattern('bezel', ['s#G#G#G#Gs'], {'s': 'a8b3ab', '#': '15191f', 'G': 'efb85c'})
    m.box((3, 1, 0), (13, 2, 4), k.steel(), north=bezel, down=None)
    m.box((4, 1, 5), (12, 2, 12), shell, up=console, down=None)
    for x in (3, 12):
        for z in (6, 8, 10):
            m.box((x, 1, z), (x + 1, 1.5, z + 1), brass, down=None)
    for x, color in [(1, '7adf9c'), (14, 'e4844b')]:
        m.box((x, 1, 5), (x + 1, 1.75, 7), k.solid(color, k.hexc(color)), down=None)

    display = {**DISPLAY, 'gui': {'rotation': [42, 210, 0], 'translation': [0, 3.25, 0], 'scale': [0.68] * 3}}
    data = m.json(PORT, display, 'ee_extras')
    out.dump(data, 'models/block/pcb_cc_port/block.json')

    # Share the atlas. PcbPartModels scales a unit patch around (8,0,8) by 3 × 2.
    # Bus and supply face the first row, ground faces the centre of the north edge.
    m.els = []
    m.box((1, 0, 1), (15, 2, 15), shell, up=k.steel())
    m.box((3, 2, 5), (13, 5, 14), shell, up=k.steel(), down=None)
    m.box((4, 5, 6), (12, 5.5, 13), shell, up=console, down=None)
    m.box((4, 2, 4), (12, 3, 5), shell, north=socket, up=brass, down=None, south=None)
    for x, z, color in [(0, 3, 'c49bdd'), (13, 3, 'df6650'), (6.5, 0, '91a6b0')]:
        m.box((x, 2, z), (x + 3, 3, z + 2), k.solid(color, k.hexc(color)))
    for el in m.els:
        for edge in ('from', 'to'):
            x, y, z = el[edge]
            el[edge] = [8 + (x - 8) / 16, y / 8, 8 + (z - 8) / 16]
    m.save(out.texture('pcb_cc_port'))
    out.dump({'textures': data['textures'], 'elements': m.els}, 'models/block/pcb_part/cc_port.json')


def part(name):
    return json.loads((ROOT / f'models/block/pcb_part/{name}.json').read_text())


def modules(out):
    # Reuse normalized, UV-mapped hardware. The handle and lit segment are separate BER draws.
    out.dump({'parent': 'ee_extras:block/pcb_part/rheostat', 'textures': {
        'mark': 'ee_extras:block/pcb_part/module_teal'}}, 'models/block/pcb_part/l3_knob.json')
    out.dump({'parent': 'ee_extras:item/pcb_rheostat', 'textures': {
        'mark': 'ee_extras:block/pcb_part/module_teal'}}, 'models/item/pcb_l3_knob.json')
    for suffix in ('', '_segment_on'):
        textures = {'lens': 'ee_extras:block/pcb_part/l3_strip_lens' + ('_on' if suffix else '')}
        if not suffix:
            textures['base'] = 'ee_extras:block/pcb_part/l3_strip_housing'
        out.dump({'parent': 'ee_extras:block/pcb_part/led_strip' + suffix, 'textures': textures},
                 f'models/block/pcb_part/l3_strip{suffix}.json')
    for sensor in ('temperature', 'rotation', 'light'):
        out.dump({'parent': f'ee_extras:item/pcb_{sensor}_sensor', 'textures': {
            'base': 'ee_extras:block/pcb_part/module_teal'}}, f'models/item/pcb_l3_{sensor}_sensor.json')

    # Expand board-local units into inventory units, preserving each face UV (especially the button).
    for name, width, depth in [('buzzer', 2, 2), ('rotary_knob', 2, 2), ('logic_gates', 2, 3),
                               ('seven_segment', 2, 3), ('l3_button', 2, 2)]:
        src = part(name)
        elements = src['elements']
        if name == 'l3_button':
            # The mounted button rests on the board. The loose item exposes its underside.
            elements[0]['faces']['down'] = elements[0]['faces']['up']
        if name == 'rotary_knob':
            elements.extend(part('rotary_pointer')['elements'])
        scale = 13 / depth
        for el in elements:
            for edge in ('from', 'to'):
                x, y, z = el[edge]
                el[edge] = [round(8 + (x - 8) * width * scale, 4), round(4 + y * scale, 4),
                            round(8 + (z - 8) * depth * scale, 4)]
        model = {'parent': 'minecraft:block/block', 'textures': src['textures'], 'elements': elements,
                 'display': {'gui': {'rotation': [40, 210, 0], 'translation': [0, 1, 0], 'scale': [0.86] * 3}}}
        out.dump(model, f'models/item/pcb_{name}.json')


class Models(Output):
    def dump(self, model, filename):
        path = self.root / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        text = json.dumps(model, indent=2)
        # Keep numeric coordinate and UV arrays on one line.
        text = re.sub(r'\[[-.,0-9\s]+\]', lambda m: json.dumps(json.loads(m[0])), text)
        text = re.sub(r'\{\s+"(?:texture|uv)": [^{}]+\}', lambda m: json.dumps(json.loads(m[0])), text)
        path.write_text(text + '\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', type=Path, required=True, help='destination assets/ee_extras directory')
    output = Models(parser.parse_args().out, 'ee_extras')
    port(output)
    modules(output)
