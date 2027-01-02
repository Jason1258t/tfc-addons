package frontier;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A straight dry fitting. The field valve controls withdrawal at the tank. */
public final class IrrigationPipeBlock extends Block {
    private static final MapCodec<IrrigationPipeBlock> CODEC=simpleCodec(IrrigationPipeBlock::new);
    private static final VoxelShape NORTH_SOUTH=Shapes.or(
            box(5,3,0,11,9,16),box(3,0,5,13,3,11),
            box(4,2,2,12,10,4),box(4,2,12,12,10,14));
    private static final VoxelShape EAST_WEST=Shapes.or(
            box(0,3,5,16,9,11),box(5,0,3,11,3,13),
            box(2,2,4,4,10,12),box(12,2,4,14,10,12));

    public IrrigationPipeBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS,Direction.Axis.Z));
    }

    @Override public MapCodec<IrrigationPipeBlock> codec() { return CODEC; }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_AXIS);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var face=context.getClickedFace();
        var axis=face.getAxis().isHorizontal()?face.getAxis():context.getHorizontalDirection().getAxis();
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS,axis);
    }

    @Override protected VoxelShape getShape(BlockState state,BlockGetter world,BlockPos pos,CollisionContext ctx) {
        return state.getValue(BlockStateProperties.HORIZONTAL_AXIS)==Direction.Axis.X?EAST_WEST:NORTH_SOUTH;
    }

    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        return switch (rotation) {
            case CLOCKWISE_90,COUNTERCLOCKWISE_90 -> state.cycle(BlockStateProperties.HORIZONTAL_AXIS);
            default -> state;
        };
    }

    @Override protected boolean skipRendering(BlockState state,BlockState adjacent,Direction side) {
        return state==adjacent && state.getValue(BlockStateProperties.HORIZONTAL_AXIS)==side.getAxis();
    }
}
