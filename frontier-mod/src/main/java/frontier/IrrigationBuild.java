package frontier;

import com.mojang.authlib.GameProfile;
import frontier.SettlementService.Context;
import frontier.WarehouseVisit.Call;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import static frontier.Territory.require;

/** One signed line per worker. Only the work chest holds stock between ticks. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class IrrigationBuild extends SettlementData {
    private static final String STAMP="FrontierIrrigationBuild";
    private static final String CHANGED="Условия изменились. Снова рассчитайте монтаж";
    private static final int LIMIT=2048;
    private final Map<UUID,Run> jobs=new LinkedHashMap<>();
    private boolean stepping;

    record Bid(UUID worker,UUID job,BlockPos chest,String summary,int pipes,int valves,
               ChestBlockEntity source,UUID prior,IrrigationSupply supply) {}

    static final class Run {
        final UUID town,owner;
        final BlockPos core,chest;
        final Call call;
        final int original;
        IrrigationSite site;
        IrrigationSupply supply=IrrigationSupply.EMPTY;
        int shipped;
        String stopped="",note="";
        boolean installing;
        // A restart always sends the builder back to the chest. No virtual items to reconstruct.
        BlockPos entrance,goal;
        long absent=-1;

        Run(UUID town,UUID owner,BlockPos core,BlockPos chest,Call call,IrrigationSite site,int original) {
            this.town=town;
            this.owner=owner;
            this.core=core.immutable();
            this.chest=chest.immutable();
            this.call=call;
            this.site=site;
            this.original=original;
            require(original>0 && original>>>site.anchor().distManhattan(site.tank())==0
                    && (original&site.missing())==site.missing()
                    && (site.missing()==0 || (original&((2<<site.next())-1))==site.missing()),"Нарушена очередь монтажа");
            require(!List.of(town,owner,call.worker(),call.job(),call.id(),site.grant()).contains(LandBook.NONE)
                    && !owner.equals(call.worker()) && !chest.equals(core),"Проверьте назначение строителя");
        }

        boolean active() { return stopped.isEmpty() && site.missing()!=0; }
        boolean waiting() { return active() && shipped<supply.trips().size(); }
        UUID delivery() { return waiting()?supply.order(call.id(),shipped):null; }

        void verify(CourierJob.View view) {
            require(waiting() && !installing && site.missing()==original && delivery().equals(view.order())
                    && view.receiver().equals(chest),"Проверьте адрес и номер доставки строителю");
            var trip=supply.trips().get(shipped);
            require(trip.keeper().equals(view.worker()) && trip.from().equals(view.source()) && trip.count()==view.count(),
                    "Проверьте склад, кладовщика и размер партии");
        }

        void accept(CourierJob.View view) {
            verify(view);
            require(view.phase()==CourierJob.Phase.DONE && view.cargo().isEmpty(),"Проверьте накладную строителя");
            shipped++;
            note="";
        }
        void checkBalance(int pipes,int valves) {
            var remaining=new IrrigationSupply(supply.trips().subList(shipped,supply.trips().size()));
            require(Math.max(0,site.pipes()-pipes)==remaining.pipes() && Math.max(0,site.valves()-valves)==remaining.valves(),
                    "Остатки у строителя изменились. Обновите смету монтажа");
        }

        String report() {
            int total=Integer.bitCount(original),done=total-Integer.bitCount(site.missing());
            if (!stopped.isEmpty()) return "Монтаж остановлен · "+done+"/"+total+". "+stopped;
            if (waiting()) return "Снабжение монтажа · "+shipped+"/"+supply.trips().size()+
                    (note.isBlank()?" · ждём кладовщика":" · "+note);
            if (site.missing()==0) return "Поливная линия готова · "+total+"/"+total+" · "+site.anchor().toShortString();
            return "Монтаж полива · "+done+"/"+total+" · "+(site.next()==0?"вентиль ":"труба ")+site.pos(site.next()).toShortString();
        }

        CompoundTag proof() {
            var t=new CompoundTag();
            t.putUUID("Order",call.id());
            t.putUUID("Worker",call.worker());
            t.putUUID("Job",call.job());
            t.putUUID("Town",town);
            t.putUUID("Owner",owner);
            t.putLong("Core",core.asLong());
            t.putLong("Chest",chest.asLong());
            t.putLong("Anchor",site.anchor().asLong());
            t.putLong("Tank",site.tank().asLong());
            t.putUUID("Grant",site.grant());
            t.putInt("Code",site.code());
            t.putInt("Original",original);
            t.putInt("Missing",site.missing());
            t.putBoolean("Installing",installing);
            // Old local-stock orders keep their exact original chest receipt.
            if (!supply.empty()) {
                t.put("Supply",supply.save());
                t.putInt("Shipped",shipped);
            }
            return t;
        }

        void stamp(ChestBlockEntity source) {
            source.getPersistentData().put(STAMP,proof());
            source.setChanged();
        }

        void installed() {
            require(active() && !waiting() && installing,"Нет операции монтажа");
            site=new IrrigationSite(site.code(),site.anchor(),site.tank(),site.grant(),site.missing()&~(1<<site.next()));
            installing=false;
            entrance=goal=null;
        }

        CompoundTag save() {
            var t=proof();
            t.putLong("Start",call.start());
            t.putString("Stopped",stopped);
            return t;
        }

        static Run read(CompoundTag t) {
            for (var key:List.of("Order","Worker","Job","Grant","Town","Owner"))
                require(t.hasUUID(key),"Нет идентификатора монтажа "+key);
            var call=new Call(t.getUUID("Order"),t.getUUID("Worker"),t.getUUID("Job"),number(t,"Start"));
            var site=new IrrigationSite(t.getInt("Code"),BlockPos.of(number(t,"Anchor")),BlockPos.of(number(t,"Tank")),
                    t.getUUID("Grant"),t.getInt("Missing"));
            var r=new Run(t.getUUID("Town"),t.getUUID("Owner"),BlockPos.of(number(t,"Core")),
                    BlockPos.of(number(t,"Chest")),call,site,t.getInt("Original"));
            r.stopped=t.getString("Stopped");
            r.installing=t.getBoolean("Installing");
            if (t.contains("Supply")) {
                r.supply=IrrigationSupply.read(t.getCompound("Supply"));
                r.shipped=t.getInt("Shipped");
                require(!r.supply.empty() && r.shipped>=0 && r.shipped<=r.supply.trips().size()
                        && (r.shipped==r.supply.trips().size() || !r.installing && site.missing()==r.original)
                        && r.supply.pipes()<=Integer.bitCount(r.original>>>1) && r.supply.valves()<=(r.original&1)
                        && r.supply.trips().stream().noneMatch(trip->trip.from().equals(r.chest)
                        || trip.keeper().equals(call.worker()) || trip.job().equals(call.job())),
                        "Повреждён маршрут снабжения");
            }
            require(t.equals(r.save()) && r.stopped.length()<=384 && (!r.installing || site.missing()!=0),
                    "Повреждена запись монтажа");
            if (r.installing) r.stopped="Сверьте незавершённую установку и остаток в сундуке";
            return r;
        }
    }

    private static IrrigationBuild book(ServerLevel level) {
        require(level.getServer().isSameThread(),"Нужен серверный поток");
        return get(level,"frontier_irrigation_build",IrrigationBuild::new,(t,lookup)->load(t));
    }

    static boolean pending(ServerLevel level,UUID worker) {
        var b=book(level);
        var run=b.jobs.get(worker);
        return b.quarantined() || run!=null && run.active();
    }

    private static Run visible(Context c) {
        if (!c.town().owner().equals(c.actor().getUUID())) return null;
        var b=book(c.level());
        if (b.quarantined()) return null;
        return b.jobs.values().stream().filter(r->r.town.equals(c.town().id()) && r.owner.equals(c.actor().getUUID())
                && r.core.equals(c.core().getBlockPos())).max(Comparator.comparing(Run::waiting).thenComparing(Run::active)
                .thenComparingLong(r->r.waiting()?-r.call.start():r.call.start())).orElse(null);
    }

    public static String status(Context c) {
        if (!c.town().owner().equals(c.actor().getUUID())) return "";
        if (book(c.level()).quarantined()) return "Монтаж остановлен. Нужна сверка журнала";
        var r=visible(c);
        return r==null?"":r.report();
    }

    static UUID delivery(Context c) {
        var r=visible(c);
        return r==null?null:r.delivery();
    }

    static BlockPos deliveryAnchor(Context c) {
        var r=visible(c);
        return r!=null && r.waiting()?r.site.anchor():null;
    }

    public static CourierJob.View shipment(Context c) {
        var r=visible(c);
        if (r==null || !r.waiting()) return null;
        var view=r.supply.status(c,r.call,r.shipped);
        r.verify(view);
        return view;
    }

    /** Reserve installed sockets too. A second order may not rely on an unfinished shared line. */
    private static Set<BlockPos> sockets(IrrigationSite site) {
        var line=new HashSet<BlockPos>();
        var dir=FieldLayout.place(site.code(),site.anchor()).facing().getOpposite();
        for (int i=0;i<site.anchor().distManhattan(site.tank());i++) line.add(site.anchor().relative(dir,i));
        return line;
    }

    private static ChestBlockEntity source(Context c,BlockPos pos) {
        var l=c.level();
        require(StorageNetworks.permitted(c,pos) && !Long.valueOf(pos.asLong()).equals(c.town().treasury()),
                "Нет доступа к рабочему сундуку");
        var chest=TerritoryGuard.warehouse(c.actor(),c.town(),pos);
        require(!chest.isRemoved() && !PrivateEmployment.marked(chest) && !chest.getPersistentData().contains(WarehouseSupply.KEY),
                "Нужен отдельный рабочий сундук строителя");
        return chest;
    }

    private static boolean plain(ItemStack stack,Item item) {
        return stack.is(item) && !stack.isEmpty() && stack.getCount()<=stack.getMaxStackSize()
                && stack.getComponentsPatch().isEmpty();
    }

    private static int count(ChestBlockEntity chest,Item item) {
        int n=0;
        for (int i=2;i<chest.getContainerSize();i++) if (plain(chest.getItem(i),item)) n+=chest.getItem(i).getCount();
        return n;
    }

    private static Bid materials(Context c,IrrigationSite site,Call call,boolean request) {
        var pos=BlockPos.of(c.town().vacancy(call.job()).work());
        var chest=source(c,pos);
        require(!CourierJob.book(c.level()).occupied(pos),"Дождитесь завершения доставки в сундук строителя");
        int pipes=count(chest,Frontier.PIPE_ITEM.get()),valves=count(chest,Frontier.VALVE_ITEM.get());
        int needPipes=Math.max(0,site.pipes()-pipes),needValves=Math.max(0,site.valves()-valves);
        String summary="С 3-й ячейки доступно труб "+pipes+", вентилей "+valves+". Смена оплачена.";
        var supply=request?IrrigationSupply.quote(c,call,chest,needPipes,needValves):IrrigationSupply.EMPTY;
        require(supply.pipes()==needPipes && supply.valves()==needValves,
                "Не хватает деталей в сундуке "+pos.toShortString()+". "+summary);
        var data=chest.getPersistentData();
        var last=data.getCompound(STAMP);
        require(!data.contains(STAMP) || last.hasUUID("Order") && !last.getBoolean("Installing"),
                "Сверьте незавершённую установку в рабочем сундуке");
        return new Bid(call.worker(),call.job(),pos,summary,pipes,valves,chest,
                last.hasUUID("Order")?last.getUUID("Order"):LandBook.NONE,supply);
    }

    static Bid quote(Context c,IrrigationSite site) {
        var b=book(c.level());
        b.mutable();
        require(!b.stepping && site.missing()!=0 && site.equals(IrrigationSite.inspect(c,site.code(),site.anchor())),CHANGED);
        var line=sockets(site);
        require(b.jobs.values().stream().noneMatch(r->r.active() && !java.util.Collections.disjoint(line,sockets(r.site))),
                "Линию уже собирает строитель");
        // An equipped builder has priority over an unnecessary shipment.
        var id=UUID.randomUUID();
        try { return WarehouseVisit.select(c,id,call->materials(c,site,call,false)); }
        catch (IllegalStateException unavailable) {
            return WarehouseVisit.select(c,id,call->materials(c,site,call,true));
        }
    }

    static void send(Context c,IrrigationSite site,Bid expected) {
        var b=book(c.level());
        var bid=quote(c,site);
        require(bid.equals(expected) && (b.jobs.containsKey(bid.worker()) || b.jobs.size()<LIMIT),CHANGED);
        require(SettlementService.checkEvidence(c.level(),c.town(),false),"Проверьте казну и ведомость");
        var call=new Call(UUID.randomUUID(),bid.worker(),bid.job(),c.level().getGameTime());
        var run=new Run(c.town().id(),c.actor().getUUID(),c.core().getBlockPos(),bid.chest(),call,site,site.missing());
        require(!pending(c.level(),call.worker()) && b.jobs.values().stream().noneMatch(r->r.active() && r.chest.equals(bid.chest())),
                "Рабочий сундук уже занят монтажом");
        run.supply=bid.supply();
        run.stamp(bid.source());
        b.jobs.put(call.worker(),run);
        b.changed();
        if (run.waiting()) {
            try { run.supply.dispatch(c,call,bid.source(),0); }
            catch (RuntimeException failure) {
                if (b.failed(c.level(),run,failure)) throw new IllegalStateException(run.stopped);
            }
        }
    }

    private void receive(Context c,Run r) {
        var box=source(c,r.chest);
        require(box.getPersistentData().getCompound(STAMP).equals(r.proof()),"Изменилась квитанция рабочего сундука");
        var view=r.supply.status(c,r.call,r.shipped);
        r.verify(view);
        if (view.phase()==CourierJob.Phase.CANCELLED) {
            int pipes=Math.max(0,r.site.pipes()-count(box,Frontier.PIPE_ITEM.get()));
            int valves=Math.max(0,r.site.valves()-count(box,Frontier.VALVE_ITEM.get()));
            throw new IllegalStateException("Доставка отменена. Ещё нужно труб "+pipes+", вентилей "+valves+". Обновите смету");
        }
        if (view.phase()!=CourierJob.Phase.DONE) {
            r.note=switch (view.phase()) {
                case RESERVED -> "кладовщик идёт за деталями";
                case CARRYING -> "кладовщик несёт детали";
                case RETURNING -> "кладовщик возвращает детали";
                default -> "нужна сверка груза";
            };
            if (view.reason()!=null && !view.reason().isBlank()) r.note+=" · "+view.reason();
            return;
        }
        r.accept(view);
        changed();
        r.stamp(box);
        r.checkBalance(count(box,Frontier.PIPE_ITEM.get()),count(box,Frontier.VALVE_ITEM.get()));
        if (r.waiting()) {
            require(r.site.equals(IrrigationSite.inspect(c,r.site.code(),r.site.anchor())),CHANGED);
            r.supply.dispatch(c,r.call,box,r.shipped);
        }
    }

    /** Dispatch can fail after reserving a real shipment. Keep its worker and address until the ledger closes it. */
    private boolean failed(ServerLevel l,Run r,RuntimeException denied) {
        String reason=denied.getMessage();
        if (!(denied instanceof IllegalStateException || denied instanceof IllegalArgumentException) || reason==null || reason.isBlank())
            reason="Проверьте рабочий сундук и место установки";
        reason=reason.substring(0,Math.min(384,reason.length()));
        if (r.waiting()) {
            try {
                var order=CourierJob.book(l).owned(r.owner,r.delivery());
                if (order.pending() || order.phase()==CourierJob.Phase.DONE) {
                    r.note=reason;
                    return false;
                }
            } catch (IllegalStateException unavailable) {
                r.note="Нужна сверка журнала доставки";
                return false;
            } catch (IllegalArgumentException notReserved) {
                // No owned receipt: never dispatch this trip again without fresh approval.
            }
        }
        r.stopped=reason;
        changed();
        return true;
    }

    private static BlockPos stand(Context c,Mob mob,BlockPos target,boolean work) {
        var l=c.level();
        var choices=new ArrayList<BlockPos>();
        for (var d:Direction.Plane.HORIZONTAL) for (int dy=work?0:1;dy>=0;dy--) {
            var p=target.relative(d).above(dy);
            if (l.hasChunkAt(p) && l.isInWorldBounds(p.above()) && l.getWorldBorder().isWithinBounds(p)
                    && Territory.get(l).inside(c.town().id(),p) && l.mayInteract(c.actor(),p)
                    && l.isEmptyBlock(p) && l.isEmptyBlock(p.above()) && FieldGround.solid(l,p.below())
                    && CourierAccess.permitted(l,c.actor(),new BlockPos[]{p})) choices.add(p);
        }
        choices.sort(Comparator.comparingDouble(p->mob.distanceToSqr(Vec3.atBottomCenterOf(p))));
        require(!choices.isEmpty(),"Оставьте сухой подход к "+target.toShortString());
        for (var p:choices) if (PostRoute.reaches(l,mob,mob.blockPosition(),p)) return p;
        return choices.getFirst();
    }

    private void install(Context c,Run r,Mob mob,ChestBlockEntity chest) {
        var l=c.level();
        int i=r.site.next();
        var pos=r.site.pos(i);
        var state=r.site.state(i);
        var item=i==0?Frontier.VALVE_ITEM.get():Frontier.PIPE_ITEM.get();
        require(mob.onGround() && mob.blockPosition().equals(r.goal) && mob.distanceToSqr(Vec3.atCenterOf(pos))<=6
                && l.isEmptyBlock(pos) && FieldGround.solid(l,pos.below()) && !l.getBlockState(pos.below()).canBeReplaced()
                && l.getEntities(null,new AABB(pos)).isEmpty(),"Освободите место установки "+pos.toShortString());
        var actor=new FakePlayer(l,new GameProfile(r.call.id(),"FrontierBuilder"));
        actor.setPos(mob.position());
        actor.setYRot(FieldLayout.place(r.site.code(),r.site.anchor()).facing().getOpposite().toYRot());
        require(!actor.getAbilities().instabuild && actor.getInventory().isEmpty() && actor.mayBuild()
                && l.mayInteract(actor,pos) && l.mayInteract(actor,pos.below()),"Нет права установки");
        int slot=2;
        while (slot<chest.getContainerSize() && !plain(chest.getItem(slot),item)) slot++;
        require(slot<chest.getContainerSize(),"Нет детали в рабочем сундуке");
        var before=chest.getItem(slot).copy();
        r.installing=true;
        r.stamp(chest);
        changed();
        var hand=InteractionHand.MAIN_HAND;
        actor.setItemInHand(hand,chest.removeItem(slot,1));
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(pos),Direction.UP,pos.below(),false);
        actor.getMainHandItem().useOn(new UseOnContext(actor,hand,hit));
        var left=actor.getMainHandItem();
        require(l.getBlockEntity(r.chest)==chest && chest.getPersistentData().getCompound(STAMP).equals(r.proof())
                && ItemStack.matches(chest.getItem(slot),before.copyWithCount(before.getCount()-1)),"Сверьте остаток после установки");
        if (l.isEmptyBlock(pos) && ItemStack.matches(left,before.copyWithCount(1))) {
            actor.setItemInHand(hand,ItemStack.EMPTY);
            chest.setItem(slot,before);
            r.installing=false;
            r.stamp(chest);
            throw new IllegalStateException("Установка запрещена · "+pos.toShortString());
        }
        require(left.isEmpty() && l.getBlockState(pos)==state && (i!=0 || l.getBlockEntity(pos) instanceof IrrigationValve),
                "Сверьте деталь и остаток у "+pos.toShortString());
        r.installed();
        r.stamp(chest);
        changed();
    }

    private void step(Context c,Run r,Mob mob) {
        var l=c.level();
        require(!Territory.get(l).inspecting(r.call.worker()) && !LandDevelopment.pending(l,r.call.worker())
                && !CourierJob.pending(l,r.call.worker()),"Строитель занят");
        var bid=materials(c,r.site,r.call,false);
        require(r.chest.equals(bid.chest()) && bid.source().getPersistentData().getCompound(STAMP).equals(r.proof()),
                "Рабочий сундук или его квитанция изменились");
        var pos=r.site.pos(r.site.next());
        if (r.entrance==null) {
            require(r.site.equals(IrrigationSite.inspect(c,r.site.code(),r.site.anchor())),CHANGED);
            r.entrance=stand(c,mob,r.chest,true);
            r.goal=stand(c,mob,pos,false);
        }
        require(CourierAccess.permitted(l,c.actor(),new BlockPos[]{mob.blockPosition(),r.entrance,r.goal})
                && l.mayInteract(c.actor(),r.entrance) && l.mayInteract(c.actor(),r.goal),"Нет доступа к проходу строителя");
        try {
            if (!r.call.route().approach(l,mob,r.entrance,r.goal)) return;
        } catch (IllegalStateException blocked) {
            throw new IllegalStateException("Нет прохода от сундука к "+pos.toShortString());
        }
        require(SettlementService.checkEvidence(l,c.town(),false),"Проверьте ведомость строителя");
        require(r.site.equals(IrrigationSite.inspect(c,r.site.code(),r.site.anchor())),CHANGED);
        r.call.route().stop(mob);
        install(c,r,mob,bid.source());
    }

    private void advance(ServerLevel l,Run r) {
        var owner=l.players().stream().filter(p->p.getUUID().equals(r.owner)).findFirst().orElse(null);
        var mob=l.getEntity(r.call.worker()) instanceof Mob m?m:null;
        try {
            if (r.waiting()) {
                if (owner==null) return;
                var c=WarehousePlan.access(owner,r.core);
                require(c.town().id().equals(r.town),"Проверьте факторию");
                receive(c,r);
                return;
            }
            if (owner==null || mob==null) {
                r.call.route().stop(mob);
                r.entrance=r.goal=null;
                if (r.absent<0) r.absent=l.getGameTime();
                require(l.getGameTime()-r.absent<1200,"Владелец или строитель недоступен");
                return;
            }
            r.absent=-1;
            var c=WarehousePlan.access(owner,r.core);
            require(c.town().id().equals(r.town) && SettlementService.hiringOpen(c.core()),"Проверьте факторию");
            step(c,r,WarehouseVisit.employee(c,r.call));
            if (r.active()) return;
        } catch (RuntimeException denied) {
            if (!failed(l,r,denied)) return;
        }
        r.call.route().stop(mob);
        if (owner!=null) owner.displayClientMessage(Component.literal(r.report()),false);
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel l) || l.getGameTime()%5!=0) return;
        var b=book(l);
        if (b.stepping || b.quarantined()) return;
        b.stepping=true;
        try {
            for (var r:b.jobs.values()) if (r.active()) b.advance(l,r);
        } finally { b.stepping=false; }
    }

    @Override CompoundTag encode(CompoundTag root) {
        var rows=new ListTag();
        for (var r:jobs.values()) rows.add(r.save());
        root.put("Orders",rows);
        return root;
    }

    static IrrigationBuild load(CompoundTag tag) {
        var b=new IrrigationBuild();
        try {
            header(tag);
            var ids=new HashSet<UUID>();
            var chests=new HashSet<BlockPos>();
            var parts=new HashSet<BlockPos>();
            for (var row:rows(tag,"Orders",LIMIT)) {
                var r=Run.read((CompoundTag)row);
                require(ids.add(r.call.id()) && (!r.active() || chests.add(r.chest) && sockets(r.site).stream().allMatch(parts::add))
                        && b.jobs.putIfAbsent(r.call.worker(),r)==null,
                        "Два поручения на одну линию или строителя");
            }
        } catch (RuntimeException invalid) { b.quarantine(tag,invalid); }
        return b;
    }
}
