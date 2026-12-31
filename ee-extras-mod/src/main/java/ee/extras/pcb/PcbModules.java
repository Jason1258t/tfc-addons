package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;

/** Общий каталог: редактор, монтаж и модели используют одно описание модуля. */
final class PcbModules {
    enum PinType {
        CONTACT("К", 0xFFE8CD94), ANALOG("А", 0xFF87D3C5), LOGIC("Л", 0xFFB0B6F5), POWER("П", 0xFFE9A175), GROUND("З", 0xFFABC4AC), BUS("Ш", 0xFFD3A8DE);
        final String symbol;
        final int color;
        PinType(String symbol, int color) { this.symbol = symbol; this.color = color; }
    }
    record Module(Kind kind, String name, String model, int width, int height, int level, int sections) {
        Module(Kind kind, String name, String model, int width, int height, int level) { this(kind, name, model, width, height, level, 1); }
        int pins() {
            if (kind == Kind.L3_CPU) return 7; // Шина, питание, земля, P0..P3
            if (kind.busModule()) return 3;
            if (kind == Kind.CREATE_INTERFACE) return 5; // Шина, Аналог, Логика, Питание, Земля
            return kind == Kind.SEVEN_SEGMENT ? 8 : kind == Kind.CONNECTOR_8 ? 9 : kind.sensor() ? 3 : PcbLogic.chip(kind) ? PcbLogic.pins(kind) : kind == Kind.CLOCK || kind == Kind.STEP_UP_TRANSFORMER || kind == Kind.BRIDGE_RECTIFIER || kind == Kind.VOLTAGE_REGULATOR ? 4 : sections > 1 ? 2 * sections : kind == Kind.RELAY || kind == Kind.LATCHING_RELAY || kind == Kind.COMPARATOR || kind == Kind.OPTOCOUPLER ? 5 : kind.potentiometer() || kind == Kind.SWITCH || kind == Kind.THREE_POSITION_SWITCH || kind == Kind.TRANSISTOR || kind == Kind.MECHANICAL_TIMER ? 3 : kind.controlled() ? 4 : 2;
        }
        /** Индекс вывода шины L3 (Ш), или -1, если модуль к шине не подключается. */
        int busPin() {
            if (kind == Kind.CREATE_INTERFACE) return 0;
            return kind.busModule() ? 0 : -1;
        }
        String pinName(int pin) {
            if (kind == Kind.L3_CPU) return switch (pin) {
                case 0 -> "Шина L3 (адрес/данные)";
                case 1 -> "Питание + (3–6 В)";
                case 2 -> "Земля";
                default -> "Вывод P" + (pin - 3) + " (0–6 В)";
            };
            if (kind.busModule()) return switch (pin) {
                case 0 -> "Шина L3 (адрес/данные)";
                case 1 -> "Питание +";
                default -> "Земля";
            };
            if (kind == Kind.CREATE_INTERFACE) return switch (pin) {
                case 0 -> "Шина L3 (адрес/данные)";
                case 1 -> "Аналоговый вход (В)";
                case 2 -> "Логический вход";
                case 3 -> "Питание + (3–6 В DC)";
                default -> "Земля";
            };
            if (kind == Kind.SEVEN_SEGMENT) return pin==7 ? "Общий катод −" : "Сегмент "+(char)('a'+pin)+" +";
            if (kind == Kind.BUZZER) return pin==0 ? "+ (3–6 В DC)" : "−";
            if (kind == Kind.CONNECTOR_8) return pin == 8 ? "Общий провод (до 80 мА)" : "Линия " + (pin+1) + " (0–6 В, до 10 мА)";
            if(kind == Kind.OPTOCOUPLER) return switch(pin) {case 0 -> "Вход + (2–10 мА)";case 1 -> "Вход − (отдельная земля)";case 2 -> "Питание выхода + (3–6 В DC)";case 3 -> "Земля выхода";default -> "Выход (до 5 мА)";};
            if(kind.sensor()) return pin==0 ? "Выход 0,5–4,5 В при 5 В" : pin==1 ? "Питание + (3–6 В DC)" : "Земля";
            if (kind == Kind.VOLTAGE_REGULATOR) return switch(pin) {case 0 -> "Вход + (8–12 В DC)";case 1 -> "Вход −";case 2 -> "Выход + (5 В, до 15 мА)";default -> "Выход − (общая земля)";};
            if (kind == Kind.BRIDGE_RECTIFIER) return switch (pin) { case 0 -> "~A"; case 1 -> "~B"; case 2 -> "+"; default -> "−"; };
            if (kind == Kind.STEP_UP_TRANSFORMER) return switch (pin) { case 0 -> "Вход ~ A (до 48 В)"; case 1 -> "Вход ~ B"; case 2 -> "Выход ВВ ~ A"; default -> "Выход ВВ ~ B"; };
            if (kind.supply()) return pin == 0 ? "Выход ~ A" : "Выход ~ B";
            if (PcbLogic.chip(kind)) return PcbLogic.pinName(kind,pin);
            if (sections > 1) return "Секция " + (pin / 2 + 1) + (pin % 2 == 0 ? " +" : " −");
            if (kind == Kind.COMPARATOR) return switch (pin) { case 0 -> "Вход"; case 1 -> "Порог"; case 2 -> "Выход"; case 3 -> "Питание + (3–6 В)"; default -> "Земля"; };
            if (kind == Kind.THREE_POSITION_SWITCH) return switch (pin) { case 0 -> "Общий"; case 1 -> "Левый I"; default -> "Правый II"; };
            if (kind == Kind.MECHANICAL_TIMER) return switch (pin) { case 0 -> "A / возврат взвода"; case 1 -> "B"; default -> "Взвод"; };
            if (kind == Kind.SWITCH) return switch (pin) { case 0 -> "Общий"; case 1 -> "НО"; default -> "НЗ"; };
            if (kind == Kind.TRANSISTOR) return switch (pin) { case 0 -> "Коллектор"; case 1 -> "Эмиттер"; default -> "База"; };
            if (kind.potentiometer()) return switch (pin) { case 0 -> "Верх"; case 1 -> "Низ"; default -> "Движок"; };
            if (kind == Kind.CLOCK) return switch (pin) { case 0 -> "Разрешение"; case 1 -> "Выход"; case 2 -> "Питание + (3–6 В)"; default -> "Земля"; };
            if (kind == Kind.LATCHING_RELAY) return switch (pin) { case 0 -> "Общий"; case 1 -> "НО"; case 2 -> "SET"; case 3 -> "Обмотки −"; default -> "RESET"; };
            if (kind == Kind.RELAY) return switch (pin) { case 0 -> "Общий"; case 1 -> "НО"; case 2 -> "Обмотка +"; case 3 -> "Обмотка −"; default -> "НЗ"; };
            if (kind.controlled()) return switch (pin) { case 0 -> "Контакт A"; case 1 -> "Контакт B"; case 2 -> "Управление +"; default -> "Управление −"; };
            if (kind.led() || kind == Kind.DIODE) return pin == 0 ? "Анод +" : "Катод −";
            return pin == 0 ? "A" : "B";
        }
        PinType pinType(int pin) {
            if (kind == Kind.L3_CPU) return switch (pin) {
                case 0 -> PinType.BUS;
                case 1 -> PinType.POWER;
                case 2 -> PinType.GROUND;
                default -> PinType.LOGIC;
            };
            if (kind.busModule()) return switch (pin) {
                case 0 -> PinType.BUS;
                case 1 -> PinType.POWER;
                default -> PinType.GROUND;
            };
            if (kind == Kind.CREATE_INTERFACE) return switch (pin) {
                case 0 -> PinType.BUS;
                case 1 -> PinType.ANALOG;
                case 2 -> PinType.LOGIC;
                case 3 -> PinType.POWER;
                default -> PinType.GROUND;
            };
            if (kind == Kind.SEVEN_SEGMENT) return pin==7 ? PinType.GROUND : PinType.LOGIC;
            if (kind == Kind.CONNECTOR_8) return pin == 8 ? PinType.GROUND : PinType.CONTACT;
            if(kind == Kind.OPTOCOUPLER) return pin<2 ? PinType.CONTACT : pin==2 ? PinType.POWER : pin==3 ? PinType.GROUND : PinType.LOGIC;
            if(kind.sensor()) return pin==0 ? PinType.ANALOG : pin==1 ? PinType.POWER : PinType.GROUND;
            if (kind == Kind.VOLTAGE_REGULATOR) return pin == 1 || pin == 3 ? PinType.GROUND : PinType.POWER;
            if (kind == Kind.BRIDGE_RECTIFIER) return pin == 3 ? PinType.GROUND : PinType.POWER;
            if (kind.supply() || kind == Kind.STEP_UP_TRANSFORMER) return PinType.POWER;
            if (PcbLogic.chip(kind)) return pin == pins()-2 ? PinType.POWER : pin == pins()-1 ? PinType.GROUND : PinType.LOGIC;
            if (kind == Kind.COMPARATOR) return pin < 2 ? PinType.ANALOG : pin == 2 ? PinType.LOGIC : pin == 3 ? PinType.POWER : PinType.GROUND;
            if (kind == Kind.TRANSISTOR && pin == 2) return PinType.LOGIC;
            if (kind.potentiometer() || kind == Kind.VOLTMETER) return PinType.ANALOG;
            if (kind == Kind.CLOCK) return pin < 2 ? PinType.LOGIC : pin == 2 ? PinType.POWER : PinType.GROUND;
            return PinType.CONTACT;
        }
        String pinLabel(int pin) { return pinType(pin).symbol + " " + pinName(pin); }
        String section() {
            return switch (kind) {
                case L3_CPU, L3_RAM, L3_EEPROM, L3_NVRAM -> "Вычисления";
                case L3_KEYBOARD, L3_TIMER, L3_BUTTON, L3_KNOB -> "Управление";
                case L3_DISPLAY -> "Индикация";
                case BUTTON, SWITCH, THREE_POSITION_SWITCH, REDSTONE_IN, POTENTIOMETER, ROTARY_KNOB -> "Управление";
                case CREATE_INTERFACE, SEVEN_SEGMENT, BUZZER, LAMP, LED, LED_PANEL, LED_STRIP, REDSTONE_OUT, VOLTMETER, AMMETER -> "Индикация";
                case RESISTOR, RHEOSTAT, CAPACITOR, FUSE -> "Пассивные";
                case ONBOARD_TRANSFORMER, STEP_UP_TRANSFORMER, BRIDGE_RECTIFIER, VOLTAGE_REGULATOR -> "Питание";
                case MECHANICAL_TIMER, CLOCK -> "Время";
                case TEMPERATURE_SENSOR, LIGHT_SENSOR, ROTATION_SENSOR,
                     L3_TEMPERATURE_SENSOR, L3_LIGHT_SENSOR, L3_ROTATION_SENSOR, L3_EXTERNAL_LABEL -> "Датчики";
                case COMPARATOR, D_FLIP_FLOP, COUNTER, REGISTER, DECODER, LOGIC_GATES -> "Логика";
                default -> "Коммутация";
            };
        }
        boolean matches(String query) {
            StringBuilder text = new StringBuilder(name).append(' ').append(section()).append(' ')
                    .append(width).append('×').append(height).append(' ').append(width).append('x').append(height);
            if (kind == Kind.STEP_UP_TRANSFORMER) text.append(" высоковольтный вв переменный AC");
            if (kind.supply()) text.append(" бп блок питания вход 300 кабель переменный");
            for (int pin = 0; pin < pins(); pin++) text.append(' ').append(pinLabel(pin));
            String haystack = text.toString().toLowerCase(java.util.Locale.ROOT);
            for (String word : query.toLowerCase(java.util.Locale.ROOT).trim().split("\\s+"))
                if (!haystack.contains(word)) return false;
            return true;
        }
        boolean resistanceSetting() {
            return switch (kind) { case RESISTOR, RELAY, LATCHING_RELAY, LAMP, LED, LED_PANEL, LED_STRIP, SEVEN_SEGMENT, CAPACITOR, RHEOSTAT, POTENTIOMETER, ROTARY_KNOB, MECHANICAL_TIMER, CLOCK -> true; default -> false; };
        }
        boolean thresholdSetting() {
            return switch (kind) { case ONBOARD_TRANSFORMER, RELAY, LATCHING_RELAY, LAMP, LED, LED_PANEL, LED_STRIP, FUSE, VOLTMETER, AMMETER, TRANSISTOR, REDSTONE_OUT -> true; default -> false; };
        }
        boolean timed() { return kind == Kind.MECHANICAL_TIMER || kind == Kind.CLOCK; }
        boolean adjustable() { return kind == Kind.RHEOSTAT || kind.potentiometer() || kind == Kind.THREE_POSITION_SWITCH || kind == Kind.L3_KNOB; }
        boolean input() { return kind == Kind.CREATE_INTERFACE || kind == Kind.OPTOCOUPLER || kind.sensor() || kind.supply() || kind == Kind.STEP_UP_TRANSFORMER || kind == Kind.VOLTAGE_REGULATOR || kind == Kind.BUTTON || kind == Kind.L3_BUTTON || kind == Kind.L3_KEYBOARD || kind == Kind.L3_KNOB || kind == Kind.SWITCH || adjustable() || timed(); }
    }

