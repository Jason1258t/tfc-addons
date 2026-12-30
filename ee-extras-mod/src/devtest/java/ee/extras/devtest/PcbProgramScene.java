package ee.extras.devtest;

import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitBlockEntity;
import ee.extras.pcb.PcbEditorBlockEntity;
import ee.extras.pcb.PcbEditorMenu;
import ee.extras.pcb.PcbEditorScreen;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbProgramMenu;
import ee.extras.pcb.PcbProgramPackets;
import ee.extras.pcb.PcbProgramScreen;
import ee.extras.pcb.PcbTopology;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.network.PacketDistributor;
import tfc.stand.scene.Scene;

/** Один клиент и встроенный сервер. Идём от обычной установки платы до записи через экран. */
final class PcbProgramScene {
    private static final String CODE = PcbCpuBindingFixture.EDITOR_PROGRAM;
    private static final String PROJECT = "Таймер L3";
    private static BlockPos pos;
    private static int first;

    private PcbProgramScene() {}

    static void start() {
        var scene = new Scene("pcb-program-1194").area(12, 8).gui(true);
        project(scene);
        scene.server("рецепт клавиатуры и две собранные платы с ПЗУ", c -> {
            var recipe = c.server().getRecipeManager().byKey(ResourceLocation.parse("ee_extras:pcb_l3_keyboard")).orElseThrow();
            scene.check("RecipeManager выдаёт l3_keyboard", recipe.value().getResultItem(c.level().registryAccess())
                    .is(PcbItems.L3_KEYBOARD_ITEM.get()));
            pos = c.at(0, 0, 0);
            for (var target : new BlockPos[]{pos, pos.east(3)}) {
                DevTest.place(c.level(), target, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
                var stack = PcbItems.L3_BOARD.toStack();
                var topology = PcbCpuBindingFixture.programBoard();
                topology.putBoolean("Assembled", true);
                PcbTopology.attach(stack, topology);
                var state = c.level().getBlockState(target);
                ((PcbCircuitBlock) state.getBlock()).setPlacedBy(c.level(), target, state, c.player(), stack);
                scene.check("чип установлен сборкой " + target, chip(c, target).is(PcbItems.L3_EEPROM_ITEM.get()));
            }
            c.player().teleportTo(c.level(), pos.getX() + .5, pos.getY() + 1, pos.getZ() - 3, 0, 20);
        });
        open(scene);
        scene.client("попытка записи с ошибкой во второй строке", () -> {
            first = screen().getMenu().containerId;
            input().setValue("x = 1");
            if (!input().keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER, 0, 0)) throw new IllegalStateException("Нет переноса строки");
            for (char ch : "missing.value = 7".toCharArray()) input().charTyped(ch, 0);
            scene.require("Enter сохранил перенос", input().getValue().equals("x = 1\nmissing.value = 7"));
            click("Записать ПЗУ");
        });
        scene.until("диагностика от сервера со строкой 2", 400, () ->
                field("errorMessage") != null && Integer.valueOf(2).equals(field("errorLine")));
        scene.ticks(4).shot("compile-error");
        scene.client("многострочный if и компиляция", () -> {
            input().setValue(CODE);
            click("Скомпилировать");
        });
        scene.until("положительный ответ компилятора", 400, () -> "Код скомпилирован без ошибок".equals(field("statusText")));
        scene.server("компиляция и ошибка записи не меняют ПЗУ", c ->
                scene.check("чип пуст", !chip(c, pos).has(PcbItems.EEPROM_SOURCE.get())));
        scene.client("записать программу кнопкой", () -> click("Записать ПЗУ"));
        scene.until("сервер подтвердил запись", 400, () -> "Программа записана в ПЗУ".equals(field("statusText")));
        scene.server("фактический предмет на сервере", c ->
                scene.check("ПЗУ содержит весь текст с отступами", CODE.equals(chip(c, pos).get(PcbItems.EEPROM_SOURCE.get()))));
        scene.client("закрыть меню", () -> screen().onClose());
        scene.until("редактор закрыт", 200, () -> Minecraft.getInstance().screen == null);
        scene.server("закрыт серверный контейнер", c ->
                scene.check("игрок вышел из меню", c.player().containerMenu == c.player().inventoryMenu));
        open(scene);
        scene.check("прочитана та же программа", () -> CODE.equals(input().getValue()));
        scene.server("контроль игрока без меню с перехваченным номером", c -> {
            int id = c.player().containerMenu.containerId;
            var request = new PcbProgramPackets.WriteEeprom(id, pos.getX(), pos.getY(), pos.getZ(), "halt()");
            // FakePlayer только для серверного допуска. Сетевые действия выше и ниже выполняет клиент.
            var other = FakePlayerFactory.getMinecraft(c.level());
            scene.check("доступ клиента подтверждён", admit(c.player(), request) == c.player().containerMenu);
            scene.check("FakePlayer без меню не получает доступ к плате", admit(other, request) == null);
        });
        scene.client("устаревший контейнер и адрес соседней платы", () -> {
            int id = screen().getMenu().containerId;
            scene.check("новый контейнер", id != first);
            write(first, pos);
            write(id, pos.east(3));
            // Упорядоченный ответ на разрешённый запрос — барьер после обоих отказов.
            click("Скомпилировать");
        });
        scene.until("новый контейнер получил ответ сервера", 400, () -> "Код скомпилирован без ошибок".equals(field("statusText")));
        scene.server("контроль обеих плат за барьером", c -> {
            scene.check("старая сессия не перезаписала исходник", CODE.equals(chip(c, pos).get(PcbItems.EEPROM_SOURCE.get())));
            scene.check("другая плата осталась пустой", !chip(c, pos.east(3)).has(PcbItems.EEPROM_SOURCE.get()));
        });
        scene.ticks(4).shot("eeprom-reopened");
        scene.client("остановить CPU через реальную кнопку", () -> click("Стоп"));
        scene.until("сервер подтвердил команду CPU", 400, () -> "Команда выполнена".equals(field("statusText"))
                && Boolean.FALSE.equals(field("cpuRunning")));
        scene.client("закрыть программу", () -> screen().onClose());
        scene.start();
    }

