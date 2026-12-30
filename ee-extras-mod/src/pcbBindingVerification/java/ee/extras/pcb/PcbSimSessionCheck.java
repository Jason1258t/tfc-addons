package ee.extras.pcb;

import ee.extras.pcb.sim.PcbSimSession;
import java.util.List;
import java.util.LinkedHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;

/** Реальный EE solver, независимые сессии, защита бюджета и изолированный редакторский перевод. */
public final class PcbSimSessionCheck {
    private static PcbSimSession session(int ticks, double maxV, double maxW, long budget) {
        return new PcbSimSession(new PcbSimSession.Limits(ticks, maxV, maxW, budget));
    }
    public static void main(String[] args) {
        divider(); controls(); capacitor(); diode(); limits(); isolation(); invalid(); compiledAdapter(); libraryInvalidation();
        System.out.println("PCB isolated EE sim: 9/9 suites");
    }
    private static void divider() {
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24");
            sim.addElement("r1:R bat mid 1k"); sim.addElement("r2:R mid gnd 1000");
            sim.build(); reject(IllegalStateException.class, () -> sim.readProbe("V(mid,gnd)"));
            check(sim.runTicks(1) == 1, "Один тик: " + sim.failure());
            near(sim.readProbe("V(mid,gnd)").voltage(), 12, 0.001);
            near(sim.readProbe("V(bat,gnd)").voltage(), 24, 0.001);
            near(sim.readProbe("I(r2)").current(), 0.012, 0.000001);
            near(sim.readProbe("U(r2)").power(), 0.144, 0.000001);
            check(sim.budgetRemaining() > 0 && sim.budgetRemaining() < 50_000, "Бюджет реально расходуется");
            check(sim.runTicks(Integer.MAX_VALUE) == 3 && sim.timedOut() && sim.runTicks(1) == 0, "Тайм-аут всей сессии");
        }
    }
    private static void controls() {
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24"); sim.addElement("r1:R bat mid 1k");
            sim.addElement("r2:R mid gnd 1k"); sim.addElement("button:R bat out 1"); sim.addElement("load:R out gnd 1k");
            sim.bindInput("knob", "r2", false); sim.bindInput("btn", "button", true);
            sim.build(); sim.runTicks(1);
            near(sim.readProbe("V(mid,gnd)").voltage(), 12, 0.001);
            near(sim.readProbe("V(out,gnd)").voltage(), 0, 0.001);
            sim.setSlider("knob", 500); sim.pressButton("btn"); sim.runTicks(1);
            near(sim.readProbe("V(mid,gnd)").voltage(), 8, 0.001);
            near(sim.readProbe("V(out,gnd)").voltage(), 24, 0.001);
            sim.releaseButton("btn"); sim.runTicks(1);
            near(sim.readProbe("V(out,gnd)").voltage(), 0, 0.001);
            reject(IllegalArgumentException.class, () -> sim.setSlider("knob", Double.NaN));
        }
    }
    private static void capacitor() {
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24"); sim.addElement("r:R bat mid 1k");
            sim.addElement("c:C mid gnd 1000uF"); sim.build();
            check(sim.runTicks(1) == 1, "Тик RC: " + sim.failure());
            double v = 24 * (1 - Math.pow(1 + 0.05 / 8, -8)); // EE backward Euler, τ=1с
            near(sim.readProbe("V(mid,gnd)").voltage(), v, 0.0001);
            near(sim.readProbe("E").voltage(), 0.001 * v * v / 2, 0.000001);
            check(sim.runTicks(1) == 1, "Второй тик RC");
            near(sim.readProbe("V(mid,gnd)").voltage(), 24 * (1 - Math.pow(1 + 0.05 / 8, -16)), 0.0001);
            sim.cleanup(); sim.addElement("src:V bat gnd 24"); sim.addElement("r:R bat mid 1k"); sim.addElement("c:C mid gnd 1000uF");
            check(sim.runTicks(1) == 1, "Незаряженный RC после очистки");
            near(sim.readProbe("V(mid,gnd)").voltage(), v, 0.0001);
        }
    }
    private static void limits() {
        try (var sim = session(4, 480, 1000, 1)) {
            sim.addElement("V a gnd 24"); sim.addElement("R a gnd 1000"); sim.build();
            check(sim.runTicks(100) == 0 && sim.limited() && sim.failure().contains("операций") && sim.runTicks(1) == 0, "Бюджет до solver");
            reject(IllegalStateException.class, () -> sim.readProbe("V(a,gnd)"));
        }
        try (var sim = session(4, 10, 1000, 50_000)) {
            sim.addElement("V a gnd 24"); sim.addElement("R a gnd 1000"); sim.build();
            check(sim.runTicks(1) == 0 && sim.limited(), "Лимит напряжения");
        }
        try (var sim = session(4, 480, 0.1, 50_000)) {
            sim.addElement("V a gnd 24"); sim.addElement("R a gnd 1000"); sim.build();
            check(sim.runTicks(1) == 0 && sim.limited(), "Лимит мощности");
        }
    }
    private static void isolation() {
        try (var a = session(4, 480, 1000, 50_000); var b = session(4, 480, 1000, 50_000)) {
            a.addElement("V a gnd 24"); a.addElement("R a gnd 1000"); a.runTicks(1);
            b.addElement("V b gnd 3"); b.addElement("R b gnd 1000"); b.runTicks(1);
            near(a.readProbe("V(a,gnd)").voltage(),24,0.001); near(b.readProbe("V(b,gnd)").voltage(),3,0.001);
            reject(IllegalArgumentException.class, () -> b.readProbe("V(a)"));
            a.cleanup(); reject(IllegalStateException.class, () -> a.readProbe("V(a)"));
            a.addElement("V a gnd 5"); a.addElement("R a gnd 1000"); a.runTicks(1);
            near(a.readProbe("V(a,gnd)").voltage(),5,0.001);
            near(b.readProbe("V(b,gnd)").voltage(),3,0.001);
        }
    }
    private static void invalid() {
        reject(IllegalArgumentException.class, () -> session(1, Double.NaN, 1, 1));
        try (var sim = session(4, 480, 1000, 50_000)) {
            reject(IllegalArgumentException.class, () -> sim.addElement("LED a b"));
            reject(IllegalArgumentException.class, () -> sim.addElement("d:D a b 1"));
            reject(IllegalArgumentException.class, () -> sim.addElement("R a b Infinity"));
            sim.addElement("src:V a b 24"); sim.addElement("load:R a b 1000");
            reject(IllegalArgumentException.class, () -> sim.addElement("load:R a b 1000"));
            reject(IllegalArgumentException.class, () -> sim.addSeriesGroup("load", "a", "b", "load", "load"));
            reject(IllegalArgumentException.class, () -> sim.addSeriesGroup("g", "a", "b", "missing", "missing"));
            sim.addSeriesGroup("g", "a", "b", "load", "load");
            reject(IllegalArgumentException.class, () -> sim.addSeriesGroup("g", "a", "b", "load", "load"));
            reject(IllegalArgumentException.class, () -> sim.bindInput("bad", "src", true));
            sim.build(); reject(IllegalArgumentException.class, () -> sim.runTicks(-1));
            sim.runTicks(1);
            reject(IllegalArgumentException.class, () -> sim.readProbe("I(load,x)"));
            near(sim.readProbe("V(a,b)").voltage(),24,0.001);
        }
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("s1:V a b 24"); sim.addElement("s2:V a b 12"); sim.addElement("R a b 1000");
            check(sim.runTicks(1) == 0 && sim.failure() != null, "Противоречивый источник не считается решением");
        }
    }
    private static void diode() {
        double is = 1e-9, thermal = 0.05, gm = 1e-11 / (thermal / 8);
        // Независимая численная опора для EE DiodeProperties при зажиме lastV=+0.8 В.
        double forwardG = Math.max(1e-12, is / thermal * Math.exp(0.8 / thermal)) + gm;
        double forwardA = is * (Math.exp(0.8 / thermal) - 1);
        double forwardCs = forwardG * 0.8 - forwardA - gm * 0.8;
        double forwardV = (24.0 / 1000.0 + forwardCs) / (forwardG + 1.0 / 1000.0);
        double forwardI = (24.0 - forwardV) / 1000.0;
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24"); sim.addElement("load:R bat mid 1000");
            sim.addElement("d:D mid gnd"); sim.build();
            check(sim.runTicks(1) == 1, "Прямой диод: " + sim.failure());
            near(sim.readProbe("V(mid,gnd)").voltage(), forwardV, 1e-6);
            near(sim.readProbe("I(load)").current(), forwardI, 1e-8);
            near(sim.readProbe("I(d)").current(), forwardI, 1e-8);
            check(sim.readProbe("I(d)").current() > 0, "Прямое направление диода");
        }
        // Обратное включение при том же источнике и нагрузке: зажим lastV=-0.8 В.
        double reverseG = Math.max(1e-12, is / thermal * Math.exp(-0.8 / thermal)) + gm;
        double reverseA = is * (Math.exp(-0.8 / thermal) - 1);
        double reverseCs = reverseG * -0.8 - reverseA - gm * -0.8;
        double reverseV = (24.0 / 1000.0 - reverseCs) / (reverseG + 1.0 / 1000.0);
        double reverseI = -(24.0 - reverseV) / 1000.0;
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24"); sim.addElement("load:R bat mid 1000");
            sim.addElement("d:D gnd mid"); sim.build();
            check(sim.runTicks(1) == 1, "Обратный диод: " + sim.failure());
            near(sim.readProbe("V(mid,gnd)").voltage(), reverseV, 1e-6);
            near(sim.readProbe("I(d)").current(), reverseI, 1e-10);
            near(sim.readProbe("I(load)").current(), -reverseI, 1e-10);
        }
        try (var sim = session(4, 480, 1000, 20_000)) {
            sim.addElement("src:V bat gnd 24"); sim.addElement("load:R bat mid 1000");
            sim.addElement("d:D mid gnd"); sim.build();
            check(sim.runTicks(1) == 0 && sim.limited() && sim.failure().contains("операций"),
                    "Бюджет диода до итераций/выделения");
            reject(IllegalStateException.class, () -> sim.readProbe("V(mid,gnd)"));
        }
        var diodeParts = List.of(
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.RESISTOR, 0, 4, 1000, 0, 0, 0, false, 85, 0),
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.DIODE, 4, 1, .01, 0, 0, 0, false, 86, 0));
        double compiledI = (24 * forwardG - forwardCs) / (1 + 1000.01 * forwardG);
        double compiledV = 24 - 1000 * compiledI, compiledP = compiledV * compiledI;
        try (var sim = PcbEditorSimulation.from(new PcbWiring.Compiled(diodeParts, List.of(), null))) {
            check(sim.runTicks(1) == 1, "Диод редактора: " + sim.failure());
            near(sim.readProbe("I(m85)").current(), compiledI, 1e-8);
            near(sim.readProbe("V(n4,t1)").voltage(), compiledV, 1e-6);
            near(sim.readProbe("U(m86)").voltage(), compiledV, 1e-6);
            near(sim.readProbe("U(m86)").current(), compiledI, 1e-8);
            near(sim.readProbe("I(m86)").current(), compiledI, 1e-8);
            near(sim.readProbe("P(m86)").power(), compiledP, 1e-6);
            near(sim.readProbe("U(m86)").power(), compiledP, 1e-6);
            near(sim.readProbe("I(m86_d)").current(), compiledI, 1e-8);
            near(sim.readProbe("I(m86_s)").current(), compiledI, 1e-8);
            near(sim.readProbe("U(m86_d)").voltage() + sim.readProbe("U(m86_s)").voltage(), compiledV, 1e-6);
            near(sim.readProbe("U(m86_d)").power() + sim.readProbe("U(m86_s)").power(), compiledP, 1e-6);
            reject(IllegalArgumentException.class, () -> sim.readProbe("V(m86)"));
            reject(IllegalArgumentException.class, () -> sim.readProbe("U(m86,x)"));
            reject(IllegalArgumentException.class, () -> sim.readProbe("U(m999)"));
            sim.cleanup();
            sim.addElement("src:V t0 t1 24"); sim.addElement("r:R t0 t1 1000");
            sim.addSeriesGroup("m86", "t0", "t1", "r", "r");
            sim.build(); check(sim.runTicks(1) == 1, "Группа после очистки: " + sim.failure());
            near(sim.readProbe("I(m86)").current(), 0.024, 1e-6);
        }
        var ledParts = List.of(
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.LED, 0, 1, 100, 0, 0, 0, false, 87, 0));
        double ledI = (24 * forwardG - forwardCs) / (1 + 220 * forwardG);
        try (var sim = PcbEditorSimulation.from(new PcbWiring.Compiled(ledParts, List.of(), null))) {
            check(sim.runTicks(1) == 1, "Одиночный LED: " + sim.failure());
            near(sim.readProbe("I(m87_s)").current(), ledI, 1e-6);
            near(sim.readProbe("U(m87)").voltage(), 24, 1e-6);
            near(sim.readProbe("I(m87)").current(), ledI, 1e-6);
            near(sim.readProbe("P(m87)").power(), 24 * ledI, 1e-6);
            near(sim.readProbe("I(m87_d)").current(), ledI, 1e-6);
        }
        for (var kind : List.of(PcbCircuitDevice.Kind.LED_PANEL, PcbCircuitDevice.Kind.LED_STRIP,
                PcbCircuitDevice.Kind.SEVEN_SEGMENT)) {
            var part = new PcbCircuitDevice.Part(kind, 0, 1, 220, 0, 0, 0);
            reject(IllegalArgumentException.class, () -> PcbEditorSimulation.from(new PcbWiring.Compiled(List.of(part), List.of(), null)));
        }
    }
    private static void compiledAdapter() {
        var parts = List.of(
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.TRACE, 0, 4, .01, 0, 0, 0),
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.TRACE, 5, 1, .01, 0, 0, 0),
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.RESISTOR, 4, 5, 1000, 0, 0, 0, false, 85, 0));
        try (var sim = PcbEditorSimulation.from(new PcbWiring.Compiled(parts, List.of(), null))) {
            check(sim.runTicks(1) == 1, "Перевод частей редактора: " + sim.failure());
            near(sim.readProbe("U(m85)").voltage(), 24 * 1000 / 1000.02, .001);
            near(sim.readProbe("I(trace0)").current(), sim.readProbe("I(trace1)").current(), 0.000001);
        }
        var unsupported = new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.L3_CPU, 0, 1, 1000, 0, 0, 0);
        reject(IllegalArgumentException.class, () -> PcbEditorSimulation.from(new PcbWiring.Compiled(List.of(unsupported), List.of(), null)));
        var floating = new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.RESISTOR, 4, 5, 1000, 0, 0, 0);
        reject(IllegalArgumentException.class, () -> PcbEditorSimulation.from(new PcbWiring.Compiled(List.of(floating), List.of(), null)));
    }
    private static final class OfflineMenu extends PcbEditorMenu {
        private OfflineMenu() { super(0, null, null, null); }
        @Override public boolean stillValid(Player player) { return true; }
        @Override public void broadcastChanges() {}
    }

    private static void libraryInvalidation() {
        try {
            CompoundTag target = fixtureDesign();
            CompoundTag targetExpected = target.copy();
            CompoundTag sourceTopology = separateLibrarySource();
            CompoundTag expected = sourceTopology.copy();

            var source = offlineEditor();
            setField(source, PcbEditorBlockEntity.class, "topology", expected.copy());
            check(!source.saveLibraryEntry("", expected, 20, 20), "Пустое имя записи отклонено");
            check(!source.saveLibraryEntry("bad-bounds", expected, -1, 20), "Неверные границы отклонены");
            check(!source.saveLibraryEntry("bad-topology", new CompoundTag(), 20, 20), "Пустая запись отклонена");
            CompoundTag oldVersion = expected.copy();
            oldVersion.putInt("Version", PcbTopology.VERSION - 1);
            check(!source.saveLibraryEntry("old", oldVersion, 20, 20), "Неподдерживаемая версия отклонена");
            CompoundTag badParams = expected.copy();
            CompoundTag bad = new CompoundTag();
            bad.putDouble("Nominal", -5);
            PcbParameters.put(badParams, 200, bad);
            check(!source.saveLibraryEntry("bad-params", badParams, 20, 20), "Неверные параметры отклонены");
            check(source.listLibraryNames().isEmpty(), "Неудачные операции не оставили записей");
            check(source.loadLibraryEntry("missing") == null, "Отсутствующая запись = null");
            check(!source.deleteLibraryEntry("missing"), "Удаление отсутствующей отклонено");

            var emptyLoaded = offlineEditor();
            emptyLoaded.loadLibraryNbt(nbtRoundtrip(source));
            check(emptyLoaded.listLibraryNames().isEmpty(), "Пустая библиотека переживает NBT");
            check(emptyLoaded.loadLibraryEntry("trace") == null, "Пустая библиотека без записей");

            check(source.saveLibraryEntry("trace", sourceTopology, 20, 20), "Сохранение записи");
            sourceTopology.putString("ProjectName", "mutated");
            check(source.loadLibraryEntry("trace").topology().equals(expected), "Сохранённая запись не разделяет изменяемый тег");
            check(!source.saveLibraryEntry("trace", expected, 21, 21), "Дубль отклонён");
            var original = source.loadLibraryEntry("trace");
            check(original.first() == 20 && original.last() == 20, "Дубль не изменил границы");
            check(original.topology().equals(expected), "Дубль не изменил содержимое");

            CompoundTag persisted = nbtRoundtrip(source);
            var list = persisted.getList("Library", Tag.TAG_COMPOUND);
            list.add(libraryEntryTag("trace", expected, 21, 21));
            CompoundTag legacyTopology = expected.copy();
            legacyTopology.putInt("First", 20);
            legacyTopology.putInt("Last", 20);
            list.add(libraryEntryTag("legacy", legacyTopology, 20, 20));
            list.add(libraryEntryTag("dual", oldVersion, 20, 20));
            list.add(libraryEntryTag("dual", expected, 20, 20));
            list.add(libraryEntryTag("dup", expected, 20, 20));
            list.add(libraryEntryTag("dup", expected, 21, 21));
            list.add(libraryEntryTag("", expected, 20, 20));
            var missing = new CompoundTag();
            missing.putString("Name", "missing");
            list.add(missing);
            list.add(libraryEntryTag("bounds", expected, -1, 20));
            list.add(libraryEntryTag("old", oldVersion, 20, 20));
            persisted.put("Library", list);

            var editor = offlineEditor();
            setField(editor, PcbEditorBlockEntity.class, "topology", targetExpected.copy());
            editor.loadLibraryNbt(persisted);
            check(editor.listLibraryNames().equals(List.of("trace", "legacy", "dual", "dup")),
                    "Загружены только валидные записи, первые дубли: " + editor.listLibraryNames());
            check(editor.loadLibraryEntry("old") == null && editor.loadLibraryEntry("bounds") == null
                    && editor.loadLibraryEntry("missing") == null, "Невалидные записи не загружены");
            var entry = editor.getLibraryEntry("trace");
            check(entry != null, "Запись библиотеки");
            check(entry.first() == 20 && entry.last() == 20, "Точные границы после NBT");
            check(entry.topology().equals(expected), "Точная топология после NBT");
            near(PcbParameters.get(entry.topology(), 200).getDouble("Nominal"), 500, 0.000001);
            check(editor.getLibraryEntry("legacy").topology().equals(legacyTopology), "Совместимая legacy-запись сохранена");
            check(editor.getLibraryEntry("dual").first() == 20 && editor.getLibraryEntry("dual").last() == 20,
                    "Первый валидный дубль после невалидного");
            check(editor.getLibraryEntry("dup").first() == 20 && editor.getLibraryEntry("dup").last() == 20,
                    "Первый валидный дубль сохранён");
            entry.topology().putString("ProjectName", "mutated");
            check(editor.getLibraryEntry("trace").topology().equals(expected), "Выдача записи защищена копией");
            entry = editor.getLibraryEntry("trace");

            var menu = (PcbEditorMenu) allocate(OfflineMenu.class);
            setField(menu, PcbEditorMenu.class, "editor", editor);
            setField(menu, AbstractContainerMenu.class, "containerId", 7);
            setField(menu, PcbEditorMenu.class, "status", DataSlot.standalone());
            setField(menu, PcbEditorMenu.class, "selected", DataSlot.standalone());
            setField(menu, PcbEditorMenu.class, "moving", DataSlot.standalone());
            setField(menu, PcbEditorMenu.class, "undo", new java.util.ArrayDeque<CompoundTag>());
            setField(menu, PcbEditorMenu.class, "redo", new java.util.ArrayDeque<CompoundTag>());
            setField(menu, PcbEditorMenu.class, "observedTopology", editor.topology().copy());

            PcbSimSession old = reading();
            setField(menu, PcbEditorMenu.class, "sim", old);
            setField(menu, PcbEditorMenu.class, "simRunning", true);
            var pasted = PcbRegion.apply(editor.topology(), entry.topology(), entry.first(), entry.last(), 40, false);
            check(pasted != null, "PcbRegion.apply");
            var compiled = PcbWiring.compileAll(pasted);
            check(compiled.error() == null, "compileAll: " + compiled.error());
            check(menu.loadLibrary("trace", 40), "Успешная вставка из библиотеки");
            check(menu.sim() == null && !menu.simRunning(), "Вставка инвалидирует прежнюю Пробу");
            reject(IllegalStateException.class, () -> old.readProbe("V(a,gnd)"));
            check(!targetExpected.equals(editor.topology()), "Вставка меняет топологию");
            check(menu.simStart(), "Свежая Проба после вставки");
            check(menu.simTick(1) == 1, "Шаг свежей Пробы");
            near(menu.sim().readProbe("U(m117)").voltage(), 12, .001);

            var fresh = reading();
            setField(menu, PcbEditorMenu.class, "sim", fresh);
            setField(menu, PcbEditorMenu.class, "simRunning", true);
            CompoundTag beforeReject = editor.topology().copy();
            check(!menu.loadLibrary("trace", 117), "Перекрывающая атомарная вставка отклонена");
            check(menu.sim() == fresh && menu.simRunning(), "Отказ сохраняет прежнюю Пробу");
            near(fresh.readProbe("V(a,gnd)").voltage(), 24, .001);
            check(beforeReject.equals(editor.topology()), "Отказ не меняет топологию");
        } catch (ReflectiveOperationException | java.io.IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static CompoundTag separateLibrarySource() {
        CompoundTag source = PcbTopology.create(1);
        PcbTopology.set(source, 0, 20, PcbTopology.TRACE);
        int type = java.util.Arrays.asList(PcbWiring.KINDS).indexOf(PcbCircuitDevice.Kind.RESISTOR);
        PcbTopology.set(source, 0, 200, PcbTopology.COMPONENT);
        PcbTopology.setPart(source, 0, 200, PcbWiring.component(type, 0, 5, 3, false));
        CompoundTag params = new CompoundTag();
        params.putDouble("Nominal", 500);
        PcbParameters.put(source, 200, params);
        return source;
    }

    private static PcbEditorBlockEntity offlineEditor() throws ReflectiveOperationException {
        var editor = (PcbEditorBlockEntity) allocate(PcbEditorBlockEntity.class);
        setField(editor, PcbEditorBlockEntity.class, "topology", PcbTopology.create(1));
        setField(editor, PcbEditorBlockEntity.class, "library", new LinkedHashMap<String, PcbEditorBlockEntity.LibraryEntry>());
        return editor;
    }

    private static CompoundTag nbtRoundtrip(PcbEditorBlockEntity editor) throws java.io.IOException {
        CompoundTag saved = new CompoundTag();
        saved.put("Library", editor.saveLibraryNbt());
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.io.DataOutputStream(bytes)) { NbtIo.write(saved, out); }
        try (var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            return NbtIo.read(in);
        }
    }

    private static CompoundTag libraryEntryTag(String name, CompoundTag topology, int first, int last) {
        CompoundTag entry = new CompoundTag();
        entry.putString("Name", name);
        entry.put("Topology", topology.copy());
        entry.putInt("First", first);
        entry.putInt("Last", last);
        return entry;
    }

    private static PcbSimSession reading() {
        var sim = session(4, 480, 1000, 50_000);
        sim.addElement("V a gnd 24"); sim.addElement("R a gnd 1000");
        sim.build();
        if (sim.runTicks(1) != 1) throw new AssertionError("Эталонная сессия не решилась");
        near(sim.readProbe("V(a,gnd)").voltage(), 24, .001);
        return sim;
    }

    private static CompoundTag fixtureDesign() throws ReflectiveOperationException {
        var method = Class.forName("ee.extras.devtest.PcbSimEditorFixture").getDeclaredMethod("design");
        method.setAccessible(true);
        return (CompoundTag) method.invoke(null);
    }

    private static Object allocate(Class<?> type) throws ReflectiveOperationException {
        var field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, type);
    }

    private static void setField(Object target, Class<?> owner, String name, Object value) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void reject(Class<? extends RuntimeException> expected, Runnable action) {
        try { action.run(); } catch (RuntimeException error) { if (expected.isInstance(error)) return; throw error; }
        throw new AssertionError("Ожидался отказ " + expected.getSimpleName());
    }
    private static void near(double actual, double expected, double tolerance) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > tolerance) {
            throw new AssertionError("Ожидалось " + expected + ", получено " + actual);
        }
    }
}
