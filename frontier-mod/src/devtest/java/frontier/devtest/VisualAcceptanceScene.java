package frontier.devtest;

import frontier.FactoriaCoreBlockEntity;
import frontier.Frontier;
import frontier.MarketZone;
import frontier.PlannerService;
import frontier.client.FactoriaCoreScreen;
import frontier.client.MarketOutlineRenderer;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.stand.scene.Scene;

/** Только визуальная приёмка на неизменённой копии мира серверного шага (не повторная сборка мира). */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class VisualAcceptanceScene {
    private static int zoneFrames, hiddenFrames, openFrames, clearedFrames;
    private static Scene activeScene;

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-visual-acceptance")) {
            event.enqueueWork(() -> Scene.launch(VisualAcceptanceScene::start));
        }
    }

    private static void start() {
        Scene scene = new Scene("frontier-visual-acceptance").gui(true);
        activeScene = scene;
        NeoForge.EVENT_BUS.addListener(VisualAcceptanceScene::onRenderedFrame);
        scene.server("проверить входной мир и дать планировщик владельцу", c -> {
            var core = FirstStepsTest.core(c.level());
            FirstStepsTest.verify(c.level(), core);
            core.setOwnerOnPlacement(c.player());
            c.player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Frontier.MARKET_PLANNER.get()));
            c.player().containerMenu.broadcastChanges();
        });
        scene.camera(5.5, 4.15, -.5, 7.5, 0, 52);
        scene.server("штатный планировщик: привязка и два угла", c -> {
            var core = FirstStepsTest.core(c.level());
            var zone = core.marketZone();
            PlannerService.useOnBlock(c.level(), c.player(), core.getBlockPos(), false);
            PlannerService.useOnBlock(c.level(), c.player(), new BlockPos(zone.minX(), zone.y(), zone.minZ()), false);
            PlannerService.useOnBlock(c.level(), c.player(), new BlockPos(zone.maxX(), zone.y(), zone.maxZ()), false);
            scene.check("разметка осталась валидной", zone.equals(core.marketZone()));
        });
        scene.client("начать отсчёт отрисованных кадров зоны", () -> zoneFrames = 0);
        scene.until("две реальные отрисовки: владелец, сформированная зона, планировщик в руке", 600, () -> zoneFrames >= 2);
        scene.client("проверить фактические вершины штатного BER с планировщиком", () -> {
            int count = vertices(scene);
            scene.note("вершин видимой рамки: " + count);
            scene.check("renderer отдал вершины рамки", count > 0);
        });
        scene.shot("planner-perimeter");
        // Та же камера и зона, но планировщик снят: образец без рамки, а не произвольный кадр.
        scene.server("убрать планировщик у владельца", c -> {
            c.player().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            c.player().containerMenu.broadcastChanges();
        });
        scene.client("начать отсчёт кадров без инструмента", () -> hiddenFrames = 0);
        scene.until("две реальные отрисовки без планировщика", 600, () -> hiddenFrames >= 2);
        scene.client("проверить фактический отказ renderer без планировщика", () ->
                scene.check("без инструмента нет вершин", vertices(scene) == 0));
        scene.shot("planner-hidden");

        scene.camera(0, 5.2, 0, 3, 0, 10);
        scene.server("владелец открывает настоящее серверное меню", c -> {
            var core = FirstStepsTest.core(c.level());
            BlockPos pos = core.getBlockPos();
            c.player().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            c.player().containerMenu.broadcastChanges();
            c.level().getBlockState(pos).useWithoutItem(c.level(), c.player(),
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        });
        scene.client("начать отсчёт отрисовки заполненного меню", () -> openFrames = 0);
        scene.until("два последних отрисованных кадра: меню с площадью и доступной кнопкой", 600, () -> openFrames >= 2);
        scene.shot("control-with-zone");
        scene.client("нажать настоящую кнопку сброса", () -> {
            var screen = (FactoriaCoreScreen) Minecraft.getInstance().screen;
            var button = clearButton(screen);
            if (button == null || !button.active) throw new IllegalStateException("Нет активной кнопки");
            button.onPress();
        });
        scene.client("начать отсчёт отрисовки очищенного меню", () -> clearedFrames = 0);
        scene.until("два последних отрисованных кадра: площадь отсутствует и кнопка недоступна", 600, () -> clearedFrames >= 2);
        scene.shot("control-without-zone");
        scene.server("сервер подтвердил очищенную площадь", c ->
                scene.check("площадь удалена на сервере", FirstStepsTest.core(c.level()).marketZone() == null));
        scene.client("закрыть меню", () -> Minecraft.getInstance().screen.onClose());
        scene.server("вернуть инструмент при очищенной зоне", c -> {
            c.player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Frontier.MARKET_PLANNER.get()));
            c.player().containerMenu.broadcastChanges();
        });
        scene.until("сброшенная зона и инструмент синхронизированы", 200, () -> {
            var mc = Minecraft.getInstance();
            var core = clientCore(scene);
            return mc.screen == null && core != null && core.marketZone() == null
                    && mc.player.getMainHandItem().is(Frontier.MARKET_PLANNER.get());
        });
        scene.client("без зоны renderer не создаёт геометрию", () ->
                scene.check("нет вершин после сброса с планировщиком в руке", vertices(scene) == 0));
        scene.start();
    }

    private static void onRenderedFrame(RenderFrameEvent.Post event) {
        var scene = activeScene;
        if (scene == null) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || scene.origin() == null) return;
        var be = mc.level.getBlockEntity(scene.origin().above(5));
        if (!(be instanceof FactoriaCoreBlockEntity core)) return;
        boolean owner = mc.player.getUUID().equals(core.owner());
        MarketZone zone = core.marketZone();
        boolean holding = mc.player.getMainHandItem().is(Frontier.MARKET_PLANNER.get());
        boolean ready = mc.screen == null && owner && zone != null && core.isFormed();
        zoneFrames = ready && holding ? zoneFrames + 1 : 0;
        hiddenFrames = ready && !holding ? hiddenFrames + 1 : 0;
        if (mc.screen instanceof FactoriaCoreScreen screen && owner && screen.getMenu().accessGranted()) {
            var clear = clearButton(screen);
            openFrames = zone != null && clear != null && clear.active ? openFrames + 1 : 0;
            clearedFrames = zone == null && clear != null && !clear.active ? clearedFrames + 1 : 0;
        } else {
            openFrames = 0;
            clearedFrames = 0;
        }
    }

    private static FactoriaCoreBlockEntity clientCore(Scene scene) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || scene.origin() == null) return null;
        return mc.level.getBlockEntity(scene.origin().above(5)) instanceof FactoriaCoreBlockEntity core ? core : null;
    }

    /** Проверяем реальные вершины зарегистрированного production BER, не подставную картинку. */
    private static int vertices(Scene scene) {
        var core = clientCore(scene);
        if (core == null) throw new IllegalStateException("Нет клиентского ядра");
        var renderer = Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(core);
        if (!(renderer instanceof MarketOutlineRenderer)) throw new IllegalStateException("Штатный BER не зарегистрирован");
        try (var storage = new ByteBufferBuilder(16384)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);
            renderer.render(core, 0, new PoseStack(), type -> {
                if (type != RenderType.lines()) throw new IllegalStateException("Неожиданный тип вершин");
                return builder;
            }, 0, 0);
            try (var mesh = builder.build()) {
                return mesh == null ? 0 : mesh.drawState().vertexCount();
            }
        }
    }

    private static Button clearButton(FactoriaCoreScreen screen) {
        for (var child : screen.children()) {
            if (child instanceof Button button
                    && button.getMessage().equals(Component.translatable("frontier.gui.button.clear_zone"))) return button;
        }
        return null;
    }
}
