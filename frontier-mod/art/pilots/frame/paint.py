"""Frame elevations. Run with Python 3 and Pillow."""
import json
from pathlib import Path

from PIL import Image

OUT = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier/textures/block'
PALETTE = {
    '.': '433326', 's': '715831', 'o': '967441', 'w': 'ad8d56', 'W': 'c29d62',
    '#': '49494b', 'i': '707070', 'I': '969696',
    't': '285754', 'a': '378b84', 'A': '62b9aa',
}

# Four-pixel oak stiles leave clean outer strips for 2- and 3-wide furniture
# legs. The short timber knees support the header above recessed sheathing.
LOOSE = """
wwoowWWwwwwWwoow
wooswwooooowsoow
oWosssssssssoowo
woos.oWwwWo.soow
owos.WwsowW.sowo
owosWw.sso.Wsowo
owoww.ooow.wwoow
woow.oooooo.woww
woossssssssssoWo
wwosowoooowosoww
owosoowwoooosoow
owosoooowwwosoow
owossssssssssoWo
wooswWWwwwWwsoWo
wWoswwooowwwsoow
oowowwoooowwowwo
"""
# The platform runs in three-block spans. There are no vertical seams
# between neighbouring planks. The same woven binding crosses each foot.
RAIL = """
WWwwwwwWWWwwwwWW
wwwoooowwwwwowww
ossooooooossoooo
................
aaAAAaaaaaaaAAaa
tttttttttttttttt
"""
DECK = RAIL + """
WWwwwwwwwwwwwwWW
wwwwwooowwwwowww
ooooowwwwooooooo
ssssssssssssssss
wwWWwwwwwwWWWwww
wwwwwwwwooowwwww
woooowwwwwooooww
oooooooowwwooooo
sssssoooooosssss
................
"""
FOOT = RAIL + """
WWw.Wwwowwwo.www
wws.owwowWwo.sww
ooo.owwowoWo.ooo
sss.owoowoWo.sss
wwW.owoowwwo.www
www.owwowwwo.www
woo.owwowooo.oow
ooo#iiiiiiii#ooo
sss#i#iiii#i#sss
...##########...
"""

# Width varies with elevation. Each side uses the middle strip of its
# own rows, so knots continue up the column without stretching.
POST = """
WWWwwwwwWWwwwwWW
ooooowwwoooooooo
ssowwwWWwwwWooss
sssooooooooossss
...sossooosss...
...owowwwoWos...
...oWoWWwoWos...
...oWowwwowos...
...oWowwooWwo...
...owowwooWwo...
...owowwoowwo...
...owowwwowos...
...owowwwowos...
..iiIiiiiiiIii..
..##i######i##..
.oooooooooooooo.
"""


def pillar():
    """Square timbers stacked bottom up. Keep exposed ledges on size changes."""
    elements = []
    for lo, hi, inset in [(0, 1, 1), (1, 3, 2), (3, 12, 3), (12, 14, 2), (14, 16, 0)]:
        end = 16 - inset
        faces = {}
        for direction in ('north', 'south', 'west', 'east'):
            face = {'texture': '#post', 'uv': [inset, 16-hi, end, 16-lo]}
            if not inset:
                face['cullface'] = direction
            faces[direction] = face
        for direction, exposed, outside in [('down', lo >= 12, lo == 0), ('up', hi <= 3, hi == 16)]:
            if exposed or outside:
                face = {'texture': '#end', 'uv': [inset, inset, end, end]}
                if outside:
                    face['cullface'] = direction
                faces[direction] = face
        elements.append({'from': [inset, lo, inset], 'to': [end, hi, end], 'faces': faces})
    return elements


def model(name, document):
    path = OUT.parents[1] / 'models/block' / f'factoria_frame_{name}.json'
    if 'elements' not in document:
        path.write_text(json.dumps(document, indent=2) + '\n')
        return
    chunks = []
    elements = document.pop('elements')
    for element in elements:
        faces = ',\n'.join(f'        "{k}": {json.dumps(v)}' for k, v in element['faces'].items())
        chunks.append('    {\n      "from": %s, "to": %s,\n      "faces": {\n%s\n      }\n    }'
                      % (element['from'], element['to'], faces))
    data = json.dumps(document, indent=2)[:-2] + ',\n  "elements": [\n' + ',\n'.join(chunks) + '\n  ]\n}\n'
    path.write_text(data)


def paint(name, chart):
    rows = chart.split()
    assert len(rows) == 16 and all(len(row) == 16 for row in rows), name
    image = Image.new('RGB', (16, 16))
    image.putdata([tuple(bytes.fromhex(PALETTE[pixel])) for row in rows for pixel in row])
    image.save(OUT / f'factoria_frame_{name}.png')


if __name__ == '__main__':
    paint('side', LOOSE)
    for name, chart in [('formed', DECK), ('foot', FOOT)]:
        paint(name, chart)
        model(name, {'parent': 'frontier:block/factoria_frame',
                     'textures': {'side': f'frontier:block/factoria_frame_{name}'}})
    paint('post', POST)
    model('post', {
        'parent': 'minecraft:block/block',
        'textures': {'post': 'frontier:block/factoria_frame_post',
                     'particle': 'tfc:block/wood/planks/oak', 'end': 'tfc:block/wood/planks/oak'},
        'elements': pillar(),
    })
