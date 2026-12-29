# Первая закупка двух партий у одного фермера

## Что произошло на стенде

`frontier-kitchen-pair18`, сборка `ab3ac401`. В запуске `20261229-115544-1ec9` на тике 1379 проба прервалась на проверке `trip changed`. Вторая часть `20261229-115550-b96a` имеет статус `cancelled` по результату первого шага. Второй сервер с этим миром не стартовал.

Кухня зарезервировала у фермера две свежие моркови за 6 spur. UUID заказа `da358c41-ce4b-45d7-ab4f-d71416a3e67c` совпадает у кухни и в записи `RESERVE` журнала F2. Проверка `Pair.step` увидела `Cancelled=1` у исходной брони. До следующей закупки дело не дошло.

В `latest.log` на тике 200 координаты кладовщика (1613.5, 200.5625, 1601.7549). С тика 400 по 1200 при каждой записи они одинаковы (1613.5, 200.5625, 1602.168998640205). Та же позиция и `OnGround=1` сохранены у жителя `7579d3d5-bf58-4606-ba80-1988fea01fe4`. В `frontier_settlement_roster.dat` это нанятый муниципальный кладовщик, чья вакансия закрепляет за ним изголовье (1613, 200, 1602). В палитре чанка там действительно изголовье красной кровати. Поверхность `BedBlock.BASE` находится на 9/16 блока выше уровня пола. С севера свободный выход на камень.

`PostRoute.tick` ожидал на земле отклонение от высоты пола до 0,01 блока. На кровати отклонение 0,5625, поэтому даже после повторного запроса маршрута работник не начинал плоский обход. В `KitchenPurchase.advance` после 60 неудачных проверок пути с периодом 20 тиков включилась защита от бесконечного резервирования. В сохранении цель на паузе, деньги не снимались, F2 содержит `STOCK STOCK RESERVE CANCEL`. Касса кухни сохранила все 18 spur, на прилавке фермера остались 4 кочана и 5 морковок. Признак `Delivered` завершает отменённое поручение с пустым кошельком. Покупки нет.

## Исправление и границы

Поверх `a8feb568` в `82927e5c` только `CourierWalk` передаёт привязку поручения маршруту. До первого плоского шага `CourierBedExit` проверяет назначение, работника, профессию, владельца поста, обе половины его кровати и отсутствие спящего. Для зарегистрированной спальни действует штатная проверка двери и выхода. На высоте 9/16 блоков выбирается ближайшая свободная соседняя точка. Проверяются опора и две области движения тела, горизонтальная и при спуске. В крайних положениях учитывается часть тела, ещё опирающаяся на кровать.

Движение выполняет обычный `MoveControl`. Лимит ожидания, требование ровного пола для обычного маршрута, осмотр сундука, подписи, суммы и условия приёмки сохранены. Проход через закрытую дверь, отсутствующий пол, навес или неподходящую высоту не разрешён. В пробе добавлена запись `pair departure` с координатами и номером рейса. Принудительного перемещения NPC нет.

## Воспроизведение

Из каталога `frontier-mod` на JDK 21 запустить локальные проверки с доступным архивом неудачного шага. При другом пути задать `-PstandQueue=/path/to/stand-queue`.

```sh
./gradlew --offline --max-workers=1 -I reports/k18/pair.gradle compileDevtestJava pairBedChecks
```

Пройдено 18 проверок. Используются исходный реестр поселения, заказ и записанные координаты. Геометрия прохода и препятствий в Java задаётся отдельно. Проверка архивов ниже читает исходные чанки, сущность, кассу и журнал F2 с контролем CRC32C.

```sh
PYTHONDONTWRITEBYTECODE=1 uv run --offline --with nbtlib==2.0.4 --with numpy==2.4.4 python - <<'PY'
from pathlib import Path
import json, sys, nbtlib
sys.path.insert(0, "reports/k18")
from kitchen_save import entities, state, read_chunk, uid
from harvest_save import farm_journal
queue = Path.home()/".cache/tfc-plans/stand-queue"
world = queue/"20261229-115544-1ec9"/"world"
data = world/"data"
order, = nbtlib.load(data/"frontier_kitchen_purchase.dat")["data"]["Orders"]
keeper, = [e for e in entities(world) if uid(e["UUID"]) == uid(order["Worker"])]
assert keeper["OnGround"] and list(keeper["Pos"]) == [1613.5, 200.5625, 1602.168998640205]
chunk = read_chunk(world,100,100)
bed = state(chunk,1613,200,1602)
assert bed["Name"] == "minecraft:red_bed" and bed["Properties"]["part"] == "head"
assert [state(chunk,1613,y,1601)["Name"] for y in range(199,203)] == ["minecraft:stone"] + ["minecraft:air"] * 3
till, = [e for e in read_chunk(world,101,100)["block_entities"] if (e["x"],e["y"],e["z"]) == (1628,200,1607)]
assert [(i["id"],i["count"]) for i in till["Items"]] == [("numismatics:spur",18)]
farmer = uid(order["Quote"]["Farmer"])
ledger = farm_journal(data/f"frontier_farm_{farmer}.dat")
assert [r["Action"] for r in ledger["History"]] == ["STOCK","STOCK","RESERVE","CANCEL"]
assert uid(ledger["History"][2]["Id"]) == uid(order["Order"])
assert [(i["Stack"]["id"],i["Stack"]["count"]) for i in ledger["Inventory"]] == [("tfc:food/cabbage",4),("tfc:food/carrot",5)]
assert json.loads((queue/"20261229-115550-b96a"/"result.json").read_text())["process"]["status"] == "cancelled"
print("PASS keeper on bed, clear exit, till=18, cabbage=4, carrot=5, reserve cancelled")
PY
```

Для подтверждения в мире нужен повтор всей цепочки `frontier-kitchen-pair18` от нового мира. Требуется `PAIR SAVED lots=2 trips=1`, затем штатная перезагрузка этого мира и `PAIR PASS lots=2 trips=2 carrots=2 cabbages=1 paid=9 extra=0`. Успешный запуск со стартом на ровном полу сам по себе не подтверждает сход с кровати. Для этого сверить `pair departure` и координаты в журнале. Старый отменённый заказ повторно не используется.
