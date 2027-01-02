import copy
import json
from pathlib import Path
import runpy
import unittest
from audit import compacting_items, can_feed, verify_delta, shaped_inputs

OLD={'type':'create:compacting','ingredients':[{'item':'destroy:abs','count':2}],
     'heat_requirement':'heated','results':[{'id':'ee_extras:abs_sheet','count':1}]}
NEW={**OLD,'ingredients':[{'item':'destroy:abs'}]*2}

class ConsumerAuditTest(unittest.TestCase):
    def test_old_undercount_witness(self):
        self.assertEqual(compacting_items(OLD),{'destroy:abs':1})
        self.assertTrue(can_feed(OLD,{'destroy:abs':1}))
        with self.assertRaises(ValueError):
            verify_delta(OLD, OLD)

    def test_fixed_requires_two_and_keeps_one_result(self):
        verify_delta(OLD, NEW)
        self.assertFalse(can_feed(NEW,{'destroy:abs':1}))
        self.assertTrue(can_feed(NEW,{'destroy:abs':2}))
        self.assertEqual(NEW['results'],OLD['results'])

    def test_outputs_and_heat_not_changed(self):
        for k,v in [('heat_requirement','none'),('results',[{'id':'ee_extras:abs_sheet','count':2}])]:
            bad=copy.deepcopy(NEW); bad[k]=v
            with self.assertRaises(ValueError): verify_delta(OLD,bad)

    def test_custom_ingredient_never_guessed(self):
        with self.assertRaises(ValueError): compacting_items({**OLD,'ingredients':[{'tag':'c:example','count':2}]})

    def test_checked_in_mirrors_and_generator(self):
        ee = Path(__file__).resolve().parents[3] / "ee-extras-mod"
        target = "data/ee_extras/recipe/cc/materials/abs_sheet.json"
        generated = runpy.run_path(str(ee / "art/cc_modules.py"))["recipes"][target]
        source = json.loads((ee / "recipes/cc-cbr" / target).read_text())
        devtest = json.loads((ee / "src/devtest/resources" / target).read_text())
        entries = [r["content"] for r in json.loads((ee / "recipes/cc-cbr/entries.json").read_text()) if r["path"] == target]
        verify_delta(OLD, generated)
        self.assertEqual(source, generated)
        self.assertEqual(devtest, generated)
        self.assertEqual(entries, [generated])

    def test_count_repeated_pattern_not_just_keys(self):
        self.assertEqual(shaped_inputs({'pattern':['APA',' P '],'key':{'A':{'item':'x:abs'},'P':{'tag':'x:film'}}}),{'x:abs':2,'#x:film':2})

if __name__=='__main__': unittest.main()
