package ee.extras.devtest;

import tfc.stand.scene.Scene;

/**
 * Клиентская сцена редактора имён на шине L3: присвоение имени модулю, удаление имени,
 * отказ недопустимого имени (NAME_ERROR). Работает standalone (строит плату сама) и в
 * сохранённом мире цепочки (inWorld — плата уже есть, Szene не перестраивает её).
 */
final class PcbNamesEditorScene {
    static final boolean ON = Scene.requested("pcb-names-editor");

    private static net.minecraft.core.BlockPos board;
    private static net.minecraft.core.BlockPos editor;
    private static java.awt.Robot robot;

    private static java.awt.Robot robot() {
        try {
            if (robot == null) robot = new java.awt.Robot();
            return robot;
        } catch (java.awt.AWTException error) {
            throw new IllegalStateException("Оконный ввод недоступен", error);
        }
    }

    private static void key(int code) {
        var input = robot();
        input.keyPress(code);
        input.keyRelease(code);
    }

    private static void click(int x, int y) {
        var input = robot();
        var window = net.minecraft.client.Minecraft.getInstance().getWindow();
        input.mouseMove(window.getX() + (int) Math.round(x * window.getGuiScale()),
                window.getY() + (int) Math.round(y * window.getGuiScale()));
        input.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
        input.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
    }

