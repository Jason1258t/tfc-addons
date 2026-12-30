package ee.extras.computer;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import ee.extras.EeExtras;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitDevice;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.energy.IEnergyStorage;

/** Блок-сущность порта CC: Tweaked. Подключается к плате EE и хранит ссылку на её устройство.
 * Энергия только на чтение (getEnergy/getEnergyCapacity): порт не подаёт и не принимает энергию.
 * Периферия CC реализуется отдельным классом PcbCcPortPeripheral. */
public final class PcbCcPortBlockEntity extends BlockEntity {
    /** Смежная плата, к которой подключен порт (клетка в мире). */
    BlockPos pcbPos;
    /** Кэшированное устройство платы (обновляется при загрузке/смене chunk). */
    PcbCircuitDevice device;
    /** Периферия CC: Tweaked для этого порта. */
    final PcbCcPortPeripheral peripheral = new PcbCcPortPeripheral(this);
    /** Только чтение энергии: порт не является источником или приёмником энергии. */
    private final EnergyStorage energy = new EnergyStorage(0) {
        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            return 0; // порт не выдаёт энергию
        }

        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            return 0; // порт не принимает энергию
        }
    };

    public PcbCcPortBlockEntity(BlockPos pos, BlockState state) {
        super(PcbCcPortRegistration.PCB_CC_PORT_BE.get(), pos, state);
    }

    /** Найти смежную схемную плату по направлению порта и привязаться к её устройству. Вызывается при загрузке. */
    public void refreshDevice(Level level, BlockPos pos) {
        this.pcbPos = null;
        this.device = null;
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        BlockState state = getBlockState();
        BlockPos boardPos = pos.relative(state.getValue(PcbCcPortBlock.FACING));
        if (!level.isLoaded(boardPos)) {
            return;
        }
        if (level.getBlockState(boardPos).getBlock() instanceof PcbCircuitBlock) {
            var dev = DevicesSavedData.load(server).getDevice(boardPos, PcbCircuitDevice.class);
            if (dev != null) {
                this.pcbPos = boardPos;
                this.device = dev;
            }
        }
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        if (level != null && !level.isClientSide) {
            refreshDevice(level, worldPosition);
        }
    }

    /** Устройство платы (или null, если порт не подключён к плате). */
    public PcbCircuitDevice device() {
        return device;
    }

    public IEnergyStorage energy() {
        return energy;
    }

    /* ---------- BlockEntity ---------- */

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = saveWithoutMetadata(registries);
        if (pcbPos != null) {
            tag.putInt("PcbX", pcbPos.getX());
            tag.putInt("PcbY", pcbPos.getY());
            tag.putInt("PcbZ", pcbPos.getZ());
        }
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (pcbPos != null) {
            tag.putInt("PcbX", pcbPos.getX());
            tag.putInt("PcbY", pcbPos.getY());
            tag.putInt("PcbZ", pcbPos.getZ());
        }
    }

    @Override
    public void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
    }
}
