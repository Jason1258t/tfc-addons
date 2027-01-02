"""Audit a saved handover, optionally followed by handback. Never submits jobs."""
import re
import sys
from pathlib import Path
from uuid import UUID

from absence_1198 import parent
from postal_1245 import plan, read, require, CONFIG_MARK

PAIR=r'worker=([0-9a-f-]{36}) cart=([0-9a-f-]{36})'
PREFIX='FRONTIER COUNTER18 '


def events(raw, restore=False, previous=None):
    rows=[s for s in raw.splitlines() if s.startswith('[')]
    require(not any('ASSERTFAIL' in s or 'MixinApplyError' in s for s in rows),'failed run')
    trace=[]
    for line in rows:
        if PREFIX in line:
            source,body=line.split(PREFIX,1)
            require(' [Server thread/INFO]' in source and
                    ('MailTowT18:' in source or 'PizzaCounterT18:' in source),'wrong source')
            trace.append(body)
    def take(pattern):
        require(bool(trace),'missing '+pattern)
        body=trace.pop(0)
        match=re.fullmatch(pattern,body)
        require(match,'unexpected marker '+body)
        return match.groups()
    def state(stage,pulling,tick):
        take('tow state='+stage+' pulling='+pulling+' drawn='+pulling+
             r' mobLookup=true cartLookup=true mobAlive=true cartAlive=true passenger=false d2=[0-9.E+-]+'
             r' inventory=10/empty=true kit=.+ tick='+str(tick))
    if restore:
        require(previous is not None,'missing parent identity')
        state('linked','true',155)
        take(re.escape(CONFIG_MARK))
        pair=take('PASS tow=reload issued=2 foreign=blocked replay=blocked paid=112 xp=2 '+PAIR)
        require(pair==previous,'wrong worker or cart after reload')
    else:
        take(re.escape(CONFIG_MARK))
        state('before','false',155)
        pair=take('tow predicates canPull=false canBePulledBy=false saddleable=false tame=\\S+ mob=\\S+ type=easy_npc:humanoid '+PAIR)
        take('handover unsigned=blocked foreignAttached=1 foreignOffer=blocked')
        take('handover owner=attached offered=1 released=1')
        take('handover confirmed=1 foreign=blocked replay=blocked transfer=blocked')
        state('after','true',159)
        links=take('tow linked '+PAIR+r' receipts=([0-9a-f-]{36}),([0-9a-f-]{36})')
        require(pair==links[:2] and len({UUID(s) for s in links})==4,'wrong linked identities')
        for tick in range(200,2600,200):
            if trace and trace[0].startswith('tow state=linked '):
                state('linked','true',tick)
            else:
                break
        motion,*saved=take(r'SAVED tow=hand paired=2 paid=112 xp=2 displacedTicks=(\d+) '+PAIR)
        require(int(motion)>=2 and tuple(saved)==pair,'movement or saved pair')
    require(not trace,'extra events')
    return pair


def audit(paths):
    spec=plan()
    accepted={}
    pair=None
    for i in range(len(paths)//4):
        req,receipt,meta,log=paths[i*4:i*4+4]
        step={**spec['steps'][i],'mods':spec['mods']}
        name=step['name']
        query=read(req)
        record=meta.read_text()
        raw=log.read_text()
        job=re.match(r'Задание (\d{8}-\d{6}-[0-9a-f]{4}) ',receipt.read_text())[1]
        require(record.startswith('Задание '+job+' ') and 'Задание '+job+', журнал latest:' in raw and
                query['requestKey']=='FR18-HITCH-c43e17af-01-'+name and query['requestKey'] in record and
                spec['manifest'] in record and query['snapshot']==spec['snapshot'] and spec['snapshot'] in record and
                query['kind']=='server' and query['commands']==step['cmd'] and query['failOn']==step['failOn']
                and query['resultMode']=='metadata' and 'Приёмка: ПРОЙДЕНА.' in record,'request or result')
        if i:
            origin=accepted['handover'][0]
            require(origin!=job and 'после задания '+origin in record and 'levelType' not in query,'wrong copy')
        else:
            require(query['levelType']==spec['levelType'],'wrong world')
        parent(step,accepted,query,record)
        pair=events(raw,i==1,pair)
        accepted[name]=(job,step['save'])
        print(name,job,*pair)


if __name__=='__main__':
    if len(sys.argv) not in (5,9):
        raise SystemExit('hitch_receipt.py request.json receipt.txt metadata.txt markers.txt [second group of four]')
    audit(list(map(Path,sys.argv[1:])))
