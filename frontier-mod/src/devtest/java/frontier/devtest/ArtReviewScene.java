package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.FactoriaCoreBlock;
import frontier.MarketStallBlock;
import frontier.VisitorIdentity;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.stand.scene.Scene;

/** Close-ups in a disposable copy of the restart world. Visit and hire behaviour have separate scenes. */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT)
public final class ArtReviewScene {
    private static final List<String> ROLES = List.of("trader_supplier", "trader_broker", "guest_traveler", "guest_job_seeker");
    private static final int[] ids = new int[ROLES.size()];
    private static int frames;

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-art-review")) event.enqueueWork(() -> Scene.launch(ArtReviewScene::start));
    }

    private static void shot(Scene scene, String name) {
        scene.client("начать отсчёт кадров " + name, () -> frames = 0);
        scene.until("четыре отрисовки " + name, 900, () -> frames >= 4);
        scene.shot(name);
    }

    private static void start() {
        Scene scene = new Scene("frontier-art-review").gui(false);
        NeoForge.EVENT_BUS.addListener(ArtReviewScene::rendered);
        scene.server("проверить копию мира", c -> {
            if (!Scene.inWorld()) throw new IllegalStateException("Нужна копия restart");
            var core = FirstStepsTest.core(c.level());
            FirstStepsTest.verify(c.level(), core);
            scene.check("ядро обращено на север", core.getBlockState().getValue(FactoriaCoreBlock.FACING) == Direction.NORTH);
            scene.check("лавка обращена на север", c.level().getBlockState(core.getBlockPos().offset(5, -1, 0))
                    .getValue(MarketStallBlock.FACING) == Direction.NORTH);
            StandCalendar.set(c.level(), 6000);
            core.setSchedule(c.level().getGameTime() + 48000, c.level().getGameTime() + 24000);
            c.level().setWeatherParameters(12000, 0, false, false);
            c.player().removeAllEffects();
        });
        scene.camera(0, 5.5, 0, 4.2, 0, 5);
        shot(scene, "core-front");
        scene.camera(5, 4.6, 0, 2.5, -15, 27);
        shot(scene, "stall-detail");
        scene.server("четыре оригинальных пресета Easy NPC на одной площадке", c -> {
            var core = FirstStepsTest.core(c.level());
            for (int x = -7; x <= 0; x++) {
                var cell = core.getBlockPos().offset(x, -1, -3);
                if (c.level().getBlockState(cell).is(Blocks.SNOW)) c.level().removeBlock(cell, false);
            }
            for (int i = 0; i < ROLES.size(); i++) {
                String role = ROLES.get(i);
                var preset = ResourceLocation.parse("frontier:easy_npc/preset/" + role + ".npc.snbt");
                var identity = new VisitorIdentity(UUID.randomUUID(), c.player().getUUID(),
                        c.level().dimension().location().toString(), core.getBlockPos());
                Vec3 pos = Vec3.atBottomCenterOf(core.getBlockPos().offset(-6, -1, -3)).add(1.5 * i, 0, 0);
                var npc = EasyNpcBridge.spawn(preset, c.level(), pos, identity).orElseThrow();
                Mob body = (Mob) c.level().getEntity(npc.uuid());
                if (body == null) throw new IllegalStateException("Нет сущности " + role);
                // Only pose the living model. Do not assign a texture or change its synced skin data.
                body.setNoAi(true);
                body.moveTo(pos.x, pos.y, pos.z, 180, 0);
                body.setYHeadRot(180);
                body.setYBodyRot(180);
                ids[i] = body.getId();
            }
        });
        scene.camera(-3.75, 5.1, -3, 3.8, 0, 9);
        scene.until("четыре сущности на клиенте", 600, () -> {
            var level = Minecraft.getInstance().level;
            for (int id : ids) if (level == null || !(level.getEntity(id) instanceof Mob)) return false;
            return true;
        });
        shot(scene, "all-presets");
        scene.client("проверить фактический выбор текстур клиентом", () -> {
            var mc = Minecraft.getInstance();
            for (int i = 0; i < ids.length; i++) {
                var mob = (Mob) mc.level.getEntity(ids[i]);
                var actual = mc.getEntityRenderDispatcher().getRenderer(mob).getTextureLocation(mob);
                var expected = ResourceLocation.parse("frontier:textures/entity/" + ROLES.get(i) + ".png");
                scene.check(ROLES.get(i) + " renderer " + actual, expected.equals(actual)
                        && mc.getResourceManager().getResource(expected).isPresent());
            }
        });
        scene.camera(-5.25, 5.05, -3, 2.5, 0, 14);
        shot(scene, "traders");
        scene.camera(-2.25, 5.05, -3, 2.5, 0, 14);
        shot(scene, "guests");
        scene.start();
    }

    private static void rendered(RenderFrameEvent.Post event) {
        if (Minecraft.getInstance().screen == null) frames++;
    }
}
