"""Два реактора 3×2×2. Запуск из любого каталога: python3 art/generate_reactor.py.
Нужны numpy, Pillow и nbtlib. Модель, атлас и шаблон генерируются без внешних изображений.
"""
import gzip
import json
from collections import Counter
from itertools import product
from pathlib import Path

import nbtlib as nbt
import numpy as np
from PIL import Image, ImageDraw

RES = Path(__file__).resolve().parents[1] / 'src/main/resources'
ASSETS = RES / 'assets/destroy_extras'
DATA = RES / 'data/destroy_extras'
PREFIX = 'destroy_extras:'
MASTER = (1, 0, 1)
SIZE = (3, 2, 2)
POSITIONS = list(product(*(range(n) for n in SIZE)))


def store(path, **obj):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(obj, indent=2, ensure_ascii=False) + '\n', encoding='utf8')


def structure(name):
    def state(block, **props):
        tag = nbt.Compound(Name=nbt.String(block))
        if props:
            tag['Properties'] = nbt.Compound({key: nbt.String(value) for key, value in props.items()})
        return tag

    palette = [
        state('create:fluid_tank', bottom='true', top='true', shape='window'),
        state('create:copper_casing'),
        state('electroenergetics:electric_pump', facing='north', roll='false', waterlogged='false'),
        state('create:fluid_pipe', down='true', up='true', west='false', east='false',
              north='false', south='false', waterlogged='false'),
        state(PREFIX + name + '_controller'),
    ]
    # Строки по Z, в каждой ярусы снизу вверх, в ярусе X слева направо.
    rows = [[[1, 2, 1], [3, 1, 3]], [[0, 4, 0], [1, 0, 1]]]
    xyz = nbt.List[nbt.Int]
    blocks = [nbt.Compound(pos=xyz((x, y, z)), state=nbt.Int(rows[z][y][x]))
              for z, y, x in product(range(2), range(2), range(3))]
    template = nbt.File(dict(size=xyz(SIZE), blocks=nbt.List(blocks), palette=nbt.List(palette),
                             entities=nbt.List[nbt.Compound](), DataVersion=nbt.Int(3955)))
    path = DATA / f'structure/multiblocks/{name}.nbt'
    with path.open('wb') as stream, gzip.GzipFile(filename='', mode='wb', fileobj=stream, mtime=0) as out:
        template.write(out)
    assert template == nbt.load(path)


def resources(name):
    c = name + '_controller'
    block = PREFIX + 'block/' + c
    mb = PREFIX + 'block/multiblock/' + name
    store(ASSETS / f'blockstates/{name}.json', variants={
        'facing=' + side: dict(model=mb + '_split', uvlock=True, **({'y': i * 90} if i else {}))
        for i, side in enumerate(('north', 'east', 'south', 'west'))
    })
    particle = dict(particle=block + '_side')
    store(ASSETS / f'models/block/multiblock/{name}_split.json',
          parent='minecraft:block/block', loader='immersiveengineering:basic_split', dynamic=False,
          inner_model=dict(parent='minecraft:block/block', loader='neoforge:obj', flip_v=True,
                           automatic_culling=False, textures=particle,
                           model=PREFIX + 'models/block/multiblock/' + name + '.obj'),
          split_parts=[[p - m for p, m in zip(pos, MASTER)] for pos in POSITIONS], textures=particle)
    store(ASSETS / f'blockstates/{c}.json', variants={'': {'model': block}})
    store(ASSETS / f'models/block/{c}.json', parent='minecraft:block/cube_bottom_top',
          textures=dict(side=block + '_side', top=block + '_top', bottom=block + '_bottom'))
    for item in (name, c):
        store(ASSETS / f'models/item/{item}.json', parent=block)

    def loot(path, *entries):
        store(DATA / f'loot_table/blocks/{path}.json', type='minecraft:block', pools=[
            dict(name=pool, rolls=1, entries=[entry], conditions=[dict(condition='minecraft:survives_explosion')])
            for pool, entry in entries])
    loot(name, ('inventory', dict(type='immersiveengineering:drop_inv')),
         ('original_block', dict(type='immersiveengineering:multiblock')))
    loot(c, ('controller', dict(type='minecraft:item', name=PREFIX + c)))
    result = dict(id=PREFIX + c, count=1)
    if name == 'uv_reactor':
        store(DATA / f'recipe/{c}.json', type='minecraft:crafting_shapeless', ingredients=[
            dict(item=PREFIX + 'reactor_controller'), dict(item=PREFIX + 'vat_uv_lamp')], result=result)
    else:
        store(DATA / f'recipe/{c}.json', type='minecraft:crafting_shaped', pattern=['PEP', 'TMT', 'ICI'],
              key=dict(P=dict(item='create:fluid_pipe'), E=dict(item='create:electron_tube'),
                       T=dict(item='create:fluid_tank'), M=dict(item='create:precision_mechanism'),
                       I=dict(tag='c:plates/iron'), C=dict(item='create:copper_casing')), result=result)
    structure(name)


