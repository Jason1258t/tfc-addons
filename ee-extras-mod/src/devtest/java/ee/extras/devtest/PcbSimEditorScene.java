package ee.extras.devtest;

import ee.extras.pcb.PcbEditorBlockEntity;
import ee.extras.pcb.PcbEditorMenu;
import ee.extras.pcb.PcbEditorPackets;
import ee.extras.pcb.PcbEditorScreen;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import tfc.stand.scene.Scene;

/** Один live UI-прогон Пробы: реальное меню, пакеты, отрисовка, расчёт и очистка. */
final class PcbSimEditorScene {
    private static BlockPos editor;
    private static CompoundTag tableBefore;
    private static ListTag inventoryBefore;
    private static Map<BlockPos, BlockState> blocksBefore;
    private static String expectedLabel;
    private static double expectedValue;
    private static int rendered;
    private static boolean waitingReset;
    private static PcbEditorMenu closingMenu;

    private PcbSimEditorScene() {}

    private static void reopenLibrary(Scene scene) {
        scene.client("сохранить запись библиотеки и запросить список", () -> {
            var menu = screen().getMenu();
            PacketDistributor.sendToServer(new PcbEditorPackets.LibrarySave(menu.containerId, "line1201", 113, 115));
            PacketDistributor.sendToServer(new PcbEditorPackets.LibraryList(menu.containerId));
        });
        scene.until("имя есть в clientLibraryNames", 600, () -> java.util.List.of("line1201").equals(field(screen().getMenu(), "clientLibraryNames")));
        final CompoundTag[] saved = new CompoundTag[1];
        scene.server("проверить запись библиотеки и скопировать её", c -> {
            var b = table(c.level());
            var entry = b.getLibraryEntry("line1201");
            scene.check("первая ячейка записи", entry.first() == 113);
            scene.check("последняя ячейка записи", entry.last() == 115);
            scene.check("топология записи", entry.topology().equals(b.topology()));
            saved[0] = b.saveWithoutMetadata(c.level().registryAccess());
        });
        closeEditor(scene);
        scene.server("загрузить запись и открыть редактор", c -> {
            var b = table(c.level());
            b.loadWithComponents(saved[0], c.level().registryAccess());
            b.open(c.player());
        });
        scene.until("открыт клиентский PcbEditorScreen", 600, () -> Minecraft.getInstance().screen instanceof PcbEditorScreen);
        scene.client("повторно запросить список библиотеки", () -> PacketDistributor.sendToServer(new PcbEditorPackets.LibraryList(screen().getMenu().containerId)));
        scene.until("имя снова в clientLibraryNames", 600, () -> java.util.List.of("line1201").equals(field(screen().getMenu(), "clientLibraryNames")));
    }

    private static void library(Scene scene) {
        reopenLibrary(scene);
        scene.client("открыть Пробу", () -> screen().keyPressed(GLFW.GLFW_KEY_P, 0, 0));
        scene.until("сессия Пробы подтверждена пакетом", 600, () -> state() != null && state().running() && state().budget() == 50_000);
        tickAndProbe(scene);
        scene.client("вставить запись библиотеки с наложением", () -> PacketDistributor.sendToServer(new PcbEditorPackets.LibraryLoad(screen().getMenu().containerId, "line1201", 113)));
        scene.until("клиентское меню зафиксировало статус наложения", 600, () -> screen().getMenu().status() != 0);
        scene.client("проверить совпадение на клиенте", () -> scene.check("клиент: совпадение после наложения", matches()));
        scene.server("проверить сессию и исходную топологию на сервере", c -> {
            var menu = (PcbEditorMenu) c.player().containerMenu;
            var entry = table(c.level()).getLibraryEntry("line1201");
            scene.check("сервер: сессия симуляции жива", menu.sim() != null);
            scene.check("сервер: исходная топология записи равна текущей", entry.topology().equals(table(c.level()).topology()));
        });
        scene.client("вставить запись библиотеки в ячейку 36", () -> PacketDistributor.sendToServer(new PcbEditorPackets.LibraryLoad(screen().getMenu().containerId, "line1201", 36)));
        scene.until("сессия остановлена без ошибки", 600, () -> state() != null && !state().running() && state().label().isEmpty() && state().budget() == 0);
        scene.server("проверить остановку сессии и вставленные следы", c -> {
            var menu = (PcbEditorMenu) c.player().containerMenu;
            scene.check("сервер: сессия симуляции удалена", menu.sim() == null);
            var top = table(c.level()).topology();
            scene.check("сервер: ячейка 36 — след", PcbTopology.get(top, 0, 36) == PcbTopology.TRACE);
            scene.check("сервер: ячейка 37 — след", PcbTopology.get(top, 0, 37) == PcbTopology.TRACE);
            scene.check("сервер: ячейка 38 — след", PcbTopology.get(top, 0, 38) == PcbTopology.TRACE);
        });
        scene.client("запустить симуляцию снова", () -> PacketDistributor.sendToServer(new PcbEditorPackets.SimStart(screen().getMenu().containerId)));
        tickAndProbe(scene);
        scene.client("удалить запись библиотеки и запросить список", () -> {
            var menu = screen().getMenu();
            PacketDistributor.sendToServer(new PcbEditorPackets.LibraryDelete(menu.containerId, "line1201"));
            PacketDistributor.sendToServer(new PcbEditorPackets.LibraryList(menu.containerId));
        });
        scene.until("список библиотеки на клиенте пуст", 600, () -> java.util.List.of().equals(field(screen().getMenu(), "clientLibraryNames")));
    }

