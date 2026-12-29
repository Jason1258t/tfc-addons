package frontier;

import frontier.SettlementService.Context;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import static frontier.Territory.require;

/** A dairy team retained at the farm between signed trips. HUGE barrels travel on the external rack, never in the
 * filtered cart inventory. Only the entity's rack owns items. The journal is a comparison key. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class MilkCart {
    static final String RACK="FrontierMilkRack";
    private static final String LEAD="FrontierMilkLead";
    private static final String CHANGED="Сверьте номер упряжки и состав молочной партии";
    private static final String ROAD="Освободите прямую полосу от крана до места разгрузки";
    private static final String PAIR="Поставьте одну свободную лошадь и пустую грузовую повозку на полосе у крана";

    record Plan(UUID owner,BlockPos tap,BlockPos work,UUID horse,UUID cart,Direction side,int count) {
        Plan {
            tap=tap.immutable();
            work=work.immutable();
            require(!owner.equals(LandBook.NONE) && !horse.equals(LandBook.NONE) && !cart.equals(LandBook.NONE)
                    && !horse.equals(cart) && count>=1 && count<=3 && side.getAxis().isHorizontal()
                    && side.getAxis()!=heading(tap,work).getAxis(),PAIR);
        }
        Direction forward() {return heading(tap,work);}
        int length() {return tap.distManhattan(work);}
        BlockPos loading() {return tap.relative(side);}
        BlockPos unloading() {return work.relative(side);}
        BlockPos dock() {return tap.relative(side,3);}
        BlockPos hitch() {return dock().relative(forward(),2);}
        boolean aligned(Vec3 cartPosition,Vec3 horsePosition) {
            var base=Vec3.atBottomCenterOf(dock());
            var axle=cartPosition.subtract(base);
            var lead=horsePosition.subtract(base);
            double x=along(axle,forward()),h=along(lead,forward());
            return Math.abs(along(axle,side))<=.45 && Math.abs(along(lead,side))<=.45
                    && Math.abs(axle.y)<=.3 && Math.abs(lead.y)<=.3 && x>=-.7 && x<=length()+.7
                    && h>=x+.8 && h<=x+3.5;
        }
    }
    private static Direction heading(BlockPos a,BlockPos z) {
        int length=a.distManhattan(z);
        require(a.getY()==z.getY() && length>=6 && length<=32 && (a.getX()==z.getX() || a.getZ()==z.getZ()),
                "Кран и точка разгрузки нужны на одной прямой, на одном уровне, через 6–32 блока");
        if (a.getX()!=z.getX()) return a.getX()<z.getX()?Direction.EAST:Direction.WEST;
        return a.getZ()<z.getZ()?Direction.SOUTH:Direction.NORTH;
    }
    private enum Phase { RESERVED, CARRYING, PARKED, EMPTY, RELEASED, HELD, RETURNING, HOME }
    private final UUID order;
    private Plan plan;
    private long cycle;
    // Unload, drain and refasten are one synchronous visit. A broken visit cannot recreate items.
    private List<ItemStack> issued=List.of();
    private ListTag sealed=new ListTag();
    private Phase phase=Phase.RESERVED;
    private ListTag manifest=new ListTag();
    private String reason="";
    private long driven=Long.MIN_VALUE;

    MilkCart(UUID order,Plan plan) {
        require(!LandBook.NONE.equals(order),CHANGED);
        this.order=order;
        this.plan=plan;
    }
    UUID order() {return order;}
    Plan plan() {return plan;}
    boolean reserved() {return phase==Phase.RESERVED;}
    boolean loaded() {return phase==Phase.CARRYING || phase==Phase.PARKED;}
    boolean parked() {return phase==Phase.PARKED;}
    boolean returning() {return phase==Phase.RETURNING;}
    boolean home() {return phase==Phase.HOME;}
    boolean held() {return phase==Phase.HELD;}
    String reason() {return reason;}
    private UUID team() {return UUID.nameUUIDFromBytes(("frontier:milk/"+order).getBytes(StandardCharsets.UTF_8));}
    private boolean waitFor(String issue) {reason=issue;return false;}

    private record Team(AbstractHorse horse,Entity cart) {}
    private static boolean supply(Entity e) {
        return e instanceof ContainerEntity && BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString()
                .startsWith("tfcastikorcarts:supply_cart/");
    }
    private static boolean free(Entity e) {
        if (!supply(e) || !e.isAlive() || e.isPassenger() || e.isVehicle() || e.isOnFire() || e.isInWaterOrBubble()) return false;
        var container=(ContainerEntity)e;
        if (container.getLootTable()!=null || container.getContainerSize()==0) return false;
        for (int i=0;i<container.getContainerSize();i++) if (!container.getItem(i).isEmpty()) return false;
        return true;
    }
    private static boolean near(Entity e,BlockPos p) {
        return e.distanceToSqr(Vec3.atBottomCenterOf(p))<=.64;
    }
    private static Team find(ServerLevel l,Plan p) {
        if (!(l.getEntity(p.horse) instanceof AbstractHorse h) || !h.isAlive()) return null;
        var cart=l.getEntity(p.cart);
        return free(cart)?new Team(h,cart):null;
    }
    private static boolean clear(Context c,BlockPos origin,Direction forward,Direction side,int first,int last) {
        var l=c.level();
        var points=new ArrayList<BlockPos>();
        for (int step=first;step<=last;step++) for (int i=1;i<=4;i++) {
            var p=origin.relative(forward,step).relative(side,i);
            if (!DairyAccess.site(c,p) || !l.getBlockState(p.below()).isFaceSturdy(l,p.below(),Direction.UP)
                    || !l.isEmptyBlock(p) || !l.isEmptyBlock(p.above()) || !l.isEmptyBlock(p.above(2))) return false;
            points.add(p);
        }
        return CourierAccess.permitted(l,c.actor(),points.toArray(BlockPos[]::new));
    }
    private static boolean allowed(Context c,Entity npc,AbstractHorse horse,Entity cart) {
        var owner=c.actor();
        return c.level().getServer().isSameThread() && DairyAccess.site(c,horse.blockPosition())
                && DairyAccess.site(c,cart.blockPosition())
                && DairyAccess.permissions(c.level(),owner,npc,horse,horse.blockPosition())
                && DairyAccess.permissions(c.level(),owner,npc,cart,cart.blockPosition());
    }

    static Plan quote(Context c,BlockPos tap,BlockPos work,int count) {
        var forward=heading(tap,work);
        var l=c.level();
        require(DairyAccess.site(c,tap) && DairyAccess.site(c,work),ROAD);
        Plan result=null;
        for (var side:new Direction[]{forward.getClockWise(),forward.getCounterClockWise()}) {
            var dock=tap.relative(side,3);
            var hitch=dock.relative(forward,2);
            if (!l.hasChunkAt(dock) || !l.hasChunkAt(hitch)) continue;
            var carts=l.getEntitiesOfClass(Entity.class,new AABB(dock),e->supply(e) && near(e,dock));
            var horses=l.getEntitiesOfClass(AbstractHorse.class,new AABB(hitch),h->near(h,hitch));
            if (carts.isEmpty() || horses.isEmpty()) continue;
            require(result==null && carts.size()==1 && horses.size()==1,PAIR);
            var cart=carts.getFirst();
            var horse=horses.getFirst();
            require(free(cart) && !cart.getPersistentData().contains(RACK) && !horse.getPersistentData().contains(LEAD)
                    && HorseTeam.canClaim(c.actor(),horse,cart,hitch) && allowed(c,null,horse,cart),PAIR);
            require(clear(c,tap,forward,side,-1,tap.distManhattan(work)+4),ROAD);
            result=new Plan(c.actor().getUUID(),tap,work,horse.getUUID(),cart.getUUID(),side,count);
            require(result.aligned(cart.position(),horse.position()),PAIR);
        }
        require(result!=null,PAIR);
        return result;
    }

    static MilkCart claim(Context c,UUID order,Plan expected) {
        require(expected.equals(quote(c,expected.tap,expected.work,expected.count)),CHANGED);
        var run=new MilkCart(order,expected);
        var t=find(c.level(),expected);
        require(t!=null && HorseTeam.claim(c.actor(),run.team(),t.horse,t.cart,expected.hitch()),PAIR);
        t.horse.getPersistentData().putUUID(LEAD,order);
        t.cart.getPersistentData().put(RACK,run.rack());
        return run;
    }

    private static double along(Vec3 delta,Direction d) {return delta.x*d.getStepX()+delta.z*d.getStepZ();}
    private double offset(Entity cart) {
        return along(cart.position().subtract(Vec3.atBottomCenterOf(plan.dock())),plan.forward());
    }
    BlockPos escort(ServerLevel l) {
        var cart=l.getEntity(plan.cart);
        return cart==null?plan.loading():escortAt(offset(cart));
    }

    BlockPos escortAt(double axle) {
        if (home() || !loaded() && !returning()) return plan.loading();
        if (parked()) return plan.unloading();
        int target=returning()?(int)Math.ceil(axle)-2:(int)Math.floor(axle)+2;
        return plan.loading().relative(plan.forward(),Math.clamp(target,0,plan.length()));
    }

    private Team team(ServerLevel l) {
        var t=find(l,plan);
        if (t==null || !t.horse.getPersistentData().hasUUID(LEAD) || !order.equals(t.horse.getPersistentData().getUUID(LEAD))
                || !HorseTeam.secureFreight(team(),plan.owner,t.horse,t.cart,plan.hitch(),plan.forward())) {
            waitFor(PAIR);
            return null;
        }
        if (!rack().equals(t.cart.getPersistentData().get(RACK))) {
            waitFor(CHANGED);
            return null;
        }
        return t;
    }

    private Team secure(Context c,Entity npc) {
        if (!plan.owner.equals(c.actor().getUUID())) {
            waitFor(PAIR);
            return null;
        }
        var t=team(c.level());
        if (t==null) return null;
        if (!allowed(c,npc,t.horse,t.cart) || !DairyAccess.site(c,plan.tap)
                || !(returning() || phase==Phase.EMPTY) && !DairyAccess.site(c,plan.work)) {
            waitFor(PAIR);
            return null;
        }
        // Attach the drained barrels before asking whether the lane behind us is open.
        // An obstacle behind a stopped cart must pause the drive, not strand a completed pour.
        var motion=returning()?CourierJob.Phase.RETURNING
                :phase==Phase.EMPTY?CourierJob.Phase.RESERVED:CourierJob.Phase.CARRYING;
        var span=FreightOrder.span(motion,plan.length(),offset(t.cart),offset(t.horse));
        if (!plan.aligned(t.cart.position(),t.horse.position())
                || !clear(c,plan.tap,plan.forward(),plan.side,span.first(),span.last())) {
            waitFor(ROAD);
            return null;
        }
        reason="";
        return t;
    }

    boolean ready(Context c) {
        if (phase!=Phase.RESERVED) return false;
        var t=secure(c,null);
        return t!=null && near(t.cart,plan.dock()) && clear(c,plan.tap,plan.forward(),plan.side,-1,plan.length()+4);
    }

    private static boolean present(Context c,Entity npc) {
        return npc!=null && npc.isAlive() && !npc.isPassenger() && npc.onGround()
                && c.level().getEntity(npc.getUUID())==npc && DairyAccess.site(c,npc.blockPosition());
    }

    private boolean beside(Context c,Entity npc,Entity cart,BlockPos endpoint) {
        if (!present(c,npc) || !near(cart,endpoint.relative(plan.side,3)) || npc.distanceToSqr(cart)>9
                || npc.distanceToSqr(Vec3.atCenterOf(endpoint))>9) return waitFor("Сыровар должен подойти к повозке");
        var hit=c.level().clip(new ClipContext(npc.getEyePosition(),cart.getBoundingBox().getCenter(),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,npc));
        return hit.getType()==HitResult.Type.MISS || waitFor("Освободите подход к повозке");
    }

    boolean canLoad(Context c,Entity npc) {
        if (phase!=Phase.RESERVED || !ready(c)) return false;
        var t=secure(c,npc);
        return t!=null && beside(c,npc,t.cart,plan.tap);
    }

    boolean load(Context c,Entity npc,List<ItemStack> cargo) {
        if (!canLoad(c,npc)) return false;
        var t=find(c.level(),plan);
        return t!=null && pack(t.cart.getPersistentData(),cargo,c.level().registryAccess());
    }

    boolean advance(Context c,Entity npc) {
        if (home()) return plan.owner.equals(c.actor().getUUID()) && hold(c.level());
        boolean reverse=returning();
        if (!loaded() && !reverse || !present(c,npc)) return waitFor("Ждём сыровара");
        var t=secure(c,npc);
        if (t==null) return false;
        var cart=t.cart;
        var direction=reverse?plan.forward().getOpposite():plan.forward();
        if (parked() || (reverse?offset(cart):plan.length()-offset(cart))<=.25) {
            if (reverse?!atDock(t):!near(cart,plan.work.relative(plan.side,3))) return waitFor("Проверьте стоянку у крана");
            phase=reverse?Phase.HOME:Phase.PARKED;
            return true;
        }
        if (npc.distanceToSqr(cart)>25 || along(npc.position().subtract(cart.position()),direction) < -2.5)
            return waitFor("Сыровар должен сопровождать повозку");
        long tick=c.level().getGameTime();
        if (tick!=driven) {
            driven=tick;
            if (!HorseTeam.drive(team(),t.horse,cart,plan.forward(),reverse)) return waitFor("Проверьте упряжку");
        }
        return false;
    }

    List<ItemStack> unload(Context c,Entity npc) {
        if (!parked()) return List.of();
        var t=secure(c,npc);
        if (t==null || !beside(c,npc,t.cart,plan.work)) return List.of();
        return unpack(t.cart.getPersistentData(),c.level().registryAccess());
    }

    boolean back(Context c,Entity npc,List<ItemStack> empties) {
        if (phase!=Phase.EMPTY) return false;
        var t=secure(c,npc);
        return t!=null && beside(c,npc,t.cart,plan.work)
                && repack(t.cart.getPersistentData(),empties,c.level().registryAccess());
    }

    private boolean atDock(Team t) {
        return near(t.cart,plan.dock()) && near(t.horse,plan.hitch()) && plan.aligned(t.cart.position(),t.horse.position());
    }

    /** Restore the transient harness goal only after Astikor itself has restored the signed pairing. */
    boolean hold(ServerLevel l) {
        if (!home()) return false;
        var t=team(l);
        return t!=null && atDock(t);
    }

    boolean available(Context c) {
        if (!home()) return false;
        var t=secure(c,null);
        return t!=null && atDock(t) && clear(c,plan.tap,plan.forward(),plan.side,-1,plan.length()+4)
                && contents(t.cart.getPersistentData(),c.level().registryAccess()).size()==plan.count;
    }

    List<ItemStack> collect(Context c,Entity npc) {
        if (!available(c)) return List.of();
        var t=secure(c,npc);
        if (t==null || !beside(c,npc,t.cart,plan.tap)) return List.of();
        return takeHome(t.cart.getPersistentData(),c.level().registryAccess());
    }

    /** The owner can recover the barrels even if the old destination no longer exists. */
    boolean unpark(Context c) {
        var actor=c.actor();
        if (!home() || !actor.getUUID().equals(plan.owner) || !actor.getMainHandItem().isEmpty()
                || !actor.isShiftKeyDown() || actor.isPassenger()) return false;
        var t=team(c.level());
        if (t==null || !atDock(t) || !allowed(c,null,t.horse,t.cart)
                || actor.distanceToSqr(t.cart)>9 || !actor.hasLineOfSight(t.cart)) return false;
        var removed=takeOne(t.cart.getPersistentData(),c.level().registryAccess(),
                ()->HorseTeam.release(team(),t.horse,t.cart));
        if (removed.isEmpty()) return false;
        if (!home()) t.horse.getPersistentData().remove(LEAD);
        actor.setItemInHand(InteractionHand.MAIN_HAND,removed);
        return true;
    }

    boolean release(ServerLevel l) {
        if (phase==Phase.RELEASED) return true;
        if (phase!=Phase.EMPTY && phase!=Phase.RESERVED) return false;
        var t=find(l,plan);
        if (t==null || !rack().equals(t.cart.getPersistentData().get(RACK))
                || !t.horse.getPersistentData().hasUUID(LEAD) || !order.equals(t.horse.getPersistentData().getUUID(LEAD))
                || !HorseTeam.release(team(),t.horse,t.cart)) return false;
        t.cart.getPersistentData().remove(RACK);
        t.horse.getPersistentData().remove(LEAD);
        phase=Phase.RELEASED;
        return true;
    }

    private CompoundTag rack() {
        var t=new CompoundTag();
        t.putUUID("Order",order);
        t.putUUID("Owner",plan.owner);
        t.putUUID("Cart",plan.cart);
        t.putUUID("Horse",plan.horse);
        t.putLong("Tap",plan.tap.asLong());
        t.putLong("Work",plan.work.asLong());
        t.putString("Side",plan.side.name());
        t.putInt("Count",plan.count);
        if (cycle>0) t.putLong("Cycle",cycle);
        t.put("Items",manifest.copy());
        return t;
    }

    CompoundTag save() {
        var t=rack();
        t.putString("Phase",phase.name());
        return t;
    }

    static MilkCart read(CompoundTag t) {
        require(t.hasUUID("Owner") && t.hasUUID("Horse") && t.hasUUID("Cart") && t.hasUUID("Order")
                && t.contains("Work",CompoundTag.TAG_LONG) && t.contains("Tap",CompoundTag.TAG_LONG),CHANGED);
        var plan=new Plan(t.getUUID("Owner"),BlockPos.of(t.getLong("Tap")),BlockPos.of(t.getLong("Work")),
                t.getUUID("Horse"),t.getUUID("Cart"),Direction.valueOf(t.getString("Side")),t.getInt("Count"));
        var run=new MilkCart(t.getUUID("Order"),plan);
        run.phase=Phase.valueOf(t.getString("Phase"));
        run.cycle=t.getLong("Cycle");
        run.manifest=t.getList("Items",CompoundTag.TAG_COMPOUND).copy();
        boolean empties=run.returning() || run.home();
        require(t.equals(run.save()) && (run.loaded() || empties?run.manifest.size()==plan.count:run.held() || run.manifest.isEmpty())
                && run.manifest.size()<=plan.count,CHANGED);
        for (var item:run.manifest) require(barrel((CompoundTag)item,plan.count,empties),CHANGED);
        return run;
    }

    private static boolean barrel(CompoundTag stack,int count,boolean empty) {
        if (!"tfc:wood/barrel/oak".equals(stack.getString("id")) || stack.getInt("count")!=1) return false;
        var patch=stack.getCompound("components");
        if (patch.size()!=(patch.contains("minecraft:max_stack_size")?2:1)
                || patch.contains("minecraft:max_stack_size") && patch.getInt("minecraft:max_stack_size")!=1) return false;
        var c=patch.getCompound("tfc:barrel");
        if (!c.contains("sealedTick",CompoundTag.TAG_LONG) || c.getLong("sealedTick")<0
                || c.contains("recipeTick") && c.getLong("recipeTick")!=-1) return false;
        var slots=c.getList("items",CompoundTag.TAG_COMPOUND);
        if ((slots.size()!=3 && slots.size()!=1) || !slots.stream().allMatch(s->((CompoundTag)s).isEmpty())) return false;
        if (!c.contains("fluid",CompoundTag.TAG_COMPOUND)) return false;
        var milk=c.getCompound("fluid");
        if (empty) return milk.isEmpty() && patch.getInt("minecraft:max_stack_size")==1;
        int amount=milk.getInt("amount");
        return milk.size()==2 && "minecraft:milk".equals(milk.getString("id"))
                && amount>0 && amount<=10000 && amount%2000==0 && (count==1 || amount==10000);
    }

    boolean pack(CompoundTag data,List<ItemStack> cargo,HolderLookup.Provider lookup) {
        if (phase!=Phase.RESERVED || cargo.size()!=plan.count || !rack().equals(data.get(RACK))) return false;
        var images=new ListTag();
        for (var item:cargo) {
            if (item.getCount()!=1 || cargo.stream().filter(s->s==item).count()!=1) return false;
            var image=(CompoundTag)item.save(lookup);
            if (!barrel(image,plan.count,false)) return waitFor("Сверьте полные дубовые бочки с молоком");
            images.add(image);
        }
        phase=Phase.HELD;
        manifest=images;
        data.put(RACK,rack());
        for (var item:cargo) item.shrink(1);
        phase=Phase.CARRYING;
        return true;
    }

    List<ItemStack> unpack(CompoundTag data,HolderLookup.Provider lookup) {
        if (!parked()) return List.of();
        issued=contents(data,lookup);
        if (issued.isEmpty()) return List.of();
        sealed=manifest;
        phase=Phase.HELD;
        manifest=new ListTag();
        data.put(RACK,rack());
        phase=Phase.EMPTY;
        return issued;
    }

    boolean repack(CompoundTag data,List<ItemStack> cargo,HolderLookup.Provider lookup) {
        if (phase!=Phase.EMPTY || cargo.size()!=plan.count || issued.size()!=plan.count
                || !rack().equals(data.get(RACK))) return false;
        var images=new ListTag();
        for (int i=0;i<plan.count;i++) {
            var item=cargo.get(i);
            if (item!=issued.get(i) || item.getCount()!=1) return false;
            var expected=sealed.getCompound(i).copy();
            expected.getCompound("components").getCompound("tfc:barrel").put("fluid",new CompoundTag());
            var image=(CompoundTag)item.save(lookup);
            if (!expected.equals(image) || !barrel(image,plan.count,true)) return false;
            images.add(image);
        }
        phase=Phase.HELD;
        manifest=images;
        data.put(RACK,rack());
        for (var item:cargo) item.shrink(1);
        issued=List.of();
        sealed=new ListTag();
        phase=Phase.RETURNING;
        return true;
    }

    private List<ItemStack> contents(CompoundTag data,HolderLookup.Provider lookup) {
        if (!rack().equals(data.get(RACK))) return List.of();
        var cargo=new ArrayList<ItemStack>();
        // Decode the actual rack contents only, never the copy retained by the order.
        var items=data.getCompound(RACK).getList("Items",CompoundTag.TAG_COMPOUND);
        for (var image:items) {
            var stack=ItemStack.parse(lookup,image.copy()).orElse(ItemStack.EMPTY);
            if (stack.getCount()!=1 || !image.equals(stack.save(lookup))) return List.of();
            cargo.add(stack);
        }
        return List.copyOf(cargo);
    }

    List<ItemStack> takeHome(CompoundTag data,HolderLookup.Provider lookup) {
        if (!home() || cycle==Long.MAX_VALUE) return List.of();
        var items=contents(data,lookup);
        if (items.size()!=plan.count) return List.of();
        phase=Phase.HELD;
        cycle++;
        manifest=new ListTag();
        data.put(RACK,rack());
        phase=Phase.RESERVED;
        return items;
    }

    ItemStack takeOne(CompoundTag data,HolderLookup.Provider lookup,java.util.function.BooleanSupplier release) {
        if (!home()) return ItemStack.EMPTY;
        var items=contents(data,lookup);
        if (items.size()!=plan.count) return ItemStack.EMPTY;
        if (plan.count==1) {
            if (!release.getAsBoolean()) return ItemStack.EMPTY;
            data.remove(RACK);
            manifest=new ListTag();
            phase=Phase.RELEASED;
        } else {
            plan=new Plan(plan.owner,plan.tap,plan.work,plan.horse,plan.cart,plan.side,plan.count-1);
            manifest.removeLast();
            data.put(RACK,rack());
        }
        return items.getLast();
    }

    public static int barrelCount(Entity cart) {
        if (!supply(cart)) return 0;
        var tag=cart.getPersistentData().getCompound(RACK);
        int n=tag.getList("Items",CompoundTag.TAG_COMPOUND).size();
        return n>0 && n<=3 && n==tag.getInt("Count") && tag.hasUUID("Cart") && cart.getUUID().equals(tag.getUUID("Cart"))?n:0;
    }

    private static boolean reserved(Entity e) {
        return e instanceof AbstractHorse && e.getPersistentData().hasUUID(LEAD)
                || supply(e) && e.getPersistentData().contains(RACK);
    }
    @SubscribeEvent public static void damage(EntityInvulnerabilityCheckEvent e) {
        if (supply(e.getEntity()) && reserved(e.getEntity())) e.setInvulnerable(true);
    }
    @SubscribeEvent public static void mount(EntityMountEvent e) {
        if (e.isMounting() && reserved(e.getEntityBeingMounted())) e.setCanceled(true);
    }
    static boolean pickup(InteractionHand hand,boolean shift,boolean empty) {
        return hand==InteractionHand.MAIN_HAND && shift && empty;
    }
    private static boolean pickup(PlayerInteractEvent e) {
        return pickup(e.getHand(),e.getEntity().isShiftKeyDown(),e.getEntity().getMainHandItem().isEmpty());
    }
    private static <E extends PlayerInteractEvent & net.neoforged.bus.api.ICancellableEvent> void intercept(E e,Entity target) {
        if (!reserved(target)) return;
        e.setCanceled(true);
        if (supply(target) && e.getEntity() instanceof ServerPlayer player && pickup(e)) MilkRun.unpark(player,target);
    }
    @SubscribeEvent public static void interact(PlayerInteractEvent.EntityInteract e) {intercept(e,e.getTarget());}
    @SubscribeEvent public static void precise(PlayerInteractEvent.EntityInteractSpecific e) {
        // Vanilla already sent interactAt. Consume the predicted click before the fallback
        // interact packet can open the now-released cart after removal of the final barrel.
        if (e.getLevel().isClientSide() && pickup(e) && supply(e.getTarget())
                && frontier.client.MilkCartRenderer.count(e.getTarget())>0) {
            e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            e.setCanceled(true);
            return;
        }
        intercept(e,e.getTarget());
    }
}
