package ee.extras.pcb;

import static ee.extras.pcb.VmTestKit.*;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.vm.Vm;
import ee.extras.pcb.vm.VmNbt;
import ee.extras.pcb.vm.VmState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Контракт VM L3 без игрового мира (doc:59 §6.1): точная раскладка меток, for/range, break/continue,
 * составные присваивания, and/or, def (аргументы, локальные, return), пределы, ошибки со строкой,
 * бюджет тика, сохранение состояния внутри вызова и устойчивый порядок модулей.
 */
public final class PcbVmL3Check {
    private static final ModuleContract NONE = new ModuleContract();
    private static final ModuleContract MEMORY = contract("ram1[].256", "ram2[].256");
    private static final List<String> failures = new ArrayList<>();
    private static int passed;

    private PcbVmL3Check() {}

    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    private static void ok(String name, Runnable body) {
        try {
            body.run();
            passed++;
            System.out.println("VM L3 PASS " + name);
        } catch (Throwable e) {
            failures.add(name + ": " + e);
            System.out.println("VM L3 FAIL " + name + ": " + e);
            if (System.getenv("EE_CHECK_TRACE") != null) e.printStackTrace(System.out);
        }
    }

    /** Компиляция должна быть отклонена с указанной строкой и фрагментом сообщения. */
    private static void rejected(String source, ModuleContract contract, int line, String fragment) {
        try {
            compile(source, contract);
        } catch (Rejected e) {
            check(e.line == line, "строка " + e.line + ", ожидалась " + line + ": " + e.getMessage());
            check(e.getMessage().contains(fragment), "сообщение «" + e.getMessage() + "» без «" + fragment + "»");
            return;
        }
        throw new AssertionError("принята программа, которая должна быть отклонена (строка " + line + ")");
    }

    private static void halted(Machine machine, String what) {
        check(machine.vm.halted() && !machine.vm.errored(), what + ": " + machine.vm.errorMessage() + " строка " + machine.state.errorLine);
    }

    private static void stopped(Machine machine, int line, String fragment) {
        check(machine.vm.errored(), "ожидалась ошибка «" + fragment + "»");
        check(machine.state.errorLine == line, "строка ошибки " + machine.state.errorLine + ", ожидалась " + line + ": " + machine.vm.errorMessage());
        check(machine.vm.errorMessage().contains(fragment), "сообщение «" + machine.vm.errorMessage() + "» без «" + fragment + "»");
    }

    public static void main(String[] args) {
        labels();
        loops();
        expressions();
        functions();
        errors();
        budget();
        persistence();
        example();
        System.out.println("VM L3: " + passed + " passed, " + failures.size() + " failed");
        for (String failure : failures) System.out.println("VM L3 FAILED " + failure);
        if (!failures.isEmpty()) throw new AssertionError("VM L3: " + failures.size() + " failed");
        System.out.println("VM L3 (labels, loops, expressions, def, errors, budget, NBT, doc:59 example): PASS");
    }

