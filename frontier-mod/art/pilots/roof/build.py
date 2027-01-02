"""Repaint only the 16 px Frontier roof tiles. Run with Python 3 and Pillow."""
import json
from pathlib import Path
from PIL import Image

out = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier/textures/block'
swatch = {
    # Hemp warp, shaded pleats and light weft
    '0': '977045', '1': 'b18854', '2': 'bf995f', '3': 'cca971',
    '4': 'd5b77f', '5': 'dfc58e', '6': 'e8d39f', '7': 'f2e2b8',
    't': '285754', 'T': '378b84', 'A': '62b9aa', 'G': 'e3b95d',
    # Faded madder hem, wrought iron and oak
    'r': '7a3d2c', 'R': '994d36', 'C': 'b76645', 'c': 'c67b52',
    'i': '373636', 'I': '49494b', 'M': '707070', 'J': '969696',
    'a': '433326', 'b': '715831', 'd': '967441', 'e': 'ad8d56',
}


def tile(name, rows):
    assert len(rows) == 16 and all(len(row) == 16 for row in rows), name
    image = Image.new("RGB", (16, 16))
    image.putdata([tuple(bytes.fromhex(swatch[p])) for row in rows for p in row])
    image.save(out / f'factoria_roof{name}.png')


# Keep loose roof textures independent from the assembled tent.
tile('', [
    '5554566666654555',
    '5552455555542555',
    '5542355555532455',
    '4442244554422444',
    '3442134444312443',
    '3442133443312443',
    '3442234444322443',
    '3442354444532443',
    '4442455555542444',
    '5552455665542555',
    '3331233333321333',
    '566bb666666bb665',
    '455IM555555MI554',
    'CCCIIccccccIICCC',
    'RRRiiRRRRRRiiRRR',
    '2220022222200222',
])
tile('_folds', [
    '5555555555555555',
    '5555555555555555',
    '6655555555666666',
    '5555555555555555',
    '4444444444444444',
    '3333333333333333',
    '5555566666555555',
    '5555555555555555',
    '5555444444455555',
    '4555555555555554',
    '5566666555555555',
    '5555555555555555',
    '4444444444444444',
    '3333333333333333',
    '6665555555555666',
    '5555555555555555',
])

# A single 48 x 48 flysheet. Each corner has a raised, bound seam along the
# diagonal. The hem and four pleats in each bay run into the central rosette.
def mirror(rows):
    return [row + row[::-1] for row in rows]


def quarter(rows):
    quadrant = mirror(rows)
    return quadrant + quadrant[::-1]


def hip(rows):
    # Triangular stave from the west eave to the ridge, reflected to the north.
    assert all(len(row) == n + 1 for n, row in enumerate(rows))
    return [''.join(rows[max(z, x)][min(z, x)] for x in range(16)) for z in range(16)]


tile('_hip', hip([
    'r',
    'RC',
    'RCR',
    'CcRC',
    'Rc3RC',
    'RC53RC',
    'RC663RC',
    'CC5663RC',
    'Rc45663RC',
    'RC355663RC',
    'RC4355663RC',
    'Cc54355663RC',
    'Rc654355663RC',
    'RC6654355663RC',
    'RC56554355663RC',
    'CC556554355663RC',
]))
tile('_slope', mirror([
    'RRRCCRRR',
    'CCCCcccc',
    '55566543',
    '55566543',
    '65565543',
    '66556543',
    '56556543',
    '55655643',
    '55655643',
    '65565543',
    '66565543',
    '56556543',
    '55656543',
    '55656543',
    '35565643',
    '63565643',
]))
tile('_top', quarter([
    'CR356643',
    'RCR35643',
    '3RCR3543',
    '53RCR343',
    '653RCR33',
    '6653RrRC',
    '44443Rtt',
    '33333CtG',
]))

# Two elevations in one texture. The top strip crosses both sides of each
# corner, the lower one carries a turquoise tab above the middle of each bay.
tile('_formed', [
    'CCCccCCCCCCccCCC',
    'RRC66CRRRRC66CRR',
    'RRRCCRRRRRRCCRRR',
    'rrrrrrrrrrrrrrrr',
    'IMMeeeeedeeeeeee',
    'IJMdddbdddddbddd',
    'iIibbbabbbbbbbbb',
    '3333333333333333',
    '3333333333333333',
    'CCCccCCCCCCccCCC',
    'RRCttttttttttCRR',
    'RRRtAAAGGAAAtRRR',
    'rrrtTTGTTGTTtrrr',
    'eeetTTTGGTTTteee',
    'dddtTTTTTTTTtddd',
    'bbbbttttttttbbbb',
])

