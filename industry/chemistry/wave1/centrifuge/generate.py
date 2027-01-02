"""Generate the three original models of the Destroy separator. Requires Pillow and NumPy."""
import json
from collections import Counter
from itertools import product
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

import numpy as np
from PIL import Image, ImageDraw, ImageColor

ROOT = Path(__file__).resolve().parent
PACK = ROOT / "pack"
ASSETS = PACK / "assets/destroy"
MODELS = ASSETS / "models/block/centrifuge"
TEXTURE = ASSETS / "textures/block/centrifuge/wave1.png"
TEXTURE_ID = "destroy:block/centrifuge/wave1"
PALETTE = {
    "black": "#202527", "steel": "#57666b", "iron": "#3e4b50", "silver": "#aebbbd",
    "glint": "#d3d9d3", "alloy": "#798b8e", "enamel": "#dedac5", "ceramic": "#f0e9ce",
    "rim": "#9d9a83", "green": "#356860", "teal": "#639589", "jade": "#294945",
    "brass": "#e6af54", "bronze": "#985538", "copper": "#c86b41", "peach": "#eb9959",
    "blue": "#438bda", "orange": "#efa831", "aqua": "#4ac6bb", "shadow": "#13181b",
    "safety": "#cb4435", "burnt": "#8f372f", "marker": "#f0da8a",
}
X, Y, Z = np.eye(3)
SIDES = {"east": (-Z, Y, X), "west": (Z, Y, -X), "up": (X, -Z, Y),
         "down": (X, Z, -Y), "south": (X, Y, Z), "north": (-X, Y, -Z)}


