# Destroy Extras и Destroy Bridge

## Обновление мира

Комплект из этого проекта — **destroy-bridge-0.2.1.jar** и **destroy-extras-0.13.2.jar**.
До выпуска карточки сайта указывают на ранее опубликованные файлы. Сборка из PR сама по себе не обновляет пак.

1. Остановите сервер, закройте клиенты. Сохраните копию мира со всеми измерениями и папкой `data/`. Скопируйте также конфигурацию, наборы данных и прежний набор модов.
2. Уберите из `mods/` все предыдущие копии обоих аддонов, включая переименованные. Поставьте по одному JAR каждого modId на сервер и все клиенты. Файлы `*-devtest.jar` устанавливать нельзя. Остальные моды оставьте прежними. В частности, удаление Firmalife из мира с нержавеющими баками меняет набор зарегистрированных блоков.
3. Откройте копию мира. В списке модов должны быть обе версии без дубликатов, в журнале не должно быть пропавших записей реестра. Проверьте собранный электролизёр, мембрану и объёмы в баках до подачи питания. После включения незавершённая партия должна продолжиться.
4. При ошибке загрузки остановите сервер. Для отката верните одновременно резервную копию мира и прежний набор модов на сервер и клиенты. Понижение версии уже пересохранённого мира не проверялось.

Не переименовывайте `destroy_bridge:process_power` и не удаляйте `world/data/simulated_devices.dat`. EE 1.1.2 записывает
в `DevicesSavedData.save` позицию, строковый `ID` из `device.type.id()` и `Data`, включая `Active` нагрузки.
`ElectrolyzerLogic.State` по-прежнему хранит `Input`, `Mixture`, `CathodeGas`, `AnodeGas`, `Catholyte`,
`Membrane`, `Progress`, `Batches`, `Recipe`. ID типа рецепта `destroy_extras:electrolysis`, путь
`destroy_extras:electrolysis/salt_water`, компоненты Destroy и формат NBT не менялись. Перезапись мира не требуется.

## Почему два JAR

В снимке только Extras ссылается на классы Bridge. В Extras 0.11.1 поле `PROCESS_POWER` читают электролизёр,
металлургический процессор и газозаправочная станция. В 0.13.1 к ним добавился жидкостный интерфейс.
У Bridge нет игровых блоков и рецептов. Его единственная регистрация в `CEERegistries.SIMULATED_DEVICE_TYPE` идёт из
`DestroyBridge` через `BridgeDevices.register`. Одна запись типа обслуживает много экземпляров в мире.

Extras 0.11.1 и 0.13.1 требуют отдельный modId `destroy_bridge` в диапазоне `[0.2.0,0.3.0)`.
Один JAR с двумя modId дал бы конфликт при установке вместе со старым Bridge. Два файла сохраняют раздельное
обновление, загрузку старых Extras и адреса каталога. Пакеты `tfc.destroy.bridge.*`, сигнатуры API 0.2.0 и диапазон зависимости сохранены.
Метод `HydrochloricAcidAdapter.isPureAcidGas` из исходников отсутствует в опубликованном Bridge 0.2.0.
Extras использует совместимый `absorb`, а проверку газа выполняет `EtchingChemistry`.

- В обоих описаниях NeoForge указаны Minecraft 1.21.1, NeoForge 21.1.251+, Create 6.0.10, Destroy 0.4.6-eligibbs,
  Petrolpark 1.5.11, TFC 4.2.9 и Electro Energetics 1.1.2. Для последних пяти указан порядок AFTER.
  Extras также загружается после обязательных Bridge и Immersive Engineering 12.4.2-194.
- EE Extras и IE Extras подключаются при наличии, JEI и EMI только на клиенте. Для компиляции нужны их API из снимка.
  Рецепты платы L1, нержавеющего баллона и переработки боксита проверяют соответственно `ee_extras`, `firmalife` и
  `tfc_ie_addon` через `neoforge:conditions`. Без EE Extras обычные рецепты травления из datapack обходятся без классов PCB.
