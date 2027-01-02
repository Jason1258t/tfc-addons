"""Small synthetic exports only."""
import gzip
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from export_1204 import FILE, LIMIT, NOTE, RUNNER, exported, sha, unbound


class Export(unittest.TestCase):
    def test_permission(self):
        mods={str(i):str(i)*64 for i in range(5)}
        status=dict(version=1,artifact='recipes18',maxBytes=LIMIT,runner=RUNNER,note=NOTE,
                    jars=list(reversed(list(mods.values()))),expires=10001,boundId=None)
        unbound(status,mods,10000)
        for change in (dict(expires=10000),dict(expires=3610001),dict(jars=status['jars'][:-1]),
                       dict(boundId='20200101-000000-aaaa'),dict(note='other'),dict(runner={})):
            with self.assertRaises(ValueError):
                unbound(status|change,mods,10000)

    def test_file(self):
        job='20200101-000000-aaaa'
        with TemporaryDirectory() as d:
            file=Path(d)/('20200101-000000-aaaa-frontier-recipes18.jsonl.gz')
            with gzip.open(file,'wt') as stream:
                for kind in ('item','block','fluid'):
                    print(json.dumps(dict(id='test:a',kind=kind,members=['test:b'])),file=stream)
                print(json.dumps(dict(id='test:r',kind='recipe',payload={})),file=stream)
            size=file.stat().st_size
            digest=sha(file)
            observed=('FRONTIER RECIPES18 OBSERVED recipes=1 items=1 fluids=1 blocks=1 '
                      f'codecErrors=0 previewErrors=0 size={size} sha256={digest}')
            receipt=dict(version=1,id=job,workerId='worker',runId='run',ref='0'*64,file=FILE,
                         local=str(file),observed=observed,sha256=digest,size=size)
            log=(f'Задание {job}, журнал latest: FRONTIER RECIPES18 OBSERVED|ASSERTFAIL\n'
                 f'[time] [Server thread/INFO] [STDOUT/]: [frontier.devtest.MarketRecipes18:collect:37]: {observed}')
            recipes,tags=exported(job,receipt,log)
            self.assertEqual(list(recipes),['test:r'])
            self.assertEqual(tags['fluid']['test:a'],{'test:b'})
            for wrong,raw in ((dict(id='other'),log),(dict(size=size+1),log),(dict(sha256='0'*64),log),
                              ({},log+'\n[time] ASSERTFAIL'),({},log+'\n'+log),({},log.replace('MarketRecipes18','other')),
                              (dict(observed=observed.replace('items=1','items=2')),log.replace('items=1','items=2'))):
                with self.assertRaises(ValueError):
                    exported(job,receipt|wrong,raw)
            file.write_bytes(b'0'*size)
            with self.assertRaises(ValueError):
                exported(job,receipt,log)
