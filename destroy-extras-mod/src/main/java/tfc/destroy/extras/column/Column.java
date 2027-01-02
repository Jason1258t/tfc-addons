package tfc.destroy.extras.column;

import blusunrize.immersiveengineering.api.multiblocks.BlockMatcher;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import blusunrize.immersiveengineering.api.multiblocks.blocks.MultiblockRegistration;
import blusunrize.immersiveengineering.common.blocks.multiblocks.IETemplateMultiblock;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import org.apache.commons.lang3.mutable.MutableObject;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.electrolyzer.ExtrasMultiblockBuilder;

/** Контроллер на передней стенке. Горелка ставится под центром основания. */
public final class Column extends IETemplateMultiblock {
    public static final BlockPos CELL = new BlockPos(1, 0, 2);
    public static final BlockPos HEATER = new BlockPos(1, -1, 1);
    public static Column TOWER;
    public final MultiblockRegistration<ColumnLogic.State> registration;

    private static final BlockMatcher.MatcherPredicate SAME_BLOCK = (expected, found, level, pos) ->
        expected.is(found.getBlock()) ? BlockMatcher.Result.allow(2) : BlockMatcher.Result.DEFAULT;

    private Column(MultiblockRegistration<ColumnLogic.State> registration) {
        super(DestroyExtras.rl("multiblocks/column"), CELL, CELL, new BlockPos(3, 6, 3),
            registration, List.of(SAME_BLOCK));
        this.registration = registration;
    }

    private static BlockBehaviour.Properties properties() {
        return BlockBehaviour.Properties.of().strength(3, 15).sound(SoundType.METAL).requiresCorrectToolForDrops();
    }

    public static void register(IEventBus bus) {
        var controller = DestroyExtras.BLOCKS.register("column_controller", () -> new Block(properties()));
        DestroyExtras.ITEMS.registerSimpleBlockItem(controller);
        var ref = new MutableObject<Column>();
        var tower = new ExtrasMultiblockBuilder<>(new ColumnLogic(), "column")
            .notMirrored().structure(ref::getValue).defaultBEs(DestroyExtras.BLOCK_ENTITIES)
            .defaultBlock(DestroyExtras.BLOCKS, DestroyExtras.ITEMS, properties().noOcclusion()).build();
        TOWER = new Column(tower);
        ref.setValue(TOWER);
        MultiblockHandler.registerMultiblock(TOWER);
    }

    @Override public float getManualScale() { return 9; }
}