def atlas(name):
    uv = name == 'uv_reactor'
    jewel = (['#241830', '#442359', '#744499', '#b86bdc', '#f0aaff', '#fff2ff'] if uv else
             ['#142730', '#134450', '#157777', '#2ab4a1', '#79e9cf', '#ebfff0'])
    dark, steel, tin, brass, copper = '#25242a', '#53626a', '#a8afb1', '#ebaf57', '#bf603a'
    colors = dict(iron='#354047', black=dark, shadow='#17161e', steel=steel, zinc='#77878a',
                  nickel=tin, cream='#e8dfbe', bronze='#995035', copper=copper, gold=brass,
                  darkgold='#ab713e', rose='#e99058', red='#c3493e', blue='#4185f1', teal='#32c5bd',
                  amber='#fbb635', green='#31605e', sea='#50847b', patina='#739c86',
                  core=jewel[2], bright=jewel[4], white='#f1f3eb', glass=jewel[3])
    # Сдержанные сколы и кромки, на маленьких поверхностях видна только внутренняя часть плитки.
    tiles = {}

    def tile(key, base):
        image = Image.new('RGBA', (16, 16), base)
        tiles[key] = image
        return ImageDraw.Draw(image)

    def tone(rgb, value):
        return tuple(max(0, min(255, int(rgb[i:i+2], 16) + value)) for i in [1, 3, 5])

    for key, base in colors.items():
        d = tile(key, base)
        for x, y, w, v in [(2, 1, 4, 9), (0, 5, 2, -8), (9, 2, 2, -6), (11, 3, 2, -6),
                           (4, 10, 4, 8), (3, 11, 2, 8), (10, 13, 4, -9), (15, 9, 1, 12)]:
            d.line((x, y, x + w - 1, y), fill=tone(base, v))
        d.line((0, 15, 0, 0, 15, 0), fill=tone(base, 21))
        d.line((0, 15, 15, 15, 15, 0), fill=tone(base, -23))

    def panel(key, base):
        d = tile(key, dark)
        d.rectangle((1, 1, 14, 14), fill=tone(base, -33))
        d.rectangle((1, 1, 13, 13), fill=tone(base, 28))
        d.rectangle((2, 2, 13, 13), fill=base)
        for x, y in product((1, 13), repeat=2):
            d.rectangle((x, y, x+1, y+1), fill=dark)
            d.point((x, y), fill=tin)
        return d

    panel('casing', colors['green'])
    panel('plate', steel)
    d = panel('vent', steel)
    for y in range(3, 14, 3):
        d.rectangle((3, y, 12, y+1), fill='#1d262c')
        d.line((3, y+2, 12, y+2), fill='#849295')
    d = tile('caution', dark)
    for x in range(-16, 24, 8):
        d.polygon([(x, 15), (x+4, 15), (x+20, 0), (x+16, 0)], fill=brass)

    # Смотровой люк с выраженным уровнем, бликами на стекле и пузырьками.
    d = tile('window', jewel[0])
    d.ellipse((1, 1, 14, 14), fill=jewel[1])
    d.polygon([(1, 9), (5, 9), (6, 8), (10, 8), (11, 7), (14, 7),
               (14, 10), (10, 14), (5, 14), (1, 10)], fill=jewel[2])
    d.line([(2, 9), (5, 9), (6, 8), (10, 8), (11, 7), (13, 7)], fill=jewel[4])
    d.line([(3, 10), (6, 10), (7, 9), (11, 9), (12, 8), (13, 8)], fill=jewel[3])
    d.line([(4, 12), (5, 13), (10, 13), (12, 11)], fill=jewel[3])
    d.line([(2, 7), (2, 5), (5, 2), (7, 2)], fill=jewel[4])
    d.line([(4, 5), (6, 3)], fill=jewel[5])
    d.line([(11, 4), (13, 6)], fill=jewel[3])
    for xy in [(7, 5), (9, 10), (6, 11), (11, 11), (8, 12), (10, 6)]:
        d.point(xy, fill=jewel[4])
    if uv:
        for x in (4, 7, 10):
            d.line((x, 4, x, 11), fill=jewel[3])
            d.line((x+1, 4, x+1, 11), fill=jewel[5])

    for i, color in enumerate((colors['blue'], colors['teal'])):
        d = tile('gauge'+str(i), '#f5e1b5')
        d.arc((1, 1, 14, 14), 145, 330, fill=dark)
        d.arc((2, 2, 13, 13), 280, 333, fill=colors['red'], width=2)
        for a in range(150, 306, 30):
            theta = np.deg2rad(a)
            d.line([(7.5+r*np.cos(theta), 7.5+r*np.sin(theta)) for r in (4, 6)], fill=dark)
        d.rectangle((5, 11, 10, 12), fill=steel)
        d.line((6, 11, 9, 11), fill=color)
        d.line((7, 8, 4 if i else 10, 4), fill=colors['red'], width=2)
        d.rectangle((6, 7, 8, 9), fill=dark)
        d = panel('socket'+str(i), colors['darkgold'])
        d.rectangle((3, 3, 12, 12), fill=dark)
        d.rectangle((4, 4, 11, 10), fill='#11121a')
        for x in (5, 7, 9):
            d.line((x, 10, x, 11), fill=brass)
        for x in ((7,) if not i else (5, 9)):
            d.rectangle((x, 5, x+1, 8), fill=color)
        d = tile('level'+str(i), dark)
        d.rectangle((2, 1, 13, 14), fill='#172932')
        d.rectangle((3, 6+i*3, 11, 14), fill=color)
        d.rectangle((4, 2, 5, 13), fill='#b9e2dd')
        for y in range(2, 14, 2):
            d.line((9 if y % 4 == 2 else 11, y, 14, y), fill='#eedfc8')

    for i, color in enumerate((colors['red'], dark)):
        d = tile('pole'+str(i), color)
        d.rectangle((2, 6, 13, 9), fill='#fff4d8')
        if not i:
            d.rectangle((6, 2, 9, 13), fill='#fff4d8')

    dest = ASSETS / 'textures/block'
    # Контроллер без направления: люк повторяется на боковых гранях.
    for side in ['side', 'top', 'bottom']:
        d = panel('controller_'+side, colors['green'] if side == 'side' else steel)
        if side == 'side':
            d.rectangle((1, 4, 14, 11), fill=colors['bronze'])
            d.rectangle((1, 5, 14, 6), fill=colors['rose'])
            d.ellipse((2, 2, 13, 13), fill=brass, outline=dark)
            d.ellipse((3, 3, 12, 12), fill=dark)
            crop = tiles['window'].resize((8, 8), Image.Resampling.NEAREST)
            tiles['controller_side'].paste(crop, (4, 4))
        elif side == 'top':
            d.rectangle((3, 3, 12, 12), fill=dark)
            for x in (4, 7, 10):
                d.rectangle((x, 4, x+1, 11), fill=colors['rose'])
                d.line((x, 5, x, 10), fill=brass)
            d.line((5, 13, 10, 13), fill=jewel[3])
        else:
            d.rectangle((3, 3, 12, 12), fill=colors['iron'], outline=dark)
        tiles.pop('controller_'+side).save(dest / f'{name}_controller_{side}.png')
    result = Image.new('RGBA', (128, 128), dark)
    assert len(tiles) <= 64
    for i, image in enumerate(tiles.values()):
        result.paste(image, ((i % 8) * 16, (i // 8) * 16))
    result.save(dest / f'multiblock/{name}.png')
    return list(tiles)


# Локальная сетка 48×32×32. В OBJ ноль находится в нижнем заднем углу контроллера.
X, Y, Z = np.eye(3)
DIRECTIONS = {'e': (-Z, Y, X), 'w': (Z, Y, -X), 's': (X, Y, Z),
              'n': (-X, Y, -Z), 'u': (X, -Z, Y), 'd': (X, Z, -Y)}
OCTAGON = np.array([(1, .4142), (.4142, 1), (-.4142, 1), (-1, .4142),
                    (-1, -.4142), (-.4142, -1), (.4142, -1), (1, -.4142)])


class Model:
    def __init__(self, name):
        self.name = name
        self.tiles = atlas(name)
        self.faces = []

    def face(self, points, mat, uv=None):
        p = np.array(points)
        normal = np.cross(p[1] - p[0], p[2] - p[0])
        assert np.linalg.norm(normal) > 1e-5 and abs(normal @ (p[3] - p[0])) < 1e-5
        normal /= np.linalg.norm(normal)
        if uv is None:
            uv = np.array([[0, 0], [1, 0], [1, 1], [0, 1]], dtype=float)
            if mat in self.tiles[:self.tiles.index('glass') + 1]:
                scale = np.minimum(1, np.array([np.linalg.norm(p[i]-p[0]) for i in [1, 3]]) / 16)
                uv = .5 + (uv - .5) * scale
        i = self.tiles.index(mat)
        loc = np.array([i % 8, 7 - i // 8])
        texcoords = ((uv * 15 + .5) / 16 + loc) / 8
        self.faces.append((p, texcoords, normal))

    def box(self, lo, hi, mat, **paint):
        center, size = np.add(lo, hi) / 2, np.subtract(hi, lo) / 2
        assert np.all(size > 0)
        for side, (u, v, n) in DIRECTIONS.items():
            self.face([center + size * (n + a*u + b*v)
                       for a, b in [(-1, -1), (1, -1), (1, 1), (-1, 1)]], paint.get(side, mat))

    def turn(self, origin, side, profile, end=None):
        """Восьмигранная деталь. Каждый шаг — смещение, апофема и материал перехода."""
        u, v, n = DIRECTIONS[side]
        section = np.outer(OCTAGON[:, 0], u) + np.outer(OCTAGON[:, 1], v)
        rings = [np.array(origin) + depth*n + r*section for depth, r, _ in profile]
        for j in range(1, len(rings)):
            for i in range(-1, 7):
                self.face([rings[j-1][i], rings[j-1][i+1], rings[j][i+1], rings[j][i]], profile[j][2])
        for ring, mat, reverse in [(rings[0], profile[0][2], True), (rings[-1], end or profile[-1][2], False)]:
            for indices in [[0, 1, 2, 3], [0, 3, 4, 7], [4, 5, 6, 7]]:
                idx = indices[::-1] if reverse else indices
                self.face(ring[idx], mat, (OCTAGON[idx] + 1) / 2)

    def validate(self):
        # У каждой грани замкнутого объёма четыре ребра с обратными соседями.
        edges = Counter()
        for points, _, normal in self.faces:
            for i in range(4):
                a, b, c = points[i-2], points[i-1], points[i]
                assert np.cross(b-a, c-b) @ normal > 0
                edges[tuple(a.round(5)), tuple(b.round(5))] += 1
        assert all(edges[b, a] == count for (a, b), count in edges.items())

        # Проверяем вершины реального меша, включая прорисованные торцы клемм и посадочные места.
        def centers(axis, value):
            return [points.mean(axis=0) for points, _, n in self.faces
                    if n @ axis > .9999 and abs(points[0] @ axis - value) < 1e-5]

        assert np.allclose(centers(Y, 30.4), [[20.8, 30.4, 8], [27.2, 30.4, 8]])
        assert np.allclose(centers(Y, 31.75), [[8, 31.75, 24], [40, 31.75, 24]])
        for axis, point in [(-X, (.04, 8, 24)), (X, (47.96, 8, 24)), (-Z, (24, 8, .04)), (Y, (24, 31.96, 24))]:
            rim = centers(axis, axis @ point)
            if axis is Y and self.name == 'uv_reactor':
                assert not rim
            else:
                assert len(rim) == 8 and np.allclose(np.mean(rim, axis=0), point)

    def save(self):
        self.validate()
        # Одна группа и один материал. Индексы нормалей и развёртки остаются раздельными.
        obj = ASSETS / f'models/block/multiblock/{self.name}.obj'
        obj.with_suffix('.mtl').write_text(f'newmtl {self.name}\nKd 1.0 1.0 1.0\n'
                                            f'map_Kd {PREFIX}block/multiblock/{self.name}\n')
        rows = [f'mtllib {self.name}.mtl', 'o ' + self.name]
        pos, uv, norm, loops = {}, {}, {}, []
        occupied = set()

        def index(table, values):
            key = tuple(float(round(x, 6)) for x in values)
            return table.setdefault(key, len(table)+1)

        for points, coords, normal in self.faces:
            assert np.all(points >= 0) and np.all(points <= np.array(SIZE)*16)
            assert np.all(coords > 0) and np.all(coords < 1)
            occupied.add(tuple(np.floor(np.mean(points, axis=0)/16)))
            corners = [f'{index(pos, p/16 - MASTER)}/{index(uv, c)}/{index(norm, normal)}'
                       for p, c in zip(points, coords)]
            loops.append('f ' + ' '.join(corners))
        assert set(POSITIONS) <= occupied
        for tag, table in [('v', pos), ('vt', uv), ('vn', norm)]:
            rows.extend(tag + ' ' + ' '.join(f'{x:.6f}' for x in key) for key in table)
        rows.extend(['usemtl ' + self.name, *loops])
        obj.write_text('\n'.join(rows)+'\n')
        print(self.name, len(pos), 'вершин,', len(loops), 'четырёхугольников')


def build(name):
    mb = Model(name)
    box, turn = mb.box, mb.turn
    # Салазки, несущие балки, приподнятый поддон.
    box((1, .2, 1), (47, 2.8, 31), 'iron')
    box((1.5, 2.8, 1.5), (46.5, 3.6, 30.5), 'steel')
    for x, z in product([.5, 42.5], [.5, 26.5]):
        box((x, .04, z), (x+5, 3, z+5), 'black')
        box((x+.92, 3, z+.92), (x+4.08, 4, z+4.08), 'bronze')
    for x in [7, 32]:
        box((x, .9, 30.95), (x+9, 2, 31.1), 'caution')
    body = 'core' if name == 'uv_reactor' else 'green'
    # Центральная камера, медные пояса и ребристая верхняя крышка.
    turn((24, 0, 19.5), 'u', [
        (3, 9.5, 'black'), (5, 9.5, 'iron'), (6, 8.5, 'zinc'),
        (6, 8, 'black'), (7, 8, 'bronze'), (7, 8.5, 'gold'), (9, 8.5, 'copper'),
        (9, 8, 'darkgold'), (21.5, 8, body), (21.5, 8.5, 'darkgold'),
        (23, 8.5, 'copper'), (23, 8, 'rose'), (24, 8, body),
        (24, 9, 'black'), (25.5, 9, 'steel'), (26, 8, 'nickel'),
        (28, 6, 'core' if name == 'uv_reactor' else 'sea'), (28, 6.5, 'bronze'), (29, 6.5, 'copper'),
        (29, 5.5, 'rose'), (29.5, 5, 'iron'), (29.5, 4, 'steel'),
        (29.25, 4, 'black')], 'plate')
    # Смотровой люк, фланец, стекло, крепёж и петля.
    turn((24, 15, 0), 's', [
        (23, 8.25, 'iron'), (28, 8.25, 'iron'), (29, 7.5, 'black'),
        (29, 8, 'bronze'), (30.4, 8, 'copper'), (31, 7.5, 'rose'),
        (31, 6, 'darkgold'), (31.3, 5.7, 'gold'), (31.3, 5.2, 'black'),
        (30.6, 5.2, 'iron')], 'window')
    for i in range(8):
        theta = i * np.pi/4
        x, y = 24 + 6.85*np.cos(theta), 15 + 6.85*np.sin(theta)
        box((x-.6, y-.6, 30.95), (x+.6, y+.6, 31.55), 'iron', s='nickel')
    for x in (15.7, 31):
        box((x, 12, 27.5), (x+1.3, 18, 30.25), 'zinc')
        for y in (12.5, 16.5):
            box((x-.35, y, 28.5), (x+1.65, y+1, 30.8), 'gold')
    for x in [18.5, 28.5]:
        box((x, 8, 26.5), (x+1, 22.85, 28.35), 'bright')
    # Две кассеты сверху над баками. Их маркировка совпадает с фланцами на боках.
    for i, (x, color) in enumerate([(8, 'blue'), (40, 'teal')]):
        box((x-5.3, 3.5, 13), (x+5.3, 18, 28), 'green', s='casing')
        for y in [4.5, 15]:
            box((x-5.65, y, 12.5), (x+5.65, y+1.45, 28.5), 'steel')
            box((x-5.75, y+1, 12.4), (x+5.75, y+1.6, 28.6), 'zinc')
        for dx in [-4, 2.7]:
            box((x+dx, 5, 28.2), (x+dx+1.3, 16, 29.5), 'rose')
        box((x-2.25, 5.7, 27.95), (x+2.25, 15.5, 29), 'black', s='level'+str(i))
        box((x-5.8, 17.5, 16), (x+5.8, 26, 28.25), 'steel', s='casing', e='vent', w='vent')
        turn((x, 21.75, 0), 's', [(27, 4, 'black'), (29.5, 4, 'iron'), (30, 3.5, 'gold'),
                                  (30, 3, 'darkgold'), (29.8, 3, 'iron')], 'gauge'+str(i))
        box((x-6, 26, 16), (x+6, 28, 30), 'black')
        box((x-5.7, 28, 18), (x+5.7, 30, 30), 'copper')
        box((x-5.3, 30, 19), (x+5.3, 31.75, 29), 'iron', u='socket'+str(i))
        box((x-3, 26.5, 29.9), (x+3, 27.5, 30.2), color)
        # Корпус теплообменника и наружная медная обмотка.
        box((x-5.5, 3.2, 2.5), (x+5.5, 13, 14), 'steel', n='vent', w='plate', e='plate')
        turn((x, 0, 9), 'u', [(12, 5.7, 'iron'), (14, 5.7, 'zinc'),
                              (14, 4, 'black'), (25.5, 4, 'iron'), (25.5, 5, 'darkgold'),
                              (27, 5, 'zinc'), (27.5, 4, 'steel')], 'plate')
        for y in [14.5, 17.25, 20, 22.75]:
            turn((x, 0, 9), 'u', [(y, 4.7, 'bronze'), (y+.45, 5.35, 'bronze'),
                                  (y+1.65, 5.35, 'copper'), (y+2, 4.7, 'rose')], 'copper')
        box((x-1.6, 25.5, 7), (x+1.6, 30, 11), 'copper')
        box((x-1.55, 27, 10.5), (x+1.55, 29.95, 19), 'copper')
        box((x-2, 26.6, 12), (x+2, 30.35, 14.5), 'bronze')
        box((x-2.1, 26.5, 12.25), (x+2.1, 30.45, 13.25), 'gold')

    # Задняя насосная секция. Площадки с полярностью и головки соединений EE
    # приходятся ровно на x=0.3 и 0.7, z=0.5 в локальной клетке (1, 1, 0).
    box((14, 3.5, 4), (34, 20, 15), 'green', n='casing')
    box((15.5, 12.5, 3.5), (32.5, 20.5, 4.5), 'black', n='vent')
    box((15, 20, 3), (33, 24.5, 13), 'iron', n='plate')
    box((15.25, 24.5, 3.25), (32.75, 25.25, 12.75), 'zinc')
    for i, x in enumerate([20.8, 27.2]):
        pole = 'pole'+str(i)
        box((x-1.6, 20.6, 2.8), (x+1.6, 23.8, 3.1), 'black', n=pole)
        box((x-1.3, 25, 6.7), (x+1.3, 30, 9.3), 'cream')
        for y in [25.4, 27.2, 28.7]:
            box((x-1.9, y, 6.1), (x+1.9, y+.7, 9.9), 'nickel', u='cream')
        box((x-.9, 29.5, 7.1), (x+.9, 30.4, 8.9), 'red' if i == 0 else 'iron', u=pole)
    for x in [9, 30]:
        box((x, 7.25, 1.4), (x+9, 10.25, 4.6), 'copper')
        box((x+3.5, 6.5, .65), (x+5.25, 11, 5.35), 'darkgold')
    for side, origin, color in [('w', (0, 8, 24), 'blue'), ('e', (48, 8, 24), 'teal'),
                                ('n', (24, 8, 0), 'amber')]:
        # Торец чуть внутри ячейки, чтобы IE не отрезал его на границе. Тёмный канал заглублён.
        turn(origin, side, [(-5, 2.7, 'iron'), (-2, 2.7, 'copper'), (-2, 4.5, 'black'),
                            (-1, 4.5, 'steel'), (-.04, 4, color), (-.04, 2.8, color),
                            (-.4, 2.5, 'nickel'), (-1.9, 2.5, 'iron')], 'shadow')
    if name == 'reactor':
        # Возврат водорода — центр верхней грани (1, 1, 1). У УФ-версии крышка глухая.
        turn((24, 0, 24), 'u', [(26, 2.8, 'iron'), (30, 2.8, 'steel'), (30, 3.5, 'black'),
                               (31, 3.5, 'nickel'), (31.96, 3.1, 'white'), (31.96, 1.9, 'white'),
                               (31.5, 1.6, 'zinc'), (29.8, 1.6, 'black')], 'shadow')
    else:
        # Защитная световая решётка УФ-кассеты. Глухое навершие без белого выходного фланца.
        box((21, 29, 16.5), (27, 29.7, 22.5), 'black')
        for x in (21.5, 23.5, 25.5):
            box((x, 29.6, 17), (x+1, 30, 22), 'core', u='bright')
    mb.save()


if __name__ == '__main__':
    for model in ('reactor', 'uv_reactor'):
        resources(model)
        build(model)