    private static void labels() {
        ok("if: elif chain runs exactly one branch", () -> {
            var m = machine("""
                    x = 2
                    if x == 1:
                        pin("P0", 1)
                    elif x == 2:
                        pin("P1", 1)
                    else:
                        pin("P2", 1)
                    y = 3
                    if y == 1:
                        pin("P0", 2)
                    elif y == 2:
                        pin("P1", 2)
                    elif y == 3:
                        pin("P3", 2)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "elif chain");
            check(m.pin(0) == 0 && m.pin(1) == 1 && m.pin(2) == 0 && m.pin(3) == 2, m.pin(0) + "," + m.pin(1) + "," + m.pin(2) + "," + m.pin(3) + " ожидалось 0,1,0,2");
        });
        ok("label: every jump targets the first instruction of its label", () -> {
            String source = """
                    i = 0
                    gosub step
                    gosub step
                    if i == 2:
                        goto fin
                    i = 99
                    label step:
                    i = i + 1
                    return
                    label fin:
                    halt()
                    """;
            var m = machine(source, NONE, null);
            m.run(200, 40);
            halted(m, "jump targets");
            check(m.state.variables.get("i") == 2, "i=" + m.state.variables.get("i") + ", ожидалось 2");
            // Адрес каждого перехода — первая инструкция тела метки: её строка на 1 больше строки метки.
            String[] lines = source.strip().split("\n");
            var labels = new java.util.HashSet<Integer>();
            for (int l = 0; l < lines.length; l++) if (lines[l].startsWith("label ")) labels.add(l + 1);
            int jumps = 0;
            for (int index = 0; index < m.code.size(); index++) {
                var instr = m.code.get(index);
                if (instr.opcode != ee.extras.pcb.lang.Opcode.JMP && instr.opcode != ee.extras.pcb.lang.Opcode.GOSUB) continue;
                if (!lines[instr.line - 1].strip().startsWith("goto ") && !lines[instr.line - 1].strip().startsWith("gosub ")) continue;
                int target = (Integer) instr.operands.get(0);
                check(labels.contains(m.code.get(target).line - 1), "jump at " + index + " (line " + instr.line + ") -> " + target + " (line " + m.code.get(target).line + "), not a label body");
                jumps++;
            }
            check(jumps == 3, "jump count " + jumps);
        });
        ok("label: goto after if/else lands on its own label", () -> {
            var m = machine("""
                    x = 1
                    if x:
                        x = 2
                    else:
                        x = 3
                    goto skip
                    x = 99
                    label skip:
                    pin("P0", x)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "goto");
            check(m.pin(0) == 2, "P0=" + m.pin(0) + ", ожидалось 2");
        });
        ok("label: goto lands on its own label after mixed if blocks", () -> {
            var m = machine("""
                    x = 1
                    if x:
                        x = 2
                    else:
                        x = 3
                    if x:
                        x = x + 4
                    goto skip
                    x = 99
                    label skip:
                    pin("P0", x)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "goto after two if");
            check(m.pin(0) == 6, "P0=" + m.pin(0) + ", ожидалось 6");
        });
        ok("label: forward gosub to subroutine placed before its first use", () -> {
            var m = machine("""
                    goto main
                    label helper:
                    y = y + 1
                    return
                    label main:
                    gosub helper
                    gosub helper
                    pin("P1", y)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "gosub before use");
            check(m.pin(1) == 2, "P1=" + m.pin(1) + ", ожидалось 2");
        });
        ok("label: gosub stack depth 8, ninth call overflows with line", () -> {
            var m = machine(gosubChain(8), NONE, null);
            m.run(200, 60);
            halted(m, "eight nested gosub");
            check(m.pin(0) == 1, "P0=" + m.pin(0));
            var deep = machine(gosubChain(9), NONE, null);
            deep.run(200, 60);
            // gosub s9 стоит в теле s8: три строки на подпрограмму после трёх строк основного кода.
            stopped(deep, 3 + 3 * 7 + 2, "стек возвратов");
            check(deep.state.returnSize == 8, "return stack after overflow: " + deep.state.returnSize);
        });
        ok("label: return without gosub is a runtime error with line", () -> {
            var m = machine("x = 1\nreturn\npin(\"P0\", x)\n", NONE, null);
            m.run(200, 20);
            stopped(m, 2, "return");
        });
        ok("label: goto/gosub from a function body is rejected", () -> {
            rejected("label top:\npass\ndef f():\n    goto top\nf()\nhalt()\n", NONE, 4, "функци");
            rejected("label top:\npass\ndef f():\n    gosub top\nf()\nhalt()\n", NONE, 4, "функци");
        });
    }

    /* Основной код, затем s1 → s2 → … → sN; строка 18 — gosub s9 внутри s8. */
    private static String gosubChain(int depth) {
        var text = new StringBuilder("gosub s1\npin(\"P0\", 1)\nhalt()\n");
        for (int i = 1; i <= depth; i++) {
            text.append("label s").append(i).append(":\n");
            if (i < depth) text.append("gosub s").append(i + 1).append('\n');
            text.append("return\n");
        }
        return text.toString();
    }

