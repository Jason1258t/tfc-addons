#!/usr/bin/env python3
"""Static Minecraft recipe-consumer proof, pinned #1262 snapshot. No game execution."""
import argparse
import collections
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[3]
TARGET = 'data/ee_extras/recipe/cc/materials/abs_sheet.json'
PINS = ('283e8d5ce472bfddc661acf3f578a41609c4e33fc132500b810df41dc1fe3029',
        '5fc9a2b55cfeae14a2341cc918ece3727a64de1d09f03dc7e4becd96b56573a7')


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def compacting_items(recipe):
    # Vanilla simple ItemValue ignores extra fields. Normalize only this exact
    # simple-item case; never infer amounts from custom ingredients or fluids.
    require(recipe['type'] == 'create:compacting', 'not compacting')
    require(all(set(i) <= {'item', 'count'} and 'item' in i for i in recipe['ingredients']),
            'unsupported ingredient')
    return collections.Counter(i['item'] for i in recipe['ingredients'])


def can_feed(recipe, inventory):
    return all(inventory.get(item, 0) >= n for item, n in compacting_items(recipe).items())


def verify_delta(before, after):
    require(before['ingredients'] == [{'item': 'destroy:abs', 'count': 2}], 'unexpected frozen input')
    require(after['ingredients'] == [{'item': 'destroy:abs'}] * 2, 'must supply two ingredient occurrences')
    require({k:v for k,v in before.items() if k != 'ingredients'} ==
            {k:v for k,v in after.items() if k != 'ingredients'}, 'unexpected output/type/heat change')
    require(can_feed(before, {'destroy:abs': 1}), 'old witness not reproduced')
    require(not can_feed(after, {'destroy:abs': 1}) and can_feed(after, {'destroy:abs': 2}), 'new witness failed')


def shaped_inputs(recipe):
    return collections.Counter(recipe['key'][key].get('item', '#' + recipe['key'][key].get('tag',''))
                               for row in recipe['pattern'] for key in row if key != ' ')


def javap(jar, name):
    return subprocess.check_output(['javap','-p','-c','-classpath',str(jar),name], text=True)


