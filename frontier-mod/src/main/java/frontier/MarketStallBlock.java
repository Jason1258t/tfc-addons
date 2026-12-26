package frontier;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.jetbrains.annotations.Nullable;

/** Прилавок торговца с направлением лицевой стороны. */
public class MarketStallBlock extends HorizontalDirectionalBlock {
    public static final MapCodec<MarketStallBlock> CODEC = simpleCodec(MarketStallBlock::new);

    @Override
    public MapCodec<MarketStallBlock> codec() {
        return CODEC;
    }

    public MarketStallBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving) {
        if (!level.isClientSide && !state.is(newState.getBlock()) && state.is(Frontier.MARKET_STALL.get())
                && level instanceof ServerLevel serverLevel) {
            MarketStallRegistry registry = MarketStallRegistry.get(serverLevel);
            MarketStallRegistry.StallClaim claim = registry.claimAt(pos);
            if (claim != null) {
                registry.releaseExact(claim);
                if (serverLevel.getBlockEntity(claim.corePos()) instanceof FactoriaCoreBlockEntity core) {
                    VisitorLifecycle.onStallBroken(serverLevel, core, claim.npc());
                }
            }
        }
        super.onRemove(state, level, pos, newState, moving);
    }
}