    private static void loops() {
        ok("for: range(n) counts 0..n-1", () -> {
            var m = machine("s = 0\nfor i in range(5):\n    s = s + i\npin(\"P0\", s)\nhalt()\n", NONE, null);
            m.run(200, 20);
            halted(m, "range(5)");
            check(m.pin(0) == 10 && m.state.variables.get("i") == 4, "P0=" + m.pin(0) + " i=" + m.state.variables.get("i"));
        });
        ok("for: range(start, stop, step) both directions", () -> {
            var m = machine("""
                    s = 0
                    for i in range(10, 0, -2):
                        s = s + i
                    pin("P0", s)
                    t = 0
                    for j in range(0, 10, 3):
                        t = t + j
                    pin("P1", t)
                    pin("P2", 0)
                    for k in range(5, 5):
                        pin("P2", k)
                    halt()
                    """, NONE, null);
            m.run(200, 60);
            halted(m, "range steps");
            check(m.pin(0) == 30 && m.pin(1) == 18 && m.pin(2) == 0, "P0=" + m.pin(0) + " P1=" + m.pin(1) + " P2=" + m.pin(2));
        });
        ok("loop: break leaves the loop", () -> {
            var m = machine("i = 0\nwhile True:\n    i = i + 1\n    if i == 7:\n        break\npin(\"P0\", i)\nhalt()\n", NONE, null);
            m.run(200, 60);
            halted(m, "break");
            check(m.pin(0) == 7, "P0=" + m.pin(0) + ", ожидалось 7");
        });
        ok("loop: continue skips the rest of the body", () -> {
            var m = machine("s = 0\nfor i in range(6):\n    if i % 2 == 1:\n        continue\n    s = s + i\npin(\"P0\", s)\nhalt()\n", NONE, null);
            m.run(200, 60);
            halted(m, "continue");
            check(m.pin(0) == 6, "P0=" + m.pin(0) + ", ожидалось 6");
        });
        ok("loop: break in nested loop leaves only the inner one", () -> {
            var m = machine("""
                    c = 0
                    for i in range(3):
                        for j in range(4):
                            if j == 2:
                                break
                            c = c + 1
                    pin("P0", c)
                    halt()
                    """, NONE, null);
            m.run(200, 100);
            halted(m, "nested break");
            check(m.pin(0) == 6, "P0=" + m.pin(0) + ", ожидалось 6");
        });
        ok("loop: break/continue outside a loop is rejected", () -> {
            rejected("break\n", NONE, 1, "цикл");
            rejected("if True:\n    pass\ncontinue\n", NONE, 3, "цикл");
        });
        ok("loop: for over physical memory indices", () -> {
            var m = machine("""
                    for i in range(4):
                        ram1[i] = i * i
                    s = 0
                    for i in range(4):
                        s = s + ram1[i]
                    pin("P0", s)
                    halt()
                    """, MEMORY, null);
            m.run(200, 60);
            halted(m, "for over memory");
            check(m.pin(0) == 14 && m.host.arrays.get("ram1")[3] == 9, "P0=" + m.pin(0));
        });
        ok("loop: empty range keeps the start value, dynamic step works", () -> {
            var m = machine("""
                    k = 0
                    for k in range(5, 5):
                        k = 99
                    pin("P0", k)
                    s = 0
                    n = -2
                    for i in range(10, 0, n):
                        s = s + i
                    pin("P1", s)
                    pin("P2", i)
                    halt()
                    """, NONE, null);
            m.run(200, 60);
            halted(m, "empty/dynamic for");
            check(m.pin(0) == 5 && m.pin(1) == 30 && m.pin(2) == 2, m.pin(0) + "," + m.pin(1) + "," + m.pin(2) + " ожидалось 5,30,2");
        });
        ok("loop: for inside a function keeps hidden variables in its frame", () -> {
            var m = machine("""
                    def total(count):
                        t = 0
                        for i in range(count):
                            t = t + i
                        return t
                    i = 77
                    pin("P0", total(5))
                    pin("P1", total(3))
                    pin("P2", i)
                    halt()
                    """, NONE, null);
            m.run(200, 120);
            halted(m, "for in def");
            check(m.pin(0) == 10 && m.pin(1) == 3 && m.pin(2) == 77, m.pin(0) + "," + m.pin(1) + "," + m.pin(2) + " ожидалось 10,3,77");
        });
        ok("loop: range argument count and zero step are rejected", () -> {
            rejected("for i in range():\n    pass\n", NONE, 1, "аргумент");
            rejected("for i in range(1, 2, 3, 4):\n    pass\n", NONE, 1, "аргумент");
            rejected("for i in range(3, 0, 0):\n    pass\n", NONE, 1, "нул");
        });
    }

