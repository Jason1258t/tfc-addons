"""Open PCB etching tray. Run with Python 3 and Pillow. Local front is north."""
from pathlib import Path
import json
from itertools import combinations
from PIL import Image, ImageDraw

ASSETS = Path(__file__).resolve().parents[1] / "src/main/resources/assets/destroy_extras"
PREFIX = "destroy_extras:block/machines/bath_"
TEX = ASSETS / "textures/block/machines"
BOARDS = [round(16*(.23+i*.18),2) for i in range(4)]  # EtchingBathRenderer


def textures():
    tiles = {}

    def tile(name, color):
        image = Image.new("RGBA", (16,16), color)
        tiles[name]=image
        return ImageDraw.Draw(image)

    def tone(base, delta):
        return tuple(max(0,min(255,int(base[i:i+2],16)+delta)) for i in (1,3,5))

    for name,color in dict(iron="#34414a", steel="#73858a", tin="#a8b7b6", brass="#dfac5e",
                           copper="#bd6941", enamel="#dedfce", teal="#3e746c").items():
        d=tile(name,color)
        for x,y,w,k in [(2,2,4,9),(1,8,2,-6),(9,4,4,-6),(6,13,2,9),(13,9,2,7),(4,5,3,-4)]:
            d.line((x,y,x+w,y),fill=tone(color,k))
        d.line((0,15,0,0,15,0),fill=tone(color,22))
        d.line((15,1,15,15,1,15),fill=tone(color,-24))

    d=tile("panel","#315755")
    d.rectangle((1,1,14,14),fill="#62918a")
    d.rectangle((2,2,14,14),fill="#3e746c")
    for x in (1,13):
        for y in (1,13):
            d.rectangle((x,y,x+1,y+1),fill="#293638")
            d.point((x,y),fill="#c9d1c5")
    for x in (4,7,10):
        d.rectangle((x,4,x+1,12),fill="#305951")
        d.line((x,4,x,11),fill="#55837c")

    # An unlit, open inspection slit. The exposed fluid is the actual input.
    d=tile("glass",(0,0,0,0))
    d.rectangle((0,0,15,15),outline="#223034")
    d.line((2,8,2,2,5,2),fill="#98bfbd")
    d.line((4,5,6,3),fill="#c9e6d9")
    d.line((2,10,2,13),fill="#59858b")
    for y in (2,4,6,8,10,12,14):
        d.line((10 if y%4==0 else 12,y,14,y),fill="#d2dfd4")

    d=tile("floor","#b2b9ae")
    d.rectangle((1,1,14,14),fill="#d8d9c9")
    for pos in BOARDS:
        y=round((pos-.55)*16/14.9)
        d.line((2,y,13,y),fill="#86918b")
        d.line((2,y+1,13,y+1),fill="#e8e7d4")

    d=tile("clamp","#93482e")
    d.rectangle((2,0,13,15),fill="#be693f")
    d.line((4,0,4,15),fill="#d07a4a")
    for y in (2,12):
        d.rectangle((4,y,11,y+1),fill="#4b3933")
        d.rectangle((5,y,9,y),fill="#c9bbaa")

    d=tile("board","#263634")
    d.rectangle((1,1,14,14),fill="#315751")
    d.rectangle((2,2,13,13),fill="#193d38")
    for path in [[(3,3),(5,3),(5,6),(11,6)],[(8,3),(12,3)],[(3,9),(7,9),(7,12),(12,12)],
                 [(3,12),(5,12)],[(10,9),(12,9)]]:
        d.line(path,fill="#da8646")
        for x,y in (path[0],path[-1]):
            d.rectangle((x-1,y-1,x,y),fill="#f7be66")
            d.point((x,y),fill="#813c2e")

    d=tile("drain","#253239")
    for a,col in [(1,"#d98345"),(2,"#ac5934"),(3,"#b8bfb4"),(4,"#3e4c4e"),(5,"#151721")]:
        d.ellipse((a,a,15-a,15-a),fill=col)
    for x in (6,9):
        d.line((x,5,x,10),fill="#718185")
    for x in (2,12):
        for y in (2,12):
            d.rectangle((x,y,x+1,y+1),fill="#afbcb9")
    for name,image in tiles.items():
        image.save(TEX/f"bath_{name}.png")
    return {key:PREFIX+key for key in tiles}


