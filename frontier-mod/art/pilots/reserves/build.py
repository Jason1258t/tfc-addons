"""Rebuild only four unregistered Frontier design studies, with Python and Pillow."""
import json
from pathlib import Path

from PIL import Image

ASSETS = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier'
PALETTE = {
    '.': '433326', 's': '715831', 'o': '967441', 'w': 'ad8d56', 'W': 'c29d62',
    '#': '49494b', 'i': '707070', 'I': '969696',
    'p': 'bf995f', 'P': 'dfc58e', 'L': 'f2e2b8', 'G': 'e3b95d',
    't': '285754', 'u': '326f6b', 'v': '378b84', 'A': '62b9aa',
    'n': '44202c', 'r': '652b38', 'R': '863949', 'h': '994d36',
}


def tile(name, chart):
    rows = chart.split()
    assert len(rows) == 16 and all(len(row) == 16 for row in rows), name
    image = Image.new("RGB", (16, 16))
    image.putdata([tuple(bytes.fromhex(PALETTE[p])) for row in rows for p in row])
    image.save(ASSETS / f'textures/block/{name}.png')


# The original stall's ridge occupies rows 5..10. Keep both motifs entirely
# on that flat section and reserve the last two rows for all step edges.
tile('market_stall_supplier_awning', """
ttpPttuuuuttPptt
uvPLuvvvvvvuLPvu
uvPLuvvvvAvuLPvu
uvPPuvvvvvvuPPvu
uvPPuttttttuPPvu
uvPLuPPLLPPuLPvu
uvPLuttLLttuLPvu
uvPLuLLLLLLuLPvu
uvPLuLLLLLLuLPvu
uvPLuttLLttuLPvu
uvPLuPPLLPPuLPvu
uvPPuttttttuPPvu
uvPPuvvvvvvuPPvu
uvLPuvvvvAvuPLvu
uvPLuvvvvvvuLPvu
ttpPttuuuuttPptt
""")

tile('market_stall_broker_awning', """
nrrnnpGGGGpnnrrn
rRRrrpGPPGprrRRr
rRRRrnPPPPnrRRRr
rRRRrnPPPPnrRRRr
rRRRrnnnnnnrRRRr
rRRrrnrGGrnrrRRr
rRRrrnGnnGnrrRRr
rRRrrGnnnnGrrRRr
rRRrrGnnnnGrrRRr
rRRrrnGnnGnrrRRr
rRRrrnrGGrnrrRRr
rRRRrnnnnnnrRRRr
rRRRrnPPPPnrRRRr
rRRRrnPPPPnrRRRr
rRRrrpGPPGprrRRr
nrrnnpGGGGpnnrrn
""")

# The top carries the plan and the two texels under the raised measuring
# batten carry its graduations. No overlay or extra texture is needed.
tile('construction_table_top', """
wwWWWwwwWWwwwwWw
wooooooooooo.WWo
wopPPPPPPPps.Wso
soPLLLLLLLPs.Wws
woPLtttttLPs.Wwo
woPLtLLLtLPs.W.o
woPLtLtLtLPs.Wwo
soPLtLtttLPs.Wws
woPLtLLLtLPs.Wso
woPLttLLtLPs.Wwo
woPLLLLLLLPs.Wwo
soPLLLLpppPs.W.s
woPLLLLPLLps.Wwo
wopPPPPPppss.Wwo
wo.sssssssssoWso
ssoooossssooooss
""")

# Rack atlas: shelf nosings, rear rails, then the 2-wide stiles.
tile('warehouse_rack', """
iIwww.LLLL.wwwIi
##oos.PPPP.soo##
iIwwwwwWWWwwwwIi
##oooowwwooooo##
owwwwWWWwwwwowww
soooooowooosoooo
wowwoooowwwowowo
sooooossooooosoo
swoosooowwwwowwo
owwooooowwooowwo
soooooooowwwoooo
woooossooooossss
owwwoowwwwwoowwo
oowwoooowwwwwoow
owoooowwoossoooo
sooooooosoooooos
""")


def box(start, end, side, top, bottom, front=None):
    """Fully capped, non-overlapping solids, with 1 texel per model unit."""
    dx, dy, dz = (b - a for a, b in zip(start, end))
    faces = {}
    for direction, spec, width, height in (
        ('north', front or side, dx, dy), ('south', side, dx, dy),
        ('east', side, dz, dy), ('west', side, dz, dy),
        ('up', top, dx, dz), ('down', bottom, dx, dz),
    ):
        material, u, v = spec
        assert u + width <= 16 and v + height <= 16
        faces[direction] = {'texture': '#' + material, 'uv': [u, v, u+width, v+height]}
    return {'from': start, 'to': end, 'faces': faces}


def model(name, textures, boxes, rotation, scale):
    block = {'parent': 'minecraft:block/block', 'textures': {
        'particle': 'tfc:block/wood/planks/oak', 'planks': 'tfc:block/wood/planks/oak',
        **textures,
    }}
    item = {'parent': 'frontier:block/' + name,
            'display': {'gui': {'rotation': rotation, 'scale': [scale] * 3}}}
    # Keep one UV mapping per line for visual review.
    chunks = []
    for element in boxes:
        faces = ',\n'.join(f'        "{k}": {json.dumps(v)}' for k, v in element['faces'].items())
        chunks.append('    {\n      "from": %s, "to": %s,\n      "faces": {\n%s\n      }\n    }'
                      % (element['from'], element['to'], faces))
    data = json.dumps(block, indent=2)[:-2] + ',\n  "elements": [\n' + ',\n'.join(chunks) + '\n  ]\n}\n'
    (ASSETS / f'models/block/{name}.json').write_text(data)
    (ASSETS / f'models/item/{name}.json').write_text(json.dumps(item, indent=2) + '\n')


PLANKS = ('planks', 0, 0)
IRON = ('iron', 0, 0)
table = []
for x in (1, 12):
    for z in (1, 12):
        table.append(box([x, 0, z], [x+3, 1, z+3], IRON, IRON, IRON))
        table.append(box([x, 1, z], [x+3, 12, z+3], ('wood', 0, 4), PLANKS, PLANKS))
table.append(box([0, 12, 0], [16, 15, 16], ('wood', 0, 0), ('top', 0, 0), PLANKS))
table.append(box([13, 15, 1], [15, 16, 15], ('wood', 0, 1), ('top', 13, 1), PLANKS))
model('construction_table', {
    'wood': 'frontier:block/factoria_frame_side', 'top': 'frontier:block/construction_table_top',
    'iron': 'tfc:block/metal/block/wrought_iron',
}, table, [36, 201, 0], 0.61)

rack = []
for y in (0, 7, 14):
    rack.append(box([0, y, 0], [16, y+2, 16], ('rack', 0, 2), PLANKS, PLANKS,
                    ('rack', 0, 0 if y < 14 else 2)))
for y in (2, 9):
    for x in (0, 14):
        for z in (0, 14):
            rack.append(box([x, y, z], [x+2, y+5, z+2], ('rack', 0, 8), PLANKS, PLANKS))
    rack.append(box([2, y, 14], [14, y+2, 16], ('rack', 0, 4), PLANKS, PLANKS))
model('warehouse_rack', {'rack': 'frontier:block/warehouse_rack'}, rack, [13, 201, 0], 0.7)
