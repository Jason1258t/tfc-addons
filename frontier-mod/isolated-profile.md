# Изолированный профиль Easy NPC + Numismatics для #1197

Статус: **манифест подготовлен, ничего не скачано, не установлено и не применено** к production-паку или стенду.
Машиночитаемая версия — `isolated-profile.json`. Исходники кандидатов читались только из локального кэша
`~/vscodeProjects/tfc-taskmanager/.cache/mcp/candidates` (вне репозитория).

## Текущий снимок и кандидаты

Проверенный снимок пака: `20261116-131400-c7ed`, 254 мода, **Easy NPC и Numismatics в нём отсутствуют**.
Версии ниже закреплены по фактическим candidate JAR (SHA-256 пересчитан перед контрактным тестом).

| Назначение | Файл | SHA-256 | modId / версия |
| --- | --- | --- | --- |
| Easy NPC core (обязателен для интеграции) | `easy_npc-neoforge-1.21.1-7.20.0.jar` | `b64cb27539108c4874274f4813bdb1622b873fff2e760aad34e6954d4625a4c1` | `easy_npc` / `7.20.0` (манифест, `${file.jarVersion}`) |
| Easy NPC Config UI | `easy_npc_config_ui-neoforge-1.21.1-7.20.0.jar` | `4bcdf7c21d096e64ca9de3e1523d8254412766449566f47461e0accd25c13dda` | `easy_npc_config_ui` / `7.20.0` |
| Деньги и торговые блоки | `CreateNumismatics-1.1.0+neoforge-mc1.21.1.jar` | `d33a33b46f923462ae6806a024851afaefa473ced0e95bf405f8ebc13abce767` | `numismatics` / `1.1.0+neoforge-mc1.21.1` |
| Необязательная оболочка (не ставить вместо core/UI) | `easy_npc_bundle-neoforge-1.21.1-7.20.0.jar` | `fb62445a1e4dc7cd349d0b9367b6854df2a56815248331e7ecdce0953527df66` | `easy_npc_bundle` / `7.20.0` |

`easy_npc_bundle` в этом кэше — 25 КБ обёртка без вложенных JAR (проверено `jar tf`), требует `easy_npc` и
`easy_npc_config_ui` диапазона `[7.20.0,8.0.0)`. Для профиля достаточно core + Config UI + Numismatics.

## Зависимости и миксины кандидатов

- `easy_npc` 7.20.0: NeoForge `[21.1.0,)`, Minecraft `[1.21.1,1.22)`, опционально `easy_model_entities`
  `[2.6.0,3.0.0)` (AFTER); миксины `easy_npc.neoforge.mixins.json`, `easy_npc.cobblemon.mixins.json`.
- `easy_npc_config_ui` 7.20.0: NeoForge `[21.1.0,)`, Minecraft `[1.21.1,1.22)`, обязательный `easy_npc`
  `[7.20.0,8.0.0)` (AFTER); опционально `easy_model_entities` `[2.6.0,3.0.0)`.
