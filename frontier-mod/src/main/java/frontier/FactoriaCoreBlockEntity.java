package frontier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import org.jetbrains.annotations.Nullable;

/** Контроллер павильона 3×3×3 и вложенного торгового поста I. */
public class FactoriaCoreBlockEntity extends BlockEntity {
    private static final List<Part> PARTS = createParts();
    private static final List<BlockPos> EMPTY_MIDDLE_CELLS = List.of(
            new BlockPos(1, 0, 0), new BlockPos(-1, 0, 0),
            new BlockPos(0, 0, 1), new BlockPos(0, 0, -1));
    private int ticks;
    private int marketTicks;
    private boolean deferred;
    private @Nullable TradePost.Result inspection;
    private @Nullable TradePost.Layout accepted;
    private List<String> palette = List.of();

    public @Nullable TradePost.Layout postLayout() { return accepted; }
    public List<String> postPalette() { return palette; }

    /** Server authority for progression decisions. Never trust a saved FORMED bit or plan alone. */
    public boolean isActivePost() {
        return owner != null && isFormed() && level instanceof ServerLevel server && !isRemoved()
                && server.getBlockEntity(worldPosition) == this && accepted != null
                && inspection != null && inspection.valid() && accepted.equals(layout())
                && TradePost.inspect(server,accepted).valid();
    }

    private TradePost.Layout layout() {
        return TradePost.Layout.fromBook(worldPosition,getBlockState().getValue(FactoriaCoreBlock.FACING));
    }

    Component inspectMessage() {
        refresh();
        if (deferred) return Component.translatable("frontier.post.pending");
        if (inspection != null) {
            if (owner == null && inspection.valid()) return Component.translatable("frontier.post.unowned");
            return inspection.message();
        }
        return Component.translatable(isFormed() ? "frontier.factoria.formed" : "frontier.factoria.unformed");
    }
    private @Nullable UUID owner;
    private @Nullable MarketZone marketZone;
    private List<ActiveNpc> activeNpcs = List.of();
    private long turnover;
    private final SaleHistory sales = new SaleHistory();
    private record OfferKey(UUID npc, int slot) {}
    private final Map<OfferKey, TradeAccounting.OfferReceipt> receipts = new HashMap<>();
    private long nextTraderAt;
    private long nextGuestAt;
    private long manualTraderReadyAt;

    public @Nullable UUID owner() { return owner; }
    public @Nullable MarketZone marketZone() { return marketZone; }
    public List<ActiveNpc> activeNpcs() { return activeNpcs; }
    public long turnover() { return turnover; }
    public Set<String> soldCategories() { return sales.categories(); }
    public long nextTraderAt() { return nextTraderAt; }
    public long nextGuestAt() { return nextGuestAt; }
    public long manualTraderReadyAt() { return manualTraderReadyAt; }

    /** Владелец назначается только при установке игроком, а не при первом обращении к старому ядру. */
    public void setOwnerOnPlacement(Player player) {
        requireServer();
        owner = player.getUUID();
        changed();
    }

    public boolean canManage(Player player) {
        return player.hasPermissions(2) || player.getUUID().equals(owner);
    }

    public boolean isFormed() {
        if (level == null || deferred || !level.hasChunkAt(worldPosition)) return false;
        if (level instanceof ServerLevel server && accepted != null
                && (inspection == null || !inspection.valid() || owner == null || !accepted.loaded(server))) return false;
        BlockState state = level.getBlockState(worldPosition);
        return state.is(Frontier.FACTORIA_CORE.get()) && state.getValue(FactoriaCoreBlock.FORMED);
    }

    /**
     * Меняет зону только у сформированного ядра, после проверки границ, пола и пересечений.
     * При любом отказе прежняя зона остаётся в силе целиком.
     */
    public void setMarketZone(@Nullable MarketZone zone) {
        requireServer();
        if (zone == null) {
            if (level instanceof ServerLevel serverLevel && VisitorLifecycle.hasManagedState(serverLevel, this)) {
                VisitorLifecycle.onMarketDisabled(serverLevel, this);
            }
            marketZone = null;
            if (level instanceof ServerLevel serverLevel) MarketZoneRegistry.get(serverLevel).release(worldPosition);
            changed();
            return;
        }
        if (level == null) throw new IllegalStateException("Ядро ещё не привязано к миру");
        if (!refresh()) throw new ZoneRejectedException(ZoneError.UNFORMED);
        validateZone(level, worldPosition, zone);
        if (level instanceof ServerLevel serverLevel) {
            LandFoundation.market(serverLevel,this,zone);
            MarketZoneRegistry.get(serverLevel).claim(worldPosition, zone);
        }
        marketZone = zone;
        changed();
    }

