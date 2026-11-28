package frontier;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.jetbrains.annotations.Nullable;

/** Контроллер фактории; учёт и GUI подключаются следующим этапом MVP. */
public class FactoriaCoreBlock extends HorizontalDirectionalBlock {
    public static final MapCodec<FactoriaCoreBlock> CODEC = simpleCodec(FactoriaCoreBlock::new);
    public static final BooleanProperty FORMED = FormedBlock.FORMED;

    @Override
    public MapCodec<FactoriaCoreBlock> codec() {
        return CODEC;
    }

    public FactoriaCoreBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(FORMED, false));
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, FORMED);
    }
}
