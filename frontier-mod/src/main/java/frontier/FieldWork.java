package frontier;

import com.mojang.authlib.GameProfile;
import frontier.FieldAccess.Plot;
import frontier.FieldLedger.Job;
import frontier.FieldLedger.Phase;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.LoggerFactory;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class FieldWork {
    private FieldWork() {}
    public record View(UUID order, BlockPos soil, String phase, String status, String crop,
                       int hydration, float temperature, int age, int seeds, int food) {}

    public static @Nullable View view(ServerLevel level, UUID farmer) {
        var book = FieldLedger.get(level);
        book.mutable();
        var job = book.jobs.get(farmer);
        return job == null ? null : job.view();
    }

    public static View assign(ServerPlayer owner, BlockPos core, UUID farmer, BlockPos soil, UUID order) {
        return start(owner, core, farmer, soil, order, false);
    }

    public static View assignForMarket(ServerPlayer owner, BlockPos core, UUID farmer, BlockPos soil, UUID order) {
        return start(owner, core, farmer, soil, order, true);
    }

    private static View start(ServerPlayer owner, BlockPos core, UUID farmer, BlockPos soil, UUID order, boolean market) {
        var level = owner.serverLevel();
        var book = FieldLedger.get(level);
        var town = SettlementService.context(owner, core, true).town();
        var resident = town.independent(farmer);
        if (resident == null || !owner.getUUID().equals(town.owner()) || order == null)
            throw new IllegalArgumentException("Нужны владелец и заселившийся самостоятельный фермер");
        var p = new Plot(order, town.id(), town.owner(), farmer, core.immutable(), BlockPos.of(resident.work()), soil.immutable(), market);
        var a = FieldAccess.check(level, p, owner);
        if (a == null || book.busy) throw new IllegalArgumentException("Нет доступа к хозяйству или участку");
        var old = book.jobs.get(farmer);
        if (old != null && old.plot.equals(p)) return old.view();
        var data = a.chest().getPersistentData();
        if (old != null ? !old.matches(data) : data.contains("FrontierFieldOrder") || data.contains("FrontierFieldStep"))
            throw new IllegalStateException("Нет подтверждения прошлого цикла");
        if (!level.getBlockState(p.plant()).isAir() || !level.hasChunksAt(soil.offset(-4,-1,-4), soil.offset(4,1,4)))
            throw new IllegalArgumentException("Нужна свободная загруженная грядка");
        try {
            if (FieldCrop.measure(level, soil) == null) throw new IllegalArgumentException("Нужна пашня TFC");
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            throw new IllegalStateException("Недоступны данные TFC", incompatible);
        }
        var job = book.accept(p);
        job.stamp(a.chest(), Phase.SCOUT);
        return job.view();
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 20 != 0) return;
        var book = FieldLedger.get(level);
        if (book.quarantined() || book.busy) return;
        var active = book.jobs.values().stream().filter(Job::active).toList();
        if (active.isEmpty()) return;
        var job = active.get(Math.floorMod(level.getGameTime() / 20, active.size()));
        book.busy = true;
        var before = job.view();
        try {
            step(level, job);
        } catch (RuntimeException | ReflectiveOperationException | LinkageError failure) {
            job.status = job.phase == Phase.HELD ? "HELD" : "UNAVAILABLE";
            if (!before.status().equals(job.status))
                LoggerFactory.getLogger("frontier").warn("Field order {} {}", job.plot.order(), job.status, failure);
        } finally {
            book.busy = false;
            if (!"MOVING".equals(job.status)) job.route.stop();
            if (!before.equals(job.view())) book.setDirty();
        }
    }

    private static void step(ServerLevel level, Job j) throws ReflectiveOperationException {
        var p = j.plot;
        var owner = level.players().stream().filter(o -> p.owner().equals(o.getUUID())).findFirst().orElse(null);
        var a = FieldAccess.check(level, p, owner);
        if (a == null || !j.matches(a.chest().getPersistentData())) { j.status = "ACCESS"; return; }
        var chest = a.chest();
        if (j.phase == Phase.PICKUP) {
            if (j.route.approach(level, j, a.npc(), p.plant())) pickup(level, j, a);
            return;
        }
        if (j.phase == Phase.RETURN) {
            if (!j.route.approach(level, j, a.npc(), p.work())) return;
            hold(j);
            if (!FieldCrop.deposit(chest, level.registryAccess(), j.cargo, p.market(), j.crop::seed, j.crop::food)) {
                j.phase = Phase.RETURN;
                j.status = "NO_SPACE";
                return;
            }
            j.cargo.clear();
            j.stamp(chest, Phase.DONE);
            return;
        }
        if (!level.hasChunksAt(p.soil().offset(-4,-1,-4), p.soil().offset(4,1,4))) { j.status = "UNLOADED"; return; }
        if (j.phase == Phase.SCOUT && !j.route.approach(level, j, a.npc(), p.soil())) return;
        var w = FieldCrop.measure(level, p.soil());
        if (w == null) { j.status = "SOIL"; return; }
        j.hydration = w.hydration();
        j.temperature = w.temperature();
        if (j.phase == Phase.SCOUT || j.phase == Phase.FETCH || j.phase == Phase.PLANT) {
            if (!level.getBlockState(p.plant()).isAir()) { j.status = "OCCUPIED"; return; }
            if (j.phase == Phase.PLANT) {
                if (!j.crop.suitable(level, p.soil(), w)) { j.status = "CLIMATE"; return; }
                if (j.route.approach(level, j, a.npc(), p.soil())) plant(level, j, a);
                return;
            }
            var cabbage = FieldCrop.CABBAGE;
            var carrot = FieldCrop.CARROT;
            int c = cabbage.seedSlot(chest), r = carrot.seedSlot(chest);
            j.crop = FieldCrop.choose(c >= 0 && cabbage.suitable(level, p.soil(), w), cabbage.stock(chest),
                    r >= 0 && carrot.suitable(level, p.soil(), w), carrot.stock(chest));
            if (j.crop == null) { j.status = c < 0 && r < 0 ? "NO_SEED" : "CLIMATE"; return; }
            if (j.phase == Phase.SCOUT) { j.stamp(chest, Phase.FETCH); return; }
            if (!j.route.approach(level, j, a.npc(), p.work())) return;
            hold(j);
            var seed = chest.removeItem(j.crop.seedSlot(chest), 1);
            if (!seed.isEmpty()) j.cargo.add(seed);
            if (j.crop.seed(seed) && seed.getCount() == 1) j.stamp(chest, Phase.PLANT);
            return;
        }
        var stage = j.crop.stage(level, p.plant());
        if (stage == null || !j.samePlant(level)) { hold(j); j.status = "CROP_MISSING"; return; }
        j.age = stage.age();
        if (!stage.mature()) {
            j.status = j.crop.suitable(level, p.soil(), w) ? "GROWING" : "CLIMATE";
            return;
        }
        if (!level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DOBLOCKDROPS)) {
            j.status = "DROPS_DISABLED";
            return;
        }
        if (!FieldCrop.room(chest)) { j.status = "NO_SPACE"; return; }
        if (j.phase == Phase.GROW) { j.stamp(chest, Phase.HARVEST); return; }
        if (j.route.approach(level, j, a.npc(), p.plant())) harvest(level, j, a);
    }

    private static void hold(Job j) {
        j.phase = Phase.HELD;
        j.status = "HELD";
    }

    private static FakePlayer adapter(ServerLevel level, FieldAccess a, Plot p) {
        UUID id = UUID.nameUUIDFromBytes(("frontier:field/" + p.farmer()).getBytes(StandardCharsets.UTF_8));
        var player = new FakePlayer(level, new GameProfile(id, "FrontierField"));
        player.setPos(a.npc().position());
        if (player.getAbilities().instabuild || !player.getInventory().isEmpty() || !player.mayBuild()
                || !level.mayInteract(player, p.soil()) || !level.mayInteract(player, p.plant())) return null;
        return player;
    }

    private static void recover(FakePlayer actor, Job j) {
        var inventory = actor.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.removeItemNoUpdate(i);
            if (!stack.isEmpty()) j.cargo.add(stack);
        }
    }

    private static void plant(ServerLevel level, Job j, FieldAccess a) throws ReflectiveOperationException {
        var actor = adapter(level, a, j.plot);
        if (actor == null) { j.status = "ACCESS"; return; }
        var pos = j.plot.soil();
        var hand = InteractionHand.MAIN_HAND;
        var before = j.cargo.getFirst().copy();
        hold(j);
        actor.setItemInHand(hand, j.cargo.removeFirst());
        try {
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, .4375, 0), Direction.UP, pos, false);
            actor.gameMode.useItemOn(actor, level, actor.getMainHandItem(), hand, hit);
        } finally {
            recover(actor, j);
        }
        var stage = j.crop.stage(level, pos.above());
        if (j.cargo.isEmpty() && stage != null && stage.age() == 0 && j.samePlant(level)) {
            j.age = stage.age();
            j.stamp(a.chest(), Phase.GROW);
        } else if (level.getBlockState(pos.above()).isAir() && j.cargo.size() == 1 && ItemStack.matches(before, j.cargo.getFirst())) {
            j.phase = Phase.PLANT;
            j.status = "CANCELLED";
        }
    }

    // Only the synchronous drops for this actor and block. Never scan nearby items or roll a second loot table.
    private record Capture(FakePlayer actor, BlockPos pos, List<BlockDropsEvent> events) {}
    private static final ThreadLocal<Capture> BREAK = new ThreadLocal<>();

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void drops(BlockDropsEvent event) {
        var c = BREAK.get();
        if (c != null && c.actor == event.getBreaker() && event.getLevel() == c.actor.level()
                && event.getPos().equals(c.pos)) c.events.add(event);
    }

    private static void harvest(ServerLevel level, Job j, FieldAccess a) {
        var actor = adapter(level, a, j.plot);
        if (actor == null || BREAK.get() != null) { j.status = "ACCESS"; return; }
        var pos = j.plot.plant();
        var state = level.getBlockState(pos);
        var be = level.getBlockEntity(pos);
        var c = new Capture(actor, pos, new ArrayList<>());
        hold(j);
        boolean broken;
        BREAK.set(c);
        try {
            broken = actor.gameMode.destroyBlock(pos);
        } finally {
            BREAK.remove();
            recover(actor, j);
        }
        if (!broken && c.events.isEmpty() && j.cargo.isEmpty() && level.getBlockState(pos) == state && level.getBlockEntity(pos) == be) {
            j.phase = Phase.HARVEST;
            j.status = "CANCELLED";
            return;
        }
        if (!broken || !level.getBlockState(pos).isAir() || c.events.size() != 1 || !j.cargo.isEmpty()) return;
        var event = c.events.getFirst();
        if (event.isCanceled() || event.getState() != state || event.getBlockEntity() != be) return;
        if (event.getDrops().isEmpty() || event.getDrops().size() > 64) return;
        for (ItemEntity item : event.getDrops()) {
            // Pack loot modifiers can add unrelated items (e.g. caterpillars). Leave them in the world.
            if (!j.crop.seed(item.getItem()) && !j.crop.food(item.getItem())) continue;
            if (level.getEntity(item.getUUID()) != item || !item.isAlive() || item.distanceToSqr(actor) > 9
                    || j.drops.stream().anyMatch(d -> d.id().equals(item.getUUID()))) return;
            j.drops.add(new FieldLedger.Drop(item.getUUID(), (CompoundTag) item.getItem().save(level.registryAccess())));
        }
        if (!j.drops.isEmpty()) j.stamp(a.chest(), Phase.PICKUP);
    }

    // Wait for the world's pickup delay. Never override ownership, cancellation or a merged/replaced stack.
    private static void pickup(ServerLevel level, Job j, FieldAccess a) {
        var actor = adapter(level, a, j.plot);
        if (actor == null) { j.status = "ACCESS"; return; }
        var pending = new ArrayList<ItemEntity>();
        for (var drop : j.drops) {
            if (!(level.getEntity(drop.id()) instanceof ItemEntity item) || !item.isAlive()
                    || item.distanceToSqr(actor) > 9 || item.getItem().isEmpty()
                    || !drop.matches(item.getUUID(), (CompoundTag) item.getItem().save(level.registryAccess()))) {
                hold(j);
                j.status = "DROP_CHANGED";
                return;
            }
            if (!a.npc().hasLineOfSight(item) || item.hasPickUpDelay() || item.getTarget() != null && !item.getTarget().equals(actor.getUUID())) {
                j.status = "WAIT_PICKUP";
                return;
            }
            pending.add(item);
        }
        hold(j);
        try {
            for (var item : pending) {
                item.playerTouch(actor);
                if (!item.isRemoved()) return;
            }
        } finally {
            recover(actor, j);
        }
        j.drops.clear();
        if (j.cargo.isEmpty() || !j.cargo.stream().allMatch(i -> j.crop.seed(i) || j.crop.food(i))) return;
        j.seeds = j.cargo.stream().filter(j.crop::seed).mapToInt(ItemStack::getCount).sum();
        j.food = j.cargo.stream().filter(j.crop::food).mapToInt(ItemStack::getCount).sum();
        j.stamp(a.chest(), Phase.RETURN);
    }
}
