"""Four unregistered work outfits, painted on the approved VillagerModel nets."""
from base import base
import guests
import merchants

# Each worker borrows one face and a different coat pattern.
# Only clothing regions are dyed. Hands, face and boots keep their base tones.
OUTFITS = {
    'worker_animal_keeper': ('guest_job_seeker', merchants, 'trader_supplier', {
        '203e3d': '333b26', '285754': '3c4b31', '326f6b': '536b3b',
        '378b84': '74894a', '62b9aa': '9fa989', 'f2e2b8': 'ad7542',
        'dfc58e': '714126', 'bf995f': '462a20',
    }),
    'worker_artisan': ('guest_traveler', guests, 'guest_job_seeker', {
        '38473e': '433326', '536758': '967441', '758970': 'bf995f',
        '9fa989': 'dfc58e', '856548': '715831', 'b19069': '967441',
    }),
    'worker_distiller': ('trader_supplier', merchants, 'trader_broker', {
        '44202c': '24222f', '652b38': '323344', '863949': '46485d',
        '994d36': '8d442e', 'bd6545': 'b76645', 'e3b95d': 'dd8553',
        '513b37': '4f3932', '765347': '8c6140',
    }),
    'worker_stockkeeper': ('trader_broker', guests, 'guest_job_seeker', {
        '38473e': '604124', '536758': '945923', '758970': 'c68233',
        '9fa989': 'e4a948', '856548': '945923', 'b19069': 'c68233',
    }),
}

INK = {
    '.': '433326', 's': '714126', 'w': 'ad7542', 'o': '967441',
    'p': 'bf995f', 'P': 'dfc58e', 'L': 'f2e2b8', 'G': 'e3b95d',
    'g': '3c4b31', 'm': '536b3b', 'v': '74894a',
    'b': '302a28', 'd': '443937', 'f': '584945',
    'i': '49494b', 'I': '969696', 'J': 'b8b8b8',
    'n': '24222f', 'r': '323344', 'R': '46485d',
    'c': '8d442e', 'C': 'dd8553', 'H': 'b76645',
    'a': 'c68233', 'A': 'e4a948', 'u': '945923',
}


def rgba(color):
    return (*bytes.fromhex(color), 255)


def patch(image, x, y, *rows):
    for j, line in enumerate(rows):
        assert len(line) == len(rows[0])
        for i, char in enumerate(line):
            image.putpixel((x+i, y+j), rgba(INK[char]))


def make(role):
    face, module, pattern, dyes = OUTFITS[role]
    image = base(face)
    module.dress(image, pattern)
    mapping = {rgba(src): rgba(dst) for src, dst in dyes.items()}
    for rect in [(32, 0, 64, 18), (44, 22, 60, 34), (0, 38, 28, 64)]:
        area = image.crop(rect)
        area.putdata([mapping.get(pixel, pixel) for pixel in area.getdata()])
        image.paste(area, rect)

    if role == 'worker_animal_keeper':
        # The sling terminates at the keeper's belt in a hanging halter.
        patch(image, 6, 53, 'mvvvvswm', 'ssssss.s', '.....GG.',
              'vmvmG..G', 'vmvs.GGs', 'mvvwsmsw', 'mvvsw.sw', 'mvvmsss.',
              'vmvvmmmv', 'wwwwwwww', 'gggggggg')
        patch(image, 20, 53, 'vvwsmvmv', 'ssssssss', '........',
              'mvmvvvvm', 'mmvvvvmv', 'mvvvmvmv', 'mvvmvvmv', 'mvvvmvmv')
        for x in (0, 14):
            patch(image, x, 54, 'ssssss', '......', 'mvvvvm', 'mvvmvm',
                  'mvvmvm', 'mvmmvm', 'mvvvvm')

    elif role == 'worker_artisan':
        # Plain flax sleeves, brown hide bib, steel belt clasp and back straps.
        patch(image, 44, 26, *[tone * 16 for tone in 'PPpppPsd'])
        patch(image, 6, 44, 'psPPPPsp', 'PsppppsP', 'PsffffsP',
              'PsbddbsP', 'PbfddfbP', 'pbddddbp', 'pbddddbp', 'pbfddfbp',
              'pbddddbp', 'ssssssss', 'ssIJJJss', '..IbbI..', 'pbIIIIbp',
              'PbffffbP', 'PbddddbP', 'PbdddfbP', 'PbdfdfbP', 'PbffffbP',
              'pbbbbbbp', 'ssssssss')
        patch(image, 20, 44, 'PsPPPPsP', 'PpsppspP', 'PPsPPsPP', 'PPpsspPP',
              'PppssppP', 'PpsppsPP', 'PpsppsPP', 'PsPPPPsP', 'PsPPPPsP',
              'ssssssss', 'ssssssss', '........', *['pPPPPPPp'] * 7, 'ssssssss')
        for x in (0, 14):
            patch(image, x, 44, *[tone * 6 for tone in 'Pppppppppss.ppppppps'])
        patch(image, 40, 0, *['dffffffd'] * 8)
        patch(image, 32, 8, 'd' * 32, 'f' * 32)
        patch(image, 32, 10, 'b' * 14)
        patch(image, 49, 10, 'b' * 15)

    elif role == 'worker_distiller':
        # Weathered copper clasp and piped split skirt. No trader's purse.
        patch(image, 6, 53, 'ssCCCCss', '..HnnC..', 'ssHHHHss',
              'rRRccRRr', 'rRRccRRr', 'rRRncRRr', 'rRcnncRr',
              'rRcnncRr', 'RRcnncRR', 'HHcnncHH', 'nrnnnnrn')
        patch(image, 0, 56, 'nrrrRn', 'nrRRrn', 'rrRRrn', 'rrRRrn')
        patch(image, 40, 8, 'nrrrrrrn', 'nrRrrRrn', 'cHHHHHHc', 'nnnnnnnn')

    elif role == 'worker_stockkeeper':
        # Light shirt under an ochre vest. A hanging tally tag crosses the hem.
        patch(image, 44, 26, *[tone * 16 for tone in 'LPpppPus'])
        patch(image, 48, 22, *['pPPp'] * 4)
        patch(image, 6, 44, 'uaPLLPau', 'aaPLLPaa', 'aauPPuaa',
              'aaauuaaa', 'aAauuaaA', 'aaauuaaa', 'aaauuaaa', 'aAauuaaa',
              'aAauuaaa', 'ssssssss', '..G...s.', 'uauuuwsu',
              'uaauPLLL', 'aaauLsPL', 'aAauLLPL', 'aaauLssL', 'uuuupppp',
              'pPPPPPPp', 'pppppppp', 'ssssssss')
        for x, width in ((0, 6), (14, 6), (20, 8)):
            patch(image, x, 53, *[tone * width for tone in 's.uaaaaupPs'])
    return image
