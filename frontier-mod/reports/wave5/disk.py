# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Independent read of a stopped SupplyTest world: saved orders, endpoints and payroll."""
import io
import sys
import uuid
import zlib
from pathlib import Path
import nbtlib

root=Path(sys.argv[1])
world=root/'world'
log=(root/'evidence.txt').read_text()

def identity(field):
    return str(uuid.UUID(bytes=b''.join(int(i).to_bytes(4,'big',signed=True) for i in field)))

def data(name):
    record=nbtlib.load(world/'data'/('frontier_'+name+'.dat'))['data']
    assert not record.get('Quarantined',False)
    return record

field,=data('fields')['Jobs']
order,=data('courier')['Orders']
town,=data('settlement_roster')['Towns']
account,=town['PrivateAccounts']
pickup=root.name=='pickup-check'
farmer,=(person for person in town['Settlers'] if person['Form']=='INDEPENDENT')
assert len(town['Settlers'])==(2 if pickup else 1)
assert 'worker='+identity(order['Worker']) in log and 'order='+identity(order['Order']) in log
assert identity(order['Worker'])==identity(account['Person']['Npc'])
assert order['Count']==1 and 'Reserved' not in order and order['Form']=='PRIVATE'
assert account['Owed']==0
if pickup:
    assert order['Phase']=='CARRYING' and account['State']=='ACTIVE' and account['Paid']==0
    worker,=(person for person in town['Settlers'] if person['Form']=='PRIVATE')
    assert identity(worker['Npc'])==identity(order['Worker'])
else:
    assert order['Phase']=='DONE' and 'Cargo' not in order
    assert account['State']=='CLOSED' and account['Paid']==2
assert not town['Residents'] and farmer['Form']=='INDEPENDENT'
assert identity(field['Farmer'])==identity(farmer['Npc']) and 'farmer='+identity(field['Farmer']) in log
assert field['Phase']=='DONE' and not field['Cargo'] and not field.get('Drops')
assert field['Food']>0 and field['Seeds']==1

boxes={}
with (world/'region/r.3.3.mca').open('rb') as region:
    for x in (100,101):
        region.seek(4*((x%32)+32*(100%32)))
        loc=int.from_bytes(region.read(4),'big')
        region.seek((loc>>8)*4096)
        length=int.from_bytes(region.read(4),'big')-1
        assert 0<length<=(loc&255)*4096-5 and region.read(1)==b'\x02'
        level=nbtlib.File.parse(io.BytesIO(zlib.decompress(region.read(length))))
        for block in level['block_entities']:
            if block['id']=='minecraft:chest' and block['y']==200:
                boxes[int(block['x'])-1600,int(block['z'])-1600]=block

source=boxes[14,11]
target=boxes[25,7]
cash=boxes[15,6]
farm=boxes[7,4]
city=boxes[12,11]
assert not source['Items'] and not city['Items']
for box,step in ((source,'Taken'),(target,'Open' if pickup else 'Delivered')):
    receipt=box['NeoForgeData']['FrontierCourier']
    assert identity(receipt['Order'])==identity(order['Order']) and receipt['Step']==step
pay=cash['NeoForgeData']['FrontierPrivate']
assert identity(pay['Contract'])==identity(account['Person']['Contract'])
assert int(pay['Paid'])==int(account['Paid'])
if pickup:
    assert not target['Items']
    item=order['Cargo']
else:
    item,=target['Items']
assert item['id']=='tfc:food/cabbage' and item['count']==1
date=int(item['components']['tfc:food']['creation_date'])
assert date>=0 and f'creation_date:{date}L' in log
money,=cash['Items']
assert money['id']=='numismatics:spur' and money['count']==1
assert sum(int(i['count']) for i in farm['Items'] if i['id']=='tfc:food/cabbage')+1==int(field['Food'])
assert sum(int(i['count']) for i in farm['Items'] if i['id']=='tfc:seeds/cabbage' and i['Slot']==1)==1
if pickup:
    print('PASS disk NBT at shutdown, active employee, one cabbage in transit with TFC creation date',date,'both endpoints empty, treasury=0')
    sys.exit(0)
print('PASS disk NBT, saved field and delivery DONE, one seed,',int(field['Food'])-1,'retained, one delivered with TFC creation date',date)
print('PASS disk NBT, independent household and closed contract, paid=2 owed=0 personal chest=1 treasury=0')
