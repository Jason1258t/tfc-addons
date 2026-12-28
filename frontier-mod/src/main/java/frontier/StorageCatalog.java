package frontier;

import java.util.HashMap;
import java.util.Map;

/** Closed list for the pack snapshot. Nothing is recognized by a namespace, a tag or a name fragment. */
enum StorageCatalog {
    CHEST("Сундук", "Одиночный", "Предметы", "Без охлаждения", Stage.STOCK,
            "Для кухни владелец ставит обычный одиночный сундук у повара и закрепляет его за собой."),
    TRAP("Сундук-ловушка", "Одиночный", "Предметы", "Без охлаждения", Stage.STOCK,
            "Открытие даёт сигнал. Для прилавка поставьте обычный сундук."),
    CASK("Бочка", "Одиночная", "Предметы", "Без охлаждения", Stage.STOCK,
            "Подходит для вещей. Для жидкостей используйте бочку TFC или резервуар."),
    PERSONAL("Эндер-сундук", "Личный доступ", "Предметы игрока", "Без охлаждения", Stage.TRANSIT,
            "У каждого свой запас. Доступ к блоку не передаёт соседям личные вещи."),
    SHULKER("Шалкеровый ящик", "Переносной", "Предметы", "Без охлаждения", Stage.TRANSIT,
            "Перевозите вместе с содержимым. После выгрузки сверьте место и владельца."),
    CABINET("Шкаф", "Одиночный", "Предметы", "Без охлаждения", Stage.STOCK,
            "Подходит для кухонной утвари. Условия хранения продуктов проверяйте отдельно."),
    LINK("Связь со складом Create", "Узел сети", "Предметы", "Зависит от хранилищ", Stage.NETWORK,
            "Проверьте связь с упаковщиком и сетью. Запас учитывайте на подключённом складе."),
    BOX("Ящик", "Одиночный", "Предметы", "Без охлаждения", Stage.STOCK,
            "Складывайте сюда материалы. Содержимое и доступ проверяйте отдельно."),
    CRATE("Ящик TFC", "Одиночный", "Однотипные предметы", "Без охлаждения", Stage.STOCK,
            "Для партии одного вида. Проверьте размер предметов и совместимость стопок."),
    SHELF("Обычная полка", "Одиночная", "Предметы", "Без охлаждения", Stage.STOCK,
            "Для хранения еды в погребе выберите продуктовую полку Firmalife."),
    BARREL("Бочка TFC", "Одиночная", "Жидкость и ингредиенты", "Без охлаждения", Stage.STOCK,
            "Перед запечатыванием проверьте рецепт. Содержимое может перерабатываться."),
    VESSEL("Большой сосуд TFC", "Одиночный", "Продукты и предметы", "Запечатывание и климат погреба", Stage.STOCK,
            "Запечатайте после проверки погреба. Срок продукта зависит от условий при закрытии."),
    FOOD("Продуктовая полка", "Одиночная", "Продукты", "Зависит от температуры погреба", Stage.CELLAR,
            "Проверьте климат и срок своей закладки при осмотре полки в погребе."),
    JARS("Шкафчик для банок", "Одиночный", "Банки, кувшины, свечи", "Без охлаждения", Stage.SHOP,
            "Храните заготовки в подходящей таре. Срок проверяйте на самом продукте."),
    WINE("Винная полка", "Одиночная", "Винные бутылки", "Эффект погреба не подтверждён", Stage.SHOP,
            "Отведите место для вина. Для других продуктов используйте продуктовую полку."),
    KEG("Большая бочка Firmalife", "Основа большой бочки", "Жидкость и ингредиенты", "Без охлаждения", Stage.SHOP,
            "Проверьте сборку и рецепт. Учитывайте всю бочку один раз."),
    KEG_PART("Часть большой бочки", "Секция большой бочки", "Жидкость и ингредиенты", "Без охлаждения", Stage.SHOP,
            "Найдите основание бочки. У секций общий запас."),
    DRAWER("Ящик Functional Storage", "Отдельный ящик", "Предметы", "Без охлаждения", Stage.SHOP,
            "Можно связать с контроллером. Проверяйте привязку перед учётом запасов."),
    FLUID_DRAWER("Ящик для жидкостей", "Отдельный ящик", "Жидкости", "Без охлаждения", Stage.SHOP,
            "Можно связать с контроллером. Разделяйте жидкости по отсекам."),
    COMPACT("Уплотняющий ящик", "Отдельный ящик", "Предметы", "Без охлаждения", Stage.SHOP,
            "Сверьте преобразования. Разные формы одного материала могут расходовать общий запас."),
    ARMORY("Оружейный шкаф", "Одиночный", "Снаряжение", "Без охлаждения", Stage.SHOP,
            "Для подходящих предметов с размером стопки один. Проверьте совместимость."),
    ENDER("Эндер-ящик", "Общий канал", "Предметы", "Без охлаждения", Stage.NETWORK,
            "Другие ящики на той же частоте могут использовать тот же запас."),
    CONTROLLER("Контроллер хранилища", "Сетевой контроллер", "Предметы и жидкости", "Зависит от подключённых ящиков", Stage.NETWORK,
            "Учитывайте подключённые ящики один раз. Проверьте их привязку и права отдельно."),
    EXTENSION("Расширение контроллера", "Порт сети", "Предметы и жидкости", "Зависит от подключённых ящиков", Stage.NETWORK,
            "Найдите связанный контроллер. Порт даёт ещё один путь к тем же запасам."),
    VAULT("Хранилище Create", "Составное хранилище", "Предметы", "Без охлаждения", Stage.DEPOT,
            "Проверьте границы сборки. Объединённые секции учитывайте один раз."),
    SHIPPING("Грузовой контейнер", "Составное хранилище", "Предметы", "Без охлаждения", Stage.DEPOT,
            "Сверьте состав секций перед погрузкой. Вся сборка может иметь общий запас."),
    SILO("Силос", "Составное хранилище", "Предметы", "Без охлаждения", Stage.DEPOT,
            "Проверьте целостность силоса. Считайте всю собранную ёмкость один раз."),
    TANK("Резервуар", "Составное хранилище", "Жидкость", "Без охлаждения", Stage.DEPOT,
            "Проверьте сборку и точки подключения. Не складывайте объёмы одного бака по числу портов."),
    IRON("Железный бак", "Составной бак", "Жидкость", "Без охлаждения", Stage.DEPOT,
            "Полная секция на 14 000 mB. Проверьте соединения секций перед учётом общего объёма."),
    HALF("Железный бак · плита", "Составной бак", "Жидкость", "Без охлаждения", Stage.DEPOT,
            "Плоская секция на 7 000 mB. Проверьте соединения с соседними секциями."),
    QUARTER("Железный бак · четверть", "Составной бак", "Жидкость", "Без охлаждения", Stage.DEPOT,
            "Узкая секция на 3 500 mB. Проверьте соединения с соседними секциями."),
    BEVEL("Железный бак · скос", "Составной бак", "Жидкость", "Без охлаждения", Stage.DEPOT,
            "Скошенная секция на 7 000 mB. Проверьте соединения с соседними секциями."),
    DRUM("Промышленная бочка", "Одиночная", "Жидкость", "Без охлаждения", Stage.SHOP,
            "Убедитесь, что материал бочки подходит для этой жидкости."),
    ITEM_PORT("Переносной интерфейс", "Стыковочный узел", "Предметы", "Зависит от груза", Stage.TRANSIT,
            "Для передачи груза с подвижной конструкции. Учитывайте запасы на самой конструкции."),
    FLUID_PORT("Жидкостный интерфейс", "Стыковочный узел", "Жидкости", "Зависит от груза", Stage.TRANSIT,
            "Для передачи жидкости с подвижной конструкции. Проверьте стыковку и бак."),
    TICKER("Терминал заказов Create", "Узел сети", "Заказы на предметы", "Зависит от хранилищ", Stage.NETWORK,
            "Сверьте сеть и адрес выдачи. Остатки учитывайте на подключённых складах."),
    TAP("Кран", "Точка выдачи", "Жидкость", "Без охлаждения", Stage.SHOP,
            "Проверьте подключённую ёмкость. Запас учитывайте в ней."),
    BAG("Установленный рюкзак", "Переносной", "Личные вещи", "Модуль и питание не проверены", Stage.TRANSIT,
            "Модуль охлаждения TFCSBU работает в своих ячейках. Проверьте его установку и питание в рюкзаке."),
    ICEBOX("Холодильник Cold Sweat", "Одиночный", "Бурдюки", "Нужен запас холода", Stage.COLD,
            "Охлаждает воду в бурдюках. Продление срока еды TFC не подтверждено."),
    COOLER("Холодильник Destroy", "Охладитель процесса", "Жидкий хладагент", "Требуется хладагент", Stage.COLD,
            "Для охлаждения при переработке. Хранение продуктов здесь не подтверждено."),
    GAS("Газовый резервуар", "Составное хранилище", "Промышленный газ", "Без охлаждения", Stage.GAS,
            "Учитывайте всю сборку один раз. Проверьте допустимый газ и рабочее давление."),
    GAS_CORE("Контроллер газового резервуара", "Узел сборки", "Промышленный газ", "Без охлаждения", Stage.GAS,
            "Проверьте сборку резервуара вокруг контроллера. Отдельного запаса у узла нет."),
    CYLINDER("Газовый баллон", "Одиночный", "Промышленный газ", "Без охлаждения", Stage.GAS,
            "Перед заправкой проверьте тип газа и допустимое давление.");

