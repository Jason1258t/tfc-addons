# Установка tfc-addons (автономный клон)

Пошаговая инструкция для самостоятельного клона репозитория аддонов TerraFirmaCraft RealWorld
(Minecraft 1.21.1, NeoForge). Не требует tfc-plans как суперпроекта. Подробнее о переходе со старой композиции —
в MIGRATION.md.

## 1. Клонирование

```
git clone <url-репозитория tfc-addons> tfc-addons
cd tfc-addons
```

## 2. Java 21

Сборка требует Java 21 (Adoptium / Temurin или аналогичная сборка).

В этом репозитории ожидается JDK в:
```
$HOME/.gradle/local-tools/jdk21
```

Задайте `JAVA_HOME` (добавьте в `~/.bashrc` / `~/.zshrc`):

```
export JAVA_HOME="$HOME/.gradle/local-tools/jdk21"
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

Совместная сборка всех аддонов (как в CI, `.github/workflows/ci.yml`):
```
for d in */; do (cd "$d" && MODS=~/.cache/tfc-plans/pack/mods ./libs.sh && ./gradlew build --console=plain) || exit 1; done
```

## 5. Проверки через MCP

- После правки ресурсов запустите `resources_check addon=<путь к папке аддона>` и посмотрите `model_render`
  (передайте `addon=<путь>` при работе в git worktree).
- Ключи переводов из кода требуют `./gradlew compileJava` — каждый ключ должен существовать в `ru_ru`
  (игроки видят русский).
- Финальная проверка — `addon_check` (MCP).

## 6. Готовый jar

Результат — `build/libs/<имя>-<версия>.jar` рядом с исходниками аддона. Jar не коммитьте: каждая версия на сервере
пака, текущая — по `sha256` из `addon.json`; выпуск — по навыку `addon-release`.
