# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Verify both forks of one frozen K7/K8 run. Use the existing stand cache."""
from pathlib import Path
import hashlib
import json
import runpy
import sys

if not __debug__:
    raise RuntimeError('Run without -O')
root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans/addon-stand'/sys.argv[1]
common=runpy.run_path(str(root.parent/'wave8/worlds.py'))
identity,data,storage,count=[common[k] for k in ('identity','data','storage','count')]
v=json.loads((cache/'verdict.json').read_text())
c=json.loads((cache/'candidate.json').read_text())
assert v['ok'] and v['chain']==c['chain'] and c['chain'] in ('frontier-k7','frontier-k8')
assert v['git']==c['git'] and not v['git']['dirty']
worker=c['chain']=='frontier-k8'
name='k8' if worker else 'k7'
record={'git':c['git'],'steps':[]}
for k in ('main','devtest'):
    digest=hashlib.sha256((cache/c[k]['file']).read_bytes()).hexdigest()
    assert digest==v[k]['sha256']==c[k]['sha256']
    record[k]=digest
proof={}
for i,(key,job,step) in enumerate(zip(['start','resume','expired'],c['jobs'],v['steps'],strict=True)):
    assert step['step']==key==job['step'] and step['job']==job['job'] and step['ok'] and not step['fails']
    assert job['worldJob']==(None if not i else c['jobs'][0]['job'])
    folder=cache/'evidence'/key
    rcon=(folder/'rcon.txt').read_text().rstrip()
    summary=(folder/'summary.txt').read_text().rstrip()
    assert 'ASSERTFAIL' not in rcon and 'ПРОЙДЕНА' in summary
    assert all(record[k] in summary for k in ('main','devtest'))
    marker=('WAITING' if worker else 'FIRST','RESUMED','EXPIRED')[i]
    assert f'FRONTIER {name.upper()} {marker}' in rcon
    world=folder/'world'
    boxes=storage(world)
    counter,pot=boxes[25,7],boxes[25,3]
    assert counter['id']=='minecraft:chest' and pot['id']=='tfc:pot'
    rows=data(world,'kitchen')['Orders']
    orders=[r for r in rows if r['Phase']=='DONE']
    assert all(r['Phase'] in ('DONE','CANCELLED') and not r.get('PotHeld') for r in rows)
    assert len(orders)==(2 if not worker and i==1 else 1)
    first=orders[0]
    single=first['Reservation']
    assert single['Price']==6 and single['Single'] and bool(single.get('Worker'))==worker
    current=[identity(first[k]) for k in ('Cook','Order','Town','Owner')]+[identity(single[k]) for k in ('Buyer0','Receipt0')]
    if not i:
        original=current
        record['cook'],record['order'],record['town'],record['owner'],record['buyer'],record['ticket']=current
    assert current==original and (current[3]!=current[4])==worker
    sales=[0,1,0][i] if worker else [1,2,1][i]
    assert sum(int(r.get('Issued',0)) for r in orders)==sales
    assert count(counter,'numismatics:spur')==sales*6
    assert count(counter,'tfc:ceramic/bowl')==int(worker and i==1)
    assert count(counter,'tfc:food/vegetables_soup')==int(i==2 or worker and not i)
    if not worker:
        vessel,=[s for s in counter['Items'] if s['id']=='tfc:ceramic/vessel']
        assert vessel['count']==1 and not vessel.get('components')
    if i==2:
        waste,=[s for s in counter['Items'] if s['id']=='tfc:food/vegetables_soup']
        assert waste['components']['tfc:food']['creation_date']==-4
    for ingredient in ('tfc:wood/log/oak','tfc:food/carrot','tfc:food/cabbage'):
        assert count(counter,ingredient)==0
    seal='FrontierPotReserve'
    link=counter['NeoForgeData'].get(seal)
    if worker or not i:
        soup=pot['output']['item']
        assert soup['id']=='tfc:food/vegetables_soup' and soup['count']==1
        mark=soup['components']['minecraft:custom_data'][seal]
        assert identity(link['Order'])==identity(mark['Order'])==record['order']
        assert identity(link['Seal'])==identity(mark['Seal'])
        if not i:
            record['created']=int(mark['Created'])
            record['seal']=identity(mark['Seal'])
            assert record['created']>=0
        assert mark['Created']==record['created'] and identity(mark['Seal'])==record['seal']
        if i!=2:
            assert soup['components']['tfc:food']['creation_date']==record['created']
            clean=soup.copy()
            clean['components']=soup['components'].copy()
            del clean['components']['minecraft:custom_data']
            assert clean==link['Original']
    else:
        assert link is None and 'output' not in pot
        assert bool(first.get('PotDiscarded'))==(i==2)
        if i==1:
            assert identity(orders[1]['FromPot'])==record['order']
            assert identity(orders[1]['Reservation']['Receipt0'])!=record['ticket']
            assert 'date='+str(record['created'])+' ' in rcon
    if worker:
        p=data(world,'settlement_payroll')
        account,=[r for r in p['Accounts'] if identity(r['Npc'])==record['buyer']]
        wallet,=[r for r in p['Wallets'] if identity(r['Npc'])==record['buyer']]
        assert account['Paid']==account['Advance']==6 and account['Unpaid']==account['Owed']==0
        assert count(boxes[2,4],'numismatics:spur')==122
        meals=wallet['Lunches']
        assert meals['Phase']==('WALKING' if not i else 'DONE') and 'Dish' not in meals
        assert len(meals['Receipts'])==int(i!=2)
        if i!=2:
            check,=meals['Receipts']
            assert check['Reserved'] and check['Price']==6
            assert identity(check['Receipt'])==record['ticket'] and identity(check['Meal'])==record['order']
        assert int(first.get('Discarded',0))==int(i==2)
    proof[key]=summary+'\n'+rcon+'\n'
    record['steps'].append({k:job[k] for k in ('step','job','worldJob')} | {'sales':sales,'till':6*sales})
target=root/name
target.mkdir(exist_ok=True)
for key,result in proof.items():
    (target/(key+'.txt')).write_text(result)
(target/'receipt.json').write_text(json.dumps(record,indent=2)+'\n')
print('PASS',name,record['order'],record['created'],[s['till'] for s in record['steps']])
