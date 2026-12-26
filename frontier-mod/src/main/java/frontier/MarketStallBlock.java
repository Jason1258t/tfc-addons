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
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.jetbrains.annotations.Nullable;

/** Прилавок торговца с направлением лицевой стороны. */
public class MarketStallBlock extends HorizontalDirectionalBlock {
    public static final BooleanProperty SYSTEM = BooleanProperty.create("system");
    public static final MapCodec<MarketStallBlock> CODEC = simpleCodec(MarketStallBlock::new);

    @Override
    public MapCodec<MarketStallBlock> codec() {
        return CODEC;
    }

    public MarketStallBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(SYSTEM, false));
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, SYSTEM);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving) {
        if (!level.isClientSide && !state.is(newState.getBlock()) && state.is(Frontier.MARKET_STALL.get())
                && state.getValue(SYSTEM) && level instanceof ServerLevel serverLevel) {
            MarketStallRegistry registry = MarketStallRegistry.get(serverLevel);
            MarketStallRegistry.StallClaim claim = registry.claimAt(pos);
            if (claim != null) {
                registry.releaseExact(claim);
                var recovery = VisitorRecoveryRegistry.get(serverLevel);
                var intent = recovery.get(claim.npc());
                if (intent != null && intent.id().owner().equals(claim.owner()) && intent.id().core().equals(claim.corePos())
                        && intent.id().dimension().equals(claim.dimension()) && pos.equals(intent.stall())) {
                    recovery.markRetiring(intent.id());
                }
                if (serverLevel.hasChunkAt(claim.corePos()) && serverLevel.getBlockEntity(claim.corePos()) instanceof FactoriaCoreBlockEntity core
                        && claim.owner().equals(core.owner()) && claim.dimension().equals(serverLevel.dimension().location().toString())) {
                    VisitorLifecycle.onStallBroken(serverLevel, core, claim.npc());
                }
            }
        }
        super.onRemove(state, level, pos, newState, moving);
    }
}
