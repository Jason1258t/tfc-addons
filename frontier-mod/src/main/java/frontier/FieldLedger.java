package frontier;

import frontier.FieldAccess.Plot;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** The farmer keeps the actual cargo even during an unload or access failure. */
final class FieldLedger extends SettlementData {
    enum Phase { SCOUT, FETCH, PLANT, RESTOCK, GROW, HARVEST, PICKUP, RETURN, DONE, SKIPPED, HELD }
    // Evidence only. A receipt can never be converted to an item; pickup must find the world entity.
    record Drop(UUID id, CompoundTag snapshot) {
        boolean matches(UUID actual, CompoundTag stack) { return id.equals(actual) && snapshot.equals(stack); }
    }

    static final class Job {
        final Plot plot;
        FarmPlan plan;
        int cycle = 1;
        // A nonzero estimate identifies a managed repeat crop. It never authorizes picking.
        long harvestDue;
        int harvests;
        long reviewedDay = -1; // Transient. Recheck a loaded crop on the first visit.
        String finish = "", forecast = "";

        boolean canStop() {
            return harvestDue > 0 && finish.isEmpty() && (phase == Phase.GROW || phase == Phase.HARVEST
                    || phase == Phase.PICKUP || phase == Phase.RETURN);
        }

        void finishHarvest(ChestBlockEntity chest, String reason) {
            if (!canStop()) throw new IllegalStateException("Нет действующего повторного сбора");
            finish = reason;
            if (!"WEATHER".equals(reason)) forecast = "";
            // Keep the drop receipt or physical cargo until the farmer has delivered it.
            stamp(chest, phase == Phase.PICKUP || phase == Phase.RETURN ? phase : Phase.DONE);
        }

        int completed() {
            return harvestDue > 0 ? cycle - 1 + harvests : cycle - (phase == Phase.DONE ? 0 : 1);
        }

        String receipt() {
            return phase.name() + (harvestDue == 0 ? "" : ":" + crop.name() + ":" + harvestDue + ":" + harvests + ":" + finish);
        }
        final List<ItemStack> cargo = new ArrayList<>();
        final List<Drop> drops = new ArrayList<>();
        private java.lang.ref.WeakReference<net.minecraft.world.level.chunk.LevelChunk> chunk;
        private java.lang.ref.WeakReference<net.minecraft.world.level.block.entity.BlockEntity> planted;

        boolean samePlant(ServerLevel level) {
            var pos = plot.plant();
            var now = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            var be = level.getBlockEntity(pos);
            if (now == null || be == null) return false;
            if (chunk != null && chunk.get() == now) return planted.get() == be;
            chunk = new java.lang.ref.WeakReference<>(now);
            planted = new java.lang.ref.WeakReference<>(be);
            return true;
        }
        Phase phase = Phase.SCOUT;
        FieldCrop crop;
        String status = "READY";
        int hydration = -1, age = -1, seeds, food;
        float temperature;
        final FieldRoute route = new FieldRoute();

        Job(Plot plot) { this.plot = plot; }
        boolean active() { return phase != Phase.DONE && phase != Phase.SKIPPED && phase != Phase.HELD; }

        FieldWork.View view() {
            return new FieldWork.View(plot.order(), plot.soil(), phase.name(), status, crop == null ? "" : crop.id,
                    hydration, temperature, age, seeds, food);
        }

        boolean matches(CompoundTag data) {
            return SettlementImmigration.owns(data, plot.farmer()) && data.hasUUID("FrontierFieldOrder")
                    && plot.order().equals(data.getUUID("FrontierFieldOrder"))
                    && plan.receipt().equals(data.getString("FrontierFieldStep"));
        }

        Phase deposited() {
            forecast = "";
            reviewedDay = -1;
            if (harvestDue > 0) {
                harvests++;
                if (!finish.isEmpty()) return Phase.DONE;
                seeds=food=0;
                age=-1;
                return Phase.GROW;
            }
            if (cycle == plan.cycles) return Phase.DONE;
            cycle++;
            if (crop!=null && crop.repeating()) {
                seeds=food=0;
                age=-1;
                return Phase.GROW;
            }
            crop = null;
            chunk = null;
            planted = null;
            hydration = age = -1;
            temperature = 0;
            seeds = food = 0;
            return Phase.SCOUT;
        }

