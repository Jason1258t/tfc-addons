"""Synthetic parser tests only. No stand calls or live receipts."""
import gzip
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from candidate import sha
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
