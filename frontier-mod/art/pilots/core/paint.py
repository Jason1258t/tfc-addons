"""Editable pixel charts for the counting cabinet. Run with Python 3 and Pillow."""
from pathlib import Path
from PIL import Image

OUT = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier/textures/block'
PALETTE = {
    '.': '433326', 's': '715831', 'o': '967441', 'w': 'ad8d56', 'W': 'c29d62',
    '#': '49494b', 'i': '707070', 'I': '969696',
    'p': 'bf995f', 'P': 'dfc58e', 'L': 'f2e2b8',
    'r': '994d36', 't': '285754', 'a': '378b84', 'A': '62b9aa',
}

# Shared upper and lower rails. The paper has a clip at the top and the
# horizontal strap continues at the same height on all four vertical faces.
HEAD = """
iii#ssssssss#iii
i#i#WWWwwWWW#i#i
##i#oooiiooo#i##
ws....#II#....ow
"""
FOOT = """
##i#........#i##
i#i#owwwoowo#i#i
iii#ssssssss#iii
"""
SHUT = """
wo.oPPPPPPPPssow
wo.wLLsssLLLosow
oo.wLLLLLLrLosoo
so.sPPPPPrrossow
i#####iiii#####i
#i####I##I####i#
......iiii......
wo.owos..owwosow
wo.swos..owoosow
"""
OPEN = """
wo.pPPLLLLPPp.ow
wo.PLppppppLP.ow
oo.PLssssLLLP.oo
so.PLLLLLLLLP.oo
AAAPLssLssLLPAAA
aaaPLLLLLLLLPaaa
tttPLssLLaAtPttt
wo.pPLLLLattp.ow
wo.spppppataosow
"""
SIDE = """
iii#ssssssss#iii
i#i#WWWwwWWW#i#i
##i#oooooooo#i##
ws............ow
wo.owwsowoswwsow
wo.swwsowoswosow
oo.so######wosoo
so.ooIiiiiIwosoo
i####i####i####i
#i###i####i###i#
.....######.....
wo.owosowosowsow
wo.swosowwswosow
##i#........#i##
i#i#owwwoowo#i#i
iii#ssssssss#iii
"""
SIDE_OPEN = SIDE.replace('i####i####i####i', 'AAAAAi####iAAAAA').replace(
    '#i###i####i###i#', 'aaaaai####iaaaaa').replace('.....######.....', 'ttttt######ttttt')
LID = """
iii#ssssssss#iii
i#i#WWWwwWWW#i#i
##i#oooooooo#i##
wo............ow
wo.owwWWwwwWwsow
wo.wwwwwoooowsow
oo.ooowwwwwowoow
wo.sssssssssssow
wo.wWWwwwwwWWoow
wo.wwwwwoowwwoow
wo.ooowwwoooooow
wo.sssssssssssow
wo.wwwwwwwwwwsow
##i#........#i##
i#i#owwwoowo#i#i
iii#ssssssss#iii
"""


def paint(name, chart):
    rows = chart.split()
    assert len(rows) == 16 and all(len(row) == 16 for row in rows), name
    image = Image.new('RGB', (16, 16))
    image.putdata([tuple(bytes.fromhex(PALETTE[pixel])) for row in rows for pixel in row])
    image.save(OUT / f'factoria_core_{name}.png')


if __name__ == '__main__':
    paint('front', HEAD + SHUT + FOOT)
    paint('front_formed', HEAD + OPEN + FOOT)
    paint('side', SIDE)
    paint('side_formed', SIDE_OPEN)
    paint('top', LID)
