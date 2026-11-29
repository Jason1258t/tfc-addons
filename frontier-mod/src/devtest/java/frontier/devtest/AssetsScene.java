package frontier.devtest;

import frontier.FactoriaCoreBlock;
import frontier.FormedBlock;
import frontier.Frontier;
import frontier.MarketStallBlock;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.Direction;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import tfc.stand.scene.Scene;

@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT)
public final class AssetsScene {
    private static boolean started;

    @SubscribeEvent
    public static void open(ScreenEvent.Init.Post event) {
        if (started || !Scene.requested("frontier-assets") || !(event.getScreen() instanceof TitleScreen)) return;
        started = true;
        Scene scene = new Scene("frontier-assets").area(18, 10).gui(false);
        scene.server("собрать факторию и лавки", c -> {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    c.set(c.at(x, 0, z), Frontier.FACTORIA_FRAME.get().defaultBlockState().setValue(FormedBlock.FORMED, true));
                    c.set(c.at(x, 2, z), Frontier.FACTORIA_ROOF.get().defaultBlockState().setValue(FormedBlock.FORMED, true));
                }
            }
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                c.set(c.at(direction.getStepX(), 1, direction.getStepZ()),
                        Frontier.FACTORIA_FRAME.get().defaultBlockState().setValue(FormedBlock.FORMED, true));
            }
            c.set(c.at(0, 1, 0), Frontier.FACTORIA_CORE.get().defaultBlockState()
                    .setValue(FactoriaCoreBlock.FACING, Direction.SOUTH).setValue(FormedBlock.FORMED, true));
            int i = 0;
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                int x = 6 + i * 3;
                c.set(c.at(x, 0, 0), Frontier.MARKET_STALL.get().defaultBlockState()
                        .setValue(MarketStallBlock.FACING, direction));
                c.set(c.at(x, 0, 3), Frontier.FACTORIA_FRAME.get().defaultBlockState()
                        .setValue(FormedBlock.FORMED, false));
                i++;
            }
            scene.check("фактория и четыре поворота лавки установлены", true);
        });
        scene.camera(0, 1.2, 0, 9, -25, 18).shot("factoria-formed");
        scene.camera(11, 1, 1, 9, 180, 8).shot("stalls-and-frames").start();
    }
}
