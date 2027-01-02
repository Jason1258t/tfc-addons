package frontier;

import frontier.FieldAccess.Plot;
import frontier.FieldLedger.Job;
import frontier.FieldLedger.Phase;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.StringJoiner;
import net.minecraft.core.BlockPos;

/** One farmer, one chest, independent growing plants, at most one physical action per visit. */
final class FarmPlan {
    static final int MAX_PLOTS = 144, MAX_CYCLES = 16;
    final List<Job> beds;
    final int cycles;
    final boolean drilled;
    boolean preferGrain,surplus;
    private int cursor;

    static List<BlockPos> rectangle(BlockPos from, BlockPos to) {
        long width = 1 + Math.abs((long) from.getX() - to.getX());
        long depth = 1 + Math.abs((long) from.getZ() - to.getZ());
        if (from.getY() != to.getY() || width > MAX_PLOTS || depth > MAX_PLOTS || width * depth > MAX_PLOTS)
            throw new IllegalArgumentException("Нужно до " + MAX_PLOTS + " грядок на одном уровне");
        var soils = new ArrayList<BlockPos>();
        for (var p : BlockPos.betweenClosed(from, to)) soils.add(p.immutable());
        return List.copyOf(soils);
    }

    static FarmPlan create(Plot first, List<BlockPos> soils, int cycles) {
        if (soils.isEmpty() || soils.size() > MAX_PLOTS || !first.soil().equals(soils.getFirst()))
            throw new IllegalArgumentException("Нужно от 1 до " + MAX_PLOTS + " грядок");
        var beds = new ArrayList<Job>();
        for (var soil : soils) beds.add(new Job(first.at(soil)));
        return new FarmPlan(beds, cycles);
    }

    FarmPlan(List<Job> jobs, int cycles) {
        this(jobs, cycles, false);
    }

    FarmPlan(List<Job> jobs, int cycles, boolean drilled) {
        this.drilled = drilled;
        if (drilled) SownStrip.validate(jobs, cycles);
        else if (jobs.isEmpty() || jobs.size() > MAX_PLOTS || cycles < 1 || cycles > MAX_CYCLES
                || jobs.stream().anyMatch(j -> j.phase == Phase.SKIPPED))
            throw new IllegalArgumentException("Допустимо до 144 грядок по оснащению и 1–16 циклов");
        beds = List.copyOf(jobs);
        this.cycles = cycles;
        var seen = new HashSet<BlockPos>();
        var first = beds.getFirst().plot;
        int occupied = 0;
        for (var j : beds) {
            if (!j.plot.equals(first.at(j.plot.soil())) || !seen.add(j.plot.soil()) || j.cycle < 1
                    || j.cycle > cycles || drilled && j.harvestDue != 0
                    || j.harvestDue == 0 && j.phase == Phase.DONE && j.cycle != cycles)
                throw new IllegalArgumentException("Несовместимые грядки или номер цикла");
            if (carrying(j) && ++occupied > 1)
                throw new IllegalArgumentException("Фермер уже несёт груз");
        }
        for (var j : beds) j.plan = this;
    }

    boolean same(Plot first, List<BlockPos> soils, int requested) {
        return cycles == requested && beds.getFirst().plot.equals(first)
                && beds.stream().map(j -> j.plot.soil()).toList().equals(soils);
    }

    boolean done() { return beds.stream().allMatch(j -> j.phase == Phase.DONE || j.phase == Phase.SKIPPED); }
    boolean runnable() { return !done() && beds.stream().noneMatch(j -> j.phase == Phase.HELD); }
    boolean grouped() { return beds.size() > 1 || cycles > 1; }

    FieldWork.PlanView view() {
        int completed = beds.stream().mapToInt(Job::completed).sum();
        return new FieldWork.PlanView(beds.getFirst().plot.order(), cycles, completed, done(),
                beds.stream().map(Job::view).toList());
    }

    // One receipt covers every bed. A late crop receipt must not authorize the same phase of the next cycle.
    String receipt() {
        String policy=(surplus?"S/":"")+(preferGrain?"G/":"");
        if (!grouped()) return policy+beds.getFirst().receipt();
        var phases = new StringJoiner("/");
        for (var j : beds) phases.add(j.cycle + "." + j.receipt());
        return policy+(drilled?"F5/":"")+phases;
    }

    static boolean carrying(Job j) {
        return j.phase == Phase.PLANT || j.phase == Phase.PICKUP || j.phase == Phase.RETURN
                || j.phase == Phase.RESTOCK || !j.cargo.isEmpty() || !j.drops.isEmpty();
    }

    // Finish a walk or carry before switching. A growing, dry, obstructed or seedless bed yields its turn.
    Job next() {
        if (!runnable()) throw new IllegalStateException("Нет доступной грядки");
        for (var j : beds) if (carrying(j)) return j;
        for (var j : beds) if (j.active() && "MOVING".equals(j.status)) return j;
        for (int i = 0; i < beds.size(); i++) {
            var j = beds.get(cursor);
            cursor = (cursor + 1) % beds.size();
            if (j.active()) return j;
        }
        throw new IllegalStateException("Нет доступной грядки");
    }

    // Count each living planting once, never credit it as an actual harvested stack.
    int growing(FieldCrop crop) {
        return (int) beds.stream().filter(j -> j.crop == crop && (j.phase == Phase.GROW || j.phase == Phase.HARVEST)).count();
    }
}
