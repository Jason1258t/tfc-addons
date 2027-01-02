"""Small synthetic markets. No live jobs or external data."""
from hashlib import sha256
import unittest

from routes_1204 import craft, preview_signature, routes


class Routes(unittest.TestCase):
    def setUp(self):
        self.payload = dict(type='minecraft:crafting_shaped',pattern=['AB',' A'],
                            key={'A':{'tag':'test:t'},'B':[{'item':'test:x'},{'item':'test:y'}]},
                            result=dict(id='test:z', count=2))
        self.recipe = dict(id='test:r',special=False,serializer=self.payload['type'],
                           payload=self.payload,preview='test:z',count=2)
        self.tags = {'test:t':{'test:x','test:other'}}

    def test_intersection(self):
        self.assertEqual(craft(self.recipe,self.tags),[('test:x',3,'test:r','test:z',2)])
        self.assertFalse(craft(self.recipe,{}))
        for override in (dict(special=True),dict(count=3),dict(preview='test:other'),
                         dict(payload={**self.payload,'result':dict(id='test:z',count=2,components={})})):
            self.assertFalse(craft({**self.recipe,**override},self.tags))

    def test_coins(self):
        kind = 'minecraft:crafting_shapeless'
        p = dict(type=kind,ingredients=[{'item':'numismatics:spur'}]*7,result=dict(id='numismatics:bevel'))
        row = dict(id='test:mint',special=False,serializer=kind,payload=p,preview='numismatics:bevel',count=1)
        result, = routes([],craft(row,{}),1)
        self.assertEqual((result['buy'],result['sell'],result['delta']),(7,1,1))

    def test_integer_lots(self):
        lots = [dict(direction='player_buys',slot='A',priceSpur=5,item=dict(id='X',count=4),maxUsesByTier=[2,3]),
                dict(direction='player_sells',slot='B',priceSpur=10,item=dict(id='Z',count=2),maxUsesByTier=[2,2])]
        # 3 lots -> 12 X -> 8 Y -> 4 Z -> 2 lots. The first tier cannot afford the input quantity.
        edges = [('X',3,'first','Y',2),('Y',2,'second','Z',1)]
        for tier in (1,2):
            r, = routes(lots,edges,tier)
            self.assertEqual((r['buy'],r['sell'],r['cost'],r['gross'],r['delta']),(3,2,15,20,5))
            self.assertEqual(r['fitsSlots'],tier==2)
        self.assertFalse(list(routes(lots,edges,2,depth=1)))
        lots[1]['maxUsesByTier'][1]=1
        self.assertFalse(next(routes(lots,edges,2))['fitsSlots'])

    def test_signature(self):
        recipes = {'test:r':self.recipe,'test:q':dict(serializer='test:k',special=True)}
        rows = ['test:r minecraft:crafting_shaped test:z 2','test:q test:k special minecraft:air 0','edge']
        expected = sha256('\n'.join(sorted(rows)).encode()).hexdigest()
        self.assertEqual(preview_signature(recipes,['edge']),(expected,{'test:k':1}))
        self.recipe['count']=1
        self.assertNotEqual(preview_signature(recipes,['edge'])[0],expected)


if __name__ == '__main__':
    unittest.main()