    private static void tickAndProbe(Scene scene) {
        scene.client("один тик симуляции", () -> PacketDistributor.sendToServer(new PcbEditorPackets.SimTick(screen().getMenu().containerId, 1)));
        scene.until("бюджет EE после тика = 15952", 600, () -> state() != null && state().running() && state().budget() == 15_952);
        probe(scene, "P(m122)", PcbSimEditorFixture.expected(true)[2], null);
    }

    static void start() {
        final Scene scene = new Scene("pcb-sim-editor").area(16, 10).gui(true);
        NeoForge.EVENT_BUS.addListener(PcbSimEditorScene::frame);
        scene.server("открыть настоящий чертёжный стол с известным делителем", c -> {
            editor = c.at(0, 1, 3);
            DevTest.place(c.level(), editor, PcbItems.EDITOR_BLOCK.get().defaultBlockState());
            var table = table(c.level());
            var design = PcbItems.PCB_DESIGN.toStack();
            PcbTopology.attach(design, PcbSimEditorFixture.design());
            table.setItem(0, design); table.loadDesign();
            c.player().teleportTo(c.level(), editor.getX() + .5, editor.getY(), editor.getZ() + .5, 180, 20);
            table.open(c.player());
        });
        scene.until("открыт клиентский PcbEditorScreen", 600, () -> Minecraft.getInstance().screen instanceof PcbEditorScreen);
        scene.server("зафиксировать неизменяемые чертёж, предметы и соседние блоки", c -> {
            tableBefore = table(c.level()).saveWithoutMetadata(c.level().registryAccess()).copy();
            inventoryBefore = c.player().getInventory().save(new ListTag()).copy();
            blocksBefore = blocks(c.level());
            scene.check("серверное меню редактора открыто", c.player().containerMenu instanceof PcbEditorMenu);
        });
        scene.client("реальное действие P: открыть Пробу", () -> {
            if (!screen().keyPressed(GLFW.GLFW_KEY_P, 0, 0)) throw new IllegalStateException("Не работает P");
        });
        scene.until("серверная сессия Пробы подтверждена пакетом", 600, () -> state() != null && state().running() && state().budget() == 50_000);
        scene.client("кнопка Шаг", () -> panel(22,25));
        scene.until("бюджет EE реально изменился", 600, () -> state() != null && state().running() && state().budget() < 50_000);
        probe(scene, PcbSimEditorFixture.VOLTAGE, 12, "divider-voltage");
        probe(scene, PcbSimEditorFixture.CURRENT, .012, "divider-current");
        scene.server("истинное EE измерение независимо от клиентского GUI", c -> {
            var sim = ((PcbEditorMenu)c.player().containerMenu).sim();
            scene.check("сервер: 12 В и 0,012 А", sim != null && near(sim.readProbe(PcbSimEditorFixture.VOLTAGE).voltage(),12)
                    && near(sim.readProbe(PcbSimEditorFixture.CURRENT).current(),.012));
        });
        scene.client("выбрать реостат на настоящем холсте (500)", () -> {
            int x = screen().cellScreenX(PcbSimEditorFixture.RHEOSTAT % 16);
            int y = screen().cellScreenY(PcbSimEditorFixture.RHEOSTAT / 16);
            if (!screen().mouseClicked(x,y,0)) throw new IllegalStateException("Реостат недоступен");
        });
        scene.client("следующий шаг после ввода", () -> panel(22,25));
        probe(scene, PcbSimEditorFixture.VOLTAGE, 8, "slider-voltage");
        probe(scene, PcbSimEditorFixture.CURRENT, .016, null);
        scene.server("реальный серверный ввод изменил напряжение и ток, не схему", c -> {
            var sim = ((PcbEditorMenu)c.player().containerMenu).sim();
            scene.check("сервер: 8 В и 0,016 А", sim != null && near(sim.readProbe(PcbSimEditorFixture.VOLTAGE).voltage(),8)
                    && near(sim.readProbe(PcbSimEditorFixture.CURRENT).current(),.016));
            assertUnchanged(scene, c.level(), c.player());
        });
        scene.client("кнопка Сброс и ожидание настоящих кадров", () -> {
            waitingReset = true; expectedLabel = null; rendered = 0;
            panel(103,25);
        });
        scene.until("две отрисовки сброшенного меню", 600, () -> rendered >= 2);
        scene.shot("reset-editor");
        scene.server("серверная сессия уничтожена, реальные предметы/блоки не изменены", c -> {
            scene.check("reset удалил сессию", ((PcbEditorMenu)c.player().containerMenu).sim() == null);
            assertUnchanged(scene,c.level(),c.player());
        });
        scene.client("повторно открыть стерильную Пробу", () -> {
            waitingReset = false;
            if (!screen().keyPressed(GLFW.GLFW_KEY_P,0,0)) throw new IllegalStateException("Не работает P");
        });
        scene.until("новая сессия без старых значений",600,() -> state()!=null && state().running() && state().budget()==50_000 && state().label().isEmpty());
        scene.client("шаг новой сессии", () -> panel(22,25));
        probe(scene,PcbSimEditorFixture.VOLTAGE,12,null);
        scene.server("положение реостата сброшено, плата не изменена",c -> {
            var sim = ((PcbEditorMenu)c.player().containerMenu).sim();
            scene.check("после сброса снова 12 В",sim!=null && near(sim.readProbe(PcbSimEditorFixture.VOLTAGE).voltage(),12));
            closingMenu = (PcbEditorMenu)c.player().containerMenu;
            assertUnchanged(scene,c.level(),c.player());
        });
        scene.client("закрыть настоящий экран редактора", () -> screen().onClose());
        scene.until("экран закрыт",600,() -> Minecraft.getInstance().screen == null);
        scene.ticks(20);
        scene.server("закрытие уничтожило сессию, не изменило предметы и блоки",c -> {
            scene.check("removed очистил серверную сессию", closingMenu != null && closingMenu.sim() == null && c.player().containerMenu != closingMenu);
            assertUnchanged(scene,c.level(),c.player());
        });
        scene.start();
    }

