"""Offline wardrobe reference. Copy a resident's identity onto a Classic outfit."""
import json
from itertools import product
from pathlib import Path

from PIL import Image

HERE = Path(__file__).resolve().parent
ATLAS = HERE.parents[2] / "src/main/resources/assets/frontier/textures/entity/humanoid"
FACES = json.loads((HERE / "faces.json").read_text(encoding="utf-8"))
JOBS = {v["skin"]: k for k, v in FACES.items()}

# Head, hair, headwear, hands and arm end caps. Exposed neck pixels vary by collar.
IDENTITY = ((0, 0, 64, 16), (40, 28, 56, 32), (32, 60, 48, 64),
            (48, 16, 52, 20), (40, 48, 44, 52))
NECK = ((23, 20), (24, 20))


def load_skin(key):
    path = ATLAS / (FACES[key]["skin"] + ".png")
    with Image.open(path) as image:
        assert image.size == (64, 64) and image.mode == "RGBA", path
        return image.copy()


def tones(key):
    return [(*bytes.fromhex(code), 255) for code in FACES[key]["tones"]]


def outfit(face_key, garment):
    """Return a skin without changing either source. Assign a face once per resident."""
    person = load_skin(face_key)
    target = load_skin(JOBS[garment])
    for rect in IDENTITY:
        target.paste(person.crop(rect), rect)
    skin = dict(zip(tones(JOBS[garment]), tones(face_key), strict=True))
    for pos in NECK:
        color = target.getpixel(pos)
        if color in skin:
            target.putpixel(pos, skin[color])
    return target


def check():
    res = ATLAS.parents[4]
    roles = res / "data/frontier/settlement/roles.json"
    declared = {r["id"]: r["label"] for r in json.loads(roles.read_text(encoding="utf-8"))["roles"]}
    workers = [r for r in FACES.values() if r["use"] == "job"]
    assert {r["job"]: r["title"] for r in workers} == declared
    assert len(workers) == len(declared)
    active = {r["skin"] for r in FACES.values() if r["use"] == "preset"}
    assert active == {p.name.split(".")[0] for p in (res / "data/frontier/easy_npc/preset").glob("*.npc.snbt")}
    assert len({tuple(person["tones"]) for person in FACES.values()}) == len(FACES)
    assert len(FACES) == len(JOBS)
    assert set(JOBS) == {p.stem for p in ATLAS.glob("*.png")}
    faces = {k: load_skin(k) for k in FACES}
    for key, image in faces.items():
        assert {c for _, c in image.getchannel("A").getcolors()} == {0, 255}
        assert set(image.crop((44, 28, 48, 32)).getdata()) == set(tones(key))
        assert outfit(key, FACES[key]["skin"]).tobytes() == image.tobytes()
    for box in [(8, 8, 16, 16), (0, 0, 64, 16)]:
        assert len({im.crop(box).tobytes() for im in faces.values()}) == len(faces)
    for key, job in product(faces, JOBS):
        skin = outfit(key, job)
        for rect in IDENTITY:
            assert skin.crop(rect).tobytes() == faces[key].crop(rect).tobytes()
        for pos in NECK:
            if faces[JOBS[job]].getpixel(pos) in tones(JOBS[job]):
                assert skin.getpixel(pos) in tones(key)
    print(f"{len(faces)} identities, {len(JOBS)} outfits, {len(faces) * len(JOBS)} combinations OK")


if __name__ == "__main__":
    check()
