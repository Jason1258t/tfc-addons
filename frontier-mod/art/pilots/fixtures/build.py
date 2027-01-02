"""Rebuild the three unregistered fixture studies. Python 3 + Pillow."""
from pathlib import Path
import json
from PIL import Image

ASSETS = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier'
DYES = {
    '0': '433326', '1': '5b4429', '2': '715831', '3': '967441', '4': 'ad8d56', '5': 'c29d62',
    'k': '19181b', 'i': '313033', 'I': '49494b', 'M': '707070', 'J': '969696', 'G': 'e3b95d',
    't': '285754', 'T': '378b84', 'X': '62b9aa',
    'r': '552a24', 'R': '793b2d', 'C': '994d36', 'D': 'b76645',
    'a': 'a37d4d', 'b': 'bf995f', 'c': 'dfc58e', 'd': 'f2e2b8',
}
INK = {k: bytes.fromhex(v) for k, v in DYES.items()}
PLANK = ('planks', 0, 0)
SIDES = ('north', 'south', 'west', 'east')


def texture(name, *rows):
    rows = [s.replace(' ', '') for s in rows]
    assert len(rows) == 16 and all(len(s) == 16 for s in rows), rows
    data = b''.join(INK[p] for s in rows for p in s)
    Image.frombytes('RGB', (16, 16), data).save(ASSETS / f'textures/block/{name}.png')


def face(u, v):
    return 'front', u, v


def box(start, end, side, top=PLANK, bottom=PLANK, **override):
    x, y, z = (b-a for a, b in zip(start, end))
    surfaces = {**dict.fromkeys(SIDES, side), 'up': top, 'down': bottom, **override}
    faces = {}
    for direction, (material, u, v) in surfaces.items():
        w, h = ((x, z) if direction in ('up', 'down') else
                (x if direction in ('north', 'south') else z, y))
        assert u+w <= 16 and v+h <= 16
        faces[direction] = {'texture': '#' + material, 'uv': [u, v, u+w, v+h]}
    return {'from': start, 'to': end, 'faces': faces}


def export(name, pitch, yaw, scale, parts, **textures):
    block = {
        'parent': 'minecraft:block/block',
        'textures': {
            'front': 'frontier:block/' + name + '_front',
            'planks': 'tfc:block/wood/planks/oak',
            'particle': '#planks',
            **textures,
        },
    }
    # Keep one face per line so individual UVs stay easy to inspect and diff.
    rows = []
    for part in parts:
        lines = [f'        "{k}": {json.dumps(v)}' for k,v in part['faces'].items()]
        rows.append('    {\n      "from": %s, "to": %s,\n      "faces": {\n%s\n      }\n    }'
                    % (part['from'], part['to'], ',\n'.join(lines)))
    (ASSETS / f'models/block/{name}.json').write_text(
        json.dumps(block, indent=2)[:-2] + ',\n  "elements": [\n' + ',\n'.join(rows) + '\n  ]\n}\n')
    gui = {'rotation': [pitch, yaw, 0], 'scale': [scale] * 3}
    if name == 'payroll_chest':
        gui['translation'] = [0, 1.4, 0]
    if name == 'stock_ledger':
        gui['translation'] = [0, 2.5, 0]
    item = {'parent': 'frontier:block/' + name, 'display': {'gui': gui}}
    (ASSETS / f'models/item/{name}.json').write_text(json.dumps(item, indent=2)+'\n')


# Two notices with different paper stock and seals. The large one faces left
# to the observer (north faces run from high X to low X).
texture('job_board_front',
    '3455554444455553',
    'I22333323333322I',
    '34 dIdd0 cIcc 11000',
    '23 dddd0 cccc 12000',
    'MI dbbd0 caac 12000',
    '34 dddd0 cccc 11000',
    '24 dbdd0 ccTT 22000',
    '34 ddCC0 ccTt 12000',
    '35 ddCR0 0000 12000',
    '34 dddc0 0000 11000',
    '24 00000 0000 12000',
    '23 00000 0000 11000',
    'MI 00000 0000 00000',
    'II 00000 0000 00000',
    'I44443344443344I',
    'i22222122222122i')