- `numismatics` 1.1.0: NeoForge `[21.1.228,)`, Minecraft `1.21.1`, обязательный `create` `[6.0.10,6.1.0)`;
  миксины `numismatics-common.mixins.json`, `numismatics.mixins.json`. Версия Create в паке — 6.0.10, NeoForge — 21.1.251,
  поэтому диапазоны формально совместимы; конфликты миксинов с другими модами пака (по данным #1052 — 15 общих целей)
  **не проверялись** и обязательны к проверке на стенде.

## Что подготовлено в Frontier

- Frontier **не объявляет hard-зависимость** от Easy NPC/Numismatics в `neoforge.mods.toml`; вызовы идут через
  отражение в `EasyNpcBridge`, а допуск — через `IntegrationGate` (точные версии выше и проверка сигнатур API).
- Без модов или при несовпадении версии тик рынка ничего не спавнит, не деспавнит и не стирает сохранённые записи/лавы;
  ручной вызов сообщает «Рынок недоступен…».
- Для торговцев/гостя пакет содержит минимальные реальные DATA-пресеты без товарных лотов, команд и наград:
  `frontier:easy_npc/preset/trader_supplier.npc.snbt`, `frontier:easy_npc/preset/trader_broker.npc.snbt`,
  `frontier:easy_npc/preset/guest_traveler.npc.snbt`. Bare ID `frontier:trader_supplier` отвергается фактическим
  `PresetSecurity.validateResourceLocation`: в namespace Frontier обязателен путь `easy_npc/preset/` и формат
  `.npc.snbt`/NBT; `PresetHandler.loadFromResource` открывает ровно этот ResourceLocation.
  Три файла прошли разбор SNBT и вызываемую проверку пути реального JAR, но импорт сущности требует живой игры.
  #1189 добавляет ассортимент и цены, #1052 — учёт, не являются блокером lifecycle.
- Визиты используют 6-аргументный spawn с `customIdentifier`, проверяют live/saved marker+UUID+dimension,
  подтверждённый tombstone и системный blockstate. Журнал до spawn хранит т.ч. гостей.
  Независимый crash-safe commit мира, NPC-хранилища и SavedData не доказан.

## Изолированный профиль, подготовлен локальный overlay, не отправлен на стенд

1. Создать приватный каталог с `mods/` вне production: скопировать из кэша три точных JAR выше,
   сверить их SHA256 с таблицей. Bundle не добавлять. Ни один файл в исходном pack не меняется.
2. Штатный `addon_stand` поддерживает `overlay=<папка>` поверх изолированного gameDir; исходники
   `scripts/client-stand.mjs:buildProfile` и `scripts/pack-stand.mjs:prepare` копируют overlay именно в game/run,
   а `scripts/stand-queue-remote.mjs` распознаёт `--overlay` как локальный вход, загружает/замораживает его.
   Для chain он копируется в freeze и SHA каждого файла попадает в candidate.inputHashes.
3. Первый узкий живой тест после освобождения стенда: `addon_stand addon=<путь worktree #1197> scene=frontier-visitor-acceptance worldJob=<исходный S1–S3 restart> overlay=<каталог> build=false`.
   Сцена переносит только сохранённую доказательную площадку, проверяет версии и реальный API, право владельца,
   спавн торговца и гостя, дедупликацию ручного вызова, уход после поломки системной лавки/сброса, отсутствие
   удаления исходной пользовательской лавки и два кадра. Проверять отчёт и точный SHA candidate.
   Далее отдельно нужны restart/unload/recovery/absent-mod S10 и метрики; не считать их пройденными по первому тесту.

## Что уже проверено и что нет

Проверено локально без Minecraft-сервера и без установки модов:

- `./gradlew compileJava compileDevtestJava --offline` — компиляция с NeoForge 21.1.251 / MC 1.21.1.
- `./gradlew visitorSelfTest foundationSelfTest --offline` — чистые правила расписания/лимитов/лавы/реестра/S10 и прежняя геометрия.
- `./gradlew easyNpcContractTest --offline -PeasyNpcJar=… -PnumismaticsJar=…` — SHA-256, `neoforge.mods.toml`,
  манифест и точные сигнатуры Easy NPC 7.20.0, включая `EasyNPCEventRegistry`/`ActionEventListener`/`ActionContext`/`ON_TRADE`.

Не проверено (остаётся блокером приёмки):

- загрузка Easy NPC/Numismatics в изолированном профиле и конфликты миксинов;
- живые сценарии S4/S5/S8/S10 на стенде, фактическая работа `spawnFromPreset` с поставленными минимальными пресетами Frontier,
  `DESPAWNED`+`delete` без возврата после входа владельца, `find` после перезапуска, 6 NPC и профиль `spark`;
- фактический runtime-формат `sourceId` события ON_TRADE и дедупликация сделки (#1052).

Контракт `ON_TRADE` и лотов для downstream #1052/#1189 описан в `MarketTradeContract` и разделе README
«Визиты, лавки и контракт интеграций».
