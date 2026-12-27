"""Запись моделей и состояний машин с исходной ориентацией лицом вверх."""
import argparse
import json
from pathlib import Path

from . import kit


ROT = {
    'up': {},
    'down': {'x': 180},
    'south': {'x': 270},
    'north': {'x': 270, 'y': 180},
    'east': {'x': 270, 'y': 270},
    'west': {'x': 270, 'y': 90},
}

DISPLAY = {
    'thirdperson_righthand': {'rotation': [75, 45, 0], 'translation': [0, 2.5, 0], 'scale': [0.375, 0.375, 0.375]},
    'thirdperson_lefthand': {'rotation': [75, 45, 0], 'translation': [0, 2.5, 0], 'scale': [0.375, 0.375, 0.375]},
    'firstperson_righthand': {'rotation': [0, 45, 0], 'scale': [0.4, 0.4, 0.4]},
    'firstperson_lefthand': {'rotation': [0, -135, 0], 'scale': [0.4, 0.4, 0.4]},
    'ground': {'translation': [0, 3, 0], 'scale': [0.25, 0.25, 0.25]},
    'gui': {'rotation': [30, -135, 0], 'scale': [0.625, 0.625, 0.625]},
    'head': {'translation': [0, 18, 0], 'scale': [1.5, 1.5, 1.5]},
    'fixed': {'scale': [0.5, 0.5, 0.5]},
}


def lying_display(view_y=-135):
    return {**DISPLAY, 'gui': {'rotation': kit.lying(view_y=view_y), 'scale': [0.625] * 3}}


def dump_json(path, obj):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(json.dumps(obj, indent=2).encode('utf-8'))


class Output:
    """root — каталог конкретного namespace внутри assets (или пустой каталог пробы)."""

    def __init__(self, root, namespace):
        self.root = Path(root)
        self.ns = namespace

    def dump(self, obj, *path):
        dump_json(self.root.joinpath(*path), obj)

    def texture(self, name):
        path = self.root / 'textures' / 'block' / f'{name}.png'
        path.parent.mkdir(parents=True, exist_ok=True)
        return path

    def models(self, name, model, display=DISPLAY, roll=True):
        model.save(self.texture(name))
        data = model.json(f'{self.ns}:block/{name}', display, self.ns)
        self.dump(data, 'models', 'block', name, 'block.json')
        if roll:
            self.dump({**data, 'elements': kit.rolled(model.els)}, 'models', 'block', name, 'block_roll.json')

    def item_and_state(self, name):
        base = f'{self.ns}:block/{name}'
        self.dump({'parent': base + '/block'}, 'models', 'item', name + '.json')
        variants = {}
        for facing, rot in ROT.items():
            for logged in ('dry', 'oillogged', 'waterlogged'):
                for rolled in (False, True):
                    key = f'facing={facing},logged_state={logged},roll={str(rolled).lower()}'
                    variants[key] = {'model': base + ('/block_roll' if rolled else '/block'), **rot}
        self.dump({'variants': variants}, 'blockstates', name + '.json')

    def rolled_block(self, name, model, display=DISPLAY):
        self.models(name, model, display)
        self.item_and_state(name)


def run(script, namespace, sample, generate):
    parser = argparse.ArgumentParser(description=f'Generate {namespace} assets')
    parser.add_argument('--sample-out', type=Path, help='Write only one sample into a new directory')
    args = parser.parse_args()
    if args.sample_out is not None:
        # Never fall back to a release run on an invalid sample path.
        args.sample_out.mkdir()
        sample(Output(args.sample_out, namespace))
        return
    root = Path(script).resolve().parents[1] / 'src/main/resources/assets' / namespace
    generate(Output(root, namespace))
    print('готово:', root)
