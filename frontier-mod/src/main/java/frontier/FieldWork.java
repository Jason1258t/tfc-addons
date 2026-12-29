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

    public record PlanView(UUID order, int cycles, int completed, boolean done, List<View> plots) {}

    public static @Nullable PlanView planView(ServerLevel level, UUID farmer) {
        var book = FieldLedger.get(level);
        book.mutable();
        var job = book.jobs.get(farmer);
        return job == null ? null : job.plan.view();
    }

    private static View start(ServerPlayer owner, BlockPos core, UUID farmer, BlockPos soil, UUID order, boolean market) {
        return plan(owner, core, farmer, List.of(soil), 1, market, order).plots().getFirst();
    }

    static boolean stopHarvest(ServerPlayer owner,BlockPos core,UUID farmer,UUID order,BlockPos soil) {
        var level = owner.serverLevel();
        var book = FieldLedger.get(level);
        if (book.busy || book.quarantined()) return false;
        var first = book.jobs.get(farmer);
        if (first == null || !first.plot.core().equals(core) || !first.plot.order().equals(order)
                || !first.plot.owner().equals(owner.getUUID())) return false;
        var j = first.plan.beds.stream().filter(b -> b.plot.soil().equals(soil)).findFirst().orElse(null);
        if (j == null || !j.canStop()) return false;
        book.busy = true;
        try {
            var a = FieldAccess.check(level,j.plot,owner);
            if (a == null || !j.matches(a.chest().getPersistentData())) return false;
            TerritoryGuard.active(j.plot,level);
            j.finishHarvest(a.chest(),"STOPPED");
            book.setDirty();
            if (j.phase == Phase.DONE) j.route.stop();
            return true;
        } finally {
            book.busy = false;
        }
    }

    /** Annual harvest limit per bed. A living repeat crop is revisited based on its development. */
    public static PlanView plan(ServerPlayer owner, BlockPos core, UUID farmer, List<BlockPos> soils,
                                int cycles, boolean market, UUID order) {
        if (soils.isEmpty() || soils.size() > FarmPlan.MAX_PLOTS || cycles < 1 || cycles > FarmPlan.MAX_CYCLES)
            throw new IllegalArgumentException("Допустимо до 144 грядок по оснащению и 1–16 циклов");
        return begin(owner, core, farmer, soils, cycles, market, order, null, false, false, false);
    }

    public static PlanView adoptSowing(ServerPlayer owner, BlockPos core, UUID farmer, UUID order, boolean market) {
        return adoptSowing(owner,core,farmer,order,market,false);
    }

    static boolean canSellStrip(FieldCrop crop,int beds) {
        return crop==FieldCrop.CABBAGE && beds==6;
    }

    static PlanView adoptSowing(ServerPlayer owner,BlockPos core,UUID farmer,UUID order,boolean market,boolean surplus) {
        var lane = SowingJob.completed(owner.serverLevel(), order);
        if (surplus && (!market || !canSellStrip(lane.crop(),lane.total())))
            throw new IllegalArgumentException("Продажа излишков с полосы доступна только для капусты");
        if (!lane.owner().equals(owner.getUUID()) || !lane.core().equals(core) || !lane.farmer().equals(farmer))
            throw new IllegalArgumentException("Нет доступа к этому проходу сеялки");
        return begin(owner, core, farmer, SownStrip.soils(lane), 1, market, order, lane, false, false, surplus);
    }

    // A book quote runs the same soil, job, land and inventory guards without issuing a job or stamp.
    static PlanView fromBook(ServerPlayer owner,BlockPos core,UUID farmer,List<BlockPos> soils,int cycles,UUID order,
                             boolean preview,boolean preferGrain,boolean surplus) {
        return begin(owner,core,farmer,soils,cycles,surplus,order,null,preview,preferGrain,surplus);
    }

    private static PlanView begin(ServerPlayer owner, BlockPos core, UUID farmer, List<BlockPos> soils,
                                  int cycles, boolean market, UUID order, @Nullable SowingLane lane, boolean preview,boolean preferGrain,boolean surplus) {
        var level = owner.serverLevel();
        var book = FieldLedger.get(level);
        book.mutable();
        var town = SettlementService.context(owner, core, true).town();
        var resident = town.independent(farmer);
        if (resident == null || !owner.getUUID().equals(town.owner()) || order == null)
            throw new IllegalArgumentException("Нужны владелец и заселившийся самостоятельный фермер");
        var p = new Plot(order, town.id(), town.owner(), farmer, core.immutable(), BlockPos.of(resident.work()),
                soils.getFirst().immutable(), market);
        var a = FieldAccess.check(level, p, owner);
        if (a == null || book.busy) throw new IllegalArgumentException("Нет доступа к хозяйству или участку");
        var old = book.jobs.get(farmer);
        if (lane != null && (!p.town().equals(lane.town()) || !p.work().equals(lane.work())))
            throw new IllegalArgumentException("Хозяйство изменилось после сева");
        if (old != null && old.plan.drilled == (lane != null) && old.plan.preferGrain==preferGrain && old.plan.surplus==surplus && old.plan.same(p, soils, cycles)) return old.plan.view();
        if (lane==null) FieldCapacity.quote(a.chest(),List.of(),soils).require();
        if (Earthworks.blocks(level,farmer,soils::contains)) throw new IllegalStateException("Поле занято мелиорацией");
        if (SowingJob.busy(level, farmer) || soils.stream().anyMatch(pos -> SowingJob.reserved(level, pos)))
            throw new IllegalStateException("Фермер или участок заняты сеялкой");
        var data = a.chest().getPersistentData();
        if (old != null ? !old.matches(data) : data.contains("FrontierFieldOrder") || data.contains("FrontierFieldStep"))
            throw new IllegalStateException("Нет подтверждения прошлого цикла");
        var adopted = new ArrayList<Job>();
        for (var soil : soils) {
            var bed = p.at(soil);
            if (!bed.equals(p) && FieldAccess.check(level, bed, owner) == null)
                throw new IllegalArgumentException("Нет доступа к грядке " + soil.toShortString());
            if (!level.hasChunksAt(soil.offset(-4,-1,-4), soil.offset(4,1,4)))
                throw new IllegalArgumentException("Нужна загруженная грядка " + soil.toShortString());
            try {
                if (lane != null) {
                    adopted.add(SownStrip.inspect(level, bed, lane.crop()));
                    continue;
                }
                if (!level.getBlockState(bed.plant()).isAir())
                    throw new IllegalArgumentException("Нужна свободная грядка " + soil.toShortString());
                var weather = FieldCrop.measure(level, soil);
                if (weather == null)
                    throw new IllegalArgumentException("Нужна пашня TFC " + soil.toShortString());
                if (!Earthworks.allows(level,farmer,soil,weather.hydration()))
                    throw new IllegalArgumentException("Влажность "+weather.hydration()+"% вне границ на "+soil.toShortString());
            } catch (ReflectiveOperationException | LinkageError incompatible) {
                throw new IllegalStateException("Недоступны данные TFC", incompatible);
            }
        }
        var land=Territory.get(level);
        // A book order can span distinct, already registered parcels. Never merge titles
        // or silently extend an existing parcel to include an unclaimed bed.
        boolean registered=lane==null && soils.stream().allMatch(pos->land.at(pos)!=null);
        if (registered) for (var soil:soils)
            if (land.field(p.town(),p.owner(),farmer,List.of(soil),null,false)==null)
                throw new IllegalArgumentException("Проверьте границы каждого поля");
        var existing=registered?land.at(soils.getFirst()).id():land.field(p.town(),p.owner(),farmer,soils,null,false);
        if (lane!=null && existing==null) throw new IllegalArgumentException("Нужно сверить участок посева");
        var plan = lane == null ? FarmPlan.create(p, soils, cycles) : new FarmPlan(adopted, 1, true);
        plan.preferGrain=preferGrain;
        plan.surplus=surplus;
        if (preview) {
            book.checkAvailable(plan);
            return plan.view();
        }
        var job = book.register(plan, () -> {
            if (existing==null) land.field(p.town(),p.owner(),farmer,soils,null,true);
        });
        job.stamp(a.chest(), job.phase);
        return job.plan.view();
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 20 != 0) return;
        var book = FieldLedger.get(level);
        if (book.quarantined() || book.busy) return;
        var active = book.jobs.values().stream().filter(j -> j.plan.runnable()).toList();
        if (active.isEmpty()) return;
        var job = active.get(Math.floorMod(level.getGameTime() / 20, active.size())).plan.next();
        book.busy = true;
        var before = job.view();
        var forecast = job.forecast;
        try {
            step(level, job);
        } catch (RuntimeException | ReflectiveOperationException | LinkageError failure) {
            job.status = job.phase == Phase.HELD ? "HELD" : "UNAVAILABLE";
            if (!before.status().equals(job.status))
                LoggerFactory.getLogger("frontier").warn("Field order {} {}", job.plot.order(), job.status, failure);
        } finally {
            book.busy = false;
            if (!"MOVING".equals(job.status)) job.route.stop();
            if (!before.equals(job.view()) || !forecast.equals(job.forecast)) book.setDirty();
        }
    }

    private static void step(ServerLevel level, Job j) throws ReflectiveOperationException {
        var p = j.plot;
        var owner = level.players().stream().filter(o -> p.owner().equals(o.getUUID())).findFirst().orElse(null);
        var a = FieldAccess.check(level, p, owner);
        if (a == null || !j.matches(a.chest().getPersistentData())) { j.status = "ACCESS"; return; }
        TerritoryGuard.active(p,level);
        var chest = a.chest();
        if (j.canStop()) {
            String reason = FieldFruits.rootLoss(level,j);
            if (reason != null) {
                j.finishHarvest(chest,reason);
                FieldLedger.get(level).setDirty();
                if (j.phase == Phase.DONE) return;
            }
        }
        if (j.phase == Phase.PICKUP) {
            if (j.route.approach(level, j, a.npc(), p.plant())) pickup(level, j, a);
            return;
        }
        if (j.phase == Phase.RETURN || j.phase == Phase.RESTOCK) {
            var task = j.phase;
            if (!j.route.approach(level, j, a.npc(), p.work())) return;
            boolean list=p.market() && (task==Phase.RETURN || !j.plan.surplus);
            if (list && j.plan.surplus && j.crop.marketable) {
                try {
                    // Keep the staging slot free for a different crop while this one is still on sale.
                    list=FarmMarket.views(level,p.farmer()).stream().noneMatch(v->j.crop.food(v.stock()));
                } catch (IllegalStateException disputed) {list=false;}
            }
            hold(j);
            if (!j.crop.deposit(level,chest,j.cargo,list,j.plan.surplus)) {
                j.phase = task;
                j.status = "NO_SPACE";
                return;
            }
            j.cargo.clear();
            if (task == Phase.RESTOCK) {
                j.crop = null;
                j.stamp(chest, Phase.SCOUT);
            } else {
                j.stamp(chest, j.deposited());
                // Never put forecasting between moving the cargo and committing the delivery.
                if (j.canStop()) refresh(level,j,a,owner);
            }
            return;
        }
        if (!level.hasChunksAt(p.soil().offset(-4,-1,-4), p.soil().offset(4,1,4))) { j.status = "UNLOADED"; return; }
        if (j.plan.drilled && (!SownStrip.matches(level, p) || !j.samePlant(level))) {
            j.stamp(chest, Phase.SKIPPED);
            return;
        }
        // Finish a carry and save standing crops even when an implement breaks.
        if (!j.plan.drilled && (j.phase==Phase.SCOUT || j.phase==Phase.FETCH)
                && j.plan.beds.size()>FieldCapacity.quote(chest,List.of(),List.of()).bedLimit()) {
            j.status="CAPACITY";
            return;
        }
        if (j.phase == Phase.SCOUT && !j.route.approach(level, j, a.npc(), p.soil())) return;
        var w = FieldCrop.measure(level, p.soil());
        if (w == null) { pause(j, a, "SOIL"); return; }
        j.hydration = w.hydration();
        j.temperature = w.temperature();
        boolean inRange = Earthworks.allows(level,p.farmer(),p.soil(),w.hydration());
        if (j.phase == Phase.SCOUT || j.phase == Phase.FETCH || j.phase == Phase.PLANT) {
            if (!inRange) { pause(j,a,"HYDRATION"); return; }
            if (!level.getBlockState(p.plant()).isAir()) { pause(j, a, "OCCUPIED"); return; }
            if (j.phase == Phase.PLANT) {
                var obstacle=FieldFruits.obstacle(level,j,owner,j.crop,a);
                if (obstacle!=null) {pause(j,a,obstacle);return;}
                if (!j.crop.suitable(level, p.soil(), w)) { pause(j, a, "CLIMATE"); return; }
                if (j.route.approach(level, j, a.npc(), p.soil())) plant(level, j, a, owner);
                return;
            }
            var crops = FieldCrop.values();
            int[] stock = new int[crops.length];
            CropOutlook outlook=null;
            var estimates=new CropOutlook.Estimate[crops.length];
            boolean hasSeed = false;
            j.forecast="";
            String blocked=null;
            for (var crop : crops) {
                boolean available = crop.seedSlot(chest) >= 0;
                hasSeed |= available;
                boolean suitable=available && crop.suitable(level,p.soil(),w);
                String obstacle=suitable?FieldFruits.obstacle(level,j,owner,crop,a):null;
                if (obstacle!=null) blocked=obstacle;
                if (suitable && obstacle==null) {
                    if (outlook==null) outlook=new CropOutlook(level,p,owner);
                    var estimate=estimates[crop.ordinal()]=outlook.assess(crop,0);
                    if (!estimate.possible()) {
                        suitable=false;
                        if (j.forecast.isEmpty() || estimate.risk()) {
                            blocked=estimate.risk()?"WEATHER":"FORECAST";
                            j.forecast=estimate.note();
                        }
                    }
                }
                stock[crop.ordinal()] = suitable && obstacle==null ? crop.stock(chest) + j.plan.growing(crop) : -1;
            }
            j.crop = FieldCrop.choose(j.plan.preferGrain && Earthworks.grain(level,p.farmer(),p.soil()),stock);
            if (j.crop == null) { j.status = blocked!=null?blocked:hasSeed ? "CLIMATE" : "NO_SEED"; return; }
            j.forecast=estimates[j.crop.ordinal()].note();
            if (j.phase == Phase.SCOUT) { j.stamp(chest, Phase.FETCH); return; }
            if (!j.route.approach(level, j, a.npc(), p.work())) return;
            hold(j);
            var seed = chest.removeItem(j.crop.seedSlot(chest), 1);
            if (!seed.isEmpty()) j.cargo.add(seed);
            if (!j.crop.seed(seed) || seed.getCount()!=1) return;
            if (j.crop==FieldCrop.TOMATO) {
                int slot=FieldCrop.supportSlot(chest,level.registryAccess());
                if (slot<0) return;
                var stick=chest.removeItem(slot,1);
                if (!stick.isEmpty()) j.cargo.add(stick);
                if (!FieldCrop.support(stick,level.registryAccess()) || stick.getCount()!=1) return;
            }
            j.stamp(chest,Phase.PLANT);
            return;
        }
        var stage = j.crop.stage(level, p.plant());
        if (stage == null || !j.samePlant(level)) { hold(j); j.status = "CROP_MISSING"; return; }
        j.age = stage.age();
        if (!stage.mature() && !j.plan.drilled && (j.crop!=FieldCrop.PUMPKIN || PumpkinFruit.find(level,p)==null)) {
            if (j.reviewedDay!=FieldMoisture.now()/CropOutlook.DAY) refresh(level,j,a,owner);
            if (j.phase==Phase.DONE) return;
        }
        if (j.crop!=FieldCrop.PUMPKIN && !stage.mature()) {
            j.status = !inRange ? "HYDRATION" : j.crop.suitable(level, p.soil(), w) ? "GROWING" : "CLIMATE";
            return;
        }
        if (!level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DOBLOCKDROPS)) {
            j.status = "DROPS_DISABLED";
            return;
        }
        if (!FieldCrop.room(chest)) { j.status = "NO_SPACE"; return; }
        if (j.crop==FieldCrop.PUMPKIN) {FieldFruits.collect(level,j,a,owner);return;}
        if (j.phase == Phase.GROW) { j.stamp(chest, Phase.HARVEST); return; }
        if (j.crop==FieldCrop.TOMATO) {FieldFruits.pick(level,j,a,owner);return;}
        if (j.route.approach(level, j, a.npc(), p.plant())) harvest(level, j, a);
    }

    private static void refresh(ServerLevel level,Job j,FieldAccess a,ServerPlayer owner) {
        try {
            var p=j.plot;
            if (!level.hasChunksAt(p.soil().offset(-4,-1,-4),p.soil().offset(4,1,4))) return;
            var stage=j.crop.stage(level,p.plant());
            if (stage==null || !j.samePlant(level) || stage.mature()
                    || j.crop==FieldCrop.PUMPKIN && PumpkinFruit.find(level,p)!=null) return;
            j.reviewedDay=FieldMoisture.now()/CropOutlook.DAY;
            var estimate=new CropOutlook(level,p,owner).assess(j.crop,stage.growth());
            j.forecast=estimate.note();
            if (j.canStop()) {
                if (estimate.possible()) {
                    j.harvestDue=estimate.due();
                    j.stamp(a.chest(),j.phase);
                    FieldLedger.get(level).setDirty();
                } else if (estimate.risk() && j.harvests>0) j.finishHarvest(a.chest(),"WEATHER");
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            j.forecast=CropOutlook.Estimate.unknown().note();
        }
    }

    private static void pause(Job j, FieldAccess a, String status) {
        // If a planted slot became unsuitable in transit, return the actual seed before taking another.
        if (j.phase == Phase.PLANT && (j.plan.grouped() || j.crop.repeating()
                || status.equals("WEATHER") || status.equals("FORECAST"))) j.stamp(a.chest(), Phase.RESTOCK);
        j.status = status;
    }

    static void hold(Job j) {
        j.phase = Phase.HELD;
        j.status = "HELD";
    }

    static UUID adapterId(UUID farmer) {
        return UUID.nameUUIDFromBytes(("frontier:field/" + farmer).getBytes(StandardCharsets.UTF_8));
    }

    static FakePlayer adapter(ServerLevel level, FieldAccess a, Plot p) {
        UUID id = adapterId(p.farmer());
        var player = new FakePlayer(level, new GameProfile(id, "FrontierField"));
        player.setPos(a.npc().position());
        if (player.getAbilities().instabuild || !player.getInventory().isEmpty() || !player.mayBuild()
                || !level.mayInteract(player, p.soil()) || !level.mayInteract(player, p.plant())) return null;
        return player;
    }

    static void recover(FakePlayer actor, Job j) {
        var inventory = actor.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.removeItemNoUpdate(i);
            if (!stack.isEmpty()) j.cargo.add(stack);
        }
    }

    private static void plant(ServerLevel level, Job j, FieldAccess a, ServerPlayer owner) throws ReflectiveOperationException {
        var actor = adapter(level, a, j.plot);
        if (actor == null) { j.status = "ACCESS"; return; }
        var pos = j.plot.soil();
        var hand = InteractionHand.MAIN_HAND;
        var estimate=new CropOutlook(level,j.plot,owner).assess(j.crop,0);
        j.forecast=estimate.note();
        if (!estimate.possible()) { pause(j,a,estimate.risk()?"WEATHER":"FORECAST"); return; }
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
        if (stage != null && stage.age() == 0 && j.samePlant(level)) {
            if (j.crop==FieldCrop.TOMATO && !FieldFruits.stake(level,j,actor)) return;
            if (!j.cargo.isEmpty()) return;
            if (j.crop==FieldCrop.PUMPKIN && !PumpkinFruit.markStem(level,j.plot)) return;
            j.age = stage.age();
            j.harvestDue = j.crop.repeating()?estimate.due():0;
            j.reviewedDay = FieldMoisture.now()/CropOutlook.DAY;
            j.stamp(a.chest(), Phase.GROW);
        } else if (level.getBlockState(pos.above()).isAir() && j.cargo.size() == (j.crop==FieldCrop.TOMATO?2:1)
                && ItemStack.matches(before,j.cargo.getLast())) {
            if (j.crop==FieldCrop.TOMATO) j.cargo.addFirst(j.cargo.removeLast());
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
