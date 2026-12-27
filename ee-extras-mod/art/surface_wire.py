"""
Декоративный провод (#205): состояния распределительной коробки — все сочетания свойств блока EE (FACING, ROLL, FLIP,
вода/масло), повороты — ROT из art-common (как у блоков EE). Запуск: python3 art/surface_wire.py.
Текстуры — готовые (задача #271, исходники в art/surface-wiring), модели коробки и предметов — файлы в ресурсах.
"""
from pathlib import Path

from cables import blockstate
from kit import assets

NS = 'ee_extras'
RES = Path(__file__).resolve().parents[1] / 'src/main/resources/assets' / NS
assets.dump_json(RES / 'blockstates/junction_box.json', blockstate(NS, 'junction_box', assets.ROT, ['block'] * 4))
print('готово')
