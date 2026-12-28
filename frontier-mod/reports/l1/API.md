# L1 · Доставка кладовщиком

Вызовы из серверного потока, пакет frontier. Владелец муниципалитета либо наниматель PRIVATE находится в level.players(), может строить, жив, в пределах 64 блоков от действующего ядра. Для первой проверки используйте незаприватизированный участок вне защиты спавна.

```java
CourierJob.View v = CourierJob.assign(actor, core, order, worker, receiver, count);
CourierJob.View s = CourierJob.status(actor, order);
CourierJob.View c = CourierJob.cancel(actor, order);
boolean pause = CourierJob.active(level, worker);
```

actor — ServerPlayer, level — ServerLevel, core и receiver — BlockPos, order и worker — UUID, count — int (1…99 в пределах стека).
`CourierJob.View(UUID order, UUID worker, BlockPos source, BlockPos receiver, int count, CourierJob.Phase phase, ItemStack cargo, String reason)`. cargo() — копия, вне перевозки пусто. Ошибка доступа, конфликт UUID или невозможная бронь дают IllegalArgumentException / IllegalStateException. Тот же заказ возвращает текущее состояние, в том числе DONE после перезапуска.

```text
/frontier-courier send <x y z ядра> <UUID заказа> <UUID работника> <x y z приёмника> <количество>
/frontier-courier status <UUID заказа>
/frontier-courier cancel <UUID заказа>
```

1. Для C2 у поста с площадью, жильём и обеспеченной кассой вызвать SettlementService.vacancy(context,"warehouse_keeper",bed,work), затем invite(context,v.id()) и hire(context,worker). Источник берётся строго из work(). У PRIVATE точка подключения в CourierAccess.privateCanWork(level,npc,employer), заменить return false на return PrivateEmployment.canWork(level,npc,employer). Метка Easy NPC по town.owner(), право заказа по contract.employer() для PRIVATE.
2. Пример относительно ядра при уровне ног Y ядра минус один. Изголовье (+7,-1,-7), рабочий сундук (+7,-1,0), приёмник (+7,-1,+10). Адаптировать под площадку. Два обычных одиночных minecraft:chest без замков, лута и препятствий над ними. Сплошной горизонтальный пол, свободный проход высотой два блока, загруженные чанки. До 48 шагов по Манхэттену от вертикали ядра, для первой пробы лучше до 15. В слот 0 работы положить 6 одинаковых предметов, например переименованных семян, заказать 4. Приёмник пуст.
3. В начале WORK (dayTime 1000…5499 либо 6500…9499) начать заказ. Серверный опрос раз в 20 game ticks. Дождаться RESERVED → CARRYING (2 в источнике, 4 cargo, 0 в цели). Остановить с сохранением сразу при CARRYING, после загрузки вернуть владельца и WORK. Дождаться DONE (2, 0, 4), повторить send с прежними аргументами. Бюджет проверки 1200 тиков на плечо. Срок зависит от физического пути. Полный приёмник оставляет CARRYING до освобождения места. Отмена до изъятия даёт CANCELLED, с грузом RETURNING до физического возврата в слот 0, затем CANCELLED. HELD требует сверки.
4. В начале ResidentRoutines.update до любой навигации добавить `if (CourierJob.active(level, resident.npc())) return;` — иначе распорядок заново ведёт работника к источнику. Активны RESERVED, CARRYING и RETURNING в рабочее время. Для PRIVATE применить то же условие при наличии отдельного распорядка. В L1 общие классы не меняются.

Для защиты от увольнения `public static boolean CourierJob.pending(ServerLevel level, UUID worker)` возвращает true для RESERVED, CARRYING, RETURNING, HELD независимо от фазы дня, присутствия игрока и зарплаты. При карантине всего журнала увольнение также блокируется. Единственный ключ L1 в getPersistentData() — FrontierCourier. Для совместной пробы подходят ядро (1606,201,1611), источник (1614,200,1611), приёмник (1625,200,1611) и dayTime=3000.
