"""Offline cross-reference of the live Recipe.CODEC export. Candidate links are not completed crafts."""
from collections import Counter, defaultdict
from gzip import open as gzopen
import json
from pathlib import Path
import re
import sys
from zipfile import ZipFile

from candidate import require, sha
from economy_1204 import JAR, PATH, COINS

OBSERVED = re.compile(r'FRONTIER RECIPES18 OBSERVED recipes=(\d+) items=(\d+) fluids=(\d+) blocks=(\d+) '
                      r'codecErrors=(\d+) previewErrors=(\d+) size=(\d+) sha256=([0-9a-f]{64})$')


def ingest(file, log):
    # stand_log echoes the search expression in its header. Only count actual log rows.
    lines = [line for line in log.splitlines() if not line.startswith('Задание ')]
    markers = [line for line in lines if 'FRONTIER RECIPES18 OBSERVED' in line]
    require(not any('ASSERTFAIL' in line for line in lines) and len(markers)==1, 'ambiguous collection')
    match = OBSERVED.search(markers[0])
    require(match and markers[0].count('FRONTIER RECIPES18 OBSERVED')==1, 'invalid marker')
    *counts, length, digest = match.groups()
    require(0 < int(length) <= 2*1024*1024 and all(int(n)>0 for n in counts[:4]), 'invalid size or empty registry')
    require(file.is_file() and not file.is_symlink() and file.stat().st_size==int(length)
            and sha(file)==digest, 'export mismatch')
    recipes = {}
    tags = {k:{} for k in ('item','fluid','block')}
    with gzopen(file,'rt',encoding='utf-8') as stream:
        for line in stream:
            row = json.loads(line)
            name, kind = row['id'], row['kind']
            if kind=='recipe':
                require(name not in recipes and ('payload' in row) != ('codecError' in row),'recipe '+name)
                recipes[name] = row
            else:
                require(kind in tags and name not in tags[kind] and isinstance(row['members'],list),'tag '+name)
                tags[kind][name] = set(row['members'])
    actual = [len(recipes), *(len(t) for t in tags.values()),
              *(sum(k in row for row in recipes.values()) for k in ('codecError','previewError'))]
    require(actual==list(map(int,counts)), 'row counts')
    return recipes, tags


def tokens(value, path=''):
    if isinstance(value,dict):
        for key, child in value.items():
            yield from tokens(child,path+'/'+key)
    elif isinstance(value,list):
        for i,child in enumerate(value):
            yield from tokens(child,path+'/'+str(i))
    elif isinstance(value,str):
        yield path,value


def links(recipes,tags,targets):
    by_tag = defaultdict(set)
    for kind,table in tags.items():
        for key,members in table.items():
            for item in members & targets:
                by_tag[key].add((kind,item))
    for name,row in sorted(recipes.items()):
        found = set()
        for path,raw in tokens(row.get('payload')):
            key = raw.removeprefix('#')
            if not raw.startswith('#') and key in targets:
                found.add((path,key,'direct'))
            # Include nonstandard tag notation conservatively. An ambiguous reference
            # is a candidate for manual inspection, never evidence of a valid input.
            for kind,item in by_tag.get(key,()):
                found.add((path,item,kind+' tag '+key))
        if row.get('preview') in targets:
            found.add(('preview',row['preview'],'preview'))
        if found:
            yield name, sorted(found)


def summarize(recipes,tags,goods):
    coins = {'numismatics:'+c for c in COINS}
    matched = dict(links(recipes,tags,goods | coins))
    unresolved = Counter(r['serializer'] for r in recipes.values() if 'codecError' in r)
    return dict(total=len(recipes),unencoded=dict(sorted(unresolved.items())),
                opaqueOrSpecial=sum('preview' not in r or r['special'] for r in recipes.values()),
                currency={k:v for k,v in matched.items() if any(item in coins for _,item,_ in v)},
                bySerializer=dict(sorted(Counter(recipes[k]['serializer'] for k in matched).items())),
                references=matched)


if __name__ == '__main__':
    if len(sys.argv)!=3:
        raise SystemExit('recipe_evidence.py frontier-recipes18.jsonl.gz marker-file')
    require(sha(JAR)=='6f4fc86bc01ea028d1e330d925afafdc383ac7c8c206068298c0dfe91e291f41','candidate')
    with ZipFile(JAR) as mod:
        goods = {lot['item']['id'] for lot in json.loads(mod.read(PATH))['lots']}
    rows, tags = ingest(Path(sys.argv[1]), Path(sys.argv[2]).read_text())
    print(json.dumps(summarize(rows,tags,goods),indent=2))
