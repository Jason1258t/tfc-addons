# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Audit an optional continuation of the accepted survey. Validate the first meal before scheduling eat."""
from pathlib import Path
import runpy
import sys
if not __debug__ or len(sys.argv) not in (2,3):
    raise RuntimeError("supply the PAID job, optionally followed by the RESUMED job")
root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans/stand-queue'
common=runpy.run_path(str(root.parent/'wave8/worlds.py'))
identity,data,storage,count=[common[k] for k in ('identity','data','storage','count')]
shared=runpy.run_path(str(root.parent/'wave8/evidence.py'))
line,value=[shared[k] for k in ('line','value')]
parent='20261228-192420-1281'
worker=value(line((root.parent/'wave12/route/resume.txt').read_text(),'T2 RESUME PASS'),'worker')
digests=[h.split()[0] for h in (root.parent/'wave12/travel.txt').read_text().splitlines()[1:3]]
assert len(digests)==2 and all(len(h)==64 for h in digests)
out={}
for i,job in enumerate(sys.argv[1:]):
    folder=cache/job
    summary=(folder/'summary.txt').read_text().rstrip()
    log=(folder/'rcon.txt').read_text().rstrip()
    assert job in summary and 'ПРОЙДЕНА' in summary and 'ASSERTFAIL' not in log
    assert 'копия '+parent in summary and all(h in summary for h in digests)
    row=line(log,['K5 PAID','K5 RESUMED'][i])
    assert worker==value(row,'worker') and 'replay=stable' in row
    assert 'wages=64 survey=4 surveySpent=4 wageSpent=2 balance=62 treasury=128 till=6 sold=1 soup=1' in row
    assert (int(value(row,'eatingTicks'))>0 if i else float(value(row,'walk'))>.2)
    w=folder/'world'
    b=storage(w)
    assert count(b[12,11],'numismatics:spur')==128 and count(b[23,9],'numismatics:spur')==6
    assert count(b[23,9],'tfc:ceramic/bowl')==i and count(b[23,9],'tfc:food/vegetables_soup')==1
    trips={identity(x['Id']):x for x in data(w,'territory')['Expeditions'] if identity(x['Worker'])==worker}
    assert len(trips)==2
    cancelled=trips['00000000-0000-0009-0000-000000000001']
    assert cancelled['Phase']=='CANCELLED' and not cancelled['Paid'] and not cancelled['Held']
    claim=trips['00000000-0000-0009-0000-000000000002']
    assert claim['Phase']=='APPROVED' and claim['Paid']==4 and not claim['Held']
    pay=data(w,'settlement_payroll')
    account,=[x for x in pay['Accounts'] if identity(x['Npc'])==worker]
    wallet,=[x for x in pay['Wallets'] if identity(x['Npc'])==worker]
    assert account['Paid']==64 and account['Owed']==account['Unpaid']==0
    assert wallet['SurveySpent']==4 and wallet['WageFloor']==account['Paid'] and wallet['SurveyFloor']==claim['Paid']
    meals=wallet['Lunches']
    receipt,=meals['Receipts']
    assert identity(receipt['Receipt'])==value(row,'receipt') and receipt['Price']==6
    assert meals['Phase']==['PAID','DONE'][i] and ('Dish' in meals)==(not i)
    if not i:
        assert meals['Dish']['id']=='tfc:food/vegetables_soup' and meals['Dish']['count']==1
        check=identity(receipt['Receipt'])
        assert identity(meals['Dish']['components']['minecraft:custom_data']['FrontierMeal'])==check
    assert check==identity(receipt['Receipt']) and account['Paid']+claim['Paid']-receipt['Price']==62
    out[['meal','eat'][i]]=summary+'\n'+log+'\n'
    parent=job
for key,result in out.items():
    (root/('k5-'+key+'.txt')).write_text(result)
print('PASS K5',worker,check,'balance=62','returned='+str(i))
