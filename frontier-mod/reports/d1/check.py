"""Reconcile immutable B geometry, effective recipe quantities and measured ground legs."""
from collections import Counter
import json
from pathlib import Path
import re
from zipfile import ZipFile

here=Path(__file__).resolve().parent
root=here.parents[1]
def data(file): return json.loads(file.read_text())
b=root/'art/tradehouse'
d1=data(root/'src/main/resources/data/frontier/construction/post.json')
palette=data(b/'palette.json')
assert d1['revision']==palette['revision']==1
assert d1['layers']==data(b/'I.json')['layers']
assert all(palette['blocks'][k]==v for k,v in d1['blocks'].items())
positions={(x,y,z):k for y,l in enumerate(d1['layers']) for z,row in enumerate(l)
           for x,k in enumerate(row) if k not in '.+'}
assert len(positions)==170 and positions[2,1,1]=='K'
assert set(positions.values())==set(d1['blocks'])
for stage in ['II','III']:
    layers=data(b/(stage+'.json'))['layers']
    assert all(layers[y][z][x]==k for (x,y,z),k in positions.items())
print('B revision 1: 170/170 in I, II, III including chest and door states')

pack=Path.home()/'.cache/tfc-plans/pack/mods'
j=ZipFile(pack/'TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar')
washing=ZipFile(pack/'tfcorewashing-1.21.1-neoforge-1.1.4.jar')
def recipe(name,jar=j): return json.loads(jar.read('data/tfc/recipe/'+name+'.json'))
def pattern(r): return Counter(''.join(r['pattern']).replace(' ',''))
book=data(root/'src/devtest/resources/d1/book.json')
planner=data(root/'src/devtest/resources/d1/planner.json')
assert pattern(book)==dict(B=5,P=1,C=2,R=1) and pattern(planner)==dict(P=4,S=1)
assert book['key']=={'B':{'tag':'minecraft:planks'},'P':{'item':'minecraft:paper'},
                     'C':{'item':'tfc:metal/ingot/copper'},'R':{'item':'tfc:rope'}}
