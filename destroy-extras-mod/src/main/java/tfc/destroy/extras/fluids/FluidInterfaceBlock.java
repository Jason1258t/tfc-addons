package tfc.destroy.extras.fluids;

import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.base.SimpleElectricalDeviceBlock;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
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
import tfc.destroy.extras.DestroyExtras;

/** Панель смотрит на игрока; клеммы сзади, вход под бирюзовой колбой, выход под оранжевой. */
public final class FluidInterfaceBlock extends SimpleElectricalDeviceBlock<ProcessPowerDevice> implements EntityBlock, IWrenchable {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public FluidInterfaceBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }
    @Override public SimulatedDeviceType<ProcessPowerDevice> getDevice() { return BridgeDevices.PROCESS_POWER.get(); }
    @Override public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        return Map.of(ProcessPowerDevice.PLUS, node(state, 10.25 / 16), ProcessPowerDevice.MINUS, node(state, 5.75 / 16));
    }
    private static Vec3 node(BlockState state, double x) {
        Vec3 v = new Vec3(x - .5, 5.25 / 16, 16.75 / 16 - .5);
        int turns = switch (state.getValue(FACING)) { case EAST -> 1; case SOUTH -> 2; case WEST -> 3; default -> 0; };
        for (int i = 0; i < turns; i++) v = new Vec3(-v.z, v.y, v.x);
        return v.add(.5, 0, .5);
    }
    @Override public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int node) { return getNodePositions(level, pos, state).get(node); }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { super.createBlockStateDefinition(builder); builder.add(FACING); }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) { return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite()); }
    @Override protected BlockState rotate(BlockState state, Rotation rotation) { return state.setValue(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override protected BlockState mirror(BlockState state, Mirror mirror) { return state.rotate(mirror.getRotation(state.getValue(FACING))); }
    @Override public BlockState getRotatedBlockState(BlockState state, Direction axis) { return state.setValue(FACING, state.getValue(FACING).getClockWise()); }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new FluidInterfaceBlockEntity(pos, state); }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide || type != DestroyExtras.FLUID_INTERFACE_BE.get()) return null;
        return (l, p, s, entity) -> ((FluidInterfaceBlockEntity) entity).tick();
    }
    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof FluidInterfaceBlockEntity device) {
            int discarded = device.discardRemainder();
            if (discarded > 0) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("fluid_interface.destroy_extras.discarded", discarded), false);
            } else {
                device.seal();
                player.displayClientMessage(device.description(), false);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