board = [
    box([0,14,6], [16,16,10], face(0,0)),
    box([3,4,7], [7,14,9], PLANK),
    box([7,4,7], [9,14,9], PLANK, north=face(11,2)),
    box([9,4,7], [13,14,9], PLANK),
    box([9,5,6], [13,13,7], face(2,2), face(2,2), face(2,9)),
    box([3,6,6], [7,12,7], face(7,2), face(7,2), face(7,7)),
]
for x in (1, 13):
    board += [box([x,2,7], [x+2,14,9], face(0,2)),
              box([x-1,0,5], [x+3,2,11], face(0,14))]
export('job_board', 10, 195, .85, board)

# Two iron straps, a separate lock plate on the front and an inset-looking
# coin slit on the lid. No animated hinge or inventory behaviour.
texture('payroll_chest_front',
    '4JM555545555MJMI',
    '3MM444443444MMJI',
    '2IM333332333MIMI',
    '0ii000000000iiMI',
    '2MI222333322IMMI',
    '3JI344444443IJJI',
    '3MI334433333IMMI',
    '2MI222222222IMMI',
    '3MI444434444IMMI',
    '2IM333333233MIJI',
    'iIIiiiiiiiiiIIMI',
    'IJJJMI MJJJJJJM MI',
    'IMGGMI JkkkkkkJ MI',
    'IMGGMI MkkkkkkM MI',
    'IMkkMI IIIIIIII MI',
    'iIIIIi iiiiiiii MI')
cash = [
    box([1,0,1], [15,11,15], face(0,0)),
    box([5,4,0], [11,9,1], face(0,11), face(0,11), face(0,15)),
    box([4,11,6], [12,12,10], face(6,14), face(6,11)),
]
for x in (2,12):
    cash.append(box([x,11,1], [x+2,12,15], face(0,10), face(14,0)))
export('payroll_chest', 26, 210, .73, cash)

# Ledger cover, stitched spine, page edges and turquoise ribbon.
texture('stock_ledger_cover',
    'bbDDDDDDDDbbrR00',
    'bDCCCCCCCCDbrR00',
    'DCCCRCCCCCCDrR00',
    'DCCCCCCCCCCDbb00',
    'DCCddddddCCDrR00',
    'DCCdaaaadCCDrR00',
    'DCCddddddCCDrR00',
    'DCCbbbbbbCCDrR00',
    'DCCCCCCCCCCDbb00',
    'DCCCCCCRCCCDrR00',
    'bDCCCCCCCCDbrR00',
    'bbRRRRRRRRbbrR00',
    '0000000000000000',
    '0000000000000000',
    '0000000000000000',
    '0000000000000000')
texture('stock_ledger_front',
    'RRCbCCCCbCRR XT 00',
    'rRRbRRRRbRRr TT 00',
    'rRRbRRRRbRRr TT 00',
    'rRRbRRRRbRRr TT 00',
    'rrr2rrrr2rrr tT 00',
    'dddddddcdddd tt 00',
    'ccbcccccbbcc 0000',
    'bbbbbbbbbbbb 0000',
    'CCCDCCCCDCCCRR00',
    'RRRRRRRRRRRRrr00',
    'rrrrrrrrrrrrrr00',
    '4555554444555544',
    '2333333233333322',
    '2222112222112222',
    '0000000000000000',
    '0000000000000000')
ledger = [
    box([1,0,1], [15,3,15], face(0,11)),
    box([2,3,2], [4,8,14], face(0,0), ('cover',12,0), ('cover',12,0)),
    box([4,3,2], [14,4,14], face(0,9), ('cover',1,0), ('cover',1,0)),
    box([4,4,2], [14,7,14], face(0,5), ('cover',1,0), ('cover',1,0)),
    box([4,7,2], [14,8,14], face(0,8), ('cover',1,0), ('cover',1,0)),
    box([9,3,1], [11,7,2], face(12,1), face(12,0), face(12,5)),
]
export('stock_ledger', 33, 200, .8, ledger, cover='frontier:block/stock_ledger_cover')
