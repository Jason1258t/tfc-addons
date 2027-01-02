"""Hand-painted clothing charts for the 64×64 VillagerModel atlas.

Rows run around each cuboid in vanilla UV order: right, front, left, back.
The headwear has no underside. The overlay never paints the hat rim.
"""

COLORS = {
    # Hide and fittings
    'd': '433326', 's': '715831', 'o': '967441', 'w': 'ad8d56',
    'i': '49494b', 'I': '969696',
    # Linen and ochre
    'p': 'bf995f', 'P': 'dfc58e', 'L': 'f2e2b8',
    'u': '784026', 'r': 'a65c29', 'a': 'c68233', 'A': 'e4a948',
    # Sage wool and canvas patches
    'g': '38473e', 'm': '536758', 'v': '758970', 'V': '9fa989',
    'b': '856548', 'B': 'b19069',
}
RGBA = {k: (*bytes.fromhex(v), 255) for k, v in COLORS.items()}
RGBA['_'] = (0, 0, 0, 0)

HOOD = """
raaaaaaA AAAAAAAA Aaaaaaar raaAaraA
raaaaaar AaarraaA raaaaaar raaAaraa
raaaaaru Ar____rA uraaaaar raaAaraa
raaaaaru r______r uraaaaar raaAaraa
raaaaaru r______r uraaaaar raaAaraa
raaaaaru r______r uraaaaar raaAaraa
raaaraau r______r uaarraar rraAaaar
rraaaraa u______u aaarraar rrraaarr
rrrraaaa ________ aaaaarrr rrrraarr
uurrrrrr ________ rrrrrruu uurrrruu
"""

# The shoulder strap emerges below the folded arms and wraps around a
# leather pouch at the hip. The rolled blanket stays visible from behind.
CLOAK = """
rrrrra aPPLLPsd arrrrr raaaarrr
aaaaaA AAPPpsdr aaaaaa araaaard
aaaaaa AAApsdra raaaaa rraaaasd
rraaar rAsdraaa rraaar rrraasdr
rrrrrr rsdraaar rrrrrr rrrasdrr
pppppp sdPPPPPP pppppp ppPsdPPp
PPPPPP dLLLLLLP PPPPPP PLLLLLPP
pppppp PPPPPPPP pppppp PPPPPPPP
rrrrrr rrsdrrrr rrrrrr rrrrasdr
rrraaa asdAAAAa aaaaaa araaasdr
dddddI Idarraaa arrrra rraaaasd
soooos drrrraaa rrrrra rraaaaas
swwwws araarraa aarrra rraaaaaa
sooios aaaaarrA aaaraa rraaraaa
soIIos aaaaarra aaaaAA Aaaaraar
dssssd aaaaarrA AAAApp pAAArraa
aaaaAA AAAaarpp pppprr rpppAArA
pppppp ppppprrr rrruss ssurpppp
rrrrrr rrrruuss ssssss sssurrrr
ssssss ssssdsss ssssss ssssssss
"""

TRAVEL_SLEEVE = """
aAAA AAAa arra aaar
aaaa aAaa arrr raar
raaa aAaa arrr raar
raaa aaaa arrr raar
rrra aaar rrrr rrrr
pppp PPPP pppp pppp
ssss ssss ssss ssss
dddd dddd dddd dddd
"""

CAP = """
mvvvVVVV VVVVVvvm mvvvvvvm mvvvvvvm
mvvvvvvv vvvvvvmm mmvvvvvm mvvvvvvm
Vvvvmmmm mmgggg__ _gmmmmvv vvvvvvvV
mmgggggg gg______ ___ggggg gggggggg
gg______ ________ ________ ______gg
________ ________ ________ ________
________ ________ ________ ________
________ ________ ________ ________
________ ________ ________ ________
________ ________ ________ ________
"""

COAT = """
mmmmmv vVPPPPVv vmmmmm mVVVVVVm
vvvvvv vvVppVvv vvvvvv vvVVVVvv
vvvvvv vmvVVvmv vvvvvv vvvvvvvv
mvvvvm mvvvgvmv mvvvvm mvvvvvvm
mvvvvm mvvvgvmv mvvvvm mvvvvvvm
mvvvvm mvvvgvmv mvvvvm mvvvvvvm
mvvvvm mvvvgvmv mvvvvm mvvvvvvm
mmmvvv vvvvgvvv vvvmmm vvvvvvvv
mmmmmm mmmmgmmm mmmmmm mmmmmmmm
gggggg ggggdggg gggggg gggggggg
mmmvvv vvvVgmvv vvvmmm vvvvvvvv
mvmvvv vvvVgmvv vvmvvm vvmvvvmv
mvmvvv bBbVgmvv vvmvvm vvmvvvmv
mvmvvb BPbVgmvv vvmvvm vvmvvvmv
mvmvvB BBBVgmvv vvmvvm vvmvvBBB
mvmvvb bBbVgmvv vvmvvm vvmvvbPB
mvmvvv vvvVgmvv vvmvvm vvmvvBBb
mvmvvv vvvVgmvv vvmvvm vvmvvvmv
VVmVVV VVVVgmVV VVmVVV VVVVVVmV
gggggg ggggdggg gggggg gggggggg
"""

# One shared, mirrored sleeve cuboid. Carry the shoulder repair over the seam.
PATCHED_SLEEVE = """
vVVV VVvv vmmv vvvv
vbBB BBbv vmvm mvvv
mbPB bBBv vmvm mvvv
mbbb bbbv vmvm mvvv
mmvv vvvv vmvm mvvv
mmvv vvvv vmmm mvvv
pppp PPPP pppp pppp
gggg gggg gggg gggg
"""


def _band(image, x, y, widths, height, chart):
    rows = chart.strip().splitlines()
    assert len(rows) == height
    for j, row in enumerate(rows):
        assert tuple(map(len, row.split())) == widths, row
        for i, key in enumerate(row.replace(' ', '')):
            image.putpixel((x + i, y + j), RGBA[key])


def dress(image, role):
    """Apply one guest outfit in place, retaining the shared face and hands."""
    if role == 'guest_traveler':
        hat, jacket, sleeves = HOOD, CLOAK, TRAVEL_SLEEVE
        crown, shoulders, cuffs = 'raaaAaar', 'raaAaaar', 'aAAa'
    elif role == 'guest_job_seeker':
        hat, jacket, sleeves = CAP, COAT, PATCHED_SLEEVE
        crown, shoulders, cuffs = 'mvvvVVvm', 'vvVVVVvv', 'vVVv'
    else:
        raise ValueError(role)

    _band(image, 32, 8, (8, 8, 8, 8), 10, hat)
    _band(image, 0, 44, (6, 8, 6, 8), 20, jacket)
    _band(image, 44, 26, (4, 4, 4, 4), 8, sleeves)
    image.paste(RGBA['_'], (48, 0, 56, 8))
    for x, y, top, depth, bottom in (
        (40, 0, crown, 8, ''),
        (6, 38, shoulders, 6, 'd'),
        (48, 22, cuffs, 4, 's'),
    ):
        for i, key in enumerate(top):
            image.paste(RGBA[key], (x + i, y, x + i + 1, y + depth))
        if bottom:
            image.paste(RGBA[bottom], (x + len(top), y, x + 2 * len(top), y + depth))