    static final Module[] ALL = {
            new Module(Kind.RESISTOR, "Резистор", "resistor", 1, 1, 1),
            new Module(Kind.RELAY, "Реле", "relay", 2, 2, 1),
            new Module(Kind.BUTTON, "Кнопка", "button", 2, 2, 1),
            new Module(Kind.SWITCH, "Переключатель", "switch", 2, 3, 1),
            new Module(Kind.LAMP, "Лампа", "light_bulb", 2, 2, 1),
            new Module(Kind.REDSTONE_IN, "Редстоун-вход", "redstone_relay", 1, 1, 1),
            new Module(Kind.REDSTONE_OUT, "Редстоун-выход", "redstone_relay", 1, 1, 1),
            new Module(Kind.CAPACITOR, "Конденсатор", "capacitor", 1, 1, 2),
            new Module(Kind.DIODE, "Диод", "diode", 1, 1, 2),
            new Module(Kind.FUSE, "Предохранитель", "fuse", 1, 1, 1),
            new Module(Kind.VOLTMETER, "Вольтметр", "voltage_gauge", 1, 1, 2),
            new Module(Kind.AMMETER, "Амперметр", "current_gauge", 1, 1, 2),
            new Module(Kind.TRANSISTOR, "Транзистор", "bjt_npn", 1, 1, 2),
            new Module(Kind.LED, "Светодиод", "led", 1, 1, 1),
            new Module(Kind.RHEOSTAT, "Реостат", "rheostat", 2, 4, 1),
            new Module(Kind.POTENTIOMETER, "Ползунок", "potentiometer", 2, 5, 1),
            new Module(Kind.MECHANICAL_TIMER, "Механический таймер", "mechanical_timer", 3, 3, 1),
            new Module(Kind.CLOCK, "Клок", "clock", 2, 2, 2),
            new Module(Kind.LED_PANEL, "Световая панель", "led_panel", 2, 2, 1),
            new Module(Kind.LED_STRIP, "Световая полоса", "led_strip", 2, 5, 1, 5),
            new Module(Kind.LATCHING_RELAY, "Реле SET/RESET", "latching_relay", 2, 3, 1),
            new Module(Kind.THREE_POSITION_SWITCH, "Переключатель на 3 положения", "selector", 2, 3, 1),
            new Module(Kind.COMPARATOR, "Компаратор", "comparator", 2, 2, 2),
            new Module(Kind.D_FLIP_FLOP, "D-триггер", "flip_flop", 2, 2, 2),
            new Module(Kind.COUNTER, "Счётчик 4 бита", "counter", 2, 3, 2),
            new Module(Kind.REGISTER, "Регистр 4 бита", "register", 3, 2, 2),
            new Module(Kind.DECODER, "Дешифратор 2→4", "decoder", 2, 3, 2),
            new Module(Kind.ONBOARD_TRANSFORMER, "Бортовой трансформатор", "onboard_transformer", 3, 3, 1),
            new Module(Kind.STEP_UP_TRANSFORMER, "Повышающий трансформатор ×10", "step_up_transformer", 3, 3, 1),
            new Module(Kind.BRIDGE_RECTIFIER, "Мостовой выпрямитель", "bridge_rectifier", 3, 3, 2),
            new Module(Kind.VOLTAGE_REGULATOR, "Стабилизатор 5 В", "voltage_regulator", 3, 3, 2),
            new Module(Kind.TEMPERATURE_SENSOR, "Термодатчик", "temperature_sensor", 2, 2, 2),
            new Module(Kind.LIGHT_SENSOR, "Датчик освещения", "light_sensor", 2, 2, 2),
            new Module(Kind.ROTATION_SENSOR, "Датчик вращения Create", "rotation_sensor", 2, 2, 2),
            new Module(Kind.OPTOCOUPLER, "Оптопара", "optocoupler", 3, 3, 2),
            new Module(Kind.CONNECTOR_8, "Разъём 8 линий + общий", "connector_8", 2, 9, 2),
            new Module(Kind.ROTARY_KNOB, "Поворотная ручка", "rotary_knob", 2, 2, 2),
            new Module(Kind.BUZZER, "Зуммер 3–6 В DC", "buzzer", 2, 2, 1),
            new Module(Kind.SEVEN_SEGMENT, "Индикатор 7 сегментов", "seven_segment", 2, 3, 2, 7),
            new Module(Kind.LOGIC_GATES, "Логическая сборка: 4 NAND", "logic_gates", 2, 3, 2),
            new Module(Kind.CREATE_INTERFACE, "Адаптер Create", "create_interface", 3, 2, 2),
            new Module(Kind.L3_CPU, "Процессор", "create_interface", 4, 4, 3),
            new Module(Kind.L3_RAM, "ОЗУ", "register", 3, 2, 3),
            new Module(Kind.L3_KEYBOARD, "Клавиатура", "selector", 4, 4, 3),
            new Module(Kind.L3_DISPLAY, "Дисплей", "led_panel", 4, 3, 3),
            new Module(Kind.L3_TIMER, "Таймер L3", "clock", 2, 3, 3),
            new Module(Kind.L3_EEPROM, "НЗ-память", "flip_flop", 3, 2, 3),
            new Module(Kind.L3_BUTTON, "Адресуемая кнопка L3", "l3_button", 2, 2, 3),
            new Module(Kind.L3_KNOB, "Адресуемый ползунок L3", "l3_knob", 2, 4, 3),
            new Module(Kind.L3_TEMPERATURE_SENSOR, "Адресуемый термодатчик L3", "l3_temperature_sensor", 2, 2, 3),
            new Module(Kind.L3_LIGHT_SENSOR, "Адресуемый датчик освещения L3", "l3_light_sensor", 2, 2, 3),
            new Module(Kind.L3_ROTATION_SENSOR, "Адресуемый датчик вращения L3", "l3_rotation_sensor", 2, 2, 3),
            new Module(Kind.L3_CC_PORT, "Порт CC: Tweaked", "cc_port", 3, 2, 3),
            new Module(Kind.L3_STRIP, "Адресуемая полоса L3", "l3_strip", 2, 5, 3, 5),
            new Module(Kind.L3_NVRAM, "NVRAM данных L3", "counter", 3, 2, 3),
            new Module(Kind.L3_EXTERNAL_LABEL, "Чтение игровой метки L3", "l3_external_label", 3, 2, 3),
    };

    private PcbModules() {}
    static Module get(int definition) { return ALL[PcbWiring.type(definition)]; }
}
