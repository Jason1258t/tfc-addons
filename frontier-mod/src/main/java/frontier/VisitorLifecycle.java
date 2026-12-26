package frontier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Серверный жизненный цикл посетителей рынка: расписание, системная лавка, лимиты,
 * восстановление после рестарта, безопасный уход и очистка без дублей.
 */
public final class VisitorLifecycle {
    private static final Map<CoreKey, Map<UUID, Integer>> GUEST_IDLE = new HashMap<>();

    public enum ManualResult {
        SPAWNED, DENIED, UNAVAILABLE, UNFORMED, NO_ZONE, NO_OWNER, COOLDOWN, NIGHT, NO_PLAYER, LIMIT, NO_SITE, SPAWN_FAILED
    }

    private enum SpawnOutcome { SPAWNED, NO_OWNER, NO_SITE, SPAWN_FAILED }

    private VisitorLifecycle() {}

    private record CoreKey(String dimension, long corePos) {}

    /** Вызывается ядром не чаще раза в секунду (20 тиков), только на сервере. */
    public static void tick(ServerLevel level, FactoriaCoreBlockEntity core) {
        if (EasyNpcBridge.availability().available() == false) {
            // S10: без совместимых интеграций ничего не спавним и не удаляем; данные ядра сохраняются.
            return;
        }
        MarketStallRegistry registry = MarketStallRegistry.get(level);
        if (!core.isFormed() || core.marketZone() == null) {
            if (hasManagedState(registry, core)) onMarketDisabled(level, core);
            return;
        }
        if (core.owner() == null) return;

        long now = level.getGameTime();
        long dayTime = level.getDayTime();
        long seed = seed(core);
        long traderAt = core.nextTraderAt();
        long guestAt = core.nextGuestAt();
        long scheduledTrader = traderAt > 0 ? traderAt
                : VisitorRules.nextSlot(now, 0, VisitorRules.interval(VisitorRules.Role.TRADER, seed, now / VisitorRules.DAY_TICKS));
        long scheduledGuest = guestAt > 0 ? guestAt
                : VisitorRules.nextSlot(now, 0, VisitorRules.interval(VisitorRules.Role.GUEST, seed, now / VisitorRules.DAY_TICKS));
        if (scheduledTrader != traderAt || scheduledGuest != guestAt) {
            core.setSchedule(scheduledTrader, scheduledGuest);
            traderAt = scheduledTrader;
            guestAt = scheduledGuest;
        }

        if (reconcileOne(level, core, registry, now, dayTime, seed)) return;
        if (now >= traderAt) {
            tryTrader(level, core, registry, now, dayTime, seed, traderAt);
            return;
        }
        if (now >= guestAt) {
            tryGuest(level, core, registry, now, dayTime, seed, guestAt);
        }
    }

    public static void onCoreLoaded(ServerLevel level, BlockPos corePos) {
        GUEST_IDLE.remove(key(level, corePos));
    }

