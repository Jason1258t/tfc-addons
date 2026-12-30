package ee.extras.pcb.lang;

import ee.extras.pcb.vm.HostApi;
import ee.extras.pcb.vm.Vm;
import ee.extras.pcb.vm.VmState;

/** Точечная проверка переходов if/elif/else без запуска Minecraft. */
public final class CompilerIfCheck {
    private static final HostApi HOST = new HostApi() {
        @Override
        public int readPin(String name) {
            return 0;
        }

        @Override
        public void writePin(String name, int value) {
        }

        @Override
        public int readReg(String module, String reg, int index) {
            return 0;
        }

        @Override
        public int writeReg(String module, String reg, int index, int value) {
            return 0;
        }

        @Override
        public void writeText(String module, String text) {
        }

        @Override
        public void onPrint(String text) {
        }
    };

    private CompilerIfCheck() {
    }

    public static void main(String[] args) throws Exception {
        check("True", "if True:\n    x = 1\nelif True:\n    x = 2\nelse:\n    x = 3\nhalt()\n", 1);
        check("False/elif", "if False:\n    x = 1\nelif True:\n    x = 2\nelse:\n    x = 3\nhalt()\n", 2);
        check("else", "if False:\n    x = 1\nelif False:\n    x = 2\nelse:\n    x = 3\nhalt()\n", 3);
        check("elif chain", "if False:\n    x = 1\nelif False:\n    x = 2\nelif True:\n    x = 3\nelse:\n    x = 4\nhalt()\n", 3);
        check("no suffix", "if True:\n    x = 5\nhalt()\n", 5);
        System.out.println("Compiler if/elif/else: 5/5");
    }

    private static void check(String name, String source, int expected) throws Exception {
        Program program = new Parser(new Lexer(source).tokenize()).parse();
        Bytecode code = Compiler.compile(program, null);
        VmState state = new VmState();
        Vm vm = new Vm(state, code, HOST);
        vm.tick(1000);
        int actual = state.variables.getOrDefault("x", -1);
        if (vm.errored() || !vm.halted() || actual != expected) {
            throw new AssertionError(name + ": x=" + actual + ", ожидалось " + expected
                    + ", error=" + vm.errorMessage() + ", halted=" + vm.halted());
        }
    }
}
