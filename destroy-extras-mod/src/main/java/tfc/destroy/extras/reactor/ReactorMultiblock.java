package tfc.destroy.extras.reactor;

import blusunrize.immersiveengineering.api.multiblocks.BlockMatcher;
import blusunrize.immersiveengineering.api.multiblocks.blocks.MultiblockRegistration;
import blusunrize.immersiveengineering.common.blocks.multiblocks.IETemplateMultiblock;
import java.util.List;
import net.minecraft.core.BlockPos;
import tfc.destroy.extras.DestroyExtras;

public final class ReactorMultiblock extends IETemplateMultiblock {
    public final MultiblockRegistration<ReactorLogic.State> registration;
    public static final BlockPos CELL = new BlockPos(1, 0, 1);
    public static final BlockPos POWER = new BlockPos(1, 1, 0);
    private static final BlockMatcher.MatcherPredicate SAME_BLOCK = (expected, found, level, pos) ->
        expected.is(found.getBlock()) ? BlockMatcher.Result.allow(2) : BlockMatcher.Result.DEFAULT;

    ReactorMultiblock(String id, MultiblockRegistration<ReactorLogic.State> registration) {
        super(DestroyExtras.rl("multiblocks/" + id), CELL, CELL, new BlockPos(3, 2, 2), registration, List.of(SAME_BLOCK));
        this.registration = registration;
    }

    @Override public float getManualScale() { return 16; }
}
