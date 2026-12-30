"""Reserve work clothes on the shared VillagerModel atlas. No preset export."""
from base import base
import guests
import merchants

# Short colour keys for the hand-painted rows below.
_SWATCH = {
    '0': '433326', '1': '715831', '2': '967441', '3': 'ad8d56', '4': 'c29d62',
    'p': 'bf995f', 'P': 'dfc58e', 'L': 'f2e2b8', 'W': 'fbf0d7',
    'a': '8f592c', 'b': 'c38738', 'c': 'e4b557', 'd': 'f2d284',
    'g': '34412d', 'm': '55653e', 'v': '798751', 'V': '9eaa67',
    'i': '343539', 'I': '49494b', 'M': '707070', 'J': '969696', 'j': 'c0bfba',
    's': '243747', 'u': '325570', 'U': '497998', 'X': '7da6ba',
    't': '285754', 'T': '378b84', 'x': '62b9aa',
    'n': '542b23', 'r': '763a2b', 'R': '994d36', 'h': 'b86342', 'H': 'd28559',
}
_INK = {k: (*bytes.fromhex(v), 255) for k, v in _SWATCH.items()}
_INK['.'] = (0, 0, 0, 0)

# Only dye the cap, jacket and sleeves. Preserve the face, crossed hands,
# boots and underlying shirt even when a colour also occurs on those layers.
_HAT = ((40, 0, 8, 8), (32, 8, 32, 10))
_CLOTH = ((6, 38, 16, 6), (0, 44, 28, 20), (48, 22, 8, 4), (44, 26, 16, 8))


def _dye(img, islands, sources, target):
    palette = dict(zip(((*bytes.fromhex(code), 255) for code in sources.split()),
                       (_INK[ch] for ch in target), strict=True))
    for x, y, w, h in islands:
        for xx in range(x, x+w):
            for yy in range(y, y+h):
                colour = img.getpixel((xx, yy))
                if colour in palette:
                    img.putpixel((xx, yy), palette[colour])


def _paint(img, x, y, *lines):
    for row, line in enumerate(lines):
        for col, key in enumerate(line.replace(' ', '')):
            img.putpixel((x+col, y+row), _INK[key])


def _farm(img):
    sage = '38473e 536758 758970 9fa989'
    _dye(img, _HAT, sage, 'a2cd')
    _dye(img, _CLOTH, sage, 'gmvV')
    # A straw band over a moss smock. The collar continues around the nape.
    _paint(img, 32, 8,
           'bcccdccb cdccdcdc bccdcbcc bcccdccb',
           'bbcbcbcb cbcbcbcb bcbcbcbb bbcbcbcb',
           'mmmmmmmm mmmmmmmm mmmmmmmm mmmmmmmm',
           'aaababaa baabaaba aababaaa aaababaa')
    _paint(img, 0, 44,
           'bcccdd cdbmmbdc ddcccb cddccddc',
           'ccbcdd cccbbccc ddcbcc ccbccbcc',
           'bbabcb bcdccdcb bcbabb bbcbccbb',
           'ammama abbbcbba amamma amammama')
    _paint(img, 6, 48, 'mvmabbmv', 'mvvmamvv')
    _paint(img, 6, 54,
           'vVVvggvv', 'vVVvggvv', 'vVVvggvv', 'vVvvggvv',
           'vVvvggvv', 'vVvvggvv', 'mvvvggvm', 'mvvvggvm',
           'pPPpmmpp', 'gggggggg')
    _paint(img, 44, 26,
           'bbcc cddc ccbb bccb', 'abbb bccb bbba babb',
           'mvvv vvvv vvmm mvvv', 'mmvv vvvm vmmm mmvv')


