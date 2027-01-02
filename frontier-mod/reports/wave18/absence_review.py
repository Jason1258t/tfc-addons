"""Reconcile successive check and release commands without altering the frozen plan."""
from datetime import datetime
import re
from absence_1198 import COHORT, PREFIX, require, verify as original


def verify(lines, step):
    if step['name'] not in {'nonumback','noeasyback','neitherback'}:
        return original(lines,step)
    require(step['cmd']==['sleep 10',PREFIX+'check','sleep 15',PREFIX+'check',PREFIX+'release']
            and not step['save'] and step['world']==step['name'][:-4], 'wrong back plan')
    require('ASSERTFAIL' not in lines, 'scenario failure')
    rows=[row for row in lines.splitlines() if 'FRONTIER VISIT18 ' in row and 'FRONTIER VISIT18 id=' not in row]
    require(len(rows)==3,'expected two checks and one release')
    stamps=[]
    ticks=[]
    for row,event in zip(rows,['check '+COHORT,'check '+COHORT,'release fixtureTickets=0']):
        prefix,body=row.split('FRONTIER VISIT18 ',1)
        stamp=re.match(r'^\[(\d\d[A-Za-z]{3}\d{4} \d\d:\d\d:\d\d\.\d{3})\] \[Server thread/INFO\]',prefix)
        match=re.fullmatch(re.escape(event)+r' tick=(\d+)',body)
        require(stamp and match and 'VisitProbe18:' in prefix, 'wrong event or source')
        stamps.append(datetime.strptime(stamp[1],'%d%b%Y %H:%M:%S.%f'))
        ticks.append(int(match[1]))
    require(ticks[1]-ticks[0]>=200 and stamps[1]>stamps[0], 'check interval')
    # A release is not a third sample. Adjacent RCON commands can share one server tick.
    require(ticks[2]>=ticks[1] and stamps[2]>=stamps[1], 'release before check')
    require(ticks[2]>ticks[1] or stamps[2]>stamps[1], 'no distinct release time')
    return ticks
