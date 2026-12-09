package ee.extras.pcb;

import ee.extras.EeExtras;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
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
    }
}
