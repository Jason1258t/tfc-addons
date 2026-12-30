# Frontier · ресурсы первого релиза

> Исторический срез до согласования. [Три пилота приняты, добавлен резервный скин повара и сверены восемь профессий](P1.md).

Срез `1a7f759211fa`. Источник ID — [Frontier.java](../../src/main/java/frontier/Frontier.java). Каждый из девяти блоков имеет BlockItem. Для каждого проверены отдельная модель предмета, ключи RU/EN и ссылки состояний. Таблица перечисляет модели после раскрытия вариантов. В последнем столбце указаны локальные PNG, внешние пространства имён и унаследованные материалы.

| ID и название | Варианты JSON | Модели блока | Текстуры |
|---|---:|---|---|
| `factoria_core` · Ядро фактории | 8 | `factoria_core`, `factoria_core_formed` | `factoria_core_front`, `factoria_core_front_formed`, `factoria_core_side`, `factoria_core_side_formed`, `factoria_core_top`, `tfc:…` |
| `factoria_frame` · Каркас фактории | 4 | `factoria_frame`, `factoria_frame_foot`, `factoria_frame_formed`, `factoria_frame_post` | `factoria_frame_foot`, `factoria_frame_formed`, `factoria_frame_post`, `factoria_frame_side`, `tfc:…` |
| `factoria_roof` · Навес фактории | 19 | `factoria_roof`, `factoria_roof_corner`, `factoria_roof_corner_snow`, `factoria_roof_edge`, `factoria_roof_edge_snow`, `factoria_roof_formed`, `factoria_roof_formed_snow` | `factoria_roof`, `factoria_roof_beam`, `factoria_roof_eave`, `factoria_roof_folds`, `factoria_roof_formed`, `factoria_roof_hip`, `factoria_roof_lining`, `factoria_roof_slope`, `factoria_roof_top`, `minecraft:…` |
| `irrigation_pipe` · Поливная труба | 2 | `irrigation_pipe` | `minecraft:…`, `utility_bolt`, `utility_copper`, `utility_oak`, `utility_strap` |
| `irrigation_valve` · Полевой вентиль | 4 | `irrigation_valve` | `minecraft:…`, `utility_bolt`, `utility_copper`, `utility_oak`, `utility_patina`, `utility_strap` |
| `mailbox` · Почтовый ящик | 4 | `mailbox` | `factoria_frame_side`, `minecraft:…`, `utility_bolt`, `utility_copper`, `utility_oak`, `utility_seal`, `utility_strap` |
| `market_planner` · Планировщик рынка | — | item/generated | `market_planner` |
| `market_stall` · Торговая лавка | 8 | `market_stall` | `market_stall_awning`, `market_stall_counter`, `tfc:…` |
| `milk_vat` · Кран молочного накопителя | 4 | `milk_vat` | `milk_vat_section`, `milk_vat_tap`, `minecraft:…` |
| `milk_vat_section` · Алюминиевая секция молочного накопителя | 1 | `milk_vat_section` | `milk_vat_section` |

## Easy NPC

Четыре пресета одного внешнего типа. Для каждого проверены поле Texture в SNBT и упакованный PNG 64×64.

- `guest_job_seeker.npc.snbt` → `textures/entity/guest_job_seeker.png`
- `guest_traveler.npc.snbt` → `textures/entity/guest_traveler.png`
- `trader_broker.npc.snbt` → `textures/entity/trader_broker.png`
- `trader_supplier.npc.snbt` → `textures/entity/trader_supplier.png`

Восемь профессий [roles.json](../../src/main/resources/data/frontier/settlement/roles.json) — животновод, сыровар, ремесленник, винокур, строитель, повар, кладовщик, курьер.

## Резерв без регистрации или привязки

**models/item** · `building_blueprint`, `construction_table`, `courier_route`, `job_board`, `market_stall_broker`, `market_stall_supplier`, `payroll_chest`, `room_key`, `schematic_order`, `stock_ledger`, `warehouse_rack`

**models/block** · `construction_table`, `job_board`, `market_stall_broker`, `market_stall_supplier`, `payroll_chest`, `stock_ledger`, `warehouse_rack`

**textures/entity** · `guest_pilgrim`, `guest_wanderer`, `trader_broker_caravan`, `trader_contractor`, `trader_schematic`, `trader_supplier_caravan`, `worker_animal_keeper`, `worker_artisan`, `worker_builder`, `worker_cheesemaker`, `worker_courier`, `worker_distiller`, `worker_farmer`, `worker_stockkeeper`
