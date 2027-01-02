"""Check raw start costs against the local snapshot, including the optional planner."""
from pathlib import Path
from math import ceil
import json
import zipfile

mod=Path(__file__).resolve().parents[2]
jar=zipfile.ZipFile(Path.home()/'.cache/tfc-plans/pack/mods/TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar')
def recipe(path):
    return json.loads(jar.read('data/tfc/recipe/'+path+'.json'))
def craft(name):
    return json.loads((mod/'src/main/resources/data/frontier/recipe'/f'{name}.json').read_text())
def count(data,ingredient):
    return sum(data['key'][key]==ingredient for key in ''.join(data['pattern']) if key!=' ')
def units(path,item):
    r=recipe('crafting/'+path)
    return count(r,dict(item='tfc:'+item)),r['result'].get('count',1)
rod=recipe('anvil/metal/rod/wrought_iron')
assert rod['tier']==3 and rod['result']['count']==2
core=craft('factoria_core')
frame=craft('factoria_frame')
planner=craft('market_planner')
assert frame['result']['count']==4 and count(core,dict(item='frontier:factoria_frame'))==1
for wood,rock in [('oak','dacite'),('maple','andesite')]:
    stairs,n=units(f'wood/planks/{wood}_stairs',f'wood/planks/{wood}')
    boards,b=units('wood/planks/'+wood,'wood/lumber/'+wood)
    chest,c=units('wood/chest/'+wood,'wood/lumber/'+wood)
    door,d=units('wood/door/'+wood,'wood/lumber/'+wood)
    stones,s=units('rock/cobble/'+rock,'rock/loose/'+rock)
    saw=recipe('crafting/wood/lumber/'+wood+'_from_logs')
    assert saw['ingredients']==[{'tag':'c:tools/saw'},{'tag':'tfc:'+wood+'_logs'}]
    bill=json.loads((mod/'reports/d0'/('local.json' if wood=='maple' else 'reference.json')).read_text())['stock']
    planks=bill['tfc:wood/planks/'+wood]+ceil(bill['tfc:wood/planks/'+wood+'_stairs']/n)*stairs
    planks+=sum(count(part,dict(tag='minecraft:planks')) for part in [core,frame])
    lumber=ceil(planks/b)*boards+ceil(bill['tfc:wood/chest/'+wood]/c)*chest+ceil(bill['tfc:wood/door/'+wood]/d)*door
    logs=bill['tfc:wood/log/'+wood]+ceil(lumber/saw['result']['count'])
    loose=ceil(bill['tfc:rock/cobble/'+rock]/s)*stones
    assert (planks,lumber,logs,loose)==(87,376,91,136)
    print(wood,rock,planks,'blocks',lumber,'lumber',logs,'logs',loose,'loose')
for parts in ([core,frame],[core,frame,planner]):
    rods=sum(count(part,dict(item=rod['result']['id'])) for part in parts)
    paper=sum(count(part,dict(item='minecraft:paper')) for part in parts)
    print('planner',len(parts)==3,rods,'rods',ceil(rods/2),'ingots',paper,'paper')
    assert (rods,paper)==((5,5) if len(parts)==3 else (4,1))
loom=recipe('loom/white_wool')
cyan=recipe('barrel/cyan_wool')
assert (loom['ingredient']['count'],loom['result']['count'])==(4,8)
assert cyan['input_fluid']==dict(amount=25,fluid='tfc:cyan_dye')
print('4 cloth, 8 wool, 75 mB dye, 3 wool spare')
