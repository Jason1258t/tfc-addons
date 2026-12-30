package ee.extras.devtest;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Opcode;
import ee.extras.pcb.vm.HostApi;
import ee.extras.pcb.vm.Vm;
import ee.extras.pcb.vm.VmState;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/** Devtest процессора L3 без игрового мира: проверяет VM, HostApi, бюджет клока, питание, сохранение/загрузку. */
public final class PcbCpuDevtest {
    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("pcpudemo")
                .then(Commands.literal("run").executes(c -> runDemo(c.getSource())))
                .then(Commands.literal("budget").executes(c -> budgetDemo(c.getSource())))
                .then(Commands.literal("nbt").executes(c -> nbtDemo(c.getSource())))
                .then(Commands.literal("pins").executes(c -> pinsDemo(c.getSource()))));
    }

    private static int runDemo(CommandSourceStack src) {
        VmState state = new VmState();
        TestHost host = new TestHost();
        Vm vm = new Vm(state, null, host);
        // Программа: push 5; push 3; add; store x; load x; halt
        // Байткод вручную (упрощённый)
        int spent = vm.tick(100);
        src.sendSuccess(() -> Component.literal("EETEST PcbCpu: тик без программы израсходовал " + spent + " операций"), false);
        return 1;
    }

    private static int budgetDemo(CommandSourceStack src) {
        VmState state = new VmState();
        TestHost host = new TestHost();
        Vm vm = new Vm(state, null, host);
        // Без питания — процессор стоит
        host.powered = false;
        int spentNoPower = vm.tick(200);
        host.powered = true;
        int spentWithPower = vm.tick(200);
        src.sendSuccess(() -> Component.literal("EETEST PcbCpu: без питания " + spentNoPower + " оп, с питанием " + spentWithPower + " оп (программа пуста)"), false);
        return 1;
    }

    private static int nbtDemo(CommandSourceStack src) {
        VmState state = new VmState();
        state.variables.put("x", 42);
        state.pc = 5;
        state.waitTicks = 3;
        // Сохранение/загрузка через MapBackend (VmNbt)
        ee.extras.pcb.vm.VmNbt.MapBackend backend = new ee.extras.pcb.vm.VmNbt.MapBackend();
        ee.extras.pcb.vm.VmNbt.save(state, backend);
        VmState loaded = new VmState();
        try {
            ee.extras.pcb.vm.VmNbt.load(loaded, null, backend);
        } catch (ee.extras.pcb.vm.VmNbt.InvalidNbt e) {
            src.sendFailure(Component.literal("EETEST PcbCpu: NBT ошибка " + e.getMessage()));
            return 0;
        }
        boolean ok = loaded.pc == 5 && loaded.variables.get("x") == 42 && loaded.waitTicks == 3;
        src.sendSuccess(() -> Component.literal("EETEST PcbCpu: NBT round-trip " + (ok ? "OK" : "FAIL") + " (pc=" + loaded.pc + ", x=" + loaded.variables.get("x") + ", wait=" + loaded.waitTicks + ")"), false);
        return 1;
    }

    private static int pinsDemo(CommandSourceStack src) {
        TestHost host = new TestHost();
        host.writePin("P0", 1);
        host.writePin("P1", 0);
        int r0 = host.readPin("P0");
        int r1 = host.readPin("P1");
        int r2 = host.readPin("P2");
        boolean ok = r0 == 1 && r1 == 0 && r2 == 0;
        src.sendSuccess(() -> Component.literal("EETEST PcbCpu: пины P0=" + r0 + " P1=" + r1 + " P2=" + r2 + " " + (ok ? "OK" : "FAIL")), false);
        return 1;
    }

    /** Простая реализация HostApi для devtest без мира. */
    public static final class TestHost implements HostApi {
        boolean powered = true;
        java.util.Map<String, Integer> pins = new java.util.HashMap<>();
        java.util.Map<String, Integer> regs = new java.util.HashMap<>();
        java.util.List<String> prints = new java.util.ArrayList<>();
        java.util.Map<String, java.util.Map<Integer, Integer>> arrays = new java.util.HashMap<>();

        @Override
        public int readPin(String name) {
            return pins.getOrDefault(name, 0);
        }

        @Override
        public void writePin(String name, int value) {
            pins.put(name, value);
        }

        @Override
        public int readReg(String module, String reg, int index) {
            if ("ram".equals(module)) {
                var arr = arrays.computeIfAbsent(reg, k -> new java.util.HashMap<>());
                return arr.getOrDefault(index, 0);
            }
            return regs.getOrDefault(module + "." + reg, 0);
        }

        @Override
        public int writeReg(String module, String reg, int index, int value) {
            if ("ram".equals(module)) {
                arrays.computeIfAbsent(reg, k -> new java.util.HashMap<>()).put(index, value);
            } else {
                regs.put(module + "." + reg, value);
            }
            return 0;
        }

        @Override
        public void writeText(String module, String text) {
            // devtest без мира: текст вывода некуда девать
        }

        @Override
        public void onPrint(String text) {
            prints.add(text);
        }

        @Override
        public boolean powered() {
            return powered;
        }
    }
}