    static void validateZone(Level level, BlockPos core, MarketZone zone) {
        if (!zone.isNear(core)) throw new ZoneRejectedException(ZoneError.DISTANCE);
        WorldBorder border = level.getWorldBorder();
        BlockPos[] corners = {
                new BlockPos(zone.minX(), zone.y(), zone.minZ()),
                new BlockPos(zone.maxX(), zone.y(), zone.minZ()),
                new BlockPos(zone.minX(), zone.y(), zone.maxZ()),
                new BlockPos(zone.maxX(), zone.y(), zone.maxZ())};
        for (BlockPos corner : corners) {
            if (!level.isInWorldBounds(corner) || !border.isWithinBounds(corner)) {
                throw new ZoneRejectedException(ZoneError.OUT_OF_WORLD);
            }
        }
        // A 24-wide plaza can span three chunks along each axis, including an unloaded middle.
        if (!level.hasChunksAt(corners[0], corners[3])) throw new ZoneRejectedException(ZoneError.UNLOADED);
        for (BlockPos floorPos : BlockPos.betweenClosed(zone.minX(), zone.y(), zone.minZ(),
                zone.maxX(), zone.y(), zone.maxZ())) {
            BlockState floor = level.getBlockState(floorPos);
            if (!floor.isFaceSturdy(level, floorPos, Direction.UP) || !floor.getFluidState().isEmpty()) {
                throw new ZoneRejectedException(ZoneError.NOT_SOLID);
            }
        }
    }

    public void setActiveNpcs(List<ActiveNpc> npcs) {
        requireServer();
        if (npcs.size() > MarketRules.MAX_ACTIVE_NPCS
                || npcs.stream().map(ActiveNpc::uuid).distinct().count() != npcs.size()) {
            throw new IllegalArgumentException("Допустимы не более 6 разных NPC");
        }
        activeNpcs = List.copyOf(npcs);
        receipts.keySet().removeIf(key -> activeNpcs.stream().noneMatch(npc -> npc.uuid().equals(key.npc())));
        changed();
    }

    public void setTurnover(long value) {
        requireServer();
        if (value < 0) throw new IllegalArgumentException("Оборот не может быть отрицательным");
        turnover = value;
        changed();
    }

    /** Учитывает одну подтверждённую сделку; насыщается на Long.MAX_VALUE без переполнения. */
    boolean recordCompletedDeal(UUID npc, int slot, UUID action, int uses, List<MerchantOffer> offers) {
        requireServer();
        var visitor = activeNpcs.stream().filter(v -> v.uuid().equals(npc)).findFirst().orElse(null);
        if (slot < 0 || slot >= TradeAccounting.MAX_OFFERS || visitor == null) return false;
        OfferKey key = new OfferKey(npc, slot);
        if (!TradeAccounting.acceptsUse(receipts.get(key), action, uses)) return false;
        receipts.put(key, new TradeAccounting.OfferReceipt(action, uses));
        turnover = MarketRules.nextCompletedDeals(turnover);
        sales.completed(npc, visitor.role(), slot, action, uses, offers);
        changed();
        return true;
    }

    public void setSchedule(long traderAt, long guestAt) {
        requireServer();
        if (traderAt < 0 || guestAt < 0) throw new IllegalArgumentException("Срок не может быть отрицательным");
        nextTraderAt = traderAt;
        nextGuestAt = guestAt;
        changed();
    }

    public void setManualTraderReadyAt(long value) {
        requireServer();
        if (value < 0) throw new IllegalArgumentException("Срок не может быть отрицательным");
        manualTraderReadyAt = value;
        changed();
    }

    void clearActiveNpcsNoSync() {
        activeNpcs = List.of();
        receipts.clear();
    }

