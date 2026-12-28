package frontier;

import frontier.FieldAccess.Plot;
import frontier.FieldLedger.Job;
import frontier.FieldLedger.Phase;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

/** F5 confirms one real seed per bit. Only that planting can enter the one-cycle hand harvest. */
final class SownStrip {
    static final int MAX_BEDS = 36;
    private static final String MARK = "FrontierDrillOrder";

    private SownStrip() {}

    static void mark(ServerLevel level, SowingLane lane, long additions) {
        while (additions != 0) {
            int i = Long.numberOfTrailingZeros(additions);
            var plant = level.getBlockEntity(lane.soil(i % 3 - 1, i / 3).above());
            if (plant == null || plant.getPersistentData().contains(MARK))
                throw new IllegalStateException("Нет новой посадки для передачи");
            plant.getPersistentData().putUUID(MARK, lane.order());
            plant.setChanged();
            additions &= additions - 1;
        }
    }

    static boolean matches(Plot p, CompoundTag data) {
        return data.hasUUID(MARK) && data.getUUID(MARK).equals(p.order());
    }

    static boolean matches(ServerLevel level, Plot p) {
        var plant = level.getBlockEntity(p.plant());
        return plant != null && matches(p, plant.getPersistentData());
    }

    static List<BlockPos> soils(SowingLane lane) {
        var result = new ArrayList<BlockPos>(lane.total());
        for (int row = 0; row < lane.length(); row++)
            for (int x = -1; x <= 1; x++) result.add(lane.soil(x, row));
        return List.copyOf(result);
    }

    static void validate(List<Job> beds, int cycles) {
        if (cycles != 1 || beds.size() < 6 || beds.size() > MAX_BEDS || beds.size() % 3 != 0)
            throw new IllegalArgumentException("Для сеялки допустим один сбор с 2–12 рядов по три грядки");
        var origin = beds.getFirst().plot.soil();
        int dz = Integer.compare(beds.get(3).plot.soil().getZ(), origin.getZ());
        for (int i = 0; i < beds.size(); i++) {
            var j = beds.get(i);
            if (dz == 0 || !origin.offset(i % 3, 0, dz * (i / 3)).equals(j.plot.soil())
                    || j.crop != FieldCrop.CABBAGE || j.seeds < 0 || j.food < 0
                    || j.phase == Phase.SKIPPED && (j.seeds != 0 || j.food != 0)
                    || j.phase == Phase.SCOUT || j.phase == Phase.FETCH
                    || j.phase == Phase.PLANT || j.phase == Phase.RESTOCK)
                throw new IllegalArgumentException("Повреждён участок сеялки");
        }
    }

    static Job inspect(ServerLevel level, Plot p) throws ReflectiveOperationException {
        var job = new Job(p);
        job.crop = FieldCrop.CABBAGE;
        if (level.isEmptyBlock(p.plant())) {
            job.phase = Phase.SKIPPED;
            job.status = "CROP_MISSING";
            return job;
        }
        var stage = job.crop.stage(level, p.plant());
        var weather = FieldCrop.measure(level, p.soil());
        if (stage == null || weather == null || !matches(level, p) || !job.samePlant(level))
            throw new IllegalArgumentException("Посадка не подтверждена сеялкой на " + p.soil().toShortString());
        job.hydration = weather.hydration();
        job.temperature = weather.temperature();
        job.age = stage.age();
        job.phase = Phase.GROW;
        job.status = "GROWING";
        return job;
    }
}
