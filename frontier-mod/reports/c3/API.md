# C3 · Контракт заселения для F2 и общего прогона

На серверном потоке с действующей факторией, лично её владельцем с правом строительства в пределах 64 блоков, целой кроватью и отдельным рабочим сундуком. Вызов регистрации кровати идемпотентен.

```java
var c = SettlementService.context(actor, corePos, true);
SettlementService.registerHome(c, bedPos);
UUID npc = SettlementService.approveFarm(c, bedPos, chestPos);
```

Команды прототипа — `/frontier-settlement <core> bed <bed>`, затем `/frontier-settlement <core> farmstead <bed> <chest>`. Результат второго вызова — постоянный UUID брони. До начала импорта разрешена `/frontier-settlement <core> cancel-farm <npc>`. Проверка — `/frontier-settlement <core> status`.

- `work()` — `chestPos.asLong()`, строго пустой при регистрации, одиночный `minecraft:chest`, без замка и таблицы лута. Сверху оставьте воздух. Вплотную к сундуку оставьте один горизонтальный соседний блок на уровне сундука с прочным полом, двумя блоками воздуха и без живых сущностей. Для доступа к изголовью также оставьте свободное место рядом. Все точки должны быть загружены и внутри границы мира. Допустимое удаление от ядра по X/Z до 64, по Y до 32.
- Таймер заселения на сервере проверяет условия раз в 20 тиков, по одному городу и одной заявке за проход. Нужны два положительных наблюдения подряд, для одного хозяйства обычно до 40 тиков. Нет требования к деньгам, вакансии или находящемуся рядом игроку после согласия. Спавн у сундука, `Vec3.atBottomCenterOf(chestPos.relative(horizontalDirection))`. Easy NPC получает эту же точку как дом навигации. Профессия `farmer`, форма `INDEPENDENT`, пресет `frontier:easy_npc/preset/guest_traveler.npc.snbt`. У пресета есть прогулки, постоянное расстояние не гарантировано.
- На следующих тиках заново получить город по ядру. До завершения `independent` вернёт null. Не вызывать approveFarm повторно. Нельзя подставлять игрока-продавца или UUID города вместо владельца метки.

```java
var roster = SettlementRoster.get(level);
if (roster.quarantined()) return;
var town = roster.town(corePos.asLong());
if (town == null) return;
var p = town.independent(npc);
if (p == null || p.work() != chestPos.asLong()) return;
UUID lotOwner = p.lotOwner(); // p.npc()
var id = new VisitorIdentity(p.npc(), town.owner(),
        level.dimension().location().toString(), BlockPos.of(town.core()));
var found = EasyNpcBridge.find(npc, level);
if (!found.ok() || found.handle() == null || !EasyNpcBridge.owned(id, level, found.handle())) return;
var entity = EasyNpcBridge.entity(found.handle());
if (entity == null || !entity.isAlive() || entity.isRemoved()
        || entity.distanceToSqr(Vec3.atCenterOf(chestPos)) > 36) return;
```

`VisitorIdentity.marker()` использует `frontier:visitor/<UUID.nameUUIDFromBytes(UTF_8(dimension + "|" + core.asLong() + "|" + town.owner() + "|" + npc))>`. Метка принадлежит владельцу фактории, партия — жителю. `bed()` указывает на изголовье. Продажа требует отдельной проверки фактической связи с сундуком, защиты от подмены на том же месте, прав, доступности рынка и дистанции. Эту часть проверяет интеграция F2. C3 при явном согласии владельца записывает на пустом сундуке без метки `chest.getPersistentData().putUUID("FrontierFarmOwner", npc)` и вызывает `chest.setChanged()`. Перед приездом проверяет тот же UUID, после загрузки никогда не дописывает его автоматически. F2 обязан на каждой продаже проверять `data.hasUUID("FrontierFarmOwner") && data.getUUID("FrontierFarmOwner").equals(npc)` на реальном рабочем сундуке. Подмена блокирует продажу. Не использовать городскую кассу или чужой сундук.
