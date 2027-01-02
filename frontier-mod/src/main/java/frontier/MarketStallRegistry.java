package frontier;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/** Персистентный реестр системных лавок измерения: привязка ядра, владельца, UUID NPC и позиции. */
public class MarketStallRegistry extends SavedData {
    private static final String DATA_NAME = "frontier_market_stalls";
    private static final int MAX_CLAIMS = 4096;
    private static final SavedData.Factory<MarketStallRegistry> FACTORY =
            new SavedData.Factory<>(MarketStallRegistry::new, MarketStallRegistry::load);

    private final Map<Long, StallClaim> byStall = new LinkedHashMap<>();
    private final Map<UUID, StallClaim> byNpc = new LinkedHashMap<>();

    public static MarketStallRegistry get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public record StallClaim(BlockPos corePos, UUID owner, UUID npc, BlockPos stallPos, String dimension) {
        public StallClaim {
            Objects.requireNonNull(corePos, "corePos");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(npc, "npc");
            Objects.requireNonNull(stallPos, "stallPos");
            if (dimension == null || dimension.isEmpty() || dimension.length() > 128 || ResourceLocation.tryParse(dimension) == null) {
                throw new IllegalArgumentException("Некорректное измерение лавки");
            }
            if (!VisitorRecoveryRegistry.withinMarketReach(corePos, stallPos)) {
                throw new IllegalArgumentException("Лавка вне допустимой области ядра");
            }
            corePos = corePos.immutable();
            stallPos = stallPos.immutable();
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("Core", corePos.asLong());
            tag.putUUID("Owner", owner);
            tag.putUUID("Npc", npc);
            tag.putLong("Stall", stallPos.asLong());
            tag.putString("Dimension", dimension);
            return tag;
        }

        private static StallClaim load(CompoundTag tag) {
            if (!tag.contains("Core", Tag.TAG_LONG) || !tag.hasUUID("Owner") || !tag.hasUUID("Npc")
                    || !tag.contains("Stall", Tag.TAG_LONG) || !tag.contains("Dimension", Tag.TAG_STRING)) {
                throw new IllegalArgumentException("Неполная запись лавки");
            }
            return new StallClaim(BlockPos.of(tag.getLong("Core")), tag.getUUID("Owner"), tag.getUUID("Npc"),
                    BlockPos.of(tag.getLong("Stall")), tag.getString("Dimension"));
        }
    }

    public List<StallClaim> claims() {
        return List.copyOf(byStall.values());
    }

    public @Nullable StallClaim claimAt(BlockPos stallPos) {
        return byStall.get(stallPos.asLong());
    }

    public @Nullable StallClaim claimForNpc(UUID npc) {
        return byNpc.get(npc);
    }

    public List<StallClaim> claimsForCore(BlockPos corePos) {
        List<StallClaim> result = new ArrayList<>();
        long coreKey = corePos.asLong();
        for (StallClaim claim : byStall.values()) {
            if (claim.corePos().asLong() == coreKey) result.add(claim);
        }
        return List.copyOf(result);
    }

    /** Атомарно занимает лавку и UUID NPC; при любом конфликте реестр не меняется. */
    public void claim(BlockPos corePos, UUID owner, UUID npc, BlockPos stallPos, String dimension) {
        StallClaim claim = new StallClaim(corePos, owner, npc, stallPos, dimension);
        if (byStall.size() >= MAX_CLAIMS || byStall.containsKey(claim.stallPos().asLong()) || byNpc.containsKey(claim.npc())) {
            throw new IllegalArgumentException("Лавка или NPC уже заняты");
        }
        put(claim);
        setDirty();
    }

    public boolean releaseExact(StallClaim claim) {
        if (claim == null) return false;
        StallClaim stored = byStall.get(claim.stallPos().asLong());
        if (stored == null || !stored.equals(claim)) return false;
        byStall.remove(claim.stallPos().asLong());
        byNpc.remove(claim.npc());
        setDirty();
        return true;
    }

    public @Nullable StallClaim releaseNpc(UUID npc) {
        StallClaim claim = byNpc.remove(npc);
        if (claim == null) return null;
        byStall.remove(claim.stallPos().asLong());
        setDirty();
        return claim;
    }

    public @Nullable StallClaim releaseStall(BlockPos stallPos) {
        StallClaim claim = byStall.remove(stallPos.asLong());
        if (claim == null) return null;
        byNpc.remove(claim.npc());
        setDirty();
        return claim;
    }

    public List<StallClaim> releaseCore(BlockPos corePos) {
        List<StallClaim> removed = new ArrayList<>();
        long coreKey = corePos.asLong();
        for (StallClaim claim : List.copyOf(byStall.values())) {
            if (claim.corePos().asLong() != coreKey) continue;
            byStall.remove(claim.stallPos().asLong());
            byNpc.remove(claim.npc());
            removed.add(claim);
        }
        if (!removed.isEmpty()) setDirty();
        return List.copyOf(removed);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (StallClaim claim : byStall.values()) list.add(claim.save());
        tag.put("Claims", list);
        return tag;
    }

    public static MarketStallRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        MarketStallRegistry registry = new MarketStallRegistry();
        ListTag list = tag.getList("Claims", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && registry.byStall.size() < MAX_CLAIMS; i++) {
            try {
                StallClaim claim = StallClaim.load(list.getCompound(i));
                if (registry.byStall.containsKey(claim.stallPos().asLong()) || registry.byNpc.containsKey(claim.npc())) {
                    continue;
                }
                registry.put(claim);
            } catch (IllegalArgumentException ignored) {
                // Повреждённую запись реестра пропускаем, не ломая загрузку мира.
            }
        }
        return registry;
    }

    private void put(StallClaim claim) {
        byStall.put(claim.stallPos().asLong(), claim);
        byNpc.put(claim.npc(), claim);
    }
}
