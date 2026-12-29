# Дом и заселение · первый выпуск

## Исходный срез

Рабочее дерево `/Users/ivan/vscodeProjects/Frontier-home18`, ветка `feat/frontier-home18`. Общая база `74405e753ca7a76955dc6d02429d2776b158de03` входит в `test/frontier-wave18-integration` на `f1b9b93b`. Подзадачи в соседних деревьях с суффиксами plan, build и live. Без публикации и изменений в деревьях других координаторов.

Из frontier-mod с `export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home" PATH="$HOME/.gradle/local-tools/jdk21/Contents/Home/bin:$PATH"` прошла `./gradlew --offline --max-workers=1 compileDevtestJava`. MCP через `cd ~/vscodeProjects/tfc-taskmanager` и `node scripts/mcp-call.mjs tfc-pack-read class_info '{"class":"net.dries007.tfc.common.blocks.TFCBlocks"}'` показал TFC 4.2.9. При старте в stand_jobs 31 ожидающее задание. Повторять чужие цепочки не требуется.

Книга уже показывает навес, принимает подпись и вызывает оплаченного строителя. WarehouseAgreement и WarehouseWalk не выполняют кладку. Уже существуют территориальная бронь, найм и переселение через SettlementService, реальная касса и аванс MunicipalAdvance, распорядок жителя и приёмка двора. Предыдущий D4, задание 20261228-214431-baf1, сохранил двор, две продажи, ставку 64 и 8 сундуков. Это другой JAR. Не было сквозного пути для дома, первый сундук казны, регистрация койки и наём строителя требовали команд.

Следующий шаг — связать эти службы через книгу и проверить цепочку на отдельном мире. Новый запрос получит собственное имя. В основной ветке LandBook.Action уже заканчивается HARVEST_STOP.