        void stamp(ChestBlockEntity chest, Phase next) {
            phase = next;
            status = next == Phase.SKIPPED ? "CROP_MISSING" : next.name();
            if (next == Phase.DONE && !finish.isEmpty()) status = finish;
            var data = chest.getPersistentData();
            data.putUUID("FrontierFieldOrder", plot.order());
            data.putString("FrontierFieldStep", plan.receipt());
            chest.setChanged();
        }
    }

    private final HolderLookup.Provider lookup;
    final Map<UUID,Job> jobs = new LinkedHashMap<>();
    private final Set<UUID> retired = new HashSet<>();
    boolean busy;
    FieldLedger(HolderLookup.Provider lookup) { this.lookup = lookup; }

    static FieldLedger get(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("server thread required");
        return get(level, "frontier_fields", () -> new FieldLedger(level.registryAccess()), FieldLedger::load);
    }

    Job accept(Plot plot) {
        return accept(plot, List.of(plot.soil()), 1);
    }

    Job accept(Plot plot, List<BlockPos> soils, int cycles) {
        mutable();
        var previous = jobs.get(plot.farmer());
        if (previous != null && !previous.plan.drilled && previous.plan.same(plot, soils, cycles)) return previous;
        return register(FarmPlan.create(plot, soils, cycles));
    }

    Job register(FarmPlan plan) {
        return register(plan, () -> {});
    }

    void checkAvailable(FarmPlan plan) {
        mutable();
        var plot = plan.beds.getFirst().plot;
        var previous = jobs.get(plot.farmer());
        var soils = plan.beds.stream().map(j -> j.plot.soil()).toList();
        if (busy || retired.contains(plot.order()) || retired.size() >= 65536
                || previous != null && !previous.plan.done()
                || previous == null && jobs.size() >= 1024
                || jobs.values().stream().anyMatch(j -> j.plot.order().equals(plot.order())
                    || !j.plan.done() && j.plan.beds.stream().anyMatch(b -> soils.contains(b.plot.soil()))))
            throw new IllegalArgumentException("Участок, фермер или номер цикла уже занят");
    }

    Job register(FarmPlan plan, Runnable secureLand) {
        checkAvailable(plan);
        var plot = plan.beds.getFirst().plot;
        var previous = jobs.get(plot.farmer());
        // A newly accepted order must never be mistaken for an unregistered legacy field.
        secureLand.run();
        if (previous != null) retired.add(previous.plot.order());
        var job = plan.beds.getFirst();
        jobs.put(plot.farmer(), job);
        setDirty();
        return job;
    }

    private CompoundTag writeJob(Job job) {
        var p = job.plot;
        var t = new CompoundTag();
        t.putUUID("Order", p.order());
        t.putUUID("Town", p.town());
        t.putUUID("Owner", p.owner());
        t.putUUID("Farmer", p.farmer());
        t.putLong("Core", p.core().asLong());
        t.putLong("Work", p.work().asLong());
        t.putLong("Soil", p.soil().asLong());
        t.putBoolean("Market", p.market());
        t.putString("Phase", job.phase.name());
        t.putString("Status", job.status);
        if (!job.forecast.isEmpty()) t.putString("Forecast",job.forecast);
        if (job.crop != null) t.putString("Crop", job.crop.name());
        t.putInt("Hydration", job.hydration);
        t.putFloat("Temperature", job.temperature);
        t.putInt("Age", job.age);
        t.putInt("Seeds", job.seeds);
        t.putInt("Food", job.food);
        var cargo = new ListTag();
        for (var item : job.cargo) cargo.add(item.save(lookup));
        t.put("Cargo", cargo);
        if (!job.drops.isEmpty()) {
            var drops = new ListTag();
            for (var drop : job.drops) {
                var row = new CompoundTag();
                row.putUUID("Entity", drop.id());
                row.put("Snapshot", drop.snapshot().copy());
                drops.add(row);
            }
            t.put("Drops", drops);
        }
        if (job.harvestDue > 0) {
            t.putLong("HarvestDue",job.harvestDue);
            t.putInt("Harvests",job.harvests);
            t.putString("Finish",job.finish);
        }
        if (job.plan.grouped()) t.putInt("Cycle", job.cycle);
        return t;
    }

