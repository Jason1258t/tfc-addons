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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Серверный жизненный цикл посетителей рынка: расписание, системная лавка, лимиты,
 * восстановление после рестарта, безопасный уход и очистка без дублей.
 */
@EventBusSubscriber(modid = Frontier.MOD_ID)
public final class VisitorLifecycle {
    private static final Map<CoreKey, Map<UUID, Integer>> GUEST_IDLE = new HashMap<>();

    public enum ManualResult {
        SPAWNED, DENIED, UNAVAILABLE, UNFORMED, NO_ZONE, NO_LAND, NO_OWNER, COOLDOWN, NIGHT, NO_PLAYER, LIMIT, NO_SITE, SPAWN_FAILED
    }

    private enum SpawnOutcome { SPAWNED, NO_OWNER, NO_SITE, SPAWN_FAILED }

    private VisitorLifecycle() {}

    @SubscribeEvent public static void registerTradeHook(ServerStartedEvent event) {
        if (EasyNpcBridge.availability().available()) EasyNpcBridge.ensureTradeListener();
    }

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
        if (!LandFoundation.firstVisit(level,core)) return;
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

    /** Разборка/сброс только переводит доказанные намерения в retiring; не стирает при отказе API. */
    public static void onMarketDisabled(ServerLevel level, FactoriaCoreBlockEntity core) {
        GUEST_IDLE.remove(key(level, core.getBlockPos()));
        var recovery = VisitorRecoveryRegistry.get(level);
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            VisitorIdentity id = identity(level, core, npc.uuid());
            if (id != null) recovery.markRetiring(id);
        }
    }

    /** Перенос/поломка лавки только помечает точный визит; глобальный reconciler завершит его. */
    public static void onStallBroken(ServerLevel level, FactoriaCoreBlockEntity core, UUID npcUuid) {
        VisitorIdentity id = identity(level, core, npcUuid);
        if (id != null) VisitorRecoveryRegistry.get(level).markRetiring(id);
    }

    /** Ограниченный цикл остаётся работоспособным даже когда ядра больше нет. Чанки не загружаются насильно. */
    @SubscribeEvent
    public static void recover(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 20 != 0
                || !EasyNpcBridge.availability().available()) return;
        var recovery = VisitorRecoveryRegistry.get(level);
        var intent = recovery.next();
        if (intent == null || !intent.id().dimension().equals(level.dimension().location().toString())) return;
        VisitorIdentity id = intent.id();
        if (!level.hasChunkAt(id.core())) return;
        var blockEntity = level.getBlockEntity(id.core());
        FactoriaCoreBlockEntity core = blockEntity instanceof FactoriaCoreBlockEntity c
                && id.owner().equals(c.owner()) ? c : null;
        if (!intent.retiring() && core != null && active(core, id.npc()) != null) return;
        recovery.markRetiring(id);
        finishRetirement(level, core, recovery, id);
    }

    @SubscribeEvent
    public static void onLevelUnloaded(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            String dimension = level.dimension().location().toString();
            GUEST_IDLE.keySet().removeIf(key -> key.dimension().equals(dimension));
        }
    }

    /** Ручной вызов торговца владельцем/оператором: кулдаун 1 игровой день и все обычные условия/лимиты. */
    public static ManualResult manualTrader(ServerPlayer player, ServerLevel level, FactoriaCoreBlockEntity core) {
        if (!core.canManage(player)) return notify(player, ManualResult.DENIED);
        if (!EasyNpcBridge.availability().available()) return notify(player, ManualResult.UNAVAILABLE);
        if (!core.isFormed()) return notify(player, ManualResult.UNFORMED);
        if (core.marketZone() == null) return notify(player, ManualResult.NO_ZONE);
        if (core.owner() == null) return notify(player, ManualResult.NO_OWNER);
        if (!LandFoundation.firstVisit(level,core)) return notify(player,ManualResult.NO_LAND);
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

    /** Не считать отсутствие загруженной сущности её исчезновением; хранить запись до завершения. */
    private static boolean reconcileOne(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry,
            long now, long dayTime, long seed) {
        String dimension = level.dimension().location().toString();
        boolean playerNearby = hasNearbyPlayer(level, core.getBlockPos());
        var recovery = VisitorRecoveryRegistry.get(level);
        for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
            if (!VisitorRules.isTrader(npc.role()) && !VisitorRules.isGuest(npc.role())) continue;
            VisitorIdentity id = identity(level, core, npc.uuid());
            var intent = id == null ? null : recovery.get(npc.uuid());
            // Старые/скопированные записи без журнала не доказывают владение.
            if (intent == null || !intent.id().equals(id)) continue;
            boolean trader = VisitorRules.isTrader(npc.role());
            int idle = 0;
            if (!trader) {
                Map<UUID, Integer> map = GUEST_IDLE.computeIfAbsent(key(level, core.getBlockPos()), ignored -> new HashMap<>());
                idle = playerNearby ? 0 : Math.min(VisitorRules.GUEST_IDLE_TICKS, map.getOrDefault(npc.uuid(), 0) + VisitorRules.TICK_INTERVAL);
                map.put(npc.uuid(), idle);
            }
            boolean leave = intent.retiring() || now >= npc.leaveAt() || VisitorRules.isNight(dayTime);
            if (trader && (npc.stallPos() == null || level.hasChunkAt(npc.stallPos()))) {
                leave |= !stallIntact(level, registry, core, npc, dimension);
            } else if (!trader) {
                leave |= idle >= VisitorRules.GUEST_IDLE_TICKS;
            }
            if (!leave) continue;
            recovery.markRetiring(id);
            if (finishRetirement(level, core, recovery, id)) return true;
        }
        // Записи лавок без подтверждённого intent не являются разрешением удалить блок.
        return false;
    }

    private static boolean finishRetirement(ServerLevel level, FactoriaCoreBlockEntity core,
            VisitorRecoveryRegistry recovery, VisitorIdentity id) {
        var intent = recovery.get(id.npc());
        if (intent == null || !intent.id().equals(id) || !intent.retiring()) return false;
        if (intent.stall() != null && !level.hasChunkAt(intent.stall())) return false;
        if (!EasyNpcBridge.retire(id, level)) return false;
        MarketStallRegistry registry = MarketStallRegistry.get(level);
        var claim = registry.claimForNpc(id.npc());
        if (claim != null && claimMatches(claim, id, intent.stall())) {
            removeClaimBlock(level, registry, claim);
        }
        recovery.release(id);
        if (core != null && id.owner().equals(core.owner())) removeActive(core, id.npc());
        clearGuestIdle(level, id.core(), id.npc());
        return true;
    }

    private static boolean claimMatches(MarketStallRegistry.StallClaim claim, VisitorIdentity id, BlockPos stall) {
        return stall != null && claim.stallPos().equals(stall) && claim.corePos().equals(id.core())
                && claim.owner().equals(id.owner()) && claim.npc().equals(id.npc()) && claim.dimension().equals(id.dimension());
    }

    private static VisitorIdentity identity(ServerLevel level, FactoriaCoreBlockEntity core, UUID uuid) {
        return core.owner() == null ? null : new VisitorIdentity(uuid, core.owner(), level.dimension().location().toString(), core.getBlockPos());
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
        BlockState state = level.getBlockState(npc.stallPos());
        return state.is(Frontier.MARKET_STALL.get()) && state.getValue(MarketStallBlock.SYSTEM);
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

        VisitorIdentity id = freshIdentity(level, core, registry);
        if (id == null) return SpawnOutcome.SPAWN_FAILED;
        ResourceLocation preset = ResourceLocation.parse(VisitorRules.presetId(role));
        if (level.getServer().getResourceManager().getResource(preset).isEmpty()) return SpawnOutcome.SPAWN_FAILED;
        // Validate every exact registry item and all prices before creating any external effect.
        MarketCatalog.VisitPlan plan;
        List<net.minecraft.world.item.trading.MerchantOffer> preparedOffers;
        try {
            var catalog=MarketCatalog.bundled(); catalog.verifyLiveStacks();
            plan=catalog.plan(role,core.turnover()); preparedOffers=plan.createOffers();
            if(!EasyNpcBridge.ensureTradeListener()) return SpawnOutcome.SPAWN_FAILED;
        } catch(RuntimeException | LinkageError error) {
            org.slf4j.LoggerFactory.getLogger("frontier").warn("Market catalog unavailable: {}",error.toString());
            return SpawnOutcome.SPAWN_FAILED;
        }
        // Намерение до внешнего эффекта, оба реестра остаются при неопределённом исходе.
        var recovery = VisitorRecoveryRegistry.get(level);
        int duration = VisitorRules.duration(VisitorRules.Role.TRADER, seed, now / 1000L);
        try {
            recovery.begin(id, stall);
            registry.claim(id.core(), id.owner(), id.npc(), stall, id.dimension());
            addActive(core, new FactoriaCoreBlockEntity.ActiveNpc(id.npc(), role, now, VisitorRules.leaveAt(now, duration), stall));
        } catch (IllegalArgumentException | IllegalStateException conflict) {
            var claim = registry.claimForNpc(id.npc());
            if (claim != null && claimMatches(claim, id, stall)) registry.releaseExact(claim);
            recovery.release(id);
            return SpawnOutcome.NO_SITE;
        }
        BlockState stallState = Frontier.MARKET_STALL.get().defaultBlockState()
                .setValue(MarketStallBlock.FACING, facing).setValue(MarketStallBlock.SYSTEM, true);
        boolean placed = level.setBlock(stall, stallState, Block.UPDATE_ALL);
        if (!placed || !level.getBlockState(stall).is(Frontier.MARKET_STALL.get())) {
            abortFresh(level, core, registry, recovery, id, stall);
            return SpawnOutcome.SPAWN_FAILED;
        }
        var spawned=EasyNpcBridge.spawn(preset, level, Vec3.atBottomCenterOf(spawnCell.get()), id);
        if (spawned.isEmpty() || !EasyNpcBridge.configureFreshTrader(spawned.orElseThrow(),id,level,plan,preparedOffers)) {
            abortFresh(level, core, registry, recovery, id, stall);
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
        VisitorIdentity id = freshIdentity(level, core, registry);
        if (id == null) return false;
        String role = VisitorRules.ROLE_GUEST;
        ResourceLocation preset = ResourceLocation.parse(VisitorRules.presetId(role));
        if (level.getServer().getResourceManager().getResource(preset).isEmpty()) return false;
        var recovery = VisitorRecoveryRegistry.get(level);
        int duration = VisitorRules.duration(VisitorRules.Role.GUEST, seed, now / 1000L);
        try {
            recovery.begin(id, null);
            addActive(core, new FactoriaCoreBlockEntity.ActiveNpc(id.npc(), role, now, VisitorRules.leaveAt(now, duration), null));
        } catch (IllegalArgumentException | IllegalStateException conflict) {
            recovery.release(id);
            return false;
        }
        if (EasyNpcBridge.spawn(preset, level, Vec3.atBottomCenterOf(cell.get()), id).isEmpty()) {
            abortFresh(level, core, registry, recovery, id, null);
            return false;
        }
        // An optional visit to the shop window. Leave general roaming intact if the terrain is unsuitable.
        if (core.isActivePost()) EasyNpcBridge.walkPost(id, level, core.postLayout().customer(), 160);
        resetGuestIdle(level, core.getBlockPos(), id.npc());
        return true;
    }

    private static void addActive(FactoriaCoreBlockEntity core, FactoriaCoreBlockEntity.ActiveNpc record) {
        List<FactoriaCoreBlockEntity.ActiveNpc> next = new ArrayList<>(core.activeNpcs());
        next.add(record);
        core.setActiveNpcs(next);
    }

    private static VisitorIdentity freshIdentity(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry) {
        if (core.owner() == null) return null;
        for (int i = 0; i < 4; i++) {
            VisitorIdentity id = identity(level, core, UUID.randomUUID());
            if (active(core, id.npc()) == null && registry.claimForNpc(id.npc()) == null
                    && VisitorRecoveryRegistry.get(level).get(id.npc()) == null && EasyNpcBridge.fresh(id, level)) return id;
        }
        return null;
    }

    private static void abortFresh(ServerLevel level, FactoriaCoreBlockEntity core, MarketStallRegistry registry,
            VisitorRecoveryRegistry recovery, VisitorIdentity id, BlockPos stall) {
        // Только в том же серверном вызове и после повторного подтверждения отсутствия записи/сущности.
        if (!EasyNpcBridge.fresh(id, level)) {
            recovery.markRetiring(id);
            return;
        }
        var claim = registry.claimForNpc(id.npc());
        if (claim != null && claimMatches(claim, id, stall)) removeClaimBlock(level, registry, claim);
        recovery.release(id);
        removeActive(core, id.npc());
    }

    /** Снимает только помеченную серверную лавку по точному claim. Пользовательская лавка того же типа не удаляется. */
    private static boolean removeClaimBlock(ServerLevel level, MarketStallRegistry registry,
            MarketStallRegistry.StallClaim claim) {
        BlockPos pos = claim.stallPos();
        if (!claim.dimension().equals(level.dimension().location().toString()) || !level.hasChunkAt(pos)) return false;
        if (!registry.releaseExact(claim)) return false;
        BlockState state = level.getBlockState(pos);
        if (state.is(Frontier.MARKET_STALL.get()) && state.getValue(MarketStallBlock.SYSTEM)) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        return true;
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
            case NO_LAND -> "frontier.post.boundary";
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
            if (!level.hasChunkAt(floor) || !level.isInWorldBounds(floor)) return false;
            BlockState state = level.getBlockState(floor);
            return state.isFaceSturdy(level, floor, Direction.UP) && state.getFluidState().isEmpty()
                    && !state.is(BlockTags.LEAVES);
        }

        @Override
        public boolean open(BlockPos cell) {
            if (!level.hasChunkAt(cell) || !level.isInWorldBounds(cell)) return false;
            BlockState state = level.getBlockState(cell);
            return state.isAir() && state.getFluidState().isEmpty()
                    && level.getEntitiesOfClass(LivingEntity.class, new AABB(cell)).isEmpty();
        }
    }
}
