# F18. Проверка внешнего насоса Create

**Серверный результат исходной пробы — отказ.** В обеих линиях по 4 мБ попали в открытые концы выходной трубы. Ошибка в сборке испытательного участка. Проверка остановилась до первого поступления в приёмный бак и до снятия назначения через книгу.

## Сохранение и журнал

Комплект `frontier-f18-pump-20261229-095530-9fa3402a`, Git `dc620d40`, задание `20261229-095541-c782`, снимок `20261117-180033-6dff`, NeoForge 21.1.251. SHA-256 основного JAR и devtest в `summary.txt` совпадают с [данными комплекта](README.md#сторонний-насос-create). В `latest.log` и `rcon.txt` записано `water balance create:fluid_tank 508+0 ticks=187`. Первая проверка в `F18Pump.Lane.observe` прервала цикл до проверки второй линии. Регион `world/region/r.3.3.mca` в очереди и в `evidence/pump` имеет одинаковый SHA-256 `9771e971c988bd7794807fd35b1d39aa9c6ce17e2bd8142b0fe45e93fbb88329`.

В чанке (101, 100) обе линии идут на восток на высоте 206. По оси X стоят источник (1620), труба (1621), насос (1622), труба (1623), приёмный бак Create (1624). В таблице приведены мБ воды из `TankContent.Fluid` и `OpenEnd.Fluid` в сохранении.

| Источник | Z | Остаток | Входная труба | Выходная труба | Приёмник | Всего |
|---|---:|---:|---:|---:|---:|---:|
| Create | 1609 | 508 | 0 | 1 + 1 + 1 + 1 | 0 | 512 |
| Better Fluids, железо | 1613 | 508 | 0 | 1 + 1 + 1 + 1 | 0 | 512 |

У обеих входных труб лишний пустой отвод вниз. На обеих выходных трубах открыты все шесть граней. Верхний, нижний, северный и южный концы содержат по 1 мБ. Оба насоса сохранили скорость −16 об/мин. В `frontier_networks.dat` обе записи сохранили `Irrigation`. Чанк записан при `LastUpdate=192`, в `level.dat` время 1205. Это снимок после остановки пробы и снятия принудительной загрузки чанков. Номер тика пробы и время мира отсчитываются отдельно.

## Причина и исправление

В локальном `tfc-pack-read` проверен `create-1.21.1-6.0.10.jar` из [снимка F15](../f15/snapshot.tsv), SHA-256 `ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a`.

- `FluidPipeBlock.getStateForPlacement` вызывает расчёт соединений. Старая проба ставила блок прямо в мир, меняя лишь WEST и EAST у состояния по умолчанию. В конструкторе Create явно задаётся только признак затопления. При обновлении от соседа `updateShape` передаёт в `updateBlockState` противоположную грань как исключение. Установка мотора над входом могла оставить прежнее состояние нижней грани.
- `FluidNetwork.tick` делит поток между доступными выходами. `PipeConnection.determineSource` может назначить открытый конец выходом. `OpenEndedPipe.OpenEndFluidHandler` наследует `FluidTank`, его содержимое сохраняется в `OpenEnd`. `PipeConnection.serializeNBT` отдельно пишет описание потока `Flow`. Повторно прибавлять `Flow.Fluid` к запасу нельзя.
- В [пробе](../../src/devtest/java/frontier/devtest/F18Pump.java) с коммита `659e0904` выставлены все шесть граней по правилу `FluidPipeBlock.getAxisState(X)`. Обе трубы каждой линии проверяются сразу после сборки, до и после установки мотора и каждый тик наблюдения. При нарушении геометрии выводятся фактические состояния труб. При нарушении баланса записываются также скорость, остаток, поступление и прежнее показание приёмника.

## Повторное чтение исходного сохранения

Команда из каталога мода читает исходный отказ и проверяет распределение воды без запуска Minecraft.

```sh
PYTHONDONTWRITEBYTECODE=1 uv run --offline --with nbtlib==2.0.4 --with numpy==2.4.4 python - <<'PY'
from pathlib import Path
import sys
import nbtlib
sys.path.insert(0, "reports/f17")
from f16_tank import read_chunk, state
world = Path.home() / ".cache/tfc-plans/stand-queue/20261229-095541-c782/world"
chunk = read_chunk(world, 101, 100)
blocks = {(int(b["x"]), int(b["z"])): b for b in chunk["block_entities"] if b["y"] == 206}
def water(tank):
    fluid = tank.get("Fluid", {})
    assert not fluid or fluid["id"] == "minecraft:water"
    return int(fluid.get("amount", 0))
for z in (1609, 1613):
    left, right = (water(blocks[x,z]["TankContent"]) for x in (1620, 1624))
    assert blocks[1622,z]["Speed"] == -16
    for x in (1621, 1623):
        props = state(chunk, x, 206, z)["Properties"]
        faces = {k for k, v in props.items() if v == "true"}
        extra = {"down"} if x == 1621 else {"north", "south", "up", "down"}
        assert faces == {"west", "east"} | extra
        ends = {d: water(blocks[x,z][d]["OpenEnd"]) for d in faces if "OpenEnd" in blocks[x,z][d]}
        assert ends == {d: int(x == 1623) for d in extra}
        print(x, z, left, ends, right)
    assert (left, right, left + sum(ends.values()) + right) == (508, 0, 512)
networks = nbtlib.load(world / "data/frontier_networks.dat")["data"]["Networks"]
assert len(networks) == 2 and all("Irrigation" in n for n in networks)
PY
```

## Граница приёмки

Выполнены чтение сохранения, `git diff --check` и `./gradlew --offline --max-workers=1 compileDevtestJava` с JDK 21. Производственный код не менялся. Для исправленной пробы требуется новый плоский мир на общем стенде, `frontier-f18-pump start`, пауза 60 секунд по сценарию и `frontier-f18-pump report`. Ожидается `FRONTIER F18P PASS create=512 better=512`. Для каждой прямой линии каждый тик требуется ровно 512 мБ в сумме двух баков, без снижения уровня приёмника. Перед запуском привода расход нулевой. После первого поступления FakePlayer снимает назначение через серверный обработчик книги. Насос должен продолжить работу до полного перелива с последующим наблюдением ещё 20 тиков.

Проба проверяет независимый транспорт Create при снятии назначения. Она не устанавливает правила для разветвлённой сети, не воспроизводит ручную установку труб игроком и не проверяет работу фермера, вентиля или урожай.
