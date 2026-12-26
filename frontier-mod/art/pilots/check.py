"""Static acceptance checks for registered and reserve art. Run after building the supplied JAR."""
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
    expected = {p.relative_to(res).as_posix() for p in files + presets}
    packaged = {f for f in jar.namelist() if not f.endswith('/') and
                f.startswith(('assets/frontier/', 'data/frontier/easy_npc/preset/'))}
    assert packaged == expected, ('missing', expected - packaged, 'extra', packaged - expected)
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

# resources_check treats unregistered items leniently. Follow their parent chains
# and resolve face aliases after applying child overrides (e.g. both stall awnings).
# The external vanilla templates and TFC textures are checked by render.mjs.
models = {'frontier:' + p.relative_to(assets/'models').with_suffix('').as_posix(): read(p)
          for p in (assets/'models').rglob('*.json')}
used = set()
for model in models:
    chain = []
    ref = model
    while ref.startswith('frontier:'):
        assert ref in models and ref not in chain, (model, chain, ref)
        chain.append(ref)
        ref = models[ref]['parent']
    assert ref.startswith('minecraft:'), (model, ref)
    textures = {}
    elements = []
    for ref in reversed(chain):
        textures.update(models[ref].get('textures', {}))
        elements = models[ref].get('elements', elements)
    slots = ['#' + key for key in textures]
    slots.extend(face['texture'] for box in elements for face in box['faces'].values())
    for slot in slots:
        seen = set()
        while slot.startswith('#'):
            assert slot not in seen and slot[1:] in textures, (model, slot)
            seen.add(slot)
            slot = textures[slot[1:]]
        if slot.startswith('frontier:'):
            path = assets/'textures'/(slot.split(':')[1] + '.png')
            assert path.is_file(), (model, path)
            used.add(path)
        else:
            assert slot.startswith(('minecraft:', 'tfc:')), (model, slot)
available = {p for group in ('block', 'item') for p in (assets/'textures'/group).rglob('*.png')}
assert used == available, ('unused', available - used, 'unexpected', used - available)
print(len(models), 'models including reserves,', len(used), 'local block/item textures resolved')

# All 6 neighbours of each one-texel cell. Catch exposed but absent faces, and overlapping boxes.
axes = {'west':(0,-1),'east':(0,1),'down':(1,-1),'up':(1,1),'north':(2,-1),'south':(2,1)}
for path in sorted((assets/'models/block').glob('*.json')):
    boxes = read(path).get('elements')
    if not boxes:
        continue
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
    print(path.stem,len(boxes),'cuboids, complete exposed faces, 1:1 UV, no overlaps')


# Assemble the actual blockstate rotations. Every cross-section must climb
# towards the finial, even where an edge tile meets a rotated corner.
roof = read(assets/'blockstates/factoria_roof.json')['variants']
plan = [['north_west','north','north_east'], ['west','center','east'], ['south_west','south','south_east']]
for row,col in product(range(3), repeat=2):
    state = 'formed=true,section=' + plan[row][col]
    part = roof[state+',snowy=false']
    covered = roof[state+',snowy=true']
    assert covered['model'] == part['model']+'_snow' and covered.get('y') == part.get('y')
    base, cap = models[covered['model']]['elements']
    assert base['from'] == [0,0,0] and cap['to'] == [16,16,16]
    assert base['to'] == [16,cap['from'][1],16] and cap['from'][::2] == [0,0]
    boxes = read(assets/('models/' + part['model'].split(':')[1] + '.json'))['elements']
    for x,z in product(range(16), repeat=2):
        layers = [y for b in boxes if b['from'][0] <= x < b['to'][0] and b['from'][2] <= z < b['to'][2]
                  for y in range(b['from'][1], b['to'][1])]
        for _ in range(part.get('y',0)//90):
            x,z = 15-z,x
        x,z = x+16*col,z+16*row
        depth = min(x,47-x,z,47-z)
        height = 7 + sum(depth >= step for step in (2,4,6,9,12,15,18,21,23))
        assert sorted(layers) == list(range(height)), (x,z,layers,height)
print('48×48 pavilion roof, continuous slopes across all nine sections')


for path in sorted((assets/'models/item').glob('*.json')):
    item = read(path)
    gui = item.get('display',{}).get('gui')
    if not gui:
        continue
    rx,ry,rz = map(math.radians,gui['rotation'])
    assert rz==0
    tx,ty,_ = gui.get('translation',[0,0,0])
    sx,sy,sz = gui['scale']
    block = item
    while 'elements' not in block and block.get('parent','').startswith('frontier:block/'):
        block = read(assets/('models/'+block['parent'].split(':')[1]+'.json'))
    boxes = block.get('elements',[{'from':[0,0,0],'to':[16,16,16]}])
    points = []
    for b in boxes:
        for x,y,z in product(*zip(b['from'], b['to'])):
            x,y,z = (x-8)*sx,(y-8)*sy,(z-8)*sz
            depth = z*math.cos(ry) - x*math.sin(ry)
            points.append((tx+x*math.cos(ry)+z*math.sin(ry),ty+y*math.cos(rx)-depth*math.sin(rx)))
    extent = max(abs(n) for p in points for n in p)
    assert extent <= 8, (path.stem,extent)
    print(path.stem, 'GUI fits, margin %.2f px'%(8-extent))
