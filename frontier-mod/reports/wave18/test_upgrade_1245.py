"""Synthetic parsing checks only. They do not prove an in-world result."""
from unittest import TestCase, main
from upgrade_1245 import events, MARKERS

YARD='afa08f95-0543-4063-9841-d0d64eaae1ab'
ROWS=[f'[time] [Server thread/INFO] [frontier.devtest.Upgrade18:{m}:44]: FRONTIER UPGRADE18 {s}'
      for m,s in MARKERS]
ROWS[-1]+=YARD
ROWS+=['[time] Stopping server','[time] All dimensions are saved']


class Upgrade(TestCase):
    def test_whole(self):
        self.assertEqual(events('\n'.join(ROWS)),YARD)

    def test_incomplete_or_duplicate(self):
        for i in range(len(ROWS)):
            for change in ([],[ROWS[i],ROWS[i]]):
                with self.assertRaises(ValueError):
                    events('\n'.join(ROWS[:i]+change+ROWS[i+1:]))

    def test_mismatch(self):
        raw='\n'.join(ROWS)
        for word in ('inherited=10','tasks=26','roundtrip=25','framesLeft=2','wage=64','Server thread','Upgrade18:tick'):
            with self.assertRaises(ValueError):
                events(raw.replace(word,'drift'))
        with self.assertRaises(ValueError):
            events(raw+'\n[time] ASSERTFAIL')


if __name__=='__main__':
    main()
