package ee.extras.pcb;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class PcbCircuitBlockEntity extends BlockEntity {
    private ItemStack board = ItemStack.EMPTY;
    private ItemStack eeprom = ItemStack.EMPTY;
    /** Синхронизированная копия исходника для редактора. CPU загружает программу из чипа. */
    private String programSource = "";
    private VoxelShape shape;
    private Direction shapeFace;
    private long litIndicators;
    private long controlStates;
    private int[] controlPositions = new int[0];
    private String[] displayLines = emptyDisplayLines();
    private int[] displayCursor = new int[2];
    private java.util.BitSet caps = new java.util.BitSet(PcbTopology.CELLS);
    /** Состояние процессоров из NBT чанка, ещё не переданное устройству платы. */
    private CompoundTag pendingCpuNbt;

    private static String[] emptyDisplayLines() {
        String[] lines = new String[PcbCircuitDevice.DISPLAY_ROWS];
        java.util.Arrays.fill(lines, "");
        return lines;
    }

    private static String[] normalizedDisplayLines(String[] lines) {
        String[] normalized = emptyDisplayLines();
        if (lines != null) {
            for (int row = 0; row < Math.min(normalized.length, lines.length); row++) {
                normalized[row] = lines[row] == null ? "" : lines[row];
            }
        }
        return normalized;
    }

    CompoundTag topology() {
        return board.get(PcbItems.PCB_TOPOLOGY.get());
    }

    VoxelShape shape() {
        Direction face = getBlockState().getValue(PcbCircuitBlock.FACING);
        if (shape == null || shapeFace != face) {
            shapeFace = face;
            shape = Shapes.empty();
            CompoundTag topology = topology();
            if (topology == null) return shape;
            int[] definitions = topology.getIntArray(PcbWiring.KEY);
            for (int cell = 0; cell < PcbTopology.CELLS; cell++) {
                if (PcbTopology.cut(topology, cell)) continue;
                int x = cell % PcbTopology.SIZE;
                int z = cell / PcbTopology.SIZE;
                shape = Shapes.or(shape,
                        Block.box(x, 0, z, x + 1, 1, z + 1));
                if (PcbTopology.get(topology, 0, cell) == PcbTopology.TERMINAL)
                    shape = Shapes.or(shape, Block.box(x, 1, z, x + 1, 2, z + 1));
                for (int layer = 0; layer < PcbTopology.level(topology); layer++) {
                    int owner = PcbFootprint.owner(definitions, layer, cell);
                    if (owner >= 0) {
                        int height = (PcbModules.get(definitions[owner]).adjustable() || PcbModules.get(definitions[owner]).timed()) ? 3 : hasCap(cell) ? 4 : 2;
                        shape = Shapes.or(shape, Block.box(x, 1, z, x + 1, height, z + 1));
                        break;
                    }
                }
            }
            shape = PcbCircuitBlock.mountedShape(shape, face);
        }
        return shape;
    }

    public PcbCircuitBlockEntity(BlockPos pos, BlockState state) {
        super(PcbItems.CIRCUIT_BE.get(), pos, state);
    }

    /** Установить исходный код программы L3 на плате. */
    void setProgramSource(String source) {
        this.programSource = source == null ? "" : source;
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    /** Исходный код программы L3 на плате. */
    String programSource() {
        return programSource;
    }

    /** Предмет ПЗУ, установленный на плате (может быть пустым). */
    ItemStack eeprom() {
        return eeprom;
    }

    void setBoard(ItemStack stack) {
        board = stack.copyWithCount(1);
        // Переносим исходник в предмет только при демонтаже, иначе он устареет после записи.
        board.remove(PcbItems.EEPROM_SOURCE.get());
        shape = null;
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    void setEeprom(ItemStack stack) {
        eeprom = stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1);
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    int[] positionedContacts() {
        var topology = board.get(PcbItems.PCB_TOPOLOGY.get());
        return PcbTopology.positionedContacts(topology) ? PcbTopology.contacts(topology) : null;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = saveWithoutMetadata(registries);
        tag.putLong("LitIndicators", litIndicators);
        tag.putLong("ControlStates", controlStates);
        tag.putIntArray("ControlPositions", controlPositions);
        if (level instanceof ServerLevel serverLevel) {
            var device = DevicesSavedData.load(serverLevel).getDevice(worldPosition, PcbCircuitDevice.class);
            if (device != null) {
                displayLines = device.displayLines();
                displayCursor = device.displayCursor();
            }
        }
        ListTag display = new ListTag();
        for (String line : displayLines) display.add(StringTag.valueOf(line));
        tag.put("L3Display", display);
        tag.putIntArray("L3DisplayCursor", displayCursor);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    void setBlownFuses(long mask) {
        CompoundTag topology = board.get(PcbItems.PCB_TOPOLOGY.get());
        if (topology == null) return;
        CompoundTag copy = topology.copy();
        copy.putLong("BlownFuses", mask);
        board.set(PcbItems.PCB_TOPOLOGY.get(), copy);
        setChanged();
    }

    int controlAt(int cell) {
        var topology = topology();
        return topology == null ? -1 : controlAt(cell, topology.getIntArray(PcbWiring.KEY));
    }

    private static int controlAt(int cell, int[] definitions) {
        if (cell < 0 || cell >= PcbTopology.CELLS) return -1;
        for (int layer = PcbTopology.MAX_LAYERS - 1; layer >= 0; layer--) {
            int index = PcbFootprint.owner(definitions, layer, cell);
            if (index < 0) continue;
            int type = PcbWiring.type(definitions[index]);
            return PcbModules.ALL[type].input() ? index : -1;
        }
        return -1;
    }

    boolean adjustable(int index) { return PcbModules.get(topology().getIntArray(PcbWiring.KEY)[index]).adjustable(); }

    boolean acceptsCap(int index) {
        var kind = PcbModules.get(topology().getIntArray(PcbWiring.KEY)[index]).kind();
        return kind == PcbCircuitDevice.Kind.BUTTON || kind == PcbCircuitDevice.Kind.SWITCH;
    }

    int controlPosition(int ordinal) { return ordinal < controlPositions.length ? controlPositions[ordinal] : 50; }

    boolean isSwitch(int index) {
        return PcbWiring.type(topology().getIntArray(PcbWiring.KEY)[index]) == 3;
    }

    int componentOrdinal(int index) {
        return PcbWiring.componentOrdinal(topology().getIntArray(PcbWiring.KEY), index);
    }

    boolean hasCap(int cell) {
        int index = controlAt(cell);
        return index >= 0 && caps.get(index % PcbTopology.CELLS);
    }

    void addCap(int cell) {
        int index = controlAt(cell);
        if (index < 0) return;
        caps.set(index % PcbTopology.CELLS);
        shape = null;
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    void addCapDrops(java.util.List<ItemStack> drops) {
        for (int cell = caps.nextSetBit(0); cell >= 0; cell = caps.nextSetBit(cell + 1)) {
            int index = controlAt(cell);
            if (index >= 0) drops.add(isSwitch(index) ? PcbItems.SWITCH_CAP.toStack() : PcbItems.BUTTON_CAP.toStack());
        }
    }

    void setVisualStates(long indicators, long controls, int[] positions) {
        if (litIndicators == indicators && controlStates == controls && java.util.Arrays.equals(controlPositions, positions)) return;
        litIndicators = indicators;
        controlStates = controls;
        controlPositions = positions.clone();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** Клиентская копия видимого буфера дисплея; пустые строки означают погашенный экран. */
    String[] getDisplayLines() {
        return displayLines.clone();
    }

    int[] getDisplayCursor() {
        return displayCursor.clone();
    }

    void setDisplayState(String[] lines, int[] cursor) {
        String[] nextLines = normalizedDisplayLines(lines);
        int[] nextCursor = cursor != null && cursor.length >= 2 ? new int[]{cursor[0], cursor[1]} : new int[2];
        if (java.util.Arrays.equals(displayLines, nextLines) && java.util.Arrays.equals(displayCursor, nextCursor)) return;
        displayLines = nextLines;
        displayCursor = nextCursor;
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    boolean controlActive(int ordinal) {
        return (controlStates & (1L << ordinal)) != 0;
    }

    long indicatorSections(int ordinal, int count) { return (litIndicators >>> ordinal) & ((1L << count) - 1); }

    boolean indicatorLit(int ordinal) {
        return (litIndicators & (1L << ordinal)) != 0;
    }

    ItemStack board() {
        return board.copy();
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        shape = null;
        litIndicators = tag.getLong("LitIndicators");
        controlStates = tag.getLong("ControlStates");
        controlPositions = tag.getIntArray("ControlPositions");
        displayLines = emptyDisplayLines();
        ListTag display = tag.getList("L3Display", Tag.TAG_STRING);
        for (int row = 0; row < Math.min(displayLines.length, display.size()); row++) {
            displayLines[row] = display.getString(row);
        }
        int[] savedCursor = tag.getIntArray("L3DisplayCursor");
        displayCursor = savedCursor.length >= 2
                ? new int[]{Math.clamp(savedCursor[0], 0, PcbCircuitDevice.DISPLAY_ROWS - 1),
                        Math.clamp(savedCursor[1], 0, PcbCircuitDevice.DISPLAY_MAX_COLS)}
                : new int[2];
        caps = java.util.BitSet.valueOf(tag.getLongArray("Caps"));
        board = ItemStack.parseOptional(registries, tag.getCompound("Board"));
        eeprom = ItemStack.parseOptional(registries, tag.getCompound("Eeprom"));
        programSource = tag.getString("ProgramSource");
        // При загрузке чанка NBT читается до присвоения уровня (LevelChunk.promotePendingBlockEntity):
        // состояние процессоров запоминается и передаётся устройству в setLevel.
        pendingCpuNbt = null;
        for (String key : tag.getAllKeys()) {
            if (!key.startsWith("Cpu")) continue;
            if (pendingCpuNbt == null) pendingCpuNbt = new CompoundTag();
            pendingCpuNbt.put(key, tag.get(key));
        }
        attachCpus();
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        attachCpus();
    }

    /** Передать устройству платы программу из ПЗУ и сохранённое состояние процессоров — один раз, когда уровень известен. */
    private void attachCpus() {
        if (pendingCpuNbt == null || level == null) return;
        CompoundTag saved = pendingCpuNbt;
        pendingCpuNbt = null;
        if (level.isClientSide()) return;
        var device = DevicesSavedData.load((ServerLevel) level).getDevice(worldPosition, PcbCircuitDevice.class);
        if (device != null) device.loadAllCpuNbt(saved, this);
        else pendingCpuNbt = saved; // устройства ещё нет: состояние дождётся следующего setLevel
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (!board.isEmpty()) tag.put("Board", board.save(registries));
        if (!eeprom.isEmpty()) tag.put("Eeprom", eeprom.save(registries));
        if (!programSource.isEmpty()) tag.putString("ProgramSource", programSource);
        if (!caps.isEmpty()) tag.putLongArray("Caps", caps.toLongArray());
        if (level != null && !level.isClientSide) {
            var device = DevicesSavedData.load((ServerLevel) level).getDevice(worldPosition, PcbCircuitDevice.class);
            if (device != null) device.saveAllCpuNbt(tag);
        }
    }
}
