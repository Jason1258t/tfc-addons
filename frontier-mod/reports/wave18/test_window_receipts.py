"""Synthetic parser tests only. No stand calls or live receipts."""
import gzip
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from candidate import sha
from allocation_1198 import summarize
from hitch_receipt import events, CONFIG_MARK
from absence_1198 import PREFIX
from absence_review import verify
from disk_receipt import COHORT, HERE, TARGET, validate, validate_carry
from recipe_evidence import ingest


class ReceiptTests(unittest.TestCase):
    def setUp(self):
        self.proc = '11111111-2222-4333-8444-555555555555'
        identities = (HERE/'seed-075d.txt').read_text().splitlines()[2:]
        def log(*events):
            return '\n'.join('[fixture] FRONTIER VISIT18 '+row for event in events
                              for row in (identities if event is None else [event]))
        first = 'check '+COHORT+' tick=300'
        self.disk = log(None, first, None, 'disk rows=6 retiring=0 process='+self.proc+' target=none',
                        f'checkpoint flushed=6 process={self.proc} target={TARGET} tick=301',
                        None, f'disk rows=6 retiring=1 process={self.proc} target={TARGET}',
                        f'readback verified=6 retiring=1 target={TARGET} process={self.proc} tick=302')
        self.carry = log(None, first, None, 'carry control=chest pickup=1 place=1',
                         'carry actor=foreign carrying=false source=Block{frontier:factoria_core} claims=3',
                         None, 'carry foreign=blocked private=kept roster=6 tick=301',
                         None, 'check '+COHORT+' tick=601', None, 'release fixtureTickets=0 tick=602')

    def test_disk(self):
        self.assertEqual(validate(self.disk),self.proc)
        for bad in (self.disk.replace('stall=null','stall=other',1),
                    self.disk.replace(self.proc,'2222',1), self.disk.replace('302','299'),
                    self.disk+'\nCRASH_READY', self.disk+'\nASSERTFAIL',
                    self.disk.replace('retiring=1','retiring=0')):
            with self.assertRaises(ValueError):
                validate(bad)

    def test_carry(self):
        validate_carry(self.carry)
        for key in ('place=1', 'carrying=false', 'claims=3', 'fixtureTickets=0', 'leave=', 'private=kept'):
            with self.assertRaises(ValueError):
                validate_carry(self.carry.replace(key,'bad',1))
        with self.assertRaises(ValueError):
            validate_carry(self.carry.replace('tick=601','tick=410'))

    def test_release_can_share_only_the_last_tick(self):
        step=dict(name='nonumback',world='nonum',save=False,
                  cmd=['sleep 10',PREFIX+'check','sleep 15',PREFIX+'check',PREFIX+'release'])
        def event(time, action):
            return f'[30Dec2026 17:38:{time}] [Server thread/INFO] [STDOUT/]: [VisitProbe18:45]: FRONTIER VISIT18 {action}'
        check='check '+COHORT+' tick='
        release=event('39.098','release fixtureTickets=0 tick=1348')
        raw='\n'.join([event('24.078',check+'1047'),event('39.093',check+'1348'),release])
        self.assertEqual(verify(raw,step),[1047,1348,1348])
        for bad in (raw.replace('1047','1149'),raw.replace('39.098','39.092'),raw.replace('39.098','39.093'),
                    raw.replace('fixtureTickets=0','fixtureTickets=1'),raw+'\nASSERTFAIL',raw+'\n'+release):
            with self.assertRaises(ValueError):
                verify(bad,step)

    def test_hitch(self):
        pair='worker='+TARGET+' cart=11111111-2222-3333-4444-555555555555'
        first='dddddddd-2222-3333-4444-555555555555'
        second='cccccccc-2222-3333-4444-555555555555'
        def trace(stage,value,tick):
            return (f'tow state={stage} pulling={value} drawn={value} mobLookup=true cartLookup=true mobAlive=true '
                    f'cartAlive=true passenger=false d2=4.0 inventory=10/empty=true kit=fixture tick={tick}')
        def log(*rows):
            return '\n'.join('[fixture] [Server thread/INFO] [MailTowT18:0]: FRONTIER COUNTER18 '+row for row in rows)
        initial=log(CONFIG_MARK,trace('before','false',155),
                    'tow predicates canPull=false canBePulledBy=false saddleable=false tame=n/a mob=fixture type=easy_npc:humanoid '+pair,
                    'handover unsigned=blocked foreignAttached=1 foreignOffer=blocked',
                    'handover owner=attached offered=1 released=1',
                    'handover confirmed=1 foreign=blocked replay=blocked transfer=blocked',
                    trace('after','true',159),'tow linked '+pair+' receipts='+first+','+second,trace('linked','true',200),
                    'SAVED tow=hand paired=2 paid=112 xp=2 displacedTicks=2 '+pair)
        resume=log(trace('linked','true',155),CONFIG_MARK,
                   'PASS tow=reload issued=2 foreign=blocked replay=blocked paid=112 xp=2 '+pair)
        identity=events(initial)
        self.assertEqual(events(resume,True,identity),identity)
        for k,v in ((first,second),('displacedTicks=2','displacedTicks=1'),('foreign=blocked','foreign=allowed'),
                    (TARGET,first),('empty=true','empty=false'),('minecraft:player','easy_npc:humanoid')):
            with self.assertRaises(ValueError):
                events(initial.replace(k,v,1))
        for bad in (resume.replace(TARGET,first),resume.replace('drawn=true','drawn=false'),resume+'\n[fixture] ASSERTFAIL'):
            with self.assertRaises(ValueError):
                events(bad,True,identity)

    def test_observed_allocation_identities(self):
        from allocation_receipt import cohort
        source='[t] [Server thread/INFO] [frontier.devtest.VisitProbe18:check:1]: FRONTIER VISIT18 '
        ids=(HERE/'seed-075d.txt').read_text().splitlines()[2:]
        steps=[source+line for action in ('check','check','release') for line in ids+[action+' tick=300']]
        raw='\n'.join(steps+['[t] Stopping server','[t] All dimensions are saved'])
        cohort(raw)
        for malformed in (raw.replace('leave=', 'missing=',1), raw.replace(ids[-1],ids[0],1),
                          raw.replace('VisitProbe18:', 'Other:',1),raw.replace('Stopping server',''),
                          raw.replace('release tick=', 'check tick='),raw+'\n[t] ASSERTFAIL'):
            with self.assertRaises(ValueError):
                cohort(malformed)

    def test_allocation_series(self):
        def sample(row):
            return '[fixture] [Server thread/INFO] [VisitAllocation18:0]: FRONTIER ALLOC18 '+row
        before='[fixture] FRONTIER VISIT18 check '+COHORT+' tick='
        release='[fixture] FRONTIER VISIT18 release fixtureTickets=0 tick=4980'
        def series(with_gc):
            gc=0
            rows=[before+'570',sample('started warmup=200 windows=18')]
            for i in range(1,19):
                after=-1
                if with_gc and i%3==0:
                    gc+=1
                    after=1000000+gc
                rows.append(sample(f'window={i} tick={770+200*i} nanos=10000000000 allocated={i*2000} '
                                   f'collections={gc} latestGcEndMs={gc*1000} afterGcHeap={after}'))
            return '\n'.join(rows+[sample('observed samples=18 ticks=3600'),before+'4979',release])
        log=series(True)
        r=summarize(log)
        self.assertEqual((r['tps'],r['mediansByMinute'],r['unobservedWindows']),(20,[35,95,155],12))
        self.assertEqual(summarize(series(False))['latestPostGcHeapByWindow'],[])
        for bad in (log+'\n[fixture] ASSERTFAIL',log.replace('window=2 ','window=3 '),
                    log.replace('tick=970','tick=971'),log.replace('tick=4979','tick=4300'),
                    log.replace('latestGcEndMs=1000','latestGcEndMs=0'),log.replace('fixtureTickets=0','fixtureTickets=1')):
            with self.assertRaises(ValueError):
                summarize(bad)

    def test_recipe_log(self):
        rows = [dict(kind=k,id='fixture:id',members=[]) for k in ('item','block','fluid')]
        rows.append(dict(kind='recipe',id='fixture:craft',payload={}))
        with TemporaryDirectory() as d:
            path = Path(d)/'fixture.gz'
            path.write_bytes(gzip.compress('\n'.join(map(json.dumps,rows)).encode()))
            size = path.stat().st_size
            line = ('[fixture] FRONTIER RECIPES18 OBSERVED recipes=1 items=1 fluids=1 blocks=1 '
                    f'codecErrors=0 previewErrors=0 size={size} sha256={sha(path)}')
            self.assertIn('fixture:craft',ingest(path,'Задание id, журнал latest: ASSERTFAIL\n'+line)[0])
            for bad in (line+'\n'+line,line+'x',line+'\nASSERTFAIL',line.replace('items=1','items=2')):
                with self.assertRaises(ValueError):
                    ingest(path,bad)
            with path.open('ab') as stream:
                stream.truncate(2097153)
            with self.assertRaisesRegex(ValueError,'invalid size'):
                ingest(path,line.split('size=')[0]+f'size=2097153 sha256={sha(path)}')


if __name__ == '__main__':
    unittest.main()
