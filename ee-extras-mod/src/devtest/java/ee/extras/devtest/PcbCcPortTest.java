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

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("pcbccport").executes(c -> {
            ServerLevel level = c.getSource().getLevel();
            int checks = 0;

            // 1. Поставить плату (пустую L3)
            BlockState pcbState = PcbItems.CIRCUIT_BLOCK.get().defaultBlockState()
                    .setValue(PcbCircuitBlock.FACING, Direction.UP);
            level.setBlock(PCB, pcbState, 3);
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
                            local v = p.read("ram", "[]", 0)
                            p.write("ram", "[]", 0, 4242)
                            local v2 = p.read("ram", "[]", 0)
                            if v2 ~= 4242 then error("запись/чтение ram не сработало: " .. v2) end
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
                c.getSource().sendSuccess(() -> Component.literal("CC PORT PASS: " + finalChecks + " проверок; порт видится как периферия, read/write работают"), false);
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
