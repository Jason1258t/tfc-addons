package ee.extras.devtest;

import com.mojang.brigadier.CommandDispatcher;
import dan200.computercraft.shared.ModRegistry;
import dan200.computercraft.shared.computer.blocks.ComputerBlockEntity;
import ee.extras.EeExtras;
import ee.extras.computer.PcbCcPortBlock;
import ee.extras.computer.PcbCcPortBlockEntity;
import ee.extras.computer.PcbCcPortRegistration;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbItems;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.UUID;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;

/** /rectest pcbccport — проверка порта CC: Tweaked: порт подключён к плате, устройство порта видно. */
public final class PcbCcPortTest {
    private static final BlockPos PCB = new BlockPos(11, -59, 4);
    private static final BlockPos PORT = new BlockPos(11, -59, 5);
    private static final BlockPos COMPUTER = new BlockPos(11, -59, 6);
    private static final String nonce = UUID.randomUUID().toString();

    private PcbCcPortTest() {}

    /** Плата с модулями L3 на шине (cc, alpha, beta); ставится обычным путём placement. */
    private static void placeTimerBoard(ServerLevel level) throws ReflectiveOperationException {
        Class<?> wiring = Class.forName("ee.extras.pcb.PcbWiring"), busNames = Class.forName("ee.extras.pcb.PcbModuleBusNames");
        var kinds = wiring.getDeclaredField("KINDS");
        kinds.setAccessible(true);
        java.util.List<ee.extras.pcb.PcbCircuitDevice.Kind> kindList = java.util.List.of((ee.extras.pcb.PcbCircuitDevice.Kind[]) kinds.get(null));
        ee.extras.pcb.PcbCircuitDevice.Kind L3_CC_PORT = ee.extras.pcb.PcbCircuitDevice.Kind.L3_CC_PORT;
        ee.extras.pcb.PcbCircuitDevice.Kind L3_TIMER = ee.extras.pcb.PcbCircuitDevice.Kind.L3_TIMER;
        var tag = ee.extras.pcb.PcbTopology.create(3);
        for (int y = 1; y <= 13; y++) {
            ee.extras.pcb.PcbTopology.set(tag, 0, 16 * y + 4, ee.extras.pcb.PcbTopology.BUS);
        }
        int[] anchors = {37, 101, 181};
        String[] names = {"cc", "alpha", "beta"};
        for (int i = 0; i < anchors.length; i++) {
            int anchor = anchors[i];
            ee.extras.pcb.PcbCircuitDevice.Kind kind = anchor == 37 ? L3_CC_PORT : L3_TIMER;
            int type = kindList.indexOf(kind);
            ee.extras.pcb.PcbTopology.set(tag, 0, anchor, ee.extras.pcb.PcbTopology.COMPONENT);
            int definition = (int) PcbModulesTest.call(wiring, null, "component", type, 0, 5, 3, false);
            PcbModulesTest.call(ee.extras.pcb.PcbTopology.class, null, "setPart", tag, 0, anchor, definition);
            for (int pin = 0; pin < 3; pin++) {
                int cell = (int) PcbModulesTest.call(wiring, null, "pinCell", anchor, definition, pin);
                ee.extras.pcb.PcbTopology.set(tag, 0, cell, pin == 0 ? ee.extras.pcb.PcbTopology.BUS : ee.extras.pcb.PcbTopology.TRACE);
            }
            PcbModulesTest.call(busNames, null, "put", tag, anchor, names[i]);
        }
        var board = PcbItems.L3_BOARD.toStack();
        ee.extras.pcb.PcbTopology.attach(board, tag);
        ((PcbCircuitBlock) level.getBlockState(PCB).getBlock()).setPlacedBy(level, PCB, level.getBlockState(PCB),
                FakePlayerFactory.getMinecraft(level), board);
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("pcbccport").requires(c -> c.hasPermission(2)).executes(c -> {
            CommandSourceStack source = c.getSource();
            ComputerPowerTest.setup(source, false);
            ServerLevel level = source.getLevel();

            // 1. Поставить кастомную плату (CUSTOM, UP) обычным путём placement.
            DevTest.place(level, PCB, Blocks.AIR.defaultBlockState());
            DevTest.place(level, PCB, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState()
                    .setValue(PcbCircuitBlock.CUSTOM, true)
                    .setValue(PcbCircuitBlock.FACING, Direction.UP));
            try {
                placeTimerBoard(level);
            } catch (ReflectiveOperationException e) {
                source.sendFailure(Component.literal("CC SETUP FAIL: плата не собрана: " + e));
                return 0;
            }

            // 2. Красный блок на северной стороне платы и порт CC, глядящий на плату.
            level.setBlock(PCB.north(), Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            BlockState portState = PcbCcPortRegistration.PCB_CC_PORT_BLOCK.get().defaultBlockState()
                    .setValue(PcbCcPortBlock.FACING, Direction.NORTH);
            level.setBlock(PORT, portState, 3);
            var portBe = level.getBlockEntity(PORT);
            if (!(portBe instanceof PcbCcPortBlockEntity port)) {
                source.sendSuccess(() -> Component.literal("CC SETUP FAIL: нет блока порта на " + PORT), false);
                return 0;
            }

            // 3. Привязка порта к плате.
            port.refreshDevice(level, PORT);
            if (port.device() == null) {
                source.sendSuccess(() -> Component.literal("CC SETUP FAIL: порт не привязан к плате"), false);
                return 0;
            }

            source.sendSuccess(() -> Component.literal("CC SETUP OK"), false);
            System.out.println("CC SETUP OK");
            return 1;
        }));

        d.register(Commands.literal("pcbboot").requires(c -> c.hasPermission(2)).executes(c -> {
            CommandSourceStack source = c.getSource();
            ServerLevel level = source.getLevel();

            var desktop = level.getBlockEntity(COMPUTER);
            if (!(desktop instanceof ComputerBlockEntity computerBe)) {
                source.sendSuccess(() -> Component.literal("PCB BOOT FAIL: нет компьютера на " + COMPUTER), false);
                return 0;
            }
            var computer = computerBe.createServerComputer();
            var mount = computer.createRootMount();
            String script = luaScript();
            try (var file = mount.openFile("startup.lua", Set.of(StandardOpenOption.WRITE, CREATE, TRUNCATE_EXISTING))) {
                file.write(ByteBuffer.wrap(script.getBytes(StandardCharsets.UTF_8)));
            } catch (IOException e) {
                throw new IllegalStateException("Не удалось записать программу Lua", e);
            }
            computer.turnOn();
            source.sendSuccess(() -> Component.literal("PCB BOOT OK: startup.lua записан, ПК включён"), false);
            return 1;
        }));

        d.register(Commands.literal("pcbproof").requires(c -> c.hasPermission(2)).then(Commands.argument("phase", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(c -> {
            CommandSourceStack source = c.getSource();
            ServerLevel level = source.getLevel();
            String phase = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "phase");

            if (!Set.of("ready","gone","back","cold","off").contains(phase)) return 0;
            boolean skipFile = "cold".equals(phase) || "off".equals(phase);
            if (!skipFile) {
                var desktop = level.getBlockEntity(COMPUTER);
                if (!(desktop instanceof ComputerBlockEntity computerBe)) {
                    source.sendSuccess(() -> Component.literal("CC PROOF FAIL: нет компьютера на " + COMPUTER), false);
                    return 0;
                }
                try (var in = java.nio.channels.Channels.newInputStream(computerBe.createServerComputer().createRootMount().openForRead("cc-proof"))) {
                    if (!new String(in.readAllBytes(), StandardCharsets.UTF_8).equals(nonce + ":" + phase)) {
                        source.sendSuccess(() -> Component.literal("CC PROOF FAIL: proof mismatch"), false);
                        return 0;
                    }
                } catch (IOException e) {
                    source.sendSuccess(() -> Component.literal("CC PROOF FAIL: " + e), false);
                    return 0;
                }
            }

            if ("gone".equals(phase)) {
                if (!level.isEmptyBlock(PORT)) {
                    source.sendSuccess(() -> Component.literal("CC PROOF FAIL: порт не пуст"), false);
                    return 0;
                }
            } else {
                var portBe = level.getBlockEntity(PORT);
                if (!(portBe instanceof PcbCcPortBlockEntity port)) {
                    source.sendSuccess(() -> Component.literal("CC PROOF FAIL: нет порта на " + PORT), false);
                    return 0;
                }
                port.refreshDevice(level, PORT);
                var dev = port.device();
                if (dev == null) return 0;
                if ("off".equals(phase)) {
                    try {
                        dev.ccRead("alpha", "period", 0);
                        source.sendSuccess(() -> Component.literal("CC PROOF FAIL: чтение должно бросать IllegalStateException"), false);
                        return 0;
                    } catch (IllegalStateException ignored) {
                    }
                    try {
                        dev.ccWrite("alpha", "period", 0, 999);
                        source.sendSuccess(() -> Component.literal("CC PROOF FAIL: запись должна бросать IllegalStateException"), false);
                        return 0;
                    } catch (IllegalStateException ignored) {
                    }
                } else {
                    long alpha = dev.ccRead("alpha", "period", 0);
                    long beta = dev.ccRead("beta", "period", 0);
                    if (alpha != 731L || beta != 1971L) {
                        source.sendSuccess(() -> Component.literal("CC PROOF FAIL: таймеры " + alpha + " " + beta), false);
                        return 0;
                    }
                }
            }

            source.sendSuccess(() -> Component.literal("CC PROOF OK " + phase), false);
            System.out.println("CC PROOF OK " + phase);
            return 1;
        })));
    }