assert planner['key']=={'P':{'item':'minecraft:paper'},'S':{'item':'minecraft:stick'}}
assert all('frontier:' not in str(r['key']) and 'numismatics:' not in str(r['key']) for r in [book,planner])
stock=data(here.parent/'d0/local.json')['stock']
stairs=recipe('crafting/wood/planks/maple_stairs')
assert pattern(stairs)=={'#':6} and stairs['result']['count']==8
blocks=stock['tfc:wood/planks/maple']+6*((stock['tfc:wood/planks/maple_stairs']+7)//8)+pattern(book)['B']
assert sum(pattern(recipe('crafting/wood/planks/maple')).values())==4
lumber=4*blocks+sum(2*pattern(recipe('crafting/wood/'+s+'/maple'))['L'] for s in ['door','chest'])
extra=4*4+sum(pattern(recipe('crafting/'+s))['L'] for s in ['wood/barrel/maple','wood/loom/maple','wooden_bucket'])
assert recipe('crafting/wood/lumber/maple_from_logs')['result']['count']==8
assert (blocks,lumber,extra)==(81,352,33)
print('maple: %d boards, %d lumber, %d logs incl frame beams, %d incl workbench, barrel, loom, bucket'
      %(blocks,lumber,44+lumber//8,44+(lumber+extra+7)//8))
for s in ('copper','bronze','wrought_iron'):
    rod=recipe('anvil/metal/rod/'+s)
    print(s,rod['tier'],'tier,',rod['result']['count'],'rods/ingot')
    if s!='wrought_iron':
        assert pattern(recipe('crafting/metal/anvil/'+s))=={'#':7}
        assert recipe('welding/metal/double_ingot/'+s).get('tier',0)==rod['tier']-1
assert recipe('welding/metal/shears/copper').get('tier',0)==0
for s in ['saw_blade','knife_blade','ingot','pickaxe_head','chisel_head']:
    assert recipe('casting/copper_'+s)['fluid']=={'amount':100,'fluid':'tfc:metal/copper'}
assert recipe('heating/ore/small_native_copper',washing)['result_fluid']['amount']==5
print('60 small native copper for saw blade + two ingots, 40 more for two knife blades, 40 more for pick and chisel')
assert recipe('crafting/papyrus_strip')['result']['count']==4
assert recipe('loom/unrefined_paper')['ingredient']['count']==4
assert recipe('scraping/paper')['result']['count']==1
assert recipe('crafting/rope')['result']['count']==2
assert pattern(recipe('crafting/rope'))=={'X':2}
assert recipe('barrel/soaked_papyrus_strip')['input_fluid']['amount']==recipe('barrel/jute_fiber')['input_fluid']['amount']==200
print('5 papyrus -> 20 strips + 4000 mB water -> 5 paper. 6 jute + 1200 mB water -> 6 ropes, one spare after sale')
assert recipe('crafting/wool_yarn')['result']['count']==8
assert recipe('loom/wool_cloth')['ingredient']['count']==16
assert recipe('loom/white_wool')['ingredient']['count']==4 and recipe('loom/white_wool')['result']['count']==8
assert recipe('barrel/cyan_wool')['input_fluid']['amount']==25
assert recipe('pot/cyan_dye')['fluid_output']['amount']==1000
assert all(recipe('scraping/'+size+'_raw_hide')['result_item']=={'count':1,'id':'tfc:wool'} for size in ['small','medium','large'])
print('8 raw wool -> 64 yarn -> 4 cloth -> 8 white blocks. 3 cyan consume 75 of 1000 mB')
assert recipe('crafting/powder/flux')['result']['count']==2
lots=data(root/'src/main/resources/data/frontier/market/catalog.json')['lots']
for tier in range(3):
    offers=[l for l in lots if l['minTier']<=tier]
    for lot in offers:
        assert lot['item']['id'] not in {book['result']['id'],planner['result']['id']}
        if lot['direction']!='player_sells': continue
        for sale in offers:
            if sale['direction']!='player_buys' or lot['item']['id']!=sale['item']['id']: continue
            assert sale['priceSpur']*lot['item']['count']>lot['priceSpur']*sale['item']['count']
            print('tier',tier,lot['item']['id'],'buy/sell',sale['priceSpur'],lot['priceSpur'])
for key in ['sup_buy_rope','brk_buy_copper_ingot','brk_buy_flux']:
    row=next(l for l in lots if l['id']==key)
    assert row['minTier']==0 and row['direction']=='player_sells' and row['maxUsesByTier'][0]>0
    print('opening',key,row['item']['count'],row['priceSpur'],'spur')
print('PASS: no Frontier/coin ingredients, no catalog buyback of outputs or profitable direct resale')

def routes(log):
    text=log.read_text()
    assert 'SCENE END PASS frontier-d1-routes' in text
    values=re.findall(r'D1 result (\w+) exit=(\d+) entry=(\d+) maxHold=(\d+) worst=([.\d]+) state=(\w+) plans=(\d+) .*?via=(.*)',text)
    circuit='cash stock intake bin11 files bin11 intake stock cash clerk'.split()
    assert [r[0] for r in values]==['intake']+circuit*2+['intake','bin11','landing']
    assert values[0][1:4]==('0','0','0') and values[0][5]=='BLOCKED'
    assert values[-2][6]=='2'
    start=tuple(map(int,re.search(r'anchor=BlockPos\{x=(-?\d+), y=(-?\d+), z=(-?\d+)\}',text).groups()))
    prev='clerk'
    for name,exit,entry,hold,error,state,plans,via in values[1:]:
        assert 0<int(exit)<=int(entry) and state=='WAITING' and float(error)<.35
        assert int(hold)>=(155 if name=='cash' else 25)
        points=[(int(x)-start[0],int(y)-start[1],start[2]-int(z)) for x,y,z in re.findall(r'BlockPos\{x=(-?\d+), y=(-?\d+), z=(-?\d+)\}',via)]
        if {prev,name}=={'stock','intake'}: assert (5,1,5) in points
        if {prev,name}=={'files','bin11'}: assert (8,1,6) in points
        print(prev,'->',name,'exit',exit,'entry',entry,'hold',hold,'worst',round(float(error),3),'plans',plans)
        prev=name
    assert 'nativeReach=false' in text
    print('PASS: 23 legs, two round trips, observed door crossings, refusal, replan and separate negative ladder control')
routes(here/'routes.log' if (here/'routes.log').is_file() else here/'first-routes.log')
