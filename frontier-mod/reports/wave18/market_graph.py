"""Reproducible, offline 49f3 reference graph. No execution of recipes or stand calls."""
from collections import Counter
import json
import re
import sys
from export_1204 import exported
from flows_1204 import catalog
from economy_1204 import COINS, audit
from recipe_evidence import links, tokens
from receipts import FILES, read, require

JOB='20261230-201300-49f3'
SHA='b2f991ae9f30e99b1f50f6898c766639af3f4f323fc0bc4e735871755e9327e8'
OUTPUT=set('result results result_fluid item_output output_item output_block result_item secondaries '
           'secondaryOutputs strippingSecondaries stripped unsealed_result sealed_result output_fluid '
           'output jar_output fluid_output outputs secondary_output product slag creosote remainder bonus ores spoils'.split())
GROUPS=set('ingredients inputs item_ingredients fluid_ingredients additives contents'.split())
INPUT=set('ingredient input input_item primary_ingredient input_fluid mold fluid input_block fluid_ingredient '
          'tool soil first_input second_input base template addition jar secondary_input input0 input1 '
          'lower_input higher_input catalyst container primary_fluid batch veinId drill powders added_fluid'.split())
ID=re.compile(r'[a-z0-9_.-]+:[a-z0-9_./-]+')


def expand(value,tags):
    # Unify namespaces across item/fluid/block for a broad search. A tag can also be an ID.
    result=set()
    for path,s in tokens(value):
        if path.endswith('/type'):
            continue
        name=s.removeprefix('#')
        if not ID.fullmatch(name):
            continue
        result.add(name)
        for table in tags.values():
            result.update(table.get(name,()))
    return result


def edge(row,tags):
    groups=[]
    outputs=set()
    extras={}
    payload=row['payload']
    if 'baseRecipe' in payload:
        return edge(dict(row,payload=payload['baseRecipe']),tags)
    for key,value in payload.items():
        if key in OUTPUT or (key=='fluid' and row['serializer'] in
                             ('immersiveengineering:fermenter','immersiveengineering:squeezer')):
            outputs.update(expand(value,tags))
        elif key in INPUT or key in GROUPS or key=='key':
            fields=(value.values() if key=='key' and isinstance(value,dict) else
                    value if key in GROUPS and isinstance(value,list) else [value])
            groups.extend(ids for v in fields if (ids:=expand(v,tags)))
        elif key!='type' and (ids:=expand(value,tags)):
            extras[key]=sorted(ids)
    # A copied primary stack may retain its ID while its components change.
    if any(v=='tfc:copy_input' for _,v in tokens(payload.get('result'))):
        outputs.update(expand(payload.get('primary_ingredient'),tags))
    if row.get('preview') and row['preview']!='minecraft:air':
        outputs.add(row['preview'])
    return groups,outputs,extras


def reachable(edges,start):
    """Fixed point with simultaneous ingredient groups but no counts, energy, wear or slot limits."""
    known=set(start)
    steps=[]
    while True:
        enabled={name for name,(groups,out,_) in edges.items()
                 if groups and out-known and all(group & known for group in groups)}
        if not enabled:
            return steps,known
        new=set().union(*(edges[name][1] for name in enabled))-known
        steps.append(dict(recipes=sorted(enabled),products=sorted(new)))
        known.update(new)


def inspect(recipes,tags,market,full=False):
    lots=market['lots']
    coins={'numismatics:'+c for c in COINS}
    sell={lot['item']['id'] for lot in lots if lot['direction']=='player_sells'}
    edges={n:edge(r,tags) for n,r in sorted(recipes.items())}
    refs=dict(links(recipes,tags,coins | {l['item']['id'] for l in lots}))
    missing=[n for n in refs if not (edges[n][0] and edges[n][1])]
    unassigned=[n for n,rows in refs.items() if any(item not in edges[n][1]
                and not any(item in g for g in edges[n][0]) for _,item,_ in rows)]
    counts=Counter()
    producers={}
    opaque=Counter()
    for name,(groups,out,extras) in edges.items():
        row=recipes[name]
        counts['both' if groups and out else 'inputOnly' if groups else 'outputOnly' if out else 'neither']+=1
        if row['special'] or 'preview' not in row:
            opaque['both' if groups and out else 'partial']+=1
        for item in out & (sell | coins):
            producers.setdefault(item,[]).append(name)
    tiers=[]
    for tier in range(3):
        bought={lot['item']['id'] for lot in lots if lot['direction']=='player_buys' and lot['maxUsesByTier'][tier]}
        steps,known=reachable(edges,bought | coins)
        full_paths=[]
        missing_inputs={}
        no_output=[]
        for name,(groups,out,_) in edges.items():
            if not any(group & known for group in groups):
                continue
            if not out:
                no_output.append(name)
            if out & (sell | coins):
                needs=[sorted(group) for group in groups if not (group & known)]
                if needs:
                    missing_inputs[name]=needs
                else:
                    # Include generators of a good already present at the start, even for a self-loop.
                    full_paths.append(name)
        tiers.append(dict(level=tier+1,steps=steps,reachableBuybacks=sorted(known & sell),
                          transformationsToMoneyOrBuyback=full_paths,extraInputs=missing_inputs,
                          unknownOutputs=no_output,
                          additionalBuybacks=sorted((known-bought) & sell)))
    result=dict(source=JOB,sha256=SHA,recipes=len(edges),serializers=len({r['serializer'] for r in recipes.values()}),
                coverage=counts,opaque=opaque,refs=len(refs),partialRefs=missing,unassignedRefs=unassigned,producers=producers,tiers=tiers,
                tagNamespaces=sorted(tags),denominations=COINS,policy=market['visitPolicy'],
                lots=lots,limits=list(audit(market)),typeOnly=sorted(n for n,r in recipes.items() if len(r['payload'])==1))
    if full:
        result['tags']={k:{a:sorted(b) for a,b in table.items()} for k,table in tags.items()}
        result['references']=refs
        result['edges']={n:dict(inputs=[sorted(g) for g in groups],outputs=sorted(out),
                           unclassified=extras,encoded=recipes[n]['payload'],special=recipes[n]['special'],
                           preview=recipes[n].get('preview')) for n,(groups,out,extras) in edges.items()}
    return result


if __name__=='__main__':
    require(sys.argv[1:] in ([],['--full']),'market_graph.py [--full]')
    receipt=read(FILES/'recipes18-8def5e9a.artifact.json')
    require(receipt['sha256']==SHA,'49f3 digest')
    data=exported(JOB,receipt,(FILES/'recipes18-8def5e9a.latest.txt').read_text())
    raw=catalog('ae80caf6')
    require(raw==catalog('8def5e9a'),'market catalog drift')
    print(json.dumps(inspect(*data,json.loads(raw),bool(sys.argv[1:])),sort_keys=True,ensure_ascii=False))