    void markChanged() {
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
        if (accepted != null) {
            tag.putInt("PostRevision",TradePost.REVISION);
            tag.putLong("PostAnchor",accepted.anchor().asLong());
            tag.putString("PostFront",accepted.front().getName());
            ListTag blocks = new ListTag();
            for (String id : palette) blocks.add(net.minecraft.nbt.StringTag.valueOf(id));
            tag.put("PostPalette",blocks);
        }
        if (owner != null) tag.putUUID("Owner", owner);
        if (marketZone != null) tag.put("MarketZone", marketZone.save());
        ListTag npcs = new ListTag();
        for (ActiveNpc npc : activeNpcs) npcs.add(npc.save());
        tag.put("ActiveNpcs", npcs);
        tag.putLong("Turnover", turnover);
        sales.save(tag, worldPosition.asLong(), owner);
        ListTag observed = new ListTag();
        receipts.forEach((key, receipt) -> {
            CompoundTag row = new CompoundTag();
            row.putUUID("Npc", key.npc()); row.putInt("Slot", key.slot());
            row.putUUID("Action", receipt.action()); row.putInt("Uses", receipt.uses());
            observed.add(row);
        });
        tag.put("TradeReceipts", observed);
        tag.putLong("NextTraderAt", nextTraderAt);
        tag.putLong("NextGuestAt", nextGuestAt);
        tag.putLong("ManualTraderReadyAt", manualTraderReadyAt);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        accepted = null;
        inspection = null;
        palette = List.of();
        if (tag.getInt("PostRevision")==TradePost.REVISION && tag.contains("PostAnchor",Tag.TAG_LONG)) {
            var post=layout();
            var blocks=tag.getList("PostPalette",Tag.TAG_STRING);
            if (post.anchor().asLong()==tag.getLong("PostAnchor") && post.front().getName().equals(tag.getString("PostFront"))
                    && blocks.size()==170) {
                accepted=post;
                palette=blocks.stream().map(Tag::getAsString).toList();
            }
        }
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        marketZone = null;
        if (tag.contains("MarketZone", Tag.TAG_COMPOUND)) {
            try {
                MarketZone zone = MarketZone.load(tag.getCompound("MarketZone"));
                boolean inWorld = level == null
                        || (level.isInWorldBounds(new BlockPos(zone.minX(), zone.y(), zone.minZ()))
                        && level.isInWorldBounds(new BlockPos(zone.maxX(), zone.y(), zone.maxZ())));
                if (zone.isNear(worldPosition) && inWorld) marketZone = zone;
            } catch (IllegalArgumentException ignored) {
                // Испорченная площадь не мешает загрузке самого ядра.
            }
        }
        List<ActiveNpc> loadedNpcs = new ArrayList<>();
        ListTag npcs = tag.getList("ActiveNpcs", Tag.TAG_COMPOUND);
        for (int i = 0; i < npcs.size() && loadedNpcs.size() < MarketRules.MAX_ACTIVE_NPCS; i++) {
            try {
                ActiveNpc npc = ActiveNpc.load(npcs.getCompound(i));
                if (loadedNpcs.stream().noneMatch(previous -> previous.uuid().equals(npc.uuid()))) loadedNpcs.add(npc);
            } catch (IllegalArgumentException ignored) {
                // Некорректную запись пропускаем, сохраняя остальные UUID.
            }
        }
        activeNpcs = List.copyOf(loadedNpcs);
        turnover = Math.max(0, tag.getLong("Turnover"));
        sales.load(tag, worldPosition.asLong(), owner);
        receipts.clear();
        ListTag observed = tag.getList("TradeReceipts", Tag.TAG_COMPOUND);
        for (int i = 0; i < observed.size() && i < MarketRules.MAX_ACTIVE_NPCS * TradeAccounting.MAX_OFFERS; i++) {
            CompoundTag row = observed.getCompound(i);
            int slot = row.getInt("Slot"), uses = row.getInt("Uses");
            if (!row.hasUUID("Npc") || !row.hasUUID("Action") || !row.contains("Slot", Tag.TAG_INT)
                    || !row.contains("Uses", Tag.TAG_INT) || slot < 0 || slot >= TradeAccounting.MAX_OFFERS || uses <= 0) continue;
            UUID npc = row.getUUID("Npc");
            if (activeNpcs.stream().anyMatch(v -> v.uuid().equals(npc)))
                receipts.putIfAbsent(new OfferKey(npc, slot), new TradeAccounting.OfferReceipt(row.getUUID("Action"), uses));
        }
        nextTraderAt = Math.max(0, tag.getLong("NextTraderAt"));
        nextGuestAt = Math.max(0, tag.getLong("NextGuestAt"));
        manualTraderReadyAt = Math.max(0, tag.getLong("ManualTraderReadyAt"));
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel) {
            if (accepted!=null) ticks=39;
            VisitorLifecycle.onCoreLoaded(serverLevel, worldPosition);
            if (marketZone != null) {
                try {
                    MarketZoneRegistry.get(serverLevel).claim(worldPosition, marketZone);
                } catch (ZoneRejectedException rejected) {
                    marketZone = null;
                    changed();
                }
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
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
        if (!(level instanceof ServerLevel server) || isRemoved() || !server.hasChunkAt(worldPosition)
                || server.getBlockEntity(worldPosition)!=this) return false;
        ticks=0;
        boolean wasFormed=getBlockState().getValue(FactoriaCoreBlock.FORMED);
        boolean pavilion=server.getBlockState(worldPosition.below()).is(Frontier.FACTORIA_FRAME.get());
        inspection=null;
        boolean formed;
        if (pavilion) {
            deferred=!server.hasChunkAt(worldPosition.offset(-1,0,-1)) || !server.hasChunkAt(worldPosition.offset(-1,0,1))
                    || !server.hasChunkAt(worldPosition.offset(1,0,-1)) || !server.hasChunkAt(worldPosition.offset(1,0,1));
            if (deferred) return false;
            formed=matches(server,worldPosition);
            applyFormed(server,worldPosition,formed);
            if (formed && accepted!=null) {
                accepted=null;
                palette=List.of();
                changed();
            }
        } else {
            inspection=TradePost.inspect(server,layout());
            deferred=inspection.pending();
            if (deferred) return false;
            formed=owner!=null && inspection.valid();
            if (formed) Territory.get(server).completePost(owner,inspection.layout());
            if (formed && (!inspection.layout().equals(accepted) || !inspection.palette().equals(palette))) {
                accepted=inspection.layout();
                palette=inspection.palette();
                changed();
            }
            if (!formed && accepted==null && wasFormed) applyFormed(server,worldPosition,false);
            else if (wasFormed!=formed) server.setBlock(worldPosition,
                    getBlockState().setValue(FactoriaCoreBlock.FORMED,formed),Block.UPDATE_CLIENTS);
        }
        if (formed && !wasFormed) {
            notifyOwnerFormed();
        } else if (!formed) {
            if (level instanceof ServerLevel serverLevel && VisitorLifecycle.hasManagedState(serverLevel, this)) {
                VisitorLifecycle.onMarketDisabled(serverLevel, this);
            } else if (!activeNpcs.isEmpty()) {
                activeNpcs = List.of();
                changed();
            }
        }
        return formed;
    }

    private void notifyOwnerFormed() {
        if (owner == null || !(level instanceof ServerLevel serverLevel)) return;
        ServerPlayer player = serverLevel.getServer().getPlayerList().getPlayer(owner);
        if (player == null) return;
        player.displayClientMessage(Component.translatable("frontier.factoria.formed"), true);
        player.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 1.0F, 1.0F);
    }

