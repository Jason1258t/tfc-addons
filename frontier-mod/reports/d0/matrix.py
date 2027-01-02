"""Check audited TFC shape sets against snapshot tags, blockstates and item models."""
import json, sys, zipfile
from pathlib import Path
root = Path(__file__).resolve().parents[2] / 'src/main/resources/data/frontier'
jar = zipfile.ZipFile(Path.home()/'.cache/tfc-plans/pack/mods/TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar')
def tag(t):
    ns, name = t.split(':')
    return json.loads(jar.read(f'data/{ns}/tags/block/{name}.json'))['values']
def write(path, data):
    if '--write' in sys.argv:
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_text(json.dumps(data,indent=2)+'\n')
    assert json.loads(path.read_text()) == data,path
path = root/'materials/matrix.json'
groups = json.loads(path.read_text())
woods = sorted(i.split('/')[-1] for i in tag('minecraft:planks'))
stones = sorted(i.split('/')[-1] for i in tag('c:cobblestones/normal'))
assert len(woods)==20 and len(stones)==21
wood = dict(planks='planks/@',beam='log/@',stairs='planks/@_stairs',slab='planks/@_slab',
            door='door/@',chest='chest/@',shelf='bookshelf/@')
by_shape = {g['shape']:g for g in groups}
for shape, pattern in wood.items():
    by_shape[shape]['ids'] = ['tfc:wood/'+pattern.replace('@',species) for species in woods]
for finish in ('cobble','bricks','smooth','mossy_bricks','cracked_bricks','mossy_cobble','raw','chiseled'):
    for suffix in ([''] if finish=='chiseled' else ['','_stairs','_slab','_wall']):
        shape = ('masonry' if finish=='bricks' else finish)+suffix
        roles = {'_stairs':['steps','roof'],'_slab':['floor','trim'],'_wall':['fence'],'':['trim','wall']}[suffix]
        g = by_shape.setdefault(shape, dict(family='rock',shape=shape,roles=roles,
                    tag='frontier:building/'+shape,fill=[]))
        g['ids'] = [f'tfc:rock/{finish}/{rock}{suffix}' for rock in stones]
write(path,list(by_shape.values()))
for g in by_shape.values():
    t = g['tag']
    if t.startswith('frontier:'):
        write(root/('tags/block/'+t.split(':')[1]+'.json'),dict(values=[dict(id=i,required=False) for i in g['ids']]))
    elif t=='minecraft:logs':
        for species in woods:
            assert f'#tfc:{species}_logs' in tag('minecraft:logs_that_burn')
            assert f'tfc:wood/log/{species}' in tag(f'tfc:{species}_logs')
    else:
        assert set(g['ids']).issubset(tag(t)), t
    for i in g['ids']:
        if i.startswith('tfc:'):
            for folder in ('blockstates','models/item'):
                jar.getinfo('assets/tfc/'+folder+'/'+i[4:]+'.json')
    print(g['family'],g['shape'],len(g['ids']),t)
print('wood',*woods)
print('rock',*stones)
