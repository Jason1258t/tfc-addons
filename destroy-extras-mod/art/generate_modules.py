"""Четыре сменные кассеты. Геометрия общая для предмета и установленного узла.
Запуск рядом с generate_reactor.py. +Z обращена к игроку, подошва на y=2.
"""
from itertools import product
import numpy as np
from generate_reactor import ASSETS, PREFIX, Model, store


def heater(m):
    # Ребристый керамический сердечник с открытыми медными поясами и парой изоляторов.
    b, t = m.box, m.turn
    t((8, 0, 7.7), 'u', [(3, 4.1, 'iron'), (4.1, 4.1, 'bronze'),
                          (4.1, 3.25, 'black'), (11.4, 3.25, 'shadow'),
                          (11.4, 4, 'steel'), (12.1, 4, 'iron')], 'plate')
    for y in (4.35, 6.05, 7.75, 9.45):
        t((8, 0, 7.7), 'u', [(y, 3.55, 'bronze'), (y+.2, 4.32, 'darkgold'),
            (y+.91, 4.32, 'copper'), (y+1.23, 3.87, 'rose')], 'bronze')
    for x in (6.2, 9.8):
        t((x, 0, 7.7), 'u', [(12, 1.15, 'iron'), (12.58, 1.15, 'cream'),
            (12.58, .77, 'zinc'), (13.19, .77, 'cream'), (13.19, .52, 'darkgold'), (13.85, .52, 'gold')])
    for x in (4.15, 11.85):
        b((x-.46, 3.8, 9.5), (x+.46, 11.68, 11.08), 'cream')
    b((6.24, 5.86, 11.85), (9.76, 9.38, 12.35), 'darkgold', s='hot')


def cooler(m):
    # Радиатор с медными коллекторами и вентилятором в защитном ободе.
    b, t = m.box, m.turn
    b((3.45, 3.03, 4.4), (12.55, 12.46, 9.15), 'enamel', n='radiator', s='radiator')
    for i in range(7):
        x = 4.1+i*1.29
        b((x-.28, 4.0, 4.1), (x+.28, 12.96, 8.53), 'zinc', u='nickel')
    for x in (3.22, 12.78):
        b((x-.46, 3, 5.3), (x+.46, 12.54, 6.9), 'copper')
        for y in (3.45, 11.24):
            b((x-.67, y, 5.13), (x+.67, y+.76, 7.12), 'bronze')
    t((8, 7.9, 0), 's', [(9, 4.7, 'iron'), (10.4, 4.7, 'enamel'),
        (10.76, 4.36, 'nickel'), (10.76, 3.98, 'steel'), (10, 3.98, 'black')], 'radiator', sides=12)
    # Отдельные лопатки, а не изображение вентилятора на плоской панели.
    for i in range(6):
        a = i*np.pi/3
        rot = np.array([[np.cos(a), np.sin(a), 0],[-np.sin(a), np.cos(a), 0],[0,0,1]])
        start = len(m.faces)
        b((-.47, 1.1, 10.1), (.73, 3.48, 10.6), 'zinc', s='white')
        for j in range(start, len(m.faces)):
            v, uv, n = m.faces[j]
            m.faces[j] = v@rot + [8,7.9,0], uv, n@rot
    t((8, 7.9, 0), 's', [(10, 1.24, 'iron'), (10.98, 1.24, 'steel'),
                           (11.24, .93, 'teal')], 'enamel')
    for y in (5.16, 10.52):
        b((4.63, y, 10.7), (11.37, y+.22, 10.98), 'iron')


