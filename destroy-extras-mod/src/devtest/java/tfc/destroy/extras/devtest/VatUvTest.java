package tfc.destroy.extras.devtest;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import petrolpark.mc.destroy.core.chemistry.vat.VatControllerBlockEntity;
import petrolpark.mc.destroy.core.chemistry.vat.uv.IUVLampBlock;
import tfc.destroy.extras.DestroyExtras;

/** Uses the actual BlockItem, neighbour updates and the controller's saved UV meter. */
final class VatUvTest {
    static int mount(CommandSourceStack source, BlockPos controller) {
        ServerLevel level = source.getLevel();
        BlockPos center = controller.north(2);
        var player = FakePlayerFactory.getMinecraft(level);
        var hand = InteractionHand.MAIN_HAND;
        var old = player.getItemInHand(hand);
        var lamp = DestroyExtras.UV_LAMP_ITEM.get();
        boolean ok = level.getRecipeManager().byKey(DestroyExtras.rl("vat_uv_lamp")).isPresent();
        try {
            for (Direction side : Direction.values()) {
                BlockPos wall = center.relative(side, 2);
                if (side == Direction.SOUTH) wall = wall.west();
                BlockPos pos = wall.relative(side);
                level.removeBlock(pos, false);
                player.setItemInHand(hand, new ItemStack(lamp));
                var hit = new BlockHitResult(Vec3.atCenterOf(wall).relative(side, 0.5), side, wall, false);
                ok &= lamp.useOn(new UseOnContext(player, hand, hit)).consumesAction();
                ok &= level.getBlockState(pos).is(DestroyExtras.UV_LAMP.get());
                for (Direction ray : Direction.values()) {
                    ok &= IUVLampBlock.getUVPower(level, pos, ray) == (ray == side.getOpposite() ? 100 : 0);
                }
                source.sendSystemMessage(Component.literal("UV " + side + " " + level.getBlockState(pos)
                    + " controller=" + meter(level, controller)));
                // East has a clear window. All other walls must reject light.
                if (side != Direction.EAST) {
                    ok &= meter(level, controller) == 0;
                    level.removeBlock(pos, false);
                } else {
                    ok &= meter(level, controller) == 100;
                    level.setBlockAndUpdate(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    ok &= IUVLampBlock.getUVPower(level, pos, Direction.WEST) == 0;
                }
            }
        } finally {
            player.setItemInHand(hand, old);
        }
        return result(source, ok && meter(level, controller) == 0, "recipe, six mounts, opaque walls, window and cutoff");
    }

    private static float meter(ServerLevel level, BlockPos controller) {
        if (level.getBlockEntity(controller) instanceof VatControllerBlockEntity vat && vat.getVatOptional().isPresent()) {
            return vat.saveWithoutMetadata(level.registryAccess()).getFloat("UVPower");
        }
        return -1;
    }

    static int power(CommandSourceStack source, BlockPos controller, int expected) {
        var level = source.getLevel();
        float uv = meter(level, controller);
        boolean roof = level.getBlockState(controller.north(2).above(4)).is(Blocks.STONE);
        return result(source, roof && uv == expected, "roof=" + roof + " UVPower=" + uv + " expected=" + expected);
    }

    private static int result(CommandSourceStack source, boolean ok, String label) {
        source.sendSystemMessage(Component.literal("DESTROYEXTRATEST " + (ok ? "PASS " : "FAIL ") + label));
        return ok ? 1 : 0;
    }
}
