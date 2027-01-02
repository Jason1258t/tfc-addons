"""Generate the EE separator without changing the historical cosmetic resource pack."""
from pathlib import Path
from tempfile import TemporaryDirectory
import numpy as np
from PIL import Image

import generate as mesh
import preview

ROOT = Path(__file__).resolve().parent
ASSETS = ROOT.parents[3] / 'destroy-extras-mod/src/main/resources/assets/destroy_extras'


def build(temp):
    mesh.MODELS = temp / "models/block/centrifuge"
    mesh.MODELS.mkdir(parents=True)
    mesh.TEXTURE = temp / "textures/block/centrifuge/wave1.png"
    mesh.TEXTURE_ID = "destroy_extras:block/centrifuge/wave1"
    tiles = mesh.atlas()
    shell, moving, assembled = (mesh.Mesh(tiles) for _ in range(3))
    mesh.housing(shell)
    # Product to the west. Nodes share their coordinates with CentrifugeBlock.node.
    shell.box((15.46, 1.56, 4.12), (15.66, 3.58, 11.88), 'steel', east='black')
    for z, color in [(5.75, 'safety'), (10.25, 'black')]:
        shell.lathe([(15.66, .86, 'bronze'), (15.91, .86, color), (15.91, .64, 'silver'),
                     (16.33, .64, 'ceramic'), (16.33, .43, 'alloy'), (16.75, .43, 'brass')],
                    color, 'east', (0, 2.57, z), 8)
    # Smooth direct-drive drum with two thin index marks. Only the turned bowl
    # profile is shared with the old model. Its protruding teeth are omitted.
    class Bowl:
        lathe = moving.lathe

        def box(self, *args, **kwargs):
            pass

    mesh.rotor(Bowl())
    for i in [0, 180]:
        moving.box((7.22, 7.36, 15.17), (8.78, 8.64, 15.27), 'burnt', i, south='safety')
    assembled.faces = shell.faces + moving.faces
    pts = np.concatenate([p for p, _, _ in moving.faces])
    radius = np.max(np.linalg.norm(pts[:, [0, 2]] - 8, axis=1))
    bottom, top = pts[:, 1].min(), pts[:, 1].max()
    for points, _, _ in shell.faces:
        if points[:, 1].min() < top and points[:, 1].max() > bottom:
            plane = points[:, [0, 2]]
            closest = np.clip([8, 8], plane.min(axis=0), plane.max(axis=0))
            assert np.linalg.norm(closest - 8) > radius
    print('Rotor envelope', bottom, top, radius)
    for model, name in [(shell, 'block'), (moving, 'inner'), (assembled, 'item')]:
        model.save(name)
        src = mesh.MODELS / f'{name}.json'
        dest = temp / 'models/item/centrifuge.json' if name == 'item' else src
        dest.parent.mkdir(exist_ok=True)
        dest.write_text(src.read_text().replace('destroy:models/', 'destroy_extras:models/'))
        if dest != src:
            src.unlink()
    (mesh.MODELS / 'wave1.mtl').write_text(f'newmtl separator\nKd 1.0 1.0 1.0\nmap_Kd {mesh.TEXTURE_ID}\n')
    for src in temp.rglob('*'):
        if src.is_file():
            dest = ASSETS / src.relative_to(temp)
            dest.parent.mkdir(parents=True, exist_ok=True)
            data = src.read_bytes()
            if not dest.exists() or dest.read_bytes() != data:
                dest.write_bytes(data)
                print('Updated', dest)


def render():
    preview.A = ASSETS
    model = preview.load('item')
    result = Image.new("RGB", (1320, 650), "#e7e5df")
    for x, eye in [(0, (-.68, .56, 1)), (660, (1, .40, -.68))]:
        view = preview.view(model, eye, width=660, height=650)
        result.paste(view, (x, 0), view)
    result.save(ROOT / 'electric.png')


if __name__ == '__main__':
    with TemporaryDirectory() as work:
        build(Path(work))
    render()
