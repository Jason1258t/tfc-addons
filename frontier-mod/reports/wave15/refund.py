# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Cross-check a K13 run against the saved MCA, wallet and restaurant files."""
from pathlib import Path
import runpy
import sys
import re
import json

if not __debug__:
    raise RuntimeError("Run without -O")
job=sys.argv[1]
assert re.fullmatch(r'\d{8}-\d{6}-[a-f0-9]{4}',job)
d=Path.home()/'.cache/tfc-plans/stand-queue'/job
summary=(d/'summary.txt').read_text()
assert 'Приёмка: ПРОЙДЕНА.' in summary and 'мир: копия 20261228-200528-243f' in summary
line,=[x for x in (d/'rcon.txt').read_text().splitlines() if x.startswith('FRONTIER K13 PASS ')]
r=dict(x.split('=',1) for x in line.split()[3:] if '=' in x)
assert r['mode'] in ('paid','eating') and r['phase']=='SPOILED' and r['consumed']=='0'
w=d/'world'
util=runpy.run_path(str(Path(__file__).resolve().parents[1]/'wave8/worlds.py'))
identity=util['identity']
b=util['storage'](w)
soup,=b[25,7]['Items']
assert soup['id']=='tfc:food/vegetables_soup' and soup['count']==1
c=soup['components']
assert c['tfc:food']['creation_date']==-4
assert c['tfc:bowl']['id']=='tfc:ceramic/bowl' and c['tfc:bowl']['count']==1
assert all(x['id']=='numismatics:spur' for x in b[2,4]['Items'])
treasury=sum(int(x['count']) for x in b[2,4]['Items'])
assert treasury==int(r['treasury'])==122 and int(r['till'])==0
pay=util['data'](w,'settlement_payroll')
wallet,=[x for x in pay['Wallets'] if identity(x['Npc'])==r['worker']]
entry,=wallet['Lunches']['Receipts']
assert entry['Refunded']==1 and identity(entry['Receipt'])==r['receipt']
assert entry['Price']==int(r['refunds'])==int(r['wallet'])==6
a,=[x for x in pay['Accounts'] if identity(x['Npc'])==r['worker']]
assert a['Paid']==wallet['WageFloor']==6 and a['Advance']==6
folder=w/'data/frontier_restaurant'
meal=identity(entry['Meal'])
event=identity(entry['SpoiledAt'])
base=meal+'-'+str(int(entry['Portion']))
for suffix in ('.sale','.return','.spoiled-'+event):
    assert (folder/(base+suffix)).read_text().split()==[r['worker'],r['receipt']]
due=(folder/(r['receipt']+'.due')).read_text()
assert (folder/(r['receipt']+'.debit')).read_text()==due
assert due.split()[1:6]==[r['worker'],'false',meal,r['receipt'],event]
assert due.split()[-1]=='6' and len(list(folder.glob('*.debit')))==1
print(json.dumps(dict(job=job,mode=r['mode'],receipt=r['receipt'],refunded=int(entry['Price']),
                      bowlInSoup=True,foodDate=-4,treasury=treasury,till=0,consumed=0),indent=2))
