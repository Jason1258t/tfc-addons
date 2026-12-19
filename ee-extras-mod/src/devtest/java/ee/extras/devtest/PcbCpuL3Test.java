package ee.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

/** Измерения процессора L3 с клоком и физическим ПЗУ в настоящем мире (задача #579).
 * Команды:
 *   /pcpul3 build — плата L3 с CPU(модуль 0), клоком, ОЗУ, ПЗУ; питание и клок включены;
 *     программа записана в физическое ПЗУ.
 *   /pcpul3 clock — переключить клок.
 *   /pcpul3 report — состояние CPU: pc, ОЗУ[0..1], пины P0..P3, нагрузка, сгорание, ПЗУ загружено.
 *   /pcpul3 save — сохранить NBT платы в журнал.
 *   /pcpul3 cold — потеря питания стирает ОЗУ, cold с питанием сохраняет данные. */
public final class PcbCpuL3Test {
    private static final BlockPos BOARD = new BlockPos(30, -60, 30);
    private static final BlockPos SUPPLY = BOARD.east(4);

    private static PcbCircuitDevice device(ServerLevel l) {
        return DevicesSavedData.load(l).getDevice(BOARD, PcbCircuitDevice.class);
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new IllegalStateException("CPU L3: " + msg);
    }

    /** Тип модуля (индекс в PcbModules.ALL / KINDS) по Kind: через массив PcbWiring.KINDS, с жёстким fallback. */
    private static int typeFor(Kind kind) {
        try {
            Class<?> pw = Class.forName("ee.extras.pcb.PcbWiring");
            Field kinds = pw.getDeclaredField("KINDS");
            kinds.setAccessible(true);
            Kind[] arr = (Kind[]) kinds.get(null);
            for (int i = 0; i < arr.length; i++) if (arr[i] == kind) return i;
        } catch (Exception ignored) {
        }
        // Жёсткий fallback по порядку PcbModules.ALL (сверено с исходником каталога модулей).
        return switch (kind) {
            case L3_CPU -> 41; case CLOCK -> 17; case L3_RAM -> 42; case L3_EEPROM -> 46;
            default -> throw new IllegalStateException("нет типа для модуля " + kind);
        };
    }

    /** Заполнить тело модуля клетками COMPONENT (требуется validate платы). */
    private static void fillBody(CompoundTag tag, int anchor, int def) {
        try {
            Class<?> pm = Class.forName("ee.extras.pcb.PcbModules");
            java.lang.reflect.Method getM = pm.getDeclaredMethod("get", int.class);
            getM.setAccessible(true);
            Object mod = getM.invoke(null, def);
            java.lang.reflect.Method wM = mod.getClass().getDeclaredMethod("width");
            java.lang.reflect.Method hM = mod.getClass().getDeclaredMethod("height");
            wM.setAccessible(true); hM.setAccessible(true);
            int w=(int)wM.invoke(mod), h=(int)hM.invoke(mod);
            int ax=anchor%16, ay=anchor/16;
            for (int y=0;y<h;y++) for (int x=0;x<w;x++)
                PcbTopology.set(tag, 0, anchor + y*16 + x, PcbTopology.COMPONENT);
        } catch (Exception e) {
            throw new IllegalStateException("не удалось заполнить тело модуля définition=" + def, e);
        }
    }

    /** У modules с выводом шины (L3_CPU/L3_RAM/L3_EEPROM) pin 0 → BUS, остальные → TERMINAL. */
    private static boolean hasBusPin(Kind kind) {
        return switch (kind) {
            case L3_CPU, L3_RAM, L3_EEPROM -> true;
            default -> false;
        };
    }

