# art-common

Общие инструменты Python для EE Extras, Small Diesel и Create Aeronautics Extra. Для проверки и генерации
проб достаточно Python 3.9+ и клона tfc-addons. Команды ниже запускаются из корня репозитория.

## Быстрая проверка

```sh
python3 art-common --help
python3 art-common trial
python3 art-common check
python3 art-common check --addon small-diesel --addon create-aeronautics-extra
(cd art-common && python3 -m unittest discover -s tests -v)
```

`trial` запускает каждый выбранный `art/gen_assets.py` отдельным процессом с `--sample-out` во временной
папке. Проба использует ту же функцию, что и выпуск. Для каждого блока проверяются локальные ссылки,
точный набор файлов и их **байты** относительно `src/main/resources/assets/<namespace>/` в рабочем дереве.
В чистом клоне это версия из Git. В выборку входят атлас PNG, `block.json`, `block_roll.json`, модель
предмета и blockstate. Ошибка, недостающий или лишний файл дают ненулевой код выхода. Для повторной
проверки одного мода укажите `--addon` с именем из таблицы.

| `--addon` | Пробный блок | Что остаётся у владельца |
| --- | --- | --- |
| `ee-extras` | `compact_kinetic_generator` | Раскладки клемм, глазурь EE, цвета жил, палитры ЛЭП, исходники CC и электроники, перекрытия Electro Energetics |
| `small-diesel` | `small_diesel_generator` | Зелёная эмаль `PAINT`, радиатор, маховик, детали двигателя и установки |
| `create-aeronautics-extra` | `onboard_computer` | Графитовый `BODY_PAL`, экран, лампы, `art/sources`, готовые модули и текстуры транспортного двигателя |

Чтобы сохранить пробу для анализа, укажите **новую** папку. Вызов скрипта аддона **без аргументов**
по-прежнему запускает его полный выпуск в `src/main/resources`. Для EE полный выпуск читает jar из снимка
и записывает в том числе данные рецептов. Команды `art-common` этот режим не используют.

```sh
work=$(mktemp -d)
python3 ee-extras-mod/art/gen_assets.py --sample-out "$work/ee"
diff -u ee-extras-mod/src/main/resources/assets/ee_extras/models/block/compact_kinetic_generator/block.json \
  "$work/ee/models/block/compact_kinetic_generator/block.json"
```

## Ссылки и UV

`check` читает все модели и состояния из `src/main/resources/assets/*` аддона, включая перекрытия.
Проверяются `variants`, массивы альтернатив, `multipart.apply`, `overrides`, цепочки `parent`,
текстуры граней и алиасы `#slot` с учётом наследования. Циклы, неизвестные namespace, отсутствующие
локальные файлы и явные UV вне диапазона 0…16 дают ошибку. Обратный порядок координат допустим.
Ссылка без namespace относится к Minecraft. Список внешних пространств имён задан для каждого аддона
в [cli.py](art_common/cli.py). Файлы во внешних jar не проверяются. При изменении ресурсов остаются нужны
проверки проекта `resources_check` и `model_render`.

Полная проверка на базе `5bc80cc` выявила отсутствующий в Git файл
`ee-extras-mod/src/main/resources/assets/ee_extras/textures/block/pcb_cc_port.png`. На него указывают
модель блока и наследующая её модель предмета. В валидаторе нет исключения для этой ошибки.
CI проверяет инструменты и пробные блоки. Полную проверку текущего дерева можно запустить отдельно.

## Сравнительные листы

Только для листов требуется Pillow 10.1+. Пример с изолированной установкой и новыми файлами в папке пробы:

```sh
work=$(mktemp -d)
python3 -m venv "$work/venv"
"$work/venv/bin/python" -m pip install 'Pillow>=10.1'
"$work/venv/bin/python" art-common trial --sheet "$work/atlases.png"
python3 small-diesel-mod/art/gen_assets.py --sample-out "$work/diesel"
"$work/venv/bin/python" art-common sheet --out "$work/diesel.png" --pair \
  small-diesel-mod/src/main/resources/assets/small_diesel/textures/block/small_diesel_generator.png \
  "$work/diesel/textures/block/small_diesel_generator.png"
```

`sheet` принимает повторяемые пары `--pair ДО ПОСЛЕ`, в том числе готовые рендеры. Слева и в центре
показаны входные изображения с масштабированием ближайшим соседом. Справа отмечены различия любого
канала RGBA в исходном разрешении. Для разных размеров выводятся размеры без растяжения для сравнения.
Лист сохраняется только в новый файл. Различия контейнера PNG или JSON видны в результате `trial`.

## Как подключён общий код

До переноса три копии `art/kit.py` совпадали побайтово, как и три `art/png.py`. Совпадали также базовые
`ROT` и `DISPLAY`, формат JSON и 36 комбинаций facing × logged_state × roll. Локальные `kit.py` и `png.py`
теперь обеспечивают совместимость старых импортов и запуск из любой рабочей папки в клоне.

- [kit.py](art_common/kit.py) содержит `Mat`, `Canvas`, пиксельные материалы, базовые цвета и `Model`.
  `Model.box` выбирает материал каждой грани. `region` переиспользует участок по ключу материала и округлённым
  вверх размерам. UV сохраняют дробную длину грани. При изменении материала задайте отдельный ключ.
  Порядок коробок, граней и вызовов генератора случайных чисел влияет на байты атласа.
- `rolled` поворачивает геометрию, наклон, UV и cullface. У кабелей EE своя развёртка нижней грани
  (+90° вместо +270°), поэтому `cables.roll_box` остаётся локальной.
- [png.py](art_common/png.py) читает 8-битные PNG без чересстрочной развёртки и пишет RGBA с фильтром 0
  и сжатием zlib уровня 9. [assets.Output](art_common/assets.py) пишет файлы в переданный каталог.
  Для стандартной машины используйте `out.rolled_block(name, model, display)`. Нестандартные состояния
  и пути собирает аддон через `out.models`, `out.texture` и `out.dump`.
- Для новой пробы определите `sample(out)` в аддоне, вызовите её также из `generate(out)` и зарегистрируйте
  имя блока и внешние namespace в `SAMPLES`. Не размещайте в общей библиотеке исходную графику,
  параметры конкретного блока, загрузку jar, рецепты или выпуск.

Инструмент не входит в Gradle и не попадает в JAR. Aero Extra, Small Diesel и Better Fluids сохраняют
отдельные сборки и собственные зависимости. Генераторы Better Fluids и остальных аддонов не подключены к миграции.
