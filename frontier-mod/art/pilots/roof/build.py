"""Repaint only the 16 px Frontier roof tiles. Run with Python 3 and Pillow."""
from pathlib import Path
from PIL import Image

out = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier/textures/block'
swatch = {
    # Hemp warp, shaded pleats and light weft
    '0': '977045', '1': 'b18854', '2': 'bf995f', '3': 'cca971',
    '4': 'd5b77f', '5': 'dfc58e', '6': 'e8d39f', '7': 'f2e2b8',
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


# The stored canvas is folded under two short straps. The extended skirt has
# a continuous woven band on all four elevations, with one eyelet per span.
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
tile('_formed', [
    '6666555555556666',
    '5555554444555555',
    '4555554455555554',
    '4455555555555544',
    '3445555665555443',
    '3445555555555443',
    '3445555555555443',
    '3445555555555443',
    '4455555555555544',
    '5555555555555555',
    '4444444444444444',
    'CccCCCCCCCCCCccC',
    'RRRccRRIIRRccRRR',
    'rrrrrrIJMIrrrrrr',
    '5555554ii4555555',
    '2222221001222222',
])
# Both horizontal fabrics repeat seamlessly left to right. Avoid square borders
# because the game uses the same block for the centre, sides and corners.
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
tile('_top', [
    '5555555555555555',
    '5555555444455555',
    '5555555555555555',
    '5566665555555555',
    '5555555555566655',
    '5555555555555555',
    '4444444444444444',
    '3343334333433343',
    '6776677667766776',
    '5555555555555555',
    '5555555555555555',
    '5555555666555555',
    '5555555555555555',
    '5555555555555555',
    '5544455555555555',
    '5555555555555555',
])
tile('_lining', [
    '5555555555555555',
    '5555555555444555',
    '4455555555555554',
    '4455555555555554',
    '4444444444444444',
    '3333333333333333',
    '2222221II1222222',
    'eeedeeIMJIeeedee',
    'ddddddIIMIdddddd',
    'bbdbbbaiiabbddbb',
    '3333333333333333',
    '4444444444444444',
    '5555555555555555',
    '5555444555555555',
    '5555555555555555',
    '5555555555555555',
])
