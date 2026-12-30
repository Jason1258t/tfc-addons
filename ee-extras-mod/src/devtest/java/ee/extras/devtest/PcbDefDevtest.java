package ee.extras.devtest;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;
import ee.extras.pcb.lang.Instruction;
import ee.extras.pcb.lang.LangError;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.Opcode;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.lang.Program;
import ee.extras.pcb.vm.HostApi;
import ee.extras.pcb.vm.Vm;
import ee.extras.pcb.vm.VmState;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.Map;

/** Devtest функций def (doc:59 §6.1 второй этап): параметры, локальные переменные,
 * проверка графа вызовов (рекурсия отвергается), стек вызовов и NBT. */
public final class PcbDefDevtest {
    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("pcdef")
                .then(Commands.literal("run").executes(c -> runDemo(c.getSource())))
                .then(Commands.literal("rec").executes(c -> recursionDemo(c.getSource())))
                .then(Commands.literal("nbt").executes(c -> nbtDemo(c.getSource()))));
    }

    /** Скомпилировать исходник в байткод (или вернуть ошибку). */
    private static Bytecode compile(String source) throws LangError, CompilerError {
        Lexer lexer = new Lexer(source);
        Parser parser = new Parser(lexer.tokenize());
        Program parsed = parser.parse();
        return Compiler.compile(parsed, null);
    }

    private static int runDemo(CommandSourceStack src) {
        String source = """
                def f(a, b):
                    c = a + b
                    return c
                x = f(3, 4)
                halt
                """;
        try {
            Bytecode bc = compile(source);
            VmState state = new VmState();
            TestHost host = new TestHost();
            Vm vm = new Vm(state, bc, host);
            int spent = vm.tick(1000);
            int x = state.variables.getOrDefault("x", -999);
            boolean ok = !vm.errored() && !vm.halted() && x == 7;
            src.sendSuccess(() -> Component.literal(
                    "EETEST PcDef run: x=" + x + " spent=" + spent + " error=" + vm.errorMessage()
                            + " " + (ok ? "OK" : "FAIL")), false);
            return ok ? 1 : 0;
        } catch (Exception e) {
            src.sendFailure(Component.literal("EETEST PcDef run: исключение " + e.getMessage()));
            return 0;
        }
    }

    /** Прямая и косвенная рекурсия должны отвергаться компилятором. */
    private static int recursionDemo(CommandSourceStack src) {
        int failed = 0;
        // Прямая рекурсия.
        try {
            compile("def f(x):\n    return f(x)\n\nhalt()\n");
            src.sendFailure(Component.literal("EETEST PcDef rec: прямая рекурсия не отвергнута"));
            failed++;
        } catch (Exception expected) {
            // ок
        }
        // Косвенная рекурсия a -> b -> a.
        try {
            compile("def a(x):\n    return b(x)\n\ndef b(x):\n    return a(x)\n\nhalt()\n");
            src.sendFailure(Component.literal("EETEST PcDef rec: косвенная рекурсия не отвергнута"));
            failed++;
        } catch (Exception expected) {
            // ок
        }
        boolean ok = failed == 0;
        src.sendSuccess(() -> Component.literal(
                "EETEST PcDef rec: рекурсия отвергнута " + (ok ? "OK" : "FAIL")), false);
        return ok ? 1 : 0;
    }

    /** NBT round-trip состояния VM со стеком кадров вызовов. */
    private static int nbtDemo(CommandSourceStack src) {
        VmState state = new VmState();
        state.variables.put("g", 123);
        // Симулируем кадр вызова функции.
        VmState.CallFrame frame = new VmState.CallFrame();
        frame.locals.put("a", 5);
        frame.locals.put("b", 7);
        frame.retAddr = 42;
        state.callStack.add(frame);
        state.pc = 0;
        state.waitTicks = 2;

        ee.extras.pcb.vm.VmNbt.MapBackend backend = new ee.extras.pcb.vm.VmNbt.MapBackend();
        try {
            ee.extras.pcb.vm.VmNbt.save(state, backend);
        } catch (Exception e) {
            src.sendFailure(Component.literal("EETEST PcDef nbt: save ошибка " + e.getMessage()));
            return 0;
        }
        Bytecode bc = new Bytecode();
        bc.add(new Instruction(Opcode.NOP, 0));
        VmState loaded = new VmState();
        try {
            ee.extras.pcb.vm.VmNbt.load(loaded, bc, backend);
        } catch (ee.extras.pcb.vm.VmNbt.InvalidNbt e) {
            src.sendFailure(Component.literal("EETEST PcDef nbt: load ошибка " + e.getMessage()));
            return 0;
        }
        boolean ok = loaded.pc == 9 && loaded.variables.get("g") == 123 && loaded.waitTicks == 2
                && loaded.callStack.size() == 1
                && loaded.callStack.get(0).retAddr == 42
                && loaded.callStack.get(0).locals.get("a") == 5
                && loaded.callStack.get(0).locals.get("b") == 7;
        src.sendSuccess(() -> Component.literal(
                "EETEST PcDef nbt: round-trip " + (ok ? "OK" : "FAIL")
                + " (pc=" + loaded.pc + " frames=" + loaded.callStack.size() + ")"), false);
        return ok ? 1 : 0;
    }

    /** Простая реализация HostApi для devtest без мира. */
    public static final class TestHost implements HostApi {
        boolean powered = true;
        final Map<String, Integer> pins = new HashMap<>();
        final Map<String, Integer> regs = new HashMap<>();
        final Map<String, Map<Integer, Integer>> arrays = new HashMap<>();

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
                var arr = arrays.computeIfAbsent(reg, k -> new HashMap<>());
                return arr.getOrDefault(index, 0);
            }
            return regs.getOrDefault(module + "." + reg, 0);
        }

        @Override
        public int writeReg(String module, String reg, int index, int value) {
            if ("ram".equals(module)) {
                arrays.computeIfAbsent(reg, k -> new HashMap<>()).put(index, value);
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
        }

        @Override
        public boolean powered() {
            return powered;
        }
    }
}
