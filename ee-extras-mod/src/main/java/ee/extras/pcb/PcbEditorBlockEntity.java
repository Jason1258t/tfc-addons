package ee.extras.pcb;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerListener;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Состояние чертёжного стола: один лист/чертёж и редактируемая топология. */
public class PcbEditorBlockEntity extends BlockEntity implements MenuProvider, Container, ContainerListener {
    private static final int LIBRARY_MAX_NAME = 40;
    private static final String LIBRARY_KEY = "Library";
    private static final String LIBRARY_NAME = "Name";
    private static final String LIBRARY_TOPOLOGY = "Topology";
    private static final String LIBRARY_FIRST = "First";
    private static final String LIBRARY_LAST = "Last";
    private final SimpleContainer items = new SimpleContainer(1);
    private CompoundTag topology = PcbTopology.create(1);
    /** Локальная библиотека именованных шаблонов участков: имя → (топология участка, первый, последний). Только сервер. */
    private final Map<String, LibraryEntry> library = new LinkedHashMap<>();

    /** Запись библиотеки: топология участка и границы выделения в исходном проекте. */
    public record LibraryEntry(CompoundTag topology, int first, int last) {}

    public PcbEditorBlockEntity(BlockPos pos, BlockState state) {
        super(PcbItems.EDITOR_BE.get(), pos, state);
        items.addListener(this);
    }

    public void open(ServerPlayer player) {
        player.openMenu(this, buf -> buf.writeBlockPos(worldPosition));
    }

    public CompoundTag topology() {
        return topology;
    }

    public void setCell(int layer, int cell, int value) {
        int owner = PcbFootprint.owner(topology, layer, cell);
        if (owner >= 0) {
            if (value != PcbTopology.EMPTY) return;
            PcbTopology.set(topology, layer, owner % PcbTopology.CELLS, PcbTopology.EMPTY);
        } else {
            PcbTopology.set(topology, layer, cell, value);
        }
        sync();
    }

    public boolean setPart(int layer, int cell, int definition) {
        if (!PcbFootprint.canPlace(topology, layer, cell, definition, -1)) return false;
        PcbTopology.set(topology, layer, cell, PcbTopology.COMPONENT);
        PcbTopology.setPart(topology, layer, cell, definition);
        sync();
        return true;
    }

    boolean updatePart(int layer, int anchor, int definition) {
        int index = layer * PcbTopology.CELLS + anchor;
        int[] definitions = topology.getIntArray(PcbWiring.KEY);
        if (index < 0 || index >= definitions.length || definitions[index] == 0
                || !PcbFootprint.canPlace(topology, layer, anchor, definition, index)) return false;
        PcbTopology.setPart(topology, layer, anchor, definition);
        sync();
        return true;
    }

    boolean movePart(int layer, int anchor, int target) {
        int[] definitions = topology.getIntArray(PcbWiring.KEY);
        int index = layer * PcbTopology.CELLS + anchor;
        if (index >= definitions.length || definitions[index] == 0
                || !PcbFootprint.canPlace(topology, layer, target, definitions[index], index)) return false;
        int definition = definitions[index];
        CompoundTag parameters = PcbParameters.get(topology, index).copy();
        long instance = PcbModuleIds.get(topology, index);
        PcbTopology.set(topology, layer, anchor, PcbTopology.EMPTY);
        PcbTopology.set(topology, layer, target, PcbTopology.COMPONENT);
        PcbTopology.setPart(topology, layer, target, definition);
        PcbParameters.put(topology, layer * PcbTopology.CELLS + target, parameters);
        PcbModuleIds.put(topology, layer * PcbTopology.CELLS + target, instance);
        PcbModuleIds.ensure(topology, layer * PcbTopology.CELLS + target);
        sync();
        return true;
    }

