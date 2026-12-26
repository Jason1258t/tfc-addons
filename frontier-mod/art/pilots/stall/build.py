"""Rebuild just the market stall with Python 3 and Pillow. One cell = one texel."""
import json
from pathlib import Path

from PIL import Image

ASSETS = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier'
PALETTE = {
    '0': '433326', '1': '5b4429', '2': '715831', '3': '967441', '4': 'ad8d56', '5': 'c29d62',
    'i': '49494b', 'I': '707070', 'J': '969696', 't': '285754', 'T': '378b84', 'X': '62b9aa',
    'A': '793b2d', 'B': '994d36', 'C': 'b76645', 'D': 'c67b52',
    'a': 'a37d4d', 'b': 'bf995f', 'c': 'dfc58e', 'd': 'f2e2b8',
}


def tile(name, rows):
    assert len(rows) == 16 and all(len(row) == 16 for row in rows), rows
    im = Image.new("RGB", (16, 16))
    im.putdata([tuple(bytes.fromhex(PALETTE[p])) for row in rows for p in row])
    im.save(ASSETS / f'textures/block/market_stall_{name}.png')


# Warp runs front to back. Use the darker selvage at the hems, not on the ridge.
tile("awning", [
    "ABBabcABBCcbaBBA",
    "BCCbccBCCCccbCCB",
    "BCCbcdBCCCdcbCCB",
    "BBCbccBBCBccbCCB",
    "BCCbccBCCBccbCBB",
    "BCCbccBCCBccbCCB",
    "BCDbccBCCCccbCCB",
    "BCCbccBCCCdcbCCB",
    "BCCbcdBCCCdcbCCB",
    "BCCbcdBCCBccbCCB",
    "BCCbccBCCBccbCCB",
    "BBCbccBCCBccbCBB",
    "BBCbccBBCBccbCCB",
    "BCCbcdBCCCdcbCCB",
    "BCCbccBCCCccbCCB",
    "ABBabcABBCcbaBBA",
])

# Left: oak post and straps. Right: enamel trade mark in a wooden frame.
# At the foot of the atlas are the counter edge and the 14 x 5 base.
tile("counter", [
    "3400055555500000",
    "Ii000tXccTt00000",
    "23000tTccTt00000",
    "34000tttttt00000",
    "3500000000000000",
    "Ii00000000000000",
    "2300000000000000",
    "0000000000000000",
    "4555544455555445",
    "0000000000000000",
    "0000000000000000",
    "00iI11111111Ii00",
    "03J3444554443J30",
    "0343333443333430",
    "03I2223322223I30",
    "01ii11111111ii10",
])

elements = []
sides = ('north', 'south', 'west', 'east')


def box(start, end, surfaces, folded_edges=False):
    """Provide an atlas origin for each visible face. UV spans follow geometry."""
    x, y, z = (b - a for a, b in zip(start, end))
    faces = {}
    for side, (material, u, v) in surfaces.items():
        w, h = ((x, z) if side in ('up', 'down') else
                (x if side in ('north', 'south') else z, y))
        fold = folded_edges and side in ('east', 'west')
        if fold:
            w, h = h, w
        assert u + w <= 16 and v + h <= 16
        faces[side] = {"uv": [u, v, u + w, v + h], "texture": '#' + material}
        if fold:
            faces[side]['rotation'] = 90 if side == 'west' else 270
    elements.append({"from": start, "to": end, "faces": faces})


box([1, 0, 1], [15, 5, 15], {
    **{side: ('counter', 1, 11) for side in sides},
    'down': ('planks', 1, 1),
})
box([5, 1, 0], [11, 5, 1], {
    'north': ('counter', 5, 0), 'west': ('counter', 0, 2),
    'east': ('counter', 0, 2), 'down': ('counter', 5, 15),
})
box([0, 5, 0], [16, 6, 16], {
    **{side: ('counter', 0, 8) for side in sides},
    'up': ('planks', 0, 0), 'down': ('planks', 0, 0),
})
for x in (1, 13):
    for z in (2, 12):
        box([x, 6, z], [x+2, 13, z+2], {side: ('counter', 0, 0) for side in sides})

# The roof uses contiguous bands across all its steps. Keep #awning overridable.
for z, end, y in ((0, 2, 12), (2, 5, 13), (5, 11, 14), (11, 14, 13), (14, 16, 12)):
    box([0, y, z], [16, y+2, end], {
        'up': ('awning', 0, z), 'down': ('awning', 0, 16-end),
        'north': ('awning', 0, 14), 'south': ('awning', 0, 14),
        'east': ('awning', 14, z), 'west': ('awning', 0, z),
    }, folded_edges=True)
for x, end in ((0, 3), (6, 10), (13, 16)):
    box([x, 11, 0], [end, 12, 1], {
        'north': ('awning', x, 15), 'south': ('awning', x, 15),
        'west': ('awning', x, 15), 'east': ('awning', x, 15),
        'down': ('awning', x, 15),
    })

model = {
    "parent": "minecraft:block/block",
    "textures": {
        "counter": "frontier:block/market_stall_counter",
        "awning": "frontier:block/market_stall_awning",
        "planks": "tfc:block/wood/planks/oak",
        "particle": "tfc:block/wood/planks/oak",
    },
}
item = {
    "parent": "frontier:block/market_stall",
    "display": {"gui": {"rotation": [14, 204, 0], "scale": [0.67, 0.67, 0.67]}},
}
# Keep faces and their UVs on one line each for inspection.
parts = []
for elem in elements:
    lines = [f'        "{k}": {json.dumps(v)}' for k, v in elem["faces"].items()]
    parts.append('    {\n      "from": %s, "to": %s,\n      "faces": {\n%s\n      }\n    }'
                 % (elem['from'], elem['to'], ',\n'.join(lines)))
(ASSETS / 'models/block/market_stall.json').write_text(
    json.dumps(model, indent=2)[:-2] + ',\n  "elements": [\n' + ',\n'.join(parts) + '\n  ]\n}\n')
(ASSETS / 'models/item/market_stall.json').write_text(json.dumps(item, indent=2) + '\n')
