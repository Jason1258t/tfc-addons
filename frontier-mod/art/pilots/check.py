"""Static acceptance checks for the pilot set. Run after building the supplied JAR."""
from itertools import product
from pathlib import Path
from zipfile import ZipFile
from PIL import Image
import json
import sys
import math

mod = Path(__file__).resolve().parents[2]
res = mod/'src/main/resources'
assets = res/'assets/frontier'
read = lambda p: json.loads(p.read_text(encoding='utf-8'))
files = [p for p in assets.rglob('*') if p.is_file()]
with ZipFile(sys.argv[1]) as jar:
    for p in files:
        assert jar.read(p.relative_to(res).as_posix()) == p.read_bytes(), p
    presets = sorted((res/'data/frontier/easy_npc/preset').glob('*.npc.snbt'))
    assert len(presets) == 4
    for p in presets:
        role = p.name.removesuffix('.npc.snbt')
        path = 'textures/entity/' + role + '.png'
        assert (assets/path).is_file()
        assert ('Texture:"frontier:' + path + '"') in p.read_text()
        assert jar.read(p.relative_to(res).as_posix()) == p.read_bytes(), p
print('Packaged assets identical:', len(files), 'plus presets:', len(presets))

dims = {'block':16, 'item':16, 'entity':64}
for p in assets.rglob('*.png'):
    image = Image.open(p).convert('RGBA')
    group = p.parent.name
    assert image.size == ((176,190) if group == 'gui' else (dims[group],)*2), p
    if group == 'item' or p.stem.startswith(('market_stall','factoria_core')):
        assert {v for _, v in image.getchannel('A').getcolors()} == ({0,255} if group == 'item' else {255}), p

ru, en = (read(assets/'lang'/f'{code}.json') for code in ('ru_ru','en_us'))
assert ru.keys()==en.keys()
states = {p.stem for p in (assets/'blockstates').glob('*.json')}
assert states == {'market_stall','factoria_core','factoria_frame','factoria_roof'}
for folder, ids in [('recipe', states|{'market_planner'}),('loot_table/blocks',states)]:
    assert {p.stem for p in (res/'data/frontier'/folder).glob('*.json')} == ids
print('Locale keys:',len(ru),'recipes 5, loot 4')

# All 6 neighbours of each one-texel cell. Catch exposed but absent faces, and overlapping boxes.
axes = {'west':(0,-1),'east':(0,1),'down':(1,-1),'up':(1,1),'north':(2,-1),'south':(2,1)}
boxes = read(assets/'models/block/market_stall.json')['elements']
cells = {}
for b in boxes:
    bounds = list(zip(b['from'],b['to']))
    assert all(0<=a<z<=16 for a,z in bounds)
    for pos in product(*(range(a,z) for a,z in bounds)):
        assert pos not in cells, pos
        cells[pos] = b
    for side,face in b['faces'].items():
        u,v,w,h = face['uv']
        assert all(isinstance(n,int) and 0<=n<=16 for n in (u,v,w,h))
        spans = [z-a for i,(a,z) in enumerate(bounds) if i!=axes[side][0]]
        if (side in ('east','west')) != (face.get('rotation',0) in (90,270)):
            spans.reverse()
        assert spans == [abs(w-u),abs(h-v)], (b,side)
for pos,b in cells.items():
    for side,(axis,step) in axes.items():
        neighbour = list(pos)
        neighbour[axis]+=step
        assert tuple(neighbour) in cells or side in b['faces'], (pos,side)
print('Stall:',len(boxes),'cuboids, complete exposed faces, 1:1 UV, no overlaps')

for name in ['factoria_core','market_stall','factoria_frame']:
    gui = read(assets/f'models/item/{name}.json')['display']['gui']
    rx,ry,rz = map(math.radians,gui['rotation'])
    assert rz==0 and not any(gui.get('translation',[]))
    sx,sy,sz = gui['scale']
    width = sx*abs(math.cos(ry))+sz*abs(math.sin(ry))
    depth = sx*abs(math.sin(ry))+sz*abs(math.cos(ry))
    height = sy*abs(math.cos(rx))+depth*abs(math.sin(rx))
    assert max(width,height)<=1
    print(name, 'GUI enclosing box in 16px slot: %.2f x %.2f'%(16*width,16*height))