    private static void expressions() {
        ok("assign: compound operators apply to the variable", () -> {
            var m = machine("""
                    x = 5
                    x += 3
                    pin("P0", x)
                    x //= 2
                    pin("P1", x)
                    x *= 3
                    x -= 1
                    x %= 4
                    pin("P2", x)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "compound");
            check(m.pin(0) == 8 && m.pin(1) == 4 && m.pin(2) == 3, m.pin(0) + "," + m.pin(1) + "," + m.pin(2) + " ожидалось 8,4,3");
        });
        ok("assign: compound operators apply to indexed and field targets", () -> {
            var m = machine("ram1[3] = 10\nram1[3] += 5\npin(\"P0\", ram1[3])\ntimer.period = 10\ntimer.period += 5\npin(\"P1\", timer.period)\nhalt()\n",
                    contract("ram1[].256", "timer.period"), null);
            m.run(200, 40);
            halted(m, "compound targets");
            check(m.pin(0) == 15 && m.pin(1) == 15, m.pin(0) + "," + m.pin(1));
        });
        ok("assign: division by zero in compound operator stops with line", () -> {
            var m = machine("x = 5\nx //= 0\n", NONE, null);
            m.run(200, 20);
            stopped(m, 2, "деление на ноль");
        });
        ok("expression: and/or short-circuit and keep a value", () -> {
            var m = machine("""
                    def bump():
                        pin("P0", 7)
                        return 1
                    x = 0 and bump()
                    y = 1 or bump()
                    pin("P1", x)
                    pin("P2", y)
                    pin("P3", 0 or 5)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "and/or");
            check(m.pin(0) == 0, "bump must not run: P0=" + m.pin(0));
            check(m.pin(1) == 0 && m.pin(2) == 1 && m.pin(3) == 5, m.pin(1) + "," + m.pin(2) + "," + m.pin(3) + " ожидалось 0,1,5");
        });
        ok("expression: statement value is discarded and leaves no stack growth", () -> {
            var m = machine("""
                    def f(x):
                        return x
                    n = 0
                    while n < 300:
                        f(n)
                        n = n + 1
                    pin("P0", n)
                    halt()
                    """, NONE, null);
            m.run(200, 2000);
            halted(m, "discard");
            check(m.pin(0) == 300, "P0=" + m.pin(0));
        });
    }

    private static String chain(int depth) {
        var text = new StringBuilder();
        for (int i = 1; i < depth; i++) text.append("def a").append(i).append("():\n    return a").append(i + 1).append("()\n");
        text.append("def a").append(depth).append("():\n    return 1\npin(\"P0\", a1())\nhalt()\n");
        return text.toString();
    }

