# F18. Отказ при проверке сычуга

## Сохранения и журнал

В `20261229-125159-f9a1` и `20261229-130223-8a2b` проверка остановилась на `preview 1`. В обоих мирах в (1607, 200, 1605) открытая дубовая бочка TFC, направленная вверх. В ней 2 000 мБ `minecraft:milk`, пустые `Items` и `excess`, нулевые `sealedTick` и `recipeTick`. Проверка `required == 1` уже прошла, включая сверку сериализованного рецепта из загруженного RecipeManager.

В `20261229-130235-0ca1` на тике 220 книга вернула `Count=2` и «Нужен сычуг × 2 в первой ячейке. Проверьте рецепт». Прочитаны два чанка из `world/region/r.3.3.mca`.

| Позиция | Фактическое содержимое |
| --- | --- |
| (1612, 200, 1601) | `minecraft:chest`, слот 0 содержит 3 × `firmalife:rennet`, слот 1 содержит 5 × `firmalife:cheesecloth`. У обеих стопок отсутствует тег `components` |
| (1622, 200, 1601) | `tfc:barrel`, 4 000 мБ `minecraft:milk`, пустые `Items` и `excess`, оба таймера нулевые |

В трёх `debug.log` строки 15942 и 16272 фиксируют применение `RecipeInputMixin` к `RecipeInput` и `IItemHandlerMixin` к `IItemHandler`. Обе инъекции выполняет KubeJS 2101.7.2-build.368.

## Как воспроизвести на JDK 21

Из `frontier-mod` с JAR снимка в `$MODS` или `~/.cache/tfc-plans/pack/mods` и уже подготовленным classpath NeoForge 21.1.251 выполнить

```sh
./gradlew --offline --max-workers=1 -I reports/f18/barrel-proxy.gradle barrelProxyChecks
```

Проверка загружает реальные интерфейсы из JAR через отдельный загрузчик классов. Для TFC 4.2.9 `BarrelInventory` наследует `IItemHandler` через `IItemHandlerModifiable` и `RecipeInput` через `NonEmptyInput`. Задача отдельно подключает к Proxy интерфейсы двух миксинов из журнала. Полный процесс трансформации классов NeoForge и сервер здесь не запускаются.

Результат локального запуска

```text
public default net.neoforged.neoforge.items.IItemHandler dev.latvian.mods.kubejs.core.mixin.IItemHandlerMixin.kjs$self()
public default net.minecraft.world.item.crafting.RecipeInput dev.latvian.mods.kubejs.core.RecipeInputKJS.kjs$self()
java.lang.IllegalArgumentException: methods with same signature kjs$self() but incompatible return types: [interface net.neoforged.neoforge.items.IItemHandler, interface net.minecraft.world.item.crafting.RecipeInput]
PASS TFC proxy controls=3 KubeJS return type conflict=kjs$self
```

Чистый интерфейс TFC и каждое расширение по отдельности проходят проверку. С обоими сразу JDK 21 в `ProxyGenerator.checkReturnTypes` отвергает два метода `kjs$self()` с несовместимыми типами результата. Это происходит до первого вызова обработчика. В версии `aabde6b7` исключение при создании Proxy в `CheeseBarrel.selected` перехватывает `ready` и возвращает false. Старые журналы содержат только отказ проверки. Для прямого подтверждения исключения в мире нужен стек диагностического прогона.

## Ограничения для исправления

TFC `BarrelRecipe.get` выбирает первый `IRecipePredicate.matches` через `RecipeHelpers.getHolder`. Три вида рецептов читают только `getStackInSlot(2/0)` и `getFluidInTank(0)`. Расширять обработчик Proxy бессмысленно. Подходит отдельный инвентарь TFC открытой бочки без привязки к миру. Для второй стадии открытой должна быть именно копия. У отдельной BE с `level == null` метод `updateRecipe` сразу выходит, а отбор следует вызвать статически с действующим миром. Сохраняются проверки реального рецепта, обоих мгновенных рецептов, объёмов, состава предметов и неизменности исходной бочки.

## Ещё одна квитанция старой реализации

На `6a3108a8` шаг `20261229-161809-b327` отклонён, зависимый `161817-e6b2` отменён до запуска. В preview 1 значения exact=false, stock=false, stable=true, left=1. В latest.log в 20:38:53.580 ProxyGenerator сообщает несовместимые возвращаемые типы kjs$self(). Для отдельного настоящего инвентаря TFC зафиксированы 2 000 мБ, приём сычуга и выбор firmalife:barrel_sealed/curdled_milk с same=true. Мгновенные рецепты не выбраны. Срез предшествует замене прокси в `c947425d`. Выбор рецепта ещё не подтверждает свёртывание в мире.
