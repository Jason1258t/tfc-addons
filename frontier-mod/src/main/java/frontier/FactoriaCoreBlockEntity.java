package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** Проверка неподвижной схемы 3×3×3 и синхронное переключение визуального состояния всех частей. */
public class FactoriaCoreBlockEntity extends BlockEntity {
    private static final List<Part> PARTS = createParts();
    private int ticks;
    private @Nullable UUID owner;
    private @Nullable MarketZone marketZone;
    private List<ActiveNpc> activeNpcs = List.of();
    private long turnover;
    private long nextTraderAt;
    private long nextGuestAt;

    public @Nullable UUID owner() { return owner; }
    public @Nullable MarketZone marketZone() { return marketZone; }
    public List<ActiveNpc> activeNpcs() { return activeNpcs; }
    public long turnover() { return turnover; }
    public long nextTraderAt() { return nextTraderAt; }
    public long nextGuestAt() { return nextGuestAt; }

    /** Владелец назначается только при установке игроком, а не при первом обращении к старому ядру. */
    public void setOwnerOnPlacement(Player player) {
        requireServer();
        owner = player.getUUID();
        changed();
    }

    public boolean canManage(Player player) {
        return player.hasPermissions(2) || player.getUUID().equals(owner);
    }

    /** Проверяет сами данные; проверки соседних рынков и действий игрока выполняет планировщик. */
    public void setMarketZone(@Nullable MarketZone zone) {
        requireServer();
        if (zone != null && !zone.isNear(worldPosition)) throw new IllegalArgumentException("Площадь слишком далеко от ядра");
        if (zone != null && level != null && level.isOutsideBuildHeight(zone.y())) {
            throw new IllegalArgumentException("Площадь вне высоты мира");
        }
        marketZone = zone;
        changed();
    }

    public void setActiveNpcs(List<ActiveNpc> npcs) {
        requireServer();
        if (npcs.size() > 6 || npcs.stream().map(ActiveNpc::uuid).distinct().count() != npcs.size()) {
            throw new IllegalArgumentException("Допустимы не более 6 разных NPC");
        }
        activeNpcs = List.copyOf(npcs);
        changed();
    }

    public void setTurnover(long value) {
        requireServer();
        if (value < 0) throw new IllegalArgumentException("Оборот не может быть отрицательным");
        turnover = value;
        changed();
    }

    public void setSchedule(long traderAt, long guestAt) {
        requireServer();
        if (traderAt < 0 || guestAt < 0) throw new IllegalArgumentException("Срок не может быть отрицательным");
        nextTraderAt = traderAt;
        nextGuestAt = guestAt;
        changed();
    }

    private void requireServer() {
        if (level != null && level.isClientSide) throw new IllegalStateException("Данные ядра меняет только сервер");
    }