    static void startLibrary() {
        final Scene scene = new Scene("pcb-probe-library-1201").area(16, 10).gui(true);
        NeoForge.EVENT_BUS.addListener(PcbSimEditorScene::frame);
        nonlinear(scene,false);
        closeEditor(scene);
        nonlinear(scene,true);
        library(scene);
        closeEditor(scene);
        scene.start();
    }

    private static void nonlinear(Scene scene, boolean led) {
        scene.server(led ? "открыть настоящий чертёжный стол с нелинейным LED" : "открыть настоящий чертёжный стол с нелинейным диодом", c -> {
            editor = c.at(led ? 3 : 0, 1, 3);
            DevTest.place(c.level(), editor, PcbItems.EDITOR_BLOCK.get().defaultBlockState());
            var table = table(c.level());
            var design = PcbItems.PCB_DESIGN.toStack();
            PcbTopology.attach(design, PcbSimEditorFixture.nonlinear(led));
            table.setItem(0, design); table.loadDesign();
            c.player().teleportTo(c.level(), editor.getX() + .5, editor.getY(), editor.getZ() + .5, 180, 20);
            table.open(c.player());
        });
        scene.until("открыт клиентский PcbEditorScreen", 600, () -> Minecraft.getInstance().screen instanceof PcbEditorScreen);
        scene.server("зафиксировать неизменяемые чертёж, предметы и соседние блоки", c -> {
            tableBefore = table(c.level()).saveWithoutMetadata(c.level().registryAccess()).copy();
            inventoryBefore = c.player().getInventory().save(new ListTag()).copy();
            blocksBefore = blocks(c.level());
            scene.check("серверное меню редактора открыто", c.player().containerMenu instanceof PcbEditorMenu);
        });
        scene.client("реальное действие P: открыть Пробу", () -> {
            if (!screen().keyPressed(GLFW.GLFW_KEY_P, 0, 0)) throw new IllegalStateException("Не работает P");
        });
        scene.until("серверная сессия Пробы подтверждена пакетом", 600, () -> state() != null && state().running() && state().budget() == 50_000);
        scene.client("ровно один настоящий тик симуляции без кнопки Шага", () -> {
            PacketDistributor.sendToServer(new PcbEditorPackets.SimTick(screen().getMenu().containerId, 1));
        });
        scene.until("успешный тик: бюджет EE = 15952", 600, () -> state() != null && state().running() && state().error().isEmpty() && state().budget() == 15_952);
        final double[] ref = PcbSimEditorFixture.expected(led);
        probe(scene, "U(m122)", ref[0], null);
        probe(scene, "I(m122)", ref[1], null);
        probe(scene, "P(m122)", ref[2], led ? "led-power" : "diode-power");
        scene.server("серверные U, I и P нелинейной цепи сверены, предметы и блоки не изменились", c -> {
            var sim = ((PcbEditorMenu)c.player().containerMenu).sim();
            scene.check("сервер: U(m122) = " + ref[0] + " В", sim != null && near(sim.readProbe("U(m122)").voltage(), ref[0]));
            scene.check("сервер: I(m122) = " + ref[1] + " А", sim != null && near(sim.readProbe("I(m122)").current(), ref[1]));
            scene.check("сервер: P(m122) = " + ref[2] + " Вт", sim != null && near(sim.readProbe("P(m122)").power(), ref[2]));
            assertUnchanged(scene, c.level(), c.player());
        });
    }