    private static String luaScript() {
        return """
                local p = assert(peripheral.find("cc_port"), "cc_port не найден")
                local original = peripheral.getName(p)
                p.write("alpha", "period", 0, 731)
                p.write("beta", "period", 0, 1971)
                assert(p.read("alpha", "period", 0) == 731, "alpha.period не прочитан")
                assert(p.read("beta", "period", 0) == 1971, "beta не прочитана")
                assert(not pcall(function() p.write("ram", "[]", 0, 1) end), "ghost.ram доступен для записи")
                assert(not pcall(function() p.write("alpha", "left", 0, 1) end), "alpha.left доступен для записи")
                assert(not pcall(function() p.write("alpha", "period", 1, 1) end), "alpha.period индекс 1 доступен для записи")
                assert(not pcall(function() p.write("alpha", "period", 0, 12001) end), "alpha.period значение 12001 доступно для записи")
                local f = assert(fs.open("cc-proof", "w"))
                f.write("NONCE" .. ":ready")
                f.close()
                local _, side
                repeat
                    _, side = os.pullEvent("peripheral_detach")
                until side == original
                assert(peripheral.find("cc_port") == nil, "порт всё ещё доступен после отключения")
                local f = assert(fs.open("cc-proof", "w"))
                f.write("NONCE" .. ":gone")
                f.close()
                repeat
                    _, side = os.pullEvent("peripheral")
                until side == original
                p = assert(peripheral.find("cc_port"), "порт не найден после подключения")
                assert(p.read("alpha", "period", 0) == 731, "alpha.period не сохранён после отключения")
                assert(p.read("beta", "period", 0) == 1971, "beta не сохранена после отключения")
                fs.delete("startup.lua")
                local f = assert(fs.open("cc-proof", "w"))
                f.write("NONCE" .. ":back")
                f.close()
                """.replace("NONCE", nonce);
    }
}
