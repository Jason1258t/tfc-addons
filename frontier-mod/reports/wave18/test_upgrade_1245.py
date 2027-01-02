"""Synthetic parsing checks only. They do not prove an in-world result."""
from unittest import TestCase, main
from upgrade_1245 import events, MARKERS, ROOT, HERE
from upgrade_remainder import layouts, verify_rows, previous_source, REMAINING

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


    def test_exact_game_recipes(self):
        game=ROOT/'build/wave18/ae80caf6/frontier-0.1.0-beta.1.jar'
        old=layouts(previous_source())
        with self.assertRaisesRegex(ValueError,'layout factoria_roof'):
            verify_rows(game,old)
        rows=layouts((HERE/'upgrade/Upgrade18.java').read_text())
        self.assertNotIn('factoria_frame',rows)
        merged={'factoria_frame':old['factoria_frame'],**rows}
        verify_rows(game,merged)
        count,row=rows['factoria_roof']
        row[5]=''
        with self.assertRaisesRegex(ValueError,'layout factoria_roof'):
            verify_rows(game,merged)

    def test_remainder_sequence(self):
        rows=[f'[time] [Server thread/INFO] [frontier.devtest.Upgrade18:{m}:44]: FRONTIER UPGRADE18 {s}'
              for m,s in REMAINING]
        rows[-1]+=YARD
        rows+=ROWS[-2:]
        self.assertEqual(events('\n'.join(rows),REMAINING),YARD)
        with self.assertRaises(ValueError):
            events('\n'.join(rows[1:]),REMAINING)
        with self.assertRaises(ValueError):
            events('\n'.join(rows+[ROWS[0]]),REMAINING)


if __name__=='__main__':
    main()
