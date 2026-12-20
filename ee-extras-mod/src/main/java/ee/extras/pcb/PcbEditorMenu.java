package ee.extras.pcb;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

import ee.extras.pcb.PcbCircuitDevice.Part;
import ee.extras.pcb.sim.PcbSimSession;

/** Кнопки сетки приходят на сервер как clickMenuButton; физический предмет — только в слоте 0. */
public class PcbEditorMenu extends AbstractContainerMenu {
    public static final int TOOL = 1000;
    public static final int LAYER = 1001;
    public static final int LEVEL = 1002;
    public static final int CHECK = 1003;
    public static final int SAVE = 1004;
    public static final int CLEAR = 1005;
    public static final int LOAD = 1006;
    public static final int PART = 1007;
    public static final int ROTATE = 1008;
    public static final int OHMS = 1009;
    public static final int VOLTS = 1010;
    public static final int CONTACT = 1011;
    public static final int UNDO = 1012;
    public static final int REDO = 1013;
    public static final int MIRROR = 1014;
    private static final int HISTORY_LIMIT = 64;
    private final java.util.ArrayDeque<net.minecraft.nbt.CompoundTag> undo = new java.util.ArrayDeque<>();
    private final java.util.ArrayDeque<net.minecraft.nbt.CompoundTag> redo = new java.util.ArrayDeque<>();
    private net.minecraft.nbt.CompoundTag observedTopology;
    private net.minecraft.nbt.CompoundTag clipboard;
    private int clipboardFirst, clipboardLast;
    private List<String> clientLibraryNames = List.of();

    public static final int SELECT_TOOL = 1020;
    static final int SELECT_PART = 1040;
    static final int CUT_TOOL = 6;
    static final int MOVE_TOOL = 7;
    static final int EDGE_TOOL = 8;
    static final int BUS_TOOL = 9;
    static final String NAME_ERROR = "Имя модуля: латиница, цифры и _, до 24 символов";
    static final int EDGE = 3000;
    static final int PICK = 2000;

    private double draftNominal = Double.NaN;
    private double draftThreshold = Double.NaN;
    private final ContainerLevelAccess access;
    private final PcbEditorBlockEntity editor;
    private final Player player;
    private CompoundTag clientTopology;
    private CompoundTag sentTopology;
    /** Изолированная сессия Пробы (только расчет, не пишет в мир). */
    private PcbSimSession sim;
    private boolean simRunning;
    private String simError;
    private String simLabel, simUnit;
    private double simVoltage, simCurrent, simPower;
    private long simBudget;
    private boolean simTimedOut, simLimited;
    private PcbEditorPackets.SimState simState;
    private final DataSlot selected = DataSlot.standalone();
    private final DataSlot moving = DataSlot.standalone();
    private final DataSlot tool = DataSlot.standalone();
    private final DataSlot layer = DataSlot.standalone();
    private final DataSlot level = DataSlot.standalone();
    private final DataSlot status = DataSlot.standalone();
    private final DataSlot part = DataSlot.standalone();
    private final DataSlot mirrored = DataSlot.standalone();
    private final DataSlot rotation = DataSlot.standalone();
    private final DataSlot resistance = DataSlot.standalone();
    private final DataSlot threshold = DataSlot.standalone();
    private final DataSlot contact = DataSlot.standalone();
    private static final String[] STATUS_TEXT = {
            "Проект ещё не проверен", "Топология проверена", "Проект очищен", "Чертёж загружен в редактор",
            "Положите бумагу или чертёж в ячейку", "Для другого уровня нужен новый лист бумаги",
            "Выводы должны быть на краю нижнего слоя", "Нужно компонентов: не менее 2",
            "Нужно компонентов: не менее 4", "Нужно компонентов: не менее 8",
            "Нужно не менее двух выводов на краю платы", "Пустой проект", "Есть обрыв или неподключённый вывод",
            PcbWiring.ERROR, PcbBoardItem.EDITOR_ERROR, PcbAssembly.MISSING, PcbAssembly.RECOVERED, PcbAssembly.NO_RECOVERY, PcbFootprint.ERROR, PcbTopology.UNSUPPORTED, "Компоненты устанавливаются на слое 1", PcbParameters.ERROR, PcbRegion.ERROR,
            PcbWiring.BUS_DUPLICATE, PcbWiring.BUS_UNNAMED, PcbWiring.BUS_OFF_BUS, NAME_ERROR
    };

