package frontier.devtest;

import frontier.FactoriaCoreBlockEntity;
import frontier.FactoriaCoreMenu;
import frontier.Frontier;
import frontier.MarketZone;
import frontier.PlannerService;
import frontier.client.FactoriaCoreScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.particle.EndRodParticle;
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
    private static int zoneFrames, openFrames, clearedFrames;
    private static int perimeterParticles;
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
        scene.until("две реальные отрисовки, планировщик у владельца и частицы всех четырёх углов", 600, () -> zoneFrames >= 2);
        scene.client("свидетельство клиентских частиц", () -> scene.note("частиц по периметру: " + perimeterParticles));
        scene.shot("planner-perimeter");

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
        if (mc.screen == null && owner && zone != null && mc.player.getMainHandItem().is(Frontier.MARKET_PLANNER.get())) {
            boolean[] corners = new boolean[4];
            int[] total = {0};
            mc.particleEngine.iterateParticles(particle -> {
                if (!(particle instanceof EndRodParticle) || !particle.isAlive()) return;
                Vec3 p = particle.getBoundingBox().getCenter();
                double minX = zone.minX() + .5, maxX = zone.maxX() + .5;
                double minZ = zone.minZ() + .5, maxZ = zone.maxZ() + .5;
                if (Math.abs(p.y - (zone.y() + 1.05)) > 1.5) return;
                boolean left = Math.abs(p.x - minX) < .35, right = Math.abs(p.x - maxX) < .35;
                boolean near = Math.abs(p.z - minZ) < .35, far = Math.abs(p.z - maxZ) < .35;
                if (((left || right) && p.z >= minZ - .35 && p.z <= maxZ + .35)
                        || ((near || far) && p.x >= minX - .35 && p.x <= maxX + .35)) total[0]++;
                if (left && near) corners[0] = true;
                if (left && far) corners[1] = true;
                if (right && near) corners[2] = true;
                if (right && far) corners[3] = true;
            });
            perimeterParticles = total[0];
            zoneFrames = corners[0] && corners[1] && corners[2] && corners[3] && total[0] >= 8 ? zoneFrames + 1 : 0;
        } else zoneFrames = 0;
        if (mc.screen instanceof FactoriaCoreScreen screen && owner && screen.getMenu().accessGranted()) {
            var clear = clearButton(screen);
            openFrames = zone != null && clear != null && clear.active ? openFrames + 1 : 0;
            clearedFrames = zone == null && clear != null && !clear.active ? clearedFrames + 1 : 0;
        } else {
            openFrames = 0;
            clearedFrames = 0;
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
