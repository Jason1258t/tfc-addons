"""Frame elevations. Run with Python 3 and Pillow."""
from pathlib import Path
from PIL import Image

OUT = Path(__file__).resolve().parents[3] / 'src/main/resources/assets/frontier/textures/block'
PALETTE = {
    '.': '433326', 's': '715831', 'o': '967441', 'w': 'ad8d56', 'W': 'c29d62',
    '#': '49494b', 'i': '707070', 'I': '969696',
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
FASTENED = """
wwoowWWwwwwWwoow
iiiii#oooo#iiiii
i#i##ssssss##i#i
##i#.oWwwWo.#i##
owos.WwsowW.sowo
owosWw.sso.Wsowo
owoww.ooow.wwoow
woow.oooooo.woww
woossssssssssoWo
wwosowoooowosoww
owosoowwoooosoow
owosoooowwwosoow
owossssssssssoWo
iii#wWWwwwWw#iii
i#i#wwooowww#i#i
###owwoooowwo###
"""


def paint(name, chart):
    rows = chart.split()
    assert len(rows) == 16 and all(len(row) == 16 for row in rows), name
    image = Image.new('RGB', (16, 16))
    image.putdata([tuple(bytes.fromhex(PALETTE[pixel])) for row in rows for pixel in row])
    image.save(OUT / f'factoria_frame_{name}.png')


if __name__ == '__main__':
    paint('side', LOOSE)
    paint('formed', FASTENED)
