"""Offline screening. A priced route is a candidate for live inspection, never a successful craft."""
from collections import Counter, defaultdict
from fractions import Fraction
from hashlib import sha256
import json
from math import lcm
from pathlib import Path
import re
import sys

from economy_1204 import audit, COINS
from flows_1204 import catalog, lines
from recipe_evidence import ingest
from receipts import HERE, read, require

COIN = {'numismatics:'+k:v for k,v in COINS.items()}
JOB = '20261230-155510-83c0'
EDGE = re.compile(r'(\S+) ([1-3])x([1-3]) (\S+) -> (\d+) (\S+) rest=\[([^]]+)\] cost=(\d+) pricedOutput=(\d+)')


def sample():
    rows = lines('probe-economy',JOB,None,'8a95ac2e','FRONTIER GRAPH18 ')
    summary = [row for row in rows if row.startswith('SAMPLED ')]
    edges = [row[5:] for row in rows if row.startswith('edge ')]
    require(len(summary)==1 and len(edges)==len(set(edges))==5, 'sample receipt')
    stats = dict(x.split('=') for x in summary[0].split()[1:])
    require(stats['grids']=='144' and stats['hits']=='5' and stats['errors']=='0', 'grid coverage')
    return stats, edges


def preview_signature(recipes, edges):
    # Rebuild the preview strings from MarketGraph18.run, reusing only the five *old* grid lines.
    rows = list(edges)
    opaque = Counter()
    for name,row in recipes.items():
        key = name+' '+row['serializer']
        if 'previewError' in row:
            rows.append(key+' ERROR '+row['previewError'])
            continue
        if row['special'] or 'preview' not in row:
            opaque[row['serializer']] += 1
        rows.append(key+(' special ' if row['special'] else ' ')+
                    row.get('preview','minecraft:air')+' '+str(row.get('count',0)))
    return sha256('\n'.join(sorted(rows)).encode()).hexdigest(), dict(opaque)


def choices(ingredient, tags):
    if isinstance(ingredient,list):
        return set().union(*(choices(x,tags) for x in ingredient))
    if isinstance(ingredient,dict):
        if set(ingredient)=={'item'} and isinstance(ingredient['item'],str):
            return {ingredient['item']}
        if set(ingredient)=={'tag'}:
            return tags.get(ingredient['tag'],set())
    return set()


def craft(row, tags):
    # Allow plain vanilla crafting only. Every occupied slot must accept the same item.
    payload = row.get('payload')
    if row['special'] or not isinstance(payload,dict) or payload.get('type')!=row['serializer']:
        return []
    output = payload.get('result')
    if not isinstance(output,dict) or set(output)-{'id','count'} or 'id' not in output:
        return []
    count = output.get('count',1)
    if type(count)!=int or count<=0 or (output['id'],count)!=(row.get('preview'),row.get('count')):
        return []
    if row['serializer']=='minecraft:crafting_shapeless':
        slots = payload.get('ingredients',[])
    elif row['serializer']=='minecraft:crafting_shaped':
        slots = [payload['key'].get(ch) for line in payload['pattern'] for ch in line if ch!=' ']
    else:
        return []
    if not 1<=len(slots)<=9:
        return []
    common = set.intersection(*(choices(slot,tags) for slot in slots))
    return [(item,len(slots),row['id'],output['id'],count) for item in sorted(common)]


def observed(edges, lots):
    costs = {lot['item']['id']:Fraction(lot['priceSpur'],lot['item']['count'])
             for lot in lots if lot['direction']=='player_buys'} | COIN
    for edge in edges:
        m = EDGE.fullmatch(edge)
        require(m, 'unknown grid output')
        source,width,height,recipe,amount,product,rest,cost,value = m.groups()
        spent = int(width)*int(height)
        require(rest.split(', ')==['0 minecraft:air']*spent and
                costs[source]*spent==int(cost) and value=='0','sample cost or return')
        yield source,spent,recipe,product,int(amount)


def routes(lots, transforms, tier, depth=3):
    """Minimum exact batch via rational quantities. No partial lots, discarded outputs or borrowed inputs."""
    start, end = [], defaultdict(list)
    graph = defaultdict(list)
    for source,n,name,product,m in sorted(set(transforms)):
        graph[source].append((n,name,product,m))
    for lot in lots:
        cap = lot['maxUsesByTier'][tier-1]
        if not cap:
            continue
        item = lot['item']
        if lot['direction']=='player_buys':
            start.append((item['id'],item['count'],lot['slot'],lot['priceSpur'],cap))
        else:
            end[item['id']].append((item['count'],lot['slot'],lot['priceSpur'],cap))
    for coin,price in COIN.items():
        start.append((coin,1,coin,price,None))
        end[coin].append((1,coin,price,None))

    def visit(item, qty, chain, scale):
        for size,slot,price,limit in end[item]:
            if not chain and item in COIN:
                continue
            uses = qty/size
            buy = lcm(scale,uses.denominator)
            sell = int(uses*buy)
            fits = (cap is None or buy<=cap) and (limit is None or sell<=limit)
            yield dict(tier=tier,source=entry,buy=buy,path=chain,target=slot,sell=sell,
                       cost=buy*paid,gross=sell*price,delta=sell*price-buy*paid,fitsSlots=fits)
        if len(chain)<depth:
            for n,name,product,m in graph[item]:
                crafts = qty/n
                yield from visit(product,crafts*m,chain+[(name,item,n,product,m)],
                                 lcm(scale,crafts.denominator))
    for item,size,entry,paid,cap in start:
        yield from visit(item,Fraction(size),[],1)


def report(export=None):
    raw = catalog('8a95ac2e')
    require(raw==catalog('8def5e9a')==catalog('c43e17af')==catalog('ae80caf6'), 'market drift')
    market = json.loads(raw)
    list(audit(market))
    lots = market['lots']
    stats, edges = sample()
    result = dict(sample=JOB,gridSummary=stats)
    if export is None:
        transforms = list(observed(edges,lots))
        result['mode'] = '83c0 observed grid outputs only'
    else:
        recipes,tags = export
        digest,counts = preview_signature(recipes,edges)
        old = read(HERE/'opaque-83c0.json')
        result.update(mode='encoded uniform vanilla crafting candidates only',
                      previewShaWithOldEdges=digest,previewMatches=digest==stats['sha'],
                      opaqueCountsMatch=counts==old['counts'],total=len(recipes))
        transforms = []
        outside = Counter()
        for row in recipes.values():
            paths = craft(row,tags['item'])
            if paths:
                transforms.extend(paths)
            else:
                outside[row['serializer']] += 1
        result['outsideSubsetBySerializer'] = dict(sorted(outside.items()))
    candidates = [r for tier in (1,2,3) for r in routes(lots,transforms,tier)]
    result.update(uniqueTransforms=len(set(transforms)),routes=candidates,
                  positiveWithinSlotLimits=sum(r['fitsSlots'] and r['delta']>0 for r in candidates))
    return result


if __name__ == '__main__':
    if len(sys.argv) not in (1,3):
        raise SystemExit('routes_1204.py [frontier-recipes18.jsonl.gz marker-file]')
    data = ingest(Path(sys.argv[1]), Path(sys.argv[2]).read_text()) if len(sys.argv)==3 else None
    print(json.dumps(report(data),indent=2))
