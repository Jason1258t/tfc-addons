"""Six wardrobe studies. No preset or export side effects."""
from base import base
import guests
import merchants

# Existing portrait, garment cut, then the dye ramp for that particular cut.
_STUDIES = {
    'guest_wanderer': ('trader_supplier', 'guest_traveler', {
        '784026': '354638', 'a65c29': '4f6752', 'c68233': '778c6c', 'e4a948': 'a2ad7d',
    }),
    'guest_pilgrim': ('trader_broker', 'guest_traveler', {
        '784026': '422939', 'a65c29': '5b364f', 'c68233': '794866', 'e4a948': 'a46c85',
    }),
    'trader_supplier_caravan': ('trader_supplier', 'trader_supplier', {
        '326f6b': '2c615e', '378b84': '337c73',
    }),
    'trader_broker_caravan': ('trader_broker', 'trader_broker', {
        '44202c': '322029', '652b38': '462834', '863949': '603647',
        '513b37': '772f3b', '765347': '9c414b',
    }),
    'trader_contractor': ('guest_job_seeker', 'trader_broker', {
        '44202c': '343235', '652b38': '49494b', '863949': '636062',
        '994d36': '967441', 'bd6545': 'bf995f', 'e3b95d': '994d36',
    }),
    'trader_schematic': ('guest_traveler', 'trader_supplier', {
        '203e3d': '263d54', '285754': '3e4958', '326f6b': '706351',
        '378b84': '967441', '62b9aa': 'dfc58e',
    }),
}

# Hand charts for the accessories and hemlines.
_PIGMENTS = {
    'd': '433326', 's': '715831', 'o': '967441', 'p': 'bf995f', 'P': 'dfc58e', 'L': 'f2e2b8',
    'g': '354638', 'm': '4f6752', 'v': '778c6c', 'V': 'a2ad7d',
    'j': '422939', 'k': '5b364f', 'l': '794866', 'h': 'a46c85',
    'T': '285754', 't': '337c73', 'A': '62b9aa', 'G': 'e3b95d',
    'n': '462834', 'w': '772f3b', 'W': '9c414b',
    'r': '682e28', 'R': '994d36', 'C': 'c75e43',
    'i': '343235', 'I': '49494b', 'H': '636062',
    'b': '263d54', 'B': '42729c', 'F': 'f7f1dc',
}


def _color(code):
    return (*bytes.fromhex(code), 255)


def _patch(image, x, y, chart):
    rows = chart.strip().splitlines()
    for j, row in enumerate(rows):
        for i, key in enumerate(row.strip().replace(' ', '')):
            if key != '.':
                image.putpixel((x + i, y + j), _color(_PIGMENTS[key]))


def make(role):
    portrait, cut, dyes = _STUDIES[role]
    image = base(portrait)
    tailor = guests if cut.startswith('guest_') else merchants
    tailor.dress(image, cut)
    # Restrict dye changes to the three overlay islands, even when the face
    # or boots happen to share the same RGB value.
    ramp = {_color(source): _color(target) for source, target in dyes.items()}
    for x0, y0, x1, y1 in [(32, 0, 64, 18), (44, 22, 60, 34), (0, 38, 28, 64)]:
        for y in range(y0, y1):
            for x in range(x0, x1):
                old = image.getpixel((x, y))
                if old in ramp:
                    image.putpixel((x, y), ramp[old])

    if role == 'guest_wanderer':
        # The long left panel cuts diagonally across the knees and around the back.
        _patch(image, 0, 49, """
            mmmmmm mmvVVvmm mmmmmm mmvvvvmm
            mvmmmv vVVvvvvm mvvvmm mvvvvvvm
            mvvvvv vvvvvvvm mvvvvm mvvvvvvm
        """)
        _patch(image, 0, 55, """
            mvvvmv vvvmvvvm mvvvvm mvvvvvvm
            mvvmvv vvmvvvmV VPppmm mvvvvvvm
            mvmvvv vmvvvVPp pgggpp pPvvvvvm
            mvvvmv vvvVPpgg gssssg ggPPvvvm
            vvvvmv vVPpggss ssssss ssggPPvv
            vvvmvV Ppggssss ssssss ssssggPP
            PPVVPp ggssssss ssssss ssssssgg
            ggppgg ssssssss ssssss ssssssss
            ssssss ssssdsss ssssss ssssssss
        """)
    elif role == 'guest_pilgrim':
        # Uninterrupted pale stole, with no pouch or leather harness.
        _patch(image, 0, 44, """
            kkkkkl lhPLLPhl lkkkkk kllhhllk
            kllllh llhLPhll hllllk kllhhllk
            klllll kllLPllk lllllk kllkkllk
            klllll kllLPllk lllllk kllkkllk
            jklllk kllLPllk klllkj kllkkllk
        """)
        for y in range(49, 61):
            _patch(image, 0, y, 'jklllk klhLPhlk klllkj kllkkllk')
        _patch(image, 0, 61, """
            pppppp ppPLPPpp pppppp pppppppp
            kkkkkk kkkLPkkk kkkkkk kkkkkkkk
            jjjjjj jjjppjjj jjjjjj jjjjjjjj
        """)
    elif role == 'trader_supplier_caravan':
        # Wide leather sling from the shoulder to the parcel on the opposite hip.
        _patch(image, 6, 44, """
            dosdTttt
            dosdtttt
            tdosdttt
            tdosdttt
            TtdosdtT
            TtdosdtT
            TttdosdT
            TttdosdT
            TtttGGGT
            TtttGsGT
            TttdGGGd
        """)
        _patch(image, 20, 44, """
            ttttdsod
            ttttdsod
            tttdsodt
            tttdsodt
            ttdsodtt
            ttdsodtt
            tdsodttt
            tdsodttt
            dsodtttt
            dsodtttt
        """)
        _patch(image, 6, 38, 'dosdtttt\n' * 6)
        _patch(image, 44, 31, 'AAAA AAAA AAAA AAAA')
    elif role == 'trader_broker_caravan':
        _patch(image, 0, 44, """
            nwwwwW WwWPPWwW Wwwwwn wwWWWWww
            nwwwwn wWWPPWWw nwwwwn nwwWWwwn
            nnwwnn nwWppWwn nnwwnn nnwwwwnn
        """)
        _patch(image, 6, 53, """
            GGGddGGG
            GsGssGsG
            GGGddGGG
            nsdnndsn
        """)
        _patch(image, 48, 26, 'WWWW\nwwww')
    elif role == 'trader_contractor':
        # A folded order held below the belt with two dangling wax tails.
        _patch(image, 6, 53, """
            dddsosdd
            sssososs
            dddsosdd
            HPLLLLLd
            HPPLrrPd
            HPprCCrd
            HddrRRrd
            HHIrRrIH
            HHrRIRrH
        """)
        _patch(image, 42, 8, 'IRRI\nRCCR\nIRRI')
    else:  # trader_schematic
        # Chalk on indigo paper, partially tucked behind the flap.
        _patch(image, 6, 52, """
            ..bBBBb.
            ..bBFBb.
            ..bFBFBd
            ..bFFFBo
            ..dbBBbo
            ..doPPod
            ..dsGGsd
            ..dssssd
            ..dddddd
        """)
        _patch(image, 44, 32, 'bBBb BFFB bBBb bBBb')
    return image