    private enum Stage {
        STOCK("I · личный запас"), CELLAR("II · погреб"), SHOP("II · мастерская"),
        DEPOT("III · общий склад"), NETWORK("III · сеть складов"), TRANSIT("III · перевозка"),
        COLD("III · охлаждение"), GAS("III · промышленные газы");

        final String text;
        Stage(String text) { this.text=text; }
    }

    final String title, kind, resource, cooling, stage, hint;

    StorageCatalog(String title,String kind,String resource,String cooling,Stage stage,String hint) {
        this.title=title;
        this.kind=kind;
        this.resource=resource;
        this.cooling=cooling;
        this.stage=stage.text;
        this.hint=hint;
    }

    private static final String WOOD="acacia ash aspen birch blackwood chestnut douglas_fir hickory kapok mangrove maple oak palm pine rosewood sequoia spruce sycamore white_cedar willow";
    private static final String AFC="araucaria baobab beech cypress eucalyptus fig ginkgo hevea ipe ironwood mahoe mahogany teak tualang";
    private static final String NETHER="crimson warped";
    private static final String DYES="black blue brown cyan gray green light_blue light_gray lime magenta orange pink purple red white yellow";
    private static final String DRAWERS="acacia birch cherry crimson dark_oak framed jungle mangrove oak spruce warped";
    private static final String KITCHEN="acacia bamboo birch cherry crimson dark_oak jungle mangrove oak spruce warped";
    private static final String METALS="steel stainless_steel blue_steel";
    private static final String SIZES="compact medium large";
    private static final String PACK="copper diamond gold iron netherite";
    private static final String TFC_PACK="bismuth_bronze black_bronze black_steel bronze steel wrought_iron";

