# /// script
# requires-python = ">=3.12"
# dependencies = ["pillow==13.0.0", "numpy==2.4.4", "scipy==1.18.1"]
# ///
"""Orthographic software rasterizer. All geometry is derived from the exported layers."""

import math
from functools import cache
from io import BytesIO
from itertools import product
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont
from scipy.ndimage import gaussian_filter

from assets import raw, verify
from check import decode, read, run
from design import ROOT, STAGES, P

OUT = ROOT / "views"
PAPER = "#f6f1e7"
INK = "#253533"
GREEN = "#136960"
HUES = ["#9b682d", GREEN, "#9d4b35"]
TITLES = ["Лавка", "Торговый двор", "Торговая контора"]
VIEWS = [
    ("market", "Со стороны рынка", 23, 21),
    ("east", "Восток", 113, 21),
    ("yard", "Север · со двора", 203, 21),
    ("west", "Запад", 293, 21),
    ("top", "План кровель", 0, 90),
    ("cut", "Срез над вторым слоем стен", 17, 58),
    ("street", "Фасад с улицы", 0, 4),
]


@cache
def texture(name):
    if name.startswith("chest/"):
        # Simplified box UV from the single oak chest entity sheet.
        sheet = texture("tfc:entity/chest/normal/oak")
        face = name.split("/")[1]
        canvas = np.zeros((16, 16, 4), dtype=np.uint8)
        if face == "lid":
            canvas[1:15, 1:15] = sheet[0:14, 28:42]
        else:
            x = 14 if face == "front" else 0
            canvas[2:7, 1:15] = sheet[14:19, x : x + 14][::-1]
            canvas[7:, 1:15] = sheet[33:42, x : x + 14][::-1]
            if face == "front":
                canvas[5:9, 7:9] = sheet[1:5, 1:3]
        return canvas
    ns, path = name.split(":")
    return np.array(Image.open(BytesIO(raw(ns, f"assets/{ns}/textures/{path}.png"))).convert("RGBA"))


def material(k, axis, side):
    if k in "xyz":
        return "tfc:block/wood/log_top/oak" if "xyz"[axis] == k else "tfc:block/wood/log/oak"
    if k in "Dd":
        return "tfc:block/wood/door/oak_" + ("bottom" if k == "D" else "top")
    if k in "CNW":
        front = {"C": (2, -1), "N": (2, 1), "W": (0, -1)}[k]
        return "chest/" + ("lid" if axis == 1 else "front" if (axis, side) == front else "side")
    if k == "F":
        return "tfc:block/wood/bookshelf/" + (
            "oak_empty" if axis == 0 and side == 1 else "top" if axis == 1 else "side"
        )
    if k == "K":
        return "frontier:block/factoria_core_" + (
            "top" if axis == 1 else "front" if axis == 2 and side < 0 else "side"
        )
    ns, path = P[{">": "o", "<": "o", "u": "o", "^": "s", "V": "s", "A": "r", "H": "r"}.get(k, k)][
        "id"
    ].split(":")
    return ns + ":block/" + path


def boxes(k):
    if k in "><^VAH":
        yield (0, 0, 0), (16, 8, 16)
        lo, hi = [0, 8, 0], [16, 16, 16]
        (lo if k in ">A^" else hi)[2 if k in "^V" else 0] = 8
        yield lo, hi
    elif k == "u":
        yield (0, 0, 0), (16, 8, 16)
    elif k in "Dd":
        yield (0, 0, 0), (16, 16, 3)
    elif k == "L":
        yield (0, 0, 15), (16, 16, 16)
    elif k in "CNW":
        yield (1, 0, 1), (15, 14, 15)
    else:
        yield (0, 0, 0), (16, 16, 16)


def geometry(grid, cut):
    return {p: k for p, k in grid.items() if k in P and (not cut or p[1] <= 2)}


