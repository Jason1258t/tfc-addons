"""Synthetic traces for the two VisitProbe18 processes. No runtime interaction."""
import unittest
from uuid import UUID

from recovery_1198 import COHORT, HERE, check_logs, marker


def trace(*lines):
    prefix = '[fixture] [Server thread/INFO] [STDOUT/]: [frontier.devtest.VisitProbe18:fixture:1]: FRONTIER VISIT18 '
    return '\n'.join(prefix+line for line in lines)


class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.ids = [str(UUID(int=n)) for n in range(1,7)]
        self.first = str(UUID(int=7))
        self.second = str(UUID(int=8))
        group = []
        for i,npc in enumerate(self.ids):
            pos = 'BlockPos{x=3205, y=199, z=%d}' % (3206+i) if i<3 else 'null'
            group.append(f'id={npc} marker={marker(npc)} stall={pos} leave=30000')
        target = self.ids[0]
        self.a = trace('load fixtureTickets=1 tick=110','baseline npc=0 tick=425',*group,
                       f'six {COHORT} tick=426',*group,f'disk rows=6 retiring=0 process={self.first} target=none',
                       f'checkpoint flushed=6 process={self.first} target={target} tick=630',*group,
                       f'disk rows=6 retiring=1 process={self.first} target={target}',
                       f'CRASH_READY process={self.first} trader={target} marker={marker(target)}')
        self.b = trace(*(f'recovered removed={target} kept=5 claims=2 private=kept process={self.second} tick={tick}'
                         for tick in (820,1020)))

    def test_marker_against_saved_example(self):
        for row in (HERE/'seed-075d.txt').read_text().splitlines()[2:]:
            npc, tag = row.split()[:2]
            self.assertEqual('marker='+marker(npc[3:]),tag)

    def test_recovery(self):
        result = check_logs(self.a,self.b)
        self.assertEqual((result['kept'],result['ticks']),(self.ids[1:],200))

    def test_invalid_before(self):
        for old,new in (('VisitProbe18','Other'),('leave=30000','leave=0'),('baseline','load'),
                        ('retiring=0','retiring=1'),('retiring=1','retiring=0'), (self.first,self.second),
                        ('target='+self.ids[0],'target='+self.ids[1]),('CRASH_READY','readback'),
                        ('trader='+self.ids[0],'trader='+self.ids[1]), ('tick=630','tick=100')):
            with self.subTest(field=old), self.assertRaises(ValueError):
                check_logs(self.a.replace(old,new,1),self.b)
        for bad in (self.a+'\nASSERTFAIL', self.a+'\n'+self.a, self.a[:-1],
                    self.a.replace(marker(self.ids[2]),marker(self.ids[3])),
                    self.a.replace('z=3206','z=3207'),self.a.replace(self.ids[1],self.ids[2])
                    .replace(marker(self.ids[1]),marker(self.ids[2]))):
            with self.assertRaises(ValueError):
                check_logs(bad,self.b)

    def test_invalid_after(self):
        for bad in (self.b.replace('1020','1019'),self.b.replace(self.second,self.first),
                    self.b.replace(self.second,str(UUID(int=11)),1),self.b.replace('claims=2','claims=3'),
                    self.b.replace(self.ids[0],self.ids[1]),self.b.splitlines()[0],self.b+'\nASSERTFAIL'):
            with self.assertRaises(ValueError):
                check_logs(self.a,bad)


if __name__ == '__main__':
    unittest.main()
