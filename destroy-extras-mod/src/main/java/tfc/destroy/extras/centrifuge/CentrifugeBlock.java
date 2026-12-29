package tfc.destroy.extras.centrifuge;

import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.base.SimpleElectricalDeviceBlock;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import tfc.destroy.bridge.electric.BridgeDevices;
import tfc.destroy.bridge.electric.ProcessPowerDevice;

public final class CentrifugeBlock extends SimpleElectricalDeviceBlock<ProcessPowerDevice> implements EntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    CentrifugeBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override public SimulatedDeviceType<ProcessPowerDevice> getDevice() { return BridgeDevices.PROCESS_POWER.get(); }

    @Override public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        return Map.of(ProcessPowerDevice.PLUS, node(state, 2.25), ProcessPowerDevice.MINUS, node(state, -2.25));
    }

    @Override public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int node) {
        return getNodePositions(level, pos, state).get(node);
    }

    private static Vec3 node(BlockState state, double offset) {
        Direction front = state.getValue(FACING);
        return new Vec3(.5, 2.57 / 16, .5)
            .relative(front.getOpposite(), 8.75 / 16)
            .relative(front.getClockWise(), offset / 16);
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override public BlockState getRotatedBlockState(BlockState state, Direction axis) {
        return rotate(state, Rotation.CLOCKWISE_90);
    }

    @Override public void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        super.onPlace(state, level, pos, old, moved);
        if (old.is(this) && state.getValue(FACING) != old.getValue(FACING)) level.invalidateCapabilities(pos);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CentrifugeBlockEntity(pos, state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide || type != Centrifuge.ENTITY.get()) return null;
        return (l, p, s, entity) -> ((CentrifugeBlockEntity) entity).tick();
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof CentrifugeBlockEntity centrifuge)
            player.displayClientMessage(centrifuge.description(), false);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
