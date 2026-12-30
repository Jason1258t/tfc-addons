package ee.extras.pcb;

import ee.extras.EeExtras;
import io.netty.buffer.ByteBuf;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Пакеты редактора программы L3. Единственная точка записи программы — серверное меню
 * {@link PcbProgramMenu} открытой платы: запрос принимается только при совпадении типа меню,
 * идентификатора контейнера, позиции платы и пока меню действительно (игрок рядом, плата на месте).
 * Чужой или устаревший запрос ничего не меняет. Сервер сам компилирует исходник и возвращает
 * результат — ошибку с номером строки; текст с клиента не исполняется.
 */
public final class PcbProgramPackets {
    /** Предел текста в ответах: длинные диагностические цепочки обрезаются, кодек не ломается. */
    static final int TEXT_LIMIT = 1024;
    private static final String ELLIPSIS = "…";
    private static final PcbCircuitDevice.ProgramResult NO_BOARD = new PcbCircuitDevice.ProgramResult(false, "Плата недоступна", -1);

    private PcbProgramPackets() {}

    /** Запрос к плате: контейнер открытого меню программы и позиция платы совпадают с меню. */
    private interface Request {
        int container();

        BlockPos pos();
    }

    /** Клиент → сервер: проверить исходный код (без записи в ПЗУ). */
    public record ProgramCode(int container, int bx, int by, int bz, String source) implements Request, CustomPacketPayload {
        private static final Type<ProgramCode> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EeExtras.MOD_ID, "pcb_program_code"));
        static final StreamCodec<ByteBuf, ProgramCode> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ProgramCode::container,
                ByteBufCodecs.INT, ProgramCode::bx,
                ByteBufCodecs.INT, ProgramCode::by,
                ByteBufCodecs.INT, ProgramCode::bz,
                ByteBufCodecs.stringUtf8(65536), ProgramCode::source,
                ProgramCode::new);
        @Override public BlockPos pos() { return new BlockPos(bx, by, bz); }
        @Override public Type<ProgramCode> type() { return TYPE; }
    }

    /** Клиент → сервер: записать исходный код в ПЗУ (сервер компилирует сам). */
    public record WriteEeprom(int container, int bx, int by, int bz, String source) implements Request, CustomPacketPayload {
        private static final Type<WriteEeprom> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EeExtras.MOD_ID, "pcb_write_eeprom"));
        static final StreamCodec<ByteBuf, WriteEeprom> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, WriteEeprom::container,
                ByteBufCodecs.INT, WriteEeprom::bx,
                ByteBufCodecs.INT, WriteEeprom::by,
                ByteBufCodecs.INT, WriteEeprom::bz,
                ByteBufCodecs.stringUtf8(65536), WriteEeprom::source,
                WriteEeprom::new);
        @Override public BlockPos pos() { return new BlockPos(bx, by, bz); }
        @Override public Type<WriteEeprom> type() { return TYPE; }
    }

    /** Клиент → сервер: управление CPU (0=пуск, 1=стоп, 2=сброс). */
    public record CpuControl(int container, int bx, int by, int bz, int action) implements Request, CustomPacketPayload {
        private static final Type<CpuControl> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EeExtras.MOD_ID, "pcb_cpu_control"));
        static final StreamCodec<ByteBuf, CpuControl> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CpuControl::container,
                ByteBufCodecs.INT, CpuControl::bx,
                ByteBufCodecs.INT, CpuControl::by,
                ByteBufCodecs.INT, CpuControl::bz,
                ByteBufCodecs.VAR_INT, CpuControl::action,
                CpuControl::new);
        @Override public BlockPos pos() { return new BlockPos(bx, by, bz); }
        @Override public Type<CpuControl> type() { return TYPE; }
    }

    /** Сервер → клиент: результат компиляции или записи; применяется только экраном того же контейнера. */
    public record CompileResult(int container, boolean ok, String error, int errorLine) implements CustomPacketPayload {
        private static final Type<CompileResult> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EeExtras.MOD_ID, "pcb_compile_result"));
        static final StreamCodec<ByteBuf, CompileResult> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CompileResult::container,
                ByteBufCodecs.BOOL, CompileResult::ok,
                ByteBufCodecs.stringUtf8(TEXT_LIMIT), CompileResult::error,
                ByteBufCodecs.VAR_INT, CompileResult::errorLine,
                CompileResult::new);
        @Override public Type<CompileResult> type() { return TYPE; }
    }

    /**
     * Сервер → клиент: фактическое состояние CPU платы — исполнение, остановка, ошибка со строкой
     * и причина, по которой программа из ПЗУ не загрузилась.
     */
    public record CpuStatus(int container, boolean running, boolean halted, boolean errored, int pc, int budget, int waitTicks,
                            String error, int errorLine, String loadError, int loadErrorLine) implements CustomPacketPayload {
        private static final Type<CpuStatus> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EeExtras.MOD_ID, "pcb_cpu_status"));
        // StreamCodec.composite поддерживает только шесть полей.
        static final StreamCodec<ByteBuf, CpuStatus> CODEC = StreamCodec.of((buf, status) -> {
            ByteBufCodecs.VAR_INT.encode(buf, status.container());
            ByteBufCodecs.BOOL.encode(buf, status.running());
            ByteBufCodecs.BOOL.encode(buf, status.halted());
            ByteBufCodecs.BOOL.encode(buf, status.errored());
            ByteBufCodecs.VAR_INT.encode(buf, status.pc());
            ByteBufCodecs.VAR_INT.encode(buf, status.budget());
            ByteBufCodecs.VAR_INT.encode(buf, status.waitTicks());
            ByteBufCodecs.stringUtf8(TEXT_LIMIT).encode(buf, status.error());
            ByteBufCodecs.VAR_INT.encode(buf, status.errorLine());
            ByteBufCodecs.stringUtf8(TEXT_LIMIT).encode(buf, status.loadError());
            ByteBufCodecs.VAR_INT.encode(buf, status.loadErrorLine());
        }, buf -> new CpuStatus(
                ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.BOOL.decode(buf), ByteBufCodecs.BOOL.decode(buf),
                ByteBufCodecs.BOOL.decode(buf), ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.stringUtf8(TEXT_LIMIT).decode(buf),
                ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.stringUtf8(TEXT_LIMIT).decode(buf),
                ByteBufCodecs.VAR_INT.decode(buf)));
        @Override public Type<CpuStatus> type() { return TYPE; }
    }

    /** Действия управления CPU. */
    public static final int CPU_START = 0;
    public static final int CPU_STOP = 1;
    public static final int CPU_RESET = 2;

    public static void register(IEventBus bus) { bus.addListener(PcbProgramPackets::registerPayload); }

    private static void registerPayload(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(ProgramCode.TYPE, ProgramCode.CODEC, (packet, context) -> context.enqueueWork(() -> {
            ServerPlayer player = (ServerPlayer) context.player();
            PcbProgramMenu menu = accept(player, packet);
            if (menu == null) return;
            PcbCircuitDevice device = menu.device();
            sendResult(player, packet.container(), device == null ? NO_BOARD : device.checkProgram(packet.source()));
        }));

        event.registrar("1").playToServer(WriteEeprom.TYPE, WriteEeprom.CODEC, (packet, context) -> context.enqueueWork(() -> {
            ServerPlayer player = (ServerPlayer) context.player();
            PcbProgramMenu menu = accept(player, packet);
            if (menu == null) return;
            PcbCircuitDevice device = menu.device();
            sendResult(player, packet.container(), device == null ? NO_BOARD : device.installProgram(packet.source()));
            sendStatus(player, packet.container(), device);
        }));

        event.registrar("1").playToServer(CpuControl.TYPE, CpuControl.CODEC, (packet, context) -> context.enqueueWork(() -> {
            ServerPlayer player = (ServerPlayer) context.player();
            PcbProgramMenu menu = accept(player, packet);
            if (menu == null) return;
            PcbCircuitDevice device = menu.device();
            sendResult(player, packet.container(), device == null ? NO_BOARD : device.cpuControl(packet.action()));
            sendStatus(player, packet.container(), device);
        }));
    }

    /**
     * Допуск запроса: только открытое в данный момент меню программы с тем же идентификатором
     * контейнера и той же платой, всё ещё доступное игроку. Иначе запрос чужой или устаревший.
     */
    static PcbProgramMenu accept(ServerPlayer player, Request request) {
        if (!(player.containerMenu instanceof PcbProgramMenu menu)) return null;
        if (!matches(menu, request.container(), request.pos())) return null;
        return menu.stillValid(player) ? menu : null;
    }

    /** Часть допуска без игрока: меню программы, тот же контейнер и та же плата. */
    static boolean matches(PcbProgramMenu menu, int container, BlockPos pos) {
        return matches(menu.containerId, menu.pos(), container, pos);
    }

    /** Сравнение идентификатора контейнера и позиции платы: чужое меню или чужая плата не совпадают. */
    static boolean matches(int menuContainer, BlockPos menuPos, int container, BlockPos pos) {
        return menuContainer == container && menuPos.equals(pos);
    }

    private static void sendResult(ServerPlayer player, int container, PcbCircuitDevice.ProgramResult result) {
        PacketDistributor.sendToPlayer(player, new CompileResult(container, result.ok(), brief(result.error()), result.line()));
    }

    private static void sendStatus(ServerPlayer player, int container, PcbCircuitDevice device) {
        CpuStatus status = device == null
                ? new CpuStatus(container, false, false, false, 0, 0, 0, "Плата недоступна", -1, "", -1)
                : device.cpuStatus(container);
        PacketDistributor.sendToPlayer(player, new CpuStatus(status.container(), status.running(), status.halted(), status.errored(),
                status.pc(), status.budget(), status.waitTicks(), brief(status.error()), status.errorLine(),
                brief(status.loadError()), status.loadErrorLine()));
    }

    /** Текст ответа в пределах кодека (лимит в байтах UTF-8); null даёт пустую строку. */
    static String brief(String text) {
        if (text == null || text.isEmpty()) return "";
        if (text.length() <= TEXT_LIMIT / 4 && text.getBytes(StandardCharsets.UTF_8).length <= TEXT_LIMIT) return text;
        StringBuilder kept = new StringBuilder();
        int used = ELLIPSIS.getBytes(StandardCharsets.UTF_8).length;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            int bytes = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (used + bytes > TEXT_LIMIT) break;
            kept.appendCodePoint(codePoint);
            used += bytes;
            offset += Character.charCount(codePoint);
        }
        return kept + ELLIPSIS;
    }

    /** Регистрация клиентских обработчиков пакетов (вызывается из PcbClient только на клиенте). */
    public static void registerClientHandlers(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(CompileResult.TYPE, CompileResult.CODEC, (packet, context) -> {
            context.enqueueWork(() -> {
                // Результат чужого или уже закрытого экрана не показывается.
                var screen = net.minecraft.client.Minecraft.getInstance().screen;
                if (screen instanceof PcbProgramScreen programScreen && programScreen.containerId() == packet.container()) {
                    programScreen.onCompileResult(packet.ok(), packet.error(), packet.errorLine());
                }
            });
        });
        event.registrar("1").playToClient(CpuStatus.TYPE, CpuStatus.CODEC, (packet, context) -> {
            context.enqueueWork(() -> {
                var screen = net.minecraft.client.Minecraft.getInstance().screen;
                if (screen instanceof PcbProgramScreen programScreen && programScreen.containerId() == packet.container()) {
                    programScreen.onCpuStatus(packet);
                }
            });
        });
    }
}
