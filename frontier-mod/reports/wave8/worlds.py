# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Audit saved worlds returned by the stand, including the actual region files."""
import io
from pathlib import Path
import re
import sys
import uuid
import zlib

import nbtlib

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

def contents(items,kind):
    return sum(int(i['count']) for i in items if i['id']==kind)

def audit(root):
    cabbage='tfc:food/cabbage'
    seed='tfc:seeds/cabbage'
    soup='tfc:food/vegetables_soup'
    bowl='tfc:ceramic/bowl'
    spur='numismatics:spur'
    previous=None
    lunch=None
    for step in ('sow','harvest','pay','eat'):
        folder=root[step] if isinstance(root,dict) else root/'evidence'/step
        world=folder/'world'
        boxes=storage(world)
        text=(folder/'rcon.txt').read_text()
        job,=data(world,'fields')['Jobs']
        lane,=data(world,'sowing')['Orders']
        beds=[job,*job['OtherBeds']]
        field,=(p for p in data(world,'territory')['Parcels'] if p['Use']=='FIELD')
        current=identity(job['Farmer']),identity(job['Order']),identity(field['Id'])
        assert not previous or previous==current
        previous=current
        farmer,order,parcel=current
        assert identity(field['Operator'])==identity(lane['Farmer'])==farmer
        assert identity(lane['Order'])==order and lane['Remaining']==0 and lane['Phase']=='DONE'
        assert len(beds)==12 and len(field['Cells'])==36 and field['State']=='ACTIVE'
        assert {int(b['Soil'])+dy for b in beds for dy in (-1,0,1)}==set(map(int,field['Cells']))
        crops=[b for b in boxes.values() if b['id']=='tfc:crop']
        farm=boxes[7,4]
        if step=='sow':
            assert len(crops)==11 and sum(b['Phase']=='GROW' for b in beds)==11
            carrier,=(b for b in beds if b['Phase']=='RETURN')
            for crop in crops:
                marker=crop['components']['minecraft:custom_data']['FrontierDrillOrder']
                assert identity(marker)==order
            assert contents(carrier['Cargo'],cabbage)==carrier['Food']>0
            assert contents(carrier['Cargo'],seed)==carrier['Seeds'] and not farm['Items']
            print('PASS sow',farmer,order,'11 saved plants stamped, cargo',int(carrier['Food']),int(carrier['Seeds']))
            continue
        assert not crops and all(b['Phase']=='DONE' and not b['Cargo'] for b in beds)
        assert count(farm,seed)==sum(int(b['Seeds']) for b in beds)
        if step=='harvest':
            assert 'parcel='+parcel in text
            assert count(farm,cabbage)+1==sum(int(b['Food']) for b in beds)
            date=int(re.search(r'creation_date:(\d+)L',text).group(1))
            print('PASS harvest',parcel,'36 protected cells, home',count(farm,cabbage),'seeds',count(farm,seed),'date',date)
            continue
        assert not data(world,'irrigation')['Sites']
        assert boxes[16,4]['id']=='minecraft:chest'
        assert 'FrontierPrivate' in boxes[16,4]['NeoForgeData']
        assert any(p['Use']=='STORAGE' and ((1616<<38)|(1604<<12)|200) in set(map(int,p['Cells']))
                   for p in data(world,'territory')['Parcels'])
        town,=data(world,'settlement_roster')['Towns']
        account,=town['PrivateAccounts']
        assert account['Paid']==6 and account['Owed']==0
        ledger=account['Lunches']
        ticket,=ledger['Receipts']
        assert ticket['Price']==6 and ledger['Phase']==('PAID' if step=='pay' else 'DONE')
        store=boxes[25,7]
        assert count(store,spur)==6 and count(store,soup)==1 and count(store,bowl)==int(step=='eat')
        delivery,=data(world,'courier')['Orders']
        meal,=data(world,'kitchen')['Orders']
        assert delivery['Phase']==meal['Phase']=='DONE' and not boxes[14,11]['Items']
        assert identity(delivery['Supply']['Farmer'])==farmer and delivery['Supply']['Unit']==3
        assert identity(delivery['Worker'])==identity(account['Person']['Npc'])
        assert identity(meal['Order'])==identity(ticket['Meal'])
        current=tuple(map(identity,(delivery['Worker'],delivery['Order'],meal['Order'],ticket['Receipt'])))
        assert not lunch or current==lunch
        lunch=current
        assert 'receipt='+current[-1] in text and 'worker='+current[0] in text
        dishes=[item for item in store['Items'] if item['id']==soup]
        if step=='pay':
            assert ledger['Dish']['id']==soup and ledger['Dish']['count']==1
            dishes.append(ledger['Dish'])
        else:
            assert 'Dish' not in ledger
        for dish in dishes:
            parts=dish['components']['tfc:ingredients']
            assert sorted(part['id'] for part in parts)==[cabbage,'tfc:food/carrot','tfc:food/carrot']
            veg,=(part for part in parts if part['id']==cabbage)
            assert int(veg['components']['tfc:food']['creation_date'])==date
        print('PASS',step,*current,'paid 6, spent 6, kitchen 6, soup 1, bowls',count(store,bowl),'date',date)

if __name__=='__main__':
    if not __debug__:
        raise RuntimeError('Run without -O')
    if len(sys.argv)==2:
        audit(Path(sys.argv[1]))
    else:
        assert len(sys.argv)==5
        audit(dict(zip(('sow','harvest','pay','eat'),
                   [Path.home()/'.cache/tfc-plans/stand-queue'/job for job in sys.argv[1:]])))