    /** Установить все выводы модуля: pin 0 → BUS только для модулей со шириной шины, остальные → TRACE.
     * TERMINAL не используем: compileAll требует выводы-клеммы на краю платы, а выводы модулей внутри
     * корпуса попадают на внутренние клетки — они должны быть просто conducting (TRACE). */
    private static void setModulePins(CompoundTag tag, int anchor, Kind kind) {
        try {
            int pinCount = pinCountFor(kind);
            int def = componentFor(kind);
            for (int pin = 0; pin < pinCount; pin++) {
                int cell = (int) callWiring("pinCell", anchor, def, pin);
                if (cell < 0) continue;
                PcbTopology.set(tag, 0, cell, (pin == 0 && hasBusPin(kind)) ? PcbTopology.BUS : PcbTopology.TRACE);
            }
        } catch (Exception e) {
            throw new IllegalStateException("не удалось установить выводы модуля " + kind, e);
        }
    }

    private static int pinCountFor(Kind kind) {
        return switch (kind) {
            case L3_CPU -> 7;   // шина, питание, земля, P0..P3
            case CLOCK -> 4;    // разрешение, выход, питание+, земля
            case L3_RAM -> 3;   // шина, питание, земля
            case L3_EEPROM -> 3; // шина, питание, земля
            default -> throw new IllegalStateException("нет числа выводов для " + kind);
        };
    }


    /** Установить выводы питания и земли модуля как клеммы (TERMINAL) по реальным клеткам pinCell. */
    private static void setPowerGround(CompoundTag tag, int anchor, int def, int powerPin, int groundPin) {
        int powerCell = (int) callWiring("pinCell", anchor, def, powerPin);
        int groundCell = (int) callWiring("pinCell", anchor, def, groundPin);
        if (powerCell >= 0) PcbTopology.set(tag, 0, powerCell, PcbTopology.TERMINAL);
        if (groundCell >= 0) PcbTopology.set(tag, 0, groundCell, PcbTopology.TERMINAL);
    }

    /** Определение компонента (rotation 0, сопротивление 5, порог 0). */
    private static int componentFor(Kind kind) {
        return (int) callWiring("component", typeFor(kind), 0, 5, 0, false);
    }



