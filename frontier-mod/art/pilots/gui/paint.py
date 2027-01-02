"""Frame for FactoriaCoreScreen. Run with Python 3 and Pillow from any directory."""
from pathlib import Path
from PIL import Image

OUT = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier/textures/gui/factoria_core.png'
INK = {
    '.': '433326', 's': '715831', 'o': '967441', 'w': 'ad8d56', 'W': 'c29d62',
    '#': '49494b', 'i': '707070', 'I': '969696',
    'p': 'bf995f', 'P': 'dfc58e', 'L': 'f2e2b8', ' ': 'fbf0d7',
    't': '285754', 'a': '378b84', 'A': '62b9aa',
}
PAL = {key: tuple(bytes.fromhex(value)) for key, value in INK.items()}
im = Image.new('RGB', (176, 190), PAL['.'])


def box(x, y, w, h, key):
    im.paste(PAL[key], (x, y, x + w, y + h))


def stamp(x, y, rows):
    for j, row in enumerate(rows.strip().splitlines()):
        for i, pixel in enumerate(row):
            if pixel != '_':
                im.putpixel((x + i, y + j), PAL[pixel])


# Oak stiles. Reserve the full y=8..16 title band for white, shadowed text.
box(1, 1, 174, 188, 'W')
box(2, 2, 172, 187, 'o')
box(2, 2, 2, 186, 'w')
box(172, 2, 2, 186, 's')
box(2, 3, 172, 1, 's')
box(4, 4, 168, 15, '.')
box(2, 19, 172, 1, 'W')
box(2, 187, 172, 2, 's')
for x in (2, 172):
    for y, h in ((31, 16), (87, 11), (132, 8), (164, 9)):
        box(x, y, 1, h, 'o')

# Folded ledger sheet. Flat ivory keeps the green state above 4.5:1.
box(4, 20, 168, 102, '.')
box(5, 21, 166, 100, 'p')
box(6, 21, 164, 98, 'P')
box(7, 21, 162, 97, 'L')
box(8, 22, 160, 94, ' ')
stamp(156, 104, """
____________p
___________pP
__________pPP
_________pPPP
________pPPPL
_______pPPPLp
______pPPPLps
_____pPPPLpss
____pPPPLpsso
___pPPPLpssoo
__pPPPLpssooo
_pPPPLpssoooo
ppppppsssoooo
""")

# Turquoise binding at the foot of the sheet and the keeper on the bottom rail.
for y, key in enumerate('Aat', 122):
    box(1, y, 174, 1, key)
for y, key in enumerate('sWwo', 179):
    box(2, y, 172, 1, key)
stamp(81, 178, """
.############.
.#IIIIIIIIII#.
.#ii######ii#.
.#i#AAAAAA#i#.
.#i#Aaaaat#i#.
.#i#Aaaaat#i#.
.#i#tttttt#i#.
.#ii######ii#.
.#iiiiiiiiii#.
.############.
""")

# Real vanilla widgets at (8, 128) and (8, 154) cover the dark recesses.
for y in (128, 154):
    box(5, y - 2, 166, 24, 's')
    box(5, y + 21, 166, 1, 'W')
    box(6, y - 1, 164, 22, '.')

# Wrought iron plates. Rivet lighting always comes from the upper left.
for x in (1, 165):
    for y in (1, 179):
        stamp(x, y, """
##########
#IIIIIIIi#
#Iiiiiiii#
#Ii####ii#
#Ii#Ii#ii#
#Ii#ii#ii#
#Ii####ii#
#Iiiiiiii#
#iiiiiiii#
##########
""")
for x in (15, 154):
    stamp(x, 1, """
#IIIII#
#iiiii#
#######
tAAAAAt
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
tAaaaat
ttttttt
#######
#iiiii#
#######
""")

assert im.crop((22, 8, 154, 17)).getcolors() == [(1188, PAL['.'])]
for y in [28, *range(24, 85, 12)]:
    assert im.crop((10, y, 167, y + 10)).getcolors() == [(1570, PAL[' '])]
for y in (128, 154):
    assert im.crop((8, y, 168, y + 20)).getcolors() == [(3200, PAL['.'])]
im.save(OUT)