    private static Object field(Object object, String name) {
        try {
            var f = object.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(object);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }

    static void start() {
        var scene = new Scene("pcb-names-editor").area(16, 10);
        scene.server("плата L3 и стол редактора", context -> {
            board = context.at(0, 1, 0);
            editor = board.south(3);
            if (!Scene.inWorld()) {
                buildL3(context.level(), board);
            }
            DevTest.place(context.level(), editor, ee.extras.pcb.PcbItems.EDITOR_BLOCK.get().defaultBlockState());
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            var design = ee.extras.pcb.PcbItems.PCB_DESIGN.toStack();
            ee.extras.pcb.PcbTopology.attach(design, ee.extras.pcb.PcbTopology.create(2));
            table.setItem(0, design);
            table.loadDesign();
            context.player().teleportTo(context.level(), editor.getX() + 0.5, editor.getY(), editor.getZ() + 0.5, 180, 20);
            table.open(context.player());
        });
        scene.ticks(20);
        scene.until("редактор открыт", 100, () -> net.minecraft.client.Minecraft.getInstance().screen instanceof ee.extras.pcb.PcbEditorScreen);
        scene.shot("editor-open");
        scene.client("выбрать модуль 1 (ячейка 5,5)", () -> {
            var screen = (ee.extras.pcb.PcbEditorScreen) net.minecraft.client.Minecraft.getInstance().screen;
            click(screen.cellScreenX(5), screen.cellScreenY(5));
        });
        scene.ticks(20);
        scene.shot("module-1-selected");
        scene.client("ввести имя mymodule", () -> {
            var screen = net.minecraft.client.Minecraft.getInstance().screen;
            var input = (net.minecraft.client.gui.components.EditBox) field(screen, "nameInput");
            input.setValue("mymodule");
            input.setFocused(true);
            screen.setFocused(input);
        });
        scene.client("применить имя (Enter)", () -> key(java.awt.event.KeyEvent.VK_ENTER));
        scene.ticks(20);
        scene.shot("name-assigned");
        scene.server("имя применено на плате", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            String name = table.topology().getCompound("ModuleBusNames").getString("85");
            scene.check("имя модуля на шине = mymodule", "mymodule".equals(name));
        });
        scene.client("очистить имя", () -> {
            var screen = net.minecraft.client.Minecraft.getInstance().screen;
            var input = (net.minecraft.client.gui.components.EditBox) field(screen, "nameInput");
            input.setValue("");
            input.setFocused(true);
            screen.setFocused(input);
        });
        scene.client("применить пустое (Enter)", () -> key(java.awt.event.KeyEvent.VK_ENTER));
        scene.ticks(20);
        scene.shot("name-removed");
        scene.server("имя удалено с платы", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            String name = table.topology().getCompound("ModuleBusNames").getString("85");
            scene.check("имя модуля пустое", name.isEmpty());
        });
        scene.client("ввести недопустимое 1module", () -> {
            var screen = net.minecraft.client.Minecraft.getInstance().screen;
            var input = (net.minecraft.client.gui.components.EditBox) field(screen, "nameInput");
            input.setValue("1module");
            input.setFocused(true);
            screen.setFocused(input);
        });
        scene.client("применить недопустимое (Enter)", () -> key(java.awt.event.KeyEvent.VK_ENTER));
        scene.ticks(20);
        scene.shot("name-error");
        scene.server("недопустимое имя не принято", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            String name = table.topology().getCompound("ModuleBusNames").getString("85");
            scene.check("имя осталось пустым (NAME_ERROR)", name.isEmpty());
        });
        scene.client("выбрать модуль 2 (ячейка 6,5)", () -> {
            var screen = (ee.extras.pcb.PcbEditorScreen) net.minecraft.client.Minecraft.getInstance().screen;
            click(screen.cellScreenX(6), screen.cellScreenY(5));
        });
        scene.ticks(20);
        scene.shot("module-2-selected");
        scene.shot("bus-duplicate");
        scene.start();
    }

    private static void buildL3(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        var supply = pos.east(4);
        DevTest.place(level, pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        DevTest.place(level, supply, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        DevTest.place(level, pos, ee.extras.pcb.PcbItems.CIRCUIT_BLOCK.get().defaultBlockState()
                .setValue(ee.extras.pcb.PcbCircuitBlock.CUSTOM, true));
        DevTest.place(level, supply, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        try {
            Class<?> wiring = Class.forName("ee.extras.pcb.PcbWiring");
            int l3KnobType = indexOfKind(ee.extras.pcb.PcbCircuitDevice.Kind.L3_KNOB);
            int definition = (Integer) call(wiring, null, "component", l3KnobType, 0, 5, 3, false);
            var tag = ee.extras.pcb.PcbTopology.create(3);
            ee.extras.pcb.PcbTopology.set(tag, 0, 85, ee.extras.pcb.PcbTopology.COMPONENT);
            call(ee.extras.pcb.PcbTopology.class, null, "setPart", tag, 0, 85, definition);
            int busPin = (Integer) call(wiring, null, "pinCell", 85, definition, 0);
            int powerPin = (Integer) call(wiring, null, "pinCell", 85, definition, 1);
            int groundPin = (Integer) call(wiring, null, "pinCell", 85, definition, 2);
            ee.extras.pcb.PcbTopology.set(tag, 0, busPin, ee.extras.pcb.PcbTopology.BUS);
            ee.extras.pcb.PcbTopology.set(tag, 0, powerPin, ee.extras.pcb.PcbTopology.TRACE);
            ee.extras.pcb.PcbTopology.set(tag, 0, groundPin, ee.extras.pcb.PcbTopology.TRACE);
            call(Class.forName("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, 85, "knob");
            call(Class.forName("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, 85);
            var stack = ee.extras.pcb.PcbItems.L3_BOARD.toStack();
            ee.extras.pcb.PcbTopology.attach(stack, tag);
            call(ee.extras.pcb.PcbCircuitBlockEntity.class, level.getBlockEntity(pos), "setBoard", stack);
            Object compiled = call(wiring, null, "compileAll", tag);
            Object error = call(compiled.getClass(), compiled, "error");
            if (error != null) throw new IllegalStateException("топология не скомпилировалась: " + error);
            @SuppressWarnings("unchecked")
            java.util.List<ee.extras.pcb.PcbCircuitDevice.Part> parts = (java.util.List<ee.extras.pcb.PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");
            if (parts.size() != 1 || parts.get(0).kind() != ee.extras.pcb.PcbCircuitDevice.Kind.L3_KNOB) {
                throw new IllegalStateException("ожидался один модуль L3_KNOB, получено " + parts);
            }
            java.util.List<Object> bus = new java.util.ArrayList<>();
            bus.add(newPcbWiringBusBinding(0, "knob", 0));
            var setter = ee.extras.pcb.PcbCircuitDevice.class.getDeclaredMethod("setCircuit",
                    java.util.List.class, ee.extras.pcb.PcbCircuitDevice.Rating.class, int.class, java.util.List.class);
            setter.setAccessible(true);
            var dev = com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level)
                    .getDevice(pos, ee.extras.pcb.PcbCircuitDevice.class);
            setter.invoke(dev, parts, ee.extras.pcb.PcbCircuitDevice.Rating.L3, 2, bus);
            DevTest.wire(level, supply, 0, pos, 1);
            DevTest.wire(level, supply, 1, pos, 2);
            var battery = com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level)
                    .getDevice(supply, com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice.class);
            battery.voltage = 5;
            battery.acFrequency = 0;
            System.out.println("PCB_LIFECYCLE_OK");
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static int indexOfKind(ee.extras.pcb.PcbCircuitDevice.Kind kind) {
        try {
            var cls = Class.forName("ee.extras.pcb.PcbModules");
            var all = cls.getDeclaredField("ALL");
            all.setAccessible(true);
            Object[] modules = (Object[]) all.get(null);
            for (int i = 0; i < modules.length; i++) {
                Object m = modules[i];
                Object k;
                try {
                    var km = m.getClass().getDeclaredMethod("kind");
                    km.setAccessible(true);
                    k = km.invoke(m);
                } catch (IllegalAccessException | NoSuchMethodException e) {
                    continue;
                }
                if (k == kind) return i;
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        throw new IllegalStateException("Тип не найден: " + kind);
    }

    private static Object newPcbWiringBusBinding(int moduleIndex, String name, int address) {
        try {
            var cls = Class.forName("ee.extras.pcb.PcbWiring$BusBinding");
            var ctor = cls.getDeclaredConstructor(int.class, String.class, int.class);
            ctor.setAccessible(true);
            return ctor.newInstance(moduleIndex, name, address);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    @SuppressWarnings("unchecked")
    private static <T> T call(Class<?> type, Object receiver, String name, Object... args) {
        try {
            Class<?>[] signature = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) {
                Object a = args[i];
                if (a instanceof Integer) signature[i] = int.class;
                else if (a instanceof Boolean) signature[i] = boolean.class;
                else if (a instanceof Long) signature[i] = long.class;
                else if (a instanceof Double) signature[i] = double.class;
                else if (a instanceof Class<?>) signature[i] = (Class<?>) a;
                else signature[i] = a.getClass();
            }
            var method = type.getDeclaredMethod(name, signature);
            method.setAccessible(true);
            return (T) method.invoke(receiver, args);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
}