def vacuum(m):
    # Горизонтальный электродвигатель и масляный насос. Высокая светлая ловушка на всасывании.
    b, t = m.box, m.turn
    b((3.16, 3, 5.2), (12.5, 4, 10.6), 'iron')
    t((0, 6.64, 7.55), 'e', [(2.75, 2.4, 'vent'), (3.32, 2.94, 'steel'),
            (7.5, 2.94, 'green'), (8.22, 2.45, 'iron'), (9.7, 2.45, 'bronze')])
    for x in (3.65, 4.7, 5.75, 6.8):
        t((0, 6.64, 7.55), 'e', [(x, 3.25, 'green'), (x+.42, 3.25, 'sea')])
    b((8.41, 3.7, 4.5), (13.18, 9.03, 10.88), 'zinc', e='plate', s='motor')
    t((10.8, 6.23, 0), 's', [(10, 1.65, 'iron'), (11.42, 1.65, 'darkgold'),
                               (11.62, 1.43, 'gold')], 'gauge1')
    t((10.62, 0, 7.4), 'u', [(8.9, 1.9, 'bronze'), (9.8, 1.9, 'steel'),
                               (9.8, 1.62, 'nickel'), (12.62, 1.62, 'cream'),
                               (12.62, 1.93, 'zinc'), (13.33, 1.93, 'iron')], 'plate')
    b((4.18, 9.31, 6.77), (5.56, 12.26, 8.27), 'copper')
    b((4.21, 11.04, 6.79), (9.22, 12.32, 8.23), 'copper')
    b((6.38, 10.77, 6.47), (7.47, 12.64, 8.58), 'darkgold')


def compressor(m):
    # Красный ресивер, два оребрённых цилиндра и разгрузочная трубка.
    b, t = m.box, m.turn
    t((0, 5.53, 8), 'e', [(2.54, 1.29, 'iron'), (3.17, 2.1, 'red'),
        (4.11, 2.5, 'paint'), (11.89, 2.5, 'paint'), (12.83, 2.1, 'paint'),
        (13.46, 1.29, 'red')], 'steel')
    for x in (4.72, 11.28):
        t((0, 5.53, 8), 'e', [(x-.33, 2.64, 'iron'), (x+.33, 2.64, 'steel')])
    b((3.91, 7.85, 5.65), (12.04, 8.47, 10.4), 'iron')
    for x in (5.75, 10.25):
        t((x,0,7.92), 'u', [(8.4, 1.49, 'steel'), (12.5, 1.49, 'black')])
        for y in (8.82, 9.76, 10.7, 11.64):
            t((x,0,7.92), 'u', [(y, 1.86, 'steel'), (y+.45, 1.86, 'nickel')])
        b((x-1.6, 12.33, 6.34), (x+1.6, 13.23, 9.5), 'bronze', u='copper')
        b((x-.42, 11.57, 9.42), (x+.42, 12.91, 11.4), 'copper')
    b((5.38, 11.38, 10.72), (10.64, 12.15, 11.51), 'copper')
    b((7.54, 7.12, 10.35), (8.46, 11.61, 11.69), 'darkgold')
    t((8, 8.55, 0), 's', [(9.9, 1.74, 'iron'), (12.14, 1.74, 'steel'),
                           (12.39, 1.5, 'nickel')], 'gauge0')


def build(shape):
    name = 'reactor_' + shape.__name__
    m = Model(name, module=True)
    m.box((3.25, 2, 3.85), (12.75, 2.64, 12.15), 'black')
    m.box((2.83, 2.64, 3.61), (13.17, 3.27, 12.39), 'steel', u='zinc')
    for x, z in product((3.42, 12.58), (4.21, 11.79)):
        m.box((x-.32, 3.27, z-.32), (x+.32, 3.64, z+.32), 'iron', u='nickel')
    shape(m)
    m.save()
    store(ASSETS / f'models/item/{name}.json', parent='minecraft:block/block', loader='neoforge:obj',
          model=PREFIX + f'models/item/{name}.obj', flip_v=True, automatic_culling=False,
          textures=dict(particle=PREFIX + 'item/' + name),
          display=dict(gui=dict(rotation=[25, 32, 0], translation=[0, 0, 0], scale=[.93]*3),
                       fixed=dict(rotation=[0, 180, 0], translation=[0, 0, 0], scale=[1]*3)))


if __name__ == '__main__':
    for shape in (heater, cooler, vacuum, compressor):
        build(shape)
