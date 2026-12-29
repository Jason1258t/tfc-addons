# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Compare the RCON results to saved blocks, order rows and stock. Read-only."""
from pathlib import Path
import sys
import nbtlib
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"f17"))
from f16_tank import read_chunk, state

cache=Path.home()/".cache/tfc-plans/stand-queue"

def world(job,marker):
    d=cache/("20261229-"+job)
    assert marker in (d/"rcon.txt").read_text()
    return d/"world"

def rows(level,name,key):
    return nbtlib.load(level/"data"/f"frontier_{name}.dat")["data"][key]

def order(level):
    entry,=rows(level,"fields","Jobs")
    return [entry,*entry["OtherBeds"]]

for job,marker,food in (("105237-fd6b","BARLEY DRILL",48),("105928-0b59","DRILL BOOK18",42)):
    level=world(job,"FRONTIER "+marker+" PASS")
    beds=order(level)
    assert len({int(b["Soil"]) for b in beds})==6
    assert all(str(b["Phase"])=="DONE" and b["Seeds"]==1 and b["Food"]>0 for b in beds)
    assert sum(int(b["Food"]) for b in beds)==food
    box,=(b for b in read_chunk(level,100,100)["block_entities"]
          if (b["x"],b["y"],b["z"])==(1607,200,1604) and b["id"]=="minecraft:chest")
    inventory=sorted((str(s["id"]),int(s["count"])) for s in box["Items"])
    assert inventory==[("tfc:food/barley",food-32),("tfc:food/barley",32),("tfc:seeds/barley",6)]
    print("PASS",job,inventory)

level=world("105223-99fa","FRONTIER F18P PASS")
chunk=read_chunk(level,101,100)
blocks={(int(b["x"]),int(b["z"])):b for b in chunk["block_entities"] if b["y"]==206}
for z in (1609,1613):
    left,right=[blocks[x,z]["TankContent"].get("Fluid",{}) for x in (1620,1624)]
    assert not left.get("amount",0) and right["id"]=="minecraft:water" and right["amount"]==512
    for x in (1621,1623):
        props=state(chunk,x,206,z)["Properties"]
        assert {k for k,v in props.items() if v=="true"}=={"west","east"}
networks=rows(level,"networks","Networks")
assert len(networks)==2 and not any("Irrigation" in n for n in networks)
print("PASS external pumps, two straight lines, two loads of 512 mB, both reservations cleared")

level=world("105214-df7f","FRONTIER T17 PASS")
jobs=order(level)
assert len(jobs)==2 and jobs[0]["Cycles"]==16 and all(j["Phase"]=="SCOUT" and j["Status"]=="ACCESS" for j in jobs)
sites=rows(level,"irrigation","Sites")
assert len(sites)==2 and sum(bool(s.get("Dry")) for s in sites)==1 and all(len(s["Beds"])==1 for s in sites)
assert {int(j["Soil"]) for j in jobs}=={int(s["Beds"][0]) for s in sites}
print("PASS book, two distinct beds, one dry, 16 cycles commissioned, no inferred harvest")

level=world("123417-a8f7","FRONTIER REGROW18 PASS pumpkin")
job,=rows(level,"fields","Jobs")
assert (job["Crop"],job["Phase"],job["Finish"],job["Harvests"])==("PUMPKIN","DONE","STOPPED",2)
assert not job["Cargo"]
box,=(b for b in read_chunk(level,100,100)["block_entities"]
      if (b["x"],b["y"],b["z"])==(1607,200,1604) and b["id"]=="minecraft:chest")
stock,=box["Items"]
assert stock["id"]=="tfc:pumpkin" and stock["count"]==2
assert stock["components"]["tfc:food"]["creation_date"]==7056000
field=read_chunk(level,101,100)
assert state(field,1619,200,1604)["Name"]=="tfc:crop/pumpkin"
assert state(field,1619,200,1603)["Name"]=="tfc:pumpkin"
root,=(b for b in field["block_entities"] if (b["x"],b["y"],b["z"])==(1619,200,1604))
stem=root["components"]["minecraft:custom_data"]["FrontierPumpkinStem"]
receipt=box["NeoForgeData"]
for key,mark in (("Order","FrontierFieldOrder"),("Farmer","FrontierFarmOwner")):
    assert tuple(stem[key])==tuple(job[key])==tuple(receipt[mark])
assert stem["Work"]==job["Work"] and stem["Stem"]==job["Soil"]+1
print("PASS pumpkin, two dated fruits in stock, original stem and north control preserved")