class Light:
    """Quarter-block voxel occlusion and filtered directional shadow."""

    def __init__(self, blocks):
        size = np.max(list(blocks), axis=0) + 1
        self.pad = 12
        vox = np.zeros(size * 4 + 2 * self.pad, np.float32)
        for pos, k in blocks.items():
            if k in "vL":
                continue
            base = np.array(pos) * 4 + self.pad
            for lo, hi in boxes(k):
                vox[
                    tuple(
                        slice(a, b)
                        for a, b in zip(base + np.array(lo) // 4, base + (np.array(hi) + 3) // 4)
                    )
                ] = 1
        self.ao = gaussian_filter(vox, 2.4)
        shade = np.zeros_like(vox)
        for y in reversed(range(vox.shape[1] - 1)):
            beam = np.maximum(shade[:, y + 1], vox[:, y + 1])
            shade[:, y] = np.roll(beam, (int(y % 3 != 0), int(y % 2 == 0)), (0, 1))
        self.shadow = gaussian_filter(shade, 0.94)

    def sample(self, xyz, axis, side):
        q = np.floor(xyz * 4 + self.pad).astype("int32")
        q[axis] += side - 1 if side < 0 else 1
        index = tuple(q)
        brightness = 1.16 if axis == 1 else 1.03 if axis == 2 else 0.91
        return brightness * (1.0 - 0.53 * self.ao[index]) * (1.0 - 0.26 * self.shadow[index])


def basis(yaw, elevation):
    a, e = map(math.radians, (yaw, elevation))
    c, s, t, b = math.cos(a), math.sin(a), math.sin(e), math.cos(e)
    return np.round([[c, 0, s], [s * t, -b, -c * t], [s * b, t, -c * b]], 10)


def project(blocks, light, yaw, elev, width, height, frame=None):
    camera = basis(yaw, elev)
    pts = np.array(list(blocks if frame is None else frame))
    edges = np.vstack([pts + corner for corner in product([0, 1], repeat=3)]) @ camera[:2].T
    scale = min((width - 70) / np.ptp(edges[:, 0]), (height - 64) / np.ptp(edges[:, 1]))
    shift = np.array([width, height]) / 2 - scale * (edges.min(0) + edges.max(0)) / 2
    zbuf = np.full((height, width), -np.inf)
    pixels = np.zeros((height, width, 4), dtype=np.uint8)
    # Rasterize a textured plane facing the viewer. Depth is tested per pixel.
    for axis, cosine in enumerate(camera[2]):
        if not cosine:
            continue
        side = 1 if cosine > 0 else -1
        h, v = [(2, 1), (0, 2), (0, 1)][axis]
        inverse = np.linalg.inv(camera[:2, [h, v]] * scale)
        for pos, k in blocks.items():
            adj = list(pos)
            adj[axis] += side
            neighbor = blocks.get(tuple(adj))
            for lo, hi in boxes(k):
                wall = hi[axis] if side == 1 else lo[axis]
                if wall in (0, 16) and neighbor and neighbor in "ogcsbrwtyxzKF":
                    continue
                origin = np.array(pos, dtype=float)
                origin[axis] += wall / 16
                offset = camera[:2] @ origin * scale + shift
                verts = np.array(list(product([lo[h], hi[h]], [lo[v], hi[v]])))
                projected = verts @ camera[:2, [h, v]].T * (scale / 16) + offset
                x0, y0 = np.floor(projected.min(0)).astype(int)
                x1, y1 = np.ceil(projected.max(0)).astype(int)
                row, col = np.mgrid[y0:y1, x0:x1]
                u0, v0 = inverse @ np.stack(
                    (col.ravel() + 0.5 - offset[0], row.ravel() + 0.5 - offset[1])
                )
                keep = (u0 >= lo[h] / 16) & (u0 < hi[h] / 16) & (v0 >= lo[v] / 16) & (v0 < hi[v] / 16)
                if not keep.any():
                    continue
                u, vv = u0[keep], v0[keep]
                r, c = row.ravel()[keep], col.ravel()[keep]
                depth = camera[2] @ origin + u * camera[2, h] + vv * camera[2, v]
                show = depth > zbuf[r, c]
                if not show.any():
                    continue
                u, vv, r, c, depth = [a[show] for a in (u, vv, r, c, depth)]
                xyz = np.repeat(origin[:, None], len(r), axis=1)
                xyz[h] += u
                xyz[v] += vv
                tx, ty = (u * 16).astype(int), (vv * 16).astype(int)
                if axis != 1:
                    ty = 15 - ty
                if axis == 2 and side > 0 or axis == 0 and side < 0:
                    tx = 15 - tx
                if k in "xz" and "xyz"[h] == k:
                    tx, ty = ty, tx
                rgba = texture(material(k, axis, side))[ty, tx]
                if k == "v":
                    # Use a blue-grey surround behind the clear glass pattern for legibility.
                    rgba[rgba[:, 3] == 0] = (65, 88, 91, 255)
                mask = rgba[:, 3] > 0
                lit = light.sample(xyz, axis, side)
                rgba[:, :3] = np.clip(rgba[:, :3] * lit[:, None] * [1.04, 1.015, 0.98], 0, 255)
                pixels[r[mask], c[mask]] = rgba[mask]
                zbuf[r[mask], c[mask]] = depth[mask]
    image = Image.new("RGB", (width, height), PAPER)
    model = Image.fromarray(pixels)
    shadow = model.getchannel("A").filter(ImageFilter.GaussianBlur(10)).point(lambda c: c * 0.17)
    image.paste("#60432d", (0, 8, width, height + 8), shadow)
    image.paste(model, (0, 0), model)
    return image


@cache
def font(size, bold=False):
    base = Path("/System/Library/Fonts/Supplemental")
    if (base / "Arial.ttf").exists():
        return ImageFont.truetype(str(base / ("Arial Bold.ttf" if bold else "Arial.ttf")), size)
    return ImageFont.truetype("DejaVuSans-Bold.ttf" if bold else "DejaVuSans.ttf", size)


def label(im, xy, text, size, color=INK, bold=False, anchor="lt"):
    ImageDraw.Draw(im).text(xy, text, font=font(size, bold), fill=color, anchor=anchor)


def caption(im, i, title):
    label(im, (35, 28), f"FRONTIER    /    {STAGES[i]}    {TITLES[i]}", 25, HUES[i], True)
    label(im, (im.width - 35, 31), "ПРОЕКЦИЯ    /    " + title.upper(), 19, INK, True, "rt")


def render():
    run()
    verify()
    OUT.mkdir(exist_ok=True)
    scenes = [decode(read(n), i) for i, n in enumerate(STAGES)]
    common = geometry(scenes[-1], False)
    overview = Image.new("RGB", (1560, 3 * 870 + 128), PAPER)
    label(overview, (56, 40), "FRONTIER    /    Фактория", 45, INK, True)
    label(
        overview,
        (1504, 51),
        "ПРОЕКЦИИ     23° / 21°     •     ОДИН ЯКОРЬ И МАСШТАБ",
        22,
        GREEN,
        True,
        "rt",
    )
    for i, scene in enumerate(scenes):
        blocks = geometry(scene, False)
        light = Light(blocks)
        for key, title, yaw, elev in VIEWS:
            cut = key == "cut"
            subset = geometry(scene, True) if cut else blocks
            view = project(subset, Light(subset) if cut else light, yaw, elev, 1536, 964)
            plate = Image.new("RGB", (1536, 1044), PAPER)
            plate.paste(view, (0, 74))
            caption(plate, i, title)
            plate.save(OUT / f"{STAGES[i]}-{key}.png")
        if i == 2:
            upper = {p: k for p, k in blocks.items() if 7 <= p[0] <= 12 and 4 <= p[1] <= 6 and p[2] <= 6}
            plate = Image.new("RGB", (1536, 1044), PAPER)
            plate.paste(project(upper, Light(upper), 17, 58, 1536, 964), (0, 74))
            caption(plate, i, "Кабинет · слои 4–6")
            plate.save(OUT / "III-office.png")
        fixed = project(blocks, light, 23, 21, 1490, 777, common)
        top = 120 + i * 870
        overview.paste(fixed, (35, top + 80))
        ImageDraw.Draw(overview).line((54, top, 1506, top), fill="#c7bca9", width=2)
        label(overview, (56, top + 40), f"{STAGES[i]}    {TITLES[i]}", 34, HUES[i], True)
        x, y, z = read(STAGES[i])["sizeXYZ"]
        label(
            overview,
            (1504, top + 44),
            f"{x} × {z} × {y}     /     Ячеек с блоками   {len(blocks)}",
            24,
            INK,
            False,
            "rt",
        )
        print("rendered", STAGES[i], flush=True)
    overview.save(ROOT / "comparison.png")


if __name__ == "__main__":
    render()