    /** Разборка/снятие ядра или площади: уход всех посетителей, снятие только системных лавок, очистка записей. */
    public static void onMarketDisabled(ServerLevel level, FactoriaCoreBlockEntity core) {
        MarketStallRegistry registry = MarketStallRegistry.get(level);
        String dimension = level.dimension().location().toString();
        BlockPos corePos = core.getBlockPos();
        GUEST_IDLE.remove(key(level, corePos));
        boolean available = EasyNpcBridge.availability().available();
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            if (available) {
                EasyNpcBridge.FindResult found = EasyNpcBridge.find(npc.uuid(), level);
                if (found.ok()) {
                    if (found.handle() != null) {
                        EasyNpcBridge.despawnAndDelete(found.handle(), level);
                    } else {
                        EasyNpcBridge.deleteSaved(npc.uuid(), level);
                    }
                }
            }
            MarketStallRegistry.StallClaim claim = registry.claimForNpc(npc.uuid());
            if (claim != null && claim.corePos().equals(corePos) && claim.dimension().equals(dimension)) {
                removeClaimBlock(level, registry, claim);
            }
        }
        for (MarketStallRegistry.StallClaim claim : registry.claimsForCore(corePos)) {
            if (claim.dimension().equals(dimension)) removeClaimBlock(level, registry, claim);
        }
        core.clearActiveNpcsNoSync();
        core.markChanged();
    }

    /** Игрок сломал/заменил лавку: реестр уже освобождён хуком блока, NPC уходит без возврата. */
    public static void onStallBroken(ServerLevel level, FactoriaCoreBlockEntity core, UUID npcUuid) {
        FactoriaCoreBlockEntity.ActiveNpc npc = active(core, npcUuid);
        if (npc == null || !VisitorRules.isTrader(npc.role())) return;
        MarketStallRegistry registry = MarketStallRegistry.get(level);
        String dimension = level.dimension().location().toString();
        MarketStallRegistry.StallClaim claim = registry.claimForNpc(npcUuid);
        if (claim != null && claim.corePos().equals(core.getBlockPos()) && claim.dimension().equals(dimension)) {
            registry.releaseExact(claim);
        }
        if (!EasyNpcBridge.availability().available()) return;
        EasyNpcBridge.FindResult found = EasyNpcBridge.find(npcUuid, level);
        if (!found.ok()) return;
        if (found.handle() != null) {
            if (!EasyNpcBridge.despawnAndDelete(found.handle(), level)) return;
        } else {
            EasyNpcBridge.deleteSaved(npcUuid, level);
        }
        removeActive(core, npcUuid);
        clearGuestIdle(level, core.getBlockPos(), npcUuid);
    }

    /** Ручной вызов торговца владельцем/оператором: кулдаун 1 игровой день и все обычные условия/лимиты. */
    public static ManualResult manualTrader(ServerPlayer player, ServerLevel level, FactoriaCoreBlockEntity core) {
        if (!core.canManage(player)) return notify(player, ManualResult.DENIED);
        if (!EasyNpcBridge.availability().available()) return notify(player, ManualResult.UNAVAILABLE);
        if (!core.isFormed()) return notify(player, ManualResult.UNFORMED);
        if (core.marketZone() == null) return notify(player, ManualResult.NO_ZONE);
        if (core.owner() == null) return notify(player, ManualResult.NO_OWNER);
        long now = level.getGameTime();
        if (!VisitorRules.manualReady(now, core.manualTraderReadyAt())) return notify(player, ManualResult.COOLDOWN);
        if (VisitorRules.isNight(level.getDayTime())) return notify(player, ManualResult.NIGHT);
        if (player.distanceToSqr(Vec3.atCenterOf(core.getBlockPos()))
                > (double) VisitorRules.PLAYER_RADIUS * VisitorRules.PLAYER_RADIUS) {
            return notify(player, ManualResult.NO_PLAYER);
        }
        int[] counts = counts(core);
        int tradeLevel = MarketRules.tradeLevel(core.turnover());
        if (!VisitorRules.canSpawn(tradeLevel, counts[0], counts[1], VisitorRules.Role.TRADER)) {
            return notify(player, ManualResult.LIMIT);
        }
        long seed = seed(core);
        String role = VisitorRules.traderRole(seed, now / VisitorRules.DAY_TICKS);
        SpawnOutcome outcome = attemptTrader(level, core, MarketStallRegistry.get(level), now, seed, role);
        ManualResult result = switch (outcome) {
            case SPAWNED -> ManualResult.SPAWNED;
            case NO_OWNER -> ManualResult.NO_OWNER;
            case NO_SITE -> ManualResult.NO_SITE;
            case SPAWN_FAILED -> ManualResult.SPAWN_FAILED;
        };
        if (result == ManualResult.SPAWNED) {
            core.setManualTraderReadyAt(VisitorRules.leaveAt(now, VisitorRules.MANUAL_COOLDOWN_TICKS));
        }
        return notify(player, result);
    }

    public static boolean hasManagedState(ServerLevel level, FactoriaCoreBlockEntity core) {
        return hasManagedState(MarketStallRegistry.get(level), core);
    }

    private static boolean hasManagedState(MarketStallRegistry registry, FactoriaCoreBlockEntity core) {
        return !core.activeNpcs().isEmpty() || !registry.claimsForCore(core.getBlockPos()).isEmpty();
    }

    /** Одно разрушительное действие (уход/удаление записи/очистка осиротевшей лавки) за тик. */
    private static boolean reconcileOne(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry,
            long now, long dayTime, long seed) {
        String dimension = level.dimension().location().toString();
        boolean playerNearby = hasNearbyPlayer(level, core.getBlockPos());
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            if (!VisitorRules.isTrader(npc.role()) && !VisitorRules.isGuest(npc.role())) continue;
            boolean trader = VisitorRules.isTrader(npc.role());
            if (trader) {
                if (npc.stallPos() == null) {
                    if (leaveRecordWithoutEntity(level, core, registry, npc, dimension)) return true;
                    continue;
                }
                if (!level.isLoaded(npc.stallPos())) continue;
            }
            int idle = 0;
            if (!trader) {
                Map<UUID, Integer> map = GUEST_IDLE.computeIfAbsent(key(level, core.getBlockPos()), ignored -> new HashMap<>());
                idle = playerNearby ? 0 : Math.min(VisitorRules.GUEST_IDLE_TICKS, map.getOrDefault(npc.uuid(), 0) + VisitorRules.TICK_INTERVAL);
                map.put(npc.uuid(), idle);
            }
            EasyNpcBridge.FindResult found = EasyNpcBridge.find(npc.uuid(), level);
            if (!found.ok()) continue;
            if (found.handle() == null) {
                EasyNpcBridge.deleteSaved(npc.uuid(), level);
                removeSystemStall(level, registry, core, npc, dimension);
                removeActive(core, npc.uuid());
                clearGuestIdle(level, core.getBlockPos(), npc.uuid());
                return true;
            }
            boolean leave = now >= npc.leaveAt() || VisitorRules.isNight(dayTime);
            if (trader) {
                leave |= !stallIntact(level, registry, core, npc, dimension);
            } else {
                leave |= idle >= VisitorRules.GUEST_IDLE_TICKS;
            }
            if (!leave) continue;
            if (!EasyNpcBridge.despawnAndDelete(found.handle(), level)) continue;
            removeSystemStall(level, registry, core, npc, dimension);
            removeActive(core, npc.uuid());
            clearGuestIdle(level, core.getBlockPos(), npc.uuid());
            return true;
        }
        for (MarketStallRegistry.StallClaim claim : registry.claimsForCore(core.getBlockPos())) {
            if (!claim.dimension().equals(dimension)) continue;
            boolean known = false;
            for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
                if (npc.uuid().equals(claim.npc()) && claim.stallPos().equals(npc.stallPos())) {
                    known = true;
                    break;
                }
            }
            if (known) continue;
            removeClaimBlock(level, registry, claim);
            return true;
        }
        return false;
    }

    private static boolean leaveRecordWithoutEntity(ServerLevel level, FactoriaCoreBlockEntity core,
            MarketStallRegistry registry, FactoriaCoreBlockEntity.ActiveNpc npc, String dimension) {
        EasyNpcBridge.deleteSaved(npc.uuid(), level);
        removeSystemStall(level, registry, core, npc, dimension);
        removeActive(core, npc.uuid());
        clearGuestIdle(level, core.getBlockPos(), npc.uuid());
        return true;
    }

    private static boolean stallIntact(ServerLevel level, MarketStallRegistry registry, FactoriaCoreBlockEntity core,
            FactoriaCoreBlockEntity.ActiveNpc npc, String dimension) {
        if (npc.stallPos() == null || core.owner() == null || core.marketZone() == null) return false;
        if (!StallSiteRules.inside(core.marketZone(), npc.stallPos())) return false;
        MarketStallRegistry.StallClaim claim = registry.claimForNpc(npc.uuid());
        if (claim == null || !claim.corePos().equals(core.getBlockPos()) || !claim.owner().equals(core.owner())
                || !claim.stallPos().equals(npc.stallPos()) || !claim.dimension().equals(dimension)) {
            return false;
        }
        return level.getBlockState(npc.stallPos()).is(Frontier.MARKET_STALL.get());
    }

    private static void tryTrader(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry,
            long now, long dayTime, long seed, long due) {
        int interval = VisitorRules.interval(VisitorRules.Role.TRADER, seed, due / VisitorRules.DAY_TICKS + 1);
        long next = VisitorRules.nextSlot(now, due, interval);
        if (core.nextTraderAt() != next) core.setSchedule(next, core.nextGuestAt());
        if (core.owner() == null || VisitorRules.isNight(dayTime) || !hasNearbyPlayer(level, core.getBlockPos())) return;
        int[] counts = counts(core);
        if (!VisitorRules.canSpawn(MarketRules.tradeLevel(core.turnover()), counts[0], counts[1],
                VisitorRules.Role.TRADER)) {
            return;
        }
        String role = VisitorRules.traderRole(seed, due / VisitorRules.DAY_TICKS);
        attemptTrader(level, core, registry, now, seed, role);
    }

    private static void tryGuest(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry,
            long now, long dayTime, long seed, long due) {
        int interval = VisitorRules.interval(VisitorRules.Role.GUEST, seed, due / VisitorRules.DAY_TICKS + 1);
        long next = VisitorRules.nextSlot(now, due, interval);
        if (core.nextGuestAt() != next) core.setSchedule(core.nextTraderAt(), next);
        if (core.owner() == null || VisitorRules.isNight(dayTime) || !hasNearbyPlayer(level, core.getBlockPos())) return;
        int[] counts = counts(core);
        if (!VisitorRules.canSpawn(MarketRules.tradeLevel(core.turnover()), counts[0], counts[1],
                VisitorRules.Role.GUEST)) {
            return;
        }
        attemptGuest(level, core, registry, now, seed);
    }

    private static SpawnOutcome attemptTrader(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry,
            long now, long seed, String role) {
        if (core.owner() == null || core.marketZone() == null) return SpawnOutcome.NO_OWNER;
        MarketZone zone = core.marketZone();
        Set<BlockPos> occupied = occupiedPositions(registry, core);
        StallSiteRules.Site site = new WorldSite(level);
        Optional<BlockPos> stallOptional = StallSiteRules.chooseStall(zone, core.getBlockPos(), occupied, site);
        if (stallOptional.isEmpty()) return SpawnOutcome.NO_SITE;
        BlockPos stall = stallOptional.get();
        Direction facing = StallSiteRules.facingToward(stall, core.getBlockPos());
        Set<BlockPos> occupiedWithStall = new HashSet<>(occupied);
        occupiedWithStall.add(stall);
        Optional<BlockPos> spawnCell = StallSiteRules.chooseTraderSpawn(zone, stall, facing, occupiedWithStall, site);
        if (spawnCell.isEmpty()) return SpawnOutcome.NO_SITE;

        UUID uuid = UUID.randomUUID();
        for (int attempt = 0; attempt < 4 && (active(core, uuid) != null || registry.claimForNpc(uuid) != null); attempt++) {
            uuid = UUID.randomUUID();
        }
        String dimension = level.dimension().location().toString();
        BlockState previous = level.getBlockState(stall);
        MarketStallRegistry.StallClaim claim;
        try {
            registry.claim(core.getBlockPos(), core.owner(), uuid, stall, dimension);
            claim = registry.claimForNpc(uuid);
        } catch (IllegalArgumentException conflict) {
            return SpawnOutcome.NO_SITE;
        }
        BlockState stallState = Frontier.MARKET_STALL.get().defaultBlockState()
                .setValue(MarketStallBlock.FACING, facing);
        boolean placed = level.setBlock(stall, stallState, Block.UPDATE_ALL);
        if (!placed || !level.getBlockState(stall).is(Frontier.MARKET_STALL.get())) {
            level.setBlock(stall, previous, Block.UPDATE_ALL);
            registry.releaseExact(claim);
            return SpawnOutcome.SPAWN_FAILED;
        }
        ResourceLocation preset = ResourceLocation.parse(VisitorRules.presetId(role));
        Optional<EasyNpcBridge.Handle> spawned = EasyNpcBridge.spawn(preset, level, Vec3.atBottomCenterOf(spawnCell.get()), uuid);
        if (spawned.isEmpty()) {
            level.setBlock(stall, previous, Block.UPDATE_ALL);
            registry.releaseExact(claim);
            return SpawnOutcome.SPAWN_FAILED;
        }
        int duration = VisitorRules.duration(VisitorRules.Role.TRADER, seed, now / 1000L);
        FactoriaCoreBlockEntity.ActiveNpc record = new FactoriaCoreBlockEntity.ActiveNpc(
                uuid, role, now, VisitorRules.leaveAt(now, duration), stall);
        List<FactoriaCoreBlockEntity.ActiveNpc> next = new ArrayList<>(core.activeNpcs());
        next.add(record);
        try {
            core.setActiveNpcs(next);
        } catch (RuntimeException rejected) {
            EasyNpcBridge.despawnAndDelete(spawned.get(), level);
            level.setBlock(stall, previous, Block.UPDATE_ALL);
            registry.releaseExact(claim);
            return SpawnOutcome.SPAWN_FAILED;
        }
        return SpawnOutcome.SPAWNED;
    }

    private static boolean attemptGuest(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry,
            long now, long seed) {
        MarketZone zone = core.marketZone();
        if (zone == null) return false;
        Set<BlockPos> occupied = occupiedPositions(registry, core);
        Optional<BlockPos> cell = StallSiteRules.chooseGuestSpawn(zone, core.getBlockPos(), occupied, new WorldSite(level));
        if (cell.isEmpty()) return false;
        UUID uuid = UUID.randomUUID();
        for (int attempt = 0; attempt < 4 && (active(core, uuid) != null || registry.claimForNpc(uuid) != null); attempt++) {
            uuid = UUID.randomUUID();
        }
        String role = VisitorRules.ROLE_GUEST;
        ResourceLocation preset = ResourceLocation.parse(VisitorRules.presetId(role));
        Optional<EasyNpcBridge.Handle> spawned = EasyNpcBridge.spawn(preset, level, Vec3.atBottomCenterOf(cell.get()), uuid);
        if (spawned.isEmpty()) return false;
        int duration = VisitorRules.duration(VisitorRules.Role.GUEST, seed, now / 1000L);
        FactoriaCoreBlockEntity.ActiveNpc record = new FactoriaCoreBlockEntity.ActiveNpc(
                uuid, role, now, VisitorRules.leaveAt(now, duration), null);
        List<FactoriaCoreBlockEntity.ActiveNpc> next = new ArrayList<>(core.activeNpcs());
        next.add(record);
        try {
            core.setActiveNpcs(next);
        } catch (RuntimeException rejected) {
            EasyNpcBridge.despawnAndDelete(spawned.get(), level);
            return false;
        }
        resetGuestIdle(level, core.getBlockPos(), uuid);
        return true;
    }

    /**
     * Снимает блок только если реестр подтверждает системную лавку; чужой/заменённый блок не трогается.
     */
    private static void removeSystemStall(ServerLevel level, MarketStallRegistry registry, FactoriaCoreBlockEntity core,
            FactoriaCoreBlockEntity.ActiveNpc npc, String dimension) {
        if (npc.stallPos() == null || core.owner() == null) return;
        MarketStallRegistry.StallClaim claim = registry.claimForNpc(npc.uuid());
        if (claim == null || !claim.corePos().equals(core.getBlockPos()) || !claim.owner().equals(core.owner())
                || !claim.stallPos().equals(npc.stallPos()) || !claim.dimension().equals(dimension)) {
            return;
        }
        removeClaimBlock(level, registry, claim);
    }

    private static void removeClaimBlock(ServerLevel level, MarketStallRegistry registry,
            MarketStallRegistry.StallClaim claim) {
        BlockPos pos = claim.stallPos();
        registry.releaseExact(claim);
        if (level.getBlockState(pos).is(Frontier.MARKET_STALL.get())) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
    }

    private static Set<BlockPos> occupiedPositions(MarketStallRegistry registry, FactoriaCoreBlockEntity core) {
        Set<BlockPos> occupied = new HashSet<>();
        for (MarketStallRegistry.StallClaim claim : registry.claims()) occupied.add(claim.stallPos());
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            if (npc.stallPos() != null) occupied.add(npc.stallPos());
        }
        return occupied;
    }

    private static int[] counts(FactoriaCoreBlockEntity core) {
        int traders = 0;
        int guests = 0;
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            if (VisitorRules.isTrader(npc.role())) traders++;
            else if (VisitorRules.isGuest(npc.role())) guests++;
        }
        return new int[] {traders, guests};
    }

    private static FactoriaCoreBlockEntity.@org.jetbrains.annotations.Nullable ActiveNpc active(
            FactoriaCoreBlockEntity core, UUID uuid) {
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            if (npc.uuid().equals(uuid)) return npc;
        }
        return null;
    }

    private static void removeActive(FactoriaCoreBlockEntity core, UUID uuid) {
        if (active(core, uuid) == null) return;
        List<FactoriaCoreBlockEntity.ActiveNpc> remaining = new ArrayList<>();
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            if (!npc.uuid().equals(uuid)) remaining.add(npc);
        }
        core.setActiveNpcs(remaining);
    }

    private static boolean hasNearbyPlayer(ServerLevel level, BlockPos corePos) {
        double radiusSquared = (double) VisitorRules.PLAYER_RADIUS * VisitorRules.PLAYER_RADIUS;
        Vec3 center = Vec3.atCenterOf(corePos);
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(center) <= radiusSquared) return true;
        }
        return false;
    }

    private static long seed(FactoriaCoreBlockEntity core) {
        long owner = core.owner() == null ? 0L : core.owner().getMostSignificantBits() ^ core.owner().getLeastSignificantBits();
        return core.getBlockPos().asLong() ^ owner;
    }

    private static CoreKey key(ServerLevel level, BlockPos corePos) {
        return new CoreKey(level.dimension().location().toString(), corePos.asLong());
    }

    private static void resetGuestIdle(ServerLevel level, BlockPos corePos, UUID uuid) {
        GUEST_IDLE.computeIfAbsent(key(level, corePos), ignored -> new HashMap<>()).put(uuid, 0);
    }

    private static void clearGuestIdle(ServerLevel level, BlockPos corePos, UUID uuid) {
        Map<UUID, Integer> map = GUEST_IDLE.get(key(level, corePos));
        if (map == null) return;
        map.remove(uuid);
        if (map.isEmpty()) GUEST_IDLE.remove(key(level, corePos));
    }

    private static ManualResult notify(ServerPlayer player, ManualResult result) {
        String key = switch (result) {
            case SPAWNED -> "frontier.market.manual.spawned";
            case DENIED -> "frontier.gui.denied";
            case UNAVAILABLE -> "frontier.market.unavailable";
            case UNFORMED -> "frontier.factoria.unformed";
            case NO_ZONE -> "frontier.planner.no_zone";
            case NO_OWNER -> "frontier.market.manual.no_owner";
            case COOLDOWN -> "frontier.market.manual.cooldown";
            case NIGHT -> "frontier.market.manual.night";
            case NO_PLAYER -> "frontier.market.manual.no_player";
            case LIMIT -> "frontier.market.manual.limit";
            case NO_SITE -> "frontier.market.manual.no_site";
            case SPAWN_FAILED -> "frontier.market.manual.spawn_failed";
        };
        player.displayClientMessage(Component.translatable(key), true);
        return result;
    }

    private static final class WorldSite implements StallSiteRules.Site {
        private final ServerLevel level;

        private WorldSite(ServerLevel level) {
            this.level = level;
        }

        @Override
        public boolean solidFloor(BlockPos floor) {
            BlockState state = level.getBlockState(floor);
            return state.isFaceSturdy(level, floor, Direction.UP) && state.getFluidState().isEmpty()
                    && !state.is(BlockTags.LEAVES);
        }

        @Override
        public boolean open(BlockPos cell) {
            BlockState state = level.getBlockState(cell);
            return state.isAir() && state.getFluidState().isEmpty();
        }
    }
}
