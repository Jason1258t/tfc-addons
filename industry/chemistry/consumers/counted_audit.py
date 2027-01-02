#!/usr/bin/env python3
"""Pinned #1285 source audit. Only four simple counted Create inputs; no game run."""
import argparse
import collections
import copy
import json
from pathlib import Path
import runpy
import zipfile

from audit import PINS, ROOT, bytecode, digest, javap, require

CC = 'data/ee_extras/recipe/cc/materials/'
CASES = {
    'data/computercraft/recipe/cable.json': ('create:compacting', 'tag', 'c:wires/copper', 2, 'computercraft:cable', 6, None),
    CC+'abs_keyboard_blank.json': ('create:compacting', 'item', 'destroy:abs', 3, 'ee_extras:abs_keyboard_blank', 1, 'heated'),
    CC+'speaker_cone.json': ('create:compacting', 'item', 'minecraft:paper', 2, 'ee_extras:speaker_cone', 1, 'heated'),
    CC+'rgb_phosphor.json': ('create:mixing', 'item', 'tfc_aeronautics:powder/zinc', 2, 'ee_extras:rgb_phosphor', 3, 'superheated'),
}
PACK = 'kubejs/data/tfc-plans-tcegd3kspq62oHuM3YmF.zip'


def expected_fixed(old, case):
    kind, key, value, count, output, yield_count, heat = case
    require(old['type'] == kind and old.get('heat_requirement') == heat and old['results'] == [{'id':output,'count':yield_count}], 'recipe identity/heat/output drift')
    counted = {key:value,'count':count}
    require(old['ingredients'].count(counted) == 1, 'old counted entry changed')
    require(sum('count' in i for i in old['ingredients']) == 1, 'unexpected additional counted ingredient')
    fixed = copy.deepcopy(old)
    i = fixed['ingredients'].index(counted)
    fixed['ingredients'][i:i+1] = [{key:value} for _ in range(count)]
    return fixed


def match_counted_occurrences(recipe, case, supplied, tag_members=()):
    """Model just counted input multiplicity; assume *other* inputs and heat.

    This is not a full Basin matcher. Tag entries are independent Ingredients;
    each item matching the tag may satisfy one occurrence (same or mixed IDs).
    """
    _, key, value, _, _, _, _ = case
    # Pinned ItemValue/TagValue codecs ignore nested count; each matching element
    # extracts exactly one item. Other constraints remain in recipe untouched.
    occurrences = sum(i.get(key) == value for i in recipe['ingredients'])
    accepted = {value} if key == 'item' else set(tag_members)
    available = sum(n for item,n in supplied.items() if item in accepted)
    return available >= occurrences


def verify_case(old, fixed, case):
    require(fixed == expected_fixed(old, case), 'non-target delta or bad count')
    _, key, value, count, _, _, _ = case
    variants = ('fixture:copper_one','fixture:copper_two') if key == 'tag' else (value,)
    require(match_counted_occurrences(old,case,{variants[0]:1},variants), 'old undercount witness')
    require(not match_counted_occurrences(fixed,case,{variants[0]:count-1},variants), 'new insufficient-input accepted')
    require(match_counted_occurrences(fixed,case,{variants[0]:count},variants), 'new amount rejected')
    if key=='tag':
        require(match_counted_occurrences(fixed,case,{variants[0]:1,variants[1]:1},variants), 'mixed tag variants rejected')
        require(not match_counted_occurrences(fixed,case,{variants[0]:1,'fixture:not_copper':1},variants), 'non-tag item accepted')