    private static void closeEditor(Scene scene) {
        scene.client("закрыть настоящий экран редактора", () -> screen().onClose());
        scene.until("экран закрыт", 600, () -> Minecraft.getInstance().screen == null);
    }

    private static void probe(Scene scene, String label, double result, String shot) {
        scene.client("ввести пробник и нажать Измерить: "+label, () -> {
            expectedLabel = label; expectedValue = result; rendered = 0; waitingReset = false;
            panel(185,25);
            EditBox field = (EditBox) field(screen(), "simProbeInput");
            if (!field.isFocused() || field.getWidth() <= 16) throw new IllegalStateException("Поле пробника недоступно");
            field.setValue(label);
            panel(147,25);
        });
        scene.until("две отрисовки результата "+label+" = "+result,600,() -> rendered >= 2);
        scene.client("проверить фактический сетевой результат "+label, () -> scene.check(label, matches()));
        if (shot != null) scene.shot(shot);
    }
    private static void frame(RenderFrameEvent.Post event) {
        if (!(Minecraft.getInstance().screen instanceof PcbEditorScreen)) { rendered = 0; return; }
        rendered = matches() ? rendered + 1 : 0;
    }
    private static boolean matches() {
        var st = state();
        if (st == null) return false;
        boolean mode = Boolean.TRUE.equals(field(screen(),"simMode"));
        if (waitingReset) return !mode && !st.running() && st.label().isEmpty() && st.error().isEmpty() && st.budget()==0;
        if (!mode || expectedLabel == null || !expectedLabel.equals(st.label()) || !st.error().isEmpty()) return false;
        String unit = expectedLabel.startsWith("I(") ? "А" : expectedLabel.startsWith("P(") ? "Вт" : "В";
        if (!unit.equals(st.unit())) return false;
        double value = "А".equals(unit) ? st.current() : "Вт".equals(unit) ? st.power() : st.voltage();
        return near(value, expectedValue);
    }
    private static boolean near(double value, double expected) { return Double.isFinite(value) && Math.abs(value-expected)<1e-6; }
    private static PcbEditorScreen screen() { return (PcbEditorScreen) Minecraft.getInstance().screen; }
    private static PcbEditorPackets.SimState state() {
        return Minecraft.getInstance().screen instanceof PcbEditorScreen screen ? screen.getMenu().simState() : null;
    }
    private static void panel(int dx,int dy) {
        // Нажатие того же production обработчика мыши; не вызываем серверные sim* методы.
        if (!screen().mouseClicked(12+dx,screen().height-100+dy,0)) throw new IllegalStateException("Недоступная кнопка Пробы");
    }
    private static Object field(Object owner,String name) {
        try { var f=owner.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(owner); }
        catch(ReflectiveOperationException error){throw new IllegalStateException(error);}
    }
    private static PcbEditorBlockEntity table(ServerLevel level) { return (PcbEditorBlockEntity) level.getBlockEntity(editor); }
    private static Map<BlockPos,BlockState> blocks(ServerLevel level) {
        Map<BlockPos,BlockState> states = new LinkedHashMap<>();
        for (int x=-2;x<=2;x++) for(int y=-1;y<=1;y++) for(int z=-2;z<=2;z++) {
            var pos=editor.offset(x,y,z); states.put(pos,level.getBlockState(pos));
        }
        return states;
    }
    private static void assertUnchanged(Scene scene,ServerLevel level,ServerPlayer player) {
        scene.check("NBT чертёжного стола не изменился",tableBefore.equals(table(level).saveWithoutMetadata(level.registryAccess())));
        scene.check("предметы игрока не расходованы/не созданы",inventoryBefore.equals(player.getInventory().save(new ListTag())));
        scene.check("75 соседних блоков без изменений",blocksBefore.equals(blocks(level)));
    }
}
