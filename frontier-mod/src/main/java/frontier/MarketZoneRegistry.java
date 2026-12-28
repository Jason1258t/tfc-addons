package frontier;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/** Персистентный реестр рыночных площадей измерения: не даёт разным ядрам занять пересекающиеся зоны. */
public class MarketZoneRegistry extends SavedData {
    private static final String DATA_NAME = "frontier_market_zones";
    private static final SavedData.Factory<MarketZoneRegistry> FACTORY =
            new SavedData.Factory<>(MarketZoneRegistry::new, MarketZoneRegistry::load);

    private final Map<Long, MarketZone> zones = new LinkedHashMap<>();

    public static MarketZoneRegistry get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public @Nullable MarketZone zoneAt(BlockPos core) {
        return zones.get(core.asLong());
    }

    boolean protectedAt(BlockPos p) {
        for (var z:zones.values()) if (p.getY()>=z.y() && p.getY()<=z.y()+2
                && p.getX()>=z.minX() && p.getX()<=z.maxX() && p.getZ()>=z.minZ() && p.getZ()<=z.maxZ()) return true;
        return false;
    }

    /** Атомарно занимает зону за ядром: при пересечении с чужой зоной ничего не меняется. */
    public void claim(BlockPos core, MarketZone zone) {
        if (!zone.isNear(core)) throw new ZoneRejectedException(ZoneError.DISTANCE);
        long key = core.asLong();
        for (Map.Entry<Long, MarketZone> entry : zones.entrySet()) {
            if (entry.getKey() != key && entry.getValue().intersects(zone)) {
                throw new ZoneRejectedException(ZoneError.OVERLAP);
            }
        }
        zones.put(key, zone);
        setDirty();
    }

    public boolean release(BlockPos core) {
        boolean removed = zones.remove(core.asLong()) != null;
        if (removed) setDirty();
        return removed;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Map.Entry<Long, MarketZone> entry : zones.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.putLong("Core", entry.getKey());
            item.put("Zone", entry.getValue().save());
            list.add(item);
        }
        tag.put("Zones", list);
        return tag;
    }

    public static MarketZoneRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        MarketZoneRegistry registry = new MarketZoneRegistry();
        ListTag list = tag.getList("Zones", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.contains("Core", Tag.TAG_LONG) || !item.contains("Zone", Tag.TAG_COMPOUND)) continue;
            try {
                BlockPos core = BlockPos.of(item.getLong("Core"));
                MarketZone zone = MarketZone.load(item.getCompound("Zone"));
                if (!zone.isNear(core)) continue;
                boolean overlaps = registry.zones.values().stream().anyMatch(existing -> existing.intersects(zone));
                if (!overlaps) registry.zones.putIfAbsent(core.asLong(), zone);
            } catch (IllegalArgumentException ignored) {
                // Повреждённую запись реестра пропускаем, не ломая загрузку мира.
            }
        }
        return registry;
    }
}