def _cheese(img):
    wine = '44202c 652b38 863949 994d36 bd6545 302527 513b37 765347'
    _dye(img, _CLOTH, wine, 'suUuUsus')
    _dye(img, _HAT, wine, 'pPLPLppP')
    # Clean linen cap, apron bib and a wide skirt. Two dark cuff rows.
    _paint(img, 32, 8,
           'PLLLLLLP LWWWWWWL PLLLLLLP PLLLLLLP',
           'PPPLLLPP LLLLLLLL PPLLLPPP PPLLLLPP',
           'pppppppp pppppppp pppppppp pppppppp',
           '........ ........ ........ ........')
    _paint(img, 6, 44,
           'uLussuLu', 'ULussuLU', 'ULPssPLU', 'UPLLLLPU',
           'uPLWWLPu', 'uPLWWLPu', 'uPLWWLPu', 'uPLWWLPu',
           'uPLLLLPu')
    _paint(img, 0, 53,
           'PPPPPP LLLLLLLL PPPPPP PPPLLPPP',
           'pppppp PWWWWWWP pppppp ppPppPpp',
           'ssuuup PLWWWWLP puuuss suLPPLus',
           'usuuuP PLWWWWLP Puuusu uLPssPLu',
           'usuuuP PLWWWWLP Puuusu uPussuPu',
           'usuUUP PWWLLWWP PUUusu uUussuUu',
           'usuUUP PWWLLWWP PUUusu uUussuUu',
           'usuUUP PLWLLWLP PUUusu uUussuUu',
           'usuUUp pPLLLLPp pUUusu uUussuUu')
    _paint(img, 44, 31, 'PPPP LLLL PPPP PPPP', 'IIII MMMM IIII IIII', 'iiii IIII iiii iiii')
    _paint(img, 52, 22, *(['IIII'] * 4))


def _post(img):
    canvas = '203e3d 285754 326f6b 378b84 62b9aa'
    _dye(img, _HAT, canvas, 'ssuUX')
    _dye(img, _CLOTH, canvas, '01123')
    # A wide navy dispatch bag with a letter clipped to the flap. Its strap
    # crosses the folded hands and meets the bag below them on the left hip.
    _paint(img, 6, 44,
           '2us01232', '2Uus1232', '22Uus232', '22Uus232', '222Uus32',
           '122Uus21', '1122Uus1', '1122Uus1', '11222Uus')
    _paint(img, 6, 53,
           '12ssssss uu', '12UUXUUU Us', '12ULWWLU Us', '12ULttLU Us',
           '12ULWRLU Us', '12ussssu ss', '22uUUUUu us', '22ssssss ss')
    _paint(img, 20, 44,
           '22211uU2', '2222uU22', '2222uU22', '222uU222', '222uU222',
           '22uU2222', '22uU2222', '2uU22222', '2uU22222', 'uU222222')
    _paint(img, 44, 32, 'uUUu UXXU uUUu uUUu', 'ssss ssss ssss ssss')


def _build(img):
    _dye(img, _HAT + _CLOTH, '784026 a65c29 c68233 e4a948', 'nrRh')
    # Short brick cap instead of the traveller's hood.
    _paint(img, 32, 8,
           'RRRhhRRR hhhhRRRh RRRhhRRR RRhhRRRR',
           'rRRRRRRr rRRRRRRr rRRRRRRr rRRRRRRr',
           '00111100 011MM110 00111100 00111100',
           '........ ...II... ........ ........',
           *(['.'*32] * 6))
    # Utility belt with a steel square, carried on the outside of the coat.
    _paint(img, 0, 44,
           'rrRRRr Rr0PP0rR rRRRrr rrRRRRrr',
           'rRRRRR Rh0pp0hR RRRRRr rRRhhRRr',
           'rRRRRr RRr00rRR rRRRRr rRRhhRRr',
           'rrRRRr RRrnnrRR rRRRrr rrRhhRrr',
           'rrrRRr rrRnnRrr rRRrrr rrRhhRrr',
           'nrrrrn rrRnnRrr nrrrrn rrrRRrrr',
           'nrrrrn rrRnnRrr nrrrrn rrrRRrrr',
           'nrrrrn rrrnnrrr nrrrrn rrrRRrrr',
           '000000 00000000 000000 00000000',
           '112211 111MM111 112211 11122111',
           '122221 1j1II121 122221 11222211',
           '000000 0jI00000 000000 00000000',
           'rrr000 RjIrrrRR RRRrrr rrRrrRrr',
           'rrr122 RjIrrrRR RRRrrr rrRrrRrr',
           'rrr121 RjjjjjjR RRRrrr rrRrrRrr',
           'rrr000 RIIIIIIH hhRRrr rrRrrRrr',
           'rrRRhh hhhrrhhh hhRRrr rrRrrRrr',
           'rrRRhh hhRrrRhh hhRRrr rrRrrRrr',
           'nrrrrr rrrnnrrr rrrrrn rrrnnrrr',
           '000000 00000000 000000 00000000')


