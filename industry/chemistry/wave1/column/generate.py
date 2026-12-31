"""Wave 1 fractionator. Build a standalone OBJ, its pixel atlas and an orthographic render.
Run with Python 3, numpy, Pillow and nbtlib from the tfc-addons checkout.
"""
from pathlib import Path
from collections import Counter, defaultdict
from itertools import combinations
from zipfile import ZipFile
import argparse
import json
import sys
import math
import numpy as np
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[3] / "destroy-extras-mod" / "art"))
sys.dont_write_bytecode = True
from generate_reactor import Model  # share the reactor's face, turn and box primitives

# The offsets follow the six-cap 1219 test layout, facing south. One block = 16 units.
OUTLETS = (
    (1, "e", "sulfur", 9),
    (2, "w", "xylenes", 24),
    (3, "e", "toluene", 14),
    (4, "w", "benzene", 53),
    (5, "e", "gas", 1000),
)


def atlas():
    colors = dict(iron="#39474f", shadow="#1c252c", zinc="#84918f", nickel="#b8c5c1",
                  steel="#53656a", patina="#326966", aqua="#488681", black="#262632",
                  brass="#c58b43", copper="#c26b43", bronze="#965237", rose="#de915c",
                  enamel="#d8d8c6", yellow="#e4a941", red="#b84135", cream="#ede7cb",
                  sulfur="#d8b63d", xylenes="#dd7931", toluene="#ad4740", benzene="#4271a5",
                  gas="#409378", oil="#443938", glass="#a3d8d8")
    tiles = {}

    def tile(key, base):
        im = Image.new("RGB", (16, 16), base)
        tiles[key] = im
        return ImageDraw.Draw(im)

    def tone(base, value):
        return tuple(min(255, max(0, int(base[i:i+2],16)+value)) for i in [1,3,5])

    for key, base in colors.items():
        d = tile(key, base)
        for x,y,w,k in [(0,0,15,12), (0,15,15,-18), (6,2,3,7), (0,9,3,-8),
                        (13,3,2,-6), (7,13,3,8), (9,5,4,9), (4,10,5,-4)]:
            d.line((x,y,x+w,y), fill=tone(base,k))
    for label, base in [("plate", "#a4b4b1"), ("hood", "#d0d2c2"), ("paint", "#477672")]:
        d = tile(label, base)
        for x,k in enumerate([-14,-10,-10,-4,0,0,5,8,7,5,1,1,-2,-2,-6,-12]):
            d.line((x,0,x,15), fill=tone(base,k))
        for y,k in [(0,-24),(1,8),(13,-7),(14,-13),(15,-30)]:
            d.line((0,y,15,y), fill=tone(base,k))
        d.line((4,4,8,4),fill=tone(base,10))
        d.line((10,12,12,12),fill=tone(base,-9))

    for _,_,name,_ in OUTLETS:
        color=colors[name]
        d=tile("lens_"+name, "#162a32")
        d.rectangle((1,1,14,14), fill="#263741")
        d.rectangle((1,7,14,14), fill=tone(color,-38))
        d.rectangle((1,7,14,12), fill=color)
        d.line((1,7,14,7), fill=tone(color,62))
        d.line((3,3,3,12),fill="#abced1")
        d.line((4,3,7,3),fill="#eaf4e5")
        d.line((6,5,7,4),fill="#758889")
        for y in range(3,14,3):
            d.line((10 if y%2 else 12,y,14,y), fill="#e1dcc4")

    d=tile("gauge","#ece2c1")
    d.arc((1,1,14,14), 147,334, fill="#293033")
    d.arc((2,2,13,13), 280,330, fill="#c73f33", width=2)
    for i in range(145,310,31):
        a=math.radians(i)
        d.line([(7.5+r*math.cos(a),7.5+r*math.sin(a)) for r in (4,6)],fill="#292c36")
    d.line((7,8,10,3),fill="#bf4a38",width=2)
    d.rectangle((6,7,8,9),fill="#303737")
    d.line((5,11,10,11),fill="#52625e")

    d=tile("fire","#251e22")
    for x in range(1,16,3):
        y=[5,3,4,2,6][(x-1)//3]
        d.rectangle((x,y,x+1,13),fill="#ae4421")
        d.rectangle((x,y+3,x+1,12),fill="#eb862f")
        d.line((x,10,x,12),fill="#ffcc61")
    for y in (1,8,14):
        d.line((0,y,15,y),fill="#4b4a47")
    d=tile("tread","#35434a")
    for x in range(0,16,4):
        for y in range(0,16,4):
            d.rectangle((x,y,x+2,y+2),fill="#252e37")
            d.line((x,y+3,x+2,y+3),fill="#829190")
    d=tile("stud","#536369")
    for y,shade in [(0,"#93a69e"),(1,"#849993"),(13,"#39474c"),(15,"#26303b")]:
        d.line((0,y,15,y), fill=shade)
    for x in (3,11):
        d.rectangle((x,4,x+2,11),fill="#35444b")
        d.rectangle((x,4,x+1,9),fill="#a9b5b3")
    d=tile("vent","#172128")
    for y in [0,4,8,12]:
        d.rectangle((0,y,15,y+1),fill="#546060")
        d.line((0,y,15,y),fill="#8d9996")
    assert len(tiles)<=64
    pixels=Image.new("RGB",(128,128),"#34444b")
    for i, t in enumerate(tiles.values()):
        pixels.paste(t, (16*(i%8),16*(i//8)))
    pixels.save(HERE/"column.png")
    return list(tiles)


class Tower(Model):
    def __init__(self):
        self.tiles = atlas()
        self.faces = []

    def export(self):
        tables = {name:{} for name in ("v","vt","vn")}
        faces = []
        edges = Counter()
        planes = defaultdict(list)

        def idx(tag, vec):
            table=tables[tag]
            key=tuple(round(float(x),6) for x in vec)
            return table.setdefault(key, len(table)+1)

        for points, coords, normal in self.faces:
            assert np.all(points >= [-24,0,-24]) and np.all(points <= [24,96,24])
            assert np.all(coords>0) and np.all(coords<1)
            tokens = []
            for p,t in zip(points,coords):
                tokens.append(f"{idx('v',p/16)}/{idx('vt',t)}/{idx('vn',normal)}")
            for i in range(4):
                a,b,c = points[i-2],points[i-1],points[i]
                assert np.cross(b-a,c-b) @ normal > 0
                edges[tuple(a.round(5)),tuple(b.round(5))]+=1
            plane = (*normal.round(6), round(float(points[0] @ normal),6))
            planes[plane].append(points)
            faces.append("f "+" ".join(tokens))
        assert all(edges[b,a]==n for (a,b),n in edges.items())
        # Detect front-facing coplanar overlaps, allowing a shared edge.
        for plane, group in planes.items():
            for a,b in combinations(group,2):
                if np.any(a.max(0)+1e-5 < b.min(0)) or np.any(b.max(0)+1e-5 < a.min(0)):
                    continue
                axes=np.concatenate([np.cross(plane[:3],np.roll(f,1,axis=0)-f) for f in (a,b)])
                x,y=a@axes.T,b@axes.T
                assert ((x.max(0)-y.min(0)<=1e-6)|(y.max(0)-x.min(0)<=1e-6)).any(), (a,b)
        # Exact port centres at the two side faces. The up-facing flanges are blind.
        for n,side,_,_ in OUTLETS:
            sign=1 if side=="e" else -1
            rims=[pts.mean(axis=0) for pts,_,norm in self.faces
                  if norm[0]*sign>.99999 and abs(pts[0,0]-sign*24)<1e-5
                  and n*16<pts[0,1]<(n+1)*16]
            assert len(rims)==8 and np.allclose(np.mean(rims,axis=0),[sign*24,16*n+8,0])
        obj=["mtllib column.mtl","o column"]
        for tag,table in tables.items():
            obj.extend(tag+" "+" ".join(f"{n:.6f}" for n in values) for values in table)
        obj.extend(["usemtl column",*faces])
        (HERE/"column.obj").write_text("\n".join(obj)+"\n")
        (HERE/"column.mtl").write_text("newmtl column\nKd 1.0 1.0 1.0\nmap_Kd column.png\n")
        print(len(tables["v"]),"vertices,",len(faces),"quads; closed volumes and 5 outlets OK")


def check_recipe(jar):
    """Optional offline check of the game recipe used by this particular visual prototype."""
    with ZipFile(jar) as source:
        spec=json.loads(source.read("data/destroy/recipe/distillation/crude_oil.json"))
    assert spec["type"]=="destroy:distillation" and spec["heat_requirement"]=="heated"
    assert spec["ingredients"]==[{"type":"neoforge:tag","tag":"c:crude_oil","amount":100}]
    assert len(spec["results"])==len(OUTLETS)
    markers=[
        {"octasulfur"}, {"paraxylene","metaxylene","orthoxylene","ethylbenzene"},
        {"toluene"}, {"benzene"}, {"methane","ethene","propene","butadiene"}
    ]
    for n,side,_,mb in OUTLETS:
        output=spec["results"][n-1]
        assert output["id"]=="destroy:mixture" and output["amount"]==mb
        content=output["components"]["destroy:mixture"]["Contents"]
        assert {part["Molecule"] for part in content}=={"destroy:"+k for k in markers[n-1]}
        assert side==("e" if n%2 else "w")
    print("crude_oil: 5 output rows, all markers and volumes OK")


def build():
    m=Tower()
    box,turn=m.box,m.turn
    def shell(*segments, end=None):
        turn((0,0,0),"u",segments,end,sides=16)
    def bolt_circle(y, radius, count=12):
        for i in range(count):
            theta=2*np.pi*i/count
            x,z=radius*np.sin(theta),radius*np.cos(theta)
            box((x-.49,y,z-.49),(x+.49,y+.87,z+.49),"iron",u="nickel")

    # Ground skid with access for heat underneath the controller.
    for x in (-11,11):
        box((x-2,.08,-13),(x+2,1.94,14),"iron")
        box((x-2.1,1.93,-13.1),(x+2.1,2.38,14.1),"steel")
        for z in (-10,10):
            box((x-2.35,0,z-2.25),(x+2.35,.65,z+2.25),"black")
            box((x-1.11,2.34,z-1.11),(x+1.11,11,z+1.11),"zinc")
    for z in (-9.8,9.8):
        box((-12.7,.5,z-1.22),(12.7,2.14,z+1.22),"steel")
    box((-11.6,2.39,-11.6),(11.6,4.1,11.6),"zinc")
    box((-10.55,4,-10.55),(10.55,12,10.55),"patina",w="paint",e="paint",n="paint")
    box((-11.47,11.94,-11.47),(11.47,13.3,11.47),"steel",u="zinc")
    for s in (-1,1):
        x=s*10.54
        box((x-.24,5,-4),(x+.24,10.94,4),"iron",e="vent",w="vent")
    # Controller feed, inspection door and pressure gauge.
    box((.15,4.55,10.36),(6.25,11.53,11.9),"steel",s="fire")
    box((-.2,6.1,11.62),(.4,10.13,12.41),"zinc")
    turn((8,8,0),"s",[(9,1.91,"bronze"),(11.45,1.91,"iron"),(11.66,1.69,"nickel")],"gauge")
    turn((-3.87,8,0),"s",[(9.3,2.52,"iron"),(13.45,2.52,"copper"),
                            (13.45,3.8,"black"),(15.1,3.8,"steel"),(15.45,3.47,"brass"),
                            (15.45,2.31,"oil"),(13.6,2.31,"iron")],"shadow")
    shell((13.26,9.4,"black"),(14,9.4,"bronze"),(14,10.32,"copper"),
          (15.25,10.32,"copper"),(15.69,9.83,"rose"), (15.69,9.4,"black"),
          (16.1,9.4,"iron"))

    # One tray for every listed product, numeric order is bottom to top.
    for i,side,color,_ in OUTLETS:
        y=i*16
        sign=1 if side=="e" else -1
        if i==5:
            shell((80,9.2,"steel"),(81.5,9.2,"stud"),(81.5,9,"nickel"),
                  (92.25,9,"hood"),(92.25,9.46,"iron"),(92.92,9.46,"steel"),
                  (93.17,9.27,"nickel"),(93.17,8.86,"iron"),(94.82,6.41,"plate"),
                  (95.11,4.87,"zinc"))
            bolt_circle(93.08,8.86)
        else:
            shell((y,9.2,"steel"),(y+1.5,9.2,"stud"),(y+1.5,9,"nickel"),
                  (y+13.6,9,"plate"),(y+13.6,9.4,"iron"),
                  (y+14.76,9.4,"zinc"),(y+14.76,9.1,"steel"),(y+15.35,9.1,"shadow"),
                  (y+15.35,9.4,"steel"),(y+16,9.4,"zinc"))
            if i in (1,3):
                bolt_circle(y+14.62,9.2)
        # Recessed, colour-keyed sight glasses, stamped trim and hinged covers.
        turn((0,y+7.82,0),"s",[(8.21,3.89,"iron"),(9.42,3.89,"steel"),(9.42,3.5,"shadow"),
                                 (10.4,3.5,"bronze"),(10.6,3.24,"rose"),(10.6,2.61,"brass"),
                                 (10.19,2.61,"black")],"lens_"+color)
        box((-3.99,y+5.88,9.17),(-3.17,y+9.84,10.42),"iron",s="nickel")
        box((3.03,y+7.01,9.19),(4.13,y+8.52,10.21),"steel",s="nickel")
        # A separate flange and a handwheel on each draw-off line.
        turn((0,y+8,0),side,[(7.35,3.25,"steel"), (10.24,3.25,"zinc"),
                             (10.24,2.12,"iron"),(15.4,2.12,"copper"),(15.4,2.47,"bronze"),
                             (18.43,2.47,"copper"),(18.43,2.1,"rose"),(18.9,2.1,"copper"),
                             (18.9,2.35,"steel"),(20.3,2.35,color),(20.3,2.1,"bronze"),
                             (21.5,2.1,"copper"),(21.5,3.54,"shadow"),(23,3.54,"steel"),
                             (24,3.14,color),(24,2.15,"nickel"),(22.28,2.15,"iron")],"black")
        x=16.95*sign
        turn((x,y+8,0),"s",[(1.36,1.63,"bronze"),(3.2,1.63,"brass"),
                            (3.2,.65,"iron"),(5.3,.65,"steel")])
        turn((x,y+8,0),"s",[(4.72,2.75,"bronze"),(5.5,2.75,"red"),
                            (5.5,2.15,"red"), (4.72,2.15,"bronze")],hollow=True)
        box((x-2.3,y+7.72,4.83),(x+2.3,y+8.28,5.31),"red")
        box((x-.29,y+5.69,4.89),(x+.29,y+10.31,5.34),"red")
        box((x-.68,y+7.32,5.12),(x+.68,y+8.68,5.64),"steel",s="nickel")
        # Outer seam guards on the opposite side.
        x=-sign*9
        box((x-.38,y+3,-2.36),(x+.38,y+12.9,2.36),"zinc",w="paint",e="paint")

    # Inset top hatch with handle. No sixth product port.
    turn((0,0,0),"u",[(94.6,4.55,"black"),(95.48,4.55,"steel"),(95.48,4,"shadow"),(95.94,4,"copper"),(95.94,3.55,"rose")],"vent")

    # Copper return leg and saddle clamps on the side of the jacket.
    for x,z,kind in [(8.46,8.5,"copper"),(-5.4,-9.6,"steel")]:
        turn((x,0,z),"u",[(11.54,1.04,"bronze"),(90.8,1.04,kind)])
        for y in (17.95,33.95,49.95,65.95,81.95):
            turn((x,0,z),"u",[(y,1.34,"iron"),(y+1.24,1.34,"brass" if z>0 else "zinc")])
            box((x-.6,y+.21,min(z,0)),(x+.6,y+.9,max(z,0)),"steel")
        x0,x1=sorted((x,4.87 if z>0 else -2.54))
        box((x0-1.17,89.76,z-1.17),(x1+1.17,92.01,z+1.17),kind)
        e=x0 if z>0 else x1
        box((e-1.1,89.68,min(z,0)-.5),(e+1.1,91.86,max(z,0)+.5),kind)

    # Service platforms with rail openings at the ladder and diagonal braces.
    for y in (29.3,77.3):
        box((-6,y,9.31),(16,y+1.13,18),"steel",u="tread")
        box((-16,y,14.21),(-6,y+1.13,18),"steel",u="tread")
        for s in (-1,1):
            x=s*12
            box((x-4,y,6.1),(x+4,y+1.13,9.31),"steel",u="tread")
            box((s*15.3-.45,y+.85,6.41),(s*15.3+.45,y+8.83,7.26),"yellow")
            box((s*15.3-.39,y+.68,16.75),(s*15.3+.39,y+8.8,17.48),"yellow")
            for h in (4.32,8.62):
                box((s*15.3-.41,y+h,6.3),(s*15.3+.41,y+h+.73,17.45),"yellow")
            # Four step braces keep the underframe readable from both sides.
            for k in range(4):
                xx=s*(6.82+1.69*k)
                box((xx-1.2,y-5.31+1.31*k,6.52-.021*k),(xx+1.2,y-3.79+1.31*k,8.01+.021*k),"iron")
        for x in (-6.5,5.6):
            box((x-.41,y+.57,16.8),(x+.41,y+8.91,17.63),"yellow")
        for h in (4.3,8.6):
            box((-15.74,y+h,16.91),(15.74,y+h+.82,17.72),"yellow")
        box((-16.08,y-.43,17.08),(16.08,y+.28,18.05),"iron")
        for x in (-6.17,6.17):
            box((x-.64,y-1.1,7.1),(x+.64,y-.12,17.5),"iron")
        for x in (-13,9):
            box((x,y-.5,18),(x+4,y+.34,18.2),"yellow")

    # External ladder clear of the WEST outlet handwheels.
    for x in (-12.55,-7.41):
        box((x-.42,1.24,11.49),(x+.42,86.5,12.34),"zinc",s="yellow")
        box((x-.54,1.06,10.9),(x+.54,2.11,13.32),"steel")
    for y in range(4,86,4):
        box((-12.78,y,11.8),(-7.19,y+.69,12.65),"zinc")
    for y in (13.58,45.58,61.58):
        box((-12.79,y,7.3),(-5.14,y+.93,8.5),"steel")
        for x in (-12.55,-7.41):
            box((x-.33,y+.14,7.45),(x+.33,y+1.07,11.95),"iron")

    m.export()


def render(eye=(.35,.27,1), filename="preview.png", w=1000, h=1600):
    """Orthographic textured rendering of the exported mesh, with a CPU depth buffer."""
    lines=(HERE/"column.obj").read_text().splitlines()
    def attrs(key):
        return np.array([list(map(float,row.split()[1:])) for row in lines if row.startswith(key+" ")])
    v,t,n=map(attrs,["v","vt","vn"])
    refs=np.array([[list(map(int,index.split("/"))) for index in row.split()[1:]]
                   for row in lines if row.startswith("f ")])-1
    assert np.min(refs)>=0
    q=v[refs[:,:,0]]
    uv=t[refs[:,:,1]]
    normals=n[refs[:,0,2]]
    tex=np.asarray(Image.open(HERE/"column.png"))
    def unit(v):
        return v/np.linalg.norm(v)
    eye=unit(eye)
    right=unit(np.cross([0,1,0],eye))
    up=np.cross(eye,right)
    projected=q @ np.stack([right,-up,eye],axis=1)
    scale=min((w-60)/np.ptp(projected[:,:,0]), (h-80)/np.ptp(projected[:,:,1]))
    xy=projected[:,:,:2]
    xy-=(xy.max((0,1))+xy.min((0,1)))/2
    xy*=scale
    xy+=[w/2,h/2]
    frame=np.zeros((h,w,4),dtype=np.uint8)
    zbuffer=np.full((h,w),-np.inf)
    sun=unit(eye+up*2-right*1.1)
    for points,coords,norm in zip(projected,uv,normals):
        if norm@eye < .00001: continue
        lum=.58+.24*max(0,norm@eye)+.4*max(0,norm@sun)
        for corners in ([0,1,2],[0,2,3]):
            triangle=points[corners]
            anchor,b,c=triangle
            x,y,z=anchor
            i,j,k=b-anchor
            u,v,t=c-anchor
            det=i*v-j*u
            if abs(det)<.00001: continue
            left,top=np.floor(triangle[:,:2].min(axis=0)).astype(int)
            right_edge,bottom=np.ceil(triangle[:,:2].max(axis=0)).astype(int)
            row,col=np.mgrid[top:bottom,left:right_edge]
            f=((col-x)*v-(row-y)*u)/det
            g=((row-y)*i-(col-x)*j)/det
            depth=z+f*k+g*t
            mask=(f>=-1e-6)&(g>=-1e-6)&(f+g<=1.000001)&(depth>zbuffer[top:bottom,left:right_edge])
            if not np.any(mask): continue
            r,c=row[mask],col[mask]
            zbuffer[r,c]=depth[mask]
            m,o,p=coords[corners]
            tx,ty=((m+np.outer(f[mask],o-m)+np.outer(g[mask],p-m))*128).astype(int).T
            frame[r,c,:3]=(tex[127-ty,tx]*lum).clip(0,255)
            frame[r,c,3]=255
    Image.fromarray(frame).save(HERE/filename)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, help="optionally check the snapshot's Destroy recipe")
    options=parser.parse_args()
    if options.jar:
        check_recipe(options.jar)
    build()
    render()
