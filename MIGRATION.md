# Переход tfc-addons на автономный клон

Инструкция перехода со старой композиции (репозиторий аддонов как папка `tools/` — git submodule сайта
[tfc-plans](https://github.com/Jason1258t/tfc-plans)) на самостоятельный клон.

## 1. Отвязка подмодуля (в tfc-plans)

Если вы работали через `tfc-plans/tools/`:

```
cd <папка tfc-plans>
git submodule deinit -f tools    # опционально: очистить рабочее дерево подмодуля
git rm tools                     # убрать ссылку на подмодуль из индекса tfc-plans
git commit -m "Вынести tfc-addons в отдельный репозиторий"
```

Склонируйте репозиторий аддонов отдельно:
```
git clone <url-репозитория tfc-addons> tfc-addons
cd tfc-addons
```

## 2. Настройка окружения

- Java 21: `export JAVA_HOME="$HOME/.gradle/local-tools/jdk21"` (см. INSTALL.md, раздел 2).
- Jar модов: `MODS=~/.cache/tfc-plans/pack/mods ./libs.sh` (или `TFC_MODS_DIR` / `TFC_PACK_CACHE` — см. INSTALL.md,
  раздел 3).
- Рендер иконок: `TFC_CLI=<путь к cli/tfc.mjs>` или `tfc` в PATH; `TFC_SCRIPTS_DIR` — путь к установленному `tfc-scripts`
  (подробнее — заголовок `render-icons.sh`).

## 3. Что остаётся работающим (обратная совместимость)

- `render-icons.sh`: при заданном `TFC_CLI` работает как раньше; иначе использует `tfc` из PATH; при работе как подмодуль
  `tools/` в tfc-plans подхватит `cli/tfc.mjs` суперпроекта автоматически (опциональный фоллбэк).
- `libs.sh`: по-прежнему уважает `MODS` / `TFC_MODS_DIR` / `TFC_PACK_CACHE` и копирует jar в `libs/` аддона.
- `addon.json`, `release.sh`, проверки MCP (`resources_check`, `addon_check`) — без изменений.
- tfc-plans не трогаем: при работе как подмодуль `tools/` всё продолжает работать.

## 4. Что меняется

- `build.gradle` больше не ссылается на `../stand-scene` — сцена стенда теперь внутри каждого аддона:
  `src/devtest/java` (скопирован `Scene.java` в аддоны better-fluids, create-aeronautics-extra, destroy-extras,
  ee-extras, frontier, ie-extras).
- Убраны `SUPER_ROOT` / `git rev-parse --show-superproject-working-tree` из `libs.sh` и `render-icons.sh` — клон
  не требует суперпроекта.
- Репозиторий живёт сам по себе; при желании его всё ещё можно подключить подмодулем `tools/` в tfc-plans (обратная
  совместимость сохранена).