    private static void functions() {
        ok("def: parameters, locals and return value", () -> {
            var m = machine("""
                    g = 100
                    def f(a, b):
                        c = a + b
                        g = c * 2
                        return g
                    r = f(3, 4)
                    pin("P0", r)
                    pin("P1", g)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "def basics");
            check(m.pin(0) == 14 && m.pin(1) == 100, m.pin(0) + "," + m.pin(1) + " ожидалось 14,100");
        });
        ok("def: assigned names are local for the whole body", () -> {
            var m = machine("""
                    g = 100
                    def f():
                        x = g
                        g = 5
                        return x
                    pin("P0", f())
                    pin("P1", g)
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "static locals");
            check(m.pin(0) == 0 && m.pin(1) == 100, m.pin(0) + "," + m.pin(1) + " ожидалось 0,100");
        });
        ok("def: globals stay readable when the function does not assign them", () -> {
            var m = machine("""
                    g = 100
                    def f():
                        return g + 1
                    pin("P0", f())
                    halt()
                    """, NONE, null);
            m.run(200, 40);
            halted(m, "global read");
            check(m.pin(0) == 101, "P0=" + m.pin(0));
        });
        ok("def: argument count is checked at compile time", () -> {
            rejected("def f(a):\n    return a\npin(\"P0\", f(1, 2))\n", NONE, 3, "аргумент");
            rejected("def f(a):\n    return a\npin(\"P0\", f())\n", NONE, 3, "аргумент");
        });
        ok("def: return without a value yields 0", () -> {
            var m = machine("def f():\n    return\npin(\"P0\", f())\nhalt()\n", NONE, null);
            m.run(200, 20);
            halted(m, "bare return");
            check(m.pin(0) == 0, "P0=" + m.pin(0));
        });
        ok("def: return with a value outside a function is rejected", () -> {
            rejected("return 5\n", NONE, 1, "функци");
        });
        ok("def: direct and mutual recursion are rejected", () -> {
            rejected("def f(x):\n    return f(x)\nhalt()\n", NONE, 2, "Рекурсивный");
            rejected("def a(x):\n    return b(x)\ndef b(x):\n    return a(x)\nhalt()\n", NONE, 4, "Рекурсивный");
        });
        ok("def: call depth is limited to 8 frames", () -> {
            var m = machine(chain(8), NONE, null);
            m.run(200, 60);
            halted(m, "8 frames");
            check(m.pin(0) == 1, "P0=" + m.pin(0));
            var deep = machine(chain(9), NONE, null);
            deep.run(200, 60);
            check(deep.vm.errored() && deep.vm.errorMessage().contains("стек вызовов"), "ожидалась ошибка глубины: " + deep.vm.errorMessage());
            check(deep.state.errorLine == 2 * (9 - 1), "строка " + deep.state.errorLine + ", ожидалась " + 2 * (9 - 1) + " (вызов a9 из a8)");
            check(deep.state.callStack.size() == 8, "frames after depth error: " + deep.state.callStack.size());
        });
        ok("def: nested calls keep frames and locals separate", () -> {
            var m = machine("""
                    def twice(x):
                        y = x * 2
                        return y
                    def sum3(a, b, c):
                        t = a + b
                        return t + c
                    def outer(a):
                        b = twice(a)
                        return sum3(a, b, 3)
                    pin("P0", outer(4))
                    pin("P1", twice(5))
                    halt()
                    """, NONE, null);
            m.run(200, 60);
            halted(m, "nested calls");
            check(m.pin(0) == 15 && m.pin(1) == 10, m.pin(0) + "," + m.pin(1) + " ожидалось 15,10");
            check(m.state.callStack.isEmpty() && m.state.stackSize == 0, "frames/stack after return: " + m.state.callStack.size() + "/" + m.state.stackSize);
        });
        ok("def: locals limit per function", () -> {
            var text = new StringBuilder("def f():\n");
            for (int i = 0; i < 33; i++) text.append("    v").append(i).append(" = ").append(i).append('\n');
            text.append("    return v0\nf()\n");
            rejected(text.toString(), NONE, 1, "локальн");
            var allowed = new StringBuilder("def f():\n");
            for (int i = 0; i < 32; i++) allowed.append("    v").append(i).append(" = ").append(i).append('\n');
            var fine = machine(allowed + "    return v0\npin(\"P0\", f())\nhalt()\n", NONE, null);
            fine.run(200, 200);
            halted(fine, "32 locals");
            check(fine.pin(0) == 0, "P0=" + fine.pin(0));
        });
        ok("limits: expression nesting", () -> {
            rejected("x = " + "(".repeat(40) + "1" + ")".repeat(40) + "\n", NONE, 1, "вложенн");
            var m = machine("x = " + "(".repeat(20) + "1" + ")".repeat(20) + "\npin(\"P0\", x)\nhalt()\n", NONE, null);
            m.run(200, 20);
            halted(m, "20 nested parens");
            check(m.pin(0) == 1, "P0=" + m.pin(0));
        });
    }

