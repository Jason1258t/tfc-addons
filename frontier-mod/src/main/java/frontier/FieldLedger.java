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
    enum Phase { SCOUT, FETCH, PLANT, GROW, HARVEST, RETURN, DONE, HELD }
    static final class Job {
        final Plot plot;
        final List<ItemStack> cargo = new ArrayList<>();
        Phase phase = Phase.SCOUT;
        FieldCrop crop;
        String status = "READY";
        int hydration = -1, age = -1, seeds, food;
        float temperature;
        final FieldRoute route = new FieldRoute();

        Job(Plot plot) { this.plot = plot; }
        boolean active() { return phase != Phase.DONE && phase != Phase.HELD; }

        FieldWork.View view() {
            return new FieldWork.View(plot.order(), plot.soil(), phase.name(), status, crop == null ? "" : crop.id,
                    hydration, temperature, age, seeds, food);
        }

        boolean matches(CompoundTag data) {
            return SettlementImmigration.owns(data, plot.farmer()) && data.hasUUID("FrontierFieldOrder")
                    && plot.order().equals(data.getUUID("FrontierFieldOrder"))
                    && phase.name().equals(data.getString("FrontierFieldStep"));
        }

        void stamp(ChestBlockEntity chest, Phase next) {
            phase = next;
            status = next.name();
            var data = chest.getPersistentData();
            data.putUUID("FrontierFieldOrder", plot.order());
            data.putString("FrontierFieldStep", next.name());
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
        mutable();
        var previous = jobs.get(plot.farmer());
        if (previous != null && previous.plot.equals(plot)) return previous;
        if (busy || retired.contains(plot.order()) || retired.size() >= 65536
                || previous != null && previous.phase != Phase.DONE
                || previous == null && jobs.size() >= 1024
                || jobs.values().stream().anyMatch(j -> j.plot.order().equals(plot.order())
                    || j.phase != Phase.DONE && j.plot.soil().equals(plot.soil())))
            throw new IllegalArgumentException("Участок, фермер или номер цикла уже занят");
        if (previous != null) retired.add(previous.plot.order());
        var job = new Job(plot);
        jobs.put(plot.farmer(), job);
        setDirty();
        return job;
    }

    @Override CompoundTag encode(CompoundTag root) {
        var list = new ListTag();
        for (var job : jobs.values()) {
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
            if (job.crop != null) t.putString("Crop", job.crop.name());
            t.putInt("Hydration", job.hydration);
            t.putFloat("Temperature", job.temperature);
            t.putInt("Age", job.age);
            t.putInt("Seeds", job.seeds);
            t.putInt("Food", job.food);
            var cargo = new ListTag();
            for (var item : job.cargo) cargo.add(item.save(lookup));
            t.put("Cargo", cargo);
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
                var p = new Plot(t.getUUID("Order"), t.getUUID("Town"), t.getUUID("Owner"), t.getUUID("Farmer"),
                        BlockPos.of(number(t,"Core")), BlockPos.of(number(t,"Work")), BlockPos.of(number(t,"Soil")), t.getBoolean("Market"));
                var job = new Job(p);
                job.phase = Phase.valueOf(t.getString("Phase"));
                job.status = t.getString("Status");
                if (t.contains("Crop")) job.crop = FieldCrop.valueOf(t.getString("Crop"));
                job.hydration = t.getInt("Hydration");
                job.temperature = t.getFloat("Temperature");
                job.age = t.getInt("Age");
                job.seeds = t.getInt("Seeds");
                job.food = t.getInt("Food");
                for (var item : rows(t, "Cargo", 64)) job.cargo.add(ItemStack.parse(lookup, item).orElseThrow());
                boolean valid = switch (job.phase) {
                    case SCOUT, FETCH -> job.cargo.isEmpty();
                    case PLANT -> job.crop != null && job.cargo.size() == 1 && job.cargo.getFirst().getCount() == 1
                            && job.crop.seed(job.cargo.getFirst());
                    case RETURN -> job.crop != null && !job.cargo.isEmpty()
                            && job.cargo.stream().allMatch(i -> job.crop.seed(i) || job.crop.food(i))
                            && job.cargo.stream().filter(job.crop::seed).mapToInt(ItemStack::getCount).sum() == job.seeds
                            && job.cargo.stream().filter(job.crop::food).mapToInt(ItemStack::getCount).sum() == job.food;
                    case GROW, HARVEST, DONE -> job.crop != null && job.cargo.isEmpty();
                    case HELD -> true;
                };
                if (!valid || !t.contains("Market", Tag.TAG_BYTE) || !ids.add(p.order())
                        || job.phase != Phase.DONE && !plots.add(p.soil()) || book.jobs.put(p.farmer(), job) != null)
                    throw new IllegalArgumentException("invalid field order");
            }
        } catch (RuntimeException error) {
            book.quarantine(root, error);
        }
        return book;
    }
}