    /** Клиентская фабрика MenuType. */
    public PcbEditorMenu(int id, Inventory inventory, BlockPos pos) {
        this(id, inventory, ContainerLevelAccess.NULL,
                inventory.player.level().getBlockEntity(pos) instanceof PcbEditorBlockEntity be ? be : null);
    }

    public PcbEditorMenu(int id, Inventory inventory, ContainerLevelAccess access, PcbEditorBlockEntity editor) {
        super(PcbItems.EDITOR_MENU.get(), id);
        this.access = access;
        this.editor = editor;
        this.player = inventory.player;
        Container container = editor == null ? new SimpleContainer(1) : editor;
        addSlot(new Slot(container, 0, 268, 8) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.getItem() instanceof PcbSupplyItem || stack.is(net.minecraft.world.item.Items.PAPER) || stack.getItem() instanceof PcbDesignItem || PcbBoardItem.level(stack) != 0 || stack.is(PcbItems.BURNT_BOARD.get());
            }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col + row * 9 + 9, 4 + col * 18, 176 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col, 4 + col * 18, 230));
        level.set(editor == null ? 1 : PcbTopology.level(editor.topology()));
        selected.set(-1);
        addDataSlot(selected);
        moving.set(-1);
        addDataSlot(moving);
        addDataSlot(tool);
        addDataSlot(layer);
        addDataSlot(level);
        addDataSlot(status);
        addDataSlot(part);
        addDataSlot(rotation);
        addDataSlot(mirrored);
        addDataSlot(resistance);
        addDataSlot(threshold);
        addDataSlot(contact);
    }

    /** Только координаты клиентского экрана; серверная нумерация и содержимое слотов сохраняются. */
    void layoutClientSlots(int width, int height) {
        for (int i = 0; i < slots.size(); i++) {
            Slot previous = slots.get(i);
            int x, y;
            if (i == 0) { x = width - 36; y = 8; }
            else if (i <= 27) { x = 12 + (i - 1) % 9 * 18; y = height - 74 + (i - 1) / 9 * 18; }
            else { x = 12 + (i - 28) * 18; y = height - 20; }
            Slot replacement = new Slot(previous.container, previous.getContainerSlot(), x, y) {
                @Override public boolean mayPlace(ItemStack stack) { return previous.mayPlace(stack); }
                @Override public boolean mayPickup(Player player) { return previous.mayPickup(player); }
            };
            replacement.index = previous.index;
            slots.set(i, replacement);
        }
    }

    int selected() { return selected.get(); }
    int moving() { return moving.get(); }
    int part() { return part.get(); }
    boolean available(int type) { return PcbWiring.minimumLevel(type) <= level(); }

    int selectedDefinition() {
        int definition = PcbWiring.component(part(), rotation(), resistance(), threshold(), normallyClosed());
        return mirrored.get() != 0 ? PcbWiring.mirror(definition) : definition;
    }
    long instanceId() { return selected() >= 0 ? PcbModuleIds.get(topology(), layer() * PcbTopology.CELLS + selected()) : 0; }

    double nominalValue() {
        return selected() >= 0 ? PcbParameters.nominal(selectedDefinition(), PcbParameters.get(topology(), layer() * PcbTopology.CELLS + selected()))
                : Double.isFinite(draftNominal) ? draftNominal : PcbParameters.nominal(selectedDefinition(), new net.minecraft.nbt.CompoundTag());
    }
    double thresholdValue() {
        return selected() >= 0 ? PcbParameters.threshold(selectedDefinition(), PcbParameters.get(topology(), layer() * PcbTopology.CELLS + selected()))
                : Double.isFinite(draftThreshold) ? draftThreshold : PcbParameters.threshold(selectedDefinition(), new net.minecraft.nbt.CompoundTag());
    }
    private net.minecraft.nbt.CompoundTag draftParameters() {
        var parameters = new net.minecraft.nbt.CompoundTag();
        var module = PcbModules.ALL[part()];
        if (module.resistanceSetting() && Double.isFinite(draftNominal)) parameters.putDouble("Nominal", draftNominal);
        if (module.thresholdSetting() && Double.isFinite(draftThreshold)) parameters.putDouble("Threshold", draftThreshold);
        return parameters;
    }
    boolean renameProject(PcbEditorPackets.Rename packet) {
        if(editor==null || packet.container()!=containerId || !editor.topology().getString("ProjectName").equals(packet.previous()))return false;
        var before=beginEdit();boolean applied=editor.renameProject(packet.name());finishEdit(before);return applied;
    }

    boolean applyParameters(PcbEditorPackets.Parameters packet) {
        if (editor == null) return false;
        var before = beginEdit();
        boolean applied = applyParametersInternal(packet);
        finishEdit(before);
        return applied;
    }

    private boolean applyParametersInternal(PcbEditorPackets.Parameters packet) {
        if (editor == null || packet.container() != containerId || packet.anchor() != selected()
                || packet.definition() != selectedDefinition() || packet.instance() != instanceId() || editor.topology().getInt("Version") != PcbTopology.VERSION) return false;
        var parameters = new net.minecraft.nbt.CompoundTag();
        var module = PcbModules.ALL[part()];
        if (module.resistanceSetting()) parameters.putDouble("Nominal", packet.nominal());
        if (module.thresholdSetting()) parameters.putDouble("Threshold", packet.threshold());
        if (!PcbParameters.valid(selectedDefinition(), parameters)) { status.set(statusCode(PcbParameters.ERROR)); return false; }
        if (selected() >= 0) {
            int index = layer() * PcbTopology.CELLS + selected();
            int[] definitions = editor.topology().getIntArray(PcbWiring.KEY);
            if (index >= definitions.length || definitions[index] != selectedDefinition() || !editor.setParameters(index, parameters)) return false;
        }
        draftNominal = module.resistanceSetting() ? packet.nominal() : Double.NaN;
        draftThreshold = module.thresholdSetting() ? packet.threshold() : Double.NaN;
        status.set(0);
        return true;
    }

    boolean selectedBusModule() {
        return selected() >= 0 && PcbModules.ALL[part()].busPin() >= 0;
    }

    String moduleBusName() {
        if (!selectedBusModule()) return "";
        return PcbModuleBusNames.get(topology(), layer() * PcbTopology.CELLS + selected());
    }

    boolean applyModuleName(PcbEditorPackets.ModuleName packet) {
        if (player.level().isClientSide) {
            // The screen reads the menu snapshot; the chunk block entity can be absent or stale.
            // Predict only on a copy of that snapshot. The server independently validates and persists.
            if (clientTopology == null) return false;
            CompoundTag next = clientTopology.copy();
            if (!validateModuleName(packet, next)) return false;
            int index = layer() * PcbTopology.CELLS + selected();
            String name = packet.name().trim();
            PcbModuleBusNames.put(next, index, name);
            if (name.isEmpty()) PcbModuleBusNames.ensure(next, index);
            clientTopology = next;
            status.set(0);
            return true;
        }
        if (editor == null) return false;
        var before = beginEdit();
        boolean applied = applyModuleNameInternal(packet);
        finishEdit(before);
        return applied;
    }

    private boolean applyModuleNameInternal(PcbEditorPackets.ModuleName packet) {
        if (editor == null || !validateModuleName(packet, editor.topology())) return false;
        int index = layer() * PcbTopology.CELLS + selected();
        if (!editor.renameModuleBus(index, packet.name().trim())) {
            status.set(statusCode(PcbFootprint.ERROR));
            return false;
        }
        status.set(0);
        return true;
    }

    private boolean validateModuleName(PcbEditorPackets.ModuleName packet, CompoundTag snapshot) {
        if (packet.container() != containerId || packet.anchor() != selected()
                || packet.definition() != selectedDefinition() || packet.instance() != instanceId()
                || snapshot.getInt("Version") != PcbTopology.VERSION) return false;
        int index = layer() * PcbTopology.CELLS + selected();
        int[] definitions = snapshot.getIntArray(PcbWiring.KEY);
        if (selected() < 0 || index < 0 || index >= definitions.length || definitions[index] != packet.definition()) return false;
        if (PcbModules.get(packet.definition()).busPin() < 0) return false;
        String name = packet.name().trim();
        if (!name.isEmpty()) {
            if (!PcbModuleBusNames.valid(name)) { status.set(statusCode(NAME_ERROR)); return false; }
            if (PcbWiring.busNameTaken(snapshot, index, name)) { status.set(statusCode(PcbWiring.BUS_DUPLICATE)); return false; }
        }
        return true;
    }

    int rotation() { return rotation.get(); }
    int resistance() { return resistance.get(); }
    int threshold() { return threshold.get(); }
    boolean normallyClosed() { return contact.get() != 0; }

    public int tool() { return tool.get(); }
    public int layer() { return layer.get(); }
    public int level() { return level.get(); }
    public int status() { return status.get(); }
    public String statusText() { return statusText(status.get()); }

    /** В DataSlot уходит код: одинаковый русский текст восстанавливается и на сервере, и на клиенте. */
    public static int statusCode(String error) {
        if (error == null) return 1;
        for (int i = 4; i < STATUS_TEXT.length; i++) if (STATUS_TEXT[i].equals(error)) return i;
        return 0;
    }

    public static String statusText(int code) {
        return code >= 0 && code < STATUS_TEXT.length ? STATUS_TEXT[code] : STATUS_TEXT[0];
    }

    public PcbEditorBlockEntity editor() {
        return editor;
    }

    CompoundTag topology() {
        if (clientTopology != null) return clientTopology;
        return editor == null ? PcbTopology.create(level()) : editor.topology();
    }

    void receiveTopology(PcbEditorPackets.Topology packet) {
        if (player.level().isClientSide && containerId == packet.container()) clientTopology = packet.data();
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        // Схема нужна редактору даже тогда, когда чанку не рассылают обновления блоков.
        if (editor == null || !(player instanceof ServerPlayer serverPlayer) || player.containerMenu != this) return;
        if (!editor.topology().equals(sentTopology)) {
            sentTopology = editor.topology().copy();
            PacketDistributor.sendToPlayer(serverPlayer, new PcbEditorPackets.Topology(containerId, sentTopology));
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (editor == null) return false;
        var before = beginEdit();
        if (id == UNDO || id == REDO) {
            var from = id == UNDO ? undo : redo;
            var to = id == UNDO ? redo : undo;
            if (from.isEmpty()) return false;
            to.addLast(before);
            editor.restoreTopology(from.removeLast());
            observedTopology = editor.topology().copy();
            selected.set(-1);
            moving.set(-1);
            level.set(PcbTopology.level(editor.topology()));
            layer.set(Math.min(layer(), level() - 1));
            if (!available(part())) part.set(0);
            draftNominal = draftThreshold = Double.NaN;
            status.set(0);
            return true;
        }
        boolean applied = applyClick(player, id);
        finishEdit(before);
        return applied;
    }

    boolean applyRegion(PcbEditorPackets.Region packet) {
        if (editor == null || packet.container() != containerId || packet.action() < 0 || packet.action() > 2) return false;
        if (packet.action() == 0) {
            if (!PcbRegion.selection(editor.topology(), packet.first(), packet.last())) {
                clipboard = null;
                status.set(statusCode(PcbRegion.ERROR));
                return false;
            }
            clipboard = editor.topology().copy();
            clipboardFirst = packet.first();
            clipboardLast = packet.last();
            return true;
        }
        if (clipboard == null) return false;
        var before = beginEdit();
        var result = PcbRegion.apply(editor.topology(), clipboard, clipboardFirst, clipboardLast, packet.target(), packet.action() == 1);
        if (result == null) { status.set(statusCode(PcbRegion.ERROR)); return false; }
        editor.replaceTopology(result);
        selected.set(-1);
        moving.set(-1);
        status.set(0);
        finishEdit(before);
        return true;
    }

    /** Сохранить выделение [first..last] в библиотеке под именем. */
    boolean saveLibrary(PcbEditorPackets.LibrarySave packet) {
        if (editor == null || packet.container() != containerId || !stillValid(player)) return false;
        if (!PcbRegion.selection(editor.topology(), packet.first(), packet.last())) {
            status.set(statusCode(PcbRegion.ERROR));
            return false;
        }
        boolean saved = editor.saveLibraryEntry(packet.name(), editor.topology().copy(), packet.first(), packet.last());
        if (!saved) { status.set(statusCode(PcbRegion.ERROR)); return false; }
        status.set(0);
        return true;
    }

    /** Вставить блок из библиотеки в цель target. Одна операция отмены; тратит предметы за новые модули. */
    boolean loadLibrary(PcbEditorPackets.LibraryLoad packet) {
        if (editor == null || packet.container() != containerId || !stillValid(player)) return false;
        if (editor.topology().getInt("Version") != PcbTopology.VERSION) {
            status.set(statusCode(PcbTopology.UNSUPPORTED));
            return false;
        }
        var entry = editor.getLibraryEntry(packet.name());
        if (entry == null) { status.set(statusCode(PcbRegion.ERROR)); return false; }
        var before = beginEdit();
        var result = PcbRegion.apply(editor.topology(), entry.topology(), entry.first(), entry.last(), packet.target(), false);
        if (result == null) { status.set(statusCode(PcbRegion.ERROR)); return false; }
        var compiled = PcbWiring.compileAll(result);
        if (compiled.error() != null) { status.set(statusCode(compiled.error())); return false; }
        List<PcbCircuitDevice.Part> newParts = compiled.parts().stream()
                .filter(part -> isNewModule(part.moduleIndex(), before, result))
                .toList();
        if (!PcbAssembly.consume(player, newParts)) { status.set(statusCode(PcbAssembly.MISSING)); return false; }
        editor.replaceTopology(result);
        selected.set(-1);
        moving.set(-1);
        status.set(0);
        finishEdit(before);
        return true;
    }

    /** Отправить клиенту список имён записей библиотеки. */
    void listLibrary() {
        if (editor == null || !(player instanceof ServerPlayer serverPlayer)) return;
        var names = editor.listLibraryNames();
        PacketDistributor.sendToPlayer(serverPlayer, new PcbEditorPackets.LibraryNames(containerId, names));
    }

    /** Удалить запись библиотеки по имени. */
    boolean deleteLibrary(PcbEditorPackets.LibraryDelete packet) {
        if (editor == null || packet.container() != containerId || !stillValid(player)) return false;
        boolean deleted = editor.deleteLibraryEntry(packet.name());
        if (!deleted) { status.set(statusCode(PcbRegion.ERROR)); return false; }
        status.set(0);
        return true;
    }

    /** Получить последние имён библиотеки, полученные от сервера (клиентская сторона). */
    List<String> clientLibraryNames() {
        return clientLibraryNames;
    }

    void receiveLibraryNames(PcbEditorPackets.LibraryNames packet) {
        if (player.level().isClientSide && containerId == packet.container())
            clientLibraryNames = packet.names();
    }

    private boolean isNewModule(int moduleIndex, CompoundTag before, CompoundTag after) {
        if (moduleIndex < 0) return false;
        int[] beforeDefs = before.getIntArray(PcbWiring.KEY);
        int[] afterDefs = after.getIntArray(PcbWiring.KEY);
        if (moduleIndex >= beforeDefs.length || moduleIndex >= afterDefs.length) return false;
        return beforeDefs[moduleIndex] == 0 && afterDefs[moduleIndex] != 0 && PcbWiring.valid(afterDefs[moduleIndex]);
    }

    private net.minecraft.nbt.CompoundTag beginEdit() {
        // Другой игрок или загрузка мира изменили стол: чужую работу не откатываем.
        if (observedTopology != null && !observedTopology.equals(editor.topology())) {
            undo.clear();
            redo.clear();
        }
        return editor.topology().copy();
    }

    private void finishEdit(net.minecraft.nbt.CompoundTag before) {
        if (!before.equals(editor.topology())) {
            if (undo.size() == HISTORY_LIMIT) undo.removeFirst();
            undo.addLast(before);
            redo.clear();
        }
        observedTopology = editor.topology().copy();
        broadcastChanges();
    }

    private boolean applyClick(Player player, int id) {
        if (editor == null) return false;
        if (editor.topology().getInt("Version") != PcbTopology.VERSION && id != CLEAR && id != LOAD) {
            status.set(statusCode(PcbTopology.UNSUPPORTED));
            return true;
        }
        int currentLevel = PcbTopology.level(editor.topology());
        if (level() != currentLevel) {
            level.set(currentLevel);
            layer.set(Math.min(layer(), currentLevel - 1));
            if (!available(part())) part.set(0);
        }
        if (id >= SELECT_TOOL && id <= SELECT_TOOL + BUS_TOOL) {
            moving.set(-1);
            selected.set(-1);
            tool.set(id - SELECT_TOOL);
            return true;
        }
        if (id >= SELECT_PART && id < SELECT_PART + PcbWiring.KINDS.length) {
            int type = id - SELECT_PART;
            if (!available(type)) return false;
            part.set(type);
            draftNominal = draftThreshold = Double.NaN;
            selected.set(-1);
            moving.set(-1);
            layer.set(0);
            tool.set(5);
            return true;
        }
        if (id >= EDGE && id < EDGE + PcbTopology.CELLS * 4) {
            if (tool() != EDGE_TOOL) return false;
            int encoded = id - EDGE;
            if (!editor.toggleEdge(layer(), encoded / 4, encoded % 4)) return false;
            status.set(0);
            return true;
        }
        if (id >= PICK && id < PICK + PcbTopology.CELLS) {
            int owner = PcbFootprint.owner(editor.topology(), layer(), id - PICK);
            if (owner < 0) return false;
            selected.set(owner % PcbTopology.CELLS);
            int definition = editor.topology().getIntArray(PcbWiring.KEY)[owner];
            part.set(PcbWiring.type(definition));
            rotation.set(PcbWiring.rotation(definition));
            mirrored.set(PcbWiring.mirrored(definition) ? 1 : 0);
            resistance.set(PcbWiring.resistance(definition));
            threshold.set(PcbWiring.threshold(definition));
            contact.set(PcbWiring.normallyClosed(definition) ? 1 : 0);
            draftNominal = PcbParameters.nominal(definition, PcbParameters.get(editor.topology(), owner));
            draftThreshold = PcbParameters.threshold(definition, PcbParameters.get(editor.topology(), owner));
            return true;
        }
        if (id >= 0 && id < PcbTopology.CELLS) {
            if (tool() == EDGE_TOOL) return false;
            if (tool() == MOVE_TOOL) {
                if (moving() < 0) {
                    int owner = PcbFootprint.owner(editor.topology(), layer(), id);
                    if (owner >= 0) moving.set(owner % PcbTopology.CELLS);
                } else if (editor.movePart(layer(), moving(), id)) {
                    moving.set(-1);
                    status.set(0);
                } else status.set(statusCode(PcbFootprint.ERROR));
                return true;
            }
            if (tool.get() == CUT_TOOL) {
                editor.toggleCut(id);
                status.set(0);
                return true;
            }
            if (PcbTopology.cut(editor.topology(), id)) return false;
            if (tool.get() == BUS_TOOL) {
                int current = PcbTopology.get(editor.topology(), layer(), id);
                editor.setCell(layer(), id, current == PcbTopology.BUS ? PcbTopology.EMPTY : PcbTopology.BUS);
                status.set(0);
                return true;
            }
            if (tool.get() == 5) {
                if (layer() != 0) { status.set(statusCode("Компоненты устанавливаются на слое 1")); return true; }
                if (!available(part())) return false;
                if (editor.setPart(layer.get(), id, selectedDefinition())) {
                    editor.setParameters(layer() * PcbTopology.CELLS + id, draftParameters());
                    selected.set(id);
                    status.set(0);
                } else status.set(statusCode(PcbFootprint.ERROR));
                return true;
            }
            int value = switch (tool.get()) {
                case 0 -> PcbTopology.TRACE;
                case 1 -> PcbTopology.COMPONENT;
                case 2 -> level.get() > 1 ? PcbTopology.VIA : PcbTopology.TRACE;
                case 3 -> PcbTopology.TERMINAL;
                default -> PcbTopology.EMPTY;
            };
            editor.setCell(layer.get(), id, value);
            status.set(0);
            return true;
        }
        int previousDefinition = selectedDefinition();
        switch (id) {
            case TOOL -> tool.set((tool.get() + 1) % (BUS_TOOL + 1));
            case PART -> {
                draftNominal = draftThreshold = Double.NaN;
                tool.set(5);
                selected.set(-1);
                moving.set(-1);
                layer.set(0);
                do {
                    part.set((part.get() + 1) % PcbWiring.KINDS.length);
                } while (!available(part()));
            }
            case CONTACT -> contact.set(1 - contact.get());
            case ROTATE -> rotation.set((rotation.get() + 1) % 4);
            case MIRROR -> mirrored.set(1 - mirrored.get());
            case OHMS -> {
                draftNominal = Double.NaN;
                if (!PcbModules.ALL[part()].resistanceSetting()) return false;
                resistance.set((resistance.get() + 1) % PcbWiring.OHMS.length);
            }
            case VOLTS -> {
                draftThreshold = Double.NaN;
                var item = getSlot(0).getItem();
                if (item.getItem() instanceof PcbSupplyItem) {
                    PcbSupplyItem.configure(item, (PcbSupplyItem.setting(item) + 1) % PcbSupplyBlock.VOLTS.length);
                    getSlot(0).setChanged();
                } else {
                    if (!PcbModules.ALL[part()].thresholdSetting()) return false;
                    threshold.set((threshold.get() + 1) % PcbWiring.VOLTS.length);
                }
            }
            case LAYER -> { selected.set(-1); moving.set(-1); layer.set((layer.get() + 1) % level.get()); }
            case LEVEL -> {
                selected.set(-1);
                moving.set(-1);
                int newLevel = level.get() % PcbTopology.MAX_LAYERS + 1;
                level.set(newLevel);
                if (!available(part())) part.set(0);
                layer.set(0);
                editor.setLevel(newLevel);
            }
            case CHECK -> check();
            case SAVE -> {
                String error = getSlot(0).getItem().is(PcbItems.BURNT_BOARD.get())
                        ? editor.salvage(player) : editor.saveDesign(player);
                setStatus(error);
            }
            case CLEAR -> {
                selected.set(-1);
                moving.set(-1);
                simCleanup();
                editor.clear(level.get());
                status.set(2);
            }
            case LOAD -> {
                selected.set(-1);
                moving.set(-1);
                editor.loadDesign();
                level.set(PcbTopology.level(editor.topology()));
                if (!available(part())) part.set(0);
                layer.set(0);
                status.set(editor.topology().getInt("Version") == PcbTopology.VERSION ? 3 : statusCode(PcbTopology.UNSUPPORTED));
            }
            default -> { return false; }
        }
        if (selected() >= 0 && (id == ROTATE || id == MIRROR || id == OHMS || id == VOLTS || id == CONTACT)
                && !editor.updatePart(layer(), selected(), selectedDefinition())) {
            rotation.set(PcbWiring.rotation(previousDefinition));
            mirrored.set(PcbWiring.mirrored(previousDefinition) ? 1 : 0);
            resistance.set(PcbWiring.resistance(previousDefinition));
            threshold.set(PcbWiring.threshold(previousDefinition));
            contact.set(PcbWiring.normallyClosed(previousDefinition) ? 1 : 0);
            status.set(statusCode(PcbFootprint.ERROR));
        }
        if (selected() >= 0 && (id == OHMS || id == VOLTS)) {
            int index = layer() * PcbTopology.CELLS + selected();
            var parameters = PcbParameters.get(editor.topology(), index).copy();
            parameters.remove(id == OHMS ? "Nominal" : "Threshold");
            editor.setParameters(index, parameters);
        }
        return true;
    }

    private void check() {
        setStatus(PcbTopology.validate(editor.topology()));
    }

    /** Запустить изолированную сессию Пробы по текущей топологии платы (только расчет, мир не меняется). */
    boolean simStart() {
        simCleanup();
        PcbWiring.Compiled compiled = PcbWiring.compileAll(editor.topology());
        if (compiled.error() != null) { simError = compiled.error(); return false; }
        sim = new PcbSimSession(new PcbSimSession.Limits(100, 480, 1000, 50000));
        Map<Integer, String> nodeName = new HashMap<>();
        for (int i = 0; i < 4; i++) nodeName.put(i, "t" + i);
        java.util.function.IntFunction<String> name = idx -> nodeName.computeIfAbsent(idx, k -> "n" + k);
        for (Part p : compiled.parts()) {
            String na = name.apply(p.a());
            String nb = name.apply(p.b());
            String base = "m" + p.moduleIndex();
            switch (p.kind()) {
                case RESISTOR -> sim.addElement(base + ":R " + na + " " + nb + " " + p.ohms());
                case CAPACITOR -> sim.addElement(base + ":C " + na + " " + nb + " " + (p.ohms() / 1000.0) + "uF");
                case DIODE -> sim.addElement(base + ":D " + na + " " + nb);
                case LAMP, LED, LED_PANEL, LED_STRIP, SEVEN_SEGMENT ->
                        sim.addElement(base + ":R " + na + " " + nb + " " + PcbCircuitDevice.indicatorResistance(p.ohms()));
                case BUTTON, SWITCH, THREE_POSITION_SWITCH -> {
                    sim.addElement(base + ":R " + na + " " + nb + " " + p.ohms());
                    sim.bindInput("btn" + p.moduleIndex(), base, true);
                }
                case RHEOSTAT, POTENTIOMETER, ROTARY_KNOB, L3_KNOB -> {
                    sim.addElement(base + ":R " + na + " " + nb + " " + p.ohms());
                    sim.bindInput("knob" + p.moduleIndex(), base, false);
                }
                case FUSE -> sim.addElement(base + ":R " + na + " " + nb + " " + p.ohms());
                case TRACE -> sim.addElement(base + ":R " + na + " " + nb + " 0.01");
                default -> sim.addElement(base + ":R " + na + " " + nb + " " + p.ohms());
            }
        }
        sim.addElement("src:V t0 t1 24");
        sim.build();
        simRunning = true;
        simError = null;
        sendSimState();
        return true;
    }

    void simControl(String input, boolean press, boolean slider, double value) {
        if (sim == null) return;
        if (slider) sim.setSlider(input, value);
        else { if (press) sim.pressButton(input); else sim.releaseButton(input); }
        sendSimState();
    }

    int simTick(int ticks) {
        if (sim == null) return 0;
        int done = sim.runTicks(ticks);
        simBudget = sim.budgetRemaining();
        simTimedOut = sim.timedOut();
        sendSimState();
        return done;
    }

    /** Измерение пробником. Отправляет состояние клиенту. */
    void simProbe(String spec) {
        if (sim == null) return;
        PcbSimSession.ProbeSample ps;
        try { ps = sim.readProbe(spec); }
        catch (IllegalArgumentException e) { simError = e.getMessage(); sendSimState(); return; }
        simLabel = ps.label(); simUnit = ps.unit();
        simVoltage = ps.voltage(); simCurrent = ps.current(); simPower = ps.power();
        simBudget = sim.budgetRemaining();
        simTimedOut = sim.timedOut();
        simLimited = false;
        simError = null;
        sendSimState();
    }

    void simCleanup() {
        if (sim != null) { sim.cleanup(); sim = null; }
        simRunning = false; simError = null; simLabel = simUnit = null;
        simVoltage = simCurrent = simPower = 0; simBudget = 0; simTimedOut = false; simLimited = false;
    }

    void receiveSimState(PcbEditorPackets.SimState state) {
        simRunning = state.running(); simLabel = state.label(); simUnit = state.unit();
        simVoltage = state.voltage(); simCurrent = state.current(); simPower = state.power();
        simBudget = state.budget(); simTimedOut = state.timedOut(); simLimited = state.limited(); simError = state.error();
        simState = state;
    }

    public PcbEditorPackets.SimState simState() { return simState; }
    public PcbSimSession sim() { return sim; }
    public boolean simRunning() { return simRunning; }

    private void sendSimState() {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        PacketDistributor.sendToPlayer(serverPlayer, new PcbEditorPackets.SimState(containerId, simRunning,
                simLabel == null ? "" : simLabel, simUnit == null ? "" : simUnit,
                simVoltage, simCurrent, simPower, simBudget, simTimedOut, simLimited, simError == null ? "" : simError));
    }

    @Override
    public void removed(Player player) {
        simCleanup();
        super.removed(player);
    }

    private void setStatus(String error) {
        status.set(statusCode(error));
    }

    @Override
    public boolean stillValid(Player player) {
        return editor != null && stillValid(access, player, PcbItems.EDITOR_BLOCK.get());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack original = slot.getItem();
        ItemStack result = original.copy();
        if (index == 0) {
            if (!moveItemStackTo(original, 1, slots.size(), true)) return ItemStack.EMPTY;
        } else if (!moveItemStackTo(original, 0, 1, false)) return ItemStack.EMPTY;
        if (original.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        return result;
    }
}
