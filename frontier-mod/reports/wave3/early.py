"""Cross-check early inputs from MCP recipe_get receipts, independent of any proposed Frontier recipes."""
import json
from pathlib import Path
from math import ceil
root = Path(__file__).resolve().parent
def get(id):
    text = (root/'inputs'/(id+'.txt')).read_text()
    assert '— работает' in text
    return json.JSONDecoder().raw_decode(text[text.index('{'):])[0]
def grid(r):
    return sum(c!=' ' for c in ''.join(r['pattern']))
def count(r): return r['result'].get('count',1)
anvil = grid(get('tfc-crafting-metal-anvil-copper'))
double = get('tfc-welding-metal-double_ingot-copper')
assert double['first_input']==double['second_input']==dict(tag='c:ingots/copper')
assert count(double)==1 and anvil==7
print('New copper anvil:',2*anvil,'copper ingots and',anvil,'welds')
for metal in ('copper','bronze'):
    rod=get('tfc-anvil-metal-rod-'+metal)
    assert count(rod)==2 and rod['tier']==(1 if metal=='copper' else 2)
    print(metal,'tier',rod['tier'],'five rods need',ceil(5/count(rod)),'ingots after anvil')
assert get('tfc-casting-copper_saw_blade')['fluid']==dict(amount=100,fluid='tfc:metal/copper')
print('Cast copper saw blade: 100 mB in a ceramic mold')
cloth=get('tfc-loom-wool_cloth')
wool=get('tfc-loom-white_wool')
yarn=get('tfc-crafting-wool_yarn')
yarns=wool['ingredient']['count']*cloth['ingredient']['count']
assert count(wool)==8 and yarns==64 and count(yarn)==8
assert get('tfc-pot-cyan_dye')['fluid_output']==dict(amount=1000,id='tfc:cyan_dye')
assert get('tfc-barrel-cyan_wool')['input_fluid']==dict(amount=25,fluid='tfc:cyan_dye')
print('Canopy batch: 8 wool from 64 yarn, 8 spinning operations. Cyan dye needed 75 mB, one pot produces 1000 mB')
assert len(get('farmersdelight-paper_from_tree_bark')['ingredients'])==3
assert get('tfc-loom-unrefined_paper')['ingredient']['count']==4
assert count(get('tfc-scraping-paper'))==1
print('Five paper via alternative recipes: 15 bark or 20 soaked papyrus strips')
catalog = json.loads((root.parents[1]/'src/main/resources/data/frontier/market/catalog.json').read_text())
offers={(r['role'],r['item']['id']):(r['item']['count'],r['priceSpur']) for r in catalog['lots'] if r['minTier']==0 and r['direction']=='player_sells'}
assert offers['supplier','tfc:rope']==(4,8) and offers['broker','tfc:powder/flux']==(4,12)
assert offers['broker','tfc:metal/ingot/copper']==(2,16)
rope=get('tfc-crafting-rope')
assert grid(rope)==count(rope)==2
soak=get('tfc-barrel-jute_fiber')
assert soak['output_item']['count']==soak['input_item']['count']==1
assert count(get('tfc-crafting-powder-flux'))==2
print('Supplier: 4 jute fibre -> 4 rope -> 8 spur. Broker: 2 fluxstones + hammer -> 4 flux -> 12 spur or 2 copper ingots -> 16 spur')
print('PASS recipe quantities and catalog. Gathering, tool durability, spawn and actual transactions require live tests.')
sell={(r['role'],r['item']['id']):r for r in catalog['lots'] if r['minTier']==0 and r['direction']=='player_sells'}
salt=next(r for r in catalog['lots'] if r['item']['id']=='tfc:powder/salt' and r['role']=='supplier' and r['minTier']==0)
assert salt['direction']=='player_buys' and salt['item']['count']==4
assert sell['broker','tfc:metal/ingot/copper']['resultStacks']==salt['paymentStacks']==[dict(item='numismatics:sprocket',count=1)]
assert sell['supplier','tfc:rope']['resultStacks']==[dict(item='numismatics:bevel',count=1)]
wage=json.loads((root.parents[1]/'src/main/resources/data/frontier/settlement/roles.json').read_text())['dailyWageSpur']
assert wage==64 and catalog['roleVisits']['supplier']['buybackBudgetSpurByTier'][0]==40
assert catalog['roleVisits']['broker']['buybackBudgetSpurByTier'][0]==96
def visit(**lots):
    total=0
    for name,q in lots.items():
        r=sell['broker','tfc:'+name]
        n,rest=divmod(q,r['item']['count'])
        assert not rest and 0<n<=r['maxUsesByTier'][0]
        total+=r['priceSpur']*n
    assert total<=catalog['roleVisits']['broker']['buybackBudgetSpurByTier'][0]
    return total
goods={'metal/ingot/copper':4,'powder/flux':8}
assert visit(**goods,**{'wood/planks/oak':8})==wage
assert visit(**goods,treated_hide=2)==wage+4
assert 2*visit(**{'metal/ingot/copper':4})==wage
print("PASS exact salt denomination, wage paths and per-visitor caps")
# Reuse both audited D0 bills instead of counting layers a second time.
def candidate(name):
    return json.loads((root.parents[1]/'src/devtest/resources/d1'/(name+'.json')).read_text())
def quantities(recipe):
    return {entry.get('item',entry.get('tag')):''.join(recipe['pattern']).count(k) for k,entry in recipe['key'].items()}
book=quantities(candidate('book'))
planner=quantities(candidate('planner'))
assert book=={'tfc:metal/ingot/copper':2,'tfc:rope':1,'minecraft:paper':1,'minecraft:planks':5}
assert planner=={'minecraft:stick':1,'minecraft:paper':4}
for file,wood in [('local','maple'),('reference','oak')]:
    bill=json.loads((root.parent/'d0'/(file+'.json')).read_text())['stock']
    def n(shape): return bill[f'tfc:wood/{shape}/{wood}']
    # D0 cost.py verifies all batch sizes against TFC 4.2.9.
    blocks=n('planks')+6*ceil(bill[f'tfc:wood/planks/{wood}_stairs']/8)+book['minecraft:planks']
    lumber=blocks*4+8*n('chest')+6*n('door')
    assert blocks==81 and lumber==352 and n('log')+ceil(lumber/8)==88
    print(wood,'88 logs, 44 whole and 44 sawn. Book and planner: two cast ingots, five paper, one rope and one stick plus counted wood.')
ingot=get('tfc-casting-copper_ingot')
assert ingot['fluid']==dict(amount=100,fluid='tfc:metal/copper') and count(ingot)==1
for color,plant in [('green','reindeer_lichen'),('blue','cornflower')]:
    quern=get('tfc-quern-'+color+'_dye')
    assert count(quern)==2 and {'item':'tfc:plant/'+plant} in quern['ingredient']
    assert {'item':quern['result']['id']} in get('minecraft-cyan_dye')['ingredients']
assert count(get('minecraft-cyan_dye'))==2
print('PASS quern lichen + cornflower -> green and blue -> cyan. Two copper ingots require 200 mB.')
knife=get('tfc-casting-copper_knife_blade')
shears=get('tfc-welding-metal-shears-copper')
assert knife['fluid']==dict(amount=100,fluid='tfc:metal/copper') and count(knife)==1
assert shears['first_input']==shears['second_input']==dict(item=knife['result']['id'])
assert shears['result']['id']=='tfc:metal/shears/copper'
print('Copper shears from two blades require an additional 200 mB before welding.')
