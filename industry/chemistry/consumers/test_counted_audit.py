import copy
import unittest
from counted_audit import CASES, expected_fixed, generated_and_mirrors, match_counted_occurrences, verify_case


class CountedInputTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.fixed=generated_and_mirrors()

    def old_fixture(self,path,case):
        fixed=copy.deepcopy(self.fixed[path]); _, key, value, count, *_=case
        pos=fixed['ingredients'].index({key:value})
        self.assertEqual(fixed['ingredients'][pos:pos+count],[{key:value}]*count)
        fixed['ingredients'][pos:pos+count]=[{key:value,'count':count}]
        return fixed

    def test_four_fixed_counts_and_mirrors(self):
        for path,case in CASES.items():
            with self.subTest(path=path):
                old=self.old_fixture(path,case)
                verify_case(old,self.fixed[path],case)
                with self.assertRaises(ValueError): verify_case(old,old,case)

    def test_heat_output_and_other_input_delta_rejected(self):
        for path,case in CASES.items():
            old=self.old_fixture(path,case)
            for k,v in [('heat_requirement','wrong'),('results',[])]:
                bad=copy.deepcopy(self.fixed[path]); bad[k]=v
                with self.subTest(path=path,field=k), self.assertRaises(ValueError): verify_case(old,bad,case)
            bad=copy.deepcopy(self.fixed[path]); bad['ingredients'].append({'item':'fiction:extra'})
            with self.assertRaises(ValueError): verify_case(old,bad,case)

    def test_mixed_copper_tag_variants_and_rejection(self):
        path='data/computercraft/recipe/cable.json'; case=CASES[path]; fixed=self.fixed[path]
        self.assertTrue(match_counted_occurrences(fixed,case,{'test:a':1,'test:b':1},('test:a','test:b')))
        self.assertFalse(match_counted_occurrences(fixed,case,{'test:a':1,'test:wrong':1},('test:a','test:b')))

    def test_speaker_fluid_not_modified(self):
        path='data/ee_extras/recipe/cc/materials/speaker_cone.json'; case=CASES[path]; old=self.old_fixture(path,case)
        before=[i for i in old['ingredients'] if 'fluid' in i]
        after=[i for i in self.fixed[path]['ingredients'] if 'fluid' in i]
        self.assertTrue(before)
        self.assertEqual(before,after)
        self.assertEqual(expected_fixed(old,case),self.fixed[path])

if __name__=='__main__': unittest.main()