def bytecode(create, mc, metadata):
    require(digest(create) == 'ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a', 'Create pin')
    require(digest(mc) == 'dc415e47ce1e85324c49c0dfc8f087f156be873a76e279e2a44dda853d39ecc0', 'NeoForge dev jar pin')
    require(digest(metadata) == 'ca2412026d70c1bc7c5f4e94bcfc618d3b1db21b9743230737f331be9073773a' and '21.1.251' in metadata.read_text(), 'NeoForge provenance')
    params = javap(create, 'com.simibubi.create.content.processing.recipe.ProcessingRecipeParams').split(' lambda$codec$3(')[1].split('\n\n')[0]
    require(all(s in params for s in ('Ingredient.CODEC','Codec.either:', 'Codec.listOf:', 'String ingredients')), 'Create ingredient codec changed')
    simple = javap(mc, 'net.minecraft.world.item.crafting.Ingredient$ItemValue').split(' lambda$static$1(')[1].split('\n\n')[0]
    require('ItemStack.SIMPLE_ITEM_CODEC' in simple and 'String item' in simple and 'Products$P1' in simple and 'String count' not in simple, 'simple item codec changed')
    helper = javap(mc, 'net.neoforged.neoforge.common.crafting.CraftingHelper').split(' makeIngredientMapCodec()')[1].split('\n\n')[0]
    require('Ingredient$Value.MAP_CODEC' in helper, 'default ingredient map codec changed')
    tag = javap(mc, 'net.minecraft.world.item.crafting.Ingredient$TagValue').split(' lambda$static$1(')[1].split('\n\n')[0]
    require('TagKey.codec' in tag and 'String tag' in tag and 'Products$P1' in tag and 'String count' not in tag, 'tag codec changed')
    basin = javap(create, 'com.simibubi.create.content.processing.basin.BasinRecipe')
    require('extends com.simibubi.create.content.processing.basin.BasinRecipe' in javap(create,'com.simibubi.create.content.kinetics.mixer.CompactingRecipe'),'compacting contract')
    require('Recipe.getIngredients' in basin and 'Ingredient.test' in basin and 'ItemStack.getCount' in basin, 'Basin contract changed')
    lines=basin.splitlines(); extracts=[i for i,line in enumerate(lines) if 'IItemHandler.extractItem:(IIZ)' in line]
    require(len(extracts)==2 and all('iconst_1' in lines[i-2] for i in extracts), 'Basin extraction amount changed')
    return {'create':digest(create),'neoforge_dev':digest(mc),'metadata':digest(metadata),'ingredient_count_field':False,'tag_count_field':False,'extract_per_ingredient':1}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for key in ('pack','accepted','blobs','mc-dev','neoform-metadata'):
        p.add_argument('--'+key,type=Path,required=True)
    a=p.parse_args(); snapshot=a.accepted/'windows-headless-9103ca42/snapshot-manifest.json'; manifest=a.accepted/'manifest.json'
    require((digest(snapshot),digest(manifest))==PINS,'snapshot/overlay changed')
    fs=json.loads(snapshot.read_text())['files']; overlays=json.loads(manifest.read_text())['files']; replacements={v['rollback']['path']:k for k,v in overlays.items()}
    archives={}; script_hits=[]; count=0; relevant=collections.defaultdict(list)
    wanted={TARGET,'data/ee_extras/recipe/cc/materials/pet_film.json','data/ee_extras/recipe/cc/battery_module.json','data/ee_extras/recipe/cc/magnetic_disk_medium.json','data/ee_extras/recipe/cc/materials/ink_cartridge.json','data/computercraft/recipe/cable.json','data/tfc/tags/item/insulation.json','data/tfc/tags/item/rubber.json','data/electroenergetics/recipe/crafting/insulated_wire.json','data/electroenergetics/recipe/crafting/heavily_insulated_wire.json','data/tfc_plans/recipe/create/belt_connector_pressing_rubber.json','data/tfc/recipe/crafting/paper.json','data/destroy/recipe/crafting/empty_carton.json','data/destroy/recipe/filling/milk_carton.json','data/destroy/recipe/filling/apple_juice_carton.json','data/destroy/recipe/crafting/name_tag.json'}
    for x in fs:
        name=x['path']
        if not (name.endswith(('.jar','.zip')) or name.startswith('kubejs/server_scripts/')): continue
        if name in replacements:
            name=replacements[name]; f=a.accepted/'candidate'/name; sha=overlays[name]['sha256']
        else: f=a.pack/name; sha=x['sha256']
        if not f.exists() or digest(f)!=sha: f=a.blobs/sha
        require(f.exists() and digest(f)==sha, 'unverified input: '+name); count+=1
        if name.endswith(('.jar','.zip')):
            archives[name]=f
            with zipfile.ZipFile(f) as z:
                for path in z.namelist():
                    if path in wanted: relevant[path].append((name,json.loads(z.read(path))))
        elif any(k in f.read_text(errors='replace') for k in ('abs_sheet','destroy:abs','ee_extras:cc/materials')): script_hits.append(name)
    require(count==374,'closure incomplete'); require(len(relevant[TARGET])==1 and not script_hits,'target collision')
    before=relevant[TARGET][0][1]; base=ROOT/'ee-extras-mod/recipes/cc-cbr'; after=json.loads((base/TARGET).read_text()); verify_delta(before,after)
    entries=[r['content'] for r in json.loads((base/'entries.json').read_text()) if r['path']==TARGET]; require(entries==[after],'mirror mismatch')
    edges={}
    for path in sorted(wanted):
        sources=relevant[path]
        if not sources: edges[path]=[]; continue
        if '/tags/' in path:
            edges[path]=[{'source':n,'replace':v.get('replace',False),'values':[i if isinstance(i,str) else i['id'] for i in v['values']]} for n,v in sources]; continue
        edges[path]=[{'source':n,'type':v.get('type'),'input_counts':dict(shaped_inputs(v)) if 'pattern' in v and 'key' in v else None, 'ingredient_entries':v.get('ingredients',[]) if 'pattern' not in v else None, 'output':v.get('result',v.get('results'))} for n,v in sources]
    create=next(f for n,f in archives.items() if n.endswith('/create-1.21.1-6.0.10.jar'))
    print(json.dumps({'exact_files':count,'collision_sources':[x[0] for x in relevant[TARGET]],'direct_script_hits':script_hits,'bytecode':bytecode(create,a.mc_dev,a.neoform_metadata),'old_count':compacting_items(before),'new_count':compacting_items(after),'edges':edges,'runtime':'not tested'},indent=2,ensure_ascii=False))

if __name__=='__main__': main()
