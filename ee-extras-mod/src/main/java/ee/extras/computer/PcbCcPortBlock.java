package ee.extras.computer;

import ee.extras.EeExtras;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Порт платы CC: Tweaked — блок, подключается к плате EE и экспортирует её шину L3 как периферию компьютера CC. */
public final class PcbCcPortBlock extends Block {
    public static final DirectionProperty FACING = DirectionProperty.create("facing", Direction.Plane.HORIZONTAL);

    /** Тип блок-сущности, устанавливается при регистрации в PcbCcPortRegistration. */
    public static net.minecraft.world.level.block.entity.BlockEntityType<? extends PcbCcPortBlockEntity> BE_TYPE;

    private static final VoxelShape SHAPE = Shapes.box(0, 0, 0, 1, 0.125, 1);

    public PcbCcPortBlock() {
        super(EeExtras.metal());
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            net.minecraft.world.phys.BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof PcbCcPortBlockEntity be) {
            if (be.device == null) {
                be.refreshDevice(level, pos);
                if (be.device == null) {
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                            "Порт не подключён к плате EE"), true);
                } else {
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                            "Порт подключён к плате EE"), true);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING);
    }
}
