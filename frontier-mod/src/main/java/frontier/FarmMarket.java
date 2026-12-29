package frontier;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.slf4j.LoggerFactory;

/** One server-thread API. There is deliberately no built-in source of consent or access rights. */
public final class FarmMarket {
    private FarmMarket() {}
    public enum Action { STOCK, FUND, RESERVE, CANCEL, BUY, SUPPLY, REFUND, CLOSE, RECALL }
    public record Request(UUID id, UUID farmer, Action action, @Nullable UUID link, int count,
                          long unitSpur, int slot) {
        public Request {
            Objects.requireNonNull(id);
            Objects.requireNonNull(farmer);
            Objects.requireNonNull(action);
            boolean linked = switch (action) { case RESERVE, CANCEL, BUY, REFUND, RECALL -> true; default -> false; };
            boolean priced = action == Action.RESERVE || action == Action.BUY || action == Action.SUPPLY;
            boolean selected = action == Action.SUPPLY || action == Action.REFUND;
            if (linked != (link != null) || id.equals(link)
                    || (priced ? count <= 0 || count > 99 || unitSpur <= 0 || unitSpur > 100_000_000L
                               : count != 0 || unitSpur != 0)
                    || (selected ? slot < 0 || slot >= 36 : slot != -1))
                throw new IllegalArgumentException("invalid farm request");
        }
        boolean playerAction() { return action != Action.STOCK && action != Action.RECALL && action != Action.FUND && action != Action.CLOSE; }
        boolean movesPlayerInventory() { return action == Action.BUY || action == Action.REFUND || action == Action.SUPPLY; }
    }

    public record Result(String status, @Nullable Receipt receipt) {}
    public record Receipt(UUID id, UUID farmer, @Nullable UUID player, Action action, @Nullable UUID link,
                          long period, int count, long spur, long taxDue, int carryBps) {}
    public record View(@Nullable UUID lot, ItemStack stock, int free, int reserved, long period, long closeAttempt,
                       UUID closeId, long taxDue, long revenue, long expenses, long refunds, long balance,
                       int rateBps, int carryBps) {
        public int available(@Nullable FarmAccess.Terms terms) { return terms == null ? 0 : terms.available(free); }
    }

    static final class Refusal extends RuntimeException {
        private Refusal(String reason) { super(reason, null, false, false); }
    }
    static Refusal fail(String reason) { return new Refusal(reason); }

    private static int denomination(ItemStack stack) {
        int d = PayrollPlan.denomination(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        if (d >= 0 && !stack.getComponentsPatch().isEmpty()) return -2;
        return d;
    }

    private static @Nullable ChestBlockEntity chest(ServerLevel level, BlockPos pos) {
        if (pos == null || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return null;
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                || !(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)
                || chest.getLootTable() != null || chest.saveCustomOnly(level.registryAccess()).contains("Lock")
                || ChestBlock.isChestBlockedAt(level,pos)) return null;
        return chest;
    }

    private static FarmStore.Port port(ChestBlockEntity chest) {
        return new FarmStore.Port(chest, chest.getPersistentData(), chest::setChanged);
    }

    private static FarmStore.Port port(ServerPlayer player) {
        var tag = player.getPersistentData();
        String key = net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG;
        if (tag.contains(key) && !tag.contains(key, net.minecraft.nbt.Tag.TAG_COMPOUND))
            throw new IllegalStateException("unknown persisted player data");
        // Do not create a tag on a failed purchase.
        var persisted = tag.getCompound(key);
        return new FarmStore.Port(player.getInventory(), persisted, () -> {
            tag.put(key, persisted);
            player.getInventory().setChanged();
            player.containerMenu.broadcastChanges();
        });
    }

    private static FarmStore store(ServerLevel level, UUID owner) {
        return new FarmStore(SettlementData.path(level, "frontier_farm_"+owner),
                level.dimension().location().toString(), owner, level.registryAccess(), FarmMarket::denomination);
    }

    /** Nonempty lots only. Cash, revenue, tax and closeId are the same farm account in every row. */
    public static java.util.List<View> views(ServerLevel level, UUID farmer) {
        return rows(level,farmer,false);
    }

    static java.util.List<View> rows(ServerLevel level,UUID farmer,boolean includeEmptyAccount) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("farm off server thread");
        var store = store(level, farmer);
        if (!store.exists()) return java.util.List.of();
        var work = chest(level, store.work());
        if (work == null) throw new IllegalStateException("unavailable farm chest");
        return includeEmptyAccount?store.rows(port(work)):store.views(port(work));
    }