def atlas():
    image = Image.new("RGB", (128, 128), PALETTE["iron"])
    tiles = {}

    def tile(name, color):
        result = Image.new("RGB", (16, 16), color)
        tiles[name] = result
        return ImageDraw.Draw(result)

    for name, color in PALETTE.items():
        draw = tile(name, color)
        rgb = ImageColor.getrgb(color)

        def tone(delta):
            return tuple(min(255, max(0, c + delta)) for c in rgb)

        for x, y, d, length in [(0, 3, 5, 3), (2, 12, 8, 2), (7, 7, -7, 3), (4, 9, -5, 2),
                                (12, 10, 4, 2), (11, 6, 8, 3), (10, 5, 5, 2), (2, 2, -6, 3)]:
            draw.line((x, y, x + length, y), fill=tone(d))
        draw.line((0, 15, 0, 0, 15, 0), fill=tone(18))
        draw.line((15, 1, 15, 15, 0, 15), fill=tone(-24))

    d = tile("vent", PALETTE["iron"])
    for y in (2, 6, 10):
        d.rectangle((1, y, 14, y+2), fill=PALETTE["shadow"])
        d.line((2, y+3, 13, y+3), fill=PALETTE["alloy"])
    d = tile("hazard", PALETTE["black"])
    for x in range(-16, 20, 8):
        d.polygon([(x, 15), (x+3, 15), (x+19, 0), (x+16, 0)], fill=PALETTE["brass"])
    d = tile("rotor", PALETTE["jade"])
    for x, y in product((1, 14), (1, 14)):
        d.point((x, y), fill=PALETTE["silver"])
    d.ellipse((2, 2, 13, 13), outline=PALETTE["ceramic"])
    d.ellipse((6, 6, 9, 9), fill=PALETTE["brass"])
    for x, y in [(7, 4), (4, 9), (10, 9)]:
        d.rectangle((x, y, x+1, y+1), fill=PALETTE["ceramic"])
    for idx, texture in enumerate(tiles.values()):
        image.paste(texture, (idx % 8 * 16, idx // 8 * 16))
    TEXTURE.parent.mkdir(parents=True, exist_ok=True)
    image.save(TEXTURE)
    return list(tiles)


class Mesh:
    def __init__(self, names):
        self.names = names
        self.faces = []

    def face(self, corners, material, uv=None):
        p = np.array(corners, float)
        normal = np.cross(p[1] - p[0], p[2] - p[1])
        assert np.linalg.norm(normal) > 1e-6
        normal /= np.linalg.norm(normal)
        assert abs(normal @ (p[3] - p[0])) < 1e-6
        for i in range(4):
            assert np.cross(p[i-1] - p[i-2], p[i] - p[i-1]) @ normal > 0
        if uv is None:
            uv = np.array([[0, 0], [1, 0], [1, 1], [0, 1]], float)
            if material in PALETTE:
                size = np.linalg.norm(p[[1, 3]] - p[0], axis=1)
                uv = .5 + (uv - .5) * np.minimum(1, size/8)
        i = self.names.index(material)
        tex = (np.array([i % 8, 7-i//8]) + (uv*15 + .5)/16)/8
        self.faces.append((p, tex, normal))

    def box(self, start, end, material, angle=0, **sides):
        center = np.add(start, end)/2
        half = np.subtract(end, start)/2
        assert np.min(half) > 0
        a = np.radians(angle)
        rot = np.array([[np.cos(a), 0, -np.sin(a)], [0, 1, 0], [np.sin(a), 0, np.cos(a)]])
        for key, (u, v, n) in SIDES.items():
            vertices = [center + half*(n + i*u + j*v) for i, j in [(-1,-1), (1,-1), (1,1), (-1,1)]]
            self.face((np.array(vertices) - 8) @ rot.T + 8, sides.get(key, material))

    def lathe(self, profile, top, direction="up", origin=(8, 0, 8), sides=12):
        """The radial values are apothems. Keep flat faces aligned to the hose axes."""
        u, v, axis = SIDES[direction]
        theta = np.pi * (1 + 2*np.arange(sides))/sides
        shape = np.stack((np.cos(theta), np.sin(theta)), axis=1)/np.cos(np.pi/sides)
        basis = np.outer(shape[:, 0], u) + np.outer(shape[:, 1], v)
        rings = [np.array(origin) + y*axis + r*basis for y, r, _ in profile]
        for j in range(1, len(rings)):
            for i in range(-1, sides-1):
                self.face([rings[j-1][i], rings[j-1][i+1], rings[j][i+1], rings[j][i]], profile[j][2])
        for ring, mat, flip in [(rings[0], profile[0][2], True), (rings[-1], top, False)]:
            for j in range(1, sides-2, 2):
                idx = [0, j, j+1, j+2]
                if flip:
                    idx.reverse()
                self.face(ring[idx], mat, (shape[idx]+1)/2)

    def save(self, name):
        pos, tex, norm, loops, edges = {}, {}, {}, [], Counter()

        def index(table, row):
            key = tuple(float(round(x, 6)) for x in row)
            return table.setdefault(key, len(table)+1)

        for points, coords, normal in self.faces:
            assert np.min(coords) > 0 and np.max(coords) < 1
            vertex = [index(pos, p/16) for p in points]
            assert len(set(vertex)) == 4
            edges.update((vertex[i-1], vertex[i]) for i in range(4))
            triplets = [f"{i}/{index(tex, c)}/{index(norm, normal)}" for i, c in zip(vertex, coords)]
            loops.append("f " + " ".join(triplets))
        assert all(edges[(b, a)] == count for (a, b), count in edges.items())
        rows = ["mtllib wave1.mtl", "o " + name]
        for key, table in [("v", pos), ("vt", tex), ("vn", norm)]:
            rows.extend(key + " " + " ".join(f"{n:.6f}" for n in values) for values in table)
        rows.extend(["usemtl separator", *loops])
        print(name, len(pos), "vertices,", len(loops), "quads")
        (MODELS / f"{name}.obj").write_text("\n".join(rows)+"\n", encoding="utf-8")
        model = dict(parent="minecraft:block/block", loader="neoforge:obj", flip_v=True,
                     automatic_culling=False, textures=dict(particle=TEXTURE_ID),
                     model=f"destroy:models/block/centrifuge/{name}.obj")
        if name == "item":
            model["display"] = {"gui": dict(rotation=[26, 34, 0], scale=[.6]*3)}
        write(MODELS / f"{name}.json", model)


def housing(mesh):
    box, spin = mesh.box, mesh.lathe
    # Rubber isolators, cast base, enamel drives and ventilation.
    for x, z in product((2.1, 13.9), repeat=2):
        box((x-1.6, .05, z-1.6), (x+1.6, .94, z+1.6), "black")
    box((.35, .9, .35), (15.65, 1.53, 15.65), "iron")
    box((.67, 1.53, .67), (15.33, 3.64, 15.33), "green", up="jade")
    box((.36, 3.64, .36), (15.64, 4.07, 15.64), "steel", up="alloy")
    for a in (0, 90, 180):
        box((5, 1.8, 15.31), (11, 3.42, 15.45), "steel", a, south="vent")
        for x in (2, 13):
            box((x, 2.04, 15.29), (x+.95, 3.02, 15.52), "iron", a, south="silver")
    spin([(4.05, 6.25, "steel"), (4.72, 6.25, "silver"), (5.36, 4.2, "alloy"),
          (5.8, 4.2, "iron")], "black")
    # Cap, inspection stripe, bolted lid and two forged handles.
    spin([(10.19, 4.2, "black"), (10.68, 4.2, "steel"), (11.98, 6.7, "alloy"),
          (12.52, 6.7, "steel"), (12.52, 7.24, "black"), (12.94, 7.24, "silver"),
          (12.94, 7, "rim"), (14.84, 7, "enamel"), (14.84, 7.27, "glint"),
          (15.19, 7.27, "steel"), (15.19, 6.5, "silver"), (16.15, 4.25, "silver")], "alloy")
    for i in range(12):
        a = np.pi*i/6
        x, z = 8+6.84*np.cos(a), 8+6.84*np.sin(a)
        box((x-.29, 15.16, z-.29), (x+.29, 15.58, z+.29), "steel", up="iron")
    for a in (0, 180):
        for x in (6.25, 9.18):
            box((x, 15.42, 12.27), (x+.57, 16.77, 12.9), "alloy", a)
        box((6.19, 16.68, 12.21), (9.81, 17.24, 12.96), "iron", a)
        box((6.83, 12.78, 14.97), (9.17, 15.03, 15.18), "bronze", a, south="rotor")
    for a in (90, 270):
        box((6.5, 13.35, 14.97), (9.5, 14.43, 15.08), "iron", a, south="hazard")
    # Four steel tie rods support the fixed lid outside the swept radius.
    for a in range(0, 360, 90):
        box((.52, 4.06, .52), (2.18, 5.08, 2.18), "steel", a, up="silver")
        box((.63, 5.08, .63), (1.66, 12.35, 1.66), "alloy", a, west="steel")
        box((.41, 5.15, .41), (1.81, 5.69, 1.81), "bronze", a, up="peach")
        box((.41, 10.77, .41), (1.81, 11.31, 1.81), "bronze", a, up="peach")
        box((.45, 11.92, .45), (2.14, 12.91, 2.14), "steel", a)
        box((.58, 12.84, .58), (3.98, 13.59, 3.98), "alloy", a)
        box((.69, 13.59, .69), (1.64, 14.1, 1.64), "iron", a, up="steel")
    # A stationary outboard pipe keeps clear of the rotor throughout the whole revolution.
    box((-1.87, 2.01, 7.53), (.82, 3.29, 8.47), "copper")
    box((-1.62, 3.22, 7.55), (-.95, 6.87, 8.45), "bronze")
    box((-1.93, 2.22, 7.33), (-.82, 3.44, 8.67), "peach")
    spin([(.87, 1.7, "steel"), (1.36, 1.7, "copper"), (1.36, 2.12, "iron"),
          (1.96, 2.12, "steel"), (1.96, 1.36, "orange"), (1.71, 1.28, "bronze")],
         "shadow", "west", (0, 8, 8), 8)
    # Centre feed and lower outlet.
    for side, start, color in [("up", 16.09, "blue"), ("down", -.92, "aqua")]:
        end = 17.96 if side == "up" else 1.96
        spin([(start, 1.76, "iron"), (end-.68, 1.76, "copper"), (end-.68, 2.26, "bronze"),
              (end, 2.26, "steel"), (end, 1.45, color), (end-.2, 1.35, "silver"),
              (end-.81, 1.35, "black")], "shadow", side, sides=8)


def rotor(mesh):
    # Moving bowl, ring gear, shaft collar and two opposed visual index marks.
    mesh.lathe([(5.83, 3.4, "black"), (6.24, 3.4, "steel"), (6.62, 5.85, "silver"),
                (6.95, 5.85, "iron"), (6.95, 7.2, "bronze"), (7.21, 7.2, "copper"),
                (8.76, 7.2, "bronze"), (9.04, 7.2, "copper"), (9.04, 5.85, "peach"),
                (9.42, 5.85, "silver"), (9.91, 3.4, "alloy"), (10.16, 3.4, "steel")], "black", sides=16)
    for i in range(8):
        mesh.box((6.78, 7.02, 14.94), (9.22, 8.98, 16.52), "copper", 45*i,
                 up="brass" if i % 4 == 0 else "peach", south="safety" if i % 4 == 0 else "copper")


def write(path, obj):
    path.write_text(json.dumps(obj, indent=2, ensure_ascii=False)+"\n", encoding="utf-8")


def generate():
    MODELS.mkdir(parents=True, exist_ok=True)
    write(PACK / "pack.mcmeta", {"pack": {"pack_format": 34, "description": "TFC Industry · Центрифуга. Промышленный сепаратор"}})
    tiles = atlas()
    shell, moving, assembled = (Mesh(tiles) for _ in range(3))
    housing(shell)
    rotor(moving)
    assembled.faces = shell.faces + moving.faces
    (MODELS / "wave1.mtl").write_text(
        f"newmtl separator\nKd 1.0 1.0 1.0\nmap_Kd {TEXTURE_ID}\n", encoding="utf-8")
    # Vertical and radial exclusions work for every yaw, including between ticks.
    pts = np.concatenate([p for p, _, _ in moving.faces])
    radius = np.max(np.linalg.norm(pts[:, [0, 2]]-8, axis=1))
    bottom, top = pts[:, 1].min(), pts[:, 1].max()
    for points, _, _ in shell.faces:
        if points[:, 1].min() < top and points[:, 1].max() > bottom:
            # Minimum radius of the AABB of this face is a lower bound for all its points.
            plane = points[:, [0, 2]]
            closest = np.clip([8, 8], plane.min(axis=0), plane.max(axis=0))
            assert np.linalg.norm(closest-8) > radius
    print("Rotor envelope", bottom, top, radius)
    for mesh, name in [(shell, "block"), (moving, "inner"), (assembled, "item")]:
        mesh.save(name)
    # Exact file list avoids including unrelated files and OS metadata.
    files = [PACK / "pack.mcmeta", TEXTURE, MODELS / "wave1.mtl"]
    files.extend(MODELS / f"{name}.{ext}" for name, ext in product(["block", "inner", "item"], ["obj", "json"]))
    with ZipFile(ROOT / "tfc-industry-centrifuge.zip", "w") as archive:
        for path in files:
            entry = ZipInfo(path.relative_to(PACK).as_posix(), date_time=(2026, 12, 29, 0, 0, 0))
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, path.read_bytes(), compress_type=ZIP_DEFLATED)


if __name__ == "__main__":
    generate()