    private void changed() {
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (owner != null) tag.putUUID("Owner", owner);
        if (marketZone != null) tag.put("MarketZone", marketZone.save());
        ListTag npcs = new ListTag();
        for (ActiveNpc npc : activeNpcs) npcs.add(npc.save());
        tag.put("ActiveNpcs", npcs);
        tag.putLong("Turnover", turnover);
        tag.putLong("NextTraderAt", nextTraderAt);
        tag.putLong("NextGuestAt", nextGuestAt);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        marketZone = null;
        if (tag.contains("MarketZone", Tag.TAG_COMPOUND)) {
            try {
                MarketZone zone = MarketZone.load(tag.getCompound("MarketZone"));
                if (zone.isNear(worldPosition)) marketZone = zone;
            } catch (IllegalArgumentException ignored) {
                // Испорченная площадь не мешает загрузке самого ядра.
            }
        }
        List<ActiveNpc> loadedNpcs = new ArrayList<>();
        ListTag npcs = tag.getList("ActiveNpcs", Tag.TAG_COMPOUND);
        for (int i = 0; i < npcs.size() && loadedNpcs.size() < 6; i++) {
            try {
                ActiveNpc npc = ActiveNpc.load(npcs.getCompound(i));
                if (loadedNpcs.stream().noneMatch(previous -> previous.uuid().equals(npc.uuid()))) loadedNpcs.add(npc);
            } catch (IllegalArgumentException ignored) {
                // Некорректную запись пропускаем, сохраняя остальные UUID.
            }
        }
        activeNpcs = List.copyOf(loadedNpcs);
        turnover = Math.max(0, tag.getLong("Turnover"));
        nextTraderAt = Math.max(0, tag.getLong("NextTraderAt"));
        nextGuestAt = Math.max(0, tag.getLong("NextGuestAt"));
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /** Прямоугольник включает обе крайние клетки пола. */
    public record MarketZone(int minX, int y, int minZ, int maxX, int maxZ) {
        public MarketZone {
            long width = (long) maxX - minX + 1;
            long depth = (long) maxZ - minZ + 1;
            if (width < 4 || width > 24 || depth < 4 || depth > 24) {
                throw new IllegalArgumentException("Стороны площади должны быть от 4 до 24 блоков");
            }
        }

        private boolean isNear(BlockPos core) {
            for (int x : new int[] {minX, maxX}) {
                for (int z : new int[] {minZ, maxZ}) {
                    long dx = (long) x - core.getX();
                    long dz = (long) z - core.getZ();
                    if (Math.abs(dx) > 24 || Math.abs(dz) > 24 || dx * dx + dz * dz > 24 * 24) return false;
                }
            }
            return Math.abs((long) y - core.getY()) <= 24;
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("MinX", minX);
            tag.putInt("Y", y);
            tag.putInt("MinZ", minZ);
            tag.putInt("MaxX", maxX);
            tag.putInt("MaxZ", maxZ);
            return tag;
        }

        private static MarketZone load(CompoundTag tag) {
            for (String key : new String[] {"MinX", "Y", "MinZ", "MaxX", "MaxZ"}) {
                if (!tag.contains(key, Tag.TAG_INT)) throw new IllegalArgumentException("Неполная площадь");
            }
            return new MarketZone(tag.getInt("MinX"), tag.getInt("Y"), tag.getInt("MinZ"), tag.getInt("MaxX"), tag.getInt("MaxZ"));
        }
    }

    public record ActiveNpc(UUID uuid, String role, long since, long leaveAt, @Nullable BlockPos stallPos) {
        public ActiveNpc {
            if (uuid == null || role == null || role.length() > 64 || !role.matches("[a-z0-9_:/.-]+")
                    || since < 0 || leaveAt < since) throw new IllegalArgumentException("Некорректные данные NPC");
            if (stallPos != null) stallPos = stallPos.immutable();
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("UUID", uuid);
            tag.putString("Role", role);
            tag.putLong("Since", since);
            tag.putLong("LeaveAt", leaveAt);
            if (stallPos != null) tag.putLong("StallPos", stallPos.asLong());
            return tag;
        }

        private static ActiveNpc load(CompoundTag tag) {
            if (!tag.hasUUID("UUID") || !tag.contains("Since", Tag.TAG_LONG) || !tag.contains("LeaveAt", Tag.TAG_LONG)) {
                throw new IllegalArgumentException("Неполная запись NPC");
            }
            return new ActiveNpc(tag.getUUID("UUID"), tag.getString("Role"), tag.getLong("Since"), tag.getLong("LeaveAt"),
                    tag.contains("StallPos", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("StallPos")) : null);
        }
    }

    public FactoriaCoreBlockEntity(BlockPos pos, BlockState state) {
        super(Frontier.FACTORIA_CORE_BE.get(), pos, state);
    }

    public boolean refresh() {
        if (level == null || level.isClientSide) return false;
        return applyFormed(level, worldPosition, matches(level, worldPosition));
    }

    public static void tick(Level level, BlockPos pos, FactoriaCoreBlockEntity core) {
        if (level.isClientSide || ++core.ticks < 40) return;
        core.ticks = 0;
        core.refresh();
    }

    /** Возвращает результат проверки схемы; заодно применяет его к контроллеру и всем существующим частям. */
    static boolean applyFormed(Level level, BlockPos core, boolean formed) {
        for (Part part : PARTS) setFormed(level, core.offset(part.x, part.y, part.z), formed);
        return formed;
    }

    private static boolean matches(Level level, BlockPos core) {
        for (Part part : PARTS) {
            if (!level.getBlockState(core.offset(part.x, part.y, part.z)).is(part.block)) return false;
        }
        return true;
    }

    private static void setFormed(Level level, BlockPos pos, boolean formed) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof FormedBlock) && !(state.getBlock() instanceof FactoriaCoreBlock)) return;
        if (state.getValue(FormedBlock.FORMED) == formed) return;
        // Сами части не запускают повторную цепочку соседских проверок: контроллер уже пересчитывает всю схему.
        level.setBlock(pos, state.setValue(FormedBlock.FORMED, formed), Block.UPDATE_CLIENTS);
    }

    private static List<Part> createParts() {
        List<Part> parts = new ArrayList<>(23);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                parts.add(new Part(x, -1, z, Frontier.FACTORIA_FRAME.get()));
                parts.add(new Part(x, 1, z, Frontier.FACTORIA_ROOF.get()));
            }
        }
        for (int x : new int[] {-1, 1}) {
            for (int z : new int[] {-1, 1}) parts.add(new Part(x, 0, z, Frontier.FACTORIA_FRAME.get()));
        }
        parts.add(new Part(0, 0, 0, Frontier.FACTORIA_CORE.get()));
        return List.copyOf(parts);
    }

    private record Part(int x, int y, int z, Block block) {}
}
