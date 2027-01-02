# Планировщик рынка · пилот C

В `market_planner.xpm` вручную перенесены на сетку 16×16 контур угольника, сгиб бумаги и противоположные углы зоны из `concept.png`. Цвета соответствуют палитре пилотов. Три насечки на каждой стороне угольника сохраняют ритм при масштабе 1×. Визуальные ориентиры из TerraFirmaCraft 4.2.9 — `tfc:unrefined_paper`, `tfc:metal/rod/wrought_iron`, `tfc:metal/saw/wrought_iron`.

Экспорт из `frontier-mod` с ImageMagick 7

```sh
magick art/pilots/planner/market_planner.xpm -strip PNG32:src/main/resources/assets/frontier/textures/item/market_planner.png
```

Модель `models/item/market_planner.json` от `c850bddc` использует текстуру целиком в `layer0` и наследует трансформации `minecraft:item/generated`. Связь с ядром и выбор углов обрабатывает сервер. Иконка остаётся одинаковой на всех шагах.

## Исходный запрос imagegen

Original retro crafting inventory sprite on a square TRANSPARENT background. Pixel drawing at exactly 16x16 logical pixels enlarged with point sampling. A surveyor's market planner made from paper and iron. Single front-facing parchment square sheet with a dog-eared top right corner and broad dark brown pixel outline. Two bold teal opposing L shaped registration corners printed in the center of the cream paper, one at the top left, one at bottom right of the implied teal rectangle, NO other marks. A single bold dark grey iron carpenter's square resting on top and framing the LEFT and BOTTOM edges of the sheet, its perpendicular arms sticking just above and beyond the sheet to the right, with a couple dark ruler notches. Emphasize iconic silhouette. Aged warm parchment #f2e2b8 with two flat shadows #dfc58e #bf995f and outline #433326, markings #285754 #378b84, iron edges #49494b with flat body #969696. Only chunky square pixels, each pixel 1/16 canvas, one pixel clear margin. No text, numbers, writing, gridlines, map geography, ornamental details, gradients, smooth curves, tiny highlights, noise, shadows on background or checkerboard.