def build():
    palette=textures()
    parts=[]

    def box(lo, hi, material, **overrides):
        lo,hi=([round(v,3) for v in point] for point in (lo,hi))
        assert all(0<=a<b<=16 for a,b in zip(lo,hi))
        # The entire liquid prism and all board planes above it remain clear.
        assert hi[1]<=2 or lo[0]>=14 or hi[0]<=2 or lo[2]>=14 or hi[2]<=2
        faces={}
        for side in ("north","south","west","east","up","down"):
            mat=overrides.get(side,material)
            if mat is not None:
                assert mat in palette
                faces[side]={"uv":[0,0,16,16],"texture":"#"+mat}
        parts.append({"from":lo,"to":hi,"faces":faces})

    # Lower drain flange at the centre of the bottom face and isolated feet.
    box((4.8,0,4.8),(11.2,1.18,11.2),"steel",down="drain")
    box((.7,1.14,.7),(15.3,1.89,15.3),"iron")
    box((.55,1.89,.55),(15.45,2,15.45),"tin",up="floor")
    for x in (.46,12.85):
        for z in (.46,12.85):
            box((x,0,z),(x+2.69,1.65,z+2.69),"iron")

    # Side and rear walls. The front consists of two cheeks surrounding an open gauge.
    box((1,2,2),(2,13.4,14),"teal",east="enamel",west="panel")
    box((14,2,2),(15,13.4,14),"teal",west="enamel",east="panel")
    box((1,2,14),(15,13.4,15),"teal",north="enamel",south="panel")
    for a,b in ((1,4.6),(11.4,15)):
        box((a,2,1),(b,13.4,2),"teal",south="enamel")
    for a,b in ((2,4.26),(11.26,13.4)):
        box((4.6,a,1),(11.4,b,2),"teal",south="enamel")
    box((4.6,4.26,1.21),(11.4,11.26,1.39),"iron",north="glass",south="glass")
    for x in (3.99,11.4):
        box((x,3.8,.47),(x+.61,11.71,1),"copper",north="brass")
    for y in (3.71,11.26):
        box((4.6,y,.47),(11.4,y+.55,1),"copper",north="brass")

    # Copper supports, clamped to the enamel trough with a pair of steel belts.
    for x in (.31,14.22):
        for z in (.31,14.22):
            box((x,2.1,z),(x+1.47,13.3,z+1.47),"clamp")
    for y in (2.27,12.11):
        for z in (.12,14.48):
            box((.07,y,z),(15.93,y+.89,z+1.4),"steel",up="tin")
        for x in (.11,14.59):
            box((x,y,1.52),(x+1.3,y+.89,14.48),"steel",up="tin")
    for x in (.08,15.52):
        box((x,5.04,5.04),(x+.4,10.96,10.96),"iron",east="board",west="board")
        box((x+.08,4.37,4.42),(x+.32,5.04,11.58),"brass")
    for a,b in ((.48,1.05),(14.95,15.52)):
        box((a,4.47,4.47),(b,11.53,11.53),"steel")

    # A recessed rear union leaves the drain on the lower face unambiguous.
    box((5.21,5.21,15),(10.79,10.79,15.46),"iron")
    box((5.51,5.51,15.46),(10.49,10.49,16),"copper",south="drain")

    # The four pairs of bronze clips follow z = 16 × (.23 + slot × .18).
    for z in (.34,14):
        box((.34,13.4,z),(15.66,14.44,z+1.66),"enamel",up="tin")
    for x in (.34,14):
        box((x,13.4,2),(x+1.66,14.44,14),"enamel",up="iron")
        for pos in BOARDS:
            for a,b in ((-.98,-.31),(.31,.98)):
                box((x+.04,14.44,round(pos+a,2)),(x+1.61,15.42,round(pos+b,2)),"copper",up="brass")
    # Reject coplanar faces with positive overlapping area and the same normal.
    for a,b in combinations(parts,2):
        for axis in range(3):
            if a["from"][axis]!=b["from"][axis] and a["to"][axis]!=b["to"][axis]:
                continue
            assert any(min(a["to"][k],b["to"][k])<=max(a["from"][k],b["from"][k])
                       for k in range(3) if k!=axis)
    palette["particle"]=palette["teal"]
    model={"parent":"minecraft:block/block","render_type":"minecraft:cutout","textures":palette}
    rows=[json.dumps(model,indent=2)[:-2]+',','  "elements": [']
    for i,element in enumerate(parts):
        rows.append('    {')
        for key in ("from","to"):
            rows.append(f'      "{key}": {json.dumps(element[key])},')
        rows.append('      "faces": {')
        rows.append(",\n".join(f'        "{key}": {json.dumps(value)}' for key,value in element["faces"].items()))
        rows.extend(['      }','    }'+(',' if i+1<len(parts) else '')])
    rows.extend(['  ]','}'])
    spec="\n".join(rows)+"\n"
    assert json.loads(spec)==dict(model,elements=parts)
    (ASSETS/"models/block/etching_bath.json").write_text(spec)
    print(len(parts),"cuboids, slots",BOARDS)


if __name__=="__main__":
    build()
