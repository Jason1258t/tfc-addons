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

/** /rectest pcbccport — проверка порта CC: Tweaked: порт подключён к плате, компьютер видит периферию,
 * чтение/запись шинных регистров работают. */
public final class PcbCcPortTest {
    private static final BlockPos PCB = new BlockPos(4, -60, 4);
    private static final BlockPos PORT = new BlockPos(5, -60, 4);
    private static final BlockPos COMPUTER = new BlockPos(6, -60, 4);

    private PcbCcPortTest() {}

    /** Плата с одним таймером L3, именованным «timer» на шине; ставится обычным путём placement. */
    private static void placeTimerBoard(ServerLevel level) throws ReflectiveOperationException {
        Class<?> wiring = Class.forName("ee.extras.pcb.PcbWiring"), busNames = Class.forName("ee.extras.pcb.PcbModuleBusNames");
        var kinds = wiring.getDeclaredField("KINDS");
        kinds.setAccessible(true);
        int type = java.util.List.of((ee.extras.pcb.PcbCircuitDevice.Kind[]) kinds.get(null)).indexOf(ee.extras.pcb.PcbCircuitDevice.Kind.L3_TIMER);
        var tag = ee.extras.pcb.PcbTopology.create(3);
        int anchor = 5 * 16 + 5;
        ee.extras.pcb.PcbTopology.set(tag, 0, anchor, ee.extras.pcb.PcbTopology.COMPONENT);
        int definition = (int) PcbModulesTest.call(wiring, null, "component", type, 0, 5, 3, false);
        PcbModulesTest.call(ee.extras.pcb.PcbTopology.class, null, "setPart", tag, 0, anchor, definition);
        for (int pin = 0; pin < 3; pin++) {
            int cell = (int) PcbModulesTest.call(wiring, null, "pinCell", anchor, definition, pin);
            ee.extras.pcb.PcbTopology.set(tag, 0, cell, pin == 0 ? ee.extras.pcb.PcbTopology.BUS : ee.extras.pcb.PcbTopology.TRACE);
        }
        PcbModulesTest.call(busNames, null, "ensure", tag, anchor);
        var board = PcbItems.L3_BOARD.toStack();
        ee.extras.pcb.PcbTopology.attach(board, tag);
        ((PcbCircuitBlock) level.getBlockState(PCB).getBlock()).setPlacedBy(level, PCB, level.getBlockState(PCB),
                FakePlayerFactory.getMinecraft(level), board);
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("pcbccport").executes(c -> {
            ServerLevel level = c.getSource().getLevel();
            int checks = 0;

            // 1. Поставить плату с одним таймером L3, именованным «timer» на шине — обычным путём placement.
            //    Общего массива ОЗУ у платы больше нет: память данных — только именованный модуль под питанием.
            DevTest.place(level, PCB, Blocks.AIR.defaultBlockState());
            DevTest.place(level, PCB, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
            try { placeTimerBoard(level); }
            catch (ReflectiveOperationException e) {
                c.getSource().sendFailure(Component.literal("CC PORT FAIL: плата с таймером не собрана: " + e));
                return 0;
            }
            var pcbBe = level.getBlockEntity(PCB);
            checks++;
            if (!(pcbBe instanceof ee.extras.pcb.PcbCircuitBlockEntity)) {
                c.getSource().sendSuccess(() -> Component.literal("CC PORT FAIL: нет платы на " + PCB), false);
                return 0;
            }

            // 2. Поставить порт CC рядом с платой
            BlockState portState = PcbCcPortRegistration.PCB_CC_PORT_BLOCK.get().defaultBlockState()
                    .setValue(PcbCcPortBlock.FACING, Direction.WEST);
            level.setBlock(PORT, portState, 3);
            var portBe = level.getBlockEntity(PORT);
            checks++;
            if (!(portBe instanceof PcbCcPortBlockEntity port)) {
                c.getSource().sendSuccess(() -> Component.literal("CC PORT FAIL: нет блока порта на " + PORT), false);
                return 0;
            }

            // 3. Проверить привязку порта к плате
            port.refreshDevice(level, PORT);
            checks++;
            if (port.device() == null) {
                c.getSource().sendSuccess(() -> Component.literal("CC PORT FAIL: порт не привязан к плате"), false);
                return 0;
            }

            // Шинный регистр именованного модуля доступен с сервера: таймер «timer» на шине этой платы.
            var circuit = port.device();
            circuit.writeBusRegByName("timer", "period", 0, 731);
            checks++;
            if (circuit.readBusRegByName("timer", "period", 0) != 731) {
                c.getSource().sendSuccess(() -> Component.literal("CC PORT FAIL: таймер timer не привязан к шине платы"), false);
                return 0;
            }

            // 4. Поставить компьютер CC рядом с портом
            level.setBlock(COMPUTER, ModRegistry.Blocks.COMPUTER_NORMAL.get().defaultBlockState(), 3);
            var computerBe = level.getBlockEntity(COMPUTER);
            checks++;
            if (!(computerBe instanceof ComputerBlockEntity desktop)) {
                c.getSource().sendSuccess(() -> Component.literal("CC PORT FAIL: нет компьютера CC на " + COMPUTER), false);
                return 0;
            }

            // 5. Включить компьютер и проверить peripheral.find("cc_port")
            var computer = desktop.createServerComputer();
            computer.turnOn();
            var mount = computer.createRootMount();
            try {
                java.nio.file.StandardOpenOption[] opts = {
                        java.nio.file.StandardOpenOption.WRITE,
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
                };
                try (var file = mount.openFile("startup.lua", java.util.Set.of(opts))) {
                    String script = """
                            local p = assert(peripheral.find("cc_port"), "cc_port не найден")
                            local before = p.read("timer", "period", 0)
                            p.write("timer", "period", 0, 1971)
                            local after = p.read("timer", "period", 0)
                            if after ~= 1971 then error("запись/чтение timer.period не сработало: " .. tostring(before) .. " -> " .. tostring(after)) end
                            p.write("ram", "[]", 0, 5)
                            local ghost = p.read("ram", "[]", 0)
                            if ghost ~= 0 then error("неявное ОЗУ доступно на плате без модуля памяти: " .. tostring(ghost)) end
                            local f = assert(fs.open("cc-port-ok", "w"))
                            f.write("ok")
                            f.close()
                            """;
                    file.write(java.nio.ByteBuffer.wrap(script.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                }
            } catch (Exception e) {
                c.getSource().sendSuccess(() -> Component.literal("CC PORT FAIL: не удалось записать скрипт: " + e.getMessage()), false);
                return 0;
            }

            // Подождать тиков для выполнения Lua
            try { Thread.sleep(500); } catch (InterruptedException ignored) {}

            checks++;
            boolean ranLua = false;
            try {
                ranLua = mount.exists("cc-port-ok");
            } catch (Exception e) {
                ranLua = false;
            }

            if (ranLua) {
                int finalChecks = checks;
                c.getSource().sendSuccess(() -> Component.literal("CC PORT PASS: " + finalChecks + " проверок; порт видится как периферия, read/write регистра таймера работают, неявного ОЗУ нет"), false);
                System.out.println("CC PORT PASS: " + finalChecks + " проверок");
                return 1;
            } else {
                int finalChecks = checks;
                c.getSource().sendSuccess(() -> Component.literal("CC PORT FAIL: скрипт не выполнился (проверьте peripheral.find)"), false);
                return 0;
            }
        }));
    }
}