    private static void errors() {
        ok("module method: zero-argument clear() is a call on the module, not a builtin", () -> {
            var m = machine("""
                    d.clear()
                    d.print(7)
                    x = d.clear() + 1
                    halt()
                    """, contract("d.clear", "d.print", "d.cursor"), null);
            m.run(200, 40);
            halted(m, "методы модуля");
            check(m.host.regs.get("d.clear") == 0 && m.host.regs.get("d.print") == 7, "записи методов: " + m.host.regs);
            check(m.state.variables.get("x") == 1, "метод возвращает 0: x=" + m.state.variables.get("x"));
        });
        ok("module method: wrong arity and unknown method are errors with line", () -> {
            var m = machine("d.print(1, 2)\nhalt()\n", contract("d.print"), null);
            m.run(200, 40);
            stopped(m, 1, "один аргумент");
            var n = machine("d.cursor(1)\nhalt()\n", contract("d.cursor"), null);
            n.run(200, 40);
            stopped(n, 1, "строку и столбец");
            rejected("d.nope()\nhalt()\n", contract("d.print"), 1, "Неизвестный метод модуля: d.nope");
        });

        ok("error: division by zero stops with its line and keeps outputs", () -> {
            var m = machine("pin(\"P0\", 5)\npin(\"P1\", 1 // 0)\npin(\"P2\", 9)\n", NONE, null);
            m.run(200, 20);
            stopped(m, 2, "деление на ноль");
            m.run(200, 5);
            check(m.pin(0) == 5 && m.pin(2) == 0 && m.vm.errored(), "outputs after error: " + m.pin(0) + "," + m.pin(2));
            var n = machine("x = 7\nx = x % 0\n", NONE, null);
            n.run(200, 20);
            stopped(n, 2, "деление на ноль");
        });
        ok("error: module missing from the bus is a compile error with line", () -> {
            var contract = contract("knob.value.ro", "timer.period", "ram1[].256");
            rejected("pin(\"P0\", strip[0])\n", contract, 1, "strip");
            rejected("pin(\"P0\", ram9[3])\n", contract, 1, "ram9");
            rejected("pin(\"P0\", btn.value)\n", contract, 1, "btn");
            rejected("x = 1\npin(\"P0\", display1.print(1))\n", contract, 2, "display1");
        });
        ok("error: register access rules are compile errors", () -> {
            rejected("knob.value = 12\n", contract("knob.value.ro"), 1, "knob.value");
            rejected("pin(\"P0\", knob.other)\n", contract("knob.value.ro"), 1, "knob.other");
            rejected("pin(\"P0\", timer[2])\n", contract("timer.period"), 1, "timer");
        });
        ok("error: unknown function is a compile error", () -> {
            rejected("foo(1)\n", NONE, 1, "foo");
        });
        ok("error: wrong memory address stops with line and changes nothing", () -> {
            var m = machine("ram1[3] = 7\nram1[256] = 1\n", MEMORY, null);
            m.run(200, 20);
            stopped(m, 2, "адрес");
            check(m.host.arrays.get("ram1")[3] == 7, "ram1[3]=" + m.host.arrays.get("ram1")[3]);
            var n = machine("pin(\"P0\", ram1[-1])\n", MEMORY, null);
            n.run(200, 20);
            stopped(n, 1, "адрес");
            check(n.pin(0) == 0, "P0=" + n.pin(0));
        });
        ok("error: evaluation stack overflow reports the line", () -> {
            var m = machine("x = 1\n", NONE, null);
            m.state.stackSize = m.state.stack.length; // стек вычислений заполнен сохранённым состоянием
            m.run(200, 5);
            stopped(m, 1, "стек");
            check(m.state.stackSize == m.state.stack.length, "stack must stay intact: " + m.state.stackSize);
        });
        ok("error: builtin argument count and pin name are compile errors", () -> {
            rejected("pin()\n", NONE, 1, "pin");
            rejected("x = 1\nwait()\n", NONE, 2, "wait");
            rejected("halt(1)\n", NONE, 1, "halt");
            rejected("pin(7)\n", NONE, 1, "строк");
            rejected("pin(\"P7\", 1)\n", NONE, 1, "P7");
            rejected("x = range(3)\n", NONE, 1, "for");
        });
        ok("halt: outputs keep their last values", () -> {
            var m = machine("pin(\"P0\", 42)\nhalt()\npin(\"P0\", 1)\n", NONE, null);
            m.run(200, 20);
            halted(m, "halt");
            check(m.pin(0) == 42, "P0=" + m.pin(0));
        });
    }

