package tfc.destroy.extras.metallurgy;

import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.base.SimpleElectricalDeviceBlock;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import tfc.destroy.bridge.electric.BridgeDevices;
import tfc.destroy.bridge.electric.ProcessPowerDevice;

/** Два EE-контакта; жидкостные и предметные порты задаются capability блока-сущности. */
public final class MetallurgicalProcessorBlock extends SimpleElectricalDeviceBlock<ProcessPowerDevice> implements EntityBlock {
    private static final Map<Integer, Vec3> NODES = Map.of(
        ProcessPowerDevice.PLUS, new Vec3(0.4, 0.5, 0.5), ProcessPowerDevice.MINUS, new Vec3(0.6, 0.5, 0.5));
    public MetallurgicalProcessorBlock(Properties properties) { super(properties); }
    @Override public SimulatedDeviceType<ProcessPowerDevice> getDevice() { return BridgeDevices.PROCESS_POWER.get(); }
    @Override public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) { return NODES; }
    @Override public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int node) { return NODES.get(node); }
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()
            || !(level.getBlockEntity(pos) instanceof MetallurgicalProcessorBlockEntity processor))
            return InteractionResult.PASS;
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide) {
                processor.setAutomationEnabled(!processor.automationEnabled());
                player.displayClientMessage(processor.automationEnabled()
                    ? Component.translatable("goggles.destroy_extras.metallurgy.protected")
                    : Component.translatable("goggles.destroy_extras.metallurgy.shared"), true);
            }
        } else if (processor.automationEnabled() && !processor.items.getStackInSlot(2).isEmpty()) {
            if (!level.isClientSide)
                player.getInventory().placeItemBackInInventory(processor.items.extractItem(2, 1, false));
        } else return InteractionResult.PASS;
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new MetallurgicalProcessorBlockEntity(pos, state); }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : (l, p, s, e) -> { if (e instanceof MetallurgicalProcessorBlockEntity processor) processor.tick(); };
    }
}