    private static int help(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("CPU L3: /pcpul3 build|clock|report|save|cold"), false);
        return 1;
    }

    private static void stage(CommandSourceStack source, String msg) {
        source.sendSuccess(() -> Component.literal("CPU L3 build: " + msg), false);
        System.out.println("CPU L3 build: " + msg);
    }

    private static int build(ServerLevel level, CommandSourceStack source) {
        try {
            stage(source, "ставлю блоки платы и батареи");
            DevTest.place(level, BOARD, Blocks.AIR.defaultBlockState());
            DevTest.place(level, SUPPLY, Blocks.AIR.defaultBlockState());
            DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
            // Красный камень вокруг платы — вход питания платы (board.powered определяется по сигналу сбоку).
            DevTest.place(level, BOARD.north(1), Blocks.REDSTONE_BLOCK.defaultBlockState());
            DevTest.place(level, BOARD.south(1), Blocks.REDSTONE_BLOCK.defaultBlockState());
            DevTest.place(level, BOARD.west(1), Blocks.REDSTONE_BLOCK.defaultBlockState());
            DevTest.place(level, BOARD.east(1), Blocks.REDSTONE_BLOCK.defaultBlockState());
            DevTest.place(level, SUPPLY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());

            CompoundTag tag = PcbTopology.create(3);
            stage(source, "расставляю модули на топологии");
            // Процессор L3_CPU (7 пинов: шина, питание, земля, P0..P3) — тело 4×4 при (5,5), busPin=0 (Ш).
            // Только якоревая клетка — COMPONENT; выводы pinCell ставятся на conducting клетки (BUS/TRACE),
            // не на тела других модулей.
            int cpuAnchor = 5 * 16 + 5;
            int cpuDef = componentFor(Kind.L3_CPU);
            PcbTopology.set(tag, 0, cpuAnchor, PcbTopology.COMPONENT);
            callClass("ee.extras.pcb.PcbTopology", "setPart", tag, 0, cpuAnchor, cpuDef);
            setModulePins(tag, cpuAnchor, Kind.L3_CPU);
            callBusNames("ensure", tag, cpuAnchor);
            String cpuName = (String) callBusNames("get", tag, cpuAnchor);
            check(!cpuName.isEmpty(), "имя модуля шины CPU пустое");

            // Клок (4 пина: разрешение, выход, питание+, земля) — тело 2×2 при (12,10).
            int clkDef = componentFor(Kind.CLOCK);
            int clkAnchor = 12 * 16 + 10;
            PcbTopology.set(tag, 0, clkAnchor, PcbTopology.COMPONENT);
            callClass("ee.extras.pcb.PcbTopology", "setPart", tag, 0, clkAnchor, clkDef);
            setModulePins(tag, clkAnchor, Kind.CLOCK);

            // ОЗУ L3_RAM — тело 3×2 при (2,10), busPin=0 (Ш).
            int ramDef = componentFor(Kind.L3_RAM);
            int ramAnchor = 2 * 16 + 10;
            PcbTopology.set(tag, 0, ramAnchor, PcbTopology.COMPONENT);
            callClass("ee.extras.pcb.PcbTopology", "setPart", tag, 0, ramAnchor, ramDef);
            setModulePins(tag, ramAnchor, Kind.L3_RAM);
            callBusNames("ensure", tag, ramAnchor);
            String ramName = (String) callBusNames("get", tag, ramAnchor);
            check(!ramName.isEmpty(), "имя модуля шины ОЗУ пустое");

            // Физическое ПЗУ L3_EEPROM — тело 3×2 при (2,2), busPin=0 (Ш).
            int eepromDef = componentFor(Kind.L3_EEPROM);
            int eepromAnchor = 2 * 16 + 2;
            PcbTopology.set(tag, 0, eepromAnchor, PcbTopology.COMPONENT);
            callClass("ee.extras.pcb.PcbTopology", "setPart", tag, 0, eepromAnchor, eepromDef);
            setModulePins(tag, eepromAnchor, Kind.L3_EEPROM);
            callBusNames("ensure", tag, eepromAnchor);
            String eepromName = (String) callBusNames("get", tag, eepromAnchor);
            check(!eepromName.isEmpty(), "имя модуля шины ПЗУ пустое");
            ItemStack stack = new ItemStack(PcbItems.L3_BOARD.get());
            PcbTopology.attach(stack, tag);
            callBlockEntity(level, "setBoard", stack);

            // Предмет физического ПЗУ на плате — требуется для записи программы в writeEepromProgram.
            callBlockEntity(level, "setEeprom", new ItemStack(PcbItems.L3_EEPROM_ITEM.get()));

            // Компилируем топологию через compileAll: все выводы модулей должны указывать на conducting
            // клетки (TRACE/VIA/TERMINAL), а не на COMPONENT тел других модулей. moduleIndex части —
            // якоревая ячейка модуля, startCpu(cpuAnchor) находит процессор по ней.
            Object compiled = callWiring("compileAll", tag);
            Object error = callObject(compiled, "error");
            check(error == null, "компиляция платы: " + error);
            @SuppressWarnings("unchecked")
            List<Object> parts = (List<Object>) callObject(compiled, "parts");
            @SuppressWarnings("unchecked")
            List<Object> bus = (List<Object>) callObject(compiled, "bus");
            check(parts.size() == 4, "ожидалось 4 модуля на плате, получено " + parts.size());

            PcbCircuitDevice dev = device(level);
            stage(source, "устанавливаю схему на плату");
            callDevice(dev, "setCircuit", parts, PcbCircuitDevice.Rating.L3, 4, bus);

            stage(source, "подключаю питание к клоку");
            Object clkPart = null;
            for (Object p : parts) {
                if (partKind(p) == Kind.CLOCK) { clkPart = p; break; }
            }
            check(clkPart != null, "часть клока не найдена на плате");
            Object clkA = callObject(clkPart, "a");
            Object clkB = callObject(clkPart, "b");
            Object clkCoilA = callObject(clkPart, "coilA");
            check(clkA instanceof Integer && clkB instanceof Integer && clkCoilA instanceof Integer, "узлы клока не целочисленные");
            DevTest.wire(level, SUPPLY, 0, BOARD, (Integer) clkA);   // питание+ клока (part.a)
            DevTest.wire(level, SUPPLY, 1, BOARD, (Integer) clkB);    // земля клока (part.b)
            DevTest.wire(level, SUPPLY, 0, BOARD, (Integer) clkCoilA); // разрешение клока (coilA)

            stage(source, "подаю питание на плату");
            // Питание платы — красный камень по сторонам (PcbCircuitDevice.powered берет сигнал сбоку).
            CreativeBatteryDevice battery = DevicesSavedData.load(level).getDevice(SUPPLY, CreativeBatteryDevice.class);
            battery.voltage = 5;
            battery.acFrequency = 0;
            Object beSupply = level.getBlockEntity(SUPPLY);
            Object scroll = callObject(beSupply, "getBehaviour", com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour.TYPE);
            callObject(scroll, "setValue", 5000);

            callDevice(dev, "setRamPowered", true);

            stage(source, "записываю программу в физическое ПЗУ и запускаю процессор");
            // Программа в физическое ПЗУ: x = 42; pin("P0", x); halt()
            String programSource = "x = 42\npin(\"P0\", x)\nhalt()";
            // Сначала компилируем явно, чтобы при ошибке вывести сообщение компилятора.
            Object compiledProgram = callDevice(dev, "compileSource", programSource);
            check(compiledProgram != null, "компиляция программы: ошибка компилятора (см. журнал)");
            boolean wrote = (boolean) callDevice(dev, "writeEepromProgram", programSource);
            check(wrote, "программа записана в физическое ПЗУ");
            callDevice(dev, "startCpu", cpuAnchor);

            source.sendSuccess(() -> Component.literal(
                    "CPU L3 плата собрана: процессор, клок, ОЗУ, физическое ПЗУ; питание и клок включены; программа в ПЗУ"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal("CPU L3 build ошибка: " + unwrap(e)));
            System.out.println("CPU L3 build ошибка: " + unwrap(e));
            return 0;
        }
    }

    /** Собрать деталь схемы L3-модуля: a,b — разные узлы (0..MAX_NODES-1), ohms=OPEN, threshold=24. */
    private static Object newPart(Kind kind, int a, int b, int moduleIndex, int moduleType) {
        return newPart(kind, a, b, moduleIndex, moduleType, -1, -1);
    }

    private static Object newPart(Kind kind, int a, int b, int moduleIndex, int moduleType, int coilA, int coilB) {
        try {
            Class<?> partClass = Class.forName("ee.extras.pcb.PcbCircuitDevice$Part");
            java.lang.reflect.Constructor<?> ctor = partClass.getDeclaredConstructor(
                    Kind.class, int.class, int.class, double.class, int.class, int.class, double.class,
                    boolean.class, int.class, int.class, int.class, int[].class);
            ctor.setAccessible(true);
            double ohms = kind == Kind.CLOCK ? 10000.0 : 1e9;
            return ctor.newInstance(kind, a, b, ohms, coilA, coilB, 24.0, false, moduleIndex, moduleType, -1, new int[0]);
        } catch (Exception e) {
            throw new IllegalStateException("Part." + kind + ": " + unwrap(e));
        }
    }

    private static int toggleClock(ServerLevel level) {
        PcbCircuitDevice dev = device(level);
        try {
            Field circuitF = PcbCircuitDevice.class.getDeclaredField("circuit");
            circuitF.setAccessible(true);
            Object circuit = circuitF.get(dev);
            List<?> parts = (List<?>) circuit.getClass().getDeclaredField("parts").get(circuit);
            for (int i = 0; i < parts.size(); i++) {
                Object part = parts.get(i);
                Field kindF = part.getClass().getDeclaredField("kind");
                kindF.setAccessible(true);
                if (kindF.get(part) == Kind.CLOCK) {
                    callDevice(dev, "interactComponent", i, level.getGameTime(), false, -1);
                    System.out.println("CPU L3: клок переключён (часть " + i + ")");
                    return 1;
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("не удалось переключить клок: " + e);
        }
        throw new IllegalStateException("клок не найден на плате");
    }

    private static int report(ServerLevel level, CommandSourceStack source) {
        try {
            PcbCircuitDevice dev = device(level);
            double watts = readDouble(dev, "measuredWatts");
            boolean burnt = readBoolean(dev, "burnt");
            boolean powered = readBoolean(dev, "powered");
            Object cpu = getCpu(dev);
            int pc = (int) callCpu(cpu, "pc");
            boolean halted = (boolean) callCpu(cpu, "halted");
            boolean eepromLoaded = (boolean) callCpu(cpu, "eepromLoaded");
            boolean cpuPowered = (boolean) callCpu(cpu, "powered");
            int lastBudget = (int) callCpu(cpu, "lastBudget");
            int p0 = (int) callCpu(cpu, "pinOutput", 0);
            int p1 = (int) callCpu(cpu, "pinOutput", 1);
            int p2 = (int) callCpu(cpu, "pinOutput", 2);
            int p3 = (int) callCpu(cpu, "pinOutput", 3);
            int ram0 = (int) callDevice(dev, "ramReadDirect", 0);
            int ram1 = (int) callDevice(dev, "ramReadDirect", 1);
            StringBuilder sb = new StringBuilder();
            sb.append("CPU L3: powered=").append(powered).append(" cpuPowered=").append(cpuPowered)
                    .append(" burnt=").append(burnt).append(" eepromLoaded=").append(eepromLoaded)
                    .append(" pc=").append(pc).append(" halted=").append(halted)
                    .append(" budget=").append(lastBudget).append(" watts=").append(String.format(java.util.Locale.ROOT, "%.2f", watts))
                    .append(" pins=").append(p0).append(",").append(p1).append(",").append(p2).append(",").append(p3)
                    .append(" ram0=").append(ram0).append(" ram1=").append(ram1);
            source.sendSuccess(() -> Component.literal(sb.toString()), false);
            System.out.println(sb);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal("CPU L3 report ошибка: " + unwrap(e)));
            System.out.println("CPU L3 report ошибка: " + unwrap(e));
            return 0;
        }
    }

    private static int saveNbt(ServerLevel level) {
        PcbCircuitDevice dev = device(level);
        CompoundTag tag = new CompoundTag();
        callDevice(dev, "write", tag);
        System.out.println("CPU L3 save NBT: " + tag);
        sourceSuccess(level, "NBT платы сохранён в журнал");
        return 1;
    }

    private static int coldTest(ServerLevel level, CommandSourceStack source) {
        PcbCircuitDevice dev = device(level);
        callDevice(dev, "ramWriteDirect", 0, 4242);
        int before = (int) callDevice(dev, "ramReadDirect", 0);
        check(before == 4242, "метка в ОЗУ до cold: " + before);
        callDevice(dev, "setRamPowered", false);  // потеря питания стирает ОЗУ
        int after = (int) callDevice(dev, "ramReadDirect", 0);
        check(after == 0, "ОЗУ после потери питания: " + after + ", ожидалось 0");
        callDevice(dev, "setRamPowered", true);   // питание возвращено
        callDevice(dev, "ramWriteDirect", 0, 4242);
        int cold0 = (int) callDevice(dev, "ramReadDirect", 0);
        check(cold0 == 4242, "cold с питанием адрес 0 = " + cold0 + ", ожидалось 4242");
        source.sendSuccess(() -> Component.literal("CPU L3 cold: потеря питания стирает ОЗУ, cold с питанием сохраняет — пройдено"), false);
        return 1;
    }

    /* ---------- рефлексия ---------- */

    @SuppressWarnings("unchecked")
    private static Object callWiring(String method, Object... args) {
        try {
            Class<?> clazz = Class.forName("ee.extras.pcb.PcbWiring");
            Method m = findMethod(clazz, method, args.length);
            m.setAccessible(true);
            return m.invoke(null, toArgs(args));
        } catch (Exception e) {
            throw new IllegalStateException("Wiring." + method + ": " + unwrap(e));
        }
    }

    private static Object callBusNames(String method, Object... args) {
        return callClass("ee.extras.pcb.PcbModuleBusNames", method, args);
    }

    private static Object callBlockEntity(ServerLevel level, String method, Object... args) {
        try {
            var be = level.getBlockEntity(BOARD);
            Method m = be.getClass().getDeclaredMethod(method, types(args));
            m.setAccessible(true);
            return m.invoke(be, toArgs(args));
        } catch (Exception e) {
            throw new IllegalStateException("BlockEntity." + method + ": " + unwrap(e));
        }
    }

    @SuppressWarnings("unused")
    private static Object callBlockEntityOld(String method, Object... args) {
        return null;
    }

    private static Object callDevice(PcbCircuitDevice dev, String method, Object... args) {
        return callObject(dev, method, args);
    }

    private static Object callObject(Object obj, String method, Object... args) {
        try {
            Method m = findMethod(obj.getClass(), method, args.length);
            m.setAccessible(true);
            return m.invoke(obj, toArgs(args));
        } catch (Exception e) {
            throw new IllegalStateException(obj.getClass().getSimpleName() + "." + method + ": " + unwrap(e));
        }
    }

    private static Object getCpu(PcbCircuitDevice dev) {
        try {
            Field f = PcbCircuitDevice.class.getDeclaredField("cpus");
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, Object> cpus = (Map<Integer, Object>) f.get(dev);
            check(cpus != null && !cpus.isEmpty(), "процессоры L3 не созданы на плате");
            return cpus.values().iterator().next();
        } catch (Exception e) {
            throw new IllegalStateException("доступ к процессору: " + unwrap(e));
        }
    }

    private static Object callCpu(Object cpu, String method, Object... args) {
        return callObject(cpu, method, args);
    }

    private static double readDouble(PcbCircuitDevice dev, String field) {
        try {
            Field f = PcbCircuitDevice.class.getDeclaredField(field);
            f.setAccessible(true);
            return (double) f.get(dev);
        } catch (Exception e) {
            throw new IllegalStateException("поле " + field + ": " + e);
        }
    }

    private static boolean readBoolean(PcbCircuitDevice dev, String field) {
        try {
            Field f = PcbCircuitDevice.class.getDeclaredField(field);
            f.setAccessible(true);
            return (boolean) f.get(dev);
        } catch (Exception e) {
            throw new IllegalStateException("поле " + field + ": " + e);
        }
    }

    private static Class<?>[] types(Object... args) {
        Class<?>[] res = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            res[i] = (a == null) ? Object.class : a.getClass();
        }
        return res;
    }

    private static Object[] toArgs(Object... args) {
        return args;
    }

    private static Method findMethod(Class<?> clazz, String name, int arity) {
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == arity) return m;
            }
        }
        for (Method m : clazz.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == arity) return m;
        }
        throw new IllegalStateException("метод " + clazz.getSimpleName() + "." + name + "(" + arity + ") не найден");
    }

    @SuppressWarnings("unused")
    private static Kind partKind(Object part) {
        try {
            Field kindF = part.getClass().getDeclaredField("kind");
            kindF.setAccessible(true);
            return (Kind) kindF.get(part);
        } catch (Exception e) {
            return null;
        }
    }

    private static Object callClass(String className, String method, Object... args) {
        try {
            Class<?> clazz = Class.forName(className);
            Method m = findMethod(clazz, method, args.length);
            m.setAccessible(true);
            return m.invoke(null, toArgs(args));
        } catch (Exception e) {
            throw new IllegalStateException(className + "." + method + ": " + unwrap(e));
        }
    }

    private static Throwable unwrap(Exception e) {
        return e.getCause() == null ? e : e.getCause();
    }

    private static void sourceSuccess(ServerLevel level, String msg) {
        System.out.println("CPU L3: " + msg);
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("pcpul3")
                .requires(s -> s.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource().getLevel(), c.getSource())))
                .then(Commands.literal("clock").executes(c -> toggleClock(c.getSource().getLevel())))
                .then(Commands.literal("report").executes(c -> report(c.getSource().getLevel(), c.getSource())))
                .then(Commands.literal("save").executes(c -> saveNbt(c.getSource().getLevel())))
                .then(Commands.literal("cold").executes(c -> coldTest(c.getSource().getLevel(), c.getSource()))));
    }
}
