# Frontier — визуальная основа фактории

Подготовительный этап #398: зарегистрированы `factoria_frame`, `factoria_roof`, `factoria_core`, `market_stall` и предмет `market_planner`; добавлены модели, повороты, `formed`, русские и английские названия, дропы и тег топора.

Оригинальные текстуры и NPC-концепты — в `art/generated/`, игровые скины гостя, снабженца и скупщика — в `assets/frontier/textures/entity/`. Источники референсов и обработка описаны в `art/prompts.md`.

В этом этапе нет BE/GUI, валидатора схемы, разметки площади, рецептов, пресетов Easy NPC и экономики: это следующие пункты #398.

Проверка: `./gradlew build`, MCP `resources_check`, `model_render` для всех состояний и поворотов; сцена полного клиента `frontier-assets` через `addon_stand`.
