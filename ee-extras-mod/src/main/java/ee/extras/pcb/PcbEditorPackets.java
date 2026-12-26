package ee.extras.pcb;

import java.util.List;
import ee.extras.EeExtras;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Параметры принимает только открытое меню с тем же выбранным экземпляром. */
public final class PcbEditorPackets {
    private PcbEditorPackets() {}
    public record Parameters(int container, int anchor, int definition, double nominal, double threshold, long instance) implements CustomPacketPayload {
        private static final Type<Parameters> TYPE = new Type<>(EeExtras.rl("pcb_parameters"));
        private static final StreamCodec<ByteBuf, Parameters> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Parameters::container, ByteBufCodecs.INT, Parameters::anchor,
                ByteBufCodecs.VAR_INT, Parameters::definition, ByteBufCodecs.DOUBLE, Parameters::nominal,
                ByteBufCodecs.DOUBLE, Parameters::threshold, ByteBufCodecs.VAR_LONG, Parameters::instance, Parameters::new);
        @Override public Type<Parameters> type() { return TYPE; }
    }

    public record Region(int container, int action, int first, int last, int target) implements CustomPacketPayload {
        private static final Type<Region> TYPE = new Type<>(EeExtras.rl("pcb_region"));
        private static final StreamCodec<ByteBuf, Region> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Region::container, ByteBufCodecs.VAR_INT, Region::action,
                ByteBufCodecs.VAR_INT, Region::first, ByteBufCodecs.VAR_INT, Region::last,
                ByteBufCodecs.VAR_INT, Region::target, Region::new);
        @Override public Type<Region> type() { return TYPE; }
    }

    /** Имя модуля на шине L3: пустая строка — вернуть имя по умолчанию. */
    public record ModuleName(int container, int anchor, int definition, long instance, String name) implements CustomPacketPayload {
        private static final Type<ModuleName> TYPE = new Type<>(EeExtras.rl("pcb_module_name"));
        private static final StreamCodec<ByteBuf, ModuleName> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ModuleName::container, ByteBufCodecs.INT, ModuleName::anchor,
                ByteBufCodecs.VAR_INT, ModuleName::definition, ByteBufCodecs.VAR_LONG, ModuleName::instance,
                ByteBufCodecs.stringUtf8(64), ModuleName::name, ModuleName::new);
        @Override public Type<ModuleName> type() { return TYPE; }
    }

    public record Rename(int container,String name,String previous) implements CustomPacketPayload {
        private static final Type<Rename> TYPE=new Type<>(EeExtras.rl("pcb_rename"));
        private static final StreamCodec<ByteBuf,Rename> CODEC=StreamCodec.composite(ByteBufCodecs.VAR_INT,Rename::container,
                ByteBufCodecs.stringUtf8(40),Rename::name,ByteBufCodecs.stringUtf8(40),Rename::previous,Rename::new);
        @Override public Type<Rename> type(){return TYPE;}
    }

    public record Topology(int container, CompoundTag data) implements CustomPacketPayload {
        private static final Type<Topology> TYPE = new Type<>(EeExtras.rl("pcb_editor_topology"));
        private static final StreamCodec<ByteBuf, Topology> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Topology::container, ByteBufCodecs.COMPOUND_TAG, Topology::data, Topology::new);
        @Override public Type<Topology> type() { return TYPE; }
    }

    /** Сохранить выделение участка в библиотеке под именем. */
    public record LibrarySave(int container, String name, int first, int last) implements CustomPacketPayload {
        private static final Type<LibrarySave> TYPE = new Type<>(EeExtras.rl("pcb_library_save"));
        private static final StreamCodec<ByteBuf, LibrarySave> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, LibrarySave::container, ByteBufCodecs.stringUtf8(40), LibrarySave::name,
                ByteBufCodecs.VAR_INT, LibrarySave::first, ByteBufCodecs.VAR_INT, LibrarySave::last, LibrarySave::new);
        @Override public Type<LibrarySave> type() { return TYPE; }
    }

    /** Вставить блок из библиотеки в целевую ячейку. */
    public record LibraryLoad(int container, String name, int target) implements CustomPacketPayload {
        private static final Type<LibraryLoad> TYPE = new Type<>(EeExtras.rl("pcb_library_load"));
        private static final StreamCodec<ByteBuf, LibraryLoad> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, LibraryLoad::container, ByteBufCodecs.stringUtf8(40), LibraryLoad::name,
                ByteBufCodecs.VAR_INT, LibraryLoad::target, LibraryLoad::new);
        @Override public Type<LibraryLoad> type() { return TYPE; }
    }

    /** Запрос списка имён записей библиотеки от клиента. */
    public record LibraryList(int container) implements CustomPacketPayload {
        private static final Type<LibraryList> TYPE = new Type<>(EeExtras.rl("pcb_library_list"));
        private static final StreamCodec<ByteBuf, LibraryList> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, LibraryList::container, LibraryList::new);
        @Override public Type<LibraryList> type() { return TYPE; }
    }

    /** Удалить запись библиотеки по имени. */
    public record LibraryDelete(int container, String name) implements CustomPacketPayload {
        private static final Type<LibraryDelete> TYPE = new Type<>(EeExtras.rl("pcb_library_delete"));
        private static final StreamCodec<ByteBuf, LibraryDelete> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, LibraryDelete::container, ByteBufCodecs.stringUtf8(40), LibraryDelete::name,
                LibraryDelete::new);
        @Override public Type<LibraryDelete> type() { return TYPE; }
    }

    /** Ответ клиенту: список имён записей библиотеки. */
    public record LibraryNames(int container, List<String> names) implements CustomPacketPayload {
        private static final Type<LibraryNames> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EeExtras.MOD_ID, "pcb_library_names"));
        static final StreamCodec<ByteBuf, LibraryNames> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, LibraryNames::container,
                ByteBufCodecs.stringUtf8(40).apply(ByteBufCodecs.list()), LibraryNames::names, LibraryNames::new);
        @Override public Type<LibraryNames> type() { return TYPE; }
    }

    /** Запуск изолированной сессии Пробы по текущей топологии платы. */
    public record SimStart(int container) implements CustomPacketPayload {
        private static final Type<SimStart> TYPE = new Type<>(EeExtras.rl("pcb_sim_start"));
        private static final StreamCodec<ByteBuf, SimStart> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SimStart::container, SimStart::new);
        @Override public Type<SimStart> type() { return TYPE; }
    }

    /** Управление вводом Пробы: нажатие/отпускание кнопки или положение ползунка (0..1000). */
    public record SimControl(int container, String input, boolean press, boolean slider, double value)
            implements CustomPacketPayload {
        private static final Type<SimControl> TYPE = new Type<>(EeExtras.rl("pcb_sim_control"));
        private static final StreamCodec<ByteBuf, SimControl> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SimControl::container,
                ByteBufCodecs.stringUtf8(64), SimControl::input,
                ByteBufCodecs.BOOL, SimControl::press,
                ByteBufCodecs.BOOL, SimControl::slider,
                ByteBufCodecs.DOUBLE, SimControl::value, SimControl::new);
        @Override public Type<SimControl> type() { return TYPE; }
    }

    /** Пройти тики симуляции. */
    public record SimTick(int container, int ticks) implements CustomPacketPayload {
        private static final Type<SimTick> TYPE = new Type<>(EeExtras.rl("pcb_sim_tick"));
        private static final StreamCodec<ByteBuf, SimTick> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SimTick::container, ByteBufCodecs.VAR_INT, SimTick::ticks, SimTick::new);
        @Override public Type<SimTick> type() { return TYPE; }
    }

    /** Измерение пробником: V(узел), V(узел,узел), U(элемент), I(элемент), E. */
    public record SimProbe(int container, String spec) implements CustomPacketPayload {
        private static final Type<SimProbe> TYPE = new Type<>(EeExtras.rl("pcb_sim_probe"));
        private static final StreamCodec<ByteBuf, SimProbe> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SimProbe::container, ByteBufCodecs.stringUtf8(128), SimProbe::spec,
                SimProbe::new);
        @Override public Type<SimProbe> type() { return TYPE; }
    }

    /** Очистка сессии Пробы (закрытие экрана, сброс). */
    public record SimCleanup(int container) implements CustomPacketPayload {
        private static final Type<SimCleanup> TYPE = new Type<>(EeExtras.rl("pcb_sim_cleanup"));
        private static final StreamCodec<ByteBuf, SimCleanup> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SimCleanup::container, SimCleanup::new);
        @Override public Type<SimCleanup> type() { return TYPE; }
    }

    /** Состояние сессии Пробы для клиента. */
    public record SimState(int container, boolean running, String label, String unit, double voltage,
            double current, double power, long budget, boolean timedOut, boolean limited, String error)
            implements CustomPacketPayload {
        private static final Type<SimState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EeExtras.MOD_ID, "pcb_sim_state"));
        // В этой версии StreamCodec.composite поддерживает только шесть полей.
        static final StreamCodec<ByteBuf, SimState> CODEC = StreamCodec.of((buf, state) -> {
            ByteBufCodecs.VAR_INT.encode(buf, state.container());
            ByteBufCodecs.BOOL.encode(buf, state.running());
            ByteBufCodecs.STRING_UTF8.encode(buf, state.label());
            ByteBufCodecs.STRING_UTF8.encode(buf, state.unit());
            ByteBufCodecs.DOUBLE.encode(buf, state.voltage());
            ByteBufCodecs.DOUBLE.encode(buf, state.current());
            ByteBufCodecs.DOUBLE.encode(buf, state.power());
            ByteBufCodecs.VAR_LONG.encode(buf, state.budget());
            ByteBufCodecs.BOOL.encode(buf, state.timedOut());
            ByteBufCodecs.BOOL.encode(buf, state.limited());
            ByteBufCodecs.STRING_UTF8.encode(buf, state.error());
        }, buf -> new SimState(
                ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.BOOL.decode(buf),
                ByteBufCodecs.STRING_UTF8.decode(buf), ByteBufCodecs.STRING_UTF8.decode(buf),
                ByteBufCodecs.DOUBLE.decode(buf), ByteBufCodecs.DOUBLE.decode(buf), ByteBufCodecs.DOUBLE.decode(buf),
                ByteBufCodecs.VAR_LONG.decode(buf), ByteBufCodecs.BOOL.decode(buf), ByteBufCodecs.BOOL.decode(buf),
                ByteBufCodecs.STRING_UTF8.decode(buf)));
        @Override public Type<SimState> type() { return TYPE; }
    }

    public static void register(IEventBus bus) { bus.addListener(PcbEditorPackets::registerPayload); }

    private static void registerPayload(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Topology.TYPE, Topology.CODEC, (packet, context) -> {
            if (context.player().containerMenu instanceof PcbEditorMenu menu) menu.receiveTopology(packet);
        });
        event.registrar("1").playToServer(Rename.TYPE,Rename.CODEC,(packet,context)->{
            var player=context.player();
            if(player.containerMenu instanceof PcbEditorMenu menu && menu.containerId==packet.container() && menu.stillValid(player))menu.renameProject(packet);
        });
        event.registrar("1").playToServer(ModuleName.TYPE,ModuleName.CODEC,(packet,context)->{
            var player=context.player();
            if(player.containerMenu instanceof PcbEditorMenu menu && menu.containerId==packet.container() && menu.stillValid(player))menu.applyModuleName(packet);
        });
        event.registrar("1").playToServer(Region.TYPE, Region.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container() && menu.stillValid(player))
                menu.applyRegion(packet);
        });
        event.registrar("1").playToServer(Parameters.TYPE, Parameters.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container() && menu.stillValid(player))
                menu.applyParameters(packet);
        });
        event.registrar("1").playToServer(LibrarySave.TYPE, LibrarySave.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container() && menu.stillValid(player))
                menu.saveLibrary(packet);
        });
        event.registrar("1").playToServer(LibraryLoad.TYPE, LibraryLoad.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container() && menu.stillValid(player))
                menu.loadLibrary(packet);
        });
        event.registrar("1").playToServer(LibraryList.TYPE, LibraryList.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container() && menu.stillValid(player))
                menu.listLibrary();
        });
        event.registrar("1").playToServer(LibraryDelete.TYPE, LibraryDelete.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container() && menu.stillValid(player))
                menu.deleteLibrary(packet);
        });
        event.registrar("2").playToClient(LibraryNames.TYPE, LibraryNames.CODEC, (packet, context) -> {
            if (context.player().containerMenu instanceof PcbEditorMenu menu) menu.receiveLibraryNames(packet);
        });
        event.registrar("1").playToServer(SimStart.TYPE, SimStart.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container()
                    && menu.stillValid(player)) menu.simStart();
        });
        event.registrar("1").playToServer(SimControl.TYPE, SimControl.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container()
                    && menu.stillValid(player))
                menu.simControl(packet.input(), packet.press(), packet.slider(), packet.value());
        });
        event.registrar("1").playToServer(SimTick.TYPE, SimTick.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container()
                    && menu.stillValid(player)) menu.simTick(packet.ticks());
        });
        event.registrar("1").playToServer(SimProbe.TYPE, SimProbe.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container()
                    && menu.stillValid(player)) menu.simProbe(packet.spec());
        });
        event.registrar("1").playToServer(SimCleanup.TYPE, SimCleanup.CODEC, (packet, context) -> {
            var player = context.player();
            if (player.containerMenu instanceof PcbEditorMenu menu && menu.containerId == packet.container()
                    && menu.stillValid(player)) menu.simCleanup();
        });
        event.registrar("2").playToClient(SimState.TYPE, SimState.CODEC, (packet, context) -> {
            if (context.player().containerMenu instanceof PcbEditorMenu menu) menu.receiveSimState(packet);
        });
    }
}
