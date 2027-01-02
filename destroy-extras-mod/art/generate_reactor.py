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


def atlas(name, module=False):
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

    # Эмаль и вальцованный металл с проходящими по окружности сварными швами.
    for key, base in [('alloy', '#a8b5b2'), ('porcelain', '#dad9c7')]:
        d = tile(key, base)
        for i, delta in enumerate([-13, 5, 6, 0, 0, -5, -5, 5, 3, 0, 0, 0, 4, 4, 0, -7]):
            d.line((i, 0, i, 15), fill=tone(base, delta))
        for y, delta in [(0, -36), (1, -14), (3, 18), (12, -16), (13, 14), (15, -29)]:
            d.line((0, y, 15, y), fill=tone(base, delta))
    d = tile('warning', '#ebb542')
    d.polygon([(7,1),(14,13),(1,13)], fill='#fdd45b', outline=dark, width=2)
    d.rectangle((7,5,8,8), fill=dark)
    d.line((7,10,8,10), fill=dark)
    d = tile('filter', '#181f22')
    d.rectangle((1,2,14,13), fill='#484055')
    for x in (3,7,11):
        d.rectangle((x,3,x+1,12), fill='#b4a1c9')
        d.line((x,4,x,10), fill='#dfdbe9')
    dest = ASSETS / 'textures/block'
    # Контроллер без направления: люк повторяется на боковых гранях.
    for side in ([] if module else ['side', 'top', 'bottom']):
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
    if module:
        d = panel('motor', '#225760')
        for x in (3, 6, 9, 12):
            d.line((x, 3, x, 12), fill='#173540', width=2)
            d.line((x, 3, x, 12), fill='#538282')
        d = tile('hot', '#352931')
        for x in (3, 7, 11):
            d.line([(x,13),(x,11),(x+1,9),(x+1,7),(x-1,5),(x,2)], fill='#ffb83d', width=2)
        d = tile('radiator', '#173349')
        for x in range(1,16,3):
            d.line((x, 0, x, 15), fill='#80a6ae')
        for y in range(0,16,4):
            d.line((0, y, 15, y), fill='#314f5d')
        d = tile('paint', '#9c3d31')
        for y in range(16):
            d.line((0, y, 15, y), fill=tone('#a24232', 20-4*abs(y-4)))
        d = tile('enamel', '#447e99')
        for x in range(0, 15, 6):
            d.line((x, 2, x+1, 4), fill='#558ba2')
    result = Image.new('RGBA', (128, 128), dark)
    assert len(tiles) <= 64
    for i, image in enumerate(tiles.values()):
        result.paste(image, ((i % 8) * 16, (i // 8) * 16))
    folder = 'item' if module else 'block/multiblock'
    path = ASSETS / f'textures/{folder}/{name}.png'
    path.parent.mkdir(parents=True, exist_ok=True)
    result.save(path)
    return list(tiles)


# Локальная сетка 48×32×32. В OBJ ноль находится в нижнем заднем углу контроллера.
X, Y, Z = np.eye(3)
DIRECTIONS = {'e': (-Z, Y, X), 'w': (Z, Y, -X), 's': (X, Y, Z),
              'n': (-X, Y, -Z), 'u': (X, -Z, Y), 'd': (X, Z, -Y)}


class Model:
    def __init__(self, name, module=False):
        self.name = name
        self.module = module
        self.tiles = atlas(name, module)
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

    def turn(self, origin, side, profile, end=None, sides=8, hollow=False):
        """Тело вращения. Каждый шаг — смещение, апофема и материал перехода."""
        u, v, n = DIRECTIONS[side]
        angles = (2*np.arange(sides)+1)*np.pi/sides
        shape = np.stack((np.cos(angles), np.sin(angles)), axis=1)/np.cos(np.pi/sides)
        section = np.outer(shape[:, 0], u) + np.outer(shape[:, 1], v)
        rings = [np.array(origin) + depth*n + r*section for depth, r, _ in profile]
        if hollow:
            rings.append(rings[0])
            profile = [*profile, profile[0]]
        for j in range(1, len(rings)):
            for i in range(-1, sides-1):
                self.face([rings[j-1][i], rings[j-1][i+1], rings[j][i+1], rings[j][i]], profile[j][2])
        if hollow:
            return
        for ring, mat, reverse in [(rings[0], profile[0][2], True), (rings[-1], end or profile[-1][2], False)]:
            for j in range(1, sides-2, 2):
                indices = [0, j, j+1, j+2]
                idx = indices[::-1] if reverse else indices
                self.face(ring[idx], mat, (shape[idx] + 1) / 2)

    def validate(self):
        # У каждой грани замкнутого объёма четыре ребра с обратными соседями.
        edges = Counter()
        for points, _, normal in self.faces:
            for i in range(4):
                a, b, c = points[i-2], points[i-1], points[i]
                assert np.cross(b-a, c-b) @ normal > 0
                edges[tuple(a.round(5)), tuple(b.round(5))] += 1
        assert all(edges[b, a] == count for (a, b), count in edges.items())

        if self.module:
            vertices = np.concatenate([p for p, _, _ in self.faces])
            assert np.all(vertices.min(0) >= [2.5, 2, 3]) and np.all(vertices.max(0) <= [13.5, 13.9, 14])
            assert vertices.min(0)[1] == 2
            return
        # Проверяем вершины реального меша, включая прорисованные торцы клемм и посадочные места.
        def centers(axis, value):
            return [points.mean(axis=0) for points, _, n in self.faces
                    if n @ axis > .9999 and abs(points[0] @ axis - value) < 1e-5]

        assert np.allclose(centers(Y, 30.4), [[20.8, 30.4, 8], [27.2, 30.4, 8]])
        assert np.allclose([p for p in centers(Y, 20) if p[2] == 24], [[6, 20, 24], [42, 20, 24]])
        for axis, point in [(-X, (.04, 8, 24)), (X, (47.96, 8, 24)), (-Z, (24, 8, .04)), (Y, (24, 31.96, 24))]:
            rim = centers(axis, axis @ point)
            if axis is Y and self.name == 'uv_reactor':
                assert not rim
            else:
                assert len(rim) == 8 and np.allclose(np.mean(rim, axis=0), point)

    def save(self):
        self.validate()
        # Одна группа и один материал. Индексы нормалей и развёртки остаются раздельными.
        folder = 'item' if self.module else 'block/multiblock'
        origin = np.zeros(3) if self.module else MASTER
        obj = ASSETS / f'models/{folder}/{self.name}.obj'
        obj.with_suffix('.mtl').write_text(f'newmtl {self.name}\nKd 1.0 1.0 1.0\n'
                                            f'map_Kd {PREFIX}{folder}/{self.name}\n')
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
            corners = [f'{index(pos, p/16 - origin)}/{index(uv, c)}/{index(norm, normal)}'
                       for p, c in zip(points, coords)]
            loops.append('f ' + ' '.join(corners))
        assert occupied == ({(0, 0, 0)} if self.module else set(POSITIONS))
        for tag, table in [('v', pos), ('vt', uv), ('vn', norm)]:
            rows.extend(tag + ' ' + ' '.join(f'{x:.6f}' for x in key) for key in table)
        rows.extend(['usemtl ' + self.name, *loops])
        obj.write_text('\n'.join(rows)+'\n')
        print(self.name, len(pos), 'вершин,', len(loops), 'четырёхугольников')


def build(name):
    mb = Model(name)
    box, turn = mb.box, mb.turn
    # Рама из швеллеров с просветом под выгрузкой, четыре приварные опоры.
    uv = name == 'uv_reactor'
    for z in (5, 26):
        box((1, .2, z-1.6), (47, 2.4, z+1.6), 'iron')
        box((.8, 2.4, z-1.7), (47.2, 2.95, z+1.7), 'steel')
        for x in (4, 44):
            box((x-2, .04, z-2), (x+2, .85, z+2), 'black')
    for x in (7, 16, 32, 41):
        box((x-1.45, 1, 3), (x+1.45, 2.64, 28), 'iron')
        if x not in (16, 32):
            continue
        for z in (8, 24):
            box((x-1.95, 2.6, z-2), (x+1.95, 3.4, z+2), 'steel')
            box((x-1.25, 3.4, z-1.25), (x+1.25, 10.1, z+1.25), 'zinc')
            box((x-1.6, 8, z-1.6), (x+1.6, 10.3, z+1.6), 'steel')

    # Рубашка аппарата и два фланца с тёмной прокладкой между ними.
    def vessel(profile, end):
        turn((24, 0, 16), 'u', profile, end, sides=16)

    vessel([(3.1, 3, 'steel'), (4.4, 3, 'iron'), (5.5, 7.5, 'steel'),
            (7.4, 11.5, 'zinc'), (8.3, 12, 'nickel'), (9, 12, 'steel'),
            (9, 11.8, 'iron'), (21, 11.8, 'porcelain' if uv else 'alloy'),
            (21, 12.8, 'iron'), (22.1, 12.8, 'zinc'), (22.1, 12.45, 'black'),
            (22.5, 12.45, 'shadow'), (22.5, 12.8, 'iron'), (23.55, 12.8, 'nickel'),
            (23.55, 11.9, 'white'), (24.95, 9.2, 'alloy'), (25.65, 6, 'nickel')], 'zinc')
    for i in range(16):
        a = i*np.pi/8
        x, z = 24+12.25*np.cos(a), 16+12.25*np.sin(a)
        box((x-.51, 23.5, z-.51), (x+.51, 24.36, z+.51), 'steel', u='iron')
        box((x-.43, 20.48, z-.43), (x+.43, 21.05, z+.43), 'iron')

    if not uv:
        # Редуктор с рёбрами охлаждения над валом. Слева от него заливная крышка.
        turn((24, 0, 15.6), 'u', [(25, 3.8, 'iron'), (26.4, 3.8, 'steel'), (26.4, 2, 'zinc'),
                                 (27.7, 2, 'iron'), (27.7, 3.1, 'black'), (31.2, 3.1, 'green'),
                                 (31.65, 2.7, 'sea')], 'vent')
        for side in (-1, 1):
            for d in (-1.6, -.55, .55, 1.6):
                x = 24 + 3.1*side
                box((x-.32, 28, 15.4+d), (x+.32, 31.1, 15.8+d), 'sea')
        box((22.35, 28, 18.5), (25.65, 30.8, 19.3), 'green', s='plate')
        turn((17.4, 0, 18.5), 'u', [(23, 3, 'zinc'), (25.8, 3, 'steel'), (25.8, 3.6, 'iron'),
                                   (26.55, 3.6, 'bronze'), (27, 3.2, 'copper')], 'zinc')
        for x in (16, 18.25):
            box((x, 27, 18.1), (x+.6, 28.1, 18.9), 'steel')
        box((15.92, 28, 18.02), (18.93, 28.6, 18.98), 'iron')
        # Круглый лючок наблюдения с зажимами и вертикальный мерник.
        turn((24, 15.35, 0), 's', [(26, 4.65, 'steel'), (28.4, 4.65, 'zinc'), (28.8, 4.2, 'black'),
                                    (29.6, 4.2, 'bronze'), (29.8, 3.95, 'copper'), (29.8, 3, 'gold'),
                                    (29.5, 3, 'shadow')], 'window')
        for x in (19.15, 28.05):
            box((x, 13.5, 27), (x+.8, 17.2, 29.4), 'iron')
        box((29.6, 10, 24), (31.85, 20, 27.1), 'steel', s='level1')
        for y in (9.9, 19.35):
            box((29.35, y, 23.9), (32.1, y+1, 27.55), 'darkgold')
    else:
        # Три сухих гильзы под непрозрачным съёмным кожухом. Снаружи видны
        # только сервисные заглушки, защитное стекло и знак УФ-излучения.
        box((17.2, 24.6, 11), (30.8, 26.4, 21), 'iron')
        box((17.7, 26.4, 11.6), (30.3, 29, 20.4), 'steel', s='vent', e='vent', w='vent')
        for x in (19.8, 24, 28.2):
            turn((x, 0, 16), 'u', [(29, 1.9, 'black'), (29.8, 1.9, 'iron'),
                                    (30.2, 1.5, 'nickel'), (31.1, 1.5, 'cream')], 'plate')
        box((18.6, 9.5, 26.25), (29.4, 20.5, 28.45), 'iron')
        box((18.95, 9.9, 28.45), (29.05, 20.1, 29.05), 'zinc', s='plate')
        box((20.55, 15.6, 29), (27.45, 18.65, 29.38), 'black', s='filter')
        box((22, 10.9, 29), (26, 14.9, 29.3), 'cream', s='warning')
        for y in (11, 17):
            box((18.2, y, 27.6), (19.6, y+2, 29.6), 'nickel')
        box((28.4, 13, 28.65), (29.55, 17, 29.9), 'black', s='nickel')
        for x in (18.9, 27.1):
            box((x, 24, 20.25), (x+1, 27.3, 23.8), 'steel')
            box((x-.2, 25.9, 23.4), (x+1.2, 27.6, 24.55), 'darkgold')

    # Манометр на коротком штуцере крышки.
    turn((30.7, 0, 20.4), 'u', [(23, .86, 'bronze'), (26, .86, 'darkgold'),
                                (26, .56, 'gold'), (28.3, .56, 'copper')])
    turn((30.7, 28.4, 0), 's', [(19.5, 2.7, 'steel'), (21.5, 2.7, 'iron'),
                                 (21.7, 2.45, 'black'), (21.7, 2.19, 'nickel'),
                                 (21.55, 2.19, 'black')], 'gauge0')

    # Две узкие стойки для сменных модулей. Под каждой проходит вход с задвижкой.
    for i, (x, color) in enumerate([(8, 'blue'), (40, 'teal')]):
        sign = 1 if i == 0 else -1
        # Съёмная кассета опирается на высоту 20, целиком внутри верхней клетки.
        seat = x - sign*2
        box((x-1.6, 2.5, 7), (x+1.6, 17.7, 10), 'steel')
        box((x-1.6, 2.5, 18.9), (x+1.6, 18.35, 20.9), 'zinc')
        box((seat-3, 17.68, 15), (seat+3, 18.7, 23), 'steel')
        box((seat-5, 18.42, 19.4), (seat+5, 19.63, 28.6), 'green', s='casing')
        box((seat-4.6, 19.63, 19.8), (seat+4.6, 20, 28.2), 'iron', u='socket'+str(i))
        box((seat-2, 18.55, 28.55), (seat+2, 19.5, 28.77), color)
        turn((x, 0, 24), 'u', [(6, 2.1, 'steel'), (11.4, 2.1, 'bronze'), (12.25, 1.45, 'copper'),
                               (13.5, 1.45, 'darkgold'), (13.5, .65, 'iron'), (16.9, .65, 'steel')])
        # Маховик с открытыми спицами.
        turn((x, 0, 24), 'u', [(16.2, 3.4, 'bronze'), (17, 3.4, 'red'),
                                (17, 2.65, 'red'), (16.2, 2.65, 'bronze')], 'bronze', hollow=True)
        for dx, dz in ((2.8, .37), (.37, 2.8)):
            box((x-dx, 16.3 + .05*dz, 24-dz), (x+dx, 16.85 + .04*dz, 24+dz), 'red')
        box((x-.72, 16.75, 23.28), (x+.72, 17.3, 24.72), 'iron')
        box((x-1.75, 6.32, 13), (x+1.75, 9.68, 24.4), 'copper')
        box((min(x, x+sign*7), 6.35, 13.08), (max(x, x+sign*7), 9.65, 16.4), 'copper')
        for z in (17.1, 21.11):
            box((x-2, 5.94, z), (x+2, 10, z+.9), 'bronze')
        # Трубка к теплообменнику с задней стороны.
        box((x-1.65, 16, 7.4), (x+1.65, 18.5, 19.3), 'copper')
        box((min(x, x+sign*6), 16.05, 16.5), (max(x, x+sign*6), 18.45, 19.1), 'copper')
        box((x-2.1, 15.6, 12), (x+2.1, 18.8, 13.1), 'darkgold')
        box((x-3.5, 3, 3.7), (x+3.5, 14.1, 10.8), 'green', n='vent', w='plate', e='plate')
    # Задняя насосная секция. Площадки с полярностью и головки соединений EE
    # приходятся ровно на x=0.3 и 0.7, z=0.5 в локальной клетке (1, 1, 0).
    box((15, 3.22, 3.8), (33, 20, 10.1), 'green', n='casing')
    box((15.5, 12.5, 3.5), (32.5, 20.5, 4.5), 'black', n='vent')
    box((15, 20, 2.2), (33, 24.5, 10), 'iron', n='plate')
    box((15.25, 24.5, 2.4), (32.75, 25.25, 10), 'zinc')
    for i, x in enumerate([20.8, 27.2]):
        pole = 'pole'+str(i)
        box((x-1.6, 20.6, 1.99), (x+1.6, 23.8, 2.25), 'black', n=pole)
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
        turn(origin, side, [(-8, 2.7, 'iron'), (-2, 2.7, 'copper'), (-2, 3.8, 'black'),
                            (-1, 3.8, 'steel'), (-.04, 3.55, color), (-.04, 2.8, color),
                            (-.4, 2.5, 'nickel'), (-1.9, 2.5, 'iron')], 'shadow')
    if name == 'reactor':
        # Возврат водорода — центр верхней грани (1, 1, 1). У УФ-версии крышка глухая.
        turn((24, 0, 24), 'u', [(23, 1.65, "iron"), (30, 1.65, "steel"), (30, 3.5, 'black'),
                               (31, 3.5, 'nickel'), (31.96, 3.1, 'white'), (31.96, 1.9, 'white'),
                               (31.5, 1.6, 'zinc'), (29.8, 1.6, 'black')], 'shadow')
    mb.save()


if __name__ == '__main__':
    for model in ('reactor', 'uv_reactor'):
        resources(model)
        build(model)
