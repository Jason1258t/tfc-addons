"""Original 64² foundation for Frontier visitors using VillagerModel UVs."""

from PIL import Image

# Skin shadow/midtone/light, hair shadow/midtone/light, iris.
# The eyes sit just above the nose root at row 15 of the sheet.
PEOPLE = {
    'trader_supplier': (
        '965036 c77f53 e4a571 46291f 763b25 a95f35 285754',
        """
        hhHmmhhh
        HhhmmHhh
        hhsssshH
        msllllsm
        msllllsm
        sddssdds
        seimmies
        hslsslsh
        mhddddhm
        dhhmmhhd
        """,
    ),
    'trader_broker': (
        '79452e ab6841 cc8c59 3f3832 77716a b6afa0 403629',
        """
        HHHhhHHH
        hhHssHhh
        HssllssH
        HsllllsH
        hlmllmlh
        hHHmmHHh
        meimmiem
        smmllmms
        mHhsshHm
        smmmmmms
        """,
    ),
    'guest_traveler': (
        '582f25 804630 a96342 281e20 402b26 614134 352522',
        """
        hHHhhHhh
        hdhdhHhd
        dhhhmdhh
        hdmsllmd
        dmllllmh
        hddmmddh
        deimmied
        hmlsslmh
        dmsmmsmd
        dsmllmsd
        """,
    ),
    'guest_job_seeker': (
        'a7664a dc996f f2bc8e 654128 9e6d39 d59e55 3b555a',
        """
        hhHHhhhH
        HhhHhHhh
        mhHhhmmh
        hmhmllmh
        hmllllmh
        mhhmmhhm
        meimmiem
        mllssllm
        smmllmms
        rsmmmmsr
        """,
    ),
}

# Side and nape details wrap around the head. All charts are hand-pixelled.
PROFILES = {
    'trader_supplier': """
        hhhHHhhh
        hHhhhdhh
        hhhhhhdh
        hhhhdhhh
        dhhhdmsh
        dhhsmlls
        dhdsmmsm
        dhhsssmh
        mhhhmhhm
        ssddhhhd
    """,
    'trader_broker': """
        HhhHHhhH
        HHHhHHHh
        hHHhHHhh
        hhHhhHhH
        dhhhhhhm
        hhHsmlls
        dhhsmmsm
        hhhssmmm
        dhdmmmmm
        smmmmsms
    """,
    'guest_traveler': """
        dhhHhhdh
        hHhhddhh
        hhdhhhhd
        dhhhHhdh
        hhHhdhdh
        hdhhmlls
        dhhdmmsd
        hhhssmmd
        dhhhdmmd
        hdhhdhhs
    """,
    'guest_job_seeker': """
        HhHhhhHH
        hhhHHhhh
        hHhhHHhh
        hhhhHhHh
        dhhhdhhh
        dhhsmllh
        hhhsmmhm
        dhhssmmm
        hdhmmmmm
        ssmmmmms
    """,
}


def base(role):
    """Return a fresh RGBA atlas. The hat, rim and jacket are left empty."""
    ramp, face = PEOPLE[role]
    colors = dict(zip('smldhHi', ramp.split()))
    colors.update({
        'e': 'f3e5c7', 'r': 'a66346', 'u': 'e2c491', 'v': 'b19062',
        'w': '896842', 'b': '412c22', 't': '70432c', 'a': '97633c',
        'p': '514538', 'q': '39322e', 'k': '2a231f',
    })
    ink = {key: (*bytes.fromhex(value), 255) for key, value in colors.items()}
    sheet = Image.new('RGBA', (64, 64))

    def patch(x, y, chart):
        for row, line in enumerate(chart.strip().splitlines()):
            for col, letter in enumerate(line.strip()):
                sheet.putpixel((x + col, y + row), ink[letter])

    def cube(u, v, width, height, depth, top, under, rows):
        assert len(rows) == height
        for offset, paint in ((0, top), (width, under)):
            x = u + depth + offset
            sheet.paste(ink[paint], (x, v, x + width, v + depth))
        for index, tone in enumerate(rows):
            y = v + depth + index
            sheet.paste(ink[tone], (u, y, u + 2 * (width + depth), y + 1))

    cube(0, 0, 8, 10, 8, 'h', 's', 'hhhhhhhhds')
    patch(8, 0, """
        hhHhhhHh
        hHHhhhHH
        hhhdHhhh
        hdhhhHdh
        hhdhhhhH
        hhhhHhhh
        HhhHHhdh
        hhHHhhhH
    """)
    profile = PROFILES[role].split()
    patch(0, 8, '\n'.join(profile))
    patch(16, 8, '\n'.join(line[::-1] for line in profile))
    patch(8, 8, face)
    patch(24, 8, """
        hhHHhHhh
        hHhhhhhH
        dhhhdhhh
        hdhdhhhd
        hhhdhhdh
        dhhhhdhh
        hhdhhhhd
        dhdhhdhh
        sdhddhds
        mssmmssm
    """)

    # Nose and folded fingers. The bridge has a separate UV island.
    cube(24, 0, 2, 4, 2, 'l', 's', 'mmms')
    patch(26, 2, 'lm\nlm\nll\nms')
    cube(40, 38, 8, 4, 4, 'm', 's', 'lmms')
    patch(44, 38, 'mmlllmmm\nmllmlmmm\nlllmmsml\nmmmsmmll')
    patch(44, 42, 'llmsslll\nmmmsmmml\nslmmmsmm\nsssmssss')

    # Shirt, plain sleeves, breeches and cuffed leather boots. Leg UVs are
    # shared by the two legs and the same is true of the two outer sleeves.
    cube(16, 20, 8, 12, 6, 'v', 'q', 'wvvuuuvuvwbp')
    patch(22, 26, 'vvwsswvv\nuuvwwvuu\nuuuvvuuu')
    cube(44, 22, 4, 8, 4, 'v', 'w', 'vuuvuvwv')
    cube(0, 22, 4, 12, 4, 'q', 'k', 'qppppqabtttk')
    patch(4, 26, 'qppp\nqppp\npppq\npqpp\nqppp\nqqpp\naaat\nbtbb\nbttt\nbtat\ntaat\nkkkk')
    return sheet
