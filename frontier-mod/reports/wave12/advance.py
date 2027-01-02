# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Reconcile both payroll records with the same physical treasury before and after payday."""
import hashlib
import json
from pathlib import Path
import runpy
import sys

if not __debug__:
    raise RuntimeError("Run without -O")
root=Path(__file__).resolve().parent
cache=Path.home()/'.cache/tfc-plans/addon-stand'/sys.argv[1]
v=json.loads((cache/'verdict.json').read_text())
c=json.loads((cache/'candidate.json').read_text())
assert v['chain']==c['chain']=='frontier-a1' and v['git']==c['git'] and not v['git']['dirty']
# This frozen run used an unescaped '+' in a regular expression. Retain the
# original verdict and require the literal marker below, plus both saved worlds.
legacy=cache.name=='frontier-a1-20261228-191836-f63fd5e9'
assert v['ok'] or legacy
world=runpy.run_path(str(root.parent/'wave8/worlds.py'))
identity,data,storage,count=[world[k] for k in ('identity','data','storage','count')]
shared=runpy.run_path(str(root.parent/'wave8/evidence.py'))
line,value,same=[shared[k] for k in ('line','value','same')]
record={'git':c['git'],'steps':[],'originalVerdict':v['ok']}
for k in ('main','devtest'):
    digest=hashlib.sha256((cache/c[k]['file']).read_bytes()).hexdigest()
    assert digest==v[k]['sha256']==c[k]['sha256']
    record[k]=digest
results,rows={},[]
parent=None
for i,(key,job,step) in enumerate(zip(['seed','resume'],c['jobs'],v['steps'],strict=True)):
    assert step['step']==key==job['step'] and step['job']==job['job']
    if legacy and not i:
        assert step['job']=='20261228-191842-dd2e'
        assert step['fails']==['в ответах RCON есть /advances=12+64 treasury=52/']
        record['originalFails']=step['fails']
    else:
        assert step['ok'] and not step['fails']
    assert job['worldJob']==parent
    parent=job['job']
    folder=cache/'evidence'/key
    rcon=(folder/'rcon.txt').read_text().rstrip()
    summary=(folder/'summary.txt').read_text().rstrip()
    assert 'ASSERTFAIL' not in rcon and 'ПРОЙДЕНА' in summary
    assert all(record[k] in summary for k in ('main','devtest'))
    report=line(rcon,'A1 '+key.upper()+' PASS')
    assert ['advances=12+64 treasury=52','payroll=52+0 wallets=64+64 treasury=0'][i] in report
    rows.append(report)
    accounts=data(folder/'world','settlement_payroll')
    assert accounts['Schema']==3
    table={identity(x['Npc']):x for x in accounts['Accounts']}
    assert len(table)==2 and value(report,'worker')!=value(report,'second')
    for name,advance in [('worker',12),('second',64)]:
        row=table[value(report,name)]
        assert row['Advance']==advance and row['Paid']==(64 if i else advance)
        assert row['Day']-row['AdvanceDay']==i and row['Owed']==row['Unpaid']==0
    cash=storage(folder/'world')[12,11]
    assert count(cash,'numismatics:spur')==(0 if i else 52)
    assert count(cash,'numismatics:cog')==0 and sum(int(a['Paid']) for a in table.values()) + sum(
        int(item['count']) for item in cash['Items'])==128
    results[key]=summary+'\n'+rcon+'\n'
    record['steps'].append({k:job[k] for k in ('step','job','worldJob')})
same('worker',*rows)
same('second',*rows)
target=root/'a1'
target.mkdir(exist_ok=True)
for key,result in results.items():
    (target/(key+'.txt')).write_text(result)
(target/'receipt.json').write_text(json.dumps(record,indent=2)+'\n')
print("PASS A1 saved accounts 12+64 then 64+64, physical treasury 52 then 0, same two hires")
