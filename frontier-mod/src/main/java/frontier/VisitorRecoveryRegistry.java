package frontier;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/** Журнал намерения до внешнего spawn; переживает выгрузку ядра и повторное завершение. */
public final class VisitorRecoveryRegistry extends SavedData {
    private static final String DATA_NAME = "frontier_visitor_recovery";
    private static final int LIMIT = 4096;
    private static final SavedData.Factory<VisitorRecoveryRegistry> FACTORY =
            new SavedData.Factory<>(VisitorRecoveryRegistry::new, VisitorRecoveryRegistry::load);
    private final Map<UUID, Intent> intents = new LinkedHashMap<>();
    private int cursor;

    public record Intent(VisitorIdentity id, @Nullable BlockPos stall, boolean retiring) {
        public Intent {
            if (id == null) throw new IllegalArgumentException("Нет идентификатора визита");
            if (stall != null) stall = stall.immutable();
        }
    }

    public static VisitorRecoveryRegistry get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }
    public @Nullable Intent get(UUID npc) { return intents.get(npc); }

    public void begin(VisitorIdentity id, @Nullable BlockPos stall) {
        if (stall != null && !withinMarketReach(id.core(), stall)) throw new IllegalArgumentException("Лавка вне допустимой области");
        if (intents.size() >= LIMIT || intents.containsKey(id.npc())) throw new IllegalArgumentException("Визит занят или журнал заполнен");
        intents.put(id.npc(), new Intent(id, stall, false));
        setDirty();
    }

    public boolean markRetiring(VisitorIdentity id) {
        Intent existing = intents.get(id.npc());
        if (existing == null || !existing.id().equals(id)) return false;
        if (!existing.retiring()) {
            intents.put(id.npc(), new Intent(id, existing.stall(), true));
            setDirty();
        }
        return true;
    }

    public boolean release(VisitorIdentity id) {
        Intent existing = intents.get(id.npc());
        if (existing == null || !existing.id().equals(id)) return false;
        intents.remove(id.npc());
        setDirty();
        return true;
    }

    public @Nullable Intent next() {
        if (intents.isEmpty()) return null;
        List<Intent> snapshot = new ArrayList<>(intents.values());
        if (cursor >= snapshot.size()) cursor = 0;
        return snapshot.get(cursor++);
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag entries = new ListTag();
        for (Intent intent : intents.values()) {
            CompoundTag row = new CompoundTag();
            VisitorIdentity id = intent.id();
            row.putUUID("Npc", id.npc());
            row.putUUID("Owner", id.owner());
            row.putString("Dimension", id.dimension());
            row.putLong("Core", id.core().asLong());
            if (intent.stall() != null) row.putLong("Stall", intent.stall().asLong());
            row.putBoolean("Retiring", intent.retiring());
            entries.add(row);
        }
        tag.put("Intents", entries);
        return tag;
    }

    public static VisitorRecoveryRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        VisitorRecoveryRegistry result = new VisitorRecoveryRegistry();
        ListTag list = tag.getList("Intents", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && result.intents.size() < LIMIT; i++) {
            CompoundTag row = list.getCompound(i);
            try {
                if (!row.hasUUID("Npc") || !row.hasUUID("Owner") || !row.contains("Core", Tag.TAG_LONG)) continue;
                VisitorIdentity id = new VisitorIdentity(row.getUUID("Npc"), row.getUUID("Owner"),
                        row.getString("Dimension"), BlockPos.of(row.getLong("Core")));
                BlockPos stall = row.contains("Stall", Tag.TAG_LONG) ? BlockPos.of(row.getLong("Stall")) : null;
                if (stall != null && !withinMarketReach(id.core(), stall)) continue;
                result.intents.putIfAbsent(id.npc(), new Intent(id, stall, row.getBoolean("Retiring")));
            } catch (IllegalArgumentException ignored) { }
        }
        return result;
    }

    static boolean withinMarketReach(BlockPos core, BlockPos stall) {
        return Math.abs((long) core.getX() - stall.getX()) <= 24
                && Math.abs((long) core.getZ() - stall.getZ()) <= 24
                && Math.abs((long) core.getY() - stall.getY()) <= 25;
    }
}
