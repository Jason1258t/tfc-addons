# Схемы MineColonies — исходные референсы

Источник: [ldtteam/minecolonies-schematics](https://github.com/ldtteam/minecolonies-schematics), ветка `generic`, стиль `defaultwooden`.

Зафиксированный commit схем: `ae86ba500d3172220669657e0102861fa8b7f3be`.
Авторство стиля по `styles.json`: **LDT Team and voluntary contributors**.
Лицензия репозитория: **GPL-3.0**; полный текст сохранён рядом в `LICENSE`.

| Файл             | Исходный путь                                      | Назначение референса                   |
| ---------------- | -------------------------------------------------- | -------------------------------------- |
| `warehouse1.nbt` | `defaultwooden/buildings/warehouse/warehouse1.nbt` | склад, стеллажи и маршруты курьеров    |
| `builder1.nbt`   | `defaultwooden/buildings/builder/builder1.nbt`     | контора строителя и стройплощадка      |
| `citizen1.nbt`   | `defaultwooden/buildings/citizen/citizen1.nbt`     | жильё гостей и работников              |
| `cook1.nbt`      | `defaultwooden/buildings/cook/cook1.nbt`           | производственное здание и рабочая зона |

Raw URL каждого файла: `https://raw.githubusercontent.com/ldtteam/minecolonies-schematics/ae86ba500d3172220669657e0102861fa8b7f3be/<исходный путь>`.

Это **неадаптированные исходные NBT**: они не входят в runtime resources, не регистрируются как постройки Frontier и не заменяют проверку палитры TFC/Create. Перед использованием в игре потребуется отдельная адаптация блоков, размеров, точек входа и рабочих мест. Готовые модели и текстуры основного мода MineColonies не копировались: его `assets/minecolonies/LICENSE` содержит `All Rights Reserved`, поэтому из основного мода берутся только идеи композиции и механики, а визуальные ресурсы Frontier создаются заново.