    private static void budget() {
        ok("budget: while True never exceeds the per-tick budget", () -> {
            for (int budget : new int[] {10, 50, 200}) {
                var m = machine("x = 0\nwhile True:\n    x = x + 1\n", NONE, null);
                for (int tick = 0; tick < 40; tick++) {
                    int spent = m.tick(budget);
                    check(spent >= 0 && spent <= budget, "budget " + budget + ": spent " + spent);
                }
                check(!m.vm.errored() && !m.vm.halted() && m.state.variables.get("x") > 0, "budget " + budget + ": " + m.vm.errorMessage());
                check(m.maxSpent() > 0, "budget " + budget + ": no progress");
            }
        });
        ok("budget: an instruction is never split across ticks", () -> {
            // pin("P0", 5) = CONST_STRING(1) + CONST_INT(1) + CALL(2); CALL не помещается в бюджет 1 и ждёт.
            var one = machine("pin(\"P0\", 5)\nhalt()\n", NONE, null);
            for (int tick = 0; tick < 4; tick++) one.tick(1);
            check(one.spent.equals(List.of(1, 1, 0, 0)) && one.pin(0) == 0, "budget 1: " + one.spent + " P0=" + one.pin(0));
            var two = machine("pin(\"P0\", 5)\nhalt()\n", NONE, null);
            for (int tick = 0; tick < 3; tick++) two.tick(2);
            check(two.spent.equals(List.of(2, 2, 1)) && two.pin(0) == 5 && two.vm.halted(), "budget 2: " + two.spent + " P0=" + two.pin(0));
        });
        ok("wait: skips exactly N whole ticks without spending budget", () -> {
            var m = machine("pin(\"P0\", 1)\nwait(3)\npin(\"P1\", 2)\nhalt()\n", NONE, null);
            check(m.tick(200) > 0 && m.pin(0) == 1 && m.pin(1) == 0 && m.state.waitTicks == 3, "first tick: P0=" + m.pin(0) + " wait=" + m.state.waitTicks);
            for (int tick = 0; tick < 3; tick++) {
                check(m.tick(200) == 0, "tick " + tick + " spent budget during wait");
                check(m.pin(1) == 0, "P1 during wait: " + m.pin(1));
            }
            check(m.state.waitTicks == 0 && !m.vm.halted(), "waitTicks=" + m.state.waitTicks);
            check(m.tick(200) > 0 && m.pin(1) == 2 && m.vm.halted(), "P1=" + m.pin(1));
        });
    }

