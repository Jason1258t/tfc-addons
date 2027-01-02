# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Audit two stopped Minecraft processes independently of the test code."""
import hashlib
import io
from pathlib import Path
import re
import sys
import uuid
import zlib

import nbtlib

root=Path(sys.argv[1])
evidence=(root/'evidence.txt').read_text()
for suffix in ('','-devtest'):
    name='frontier-0.1.0-beta.1'+suffix+'.jar'
    installed=(root/'mods'/name).read_bytes()
    assert installed==(Path('build/libs')/name).read_bytes()
    assert hashlib.sha256(installed).hexdigest()+'  mods/'+name in evidence

def one(pattern):
    found,=re.findall(pattern,evidence)
    return found

def identity(field):
    return str(uuid.UUID(bytes=b''.join(int(i).to_bytes(4,'big',signed=True) for i in field)))

def data(world,name):
    x=nbtlib.load(world/'data'/('frontier_'+name+'.dat'))['data']
    assert not x.get('Quarantined',False)
    return x

def storage(world):
    boxes={}
    with (world/'region/r.3.3.mca').open('rb') as region:
        for x in (100,101):
            region.seek(4*((x%32)+32*(100%32)))
            loc=int.from_bytes(region.read(4),'big')
            region.seek((loc>>8)*4096)
            length=int.from_bytes(region.read(4),'big')-1
            assert 0<length<=(loc&255)*4096-5 and region.read(1)==b'\x02'
            chunk=nbtlib.File.parse(io.BytesIO(zlib.decompress(region.read(length))))
            for block in chunk['block_entities']:
                if block['y']==200:
                    boxes[int(block['x'])-1600,int(block['z'])-1600]=block
    return boxes

def count(box,kind):
    return sum(int(i['count']) for i in box['Items'] if i['id']==kind)

def audit(step):
    log=(root/(step+'.log')).read_text()
    assert 'All dimensions are saved' in log and 'Wave6 FAIL' not in log
    assert log.count('Wave6 PASS '+step+' ')==1
    assert all(line in evidence for line in log.splitlines() if 'Wave6 ' in line)
    world=root/(step+'-snapshot')/'world'
    boxes=storage(world)
    town,=data(world,'settlement_roster')['Towns']
    farm,=data(world,'fields')['Jobs']
    order,=data(world,'courier')['Orders']
    farmer=identity(farm['Farmer'])
    worker=identity(order['Worker'])
    assert farmer!=worker and 'farmer='+farmer in evidence and 'worker='+worker in evidence
    assert {identity(p['Npc']):p['Form'] for p in town['Settlers']}=={farmer:'INDEPENDENT',worker:'PRIVATE'}
    other,=farm['OtherBeds']
    assert farm['Cycles']==2 and farm['Soil']!=other['Soil']
    for bed in (farm,other):
        assert bed['Phase']=='DONE' and bed['Cycle']==2 and not bed['Cargo'] and not bed.get('Drops')
    assert count(boxes[7,4],'tfc:seeds/cabbage')==2
    assert not boxes[14,11]['Items']
    bid=order['Supply']
    assert identity(bid['Farmer'])==farmer and bid['Item']=='tfc:food/cabbage'
    assert bid['Unit']==bid['Ceiling']==3 and order['Count']==1 and order['Form']=='PRIVATE'
    assert 'order='+identity(order['Order']) in evidence
    store=boxes[25,7]
    marker=store['NeoForgeData']['FrontierCourier']
    assert identity(marker['Order'])==identity(order['Order'])
    account,=town['PrivateAccounts']
    assert identity(account['Person']['Npc'])==worker and account['Owed']==0
    assert account['Paid']+count(boxes[15,6],'numismatics:spur')==12
    if step=='provision':
        assert order['Phase']=='CARRYING' and not store['Items'] and marker['Step']=='Open'
        item=order['Cargo']
        assert item['id']==bid['Item'] and item['count']==1 and not town['Residents']
        assert f"creation_date:{int(item['components']['tfc:food']['creation_date'])}L" in evidence
        print('PASS two beds x two cycles, seeds=2, private cargo=1, supply price=3, pantry empty')
    else:
        assert order['Phase']=='DONE' and 'Cargo' not in order and marker['Step']=='Delivered'
        meal,=data(world,'kitchen')['Orders']
        resident,=town['Residents']
        cook=identity(meal['Cook'])
        assert identity(resident['Npc'])==cook and cook not in (farmer,worker) and 'cook='+cook in evidence
        assert meal['Phase']=='DONE' and 'Cargo' not in meal
        ticket=store['NeoForgeData']['FrontierKitchen']
        assert ticket['Phase']=='DONE' and ticket['Served']==2 and identity(ticket['Order'])==identity(meal['Order'])
        assert count(store,'tfc:food/vegetables_soup')==2 and len(store['Items'])==2
        for soup in store['Items']:
            assert soup['components']['tfc:bowl']['id']=='tfc:ceramic/bowl'
            recipe=soup['components']['tfc:ingredients']
            assert sorted(part['id'] for part in recipe)==['tfc:food/cabbage','tfc:food/carrot','tfc:food/carrot']
            cabbage,=(part for part in recipe if part['id']=='tfc:food/cabbage')
            assert cabbage==data(root/'provision-snapshot'/'world','courier')['Orders'][0]['Cargo']
        print('PASS delivery and soup DONE, two servings with ceramic bowls, private pay',int(account['Paid']))
    return farmer,worker,identity(order['Order']),identity(bid['Lot'])

assert evidence.count('Wave6 maturity fixture sameBE=true')==4
assert one(r'sale refusedAt=2 paid=3 replay=RESERVED item=(.*) tick=')==one(r'PASS provision .*? cargo=(.*) tick=')==one(r'resumed .*? cargo=(.*) tick=')==one(r'delivered motion=\d+ item=(.*) tick=')
assert int(one(r'delivered motion=(\d+)'))>5
motion,elapsed=one(r'PASS serve cook=\S+ motion=(\d+) elapsed=(\d+) meals=2 farmer=3')
assert int(motion)>5 and int(elapsed)>=1500
assert audit('provision')==audit('serve')
print('PASS same seller, keeper, order, lot and dated cabbage across restart, cook motion',motion,'elapsed',elapsed)
