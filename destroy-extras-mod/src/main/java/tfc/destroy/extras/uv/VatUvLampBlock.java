package tfc.destroy.extras.uv;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import petrolpark.mc.destroy.core.chemistry.vat.uv.IUVLampBlock;

/** The emitter points into its mounting face. Destroy checks the wall material and accounts for UV. */
public final class VatUvLampBlock extends Block implements IUVLampBlock {
    public static final MapCodec<VatUvLampBlock> CODEC = simpleCodec(VatUvLampBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    public static final BooleanProperty LIT = BlockStateProperties.LIT;

    public VatUvLampBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(LIT, true));
    }

    @Override protected MapCodec<VatUvLampBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LIT);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getClickedFace().getOpposite())
            .setValue(LIT, !context.getLevel().hasNeighborSignal(context.getClickedPos()));
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moving) {
        if (level.isClientSide) return;
        boolean lit = !level.hasNeighborSignal(pos);
        if (lit != state.getValue(LIT)) level.setBlockAndUpdate(pos, state.setValue(LIT, lit));
    }

    @Override
    public float getUVPower(Level level, BlockState state, BlockPos pos, Direction face) {
        return state.getValue(LIT) && face == state.getValue(FACING) ? 100.0F : 0.0F;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case NORTH -> box(1, 2, 0, 15, 14, 5);
            case SOUTH -> box(1, 2, 11, 15, 14, 16);
            case WEST -> box(0, 2, 1, 5, 14, 15);
            case EAST -> box(11, 2, 1, 16, 14, 15);
            case DOWN -> box(1, 0, 2, 15, 5, 14);
            case UP -> box(1, 11, 2, 15, 16, 14);
        };
    }
}
