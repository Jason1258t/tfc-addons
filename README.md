# Аддоны «TFC Studio»

Свои моды для сборки TerraFirmaCraft RealWorld (Minecraft 1.21.1, NeoForge): электрика для Electro Energetics,
дизель, нагрев в IE, инструменты шахтёра и строителя, пиротопливо и фиксы сервера. Каждый аддон — своя папка
(`<имя>-mod/`) с проектом Gradle, карточкой сайта `addon.json`, иконками и скриптом выпуска.

Скачать готовые jar и почитать про каждый аддон — на сайте: https://tfc-plans-fd2c.web.app/addons. Программа `tfc`
ставит их сама (`tfc pull addons`).

## Автономная работа (без обязательного tfc-plans как суперпроекта)

Репозиторий теперь может работать как самостоятельный клон — не только как папка `tools/` (git submodule) сайта
[tfc-plans](https://github.com/Jason1258t/tfc-plans). При работе подмодулем в tfc-plans всё продолжает работать
(обратная совместимость, см. раздел ниже).

Быстрый старт для автономного клона:

1. Склонируйте репозиторий:
   ```
   git clone <url-репозитория> tfc-addons
   cd tfc-addons
   ```
2. Выставьте Java 21:
   ```
   export JAVA_HOME="$HOME/.gradle/local-tools/jdk21"
   export PATH="$JAVA_HOME/bin:$PATH"
   ```
3. В папке аддона скопируйте jar целевых модов и соберите:
   ```
   MODS=~/.cache/tfc-plans/pack/mods ./libs.sh && ./gradlew build --console=plain
   ```
   (`MODS` — папка с jar целевых модов; по умолчанию `$HOME/.cache/tfc-plans/pack/mods`, также читаются
   `TFC_MODS_DIR` и `TFC_PACK_CACHE`. Подробнее — INSTALL.md.)
4. Рендер иконок сайта:
   ```
   bash ../render-icons.sh <папка аддона> <id…> --out <папка>
   ```
   через `TFC_CLI` (абсолютный путь к `cli/tfc.mjs`) или `tfc` в PATH; `TFC_SCRIPTS_DIR` — путь к установленному
   `tfc-scripts`. Подробнее — INSTALL.md.

## Как раньше (подмодуль tools/ в tfc-plans)

Репозиторий по-прежнему подключён к сайту tfc-plans как папка `tools/` (git submodule): сборка, проверка и выпуск —
по [docs/addons.md](https://github.com/Jason1258t/tfc-plans/blob/main/docs/addons.md) оттуда. История до выделения
в отдельный репозиторий сохранена. `release.sh`, рендер иконок через `render-icons.sh` и проверки MCP
(`resources_check`, `addon_check`) работают в обеих композициях.

Jars целевых модов не коммитятся: каждая версия на сервере пака, текущая — по `sha256` из `addon.json`.