# Oak perimeter, plain linen soffit and a single pair of crossed braces.
tile('_eave', hip([
    'a', 'bd', 'bde', 'bdeb', 'bdeb2', 'bdeb23', 'bdeb234', 'bdeb2344',
    'bdeb23445', 'bdeb234455', 'bdeb2344555', 'bdeb23445555',
    'bdeb234455555', 'bdeb2344555555', 'bdeb23445555555', 'bdeb234455555555',
]))
tile('_beam', mirror([
    'bbbbbbbb', 'dddbdddd', 'eeeeeeee', 'bbbbbbbb', '22222abd', '33333abe',
    '44444abe', '44444abd', '55555abd', '55555abd', '55555abe', '55555abe',
    '55555abd', '55555abd', '55555abd', '55555abe',
]))
tile('_lining', quarter([
    '55555abe', '55555abd', '55555abd', '55555abe',
    '5555iIII', 'aaaaIMJM', 'bbbbIJtt', 'edeeIMtG',
]))


def model(role, canvas, underside, steps):
    """Build horizontal slices. The exposed lip samples the same texel as its top."""
    textures = {'canopy': canvas, 'under': underside, 'particle': 'formed'}
    if role != 'formed':
        textures['band'] = 'formed'
    elements = []
    def write(suffix, header, elements):
        path = out.parents[1] / 'models/block' / f'factoria_roof_{suffix}.json'
        path.write_text(json.dumps(header, indent=2)[:-2] + ',\n  "elements": [\n' +
                        ',\n'.join(elements) + '\n  ]\n}\n')

    for y, h, x, z, end in steps:
        faces = {}

        def face(side, surface, *uv):
            faces[side] = {'uv': uv, 'texture': '#' + surface}

        face('up', 'canopy', x, z, end, end)
        if not y:
            # Minecraft maps the underside from south to north.
            face('down', 'under', x, end, end, z)
        if not y and role != 'formed':
            v = 9 if role == 'edge' else 0
            face('north', 'band', end, v, x, v+h)
            if role == 'corner':
                face('west', 'band', z, v, end, v+h)
        else:
            face('north', 'canopy', end, z, x, z+h)
        # The corner and crown canvas are symmetric about both hip seams.
        # Only the back and side faces buried in neighbouring bays use fillers.
        if role == 'edge' or not y:
            face('south', 'under', x, 0, end, h)
        else:
            face('south', 'canopy', x, end-h, end, end)
        if role == 'edge':
            face('west', 'under', z, 0, end, h)
            face('east', 'under', z, 0, end, h)
        elif not y:
            face('east', 'under', z, 0, end, h)
            if role == 'formed':
                face('west', 'under', z, 0, end, h)
        else:
            face('west', 'canopy', z, x, end, x+h)
            face('east', 'canopy', end, end-h, z, end)
        parts = [f'        "{side}": {json.dumps(value)}' for side, value in faces.items()]
        elements.append('    {\n      "from": %s, "to": %s,\n      "faces": {\n%s\n      }\n    }'
                        % ([x, y, z], [end, y+h, end], ',\n'.join(parts)))
    header = {'parent': 'minecraft:block/block',
              'textures': {k: 'frontier:block/factoria_roof_' + v for k, v in textures.items()}}
    write(role, header, elements)
    # The deposited layer above this tile remains a real snow block. Bridge only
    # the space from the wooden eave to its underside, preserving the original trim.
    height = steps[0][1]
    snow = {
        'from': [0, height, 0], 'to': [16, 16, 16],
        'faces': {side: {'texture': '#snow', 'uv': [0, 0, 16, 16 if side == 'up' else 16-height]}
                  for side in ('up','north','east','south','west')}
    }
    header['textures']['snow'] = 'minecraft:block/snow'
    base = json.loads(elements[0])
    del base['faces']['up']
    write(role + '_snow', header, ['    ' + json.dumps(box, indent=2).replace('\n', '\n    ')
                                   for box in (base, snow)])


# Step locations measured in texels inward from the 48-wide perimeter.
pitch = [(0, 7, 0)] + [(7+i, 1, n) for i, n in enumerate((2, 4, 6, 9, 12, 15))]
model('edge', 'slope', 'beam', [(y, h, 0, n, 16) for y, h, n in pitch])
model('corner', 'hip', 'eave', [(y, h, n, n, 16) for y, h, n in pitch])
model('formed', 'top', 'lining', [(0, 13, 0, 0, 16), (13, 1, 2, 2, 14),
                                  (14, 1, 5, 5, 11), (15, 1, 7, 7, 9)])