    /** Имя модуля на шине L3: пустое — сброс к имени по умолчанию. Дубликат проверяет вызывающая сторона. */
    boolean renameModuleBus(int index, String name) {
        int[] definitions = topology.getIntArray(PcbWiring.KEY);
        if (index < 0 || index >= definitions.length || !PcbWiring.valid(definitions[index])) return false;
        var module = PcbModules.get(definitions[index]);
        if (module.busPin() < 0) return false;
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) {
            PcbModuleBusNames.put(topology, index, "");
            PcbModuleBusNames.ensure(topology, index);
        } else {
            if (!PcbModuleBusNames.valid(clean)) return false;
            PcbModuleBusNames.put(topology, index, clean);
        }
        sync();
        return true;
    }

    boolean setParameters(int index, CompoundTag parameters) {
        int[] definitions = topology.getIntArray(PcbWiring.KEY);
        if (index < 0 || index >= definitions.length || !PcbWiring.valid(definitions[index])
                || !PcbParameters.valid(definitions[index], parameters)) return false;
        PcbParameters.put(topology, index, parameters);
        sync();
        return true;
    }

    boolean toggleEdge(int layer, int cell, int direction) {
        int next = PcbTopology.neighbor(cell, direction);
        if (next < 0 || PcbTopology.cut(topology, cell) || PcbTopology.cut(topology, next)
                || PcbFootprint.owner(topology, layer, cell) >= 0 || PcbFootprint.owner(topology, layer, next) >= 0) return false;
        PcbTopology.setEdgeCut(topology, layer, cell, direction, !PcbTopology.edgeCut(topology, layer, cell, direction));
        sync();
        return true;
    }

    void toggleCut(int cell) {
        for (int layer = 0; layer < PcbTopology.level(topology); layer++) {
            int owner = PcbFootprint.owner(topology, layer, cell);
            if (owner >= 0) PcbTopology.set(topology, layer, owner % PcbTopology.CELLS, PcbTopology.EMPTY);
        }
        PcbTopology.toggleCut(topology, cell);
        sync();
    }

    public void setLevel(int level) {
        PcbTopology.setLevel(topology, level);
        sync();
    }

    public void clear(int level) {
        topology = PcbTopology.create(level);
        sync();
    }

    boolean renameProject(String name) {
        if(name.length()>40 || name.codePoints().anyMatch(Character::isISOControl))return false;
        name=name.strip();
        if(name.isEmpty())topology.remove("ProjectName");else topology.putString("ProjectName",name);
        sync();return true;
    }

    public void loadDesign() {
        ItemStack stack = items.getItem(0);
        int fallback = stack.getItem() instanceof PcbDesignItem design
                ? design.fallbackLevel() : PcbBoardItem.level(stack);
        if (fallback == 0) return;
        CompoundTag tag = stack.get(PcbItems.PCB_TOPOLOGY.get());
        topology = tag == null ? PcbTopology.create(fallback) : PcbTopology.normalize(tag, fallback);
        sync();
    }

    public String saveDesign() {
        return saveDesign(null);
    }

    public String saveDesign(Player player) {
        String error = PcbTopology.validate(topology);
        if (error != null) return error;
        ItemStack stack = items.getItem(0);
        int level = PcbTopology.level(topology);
        boolean fromInventory = stack.isEmpty() && player != null && PcbWiring.active(topology);
        if (fromInventory) {
            stack = player.getInventory().items.stream()
                    .filter(candidate -> PcbBoardItem.isClean(candidate, level))
                    .findFirst().orElse(ItemStack.EMPTY);
        }
        if (fromInventory || PcbBoardItem.level(stack) != 0) {
            if (!PcbBoardItem.isClean(stack, level)) return PcbBoardItem.EDITOR_ERROR;
            if (!PcbWiring.active(topology)) return PcbWiring.ERROR;
            if (!fromInventory && stack.getCount() > 1 && player == null) return PcbBoardItem.EDITOR_ERROR;
            var parts = PcbWiring.compile(topology);
            if (parts == null || !PcbAssembly.consume(player, parts)) return PcbAssembly.MISSING;
            ItemStack result = stack.copyWithCount(1);
            stack.shrink(1);
            if (fromInventory) player.getInventory().setChanged();
            else if (!stack.isEmpty()) player.getInventory().placeItemBackInInventory(stack.copy());
            PcbTopology.attach(result, topology);
            CompoundTag assembled = result.get(PcbItems.PCB_TOPOLOGY.get()).copy();
            assembled.putBoolean(PcbAssembly.ASSEMBLED, true);
            result.set(PcbItems.PCB_TOPOLOGY.get(), assembled);
            items.setItem(0, result);
            sync();
            return null;
        }
        if (stack.isEmpty() || (!stack.is(net.minecraft.world.item.Items.PAPER)
                && !(stack.getItem() instanceof PcbDesignItem))) return "Положите бумагу или чертёж в ячейку";
        if (stack.getItem() instanceof PcbDesignItem design && design.fallbackLevel() != level)
            return "Для другого уровня нужен новый лист бумаги";
        ItemStack result;
        if (stack.is(net.minecraft.world.item.Items.PAPER)) {
            result = new ItemStack(level == 1 ? PcbItems.L1_MASK.get() : PcbItems.PCB_DESIGN.get());
            stack.shrink(1);
        } else {
            result = stack.copy();
        }
        PcbTopology.attach(result, topology);
        items.setItem(0, result);
        sync();
        return null;
    }

    String salvage(Player player) {
        ItemStack stack = items.getItem(0);
        if (!stack.is(PcbItems.BURNT_BOARD.get()) || player == null) return PcbAssembly.NO_RECOVERY;
        CompoundTag design = stack.get(PcbItems.PCB_TOPOLOGY.get());
        var parts = design == null ? null : PcbWiring.compile(design);
        items.removeItem(0, 1);
        if (parts == null || !design.getBoolean(PcbAssembly.ASSEMBLED)) return PcbAssembly.NO_RECOVERY;
        return PcbAssembly.salvage(player, parts, design.getLong("BlownFuses")) > 0
                ? PcbAssembly.RECOVERED : PcbAssembly.NO_RECOVERY;
    }

    /** Сохранить выделение участка в библиотеке под именем. Проверка имени, дубля, записи и границ. */
    public boolean saveLibraryEntry(String name, CompoundTag entryTopology, int first, int last) {
        if (!validLibraryName(name)) return false;
        if (library.containsKey(name)) return false;
        if (!validLibraryEntry(entryTopology, first, last)) return false;
        library.put(name, new LibraryEntry(entryTopology.copy(), first, last));
        sync();
        return true;
    }

    /** Получить запись библиотеки по имени, или null если нет записи. */
    public LibraryEntry loadLibraryEntry(String name) {
        LibraryEntry entry = library.get(name);
        return entry == null ? null : new LibraryEntry(entry.topology().copy(), entry.first(), entry.last());
    }

    /** Удалить запись библиотеки по имени. */
    public boolean deleteLibraryEntry(String name) {
        if (!library.containsKey(name)) return false;
        library.remove(name);
        sync();
        return true;
    }

    /** Имена всех записей библиотеки в порядке добавления. */
    public List<String> listLibraryNames() {
        return new ArrayList<>(library.keySet());
    }

    /** Синоним loadLibraryEntry для удобства вызова из меню. */
    public LibraryEntry getLibraryEntry(String name) {
        return loadLibraryEntry(name);
    }

    private static boolean validLibraryName(String name) {
        if (name == null || name.isEmpty() || name.length() > LIBRARY_MAX_NAME) return false;
        return name.codePoints().noneMatch(Character::isISOControl);
    }

    private static boolean validLibraryEntry(CompoundTag entryTopology, int first, int last) {
        if (entryTopology == null || entryTopology.isEmpty()) return false;
        if (entryTopology.getInt("Version") != PcbTopology.VERSION) return false;
        if (entryTopology.contains("Level") && (!entryTopology.contains("Level", net.minecraft.nbt.Tag.TAG_INT)
                || entryTopology.getInt("Level") < 1 || entryTopology.getInt("Level") > PcbTopology.MAX_LAYERS)) return false;
        if (entryTopology.getByteArray("Cells").length < PcbTopology.level(entryTopology) * PcbTopology.CELLS) return false;
        if (!PcbRegion.selection(entryTopology, first, last)) return false;
        return PcbParameters.valid(entryTopology) && PcbFootprint.validate(entryTopology);
    }

    /** Чистый NBT-кодек библиотеки, используемый saveAdditional/loadAdditional без игрового мира. */
    static ListTag saveLibraryNbt(Map<String, LibraryEntry> library) {
        ListTag list = new ListTag();
        for (Map.Entry<String, LibraryEntry> entry : library.entrySet()) {
            CompoundTag compound = new CompoundTag();
            compound.putString(LIBRARY_NAME, entry.getKey());
            compound.put(LIBRARY_TOPOLOGY, entry.getValue().topology().copy());
            compound.putInt(LIBRARY_FIRST, entry.getValue().first());
            compound.putInt(LIBRARY_LAST, entry.getValue().last());
            list.add(compound);
        }
        return list;
    }

    /** Загрузка с проверкой записи и границ; при дублях остаётся первый валидный. */
    static void loadLibraryNbt(CompoundTag tag, Map<String, LibraryEntry> library) {
        library.clear();
        if (!tag.contains(LIBRARY_KEY, net.minecraft.nbt.Tag.TAG_LIST)) return;
        ListTag list = tag.getList(LIBRARY_KEY, net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            if (!entry.contains(LIBRARY_NAME, net.minecraft.nbt.Tag.TAG_STRING)
                    || !entry.contains(LIBRARY_TOPOLOGY, net.minecraft.nbt.Tag.TAG_COMPOUND)
                    || !entry.contains(LIBRARY_FIRST, net.minecraft.nbt.Tag.TAG_INT)
                    || !entry.contains(LIBRARY_LAST, net.minecraft.nbt.Tag.TAG_INT)) continue;
            String name = entry.getString(LIBRARY_NAME);
            if (!validLibraryName(name) || library.containsKey(name)) continue;
            CompoundTag entryTopology = entry.getCompound(LIBRARY_TOPOLOGY);
            int first = entry.getInt(LIBRARY_FIRST);
            int last = entry.getInt(LIBRARY_LAST);
            if (!validLibraryEntry(entryTopology, first, last)) continue;
            library.put(name, new LibraryEntry(entryTopology.copy(), first, last));
        }
    }

    ListTag saveLibraryNbt() {
        return saveLibraryNbt(library);
    }

    void loadLibraryNbt(CompoundTag tag) {
        loadLibraryNbt(tag, library);
    }

    void replaceTopology(CompoundTag snapshot) {
        topology = snapshot.copy();
        sync();
    }

    void restoreTopology(CompoundTag snapshot) {
        topology = snapshot.copy();
        // Старый пакет настроек не должен примениться к восстановленному экземпляру.
        topology.remove(PcbModuleIds.KEY);
        PcbModuleIds.normalize(new CompoundTag(), topology);
        sync();
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.ee_extras.pcb_design_table");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new PcbEditorMenu(id, inventory, ContainerLevelAccess.create(level, worldPosition), this);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        topology = PcbTopology.normalize(tag.getCompound("Topology"), 1);
        loadLibraryNbt(tag);
        items.removeListener(this);
        items.clearContent();
        if (tag.contains("Items")) items.fromTag(tag.getList("Items", net.minecraft.nbt.Tag.TAG_COMPOUND), registries);
        items.addListener(this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Topology", topology.copy());
        tag.put("Items", items.createTag(registries));
        tag.put(LIBRARY_KEY, saveLibraryNbt());
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        tag.put("Topology", topology.copy());
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(net.minecraft.network.Connection connection, ClientboundBlockEntityDataPacket packet,
            HolderLookup.Provider registries) {
        CompoundTag tag = packet.getTag();
        if (tag.contains("Topology")) topology = PcbTopology.normalize(tag.getCompound("Topology"), 1);
    }

    @Override
    public void containerChanged(Container container) {
        sync();
    }

    @Override public int getContainerSize() { return items.getContainerSize(); }
    @Override public boolean isEmpty() { return items.isEmpty(); }
    @Override public ItemStack getItem(int slot) { return items.getItem(slot); }
    @Override public ItemStack removeItem(int slot, int count) { return items.removeItem(slot, count); }
    @Override public ItemStack removeItemNoUpdate(int slot) { return items.removeItemNoUpdate(slot); }
    @Override public void setItem(int slot, ItemStack stack) { items.setItem(slot, stack); }
    @Override public boolean stillValid(Player player) { return items.stillValid(player); }
    @Override public void clearContent() { items.clearContent(); }
}
