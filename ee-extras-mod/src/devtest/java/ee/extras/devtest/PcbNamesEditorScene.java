package ee.extras.devtest;

import tfc.stand.scene.Scene;

/**
 * Клиентская сцена редактора имён на шине L3: присвоение имени модулю, удаление имени,
 * отказ недопустимого имени и дубля. В редактор загружается готовый тестовый дизайн L3,
 * электрическое питание платы не входит в эту проверку.
 */
final class PcbNamesEditorScene {
    static final boolean ON = Scene.requested("pcb-names-editor");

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

    private static void pick(int x, int y) {
        var input = robot();
        var window = net.minecraft.client.Minecraft.getInstance().getWindow();
        input.mouseMove(window.getX() + (int) Math.round(x * window.getGuiScale()),
                window.getY() + (int) Math.round(y * window.getGuiScale()));
        input.mousePress(java.awt.event.InputEvent.BUTTON3_DOWN_MASK);
        input.mouseRelease(java.awt.event.InputEvent.BUTTON3_DOWN_MASK);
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
        scene.server("связный тестовый дизайн L3 и стол редактора", context -> {
            editor = context.at(0, 1, 3);
            DevTest.place(context.level(), editor, ee.extras.pcb.PcbItems.EDITOR_BLOCK.get().defaultBlockState());
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            var design = ee.extras.pcb.PcbItems.PCB_DESIGN.toStack();
            try {
                var wiring = Class.forName("ee.extras.pcb.PcbWiring");
                ee.extras.pcb.PcbTopology.attach(design, DevTest.duplicateNameTopology(wiring, "other"));
            } catch (ClassNotFoundException error) {
                throw new IllegalStateException(error);
            }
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
            pick(screen.cellScreenX(5), screen.cellScreenY(5));
        });
        scene.until("выбран первый модуль", 100, () -> selectedName("modul"));
        scene.client("проверить синхронизированную схему", () -> {
            var menu = editorScreen().getMenu();
            var snapshot = (net.minecraft.nbt.CompoundTag) field(menu, "clientTopology");
            var chunk = menu.editor() == null ? null : menu.editor().topology();
            scene.note("L3 rename preflight: synchronizedVersion="
                    + (snapshot == null ? "missing" : snapshot.getInt("Version"))
                    + ", synchronizedName=" + moduleName(snapshot, 85)
                    + ", chunkVersion=" + (chunk == null ? "missing" : chunk.getInt("Version"))
                    + ", chunkName=" + moduleName(chunk, 85));
            scene.require("получен снимок с выбранным модулем", "modul".equals(moduleName(snapshot, 85)));
        });
        var rejectedStaleVersion = new java.util.concurrent.atomic.AtomicBoolean();
        scene.server("устаревшая версия на сервере защищена", context -> {
            var menu = (ee.extras.pcb.PcbEditorMenu) context.player().containerMenu;
            var topology = menu.editor().topology();
            int version = topology.getInt("Version");
            try {
                var definition = menu.getClass().getDeclaredMethod("selectedDefinition");
                var instance = menu.getClass().getDeclaredMethod("instanceId");
                var apply = menu.getClass().getDeclaredMethod("applyModuleName",
                        ee.extras.pcb.PcbEditorPackets.ModuleName.class);
                definition.setAccessible(true);
                instance.setAccessible(true);
                apply.setAccessible(true);
                var packet = new ee.extras.pcb.PcbEditorPackets.ModuleName(
                        menu.containerId, 85, (int) definition.invoke(menu), (long) instance.invoke(menu), "nevercommit");
                topology.putInt("Version", version + 1);
                boolean applied = (boolean) apply.invoke(menu, packet);
                rejectedStaleVersion.set(!applied && "modul".equals(moduleName(topology, 85))
                        && "modul".equals(moduleName(menu.editor().topology(), 85)));
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException(error);
            } finally {
                topology.putInt("Version", version);
            }
        });
        scene.client("устаревшая версия не меняет имя", () ->
                scene.require("запись с неподдерживаемой версией отклонена", rejectedStaleVersion.get()));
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
        var firstServerName = new java.util.concurrent.atomic.AtomicReference<String>();
        scene.server("прочитать сохранённое имя первого модуля", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            firstServerName.set(moduleName(table.topology(), 85));
        });
        scene.client("имя применено на плате", () -> {
            scene.note("L3 rename result: authoritative name=" + firstServerName.get());
            scene.require("имя модуля на шине = mymodule", "mymodule".equals(firstServerName.get()));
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
        scene.server("сброшено к имени модуля по умолчанию", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            String name = table.topology().getCompound("ModuleBusNames").getString("85");
            scene.check("имя модуля по умолчанию = knob1", "knob1".equals(name));
        });
        scene.client("ввести недопустимое 1module", () -> {
            var screen = net.minecraft.client.Minecraft.getInstance().screen;
            var input = (net.minecraft.client.gui.components.EditBox) field(screen, "nameInput");
            input.setValue("1module");
            input.setFocused(true);
            screen.setFocused(input);
        });
        scene.client("применить недопустимое (Enter)", () -> key(java.awt.event.KeyEvent.VK_ENTER));
        scene.until("недопустимое имя отклонено", 100, () ->
                editorScreen().getMenu().statusText().startsWith("Имя модуля:"));
        scene.shot("name-error");
        scene.server("недопустимое имя не принято", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            String name = table.topology().getCompound("ModuleBusNames").getString("85");
            scene.check("имя knob1 сохранено (NAME_ERROR)", "knob1".equals(name));
        });
        scene.client("вернуть имя mymodule первому модулю", () -> {
            enterName("mymodule");
            key(java.awt.event.KeyEvent.VK_ENTER);
        });
        scene.ticks(20);
        scene.server("имя снова применено к первому модулю", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            scene.check("первый модуль имеет имя mymodule",
                    "mymodule".equals(table.topology().getCompound("ModuleBusNames").getString("85")));
        });
        scene.client("выбрать модуль 2 (ячейка 10,5)", () -> {
            var screen = editorScreen();
            pick(screen.cellScreenX(10), screen.cellScreenY(5));
        });
        scene.until("выбран второй модуль", 100, () -> selectedName("other"));
        scene.shot("module-2-selected");
        scene.client("попытка дать второму имя mymodule", () -> {
            enterName("mymodule");
            key(java.awt.event.KeyEvent.VK_ENTER);
        });
        scene.until("дубликат отклонён", 100, () ->
                "Шина L3: повторяется имя модуля".equals(editorScreen().getMenu().statusText()));
        scene.shot("bus-duplicate");
        scene.server("имена обоих модулей сохранены", context -> {
            var table = (ee.extras.pcb.PcbEditorBlockEntity) context.level().getBlockEntity(editor);
            var names = table.topology().getCompound("ModuleBusNames");
            scene.check("первый mymodule, второй other",
                    "mymodule".equals(names.getString("85")) && "other".equals(names.getString("90")));
        });
        scene.start();
    }

    private static ee.extras.pcb.PcbEditorScreen editorScreen() {
        return (ee.extras.pcb.PcbEditorScreen) net.minecraft.client.Minecraft.getInstance().screen;
    }

    private static String moduleName(net.minecraft.nbt.CompoundTag topology, int anchor) {
        return topology == null ? "missing"
                : topology.getCompound("ModuleBusNames").getString(Integer.toString(anchor));
    }

    private static boolean selectedName(String expected) {
        var input = (net.minecraft.client.gui.components.EditBox) field(editorScreen(), "nameInput");
        return input.isVisible() && expected.equals(input.getValue());
    }

    private static void enterName(String value) {
        var screen = editorScreen();
        var input = (net.minecraft.client.gui.components.EditBox) field(screen, "nameInput");
        input.setValue(value);
        input.setFocused(true);
        screen.setFocused(input);
    }
}
