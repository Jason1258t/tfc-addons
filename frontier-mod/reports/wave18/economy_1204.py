"""Finite market subgraph on the exact player jar. No assumptions about modded processing."""
from fractions import Fraction
import json
from zipfile import ZipFile

from candidate import ROOT, sha, require

COINS = dict(spur=1, bevel=8, sprocket=16, cog=64, crown=512, sun=4096)
JAR = ROOT / 'build/wave18/9dbe2874/frontier-0.1.0-beta.1.jar'
PATH = 'data/frontier/market/catalog.json'


def audit(catalog):
    lots = catalog['lots']
    require(len(lots) == len({row['slot'] for row in lots}) == 16, 'slots')
    for row in lots:
        pay, result = row['paymentStacks'], row['resultStacks']
        selling = row['direction'] == 'player_sells'
        require(selling or row['direction'] == 'player_buys', 'direction')
        goods, coins = (pay, result) if selling else (result, pay)
        require(goods == [dict(item=row['item']['id'], count=row['item']['count'])], 'goods mismatch')
        value = sum(COINS[s['item'].removeprefix('numismatics:')] * s['count'] for s in coins)
        require(all(s['item'].startswith('numismatics:') and s['count']>0 for s in coins)
                and value == row['priceSpur'], 'coin mismatch')
    for tier in range(3):
        paid, received = {}, {}
        for role, policy in sorted(catalog['roleVisits'].items()):
            gross_in = gross_out = 0
            for row in lots:
                if row['role'] != role:
                    continue
                n = row['maxUsesByTier'][tier]
                if not n:
                    continue
                item = row['item']['id']
                unit = Fraction(row['priceSpur'], row['item']['count'])
                if row['direction'] == 'player_sells':
                    gross_in += n * row['priceSpur']
                    received[item] = max(unit, received.get(item, unit))
                else:
                    gross_out += n * row['priceSpur']
                    paid[item] = min(unit, paid.get(item, unit))
            require(gross_in == policy['buybackBudgetSpurByTier'][tier], 'cap')
            yield f'L{tier+1} {role} max_in={gross_in} max_out={gross_out} net_all={gross_in-gross_out}'
        for item in sorted(paid.keys() & received.keys()):
            net = received[item] - paid[item]
            require(net <= 0, 'profitable market cycle '+item)
            yield f'L{tier+1} {item} buy={paid[item]} sell={received[item]} net_per_unit={net}'


if __name__ == '__main__':
    require(sha(JAR) == '6f4fc86bc01ea028d1e330d925afafdc383ac7c8c206068298c0dfe91e291f41', 'candidate')
    with ZipFile(JAR) as mod:
        raw = mod.read(PATH)
    require(raw == (ROOT / 'src/main/resources' / PATH).read_bytes(), 'source drift')
    print(*audit(json.loads(raw)), sep='\n')
