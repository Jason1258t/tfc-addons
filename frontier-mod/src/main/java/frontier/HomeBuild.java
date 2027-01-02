package frontier;

import com.mojang.authlib.GameProfile;
import frontier.SettlementService.Context;
import frontier.WarehouseVisit.Call;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import static frontier.Territory.require;

/** The parcel owns the signed order. The work chest owns the materials. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class HomeBuild {
    static final String STAMP="FrontierHomeBuild";
    private HomeBuild() {}

    static final class Order {
        final UUID town,owner;
        final BlockPos core,chest;
        final Call call,origin;
        final long revision;
        final boolean paused;
        final HomeSupply supply;
        final int total;
        int shipped,done;
        boolean installing,complete;
        // Only movement and the visible explanation are transient.
        BlockPos entrance,goal;
        String note="";
        long retry;
        List<HomePlan.Step> drawing;

        Order(UUID town,UUID owner,BlockPos core,BlockPos chest,Call call,HomeSupply supply,int total) {
            this(town,owner,core,chest,call,supply,total,call,0,false);
        }

        Order(UUID town,UUID owner,BlockPos core,BlockPos chest,Call call,HomeSupply supply,int total,
              Call origin,long revision,boolean paused) {
            this.origin=origin;
            this.revision=revision;
            this.paused=paused;
            require(revision>=0 && origin.id().equals(call.id()) && origin.start()<=call.start()
                    && (revision!=0 || origin==call && !paused)
                    && !owner.equals(origin.worker()) && !origin.worker().equals(LandBook.NONE)
                    && !origin.job().equals(LandBook.NONE)
                    && supply.trips().stream().noneMatch(t->t.keeper().equals(origin.worker()) || t.job().equals(origin.job())),
                    "Проверьте исходную подпись строителя");
            this.town=town;
            this.owner=owner;
            this.core=core.immutable();
            this.chest=chest.immutable();
            this.call=call;
            this.supply=supply;
            this.total=total;
            require(total>0 && total<=1024 && !chest.equals(core) && !owner.equals(call.worker())
                    && !java.util.List.of(town,owner,call.id(),call.worker(),call.job()).contains(LandBook.NONE)
                    && supply.trips().stream().noneMatch(t->t.from().equals(chest) || t.keeper().equals(call.worker())
                    || t.job().equals(call.job())) && supply.trips().stream().mapToInt(HomeSupply.Trip::count).sum()<=total,
                    "Проверьте назначение строителя и ведомость");
        }

        boolean complete() { return complete; }
        boolean waiting() { return shipped<supply.trips().size(); }
        int done() { return done; }
        UUID worker() { return call.worker(); }
        UUID id() { return call.id(); }

        CompoundTag save() {
            var t=new CompoundTag();
            t.putUUID("Order",call.id());
            t.putUUID("Worker",call.worker());
            t.putUUID("Job",call.job());
            t.putLong("Start",call.start());
            t.putUUID("Town",town);
            t.putUUID("Owner",owner);
            t.putLong("Core",core.asLong());
            t.putLong("Chest",chest.asLong());
            t.put("Supply",supply.save());
            t.putInt("Shipped",shipped);
            t.putInt("Done",done);
            t.putInt("Total",total);
            t.putBoolean("Installing",installing);
            t.putBoolean("Complete",complete);
            if (revision>0) {
                t.putLong("Revision",revision);
                t.put("Origin",origin.save());
                t.putBoolean("Paused",paused);
            }
            return t;
        }

        static Order load(CompoundTag t) {
            var call=new Call(t.getUUID("Order"),t.getUUID("Worker"),t.getUUID("Job"),SettlementData.number(t,"Start"));
            long revision=t.contains("Revision")?SettlementData.number(t,"Revision"):0;
            var signature=t.getCompound("Origin");
            require(revision==0 || signature.hasUUID("Booking") && signature.hasUUID("Worker")
                    && signature.hasUUID("Job"),"Повреждена исходная подпись строителя");
            var origin=revision>0?Call.load(signature):call;
            var r=new Order(t.getUUID("Town"),t.getUUID("Owner"),BlockPos.of(SettlementData.number(t,"Core")),
                    BlockPos.of(SettlementData.number(t,"Chest")),call,HomeSupply.read(t.getCompound("Supply")),t.getInt("Total"),origin,revision,t.getBoolean("Paused"));
            r.shipped=t.getInt("Shipped");
            r.done=t.getInt("Done");
            r.installing=t.getBoolean("Installing");
            r.complete=t.getBoolean("Complete");
            require(t.equals(r.save()) && r.done>=0 && r.done<=r.total && r.shipped>=0 && r.shipped<=r.supply.trips().size()
                    && (!r.waiting() || r.done==0 && !r.installing)
                    && (!r.paused || !r.complete && !r.installing) && (revision==0 || !r.waiting())
                    && (!r.complete || r.done==r.total) && (!r.installing || r.done<r.total),
                    "Повреждена запись о строительстве дома");
            return r;
        }

        void stamp(ChestBlockEntity source) {
            source.getPersistentData().put(STAMP,save());
            source.setChanged();
        }
    }
    private static final TagKey<Item> HAMMER=TagKey.create(Registries.ITEM,ResourceLocation.parse("c:tools/hammer"));

    record Bid(UUID booking,UUID worker,UUID job,BlockPos chest,ChestBlockEntity source,UUID previous,
               String tool,int uses,int total,long day,int wage,Map<String,Integer> missing,HomeSupply supply) {
        Bid {
            missing=java.util.Collections.unmodifiableMap(new LinkedHashMap<>(missing));
            require(uses>0 && total>0 && wage>0 && missing.values().stream().allMatch(n->n>0)
                    && total>=supply.count()+missing.values().stream().mapToInt(Integer::intValue).sum(),
                    "Проверьте смету и молот строителя");
        }
        int delivery() { return supply.count(); }
        int deficit() { return missing.values().stream().mapToInt(Integer::intValue).sum(); }
        int local() { return total-delivery()-deficit(); }
        String summary() {
            return "Смена "+wage+" spur оплачена. Доплата 0."
                    +"\nМолот · "+uses+" ед. на "+total+" установок."
                    +"\nВ сундуке "+local()+" · со склада "+delivery()+" · не хватает "+deficit()
                    +(missing.isEmpty()?"":"\n"+shortage(missing));
        }
    }

    public static int total(HomePlan plan) {
        return plan.bill().values().stream().mapToInt(Integer::intValue).sum();
    }

    static String shortage(Map<String,Integer> missing) {
        var list=new java.util.StringJoiner(", ");
        missing.forEach((id,n)->list.add(id+" × "+n));
        return list.toString();
    }

    static ChestBlockEntity source(Context c,BlockPos pos) {
        require(StorageNetworks.permitted(c,pos) && !Long.valueOf(pos.asLong()).equals(c.town().treasury()),
                "Нет доступа к рабочему сундуку");
        var chest=TerritoryGuard.warehouse(c.actor(),c.town(),pos);
        require(!chest.isRemoved() && !PrivateEmployment.marked(chest)
                && !chest.getPersistentData().contains(WarehouseSupply.KEY),
                "Нужен отдельный рабочий сундук строителя");
        return chest;
    }

    static ItemStack hammer(ChestBlockEntity chest) {
        var stack=chest.getItem(0);
        require(stack.getCount()==1 && stack.is(HAMMER) && stack.isDamageableItem()
                && stack.getDamageValue()>=0 && stack.getDamageValue()<stack.getMaxDamage(),
                "Нужен исправный молот в 1-й ячейке · "+chest.getBlockPos().toShortString());
        return stack;
    }

    static Map<String,Integer> shortage(ChestBlockEntity chest,List<HomePlan.Step> drawing,int done) {
        var need=new LinkedHashMap<String,Integer>();
        for (int i=done;i<drawing.size();i++) need.merge(drawing.get(i).item(),1,Integer::sum);
        deductStock(chest,need);
        return need;
    }

    static void deductStock(ChestBlockEntity chest,Map<String,Integer> need) {
        for (int i=2;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (stack.isEmpty()) continue;
            var id=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (HomeSupply.plain(stack,id)) need.computeIfPresent(id,(key,n)->n<=stack.getCount()?null:n-stack.getCount());
        }
    }

    /** A completed receipt remains evidence for its own owner, address and settlement only. */
    static UUID previous(Territory land,UUID town,UUID owner,BlockPos core,ChestBlockEntity chest) {
        var data=chest.getPersistentData();
        if (!data.contains(STAMP)) return LandBook.NONE;
        var stamp=data.getCompound(STAMP);
        var prior=stamp.hasUUID("Order")?land.homeOrder(stamp.getUUID("Order")):null;
        require(prior!=null && prior.complete && prior.town.equals(town) && prior.owner.equals(owner)
                && prior.core.equals(core) && prior.chest.equals(chest.getBlockPos()) && prior.save().equals(stamp),
                "Проверьте предыдущее поручение для этого сундука");
        return prior.id();
    }

    private static Bid bid(Context c,Call call,List<HomePlan.Step> drawing,boolean warehouse) {
        var pos=BlockPos.of(c.town().vacancy(call.job()).work());
        var chest=source(c,pos);
        require(!CourierJob.book(c.level()).occupied(pos),"Завершите доставку в рабочий сундук строителя");
        var land=Territory.get(c.level());
        var prior=previous(land,c.town().id(),c.actor().getUUID(),c.core().getBlockPos(),chest);
        require(land.homeOrders().values().stream().noneMatch(r->!r.complete && (r.chest.equals(pos)
                        || r.call.job().equals(call.job()) || r.origin.job().equals(call.job()))),"Рабочее место занято на другом доме");
        var tool=hammer(chest);
        var missing=shortage(chest,drawing,0);
        require(warehouse || missing.isEmpty(),"Не хватает материалов в рабочем сундуке");
        var supply=HomeSupply.quote(c,call,chest,missing);
        return new Bid(call.id(),call.worker(),call.job(),pos,chest,prior,
                tool.save(c.level().registryAccess()).toString(),tool.getMaxDamage()-tool.getDamageValue(),drawing.size(),
                SettlementService.day(c.level()),SettlementRoles.get().dailyWageSpur,missing,supply);
    }

    static Bid quote(Context c,UUID id,SettlementRoster.Resident selected) {
        var land=Territory.get(c.level());
        require(land.homeOrder(id)==null,"Эта смета уже подписана");
        HomePlan.check(c.actor(),c.core().getBlockPos(),id,0);
        var drawing=land.home(id).steps();
        if (selected!=null) {
            require(land.visit(id)==null && c.town().municipal(selected.npc(),selected.vacancy()),"Обновите выбор строителя");
            var call=new Call(id,selected.npc(),selected.vacancy(),c.level().getGameTime());
            HomeAssignment.available(c,call);
            return bid(c,call,drawing,true);
        }
        try { return WarehouseVisit.select(c,id,call->bid(c,call,drawing,false)); }
        catch (IllegalStateException unavailable) {
            // Prefer a complete warehouse route. If none exists, show the smallest remaining deficit.
            var candidates=new ArrayList<Bid>();
            try {
                return WarehouseVisit.select(c,id,call->{
                    var offer=bid(c,call,drawing,true);
                    if (offer.missing().isEmpty()) return offer;
                    candidates.add(offer);
                    throw new IllegalStateException("Не хватает материалов");
                });
            } catch (IllegalStateException incomplete) {
                return candidates.stream().min(Comparator.comparingInt(Bid::deficit)).orElseThrow(()->incomplete);
            }
        }
    }

    static void send(Context c,UUID id,Bid expected,SettlementRoster.Resident selected) {
        var bid=quote(c,id,selected);
        require(bid.equals(expected),"Обновите смету дома · изменился исполнитель, инструмент или снабжение");
        require(bid.missing.isEmpty(),"Не хватает материалов в ячейках с третьей · "+shortage(bid.missing));
        require(SettlementService.checkEvidence(c.level(),c.town(),false),"Проверьте расчёт строителя и казну");
        var land=Territory.get(c.level());
        var call=new Call(id,bid.worker,bid.job,c.level().getGameTime());
        var r=new Order(c.town().id(),c.actor().getUUID(),c.core().getBlockPos(),bid.chest,call,bid.supply,bid.total);
        land.homeOrder(id,r);
        r.stamp(bid.source);
    }

    static boolean pending(ServerLevel level,UUID worker) {
        return ResidentRoutinePolicy.get().phase(level.getDayTime()).activity()==ResidentRoutinePolicy.Activity.WORK
                && assigned(level,worker);
    }

    /** Release the NPC for food and sleep, but keep the job bound outside the shift. */
    /** The original vacancy owns the receipt even after a manual reassignment to another workplace. */
    static void checkVacancyRelease(Territory land,UUID town,UUID job) {
        require(!land.quarantined(),"Сначала сверьте журнал участков");
        for (var order:land.homeOrders().values()) {
            if (order.complete || !order.town.equals(town)) continue;
            require(!order.origin.job().equals(job) && !order.call.job().equals(job),
                    "Вакансия нужна для незавершённого дома · "+order.chest.toShortString());
        }
    }

    static boolean assigned(ServerLevel level,UUID worker) {
        var land=Territory.get(level);
        return land.quarantined() || land.homeOrders().values().stream().anyMatch(r->!r.complete && r.worker().equals(worker));
    }

    public static int progress(ServerLevel level,UUID id) {
        var order=Territory.get(level).homeOrder(id);
        return order==null?-1:order.done;
    }

    public static String status(Context c,UUID id) {
        var r=Territory.get(c.level()).homeOrder(id);
        require(r!=null && r.town.equals(c.town().id()) && r.owner.equals(c.actor().getUUID()),"Нет своего заказа на дом");
        String work=r.waiting()?"Доставка "+r.shipped+"/"+r.supply.trips().size():"Стройка "+r.done+"/"+r.total;
        if (r.complete) return "Дом и дорога готовы · "+r.done+"/"+r.total;
        if (r.paused) return work+" · на паузе по решению владельца";
        return work+" · "+(r.installing?"нужна сверка незавершённой установки":r.note.isEmpty()?"в работе":r.note);
    }
    // Walk the perimeter. The centre of the ridge and both halves of a bed or door must be within reach.
    public static List<BlockPos> perimeter(HomePlan plan) {
        var list=new ArrayList<BlockPos>();
        int outside=-plan.road()-1;
        for (int d=outside;d<=5;d++) for (int x=-1;x<=5;x++) {
            // Include the four turn cells: PostRoute uses orthogonal steps and cannot cut a diagonal corner.
            boolean edge=d==outside ? x>=0 && x<=4 : d<0 ? x==0 || x==4 || d==-1 && (x==-1 || x==5) :
                    d==5 || x==-1 || x==5;
            if (edge) list.add(WarehousePlan.at(plan.corner(),plan.front(),x,0,d));
        }
        return list;
    }

    private static boolean clear(Context c,BlockPos feet) {
        var l=c.level();
        return l.isInWorldBounds(feet.above()) && l.isInWorldBounds(feet.below())
                && l.getWorldBorder().isWithinBounds(feet) && l.hasChunkAt(feet)
                && Territory.get(l).inside(c.town().id(),feet) && l.mayInteract(c.actor(),feet)
                && l.isEmptyBlock(feet) && l.isEmptyBlock(feet.above()) && FieldGround.solid(l,feet.below())
                && CourierAccess.permitted(l,c.actor(),new BlockPos[]{feet});
    }

    static Vec3 hitPoint(HomePlan.Step step) {
        return Vec3.atCenterOf(step.parts().getFirst().pos()).relative(step.face(),-.5);
    }

    private static boolean inReach(Vec3 eyes,Vec3 target,boolean tolerance) {
        if (!tolerance) return eyes.distanceToSqr(target)<=4.5*4.5;
        var delta=eyes.subtract(target);
        double horizontal=delta.horizontalDistance()+.4, vertical=Math.abs(delta.y)+.01;
        return horizontal*horizontal+vertical*vertical<=4.5*4.5;
    }

    static boolean reaches(Vec3 eyes,HomePlan.Step step) {
        return reachable(eyes,step,false);
    }

    /** WarehouseWalk accepts a horizontal offset below 0.4 and a vertical error below 0.01. */
    static boolean safeStop(Vec3 eyes,HomePlan.Step step) {
        return reachable(eyes,step,true);
    }

    private static boolean reachable(Vec3 eyes,HomePlan.Step step,boolean tolerance) {
        if (!inReach(eyes,hitPoint(step),tolerance)) return false;
        for (var part:step.parts()) if (!inReach(eyes,Vec3.atCenterOf(part.pos()),tolerance)) return false;
        return true;
    }

    private static BlockPos stand(Context c,Mob mob,List<BlockPos> choices,HomePlan.Step step,BlockPos near) {
        var targets=choices.stream()
                .filter(p->step==null || reaches(Vec3.atBottomCenterOf(p).add(0,mob.getEyeHeight(),0),step))
                .sorted(Comparator.comparing((BlockPos p)->step!=null &&
                        !safeStop(Vec3.atBottomCenterOf(p).add(0,mob.getEyeHeight(),0),step))
                        .thenComparingInt(near::distManhattan)).toList();
        BlockPos first=null;
        for (var p:targets) {
            if (!clear(c,p)) continue;
            if (first==null) first=p;
            if (PostRoute.reaches(c.level(),mob,mob.blockPosition(),p)) return p;
        }
        require(first!=null,"Освободите подход к "+(step==null?"рабочему сундуку":step.parts().getFirst().pos().toShortString()));
        return first;
    }

    private static boolean walk(Context c,Order r,HomePlan plan,HomePlan.Step step,Mob mob) {
        var l=c.level();
        if (r.entrance==null) {
            // As in irrigation, every stack stays in the work chest until the actual placement.
            // Revisit the chest between small sections and after any pause or restart.
            var choices=new ArrayList<BlockPos>();
            for (var d:Direction.Plane.HORIZONTAL) choices.add(r.chest.relative(d));
            r.entrance=stand(c,mob,choices,null,mob.blockPosition());
        }
        if (r.goal==null) r.goal=stand(c,mob,perimeter(plan),step,r.entrance);
        require(clear(c,r.entrance) && clear(c,r.goal)
                && CourierAccess.permitted(l,c.actor(),new BlockPos[]{mob.blockPosition()}),"Закрыт проход к стройке");
        return r.call.route().approach(l,mob,r.entrance,r.goal,r.chest);
    }

    // Only the exact fake hand and exact step have authority in TerritoryGuard during the synchronous useOn.
    private record Placement(FakePlayer actor,UUID parcel,HomePlan.Step step) {}
    private static final ThreadLocal<Placement> PLACING=new ThreadLocal<>();
    static boolean placing(ServerPlayer actor,Territory.Parcel parcel,BlockPos pos) {
        var action=PLACING.get();
        if (action==null || actor!=action.actor || parcel==null || !parcel.id().equals(action.parcel)
                || parcel.state()!=Territory.State.RESERVED || parcel.kind()!=Territory.Kind.BUILDING) return false;
        var state=actor.serverLevel().getBlockState(pos);
        for (var part:action.step.parts()) {
            var expected=part.state();
            if (expected.getBlock() instanceof DoorBlock) expected=expected.setValue(DoorBlock.OPEN,false);
            if (part.pos().equals(pos) && state==expected) return true;
        }
        return false;
    }

    /** Recheck after all placement hooks. Never wear a replacement tool or restore over a changed slot. */
    record Withdrawal(int slot,ItemStack before,ItemStack tool,ItemStack originalTool) {
        Withdrawal(ChestBlockEntity chest,int slot,ItemStack tool) {
            this(slot,chest.getItem(slot).copy(),tool,tool.copy());
        }
        void verify(ChestBlockEntity chest) {
            require(chest.getItem(0)==tool && ItemStack.matches(tool,originalTool)
                    && ItemStack.matches(chest.getItem(slot),before.copyWithCount(before.getCount()-1)),
                    "Проверьте молот и остаток после установки");
        }
        boolean untouched(ItemStack held) {
            return ItemStack.matches(held,before.copyWithCount(1));
        }
        void refund(ChestBlockEntity chest,ItemStack held) {
            verify(chest);
            require(untouched(held),"Проверьте возвращаемый материал");
            held.shrink(1);
            chest.setItem(slot,before.copy());
        }
    }

    private static void install(Context c,Order r,HomePlan.Step step,ChestBlockEntity source,Mob mob) {
        var l=c.level();
        require(mob.onGround() && r.goal.equals(mob.blockPosition()) && reaches(mob.getEyePosition(),step),
                "Строитель не достаёт до блока");
        var first=step.parts().getFirst();
        var pos=first.pos();
        var support=pos.relative(step.face().getOpposite());
        var actor=new FakePlayer(l,new GameProfile(r.id(),"FrontierBuilder"));
        actor.setPos(mob.position());
        var state=first.state();
        var facing=state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ?state.getValue(BlockStateProperties.HORIZONTAL_FACING):Direction.NORTH;
        actor.setYRot(facing.toYRot());
        require(!actor.getAbilities().instabuild && actor.getInventory().isEmpty() && actor.mayBuild()
                && l.mayInteract(actor,support) && !l.getBlockState(support).canBeReplaced()
                && PLACING.get()==null,"Нет опоры или права установки · "+support.toShortString());
        for (var part:step.parts()) require(l.isEmptyBlock(part.pos()) && l.mayInteract(actor,part.pos())
                && l.getEntities((Entity)null,new AABB(part.pos()),e->!e.isSpectator() && e.blocksBuilding).isEmpty(),
                "Освободите место установки · "+part.pos().toShortString());
        var tool=hammer(source);
        int slot=2;
        while (slot<source.getContainerSize() && !HomeSupply.plain(source.getItem(slot),step.item())) slot++;
        require(slot<source.getContainerSize(),"Не хватает "+step.item()+" в рабочем сундуке");
        var debit=new Withdrawal(source,slot,tool);
        var land=Territory.get(l);
        r.installing=true;
        r.stamp(source);
        land.changed();
        var hand=InteractionHand.MAIN_HAND;
        actor.setItemInHand(hand,source.removeItem(slot,1));
        debit.verify(source);
        require(debit.untouched(actor.getMainHandItem()),"Проверьте выдачу из рабочего сундука");
        var hit=new BlockHitResult(hitPoint(step),step.face(),support,false);
        PLACING.set(new Placement(actor,r.id(),step));
        boolean used;
        try { used=actor.getMainHandItem().useOn(new UseOnContext(actor,hand,hit)).consumesAction(); }
        finally {
            PLACING.remove();
            // Includes an exception from an event handler before the item was consumed.
            var left=actor.getMainHandItem();
            if (debit.untouched(left) && step.parts().stream().allMatch(p->l.isEmptyBlock(p.pos()))
                    && l.getBlockEntity(r.chest)==source && source.getPersistentData().getCompound(STAMP).equals(r.save())) {
                debit.refund(source,left);
                actor.setItemInHand(hand,ItemStack.EMPTY);
                r.installing=false;
                r.stamp(source);
                land.changed();
            }
        }
        require(r.installing,"Установка запрещена · "+pos.toShortString());
        require(used && actor.getInventory().isEmpty(),"Сверьте предмет после установки · "+pos.toShortString());
        if (state.getBlock() instanceof DoorBlock door && l.getBlockState(pos)==state.setValue(DoorBlock.OPEN,false))
            door.setOpen(actor,l,l.getBlockState(pos),pos,true);
        for (var part:step.parts()) require(l.getBlockState(part.pos())==part.state(),
                "Сверьте блок и остаток · "+part.pos().toShortString());
        require(l.getBlockEntity(r.chest)==source && source.getPersistentData().getCompound(STAMP).equals(r.save()),
                "Рабочий сундук изменился при установке");
        debit.verify(source);
        tool.hurtAndBreak(1,l,mob,item->{});
        require(source.getItem(0)==tool || tool.isEmpty() && source.getItem(0).isEmpty(),
                "Проверьте молот после установки");
        if (tool.isEmpty()) source.setItem(0,ItemStack.EMPTY);
        r.done++;
        r.installing=false;
        r.entrance=r.done%12==0?null:r.goal;
        r.goal=null;
        r.stamp(source);
        land.changed();
        mob.swing(hand);
    }

    private static void step(Context c,Order r) {
        var l=c.level();
        var land=Territory.get(l);
        var plan=land.home(r.id());
        require(plan!=null && r.town.equals(c.town().id()) && !r.installing,"Сверьте дом и рабочий сундук");
        if (!r.waiting() && c.town().resident(r.worker())==null) {
            HomeAssignment.automatic(c,r);
            return;
        }
        var chest=HomeAssignment.stock(c,r);
        if (r.drawing==null) r.drawing=plan.steps();
        if (r.waiting()) {
            HomePlan.check(c.actor(),r.core,r.id(),0);
            if (r.supply.arrived(c,r.call,chest,r.shipped,shortage(chest,r.drawing,0))) {
                r.shipped++;
                r.stamp(chest);
                land.changed();
            }
            return;
        }
        var mob=WarehouseVisit.employee(c,r.call);
        require(!land.inspecting(r.worker()) && !LandDevelopment.pending(l,r.worker()) && !CourierJob.pending(l,r.worker())
                && !IrrigationBuild.pending(l,r.worker()),"Строитель занят другим поручением");
        require(!CourierJob.book(l).occupied(r.chest),"Дождитесь доставки в рабочий сундук");
        if (r.done<r.total) {
            hammer(chest);
            var step=r.drawing.get(r.done);
            if (r.goal==null) {
                var missing=shortage(chest,r.drawing,r.done);
                require(missing.isEmpty(),"Донесите в сундук с 3-й ячейки · "+shortage(missing));
            }
            if (!walk(c,r,plan,step,mob)) return;
            HomePlan.check(c.actor(),r.core,r.id(),r.done);
            require(SettlementService.checkEvidence(l,c.town(),false),"Проверьте ведомость строителя");
            r.call.route().stop(mob);
            install(c,r,step,chest,mob);
            if (r.done<r.total) return;
        }
        require(SettlementService.checkEvidence(l,c.town(),false),"Проверьте ведомость строителя");
        HomePlan.accept(c.actor(),r.core,r.id());
        r.stamp(chest);
        r.drawing=null;
        c.actor().displayClientMessage(Component.literal(status(c,r.id())),false);
    }

    private static void advance(ServerLevel l,Order r) {
        var owner=l.players().stream().filter(p->p.getUUID().equals(r.owner)).findFirst().orElse(null);
        try {
            require(owner!=null,"Строитель ждёт владельца");
            step(WarehousePlan.access(owner,r.core),r);
            r.note="";
        } catch (RuntimeException denied) {
            r.call.route().stop(l.getEntity(r.worker()) instanceof Mob mob?mob:null);
            r.entrance=r.goal=null;
            r.retry=l.getGameTime()+20;
            var reason=denied instanceof IllegalArgumentException || denied instanceof IllegalStateException
                    ?String.valueOf(denied.getMessage()):"Проверьте площадку и рабочий сундук";
            if (!reason.equals(r.note) || r.installing) {
                if (owner!=null) owner.displayClientMessage(Component.literal("Стройка приостановлена · "+reason),false);
                if (r.installing || !(denied instanceof IllegalArgumentException || denied instanceof IllegalStateException))
                    org.slf4j.LoggerFactory.getLogger("frontier").warn("Home order {} at {}/{} held",
                            r.id(),r.done,r.total,denied);
            }
            r.note=reason;
        }
    }

    @SubscribeEvent public static void breaking(net.neoforged.neoforge.event.level.BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !event.getState().is(net.minecraft.world.level.block.Blocks.CHEST)
                || !(level.getBlockEntity(event.getPos()) instanceof ChestBlockEntity chest)) return;
        if (HomeRepair.protectedChest(Territory.get(level),event.getPos(),chest.getPersistentData())) {
            event.setCanceled(true);
            event.getPlayer().displayClientMessage(Component.literal("Рабочий сундук защищён до сдачи дома"),true);
        }
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel l) || l.getGameTime()%5!=0) return;
        var land=Territory.get(l);
        if (land.quarantined()) return;
        for (var r:land.homeOrders().values()) if (!r.complete && !r.paused && !r.installing && r.retry<=l.getGameTime()) advance(l,r);
    }
}
