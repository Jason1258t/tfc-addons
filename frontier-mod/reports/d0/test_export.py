"""Roundtrip approved previews, both full posts and a delta, with a stale approval control."""
import json
from pathlib import Path
import subprocess
import tempfile

here = Path(__file__).resolve().parent
def run(request, out, approved=None, success=True):
    path = out/'request.json'
    path.write_text(json.dumps(request))
    command = ['uv','run','--offline',here/'resolve.py',path,'--out',out]
    if approved:
        command += ['--approve',approved]
    result = subprocess.run(command,capture_output=True,text=True)
    assert (result.returncode==0)==success,(result.stdout,result.stderr)
    return result.stdout.splitlines()[0].split()[-1]

with tempfile.TemporaryDirectory() as work:
    out=Path(work)
    for name in ('reference','local','accent'):
        request=json.loads((here/f'{name}.json').read_text())
        approval=run(request,out)
        target=out/(approval+'.nbt')
        assert not target.exists()
        assert run(request,out,approval)==approval
        plan=json.loads((out/(approval+'.json')).read_text())
        assert len(plan['layout'])==170 and sum(plan['bill'].values())==168
        if name!='accent':
            assert target.read_bytes()==(here/f'{name}.nbt').read_bytes()
        else:
            assert plan['bill']['tfc:wood/planks/birch']==1
        print('PASS',name,approval)
    request=json.loads((here/'local.json').read_text())
    approval=run(request,out)
    request['degrees']=90
    run(request,out,approval,False)
    print('PASS stale approval')
    request['stock']['tfc:wood/log/maple']-=1
    short=run(request,out)
    run(request,out,short,False)
    assert not (out/(short+'.nbt')).exists()
    print('PASS strict deficit')
    first=json.loads((out/(approval+'.json')).read_text())
    request=json.loads((here/'local.json').read_text())
    request['built']=[dict(pos=p['cell']['pos'],state=p['state']) for p in first['layout']]
    request['stage']='II'
    request['stock']={request['rules']['sources'].get(key,key):n[3]
        for key,n in json.loads((here.parents[1]/'art/tradehouse/bill.json').read_text())['items'].items() if n[3]}
    approval=run(request,out)
    plan=json.loads((out/(approval+'.json')).read_text())
    assert sum(p['keep'] for p in plan['layout'])==170 and sum(plan['bill'].values())==398
    assert run(request,out,approval)==approval
    print('PASS local I -> II only 398 new',approval)

    # The wall in B/I has exactly sixteen planks. Exercise the player's adapter across JVM restarts.
    request=json.loads((here/'wall.json').read_text())
    maple='tfc:wood/planks/maple'
    birch='tfc:wood/planks/birch'
    approval=run(request,out)
    assert run(request,out,approval)==approval
    full=json.loads((out/(approval+'.json')).read_text())
    assert full['bill']==request['stock']
    accent=[p for p in full['layout'] if p['cell']['slot']=='sides']
    assert len(accent)==4 and all(p['state']['id']==maple for p in accent)
    assert sum(p['state']['id']==birch and p['cell']['role']=='wall' for p in full['layout'])==12
    request['built']=[dict(pos=p['cell']['pos'],state=p['state']) for p in accent[:3]]
    request['stock'][maple]=1
    approval=run(request,out)
    assert run(request,out,approval)==approval
    rest=json.loads((out/(approval+'.json')).read_text())
    assert rest['bill']==request['stock'] and sum(p['keep'] for p in rest['layout'])==3
    print('PASS I wall 12 birch + 4 maple, 3 kept + 1 new')
    del request['rules']['slots']['sides']
    request['stock'][maple]=0
    request['stock'][birch]=13
    locked=run(request,out)
    run(request,out,locked,False)
    assert json.loads((out/(locked+'.json')).read_text())['bill'][maple]==1
    request['rules']['mix']=['sides']
    mixed=run(request,out)
    assert run(request,out,mixed)==mixed
    mix=json.loads((out/(mixed+'.json')).read_text())
    assert mix['bill'][birch]==13 and maple not in mix['bill']
    print('PASS I wall lock after reload, extra birch used only with mix consent')
