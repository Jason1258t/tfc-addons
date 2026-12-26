package frontier.devtest;

import frontier.FormedBlock;
import frontier.Frontier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.stand.scene.Scene;

/** Only on a disposable pre-section restart save. Never manually set a visual section. */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT)
public final class PavilionScene {
    private static int frames;
    private static final String[][] ROOF = {
        {"north_west", "north", "north_east"},
        {"west", "center", "east"},
        {"south_west", "south", "south_east"}
    };

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-pavilion")) event.enqueueWork(() -> Scene.launch(PavilionScene::start));
    }

    private static boolean matches(Level level, BlockPos center, boolean assembled) {
        if (level == null || !level.getBlockState(center).is(Frontier.FACTORIA_CORE.get())
                || level.getBlockState(center).getValue(FormedBlock.FORMED) != assembled) return false;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var p = center.offset(x, 0, z);
            var corner = x != 0 && z != 0;
            var floor = level.getBlockState(p.below());
            if (!floor.is(Frontier.FACTORIA_FRAME.get()) || floor.getValue(FormedBlock.FORMED) != assembled
                    || floor.getValue(FormedBlock.Frame.SECTION) != (assembled && corner
                    ? FormedBlock.Frame.Part.FOOT : FormedBlock.Frame.Part.DECK)) return false;
            if (corner) {
                var post = level.getBlockState(p);
                if (!post.is(Frontier.FACTORIA_FRAME.get()) || post.getValue(FormedBlock.FORMED) != assembled
                        || post.getValue(FormedBlock.Frame.SECTION) != (assembled
                        ? FormedBlock.Frame.Part.POST : FormedBlock.Frame.Part.DECK)
                        || !Block.isShapeFullBlock(post.getCollisionShape(level, p))) return false;
            }
            var roof = level.getBlockState(p.above());
            if (!assembled && x == 0 && z == 0) {
                if (!roof.isAir()) return false;
            } else if (!roof.is(Frontier.FACTORIA_ROOF.get()) || roof.getValue(FormedBlock.FORMED) != assembled
                    || !roof.getValue(FormedBlock.Roof.SECTION).getSerializedName().equals(assembled ? ROOF[z+1][x+1] : "center")
                    || !Block.isShapeFullBlock(roof.getCollisionShape(level, p.above()))) return false;
        }
        return true;
    }

    private static void shot(Scene scene, String name, boolean assembled) {
        scene.until("клиент получил секции " + name, 600, () ->
                matches(Minecraft.getInstance().level, scene.origin().above(5), assembled));
        scene.client("начало съёмки " + name, () -> frames = 0);
        scene.until("кадры после обновления моделей", 600, () -> frames >= 6);
        scene.shot(name);
    }

    private static void start() {
        var scene = new Scene("frontier-pavilion").gui(false);
        NeoForge.EVENT_BUS.addListener(PavilionScene::rendered);
        scene.server("копия старого мира", c -> {
            if (!Scene.inWorld()) throw new IllegalStateException("Нужна копия restart");
            FirstStepsTest.verify(c.level(), FirstStepsTest.core(c.level()));
            StandCalendar.set(c.level(), 6000);
            c.player().removeAllEffects();
        });
        scene.ticks(45);
        scene.server("проверить автоматическое обновление", c -> scene.check("23 части и исходные коллизии",
                matches(c.level(), FirstStepsTest.core(c.level()).getBlockPos(), true)));
        scene.camera(0, 5.5, 0, 4.2, 0, 5);
        shot(scene, "facade", true);
        scene.camera(0, 5.45, 0, 5.7, -34, 24);
        shot(scene, "pavilion", true);
        scene.camera(0, 5.7, 0, 5.6, 148, 48);
        shot(scene, "canopy", true);
        scene.camera(0, 5.45, 0, 5.7, -34, 24);
        scene.server("снять центральный блок навеса", c ->
                c.set(FirstStepsTest.core(c.level()).getBlockPos().above(), Blocks.AIR.defaultBlockState()));
        shot(scene, "disassembled", false);
        scene.server("восстановить центр навеса", c ->
                c.set(FirstStepsTest.core(c.level()).getBlockPos().above(), Frontier.FACTORIA_ROOF.get().defaultBlockState()));
        shot(scene, "reassembled", true);
        scene.server("проверить пересборку", c -> scene.check("все секции восстановлены",
                matches(c.level(), FirstStepsTest.core(c.level()).getBlockPos(), true)));
        scene.start();
    }

    private static void rendered(RenderFrameEvent.Post event) {
        if (Minecraft.getInstance().screen == null) frames++;
    }
}
