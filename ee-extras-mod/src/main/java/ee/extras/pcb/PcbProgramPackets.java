package ee.extras.pcb;

import ee.extras.EeExtras;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.ServerPlayer;

/**
 * Пакеты редактора программы L3.
 * Клиент только отправляет исходный код и команды управления CPU.
 * Сервер компилирует код сам, валидирует байткод и записывает в ПЗУ —
 * nessuna удалённого исполнения текста с клиента.
 * <p>
 * Позиция платы передаётся как три int (x, y, z), чтобы не зависеть от BlockPos.STREAM_CODEC.
 */
public final class PcbProgramPackets {
    private PcbProgramPackets() {}

    /** Клиент → сервер: исходный код программы для компиляции (без записи в ПЗУ). */
    public record ProgramCode(int container, int bx, int by, int bz, String source) implements CustomPacketPayload {
        private static final Type<ProgramCode> TYPE = new Type<>(EeExtras.rl("pcb_program_code"));
        private static final StreamCodec<ByteBuf, ProgramCode> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ProgramCode::container,
                ByteBufCodecs.INT, ProgramCode::bx,
                ByteBufCodecs.INT, ProgramCode::by,
                ByteBufCodecs.INT, ProgramCode::bz,
                ByteBufCodecs.stringUtf8(65536), ProgramCode::source,
                ProgramCode::new);
        @Override public Type<ProgramCode> type() { return TYPE; }
        public net.minecraft.core.BlockPos pos() { return new net.minecraft.core.BlockPos(bx, by, bz); }
    }

    /** Сервер → клиент: результат компиляции. */
    public record CompileResult(int container, boolean ok, String error, int errorLine) implements CustomPacketPayload {
        private static final Type<CompileResult> TYPE = new Type<>(EeExtras.rl("pcb_compile_result"));
        private static final StreamCodec<ByteBuf, CompileResult> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CompileResult::container,
                ByteBufCodecs.BOOL, CompileResult::ok,
                ByteBufCodecs.stringUtf8(512), CompileResult::error,
                ByteBufCodecs.VAR_INT, CompileResult::errorLine,
                CompileResult::new);
        @Override public Type<CompileResult> type() { return TYPE; }
    }

    /** Клиент → сервер: записать исходный код в ПЗУ (сервер компилирует сам). */
    public record WriteEeprom(int container, int bx, int by, int bz, String source) implements CustomPacketPayload {
        private static final Type<WriteEeprom> TYPE = new Type<>(EeExtras.rl("pcb_write_eeprom"));
        private static final StreamCodec<ByteBuf, WriteEeprom> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, WriteEeprom::container,
                ByteBufCodecs.INT, WriteEeprom::bx,
                ByteBufCodecs.INT, WriteEeprom::by,
                ByteBufCodecs.INT, WriteEeprom::bz,
                ByteBufCodecs.stringUtf8(65536), WriteEeprom::source,
                WriteEeprom::new);
        @Override public Type<WriteEeprom> type() { return TYPE; }
        public net.minecraft.core.BlockPos pos() { return new net.minecraft.core.BlockPos(bx, by, bz); }
    }

    /** Клиент → сервер: управление CPU (0=start, 1=stop, 2=reset). */
    public record CpuControl(int container, int bx, int by, int bz, int action) implements CustomPacketPayload {
        private static final Type<CpuControl> TYPE = new Type<>(EeExtras.rl("pcb_cpu_control"));
        private static final StreamCodec<ByteBuf, CpuControl> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CpuControl::container,
                ByteBufCodecs.INT, CpuControl::bx,
                ByteBufCodecs.INT, CpuControl::by,
                ByteBufCodecs.INT, CpuControl::bz,
                ByteBufCodecs.VAR_INT, CpuControl::action,
                CpuControl::new);
        @Override public Type<CpuControl> type() { return TYPE; }
        public net.minecraft.core.BlockPos pos() { return new net.minecraft.core.BlockPos(bx, by, bz); }
    }

    /** Сервер → клиент: открыть экран программы L3 для платы на заданной позиции. */
    public record OpenProgramScreen(int bx, int by, int bz) implements CustomPacketPayload {
        private static final Type<OpenProgramScreen> TYPE = new Type<>(EeExtras.rl("pcb_open_program_screen"));
        private static final StreamCodec<ByteBuf, OpenProgramScreen> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, OpenProgramScreen::bx,
                ByteBufCodecs.INT, OpenProgramScreen::by,
                ByteBufCodecs.INT, OpenProgramScreen::bz,
                OpenProgramScreen::new);
        @Override public Type<OpenProgramScreen> type() { return TYPE; }
        public net.minecraft.core.BlockPos pos() { return new net.minecraft.core.BlockPos(bx, by, bz); }
    }

    /** Действия управления CPU. */
    public static final int CPU_START = 0;
    public static final int CPU_STOP = 1;
    public static final int CPU_RESET = 2;

    public static void register(IEventBus bus) { bus.addListener(PcbProgramPackets::registerPayload); }

    private static void registerPayload(RegisterPayloadHandlersEvent event) {
        // Клиент отправляет исходный код на компиляцию; сервер отвечает CompileResult.
        event.registrar("1").playToServer(ProgramCode.TYPE, ProgramCode.CODEC, (packet, context) -> {
            context.enqueueWork(() -> {
                var player = context.player();
                if (!(player.containerMenu instanceof PcbProgramMenu menu)
                        || menu.containerId != packet.container() || !menu.stillValid(player)) return;
                var device = menu.device();
                if (device == null) return;
                device.handleProgramCode(player, packet.pos(), packet.source());
            });
        });

        // Клиент просит записать код в ПЗУ (сервер компилирует сам).
        event.registrar("1").playToServer(WriteEeprom.TYPE, WriteEeprom.CODEC, (packet, context) -> {
            context.enqueueWork(() -> {
                var player = context.player();
                if (!(player.containerMenu instanceof PcbProgramMenu menu)
                        || menu.containerId != packet.container() || !menu.stillValid(player)) return;
                var device = menu.device();
                if (device == null) return;
                device.handleWriteEeprom(player, packet.pos(), packet.source());
            });
        });

        // Клиент управляет CPU (пуск/стоп/сброс).
        event.registrar("1").playToServer(CpuControl.TYPE, CpuControl.CODEC, (packet, context) -> {
            context.enqueueWork(() -> {
                var player = context.player();
                if (!(player.containerMenu instanceof PcbProgramMenu menu)
                        || menu.containerId != packet.container() || !menu.stillValid(player)) return;
                var device = menu.device();
                if (device == null) return;
                device.handleCpuControl(player, packet.pos(), packet.action());
            });
        });
    }

    /** Отправить результат компиляции клиенту. */
    public static void sendCompileResult(ServerPlayer player, int container, boolean ok, String error, int errorLine) {
        PacketDistributor.sendToPlayer(player, new CompileResult(container, ok, error, errorLine));
    }

    /** Регистрация клиентских обработчиков пакетов (вызывается из PcbClient только на клиенте). */
    public static void registerClientHandlers(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(CompileResult.TYPE, CompileResult.CODEC, (packet, context) -> {
            context.enqueueWork(() -> {
                var screen = net.minecraft.client.Minecraft.getInstance().screen;
                if (screen instanceof PcbProgramScreen programScreen) {
                    programScreen.onCompileResult(packet.ok(), packet.error(), packet.errorLine());
                }
            });
        });
        event.registrar("1").playToClient(OpenProgramScreen.TYPE, OpenProgramScreen.CODEC, (packet, context) -> {
            context.enqueueWork(() -> {
                var minecraft = net.minecraft.client.Minecraft.getInstance();
                minecraft.setScreen(new PcbProgramScreen(packet.pos()));
            });
        });
    }
}
