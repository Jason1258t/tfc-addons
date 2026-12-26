"""Original 1:1 garments for the two market traders on VillagerModel UVs."""

_DYES = {
    # Flax, oak and the brass purse catch.
    "p": "BF995F", "P": "DFC58E", "L": "F2E2B8",
    "a": "433326", "b": "715831", "c": "967441", "d": "AD8D56",
    "G": "E3B95D",
    # Faded blue-green canvas.
    "t": "203E3D", "s": "285754", "u": "326F6B", "v": "378B84", "w": "62B9AA",
    # Claret wool, madder silk and a dark fur lining.
    "n": "44202C", "r": "652B38", "R": "863949", "h": "994D36", "H": "BD6545",
    "f": "302527", "F": "513B37", "B": "765347",
}
_INK = {k: (*bytes.fromhex(color), 255) for k, color in _DYES.items()}
_INK["."] = (0, 0, 0, 0)


def _patch(image, x, y, width, height, rows):
    assert len(rows) == height
    for dy, line in enumerate(rows):
        line = line.replace(" ", "")
        assert len(line) == width, (x, y + dy, line)
        for dx, color in enumerate(line):
            image.putpixel((x + dx, y + dy), _INK[color])


def dress(image, role):
    """Apply the hat, coat and sleeves to an RGBA base in place."""
    if image.size != (64, 64) or image.mode != 'RGBA':
        raise ValueError('Expected a 64 by 64 RGBA villager')
    if role == 'trader_supplier':
        # Tied headcloth with a folded light band, knot and ends at the back.
        crown = [
            'uuvvvvuu',
            'uvvvuvvu',
            'uvvuuuvv',
            'uvuuuvvv',
            'vuuuvvvu',
            'uuvvvvuu',
            'uvvvuuuv',
            'vvvvuuuv',
        ]
        # Around the head: right, face, left, nape.
        cap = [
            'uuuvvvvu vvvvuuuv vvvuuvvu uuvvvvuu',
            'uuuuuuuu uuvvvvuu uuuuuuuu uuuuuvuu',
            'sssppPPP PPLLLLPP PPPppsss ssuvwuss',
            'PPPPpsss ssssssss ssspPPPP PPsvwsPP',
            'sss..... ........ .....sss sssuuvss',
            'ss...... ........ ......ss ..suuv..',
            '........ ........ ........ ..vu.u..',
            '........ ........ ........ ..u..s..',
            '........ ........ ........ ........',
            '........ ........ ........ ........',
        ]
        # The sling crosses from shoulder to opposite hip. The square parcel
        # and its crossed straps sit below the folded hands.
        shoulder, lining = 'uPLuvvvu', 'tttssstt'
        coat = [
            'uvvvvu uPLtstvv uvvvvu vvvstLPu',
            'uuvvvu uvLPtuvu uvvvuu uvvuPLuv',
            'suuuvu uvLPvuvu uvuuss uuvuPLuu',
            'ssuuuu svvLPuvs uuusss uuvPLuvu',
            'sssuus svvLPuvs suusss uuuPLuvu',
            'sttsss suuvLPus ssstts suuPLuus',
            'sttsss suuvLPus ssstts suPLuuus',
            'sstsss suuvLPus ssstss suPLvuus',
            'sssuus suuvvLPs suusss sPLuvuuv',
            'sssuus suuvvLPs suusss sPLuvuuv',
            'sssuuu suuaaaaa auusss pPuuuuus',
            'sssssu suuacPdc asssss auuuuuus',
            'sssssu suuPPPPP Psssss suuuuuus',
            'sssuuv suuabPcb auusss suuvvuus',
            'sssuuv suuaaaaa auusss suuvvuus',
            'ssuuvv uvvuuvvu vvuuss suvuuvus',
            'uuuvvv uvvuuvvu vvvuuu uuvuuvuu',
            'pppPPP PPPPPPPP PPPppp pppPPPpp',
            'ssssss ssuussus ssssss ssuussus',
            'tttttt tttttttt tttttt tttttttt',
        ]
        sleeve_top, cuff = 'uvvu', 'aPPa'
        sleeves = [
            'uvvu uvvu uvvu uvvu',
            'uuvu uvvu uvuu uuvu',
            'suus svvu suus suus',
            'suss suvu ssus ssss',
            'ssss suuu ssss ssss',
            'tttt tttt tttt tttt',
            'pPPp PLLP pPPp pPPp',
            'bppb bppb bppb bppb',
        ]
    elif role == 'trader_broker':
        # A low fur cap with an upright clasp, leaving the eyebrows uncovered.
        crown = [
            'nrrrrrrn',
            'rrrRRrrr',
            'rrRRRRrr',
            'rRRRRRRr',
            'rRRRRRRr',
            'rrRRRRrr',
            'rrrRRrrr',
            'nrrrrrrn',
        ]
        cap = [
            'nrrrrrrn nrrhHrrn nrrrrrrn nrrrrrrn',
            'nrrrnrrn nrrGGrrn nrrnrrrn nrnrrnrn',
            'FFBFFFBF FBFGGFBF FBFFFBFF FFFBBFFF',
            'ffFffFff ffFffFff ffFffFff ffFffFff',
            '........ ........ ........ ........',
            '........ ........ ........ ........',
            '........ ........ ........ ........',
            '........ ........ ........ ........',
            '........ ........ ........ ........',
            '........ ........ ........ ........',
        ]
        # A lined split coat. The brass buckle is offset from the purse flap.
        shoulder, lining = 'rRFFFFRr', 'ffnnnnff'
        coat = [
            'rRRRRr FBFPpFBF rRRRRr rrFFFFrr',
            'rRRRRr rFBPPBFr rRRRRr rRrFFrRr',
            'rrRRRr RrFppFrR rRRRrr rRRrrRRr',
            'nrRRrr RRHffHRR rrRRrn rRRrrRRr',
            'nrrRrn rRHffHRr nrRrrn rRRnrRRr',
            'nnrrrn rRHffHRr nrrrnn rrRnrRrr',
            'nnrrrn rRhffhRr nrrrnn rrRnrRrr',
            'nnrrrn rRhffhRr nrrrnn rrRnrRrr',
            'nnrrrn rRhffhRr nrrrnn rrRnrRrr',
            'aaaaaa aaaGGGaa aaaaaa aaaaaaaa',
            'bbbbbb bbbGbGbb bbbbbb bbbbbbbb',
            'aaaaaa aaaGGGaa aaaaaa aaaaaaaa',
            'nnrrab dddaahRr nrrrnn rrrnrRrr',
            'nrrrab bGbahhRr nrRrrn rrRnrRRr',
            'nrrrab bbbahhRR rrRrrn rrRnrRRr',
            'nrRrna aaaHffHR rrRRrn rRRnrRRr',
            'rrRRrr rRHrnrHR rrRRrr rRRnrRRr',
            'rrRRrr RRHrrrHR rrRRrr rRRnrRRr',
            'hhHHhh HHhrrrhH hhHHhh hhHhhHhh',
            'nrrrrn rrnnnnrr nrrrrn nrrnnrrn',
        ]
        sleeve_top, cuff = 'rRRr', 'fBBf'
        sleeves = [
            'rRRr RRRR rRRr rRRr',
            'rRRr RRrR rRRr rrRr',
            'rrRr rRrr rRrr rrrr',
            'nrrr rRRr rrrn nrrn',
            'nrnr rrrr rnrn nrrn',
            'hhHh hHHh hHhh hhhh',
            'FBFF FBBF FFBF FFBF',
            'ffFf fFFf fFff ffff',
        ]
    else:
        raise ValueError(f'Unsupported merchant role: {role}')

    # Top and bottom faces occupy only the central part of each UV net.
    _patch(image, 40, 0, 8, 8, crown)
    _patch(image, 48, 0, 8, 8, ['........'] * 8)
    _patch(image, 32, 8, 32, 10, cap)
    _patch(image, 6, 38, 16, 6, [shoulder + lining] * 6)
    _patch(image, 0, 44, 28, 20, coat)
    _patch(image, 48, 22, 8, 4, [sleeve_top + cuff] * 4)
    _patch(image, 44, 26, 16, 8, sleeves)