    private static void project(Scene scene) {
        scene.server("открыть чертёж L3", c -> {
            var target = c.at(0, 0, 3);
            DevTest.place(c.level(), target, PcbItems.EDITOR_BLOCK.get().defaultBlockState());
            var table = (PcbEditorBlockEntity) c.level().getBlockEntity(target);
            var design = PcbItems.PCB_DESIGN.toStack();
            PcbTopology.attach(design, PcbCpuBindingFixture.programBoard());
            table.setItem(0, design);
            table.loadDesign();
            c.player().teleportTo(c.level(), target.getX() + .5, target.getY(), target.getZ() + .5, 180, 20);
            table.open(c.player());
        });
        scene.until("виден редактор L3", 600, () -> Minecraft.getInstance().screen instanceof PcbEditorScreen editor
                && editor.getMenu().level() == 3);
        scene.client("ввести имя проекта и нажать Enter", () -> {
            var editor = (PcbEditorScreen) Minecraft.getInstance().screen;
            EditBox name = (EditBox) field(editor, "projectName");
            if (!editor.mouseClicked(name.getX() + 2, name.getY() + 2, 0) || !name.isFocused())
                throw new IllegalStateException("Нет фокуса имени проекта");
            editor.mouseReleased(name.getX() + 2, name.getY() + 2, 0);
            name.setValue("  " + PROJECT + "  ");
            editor.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER, 0, 0);
        });
        scene.until("сервер вернул нормализованное имя", 400, () -> {
            var editor = (PcbEditorScreen) Minecraft.getInstance().screen;
            return PROJECT.equals(((EditBox) field(editor, "projectName")).getValue());
        });
        scene.client("сохранить чертёж", () -> {
            var mc = Minecraft.getInstance();
            mc.gameMode.handleInventoryButtonClick(mc.player.containerMenu.containerId, PcbEditorMenu.SAVE);
        });
        scene.until("имя в предмете чертежа", 400, () -> {
            var item = Minecraft.getInstance().player.containerMenu.getSlot(0).getItem();
            var topology = item.get(PcbItems.PCB_TOPOLOGY.get());
            return topology != null && PROJECT.equals(topology.getString("ProjectName"));
        });
        scene.server("сервер загружает сохранённый предмет", c -> {
            var table = ((PcbEditorMenu) c.player().containerMenu).editor();
            var saved = table.getItem(0).get(PcbItems.PCB_TOPOLOGY.get());
            scene.check("сервер сохранил имя в предмете", saved != null && PROJECT.equals(saved.getString("ProjectName")));
            table.clear(3);
            table.loadDesign();
            scene.check("имя после загрузки чертежа", PROJECT.equals(table.topology().getString("ProjectName")));
        });
        scene.until("клиент снова видит название L3 после загрузки", 400, () -> {
            var editor = (PcbEditorScreen) Minecraft.getInstance().screen;
            return PROJECT.equals(((EditBox) field(editor, "projectName")).getValue());
        });
        scene.ticks(4).shot("project-l3");
        scene.client("закрыть чертёж", () -> Minecraft.getInstance().screen.onClose());
        scene.until("чертёж закрыт", 400, () -> Minecraft.getInstance().screen == null);
    }

    private static void open(Scene scene) {
        scene.server("ПКМ по свободной ячейке", c -> {
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            c.level().getBlockState(pos).useWithoutItem(c.level(), c.player(), hit);
            scene.check("серверное меню программы", c.player().containerMenu instanceof PcbProgramMenu);
        });
        scene.until("открыт PcbProgramScreen", 600, () -> Minecraft.getInstance().screen instanceof PcbProgramScreen);
    }

    private static ItemStack chip(Scene.Ctx c, BlockPos target) {
        return PcbModulesTest.call(PcbCircuitBlockEntity.class, c.level().getBlockEntity(target), "eeprom");
    }

    private static PcbProgramScreen screen() {
        return (PcbProgramScreen) Minecraft.getInstance().screen;
    }

    private static MultiLineEditBox input() {
        return screen().children().stream().filter(MultiLineEditBox.class::isInstance)
                .map(MultiLineEditBox.class::cast).findFirst().orElseThrow();
    }

    private static void click(String label) {
        var button = screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> label.equals(b.getMessage().getString())).findFirst().orElseThrow();
        if (!screen().mouseClicked(button.getX() + 4, button.getY() + 4, 0)) throw new IllegalStateException(label);
        screen().mouseReleased(button.getX() + 4, button.getY() + 4, 0);
    }

    private static Object field(String name) {
        return field(screen(), name);
    }

    private static Object field(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object admit(net.minecraft.server.level.ServerPlayer player, PcbProgramPackets.WriteEeprom request) {
        try {
            var method = PcbProgramPackets.class.getDeclaredMethod("accept", net.minecraft.server.level.ServerPlayer.class,
                    Class.forName("ee.extras.pcb.PcbProgramPackets$Request"));
            method.setAccessible(true);
            return method.invoke(null, player, request);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(int id, BlockPos target) {
        PacketDistributor.sendToServer(new PcbProgramPackets.WriteEeprom(id, target.getX(), target.getY(), target.getZ(), "x = 99\nhalt()"));
    }
}
