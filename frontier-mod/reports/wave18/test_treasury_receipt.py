"""Parser fixtures only. No stand requests."""
import unittest
from uuid import UUID

from treasury_receipt import events
from treasury_1205 import SAVED, RELOADED


class TestTreasury(unittest.TestCase):
    worker=UUID(int=42)

    def sample(self,marker):
        return (f'[t] [Server thread/INFO] [STDOUT/]: [frontier.devtest.Home18:tick:441]: {marker}{self.worker}\n'
                '[t] Stopping server\n[t] ThreadedAnvilChunkStorage: All dimensions are saved')

    def test_pair(self):
        worker=events(self.sample(SAVED),SAVED)
        self.assertEqual(events(self.sample(RELOADED),RELOADED,worker),self.worker)

    def test_wrong_outcome(self):
        raw=self.sample(SAVED)
        for bad in (raw.replace('old=64','old=0'),raw.replace('paid=64','paid=128'),
                    raw.replace('tick:','report:'),raw+'\n[t] ASSERTFAIL',raw.splitlines()[0],
                    raw+'\n'+raw, raw.replace('Stopping server','')):
            with self.assertRaises(ValueError):
                events(bad,SAVED)

    def test_identity(self):
        with self.assertRaises(ValueError):
            events(self.sample(RELOADED),RELOADED,UUID(int=43))
        with self.assertRaises(ValueError):
            events(self.sample(SAVED),RELOADED,self.worker)