    @Override CompoundTag encode(CompoundTag root) {
        var list = new ListTag();
        for (var job : jobs.values()) {
            var t = writeJob(job);
            if (job.plan.surplus) t.putBoolean("Surplus",true);
            if (job.plan.preferGrain) t.putBoolean("PreferGrain",true);
            if (job.plan.grouped()) {
                t.putInt("Cycles", job.plan.cycles);
                if (job.plan.drilled) t.putBoolean("Drilled", true);
                var other = new ListTag();
                for (int i = 1; i < job.plan.beds.size(); i++) other.add(writeJob(job.plan.beds.get(i)));
                t.put("OtherBeds", other);
            }
            list.add(t);
        }
        root.put("Jobs", list);
        var ids = new ListTag();
        for (var id : retired) {
            var row = new CompoundTag();
            row.putUUID("Order", id);
            ids.add(row);
        }
        root.put("Retired", ids);
        return root;
    }

    private static Job readJob(CompoundTag t, HolderLookup.Provider lookup, boolean grouped) {
        var p = new Plot(t.getUUID("Order"), t.getUUID("Town"), t.getUUID("Owner"), t.getUUID("Farmer"),
                BlockPos.of(number(t,"Core")), BlockPos.of(number(t,"Work")), BlockPos.of(number(t,"Soil")), t.getBoolean("Market"));
        var job = new Job(p);
        job.phase = Phase.valueOf(t.getString("Phase"));
        job.status = t.getString("Status");
        job.forecast = t.getString("Forecast");
        if (t.contains("Crop")) job.crop = FieldCrop.valueOf(t.getString("Crop"));
        if (t.contains("HarvestDue") || t.contains("Harvests") || t.contains("Finish")) {
            job.harvestDue = number(t,"HarvestDue");
            job.harvests = t.getInt("Harvests");
            job.finish = t.getString("Finish");
            if (job.harvestDue <= 0 || !t.contains("Harvests",Tag.TAG_INT) || job.harvests < 0
                    || job.harvests > Integer.MAX_VALUE / FarmPlan.MAX_PLOTS - FarmPlan.MAX_CYCLES
                    || !t.contains("Finish",Tag.TAG_STRING) || job.crop == null || !job.crop.repeating()
                    || !switch (job.phase) {
                        case GROW, HARVEST -> job.finish.isEmpty();
                        case PICKUP, RETURN, HELD -> Set.of("","STOPPED","WEATHER","DEAD","LOST").contains(job.finish);
                        case DONE -> Set.of("STOPPED","WEATHER","DEAD","LOST").contains(job.finish)
                                && job.finish.equals(job.status);
                        default -> false;
                    }) throw new IllegalArgumentException("Invalid repeat harvest");
        }
        job.hydration = t.getInt("Hydration");
        job.temperature = t.getFloat("Temperature");
        job.age = t.getInt("Age");
        job.seeds = t.getInt("Seeds");
        job.food = t.getInt("Food");
        for (var item : rows(t, "Cargo", 64)) job.cargo.add(ItemStack.parse(lookup, item).orElseThrow());
        if (t.contains("Drops")) {
            var unique = new HashSet<UUID>();
            for (var entry : rows(t, "Drops", 64)) {
                var drop = (CompoundTag) entry;
                var id = drop.getUUID("Entity");
                var snapshot = drop.getCompound("Snapshot");
                if (!unique.add(id) || snapshot.isEmpty()) throw new IllegalArgumentException("bad field drop");
                job.drops.add(new Drop(id, snapshot.copy()));
            }
            if (job.phase != Phase.PICKUP && job.phase != Phase.HELD)
                throw new IllegalArgumentException("unexpected field drop");
        }
        boolean valid = switch (job.phase) {
            case PICKUP -> job.crop != null && job.crop!=FieldCrop.TOMATO && job.cargo.isEmpty() && !job.drops.isEmpty();
            case SCOUT, FETCH -> job.cargo.isEmpty();
            case PLANT, RESTOCK -> job.crop != null && job.cargo.size()==(job.crop==FieldCrop.TOMATO?2:1)
                    && job.cargo.getFirst().getCount()==1 && job.crop.seed(job.cargo.getFirst())
                    && (job.crop!=FieldCrop.TOMATO || job.cargo.getLast().getCount()==1 && FieldCrop.support(job.cargo.getLast(),lookup));
            case RETURN -> job.crop != null && !job.cargo.isEmpty()
                    && (!job.crop.repeating() || job.food>0 && job.seeds==0)
                    && job.cargo.stream().allMatch(i -> job.crop.seed(i) || job.crop.food(i))
                    && job.cargo.stream().filter(job.crop::seed).mapToInt(ItemStack::getCount).sum() == job.seeds
                    && job.cargo.stream().filter(job.crop::food).mapToInt(ItemStack::getCount).sum() == job.food;
            case GROW, HARVEST, DONE, SKIPPED -> job.crop != null && job.cargo.isEmpty();
            case HELD -> true;
        };
        if (!valid || !t.contains("Market", Tag.TAG_BYTE)
                || grouped != t.contains("Cycle") || grouped && !t.contains("Cycle", Tag.TAG_INT))
            throw new IllegalArgumentException("invalid field order");
        if (grouped) job.cycle = t.getInt("Cycle");
        return job;
    }