- Incinerator 1.0.2 владеет своим блоком и выходом гари. Pyrofuel 1.0.1 регистрирует топливо для Create и Create Diesel Generators, требует также TFC и IE. Ни один из них не использует API Bridge. Их проекты и выпуски остаются независимыми.

## Сборка и проверка

Запускайте из `destroy-extras-mod/` на JDK 21. Нужен снимок модов в `$HOME/.cache/tfc-plans/pack/mods` или `MODS`.

```bash
./libs.sh
./gradlew clean build devtestJar
./test-migration.sh
PROFILE=bare RUN_DIR=run-bare ./test-server.sh 'destroytest environment' \
  'destroyextratest environment' 'destroyextratest dependencies' \
  'destroyextratest build' 'destroyextratest power 300' 'sleep 13' \
  'destroyextratest report' 'destroyextratest assert normal'
```

- `src/bridge` даёт `build/bridge/destroy-bridge-0.2.1.jar`. `src/main` компилируется против его классов и даёт
  `build/libs/destroy-extras-0.13.2.jar`. Задача `verifyPair` в `check` проверяет границы архивов, версии, modId, порядок и наличие рецепта.
- На сервере из исходников загружаются только `src/devtest` и `src/bridgeDevtest`. `test-server.sh` кладёт выбранные игровые JAR
  в отдельную папку `mods`. `devtestJar` по-прежнему упаковывает только тесты Extras для внешнего стенда.
  Не запускайте одновременно `destroytest build` и `destroyextratest build` в одном мире, их координаты пересекаются.
- `test-migration.sh` начинает с Bridge 0.2.0 и Extras 0.11.1 из снимка. Для другой пары передайте пути к оригинальным JAR с именами из каталога, например
  `BRIDGE_JAR=/.../destroy-bridge-0.2.0.jar OLD_JAR=/.../destroy-extras-0.13.1.jar ./test-migration.sh`.
  Сценарий останавливает машину посреди партии, сохраняет мир и перезапускает его с обоими новыми JAR.
  В `run-migration.*/before/` остаются исходные SHA-256, журнал, ответы и данные EE. В родительской папке лежат результаты после обновления.
  Проверяются точный прогресс, компоненты смеси, износ, баланс, ID рецепта, тип нагрузки и выходы после возобновления.
- `bare` исключает EE Extras, IE Extras, Firmalife, TFC-IE Crossover, JEI и EMI. `minimal` добавляет EE Extras и Firmalife,
  `thermal` также включает IE Extras, Wooden Cog и TFC-IE Crossover. Порты по умолчанию 25606 и 25607, переопределяются через `RCON_PORT` и `SERVER_PORT`.

## Выпуск

По умолчанию `./libs.sh` берёт единственный `ee-extras-*.jar` из снимка. При совместном выпуске с EE Extras
задайте `export EE_EXTRAS_JAR="/путь/к/кандидату/ee-extras-<версия>.jar"` в той же оболочке до проверок
и запуска `./release.sh`. Укажите абсолютный путь к игровому JAR, сверьте его SHA-256 в `libs/manifest.txt`
с кандидатом. Соседний проект EE Extras автоматически не собирается.

Одна команда `./release.sh` готовит обе сборки в каталогах соответствующих карточек. `mod_version` рядом с каждой
карточкой нужен инструменту `addon_check`. Папка `destroy-bridge-mod/` больше не запускает отдельный Gradle.
После загрузки обоих файлов и проверки версий обновите обе карточки, включая имена JAR, SHA-256 и требования.
Уберите устаревшие пометки про прототип и Extras 0.5.0 у Bridge, отметьте необязательность EE Extras у Extras.
Сохраните оба ID и обе истории версий. Выпустите один каталог, обновите его pin и снимок в tfc-plans, проверьте
обе записи через `addon_check`. Не публикуйте карточки с хешами недоступных файлов.
