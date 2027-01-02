package frontier.devtest;

import frontier.FactoriaCoreBlockEntity;
import frontier.FormedBlock;
import frontier.Frontier;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Автономная серверная проверка механики: ./gradlew runServer -PfrontierActivationTest. */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.DEDICATED_SERVER)
public final class ActivationServerTest {
    private static final BlockPos CORE = new BlockPos(0, 100, 0);
    private static MinecraftServer server;
    private static int tick;
    private static int stage;

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        if (!Boolean.getBoolean("frontier.activation.test")) return;
        server = event.getServer();
        ServerLevel level = server.overworld();
        level.setChunkForced(0, 0, true);
        for (BlockPos pos : BlockPos.betweenClosed(CORE.offset(-2, -2, -2), CORE.offset(2, 2, 2))) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        System.out.println("FRONTIER TEST START");
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (server == null || event.getServer() != server) return;
        tick++;
        ServerLevel level = server.overworld();
        try {
            if (stage == 0 && tick == 20) {
                build(level, false);
                check("без последнего блока фактория неактивна", formedCount(level) == 0);
                stage++;
            } else if (stage == 1 && tick == 22) {
                level.setBlock(CORE.above(), Frontier.FACTORIA_ROOF.get().defaultBlockState(), Block.UPDATE_ALL);
                check("последний блок активировал 23 части", formedCount(level) == 23);
                stage++;
            } else if (stage == 2 && tick == 24) {
                level.setBlock(CORE.offset(1, -1, 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                stage++;
            } else if (stage == 3 && tick == 90) {
                check("разрушение отключило все части за 40 тиков", formedCount(level) == 0);
                level.setBlock(CORE.offset(1, -1, 1), Frontier.FACTORIA_FRAME.get().defaultBlockState(), Block.UPDATE_ALL);
                stage++;
            } else if (stage == 4 && tick == 140) {
                check("восстановление повторно активировало 23 части", formedCount(level) == 23);
                level.setBlock(CORE.offset(1, 0, 0), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                stage++;
            } else if (stage == 5 && tick == 190) {
                check("занятая пустая клетка среднего слоя ломает сборку", formedCount(level) == 0);
                level.setBlock(CORE.offset(1, 0, 0), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                stage++;
            } else if (stage == 6 && tick == 240) {
                check("освобождение клетки среднего слоя возвращает сборку", formedCount(level) == 23);
                level.setBlock(CORE.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                var player = FakePlayerFactory.getMinecraft(level);
                player.setShiftKeyDown(true);
                level.getBlockState(CORE).useWithoutItem(level, player,
                        new BlockHitResult(Vec3.atCenterOf(CORE), Direction.UP, CORE, false));
                player.setShiftKeyDown(false);
                check("Shift+ПКМ пересчитал повреждённую схему", formedCount(level) == 0);
                level.setBlock(CORE, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                check("разрушение ядра сняло formed с остатков", formedCount(level) == 0);
                finish(true);
            }
        } catch (Throwable error) {
            error.printStackTrace();
            finish(false);
        }
    }

    private static void build(ServerLevel level, boolean complete) {
        List<AssetsPart> parts = AssetsPart.create();
        for (AssetsPart part : parts) {
            if (!complete && part.pos.equals(CORE.above())) continue;
            level.setBlock(part.pos, part.state, Block.UPDATE_ALL);
        }
    }

    private static int formedCount(ServerLevel level) {
        int count = 0;
        for (AssetsPart part : AssetsPart.create()) {
            if (level.getBlockState(part.pos).getOptionalValue(FormedBlock.FORMED).orElse(false)) count++;
        }
        return count;
    }

    private static void check(String name, boolean ok) {
        System.out.println("FRONTIER TEST " + (ok ? "OK " : "FAIL ") + name);
        if (!ok) throw new IllegalStateException(name);
    }

    private static void finish(boolean ok) {
        if (server == null) return;
        System.out.println("FRONTIER TEST END " + (ok ? "PASS" : "FAIL"));
        server.halt(false);
        server = null;
    }

    private record AssetsPart(BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        static List<AssetsPart> create() {
            java.util.ArrayList<AssetsPart> parts = new java.util.ArrayList<>();
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    parts.add(new AssetsPart(CORE.offset(x, -1, z), Frontier.FACTORIA_FRAME.get().defaultBlockState()));
                    parts.add(new AssetsPart(CORE.offset(x, 1, z), Frontier.FACTORIA_ROOF.get().defaultBlockState()));
                }
            }
            for (int x : new int[] {-1, 1}) {
                for (int z : new int[] {-1, 1}) {
                    parts.add(new AssetsPart(CORE.offset(x, 0, z), Frontier.FACTORIA_FRAME.get().defaultBlockState()));
                }
            }
            parts.add(new AssetsPart(CORE, Frontier.FACTORIA_CORE.get().defaultBlockState()));
            return parts;
        }
    }
}
