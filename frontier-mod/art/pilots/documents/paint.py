"""Four unregistered 16×16 sprites. Run with Python 3 and Pillow."""

from pathlib import Path
from PIL import Image

OUT = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier/textures/item'
PALETTE = {
    # Hide, iron, paper, ribbon and sealing wax
    'X': '433326', 's': '715831', 'o': '967441',
    '#': '49494B', '-': '707070', '+': '969696', 'i': 'C1C1BF',
    'p': 'BF995F', 'P': 'DFC58E', 'L': 'F2E2B8',
    'T': '285754', 't': '378B84', 'A': '62B9AA',
    'r': '682E28', 'R': '994D36', 'C': 'C75E43',
    # Indigo ground and chalk
    'D': '263D54', 'b': '31587B', 'B': '42729C', 'h': '6E9AB6', 'W': 'F7F1DC',
}

CHARTS = {
    'building_blueprint': """
................
................
.DDDDDDDDDDDDDD.
.DhhhhhhhhhhhhD.
.DhBBBBWWBBBBbD.
.DhBBBWBBWBBBbD.
.DhBBWBBBBWBBbD.
.DhBWWWWWWWWBbD.
.DhBBWBBBBWBBbD.
.DhBBWBBBBWBBbD.
.DhBBWBWWBWBBbD.
.DhBBWBWWBWBBbD.
.DbbbbbbbbbbbbD.
.DDDDDDDDDDDDDD.
................
................
""",
    'room_key': """
................
.........####...
........#ii++#..
.......#i+##+-#.
.......#+#..#-#.
.......#+#..#-#.
.......#+-##+##.
......#i##--#s..
.....#i-#.##.X..
....#i-#...XTTX.
...#i-#+#.XAPtX.
..#i-##+#.XAtTX.
.#+-#+##..XttTX.
.#-#+-#....XXX..
..#.##..........
................
""",
    'courier_route': """
................
....XX......XX..
..XXLpXX..XXLpX.
.XtTLPPLXXLLLpX.
.XATLLLPPLrrLpX.
.XATLLLPLLRCLpX.
.XATLLLPLssLLpX.
.XtTLLsssLLPLpX.
.XtTLLsPPLLPLpX.
.XtTrrsPLLLPLpX.
.XtTRCLPLLLPLpX.
.XtTPPpPPPPPPpX.
.XToXXopppXXpoX.
..XX..XXoX..XX..
........X.......
................
""",
    'schematic_order': """
................
..........XXXX..
........XXLPPpX.
......XXLLLPpoX.
....XXLLLPPppX..
...XLLLrrPpppX..
..XLLLrCrrppX...
.XLLLrCCCRrX....
.XPPprCRRRrX....
.XppporRRrXX....
.XpXXpXrrCRr....
.XPLoXrCrRRr....
..XXX.rRr.rr....
......rr........
................
................
""",
}


def paint(name, chart):
    rows = chart.split()
    assert len(rows) == 16 and all(len(row) == 16 for row in rows), name
    palette = {key: (*bytes.fromhex(color), 255) for key, color in PALETTE.items()}
    palette['.'] = (0, 0, 0, 0)
    sprite = Image.new('RGBA', (16, 16))
    sprite.putdata([palette[key] for row in rows for key in row])
    sprite.save(OUT / f'{name}.png')


if __name__ == '__main__':
    for name, chart in CHARTS.items():
        paint(name, chart)
