# Переход tfc-addons на самостоятельный клон

Репозиторий аддонов больше не является папкой `tools/` (git submodule) сайта
[tfc-plans](https://github.com/Jason1258t/tfc-plans): он живёт отдельным клоном, а сайт и инструменты получают
каталог карточек/иконок из GitHub Release (`catalog-YYYY.MM.DD`).

## 1. Клонирование

```
git clone https://github.com/Jason1258t/tfc-addons.git tfc-addons
cd tfc-addons
```

Старую папку `tools/` в tfc-plans можно убрать (`git submodule deinit -f tools`, `git rm tools`) — сайт её больше не
требует, данные каталога приходят из закреплённого Release.

## 2. Настройка окружения

- Java 21: на macOS `export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home"` (Linux — корень JDK; см.
  INSTALL.md, раздел 2).
- Jar модов: `MODS=~/.cache/tfc-plans/pack/mods ./libs.sh` (или `TFC_MODS_DIR` / `TFC_PACK_CACHE` — см. INSTALL.md,
  раздел 3). Кандидаты Destroy/Petrolpark ищутся в `CANDIDATES_DIR` или `MODS`.
- Рендер иконок: `TFC_CLI=<путь к cli/tfc.mjs>` или `tfc` в PATH (установленная программа), для неё
  `TFC_SCRIPTS_DIR` — путь к клону tfc-scripts с `npm ci` (см. INSTALL.md, раздел 6).

## 3. Что изменилось

- `render-icons.sh` больше не ищет суперпроект: сначала `TFC_CLI`, затем `tfc` из PATH (с `TFC_SCRIPTS_DIR`).
- `libs.sh` не зависит от `git rev-parse --show-superproject-working-tree`: `MODS`/`TFC_MODS_DIR`/`TFC_PACK_CACHE`
  или `$HOME/.cache/tfc-plans/pack/mods`; кандидаты — из `CANDIDATES_DIR` или `MODS`.
- `build.gradle` больше не ссылается на `../stand-scene`: `Scene.java` лежит внутри каждого аддона в
  `src/devtest/java/tfc/stand/scene/`; общая копия `stand-scene/` удалена.
- `addon.json`, `release.sh`, `icons/`, проверки MCP (`resources_check`, `addon_check`) — без изменений.
- Каталог для сайта: `node scripts/catalog-release.mjs --tag catalog-YYYY.MM.DD --out dist` → Release с
  `addons-catalog.tar.gz` (только `addon.json` и `icons/`) и `SHA256SUMS`; внутри `catalog.json` — ссылки и sha256
  проверенных jar.