    /** Снятие ядра освобождает его зону в реестре и сбрасывает активные записи посетителей. */
    void onCoreRemoved() {
        if (level instanceof ServerLevel serverLevel) {
            if (VisitorLifecycle.hasManagedState(serverLevel, this)) {
                VisitorLifecycle.onMarketDisabled(serverLevel, this);
            }
            MarketZoneRegistry.get(serverLevel).release(worldPosition);
            PlannerService.clearCoreSessions(serverLevel.dimension(), worldPosition);
        }
        marketZone = null;
        activeNpcs = List.of();
    }

    /** Coalesce bursts while the cannon or neighbours update the same building. */
    void neighborUpdate() {
        if (level!=null && level.getBlockState(worldPosition.below()).is(Frontier.FACTORIA_FRAME.get())) refresh();
        else ticks=Math.max(ticks,35);
    }

    public static void tick(Level level, BlockPos pos, FactoriaCoreBlockEntity core) {
        if (level.isClientSide) return;
        if (++core.ticks >= 40) {
            core.ticks = 0;
            core.refresh();
        }
        if (++core.marketTicks >= VisitorRules.TICK_INTERVAL) {
            core.marketTicks = 0;
            if (level instanceof ServerLevel serverLevel && !core.deferred
                    && (core.accepted==null || core.accepted.loaded(serverLevel))) VisitorLifecycle.tick(serverLevel, core);
        }
    }

    /** Возвращает результат проверки схемы; заодно применяет его к контроллеру и всем существующим частям. */
    static boolean applyFormed(Level level, BlockPos core, boolean formed) {
        for (Part part : PARTS) {
            setFormed(level, core.offset(part.x, part.y, part.z), part, formed);
        }
        return formed;
    }

    private static boolean matches(Level level, BlockPos core) {
        for (Part part : PARTS) {
            if (!level.getBlockState(core.offset(part.x, part.y, part.z)).is(part.block)) return false;
        }
        for (BlockPos empty : EMPTY_MIDDLE_CELLS) {
            if (!level.getBlockState(core.offset(empty)).isAir()) return false;
        }
        return true;
    }

    private static void setFormed(Level level, BlockPos pos, Part part, boolean formed) {
        if (!level.hasChunkAt(pos)) return;
        BlockState state = level.getBlockState(pos);
        if (!state.is(part.block) || !state.hasProperty(FormedBlock.FORMED)) return;
        BlockState next = state.setValue(FormedBlock.FORMED, formed);
        // Old saves already have formed=true. Fill in their missing sections on the next refresh.
        if (part.block instanceof FormedBlock piece) next = piece.section(next, part.x, part.y, part.z);
        if (part.block instanceof FormedBlock.Roof) {
            next = FormedBlock.Roof.snowCover(next, level.getBlockState(pos.above()));
        }
        if (next == state) return;
        // Сами части не запускают повторную цепочку соседских проверок: контроллер уже пересчитывает всю схему.
        level.setBlock(pos, next, Block.UPDATE_CLIENTS);
    }

    private static List<Part> createParts() {
        List<Part> parts = new ArrayList<>(MarketRules.STRUCTURE_PARTS);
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