    public static @Nullable View view(ServerLevel level, UUID farmer) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("farm off server thread");
        var store = store(level, farmer);
        if (!store.exists()) return null;
        var work = chest(level, store.work());
        if (work == null) throw new IllegalStateException("unavailable farm chest");
        return store.view(port(work));
    }

    private static boolean busy;
    public static Result execute(ServerLevel level, @Nullable ServerPlayer player, FarmAccess access, Request q) {
        return execute(level,player,access,q,null);
    }

    // Only the signed counter wallet can stand in for a buyer, and only on its three own requests.
    static Result kitchen(ServerLevel level, KitchenTrade.Wallet wallet, Mob carrier, Request q) {
        return execute(level,null,(l,p,r)->wallet.authorize(l,carrier,r),q,wallet);
    }

    static FarmStore kitchenJournal(ServerLevel level,UUID farmer) {
        if (busy || !level.getServer().isSameThread()) throw new IllegalStateException("Дождитесь сверки прилавка");
        return store(level,farmer);
    }

    // Keep the generic API local. Only the posted lot and the kitchen's sealed purse
    // have a standing mandate, never stock, supply, recall, refund or tax settlement.
    static boolean sellerAllowed(Action action,double squared,boolean counter,boolean kitchen) {
        if (!Double.isFinite(squared) || squared<0) return false;
        return !FreeFarmCounter.away(squared) || counter && action==Action.BUY
                || kitchen && (action==Action.RESERVE || action==Action.BUY || action==Action.CANCEL);
    }

    private static Result execute(ServerLevel level, @Nullable ServerPlayer player, FarmAccess access, Request q,
                                  @Nullable KitchenTrade.Wallet wallet) {
        if (access == null || q == null || !level.getServer().isSameThread() || busy
                || q.playerAction() != (player != null || wallet != null)) return new Result("DENIED", null);
        busy = true;
        try {
            var site = access.authorize(level, player, q);
            if (site == null || !(site.farmer() instanceof net.minecraft.world.entity.Mob) || site.work() == null || site.town() == null
                    || site.period() < 0 || site.rateBps() < 0 || site.rateBps() > 10000
                    || !site.farmer().isAlive() || site.farmer().level() != level || site.farmer() != level.getEntity(q.farmer())
                    || !site.farmer().getUUID().equals(q.farmer()) || !level.hasChunkAt(site.farmer().blockPosition())
                    || !sellerAllowed(q.action(),site.farmer().distanceToSqr(Vec3.atCenterOf(site.work())),
                            access==FreeFarmCounter.POSTED,wallet!=null)
                    || site.work().equals(site.treasury())) throw fail("DENIED");
            if (player != null && (!player.isAlive() || player.isSpectator() || player.level() != level
                    || FreeFarmCounter.away(player.distanceToSqr(Vec3.atCenterOf(site.work())))
                    || !level.hasChunkAt(site.work()) || !level.mayInteract(player, site.work()))) throw fail("DENIED");
            var roster = SettlementRoster.get(level);
            var town = roster.town(site.town());
            if (roster.quarantined() || town == null
                    || !Objects.equals(town.treasury(), site.treasury() == null ? null : site.treasury().asLong()))
                throw fail("DENIED");
            for (var t : roster.towns()) {
                if (Objects.equals(t.treasury(), site.work().asLong()) || t.resident(q.farmer()) != null
                        || t.vacancies().stream().anyMatch(v -> v.work()==site.work().asLong())) throw fail("DENIED");
            }
            var work = chest(level, site.work());
            if (work == null) throw fail("DENIED");
            var treasury = chest(level, site.treasury());
            var store = store(level,q.farmer());
            var env = new FarmStore.Environment(site.town(), site.work(), port(work), site.treasury(),
                    treasury == null ? null : port(treasury), wallet != null ? wallet.actor() : player == null ? null : player.getUUID(),
                    wallet != null ? wallet.port() : player == null ? null : port(player), site.period(), site.rateBps(), site.terms());
            return store.execute(env, q);
        } catch (Refusal refused) {
            return new Result(refused.getMessage(), null);
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger("frontier").warn("Farm {} held for {}: {}", q.farmer(), q.id(), failure.toString());
            return new Result("HELD", null);
        } finally {
            busy = false;
        }
    }
}
