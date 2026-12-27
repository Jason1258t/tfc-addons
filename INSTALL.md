# Установка tfc-addons (автономный клон)

Пошаговая инструкция для самостоятельного клона репозитория аддонов TerraFirmaCraft RealWorld
(Minecraft 1.21.1, NeoForge). Не требует tfc-plans как суперпроекта. Подробнее о переходе со старой композиции —
в MIGRATION.md.

## 1. Клонирование

```
git clone https://github.com/Jason1258t/tfc-addons.git tfc-addons
cd tfc-addons
```

## 2. Java 21

Сборка требует Java 21 (Adoptium / Temurin или аналогичная сборка).

В этом окружении JDK лежит в `$HOME/.gradle/local-tools/jdk21` (на macOS исполняемые файлы внутри
`Contents/Home`). Задайте `JAVA_HOME` (добавьте в `~/.bashrc` / `~/.zshrc`):

```
# macOS:
export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home"
# Linux (если JDK в корне папки):
# export JAVA_HOME="$HOME/.gradle/local-tools/jdk21"
export PATH="$JAVA_HOME/bin:$PATH"
```

Проверка:

```
java -version
# openjdk version "21.x.x" ...
```

## 3. Jar целевых модов (зависимости компиляции)

Jar целевых модов пака не коммитятся и не скачиваются автоматически — нужны только на время компиляции и не попадают
в jar аддона. Папка с модами задаётся в `./libs.sh` в порядке приоритета:

1. `MODS=<папка с модами>` — переменная при запуске `./libs.sh`;
2. `TFC_MODS_DIR=<папка>`;
3. `TFC_PACK_CACHE=<корень кэша>` (jar ищутся в `$TFC_PACK_CACHE/mods`);
4. по умолчанию: `$HOME/.cache/tfc-plans/pack/mods` (кэш снимка пака, `npm run pack:fetch` в tfc-plans).

Кандидаты Destroy/Petrolpark берутся из `CANDIDATES_DIR` (по умолчанию `$HOME/.cache/mcp/candidates`), а если их там
нет — из того же `MODS` (снимок пака); sha256 всё равно сверяется.

Пример:

```
MODS=~/.cache/tfc-plans/pack/mods ./libs.sh
```

## 4. Сборка аддона

В папке аддона:

```
MODS=~/.cache/tfc-plans/pack/mods ./libs.sh && ./gradlew build --console=plain
```

`libs.sh` копирует нужные jar в `libs/` аддона и пишет `libs/manifest.txt` (sha256 каждого jar).
`./gradlew build` компилирует основной код, devtest-тесты и ресурсы, затем собирает jar в `build/libs/`.

Для Destroy Bridge и Destroy Extras запускайте сборку только в `destroy-extras-mod/`. Второй архив
лежит в `build/bridge/`. [Инструкция по обновлению пары](destroy-extras-mod/MIGRATION.md).

Совместная сборка всех аддонов (как в CI, `.github/workflows/ci.yml`):

```
for build in *-mod/build.gradle; do
  (
    cd "$(dirname "$build")" || exit 1
    if [ -f libs.sh ]; then
      MODS=~/.cache/tfc-plans/pack/mods bash ./libs.sh || exit 1
    fi
    ./gradlew build --console=plain
  ) || exit 1
done
```

## 5. Проверки через MCP

- После правки ресурсов запустите `resources_check addon=<путь к папке аддона>` и посмотрите `model_render`
  (передайте `addon=<путь>` при работе в git worktree).
- Ключи переводов из кода требуют `./gradlew compileJava` — каждый ключ должен существовать в `ru_ru`
  (игроки видят русский).
- Финальная проверка — `addon_check` (MCP).

## 6. Иконки

`render-icons.sh` вызывает установленную команду `tfc render` (или `TFC_CLI` — абсолютный путь к `tfc.mjs`). Для
`render` установленной `tfc` задайте `TFC_SCRIPTS_DIR` — абсолютный путь к клону
[tfc-scripts](https://github.com/Jason1258t/tfc-scripts) с установленными зависимостями (`npm ci`):

```
TFC_SCRIPTS_DIR=/путь/к/tfc-scripts bash ./render-icons.sh ./ee-extras-mod ee_extras:belt_motor --out ./ee-extras-mod/icons --size 192
```

## 7. Готовый jar и каталог для сайта

Результат сборки — `build/libs/<имя>-<версия>.jar` рядом с исходниками аддона. Jar не коммитьте: каждая версия на
сервере пака, текущая — по `sha256` из `addon.json`; выпуск — по навыку `addon-release`.

Каталог для сайта без исходников модов (карточки + иконки, проверенные ссылки на jar):

```
node scripts/catalog-release.mjs --tag catalog-YYYY.MM.DD --out dist
gh release create catalog-YYYY.MM.DD dist/addons-catalog.tar.gz dist/SHA256SUMS
```
