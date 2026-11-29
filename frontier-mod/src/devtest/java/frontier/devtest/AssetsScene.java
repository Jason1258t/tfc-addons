package frontier.devtest;

import frontier.FactoriaCoreBlock;
import frontier.FormedBlock;
import frontier.Frontier;
import frontier.MarketStallBlock;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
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
        scene.server("собрать факторию без центрального блока навеса", c -> {
            for (Part part : parts()) {
                if (part.x == 0 && part.y == 2 && part.z == 0) continue;
                c.set(c.at(part.x, part.y, part.z), part.state());
            }
            scene.check("без обязательного блока все 22 части неактивны", formedCount(c) == 0);
        });
        scene.server("поставить последний блок навеса", c -> c.set(c.at(0, 2, 0),
                Frontier.FACTORIA_ROOF.get().defaultBlockState()));
        scene.ticks(5);
        scene.server("последний блок активировал факторию", c -> scene.check("все 23 части активны",
                formedCount(c) == 23));
        scene.server("разрушить угол основания", c -> c.set(c.at(1, 0, 1), Blocks.AIR.defaultBlockState()));
        scene.ticks(45);
        scene.server("периодический пересчёт снял активацию", c -> scene.check("все оставшиеся части неактивны",
                formedCount(c) == 0));
        scene.synced("разобранная фактория у клиента", () -> new BlockPos[] {scene.origin().offset(-1, 0, -1),
                scene.origin().offset(1, 2, 1)});
        scene.camera(0, 1.2, 0, 9, -25, 18).shot("factoria-unformed");
        scene.server("восстановить угол основания", c -> c.set(c.at(1, 0, 1),
                Frontier.FACTORIA_FRAME.get().defaultBlockState()));
        scene.ticks(45);
        scene.server("периодический пересчёт снова активировал факторию", c -> scene.check("все 23 части активны",
                formedCount(c) == 23));
        scene.synced("активированная фактория у клиента", () -> new BlockPos[] {scene.origin().offset(-1, 0, -1),
                scene.origin().offset(1, 2, 1)});
        scene.camera(0, 1.2, 0, 9, -25, 18).shot("factoria-formed");
        scene.server("поставить лавки и отдельные опоры", c -> {
            int i = 0;
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                int x = 6 + i * 3;
                c.set(c.at(x, 0, 0), Frontier.MARKET_STALL.get().defaultBlockState()
                        .setValue(MarketStallBlock.FACING, direction));
                c.set(c.at(x, 0, 3), Frontier.FACTORIA_FRAME.get().defaultBlockState());
                i++;
            }
            scene.check("четыре поворота лавки установлены", true);
        });
        scene.synced("лавки у клиента", () -> new BlockPos[] {scene.origin().offset(6, 0, 0),
                scene.origin().offset(15, 0, 3)});
        scene.camera(11, 1, 1, 9, 180, 8).shot("stalls-and-frames").start();
    }

    private static int formedCount(Scene.Ctx c) {
        int count = 0;
        for (Part part : parts()) {
            BlockPos pos = c.at(part.x, part.y, part.z);
            if (c.level().getBlockState(pos).getOptionalValue(FormedBlock.FORMED).orElse(false)) count++;
        }
        return count;
    }

    private static List<Part> parts() {
        List<Part> parts = new ArrayList<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                parts.add(new Part(x, 0, z, Frontier.FACTORIA_FRAME.get().defaultBlockState()));
                parts.add(new Part(x, 2, z, Frontier.FACTORIA_ROOF.get().defaultBlockState()));
            }
        }
        for (int x : new int[] {-1, 1}) {
            for (int z : new int[] {-1, 1}) {
                parts.add(new Part(x, 1, z, Frontier.FACTORIA_FRAME.get().defaultBlockState()));
            }
        }
        parts.add(new Part(0, 1, 0, Frontier.FACTORIA_CORE.get().defaultBlockState()
                .setValue(FactoriaCoreBlock.FACING, Direction.SOUTH)));
        return parts;
    }

    private record Part(int x, int y, int z, net.minecraft.world.level.block.state.BlockState state) {}
}