def generated_and_mirrors():
    ee=ROOT/'ee-extras-mod'; generator=runpy.run_path(str(ee/'art/cc_modules.py'))['recipes']
    entries={r['path']:r['content'] for r in json.loads((ee/'recipes/cc-cbr/entries.json').read_text())}
    result={}
    for path in CASES:
        generated=generator[path]; source=json.loads((ee/'recipes/cc-cbr'/path).read_text()); devtest=json.loads((ee/'src/devtest/resources'/path).read_text())
        require(generated == source == entries[path] == devtest, 'generator/mirror drift: '+path)
        result[path]=source
    return result


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for key in ('pack','accepted','blobs','mc-dev','neoform-metadata'):
        p.add_argument('--'+key,type=Path,required=True)
    a=p.parse_args(); snapshot=a.accepted/'windows-headless-9103ca42/snapshot-manifest.json'; manifest=a.accepted/'manifest.json'
    require((digest(snapshot),digest(manifest))==PINS,'snapshot/overlay changed')
    fs=json.loads(snapshot.read_text())['files']; overlays=json.loads(manifest.read_text())['files']; replacements={v['rollback']['path']:k for k,v in overlays.items()}
    sources=collections.defaultdict(list); script_hits=collections.defaultdict(list); count=0; create=None; old={}; copper_tags=[]
    for x in fs:
        name=x['path']
        if not (name.endswith(('.jar','.zip')) or name.startswith('kubejs/server_scripts/')): continue
        if name in replacements:
            name=replacements[name]; f=a.accepted/'candidate'/name; sha=overlays[name]['sha256']
        else: f=a.pack/name; sha=x['sha256']
        if not f.exists() or digest(f)!=sha: f=a.blobs/sha
        require(f.exists() and digest(f)==sha, 'unverified input: '+name); count+=1
        if name.endswith('/create-1.21.1-6.0.10.jar'): create=f
        if name.endswith(('.jar','.zip')):
            with zipfile.ZipFile(f) as z:
                tag_path="data/c/tags/item/wires/copper.json"
                if tag_path in z.namelist():
                    tag=json.loads(z.read(tag_path))
                    copper_tags.append({"source":name,"replace":tag.get("replace",False),"entries":tag["values"]})
                for path in z.namelist():
                    if path in CASES:
                        sources[path].append(name)
                        if name==PACK:
                            require(path not in old,'duplicate target in M12'); old[path]=json.loads(z.read(path))
        else:
            script=f.read_text(errors='replace')
            for path in CASES:
                namespace, relative=path.removeprefix('data/').split('/recipe/',1)
                recipe_id=namespace+':'+relative.removesuffix('.json')
                if recipe_id in script: script_hits[path].append(name)
    require(count==374 and create is not None and set(old)==set(CASES),'closure incomplete')
    require(digest(a.pack/PACK)=='a7524c50c83b527a40d88eed474ab4fe02bd2fc4642b97e0a62531a8ead2e51c','M12 ZIP mismatch')
    code=bytecode(create,a.mc_dev,a.neoform_metadata)
    require('extends com.simibubi.create.content.processing.basin.BasinRecipe' in javap(create,'com.simibubi.create.content.kinetics.mixer.MixingRecipe'),'MixingRecipe contract')
    fixed=generated_and_mirrors(); results={}
    # These are explicit entries in two archived, non-replacing tag resources;
    # loaded registry membership is still a runtime gate.
    copper=('immersiveengineering:wire_copper','electroenergetics:copper_wire')
    require(copper_tags and all(not row['replace'] for row in copper_tags),'copper tag replace conflict')
    explicit={item for row in copper_tags for item in row['entries'] if isinstance(item,str)}
    require(set(copper)<=explicit,'expected copper variants absent from archived tags')
    cable='data/computercraft/recipe/cable.json'
    require(match_counted_occurrences(fixed[cable],CASES[cable],dict.fromkeys(copper,1),copper),'mixed copper variants witness')
    for path,case in CASES.items():
        verify_case(old[path],fixed[path],case)
        results[path]={'sources':sources[path],'direct_script_hits':script_hits[path],'type':case[0],'counted_key':case[1],'counted_id':case[2],'old_occurrences':1,'new_occurrences':case[3],'output':case[4],'yield':case[5],'heat':case[6],'other_inputs_unchanged':True,'generator_mirrors_equal':True}
    print(json.dumps({'exact_files':count,'m12_sha':digest(a.pack/PACK),'bytecode':code,'mixing_inherits_basin':True,'copper_tag_sources':copper_tags,'mixed_copper_variants_static':True,'cases':results,'runtime':'not tested'},indent=2))

if __name__=='__main__': main()
