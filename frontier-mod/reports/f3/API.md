# F3 · Одна грядка самостоятельного фермера

Серверный поток, пакет `frontier`. После C3, когда уже есть `town.independent(npc)`, владелец фактории разрешает один цикл на одной подготовленной клетке. Повтор с тем же UUID возвращает текущее состояние. Для следующего цикла нужен новый UUID после DONE.

```java
BlockPos soil = new BlockPos(1619,199,1604);
UUID order = UUID.randomUUID();
FieldWork.View v = FieldWork.assign(owner, CORE, farmer, soil, order);
FieldWork.View now = FieldWork.view(level, farmer); // null до назначения
// public record View(UUID order, BlockPos soil, String phase, String status, String crop,
//                    int hydration, float temperature, int age, int seeds, int food) {}
// owner ServerPlayer, CORE и soil BlockPos, farmer и order UUID, level ServerLevel
```

Команда владельца `/frontier-field <ядро> <UUID фермера> assign <координаты почвы> <UUID цикла>`, чтение `/frontier-field <ядро> <UUID фермера> status`. Кошелёк и выдача имущества недоступны. Программный view для наблюдений теста, seeds и food — фактические количества в добыче данного цикла, crop — `cabbage`, `carrot` или пустая строка.

- По координатам волны 4 ядро (1606,201,1611), рабочий сундук (1607,200,1604). Продлить ровный пол Y=199 до X=1625, держать чанки загруженными, в том числе радиус 5 от почвы. Участок вне приватов. Владелец в списке игроков уровня, жив, может строить, в радиусе 64 от ядра. Не закрывать крышку и подходы. Над грядкой воздух, открытое небо. Блок почвы `tfc:farmland/mollisol`, при необходимости вода на (1619,199,1606). Измерить фактическую влагу и температуру TFC, вода может оказаться лишней. Для капусты 10…65, для моркови 15…85, обе −10…27 °C. При равных условиях и запасе первой идёт капуста.
- Одиночный сундук C3 с FrontierFarmOwner = farmer. Обычный assign слот 0 не меняет. В 1 положить одно `tfc:seeds/cabbage`, 2…26 оставить пустыми для первой проверки. Также рассматриваются семена из 2…26. Возврат семян в 1 при совместимости, остальное и реальный `tfc:food/cabbage` с компонентами в 2…26. Для F2 использовать market ниже. Нет гарантии числа предметов. Другой вариант — `tfc:seeds/carrot` и `tfc:food/carrot`.
- Шаг каждые 20 тиков при одном фермере. Наблюдать фазу, не ждать фиксированного тика. SCOUT → FETCH → PLANT → GROW → HARVEST → PICKUP → RETURN → DONE. Рекомендуемый лимит 1200 тиков до GROW и ещё 1200 после зрелости на открытом пути. Стену высотой 3 ставить вокруг цели до подхода, затем снять. В GROW проверить на (1619,200,1604) `tfc:crop/cabbage` и расход ровно одного семени. При необходимости только в тесте подготовить зрелость **того же** растения (age=5, для моркови 4), явно отметить это в отчёте. В игре роста по таймеру Frontier нет. Для рестарта остановиться на GROW либо RETURN, после загрузки вернуть владельца в список игроков и читать view без переназначения. При спорном результате HELD, повтор действия запрещён.

## Стыковка с рынком и подготовка проверки

`FieldWork.View v = FieldWork.assignForMarket(owner, CORE, farmer, soil, order);` или `market` вместо `assign` в той же команде. В RETURN одна фактическая единица еды этого сбора идёт в пустой слот 0. Это политика прототипа. Если слот занят, всё идёт в личные запасы. В DONE слот 0 может уже быть пустым после STOCK. Не требовать сохранения там товара и не делать повторную выдачу.

**Только для ускоренной серверной проверки**, в GROW на том же блоке. Для выхода еды нужен yield. Поля TFC проверены по 4.2.9. Проверка F3 требует и age, и growth.

```java
var p = soil.above();
var state = level.getBlockState(p);
var be = level.getBlockEntity(p);
var type = Class.forName("net.dries007.tfc.common.blockentities.CropBlockEntity");
type.getMethod("setGrowth", float.class).invoke(be, 1f);
type.getMethod("setYield", float.class).invoke(be, 1f);
be.setChanged();
var crop = Class.forName("net.dries007.tfc.common.blocks.crop.CropBlock");
var prop = (net.minecraft.world.level.block.state.properties.IntegerProperty)
    crop.getMethod("getAgeProperty").invoke(state.getBlock());
level.setBlockAndUpdate(p, state.setValue(prop, (int)crop.getMethod("getMaxAge").invoke(state.getBlock())));
```

Не заменять растение через setblock с удалением его BE. Фактический дроп определят таблица лута, мир и события. В таблице базового снимка отдельный пул ровно одного семени.

После первой сборки d9727a1 добавлен отдельный шаг PICKUP для штатной задержки подбора. До него не подбирать и не перемещать предметы на поле. Свободный соседний блок на уровне сундука должен иметь прочный пол и два блока воздуха. Одинаковая высота ног на всем маршруте, манхэттенское расстояние между растением и сундуком до 46. Для TFC достаточно загрузить квадрат ±4 от почвы по X/Z. В приведённом примере это чанки (100,100) и (101,100).