    private static final Map<String,StorageCatalog> IDS=ids();

    static StorageCatalog find(String id) { return IDS.get(id); }

    private static Map<String,StorageCatalog> ids() {
        var ids=new HashMap<String,StorageCatalog>();
        add(ids,CHEST,"minecraft:chest");
        add(ids,TRAP,"minecraft:trapped_chest");
        add(ids,CASK,"minecraft:barrel");
        add(ids,PERSONAL,"minecraft:ender_chest");
        add(ids,SHULKER,"minecraft:shulker_box");
        variants(ids,SHULKER,"minecraft:%s_shulker_box",DYES);
        variants(ids,CABINET,"farmersdelight:%s_cabinet",KITCHEN);

        add(ids,VESSEL,"tfc:ceramic/large_vessel");
        variants(ids,VESSEL,"tfc:ceramic/large_vessel/%s",DYES);
        variants(ids,CHEST,"tfc:wood/chest/%s",WOOD);
        variants(ids,TRAP,"tfc:wood/trapped_chest/%s",WOOD);
        variants(ids,CRATE,"tfc:wood/crate/%s",WOOD);
        variants(ids,BARREL,"tfc:wood/barrel/%s",WOOD);
        variants(ids,SHELF,"tfc:wood/shelf/%s",WOOD);
        variants(ids,CHEST,"afc:wood/chest/%s",AFC);
        variants(ids,TRAP,"afc:wood/trapped_chest/%s",AFC);
        variants(ids,CRATE,"afc:wood/crate/%s",AFC);
        variants(ids,BARREL,"afc:wood/barrel/%s",AFC);
        variants(ids,SHELF,"afc:wood/shelf/%s",AFC);
        variants(ids,CHEST,"beneath:wood/chest/%s",NETHER);
        variants(ids,TRAP,"beneath:wood/trapped_chest/%s",NETHER);
        variants(ids,CRATE,"beneath:wood/crate/%s",NETHER);
        variants(ids,BARREL,"beneath:wood/barrel/%s",NETHER);
        variants(ids,SHELF,"beneath:wood/shelf/%s",NETHER);

        variants(ids,FOOD,"firmalife:wood/food_shelf/%s",WOOD);
        variants(ids,JARS,"firmalife:wood/jarbnet/%s",WOOD);
        variants(ids,WINE,"firmalife:wood/wine_shelf/%s",WOOD);
        variants(ids,KEG,"firmalife:wood/keg/%s",WOOD);
        variants(ids,KEG_PART,"firmalife:wood/keg_sub/%s",WOOD);
        variants(ids,FOOD,"afc:wood/food_shelf/%s",AFC);
        variants(ids,JARS,"afc:wood/jarbnet/%s",AFC);
        variants(ids,WINE,"afc:wood/wine_shelf/%s",AFC);
        variants(ids,KEG,"afc:wood/keg/%s",AFC);
        variants(ids,KEG_PART,"afc:wood/keg_sub/%s",AFC);

        variants(ids,DRAWER,"functionalstorage:%s_1",DRAWERS);
        variants(ids,DRAWER,"functionalstorage:%s_2",DRAWERS);
        variants(ids,DRAWER,"functionalstorage:%s_4",DRAWERS);
        add(ids,FLUID_DRAWER,"functionalstorage:fluid_1","functionalstorage:fluid_2","functionalstorage:fluid_4");
        add(ids,FLUID_DRAWER,"functionalstorage:framed_fluid_1","functionalstorage:framed_fluid_2","functionalstorage:framed_fluid_4");
        add(ids,COMPACT,"functionalstorage:compacting_drawer","functionalstorage:compacting_framed_drawer");
        add(ids,COMPACT,"functionalstorage:simple_compacting_drawer","functionalstorage:framed_simple_compacting_drawer");
        add(ids,CONTROLLER,"functionalstorage:storage_controller","functionalstorage:framed_storage_controller");
        add(ids,EXTENSION,"functionalstorage:controller_extension","functionalstorage:framed_controller_extension");
        add(ids,ARMORY,"functionalstorage:armory_cabinet");
        add(ids,ENDER,"functionalstorage:ender_drawer");

        add(ids,VAULT,"create:item_vault");
        add(ids,TANK,"create:fluid_tank","immersiveengineering:tank");
        add(ids,SILO,"create_connected:item_silo","immersiveengineering:silo");
        add(ids,SHIPPING,"dndecor:colored_storage_container");
        variants(ids,SHIPPING,"createdeco:%s_shipping_container",DYES);
        add(ids,ITEM_PORT,"create:portable_storage_interface");
        add(ids,FLUID_PORT,"create:portable_fluid_interface");
        add(ids,LINK,"create:stock_link");
        add(ids,TICKER,"create:stock_ticker");
        add(ids,BOX,"immersiveengineering:crate","immersiveengineering:reinforced_crate");
        add(ids,DRUM,"immersiveengineering:wooden_barrel","immersiveengineering:metal_barrel");
        add(ids,IRON,"better_fluids:iron_tank");
        add(ids,HALF,"better_fluids:iron_tank_plate");
        add(ids,QUARTER,"better_fluids:iron_tank_quarter");
        add(ids,BEVEL,"better_fluids:iron_tank_bevel");
        add(ids,TAP,"better_fluids:fluid_tap");

        add(ids,ICEBOX,"cold_sweat:icebox");
        add(ids,COOLER,"destroy:cooler");
        add(ids,BAG,"sophisticatedbackpacks:backpack");
        variants(ids,BAG,"sophisticatedbackpacks:%s_backpack",PACK);
        variants(ids,BAG,"tfcsbu:%s_backpack",TFC_PACK);
        variants(ids,CYLINDER,"destroy_extras:gas_cylinder_%s",METALS);
        variants(ids,GAS_CORE,"destroy_extras:gas_tank_controller_%s",SIZES);
        variants(ids,GAS,"destroy_extras:gas_tank_compact_%s",METALS);
        variants(ids,GAS,"destroy_extras:gas_tank_medium_%s",METALS);
        variants(ids,GAS,"destroy_extras:gas_tank_large_%s",METALS);
        return Map.copyOf(ids);
    }

    private static void variants(Map<String,StorageCatalog> ids,StorageCatalog type,String pattern,String names) {
        for (String name:names.split(" ")) add(ids,type,pattern.formatted(name));
    }

    private static void add(Map<String,StorageCatalog> ids,StorageCatalog type,String... names) {
        for (String name:names)
            if (ids.putIfAbsent(name,type)!=null) throw new IllegalStateException("Duplicate storage id "+name);
    }
}
