"""Read-only receipt audit. A saved parent alone is never a successful reload."""
from pathlib import Path
import re
import sys
from uuid import UUID

from absence_1198 import parent
from candidate import require, sha
from treasury_1205 import plan, read

JOB = r'\d{8}-\d{6}-[0-9a-f]{4}'


def events(raw, marker, previous=None, prefix='FRONTIER HOME18 ', source_class='Home18'):
    rows=[s for s in raw.splitlines() if s.startswith('[')]
    require(not any('ASSERTFAIL' in s or 'MixinApplyError' in s for s in rows),'failed run')
    results=[(i,s) for i,s in enumerate(rows) if prefix in s and ' tick=' not in s]
    require(len(results)==1,'missing or duplicate result')
    i,line=results[0]
    source,body=line.split(prefix,1)
    require('[Server thread/INFO]' in source and f'frontier.devtest.{source_class}:tick:' in source,'wrong source')
    match=re.fullmatch(re.escape(marker)+r'([0-9a-f-]{36})',prefix+body)
    require(match,'unexpected balance, contract or outcome')
    worker=UUID(match[1])
    require(worker.int and (previous is None or worker==previous),'wrong worker')
    stop=[n for n,s in enumerate(rows) if s.endswith('Stopping server')]
    saved=[n for n,s in enumerate(rows) if s.endswith('All dimensions are saved')]
    require(len(stop)==len(saved)==1 and i<stop[0]<saved[0],'missing or out-of-order shutdown')
    return worker


def audit(paths,spec=None,prefix='FRONTIER HOME18 ',source_class='Home18'):
    require(len(paths) in (4,8),'one or two complete groups')
    if spec is None:
        spec=plan()
    first=spec['steps'][0]['name']
    accepted={}
    worker=None
    for i in range(len(paths)//4):
        req,receipt,meta,log=paths[i*4:i*4+4]
        step=spec['steps'][i]
        query=read(req)
        record=meta.read_text()
        raw=log.read_text()
        match=re.match(r'Задание ('+JOB+') ',receipt.read_text())
        require(match,'job receipt')
        job=match[1]
        require(record.startswith('Задание '+job+' ') and 'Задание '+job+', журнал latest:' in raw
                and query['requestKey']==step['key'] and step['key'] in record
                and spec['manifest'] in record and query['snapshot']==spec['snapshot'] and spec['snapshot'] in record
                and query['kind']=='server' and query['commands']==step['commands'] and query['failOn']==step['failOn']
                and query['resultMode']=='metadata' and 'Приёмка: ПРОЙДЕНА.' in record,'request or result')
        check=dict(mods=spec['mods'],save=step['saveWorld'])
        if i:
            origin=accepted[first][0]
            require(origin!=job and 'после задания '+origin in record and 'levelType' not in query,'wrong copy')
            check['world']=first
        else:
            require(query['levelType']==spec['levelType'] and 'после задания ' not in record,'fresh flat world')
        parent(check,accepted,query,record)
        worker=events(raw,step['expect'][0],worker,prefix,source_class)
        accepted[step['name']]=(job,step['saveWorld'])
        print(step['name'],job,'uuid',worker,'request SHA256',sha(req))


if __name__=='__main__':
    if len(sys.argv) not in (5,9):
        raise SystemExit('treasury_receipt.py request.json receipt.txt metadata.txt markers.txt [second group of four]')
    audit(list(map(Path,sys.argv[1:])))
