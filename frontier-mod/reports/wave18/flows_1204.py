"""Reconcile bounded money flows from accepted service jobs. No stand calls or modelled costs."""
from pathlib import Path
import json
import re
from zipfile import ZipFile

from receipts import FILES, HERE, read, require, sha
from candidate import ROOT
from economy_1204 import PATH, COINS, audit


def lines(label, job, parent, rev, prefix):
    proof=FILES/(label+'.proof.json')
    report=HERE/('probe_receipts.txt' if label.startswith('probe-') else 'receipts.txt')
    key=label.removeprefix('probe-')+' '+job+' '
    require([row.split()[-1] for row in report.read_text().splitlines() if row.startswith(key)]==[sha(proof)],'proof')
    p=read(proof)
    require(p['job']==job and p['parent']==parent and p['verdict']=='passed' and p['scenario']
            and p['head']==read(HERE/(rev+'.json'))['commit'],'chain '+label)
    name=label+'.markers.txt'
    require(name in p['checked'] and all(Path(k).name==k and sha(FILES/k)==v for k,v in p['checked'].items()),'inputs')
    raw=(FILES/name).read_text()
    require('Задание '+job+', журнал latest:' in raw,'source')
    return [s.split(prefix,1)[1] for s in raw.splitlines() if s.startswith('[') and prefix in s]


def deposits(rows):
    require(len(rows)==9,'steps')
    values={}
    for name,row in zip(('initial','cash','cash-repeat','insufficient','foreign','card','card-repeat','withdrawn'),rows):
        m=re.fullmatch(name+r' bank=(\d+)\+(\d+) wallet=(\d+)',row)
        require(m,'step '+name)
        values[name]=tuple(map(int,m.groups()))
    require(values['initial']==values['withdrawn']==(0,0,66) and all(sum(v)==66 for v in values.values()),'conservation')
    require(values['cash']==values['cash-repeat']==values['insufficient']==values['foreign']
            and values['card']==values['card-repeat'],'repeat or rejection changed cash')
    # A starts with one cog, B with two spur. B retains all physical change before withdrawal.
    paid_to_a=values['cash'][0]-COINS['cog']
    paid_to_b=values['card'][1]-values['cash'][1]
    require(values['cash']==(65,0,1) and values['card']==(48,17,1),'before withdrawal')
    net_b=2*COINS['bevel']+2*COINS['spur']-2*COINS['spur']
    net_a=3*COINS['sprocket']-COINS['cog']
    require(net_a==-net_b and paid_to_b-paid_to_a==net_b and
            rows[-1]==f'PASS mass=66 wallet=2spur+2bevel+3sprocket bank=0+0 gross={paid_to_a+paid_to_b} net={net_b} foreign=blocked repeat=blocked','transfers')
    return f'83c0 transfers B->A={paid_to_a} A->B={paid_to_b} gross={paid_to_a+paid_to_b} delta_A={net_a} delta_B=+{net_b} issued=0'


def catalog(rev):
    main=read(HERE/(rev+'.json'))['main']
    file=ROOT/'build/wave18'/rev/next(iter(main))
    require(sha(file)==main[file.name],'main '+rev)
    with ZipFile(file) as jar:
        return jar.read(PATH)


def meals_and_trade():
    first='20261230-132006-e099'
    a=lines('guide-start',first,None,'57194e4d','FRONTIER GUIDEPAIR ')
    b=lines('guide-resume','20261230-132708-8444',first,'57194e4d','FRONTIER GUIDEPAIR ')
    require(len(a)==len(b)==2 and re.fullmatch(r'SAVED actors=2 P7=done yard=II gallery=8 trades=2 wage=64 reserve=64 meals=12 foreign=blocked ticks=\d+',a[1]),'start')
    require(b[0]=='reload=II P7=kept personal=blocked reserved=12' and
            re.fullmatch(r'PASS reload=II actors=2 P7=kept guestBook=empty guest=6 till=18 bowl=returned replay=blocked ticks=\d+',b[1]),'resume')
    require(catalog('57194e4d')==catalog('8a95ac2e')==catalog('c43e17af'),'catalog changed')
    market=json.loads(catalog('57194e4d'))
    list(audit(market))
    # GrowthD4.trade and SalesD3.take use the first two broker slots, in order, with injected input stacks.
    lots=[lot for lot in market['lots'] if lot['role']=='broker' and lot['maxUsesByTier'][0]][:2]
    require([row['slot'] for row in lots]==['broker_1','broker_2'] and
            all(row['direction']=='player_sells' for row in lots),'unexpected offers')
    print('e099 two broker payouts from catalog (supplied inputs)',[row['priceSpur'] for row in lots],
          'gross='+str(sum(row['priceSpur'] for row in lots)),'production_cost=unknown net=unknown')
    print('e099->8444 meals till=12->18 paid=12+6 payroll=64 reserve=64 (separate accounts) net=unknown')


if __name__=='__main__':
    print(deposits(lines('probe-economy','20261230-155510-83c0',None,'8a95ac2e','FRONTIER DEPOSIT18 ')))
    meals_and_trade()
