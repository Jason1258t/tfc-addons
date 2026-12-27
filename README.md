# Аддоны «TFC Studio»

Свои моды для сборки TerraFirmaCraft RealWorld (Minecraft 1.21.1, NeoForge): электрика для Electro Energetics,
дизель, нагрев в IE, инструменты шахтёра и строителя, пиротопливо и фиксы сервера. Каждый аддон — своя папка
(`<имя>-mod/`) с проектом Gradle, карточкой сайта `addon.json`, иконками и скриптом выпуска.
[Destroy Bridge и Destroy Extras](destroy-extras-mod/MIGRATION.md) собираются вместе из `destroy-extras-mod/`.
У каждого остаются своя карточка, версия и JAR.

Скачать готовые jar и почитать про каждый аддон — на сайте: https://tfc-plans-fd2c.web.app/addons. Программа `tfc`
ставит их сама (`tfc pull addons`).

## Самостоятельный репозиторий

Репозиторий живёт отдельно от сайта [tfc-plans](https://github.com/Jason1258t/tfc-plans): не нужен суперпроект и
папка `tools/`. Сайт и инструменты подключают не исходники модов, а **каталог карточек и иконок** из GitHub Release
(`catalog-YYYY.MM.DD`: `addons-catalog.tar.gz` со `addon.json` и `icons/`, `catalog.json` со ссылками и sha256
проверенных jar, `SHA256SUMS`). Текущие версии jar лежат на сервере сборки и сайте.

Быстрый старт для самостоятельного клона:

1. Склонируйте репозиторий:
   ```
   git clone https://github.com/Jason1258t/tfc-addons.git
   cd tfc-addons
   ```
2. Выставьте Java 21 (на macOS JDK лежит в `Contents/Home`):
   ```
   export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home"   # Linux: .../jdk21
   export PATH="$JAVA_HOME/bin:$PATH"
   ```
3. В папке аддона скопируйте jar целевых модов и соберите:
   ```
   MODS=~/.cache/tfc-plans/pack/mods ./libs.sh && ./gradlew build --console=plain
   ```
   (`MODS` — папка с jar целевых модов; по умолчанию `$HOME/.cache/tfc-plans/pack/mods`, также читаются
   `TFC_MODS_DIR` и `TFC_PACK_CACHE`. Jar берутся из кеша снимка пака; кандидаты — из кеша MCP или снимка.)
4. Рендер иконок сайта установленной командой `tfc`:
   ```
   TFC_SCRIPTS_DIR=/путь/к/tfc-scripts bash ./render-icons.sh <папка аддона> <id…> --out <папка>
   ```
   `render-icons.sh` запускает `TFC_CLI` (абсолютный путь к `tfc.mjs`) или `tfc` из PATH; для `render` установленной
   программы нужен `TFC_SCRIPTS_DIR` — клон [tfc-scripts](https://github.com/Jason1258t/tfc-scripts) с
   зависимостями (`npm ci`). Подробнее — INSTALL.md; переход со старой композиции — MIGRATION.md.

## Инструменты для моделей и текстур

Для EE Extras, Small Diesel и Aero Extra команда `python3 art-common trial` собирает по одному блоку во временной
папке и сравнивает PNG и JSON с рабочим деревом побайтово. Команда `python3 art-common check` проверяет ссылки и UV
в существующих ресурсах. [Интерфейс, сравнительные листы и границы ответственности](art-common/README.md).

## Выпуск каталога для сайта

```
node scripts/catalog-release.mjs --tag catalog-YYYY.MM.DD --out dist
gh release create catalog-YYYY.MM.DD dist/addons-catalog.tar.gz dist/SHA256SUMS --title "Каталог аддонов …"
```

Скрипт берёт все `*/addon.json` и `icons/`, сверяет jar по `sha256` карточки с сервером сборки (или сайтом),
кладёт в `catalog.json` только проверенные ссылки и считает `SHA256SUMS`. Исходники модов в каталог не попадают.

Jar целевых модов не коммитятся: каждая версия на сервере пака, текущая — по `sha256` из `addon.json`.
