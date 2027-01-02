import unittest
from uuid import UUID

from admission_1245 import BUILD, HIRE, PREFIX, building
from market_graph import edge, reachable
from treasury_receipt import events


class AdmissionTests(unittest.TestCase):
    def test_require_both_results(self):
        uid=UUID(int=7)
        source='[t] [Server thread/INFO] [STDOUT/]: [frontier.devtest.Admission18:'
        a=source+'pavilion:1]: '+BUILD
        b=source+'tick:2]: '+HIRE+str(uid)
        raw='\n'.join([a,b,'[t] Stopping server','[t] All dimensions are saved'])
        building(raw)
        self.assertEqual(events(raw,HIRE,None,PREFIX+'PASS ','Admission18'),uid)
        for invalid in [a,b,b+'\n'+a,raw.replace('13','12'),raw.replace('pavilion:','tick:'),a+'\n'+raw]:
            with self.assertRaises(ValueError):
                building(invalid)


class MarketTests(unittest.TestCase):
    def test_tag_and_mixed_input(self):
        row=dict(serializer='test:craft',payload=dict(ingredients=[{'tag':'a:fiber'},{'item':'a:tool'}],
                                                      result={'id':'a:cloth'}))
        ingredients,out,_=edge(row,{'item':{'a:fiber':{'a:wool'}}})
        graph={'craft':(ingredients,out,{}),'loop':([{'a:cloth'}],{'a:wool'},{}),
               'unknown':([],{'a:tool'},{}),'more':([{'a:cloth'}],{'a:coat'},{})}
        self.assertEqual(reachable(graph,{'a:wool'})[1],{'a:wool'})
        self.assertEqual(reachable(graph,{'a:wool','a:tool'})[1],{'a:wool','a:tool','a:cloth','a:coat'})

    def test_output_fluid_and_copy(self):
        row=dict(serializer='immersiveengineering:squeezer',
                 payload=dict(input={'item':'a:seed'},fluid={'id':'a:oil','amount':10}))
        self.assertEqual(edge(row,{})[:2],([{'a:seed'}],{'a:oil'}))
        copy=dict(serializer='tfc:advanced_shapeless_crafting',
                  payload=dict(primary_ingredient={'item':'a:rod'},result={'modifiers':[{'type':'tfc:copy_input'}]}))
        self.assertEqual(edge(copy,{})[1],{'a:rod'})


if __name__=='__main__':
    unittest.main()