    static FieldLedger load(CompoundTag root, HolderLookup.Provider lookup) {
        var book = new FieldLedger(lookup);
        try {
            header(root);
            for (var row : rows(root, "Retired", 65536))
                if (!book.retired.add(((CompoundTag) row).getUUID("Order"))) throw new IllegalArgumentException("duplicate order");
            var ids = new HashSet<>(book.retired);
            var plots = new HashSet<BlockPos>();
            for (var row : rows(root, "Jobs", 1024)) {
                var t = (CompoundTag) row;
                boolean grouped = t.contains("Cycles");
                boolean drilled = t.contains("Drilled");
                if (drilled && (!grouped || !t.contains("Drilled", Tag.TAG_BYTE) || t.getByte("Drilled") != 1))
                    throw new IllegalArgumentException("invalid sowing flag");
                var job = readJob(t, lookup, grouped);
                var beds = new ArrayList<Job>();
                beds.add(job);
                if (grouped) {
                    if (!t.contains("Cycles", Tag.TAG_INT)) throw new IllegalArgumentException("missing cycles");
                    for (var entry : rows(t, "OtherBeds", (drilled ? SownStrip.MAX_BEDS : FarmPlan.MAX_PLOTS) - 1)) {
                        var child = (CompoundTag) entry;
                        if (child.contains("Cycles") || child.contains("OtherBeds") || child.contains("Drilled") || child.contains("PreferGrain") || child.contains("Surplus"))
                            throw new IllegalArgumentException("nested field plan");
                        beds.add(readJob(child, lookup, true));
                    }
                } else if (t.contains("OtherBeds")) throw new IllegalArgumentException("missing plan header");
                var plan = new FarmPlan(beds, grouped ? t.getInt("Cycles") : 1, drilled);
                if (t.contains("Surplus")) {
                    if (drilled && !FieldWork.canSellStrip(job.crop,beds.size())
                            || !job.plot.market() || !t.contains("Surplus",Tag.TAG_BYTE) || t.getByte("Surplus")!=1)
                        throw new IllegalArgumentException("Invalid surplus policy");
                    plan.surplus=true;
                }
                if (t.contains("PreferGrain")) {
                    if (drilled || !t.contains("PreferGrain",Tag.TAG_BYTE) || t.getByte("PreferGrain")!=1)
                        throw new IllegalArgumentException("Invalid farmer policy");
                    plan.preferGrain=true;
                }
                if (grouped != plan.grouped() || !ids.add(job.plot.order())
                        || book.jobs.put(job.plot.farmer(), job) != null)
                    throw new IllegalArgumentException("invalid field plan");
                if (!plan.done()) for (var bed : beds)
                    if (!plots.add(bed.plot.soil())) throw new IllegalArgumentException("duplicate plot");
            }
        } catch (RuntimeException error) {
            book.quarantine(root, error);
        }
        return book;
    }
}