def _cook(img):
    # Tied kerchief, linen sleeves, fire-darkened bib and checked hip towel.
    _paint(img, 40, 0,
           'pPLLLLPp', 'PLLWWLLP', 'PLWLLWLP', 'PLLLLLLP',
           'pPLLLLPP', 'pPPLLLPp', 'ppPPLPpp', 'pppppppp')
    _paint(img, 32, 8,
           'pPLLLLPP PLLWLLLP PPLLLLPp pPPLLLPp',
           'pPppPPPL LLLLLLLL LPPPppPp ppPLLPPp',
           'rRRRrrRR RRhhRRRR RRrrRRRr rrRRRRrr',
           'nrrrrrrn rrrrrrrr nrrrrrrn rrRnnRrr',
           '........ ........ ........ ..rRnr..',
           '........ ........ ........ ..rn.Rr.')
    _paint(img, 6, 38, *['rLLPPLLr rLLPPLLr'] * 6)
    _paint(img, 0, 44,
           'rrrRRr rRrLLrRr rRRrrr rRRRRRRr',
           'rrrRrr rRRrrRRr rrRrrr rrRrrRrr',
           'rrrrrr rPrnnrPr rrrrrr rrrrRrrr',
           'rrrRrr rPLLLLPr rrRrrr rrrRRrrr',
           'rrRrrr rPIIIIPr rrrRrr rrRrrRrr',
           'rrRrrr rPIiiIPr rrrRrr rRrrrrRr',
           'rRrrrr rPIiiIPr rrrrRr RrrrrrrR',
           'rrrrrr rPIIIIPR rrrrrr RrrrrrrR',
           'nrrrrr rPIIIIPR rrrrrn rrrrrrrr',
           'pppppp pppppppp pppppp pppppppp',
           'PPPPPP PLLLLLLP PPPPPP PPLPPLPP',
           'rLLLPI IIIIIIII Irrrrr rLPssPLr',
           'rLhhPI IIIiiIiI IrrRrr rPssssPr',
           'rLhhPI IIIiiIiI IrrRrr rPssssPr',
           'rLLLPI IIIiiIiI IRRrrr rPssssPr',
           'rPrrpI IIIiiIiI IRRrrr rPssssPr',
           'rPLLpI IIIiiIiI Irrrrr rPssssPr',
           'rPPppI IIIiiIiI Irrrrr rPssssPr',
           'nrrrrr iiiiiiii rrrrrn rrssssrr',
           'nrrrrr rrrrrrrr rrrrrn rrrrrrrr')
    # Wrap the towel around the corner so it shows below the hands.
    _paint(img, 6, 55, 'LLII', 'hhLL', 'hhLL', 'LLhh', 'LLhh', 'hhLL', 'hhLL')
    _paint(img, 48, 22, *['PLLP'] * 4)
    _paint(img, 44, 26,
           'pPLL LLLP LLPp pPLp', 'PPLL LWWL LLPP pPLP',
           'PLLL LWLL LLPP PLLP', 'PLLL LLLL LLLP PLLP',
           'PPPL LLLP LPPP PPPP', 'ppPP PPPP PPpp pppp',
           'rRRr RRRR rRRr rRRr', 'nrrn rrrr nrrn nrrn')


_PATTERNS = {
    'worker_cook': ('guest_job_seeker', guests, _cook),
    'worker_farmer': ('guest_job_seeker', guests, _farm),
    'worker_cheesemaker': ('trader_broker', merchants, _cheese),
    'worker_courier': ('trader_supplier', merchants, _post),
    'worker_builder': ('guest_traveler', guests, _build),
}


def make(role):
    face, outfit, finish = _PATTERNS[role]
    img = base(face)
    outfit.dress(img, face)
    finish(img)
    return img