    private static void persistence() {
        ok("nbt: state inside a function call resumes after save/load", () -> {
            Bytecode code = compile("""
                    def f(a):
                        wait(2)
                        return a + 1
                    pin("P0", f(41))
                    halt()
                    """, NONE);
            var first = new Machine(code, NONE);
            first.tick(200);
            check(first.state.callStack.size() == 1 && first.state.waitTicks == 2 && first.pin(0) == 0, "before save: frames=" + first.state.callStack.size() + " wait=" + first.state.waitTicks);
            var backend = new VmNbt.MapBackend();
            VmNbt.save(first.state, backend);
            var second = new Machine(code, NONE);
            check(load(second.state, code, backend), "saved state rejected");
            check(second.state.callStack.size() == 1 && second.state.waitTicks == 2 && second.state.pc == first.state.pc, "after load: frames=" + second.state.callStack.size() + " wait=" + second.state.waitTicks);
            var resumed = new Vm(second.state, code, second.host);
            for (int tick = 0; tick < 10 && !resumed.halted(); tick++) resumed.tick(200);
            check(resumed.halted() && !resumed.errored() && second.pin(0) == 42, "resumed: " + resumed.errorMessage() + " P0=" + second.pin(0));
            check(second.state.callStack.isEmpty(), "frame after return: " + second.state.callStack.size());
        });
        ok("nbt: module indices keep their order", () -> {
            var contract = contract("zzz[].256", "aaa[].256", "mmm[].256");
            var first = new Machine(compile("pin(\"P0\", zzz[0])\nhalt()\n", contract), contract);
            int zzz = first.state.moduleIndexOf("zzz"), aaa = first.state.moduleIndexOf("aaa"), mmm = first.state.moduleIndexOf("mmm");
            var backend = new VmNbt.MapBackend();
            VmNbt.save(first.state, backend);
            var second = new VmState();
            check(load(second, first.code, backend), "state rejected");
            check(second.moduleIndexOf("zzz") == zzz && second.moduleIndexOf("aaa") == aaa && second.moduleIndexOf("mmm") == mmm,
                    "order changed: " + second.moduleIndexOf("zzz") + "," + second.moduleIndexOf("aaa") + "," + second.moduleIndexOf("mmm") + " was " + zzz + "," + aaa + "," + mmm);
        });
        ok("nbt: inconsistent saved state is rejected", () -> {
            Bytecode code = compile("x = 1\nhalt()\n", NONE);
            var state = new VmState();
            state.pc = code.size() + 1;
            var backend = new VmNbt.MapBackend();
            VmNbt.save(state, backend);
            check(!load(new VmState(), code, backend), "accepted pc beyond program");
            state.pc = code.size(); // конец программы — допустимое остановленное состояние
            state.halted = true;
            VmNbt.save(state, backend);
            check(load(new VmState(), code, backend), "end-of-program state rejected");
            var frame = new VmState.CallFrame();
            frame.retAddr = 999999;
            state.pc = 0;
            state.callStack.add(frame);
            VmNbt.save(state, backend);
            check(!load(new VmState(), code, backend), "accepted frame return address beyond program");
            state.callStack.clear();
            state.returnStack[0] = 123456;
            state.returnSize = 1;
            VmNbt.save(state, backend);
            check(!load(new VmState(), code, backend), "accepted gosub return address beyond program");
            state.returnStack[0] = 1;
            state.returnSize = 1;
            VmNbt.save(state, backend);
            check(load(new VmState(), code, backend), "valid return address rejected");
        });
    }

    /** Согласованный пример doc:59 §6.1 — бегущий огонь, сброс кнопкой, счётчик в ОЗУ. */
    private static void example() {
        ok("example: doc:59 §6.1 running light runs on named modules", () -> {
            var contract = contract("strip[].5", "btn.value.ro", "knob.value.ro", "ram[].256");
            var m = machine("""
                    i = 0
                    label main:
                    for s in range(5):
                        strip[s] = s == i
                    i = (i + 1) % 5
                    if btn.value:
                        gosub reset
                    wait(1 + knob.value // 100)
                    goto main

                    label reset:
                    i = 0
                    ram[0] = ram[0] + 1   # счётчик сбросов
                    return
                    """, contract, Map.of("strip", new int[5]));
            // Каждый раунд main занимает два тика: работа и wait(1); за раунд огонь сдвигается на одну секцию.
            for (int tick = 0; tick < 6; tick++) m.tick(200);
            int[] strip = m.host.arrays.get("strip");
            check(strip[2] == 1 && strip[0] == 0 && strip[3] == 0, "strip after 3 rounds: " + Arrays.toString(strip));
            check(!m.vm.errored() && m.state.returnSize == 0, "running: " + m.vm.errorMessage());
            m.host.regs.put("btn.value", 1000);
            m.tick(200);
            m.tick(200);
            check(m.host.arrays.get("ram")[0] == 1, "reset counter: " + m.host.arrays.get("ram")[0]);
            check(m.state.variables.get("i") == 0 && strip[3] == 1, "after reset: i=" + m.state.variables.get("i") + " strip=" + Arrays.toString(strip));
            m.host.regs.put("btn.value", 0);
            check(m.state.returnSize == 0 && m.state.stackSize <= 1, "returnSize=" + m.state.returnSize + " stack=" + m.state.stackSize);
            m.tick(200);
            m.tick(200);
            check(strip[0] == 1 && strip[1] == 0 && strip[2] == 0, "round after reset: " + Arrays.toString(strip));
            check(m.host.arrays.get("ram")[0] == 1, "second reset must not run: " + m.host.arrays.get("ram")[0]);
        });
    }
}
